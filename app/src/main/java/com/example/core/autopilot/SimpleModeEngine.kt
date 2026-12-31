package com.example.core.autopilot

import android.content.Context
import com.example.core.ai.AIFallbackManager
import com.example.core.ai.AiCapability
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.intelligence.SmartIntelligenceOrchestrator
import com.example.core.models.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class SimpleGoalTarget(
    val label: String,
    val subtitle: String,
    val targetLufs: Float,
    val ceilingDbtp: Float
) {
    STREAMING("Streaming (-14 LUFS)", "Spotify, YouTube, Deezer", -14.0f, -1.0f),
    APPLE_PODCAST("Apple / Podcast (-16 LUFS)", "Apple Music, Voix, Vidéo", -16.0f, -1.2f),
    CLUB_URBAN("Club / Trap (-10.5 LUFS)", "Impact club, rap, électro", -10.5f, -0.8f),
    BROADCAST("Broadcast (-23 LUFS)", "TV, radio EBU R128", -23.0f, -1.0f),
    ARCHIVE_PURE("Archive Naturelle (-18 LUFS)", "Dynamique maximale préservée", -18.0f, -1.5f)
}

enum class SimpleStylePreset(
    val label: String,
    val subtitle: String,
    val enhanceProfile: EnhanceProfile,
    val lowShelfDb: Float,
    val lowMidDipDb: Float,
    val presenceDb: Float,
    val airShelfDb: Float,
    val compRatio: Float,
    val saturationDrive: Float,
    val stereoWidth: Float,
    val monoMakerHz: Float,
    val highPassHz: Float
) {
    BALANCED(
        "Équilibré Studio", "Polyvalent, propre et naturel",
        EnhanceProfile.BALANCED, 0.7f, -0.7f, 0.9f, 1.1f, 2.4f, 0.14f, 1.08f, 110f, 28f
    ),
    VOCAL_CLARITY(
        "Voix & Podcast", "Intelligibilité vocale & de-esser",
        EnhanceProfile.VOICE, 0.1f, -1.1f, 1.7f, 0.9f, 2.8f, 0.08f, 1.00f, 120f, 48f
    ),
    URBAN_PUNCH(
        "Urbain / Sub Punch", "Basses centrées & attaque percutante",
        EnhanceProfile.URBAN, 1.5f, -1.0f, 1.0f, 1.3f, 3.0f, 0.24f, 1.10f, 135f, 28f
    ),
    ELECTRO_WIDE(
        "Électro / Large", "Ouverture stéréo & air brillant",
        EnhanceProfile.ELECTRONIC, 1.1f, -0.8f, 0.9f, 1.6f, 2.9f, 0.20f, 1.16f, 125f, 30f
    ),
    ACOUSTIC_NATURAL(
        "Acoustique Pur", "Respect des transitoires & espace",
        EnhanceProfile.ACOUSTIC, 0.4f, -0.5f, 0.7f, 1.2f, 1.8f, 0.05f, 1.07f, 95f, 26f
    ),
    WARM_VINYL(
        "Chaud / Bande Analog", "Saturation douce & rondeur",
        EnhanceProfile.LOFI_TAPE, 1.5f, -0.2f, 0.2f, -0.4f, 2.3f, 0.30f, 1.02f, 100f, 30f
    )
}

data class SimpleModeSelections(
    val goalTarget: SimpleGoalTarget = SimpleGoalTarget.STREAMING,
    val stylePreset: SimpleStylePreset = SimpleStylePreset.BALANCED,
    val wantCleanRescue: Boolean = true,
    val wantDeHum: Boolean = false,
    val wantSpectralProminence: Boolean = false,
    val wantEnhance: Boolean = false,
    val wantMaster: Boolean = true,
    val wantWatermark: Boolean = false,
    val wantExport: Boolean = false,
    val exportFormat: ExportFormat = ExportFormat.FLAC,
    val customWish: String = ""
)

