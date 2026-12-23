package com.example.core.fingerprint

import android.util.Base64
import com.example.core.audio.WavCodec
import com.example.core.dsp.FftProcessor
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class ChromaprintResult(
    val algorithm: String,
    val encodedFingerprint: String,
    val rawSubfingerprints: IntArray,
    val durationSeconds: Int,
    val frameCount: Int,
    val sampleRateUsed: Int,
    val isNativeLibChromaprint: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChromaprintResult) return false
        return algorithm == other.algorithm &&
            encodedFingerprint == other.encodedFingerprint &&
            rawSubfingerprints.contentEquals(other.rawSubfingerprints) &&
            durationSeconds == other.durationSeconds &&
            frameCount == other.frameCount &&
            sampleRateUsed == other.sampleRateUsed &&
            isNativeLibChromaprint == other.isNativeLibChromaprint
    }

    override fun hashCode(): Int {
        var result = algorithm.hashCode()
        result = 31 * result + encodedFingerprint.hashCode()
        result = 31 * result + rawSubfingerprints.contentHashCode()
        result = 31 * result + durationSeconds
        result = 31 * result + frameCount
        result = 31 * result + sampleRateUsed
        result = 31 * result + isNativeLibChromaprint.hashCode()
        return result
    }
}

/**
 * Embedded pure-Kotlin Chromaprint FP1-style acoustic fingerprinting engine.
 *
 * Characteristics:
 * - Zero NDK/JNI dependency -> runs offline on all Android ABIs (arm64-v8a, armeabi-v7a, x86_64) and JVM.
 * - Uses canonical Chromaprint geometry: 11,025 Hz mono, 4096-pt Hann FFT, 1365-sample hop,
 *   12-bin pitch-class chroma energy, 16-frame rolling integral image, 16 Haar-like filters,
 *   2-bit Gray-coded quantization -> 32-bit subfingerprints.
 * - Encodes/decodes compact XOR-delta base64url strings compatible with Chromaprint FP1 bit packing.
 *
 * Honesty note: This is a clean-room pure-Kotlin implementation (`Chromaprint-FP1-Kotlin`), NOT
 * the native C++ `libchromaprint.so` / `fpcalc` binary. Live AcoustID server match rates against
 * upstream `libchromaprint` signatures should be validated before relying on remote lookups.
 */
object ChromaprintPureEngine {

    const val ALGORITHM_ID = "Chromaprint-FP1-Kotlin"
    const val CHROMA_ALG_BYTE = 1
    const val TARGET_SAMPLE_RATE = 11025
    const val FRAME_SIZE = 4096
    const val FRAME_HOP = 1365 // ~123.8 ms (4096 - 2731 overlap)
    const val NUM_CHROMA_BINS = 12
    const val FILTER_WINDOW_FRAMES = 16
    private const val MIN_FREQ_HZ = 28.0
    private const val MAX_FREQ_HZ = 3520.0
    private const val MAX_DURATION_SECONDS = 120.0 // Memory-bounded cap for 4 GB RAM devices

    private data class ChromaFilter(
        val type: Int,
        val y: Int,
        val height: Int,
        val width: Int
    )

    // 16 balanced Haar-like time-frequency filter kernels across the 12x16 chroma window
    private val FILTERS: List<ChromaFilter> = listOf(
        ChromaFilter(0, 4, 3, 15),
        ChromaFilter(1, 0, 6, 15),
        ChromaFilter(2, 2, 4, 15),
        ChromaFilter(3, 5, 4, 15),
        ChromaFilter(4, 1, 3, 15),
        ChromaFilter(5, 6, 3, 15),
        ChromaFilter(0, 8, 3, 15),
        ChromaFilter(1, 3, 6, 15),
        ChromaFilter(2, 0, 8, 12),
        ChromaFilter(3, 2, 6, 12),
        ChromaFilter(4, 4, 6, 12),
        ChromaFilter(5, 0, 12, 8),
        ChromaFilter(0, 1, 5, 10),
        ChromaFilter(1, 5, 5, 10),
        ChromaFilter(2, 3, 6, 10),
        ChromaFilter(3, 1, 8, 10)
    )

