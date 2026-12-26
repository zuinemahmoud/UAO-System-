package com.example.core.dsp

import com.example.core.audio.WavCodec
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Single shared high-quality DSP utility for:
 * - ITU-R BS.775-1 multichannel downmix (3ch..8ch, excluding LFE by default)
 * - ITU-R BS.1770-4 channel loudness weighting (L/R/C = 1.0, LFE = 0.0, surrounds = +1.5 dB)
 * - Constant-RAM Blackman-Harris windowed-sinc sample-rate conversion (up to 384 kHz)
 */
object WindowedSincResampler {

    /** 10^(1.5 / 10) = +1.5 dB power weighting for surround channels per ITU-R BS.1770-4. */
    const val BS1770_SURROUND_WEIGHT = 1.4125375446227544

    private const val INV_SQRT_2 = 0.7071067811865476

    // Blackman-Harris 4-term minimum sidelobe window (~92 dB stopband attenuation)
    private const val A0 = 0.35875
    private const val A1 = 0.48829
    private const val A2 = 0.14128
    private const val A3 = 0.01168

    fun bs1770ChannelWeight(channelIndex: Int, totalChannels: Int): Double = when (totalChannels) {
        1, 2, 3 -> 1.0
        4 -> if (channelIndex >= 2) BS1770_SURROUND_WEIGHT else 1.0
        5 -> if (channelIndex >= 3) BS1770_SURROUND_WEIGHT else 1.0
        6 -> when (channelIndex) {
            0, 1, 2 -> 1.0
            3 -> 0.0 // LFE excluded per BS.1770-4
            else -> BS1770_SURROUND_WEIGHT
        }
        7 -> when (channelIndex) {
            0, 1, 2 -> 1.0
            3 -> 0.0
            else -> BS1770_SURROUND_WEIGHT
        }
        8 -> when (channelIndex) {
            0, 1, 2 -> 1.0
            3 -> 0.0
            else -> BS1770_SURROUND_WEIGHT
        }
        else -> 1.0
    }

    fun downmixToStereo(interleaved: DoubleArray, baseIndex: Int, inChannels: Int): Pair<Double, Double> {
        if (inChannels <= 1) {
            val m = interleaved[baseIndex]
            return m to m
        }
        if (inChannels == 2) {
            return interleaved[baseIndex] to interleaved[baseIndex + 1]
        }
        val l = interleaved[baseIndex]
        val r = interleaved[baseIndex + 1]
        return when (inChannels) {
            3 -> {
                val c = interleaved[baseIndex + 2] * INV_SQRT_2
                val norm = 1.0 / (1.0 + INV_SQRT_2)
                ((l + c) * norm) to ((r + c) * norm)
            }
            4 -> {
                val ls = interleaved[baseIndex + 2] * INV_SQRT_2
                val rs = interleaved[baseIndex + 3] * INV_SQRT_2
                val norm = 1.0 / (1.0 + INV_SQRT_2)
                ((l + ls) * norm) to ((r + rs) * norm)
            }
            5 -> {
                val c = interleaved[baseIndex + 2] * INV_SQRT_2
                val ls = interleaved[baseIndex + 3] * INV_SQRT_2
                val rs = interleaved[baseIndex + 4] * INV_SQRT_2
                val norm = 1.0 / (1.0 + 2.0 * INV_SQRT_2)
                ((l + c + ls) * norm) to ((r + c + rs) * norm)
            }
            6 -> { // 5.1: L, R, C, LFE (excluded), Ls, Rs
                val c = interleaved[baseIndex + 2] * INV_SQRT_2
                val ls = interleaved[baseIndex + 4] * INV_SQRT_2
                val rs = interleaved[baseIndex + 5] * INV_SQRT_2
                val norm = 1.0 / (1.0 + 2.0 * INV_SQRT_2)
                ((l + c + ls) * norm) to ((r + c + rs) * norm)
            }
            7 -> {
                val c = interleaved[baseIndex + 2] * INV_SQRT_2
                val cs = interleaved[baseIndex + 4] * 0.5
                val ls = interleaved[baseIndex + 5] * INV_SQRT_2
                val rs = interleaved[baseIndex + 6] * INV_SQRT_2
                val norm = 1.0 / (1.0 + 2.0 * INV_SQRT_2 + 0.5)
                ((l + c + cs + ls) * norm) to ((r + c + cs + rs) * norm)
            }
            8 -> { // 7.1: L, R, C, LFE (excluded), Bl, Br, Sl, Sr
                val c = interleaved[baseIndex + 2] * INV_SQRT_2
                val bl = interleaved[baseIndex + 4] * INV_SQRT_2
                val br = interleaved[baseIndex + 5] * INV_SQRT_2
                val sl = interleaved[baseIndex + 6] * INV_SQRT_2
                val sr = interleaved[baseIndex + 7] * INV_SQRT_2
                val norm = 1.0 / (1.0 + 3.0 * INV_SQRT_2)
                ((l + c + bl + sl) * norm) to ((r + c + br + sr) * norm)
            }
            else -> {
                var sumL = l
                var sumR = r
                for (ch in 2 until inChannels) {
                    val v = interleaved[baseIndex + ch] * INV_SQRT_2
                    if (ch % 2 == 0) sumL += v else sumR += v
                }
                val perSide = 1.0 + ((inChannels - 2) * 0.5) * INV_SQRT_2
                (sumL / perSide) to (sumR / perSide)
            }
        }
    }