data class SimpleModeProposal(
    val headline: String,
    val aiEngineLabel: String,
    val aiDiagnosticNote: String,
    val calculationSummary: List<String>,
    val orderedSteps: List<String>,
    val pipelineConfig: PipelineConfig,
    val cleanParams: CleanParams,
    val enhanceParams: EnhanceParams,
    val masterParams: MasterParams,
    val exportParams: ExportParams,
    val watermarkStrength: WatermarkStrength = WatermarkStrength.STANDARD
)

/**
 * Coordinates the guided Mode Simple experience:
 * 1) Feeds real measured audio metrics to active AI (Local GGUF / Custom APIs + Fallback / Smart Intelligence)
 * 2) Applies user-filled preset buttons & intentions
 * 3) Builds a concrete, transparent, non-destructive DSP execution plan ready for one-tap finish.
 */
object SimpleModeEngine {

    fun defaultSelectionsFromAnalysis(analysis: AnalysisResult?): SimpleModeSelections {
        if (analysis == null) return SimpleModeSelections()
        val bands = analysis.spectrumBandsDb
        val active = bands.filter { it > -65.0 }
        val promExcess = if (bands.size == 10 && active.size >= 4) {
            ((bands.maxOrNull() ?: -96.0) - active.average()).coerceAtLeast(0.0)
        } else 0.0
        val hasProminence = promExcess > 9.5 || analysis.issues.any { it.contains("prominence", ignoreCase = true) }
        val hasIssues = analysis.clippingSamples > 0L ||
            analysis.truePeakDbtp > -0.2 ||
            analysis.dcOffsetDb > -48.0 ||
            hasProminence ||
            analysis.issues.isNotEmpty()
        val isQuiet = analysis.lufsIntegrated < -20.0
        return SimpleModeSelections(
            goalTarget = SimpleGoalTarget.STREAMING,
            stylePreset = if (isQuiet) SimpleStylePreset.ACOUSTIC_NATURAL else SimpleStylePreset.BALANCED,
            wantCleanRescue = hasIssues,
            wantSpectralProminence = hasProminence,
            wantEnhance = isQuiet,
            wantMaster = true,
            wantWatermark = false,
            wantExport = false
        )
    }

