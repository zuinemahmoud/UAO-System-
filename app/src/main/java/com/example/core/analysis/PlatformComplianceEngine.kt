package com.example.core.analysis

import com.example.core.autopilot.LeaCalculationMetric
import com.example.core.models.AnalysisResult
import java.util.Locale
import kotlin.math.abs

enum class PlatformCategory(val label: String) {
    STREAMING("Streaming"),
    BROADCAST("Broadcast / TV"),
    PODCAST("Podcast / Voix")
}

enum class TargetProvenance(val label: String) {
    OFFICIAL_STANDARD("Norme officielle"),
    MEASURED_COMMUNITY("Cible mesurée / documentée")
}

enum class ComplianceVerdict(val label: String) {
    CONFORME("Conforme"),
    ATTENUATION("Atténué par la plateforme"),
    UNDER_TARGET("Plus faible que la cible"),
    PEAK_EXCEEDED("True Peak dépassé")
}

data class PlatformTargetSpec(
    val id: String,
    val name: String,
    val category: PlatformCategory,
    val targetLufs: Double,
    val ceilingDbtp: Double,
    val toleranceLu: Double,
    val provenance: TargetProvenance,
    val notes: String,
    val turnsUpQuietAudio: Boolean = false
)

data class PlatformComplianceEvaluation(
    val spec: PlatformTargetSpec,
    val deltaFromTargetLu: Double,
    val appliedGainDeltaDb: Double,
    val predictedTruePeakDbtp: Double,
    val peakMarginDb: Double,
    val verdict: ComplianceVerdict,
    val explanation: String
)

data class AdvancedAcousticDiagnostics(
    val crestFactorDb: Double,
    val ispOverheadDb: Double,
    val dynamicProfile: String,
    val stereoHealth: String,
    val loudnessRangeLu: Double,
    val mathBreakdown: List<LeaCalculationMetric>,
    val forensicHighlights: List<String>
)

/**
 * Unified comparison & compliance engine covering major streaming platforms,
 * broadcast loudness regulations, and transparent DSP math (for Léa & Studio Analyze/Compare).
 */
object PlatformComplianceEngine {

