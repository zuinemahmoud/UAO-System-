package com.example.core.dsp

import com.example.core.audio.WavCodec
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class EditorOpType(val label: String) {
    TRIM("Trim to Selection"),
    SILENCE_SELECTION("Silence Selection"),
    FADE_IN_OUT("Fade In / Out"),
    REVERSE("Reverse Audio"),
    NORMALIZE("Normalize (-1 dBFS)"),
    GAIN("Gain Adjust"),
    SPLIT_EXPORT("Split (Save Segment)")
}

data class EditorStepRecord(
    val op: EditorOpType,
    val startFraction: Float,
    val endFraction: Float,
    val paramDb: Float = 0f,
    val fadeMs: Int = 500,
    val timestamp: Long = System.currentTimeMillis()
)

data class EditorProjectSnapshot(
    val trackName: String,
    val startFraction: Float = 0f,
    val endFraction: Float = 1f,
    val markers: List<Float> = emptyList(),
    val history: List<EditorStepRecord> = emptyList()
)

/**
 * Pure-Kotlin non-destructive Audio Editor DSP engine.
 * Always writes to a separate output WAV file; never modifies the source.
 */
object AudioEditorEngine {

    /**
     * Extracts downsampled mono peak envelope [0f..1f] for waveform timeline rendering.
     */
    fun extractWaveformPeaks(wavFile: File, bins: Int = 140): List<Float> {
        if (!wavFile.exists() || wavFile.length() <= 44L) return List(bins) { 0f }
        val header = WavCodec.readHeader(wavFile)
        val totalFrames = header.totalFrames.coerceAtLeast(1L)
        val safeBins = bins.coerceIn(16, 512)
        val peaks = FloatArray(safeBins)
        val framesPerBin = max(1.0, totalFrames.toDouble() / safeBins.toDouble())
        WavCodec.streamFrames(wavFile, chunkFrames = 1024) { h, data, framesRead, frameOffset ->
            val ch = h.channels
            for (f in 0 until framesRead) {
                val idx = ((frameOffset + f).toDouble() / framesPerBin).toInt().coerceIn(0, safeBins - 1)
                var mag = 0.0
                val base = f * ch
                for (c in 0 until ch) {
                    val v = abs(data[base + c])
                    if (v > mag) mag = v
                }
                if (mag.toFloat() > peaks[idx]) peaks[idx] = mag.toFloat().coerceIn(0f, 1f)
            }
            true
        }
        return peaks.toList()
    }

    fun applyOperation(
        inputWav: File,
        outputWav: File,
        op: EditorOpType,
        startFraction: Float,
        endFraction: Float,
        gainDb: Float = 0f,
        fadeMs: Int = 500,
        isCancelled: () -> Boolean = { false }
    ): Long {
        val header = WavCodec.readHeader(inputWav)
        val sr = header.sampleRate
        val ch = header.channels
        val total = header.totalFrames.coerceAtLeast(1L)
        val sFrac = startFraction.coerceIn(0f, 0.99f)
        val eFrac = endFraction.coerceIn(sFrac + 0.01f, 1f)
        val startFrame = (total * sFrac).toLong().coerceIn(0L, total - 1L)
        val endFrame = (total * eFrac).toLong().coerceIn(startFrame + 1L, total)
        val bitDepth = header.bitsPerSample.coerceIn(16, 24)

        return when (op) {
            EditorOpType.TRIM, EditorOpType.SPLIT_EXPORT -> {
                var written = 0L
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    val buf = DoubleArray(1024 * ch)
                    WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, offset ->
                        if (isCancelled()) throw InterruptedException("Editor op canceled")
                        val chunkEnd = offset + framesRead
                        if (chunkEnd <= startFrame) return@streamFrames true
                        if (offset >= endFrame) return@streamFrames false
                        var outFrames = 0
                        for (f in 0 until framesRead) {
                            val absF = offset + f
                            if (absF in startFrame until endFrame) {
                                val srcIdx = f * ch
                                val dstIdx = outFrames * ch
                                for (c in 0 until ch) buf[dstIdx + c] = data[srcIdx + c]
                                outFrames++
                            }
                        }
                        if (outFrames > 0) {
                            writer.writeInterleaved(buf, outFrames)
                            written += outFrames
                        }
                        true
                    }
                }
                written
            }

