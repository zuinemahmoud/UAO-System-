package com.example.core.ai

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioEditorEngine
import com.example.core.midi.MidiNoteEvent
import com.example.core.midi.MidiPattern
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class BasicPitchWindowOutput(
    val startFrameIndex: Int,
    val noteActivations: FloatArray,   // flattened [FRAMES_PER_WINDOW * NUM_PITCHES]
    val onsetActivations: FloatArray,  // flattened [FRAMES_PER_WINDOW * NUM_PITCHES]
    val contourActivations: FloatArray = FloatArray(0)
)

data class BasicPitchTranscription(
    val pattern: MidiPattern,
    val noteCount: Int,
    val windowsProcessed: Int,
    val durationSeconds: Double,
    val backendUsed: String
)

/**
 * Polyphonic Audio-to-MIDI transcription adapter for `litert-community/Basic-Pitch-LiteRT`.
 *
 * Model contract (pinned Apache 2.0 `basicpitch.tflite`):
 * - Input tensor: `[1, 43844]` float32 mono audio at 22,050 Hz (~1.988 s window)
 * - Outputs:
 *   - contour `[1, 172, 264]`
 *   - note `[1, 172, 88]` (MIDI pitches 21..108, A0..C8)
 *   - onset `[1, 172, 88]`
 *
 * Includes pure-Kotlin mono 22.05 kHz resampling, overlapping window framing,
 * onset/note peak picking, cross-window note stitching, and clean LiteRT lifecycle.
 */
object BasicPitchEngine {

    const val TARGET_SAMPLE_RATE = 22050
    const val INPUT_SAMPLES = 43844
    const val FRAMES_PER_WINDOW = 172
    const val NUM_PITCHES = 88
    const val NUM_CONTOURS = 264
    const val MIDI_OFFSET = 21 // A0 = 21 .. C8 = 108
    const val OVERLAP_FRAMES = 28 // ~0.32s overlap stitched safely
    const val OVERLAP_SAMPLES = 7168 // ~0.325s at 22050 Hz (multiple of 256 hop)
    const val HOP_WINDOW_SAMPLES = INPUT_SAMPLES - OVERLAP_SAMPLES

    const val DEFAULT_ONSET_THRESHOLD = 0.50f
    const val DEFAULT_FRAME_THRESHOLD = 0.30f
    const val DEFAULT_MIN_NOTE_FRAMES = 3

    /**
     * Reads a WAV file in constant RAM chunks and returns mono float32 audio at 22,050 Hz.
     * Enforces [maxDurationSeconds] to keep memory bounded on 4 GB RAM devices.
     */
    fun decodeWavToMono22k(
        wavFile: File,
        maxDurationSeconds: Double = 60.0,
        isCancelled: () -> Boolean = { false }
    ): FloatArray {
        val header = WavCodec.readHeader(wavFile)
        val srcSr = header.sampleRate.toDouble()
        val ch = header.channels
        val maxSrcFrames = min(header.totalFrames, (maxDurationSeconds * srcSr).toLong()).coerceAtLeast(1L)
        val ratio = srcSr / TARGET_SAMPLE_RATE.toDouble()
        val outLen = ceil(maxSrcFrames / ratio).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)

        val winSize = 2048
        val rawBuf = ByteArray(winSize * header.blockAlign)
        val sampleBuf = DoubleArray(winSize * ch)
        var winStart = -1L
        var winCount = 0

