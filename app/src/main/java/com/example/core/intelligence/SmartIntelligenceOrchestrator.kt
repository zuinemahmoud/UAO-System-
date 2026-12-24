package com.example.core.intelligence

import android.content.Context
import com.example.core.ai.AiActionBridge
import com.example.core.ai.AiRecommendedAction
import com.example.core.models.AnalysisResult
import kotlin.math.roundToInt

/**
 * Offline native intelligence orchestrator: scores audio metrics, generates structured
 * UAO DSP actions, and validates post-processing improvements without external cloud dependencies.
 */
object SmartIntelligenceOrchestrator {

    data class AudioScoreSummary(
        val overallScore: Int,
        val loudnessScore: Int,
        val peakSafetyScore: Int,
        val stereoScore: Int
    )

    data class SmartPlan(
        val scoringBefore: AudioScoreSummary,
        val classificationLabel: String,
        val actions: List<AiRecommendedAction>,
        val explanationSummary: String
    )

    data class ValidationReport(
        val passed: Boolean,
        val summary: String,
        val scoreBefore: Int,
        val scoreAfter: Int
    )

    fun score(analysis: AnalysisResult): AudioScoreSummary {
        val peakScore = when {
            analysis.clippingSamples > 0L -> 35
            analysis.truePeakDbtp <= -1.0 -> 96
            analysis.truePeakDbtp <= -0.3 -> 78
            else -> 52
        }
        val loudnessDiff = kotlin.math.abs(analysis.lufsIntegrated - (-14.0))
        val loudScore = (100 - (loudnessDiff * 7.5)).roundToInt().coerceIn(25, 100)
        val stereoScore = if (analysis.channels < 2) 85 else when {
            analysis.stereoCorrelation >= 0.4 -> 92
            analysis.stereoCorrelation >= 0.15 -> 74
            else -> 48
        }
        val overall = ((peakScore * 0.4) + (loudScore * 0.35) + (stereoScore * 0.25)).roundToInt().coerceIn(1, 100)
        return AudioScoreSummary(
            overallScore = overall,
            loudnessScore = loudScore,
            peakSafetyScore = peakScore,
            stereoScore = stereoScore
        )
    }

    fun evaluateAndPlan(
        context: Context?,
        analysis: AnalysisResult,
        goalPrompt: String = ""
    ): SmartPlan {
        val s = score(analysis)
        val label = when {
            analysis.clippingSamples > 0L -> "Restauration prioritaire"
            s.overallScore >= 85 -> "Prêt pour diffusion"
            s.overallScore >= 65 -> "Mastering recommandé"
            else -> "Correction complète conseillée"
        }
        val actions = AiActionBridge.buildStructuredActions(
            context = context,
            analysis = analysis,
            goalPrompt = goalPrompt,
            providerLabel = "UAO Smart Intelligence (Hors ligne)"
        )
        val summary = "Score initial ${s.overallScore}/100 ($label) · " +
            "LUFS=${"%.1f".format(analysis.lufsIntegrated)}, " +
            "TP=${"%.2f".format(analysis.truePeakDbtp)} dBTP, " +
            "Clips=${analysis.clippingSamples} · ${actions.size} action(s) recommandée(s)."
        return SmartPlan(
            scoringBefore = s,
            classificationLabel = label,
            actions = actions,
            explanationSummary = summary
        )
    }

    fun validateAfterExecution(
        before: AnalysisResult,
        after: AnalysisResult
    ): ValidationReport {
        val sb = score(before).overallScore
        val sa = score(after).overallScore
        val clipOk = after.clippingSamples <= before.clippingSamples
        val peakOk = after.truePeakDbtp <= -0.1
        val passed = clipOk && peakOk
        val summary = "Validation Smart Intelligence : score $sb → $sa/100 · " +
            "TP ${"%.2f".format(before.truePeakDbtp)} → ${"%.2f".format(after.truePeakDbtp)} dBTP · " +
            "Clips ${before.clippingSamples} → ${after.clippingSamples} (${if (passed) "OK" else "À vérifier"})."
        return ValidationReport(
            passed = passed,
            summary = summary,
            scoreBefore = sb,
            scoreAfter = sa
        )
    }
}
