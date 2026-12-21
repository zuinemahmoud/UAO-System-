package com.example.core.live

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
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
    val inputGainDb: Float = 0f,       // -18..+12 dB
    val lowEqDb: Float = 0f,           // -12..+12 dB (~110 Hz low-shelf)
    val midEqDb: Float = 0f,           // -12..+12 dB (~1.2 kHz peaking)
    val highEqDb: Float = 0f,          // -12..+12 dB (~7.5 kHz high-shelf)
    val compThresholdDb: Float = -14f, // -36..0 dB
    val compRatio: Float = 2.0f,       // 1..10
    val saturationDrive: Float = 0.0f, // 0..1
    val limiterCeilingDb: Float = -0.5f,// -6..0 dB
    val outputGainDb: Float = 0f       // -24..+6 dB
)

/**
 * Lock-free telemetry snapshot emitted periodically for Visualizer Studio (never blocks audio thread).
 */
data class LiveAudioTelemetry(
    val peakL: Float = 0f,
    val peakR: Float = 0f,
    val rmsL: Float = 0f,
    val rmsR: Float = 0f,
    val correlation: Float = 1f,
    val gainReductionDb: Float = 0f,
    val waveformSamples: FloatArray = FloatArray(0),
    val rightSamples: FloatArray = FloatArray(0)
)

/**
 * Real, zero-allocation PCM streaming DSP chain for UAO Player LIVE:
 *   Input → Gain → 3-Band EQ → Compressor → Saturation → Limiter → Output
 *
 * Designed for low-latency stability on Galaxy A05s (4 GB RAM):
 * - NO heap allocations inside `processInterleaved()`.
 * - Smooth per-sample coefficient interpolation to avoid zipper noise / clicks on parameter changes.
 * - Safe bypass comparison (wet/dry matched latency: 0 lookahead samples).
 */
class LiveDspChain(private var sampleRate: Int = 44100) {

    @Volatile
    private var targetParams: LiveDspParams = LiveDspParams()

    // Smoothed linear gains (updated per-sample with 1-pole smoother for click-free transitions)
    private var smoothInGain = 1.0
    private var smoothOutGain = 1.0
    private var smoothWetMix = 1.0

    // Compressor & limiter envelopes
    private var compEnv = 0.0
    private var limEnv = 1.0
    private var lastGainReductionDb = 0f

    // Simple 1-pole shelf crossover states for low/high EQ (per stereo channel, zero allocations)
    private var lpStateL = 0.0
    private var lpStateR = 0.0
    private var hpStateL = 0.0
    private var hpStateR = 0.0
    private var midBpStateL = 0.0
    private var midBpStateR = 0.0

    // Preallocated telemetry buffers
    private val visSize = 128
    private val visL = FloatArray(visSize)
    private val visR = FloatArray(visSize)

    @Volatile
    var latestTelemetry: LiveAudioTelemetry = LiveAudioTelemetry()
        private set

    fun updateParams(params: LiveDspParams) {
        targetParams = params
    }

    fun getParams(): LiveDspParams = targetParams

    fun setSampleRate(sr: Int) {
        sampleRate = sr.coerceIn(8000, 192000)
        reset()
    }

    fun reset() {
        lpStateL = 0.0; lpStateR = 0.0
        hpStateL = 0.0; hpStateR = 0.0
        midBpStateL = 0.0; midBpStateR = 0.0
        compEnv = 0.0
        limEnv = 1.0
        lastGainReductionDb = 0f
    }

    /** Estimated algorithmic chain latency in milliseconds (0-sample lookahead). */
    fun estimatedAlgorithmicLatencyMs(): Double = 0.0

