package com.example.core.ai

import android.content.Context
import com.example.core.models.*
import org.json.JSONObject

sealed interface AiUiState {
    data object Idle : AiUiState
    data object Loading : AiUiState
    data class Streaming(val text: String, val moduleId: String) : AiUiState
    data class Success(
        val text: String,
        val moduleId: String,
        val suggestedMaster: MasterParams? = null,
        val suggestedClean: CleanParams? = null,
        val suggestedEnhance: EnhanceParams? = null,
        val suggestedMetadata: MetadataDraft? = null,
        val recommendedActions: List<AiRecommendedAction> = emptyList(),
        val providerLabel: String = "UAO Smart Intelligence (Hors ligne)"
    ) : AiUiState
    data class Error(val message: String, val moduleId: String) : AiUiState
}

/**
 * Structured recommendation emitted by UAO Smart Intelligence OR an opt-in external/LAN provider.
 * Always bound strictly to real UAO DSP engines and clamped numeric limits — never fabricated engines.
 */
enum class UaoTargetEngine(val label: String, val module: ModuleType) {
    CLEANING_ENGINE("Moteur Cleaning UAO", ModuleType.CLEANING),
    MASTER_EQ_DYNAMICS("Moteur Mastering & EQ UAO", ModuleType.MASTER),
    ENHANCE_ENGINE("Moteur Enhance & Stéréo UAO", ModuleType.ENHANCE),
    EXPORT_ENGINE("Moteur Export & Conversion UAO", ModuleType.EXPORT)
}

enum class AiActionCategory(val label: String) {
    EQ("Égalisation (EQ)"),
    COMPRESSION("Compression"),
    LOUDNESS("Loudness / Normalisation"),
    LIMITER("Limiteur True-Peak"),
    STEREO("Largeur & Phase Stéréo"),
    CLEANING("Nettoyage / Denoise / De-clip")
}

data class AiActionParameter(
    val key: String,
    val label: String,
    val unit: String,
    val value: Float,
    val minValue: Float,
    val maxValue: Float,
    val isBoolean: Boolean = false,
    val boolValue: Boolean = false
)

data class AiRecommendedAction(
    val id: String,
    val problemIdentified: String,
    val explanation: String,
    val recommendedCorrection: String,
    val targetEngine: UaoTargetEngine,
    val category: AiActionCategory,
    val parameters: List<AiActionParameter>,
    val expectedResult: String,
    val confidence: Float, // 0f..1f
    val sourceLabel: String = "UAO Smart Intelligence (Hors ligne)"
)

/**
 * Offline-first UAO Intelligence & Optional External AI Service.
 * Zero mandatory Firebase, Gemini, Google Cloud, API key, or subscription dependencies.
 * Always executes natively offline via UAO's built-in rules, trees & scoring; routes to user-enabled
 * LAN/cloud OpenAI-compatible/Anthropic servers only when explicitly configured and enabled.
 */
object UaoAiService {

