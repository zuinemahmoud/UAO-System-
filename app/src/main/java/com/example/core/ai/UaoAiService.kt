package com.example.core.ai

import android.util.Log
import com.example.core.models.*
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "UaoAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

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
        val suggestedMetadata: MetadataDraft? = null
    ) : AiUiState
    data class Error(val message: String, val moduleId: String) : AiUiState
}

/**
 * Opt-in Gemini AI assistant routed exclusively through Firebase AI Logic (App Check attested).
 * Only sends technical metrics / metadata text upon explicit user tap — never uploads audio binaries.
 */
object UaoAiService {

    private val systemPrompt = content {
        text(
            "You are UAO Studio Engineer, a concise senior mastering & DSP audio assistant inside the UAO System Android app. " +
                "Respond in clear, practical French when the prompt is in French (otherwise match the user language). " +
                "Give concrete, restrained mastering/cleaning/DSP advice strictly grounded in the measured technical values provided. " +
                "Never invent measurements not present in the context."
        )
    }

    private fun createTextModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = systemPrompt,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryTextModel by lazy {
        createTextModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackTextModel by lazy {
        createTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val masterSuggestionSchema = Schema.obj(
        properties = mapOf(
            "rationale" to Schema.string(description = "Concise engineering explanation in French"),
            "targetLufs" to Schema.double(description = "Target integrated LUFS between -20 and -8"),
            "ceilingDbtp" to Schema.double(description = "True peak ceiling dBTP between -3.0 and -0.2"),
            "highPassHz" to Schema.double(description = "Sub-rumble HPF cutoff Hz between 20 and 80"),
            "lowShelfDb" to Schema.double(description = "Low shelf 90 Hz gain dB between -4 and +4"),
            "lowMidDipDb" to Schema.double(description = "Low-mid 320 Hz bell gain dB between -4 and +4"),
            "presenceDb" to Schema.double(description = "Presence 3.2 kHz bell gain dB between -4 and +4"),
            "airShelfDb" to Schema.double(description = "Air shelf 11 kHz gain dB between -4 and +4"),
            "compThresholdDb" to Schema.double(description = "Bus compressor threshold dB between -30 and -4"),
            "compRatio" to Schema.double(description = "Bus compressor ratio between 1.2 and 6.0"),
            "stereoWidth" to Schema.double(description = "Mid/Side stereo width between 0.7 and 1.35"),
            "saturationDrive" to Schema.double(description = "Harmonic tape saturation drive 0.0 to 0.5"),
            "multibandEnabled" to Schema.boolean(description = "Enable 3-band multiband compressor"),
            "deEsserAmount" to Schema.double(description = "Dynamic harshness/de-esser amount 0.0 to 0.7"),
            "monoMakerHz" to Schema.double(description = "Mono-maker sub bass cutoff Hz 0 to 160")
        )
    )

    private fun createMasterJsonModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = systemPrompt,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = masterSuggestionSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryMasterJsonModel by lazy {
        createMasterJsonModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackMasterJsonModel by lazy {
        createMasterJsonModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamAdvice(
        prompt: String,
        onChunk: (String) -> Unit
    ): String {
        return runWithFallback(primaryTextModel, fallbackTextModel) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    sb.append(delta)
                    onChunk(sb.toString())
                }
            }
            sb.toString()
        }
    }

    suspend fun probeModel(modelName: String, prompt: String): String {
        require(modelName.isNotBlank()) { "Firebase model name cannot be blank" }
        val response = StringBuilder()
        createTextModel(modelName.trim(), ThinkingLevel.MINIMAL)
            .generateContentStream(prompt)
            .collect { chunk ->
                chunk.text?.let { delta ->
                    if (delta.isNotEmpty()) response.append(delta)
                }
            }
        return response.toString()
    }

    /**
     * Routes text advice through [AIFallbackManager] when a non-Firebase default provider is active
     * (preserving consent gates, quotas, fallback chain, and Keystore isolation), while retaining
     * low-latency token streaming when Gemini (Firebase AI Logic) is the active default provider.
     */
    suspend fun streamAdviceRouted(
        context: android.content.Context,
        prompt: String,
        capability: AiCapability = AiCapability.DIAGNOSIS,
        idempotencyKey: String? = null,
        onChunk: (String) -> Unit
    ): Pair<String, String> {
        val defaultProvider = AIProviderManager.listProviders(context).firstOrNull { it.isDefault && it.enabled }
        if (defaultProvider == null || defaultProvider.type == AiProviderType.GEMINI_FIREBASE) {
            val text = streamAdvice(prompt, onChunk)
            return text to AiProviderId.GEMINI_FIREBASE.id
        }
        val sys = "You are UAO Studio Engineer, a concise senior mastering & DSP audio assistant inside UAO System. " +
            "Respond in clear, practical French when the prompt is in French (otherwise match the user language). " +
            "Never invent measurements not present in the context."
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
        throw IllegalStateException(fb.fallbackSummary)
    }

    suspend fun suggestMasteringParams(
        goalPrompt: String,
        baseParams: MasterParams,
        analysis: AnalysisResult?
    ): Pair<String, MasterParams> {
        val metrics = if (analysis != null) {
            """
            Mesures réelles du fichier (${analysis.fileName}):
            - Format: ${analysis.format} ${analysis.sampleRate}Hz ${analysis.bitDepth}-bit ${analysis.channels}ch
            - LUFS intégré: ${"%.1f".format(analysis.lufsIntegrated)} | Short-term max: ${"%.1f".format(analysis.lufsShortTermMax)} | LRA: ${"%.1f".format(analysis.loudnessRangeLu)} LU
            - Sample Peak: ${"%.2f".format(analysis.samplePeakDbfs)} dBFS | True Peak 4x: ${"%.2f".format(analysis.truePeakDbtp)} dBTP
            - RMS: ${"%.1f".format(analysis.rmsDbfs)} dBFS | Crest Factor: ${"%.1f".format(analysis.crestFactorDb)} dB
            - DC Offset: ${"%.4f".format(analysis.dcOffsetLinear)} | Clipping: ${analysis.clippingSamples} | Corrélation stéréo: ${"%.2f".format(analysis.stereoCorrelation)}
            - Spectre 10 bandes (31Hz→16kHz dB): ${analysis.spectrumBandsDb.joinToString(", ") { "%.1f".format(it) }}
            """.trimIndent()
        } else {
            "Aucune pré-analyse fournie : propose un profil équilibré et prudent."
        }

        val fullPrompt = """
            $metrics
            Objectif utilisateur: $goalPrompt
            Propose un réglage mastering V9 précis et musical en JSON selon le schéma.
        """.trimIndent()

        val rawJson = runWithFallback(primaryMasterJsonModel, fallbackMasterJsonModel) { model ->
            val sb = StringBuilder()
            model.generateContentStream(fullPrompt).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }
        val j = JSONObject(rawJson)
        val rationale = j.optString("rationale", "Profil IA généré selon vos mesures.")
        val suggested = baseParams.copy(
            presetName = "IA · ${goalPrompt.take(22)}",
            targetLufs = j.optDouble("targetLufs", baseParams.targetLufs.toDouble()).toFloat().coerceIn(-20f, -8f),
            ceilingDbtp = j.optDouble("ceilingDbtp", baseParams.ceilingDbtp.toDouble()).toFloat().coerceIn(-3f, -0.2f),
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
        return rationale to suggested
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
            sb.appendLine("Analyse: LUFS=${"%.1f".format(analysis.lufsIntegrated)}, Peak=${"%.2f".format(analysis.samplePeakDbfs)} dBFS, TP=${"%.2f".format(analysis.truePeakDbtp)} dBTP, RMS=${"%.1f".format(analysis.rmsDbfs)}, LRA=${"%.1f".format(analysis.loudnessRangeLu)} LU, Crest=${"%.1f".format(analysis.crestFactorDb)} dB, Clips=${analysis.clippingSamples}, DC=${"%.4f".format(analysis.dcOffsetLinear)}, Corr=${"%.2f".format(analysis.stereoCorrelation)}")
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
