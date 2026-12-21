package com.example.core.live

import com.example.core.dsp.FftProcessor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Lightweight, preallocated, real-time FFT spectrum analyzer reusing [FftProcessor.fft].
 * - Hann window table precomputed once
 * - Logarithmic frequency bands (30 Hz .. min(18 kHz, Nyquist))
 * - Temporal EMA smoothing
 * - Peak Hold markers with gentle decay
 * - Zero heap allocations during `analyze()`.
 */
class LiveFftAnalyzer(
    val fftSize: Int = 1024,
    val bandCount: Int = 24
) {
    init {
        require(fftSize > 0 && (fftSize and (fftSize - 1)) == 0) { "fftSize must be power of two" }
        require(bandCount in 8..64) { "bandCount must be 8..64" }
    }

    private val hann = DoubleArray(fftSize) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1).coerceAtLeast(1)))
    }
    private val real = DoubleArray(fftSize)
    private val imag = DoubleArray(fftSize)
    private val mag = DoubleArray(fftSize / 2)

    val bandsNormalized = FloatArray(bandCount)
    val peakHoldNormalized = FloatArray(bandCount)

    /**
     * Analyzes [window] (length >= [fftSize] or zero-padded) at [sampleRate] Hz.
     * Updates [bandsNormalized] (0..1 dB-scaled from -72 dBFS to 0 dBFS) and [peakHoldNormalized].
     */
    fun analyze(
        window: FloatArray,
        sampleRate: Int,
        smoothing: Float = 0.65f,
        peakDecay: Float = 0.018f
    ) {
        val sr = sampleRate.coerceIn(8000, 192000).toDouble()
        val copyCount = minOf(window.size, fftSize)
        for (i in 0 until copyCount) {
            val s = window[i]
            real[i] = (if (s.isFinite()) s.toDouble() else 0.0) * hann[i]
            imag[i] = 0.0
        }
        for (i in copyCount until fftSize) {
            real[i] = 0.0
            imag[i] = 0.0
        }

        FftProcessor.fft(real, imag)

        val half = fftSize / 2
        val norm = 2.0 / fftSize.toDouble()
        for (i in 0 until half) {
            mag[i] = hypot(real[i], imag[i]) * norm
        }

        val minHz = 30.0
        val maxHz = minOf(18000.0, sr * 0.48)
        val hzPerBin = sr / fftSize.toDouble()
        val ratio = (maxHz / minHz).pow(1.0 / bandCount.toDouble())

        var loHz = minHz
        val alpha = smoothing.coerceIn(0f, 0.95f)
        for (b in 0 until bandCount) {
            val hiHz = loHz * ratio
            val binLo = max(1, (loHz / hzPerBin).toInt()).coerceAtMost(half - 1)
            val binHi = max(binLo, (hiHz / hzPerBin).toInt()).coerceAtMost(half - 1)
            var peakMag = 0.0
            for (k in binLo..binHi) {
                if (mag[k] > peakMag) peakMag = mag[k]
            }
            val db = 20.0 * log10(max(1e-5, peakMag))
            // Map [-72 dBFS .. 0 dBFS] -> [0..1]
            val target = ((db + 72.0) / 72.0).coerceIn(0.0, 1.0).toFloat()
            val smoothed = bandsNormalized[b] * alpha + target * (1f - alpha)
            bandsNormalized[b] = smoothed
            peakHoldNormalized[b] = if (smoothed >= peakHoldNormalized[b]) {
                smoothed
            } else {
                (peakHoldNormalized[b] - peakDecay).coerceAtLeast(smoothed)
            }
            loHz = hiHz
        }
    }

    fun reset() {
        bandsNormalized.fill(0f)
        peakHoldNormalized.fill(0f)
    }
}
