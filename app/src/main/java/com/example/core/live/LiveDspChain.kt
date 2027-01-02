package com.example.core.live

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Thread-safe parameter snapshot for the UAO Player LIVE DSP chain.
 * Immutable so UI updates publish atomically without locking the audio thread.
 */
data class LiveDspParams(
    val liveEnabled: Boolean = true,
    val bypass: Boolean = false,
    val monoFoldDown: Boolean = false,
    val inputGainDb: Float = 0f,       // -18..+12 dB
    val lowEqDb: Float = 0f,           // -12..+12 dB (120 Hz RBJ low-shelf)
    val midEqDb: Float = 0f,           // -12..+12 dB (1.2 kHz RBJ peaking bell)
    val highEqDb: Float = 0f,          // -12..+12 dB (6.0 kHz RBJ high-shelf)
    val compThresholdDb: Float = -14f, // -36..0 dB
    val compRatio: Float = 2.0f,       // 1..10
    val saturationDrive: Float = 0.0f, // 0..1
    val limiterCeilingDb: Float = -0.5f,// -6..0 dB
    val outputGainDb: Float = 0f,       // -24..+6 dB
    val highPassHz: Float = 0f,         // 0 = off, 20..250 Hz RBJ Butterworth HPF
    val stereoWidth: Float = 1.0f,      // 0 = mono side muted, 1.0 = neutral, 2.0 = wide
    val targetLufs: Float = -14.0f,     // -24..-6 LUFS monitoring reference for AI reactions
    val aiReactionSensitivity: Float = 1.0f, // 0.5..2.0 sensitivity multiplier
    val fftSmoothing: Float = 0.65f     // 0.20..0.92 EMA smoothing for live FFT analyzer
)

/**
 * Preallocated, lock-free telemetry snapshot emitted via double-buffering (zero heap alloc).
 */
class LiveAudioTelemetry(
    @Volatile var peakL: Float = 0f,
    @Volatile var peakR: Float = 0f,
    @Volatile var rmsL: Float = 0f,
    @Volatile var rmsR: Float = 0f,
    @Volatile var correlation: Float = 1f,
    @Volatile var gainReductionDb: Float = 0f,
    @Volatile var compGrDb: Float = 0f,
    @Volatile var limiterGrDb: Float = 0f,
    @Volatile var sampleRate: Int = 44100,
    @Volatile var sampleCount: Int = 0,
    val waveformSamples: FloatArray = FloatArray(128),
    val rightSamples: FloatArray = FloatArray(128),
    /** Monotonically increasing frame counter so UI collectors react without reallocating objects. */
    @Volatile var sequence: Long = 0L
)

/**
 * Real, TRUE zero-allocation PCM streaming DSP chain for UAO Player LIVE (V4.3):
 *   Input → Gain → 3-Band RBJ Biquad EQ → Soft-Knee Compressor → Tape Saturation
 *         → Output Gain → Peak Limiter (strict final ceiling) → Mono Fold-Down (optional)
 *
 * Designed for rock-solid low-latency stability on Galaxy A05s (4 GB RAM):
 * - ZERO heap allocations inside `processInterleaved()` (even when `publishTelemetry = true`),
 *   using a 2-slot preallocated telemetry double-buffer.
 * - Cached RBJ biquad coefficients recomputed only when [LiveDspParams] changes.
 * - Per-sample smoothing on gains, wet/dry mix, saturation drive, and limiter ceiling.
 * - True 6 dB soft-knee stereo-linked compressor.
 * - Final limiter placed AFTER output gain so +6 dB output gain can never clip digitally.
 */
class LiveDspChain(private var sampleRate: Int = 44100) {

    @Volatile
    private var targetParams: LiveDspParams = LiveDspParams()
    private var cachedParams: LiveDspParams? = null
    private var cachedSr = -1

