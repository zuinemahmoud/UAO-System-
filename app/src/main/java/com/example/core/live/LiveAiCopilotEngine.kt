package com.example.core.live

import android.content.Context
import com.example.core.ai.AiCapability
import com.example.core.ai.PrivateLmAutoBridge
import com.example.core.ai.UaoAiService
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

enum class LiveAiChatRole {
    USER,
    ASSISTANT
}

enum class LiveAiTransportCmd(val label: String) {
    PLAY("Lire en Live"),
    PAUSE("Mettre en pause"),
    STOP("Arrêter"),
    BYPASS_ON("Activer Bypass (DRY)"),
    BYPASS_OFF("Activer Traitement (WET)"),
    MONO_ON("Passer en Mono Check"),
    MONO_OFF("Revenir en Stéréo"),
    RESET_FLAT("Réinitialiser à plat")
}

data class LiveAiActionBundle(
    val dspPatch: LiveDspParams? = null,
    val dspPatchSummary: String? = null,
    val presetName: String? = null,
    val transportCmd: LiveAiTransportCmd? = null,
    val workflow: LiveCustomWorkflow? = null,
    val targetModule: ModuleType? = null,
    val originLabel: String = "Analyse IA Live"
) {
    val hasAnyAction: Boolean
        get() = dspPatch != null || transportCmd != null || workflow != null || targetModule != null
}

data class LiveAiCopilotTurn(
    val id: String = UUID.randomUUID().toString(),
    val role: LiveAiChatRole,
    val text: String,
    val isStreaming: Boolean = false,
    val providerLabel: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val actionBundle: LiveAiActionBundle? = null,
    val applied: Boolean = false,
    val workflowSaved: Boolean = false,
    val previousParamsSnapshot: LiveDspParams? = null
)

data class LiveAiCopilotUiState(
    val messages: List<LiveAiCopilotTurn> = emptyList(),
    val isThinking: Boolean = false,
    val autoApplyChanges: Boolean = true,
    val ttsEnabled: Boolean = false,
    val lastProviderLabel: String = "UAO Smart Intelligence (Hors ligne)",
    val lastAppliedSummary: String? = null
)

/**
 * Pure parser, prompt context builder, and deterministic acoustic copilot for UAO LIVE Mode.
 * Allows free-form French/English conversation that translates directly into clamped [LiveDspParams],
 * transport actions, cross-module navigation, and complete [LiveCustomWorkflow] / [LeaWorkflowPlan].
 */
object LiveAiCopilotParser {

    private val ACTION_TAG_REGEX = Regex(
        """\[UAO_LIVE_ACTION\]([\s\S]*?)\[/UAO_LIVE_ACTION\]""",
        RegexOption.IGNORE_CASE
    )
    private val ACTION_PARTIAL_OPEN_REGEX = Regex(
        """\[UAO_LIVE_ACTION\][\s\S]*$""",
        RegexOption.IGNORE_CASE
    )
    private val FENCED_JSON_REGEX = Regex(
        """```json\s*(\{[\s\S]*?\})\s*```""",
        RegexOption.IGNORE_CASE
    )