    suspend fun streamAdviceRouted(
        context: Context,
        prompt: String,
        capability: AiCapability = AiCapability.DIAGNOSIS,
        idempotencyKey: String? = null,
        onChunk: (String) -> Unit
    ): Pair<String, String> {
        val globalCfg = AIProviderManager.getGlobalConfig(context)
        if (globalCfg.useLoadedLocalGgufFirst && LocalLlmRuntimeEngine.isModelLoaded()) {
            val loadedId = LocalLlmRuntimeEngine.getLoadedModelId() ?: "local_gguf"
            val llmReply = runCatching {
                val llmCfg = LocalLlmRuntimeEngine.getInferenceConfig(context)
                val acc = StringBuilder()
                val text = LocalLlmRuntimeEngine.generateText(
                    prompt = prompt,
                    maxTokens = llmCfg.maxOutputTokens,
                    systemPromptOverride = llmCfg.systemPrompt
                ) { tok ->
                    acc.append(tok)
                    onChunk(acc.toString())
                }
                text
            }.getOrNull()
            if (!llmReply.isNullOrBlank()) {
                AiUsageTracker.record(context, loadedId, prompt.length, llmReply.length)
                return llmReply to "gguf:$loadedId"
            }
        }

        val enabledExternal = AIProviderManager.listProviders(context)
            .firstOrNull { it.enabled && AIProviderManager.isProviderReady(context, it) }

        if (enabledExternal != null) {
            val sys = globalCfg.globalSystemPrompt
            val fb = AIFallbackManager.executeWithFallback(
                context = context,
                taskKind = "studio_advice",
                capability = capability,
                systemPrompt = sys,
                userPrompt = prompt,
                includesPrivateAudioOrFingerprint = false,
                idempotencyKey = idempotencyKey
            )
            if (fb.succeeded && fb.response != null) {
                onChunk(fb.response.text)
                return fb.response.text to fb.response.providerId
            }
        }

        // Offline Native UAO Smart Intelligence fallback (default primary when no external provider is enabled)
        val offlineText = generateOfflineAdvice(prompt, capability)
        AiUsageTracker.record(context, AiProviderId.UAO_SMART_INTELLIGENCE.id, prompt.length, offlineText.length)
        onChunk(offlineText)
        return offlineText to AiProviderId.UAO_SMART_INTELLIGENCE.id
    }

    fun evaluateSmartActions(
        context: Context?,
        analysis: AnalysisResult?,
        goalPrompt: String = "",
        externalResponseText: String? = null,
        providerLabel: String = "UAO Smart Intelligence (Hors ligne)"
    ): List<AiRecommendedAction> {
        return AiActionBridge.buildStructuredActions(
            context = context,
            analysis = analysis,
            goalPrompt = goalPrompt,
            externalResponseText = externalResponseText,
            providerLabel = providerLabel
        )
    }

    suspend fun suggestMasteringParams(
        context: Context,
        goalPrompt: String,
        baseParams: MasterParams,
        analysis: AnalysisResult?
    ): Pair<String, MasterParams> {
        val enabledExternal = AIProviderManager.listProviders(context)
            .firstOrNull { it.enabled && AIProviderManager.isProviderReady(context, it) }

        if (enabledExternal != null) {
            val prompt = buildMasteringPrompt(goalPrompt, analysis)
            val fb = AIFallbackManager.executeWithFallback(
                context = context,
                taskKind = "mastering_plan",
                capability = AiCapability.MASTERING_ADVICE,
                systemPrompt = "Return valid JSON only with fields: rationale, targetLufs, ceilingDbtp, highPassHz, lowShelfDb, lowMidDipDb, presenceDb, airShelfDb, compThresholdDb, compRatio, stereoWidth, saturationDrive, multibandEnabled, deEsserAmount, monoMakerHz.",
                userPrompt = prompt,
                includesPrivateAudioOrFingerprint = false
            )
            if (fb.succeeded && fb.response != null) {
                val parsed = parseMasterJsonOrNull(fb.response.text, goalPrompt, baseParams)
                if (parsed != null) return parsed
            }
        }

        return suggestOfflineMasteringParams(goalPrompt, baseParams, analysis)
    }