    // Cached target values (updated only when targetParams reference changes)
    private var tgtInGain = 1.0
    private var tgtOutGain = 1.0
    private var tgtWet = 1.0
    private var tgtDrive = 0.0
    private var tgtCompThreshDb = -14.0
    private var tgtCompSlope = 0.5
    private var tgtCeiling = 0.944
    private var tgtWidth = 1.0

    // Smoothed states (click-free 8 ms 1-pole interpolation)
    private var smoothCoeff = 0.0028
    private var smoothInGain = 1.0
    private var smoothOutGain = 1.0
    private var smoothWetMix = 1.0
    private var smoothDrive = 0.0
    private var smoothCeiling = 0.944
    private var smoothWidth = 1.0

    // High-pass + 3-band cascaded RBJ biquads (Direct Form II Transposed) per stereo channel
    private val hpfBiquad = StereoBiquad()
    private val lowBiquad = StereoBiquad()
    private val midBiquad = StereoBiquad()
    private val highBiquad = StereoBiquad()

    // Compressor & limiter envelopes
    private var compAtk = 0.997
    private var compRel = 0.9998
    private var limRel = 0.9996
    private var compEnvDb = -96.0
    private var limEnv = 1.0
    private var smoothedCompGrDb = 0.0
    private var smoothedLimGrDb = 0.0

    // Preallocated 2-slot telemetry double-buffer (NO allocations inside audio loop!)
    private val visSize = 128
    private val telemetrySlots = arrayOf(
        LiveAudioTelemetry(waveformSamples = FloatArray(visSize), rightSamples = FloatArray(visSize)),
        LiveAudioTelemetry(waveformSamples = FloatArray(visSize), rightSamples = FloatArray(visSize))
    )
    private var activeSlotIdx = 0
    private var telemetrySeq = 0L

    // Preallocated mono ring buffer fed for decoupled FFT Visualizer analysis
    private val fftRingSize = 1024
    private val fftRing = FloatArray(fftRingSize)
    private var fftWriteIdx = 0

    @Volatile
    var latestTelemetry: LiveAudioTelemetry = telemetrySlots[0]
        private set

    fun updateParams(params: LiveDspParams) {
        targetParams = params
    }

    fun getParams(): LiveDspParams = targetParams

    fun setSampleRate(sr: Int) {
        val safe = sr.coerceIn(8000, 192000)
        if (safe != sampleRate) {
            sampleRate = safe
            cachedSr = -1
        }
        reset()
    }

    fun reset() {
        hpfBiquad.reset()
        lowBiquad.reset()
        midBiquad.reset()
        highBiquad.reset()
        compEnvDb = -96.0
        limEnv = 1.0
        smoothedCompGrDb = 0.0
        smoothedLimGrDb = 0.0
        val p = targetParams
        smoothInGain = dbToLin(p.inputGainDb.coerceIn(-18f, 12f).toDouble())
        smoothOutGain = dbToLin(p.outputGainDb.coerceIn(-24f, 6f).toDouble())
        smoothWetMix = if (p.liveEnabled && !p.bypass) 1.0 else 0.0
        smoothDrive = p.saturationDrive.coerceIn(0f, 1f).toDouble()
        smoothCeiling = dbToLin(p.limiterCeilingDb.coerceIn(-6f, 0f).toDouble())
        smoothWidth = p.stereoWidth.coerceIn(0f, 2f).toDouble()
        fftRing.fill(0f)
        fftWriteIdx = 0
        cachedSr = -1
    }

    /** Copies the latest 1024 mono samples in chronological order into [dest] (zero allocation). */
    fun copyRecentFftWindowInto(dest: FloatArray): Int {
        val take = min(dest.size, fftRingSize)
        val start = (fftWriteIdx - take + fftRingSize) % fftRingSize
        for (i in 0 until take) {
            dest[i] = fftRing[(start + i) % fftRingSize]
        }
        return take
    }

    /** Estimated algorithmic chain latency in milliseconds (0-sample lookahead). */
    fun estimatedAlgorithmicLatencyMs(): Double = 0.0

