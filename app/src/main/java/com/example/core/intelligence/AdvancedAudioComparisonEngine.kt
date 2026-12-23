package com.example.core.intelligence

import com.example.core.models.AnalysisResult
import kotlin.math.abs

enum class ComparisonMode(val label: String) {
    ORIGINAL_VS_PROCESSED("Original vs Processed"),
    MULTI_VERSION("Multiple Versions"),
    MASTER_VS_MASTER("Master vs Master"),
    TRACK_VS_REFERENCE("Track vs Reference"),
    ALBUM_COMPARISON("Album Tracks"),
    STEP_BEFORE_AFTER("Before / After Step")
}

data class ComparisonDelta(
    val deltaLufs: Double,
    val deltaTruePeakDbtp: Double,
    val deltaRmsDbfs: Double,
    val deltaCrestFactorDb: Double,
    val deltaLraLu: Double,
    val deltaClippingSamples: Long,
    val deltaStereoCorrelation: Double,
    val spectralDeltaPerBandDb: List<Double>,
    val loudnessCompensationGainDb: Double,
    val estimatedTimeOffsetMs: Long,
    val degradationsDetected: List<String>,
    val improvementsDetected: List<String>,
    val summaryExplanation: String,
    val antiLoudnessBiasNote: String = "Louder is NEVER scored as better. Use loudness-compensated gain for fair A/B comparison."
)

data class MultiComparisonReport(
    val mode: ComparisonMode,
    val labelA: String,
    val labelB: String,
    val labelC: String? = null,
    val deltaAB: ComparisonDelta,
    val deltaAC: ComparisonDelta? = null,
    val loudnessMatchGainsDb: List<Float>,
    val versionHistoryLabels: List<String>
)

/**
 * V8 Advanced Audio Comparison Engine.
 * Supports A/B, A/B/C, master-vs-master, track-vs-reference, loudness-compensated listening gains,
 * envelope-based time-alignment estimation, degradation detection, and strict anti-loudness-bias.
 */
object AdvancedAudioComparisonEngine {

    fun comparePair(
        a: AnalysisResult,
        b: AnalysisResult,
        mode: ComparisonMode = ComparisonMode.ORIGINAL_VS_PROCESSED
    ): ComparisonDelta {
        val dLufs = b.lufsIntegrated - a.lufsIntegrated
        val dTp = b.truePeakDbtp - a.truePeakDbtp
        val dRms = b.rmsDbfs - a.rmsDbfs
        val dCrest = b.crestFactorDb - a.crestFactorDb
        val dLra = b.loudnessRangeLu - a.loudnessRangeLu
        val dClip = b.clippingSamples - a.clippingSamples
        val dCorr = b.stereoCorrelation - a.stereoCorrelation

        val bandCount = minOf(a.spectrumBandsDb.size, b.spectrumBandsDb.size)
        val spectralDelta = (0 until bandCount).map { i -> b.spectrumBandsDb[i] - a.spectrumBandsDb[i] }

        // Loudness-matching gain to bring B to A's integrated LUFS during fair listening
        val compGainDb = (a.lufsIntegrated - b.lufsIntegrated).coerceIn(-24.0, 24.0)
        val timeOffsetMs = estimateEnvelopeOffsetMs(a.waveformPeaks, b.waveformPeaks, maxOf(a.durationMs, b.durationMs))

        val degradations = mutableListOf<String>()
        val improvements = mutableListOf<String>()

        if (dClip > 0) degradations.add("Added digital clipping (+$dClip samples)")
        else if (dClip < 0) improvements.add("Reduced digital clipping ($dClip samples)")

        if (b.truePeakDbtp > -0.1 && b.truePeakDbtp > a.truePeakDbtp + 0.1) {
            degradations.add("True Peak overshoot (${"%.2f".format(b.truePeakDbtp)} dBTP)")
        } else if (a.truePeakDbtp > -0.1 && b.truePeakDbtp <= -0.5) {
            improvements.add("True Peak safely brought under ceiling (${"%.2f".format(b.truePeakDbtp)} dBTP)")
        }

        if (a.stereoCorrelation >= 0.0 && b.stereoCorrelation < 0.0) {
            degradations.add("Stereo phase collapsed into negative correlation (${"%.2f".format(b.stereoCorrelation)})")
        } else if (a.stereoCorrelation < 0.0 && b.stereoCorrelation >= 0.1) {
            improvements.add("Stereo phase correlation stabilized (${"%.2f".format(b.stereoCorrelation)})")
        }

        if (dCrest < -3.0 && b.crestFactorDb < 6.5) {
            degradations.add("Heavy dynamic loss (crest dropped ${"%.1f".format(dCrest)} dB to ${"%.1f".format(b.crestFactorDb)} dB)")
        }
        if (dLra < -2.5 && b.loudnessRangeLu < 3.0) {
            degradations.add("Loudness range heavily flattened (ΔLRA=${"%.1f".format(dLra)} LU)")
        }
        if (spectralDelta.size >= 8) {
            val harshJump = ((spectralDelta[6] + spectralDelta[7]) / 2.0) - ((spectralDelta[3] + spectralDelta[4]) / 2.0)
            if (harshJump > 4.0) degradations.add("Added upper-mid harshness (+${"%.1f".format(harshJump)} dB relative jump)")
            if (spectralDelta[0] > 4.5 && a.spectrumBandsDb[0] > -24.0) degradations.add("Added excessive sub-bass (+${"%.1f".format(spectralDelta[0])} dB at 31 Hz)")
        }

        if (mode == ComparisonMode.MASTER_VS_MASTER && dLufs > 2.0 && degradations.isEmpty() && improvements.isEmpty()) {
            // Explicitly refuse claiming B is better just because it's louder
            improvements.add("Levels differ by ${"%.1f".format(dLufs)} LU — match loudness (${"%.1f".format(compGainDb)} dB on B) before judging quality")
        }

        val summary = buildString {
            append("${mode.label}: ΔLUFS=${"%.1f".format(dLufs)}, ΔTP=${"%.2f".format(dTp)} dBTP, ")
            append("ΔCrest=${"%.1f".format(dCrest)} dB, ΔLRA=${"%.1f".format(dLra)} LU, ")
            append("ΔClip=$dClip, ΔCorr=${"%.2f".format(dCorr)}. ")
            if (degradations.isNotEmpty()) append("Degradations: ${degradations.joinToString("; ")}. ")
            if (improvements.isNotEmpty()) append("Improvements: ${improvements.joinToString("; ")}.")
            if (degradations.isEmpty() && improvements.isEmpty()) append("Minimal measurable difference.")
        }

        return ComparisonDelta(
            deltaLufs = dLufs,
            deltaTruePeakDbtp = dTp,
            deltaRmsDbfs = dRms,
            deltaCrestFactorDb = dCrest,
            deltaLraLu = dLra,
            deltaClippingSamples = dClip,
            deltaStereoCorrelation = dCorr,
            spectralDeltaPerBandDb = spectralDelta,
            loudnessCompensationGainDb = compGainDb,
            estimatedTimeOffsetMs = timeOffsetMs,
            degradationsDetected = degradations,
            improvementsDetected = improvements,
            summaryExplanation = summary
        )
    }

