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
        val mode = globalCfg.resolvedPreferredMode()

        suspend fun tryModeBLocalGguf(): Pair<String, String>? {
            if (!LocalLlmRuntimeEngine.isModelLoaded()) return null
            val loadedId = LocalLlmRuntimeEngine.getLoadedModelId() ?: "local_gguf"
            val result = runCatching {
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
            }
            val err = result.exceptionOrNull()
            if (err is kotlinx.coroutines.CancellationException) throw err
            if (err != null) {
                com.example.core.runtime.UaoErrorLogStore.log(
                    context, "AI_MODE_B", "Mode B GGUF ($loadedId) failed: ${err.message}", err
                )
            }
            val text = result.getOrNull()
            return if (!text.isNullOrBlank()) {
                AiUsageTracker.record(context, loadedId, prompt.length, text.length)
                text to "gguf:$loadedId"
            } else null
        }

        suspend fun tryModeAStreaming(localOnly: Boolean = false): Pair<String, String>? {
            val sys = globalCfg.globalSystemPrompt
            val streamingInvoker = AIFallbackManager.AiProviderInvoker { ctx, provider, sPrompt, uPrompt ->
                MultiAiHttpClient.completeTextStreaming(
                    context = ctx,
                    provider = provider,
                    systemPrompt = sPrompt,
                    userPrompt = uPrompt,
                    onChunk = onChunk
                )
            }
            val fb = AIFallbackManager.executeWithFallback(
                context = context,
                taskKind = "studio_advice",
                capability = capability,
                systemPrompt = sys,
                userPrompt = prompt,
                includesPrivateAudioOrFingerprint = false,
                idempotencyKey = idempotencyKey,
                localOnly = localOnly,
                invoker = streamingInvoker
            )
            if (fb.succeeded && fb.response != null) {
                onChunk(fb.response.text)
                return fb.response.text to fb.response.providerId
            }
            if (fb.attempts.isNotEmpty()) {
                com.example.core.runtime.UaoErrorLogStore.log(
                    context, "AI_MODE_A", fb.fallbackSummary
                )
            }
            return null
        }

        when (mode) {
            AiPreferredMode.OFFLINE_ONLY -> {
                tryModeBLocalGguf()?.let { return it }
                // Even in OFFLINE_ONLY, AIRouter allows localhost PrivateLM / 127.0.0.1 servers (strictly blocks cloud)
                tryModeAStreaming(localOnly = true)?.let { return it }
            }
            AiPreferredMode.LOCAL_FIRST -> {
                tryModeBLocalGguf()?.let { return it }
                if (globalCfg.allowCrossModeFallback) {
                    tryModeAStreaming()?.let { return it }
                }
            }
            AiPreferredMode.API_FIRST -> {
                tryModeAStreaming()?.let { return it }
                if (globalCfg.allowCrossModeFallback) {
                    tryModeBLocalGguf()?.let { return it }
                }
            }
            AiPreferredMode.AUTO -> {
                if (globalCfg.useLoadedLocalGgufFirst) {
                    tryModeBLocalGguf()?.let { return it }
                    if (globalCfg.allowCrossModeFallback) {
                        tryModeAStreaming()?.let { return it }
                    }
                } else {
                    tryModeAStreaming()?.let { return it }
                    if (globalCfg.allowCrossModeFallback) {
                        tryModeBLocalGguf()?.let { return it }
                    }
                }
            }
        }

        // Offline Native UAO Smart Intelligence fallback (always guaranteed)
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
                systemPrompt = "Return valid JSON only with fields: rationale, removeDcOffset, highPassEnabled, highPassHz, deHumEnabled, deHumHz, deClipEnabled, clickRepairEnabled, clickSensitivity, noiseGateEnabled, noiseGateThresholdDb, trimEdges, silenceDetectThresholdDb, spectralProminenceEnabled, spectralProminenceStrength, spectralProminenceThresholdDb.",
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
        val wantsProminence = "prominence" in q || "résonan" in q || "resonan" in q || "pic" in q || "agressif" in q || "spectral" in q

        val specBands = analysis?.spectrumBandsDb.orEmpty()
        val activeSpec = specBands.filter { it > -65.0 }
        val promExcess = if (specBands.size == 10 && activeSpec.size >= 4) {
            ((specBands.maxOrNull() ?: -96.0) - activeSpec.average()).coerceAtLeast(0.0)
        } else 0.0
        val hasProminence = promExcess > 8.5 || analysis?.issues?.any { "prominence" in it.lowercase() } == true

        val hpHz = when {
            wantsVoice -> 80f
            wantsStudio -> 36f
            subBand > -22.0 -> 44f
            wantsGentle -> 26f
            else -> 32f
        }.coerceIn(20f, 120f)

        val clickEnabled = wantsVinyl || wantsStudio || (analysis?.clippingEvents ?: 0) >= 2 || (!wantsGentle && baseParams.clickRepairEnabled)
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

        val promEnabled = wantsProminence || hasProminence || (wantsStudio && promExcess > 7.5)
        val promStrength = if (hasProminence) (0.55f + ((promExcess - 8.5).toFloat() * 0.04f)).coerceIn(0.55f, 0.90f) else 0.65f
        val promThresh = if (promExcess > 12.0) 5.5f else 6.0f

        val suggested = baseParams.copy(
            removeDcOffset = true,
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
            trimEdges = hasSilences || wantsVoice || "silence" in q,
            spectralProminenceEnabled = promEnabled,
            spectralProminenceStrength = promStrength,
            spectralProminenceThresholdDb = promThresh
        )

        val activeStages = buildList {
            if (suggested.removeDcOffset) add("DC")
            if (suggested.highPassEnabled) add("HPF ${suggested.highPassHz.toInt()} Hz")
            if (suggested.deHumEnabled) add("De-Hum ${suggested.deHumHz} Hz")
            if (suggested.deClipEnabled) add("De-Clip")
            if (suggested.clickRepairEnabled) add("Click ${(suggested.clickSensitivity * 100).toInt()}%")
            if (suggested.spectralProminenceEnabled) add("Anti-Prominence ${(suggested.spectralProminenceStrength * 100).toInt()}%")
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
        val specBands = analysis?.spectrumBandsDb.orEmpty()
        val activeSpec = specBands.filter { it > -65.0 }
        val promExcess = if (specBands.size == 10 && activeSpec.size >= 4) {
            ((specBands.maxOrNull() ?: -96.0) - activeSpec.average()).coerceAtLeast(0.0)
        } else 0.0
        val hasProminence = promExcess > 9.5 || analysis?.issues?.any { "prominence" in it.lowercase() } == true

        return when (profileId) {
            "light" -> "Clean Light" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 22f,
                deHumEnabled = false,
                deClipEnabled = false,
                clickRepairEnabled = false,
                noiseGateEnabled = false,
                trimEdges = false,
                spectralProminenceEnabled = false
            )
            "balanced" -> "Clean Balanced" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 30f,
                deHumEnabled = false,
                deClipEnabled = hasClip,
                clickRepairEnabled = true,
                clickSensitivity = 0.50f,
                noiseGateEnabled = false,
                trimEdges = false,
                spectralProminenceEnabled = hasProminence,
                spectralProminenceStrength = 0.55f,
                spectralProminenceThresholdDb = 6.5f
            )
            "deep" -> "Clean Deep" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 36f,
                deHumEnabled = true,
                deHumHz = 50,
                deClipEnabled = true,
                clickRepairEnabled = true,
                clickSensitivity = 0.72f,
                noiseGateEnabled = true,
                noiseGateThresholdDb = -54f,
                silenceDetectThresholdDb = -50f,
                trimEdges = analysis?.silenceRegions?.isNotEmpty() == true,
                spectralProminenceEnabled = true,
                spectralProminenceStrength = if (promExcess > 12.0) 0.76f else 0.68f,
                spectralProminenceThresholdDb = 5.5f
            )
            "custom" -> "Clean Custom" to baseParams
            "prominence" -> "Profil Anti-Prominence Spectrale" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 30f,
                deHumEnabled = false,
                deClipEnabled = hasClip,
                clickRepairEnabled = baseParams.clickRepairEnabled,
                noiseGateEnabled = false,
                trimEdges = false,
                spectralProminenceEnabled = true,
                spectralProminenceStrength = if (promExcess > 12.0) 0.78f else 0.65f,
                spectralProminenceThresholdDb = if (promExcess > 12.0) 5.5f else 6.0f
            )
            "gentle" -> "Profil Doux & Transparent" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 26f,
                deHumEnabled = false,
                deClipEnabled = hasClip,
                clickRepairEnabled = false,
                noiseGateEnabled = false,
                trimEdges = false,
                spectralProminenceEnabled = false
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
                trimEdges = true,
                spectralProminenceEnabled = hasProminence,
                spectralProminenceStrength = 0.58f,
                spectralProminenceThresholdDb = 6.5f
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
                trimEdges = false,
                spectralProminenceEnabled = hasProminence,
                spectralProminenceStrength = 0.65f,
                spectralProminenceThresholdDb = 6.0f
            )
            else -> "Profil Studio Précision" to baseParams.copy(
                removeDcOffset = true,
                highPassEnabled = true,
                highPassHz = 34f,
                deHumEnabled = true,
                deHumHz = 50,
                deClipEnabled = true,
                clickRepairEnabled = true,
                clickSensitivity = 0.68f,
                noiseGateEnabled = true,
                noiseGateThresholdDb = -54f,
                silenceDetectThresholdDb = -50f,
                trimEdges = analysis?.silenceRegions?.isNotEmpty() == true,
                spectralProminenceEnabled = hasProminence,
                spectralProminenceStrength = if (promExcess > 12.0) 0.75f else 0.62f,
                spectralProminenceThresholdDb = 6.0f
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
                silenceDetectThresholdDb = j.optDouble("silenceDetectThresholdDb", baseParams.silenceDetectThresholdDb.toDouble()).toFloat().coerceIn(-66f, -30f),
                spectralProminenceEnabled = j.optBoolean("spectralProminenceEnabled", baseParams.spectralProminenceEnabled),
                spectralProminenceStrength = j.optDouble("spectralProminenceStrength", baseParams.spectralProminenceStrength.toDouble()).toFloat().coerceIn(0.15f, 1.0f),
                spectralProminenceThresholdDb = j.optDouble("spectralProminenceThresholdDb", baseParams.spectralProminenceThresholdDb.toDouble()).toFloat().coerceIn(2.5f, 16.0f)
            )
            rationale to suggested
        }.getOrNull()
    }

    private fun generateOfflineAdvice(prompt: String, capability: AiCapability): String {
        val lower = prompt.lowercase()
        val routed = com.example.core.intelligence.FunctionGemmaCommandRouter.routeCommand(prompt)
        val isCleaning = "cleaning" in lower || "nettoyage" in lower || "de-clip" in lower || "de-hum" in lower || "bruit" in lower || "vinyle" in lower || "prominence" in lower
        val hasProminenceAdvice = "prominence" in lower || "résonan" in lower || "resonan" in lower
        val isAnalyze = "analyse" in lower || "analyze" in lower || "diagnost" in lower
        val isVocal = "vocal" in lower || "voix" in lower || "stem" in lower || "sifflante" in lower
        val isEditor = "editor" in lower || "éditeur" in lower || "editeur" in lower || "crossfade" in lower || "mixdown" in lower
        val isSample = "sample" in lower || "bpm" in lower || "transient" in lower || "boucle" in lower || "pitch" in lower
        val isFx = "fx library" in lower || "chaîne fx" in lower || "chaine fx" in lower || "effet" in lower
        val isMidi = "midi" in lower || "basic pitch" in lower || "accord" in lower || "softsynth" in lower
        val isLive = "live console" in lower || "direct" in lower || "latence" in lower || "casque" in lower
        val isVisualizer = "visualizer" in lower || "spectre fft" in lower || "vectorscope" in lower || "oscilloscope" in lower
        val isCover = "cover" in lower || "pochette" in lower || "palette" in lower
        val isProjects = "projects" in lower || "projet" in lower || "snapshot" in lower || "checklist" in lower
        val isSoundCloud = "soundcloud" in lower || "diffusion" in lower || "streaming" in lower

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
        if (hasSilence) notes += "• Silences détectés : utilisez Trim Edges (-48 dB) ou la sélection Éditeur pour nettoyer entrées/sorties."
        if (hasLowCorr) notes += "• Corrélation stéréo basse : activez Mono-Maker sous 120 Hz et modérez la largeur M/S."
        if (tpVal != null && tpVal > -0.8) notes += "• True Peak élevé (${"%.2f".format(tpVal)} dBTP) : abaissez le plafond limiteur à -1.0 dBTP (ou -1.5 dBTP pour podcast)."
        if (lufsVal != null) {
            when {
                lufsVal < -20.0 -> notes += "• Niveau faible (${"%.1f".format(lufsVal)} LUFS) : nettoyez d'abord le bruit/DC puis normalisez vers -14 LUFS (musique) ou -16 LUFS (voix)."
                lufsVal > -9.5 -> notes += "• Mix déjà très compressé (${"%.1f".format(lufsVal)} LUFS) : évitez toute saturation supplémentaire."
                else -> notes += "• Loudness cohérent (${"%.1f".format(lufsVal)} LUFS) : cible Spotify/YouTube/SoundCloud -14 LUFS, Apple/Podcast -16 LUFS."
            }
        }
        if (lraVal != null && lraVal > 10.0) notes += "• Plage dynamique large (LRA ${"%.1f".format(lraVal)} LU) : une compression douce (2.4:1 à -18 dB) stabilisera l'écoute mobile."
        if (routed.extractedParams.isNotEmpty()) {
            val pSummary = routed.extractedParams.entries.joinToString(", ") { "${it.key}=${it.value}" }
            notes += "• Paramètres extraits : $pSummary"
        }
        when {
            isVocal -> {
                notes += "• Chaîne Vocal Studio recommandée : HPF 80–100 Hz → De-Hum 50 Hz (si buzz) → Chaleur 220 Hz → Présence 3.6 kHz → De-Esser 6.8 kHz (30–50 %) → Comp 2.8–3.5:1."
                notes += "• Stems 4 pistes : lancez la séparation HPSS/Mid-Side pour isoler Vocals/Drums/Bass/Other en WAV non destructif."
            }
            isEditor -> {
                notes += "• Éditeur non destructif : placez des marqueurs avant Trim/Split, appliquez un Fade In/Out 250–600 ms et gardez l'historique Undo/Redo."
                notes += "• Mixdown A+B : vérifiez que la somme ne dépasse pas -1.0 dBTP (réduisez Gain A/B de -3 dB si nécessaire)."
            }
            isSample -> {
                notes += "• Sample Studio : mesurez d'abord BPM & transitoires puis exportez la boucle avec crossfade 45–110 ms pour éviter tout clic de jonction."
                notes += "• Pitch-Shift : restez entre -5 et +5 demi-tons pour préserver le timbre naturel."
            }
            isFx -> {
                notes += "• Ordre FX optimal : Cleaning (DC/HPF/De-Clip) → Vocal/Enhance (EQ tonale & stéréo) → Master V9 (Compression & Limiteur True-Peak)."
            }
            isMidi -> {
                notes += "• MIDI Studio : lancez 'Audio → Key' (Goertzel) ou 'Basic Pitch (LiteRT)' pour caler la tonalité, puis testez avec SoftSynth et exportez en .mid."
            }
            isLive -> {
                notes += "• Console LIVE : gardez un plafond Limiter ≤ -0.8 dBTP, vérifiez Mono Check pour la compatibilité enceinte, et ajustez Input Gain sans dépasser -1 dBFS."
            }
            isVisualizer -> {
                notes += "• Lecture Visualizer : une barre 30–60 Hz excessive demande un HPF ; une corrélation < 0.15 ou un Vectorscope trop horizontal indique un risque de perte mono."
            }
            isCover -> {
                notes += "• Cover Studio : privilégiez un contraste élevé entre le fond/motif et le titre (Export 1080×1080 PNG atomique) et conservez le projet JSON modifiable."
            }
            isProjects -> {
                notes += "• Gestion Projets : créez un snapshot v1 avant Cleaning et v2 après Master V9 ; exportez en JSON pour archiver les paramètres complets."
            }
            isSoundCloud -> {
                notes += "• SoundCloud : préparez votre master à -14 LUFS et ≤ -1.0 dBTP en WAV 24-bit pour éviter la perte due au transcodage."
            }
            isCleaning -> {
                notes += "• Ordre Cleaning recommandé : Suppression DC → HPF → De-Hum (50/60 Hz) → De-Clip → Click Repair → Anti-Prominence Spectrale (STFT) → Noise Gate doux."
                if (hasProminenceAdvice) {
                    notes += "• Prominence spectrale : activez Anti-Prominence (60–75 %, seuil 5.5–6.5 dB) pour lisser les pics de résonance étroits avant le mastering."
                }
            }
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
        sb.appendLine("Module UAO System: ${module.number} - ${module.title} (${module.subtitle})")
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
        if (module == ModuleType.METADATA || module == ModuleType.COVER_STUDIO || module == ModuleType.SOUNDCLOUD) {
            sb.appendLine("Tags actuels: titre='${metadata.title}', artiste='${metadata.artist}', album='${metadata.album}', genre='${metadata.genre}', année='${metadata.year}'")
        }
        if (module == ModuleType.BATCH && batchSummary.isNotBlank()) {
            sb.appendLine("État lot: $batchSummary")
        }
        when (module) {
            ModuleType.AUDIO_EDITOR -> sb.appendLine("Contexte module: édition non destructive WAV (trim, split, fade, silence, normalize, reverse, mixdown A+B).")
            ModuleType.VOCAL_STUDIO -> sb.appendLine("Contexte module: chaîne vocale (HPF, 50Hz De-Hum, 220Hz/3.6kHz EQ, De-Esser 6.8kHz, Comp, Echo/Reverb, Stems 4 pistes).")
            ModuleType.SAMPLE_STUDIO -> sb.appendLine("Contexte module: détection BPM/transitoires, pitch-shift WAV et boucle sans clic avec crossfade.")
            ModuleType.FX_RACK -> sb.appendLine("Contexte module: bibliothèque d'effets modulaires UAO (EQ, dynamique, réparation, voix, stéréo, pitch).")
            ModuleType.MIDI_STUDIO -> sb.appendLine("Contexte module: générateur MIDI, tonalité Goertzel, Basic Pitch LiteRT, SoftSynth et export SMF .mid.")
            ModuleType.PROJECT_MANAGER -> sb.appendLine("Contexte module: gestionnaire de sessions, snapshots immuables et préparation de sortie.")
            ModuleType.LIVE_CONSOLE -> sb.appendLine("Contexte module: console DSP temps réel (EQ 3 bandes RBJ, compresseur soft-knee, saturation, limiteur, capture système).")
            ModuleType.VISUALIZER_STUDIO -> sb.appendLine("Contexte module: analyseur FFT 1024 Hann, oscilloscope PCM, vectorscope Lissajous L/R et enveloppe.")
            ModuleType.COVER_STUDIO -> sb.appendLine("Contexte module: pochette 1080px PNG, motifs procéduraux, palettes, stickers et fonds SAF.")
            ModuleType.SOUNDCLOUD -> sb.appendLine("Contexte module: références officielles SoundCloud et préparation loudness -14 LUFS / -1.0 dBTP.")
            else -> Unit
        }
        sb.appendLine()
        sb.appendLine("Demande: $userQuestion")
        return sb.toString()
    }
}