    /**
     * One-tap Automatic High-Quality proposal targeting international loudness & true-peak norms
     * (ITU-R BS.1770-4 / EBU R128). Always runs full non-destructive cleaning + enhance + mastering
     * + verified export based strictly on real measured analysis metrics.
     */
    fun buildAutoInternationalProposal(
        track: AudioTrackItem?,
        analysis: AnalysisResult,
        goalTarget: SimpleGoalTarget = SimpleGoalTarget.STREAMING,
        exportFormat: ExportFormat = ExportFormat.WAV_24
    ): SimpleModeProposal {
        val measuredLufs = analysis.lufsIntegrated
        val measuredTp = analysis.truePeakDbtp
        val measuredCorr = analysis.stereoCorrelation
        val clips = analysis.clippingSamples
        val hasHumIssue = analysis.issues.any { it.contains("hum", ignoreCase = true) || it.contains("50", true) || it.contains("60", true) }
        val autoDeHumHz = if (analysis.issues.any { it.contains("60", true) }) 60 else 50
        val autoDeClip = clips > 0L || measuredTp > -0.25
        val isQuiet = measuredLufs < -19.0
        val isVeryDynamic = analysis.crestFactorDb > 12.0
        val style = when {
            isVeryDynamic -> SimpleStylePreset.ACOUSTIC_NATURAL
            goalTarget == SimpleGoalTarget.APPLE_PODCAST -> SimpleStylePreset.VOCAL_CLARITY
            goalTarget == SimpleGoalTarget.CLUB_URBAN -> SimpleStylePreset.URBAN_PUNCH
            else -> SimpleStylePreset.BALANCED
        }
        val safeWidth = if (measuredCorr < 0.30) minOf(style.stereoWidth, 1.02f) else style.stereoWidth
        val monoHz = if (measuredCorr < 0.35) maxOf(style.monoMakerHz, 135f) else style.monoMakerHz
        val dynamicThreshold = (measuredLufs - 3.5).coerceIn(-22.0, -12.0).toFloat()
        val lufsDelta = (goalTarget.targetLufs - measuredLufs).coerceIn(-12.0, 14.0)
        val tpMargin = goalTarget.ceilingDbtp - measuredTp

        val bands = analysis.spectrumBandsDb
        val activeBands = bands.filter { it > -65.0 }
        val promExcess = if (bands.size == 10 && activeBands.size >= 4) {
            ((bands.maxOrNull() ?: -96.0) - activeBands.average()).coerceAtLeast(0.0)
        } else 0.0
        val autoProminence = promExcess > 9.0 || analysis.issues.any { it.contains("prominence", ignoreCase = true) }

        val cleanParams = CleanParams(
            removeDcOffset = true,
            highPassEnabled = true,
            highPassHz = if (style == SimpleStylePreset.VOCAL_CLARITY) 48f else style.highPassHz,
            deHumEnabled = hasHumIssue,
            deHumHz = autoDeHumHz,
            deClipEnabled = autoDeClip,
            clickRepairEnabled = true,
            clickSensitivity = if (autoDeClip) 0.72f else 0.58f,
            noiseGateEnabled = isQuiet && analysis.issues.any {
                it.contains("noise", true) || it.contains("bruit", true) || it.contains("souffle", true) || it.contains("hiss", true)
            },
            noiseGateThresholdDb = -52f,
            spectralProminenceEnabled = autoProminence,
            spectralProminenceStrength = if (promExcess > 12.0) 0.75f else 0.65f,
            spectralProminenceThresholdDb = 6.0f
        )

        val enh = style.enhanceProfile
        val enhanceParams = EnhanceParams(
            profileName = enh.label,
            warmthDb = enh.warmthDb,
            clarityDb = enh.clarityDb,
            presenceDb = enh.presenceDb,
            exciterAmount = enh.exciter,
            transientPunch = enh.transientPunch,
            stereoWidth = safeWidth,
            targetRmsDbfs = (goalTarget.targetLufs - 2.0f).coerceIn(-22f, -12f),
            limiterCeilingDb = goalTarget.ceilingDbtp
        )

        val masterParams = MasterParams(
            presetName = "Auto HQ · ${goalTarget.label}",
            targetLufs = goalTarget.targetLufs,
            ceilingDbtp = goalTarget.ceilingDbtp,
            highPassHz = style.highPassHz,
            lowShelfDb = style.lowShelfDb,
            lowMidDipDb = style.lowMidDipDb,
            presenceDb = style.presenceDb,
            airShelfDb = style.airShelfDb,
            sideAirDb = if (safeWidth > 1.05f) 0.6f else 0.2f,
            monoMakerHz = monoHz,
            deEsserAmount = if (style == SimpleStylePreset.VOCAL_CLARITY) 0.42f else 0.24f,
            multibandEnabled = true,
            saturationDrive = style.saturationDrive,
            softClipEnabled = goalTarget.targetLufs >= -12.5f,
            compThresholdDb = dynamicThreshold,
            compRatio = style.compRatio,
            stereoWidth = safeWidth,
            outputBitDepth = 24,
            useMfthReferenceChain = false
        )

        val exportParams = ExportParams(
            format = exportFormat,
            sampleRate = analysis.sampleRate.coerceIn(44100, 96000),
            channels = analysis.channels.coerceIn(1, 2),
            qualityLevel = ExportQualityLevel.MAXIMUM,
            preserveSourceSampleRate = true,
            verifyAfterExport = true
        )

        val pipelineConfig = PipelineConfig(
            enableCleaning = true,
            enableEnhance = true,
            enableMaster = true,
            enableWatermark = false,
            watermarkPayload = track?.displayName?.take(24) ?: "UAO-STUDIO",
            enableExport = true
        )

        val steps = buildList {
            add("1. Nettoyage complet (DC fix, HPF ${cleanParams.highPassHz.roundToInt()} Hz${if (autoDeClip) ", De-Clip" else ""}${if (hasHumIssue) ", De-Hum ${autoDeHumHz}Hz" else ""}${if (autoProminence) ", Anti-Prominence" else ""}, réparation clics)")
            add("2. Sublimation & clarté (${enh.label}, largeur mono-safe ${(safeWidth * 100).roundToInt()}%)")
            add("3. Mastering UAO-V9 Pro (${goalTarget.targetLufs} LUFS / ${goalTarget.ceilingDbtp} dBTP, multibande + de-esser)")
            add("4. Export vérifié : ${exportFormat.label} (fichier original intact)")
        }

        return SimpleModeProposal(
            headline = "Auto HQ · ${goalTarget.label}",
            aiEngineLabel = "UAO Auto HQ (Normes internationales)",
            aiDiagnosticNote = buildDeterministicFrenchDiagnostic(
                analysis = analysis,
                selections = SimpleModeSelections(
                    goalTarget = goalTarget,
                    stylePreset = style,
                    wantCleanRescue = true,
                    wantDeHum = hasHumIssue,
                    wantSpectralProminence = autoProminence,
                    wantEnhance = true,
                    wantMaster = true,
                    wantExport = true,
                    exportFormat = exportFormat
                ),
                lufsDelta = lufsDelta,
                tpMargin = tpMargin,
                cleanEnabled = true,
                orchestratorNote = "Chaîne complète appliquée automatiquement aux normes internationales."
            ),
            calculationSummary = listOf(
                "Volume : ${fmt(measuredLufs)} → ${goalTarget.targetLufs} LUFS (delta ${fmtSigned(lufsDelta)} dB)",
                "True Peak : ${fmt(measuredTp)} → ${goalTarget.ceilingDbtp} dBTP (marge ${fmtSigned(tpMargin)} dB)",
                "Export vérifié : ${exportFormat.label} · ${exportParams.sampleRate / 1000} kHz"
            ),
            orderedSteps = steps,
            pipelineConfig = pipelineConfig,
            cleanParams = cleanParams,
            enhanceParams = enhanceParams,
            masterParams = masterParams,
            exportParams = exportParams
        )
    }