    fun suggestOfflineMasteringParams(
        goalPrompt: String,
        baseParams: MasterParams,
        analysis: AnalysisResult?
    ): Pair<String, MasterParams> {
        val routed = com.example.core.intelligence.FunctionGemmaCommandRouter.routeCommand(goalPrompt)
        val q = goalPrompt.lowercase()
        val lufsTarget = routed.extractedParams["targetLufs"] ?: when {
            "club" in q || "cd" in q || "fort" in q || "loud" in q -> -10.5f
            "apple" in q -> -16.0f
            "podcast" in q || "voix" in q -> -16.0f
            "broadcast" in q -> -23.0f
            else -> baseParams.targetLufs.coerceIn(-16.0f, -11.0f)
        }
        val lowBand = analysis?.spectrumBandsDb?.getOrNull(1) ?: -30.0
        val lowMidBand = analysis?.spectrumBandsDb?.getOrNull(3) ?: -26.0
        val highBand = analysis?.spectrumBandsDb?.getOrNull(8) ?: -34.0

        val lowShelf = routed.extractedParams["lowShelfDb"] ?: if (lowBand < -36.0) 1.4f else if (lowBand > -18.0) -1.0f else 0.6f
        val lowMidDip = if (lowMidBand > -22.0) -1.5f else -0.6f
        val airShelf = routed.extractedParams["airShelfDb"] ?: if (highBand < -38.0) 1.8f else if (highBand > -20.0) -0.4f else 1.0f
        val corr = analysis?.stereoCorrelation ?: 0.85
        val width = if (corr < 0.25) 0.90f else if ("large" in q || "wide" in q) 1.15f else 1.06f
        val deEss = if (highBand > -24.0 || "voix" in q) 0.40f else 0.22f
        val ceiling = routed.extractedParams["ceilingDbtp"] ?: if (lufsTarget > -12f) -0.8f else -1.0f
        val hpHz = routed.extractedParams["highPassHz"] ?: if ((analysis?.dcOffsetLinear ?: 0.0) > 0.005) 34f else 28f

        var suggested = baseParams.copy(
            presetName = "UAO Smart · ${goalPrompt.take(18)}",
            targetLufs = lufsTarget,
            ceilingDbtp = ceiling,
            highPassHz = hpHz,
            lowShelfDb = lowShelf,
            lowMidDipDb = lowMidDip,
            presenceDb = routed.extractedParams["presenceDb"] ?: if ("voix" in q || "clart" in q) 1.4f else 0.8f,
            airShelfDb = airShelf,
            compThresholdDb = if ((analysis?.loudnessRangeLu ?: 8.0) > 10.0) -19f else -15f,
            compRatio = if ((analysis?.loudnessRangeLu ?: 8.0) > 10.0) 3.0f else 2.2f,
            stereoWidth = width,
            saturationDrive = if ("chaud" in q || "warm" in q || "analog" in q) 0.24f else 0.14f,
            multibandEnabled = true,
            deEsserAmount = deEss,
            monoMakerHz = if (corr < 0.35) 130f else 100f
        )

        var scoreInfo = ""
        if (analysis != null) {
            val plan = com.example.core.intelligence.SmartIntelligenceOrchestrator.evaluateAndPlan(null, analysis, goalPrompt)
            scoreInfo = " · Score audio ${plan.scoringBefore.overallScore}/100 (${plan.classificationLabel})"
            plan.actions.forEach { act ->
                if (act.targetEngine == UaoTargetEngine.MASTER_EQ_DYNAMICS) {
                    val patch = AiActionBridge.toEnginePatch(act, CleanParams(), suggested, EnhanceParams())
                    if (patch.updatedMaster != null) suggested = patch.updatedMaster
                }
            }
        }

        val rationale = "UAO Smart Intelligence (hors ligne)$scoreInfo : cible ${"%.1f".format(suggested.targetLufs)} LUFS, " +
            "plafond ${"%.1f".format(suggested.ceilingDbtp)} dBTP, correction bas-médiums ${"%.1f".format(suggested.lowMidDipDb)} dB, " +
            "air ${"%.1f".format(suggested.airShelfDb)} dB, largeur stéréo ${"%.2f".format(suggested.stereoWidth)}x."
        return rationale to suggested
    }

