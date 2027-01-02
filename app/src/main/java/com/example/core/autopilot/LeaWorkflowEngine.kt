package com.example.core.autopilot

import com.example.core.models.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Single transparent calculation performed by Léa (100% offline DSP math).
 */
data class LeaCalculationMetric(
    val label: String,
    val formula: String,
    val value: String,
    val impact: String,
    val isWarning: Boolean = false
)

/**
 * Ordered step inside a workflow proposed by Léa.
 */
data class LeaWorkflowStep(
    val order: Int,
    val title: String,
    val module: ModuleType,
    val detail: String,
    val estimatedSeconds: Int = 5
)

/**
 * Executable, non-destructive workflow calculated and proposed by Léa.
 * Clicking "Appliquer" injects the real DSP parameters into UaoViewModel
 * (preserving the original audio file) and opens or executes the target module.
 */
data class LeaWorkflowPlan(
    val id: String,
    val title: String,
    val category: String,
    val summary: String,
    val rationale: String,
    val targetModule: ModuleType,
    val targetLufs: Float? = null,
    val ceilingDbtp: Float? = null,
    val calculations: List<LeaCalculationMetric> = emptyList(),
    val steps: List<LeaWorkflowStep> = emptyList(),
    val recommendedMasterParams: MasterParams? = null,
    val recommendedCleanParams: CleanParams? = null,
    val recommendedEnhanceParams: EnhanceParams? = null,
    val recommendedExportParams: ExportParams? = null,
    val v10PresetId: String? = null,
    val confidence: Float = 0.85f,
    val safetyNote: String = "Original préservé · traitement non destructif"
)

/**
 * 100% offline calculation & workflow planner for Léa.
 * Computes exact gain deltas, limiter ceilings, compressor thresholds/ratios/makeup,
 * HPF cutoffs, stereo mono-maker recommendations, and RAM-aware processing parameters.
 */
object LeaWorkflowEngine {

