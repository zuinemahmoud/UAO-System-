package com.example.core.dsp

import com.example.core.audio.WavCodec
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.math.PI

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
 * Represents one layer in a real streamed multitrack mixdown.
 */
data class MultitrackLayer(
    val wavFile: File,
    val name: String,
    val gainDb: Float = 0f,
    val pan: Float = 0f, // -1f (L) .. +1f (R)
    val mute: Boolean = false,
    val solo: Boolean = false,
    val startOffsetMs: Long = 0L
)

/**
 * Pure-Kotlin non-destructive Audio Editor DSP engine.
 * Designed for constant O(1) low RAM footprint (safe for 4 GB Galaxy A05s).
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

    /**
     * Decodes a small chunk of raw PCM frames from a RandomAccessFile into normalized doubles [-1..1].
     */
    internal fun decodeFrameChunk(
        raf: RandomAccessFile,
        header: WavCodec.WavHeader,
        startFrame: Long,
        frameCount: Int,
        rawBuf: ByteArray,
        outSamples: DoubleArray
    ): Int {
        val clampedStart = startFrame.coerceIn(0L, header.totalFrames)
        val actualFrames = min(frameCount.toLong(), header.totalFrames - clampedStart).toInt()
        if (actualFrames <= 0) return 0
        val blockAlign = header.blockAlign
        val byteCount = actualFrames * blockAlign
        raf.seek(header.dataOffset + clampedStart * blockAlign)
        val read = raf.read(rawBuf, 0, byteCount)
        if (read < blockAlign) return 0
        val framesGot = read / blockAlign
        val sampleCount = framesGot * header.channels
        when {
            header.audioFormat == 3 && header.bitsPerSample == 32 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val bits = (rawBuf[off].toInt() and 0xFF) or
                        ((rawBuf[off + 1].toInt() and 0xFF) shl 8) or
                        ((rawBuf[off + 2].toInt() and 0xFF) shl 16) or
                        ((rawBuf[off + 3].toInt() and 0xFF) shl 24)
                    val v = java.lang.Float.intBitsToFloat(bits).toDouble()
                    outSamples[i] = if (v.isFinite()) v else 0.0
                    off += 4
                }
            }
            header.bitsPerSample == 8 -> {
                for (i in 0 until sampleCount) {
                    outSamples[i] = ((rawBuf[i].toInt() and 0xFF) - 128) / 128.0
                }
            }
            header.bitsPerSample == 16 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val lo = rawBuf[off].toInt() and 0xFF
                    val hi = rawBuf[off + 1].toInt()
                    outSamples[i] = ((hi shl 8) or lo) / 32768.0
                    off += 2
                }
            }
            header.bitsPerSample == 24 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val b0 = rawBuf[off].toInt() and 0xFF
                    val b1 = rawBuf[off + 1].toInt() and 0xFF
                    val b2 = rawBuf[off + 2].toInt()
                    outSamples[i] = ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0
                    off += 3
                }
            }
            header.bitsPerSample == 32 -> {
                var off = 0
                for (i in 0 until sampleCount) {
                    val v = (rawBuf[off].toInt() and 0xFF) or
                        ((rawBuf[off + 1].toInt() and 0xFF) shl 8) or
                        ((rawBuf[off + 2].toInt() and 0xFF) shl 16) or
                        (rawBuf[off + 3].toInt() shl 24)
                    outSamples[i] = v / 2147483648.0
                    off += 4
                }
            }
        }
        return framesGot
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
                // True constant-RAM (~40 KB) chunked backward streaming via RandomAccessFile.
                // Safe for arbitrarily long WAV tracks on 4 GB RAM devices (no full-file array).
                val chunk = 1024
                val rawBuf = ByteArray(chunk * header.blockAlign)
                val readBuf = DoubleArray(chunk * ch)
                val outBuf = DoubleArray(chunk * ch)
                var remaining = header.totalFrames
                var written = 0L

                RandomAccessFile(inputWav, "r").use { raf ->
                    WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                        while (remaining > 0L) {
                            if (isCancelled()) throw InterruptedException("Editor op canceled")
                            val take = min(chunk.toLong(), remaining).toInt()
                            val chunkStart = remaining - take
                            val got = decodeFrameChunk(raf, header, chunkStart, take, rawBuf, readBuf)
                            if (got <= 0) break
                            for (f in 0 until got) {
                                val srcFrame = got - 1 - f
                                val sIdx = srcFrame * ch
                                val dIdx = f * ch
                                for (c in 0 until ch) outBuf[dIdx + c] = readBuf[sIdx + c]
                            }
                            writer.writeInterleaved(outBuf, got)
                            remaining -= got
                            written += got
                        }
                    }
                }
                written
            }
        }
    }

    /**
     * Streams two WAV files together using an equal-power crossfade over [crossfadeMs].
     * Both files are streamed at constant RAM cost.
     */
    fun crossfadeJoinWav(
        firstWav: File,
        secondWav: File,
        outputWav: File,
        crossfadeMs: Int = 500,
        isCancelled: () -> Boolean = { false }
    ): Long {
        val h1 = WavCodec.readHeader(firstWav)
        val h2 = WavCodec.readHeader(secondWav)
        val sr = h1.sampleRate
        val ch = max(h1.channels, h2.channels).coerceIn(1, 2)
        val bitDepth = max(h1.bitsPerSample, h2.bitsPerSample).coerceIn(16, 24)
        val fadeFrames = ((sr.toLong() * crossfadeMs.coerceIn(10, 5000)) / 1000L)
            .coerceAtMost(min(h1.totalFrames, h2.totalFrames) / 2L)
            .coerceAtLeast(1L)

        val leadFrames1 = h1.totalFrames - fadeFrames
        val chunk = 1024
        val raw1 = ByteArray(chunk * h1.blockAlign)
        val raw2 = ByteArray(chunk * h2.blockAlign)
        val buf1 = DoubleArray(chunk * h1.channels)
        val buf2 = DoubleArray(chunk * h2.channels)
        val out = DoubleArray(chunk * ch)
        var written = 0L

        RandomAccessFile(firstWav, "r").use { raf1 ->
            RandomAccessFile(secondWav, "r").use { raf2 ->
                WavCodec.StreamingWavWriter(outputWav, sr, ch, bitDepth).use { writer ->
                    // Part 1: non-overlapping head of firstWav
                    var pos1 = 0L
                    while (pos1 < leadFrames1) {
                        if (isCancelled()) throw InterruptedException("Crossfade canceled")
                        val take = min(chunk.toLong(), leadFrames1 - pos1).toInt()
                        val got = decodeFrameChunk(raf1, h1, pos1, take, raw1, buf1)
                        if (got <= 0) break
                        for (f in 0 until got) {
                            for (c in 0 until ch) {
                                val sc = min(c, h1.channels - 1)
                                out[f * ch + c] = buf1[f * h1.channels + sc]
                            }
                        }
                        writer.writeInterleaved(out, got)
                        pos1 += got
                        written += got
                    }
                    // Part 2: equal-power overlap
                    var xPos = 0L
                    while (xPos < fadeFrames) {
                        if (isCancelled()) throw InterruptedException("Crossfade canceled")
                        val take = min(chunk.toLong(), fadeFrames - xPos).toInt()
                        val got1 = decodeFrameChunk(raf1, h1, leadFrames1 + xPos, take, raw1, buf1)
                        val got2 = decodeFrameChunk(raf2, h2, xPos, take, raw2, buf2)
                        val got = min(got1, got2)
                        if (got <= 0) break
                        for (f in 0 until got) {
                            val t = (xPos + f).toDouble() / fadeFrames.toDouble()
                            val g1 = cos(t * PI * 0.5)
                            val g2 = sin(t * PI * 0.5)
                            for (c in 0 until ch) {
                                val s1 = buf1[f * h1.channels + min(c, h1.channels - 1)]
                                val s2 = buf2[f * h2.channels + min(c, h2.channels - 1)]
                                out[f * ch + c] = (s1 * g1 + s2 * g2).coerceIn(-1.0, 1.0)
                            }
                        }
                        writer.writeInterleaved(out, got)
                        xPos += got
                        written += got
                    }
                    // Part 3: tail of secondWav
                    var pos2 = fadeFrames
                    while (pos2 < h2.totalFrames) {
                        if (isCancelled()) throw InterruptedException("Crossfade canceled")
                        val take = min(chunk.toLong(), h2.totalFrames - pos2).toInt()
                        val got = decodeFrameChunk(raf2, h2, pos2, take, raw2, buf2)
                        if (got <= 0) break
                        for (f in 0 until got) {
                            for (c in 0 until ch) {
                                out[f * ch + c] = buf2[f * h2.channels + min(c, h2.channels - 1)]
                            }
                        }
                        writer.writeInterleaved(out, got)
                        pos2 += got
                        written += got
                    }
                }
            }
        }
        return written
    }

    /**
     * Streamed multitrack mixdown engine.
     * Supports arbitrary N tracks with per-track gain dB, pan, mute, solo, and start offset ms
     * while staying within a tiny constant RAM buffer.
     */
    fun mixTracksWav(
        layers: List<MultitrackLayer>,
        outputWav: File,
        sampleRate: Int = 44100,
        bitDepth: Int = 24,
        isCancelled: () -> Boolean = { false }
    ): Long {
        if (layers.isEmpty()) throw IllegalArgumentException("At least one track is required to mix")
        val anySolo = layers.any { it.solo }
        val active = layers.filter { if (anySolo) it.solo && !it.mute else !it.mute }
        if (active.isEmpty()) throw IllegalStateException("All tracks are muted")

        data class OpenLayer(
            val layer: MultitrackLayer,
            val header: WavCodec.WavHeader,
            val raf: RandomAccessFile,
            val gainLin: Double,
            val panL: Double,
            val panR: Double,
            val startFrame: Long,
            val rawBuf: ByteArray,
            val sampleBuf: DoubleArray
        )

        val chunk = 1024
        val opened = mutableListOf<OpenLayer>()
        try {
            var totalOutFrames = 0L
            for (layer in active) {
                val h = WavCodec.readHeader(layer.wavFile)
                val raf = RandomAccessFile(layer.wavFile, "r")
                val gainLin = 10.0.pow(layer.gainDb.coerceIn(-36f, 12f) / 20.0)
                val p = ((layer.pan.coerceIn(-1f, 1f) + 1f) * 0.5) * (PI * 0.5)
                val startFrame = ((layer.startOffsetMs.coerceAtLeast(0L) * sampleRate) / 1000L)
                val ratio = h.sampleRate.toDouble() / sampleRate.toDouble()
                val mappedLen = (h.totalFrames / ratio).toLong().coerceAtLeast(1L)
                totalOutFrames = max(totalOutFrames, startFrame + mappedLen)
                opened.add(
                    OpenLayer(
                        layer = layer,
                        header = h,
                        raf = raf,
                        gainLin = gainLin,
                        panL = cos(p),
                        panR = sin(p),
                        startFrame = startFrame,
                        rawBuf = ByteArray(chunk * h.blockAlign),
                        sampleBuf = DoubleArray(chunk * h.channels)
                    )
                )
            }

            val mixBuf = DoubleArray(chunk * 2)
            var outPos = 0L
            WavCodec.StreamingWavWriter(outputWav, sampleRate, 2, bitDepth.coerceIn(16, 24)).use { writer ->
                while (outPos < totalOutFrames) {
                    if (isCancelled()) throw InterruptedException("Mixdown canceled")
                    val take = min(chunk.toLong(), totalOutFrames - outPos).toInt()
                    java.util.Arrays.fill(mixBuf, 0, take * 2, 0.0)
                    for (ol in opened) {
                        val relStart = outPos - ol.startFrame
                        val relEnd = relStart + take
                        if (relEnd <= 0L || relStart >= ol.header.totalFrames) continue
                        val dstFrom = if (relStart < 0L) (-relStart).toInt() else 0
                        val srcStart = max(0L, relStart)
                        val count = min((take - dstFrom).toLong(), ol.header.totalFrames - srcStart).toInt()
                        if (count <= 0) continue
                        val got = decodeFrameChunk(ol.raf, ol.header, srcStart, count, ol.rawBuf, ol.sampleBuf)
                        val ch = ol.header.channels
                        for (f in 0 until got) {
                            val lIn = ol.sampleBuf[f * ch] * ol.gainLin
                            val rIn = (if (ch >= 2) ol.sampleBuf[f * ch + 1] else ol.sampleBuf[f * ch]) * ol.gainLin
                            val dIdx = (dstFrom + f) * 2
                            mixBuf[dIdx] += lIn * ol.panL
                            mixBuf[dIdx + 1] += rIn * ol.panR
                        }
                    }
                    // Gentle soft-clip limiter ceiling to prevent harsh digital wrap on summed layers
                    val n = take * 2
                    for (i in 0 until n) {
                        val v = mixBuf[i]
                        mixBuf[i] = if (abs(v) > 0.92) tanh(v).coerceIn(-0.98, 0.98) else v
                    }
                    writer.writeInterleaved(mixBuf, take)
                    outPos += take
                }
            }
            return totalOutFrames
        } finally {
            opened.forEach {
                try {
                    it.raf.close()
                } catch (_: Exception) {
                }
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
