package com.example.core.dsp

import kotlin.math.*

/**
 * Iterative Radix-2 Cooley-Tukey FFT processor with Hann windowing and
 * 10-band octave spectrum extraction (31.5 Hz to 16 kHz).
 */
object FftProcessor {

    val OCTAVE_CENTERS_HZ = doubleArrayOf(
        31.5, 63.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
    )

    val OCTAVE_LABELS = listOf("31", "63", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        require(n > 0 && (n and (n - 1)) == 0) { "FFT size must be power of two" }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        // Butterfly passes
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    val nextWI = wR * wLenI + wI * wLenR
                    wR = nextWR
                    wI = nextWI
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Inverse Radix-2 FFT normalizing by N. Reuses [fft] via complex conjugation.
     */
    fun ifft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        for (i in 0 until n) imag[i] = -imag[i]
        fft(real, imag)
        val invN = 1.0 / n.toDouble()
        for (i in 0 until n) {
            real[i] *= invN
            imag[i] = -imag[i] * invN
        }
    }

    /**
     * Computes power magnitudes [0..N/2] for a Hann-windowed real frame.
     */
    fun magnitudeSpectrum(frame: DoubleArray): DoubleArray {
        val n = frame.size
        val real = DoubleArray(n)
        val imag = DoubleArray(n)
        val denom = (n - 1).coerceAtLeast(1).toDouble()
        for (i in 0 until n) {
            val window = 0.5 * (1.0 - cos(2.0 * PI * i / denom))
            real[i] = frame[i] * window
        }
        fft(real, imag)
        val half = n / 2
        val mag = DoubleArray(half)
        val norm = 2.0 / n.toDouble()
        for (i in 0 until half) {
            mag[i] = hypot(real[i], imag[i]) * norm
        }
        return mag
    }

    /**
     * Accumulates energy across 10 octave bands and returns average dBFS per band.
     */
    fun computeOctaveBandsDb(
        bandPowerSums: DoubleArray,
        bandCounts: IntArray,
        frameCount: Int
    ): List<Double> {
        val result = ArrayList<Double>(10)
        for (b in 0 until 10) {
            val power = if (frameCount > 0 && bandCounts[b] > 0) {
                bandPowerSums[b] / (frameCount.toDouble() * bandCounts[b].toDouble())
            } else 0.0
            val db = if (power > 1e-12) 10.0 * log10(power) else -96.0
            result.add(db.coerceIn(-96.0, 0.0))
        }
        return result
    }

    fun bandIndexForFrequency(freqHz: Double): Int {
        if (freqHz < 22.0) return -1
        for (i in OCTAVE_CENTERS_HZ.indices) {
            val highEdge = OCTAVE_CENTERS_HZ[i] * sqrt(2.0)
            if (freqHz <= highEdge) return i
        }
        return -1
    }

    fun linearToDb(linear: Double, floorDb: Double = -96.0): Double {
        return if (linear <= 1e-10) floorDb else (20.0 * log10(linear)).coerceAtLeast(floorDb)
    }

    fun dbToLinear(db: Double): Double = 10.0.pow(db / 20.0)
}
