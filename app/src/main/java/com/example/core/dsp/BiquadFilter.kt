package com.example.core.dsp

import kotlin.math.*

/**
 * Direct Form II Transposed biquad filter in double precision for numerical stability
 * at low cutoff frequencies (e.g. 28 Hz sub-rumble HPF at 48 kHz / 96 kHz).
 */
class BiquadFilter(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun process(input: Double): Double {
        val output = b0 * input + z1
        z1 = b1 * input - a1 * output + z2
        z2 = b2 * input - a2 * output
        return output
    }

    companion object {
        fun identity(): BiquadFilter = BiquadFilter(1.0, 0.0, 0.0, 0.0, 0.0)

        fun highPass(sampleRate: Int, freqHz: Double, q: Double = 0.70710678): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(10.0, sr * 0.45)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            val b0 = ((1.0 + cosW0) / 2.0) / a0
            val b1 = (-(1.0 + cosW0)) / a0
            val b2 = ((1.0 + cosW0) / 2.0) / a0
            val a1 = (-2.0 * cosW0) / a0
            val a2 = (1.0 - alpha) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        fun lowShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.9): BiquadFilter {
            if (abs(gainDb) < 0.01) return identity()
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(20.0, sr * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            val b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            val b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            val b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            val a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            val a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        fun highShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.9): BiquadFilter {
            if (abs(gainDb) < 0.01) return identity()
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(100.0, sr * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            val b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            val b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            val b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            val a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            val a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        fun peakingEq(sampleRate: Int, freqHz: Double, q: Double, gainDb: Double): BiquadFilter {
            if (abs(gainDb) < 0.01) return identity()
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(20.0, sr * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.2, 12.0))
            val a0 = 1.0 + alpha / a
            val b0 = (1.0 + alpha * a) / a0
            val b1 = (-2.0 * cosW0) / a0
            val b2 = (1.0 - alpha * a) / a0
            val a1 = (-2.0 * cosW0) / a0
            val a2 = (1.0 - alpha / a) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        fun lowPass(sampleRate: Int, freqHz: Double, q: Double = 0.70710678): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(40.0, sr * 0.45)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            val b0 = ((1.0 - cosW0) / 2.0) / a0
            val b1 = (1.0 - cosW0) / a0
            val b2 = ((1.0 - cosW0) / 2.0) / a0
            val a1 = (-2.0 * cosW0) / a0
            val a2 = (1.0 - alpha) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        fun notch(sampleRate: Int, freqHz: Double, q: Double = 10.0): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(1.0, 30.0))
            val a0 = 1.0 + alpha
            val b0 = 1.0 / a0
            val b1 = (-2.0 * cosW0) / a0
            val b2 = 1.0 / a0
            val a1 = (-2.0 * cosW0) / a0
            val a2 = (1.0 - alpha) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        fun bandPass(sampleRate: Int, freqHz: Double, q: Double = 2.0): BiquadFilter {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val fc = freqHz.coerceIn(30.0, sr * 0.45)
            val w0 = 2.0 * PI * fc / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.3, 20.0))
            val a0 = 1.0 + alpha
            val b0 = alpha / a0
            val b1 = 0.0
            val b2 = -alpha / a0
            val a1 = (-2.0 * cosW0) / a0
            val a2 = (1.0 - alpha) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        /**
         * ITU-R BS.1770-4 K-weighting stage 1 (pre-filter high shelf +4dB at ~1681 Hz).
         */
        fun kWeightStage1(sampleRate: Int): BiquadFilter {
            if (sampleRate == 48000) {
                return BiquadFilter(
                    1.53512485958697, -2.69169618940638, 1.19839281085285,
                    -1.69065929318241, 0.73248077421585
                )
            }
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val db = 3.999843853973347
            val f0 = 1681.974450955533
            val q = 0.7071752369554196
            val k = tan(PI * f0 / sr)
            val vh = 10.0.pow(db / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val a0 = 1.0 + k / q + k * k
            val b0 = (vh + vb * k / q + k * k) / a0
            val b1 = (2.0 * (k * k - vh)) / a0
            val b2 = (vh - vb * k / q + k * k) / a0
            val a1 = (2.0 * (k * k - 1.0)) / a0
            val a2 = (1.0 - k / q + k * k) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }

        /**
         * ITU-R BS.1770-4 K-weighting stage 2 (RLB high-pass at ~38.13 Hz).
         */
        fun kWeightStage2(sampleRate: Int): BiquadFilter {
            if (sampleRate == 48000) {
                return BiquadFilter(
                    1.0, -2.0, 1.0,
                    -1.99004745483398, 0.99007225036621
                )
            }
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val f0 = 38.13547087602444
            val q = 0.5003270373238773
            val k = tan(PI * f0 / sr)
            val a0 = 1.0 + k / q + k * k
            val b0 = 1.0 / a0
            val b1 = -2.0 / a0
            val b2 = 1.0 / a0
            val a1 = (2.0 * (k * k - 1.0)) / a0
            val a2 = (1.0 - k / q + k * k) / a0
            return BiquadFilter(b0, b1, b2, a1, a2)
        }
    }
}
