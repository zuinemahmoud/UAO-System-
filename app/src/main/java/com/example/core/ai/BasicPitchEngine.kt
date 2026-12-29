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

data class BasicPitchDiagnostics(
    val modelId: String,
    val modelSha256: String,
    val backend: String,
    val inputLength: Int,
    val outputShapes: List<Int>,
    val windowsProcessed: Int,
    val inferenceDurationMs: Long,
    val totalDurationMs: Long,
    val mappingSource: String,
    val error: String? = null
)

data class BasicPitchTranscription(
    val pattern: MidiPattern,
    val noteCount: Int,
    val windowsProcessed: Int,
    val durationSeconds: Double,
    val backendUsed: String,
    val diagnostics: BasicPitchDiagnostics? = null
)

data class ResolvedOutputMapping(
    val noteIndex: Int,
    val onsetIndex: Int,
    val contourIndex: Int,
    val mappingSource: String
)

/**
 * Polyphonic Audio-to-MIDI transcription adapter for `litert-community/Basic-Pitch-LiteRT`.
 *
 * Explicit Model Contract (pinned Apache 2.0 `basicpitch.tflite`):
 * - Repository: `litert-community/Basic-Pitch-LiteRT`
 * - Pinned revision: `9301df7cfd61fd8220f4ee2d2d9b74d3b7e14e06`
 * - SHA-256: `90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a`
 * - Input tensor 0: `[1, 43844]` float32 mono audio at 22,050 Hz (~1.988 s window)
 * - Output tensors (canonical documented Basic Pitch TFLite order, NO activation-mean heuristic!):
 *   - Output 0: `note`    `[1, 172, 88]`  (15,136 floats; MIDI 21..108)
 *   - Output 1: `onset`   `[1, 172, 88]`  (15,136 floats)
 *   - Output 2: `contour` `[1, 172, 264]` (45,408 floats)
 *   (When a model variant places `contour` at another index, exact tensor sizes & optional
 *    tensor names resolve `contour` vs `note` vs `onset` deterministically; ambiguous layouts
 *    fail loudly with a clear contract error rather than guessing by average activation.)
 */
object BasicPitchEngine {

    const val TARGET_SAMPLE_RATE = 22050
    const val INPUT_SAMPLES = 43844
    const val FRAMES_PER_WINDOW = 172
    const val NUM_PITCHES = 88
    const val NUM_CONTOURS = 264
    const val EXPECTED_NOTE_SIZE = FRAMES_PER_WINDOW * NUM_PITCHES     // 15,136
    const val EXPECTED_CONTOUR_SIZE = FRAMES_PER_WINDOW * NUM_CONTOURS // 45,408
    const val MIDI_OFFSET = 21 // A0 = 21 .. C8 = 108
    const val OVERLAP_FRAMES = 28 // ~0.32s overlap stitched safely
    const val OVERLAP_SAMPLES = 7168 // ~0.325s at 22050 Hz (multiple of 256 hop)
    const val HOP_WINDOW_SAMPLES = INPUT_SAMPLES - OVERLAP_SAMPLES

    const val DEFAULT_ONSET_THRESHOLD = 0.50f
    const val DEFAULT_FRAME_THRESHOLD = 0.30f
    const val DEFAULT_MIN_NOTE_FRAMES = 3

    /**
     * Resolves output tensor roles deterministically from exact tensor sizes and optional names.
     * NEVER guesses onset vs note from mean activations.
     */
    fun resolveOutputContract(
        outputSizes: List<Int>,
        outputNames: List<String> = emptyList()
    ): ResolvedOutputMapping {
        require(outputSizes.size >= 2) {
            "Invalid Basic Pitch output count: expected >= 2 tensors, got ${outputSizes.size}"
        }
        val contourIdx = outputSizes.indexOfFirst { it == EXPECTED_CONTOUR_SIZE }
        val noteOnsetIndices = outputSizes.indices.filter { outputSizes[it] == EXPECTED_NOTE_SIZE }
        require(noteOnsetIndices.size == 2) {
            "Invalid Basic Pitch tensor contract: expected exactly 2 tensors of size $EXPECTED_NOTE_SIZE " +
                "(note + onset), got shapes=$outputSizes"
        }

        // Prefer explicit tensor metadata names when provided by runtime
        if (outputNames.size == outputSizes.size) {
            val namedNote = noteOnsetIndices.firstOrNull {
                val n = outputNames[it].lowercase()
                n.contains("note") && !n.contains("onset")
            }
            val namedOnset = noteOnsetIndices.firstOrNull {
                outputNames[it].lowercase().contains("onset")
            }
            if (namedNote != null && namedOnset != null && namedNote != namedOnset) {
                return ResolvedOutputMapping(
                    noteIndex = namedNote,
                    onsetIndex = namedOnset,
                    contourIndex = contourIdx,
                    mappingSource = "explicit_tensor_names"
                )
            }
        }

        // Documented canonical Spotify Basic Pitch LiteRT export order:
        // among the two [1, 172, 88] tensors, index 0 = note, index 1 = onset.
        return ResolvedOutputMapping(
            noteIndex = noteOnsetIndices[0],
            onsetIndex = noteOnsetIndices[1],
            contourIndex = contourIdx,
            mappingSource = "canonical_shape_order(note=${noteOnsetIndices[0]},onset=${noteOnsetIndices[1]})"
        )
    }