            EditorOpType.SILENCE_SELECTION -> {
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    val buf = DoubleArray(1024 * ch)
                    WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, offset ->
                        if (isCancelled()) throw InterruptedException("Editor op canceled")
                        for (f in 0 until framesRead) {
                            val absF = offset + f
                            val idx = f * ch
                            val mute = absF in startFrame until endFrame
                            for (c in 0 until ch) buf[idx + c] = if (mute) 0.0 else data[idx + c]
                        }
                        writer.writeInterleaved(buf, framesRead)
                        true
                    }
                }
                total
            }

            EditorOpType.FADE_IN_OUT -> {
                val fadeFrames = ((sr * (fadeMs.coerceIn(20, 10_000))) / 1000L).coerceAtMost((endFrame - startFrame) / 2L).coerceAtLeast(1L)
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    val buf = DoubleArray(1024 * ch)
                    WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, offset ->
                        if (isCancelled()) throw InterruptedException("Editor op canceled")
                        for (f in 0 until framesRead) {
                            val absF = offset + f
                            var g = 1.0
                            if (absF in startFrame until endFrame) {
                                val relStart = absF - startFrame
                                val relEnd = endFrame - 1L - absF
                                if (relStart < fadeFrames) g = min(g, relStart.toDouble() / fadeFrames.toDouble())
                                if (relEnd < fadeFrames) g = min(g, relEnd.toDouble() / fadeFrames.toDouble())
                            }
                            val idx = f * ch
                            for (c in 0 until ch) buf[idx + c] = (data[idx + c] * g).coerceIn(-1.0, 1.0)
                        }
                        writer.writeInterleaved(buf, framesRead)
                        true
                    }
                }
                total
            }

            EditorOpType.GAIN -> {
                val lin = 10.0.pow(gainDb.coerceIn(-24f, 18f) / 20.0)
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    val buf = DoubleArray(1024 * ch)
                    WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, offset ->
                        if (isCancelled()) throw InterruptedException("Editor op canceled")
                        for (f in 0 until framesRead) {
                            val absF = offset + f
                            val g = if (absF in startFrame until endFrame) lin else 1.0
                            val idx = f * ch
                            for (c in 0 until ch) buf[idx + c] = (data[idx + c] * g).coerceIn(-1.0, 1.0)
                        }
                        writer.writeInterleaved(buf, framesRead)
                        true
                    }
                }
                total
            }

            EditorOpType.NORMALIZE -> {
                var peak = 0.0
                WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, _ ->
                    if (isCancelled()) throw InterruptedException("Editor op canceled")
                    val n = framesRead * ch
                    for (i in 0 until n) {
                        val v = abs(data[i])
                        if (v > peak) peak = v
                    }
                    true
                }
                val targetLin = 10.0.pow(-1.0 / 20.0)
                val linGain = if (peak > 1e-6) (targetLin / peak).coerceIn(0.05, 16.0) else 1.0
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    val buf = DoubleArray(1024 * ch)
                    WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, _ ->
                        if (isCancelled()) throw InterruptedException("Editor op canceled")
                        val n = framesRead * ch
                        for (i in 0 until n) buf[i] = (data[i] * linGain).coerceIn(-1.0, 1.0)
                        writer.writeInterleaved(buf, framesRead)
                        true
                    }
                }
                total
            }

            EditorOpType.REVERSE -> {
                // Bounded in-memory safety for mobile 4GB RAM (max ~80s stereo 48kHz PCM float chunk)
                val maxFrames = min(total, 3_600_000L).toInt()
                val pcm = FloatArray(maxFrames * ch)
                var copied = 0
                WavCodec.streamFrames(inputWav, chunkFrames = 1024) { _, data, framesRead, _ ->
                    if (isCancelled()) throw InterruptedException("Editor op canceled")
                    val take = min(framesRead, maxFrames - copied)
                    if (take <= 0) return@streamFrames false
                    val samples = take * ch
                    val dstStart = copied * ch
                    for (i in 0 until samples) pcm[dstStart + i] = data[i].toFloat()
                    copied += take
                    copied < maxFrames
                }
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    val chunk = 1024
                    val buf = DoubleArray(chunk * ch)
                    var remaining = copied
                    while (remaining > 0) {
                        if (isCancelled()) throw InterruptedException("Editor op canceled")
                        val take = min(chunk, remaining)
                        for (f in 0 until take) {
                            val srcFrame = remaining - 1 - f
                            val sIdx = srcFrame * ch
                            val dIdx = f * ch
                            for (c in 0 until ch) buf[dIdx + c] = pcm[sIdx + c].toDouble()
                        }
                        writer.writeInterleaved(buf, take)
                        remaining -= take
                    }
                }
                copied.toLong()
            }
        }
    }

    fun exportProjectJson(snapshot: EditorProjectSnapshot): String {
        val markersArr = JSONArray().apply { snapshot.markers.forEach { put(it.toDouble()) } }
        val histArr = JSONArray().apply {
            snapshot.history.forEach { s ->
                put(JSONObject().apply {
                    put("op", s.op.name)
                    put("startFraction", s.startFraction.toDouble())
                    put("endFraction", s.endFraction.toDouble())
                    put("paramDb", s.paramDb.toDouble())
                    put("fadeMs", s.fadeMs)
                    put("timestamp", s.timestamp)
                })
            }
        }
        return JSONObject().apply {
            put("schema", "uao_editor_project_v1")
            put("trackName", snapshot.trackName)
            put("startFraction", snapshot.startFraction.toDouble())
            put("endFraction", snapshot.endFraction.toDouble())
            put("markers", markersArr)
            put("history", histArr)
        }.toString(2)
    }
}
