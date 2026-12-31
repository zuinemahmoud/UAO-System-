package com.example.core.intelligence

import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.MasterParams

enum class AdaptiveAutomationMode(val label: String) {
    AUTO("Auto"),
    ASSISTED("Assisted"),
    MANUAL("Manual")
}

data class PlannedTreatmentAction(
    val id: String,
    val problemIdentified: String,
    val treatmentSelected: String,
    val parameters: Map<String, String>,
    val expectedResult: String,
    val potentialRisks: String,
    val verificationMetrics: List<String>,
    val requiresUserApproval: Boolean
)

data class AdaptiveProcessingPlan(
    val trackName: String,
    val automationMode: AdaptiveAutomationMode,
    val actions: List<PlannedTreatmentAction>,
    val recommendedCleanParams: CleanParams?,
    val recommendedEnhanceParams: EnhanceParams?,
    val recommendedMasterParams: MasterParams?,
    val avoidedTreatments: List<String>,
    val planSummary: String
)

/**
 * V8 Adaptive Processing Engine.
 * Converts [AudioIntelligenceReport] + optional [PersonalAudioProfile] into an explicit,
 * explainable DSP plan — avoiding harmful processing (e.g., never compresses crushed mixes,
 * never widens negative-phase stereo).
 */
object AdaptiveProcessingPlanner {