    suspend fun suggestCleanParams(
        context: Context,
        goalPrompt: String,
        baseParams: CleanParams,
        analysis: AnalysisResult?
    ): Pair<String, CleanParams> {
        val enabledExternal = AIProviderManager.listProviders(context)
            .firstOrNull { it.enabled && AIProviderManager.isProviderReady(context, it) }

        if (enabledExternal != null) {
            val prompt = buildMasteringPrompt(goalPrompt, analysis)
            val fb = AIFallbackManager.executeWithFallback(
                context = context,
                taskKind = "cleaning_plan",
                capability = AiCapability.DIAGNOSIS,
                systemPrompt = "Return valid JSON only with fields: rationale, removeDcOffset, highPassEnabled, highPassHz, deHumEnabled, deHumHz, deClipEnabled, clickRepairEnabled, clickSensitivity, noiseGateEnabled, noiseGateThresholdDb, trimEdges, silenceDetectThresholdDb.",
                userPrompt = prompt,
                includesPrivateAudioOrFingerprint = false
            )
            if (fb.succeeded && fb.response != null) {
                val parsed = parseCleanJsonOrNull(fb.response.text, baseParams)
                if (parsed != null) return parsed
            }
        }

        return suggestOfflineCleanParams(goalPrompt, baseParams, analysis)
    }

    fun suggestOfflineCleanParams(
        goalPrompt: String,
        baseParams: CleanParams,
        analysis: AnalysisResult?
    ): Pair<String, CleanParams> {
        val q = goalPrompt.lowercase()
        val hasClipping = (analysis?.clippingSamples ?: 0L) > 0L || (analysis?.truePeakDbtp ?: -2.0) > -0.2
        val hasDc = kotlin.math.abs(analysis?.dcOffsetLinear ?: 0.0) > 0.004
        val subBand = analysis?.spectrumBandsDb?.getOrNull(0) ?: -38.0
        val hissBand = analysis?.spectrumBandsDb?.getOrNull(9) ?: -46.0
        val hasSilences = (analysis?.silenceRegions?.isNotEmpty()) == true

        val wantsVoice = "voix" in q || "voice" in q || "podcast" in q
        val wantsVinyl = "vinyle" in q || "vinyl" in q || "clic" in q || "click" in q || "pop" in q
        val wantsHum50 = "50hz" in q || "50 hz" in q || "hum" in q || "ronflement" in q || "secteur" in q
        val wantsHum60 = "60hz" in q || "60 hz" in q
        val wantsGentle = "doux" in q || "gentle" in q || "transparent" in q
        val wantsStudio = "studio" in q || "complet" in q || "précis" in q || "precis" in q

        val hpHz = when {
            wantsVoice -> 80f
            wantsStudio -> 36f
            subBand > -22.0 -> 44f
            wantsGentle -> 26f
            else -> 32f
        }.coerceIn(20f, 120f)

        val clickEnabled = wantsVinyl || wantsStudio || (analysis?.clippingEvents ?: 0) >= 2 || baseParams.clickRepairEnabled
        val clickSens = when {
            wantsVinyl -> 0.80f
            wantsStudio -> 0.72f
            wantsGentle -> 0.45f
            else -> 0.65f
        }.coerceIn(0.2f, 0.95f)

        val gateEnabled = wantsVoice || "bruit" in q || "noise" in q || "souffle" in q || (hissBand > -26.0 && (analysis?.crestFactorDb ?: 0.0) > 10.0)
        val gateThresh = when {
            wantsVoice -> -46f
            wantsGentle -> -58f
            else -> -52f
        }.coerceIn(-70f, -28f)

        val suggested = baseParams.copy(
            removeDcOffset = hasDc || wantsStudio || wantsGentle || true,
            highPassEnabled = wantsVoice || wantsStudio || subBand > -26.0 || hasDc || wantsGentle,
            highPassHz = hpHz,
            deHumEnabled = wantsHum50 || wantsHum60,
            deHumHz = if (wantsHum60) 60 else 50,
            deClipEnabled = hasClipping || wantsVinyl || wantsStudio,
            clickRepairEnabled = clickEnabled,
            clickSensitivity = clickSens,
            noiseGateEnabled = gateEnabled,
            noiseGateThresholdDb = gateThresh,
            silenceDetectThresholdDb = if (wantsVoice) -44f else -48f,
            trimEdges = hasSilences || wantsVoice || "silence" in q
        )

        val activeStages = buildList {
            if (suggested.removeDcOffset) add("DC")
            if (suggested.highPassEnabled) add("HPF ${suggested.highPassHz.toInt()} Hz")
            if (suggested.deHumEnabled) add("De-Hum ${suggested.deHumHz} Hz")
            if (suggested.deClipEnabled) add("De-Clip")
            if (suggested.clickRepairEnabled) add("Click ${(suggested.clickSensitivity * 100).toInt()}%")
            if (suggested.noiseGateEnabled) add("Gate ${suggested.noiseGateThresholdDb.toInt()} dB")
            if (suggested.trimEdges) add("Trim Silences")
        }

        val scoreInfo = analysis?.let {
            val s = com.example.core.intelligence.SmartIntelligenceOrchestrator.score(it)
            " · Score santé ${s.overallScore}/100"
        } ?: " · Sans analyse préalable (profil prudent)"

        val rationale = "Cleaning IA (100 % hors ligne)$scoreInfo : ${activeStages.size} étape(s) activée(s) — " +
            activeStages.joinToString(", ") + ". Fichier original préservé intégralement."
        return rationale to suggested
    }