    private fun ensureCoeffs(p: LiveDspParams) {
        if (p === cachedParams && sampleRate == cachedSr) return
        val sr = sampleRate.toDouble()
        smoothCoeff = 1.0 - exp(-1.0 / (0.008 * sr))
        compAtk = exp(-1.0 / (0.008 * sr))
        compRel = exp(-1.0 / (0.140 * sr))
        limRel = exp(-1.0 / (0.060 * sr))

        tgtInGain = dbToLin(p.inputGainDb.coerceIn(-18f, 12f).toDouble())
        tgtOutGain = dbToLin(p.outputGainDb.coerceIn(-24f, 6f).toDouble())
        tgtWet = if (p.liveEnabled && !p.bypass) 1.0 else 0.0
        tgtDrive = p.saturationDrive.coerceIn(0f, 1f).toDouble()
        tgtCompThreshDb = p.compThresholdDb.coerceIn(-36f, 0f).toDouble()
        tgtCompSlope = (1.0 - 1.0 / p.compRatio.coerceIn(1f, 10f).toDouble()).coerceIn(0.0, 0.95)
        tgtCeiling = dbToLin(p.limiterCeilingDb.coerceIn(-6f, 0f).toDouble())
        tgtWidth = p.stereoWidth.coerceIn(0f, 2f).toDouble()

        hpfBiquad.configureHighPass(sr, p.highPassHz.coerceIn(0f, 250f).toDouble())
        lowBiquad.configureLowShelf(sr, 120.0, p.lowEqDb.coerceIn(-12f, 12f).toDouble())
        midBiquad.configurePeaking(sr, 1200.0, 0.85, p.midEqDb.coerceIn(-12f, 12f).toDouble())
        highBiquad.configureHighShelf(sr, 6000.0, p.highEqDb.coerceIn(-12f, 12f).toDouble())

        cachedParams = p
        cachedSr = sampleRate
    }