    suspend fun buildProposal(
        context: Context,
        track: AudioTrackItem?,
        analysis: AnalysisResult,
        selections: SimpleModeSelections
    ): SimpleModeProposal {
        val measuredLufs = analysis.lufsIntegrated
        val measuredTp = analysis.truePeakDbtp
        val measuredCrest = analysis.crestFactorDb
        val measuredCorr = analysis.stereoCorrelation
        val clips = analysis.clippingSamples
        val dcWarn = analysis.dcOffsetDb > -48.0

        val goal = selections.goalTarget
        val style = selections.stylePreset
        val wishLower = selections.customWish.trim().lowercase(Locale.ROOT)

        val lufsDelta = (goal.targetLufs - measuredLufs).coerceIn(-12.0f.toDouble(), 14.0)
        val tpMargin = goal.ceilingDbtp - measuredTp
        val dynamicThreshold = (measuredLufs - 3.5).coerceIn(-22.0, -12.0).toFloat()
        val safeWidth = if (measuredCorr < 0.30) minOf(style.stereoWidth, 1.02f) else style.stereoWidth
        val monoHz = if (measuredCorr < 0.35) maxOf(style.monoMakerHz, 135f) else style.monoMakerHz
        val autoDeClip = selections.wantCleanRescue && (clips > 0L || measuredTp > -0.25)
        val autoDeHum = selections.wantDeHum || wishLower.contains("hum") || wishLower.contains("buzz") || wishLower.contains("50") || wishLower.contains("60")
        val deHumHz = if (wishLower.contains("60")) 60 else 50
        val bands = analysis.spectrumBandsDb
        val activeBands = bands.filter { it > -65.0 }
        val promExcess = if (bands.size == 10 && activeBands.size >= 4) {
            ((bands.maxOrNull() ?: -96.0) - activeBands.average()).coerceAtLeast(0.0)
        } else 0.0
        val autoProminence = selections.wantSpectralProminence ||
            promExcess > 9.0 ||
            wishLower.contains("prominence") ||
            wishLower.contains("résonan") ||
            wishLower.contains("resonan") ||
            wishLower.contains("pic") ||
            analysis.issues.any { it.contains("prominence", ignoreCase = true) }

        val cleanParams = CleanParams(
            removeDcOffset = true,
            highPassEnabled = true,
            highPassHz = if (style == SimpleStylePreset.VOCAL_CLARITY) 48f else style.highPassHz,
            deHumEnabled = autoDeHum,
            deHumHz = deHumHz,
            deClipEnabled = autoDeClip,
            clickRepairEnabled = selections.wantCleanRescue,
            clickSensitivity = if (autoDeClip) 0.72f else 0.60f,
            noiseGateEnabled = style == SimpleStylePreset.VOCAL_CLARITY || wishLower.contains("bruit") || wishLower.contains("souffle"),
            noiseGateThresholdDb = -52f,
            spectralProminenceEnabled = autoProminence,
            spectralProminenceStrength = if (promExcess > 12.0) 0.75f else 0.65f,
            spectralProminenceThresholdDb = 6.0f
        )

        val enh = style.enhanceProfile
        val enhanceParams = EnhanceParams(
            profileName = enh.label,
            warmthDb = enh.warmthDb,
            clarityDb = enh.clarityDb,
            presenceDb = enh.presenceDb,
            exciterAmount = enh.exciter,
            transientPunch = enh.transientPunch,
            stereoWidth = safeWidth,
            targetRmsDbfs = (goal.targetLufs - 2.0f).coerceIn(-22f, -12f),
            limiterCeilingDb = goal.ceilingDbtp
        )

        val masterParams = MasterParams(
            presetName = "Simple · ${style.label} (${goal.targetLufs} LUFS)",
            targetLufs = goal.targetLufs,
            ceilingDbtp = goal.ceilingDbtp,
            highPassHz = style.highPassHz,
            lowShelfDb = style.lowShelfDb,
            lowMidDipDb = style.lowMidDipDb,
            presenceDb = style.presenceDb,
            airShelfDb = style.airShelfDb,
            sideAirDb = if (safeWidth > 1.05f) 0.6f else 0.2f,
            monoMakerHz = monoHz,
            deEsserAmount = if (style == SimpleStylePreset.VOCAL_CLARITY) 0.42f else 0.22f,
            multibandEnabled = true,
            saturationDrive = style.saturationDrive,
            softClipEnabled = goal.targetLufs >= -12.5f,
            compThresholdDb = dynamicThreshold,
            compRatio = style.compRatio,
            stereoWidth = safeWidth,
            outputBitDepth = 24,
            useMfthReferenceChain = false
        )

        val exportParams = ExportParams(
            format = selections.exportFormat,
            sampleRate = analysis.sampleRate.coerceIn(44100, 96000),
            channels = analysis.channels.coerceIn(1, 2),
            qualityLevel = ExportQualityLevel.MAXIMUM,
            preserveSourceSampleRate = true,
            verifyAfterExport = true
        )

        val activeClean = selections.wantCleanRescue || autoDeClip || dcWarn || autoProminence
        val pipelineConfig = PipelineConfig(
            enableCleaning = activeClean,
            enableEnhance = selections.wantEnhance,
            enableMaster = selections.wantMaster,
            enableWatermark = selections.wantWatermark,
            watermarkPayload = track?.displayName?.take(24) ?: "UAO-STUDIO",
            enableExport = selections.wantExport
        )

        val metricsPrompt = buildString {
            appendLine("Tu es l'ingénieur du son UAO Studio. Réponds en français clair en 3 à 4 phrases courtes.")
            appendLine("Piste: ${track?.displayName ?: analysis.fileName}")
            appendLine("Métriques mesurées: LUFS=${fmt(measuredLufs)}, TruePeak=${fmt(measuredTp)} dBTP, Crest=${fmt(measuredCrest)} dB, Corrélation=${fmt(measuredCorr, 2)}, Clips=$clips, DC=${fmt(analysis.dcOffsetDb)} dB.")
            if (analysis.issues.isNotEmpty()) appendLine("Alertes DSP: ${analysis.issues.joinToString("; ")}")
            appendLine("Choix utilisateur: Cible=${goal.label}, Style=${style.label}, Clean=$activeClean, Enhance=${selections.wantEnhance}, Master=${selections.wantMaster}, Export=${if (selections.wantExport) selections.exportFormat.label else "WAV 24-bit"}.")
            if (selections.customWish.isNotBlank()) appendLine("Souhait libre: ${selections.customWish}")
            appendLine("Explique brièvement pourquoi ce traitement corrige les métriques et comment il respecte l'intention.")
        }

        val smartPlan = SmartIntelligenceOrchestrator.evaluateAndPlan(
            context = context,
            analysis = analysis,
            goalPrompt = "${goal.label} ${style.label} ${selections.customWish}"
        )

        var aiLabel = "UAO Smart Intelligence (Hors ligne)"
        var aiText = buildDeterministicFrenchDiagnostic(analysis, selections, lufsDelta, tpMargin, activeClean, smartPlan.explanationSummary)

        if (LocalLlmRuntimeEngine.isModelLoaded()) {
            val generated = runCatching {
                LocalLlmRuntimeEngine.generateText(metricsPrompt, maxTokens = 160)
            }.getOrNull()?.trim()
            if (!generated.isNullOrBlank()) {
                aiText = generated
                aiLabel = "LLM Local · ${LocalLlmRuntimeEngine.activeModel.value?.spec?.name ?: "GGUF"}"
            }
        } else {
            val fbRes = runCatching {
                AIFallbackManager.executeWithFallback(
                    context = context,
                    taskKind = "simple_mode_guidance",
                    capability = AiCapability.MASTERING_ADVICE,
                    systemPrompt = "You are a concise French mastering audio assistant. Base advice strictly on measured numerical metrics.",
                    userPrompt = metricsPrompt,
                    includesPrivateAudioOrFingerprint = false
                )
            }.getOrNull()
            if (fbRes?.succeeded == true && fbRes.response != null) {
                aiText = fbRes.response.text.trim()
                val usedFallback = fbRes.attempts.size > 1
                aiLabel = if (usedFallback) {
                    "${fbRes.response.providerName} (Fallback #${fbRes.attempts.size})"
                } else {
                    fbRes.response.providerName
                }
            }
        }

        val calcs = buildList {
            add("Volume : ${fmt(measuredLufs)} → ${goal.targetLufs} LUFS (delta ${fmtSigned(lufsDelta)} dB)")
            add("Plafond True Peak : ${fmt(measuredTp)} → ${goal.ceilingDbtp} dBTP (marge ${fmtSigned(tpMargin)} dB)")
            add("Compresseur : seuil ${masterParams.compThresholdDb.roundToInt()} dB · ratio ${fmt(masterParams.compRatio.toDouble())}:1")
            add("Équilibre graves/stéréo : HPF ${masterParams.highPassHz.roundToInt()} Hz · Mono sub ${monoHz.roundToInt()} Hz · Largeur ${(safeWidth * 100).roundToInt()}%")
            if (clips > 0L || dcWarn || autoProminence) {
                add("Réparation auto : $clips clip(s) · DC ${fmt(analysis.dcOffsetDb)} dB${if (autoProminence) " · Anti-Prominence ${(cleanParams.spectralProminenceStrength * 100).roundToInt()}%" else ""}")
            }
        }

        val steps = buildList {
            if (pipelineConfig.enableCleaning) {
                add("1. Nettoyage non destructif (DC fix, HPF ${cleanParams.highPassHz.roundToInt()} Hz${if (autoDeClip) ", De-Clip" else ""}${if (autoDeHum) ", De-Hum ${deHumHz}Hz" else ""}${if (autoProminence) ", Anti-Prominence STFT" else ""})")
            }
            if (pipelineConfig.enableEnhance) {
                add("• Sublimation ${enhanceParams.profileName} (chaleur ${fmtSigned(enhanceParams.warmthDb.toDouble())} dB, clarté ${fmtSigned(enhanceParams.clarityDb.toDouble())} dB)")
            }
            if (pipelineConfig.enableMaster) {
                add("• Mastering UAO-V9 Pro (${style.label} → ${goal.targetLufs} LUFS / ${goal.ceilingDbtp} dBTP)")
            }
            if (pipelineConfig.enableWatermark) {
                add("• Protection Watermark acoustique (${track?.displayName?.take(16) ?: "UAO"})")
            }
            if (pipelineConfig.enableExport) {
                add("• Export final vérifié : ${selections.exportFormat.label}")
            }
            add("✓ Vérification QA + copie atomique dans UAO-DATA/OUTPUT/ (original intact)")
        }

        return SimpleModeProposal(
            headline = "Plan IA : ${style.label} → ${goal.label}",
            aiEngineLabel = aiLabel,
            aiDiagnosticNote = aiText,
            calculationSummary = calcs,
            orderedSteps = steps,
            pipelineConfig = pipelineConfig,
            cleanParams = cleanParams,
            enhanceParams = enhanceParams,
            masterParams = masterParams,
            exportParams = exportParams
        )
    }

