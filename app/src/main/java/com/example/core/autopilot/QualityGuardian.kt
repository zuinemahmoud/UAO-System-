package com.example.core.autopilot

import com.example.core.models.AnalysisResult
import com.example.core.models.CleanParams
import com.example.core.models.MasterParams

enum class GuardianSeverity { OK, WARNING, ROLLBACK_REQUIRED }

data class GuardianVerdict(
    val accepted: Boolean,
    val triggerRollback: Boolean,
    val severity: GuardianSeverity,
    val reason: String,
    val metricsDeltaSummary: String,
    val fallbackCleanParams: CleanParams? = null,
    val fallbackMasterParams: MasterParams? = null
)

/**
 * V5.0 Quality Guardian Loop:
 * Inspects real post-step audio metrics against pre-step metrics.
 * Detects degradation (new clipping, True Peak > -0.05 dBTP, crest crushing,
 * high-frequency dulling after Cleaning, or severe stereo phase collapse)
 * and enforces immediate rollback to the clean checkpoint rather than stacking errors.
 */
object QualityGuardian {

    fun evaluateStep(
        stepType: AutopilotStepType,
        before: AnalysisResult,
        after: AnalysisResult,
        cleanParams: CleanParams? = null,
        masterParams: MasterParams? = null
    ): GuardianVerdict {
        val deltaSummary = "LUFS ${"%.1f".format(before.lufsIntegrated)}->${"%.1f".format(after.lufsIntegrated)}, " +
            "TP ${"%.2f".format(before.truePeakDbtp)}->${"%.2f".format(after.truePeakDbtp)} dBTP, " +
            "Clip ${before.clippingSamples}->${after.clippingSamples}, " +
            "Crest ${"%.1f".format(before.crestFactorDb)}->${"%.1f".format(after.crestFactorDb)} dB"

        // Guard 1: Duration collapse / silent output when input had energy
        if (before.rmsDbfs > -60.0 && after.rmsDbfs < -85.0) {
            return GuardianVerdict(
                accepted = false,
                triggerRollback = true,
                severity = GuardianSeverity.ROLLBACK_REQUIRED,
                reason = "Output signal collapsed to near-silence (${"%.1f".format(after.rmsDbfs)} dBFS); rolling back.",
                metricsDeltaSummary = deltaSummary
            )
        }

        // Guard 2: Clipping introduced or worsened
        if (after.clippingSamples > before.clippingSamples + 4L && after.truePeakDbtp > -0.2) {
            return GuardianVerdict(
                accepted = false,
                triggerRollback = true,
                severity = GuardianSeverity.ROLLBACK_REQUIRED,
                reason = "Clipping worsened (${before.clippingSamples} -> ${after.clippingSamples} samples, TP ${"%.2f".format(after.truePeakDbtp)} dBTP); rolling back.",
                metricsDeltaSummary = deltaSummary,
                fallbackMasterParams = masterParams?.copy(
                    targetLufs = (masterParams.targetLufs - 1.5f).coerceAtLeast(-18f),
                    ceilingDbtp = -1.2f,
                    saturationDrive = 0f,
                    softClipEnabled = false,
                    compRatio = 1.4f
                )
            )
        }

        // Guard 3: True peak ceiling violated
        if (after.truePeakDbtp > -0.05 && after.truePeakDbtp > before.truePeakDbtp + 0.15) {
            return GuardianVerdict(
                accepted = false,
                triggerRollback = true,
                severity = GuardianSeverity.ROLLBACK_REQUIRED,
                reason = "True peak exceeded safety ceiling (${"%.2f".format(after.truePeakDbtp)} dBTP); rolling back.",
                metricsDeltaSummary = deltaSummary,
                fallbackMasterParams = masterParams?.copy(ceilingDbtp = -1.2f, saturationDrive = 0f, softClipEnabled = false)
            )
        }

        // Guard 4: Aggressive Cleaning dulled high frequencies significantly (> 4.5 dB drop in 8-16k vs 1-2k relative to input)
        if (stepType == AutopilotStepType.CLEAN &&
            before.spectrumBandsDb.size >= 10 &&
            after.spectrumBandsDb.size >= 10
        ) {
            val beforeHf = before.spectrumBandsDb.subList(7, 10).average()
            val afterHf = after.spectrumBandsDb.subList(7, 10).average()
            val hfLoss = beforeHf - afterHf
            if (hfLoss > 4.5) {
                return GuardianVerdict(
                    accepted = false,
                    triggerRollback = true,
                    severity = GuardianSeverity.ROLLBACK_REQUIRED,
                    reason = "Cleaning reduced high frequencies by ${"%.1f".format(hfLoss)} dB; rolling back to conservative cleanup.",
                    metricsDeltaSummary = deltaSummary,
                    fallbackCleanParams = cleanParams?.copy(
                        noiseGateEnabled = false,
                        clickRepairEnabled = false,
                        deHumEnabled = false,
                        spectralProminenceEnabled = false,
                        highPassHz = 24f
                    )
                )
            }
        }

        // Guard 5: Severe dynamic crushing on Master/Enhance
        if ((stepType == AutopilotStepType.MASTER || stepType == AutopilotStepType.ENHANCE) &&
            before.crestFactorDb >= 7.0 &&
            after.crestFactorDb < 4.2 &&
            (before.crestFactorDb - after.crestFactorDb) > 5.0
        ) {
            return GuardianVerdict(
                accepted = false,
                triggerRollback = true,
                severity = GuardianSeverity.ROLLBACK_REQUIRED,
                reason = "Dynamic crest factor dropped severely (${"%.1f".format(before.crestFactorDb)} -> ${"%.1f".format(after.crestFactorDb)} dB); rolling back to gentle parameters.",
                metricsDeltaSummary = deltaSummary,
                fallbackMasterParams = masterParams?.copy(
                    useMfthReferenceChain = true,
                    saturationDrive = 0f,
                    compRatio = 1.15f,
                    multibandEnabled = false,
                    softClipEnabled = false
                )
            )
        }

        // Guard 6: Stereo phase inversion introduced on stereo input
        if (before.channels >= 2 && before.stereoCorrelation >= 0.15 && after.stereoCorrelation < -0.1) {
            return GuardianVerdict(
                accepted = false,
                triggerRollback = true,
                severity = GuardianSeverity.ROLLBACK_REQUIRED,
                reason = "Stereo phase collapsed (${"%.2f".format(before.stereoCorrelation)} -> ${"%.2f".format(after.stereoCorrelation)}); rolling back.",
                metricsDeltaSummary = deltaSummary,
                fallbackMasterParams = masterParams?.copy(stereoWidth = 1.0f, sideAirDb = 0f)
            )
        }

        val minorWarn = if (after.truePeakDbtp > -0.3) {
            GuardianSeverity.WARNING to "Output passed QA with tight True Peak (${"%.2f".format(after.truePeakDbtp)} dBTP)."
        } else {
            GuardianSeverity.OK to "Quality Guardian verified: metrics improved or preserved safely."
        }

        return GuardianVerdict(
            accepted = true,
            triggerRollback = false,
            severity = minorWarn.first,
            reason = minorWarn.second,
            metricsDeltaSummary = deltaSummary
        )
    }
}