    private fun fmt(v: Float, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", v)

    private fun signed(v: Float): String =
        if (v >= 0f) "+${fmt(v)}" else fmt(v)

    fun clampParams(p: LiveDspParams): LiveDspParams = p.copy(
        inputGainDb = p.inputGainDb.coerceIn(-18f, 12f),
        lowEqDb = p.lowEqDb.coerceIn(-12f, 12f),
        midEqDb = p.midEqDb.coerceIn(-12f, 12f),
        highEqDb = p.highEqDb.coerceIn(-12f, 12f),
        compThresholdDb = p.compThresholdDb.coerceIn(-36f, 0f),
        compRatio = p.compRatio.coerceIn(1f, 10f),
        saturationDrive = p.saturationDrive.coerceIn(0f, 1f),
        limiterCeilingDb = p.limiterCeilingDb.coerceIn(-6f, 0f),
        outputGainDb = p.outputGainDb.coerceIn(-24f, 6f),
        highPassHz = if (p.highPassHz in 1f..19.9f) 0f else p.highPassHz.coerceIn(0f, 250f),
        stereoWidth = p.stereoWidth.coerceIn(0f, 2f),
        targetLufs = p.targetLufs.coerceIn(-24f, -6f),
        aiReactionSensitivity = p.aiReactionSensitivity.coerceIn(0.5f, 2f),
        fftSmoothing = p.fftSmoothing.coerceIn(0.2f, 0.92f)
    )

    /**
     * Strips any raw `[UAO_LIVE_ACTION]...` tag during live token streaming so chat stays readable.
     */
    fun stripActionMarkupForDisplay(raw: String): String {
        return raw
            .replace(ACTION_TAG_REGEX, "")
            .replace(ACTION_PARTIAL_OPEN_REGEX, "")
            .replace(FENCED_JSON_REGEX, "")
            .trim()
    }

    /**
     * Builds a comprehensive real-time context prompt describing the live audio engine state,
     * active track, telemetry, FFT balance, saved workflows, and recent conversation history.
     */
    fun buildLiveSystemContextPrompt(
        userQuery: String,
        track: AudioTrackItem?,
        analysis: AnalysisResult?,
        params: LiveDspParams,
        status: LivePlaybackStatus,
        telemetry: LiveAudioTelemetry,
        reaction: LiveAiReactionSnapshot,
        systemCapturing: Boolean,
        existingWorkflows: List<LiveCustomWorkflow>,
        recentHistory: List<LiveAiCopilotTurn>
    ): String = buildString {
        appendLine("Tu es l'IA Copilot du Mode LIVE Audio d'UAO System (Console DSP temps réel).")
        appendLine("Réponds en français clair, naturel, concis et musical. Tu pilotes directement la chaîne DSP LIVE, les presets, le transport et les workflows multi-modules.")
        appendLine()
        appendLine("=== ÉTAT AUDIO EN DIRECT ===")
        if (track != null) {
            appendLine("Piste active : ${track.displayName} (${track.format}, ${track.sampleRate} Hz, ${track.bitDepth}-bit, ${track.channels}ch)")
        } else {
            appendLine("Piste active : aucune piste sélectionnée (source possible : capture système)")
        }
        appendLine("Transport : ${when { systemCapturing -> "Capture système Android active"; status.isPlaying -> "Lecture LIVE (${fmt(status.estimatedLatencyMs.toFloat())} ms)"; status.isPaused -> "Pause"; else -> "Arrêté / IDLE" }}")
        appendLine("Télémétrie mesurée : Peak=${fmt(reaction.peakDbfs)} dBFS, RMS=${fmt(reaction.rmsDbfs)} dBFS, Crest=${fmt(reaction.crestDb)} dB, Corr=${fmt(reaction.correlation, 2)}, GR=${fmt(reaction.grDb)} dB")
        appendLine("Équilibre FFT : Bas=${(reaction.bassEnergy * 100).toInt()}%, Médiums=${(reaction.midEnergy * 100).toInt()}%, Aigus=${(reaction.highEnergy * 100).toInt()}%")
        appendLine("Diagnostic instantané IA : [${reaction.badge}] ${reaction.headline} — ${reaction.detail}")
        if (analysis != null) {
            appendLine("Analyse piste : LUFS=${fmt(analysis.lufsIntegrated.toFloat())}, TP=${fmt(analysis.truePeakDbtp.toFloat(), 2)} dBTP, Clips=${analysis.clippingSamples}, Corr=${fmt(analysis.stereoCorrelation.toFloat(), 2)}")
        }
        appendLine()
        appendLine("=== CHAÎNE DSP LIVE ACTUELLE ===")
        appendLine("Bypass=${params.bypass}, MonoCheck=${params.monoFoldDown}, InputGain=${fmt(params.inputGainDb)} dB, HPF=${params.highPassHz.toInt()} Hz, Low120Hz=${signed(params.lowEqDb)} dB, Mid1.2kHz=${signed(params.midEqDb)} dB, High6kHz=${signed(params.highEqDb)} dB")
        appendLine("StereoWidth=${fmt(params.stereoWidth, 2)}x, Comp=${fmt(params.compThresholdDb)} dB (${fmt(params.compRatio)}:1), Saturation=${(params.saturationDrive * 100).toInt()}%, LimiterCeiling=${fmt(params.limiterCeilingDb)} dB, OutputGain=${fmt(params.outputGainDb)} dB, CibleLUFS=${fmt(params.targetLufs)}")
        if (existingWorkflows.isNotEmpty()) {
            appendLine("Workflows existants (${existingWorkflows.size}) : ${existingWorkflows.take(5).joinToString { it.name }}")
        }
        if (recentHistory.isNotEmpty()) {
            appendLine()
            appendLine("=== HISTORIQUE RÉCENT ===")
            recentHistory.takeLast(4).forEach { turn ->
                val prefix = if (turn.role == LiveAiChatRole.USER) "Utilisateur" else "IA Live"
                appendLine("$prefix : ${turn.text.take(220)}")
            }
        }
        appendLine()
        appendLine("=== FORMAT D'ACTION OPTIONNEL ===")
        appendLine("Si l'utilisateur demande un réglage sonore, un preset, une action de lecture ou la création d'un workflow, termine ta réponse par un bloc JSON exact entre balises :")
        appendLine("[UAO_LIVE_ACTION]{\"dspPatch\":{\"highPassHz\":55,\"lowEqDb\":-1.5,\"midEqDb\":0.5,\"highEqDb\":1.2,\"stereoWidth\":1.2,\"compThresholdDb\":-16,\"compRatio\":2.8,\"saturationDrive\":0.18,\"limiterCeilingDb\":-1.0,\"outputGainDb\":0.0,\"targetLufs\":-14.0,\"monoFoldDown\":false,\"bypass\":false},\"transport\":\"PLAY|PAUSE|STOP|BYPASS_ON|BYPASS_OFF|MONO_ON|MONO_OFF|RESET_FLAT\",\"targetModule\":\"MASTER|CLEANING|ENHANCE|ANALYZE|VOCAL_STUDIO|VISUALIZER_STUDIO|EXPORT\",\"workflow\":{\"name\":\"Nom court\",\"category\":\"Live|Master|Voix|Club|Podcast\",\"targetModule\":\"MASTER|CLEANING|LIVE_CONSOLE|EXPORT\",\"description\":\"Résumé concret\"}}[/UAO_LIVE_ACTION]")
        appendLine("Inclus uniquement les champs nécessaires. Ne mets pas d'explications à l'intérieur des balises.")
        appendLine()
        appendLine("Message utilisateur : $userQuery")
    }

    /**
     * Parses structured `[UAO_LIVE_ACTION]` or JSON blocks returned by an external/local LLM,
     * falling back cleanly to deterministic acoustic intent extraction when needed.
     */
    fun parseAssistantResponse(
        rawReply: String,
        userQuery: String,
        currentParams: LiveDspParams,
        reaction: LiveAiReactionSnapshot,
        track: AudioTrackItem?,
        analysis: AnalysisResult?
    ): Pair<String, LiveAiActionBundle?> {
        val tagMatch = ACTION_TAG_REGEX.find(rawReply)
        val fencedMatch = if (tagMatch == null) FENCED_JSON_REGEX.find(rawReply) else null
        val jsonRaw = tagMatch?.groupValues?.getOrNull(1)?.trim()
            ?: fencedMatch?.groupValues?.getOrNull(1)?.trim()

        val parsedFromJson = jsonRaw?.let {
            parseActionJsonOrNull(it, currentParams, reaction, track)
        }

        val cleanDisplay = stripActionMarkupForDisplay(rawReply)
        if (parsedFromJson != null && parsedFromJson.hasAnyAction) {
            val readable = cleanDisplay.ifBlank {
                buildHumanSummaryFromBundle(parsedFromJson)
            }
            return readable to parsedFromJson
        }

        // Deterministic acoustic + natural-language fallback so LIVE AI ALWAYS works smoothly offline too
        val inferred = inferLocalLiveActions(
            userQuery = userQuery,
            currentParams = currentParams,
            reaction = reaction,
            track = track,
            analysis = analysis
        )
        val finalText = cleanDisplay.ifBlank {
            buildNaturalOfflineReply(userQuery, currentParams, reaction, track, analysis, inferred)
        }
        return finalText to inferred.takeIf { it.hasAnyAction }
    }

    private fun parseActionJsonOrNull(
        jsonText: String,
        base: LiveDspParams,
        reaction: LiveAiReactionSnapshot,
        track: AudioTrackItem?
    ): LiveAiActionBundle? = runCatching {
        val root = JSONObject(jsonText)
        var workingParams = base
        var hasDsp = false

        val presetQuery = root.optString("preset", "").ifBlank { root.optString("presetName", "") }.trim()
        var matchedPresetName: String? = null
        if (presetQuery.isNotEmpty()) {
            val match = LivePresetManager.BUILT_IN_PRESETS.firstOrNull {
                it.id.equals(presetQuery, ignoreCase = true) ||
                    it.name.contains(presetQuery, ignoreCase = true)
            }
            if (match != null) {
                workingParams = match.params
                matchedPresetName = match.name
                hasDsp = true
            }
        }

        val patchObj = root.optJSONObject("dspPatch") ?: root.optJSONObject("params")
        if (patchObj != null) {
            fun optF(key: String, deltaKey: String, cur: Float): Float {
                return when {
                    patchObj.has(key) -> patchObj.optDouble(key, cur.toDouble()).toFloat()
                    patchObj.has(deltaKey) -> cur + patchObj.optDouble(deltaKey, 0.0).toFloat()
                    else -> cur
                }
            }
            workingParams = clampParams(
                workingParams.copy(
                    bypass = patchObj.optBoolean("bypass", workingParams.bypass),
                    monoFoldDown = patchObj.optBoolean("monoFoldDown", workingParams.monoFoldDown),
                    inputGainDb = optF("inputGainDb", "inputGainDelta", workingParams.inputGainDb),
                    lowEqDb = optF("lowEqDb", "lowEqDelta", workingParams.lowEqDb),
                    midEqDb = optF("midEqDb", "midEqDelta", workingParams.midEqDb),
                    highEqDb = optF("highEqDb", "highEqDelta", workingParams.highEqDb),
                    compThresholdDb = optF("compThresholdDb", "compThresholdDelta", workingParams.compThresholdDb),
                    compRatio = optF("compRatio", "compRatioDelta", workingParams.compRatio),
                    saturationDrive = optF("saturationDrive", "saturationDelta", workingParams.saturationDrive),
                    limiterCeilingDb = optF("limiterCeilingDb", "limiterCeilingDelta", workingParams.limiterCeilingDb),
                    outputGainDb = optF("outputGainDb", "outputGainDelta", workingParams.outputGainDb),
                    highPassHz = optF("highPassHz", "highPassDelta", workingParams.highPassHz),
                    stereoWidth = optF("stereoWidth", "stereoWidthDelta", workingParams.stereoWidth),
                    targetLufs = optF("targetLufs", "targetLufsDelta", workingParams.targetLufs)
                )
            )
            hasDsp = workingParams != base
        }

        val transportStr = root.optString("transport", "").trim().uppercase(Locale.US)
        val transportCmd = runCatching {
            if (transportStr.isNotEmpty()) LiveAiTransportCmd.valueOf(transportStr) else null
        }.getOrNull()

        val modStr = root.optString("targetModule", "").trim().uppercase(Locale.US)
        val targetModule = resolveModuleOrNull(modStr)

        val wfObj = root.optJSONObject("workflow")
        val workflow = if (wfObj != null) {
            val wfTarget = resolveModuleOrNull(wfObj.optString("targetModule", "")) ?: targetModule ?: ModuleType.MASTER
            val wfName = wfObj.optString("name", "").trim().ifBlank {
                track?.displayName?.substringBeforeLast('.')?.take(20)?.let { "IA Live · $it" } ?: "Workflow IA Live"
            }
            LiveCustomWorkflow(
                name = wfName,
                description = wfObj.optString("description", "").trim(),
                category = wfObj.optString("category", "Live").ifBlank { "Live" },
                targetModule = wfTarget,
                sourceTrackName = track?.displayName.orEmpty(),
                lastTelemetrySummary = "${reaction.headline} · ${reaction.detail}",
                params = workingParams
            )
        } else null

        val diffSummary = if (hasDsp) summarizeDspDiff(base, workingParams) else null
        LiveAiActionBundle(
            dspPatch = if (hasDsp) workingParams else null,
            dspPatchSummary = diffSummary,
            presetName = matchedPresetName,
            transportCmd = transportCmd,
            workflow = workflow,
            targetModule = targetModule,
            originLabel = "IA Structurée"
        )
    }.getOrNull()

    /**
     * Deterministic, zero-latency French/English LIVE DSP + Workflow intent analyzer.
     * Ensures users can speak freely to the Live AI even 100% offline with zero external LLM.
     */
    fun inferLocalLiveActions(
        userQuery: String,
        currentParams: LiveDspParams,
        reaction: LiveAiReactionSnapshot,
        track: AudioTrackItem?,
        analysis: AnalysisResult?
    ): LiveAiActionBundle {
        val q = userQuery.lowercase(Locale.FRANCE)
        var next = currentParams
        var matchedPresetName: String? = null

        // 1. Check built-in preset matching first
        when {
            "flat" in q || "neutre" in q || "plat" in q || "réinitialis" in q || "reset" in q -> {
                next = LivePresetManager.BUILT_IN_PRESETS[0].params
                matchedPresetName = LivePresetManager.BUILT_IN_PRESETS[0].name
            }
            "club" in q || "punch" in q || "chaud" in q || "warm" in q -> {
                next = LivePresetManager.BUILT_IN_PRESETS[1].params
                matchedPresetName = LivePresetManager.BUILT_IN_PRESETS[1].name
            }
            "podcast" in q || "broadcast" in q || ("voix" in q && "workflow" !in q && "plus" !in q) -> {
                next = LivePresetManager.BUILT_IN_PRESETS[2].params
                matchedPresetName = LivePresetManager.BUILT_IN_PRESETS[2].name
            }
            "nuit" in q || "night" in q || "casque" in q -> {
                next = LivePresetManager.BUILT_IN_PRESETS[3].params
                matchedPresetName = LivePresetManager.BUILT_IN_PRESETS[3].name
            }
            "acousti" in q || "acoustic" in q -> {
                next = LivePresetManager.BUILT_IN_PRESETS[4].params
                matchedPresetName = LivePresetManager.BUILT_IN_PRESETS[4].name
            }
        }

        // 2. Specific acoustic & DSP adjustments
        if ("optimis" in q || "équilibre" in q || "equilibre" in q || "auto" in q || "améliore" in q || "ameliore" in q || "corrige" in q || "clip" in q || "sature" in q) {
            next = applyAcousticAutoOptimize(next, reaction, analysis)
        }
        if ("enlev" in q || "enlèv" in q || "coupe" in q || "nettoi" in q || "propre" in q || "clean" in q) {
            if ("sub" in q || "grave" in q || "bass" in q || "boue" in q || "mud" in q || "rumble" in q) {
                next = next.copy(
                    highPassHz = next.highPassHz.coerceAtLeast(70f),
                    lowEqDb = (next.lowEqDb - 2.0f).coerceIn(-12f, 12f)
                )
            }
        }
        if ("plus de basse" in q || "plus de grave" in q || "ajoute des basses" in q || "boost bass" in q || "profond" in q) {
            next = next.copy(lowEqDb = (next.lowEqDb + 2.5f).coerceIn(-12f, 12f))
        }
        if ("moins de basse" in q || "trop de basse" in q || "baisse les basses" in q) {
            next = next.copy(lowEqDb = (next.lowEqDb - 2.5f).coerceIn(-12f, 12f))
        }
        if ("clarté" in q || "clarte" in q || "présence" in q || "presence" in q || "voix" in q) {
            next = next.copy(
                highPassHz = next.highPassHz.coerceAtLeast(65f),
                midEqDb = (next.midEqDb + 1.8f).coerceIn(-12f, 12f)
            )
        }
        if ("air" in q || "brillance" in q || "plus d'aigu" in q) {
            next = next.copy(highEqDb = (next.highEqDb + 2.0f).coerceIn(-12f, 12f))
        }
        if ("doux" in q || "agressif" in q || "moins d'aigu" in q || "sifflant" in q) {
            next = next.copy(highEqDb = (next.highEqDb - 2.0f).coerceIn(-12f, 12f))
        }
        if ("large" in q || "wide" in q || "spatial" in q || "espace" in q || "stéréo" in q || "stereo" in q) {
            if ("trop" !in q && "rédui" !in q && "mono" !in q) {
                next = next.copy(stereoWidth = (next.stereoWidth + 0.25f).coerceIn(0.8f, 1.65f))
            }
        }
        if ("chaleur" in q || "analog" in q || "tape" in q || "satur" in q && "pas" !in q && "évit" !in q && "pourquoi" !in q) {
            next = next.copy(saturationDrive = (next.saturationDrive + 0.18f).coerceIn(0f, 0.55f))
        }
        if ("compress" in q || "compact" in q || "dense" in q || "tenir" in q) {
            next = next.copy(
                compThresholdDb = (next.compThresholdDb - 3f).coerceIn(-28f, -6f),
                compRatio = (next.compRatio + 0.8f).coerceIn(1.5f, 5.5f)
            )
        }

        // Streaming target extraction
        when {
            "spotify" in q || "youtube" in q || "soundcloud" in q || "tiktok" in q -> {
                next = next.copy(targetLufs = -14.0f, limiterCeilingDb = (-1.0f).coerceAtMost(next.limiterCeilingDb))
            }
            "apple" in q -> {
                next = next.copy(targetLufs = -16.0f, limiterCeilingDb = (-1.0f).coerceAtMost(next.limiterCeilingDb))
            }
            "club" in q || "dj" in q || "fort" in q || "puissant" in q -> {
                next = next.copy(targetLufs = -9.5f, limiterCeilingDb = -0.8f)
            }
        }

        // Explicit numeric extraction from French/English requests (e.g. "HPF à 80 Hz", "enlève le sub à 85 hz", "cible -12 lufs")
        Regex("""(?:hpf|passe[- ]?haut|coupe[- ]?bas|low[- ]?cut|sub|basse|grave)\s*(?:à|a|=)?\s*(\d{2,3})\s*(?:hz)?""").find(q)?.let { m ->
            val hz = m.groupValues[1].toFloatOrNull()
            if (hz != null) next = next.copy(highPassHz = hz.coerceIn(0f, 250f))
        }
        Regex("""(-?\d{1,2}(?:[.,]\d)?)\s*lufs""").find(q)?.let { m ->
            val lufs = m.groupValues[1].replace(',', '.').toFloatOrNull()
            if (lufs != null) next = next.copy(targetLufs = lufs.coerceIn(-24f, -6f))
        }

        // 3. Transport command
        val transportCmd = when {
            "bypass" in q && ("désactiv" in q || "enlèv" in q || "wet" in q || "active le traitement" in q) -> {
                next = next.copy(bypass = false, liveEnabled = true)
                LiveAiTransportCmd.BYPASS_OFF
            }
            "bypass" in q || ("dry" in q && "wet" !in q) -> {
                next = next.copy(bypass = true)
                LiveAiTransportCmd.BYPASS_ON
            }
            "remet" in q && "stéréo" in q || "quitte mono" in q -> {
                next = next.copy(monoFoldDown = false)
                LiveAiTransportCmd.MONO_OFF
            }
            "passe en mono" in q || "vérifie en mono" in q || "verifie en mono" in q || "mono check" in q -> {
                next = next.copy(monoFoldDown = true)
                LiveAiTransportCmd.MONO_ON
            }
            "mets en pause" in q || "met en pause" in q || q == "pause" -> LiveAiTransportCmd.PAUSE
            "arrête" in q || "arrete" in q || q == "stop" -> LiveAiTransportCmd.STOP
            "lance la lecture" in q || "joue la piste" in q || "play live" in q -> LiveAiTransportCmd.PLAY
            else -> null
        }

        next = clampParams(next)
        val hasDspDiff = next != currentParams

        // 4. Target module & Workflow creation intent
        val targetModule = when {
            "master" in q -> ModuleType.MASTER
            "clean" in q || "nettoy" in q -> ModuleType.CLEANING
            "enhance" in q -> ModuleType.ENHANCE
            "vocal" in q || "voix" in q && ("module" in q || "ouvre" in q || "studio" in q) -> ModuleType.VOCAL_STUDIO
            "export" in q || "mp3" in q || "wav" in q || "m4a" in q -> ModuleType.EXPORT
            "visual" in q || "spectre" in q -> ModuleType.VISUALIZER_STUDIO
            "analy" in q && ("module" in q || "ouvre" in q || "complet" in q) -> ModuleType.ANALYZE
            else -> null
        }

        val wantsWorkflow = "workflow" in q || "chaîne" in q || "chaine" in q || "automatis" in q || "routine" in q || "enchaîne" in q || "enchaine" in q
        val workflow = if (wantsWorkflow) {
            val cat = when {
                "club" in q -> "Club"
                "podcast" in q -> "Podcast"
                "voix" in q || "vocal" in q -> "Voix"
                "master" in q || "spotify" in q || "apple" in q || "youtube" in q -> "Master"
                else -> "Live"
            }
            val wfTarget = targetModule ?: when {
                "export" in q -> ModuleType.EXPORT
                "clean" in q -> ModuleType.CLEANING
                else -> ModuleType.MASTER
            }
            val suffix = when {
                "spotify" in q -> "Spotify -14 LUFS"
                "apple" in q -> "Apple -16 LUFS"
                "club" in q -> "Club Punch"
                "voix" in q || "podcast" in q -> "Voix Claire"
                else -> track?.displayName?.substringBeforeLast('.')?.take(18) ?: "Session Live"
            }
            LiveCustomWorkflow(
                name = "IA Live · $suffix",
                description = "Généré par IA Live : ${summarizeDspDiff(LiveDspParams(), next).ifBlank { "Chaîne LIVE + $cat" }}",
                category = cat,
                targetModule = wfTarget,
                sourceTrackName = track?.displayName.orEmpty(),
                lastTelemetrySummary = "${reaction.headline} · ${reaction.detail}",
                params = next
            )
        } else null

        return LiveAiActionBundle(
            dspPatch = if (hasDspDiff) next else null,
            dspPatchSummary = if (hasDspDiff) summarizeDspDiff(currentParams, next) else null,
            presetName = matchedPresetName,
            transportCmd = transportCmd,
            workflow = workflow,
            targetModule = targetModule,
            originLabel = "Analyse acoustique LIVE"
        )
    }

    private fun applyAcousticAutoOptimize(
        base: LiveDspParams,
        reaction: LiveAiReactionSnapshot,
        analysis: AnalysisResult?
    ): LiveDspParams {
        var next = base.copy(bypass = false, liveEnabled = true)
        if (reaction.level == LiveAiReactionLevel.CRITICAL || reaction.peakDbfs > -0.3f) {
            next = next.copy(
                outputGainDb = (next.outputGainDb - 2.0f).coerceIn(-24f, 6f),
                limiterCeilingDb = (-1.0f).coerceAtMost(next.limiterCeilingDb)
            )
        }
        if (reaction.bassEnergy > 0.58f && next.highPassHz < 45f) {
            next = next.copy(highPassHz = 60f, lowEqDb = (next.lowEqDb - 1.2f).coerceIn(-12f, 12f))
        }
        if (reaction.correlation < 0.2f || (analysis?.stereoCorrelation ?: 1.0) < 0.2) {
            next = next.copy(stereoWidth = next.stereoWidth.coerceAtMost(0.90f))
        }
        if (reaction.highEnergy > 0.56f && next.highEqDb > 1.0f) {
            next = next.copy(highEqDb = (next.highEqDb - 1.2f).coerceIn(-12f, 12f))
        }
        if (next == base) {
            next = next.copy(
                highPassHz = if (next.highPassHz < 20f) 32f else next.highPassHz,
                compThresholdDb = -16f,
                compRatio = 2.4f,
                limiterCeilingDb = -1.0f,
                saturationDrive = if (next.saturationDrive == 0f) 0.10f else next.saturationDrive
            )
        }
        return next
    }

    fun summarizeDspDiff(before: LiveDspParams, after: LiveDspParams): String {
        val parts = mutableListOf<String>()
        if (before.bypass != after.bypass) parts += if (after.bypass) "Bypass DRY" else "WET actif"
        if (before.monoFoldDown != after.monoFoldDown) parts += if (after.monoFoldDown) "Mono Check" else "Stéréo"
        if (abs(before.highPassHz - after.highPassHz) >= 1f) {
            parts += if (after.highPassHz < 20f) "HPF OFF" else "HPF ${after.highPassHz.toInt()}Hz"
        }
        if (abs(before.lowEqDb - after.lowEqDb) >= 0.1f) parts += "Low ${signed(after.lowEqDb)}dB"
        if (abs(before.midEqDb - after.midEqDb) >= 0.1f) parts += "Mid ${signed(after.midEqDb)}dB"
        if (abs(before.highEqDb - after.highEqDb) >= 0.1f) parts += "High ${signed(after.highEqDb)}dB"
        if (abs(before.stereoWidth - after.stereoWidth) >= 0.03f) parts += "Largeur ${fmt(after.stereoWidth, 2)}x"
        if (abs(before.compThresholdDb - after.compThresholdDb) >= 0.5f || abs(before.compRatio - after.compRatio) >= 0.15f) {
            parts += "Comp ${fmt(after.compThresholdDb)}dB/${fmt(after.compRatio)}:1"
        }
        if (abs(before.saturationDrive - after.saturationDrive) >= 0.02f) parts += "Sat ${(after.saturationDrive * 100).toInt()}%"
        if (abs(before.limiterCeilingDb - after.limiterCeilingDb) >= 0.1f) parts += "Lim ${fmt(after.limiterCeilingDb)}dB"
        if (abs(before.outputGainDb - after.outputGainDb) >= 0.1f) parts += "Out ${signed(after.outputGainDb)}dB"
        if (abs(before.targetLufs - after.targetLufs) >= 0.2f) parts += "Cible ${fmt(after.targetLufs)}LUFS"
        return parts.joinToString(" · ")
    }

    private fun buildHumanSummaryFromBundle(bundle: LiveAiActionBundle): String = buildString {
        bundle.presetName?.let { append("Preset proposé : $it. ") }
        bundle.dspPatchSummary?.let { append("Réglages Live prêts : $it. ") }
        bundle.transportCmd?.let { append("Commande : ${it.label}. ") }
        bundle.workflow?.let { append("Workflow prêt : ${it.name} (${it.targetModule.shortTitle}).") }
    }.trim()

    private fun buildNaturalOfflineReply(
        userQuery: String,
        params: LiveDspParams,
        reaction: LiveAiReactionSnapshot,
        track: AudioTrackItem?,
        analysis: AnalysisResult?,
        bundle: LiveAiActionBundle
    ): String {
        val sb = StringBuilder()
        val trackLabel = track?.displayName ?: "signal LIVE actif"
        sb.appendLine("Diagnostic en direct ($trackLabel) : ${reaction.headline} (${reaction.detail}).")
        if (bundle.dspPatchSummary != null) {
            sb.appendLine("• Réglage LIVE calculé : ${bundle.dspPatchSummary}.")
        }
        if (bundle.workflow != null) {
            sb.appendLine("• Workflow généré : « ${bundle.workflow.name} » → enchaîne Console LIVE, nettoyage si nécessaire et ${bundle.workflow.targetModule.shortTitle} à ${fmt(bundle.workflow.params.targetLufs)} LUFS.")
        }
        if (bundle.transportCmd != null) {
            sb.appendLine("• Action transport : ${bundle.transportCmd.label}.")
        }
        if (!bundle.hasAnyAction) {
            val lufsNote = analysis?.let { " | Analyse titre : ${fmt(it.lufsIntegrated.toFloat())} LUFS, TP ${fmt(it.truePeakDbtp.toFloat(), 2)} dBTP" }.orEmpty()
            sb.appendLine("• Chaîne actuelle : HPF ${params.highPassHz.toInt()} Hz, EQ ${signed(params.lowEqDb)}/${signed(params.midEqDb)}/${signed(params.highEqDb)} dB, Largeur ${fmt(params.stereoWidth, 2)}x, Limiteur ${fmt(params.limiterCeilingDb)} dB$lufsNote.")
            reaction.recommendedAction?.let { sb.appendLine("• Conseil : $it") }
            sb.append("Demande-moi par exemple « enlève le sub », « rends ça plus large et punchy » ou « crée un workflow Master Spotify ».")
        }
        return sb.toString().trim()
    }

    private fun resolveModuleOrNull(raw: String): ModuleType? {
        if (raw.isBlank()) return null
        return runCatching { ModuleType.valueOf(raw) }.getOrNull() ?: when {
            "MASTER" in raw -> ModuleType.MASTER
            "CLEAN" in raw -> ModuleType.CLEANING
            "ENHANCE" in raw -> ModuleType.ENHANCE
            "ANALY" in raw -> ModuleType.ANALYZE
            "VOCAL" in raw -> ModuleType.VOCAL_STUDIO
            "VISUAL" in raw -> ModuleType.VISUALIZER_STUDIO
            "EXPORT" in raw -> ModuleType.EXPORT
            "LIVE" in raw -> ModuleType.LIVE_CONSOLE
            else -> null
        }
    }
}

/**
 * Shared singleton session controller for the Conversational LIVE AI Copilot.
 * Keeps [LiveConsoleScreen] and [LiveFloatingSquareButton] 100% synchronized across screens.
 */
object LiveAiCopilotSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(LiveAiCopilotUiState())
    val state: StateFlow<LiveAiCopilotUiState> = _state.asStateFlow()