    private fun buildDeterministicFrenchDiagnostic(
        analysis: AnalysisResult,
        selections: SimpleModeSelections,
        lufsDelta: Double,
        tpMargin: Double,
        cleanEnabled: Boolean,
        orchestratorNote: String
    ): String {
        val parts = mutableListOf<String>()
        parts += when {
            analysis.clippingSamples > 0L ->
                "Signal mesuré à ${fmt(analysis.lufsIntegrated)} LUFS avec ${analysis.clippingSamples} échantillon(s) écrêté(s) : le De-Clip et le limiteur à ${selections.goalTarget.ceilingDbtp} dBTP vont sécuriser les crêtes."
            abs(lufsDelta) < 1.2 ->
                "Le volume actuel (${fmt(analysis.lufsIntegrated)} LUFS) est déjà proche de la cible ${selections.goalTarget.label} : un polissage tonal doux préservera la dynamique (${fmt(analysis.crestFactorDb)} dB de crête)."
            lufsDelta > 0 ->
                "Le morceau est plus calme (${fmt(analysis.lufsIntegrated)} LUFS) : la chaîne va remonter le niveau de +${fmt(lufsDelta)} dB sans dépasser ${selections.goalTarget.ceilingDbtp} dBTP."
            else ->
                "Le morceau est très fort (${fmt(analysis.lufsIntegrated)} LUFS) : atténuation maîtrisée de ${fmt(lufsDelta)} dB pour retrouver de l'aération."
        }
        if (cleanEnabled && analysis.dcOffsetDb > -48.0) {
            parts += "Un léger décalage DC (${fmt(analysis.dcOffsetDb)} dB) sera retiré automatiquement."
        }
        if (cleanEnabled && selections.wantSpectralProminence) {
            parts += "Un filtrage STFT Anti-Prominence réduira les pics spectraux agressifs."
        }
        if (tpMargin < 0.0) {
            parts += "Marge crête négative corrigée par limiteur 4x oversamplé."
        }
        if (selections.customWish.isNotBlank()) {
            parts += "Souhait pris en compte : « ${selections.customWish.trim()} »."
        }
        if (orchestratorNote.isNotBlank()) {
            parts += orchestratorNote
        }
        return parts.joinToString(" ")
    }

    private fun fmt(v: Double, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", v)

    private fun fmtSigned(v: Double): String {
        val s = fmt(v, 1)
        return if (v >= 0.0) "+$s" else s
    }
}
