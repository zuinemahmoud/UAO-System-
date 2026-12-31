package com.example.core.ai

import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import kotlin.math.abs

enum class SmartAutoPriority { CRITICAL, HIGH, NORMAL, INFO }

data class SmartAutoAction(
    val title: String,
    val reason: String,
    val priority: SmartAutoPriority,
    val moduleHint: String
)

data class SmartAutoRecommendation(
    val summary: String,
    val suggestedPresetId: String,
    val suggestedTargetLufs: Float,
    val signalProfile: String,
    val confidencePercent: Int,
    val warnings: List<String>,
    val actions: List<String>,
    val rankedActions: List<SmartAutoAction> = emptyList(),
    val requiresCloudAi: Boolean = false
)

/**
 * Deterministic, 100% offline Smart Auto analyzer & conflict-resolving recommender (V4.3).
 *
 * Rules:
 * 1. Never modifies original audio files or triggers processing automatically.
 * 2. Never recommends saturation-heavy mastering presets when clipping is detected!
 * 3. Resolves conflicting issues by strict priority:
 *    CRITICAL (clipping / extreme over-compression) > HIGH (DC offset / phase inversion) > NORMAL (loudness / metadata).
 */
object SmartAutoEngine {

    fun analyzeAndRecommend(
        analysis: AnalysisResult,
        track: AudioTrackItem? = null
    ): SmartAutoRecommendation {
        val ranked = mutableListOf<SmartAutoAction>()
        val warnings = mutableListOf<String>()

        val hasClipping = analysis.clippingSamples > 0L || analysis.truePeakDbtp > -0.1
        val isHeavilyCompressed = analysis.lufsIntegrated > -9.5 || analysis.crestFactorDb < 6.0
        val isLowLoudness = analysis.lufsIntegrated < -20.0
        val hasDcOffset = abs(analysis.dcOffsetLinear) > 0.005
        val hasPhaseIssue = analysis.channels >= 2 && analysis.stereoCorrelation < 0.0

        // Distinguish likely voice/speech vs wide musical program heuristically
        val likelyVoice = analysis.channels == 1 || (analysis.loudnessRangeLu in 3.0..9.0 && analysis.crestFactorDb in 10.0..18.0 && analysis.spectrumBandsDb.size >= 8 &&
            analysis.spectrumBandsDb.subList(4, 7).average() > analysis.spectrumBandsDb.subList(0, 2).average() + 6.0)
        val signalProfile = if (likelyVoice) "Voice / Broadcast" else "Music / Program"

        if (hasClipping) {
            warnings.add("Clipping / inter-sample peak detected (${"%.2f".format(analysis.truePeakDbtp)} dBTP, ${analysis.clippingSamples} clipped samples).")
            ranked.add(
                SmartAutoAction(
                    title = "Enable True-Peak Limiting & De-Clip (-1.0 dBTP ceiling)",
                    reason = "Protects headroom without adding distortion or extra saturation.",
                    priority = SmartAutoPriority.CRITICAL,
                    moduleHint = "CLEANING / MASTER"
                )
            )
        }

        if (isHeavilyCompressed) {
            warnings.add("Over-compressed / hot signal (${"%.1f".format(analysis.lufsIntegrated)} LUFS, crest ${"%.1f".format(analysis.crestFactorDb)} dB).")
            ranked.add(
                SmartAutoAction(
                    title = "Avoid extra saturation & keep -1.0 dBTP ceiling",
                    reason = "Dynamic range is already reduced; further drive harms clarity.",
                    priority = SmartAutoPriority.HIGH,
                    moduleHint = "MASTER"
                )
            )
        }

        if (hasDcOffset) {
            warnings.add("DC offset detected (${"%.1f".format(analysis.dcOffsetDb)} dB).")
            ranked.add(
                SmartAutoAction(
                    title = "Enable DC Removal + 24 Hz High-Pass Filter",
                    reason = "DC offset wastes headroom and causes clicks on edits.",
                    priority = SmartAutoPriority.HIGH,
                    moduleHint = "CLEANING"
                )
            )
        }

        if (hasPhaseIssue) {
            warnings.add("Negative stereo phase correlation (${"%.2f".format(analysis.stereoCorrelation)}).")
            ranked.add(
                SmartAutoAction(
                    title = "Check Mono Fold-Down Compatibility",
                    reason = "Out-of-phase stereo content can cancel on phone speakers.",
                    priority = SmartAutoPriority.HIGH,
                    moduleHint = "LIVE CONSOLE"
                )
            )
        }

        val bands = analysis.spectrumBandsDb
        if (bands.size == 10) {
            val activeBands = bands.filter { it > -65.0 }
            if (activeBands.size >= 4) {
                val maxIdx = bands.indices.maxByOrNull { bands[it] } ?: 0
                val promExcess = bands[maxIdx] - activeBands.average()
                if (promExcess > 9.5) {
                    val bandLabels = listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
                    warnings.add("Spectral prominence around ${bandLabels[maxIdx]} (+${"%.1f".format(promExcess)} dB vs mean).")
                    ranked.add(
                        SmartAutoAction(
                            title = "Run Anti-Prominence Spectrale around ${bandLabels[maxIdx]}",
                            reason = "Tames narrowband resonance spike (+${"%.1f".format(promExcess)} dB) before loudness limiting.",
                            priority = if (promExcess > 12.0) SmartAutoPriority.HIGH else SmartAutoPriority.NORMAL,
                            moduleHint = "CLEANING"
                        )
                    )
                }
            }
        }

        if (isLowLoudness) {
            warnings.add("Low integrated loudness (${"%.1f".format(analysis.lufsIntegrated)} LUFS).")
            val tgt = if (likelyVoice) -16.0f else -14.0f
            ranked.add(
                SmartAutoAction(
                    title = "Normalize loudness toward ${"%.0f".format(tgt)} LUFS",
                    reason = if (hasClipping) "Use limiter-safe gain after repairing peaks first." else "Brings level to standard streaming range.",
                    priority = SmartAutoPriority.NORMAL,
                    moduleHint = "MASTER"
                )
            )
        }

        if (track != null && (track.displayName.startsWith("imported_") || track.displayName.length < 4)) {
            ranked.add(
                SmartAutoAction(
                    title = "Complete track metadata & cover artwork in Cover Studio",
                    reason = "Improves library organization and export tags.",
                    priority = SmartAutoPriority.INFO,
                    moduleHint = "METADATA / COVER STUDIO"
                )
            )
        }

        if (ranked.isEmpty()) {
            ranked.add(
                SmartAutoAction(
                    title = "Track is technically balanced — ready for reference listening or export",
                    reason = "No clipping, DC offset, phase inversion, or severe loudness issue detected.",
                    priority = SmartAutoPriority.INFO,
                    moduleHint = "EXPORT"
                )
            )
        }

        // Conflict-free preset selection (NEVER suggest saturation-heavy presets when clipping/hot!)
        val suggestedPreset = when {
            hasClipping || isHeavilyCompressed || hasPhaseIssue -> "builtin_flat"
            isLowLoudness && likelyVoice -> "builtin_podcast"
            isLowLoudness -> "builtin_night"
            else -> "builtin_flat"
        }

        val targetLufs = when {
            likelyVoice -> -16.0f
            else -> -14.0f
        }

        // Honest deterministic confidence based on available telemetry quality
        var confidence = 70
        if (analysis.durationMs >= 5_000L) confidence += 10
        if (analysis.spectrumBandsDb.size >= 8) confidence += 8
        if (analysis.channels >= 2) confidence += 4
        if (hasClipping && isLowLoudness) confidence -= 10 // Conflicting peaks + quiet program lowers certainty
        confidence = confidence.coerceIn(45, 95)

        val sortedActions = ranked.sortedBy { it.priority.ordinal }
        val summary = if (warnings.isEmpty()) {
            "Clean $signalProfile profile (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP)."
        } else {
            "${warnings.size} issue(s) ranked ($signalProfile, ${confidence}% confidence). Safe preset: $suggestedPreset."
        }

        return SmartAutoRecommendation(
            summary = summary,
            suggestedPresetId = suggestedPreset,
            suggestedTargetLufs = targetLufs,
            signalProfile = signalProfile,
            confidencePercent = confidence,
            warnings = warnings,
            actions = sortedActions.map { it.title },
            rankedActions = sortedActions,
            requiresCloudAi = false
        )
    }
}