    fun setAutoApply(enabled: Boolean) {
        _state.value = _state.value.copy(autoApplyChanges = enabled)
    }

    fun setTtsEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(ttsEnabled = enabled)
    }

    fun clearHistory() {
        activeJob?.cancel()
        _state.value = _state.value.copy(
            messages = emptyList(),
            isThinking = false,
            lastAppliedSummary = null
        )
    }

    fun cancelActiveRequest() {
        activeJob?.cancel()
        _state.value = _state.value.copy(isThinking = false)
    }

    fun ask(
        context: Context,
        query: String,
        track: AudioTrackItem?,
        analysis: AnalysisResult?,
        currentParams: LiveDspParams,
        status: LivePlaybackStatus,
        telemetry: LiveAudioTelemetry,
        reaction: LiveAiReactionSnapshot,
        systemCapturing: Boolean,
        projectsDir: File,
        onApplyLiveParams: (LiveDspParams) -> Unit,
        onTransportCommand: (LiveAiTransportCmd) -> Unit = {},
        onWorkflowSaved: (LiveCustomWorkflow) -> Unit = {},
        onAutoSpeakReply: (String) -> Unit = {},
        onMessage: (String) -> Unit = {}
    ) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return
        activeJob?.cancel()

        val userTurn = LiveAiCopilotTurn(
            role = LiveAiChatRole.USER,
            text = cleanQuery
        )
        val assistantId = UUID.randomUUID().toString()
        val placeholderTurn = LiveAiCopilotTurn(
            id = assistantId,
            role = LiveAiChatRole.ASSISTANT,
            text = "",
            isStreaming = true,
            providerLabel = "Analyse LIVE…"
        )
        val historySnapshot = _state.value.messages.takeLast(4)
        _state.value = _state.value.copy(
            messages = (_state.value.messages + userTurn + placeholderTurn).takeLast(30),
            isThinking = true
        )

        val appCtx = context.applicationContext
        activeJob = scope.launch {
            try {
                // Auto-probe PrivateLM bridge silently if enabled so conversational queries use real local LLM when online
                var bridge = PrivateLmAutoBridge.status.value
                if (!bridge.isConnected && PrivateLmAutoBridge.isAutoConnectEnabled(appCtx)) {
                    bridge = PrivateLmAutoBridge.probeAndConnectNow(appCtx, autoActivateProvider = true)
                }

                val existingWorkflows = LiveWorkflowStore.workflows.value
                val fullPrompt = LiveAiCopilotParser.buildLiveSystemContextPrompt(
                    userQuery = cleanQuery,
                    track = track,
                    analysis = analysis,
                    params = currentParams,
                    status = status,
                    telemetry = telemetry,
                    reaction = reaction,
                    systemCapturing = systemCapturing,
                    existingWorkflows = existingWorkflows,
                    recentHistory = historySnapshot
                )

                val (rawReply, providerId) = UaoAiService.streamAdviceRouted(
                    context = appCtx,
                    prompt = fullPrompt,
                    capability = AiCapability.DIAGNOSIS
                ) { partial ->
                    val displayPartial = LiveAiCopilotParser.stripActionMarkupForDisplay(partial)
                    updateTurn(assistantId) { t ->
                        t.copy(
                            text = displayPartial.ifBlank { "Réflexion IA en cours…" },
                            providerLabel = friendlyProviderLabel(providerId = "", bridgePort = if (bridge.isConnected) (bridge.port ?: 0) else 0)
                        )
                    }
                }

                val (finalText, bundle) = LiveAiCopilotParser.parseAssistantResponse(
                    rawReply = rawReply,
                    userQuery = cleanQuery,
                    currentParams = currentParams,
                    reaction = reaction,
                    track = track,
                    analysis = analysis
                )
                val friendlyProvider = friendlyProviderLabel(providerId, if (bridge.isConnected) (bridge.port ?: 0) else 0)

                val shouldAutoApply = _state.value.autoApplyChanges && (bundle?.dspPatch != null || bundle?.transportCmd != null)
                var appliedNow = false
                var workflowSavedNow = false
                val prevSnapshot = if (bundle?.dspPatch != null) currentParams else null

                if (shouldAutoApply) {
                    withContext(Dispatchers.Main) {
                        bundle?.dspPatch?.let { patch ->
                            onApplyLiveParams(patch)
                            appliedNow = true
                        }
                        bundle?.transportCmd?.let { cmd ->
                            onTransportCommand(cmd)
                            appliedNow = true
                        }
                    }
                }

                if (shouldAutoApply && bundle?.workflow != null) {
                    LiveWorkflowStore.addOrUpdate(projectsDir, bundle.workflow)
                    workflowSavedNow = true
                    withContext(Dispatchers.Main) {
                        onWorkflowSaved(bundle.workflow)
                    }
                }

                updateTurn(assistantId) { t ->
                    t.copy(
                        text = finalText,
                        isStreaming = false,
                        providerLabel = friendlyProvider,
                        actionBundle = bundle,
                        applied = appliedNow,
                        workflowSaved = workflowSavedNow,
                        previousParamsSnapshot = prevSnapshot
                    )
                }

                val summaryNotice = bundle?.dspPatchSummary?.takeIf { appliedNow }
                    ?: bundle?.workflow?.name?.takeIf { workflowSavedNow }?.let { "Workflow créé : $it" }

                _state.value = _state.value.copy(
                    isThinking = false,
                    lastProviderLabel = friendlyProvider,
                    lastAppliedSummary = summaryNotice ?: _state.value.lastAppliedSummary
                )

                withContext(Dispatchers.Main) {
                    if (summaryNotice != null) onMessage("IA Live appliquée : $summaryNotice")
                    if (_state.value.ttsEnabled && finalText.isNotBlank()) {
                        onAutoSpeakReply(finalText)
                    }
                }
            } catch (_: CancellationException) {
                updateTurn(assistantId) { t ->
                    t.copy(isStreaming = false, text = t.text.ifBlank { "Requête interrompue." })
                }
                _state.value = _state.value.copy(isThinking = false)
            } catch (e: Exception) {
                UaoErrorLogStore.log(appCtx, "LIVE_AI_COPILOT", "Live AI error: ${e.message}", e)
                val fallbackBundle = LiveAiCopilotParser.inferLocalLiveActions(
                    userQuery = cleanQuery,
                    currentParams = currentParams,
                    reaction = reaction,
                    track = track,
                    analysis = analysis
                )
                updateTurn(assistantId) { t ->
                    t.copy(
                        isStreaming = false,
                        providerLabel = "Fallback Acoustique LIVE",
                        text = "Diagnostic local : ${reaction.headline} (${reaction.detail}).",
                        actionBundle = fallbackBundle.takeIf { it.hasAnyAction }
                    )
                }
                _state.value = _state.value.copy(isThinking = false)
            }
        }
    }

    fun markTurnApplied(turnId: String, previousSnapshot: LiveDspParams?) {
        updateTurn(turnId) { it.copy(applied = true, previousParamsSnapshot = previousSnapshot ?: it.previousParamsSnapshot) }
    }

    fun markTurnReverted(turnId: String) {
        updateTurn(turnId) { it.copy(applied = false) }
    }

    fun markTurnWorkflowSaved(turnId: String) {
        updateTurn(turnId) { it.copy(workflowSaved = true) }
    }

    private fun updateTurn(id: String, transform: (LiveAiCopilotTurn) -> LiveAiCopilotTurn) {
        _state.value = _state.value.copy(
            messages = _state.value.messages.map { if (it.id == id) transform(it) else it }
        )
    }

    private fun friendlyProviderLabel(providerId: String, bridgePort: Int): String = when {
        providerId.startsWith("gguf:") -> "GGUF · ${providerId.removePrefix("gguf:")}"
        "privatel" in providerId.lowercase(Locale.US) || bridgePort > 0 ->
            if (bridgePort > 0) "PrivateLM :$bridgePort" else "PrivateLM Local"
        providerId == "uao_smart_intelligence" || providerId.isBlank() -> "UAO Smart Intelligence"
        else -> providerId
    }
}