    private val HANN_WINDOW = DoubleArray(FRAME_SIZE) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / (FRAME_SIZE - 1)))
    }

    private val BIN_TO_CHROMA: IntArray by lazy {
        val bins = FRAME_SIZE / 2
        IntArray(bins) { k ->
            val freq = k.toDouble() * TARGET_SAMPLE_RATE.toDouble() / FRAME_SIZE.toDouble()
            if (freq < MIN_FREQ_HZ || freq > MAX_FREQ_HZ) -1
            else {
                // C0 reference = 16.3516 Hz
                val oct = log2(freq / 16.3516)
                val note = floor(12.0 * oct + 0.5).toInt()
                ((note % NUM_CHROMA_BINS) + NUM_CHROMA_BINS) % NUM_CHROMA_BINS
            }
        }
    }

    private val QUANT_THRESHOLDS = doubleArrayOf(-0.25, 0.0, 0.25)

    // Gray codes: 0->0 (00), 1->1 (01), 2->3 (11), 3->2 (10)
    private val GRAY_CODE = intArrayOf(0, 1, 3, 2)

    fun fingerprintWav(
        wavFile: File,
        maxSeconds: Double = MAX_DURATION_SECONDS,
        isCancelled: () -> Boolean = { false }
    ): ChromaprintResult {
        val header = WavCodec.readHeader(wavFile)
        val durationSec = ((header.durationMs + 500L) / 1000L).toInt().coerceAtLeast(1)
        val mono11k = resampleWavToMono11k(wavFile, maxSeconds, isCancelled)
        if (mono11k.size < FRAME_SIZE) {
            return ChromaprintResult(
                algorithm = ALGORITHM_ID,
                encodedFingerprint = encodeSubfingerprints(IntArray(0)),
                rawSubfingerprints = IntArray(0),
                durationSeconds = durationSec,
                frameCount = 0,
                sampleRateUsed = TARGET_SAMPLE_RATE
            )
        }

        val chromaFrames = extractChromaFrames(mono11k, isCancelled)
        val subfps = computeSubfingerprints(chromaFrames)
        val encoded = encodeSubfingerprints(subfps)

        return ChromaprintResult(
            algorithm = ALGORITHM_ID,
            encodedFingerprint = encoded,
            rawSubfingerprints = subfps,
            durationSeconds = durationSec,
            frameCount = chromaFrames.size,
            sampleRateUsed = TARGET_SAMPLE_RATE
        )
    }

    /**
     * Compares two raw subfingerprint arrays using aligned Hamming similarity (0.0..1.0).
     * Tolerates small alignment shifts (e.g., encoder pre-skip / trim differences).
     */
    fun compareSubfingerprints(a: IntArray, b: IntArray, maxShiftFrames: Int = 8): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val maxShift = maxShiftFrames.coerceIn(0, 32)
        var best = 0.0
        for (shift in -maxShift..maxShift) {
            val startA = if (shift < 0) -shift else 0
            val startB = if (shift > 0) shift else 0
            val count = min(a.size - startA, b.size - startB)
            if (count <= 0) continue
            var matchingBits = 0L
            for (i in 0 until count) {
                val x = a[startA + i] xor b[startB + i]
                matchingBits += (32 - Integer.bitCount(x))
            }
            val score = matchingBits.toDouble() / (count.toDouble() * 32.0)
            if (score > best) best = score
        }
        return best.coerceIn(0.0, 1.0)
    }

    fun compareEncodedFingerprints(fpA: String, fpB: String, maxShiftFrames: Int = 8): Double {
        val a = decodeSubfingerprints(fpA)
        val b = decodeSubfingerprints(fpB)
        return compareSubfingerprints(a, b, maxShiftFrames)
    }

    /**
     * Compact Chromaprint FP1-style XOR-delta bit-packed base64url encoder.
     */
    fun encodeSubfingerprints(subfingerprints: IntArray): String {
        val out = ByteArrayOutputStream()
        out.write(CHROMA_ALG_BYTE and 0xFF)
        val len = subfingerprints.size.coerceAtMost(0xFFFFFF)
        out.write((len ushr 16) and 0xFF)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)

        val normalBits = BitWriter()
        val exceptionBits = BitWriter()
        var prev = 0
        for (i in 0 until len) {
            val curr = subfingerprints[i]
            val xorVal = curr xor prev
            prev = curr
            var lastBit = 0
            for (bit in 0 until 32) {
                if (((xorVal ushr bit) and 1) != 0) {
                    val delta = bit - lastBit + 1
                    lastBit = bit
                    if (delta >= 7) {
                        normalBits.writeBits(7, 3)
                        exceptionBits.writeBits((delta - 7).coerceAtMost(31), 5)
                    } else {
                        normalBits.writeBits(delta, 3)
                    }
                }
            }
            normalBits.writeBits(0, 3) // end of frame marker
        }
        out.write(normalBits.toByteArray())
        out.write(exceptionBits.toByteArray())

        return try {
            Base64.encodeToString(out.toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        } catch (_: Throwable) {
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        }
    }

    /**
     * Decodes a compact string emitted by [encodeSubfingerprints] back into 32-bit subfingerprints.
     */
    fun decodeSubfingerprints(encoded: String): IntArray {
        val clean = encoded.trim()
        if (clean.isEmpty()) return IntArray(0)
        val bytes = try {
            Base64.decode(clean, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        } catch (_: Throwable) {
            try {
                java.util.Base64.getUrlDecoder().decode(clean)
            } catch (_: Throwable) {
                return IntArray(0)
            }
        }
        if (bytes.size < 4) return IntArray(0)
        val len = ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
        if (len <= 0 || len > 100_000) return IntArray(0)

        val payload = bytes.copyOfRange(4, bytes.size)
        val reader = BitReader(payload)
        // First pass: count how many normal codes == 7 so we locate exception stream start
        val normalCodes = ArrayList<Int>(len * 6)
        var framesSeen = 0
        var exceptionCount = 0
        while (framesSeen < len && reader.hasBits(3)) {
            val code = reader.readBits(3)
            normalCodes.add(code)
            if (code == 0) {
                framesSeen++
            } else if (code == 7) {
                exceptionCount++
            }
        }
        val excStartByte = (reader.bitsConsumed + 7) / 8
        val excReader = BitReader(payload, excStartByte)

        val result = IntArray(len)
        var prev = 0
        var frameIdx = 0
        var curXor = 0
        var lastBit = 0
        for (code in normalCodes) {
            if (frameIdx >= len) break
            if (code == 0) {
                val val32 = prev xor curXor
                result[frameIdx++] = val32
                prev = val32
                curXor = 0
                lastBit = 0
            } else {
                val delta = if (code == 7) {
                    val extra = if (excReader.hasBits(5)) excReader.readBits(5) else 0
                    7 + extra
                } else {
                    code
                }
                val bit = lastBit + delta - 1
                lastBit = bit
                if (bit in 0..31) {
                    curXor = curXor or (1 shl bit)
                }
            }
        }
        return if (frameIdx == len) result else result.copyOf(frameIdx)
    }

    private fun extractChromaFrames(
        samples: DoubleArray,
        isCancelled: () -> Boolean
    ): List<DoubleArray> {
        val frames = ArrayList<DoubleArray>((samples.size / FRAME_HOP).coerceAtLeast(1))
        val windowed = DoubleArray(FRAME_SIZE)
        var offset = 0
        while (offset + FRAME_SIZE <= samples.size) {
            if (isCancelled()) throw InterruptedException("Chromaprint extraction cancelled")
            for (i in 0 until FRAME_SIZE) {
                windowed[i] = samples[offset + i] * HANN_WINDOW[i]
            }
            val mag = FftProcessor.magnitudeSpectrum(windowed)
            val chroma = DoubleArray(NUM_CHROMA_BINS)
            val limit = min(mag.size, BIN_TO_CHROMA.size)
            for (k in 1 until limit) {
                val c = BIN_TO_CHROMA[k]
                if (c >= 0) {
                    val energy = mag[k] * mag[k]
                    if (energy.isFinite()) chroma[c] += energy
                }
            }
            // L2 normalization for gain/volume invariance
            var normSq = 0.0
            for (v in chroma) normSq += v * v
            val norm = sqrt(normSq)
            if (norm > 1e-12) {
                for (i in 0 until NUM_CHROMA_BINS) chroma[i] /= norm
            }
            frames.add(chroma)
            offset += FRAME_HOP
        }
        return frames
    }

    private fun computeSubfingerprints(chromaFrames: List<DoubleArray>): IntArray {
        if (chromaFrames.size < FILTER_WINDOW_FRAMES) {
            if (chromaFrames.isEmpty()) return IntArray(0)
            // Single short-audio subfingerprint so short clips still produce a deterministic fingerprint
            val padded = ArrayList<DoubleArray>(FILTER_WINDOW_FRAMES)
            for (i in 0 until FILTER_WINDOW_FRAMES) {
                padded.add(chromaFrames[i % chromaFrames.size])
            }
            return intArrayOf(hashWindow(padded, 0))
        }
        val count = chromaFrames.size - FILTER_WINDOW_FRAMES + 1
        val out = IntArray(count)
        for (start in 0 until count) {
            out[start] = hashWindow(chromaFrames, start)
        }
        return out
    }

    private fun hashWindow(frames: List<DoubleArray>, startIdx: Int): Int {
        // Build 12x16 integral image for O(1) Haar-like rectangle energy sums
        val rows = NUM_CHROMA_BINS + 1
        val cols = FILTER_WINDOW_FRAMES + 1
        val sat = Array(rows) { DoubleArray(cols) }
        for (y in 0 until NUM_CHROMA_BINS) {
            for (x in 0 until FILTER_WINDOW_FRAMES) {
                val v = frames[startIdx + x][y]
                sat[y + 1][x + 1] = v + sat[y][x + 1] + sat[y + 1][x] - sat[y][x]
            }
        }
        fun rectSum(y0: Int, x0: Int, h: Int, w: Int): Double {
            val ry0 = y0.coerceIn(0, NUM_CHROMA_BINS)
            val rx0 = x0.coerceIn(0, FILTER_WINDOW_FRAMES)
            val ry1 = (y0 + h).coerceIn(ry0, NUM_CHROMA_BINS)
            val rx1 = (x0 + w).coerceIn(rx0, FILTER_WINDOW_FRAMES)
            return sat[ry1][rx1] - sat[ry0][rx1] - sat[ry1][rx0] + sat[ry0][rx0]
        }

        var packed = 0
        for ((idx, f) in FILTERS.withIndex()) {
            val y = f.y.coerceIn(0, NUM_CHROMA_BINS - 1)
            val h = f.height.coerceIn(1, NUM_CHROMA_BINS - y)
            val w = f.width.coerceIn(1, FILTER_WINDOW_FRAMES)
            val x = (FILTER_WINDOW_FRAMES - w) / 2
            val (a, b) = when (f.type) {
                0 -> rectSum(y, x, h, w) to 0.0
                1 -> {
                    val h2 = (h / 2).coerceAtLeast(1)
                    rectSum(y + h2, x, h - h2, w) to rectSum(y, x, h2, w)
                }
                2 -> {
                    val w2 = (w / 2).coerceAtLeast(1)
                    rectSum(y, x + w2, h, w - w2) to rectSum(y, x, h, w2)
                }
                3 -> {
                    val w2 = (w / 2).coerceAtLeast(1)
                    val h2 = (h / 2).coerceAtLeast(1)
                    (rectSum(y, x, h2, w2) + rectSum(y + h2, x + w2, h - h2, w - w2)) to
                        (rectSum(y, x + w2, h2, w - w2) + rectSum(y + h2, x, h - h2, w2))
                }
                4 -> {
                    val h3 = (h / 3).coerceAtLeast(1)
                    val rest = (h - 2 * h3).coerceAtLeast(1)
                    rectSum(y + h3, x, rest, w) to (rectSum(y, x, h3, w) + rectSum(y + h3 + rest, x, (h - h3 - rest).coerceAtLeast(0), w))
                }
                else -> {
                    val w3 = (w / 3).coerceAtLeast(1)
                    val rest = (w - 2 * w3).coerceAtLeast(1)
                    rectSum(y, x + w3, h, rest) to (rectSum(y, x, h, w3) + rectSum(y, x + w3 + rest, h, (w - w3 - rest).coerceAtLeast(0)))
                }
            }
            val value = if (f.type == 0) {
                val total = rectSum(0, 0, NUM_CHROMA_BINS, FILTER_WINDOW_FRAMES)
                val norm = (a - total * (h.toDouble() / NUM_CHROMA_BINS.toDouble())) / (abs(total) + 1e-6)
                norm
            } else {
                val denom = abs(a) + abs(b) + 1e-6
                (a - b) / denom
            }
            // Log-compressed difference quantized into 2-bit Gray code
            val q = when {
                value < QUANT_THRESHOLDS[0] -> 0
                value < QUANT_THRESHOLDS[1] -> 1
                value < QUANT_THRESHOLDS[2] -> 2
                else -> 3
            }
            val g = GRAY_CODE[q]
            packed = packed or ((g and 0x3) shl (idx * 2))
        }
        return packed
    }

    private fun resampleWavToMono11k(
        wavFile: File,
        maxSeconds: Double,
        isCancelled: () -> Boolean
    ): DoubleArray {
        val header = WavCodec.readHeader(wavFile)
        val srcSr = header.sampleRate.toDouble().coerceAtLeast(1.0)
        val ch = header.channels.coerceAtLeast(1)
        val maxSrcFrames = min(header.totalFrames, (maxSeconds * srcSr).toLong()).coerceAtLeast(1L)
        val ratio = srcSr / TARGET_SAMPLE_RATE.toDouble()
        val outLen = ceil(maxSrcFrames / ratio).toInt().coerceAtLeast(1)
        val out = DoubleArray(outLen)

        val useLp = ratio > 1.03
        val fc = (TARGET_SAMPLE_RATE * 0.42).coerceAtMost(srcSr * 0.45)
        val lp1 = if (useLp) LowPassBiquad(srcSr, fc, 0.5411961) else null
        val lp2 = if (useLp) LowPassBiquad(srcSr, fc, 1.3065630) else null

        var prev = 0.0
        var curr = 0.0
        var hasPrev = false
        var outIdx = 0
        var globalFrame = 0L

        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { _, data, framesRead, _ ->
            if (isCancelled()) throw InterruptedException("Chromaprint resampling cancelled")
            for (f in 0 until framesRead) {
                if (globalFrame >= maxSrcFrames || outIdx >= outLen) return@streamFrames false
                var mono = 0.0
                val base = f * ch
                for (c in 0 until ch) mono += data[base + c]
                mono /= ch.toDouble()
                val filtered = if (useLp && lp1 != null && lp2 != null) lp2.process(lp1.process(mono)) else mono
                prev = if (hasPrev) curr else filtered
                curr = filtered
                hasPrev = true

                while (outIdx < outLen) {
                    val srcPos = outIdx * ratio
                    if (srcPos > globalFrame.toDouble()) break
                    val frac = if (globalFrame > 0L) (srcPos - (globalFrame - 1L)).coerceIn(0.0, 1.0) else 1.0
                    val sample = prev + (curr - prev) * frac
                    out[outIdx++] = if (sample.isFinite()) sample.coerceIn(-1.0, 1.0) else 0.0
                }
                globalFrame++
            }
            true
        }
        while (outIdx < outLen) {
            out[outIdx++] = if (curr.isFinite()) curr.coerceIn(-1.0, 1.0) else 0.0
        }
        return out
    }

    private class LowPassBiquad(sampleRate: Double, cutoffHz: Double, q: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var z1 = 0.0
        private var z2 = 0.0

        init {
            val w0 = 2.0 * PI * (cutoffHz / sampleRate).coerceIn(0.0005, 0.48)
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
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

    private class BitWriter {
        private val buf = ByteArrayOutputStream()
        private var acc = 0
        private var bitsInAcc = 0

        fun writeBits(value: Int, count: Int) {
            for (i in 0 until count) {
                val bit = (value ushr i) and 1
                acc = acc or (bit shl bitsInAcc)
                bitsInAcc++
                if (bitsInAcc == 8) {
                    buf.write(acc)
                    acc = 0
                    bitsInAcc = 0
                }
            }
        }

        fun toByteArray(): ByteArray {
            if (bitsInAcc > 0) {
                buf.write(acc)
                acc = 0
                bitsInAcc = 0
            }
            return buf.toByteArray()
        }
    }

    private class BitReader(private val data: ByteArray, startByte: Int = 0) {
        private var bitPos = startByte * 8
        val bitsConsumed: Int get() = bitPos - 0

        fun hasBits(count: Int): Boolean = bitPos + count <= data.size * 8

        fun readBits(count: Int): Int {
            var out = 0
            for (i in 0 until count) {
                val byteIdx = bitPos ushr 3
                val bitIdx = bitPos and 7
                if (byteIdx < data.size) {
                    val bit = (data[byteIdx].toInt() ushr bitIdx) and 1
                    out = out or (bit shl i)
                }
                bitPos++
            }
            return out
        }
    }
}