    fun buildPlan(
        report: AudioIntelligenceReport,
        mode: AdaptiveAutomationMode = AdaptiveAutomationMode.ASSISTED,
        profile: PersonalAudioProfile? = null
    ): AdaptiveProcessingPlan {
        val codes = report.anomalies.map { it.code }.toSet()
        val actions = mutableListOf<PlannedTreatmentAction>()
        val avoided = mutableListOf<String>()
        val m = report.measurements

        var needClean = false
        var clean = CleanParams(
            removeDcOffset = false,
            highPassEnabled = false,
            deHumEnabled = false,
            deClipEnabled = false,
            clickRepairEnabled = false,
            noiseGateEnabled = false,
            trimEdges = false
        )

        val targetLufs = (profile?.targetLufs ?: -14.0f).coerceIn(-23f, -8f)
        val ceilingDbtp = (profile?.ceilingDbtp ?: -1.0f).coerceIn(-3.0f, -0.3f)
        var needMaster = false
        var master = MasterParams(
            presetName = profile?.name?.let { "Profile · $it" } ?: "V8 Adaptive",
            targetLufs = targetLufs,
            ceilingDbtp = ceilingDbtp,
            highPassHz = 28f,
            lowShelfDb = profile?.lowBiasDb ?: 0f,
            lowMidDipDb = 0f,
            presenceDb = profile?.midBiasDb ?: 0f,
            airShelfDb = profile?.highBiasDb ?: 0f,
            monoMakerHz = 90f,
            deEsserAmount = 0.15f,
            multibandEnabled = true,
            saturationDrive = 0.08f,
            softClipEnabled = true,
            compThresholdDb = -16f,
            compRatio = profile?.compressionIntensity?.let { 1.2f + it * 2.8f } ?: 2.0f,
            stereoWidth = profile?.stereoWidth ?: 1.0f
        )

        val requiresApproval = mode != AdaptiveAutomationMode.AUTO

        if ("CLIPPING_OR_TP_OVERSHOOT" in codes) {
            needClean = true
            needMaster = true
            clean = clean.copy(deClipEnabled = true)
            master = master.copy(ceilingDbtp = -1.0f)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_clipping",
                    problemIdentified = "Digital clipping / True Peak overshoot",
                    treatmentSelected = "De-clip pass + True-Peak Ceiling (-1.0 dBTP)",
                    parameters = mapOf("deClipEnabled" to "true", "ceilingDbtp" to "-1.0"),
                    expectedResult = "Clipping reduced toward 0 samples; True Peak <= -1.0 dBTP",
                    potentialRisks = "Over-aggressive de-clipping can slightly soften sharp percussion transients.",
                    verificationMetrics = listOf("clippingSamples", "truePeakDbtp"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("DC_OFFSET" in codes) {
            needClean = true
            clean = clean.copy(removeDcOffset = true, highPassEnabled = true, highPassHz = 28f)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_dc",
                    problemIdentified = "DC offset (${"%.4f".format(m.dcOffsetLinear)})",
                    treatmentSelected = "DC Offset removal + gentle 28 Hz HPF",
                    parameters = mapOf("removeDcOffset" to "true", "highPassHz" to "28"),
                    expectedResult = "DC offset < 0.002 linear",
                    potentialRisks = "Very low risk; preserves audible bass.",
                    verificationMetrics = listOf("dcOffsetLinear"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("LOW_LOUDNESS" in codes) {
            needMaster = true
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_loudness",
                    problemIdentified = "Signal too quiet (${"%.1f".format(m.lufsIntegrated)} LUFS)",
                    treatmentSelected = "Adaptive loudness gain staging to ${"%.1f".format(targetLufs)} LUFS",
                    parameters = mapOf("targetLufs" to "%.1f".format(targetLufs), "ceilingDbtp" to "%.1f".format(ceilingDbtp)),
                    expectedResult = "Integrated loudness within ±1.0 LU of target without clipping",
                    potentialRisks = "Raises background noise floor if track has elevated hiss.",
                    verificationMetrics = listOf("lufsIntegrated", "truePeakDbtp", "clippingSamples"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("EXCESS_BASS" in codes) {
            needMaster = true
            master = master.copy(highPassHz = 38f, lowShelfDb = -2.2f, lowMidDipDb = -1.2f)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_bass",
                    problemIdentified = "Excessive low-end energy (+${"%.1f".format(report.estimations.lowEndEnergyExcessDb)} dB)",
                    treatmentSelected = "38 Hz HPF + Low-shelf -2.2 dB + 320 Hz dip -1.2 dB",
                    parameters = mapOf("highPassHz" to "38", "lowShelfDb" to "-2.2", "lowMidDipDb" to "-1.2"),
                    expectedResult = "Cleaner sub/mid balance and additional limiter headroom",
                    potentialRisks = "May sound lighter on small speakers if cut too far.",
                    verificationMetrics = listOf("spectrumBandsDb", "crestFactorDb"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("HARSH_HIGHS" in codes) {
            needMaster = true
            master = master.copy(deEsserAmount = 0.45f, presenceDb = -1.5f)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_harshness",
                    problemIdentified = "Harsh upper-mid / presence peaks",
                    treatmentSelected = "Targeted de-esser (0.45) + presence trim (-1.5 dB)",
                    parameters = mapOf("deEsserAmount" to "0.45", "presenceDb" to "-1.5"),
                    expectedResult = "Smoother upper-midrange without dulling air band",
                    potentialRisks = "Excessive de-essing can lisp vocals.",
                    verificationMetrics = listOf("spectrumBandsDb"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("OVER_COMPRESSED" in codes) {
            master = master.copy(compRatio = 1.0f, multibandEnabled = false, saturationDrive = 0.0f)
            avoided.add("Bus & multiband compression skipped — signal already heavily compressed (crest=${"%.1f".format(m.crestFactorDb)} dB).")
            actions.add(
                PlannedTreatmentAction(
                    id = "protect_dynamics",
                    problemIdentified = "Heavily compressed dynamics",
                    treatmentSelected = "Bypass extra compression; preserve remaining transients",
                    parameters = mapOf("compRatio" to "1.0", "multibandEnabled" to "false"),
                    expectedResult = "No additional crest-factor or LRA loss",
                    potentialRisks = "Cannot undo pre-existing brickwall limiting.",
                    verificationMetrics = listOf("crestFactorDb", "loudnessRangeLu"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("PHASE_PROBLEM" in codes) {
            needMaster = true
            master = master.copy(stereoWidth = 0.85f, monoMakerHz = 140f)
            avoided.add("Stereo widening disabled due to negative phase correlation (${"%.2f".format(m.stereoCorrelation)}).")
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_phase",
                    problemIdentified = "Negative stereo phase correlation (${"%.2f".format(m.stereoCorrelation)})",
                    treatmentSelected = "Cautious stereo narrowing (0.85) + Mono-maker below 140 Hz",
                    parameters = mapOf("stereoWidth" to "0.85", "monoMakerHz" to "140"),
                    expectedResult = "Improved mono compatibility and positive correlation",
                    potentialRisks = "Slightly narrower soundstage in exchange for safe playback.",
                    verificationMetrics = listOf("stereoCorrelation"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("ELEVATED_NOISE_FLOOR" in codes) {
            needClean = true
            clean = clean.copy(noiseGateEnabled = true, noiseGateThresholdDb = -48f, deHumEnabled = true)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_noise",
                    problemIdentified = "Elevated estimated noise floor (${"%.1f".format(report.estimations.noiseFloorEstimateDbfs)} dBFS)",
                    treatmentSelected = "Gentle noise gate (-48 dB) + de-hum notch",
                    parameters = mapOf("noiseGateEnabled" to "true", "noiseGateThresholdDb" to "-48", "deHumEnabled" to "true"),
                    expectedResult = "Reduced idle hiss/hum between phrases",
                    potentialRisks = "Gate may clip very soft decay tails if threshold is too high.",
                    verificationMetrics = listOf("totalSilenceMs", "rmsDbfs"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("SPECTRAL_PROMINENCE" in codes) {
            needClean = true
            val ex = report.estimations.spectralProminenceExcessDb
            val strength = (0.55f + ((ex - 8.5).toFloat() * 0.04f)).coerceIn(0.55f, 0.90f)
            clean = clean.copy(
                spectralProminenceEnabled = true,
                spectralProminenceStrength = strength,
                spectralProminenceThresholdDb = 5.5f
            )
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_spectral_prominence",
                    problemIdentified = "Spectral prominence at ${report.estimations.spectralProminenceBandLabel} (+${"%.1f".format(ex)} dB)",
                    treatmentSelected = "STFT Anti-Prominence Cleaner (${(strength * 100).toInt()}%, thresh 5.5 dB)",
                    parameters = mapOf(
                        "spectralProminenceEnabled" to "true",
                        "spectralProminenceStrength" to "%.2f".format(strength),
                        "spectralProminenceThresholdDb" to "5.5"
                    ),
                    expectedResult = "Attenuated resonant octave spike while preserving surrounding tonal balance",
                    potentialRisks = "Excessive strength on solo lead instruments may slightly soften intentional tone peaks.",
                    verificationMetrics = listOf("spectrumBandsDb", "issues"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("INFRASONIC_SUB_RUMBLE" in codes) {
            needClean = true
            val hpfHz = report.estimations.recommendedHpfHz
            clean = clean.copy(highPassEnabled = true, highPassHz = hpfHz)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_sub_rumble",
                    problemIdentified = "Infrasonic sub-bass mud (+${"%.1f".format(report.estimations.subBassRumbleExcessDb)} dB @ 31.5 Hz)",
                    treatmentSelected = "Steep linear-phase HPF at ${hpfHz.toInt()} Hz",
                    parameters = mapOf("highPassEnabled" to "true", "highPassHz" to "${hpfHz.toInt()}"),
                    expectedResult = "Removes inaudible power-wasting sub rumble, reclaiming ~1.5 dB limiter headroom",
                    potentialRisks = "Preserves musical bass kick punch (above 55 Hz).",
                    verificationMetrics = listOf("spectrumBandsDb", "crestFactorDb"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("MIDRANGE_BOXINESS" in codes) {
            needMaster = true
            val dipDb = report.estimations.recommendedLowMidDipDb
            master = master.copy(lowMidDipDb = dipDb)
            actions.add(
                PlannedTreatmentAction(
                    id = "fix_boxiness",
                    problemIdentified = "Acoustic boxiness / mud buildup (+${"%.1f".format(report.estimations.midrangeBoxinessExcessDb)} dB @ 250–500 Hz)",
                    treatmentSelected = "Targeted parametric low-mid notch at 320 Hz (${"%.1f".format(dipDb)} dB)",
                    parameters = mapOf("lowMidDipDb" to "%.1f".format(dipDb)),
                    expectedResult = "Cleans vocal chest resonance and restores instrumental clarity",
                    potentialRisks = "Subtle dip prevents mix from sounding thin.",
                    verificationMetrics = listOf("spectrumBandsDb"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if ("DULL_SPECTRAL_ROLLOFF" in codes) {
            needMaster = true
            val boostDb = report.estimations.recommendedAirBoostDb
            master = master.copy(airShelfDb = boostDb)
            actions.add(
                PlannedTreatmentAction(
                    id = "restore_air",
                    problemIdentified = "Veiled spectral rolloff (-${"%.1f".format(report.estimations.highAirDeficitDb)} dB high-air deficit)",
                    treatmentSelected = "Silk air-shelf EQ +${"%.1f".format(boostDb)} dB @ 16 kHz",
                    parameters = mapOf("airShelfDb" to "%.1f".format(boostDb)),
                    expectedResult = "Restores high-end sheen and spatial openness without harshness",
                    potentialRisks = "Does not boost sibilance or presence band.",
                    verificationMetrics = listOf("spectrumBandsDb"),
                    requiresUserApproval = requiresApproval
                )
            )
        }

        if (actions.isEmpty()) {
            avoided.add("Heavy DSP skipped — track measurements are already balanced and clean.")
        }

        val enhance = if ("HARSH_HIGHS" !in codes && "OVER_COMPRESSED" !in codes && needMaster && "CLEAN_SIGNAL" !in codes) {
            EnhanceParams(
                profileName = "V8 Gentle Polish",
                warmthDb = 0.2f,
                clarityDb = 0.4f,
                presenceDb = 0.2f,
                exciterAmount = 0.05f,
                transientPunch = 0.08f,
                stereoWidth = if (m.stereoCorrelation >= 0.25) (profile?.stereoWidth ?: 1.02f) else 1.0f
            )
        } else null

        val summary = "${actions.size} planned action(s), ${avoided.size} avoided treatment(s) [Mode: ${mode.label}]."

        return AdaptiveProcessingPlan(
            trackName = report.trackName,
            automationMode = mode,
            actions = actions,
            recommendedCleanParams = if (needClean) clean else null,
            recommendedEnhanceParams = enhance,
            recommendedMasterParams = if (needMaster) master else null,
            avoidedTreatments = avoided,
            planSummary = summary
        )
    }
}
