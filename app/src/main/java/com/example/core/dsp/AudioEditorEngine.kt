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
    TRIM("Couper la sélection"),
    SILENCE_SELECTION("Rendre muet"),
    FADE_IN_OUT("Fondu E/S"),
    REVERSE("Inverser"),
    NORMALIZE("Normaliser (-1 dBFS)"),
    GAIN("Régler le gain"),
    SPLIT_EXPORT("Scinder (segment)")
}

data class EditorStepRecord(
    val op: EditorOpType,
    val startFraction: Float,
    val endFraction: Float,
    val paramDb: Float = 0f,
    val fadeMs: Int = 500,
    val timestamp: Long = System.currentTimeMillis()
)

data class LabeledWaveformMarker(
    val fraction: Float,
    val label: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class EditorProjectSnapshot(
    val trackName: String,
    val startFraction: Float = 0f,
    val endFraction: Float = 1f,
    val markers: List<Float> = emptyList(),
    val history: List<EditorStepRecord> = emptyList(),
    val labeledMarkers: List<LabeledWaveformMarker> = emptyList()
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
     * Streamed multitrack mixdown engine with true continuous Sample-Rate Conversion (SRC).
     *
     * Every layer maintains its own sliding source window and exact fractional phase ratio
     * (sourceSampleRate / outputSampleRate) so mixing 44.1 kHz, 48 kHz, 22.05 kHz, or 96 kHz
     * tracks simultaneously yields accurate pitch, duration, alignment, and seamless chunk boundaries
     * while staying within a small constant RAM footprint (~48 KB per track).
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

        class OpenResamplingLayer(
            val header: WavCodec.WavHeader,
            val raf: RandomAccessFile,
            val gainLin: Double,
            val panL: Double,
            val panR: Double,
            val startOutFrame: Long,
            val mappedOutFrames: Long,
            val stepRatio: Double,
            val windowFrames: Int = 2048
        ) {
            val rawBuf = ByteArray(windowFrames * header.blockAlign)
            val sampleBuf = DoubleArray(windowFrames * header.channels)
            var winStartFrame = -1L
            var winValidFrames = 0
            // Band-limited windowed-sinc kernel half-width (anti-aliasing for downsampling)
            val halfTaps = if (stepRatio > 1.02) min(16, max(8, kotlin.math.ceil(4.0 * stepRatio).toInt())) else 4
            val cutoff = if (stepRatio > 1.02) (0.90 / stepRatio) else 1.0

            private fun ensureWindowCovers(iStart: Long, iEnd: Long): Boolean {
                if (winStartFrame >= 0L && iStart >= winStartFrame && iEnd < winStartFrame + winValidFrames) {
                    return true
                }
                val newStart = iStart.coerceIn(0L, max(0L, header.totalFrames - 1L))
                val got = decodeFrameChunk(raf, header, newStart, windowFrames, rawBuf, sampleBuf)
                winStartFrame = newStart
                winValidFrames = got
                return got > 0
            }

            /** Zero-allocation stereo resampled frame writer into [outLr] (`outLr[0] = L, outLr[1] = R`). */
            fun sampleStereoInto(relOutFrame: Long, outLr: DoubleArray) {
                val srcPos = relOutFrame.toDouble() * stepRatio
                val lastFrame = max(0L, header.totalFrames - 1L)
                val center = kotlin.math.floor(srcPos).toLong()
                val ch = header.channels

                if (kotlin.math.abs(stepRatio - 1.0) < 1e-6) {
                    val idx = center.coerceIn(0L, lastFrame)
                    if (!ensureWindowCovers(idx, idx)) {
                        outLr[0] = 0.0; outLr[1] = 0.0; return
                    }
                    val r = (idx - winStartFrame).toInt().coerceIn(0, max(0, winValidFrames - 1))
                    val l = sampleBuf[r * ch] * gainLin
                    val rr = (if (ch >= 2) sampleBuf[r * ch + 1] else sampleBuf[r * ch]) * gainLin
                    outLr[0] = l
                    outLr[1] = rr
                    return
                }

                val lo = (center - halfTaps + 1L).coerceAtLeast(0L)
                val hi = (center + halfTaps).coerceAtMost(lastFrame)
                if (!ensureWindowCovers(lo, hi)) {
                    outLr[0] = 0.0; outLr[1] = 0.0; return
                }

                var sumL = 0.0
                var sumR = 0.0
                var wSum = 0.0
                val span = halfTaps.toDouble()
                for (k in lo..hi) {
                    val dx = srcPos - k.toDouble()
                    val sincArg = dx * cutoff
                    val sinc = if (abs(sincArg) < 1e-7) 1.0 else sin(PI * sincArg) / (PI * sincArg)
                    val normWin = (dx / span).coerceIn(-1.0, 1.0)
                    val hann = 0.5 * (1.0 + cos(PI * normWin))
                    val w = sinc * hann
                    val r = (k - winStartFrame).toInt().coerceIn(0, max(0, winValidFrames - 1))
                    val sL = sampleBuf[r * ch]
                    val sR = if (ch >= 2) sampleBuf[r * ch + 1] else sL
                    sumL += sL * w
                    sumR += sR * w
                    wSum += w
                }
                val inv = if (abs(wSum) > 1e-9) (gainLin / wSum) else 0.0
                outLr[0] = sumL * inv
                outLr[1] = sumR * inv
            }

            fun close() {
                try {
                    raf.close()
                } catch (_: Exception) {
                }
            }
        }

        val outSr = sampleRate.coerceIn(8000, 192000)
        val chunk = 1024
        val opened = mutableListOf<OpenResamplingLayer>()
        try {
            var totalOutFrames = 0L
            for (layer in active) {
                val h = WavCodec.readHeader(layer.wavFile)
                if (h.totalFrames <= 0L) continue
                val raf = RandomAccessFile(layer.wavFile, "r")
                val gainLin = 10.0.pow(layer.gainDb.coerceIn(-36f, 12f) / 20.0)
                val p = ((layer.pan.coerceIn(-1f, 1f) + 1f) * 0.5) * (PI * 0.5)
                val startOutFrame = (layer.startOffsetMs.coerceAtLeast(0L) * outSr.toLong()) / 1000L
                val stepRatio = h.sampleRate.toDouble() / outSr.toDouble()
                val mappedOutFrames = kotlin.math.ceil(h.totalFrames.toDouble() / stepRatio).toLong().coerceAtLeast(1L)
                totalOutFrames = max(totalOutFrames, startOutFrame + mappedOutFrames)
                opened.add(
                    OpenResamplingLayer(
                        header = h,
                        raf = raf,
                        gainLin = gainLin,
                        panL = cos(p),
                        panR = sin(p),
                        startOutFrame = startOutFrame,
                        mappedOutFrames = mappedOutFrames,
                        stepRatio = stepRatio
                    )
                )
            }
            if (opened.isEmpty() || totalOutFrames <= 0L) {
                throw IllegalStateException("No playable frames found across selected tracks")
            }

            val mixBuf = DoubleArray(chunk * 2)
            val lrScratch = DoubleArray(2)
            var outPos = 0L
            WavCodec.StreamingWavWriter(outputWav, outSr, 2, bitDepth.coerceIn(16, 24)).use { writer ->
                while (outPos < totalOutFrames) {
                    if (isCancelled()) throw InterruptedException("Mixdown canceled")
                    val take = min(chunk.toLong(), totalOutFrames - outPos).toInt()
                    java.util.Arrays.fill(mixBuf, 0, take * 2, 0.0)
                    for (ol in opened) {
                        val layerEnd = ol.startOutFrame + ol.mappedOutFrames
                        if (outPos + take <= ol.startOutFrame || outPos >= layerEnd) continue
                        val startF = max(0L, ol.startOutFrame - outPos).toInt()
                        val endF = min(take.toLong(), layerEnd - outPos).toInt()
                        for (f in startF until endF) {
                            val relOut = (outPos + f) - ol.startOutFrame
                            ol.sampleStereoInto(relOut, lrScratch)
                            val dIdx = f * 2
                            mixBuf[dIdx] += lrScratch[0] * ol.panL
                            mixBuf[dIdx + 1] += lrScratch[1] * ol.panR
                        }
                    }
                    // Gentle soft-clip ceiling to avoid harsh digital wrap when layers sum hot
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
            opened.forEach { it.close() }
        }
    }

    fun exportProjectJson(snapshot: EditorProjectSnapshot): String {
        val markersArr = JSONArray().apply { snapshot.markers.forEach { put(it.toDouble()) } }
        val labeledArr = JSONArray().apply {
            val resolved = if (snapshot.labeledMarkers.isNotEmpty()) {
                snapshot.labeledMarkers
            } else {
                snapshot.markers.mapIndexed { idx, frac ->
                    LabeledWaveformMarker(frac, "Marqueur ${idx + 1}")
                }
            }
            resolved.forEach { m ->
                put(JSONObject().apply {
                    put("fraction", m.fraction.coerceIn(0f, 1f).toDouble())
                    put("label", m.label.trim().ifBlank { "Marqueur" })
                    put("createdAtMs", m.createdAtMs)
                })
            }
        }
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
            put("labeledMarkers", labeledArr)
            put("history", histArr)
        }.toString(2)
    }

    /**
     * Parses a saved editor project JSON (supports both v1 legacy float markers
     * and v2 named [LabeledWaveformMarker] records).
     */
    fun importProjectJson(rawJson: String): EditorProjectSnapshot? = runCatching {
        val obj = JSONObject(rawJson)
        val trackName = obj.optString("trackName", "sans_titre")
        val startFrac = obj.optDouble("startFraction", 0.0).toFloat().coerceIn(0f, 0.99f)
        val endFrac = obj.optDouble("endFraction", 1.0).toFloat().coerceIn((startFrac + 0.005f).coerceAtMost(1f), 1f)

        val labeledList = mutableListOf<LabeledWaveformMarker>()
        val labeledArr = obj.optJSONArray("labeledMarkers")
        if (labeledArr != null) {
            for (i in 0 until labeledArr.length()) {
                val m = labeledArr.optJSONObject(i) ?: continue
                val f = m.optDouble("fraction", 0.0).toFloat().coerceIn(0f, 1f)
                val lbl = m.optString("label", "Marqueur ${i + 1}").trim().ifBlank { "Marqueur ${i + 1}" }
                val ts = m.optLong("createdAtMs", System.currentTimeMillis())
                labeledList.add(LabeledWaveformMarker(f, lbl, ts))
            }
        }

        val floatMarkers = mutableListOf<Float>()
        val markersArr = obj.optJSONArray("markers")
        if (markersArr != null) {
            for (i in 0 until markersArr.length()) {
                val f = markersArr.optDouble(i, -1.0).toFloat()
                if (f in 0f..1f) floatMarkers.add(f)
            }
        }

        if (labeledList.isEmpty() && floatMarkers.isNotEmpty()) {
            floatMarkers.sorted().forEachIndexed { idx, f ->
                labeledList.add(LabeledWaveformMarker(f, "Marqueur ${idx + 1}"))
            }
        }
        val finalFloatMarkers = if (floatMarkers.isNotEmpty()) {
            floatMarkers.distinct().sorted()
        } else {
            labeledList.map { it.fraction }.distinct().sorted()
        }

        val historyList = mutableListOf<EditorStepRecord>()
        val histArr = obj.optJSONArray("history")
        if (histArr != null) {
            for (i in 0 until histArr.length()) {
                val h = histArr.optJSONObject(i) ?: continue
                val op = runCatching { EditorOpType.valueOf(h.optString("op")) }.getOrNull() ?: continue
                historyList.add(
                    EditorStepRecord(
                        op = op,
                        startFraction = h.optDouble("startFraction", 0.0).toFloat().coerceIn(0f, 1f),
                        endFraction = h.optDouble("endFraction", 1.0).toFloat().coerceIn(0f, 1f),
                        paramDb = h.optDouble("paramDb", 0.0).toFloat(),
                        fadeMs = h.optInt("fadeMs", 500),
                        timestamp = h.optLong("timestamp", System.currentTimeMillis())
                    )
                )
            }
        }

        EditorProjectSnapshot(
            trackName = trackName,
            startFraction = startFrac,
            endFraction = endFrac,
            markers = finalFloatMarkers,
            history = historyList,
            labeledMarkers = labeledList.sortedBy { it.fraction }
        )
    }.getOrNull()
}
