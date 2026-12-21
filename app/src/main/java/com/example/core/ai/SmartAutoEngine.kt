package com.example.core.ai

import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem

data class SmartAutoRecommendation(
    val summary: String,
    val suggestedPresetId: String,
    val suggestedTargetLufs: Float,
    val warnings: List<String>,
    val actions: List<String>,
    val requiresCloudAi: Boolean = false
)

/**
 * 100% deterministic, offline Smart Auto analyzer & recommender.
 * Never modifies original files or uploads audio; cloud AI remains strictly optional.
 */
object SmartAutoEngine {

    fun analyzeAndRecommend(
        analysis: AnalysisResult,
        track: AudioTrackItem? = null
    ): SmartAutoRecommendation {
        val warnings = mutableListOf<String>()
        val actions = mutableListOf<String>()
        var suggestedPreset = "builtin_flat"
        var targetLufs = -14.0f

        if (analysis.clippingSamples > 0L || analysis.truePeakDbtp > -0.1) {
            warnings.add("Clipping / inter-sample peak detected (${"%.2f".format(analysis.truePeakDbtp)} dBTP, ${analysis.clippingSamples} clipped samples).")
            actions.add("Apply De-Clip / True-Peak Limiter (-1.0 dBTP ceiling).")
            suggestedPreset = "builtin_warm_master"
        }

        if (analysis.lufsIntegrated < -20.0) {
            warnings.add("Low integrated loudness (${"%.1f".format(analysis.lufsIntegrated)} LUFS).")
            actions.add("Normalize loudness toward -14 LUFS for streaming or -16 LUFS for voice.")
            suggestedPreset = "builtin_podcast"
            targetLufs = -14.0f
        } else if (analysis.lufsIntegrated > -9.5) {
            warnings.add("Heavily compressed / loud master (${"%.1f".format(analysis.lufsIntegrated)} LUFS).")
            actions.add("Preserve headroom (-1.0 dBTP ceiling) and avoid extra saturation.")
        }

        if (kotlin.math.abs(analysis.dcOffsetLinear) > 0.005) {
            warnings.add("DC offset detected (${"%.1f".format(analysis.dcOffsetDb)} dB).")
            actions.add("Enable DC removal / 24 Hz high-pass filter.")
        }

        if (analysis.channels >= 2 && analysis.stereoCorrelation < 0.0) {
            warnings.add("Negative stereo phase correlation (${"%.2f".format(analysis.stereoCorrelation)}).")
            actions.add("Check mono compatibility before final export.")
        }

        if (track != null && (track.displayName.startsWith("imported_") || track.displayName.length < 4)) {
            actions.add("Complete track metadata & cover artwork in Metadata / Cover Studio.")
        }

        if (actions.isEmpty()) {
            actions.add("Track is technically balanced — ready for reference listening or export.")
        }

        val summary = if (warnings.isEmpty()) {
            "Clean technical profile (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP)."
        } else {
            "${warnings.size} issue(s) detected locally. Recommended preset: $suggestedPreset."
        }

        return SmartAutoRecommendation(
            summary = summary,
            suggestedPresetId = suggestedPreset,
            suggestedTargetLufs = targetLufs,
            warnings = warnings,
            actions = actions,
            requiresCloudAi = false
        )
    }
}