    val allSpecs: List<PlatformTargetSpec> = listOf(
        PlatformTargetSpec(
            id = "spotify",
            name = "Spotify",
            category = PlatformCategory.STREAMING,
            targetLufs = -14.0,
            ceilingDbtp = -1.0,
            toleranceLu = 1.5,
            provenance = TargetProvenance.OFFICIAL_STANDARD,
            notes = "Normalisation loudness standard (-14 LUFS) · Quiet -19 / Loud -11"
        ),
        PlatformTargetSpec(
            id = "apple_music",
            name = "Apple Music",
            category = PlatformCategory.STREAMING,
            targetLufs = -16.0,
            ceilingDbtp = -1.0,
            toleranceLu = 1.5,
            provenance = TargetProvenance.OFFICIAL_STANDARD,
            notes = "Sound Check officiel · privilégie la dynamique"
        ),
        PlatformTargetSpec(
            id = "youtube",
            name = "YouTube",
            category = PlatformCategory.STREAMING,
            targetLufs = -14.0,
            ceilingDbtp = -1.0,
            toleranceLu = 1.5,
            provenance = TargetProvenance.MEASURED_COMMUNITY,
            notes = "Plafond de normalisation mesuré (~-14 LUFS) · ne relève pas les titres calmes"
        ),
        PlatformTargetSpec(
            id = "tidal",
            name = "Tidal",
            category = PlatformCategory.STREAMING,
            targetLufs = -14.0,
            ceilingDbtp = -1.0,
            toleranceLu = 1.5,
            provenance = TargetProvenance.MEASURED_COMMUNITY,
            notes = "Normalisation album/piste autour de -14 LUFS"
        ),
        PlatformTargetSpec(
            id = "amazon_music",
            name = "Amazon Music",
            category = PlatformCategory.STREAMING,
            targetLufs = -14.0,
            ceilingDbtp = -2.0,
            toleranceLu = 1.5,
            provenance = TargetProvenance.MEASURED_COMMUNITY,
            notes = "Cible ~-14 LUFS · plafond -2.0 dBTP recommandé contre les artefacts lossy"
        ),
        PlatformTargetSpec(
            id = "deezer",
            name = "Deezer",
            category = PlatformCategory.STREAMING,
            targetLufs = -15.0,
            ceilingDbtp = -1.0,
            toleranceLu = 1.5,
            provenance = TargetProvenance.MEASURED_COMMUNITY,
            notes = "Normalisation mesurée autour de -15 LUFS"
        ),
        PlatformTargetSpec(
            id = "soundcloud",
            name = "SoundCloud",
            category = PlatformCategory.STREAMING,
            targetLufs = -14.0,
            ceilingDbtp = -1.0,
            toleranceLu = 2.0,
            provenance = TargetProvenance.MEASURED_COMMUNITY,
            notes = "Recommandation mastering streaming pour éviter la saturation d'encodage"
        ),
        PlatformTargetSpec(
            id = "podcast_aes",
            name = "Podcast AES / Apple",
            category = PlatformCategory.PODCAST,
            targetLufs = -16.0,
            ceilingDbtp = -1.5,
            toleranceLu = 1.5,
            provenance = TargetProvenance.OFFICIAL_STANDARD,
            notes = "Recommandation AES TD1008 (-16 LUFS stéréo · -19 LUFS mono)"
        ),
        PlatformTargetSpec(
            id = "ebu_r128",
            name = "EBU R128 (Broadcast)",
            category = PlatformCategory.BROADCAST,
            targetLufs = -23.0,
            ceilingDbtp = -1.0,
            toleranceLu = 0.5,
            provenance = TargetProvenance.OFFICIAL_STANDARD,
            notes = "Norme européenne TV/Radio (-23.0 ±0.5 LUFS · -1.0 dBTP · LRA <= 18 LU)",
            turnsUpQuietAudio = true
        ),
        PlatformTargetSpec(
            id = "atsc_a85",
            name = "ATSC A/85 (US TV)",
            category = PlatformCategory.BROADCAST,
            targetLufs = -24.0,
            ceilingDbtp = -2.0,
            toleranceLu = 2.0,
            provenance = TargetProvenance.OFFICIAL_STANDARD,
            notes = "CALM Act (-24.0 ±2.0 LKFS · plafond -2.0 dBTP)",
            turnsUpQuietAudio = true
        )
    )