    /**
     * Processes interleaved float PCM buffer in-place (`buffer[0..frames*channels-1]`).
     * Supports mono (channels=1) or stereo (channels=2).
     * GUARANTEED zero heap allocations per call.
     */
    fun processInterleaved(buffer: FloatArray, frames: Int, channels: Int, publishTelemetry: Boolean = true) {
        if (frames <= 0 || channels <= 0) return
        val p = targetParams
        ensureCoeffs(p)

        val hpfActive = p.highPassHz >= 20f
        val eqActive = p.lowEqDb != 0f || p.midEqDb != 0f || p.highEqDb != 0f
        val monoFold = p.monoFoldDown
        val kneeWidthDb = 6.0
        val halfKneeDb = kneeWidthDb * 0.5

        var peakL = 0.0
        var peakR = 0.0
        var sumSqL = 0.0
        var sumSqR = 0.0
        var sumCross = 0.0
        var worstCompGrDb = 0.0
        var worstLimGr = 1.0

        val visStride = max(1, frames / visSize)
        var visIdx = 0

        val writeSlot = telemetrySlots[activeSlotIdx xor 1]
        val visL = writeSlot.waveformSamples
        val visR = writeSlot.rightSamples

        for (f in 0 until frames) {
            smoothInGain += smoothCoeff * (tgtInGain - smoothInGain)
            smoothOutGain += smoothCoeff * (tgtOutGain - smoothOutGain)
            smoothWetMix += smoothCoeff * (tgtWet - smoothWetMix)
            smoothDrive += smoothCoeff * (tgtDrive - smoothDrive)
            smoothCeiling += smoothCoeff * (tgtCeiling - smoothCeiling)
            smoothWidth += smoothCoeff * (tgtWidth - smoothWidth)

            val idx = f * channels
            val rawL = buffer[idx].toDouble()
            val rawR = if (channels >= 2) buffer[idx + 1].toDouble() else rawL
            val dryL = if (rawL.isFinite()) rawL else 0.0
            val dryR = if (rawR.isFinite()) rawR else 0.0

            // 1) Input Gain
            var wL = dryL * smoothInGain
            var wR = dryR * smoothInGain

            // 1b) Optional 2nd-order Butterworth High-Pass (Low-Cut)
            if (hpfActive) {
                wL = hpfBiquad.processL(wL)
                wR = hpfBiquad.processR(wR)
            }

            // 2) 3-Band RBJ Biquad EQ (exact flat unity when gains == 0 dB)
            if (eqActive) {
                wL = highBiquad.processL(midBiquad.processL(lowBiquad.processL(wL)))
                wR = highBiquad.processR(midBiquad.processR(lowBiquad.processR(wR)))
            }

            // 3) Soft-knee stereo-linked Compressor (6 dB knee width)
            val detLin = max(abs(wL), abs(wR))
            val detDb = if (detLin > 1e-6) 20.0 * log10(detLin) else -96.0
            compEnvDb = if (detDb > compEnvDb) {
                compAtk * compEnvDb + (1.0 - compAtk) * detDb
            } else {
                compRel * compEnvDb + (1.0 - compRel) * detDb
            }
            val overDb = compEnvDb - tgtCompThreshDb
            val grDb = when {
                tgtCompSlope <= 0.0001 -> 0.0
                overDb <= -halfKneeDb -> 0.0
                overDb >= halfKneeDb -> -overDb * tgtCompSlope
                else -> {
                    val x = overDb + halfKneeDb
                    -tgtCompSlope * (x * x) / (2.0 * kneeWidthDb)
                }
            }
            if (grDb < worstCompGrDb) worstCompGrDb = grDb
            val compLin = if (grDb < -0.001) dbToLin(grDb) else 1.0
            wL *= compLin
            wR *= compLin

            // 4) Soft Tape Saturation (smoothed drive)
            if (smoothDrive > 0.005) {
                val k = 1.0 + smoothDrive * 3.5
                val norm = tanh(k)
                wL = tanh(wL * k) / norm
                wR = tanh(wR * k) / norm
            }

            // 4b) Optional Mid/Side Stereo Width (neutral at 1.0)
            if (abs(smoothWidth - 1.0) > 0.005) {
                val mid = 0.5 * (wL + wR)
                val side = 0.5 * (wL - wR) * smoothWidth
                wL = mid + side
                wR = mid - side
            }

            // 5) Output Gain & smooth click-free wet/dry mix BEFORE strict final limiter
            var outL = dryL * (1.0 - smoothWetMix) + (wL * smoothOutGain) * smoothWetMix
            var outR = dryR * (1.0 - smoothWetMix) + (wR * smoothOutGain) * smoothWetMix

            // 6) Final protective Peak Limiter (strict ceiling enforced AFTER output gain)
            val postDet = max(abs(outL), abs(outR))
            val targetLim = if (postDet > smoothCeiling && postDet > 1e-6) smoothCeiling / postDet else 1.0
            limEnv = if (targetLim < limEnv) targetLim else limRel * limEnv + (1.0 - limRel) * targetLim
            if (limEnv < worstLimGr) worstLimGr = limEnv
            outL *= limEnv
            outR *= limEnv

            // Optional real mono fold-down preview
            if (monoFold) {
                val mono = 0.5 * (outL + outR)
                outL = mono
                outR = mono
            }

            val safeL = if (outL.isFinite()) outL.coerceIn(-1.0, 1.0) else 0.0
            val safeR = if (outR.isFinite()) outR.coerceIn(-1.0, 1.0) else 0.0

            buffer[idx] = safeL.toFloat()
            if (channels >= 2) buffer[idx + 1] = safeR.toFloat()

            // Feed decoupled FFT ring buffer (mono sum)
            fftRing[fftWriteIdx] = (0.5 * (safeL + safeR)).toFloat()
            fftWriteIdx = (fftWriteIdx + 1) % fftRingSize

            // Telemetry stats
            val al = abs(safeL)
            val ar = abs(safeR)
            if (al > peakL) peakL = al
            if (ar > peakR) peakR = ar
            sumSqL += safeL * safeL
            sumSqR += safeR * safeR
            sumCross += safeL * safeR

            if (publishTelemetry && f % visStride == 0 && visIdx < visSize) {
                visL[visIdx] = safeL.toFloat()
                visR[visIdx] = safeR.toFloat()
                visIdx++
            }
        }

        // Smooth meter ballistics
        val limGrDb = 20.0 * log10(max(1e-4, worstLimGr))
        smoothedCompGrDb = if (worstCompGrDb < smoothedCompGrDb) worstCompGrDb else smoothedCompGrDb * 0.85 + worstCompGrDb * 0.15
        smoothedLimGrDb = if (limGrDb < smoothedLimGrDb) limGrDb else smoothedLimGrDb * 0.85 + limGrDb * 0.15

        if (publishTelemetry) {
            val invN = 1.0 / frames
            val rmsL = sqrt(sumSqL * invN)
            val rmsR = sqrt(sumSqR * invN)
            val denom = sqrt(sumSqL * sumSqR)
            val corr = if (denom > 1e-9) (sumCross / denom).coerceIn(-1.0, 1.0).toFloat() else 1f
            writeSlot.peakL = peakL.toFloat()
            writeSlot.peakR = peakR.toFloat()
            writeSlot.rmsL = rmsL.toFloat()
            writeSlot.rmsR = rmsR.toFloat()
            writeSlot.correlation = corr
            writeSlot.compGrDb = smoothedCompGrDb.toFloat()
            writeSlot.limiterGrDb = smoothedLimGrDb.toFloat()
            writeSlot.gainReductionDb = min(smoothedCompGrDb, smoothedLimGrDb).toFloat()
            writeSlot.sampleRate = sampleRate
            writeSlot.sampleCount = visIdx
            writeSlot.sequence = ++telemetrySeq
            activeSlotIdx = activeSlotIdx xor 1
            latestTelemetry = writeSlot
        }
    }