        RandomAccessFile(wavFile, "r").use { raf ->
            for (i in 0 until outLen) {
                if (i % 4096 == 0 && isCancelled()) {
                    throw InterruptedException("Resampling cancelled")
                }
                val srcPos = i * ratio
                val idx0 = floor(srcPos).toLong().coerceIn(0L, maxSrcFrames - 1L)
                val idx1 = (idx0 + 1L).coerceAtMost(maxSrcFrames - 1L)
                val frac = (srcPos - idx0).toFloat()

                if (winStart < 0L || idx0 < winStart || idx1 >= winStart + winCount) {
                    val fetchStart = idx0.coerceAtLeast(0L)
                    val fetchLen = min(winSize.toLong(), maxSrcFrames - fetchStart).toInt()
                    winCount = AudioEditorEngine.decodeFrameChunk(raf, header, fetchStart, fetchLen, rawBuf, sampleBuf)
                    winStart = fetchStart
                }
                if (winCount <= 0) break

                val r0 = (idx0 - winStart).toInt().coerceIn(0, winCount - 1)
                val r1 = (idx1 - winStart).toInt().coerceIn(0, winCount - 1)
                var m0 = 0.0
                var m1 = 0.0
                for (c in 0 until ch) {
                    m0 += sampleBuf[r0 * ch + c]
                    m1 += sampleBuf[r1 * ch + c]
                }
                val v0 = (m0 / ch).toFloat()
                val v1 = (m1 / ch).toFloat()
                out[i] = v0 + (v1 - v0) * frac
            }
        }
        return out
    }

    /**
     * Runs real LiteRT inference on [wavFile] using the verified local [modelFile].
     * Always closes LiteRT buffers and model handles cleanly in `finally`.
     */
    fun transcribeWav(
        wavFile: File,
        modelFile: File,
        bpm: Int = 120,
        onsetThreshold: Float = DEFAULT_ONSET_THRESHOLD,
        frameThreshold: Float = DEFAULT_FRAME_THRESHOLD,
        maxDurationSeconds: Double = 60.0,
        preferGpu: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): BasicPitchTranscription {
        val validation = ModelCatalog.validateModelFileForInstall(
            file = modelFile,
            category = ModelCategory.MIDI,
            expectedSha256 = ModelCatalog.BASIC_PITCH_SHA256
        )
        require(validation.valid) {
            validation.error ?: "Basic Pitch model is missing or failed SHA-256 verification"
        }

        val mono = decodeWavToMono22k(wavFile, maxDurationSeconds, isCancelled)
        val durationSec = mono.size.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val windowOutputs = mutableListOf<BasicPitchWindowOutput>()

        var env: Environment? = null
        var model: CompiledModel? = null
        var inputBuffers: List<com.google.ai.edge.litert.TensorBuffer> = emptyList()
        var outputBuffers: List<com.google.ai.edge.litert.TensorBuffer> = emptyList()
        var backendUsed = "CPU"

        try {
            env = Environment.create()
            model = try {
                if (preferGpu) {
                    backendUsed = "GPU"
                    CompiledModel.create(modelFile.absolutePath, CompiledModel.Options(Accelerator.GPU), env)
                } else {
                    CompiledModel.create(modelFile.absolutePath, CompiledModel.Options(Accelerator.CPU), env)
                }
            } catch (_: Throwable) {
                backendUsed = "CPU (fallback)"
                CompiledModel.create(modelFile.absolutePath, CompiledModel.Options(Accelerator.CPU), env)
            }

            inputBuffers = model.createInputBuffers()
            outputBuffers = model.createOutputBuffers()
            require(inputBuffers.isNotEmpty() && outputBuffers.size >= 2) {
                "Unexpected Basic Pitch LiteRT tensor layout (in=${inputBuffers.size}, out=${outputBuffers.size})"
            }

            val winBuf = FloatArray(INPUT_SAMPLES)
            var sampleOffset = 0
            var windowIdx = 0
            val hopFrames = (FRAMES_PER_WINDOW * (HOP_WINDOW_SAMPLES.toDouble() / INPUT_SAMPLES.toDouble())).roundToInt()
                .coerceIn(1, FRAMES_PER_WINDOW)

            while (sampleOffset < mono.size || windowIdx == 0) {
                if (isCancelled()) {
                    throw InterruptedException("Basic Pitch transcription cancelled")
                }
                val copyLen = min(INPUT_SAMPLES, max(0, mono.size - sampleOffset))
                java.util.Arrays.fill(winBuf, 0f)
                if (copyLen > 0) {
                    System.arraycopy(mono, sampleOffset, winBuf, 0, copyLen)
                }

                inputBuffers[0].writeFloat(winBuf)
                model.run(inputBuffers, outputBuffers)

                val rawOutputs = outputBuffers.map { it.readFloat() }
                val noteAndOnset = rawOutputs.filter { it.size == FRAMES_PER_WINDOW * NUM_PITCHES }
                val contour = rawOutputs.firstOrNull { it.size == FRAMES_PER_WINDOW * NUM_CONTOURS } ?: FloatArray(0)

                val noteOut: FloatArray
                val onsetOut: FloatArray
                if (noteAndOnset.size >= 2) {
                    // Onset posteriorgrams are sparser than sustained note posteriorgrams
                    val m0 = meanActivation(noteAndOnset[0])
                    val m1 = meanActivation(noteAndOnset[1])
                    if (m0 <= m1) {
                        onsetOut = noteAndOnset[0]
                        noteOut = noteAndOnset[1]
                    } else {
                        noteOut = noteAndOnset[0]
                        onsetOut = noteAndOnset[1]
                    }
                } else {
                    val fallback = noteAndOnset.firstOrNull() ?: rawOutputs.first()
                    noteOut = fallback
                    onsetOut = fallback
                }

                windowOutputs.add(
                    BasicPitchWindowOutput(
                        startFrameIndex = windowIdx * hopFrames,
                        noteActivations = noteOut,
                        onsetActivations = onsetOut,
                        contourActivations = contour
                    )
                )

                windowIdx++
                if (sampleOffset + INPUT_SAMPLES >= mono.size) break
                sampleOffset += HOP_WINDOW_SAMPLES
            }
        } finally {
            inputBuffers.forEach { runCatching { it.close() } }
            outputBuffers.forEach { runCatching { it.close() } }
            runCatching { model?.close() }
            runCatching { env?.close() }
        }

        val notes = decodeAndStitchWindows(
            windows = windowOutputs,
            bpm = bpm,
            onsetThreshold = onsetThreshold,
            frameThreshold = frameThreshold
        )
        val totalSteps = max(16, (notes.maxOfOrNull { it.startStep + it.durationSteps } ?: 16))
        val roundedSteps = ((totalSteps + 15) / 16) * 16

        return BasicPitchTranscription(
            pattern = MidiPattern(
                name = "BP_${wavFile.nameWithoutExtension.take(18)}",
                bpm = bpm.coerceIn(40, 240),
                totalSteps = roundedSteps,
                notes = notes
            ),
            noteCount = notes.size,
            windowsProcessed = windowOutputs.size,
            durationSeconds = durationSec,
            backendUsed = backendUsed
        )
    }

    /**
     * Pure-Kotlin post-processing & cross-window stitching (100% unit-testable without native LiteRT).
     * Merges overlapping window predictions with max-pooling and extracts polyphonic quantized notes.
     */
    fun decodeAndStitchWindows(
        windows: List<BasicPitchWindowOutput>,
        bpm: Int = 120,
        onsetThreshold: Float = DEFAULT_ONSET_THRESHOLD,
        frameThreshold: Float = DEFAULT_FRAME_THRESHOLD,
        minNoteFrames: Int = DEFAULT_MIN_NOTE_FRAMES,
        maxSteps: Int = 512
    ): List<MidiNoteEvent> {
        if (windows.isEmpty()) return emptyList()
        val totalFrames = windows.maxOf { it.startFrameIndex + FRAMES_PER_WINDOW }.coerceAtLeast(1)
        val mergedNote = FloatArray(totalFrames * NUM_PITCHES)
        val mergedOnset = FloatArray(totalFrames * NUM_PITCHES)

        for (w in windows) {
            for (t in 0 until FRAMES_PER_WINDOW) {
                val dstT = w.startFrameIndex + t
                if (dstT !in 0 until totalFrames) continue
                val srcBase = t * NUM_PITCHES
                val dstBase = dstT * NUM_PITCHES
                for (p in 0 until NUM_PITCHES) {
                    if (srcBase + p < w.noteActivations.size) {
                        val nv = w.noteActivations[srcBase + p]
                        if (nv > mergedNote[dstBase + p]) mergedNote[dstBase + p] = nv
                    }
                    if (srcBase + p < w.onsetActivations.size) {
                        val ov = w.onsetActivations[srcBase + p]
                        if (ov > mergedOnset[dstBase + p]) mergedOnset[dstBase + p] = ov
                    }
                }
            }
        }

        // Convert model frames (~11.6 ms each) to 16th-note grid steps
        val framesPerSecond = FRAMES_PER_WINDOW.toDouble() / (INPUT_SAMPLES.toDouble() / TARGET_SAMPLE_RATE.toDouble())
        val stepSeconds = 60.0 / (bpm.coerceIn(40, 240) * 4.0)
        val framesPerStep = max(1.0, framesPerSecond * stepSeconds)

        val extracted = mutableListOf<MidiNoteEvent>()
        for (p in 0 until NUM_PITCHES) {
            var t = 0
            while (t < totalFrames) {
                val idx = t * NUM_PITCHES + p
                val oVal = mergedOnset[idx]
                val nVal = mergedNote[idx]
                val isPeakOnset = oVal >= onsetThreshold &&
                    (t == 0 || oVal >= mergedOnset[(t - 1) * NUM_PITCHES + p]) &&
                    (t == totalFrames - 1 || oVal >= mergedOnset[(t + 1) * NUM_PITCHES + p])
                val isSustainedStart = nVal >= max(frameThreshold, onsetThreshold * 0.9f) &&
                    (t == 0 || mergedNote[(t - 1) * NUM_PITCHES + p] < frameThreshold)

                if (isPeakOnset || isSustainedStart) {
                    var endT = t + 1
                    var peakEnergy = max(oVal, nVal)
                    while (endT < totalFrames && mergedNote[endT * NUM_PITCHES + p] >= frameThreshold) {
                        val curr = mergedNote[endT * NUM_PITCHES + p]
                        if (curr > peakEnergy) peakEnergy = curr
                        // Split re-articulated note if a strong fresh onset appears
                        if (endT > t + minNoteFrames && mergedOnset[endT * NUM_PITCHES + p] >= onsetThreshold &&
                            mergedOnset[endT * NUM_PITCHES + p] >= mergedOnset[(endT - 1) * NUM_PITCHES + p]
                        ) {
                            break
                        }
                        endT++
                    }
                    val lenFrames = endT - t
                    if (lenFrames >= minNoteFrames) {
                        val startStep = (t / framesPerStep).roundToInt().coerceIn(0, maxSteps - 1)
                        val durSteps = max(1, (lenFrames / framesPerStep).roundToInt())
                            .coerceAtMost(maxSteps - startStep)
                        val vel = (peakEnergy.coerceIn(0.2f, 1.0f) * 115f).roundToInt().coerceIn(36, 124)
                        extracted.add(
                            MidiNoteEvent(
                                pitch = MIDI_OFFSET + p,
                                startStep = startStep,
                                durationSteps = durSteps,
                                velocity = vel
                            )
                        )
                    }
                    t = max(t + 1, endT)
                } else {
                    t++
                }
            }
        }

        return extracted
            .distinctBy { it.pitch to it.startStep }
            .sortedWith(compareBy({ it.startStep }, { it.pitch }))
    }

    private fun meanActivation(arr: FloatArray): Double {
        if (arr.isEmpty()) return 0.0
        var sum = 0.0
        val step = max(1, arr.size / 1024)
        var count = 0
        var i = 0
        while (i < arr.size) {
            sum += arr[i].toDouble()
            count++
            i += step
        }
        return if (count > 0) sum / count else 0.0
    }
}