    /**
     * Reads a WAV file in constant RAM chunks and returns mono float32 audio at 22,050 Hz.
     * Applies a cascaded 4th-order Butterworth low-pass anti-aliasing filter (-24 dB/oct)
     * clocked on EVERY source sample BEFORE decimation/resampling to prevent aliasing
     * while preserving musical harmonics below ~9 kHz.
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

        val useAa = ratio > 1.03
        // 4th-order Butterworth LPF (two cascaded biquad sections, Q1 = 0.5412, Q2 = 1.3066)
        // Cutoff at 0.43 * TARGET_SAMPLE_RATE (~9,481 Hz) strictly below 11,025 Hz Nyquist.
        val fc = (TARGET_SAMPLE_RATE * 0.43).coerceAtMost(srcSr * 0.45)
        val s1 = if (useAa) BiquadLp(srcSr, fc, 0.5411961) else null
        val s2 = if (useAa) BiquadLp(srcSr, fc, 1.3065630) else null

        val winSize = 2048
        val rawBuf = ByteArray(winSize * header.blockAlign)
        val sampleBuf = DoubleArray(winSize * ch)

        var srcFrameIdx = 0L
        var filteredPrev = 0.0
        var filteredCurr = 0.0
        var filteredCurrIdx = -1L
        var outIdx = 0

        RandomAccessFile(wavFile, "r").use { raf ->
            while (srcFrameIdx < maxSrcFrames && outIdx < outLen) {
                if (isCancelled()) {
                    throw InterruptedException("Resampling cancelled")
                }
                val take = min(winSize.toLong(), maxSrcFrames - srcFrameIdx).toInt()
                val got = AudioEditorEngine.decodeFrameChunk(raf, header, srcFrameIdx, take, rawBuf, sampleBuf)
                if (got <= 0) break

                for (r in 0 until got) {
                    val absSrc = srcFrameIdx + r
                    var monoSum = 0.0
                    val base = r * ch
                    for (c in 0 until ch) {
                        val s = sampleBuf[base + c]
                        if (s.isFinite()) monoSum += s
                    }
                    val monoRaw = monoSum / ch
                    val filtered = if (useAa && s1 != null && s2 != null) {
                        val y = s2.process(s1.process(monoRaw))
                        if (y.isFinite()) y else 0.0
                    } else {
                        monoRaw
                    }
                    filteredPrev = if (filteredCurrIdx >= 0L) filteredCurr else filtered
                    filteredCurr = filtered
                    filteredCurrIdx = absSrc

                    // Emit all output samples whose source position falls in [absSrc - 1, absSrc]
                    while (outIdx < outLen) {
                        val srcPos = outIdx * ratio
                        if (srcPos > absSrc.toDouble()) break
                        val frac = if (absSrc > 0L) (srcPos - (absSrc - 1L)).coerceIn(0.0, 1.0) else 1.0
                        val interp = filteredPrev + (filteredCurr - filteredPrev) * frac
                        out[outIdx] = if (interp.isFinite()) interp.toFloat().coerceIn(-1f, 1f) else 0f
                        outIdx++
                    }
                }
                srcFrameIdx += got
            }
            // Pad any trailing sample caused by floating-point ceiling
            while (outIdx < outLen) {
                out[outIdx] = if (filteredCurr.isFinite()) filteredCurr.toFloat().coerceIn(-1f, 1f) else 0f
                outIdx++
            }
        }
        return out
    }

    /** Direct Form II Transposed low-pass biquad used for full-rate anti-aliasing prior to decimation. */
    private class BiquadLp(sampleRate: Double, cutoffHz: Double, q: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var z1 = 0.0
        private var z2 = 0.0

        init {
            val w0 = 2.0 * kotlin.math.PI * (cutoffHz / sampleRate).coerceIn(0.0005, 0.48)
            val cosW0 = kotlin.math.cos(w0)
            val sinW0 = kotlin.math.sin(w0)
            val alpha = sinW0 / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cosW0) * 0.5) / a0
            b1 = (1.0 - cosW0) / a0
            b2 = b0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /**
     * Runs real LiteRT inference on [wavFile] using the verified local [modelFile].
     * Uses a dedicated [inferenceLock] so a concurrent [ModelOrchestrator.unloadCurrent]
     * can NEVER close native LiteRT buffers mid-inference (defers release safely until exit).
     * Note: diagnostic logs record technical metrics only — never personal audio data.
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
        val totalStartNs = System.nanoTime()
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
        var mappingSource = "unresolved"
        var outputShapes: List<Int> = emptyList()
        var inferenceMs = 0L

        val inferenceLock = Any()
        val unloadRequested = java.util.concurrent.atomic.AtomicBoolean(false)
        val released = java.util.concurrent.atomic.AtomicBoolean(false)

        val closeNativeNow = {
            if (released.compareAndSet(false, true)) {
                inputBuffers.forEach { runCatching { it.close() } }
                outputBuffers.forEach { runCatching { it.close() } }
                runCatching { model?.close() }
                runCatching { env?.close() }
            }
        }

        // If called from another thread while model.run() is active, request cooperative stop
        // and let `finally` release native memory safely under inferenceLock.
        ModelOrchestrator.registerReleaser("basic_pitch_litert") {
            unloadRequested.set(true)
            synchronized(inferenceLock) {
                closeNativeNow()
            }
        }

        try {
            synchronized(inferenceLock) {
                env = Environment.create()
                val createdModel = try {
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
                model = createdModel

                inputBuffers = createdModel.createInputBuffers()
                outputBuffers = createdModel.createOutputBuffers()
                require(inputBuffers.isNotEmpty() && outputBuffers.size >= 2) {
                    "Unexpected Basic Pitch LiteRT tensor layout (in=${inputBuffers.size}, out=${outputBuffers.size})"
                }
            }

            val winBuf = FloatArray(INPUT_SAMPLES)
            var sampleOffset = 0
            var windowIdx = 0
            var resolvedMapping: ResolvedOutputMapping? = null
            val hopFrames = (FRAMES_PER_WINDOW * (HOP_WINDOW_SAMPLES.toDouble() / INPUT_SAMPLES.toDouble())).roundToInt()
                .coerceIn(1, FRAMES_PER_WINDOW)

            val inferStartNs = System.nanoTime()
            while (sampleOffset < mono.size || windowIdx == 0) {
                if (isCancelled() || unloadRequested.get()) {
                    throw InterruptedException("Basic Pitch transcription cancelled/unloaded")
                }
                val copyLen = min(INPUT_SAMPLES, max(0, mono.size - sampleOffset))
                java.util.Arrays.fill(winBuf, 0f)
                if (copyLen > 0) {
                    System.arraycopy(mono, sampleOffset, winBuf, 0, copyLen)
                }

                val rawOutputs = synchronized(inferenceLock) {
                    if (released.get() || unloadRequested.get()) {
                        throw InterruptedException("Basic Pitch unloaded before inference step")
                    }
                    val activeModel = model ?: throw InterruptedException("Basic Pitch model unavailable during inference step")
                    inputBuffers[0].writeFloat(winBuf)
                    activeModel.run(inputBuffers, outputBuffers)
                    outputBuffers.map { it.readFloat() }
                }

                if (resolvedMapping == null) {
                    outputShapes = rawOutputs.map { it.size }
                    resolvedMapping = resolveOutputContract(outputShapes)
                    mappingSource = resolvedMapping.mappingSource
                }

                val m = resolvedMapping
                val contour = if (m.contourIndex in rawOutputs.indices) rawOutputs[m.contourIndex] else FloatArray(0)
                windowOutputs.add(
                    BasicPitchWindowOutput(
                        startFrameIndex = windowIdx * hopFrames,
                        noteActivations = rawOutputs[m.noteIndex],
                        onsetActivations = rawOutputs[m.onsetIndex],
                        contourActivations = contour
                    )
                )

                windowIdx++
                if (sampleOffset + INPUT_SAMPLES >= mono.size) break
                sampleOffset += HOP_WINDOW_SAMPLES
            }
            inferenceMs = (System.nanoTime() - inferStartNs) / 1_000_000L
        } finally {
            ModelOrchestrator.unregisterReleaser("basic_pitch_litert")
            synchronized(inferenceLock) {
                closeNativeNow()
            }
        }

        val notes = decodeAndStitchWindows(
            windows = windowOutputs,
            bpm = bpm,
            onsetThreshold = onsetThreshold,
            frameThreshold = frameThreshold
        )
        val totalSteps = max(16, (notes.maxOfOrNull { it.startStep + it.durationSteps } ?: 16))
        val roundedSteps = ((totalSteps + 15) / 16) * 16
        val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L

        val diag = BasicPitchDiagnostics(
            modelId = "basic_pitch_litert",
            modelSha256 = validation.actualSha256,
            backend = backendUsed,
            inputLength = INPUT_SAMPLES,
            outputShapes = outputShapes,
            windowsProcessed = windowOutputs.size,
            inferenceDurationMs = inferenceMs,
            totalDurationMs = totalMs,
            mappingSource = mappingSource
        )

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
            backendUsed = backendUsed,
            diagnostics = diag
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
                        if (nv.isFinite() && nv > mergedNote[dstBase + p]) mergedNote[dstBase + p] = nv
                    }
                    if (srcBase + p < w.onsetActivations.size) {
                        val ov = w.onsetActivations[srcBase + p]
                        if (ov.isFinite() && ov > mergedOnset[dstBase + p]) mergedOnset[dstBase + p] = ov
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
}