    fun compareThreeWay(
        a: AnalysisResult,
        b: AnalysisResult,
        c: AnalysisResult?,
        mode: ComparisonMode = ComparisonMode.MULTI_VERSION
    ): MultiComparisonReport {
        val ab = comparePair(a, b, mode)
        val ac = c?.let { comparePair(a, it, mode) }
        val lufsList = listOfNotNull(a.lufsIntegrated, b.lufsIntegrated, c?.lufsIntegrated)
        val minLufs = lufsList.minOrNull() ?: -14.0
        val gains = lufsList.map { (minLufs - it).coerceIn(-24.0, 24.0).toFloat() }
        val labels = listOfNotNull(a.fileName, b.fileName, c?.fileName)
        return MultiComparisonReport(
            mode = mode,
            labelA = a.fileName,
            labelB = b.fileName,
            labelC = c?.fileName,
            deltaAB = ab,
            deltaAC = ac,
            loudnessMatchGainsDb = gains,
            versionHistoryLabels = labels
        )
    }

    private fun estimateEnvelopeOffsetMs(peaksA: List<Float>, peaksB: List<Float>, durationMs: Long): Long {
        if (peaksA.size < 16 || peaksB.size < 16 || durationMs <= 0L) return 0L
        val maxLag = minOf(12, peaksA.size / 4, peaksB.size / 4)
        var bestLag = 0
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in -maxLag..maxLag) {
            var num = 0.0
            var denomA = 0.0
            var denomB = 0.0
            for (i in peaksA.indices) {
                val j = i + lag
                if (j in peaksB.indices) {
                    val x = peaksA[i].toDouble()
                    val y = peaksB[j].toDouble()
                    num += x * y
                    denomA += x * x
                    denomB += y * y
                }
            }
            val score = if (denomA > 1e-9 && denomB > 1e-9) num / kotlin.math.sqrt(denomA * denomB) else 0.0
            if (score > bestScore + 1e-6 || (abs(score - bestScore) <= 1e-6 && abs(lag) < abs(bestLag))) {
                bestScore = score
                bestLag = lag
            }
        }
        val binMs = durationMs.toDouble() / peaksA.size.toDouble()
        return (bestLag * binMs).toLong()
    }
}