    private fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)

    /** Zero-allocation stereo Direct Form II Transposed RBJ biquad filter. */
    private class StereoBiquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1L = 0.0
        private var z2L = 0.0
        private var z1R = 0.0
        private var z2R = 0.0

        fun reset() {
            z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
        }

        private fun setUnity() {
            b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
        }

        fun configureHighPass(sr: Double, freqHz: Double, q: Double = 0.70710678) {
            if (freqHz < 20.0) { setUnity(); return }
            val w0 = 2.0 * PI * (freqHz / sr).coerceIn(0.0005, 0.45)
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) * 0.5) / a0
            b1 = -(1.0 + cosW0) / a0
            b2 = ((1.0 + cosW0) * 0.5) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun configureLowShelf(sr: Double, freqHz: Double, gainDb: Double, slope: Double = 0.9) {
            if (abs(gainDb) < 0.01) { setUnity(); return }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * (freqHz / sr).coerceIn(0.0005, 0.45)
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 * 0.5 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun configureHighShelf(sr: Double, freqHz: Double, gainDb: Double, slope: Double = 0.9) {
            if (abs(gainDb) < 0.01) { setUnity(); return }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * (freqHz / sr).coerceIn(0.0005, 0.45)
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 * 0.5 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun configurePeaking(sr: Double, freqHz: Double, q: Double, gainDb: Double) {
            if (abs(gainDb) < 0.01) { setUnity(); return }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * (freqHz / sr).coerceIn(0.0005, 0.45)
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cosW0) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun processL(x: Double): Double {
            val y = b0 * x + z1L
            z1L = b1 * x - a1 * y + z2L
            z2L = b2 * x - a2 * y
            return y
        }

        fun processR(x: Double): Double {
            val y = b0 * x + z1R
            z1R = b1 * x - a1 * y + z2R
            z2R = b2 * x - a2 * y
            return y
        }
    }
}