    private fun fmt(v: Double, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", v)

    private fun fmtSigned(v: Double, decimals: Int = 1): String {
        val s = fmt(v, decimals)
        return if (v >= 0.0) "+$s" else s
    }

    fun evaluateTrack(
        analysis: AnalysisResult,
        categoryFilter: PlatformCategory? = null
    ): List<PlatformComplianceEvaluation> {
        val specs = if (categoryFilter == null) allSpecs else allSpecs.filter { it.category == categoryFilter }
        return specs.map { spec -> evaluateSingle(analysis, spec) }
    }

    fun evaluateSingle(analysis: AnalysisResult, spec: PlatformTargetSpec): PlatformComplianceEvaluation {
        val delta = analysis.lufsIntegrated - spec.targetLufs
        val appliedGain = when {
            delta > 0.0 -> -delta // platform turns loud tracks down
            spec.turnsUpQuietAudio -> -delta
            else -> 0.0 // streaming platforms generally do not boost overly quiet tracks above peak safety
        }
        val predictedTp = analysis.truePeakDbtp + appliedGain
        val peakMargin = spec.ceilingDbtp - analysis.truePeakDbtp
        val predictedMargin = spec.ceilingDbtp - predictedTp

        val verdict = when {
            predictedMargin < -0.05 || (appliedGain >= 0.0 && analysis.truePeakDbtp > spec.ceilingDbtp + 0.05) ->
                ComplianceVerdict.PEAK_EXCEEDED
            delta > spec.toleranceLu ->
                ComplianceVerdict.ATTENUATION
            delta < -spec.toleranceLu ->
                ComplianceVerdict.UNDER_TARGET
            else ->
                ComplianceVerdict.CONFORME
        }

        val explanation = when (verdict) {
            ComplianceVerdict.CONFORME ->
                "Niveau adapté (${fmtSigned(delta)} LU) · marge True Peak ${fmtSigned(peakMargin)} dB."
            ComplianceVerdict.ATTENUATION ->
                "La plateforme atténuera d'environ ${fmt(delta)} dB (pic projeté ${fmt(predictedTp, 2)} dBTP)."
            ComplianceVerdict.UNDER_TARGET ->
                "${fmt(abs(delta))} LU sous la cible : gain recommandé avant limiteur sans saturer."
            ComplianceVerdict.PEAK_EXCEEDED ->
                "True Peak mesuré (${fmt(analysis.truePeakDbtp, 2)} dBTP) au-dessus du plafond (${fmt(spec.ceilingDbtp)} dBTP) : risque de distorsion codec."
        }

        return PlatformComplianceEvaluation(
            spec = spec,
            deltaFromTargetLu = delta,
            appliedGainDeltaDb = appliedGain,
            predictedTruePeakDbtp = predictedTp,
            peakMarginDb = peakMargin,
            verdict = verdict,
            explanation = explanation
        )
    }

    fun buildAdvancedDiagnostics(
        analysis: AnalysisResult,
        forensic: ForensicAudioReport? = null,
        selectedTarget: PlatformTargetSpec = allSpecs.first()
    ): AdvancedAcousticDiagnostics {
        val ispOverhead = (analysis.truePeakDbtp - analysis.samplePeakDbfs).coerceAtLeast(0.0)
        val eval = evaluateSingle(analysis, selectedTarget)
        val gainNeeded = selectedTarget.targetLufs - analysis.lufsIntegrated
        val projectedPeakAfterGain = analysis.truePeakDbtp + gainNeeded

        val dynamicProfile = when {
            analysis.crestFactorDb < 7.0 -> "Très compressé / dense (Crest ${fmt(analysis.crestFactorDb)} dB)"
            analysis.crestFactorDb <= 13.5 -> "Équilibré pour streaming moderne (Crest ${fmt(analysis.crestFactorDb)} dB)"
            else -> "Large réserve dynamique (Crest ${fmt(analysis.crestFactorDb)} dB)"
        }

        val stereoHealth = when {
            analysis.channels == 1 -> "Signal Mono (corrélation 1.00)"
            analysis.stereoCorrelation < 0.0 -> "Alerte hors-phase (${fmt(analysis.stereoCorrelation, 2)}) · risque d'annulation en mono"
            analysis.stereoCorrelation < 0.25 -> "Stéréo très large (${fmt(analysis.stereoCorrelation, 2)}) · vérifier compatibilité mono"
            else -> "Phase stéréo saine (${fmt(analysis.stereoCorrelation, 2)})"
        }

        val math = listOf(
            LeaCalculationMetric(
                label = "Écart vers ${selectedTarget.name}",
                formula = "ΔG = ${fmt(selectedTarget.targetLufs)} − (${fmt(analysis.lufsIntegrated)})",
                value = "${fmtSigned(gainNeeded)} LU",
                impact = eval.verdict.label,
                isWarning = eval.verdict != ComplianceVerdict.CONFORME
            ),
            LeaCalculationMetric(
                label = "Pic projeté au plafond ${selectedTarget.name}",
                formula = "TP_proj = ${fmt(analysis.truePeakDbtp, 2)} + (${fmtSigned(gainNeeded)})",
                value = "${fmt(projectedPeakAfterGain, 2)} dBTP (limite ${fmt(selectedTarget.ceilingDbtp)})",
                impact = if (projectedPeakAfterGain > selectedTarget.ceilingDbtp) {
                    "Limiteur True Peak indispensable (-${fmt(projectedPeakAfterGain - selectedTarget.ceilingDbtp, 2)} dB)"
                } else {
                    "Passe sous le plafond sans écrêtage"
                },
                isWarning = projectedPeakAfterGain > selectedTarget.ceilingDbtp
            ),
            LeaCalculationMetric(
                label = "Facteur de crête (Crest Factor)",
                formula = "CF = Peak(${fmt(analysis.samplePeakDbfs, 2)}) − RMS(${fmt(analysis.rmsDbfs)})",
                value = "${fmt(analysis.crestFactorDb)} dB",
                impact = dynamicProfile,
                isWarning = analysis.crestFactorDb < 6.5
            ),
            LeaCalculationMetric(
                label = "Surtension inter-échantillons (ISP 4×)",
                formula = "ISP = TruePeak(${fmt(analysis.truePeakDbtp, 2)}) − SamplePeak(${fmt(analysis.samplePeakDbfs, 2)})",
                value = "+${fmt(ispOverhead, 2)} dB",
                impact = if (ispOverhead > 0.6) "Pics inter-échantillons notables : conserver >= -1.0 dBTP" else "Pics maîtrisés",
                isWarning = ispOverhead > 1.0
            ),
            LeaCalculationMetric(
                label = "Étendue dynamique (LRA · EBU Tech 3342)",
                formula = "P95 − P10 sur blocs court-terme (fenêtre -70 LUFS / -20 LU)",
                value = "${fmt(analysis.loudnessRangeLu)} LU",
                impact = when {
                    analysis.loudnessRangeLu < 3.0 -> "Dynamique très serrée (Master club / dense)"
                    analysis.loudnessRangeLu > 14.0 -> "Très dynamique (Classique / Cinéma / Live)"
                    else -> "Plage adaptée aux plateformes"
                }
            )
        )

        val highlights = buildList {
            if (forensic != null) {
                val m = forensic.metrics
                add("Plancher de bruit estimé : ${fmt(m.noiseFloorDbfs)} dBFS · Balance L/R : ${fmtSigned(m.stereoBalanceDb, 2)} dB")
                add("Largeur Side/Mid : ${fmt(m.stereoWidthRatio * 100.0, 0)}% · Pics potentiels >= -0.15 dBFS : ${m.potentialClippingSamples}")
                if (m.hum50HzRatio > 0.08 || m.hum60HzRatio > 0.08) {
                    add("Alerte ronflette secteur : 50 Hz=${fmt(m.hum50HzRatio * 100, 1)}% · 60 Hz=${fmt(m.hum60HzRatio * 100, 1)}%")
                }
                if (m.clickTransientsDetected > 0) {
                    add("Transitoires impulsionnels / clics détectés : ${m.clickTransientsDetected}")
                }
                add("Silences d'entrée/sortie : début ${m.leadingSilenceMs} ms · fin ${m.trailingSilenceMs} ms")
            } else {
                add("DC Offset : ${fmt(analysis.dcOffsetDb)} dBFS (${String.format(Locale.US, "%.4f", analysis.dcOffsetLinear)})")
                add("Silences détectés : ${analysis.silenceRegions.size} zone(s) · total ${analysis.totalSilenceMs} ms")
            }
        }

        return AdvancedAcousticDiagnostics(
            crestFactorDb = analysis.crestFactorDb,
            ispOverheadDb = ispOverhead,
            dynamicProfile = dynamicProfile,
            stereoHealth = stereoHealth,
            loudnessRangeLu = analysis.loudnessRangeLu,
            mathBreakdown = math,
            forensicHighlights = highlights
        )
    }
}