    fun buildCleanProfile(
        profileId: String,
        baseParams: CleanParams,
        analysis: AnalysisResult?
    ): Pair<String, CleanParams> {
        val hasClip = (analysis?.clippingSamples ?: 0L) > 0L
        return when (profileId) {
            "gentle" -> "Profil Doux & Transparent" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 26f,
                deHumEnabled = false,
                deClipEnabled = hasClip,
                clickRepairEnabled = false,
                noiseGateEnabled = false,
                trimEdges = false
            )
            "voice" -> "Profil Voix & Podcast" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 80f,
                deHumEnabled = true,
                deHumHz = 50,
                deClipEnabled = hasClip,
                clickRepairEnabled = true,
                clickSensitivity = 0.55f,
                noiseGateEnabled = true,
                noiseGateThresholdDb = -46f,
                silenceDetectThresholdDb = -44f,
                trimEdges = true
            )
            "repair" -> "Profil Clips & Vinyle" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 36f,
                deHumEnabled = false,
                deClipEnabled = true,
                clickRepairEnabled = true,
                clickSensitivity = 0.80f,
                noiseGateEnabled = false,
                trimEdges = false
            )
            else -> "Profil Studio Précision" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 34f,
                deHumEnabled = true,
                deHumHz = 50,
                deClipEnabled = hasClip || true,
                clickRepairEnabled = true,
                clickSensitivity = 0.68f,
                noiseGateEnabled = true,
                noiseGateThresholdDb = -54f,
                silenceDetectThresholdDb = -50f,
                trimEdges = analysis?.silenceRegions?.isNotEmpty() == true
            )
        }
    }

    private fun parseCleanJsonOrNull(raw: String, baseParams: CleanParams): Pair<String, CleanParams>? {
        return runCatching {
            val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            val jsonSlice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
            val j = JSONObject(jsonSlice)
            val rationale = j.optString("rationale", "Profil Cleaning IA externe validé.")
            val suggested = baseParams.copy(
                removeDcOffset = j.optBoolean("removeDcOffset", baseParams.removeDcOffset),
                highPassEnabled = j.optBoolean("highPassEnabled", baseParams.highPassEnabled),
                highPassHz = j.optDouble("highPassHz", baseParams.highPassHz.toDouble()).toFloat().coerceIn(20f, 120f),
                deHumEnabled = j.optBoolean("deHumEnabled", baseParams.deHumEnabled),
                deHumHz = if (j.optInt("deHumHz", baseParams.deHumHz) >= 55) 60 else 50,
                deClipEnabled = j.optBoolean("deClipEnabled", baseParams.deClipEnabled),
                clickRepairEnabled = j.optBoolean("clickRepairEnabled", baseParams.clickRepairEnabled),
                clickSensitivity = j.optDouble("clickSensitivity", baseParams.clickSensitivity.toDouble()).toFloat().coerceIn(0.2f, 0.95f),
                noiseGateEnabled = j.optBoolean("noiseGateEnabled", baseParams.noiseGateEnabled),
                noiseGateThresholdDb = j.optDouble("noiseGateThresholdDb", baseParams.noiseGateThresholdDb.toDouble()).toFloat().coerceIn(-70f, -28f),
                trimEdges = j.optBoolean("trimEdges", baseParams.trimEdges),
                silenceDetectThresholdDb = j.optDouble("silenceDetectThresholdDb", baseParams.silenceDetectThresholdDb.toDouble()).toFloat().coerceIn(-66f, -30f)
            )
            rationale to suggested
        }.getOrNull()
    }

    private fun generateOfflineAdvice(prompt: String, capability: AiCapability): String {
        val lower = prompt.lowercase()
        val routed = com.example.core.intelligence.FunctionGemmaCommandRouter.routeCommand(prompt)
        val isCleaning = "cleaning" in lower || "nettoyage" in lower || "de-clip" in lower || "de-hum" in lower || "bruit" in lower || "vinyle" in lower
        val isAnalyze = "analyse" in lower || "analyze" in lower || "diagnost" in lower
        val hasClip = ("clips=" in lower && !("clips=0" in lower)) || ("écrêtage" in lower)
        val hasDc = "dc=" in lower && !("dc=0.0000" in lower) && !("dc=-0.0000" in lower)
        val hasSilence = "silences=" in lower && !("silences=0" in lower)
        val hasLowCorr = "corr=" in lower && (lower.contains("corr=-") || lower.contains("corr=0.0"))
        val lufsVal = Regex("""lufs=(-?\d+(?:\.\d+)?)""").find(lower)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val tpVal = Regex("""tp=(-?\d+(?:\.\d+)?)""").find(lower)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val lraVal = Regex("""lra=(\d+(?:\.\d+)?)""").find(lower)?.groupValues?.getOrNull(1)?.toDoubleOrNull()

        val notes = mutableListOf<String>()
        notes += "Diagnostic UAO Smart Intelligence (100 % hors ligne · ${routed.explanation}) :"
        if (hasClip) notes += "• Écrêtage détecté : activez De-Clip + Click Repair puis limiteur True-Peak ≤ -1.0 dBTP avant tout gain."
        if (hasDc) notes += "• Décalage DC mesuré : activez la suppression DC + filtre passe-haut (26–36 Hz) pour récupérer du headroom."
        if (hasSilence) notes += "• Silences détectés : utilisez Trim Edges (-48 dB) si vous souhaitez des entrées/sorties nettes."
        if (hasLowCorr) notes += "• Corrélation stéréo basse : activez Mono-Maker sous 120 Hz et modérez la largeur M/S."
        if (tpVal != null && tpVal > -0.8) notes += "• True Peak élevé (${"%.2f".format(tpVal)} dBTP) : abaissez le plafond limiteur à -1.0 dBTP (ou -1.5 dBTP pour podcast)."
        if (lufsVal != null) {
            when {
                lufsVal < -20.0 -> notes += "• Niveau faible (${"%.1f".format(lufsVal)} LUFS) : nettoyez d'abord le bruit/DC puis normalisez vers -14 LUFS (musique) ou -16 LUFS (voix)."
                lufsVal > -9.5 -> notes += "• Mix déjà très compressé (${"%.1f".format(lufsVal)} LUFS) : évitez toute saturation supplémentaire."
                else -> notes += "• Loudness cohérent (${"%.1f".format(lufsVal)} LUFS) : cible Spotify/YouTube -14 LUFS, Apple/Podcast -16 LUFS."
            }
        }
        if (lraVal != null && lraVal > 10.0) notes += "• Plage dynamique large (LRA ${"%.1f".format(lraVal)} LU) : une compression douce (2.4:1 à -18 dB) stabilisera l'écoute mobile."
        if (routed.extractedParams.isNotEmpty()) {
            val pSummary = routed.extractedParams.entries.joinToString(", ") { "${it.key}=${it.value}" }
            notes += "• Paramètres extraits : $pSummary"
        }
        when {
            isCleaning -> notes += "• Ordre Cleaning recommandé : Suppression DC → HPF → De-Hum (50/60 Hz si buzz) → De-Clip → Click Repair → Noise Gate doux."
            capability == AiCapability.MASTERING_ADVICE -> notes += "• Chaîne Mastering : HPF 28–32 Hz → EQ corrective douce → Compresseur 2.2:1 → Limiteur -1.0 dBTP."
            capability == AiCapability.METADATA_REVIEW -> notes += "• Métadonnées : utilisez Quick Tag non destructif pour écrire RIFF INFO + sidecar JSON."
            capability == AiCapability.REPORT_SYNTHESIS -> notes += "• Rapport DIN : comparez LUFS intégré, dBTP et 0 clipping entre Source (A) et Sortie (B)."
            isAnalyze -> notes += "• Conseil Analyse : vérifiez d'abord Clips=0, True Peak ≤ -1.0 dBTP et corrélation stéréo ≥ 0.2 avant d'enchaîner Cleaning ou Master V9."
            else -> notes += "• Analyse DSP complète disponible localement : vérifiez le True Peak (≤ -1.0 dBTP) et la cible LUFS."
        }
        return notes.joinToString("\n")
    }

    private fun buildMasteringPrompt(goalPrompt: String, analysis: AnalysisResult?): String {
        val metrics = if (analysis != null) {
            "File=${analysis.fileName}, LUFS=${"%.1f".format(analysis.lufsIntegrated)}, TP=${"%.2f".format(analysis.truePeakDbtp)}, LRA=${"%.1f".format(analysis.loudnessRangeLu)}, Crest=${"%.1f".format(analysis.crestFactorDb)}, Clips=${analysis.clippingSamples}, Corr=${"%.2f".format(analysis.stereoCorrelation)}"
        } else "No prior analysis"
        return "$metrics\nGoal: $goalPrompt"
    }

    private fun parseMasterJsonOrNull(raw: String, goalPrompt: String, baseParams: MasterParams): Pair<String, MasterParams>? {
        return runCatching {
            val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            val jsonSlice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
            val j = JSONObject(jsonSlice)
            val rationale = j.optString("rationale", "Profil IA externe validé.")
            val suggested = baseParams.copy(
                presetName = "IA · ${goalPrompt.take(20)}",
                targetLufs = j.optDouble("targetLufs", baseParams.targetLufs.toDouble()).toFloat().coerceIn(-24f, -6f),
                ceilingDbtp = j.optDouble("ceilingDbtp", baseParams.ceilingDbtp.toDouble()).toFloat().coerceIn(-3f, -0.1f),
                highPassHz = j.optDouble("highPassHz", baseParams.highPassHz.toDouble()).toFloat().coerceIn(20f, 80f),
                lowShelfDb = j.optDouble("lowShelfDb", baseParams.lowShelfDb.toDouble()).toFloat().coerceIn(-4f, 4f),
                lowMidDipDb = j.optDouble("lowMidDipDb", baseParams.lowMidDipDb.toDouble()).toFloat().coerceIn(-4f, 4f),
                presenceDb = j.optDouble("presenceDb", baseParams.presenceDb.toDouble()).toFloat().coerceIn(-4f, 4f),
                airShelfDb = j.optDouble("airShelfDb", baseParams.airShelfDb.toDouble()).toFloat().coerceIn(-4f, 4f),
                compThresholdDb = j.optDouble("compThresholdDb", baseParams.compThresholdDb.toDouble()).toFloat().coerceIn(-30f, -4f),
                compRatio = j.optDouble("compRatio", baseParams.compRatio.toDouble()).toFloat().coerceIn(1.2f, 6f),
                stereoWidth = j.optDouble("stereoWidth", baseParams.stereoWidth.toDouble()).toFloat().coerceIn(0.7f, 1.35f),
                saturationDrive = j.optDouble("saturationDrive", baseParams.saturationDrive.toDouble()).toFloat().coerceIn(0f, 0.5f),
                multibandEnabled = j.optBoolean("multibandEnabled", baseParams.multibandEnabled),
                deEsserAmount = j.optDouble("deEsserAmount", baseParams.deEsserAmount.toDouble()).toFloat().coerceIn(0f, 0.7f),
                monoMakerHz = j.optDouble("monoMakerHz", baseParams.monoMakerHz.toDouble()).toFloat().coerceIn(0f, 160f)
            )
            rationale to suggested
        }.getOrNull()
    }

    fun buildModulePrompt(
        module: ModuleType,
        track: AudioTrackItem?,
        analysis: AnalysisResult?,
        compare: CompareResult?,
        fingerprint: FingerprintResult?,
        watermark: WatermarkResult?,
        metadata: MetadataDraft,
        batchSummary: String,
        userQuestion: String
    ): String {
        val sb = StringBuilder()
        sb.appendLine("Module UAO System: ${module.number} - ${module.title}")
        if (track != null) {
            sb.appendLine("Piste active: ${track.displayName} (${track.format}, ${track.sampleRate} Hz, ${track.bitDepth}-bit, ${track.channels}ch, ${track.durationMs} ms)")
        }
        if (analysis != null) {
            val score = com.example.core.intelligence.SmartIntelligenceOrchestrator.score(analysis)
            sb.appendLine("Analyse: Score=${score.overallScore}/100, LUFS=${"%.1f".format(analysis.lufsIntegrated)}, Peak=${"%.2f".format(analysis.samplePeakDbfs)} dBFS, TP=${"%.2f".format(analysis.truePeakDbtp)} dBTP, RMS=${"%.1f".format(analysis.rmsDbfs)}, LRA=${"%.1f".format(analysis.loudnessRangeLu)} LU, Crest=${"%.1f".format(analysis.crestFactorDb)} dB, Clips=${analysis.clippingSamples}, ClipEvents=${analysis.clippingEvents}, Silences=${analysis.silenceRegions.size}, DC=${"%.4f".format(analysis.dcOffsetLinear)}, Corr=${"%.2f".format(analysis.stereoCorrelation)}")
            sb.appendLine("Spectre 10 bandes: ${analysis.spectrumBandsDb.joinToString(", ") { "%.1f".format(it) }}")
            sb.appendLine("Problèmes: ${analysis.issues.joinToString(" | ")}")
        }
        if (module == ModuleType.COMPARE && compare != null) {
            sb.appendLine("Comparaison B-A: ΔLUFS=${"%.1f".format(compare.lufsDelta)}, ΔTP=${"%.2f".format(compare.truePeakDelta)}, ΔRMS=${"%.1f".format(compare.rmsDelta)}, ΔLRA=${"%.1f".format(compare.lraDelta)}, ΔClips=${compare.clippingDelta}")
        }
        if (module == ModuleType.FINGERPRINT && fingerprint != null) {
            sb.appendLine("Empreinte locale: ${fingerprint.compactCode}, landmarks=${fingerprint.peakCount}, alg=${fingerprint.algorithm}")
        }
        if (module == ModuleType.WATERMARK && watermark != null) {
            sb.appendLine("Watermark: mode=${watermark.mode}, détecté=${watermark.detected}, confiance=${(watermark.confidence * 100).toInt()}%, détails=${watermark.details}")
        }
        if (module == ModuleType.METADATA) {
            sb.appendLine("Tags actuels: titre='${metadata.title}', artiste='${metadata.artist}', album='${metadata.album}', genre='${metadata.genre}', année='${metadata.year}'")
        }
        if (module == ModuleType.BATCH && batchSummary.isNotBlank()) {
            sb.appendLine("État lot: $batchSummary")
        }
        sb.appendLine()
        sb.appendLine("Demande: $userQuestion")
        return sb.toString()
    }
}