    private fun fmt(v: Double, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", v)

    private fun fmtSigned(v: Double, decimals: Int = 1): String {
        val s = fmt(v, decimals)
        return if (v >= 0.0) "+$s" else s
    }

    /**
     * Generates a prioritized list of calculated workflows based on real track metrics,
     * available RAM, and optional user intent text (French or English).
     */
    fun proposeWorkflows(
        track: AudioTrackItem?,
        analysis: AnalysisResult?,
        userQuery: String = "",
        availableRamMb: Long = 2048L,
        totalRamMb: Long = 4096L
    ): List<LeaWorkflowPlan> {
        val q = userQuery.trim().lowercase(Locale.ROOT)
        val measuredLufs = analysis?.lufsIntegrated ?: track?.lastLufs ?: -18.0
        val measuredTp = analysis?.truePeakDbtp ?: track?.lastTruePeakDb ?: -1.5
        val measuredCrest = analysis?.crestFactorDb ?: 12.0
        val measuredCorr = analysis?.stereoCorrelation ?: 0.72
        val measuredClips = analysis?.clippingSamples ?: track?.lastClippingCount ?: 0L
        val measuredDcDb = analysis?.dcOffsetDb ?: -72.0
        val durationSec = ((analysis?.durationMs ?: track?.durationMs ?: 180_000L) / 1000L).coerceAtLeast(1L)
        val hasMeasuredMetrics = analysis != null || track?.lastLufs != null

        val safeChunkFrames = when {
            availableRamMb < 768L -> 512
            availableRamMb < 1536L -> 1024
            availableRamMb < 3072L -> 2048
            else -> 4096
        }
        val ramMarginPct = if (totalRamMb > 0) ((availableRamMb * 100.0) / totalRamMb).roundToInt() else 50
        val ramMetric = LeaCalculationMetric(
            label = "Budget RAM & bloc DSP",
            formula = "$availableRamMb Mo libres / $totalRamMb Mo ($ramMarginPct %)",
            value = "$safeChunkFrames frames/bloc",
            impact = if (availableRamMb < 768L) "Mode éco séquentiel recommandé" else "Marge confortable",
            isWarning = availableRamMb < 512L
        )

        val plans = mutableListOf<LeaWorkflowPlan>()

        // 1. Streaming / Spotify Master Calculation
        val spotifyTarget = -14.0
        val spotifyCeiling = -1.0
        val spotifyDelta = (spotifyTarget - measuredLufs).coerceIn(-12.0, 12.0)
        val spotifyHeadroom = spotifyCeiling - measuredTp
        val spotifyRatio = when {
            measuredCrest >= 16.0 -> 2.8f
            measuredCrest >= 12.0 -> 2.3f
            measuredCrest <= 8.0 -> 1.5f
            else -> 2.0f
        }
        val spotifyThresh = (-14.0 - (measuredCrest - 10.0) * 0.6).coerceIn(-22.0, -12.0).toFloat()
        val spotifyMakeup = (spotifyDelta * 0.35).coerceIn(0.0, 4.0)
        val spotifyMonoHz = if (measuredCorr < 0.35) 140f else 110f

        plans.add(
            LeaWorkflowPlan(
                id = "lea_streaming_14",
                title = "Master Streaming (-14 LUFS)",
                category = "Mastering",
                summary = "Gain calculé ${fmtSigned(spotifyDelta)} dB · Plafond -1.0 dBTP · Comp ${fmt(spotifyRatio.toDouble())}:1",
                rationale = if (hasMeasuredMetrics) {
                    "Mesure actuelle : ${fmt(measuredLufs)} LUFS, crête ${fmt(measuredTp)} dBTP, facteur de crête ${fmt(measuredCrest)} dB."
                } else {
                    "Cible normalisée Spotify/YouTube (-14 LUFS / -1.0 dBTP) prête à ajuster après analyse."
                },
                targetModule = ModuleType.MASTER,
                targetLufs = spotifyTarget.toFloat(),
                ceilingDbtp = spotifyCeiling.toFloat(),
                calculations = listOf(
                    LeaCalculationMetric(
                        label = "Delta Loudness (LUFS)",
                        formula = "-14.0 − (${fmt(measuredLufs)})",
                        value = "${fmtSigned(spotifyDelta)} dB",
                        impact = if (spotifyDelta > 0) "Compensation vers +${fmt(spotifyDelta)} dB" else "Atténuation de ${fmt(abs(spotifyDelta))} dB"
                    ),
                    LeaCalculationMetric(
                        label = "Marge True Peak",
                        formula = "-1.0 − (${fmt(measuredTp)})",
                        value = "${fmtSigned(spotifyHeadroom)} dBTP",
                        impact = if (spotifyHeadroom < 0) "Dépassement détecté : limiteur strict requis" else "Marge de crête sécurisée",
                        isWarning = spotifyHeadroom < 0
                    ),
                    LeaCalculationMetric(
                        label = "Compresseur dynamique",
                        formula = "DR/Crête ${fmt(measuredCrest)} dB → ratio adaptatif",
                        value = "${fmt(spotifyThresh.toDouble())} dB · ${fmt(spotifyRatio.toDouble())}:1 · +${fmt(spotifyMakeup)} dB",
                        impact = "Préserve les transitoires sans pompage"
                    ),
                    LeaCalculationMetric(
                        label = "Mono-maker graves",
                        formula = "Corrélation stéréo ${fmt(measuredCorr, 2)}",
                        value = "${spotifyMonoHz.roundToInt()} Hz",
                        impact = if (measuredCorr < 0.35) "Phase fragile : recentrage grave renforcé" else "Assise basse centrée",
                        isWarning = measuredCorr < 0.2
                    ),
                    ramMetric
                ),
                steps = listOf(
                    LeaWorkflowStep(1, "Analyse BS.1770-4", ModuleType.ANALYZE, "Vérifie LUFS, True Peak, DR et corrélation", 3),
                    LeaWorkflowStep(2, "Master V9 adaptatif", ModuleType.MASTER, "Cible -14 LUFS, plafond -1.0 dBTP, HPF 28 Hz", (durationSec / 8).toInt().coerceIn(5, 30)),
                    LeaWorkflowStep(3, "Comparaison A/B", ModuleType.COMPARE, "Écoute à niveau égalisé avant validation", 2)
                ),
                recommendedMasterParams = MasterParams(
                    presetName = "Léa · Streaming -14 LUFS",
                    targetLufs = spotifyTarget.toFloat(),
                    ceilingDbtp = spotifyCeiling.toFloat(),
                    highPassHz = 28f,
                    lowShelfDb = 0.6f,
                    lowMidDipDb = -0.8f,
                    presenceDb = 0.9f,
                    airShelfDb = 1.0f,
                    monoMakerHz = spotifyMonoHz,
                    compThresholdDb = spotifyThresh,
                    compRatio = spotifyRatio,
                    stereoWidth = if (measuredCorr < 0.35) 1.0f else 1.08f,
                    outputBitDepth = 24
                ),
                v10PresetId = "streaming_optimized",
                confidence = if (hasMeasuredMetrics) 0.93f else 0.78f
            )
        )

        // 2. Restoration / De-Clip / Noise / De-Reverb / Spectral Prominence Workflow
        val needsClipRepair = measuredClips > 0 || measuredTp > -0.2
        val needsDcFix = measuredDcDb > -48.0
        val bands = analysis?.spectrumBandsDb.orEmpty()
        val activeBands = bands.filter { it > -65.0 }
        val bandLabels = listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
        val promIdx = if (bands.size == 10) bands.indices.maxByOrNull { bands[it] } ?: -1 else -1
        val promExcess = if (bands.size == 10 && activeBands.size >= 4 && promIdx in 0..9) {
            (bands[promIdx] - activeBands.average()).coerceAtLeast(0.0)
        } else 0.0
        val promBandLabel = if (promIdx in 0..9) bandLabels[promIdx] else "moyenne"
        val wantsProminence = q.contains("prominence") || q.contains("résonan") || q.contains("resonan") || q.contains("pic") || q.contains("agressif") || q.contains("spectral")
        val needsProminenceFix = promExcess > 9.0 || wantsProminence || analysis?.issues?.any { it.contains("prominence", ignoreCase = true) } == true
        val promStrength = if (promExcess > 9.0) (0.55f + ((promExcess - 9.0).toFloat() * 0.04f)).coerceIn(0.55f, 0.90f) else 0.65f
        val cleanHpf = if (q.contains("podcast") || q.contains("voix") || q.contains("voice")) 55f else 34f
        val cleanDeHum = q.contains("hum") || q.contains("50") || q.contains("60") || q.contains("buzz")
        val cleanDeHumHz = if (q.contains("60")) 60 else 50
        val cleanGate = q.contains("bruit") || q.contains("noise") || q.contains("silence") || q.contains("gate")

        plans.add(
            LeaWorkflowPlan(
                id = "lea_restore_rescue",
                title = if (needsClipRepair) "Sauvetage Clipping & Restauration" else "Nettoyage & Restauration Studio",
                category = "Restauration",
                summary = "HPF ${cleanHpf.roundToInt()} Hz · De-Clip ${if (needsClipRepair) "ACTIF" else "auto"} · Anti-Prominence ${if (needsProminenceFix) "ACTIF" else "prêt"} · De-Hum ${if (cleanDeHum) "${cleanDeHumHz} Hz" else "prêt"}",
                rationale = when {
                    needsClipRepair -> "Écrêtage détecté ($measuredClips échantillon(s), crête ${fmt(measuredTp)} dBTP). Réparation non destructive conseillée."
                    needsProminenceFix -> "Prominence spectrale détectée vers $promBandLabel (+${fmt(promExcess)} dB). L'atténuateur STFT lisse le pic avant mastering."
                    needsDcFix -> "Décalage DC mesuré à ${fmt(measuredDcDb)} dB. Suppression DC + HPF ${cleanHpf.roundToInt()} Hz recommandés."
                    else -> "Chaîne préventive douce : retrait DC, clics/impulsions et filtre passe-haut propre."
                },
                targetModule = ModuleType.CLEANING,
                calculations = listOf(
                    LeaCalculationMetric(
                        label = "Échantillons écrêtés",
                        formula = "Comptage sur crête ≥ 0 dBFS",
                        value = "$measuredClips échant.",
                        impact = if (needsClipRepair) "De-Clip activé avant limiteur" else "Signal sans écrêtage critique",
                        isWarning = needsClipRepair
                    ),
                    LeaCalculationMetric(
                        label = "Offset DC",
                        formula = "Moyenne continue du signal",
                        value = "${fmt(measuredDcDb)} dB",
                        impact = if (needsDcFix) "Correction DC obligatoire" else "Offset négligeable",
                        isWarning = needsDcFix
                    ),
                    LeaCalculationMetric(
                        label = "Prominence spectrale",
                        formula = if (promIdx in 0..9) "Pic $promBandLabel − moyenne" else "Analyse 10 bandes",
                        value = if (promExcess > 0.5) "+${fmt(promExcess)} dB ($promBandLabel)" else "Équilibré",
                        impact = if (needsProminenceFix) "Anti-Prominence STFT (${(promStrength * 100).roundToInt()}%) activé" else "Aucune résonance excessive",
                        isWarning = needsProminenceFix && promExcess > 9.0
                    ),
                    LeaCalculationMetric(
                        label = "Filtre Passe-Haut (HPF)",
                        formula = "Suppression infra-graves parasites",
                        value = "${cleanHpf.roundToInt()} Hz",
                        impact = "Libère la marge dynamique du limiteur"
                    ),
                    ramMetric
                ),
                steps = listOf(
                    LeaWorkflowStep(1, "Diagnostic défauts", ModuleType.ANALYZE, "Repère clics, DC offset, prominence spectrale et écrêtage", 3),
                    LeaWorkflowStep(2, "Nettoyage non destructif", ModuleType.CLEANING, "DC fix + HPF ${cleanHpf.roundToInt()} Hz + clics${if (needsProminenceFix) " + Anti-Prominence STFT" else ""}", 8),
                    LeaWorkflowStep(3, "Preset V10 De-Reverb/Rescue", ModuleType.MASTER, "Finition dynamique douce à -1.2 dBTP", 6)
                ),
                recommendedCleanParams = CleanParams(
                    removeDcOffset = true,
                    highPassEnabled = true,
                    highPassHz = cleanHpf,
                    deHumEnabled = cleanDeHum,
                    deHumHz = cleanDeHumHz,
                    deClipEnabled = needsClipRepair,
                    clickRepairEnabled = true,
                    clickSensitivity = if (needsClipRepair) 0.72f else 0.60f,
                    noiseGateEnabled = cleanGate,
                    noiseGateThresholdDb = -50f,
                    spectralProminenceEnabled = needsProminenceFix,
                    spectralProminenceStrength = promStrength,
                    spectralProminenceThresholdDb = if (promExcess > 12.0) 5.5f else 6.0f
                ),
                recommendedMasterParams = MasterParams(
                    presetName = "Léa · Post-Restauration Doux",
                    targetLufs = -15.0f,
                    ceilingDbtp = -1.2f,
                    highPassHz = cleanHpf,
                    compRatio = 1.9f,
                    compThresholdDb = -18f,
                    outputBitDepth = 24
                ),
                v10PresetId = if (q.contains("reverb") || q.contains("réverb") || q.contains("echo")) "dereverb_room_fix" else if (needsProminenceFix) "spectral_prominence_rescue" else "clipping_rescue",
                confidence = if (needsClipRepair || needsDcFix || needsProminenceFix) 0.95f else 0.74f
            )
        )

        // 2b. Dedicated Spectral Prominence & Resonance Cleaner Workflow
        plans.add(
            LeaWorkflowPlan(
                id = "lea_spectral_prominence_clean",
                title = "Anti-Prominence Spectrale (STFT)",
                category = "Restauration",
                summary = if (promExcess > 9.0) "Pic $promBandLabel (+${fmt(promExcess)} dB) · STFT ${(promStrength * 100).roundToInt()}% · Seuil 5.5 dB" else "Lissage résonances étroites STFT ${(promStrength * 100).roundToInt()}% · Préserve la phase",
                rationale = if (promExcess > 9.0) {
                    "La bande $promBandLabel dépasse la moyenne spectrale de +${fmt(promExcess)} dB : l'atténuateur STFT (Hann 1024 pts, OLA 50%) réduit la résonance sans ternir les autres fréquences."
                } else {
                    "Atténuateur STFT 1024-pt ciblant uniquement les pics spectraux étroits dépassant le seuil (+6.0 dB), prêt pour le mastering."
                },
                targetModule = ModuleType.CLEANING,
                calculations = listOf(
                    LeaCalculationMetric(
                        label = "Excès spectral mesuré",
                        formula = "Max(10 bandes) − moyenne active",
                        value = if (promExcess > 0.5) "+${fmt(promExcess)} dB ($promBandLabel)" else "≤ 6.0 dB",
                        impact = if (promExcess > 12.0) "Prominence critique détectée" else "Résonance modérée / prévention",
                        isWarning = promExcess > 9.0
                    ),
                    LeaCalculationMetric(
                        label = "Fenêtre STFT & Seuil",
                        formula = "Hann 1024 pts · OLA 50% · phase intacte",
                        value = "${(promStrength * 100).roundToInt()}% · seuil ${if (promExcess > 12.0) "5.5" else "6.0"} dB",
                        impact = "Réduit uniquement les fréquences saillantes"
                    ),
                    ramMetric
                ),
                steps = listOf(
                    LeaWorkflowStep(1, "Profil spectral 1024-pt", ModuleType.ANALYZE, "Mesure l'enveloppe et repère les résonances saillantes", 2),
                    LeaWorkflowStep(2, "Cleaning Anti-Prominence", ModuleType.CLEANING, "Atténuation STFT douce ${(promStrength * 100).roundToInt()}% + DC + HPF 30 Hz", 6),
                    LeaWorkflowStep(3, "Master Streaming -14 LUFS", ModuleType.MASTER, "Normalisation sans pic agressif sous -1.0 dBTP", 5)
                ),
                recommendedCleanParams = CleanParams(
                    removeDcOffset = true,
                    highPassEnabled = true,
                    highPassHz = 30f,
                    deClipEnabled = needsClipRepair,
                    clickRepairEnabled = true,
                    clickSensitivity = 0.60f,
                    spectralProminenceEnabled = true,
                    spectralProminenceStrength = promStrength,
                    spectralProminenceThresholdDb = if (promExcess > 12.0) 5.5f else 6.0f
                ),
                recommendedMasterParams = MasterParams(
                    presetName = "Léa · Post-Prominence Équilibré",
                    targetLufs = -14.0f,
                    ceilingDbtp = -1.0f,
                    highPassHz = 30f,
                    outputBitDepth = 24
                ),
                v10PresetId = "spectral_prominence_rescue",
                confidence = if (needsProminenceFix) 0.96f else 0.71f
            )
        )

        // 3. Podcast / Broadcast / Voice (-16 LUFS)
        val podcastDelta = (-16.0 - measuredLufs).coerceIn(-12.0, 12.0)
        plans.add(
            LeaWorkflowPlan(
                id = "lea_podcast_voice",
                title = "Podcast & Voix Broadcast (-16 LUFS)",
                category = "Voix",
                summary = "Gain ${fmtSigned(podcastDelta)} dB · HPF 48 Hz · Plafond -1.5 dBTP · Présence +1.6 dB",
                rationale = "Optimisé pour l'intelligibilité vocale (Apple Podcasts / YouTube Voice / Radio) avec marge -1.5 dBTP.",
                targetModule = ModuleType.MASTER,
                targetLufs = -16.0f,
                ceilingDbtp = -1.5f,
                calculations = listOf(
                    LeaCalculationMetric(
                        label = "Delta Voix (-16 LUFS)",
                        formula = "-16.0 − (${fmt(measuredLufs)})",
                        value = "${fmtSigned(podcastDelta)} dB",
                        impact = "Niveau constant confortable au casque"
                    ),
                    LeaCalculationMetric(
                        label = "Réduction sibilance & plosives",
                        formula = "HPF 48 Hz + De-Esser 0.42",
                        value = "48 Hz / 6.8 kHz",
                        impact = "Voix nette sans agressivité"
                    ),
                    LeaCalculationMetric(
                        label = "Compression broadcast",
                        formula = "Seuil -19 dB, ratio 3.0:1",
                        value = "-19 dB · 3.0:1",
                        impact = "Égalise les phrases faibles et fortes"
                    ),
                    ramMetric
                ),
                steps = listOf(
                    LeaWorkflowStep(1, "Nettoyage voix", ModuleType.CLEANING, "HPF 48 Hz, retrait DC & clics buccaux", 5),
                    LeaWorkflowStep(2, "Master Podcast -16 LUFS", ModuleType.MASTER, "Présence +1.6 dB, mono centré, -1.5 dBTP", 6),
                    LeaWorkflowStep(3, "Export FLAC ou MP3 192k", ModuleType.EXPORT, "Prêt pour diffusion podcast", 5)
                ),
                recommendedCleanParams = CleanParams(
                    removeDcOffset = true,
                    highPassEnabled = true,
                    highPassHz = 48f,
                    clickRepairEnabled = true,
                    clickSensitivity = 0.62f,
                    noiseGateEnabled = true,
                    noiseGateThresholdDb = -52f,
                    spectralProminenceEnabled = promExcess > 9.5,
                    spectralProminenceStrength = 0.58f,
                    spectralProminenceThresholdDb = 6.5f
                ),
                recommendedMasterParams = MasterParams(
                    presetName = "Léa · Podcast -16 LUFS",
                    targetLufs = -16.0f,
                    ceilingDbtp = -1.5f,
                    highPassHz = 48f,
                    lowShelfDb = 0.1f,
                    lowMidDipDb = -1.1f,
                    presenceDb = 1.6f,
                    airShelfDb = 0.8f,
                    deEsserAmount = 0.42f,
                    monoMakerHz = 120f,
                    compThresholdDb = -19f,
                    compRatio = 3.0f,
                    stereoWidth = 1.0f,
                    outputBitDepth = 24
                ),
                recommendedEnhanceParams = EnhanceParams(
                    profileName = "Voice / Podcast",
                    warmthDb = -0.3f,
                    clarityDb = 1.2f,
                    presenceDb = 1.8f,
                    exciterAmount = 0.12f,
                    transientPunch = 0.10f,
                    stereoWidth = 1.0f,
                    targetRmsDbfs = -18.0f,
                    limiterCeilingDb = -1.5f
                ),
                v10PresetId = "podcast_broadcast",
                confidence = if (q.contains("podcast") || q.contains("voix") || q.contains("voice") || q.contains("radio")) 0.96f else 0.72f
            )
        )

        // 4. Club / Hip-Hop / Trap (-10.5 LUFS)
        val clubDelta = (-10.5 - measuredLufs).coerceIn(-12.0, 12.0)
        plans.add(
            LeaWorkflowPlan(
                id = "lea_club_punch",
                title = "Club / Trap Punch (-10.5 LUFS)",
                category = "Énergie",
                summary = "Gain ${fmtSigned(clubDelta)} dB · Sub mono 135 Hz · Soft-clip + -0.8 dBTP",
                rationale = "Densité énergétique élevée pour sono/club/rap tout en bloquant le clipping inter-échantillons.",
                targetModule = ModuleType.MASTER,
                targetLufs = -10.5f,
                ceilingDbtp = -0.8f,
                calculations = listOf(
                    LeaCalculationMetric(
                        label = "Delta Punch (-10.5 LUFS)",
                        formula = "-10.5 − (${fmt(measuredLufs)})",
                        value = "${fmtSigned(clubDelta)} dB",
                        impact = "Impact élevé type club & urbain"
                    ),
                    LeaCalculationMetric(
                        label = "Ancrage Sub-Bass",
                        formula = "Mono-maker + Low Shelf",
                        value = "135 Hz · +1.4 dB",
                        impact = "808 et kick puissants et centrés"
                    ),
                    LeaCalculationMetric(
                        label = "Limitation douce",
                        formula = "Soft-Clip + True Peak -0.8 dBTP",
                        value = "Sat 0.24 · -0.8 dBTP",
                        impact = "Préserve le punch sans distorsion dure"
                    ),
                    ramMetric
                ),
                steps = listOf(
                    LeaWorkflowStep(1, "Vérification marge", ModuleType.ANALYZE, "Controle du facteur de crête & sub", 3),
                    LeaWorkflowStep(2, "Master Club -10.5 LUFS", ModuleType.MASTER, "Multibande + soft-clip + sub mono 135 Hz", 7),
                    LeaWorkflowStep(3, "Comparaison égalisée", ModuleType.COMPARE, "Vérifie l'absence de pompage", 2)
                ),
                recommendedMasterParams = MasterParams(
                    presetName = "Léa · Club / Trap -10.5",
                    targetLufs = -10.5f,
                    ceilingDbtp = -0.8f,
                    highPassHz = 28f,
                    lowShelfDb = 1.4f,
                    lowMidDipDb = -0.9f,
                    presenceDb = 1.0f,
                    airShelfDb = 1.3f,
                    monoMakerHz = 135f,
                    saturationDrive = 0.24f,
                    softClipEnabled = true,
                    compThresholdDb = -14.5f,
                    compRatio = 3.1f,
                    stereoWidth = 1.12f,
                    outputBitDepth = 24
                ),
                v10PresetId = "hiphop_trap_sub",
                confidence = if (q.contains("club") || q.contains("trap") || q.contains("rap") || q.contains("hip") || q.contains("bass") || q.contains("fort")) 0.96f else 0.70f
            )
        )

        // 5. Archival Lossless Export Workflow
        val sampleRate = analysis?.sampleRate ?: track?.sampleRate ?: 48000
        val exportFmt = if (q.contains("mp3")) ExportFormat.MP3 else if (q.contains("wav")) ExportFormat.WAV_24 else ExportFormat.FLAC
        val estMb = ((durationSec * sampleRate * 2 * (if (exportFmt == ExportFormat.MP3) 0.04 else 3.0)) / (1024.0 * 1024.0)).coerceAtLeast(0.5)
        plans.add(
            LeaWorkflowPlan(
                id = "lea_export_archive",
                title = "Export & Archive ${exportFmt.label}",
                category = "Export",
                summary = "${sampleRate / 1000} kHz · ≈ ${fmt(estMb)} Mo estimés · Sans altération DSP",
                rationale = "Conversion vérifiée hors ligne (${exportFmt.extension.uppercase(Locale.ROOT)}) en conservant le taux d'échantillonnage source.",
                targetModule = ModuleType.EXPORT,
                calculations = listOf(
                    LeaCalculationMetric(
                        label = "Taille fichier estimée",
                        formula = "${durationSec}s · ${sampleRate} Hz · stéréo",
                        value = "≈ ${fmt(estMb)} Mo",
                        impact = "Espace disque vérifié avant écriture"
                    ),
                    LeaCalculationMetric(
                        label = "Intégrité audio",
                        formula = if (exportFmt.lossless) "Codec sans perte bit-exact" else "Encodage haute qualité offline",
                        value = exportFmt.label,
                        impact = if (exportFmt.lossless) "Qualité studio 100 % préservée" else "Compatibilité universelle"
                    ),
                    ramMetric
                ),
                steps = listOf(
                    LeaWorkflowStep(1, "Vérification empreinte", ModuleType.FINGERPRINT, "Génère la signature SHA-256 de la source", 2),
                    LeaWorkflowStep(2, "Export ${exportFmt.extension.uppercase(Locale.ROOT)}", ModuleType.EXPORT, "Transcode avec contrôle post-écriture", 6)
                ),
                recommendedExportParams = ExportParams(
                    format = exportFmt,
                    sampleRate = sampleRate,
                    channels = 2
                ),
                confidence = if (q.contains("export") || q.contains("flac") || q.contains("wav") || q.contains("mp3") || q.contains("archive") || q.contains("convert")) 0.96f else 0.68f
            )
        )

        // Prioritize plans matching the user's request keywords
        return plans.sortedByDescending { plan ->
            var score = plan.confidence
            if (q.isNotBlank()) {
                val haystack = "${plan.title} ${plan.category} ${plan.summary}".lowercase(Locale.ROOT)
                if (q.split(" ", ",", ";").any { tok -> tok.length >= 3 && haystack.contains(tok) }) {
                    score += 0.35f
                }
            }
            score
        }
    }
}