    fun downmixToMono(interleaved: DoubleArray, baseIndex: Int, inChannels: Int): Double {
        if (inChannels <= 1) return interleaved[baseIndex]
        val (l, r) = downmixToStereo(interleaved, baseIndex, inChannels)
        return (l + r) * 0.5
    }

    fun resampleWavStreaming(
        wavFile: File,
        header: WavCodec.WavHeader,
        targetSampleRate: Int,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {},
        onSample: (left: Double, right: Double) -> Unit
    ) {
        val inSr = header.sampleRate
        val inCh = header.channels
        val stepRatio = inSr.toDouble() / targetSampleRate.toDouble()
        val outFrames = ceil(header.totalFrames.toDouble() / stepRatio).toLong().coerceAtLeast(1L)
        val lastFrame = (header.totalFrames - 1L).coerceAtLeast(0L)

        val halfTaps = if (stepRatio > 1.01) {
            min(40, max(14, ceil(8.0 * stepRatio).toInt()))
        } else {
            12
        }
        val cutoff = if (stepRatio > 1.01) (0.90 / stepRatio) else 0.98
        val span = halfTaps.toDouble()
        val windowFrames = max(4096, halfTaps * 8)
        val rawBuf = ByteArray(windowFrames * header.blockAlign)
        val sampleBuf = DoubleArray(windowFrames * inCh)
        var winStart = -1L
        var winValid = 0

        RandomAccessFile(wavFile, "r").use { raf ->
            fun ensureWindow(lo: Long, hi: Long): Boolean {
                if (winStart >= 0L && lo >= winStart && hi < winStart + winValid) return true
                val newStart = lo.coerceIn(0L, lastFrame)
                val toRead = min(windowFrames.toLong(), header.totalFrames - newStart).toInt().coerceAtLeast(0)
                if (toRead <= 0) return false
                val got = AudioEditorEngine.decodeFrameChunk(raf, header, newStart, toRead, rawBuf, sampleBuf)
                winStart = newStart
                winValid = got
                return got > 0
            }

            for (outIdx in 0L until outFrames) {
                if ((outIdx and 1023L) == 0L) {
                    if (isCancelled()) throw InterruptedException("Resampling canceled")
                    onProgress((outIdx.toFloat() / outFrames.toFloat()).coerceIn(0f, 1f))
                }
                val srcPos = outIdx.toDouble() * stepRatio
                val center = floor(srcPos).toLong()
                val lo = (center - halfTaps + 1L).coerceAtLeast(0L)
                val hi = (center + halfTaps).coerceAtMost(lastFrame)
                if (!ensureWindow(lo, hi)) break

                var sumL = 0.0
                var sumR = 0.0
                var wSum = 0.0
                for (k in lo..hi) {
                    val dx = srcPos - k.toDouble()
                    val sincArg = dx * cutoff
                    val sinc = if (abs(sincArg) < 1e-8) 1.0 else sin(PI * sincArg) / (PI * sincArg)
                    val u = ((dx + span) / (2.0 * span)).coerceIn(0.0, 1.0)
                    val win = A0 - A1 * cos(2.0 * PI * u) + A2 * cos(4.0 * PI * u) - A3 * cos(6.0 * PI * u)
                    val w = sinc * win
                    val rIdx = (k - winStart).toInt().coerceIn(0, (winValid - 1).coerceAtLeast(0))
                    val (sL, sR) = downmixToStereo(sampleBuf, rIdx * inCh, inCh)
                    sumL += sL * w
                    sumR += sR * w
                    wSum += w
                }
                val inv = if (abs(wSum) > 1e-9) 1.0 / wSum else 0.0
                onSample(
                    (sumL * inv).coerceIn(-1.0, 1.0),
                    (sumR * inv).coerceIn(-1.0, 1.0)
                )
            }
        }
    }
}