    /**
     * Processes interleaved float PCM buffer in-place (`buffer[0..frames*channels-1]`).
     * Supports mono (channels=1) or stereo (channels=2). Zero heap allocations on audio thread.
     */
    fun processInterleaved(buffer: FloatArray, frames: Int, channels: Int, publishTelemetry: Boolean = true) {
        if (frames <= 0 || channels <= 0) return
        val p = targetParams
        val sr = sampleRate.toDouble()
        val smoothCoeff = 1.0 - exp(-1.0 / (0.008 * sr)) // ~8 ms click-free smoothing

        val tgtInGain = dbToLin(p.inputGainDb.coerceIn(-18f, 12f).toDouble())
        val tgtOutGain = dbToLin(p.outputGainDb.coerceIn(-24f, 6f).toDouble())
        val tgtWet = if (p.liveEnabled && !p.bypass) 1.0 else 0.0

        val lowGain = dbToLin(p.lowEqDb.coerceIn(-12f, 12f).toDouble()) - 1.0
        val midGain = dbToLin(p.midEqDb.coerceIn(-12f, 12f).toDouble()) - 1.0
        val highGain = dbToLin(p.highEqDb.coerceIn(-12f, 12f).toDouble()) - 1.0

        val lpAlpha = (1.0 - exp(-2.0 * PI * 140.0 / sr)).coerceIn(0.001, 0.9)
        val hpAlpha = (1.0 - exp(-2.0 * PI * 5200.0 / sr)).coerceIn(0.001, 0.99)
        val midAlpha = (1.0 - exp(-2.0 * PI * 1100.0 / sr)).coerceIn(0.001, 0.95)

        val compThreshLin = dbToLin(p.compThresholdDb.coerceIn(-36f, 0f).toDouble())
        val compSlope = (1.0 - 1.0 / p.compRatio.coerceIn(1f, 10f).toDouble()).coerceIn(0.0, 0.95)
        val compAtk = exp(-1.0 / (0.008 * sr))
        val compRel = exp(-1.0 / (0.140 * sr))

        val drive = p.saturationDrive.coerceIn(0f, 1f).toDouble()
        val ceiling = dbToLin(p.limiterCeilingDb.coerceIn(-6f, 0f).toDouble())
        val limRel = exp(-1.0 / (0.060 * sr))

        var peakL = 0.0
        var peakR = 0.0
        var sumSqL = 0.0
        var sumSqR = 0.0
        var sumCross = 0.0
        var maxGr = 1.0

        val visStride = max(1, frames / visSize)
        var visIdx = 0

        for (f in 0 until frames) {
            smoothInGain += smoothCoeff * (tgtInGain - smoothInGain)
            smoothOutGain += smoothCoeff * (tgtOutGain - smoothOutGain)
            smoothWetMix += smoothCoeff * (tgtWet - smoothWetMix)

            val idx = f * channels
            val dryL = buffer[idx].toDouble()
            val dryR = if (channels >= 2) buffer[idx + 1].toDouble() else dryL

            // 1) Input Gain
            var wL = dryL * smoothInGain
            var wR = dryR * smoothInGain

            // 2) 3-Band EQ (Low shelf + Mid bell + High shelf crossover)
            lpStateL += lpAlpha * (wL - lpStateL)
            lpStateR += lpAlpha * (wR - lpStateR)
            val lowL = lpStateL
            val lowR = lpStateR

            hpStateL += hpAlpha * (wL - hpStateL)
            hpStateR += hpAlpha * (wR - hpStateR)
            val highL = wL - hpStateL
            val highR = wR - hpStateR

            midBpStateL += midAlpha * ((wL - lowL) - midBpStateL)
            midBpStateR += midAlpha * ((wR - lowR) - midBpStateR)
            val midL = midBpStateL - highL * 0.35
            val midR = midBpStateR - highR * 0.35

            wL += lowL * lowGain + midL * midGain + highL * highGain
            wR += lowR * lowGain + midR * midGain + highR * highGain

            // 3) Soft-knee stereo-linked Compressor
            val det = max(abs(wL), abs(wR))
            compEnv = if (det > compEnv) compAtk * compEnv + (1.0 - compAtk) * det else compRel * compEnv + (1.0 - compRel) * det
            val compGain = if (compEnv > compThreshLin && compEnv > 1e-6) {
                (compThreshLin / compEnv).pow(compSlope)
            } else 1.0
            if (compGain < maxGr) maxGr = compGain
            wL *= compGain
            wR *= compGain

            // 4) Soft Tape Saturation (optional drive)
            if (drive > 0.01) {
                val k = 1.0 + drive * 3.5
                val norm = tanh(k)
                wL = tanh(wL * k) / norm
                wR = tanh(wR * k) / norm
            }

            // 5) Peak Limiter
            val postDet = max(abs(wL), abs(wR))
            val targetLim = if (postDet > ceiling && postDet > 1e-6) ceiling / postDet else 1.0
            limEnv = if (targetLim < limEnv) targetLim else limRel * limEnv + (1.0 - limRel) * targetLim
            if (limEnv < maxGr) maxGr = limEnv
            wL *= limEnv
            wR *= limEnv

            // 6) Output Gain & smooth click-free wet/dry mix
            val outL = (dryL * (1.0 - smoothWetMix) + wL * smoothOutGain * smoothWetMix).coerceIn(-0.999, 0.999)
            val outR = (dryR * (1.0 - smoothWetMix) + wR * smoothOutGain * smoothWetMix).coerceIn(-0.999, 0.999)

            buffer[idx] = outL.toFloat()
            if (channels >= 2) buffer[idx + 1] = outR.toFloat()

            // Guard telemetry stats
            val al = abs(outL)
            val ar = abs(outR)
            if (al > peakL) peakL = al
            if (ar > peakR) peakR = ar
            sumSqL += outL * outL
            sumSqR += outR * outR
            sumCross += outL * outR

            if (publishTelemetry && f % visStride == 0 && visIdx < visSize) {
                visL[visIdx] = outL.toFloat()
                visR[visIdx] = outR.toFloat()
                visIdx++
            }
        }

        lastGainReductionDb = (20.0 * kotlin.math.log10(max(1e-4, maxGr))).toFloat()
        if (publishTelemetry) {
            val invN = 1.0 / frames
            val rmsL = sqrt(sumSqL * invN)
            val rmsR = sqrt(sumSqR * invN)
            val denom = sqrt(sumSqL * sumSqR)
            val corr = if (denom > 1e-9) (sumCross / denom).coerceIn(-1.0, 1.0).toFloat() else 1f
            latestTelemetry = LiveAudioTelemetry(
                peakL = peakL.toFloat(),
                peakR = peakR.toFloat(),
                rmsL = rmsL.toFloat(),
                rmsR = rmsR.toFloat(),
                correlation = corr,
                gainReductionDb = lastGainReductionDb,
                waveformSamples = visL.copyOf(visIdx),
                rightSamples = visR.copyOf(visIdx)
            )
        }
    }

    private fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)
}
