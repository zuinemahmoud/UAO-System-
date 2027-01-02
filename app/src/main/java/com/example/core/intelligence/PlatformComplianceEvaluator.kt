package com.example.core.intelligence

import com.example.core.models.AnalysisResult
import com.example.core.models.MasteringPlatformTarget
import com.example.core.models.PlatformCategory
import kotlin.math.abs

enum class PlatformFitStatus(val label: String) {
    UNANALYZED("À analyser"),
    COMPLIANT("Conforme"),
    LOUDNESS_DELTA("Écart LU"),
    TRUE_PEAK_HIGH("TP haut"),
    LRA_OUT_OF_RANGE("LRA hors cible")
}

data class GlobalPlatformEvaluation(
    val target: MasteringPlatformTarget,
    val status: PlatformFitStatus,
    val deltaLufs: Double?,
    val truePeakMarginDb: Double?,
    val estimatedNormalizationGainDb: Double?,
    val lraFitLabel: String,
    val statusBadge: String
)

object PlatformComplianceEvaluator {

    val defaultSelectedTargets: Set<MasteringPlatformTarget> = setOf(
        MasteringPlatformTarget.SPOTIFY,
        MasteringPlatformTarget.APPLE_MUSIC,
        MasteringPlatformTarget.YOUTUBE,
        MasteringPlatformTarget.SOUNDCLOUD,
        MasteringPlatformTarget.CLUB_CD,
        MasteringPlatformTarget.EBU_BROADCAST
    )

    fun targetsForCategory(category: PlatformCategory): List<MasteringPlatformTarget> =
        if (category == PlatformCategory.ALL) {
            MasteringPlatformTarget.entries
        } else {
            MasteringPlatformTarget.entries.filter { it.category == category }
        }

    fun evaluate(
        target: MasteringPlatformTarget,
        analysis: AnalysisResult?
    ): GlobalPlatformEvaluation {
        if (analysis == null) {
            return GlobalPlatformEvaluation(
                target = target,
                status = PlatformFitStatus.UNANALYZED,
                deltaLufs = null,
                truePeakMarginDb = null,
                estimatedNormalizationGainDb = null,
                lraFitLabel = "Recommandé ${"%.1f".format(target.recommendedLraMin)}–${"%.1f".format(target.recommendedLraMax)} LU",
                statusBadge = "À ANALYSER"
            )
        }

        val delta = analysis.lufsIntegrated - target.targetLufs
        val tpMargin = target.ceilingDbtp - analysis.truePeakDbtp
        val tpOk = analysis.truePeakDbtp <= target.ceilingDbtp + 0.05
        val lufsOk = abs(delta) <= 1.5
        val lraOk = analysis.loudnessRangeLu in (target.recommendedLraMin - 1.0)..(target.recommendedLraMax + 1.5)

        val normGain = when {
            target == MasteringPlatformTarget.BANDCAMP || target == MasteringPlatformTarget.SOUNDCLOUD -> 0.0
            analysis.lufsIntegrated > target.targetLufs -> target.targetLufs - analysis.lufsIntegrated
            else -> (target.targetLufs - analysis.lufsIntegrated).coerceAtMost(
                (target.ceilingDbtp - analysis.truePeakDbtp).coerceAtLeast(0.0)
            )
        }

        val status = when {
            !tpOk -> PlatformFitStatus.TRUE_PEAK_HIGH
            !lufsOk -> PlatformFitStatus.LOUDNESS_DELTA
            !lraOk -> PlatformFitStatus.LRA_OUT_OF_RANGE
            else -> PlatformFitStatus.COMPLIANT
        }

        val badge = when (status) {
            PlatformFitStatus.UNANALYZED -> "À ANALYSER"
            PlatformFitStatus.TRUE_PEAK_HIGH -> "TP HAUT (${"%+.2f".format(-tpMargin)} dB)"
            PlatformFitStatus.COMPLIANT -> "CONFORME"
            PlatformFitStatus.LRA_OUT_OF_RANGE -> "LRA ${"%.1f".format(analysis.loudnessRangeLu)} LU"
            PlatformFitStatus.LOUDNESS_DELTA -> "%+.1f LU".format(delta)
        }

        val lraLabel = if (lraOk) {
            "LRA ${"%.1f".format(analysis.loudnessRangeLu)} LU (adaptée)"
        } else {
            "LRA ${"%.1f".format(analysis.loudnessRangeLu)} vs ${"%.1f".format(target.recommendedLraMin)}–${"%.1f".format(target.recommendedLraMax)} LU"
        }

        return GlobalPlatformEvaluation(
            target = target,
            status = status,
            deltaLufs = delta,
            truePeakMarginDb = tpMargin,
            estimatedNormalizationGainDb = normGain,
            lraFitLabel = lraLabel,
            statusBadge = badge
        )
    }
}
