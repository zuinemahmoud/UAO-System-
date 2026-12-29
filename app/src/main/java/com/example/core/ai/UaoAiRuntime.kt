package com.example.core.ai

import android.content.Context
import android.os.Build
import com.example.core.runtime.DynamicHardwareProfile
import com.example.core.runtime.EngineAvailabilityStatus
import com.example.core.runtime.HardwareAdaptationEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Supported inference backend slots inside UAO Universal AI Runtime (Phase 2.2 / 2.3).
 * Model file format and execution backend are strictly separated:
 * - ONNX is NOT listed as an OmniInfer-native backend.
 */
enum class UaoInferenceBackend(
    val id: String,
    val label: String,
    val supportedFormats: Set<String>,
    val isOmniInfer: Boolean,
    val minApi: Int,
    val requiresArm64: Boolean
) {
    OMNI_INFER_LLAMA_CPP(
        id = "omni_llama_cpp",
        label = "OmniInfer · llama.cpp",
        supportedFormats = setOf("gguf"),
        isOmniInfer = true,
        minApi = 26,
        requiresArm64 = true
    ),
    OMNI_INFER_LITERT_LM(
        id = "omni_litert_lm",
        label = "OmniInfer · LiteRT-LM",
        supportedFormats = setOf("litertlm"),
        isOmniInfer = true,
        minApi = 26,
        requiresArm64 = true
    ),
    OMNI_INFER_MNN(
        id = "omni_mnn",
        label = "OmniInfer · MNN",
        supportedFormats = setOf("mnn"),
        isOmniInfer = true,
        minApi = 26,
        requiresArm64 = true
    ),
    OMNI_INFER_EXECUTORCH_QNN(
        id = "omni_executorch_qnn",
        label = "OmniInfer · ExecuTorch QNN",
        supportedFormats = setOf("pte"),
        isOmniInfer = true,
        minApi = 26,
        requiresArm64 = true
    ),
    EXISTING_LLAMA_CPP(
        id = "existing_llama_cpp",
        label = "UAO llama.cpp local",
        supportedFormats = setOf("gguf"),
        isOmniInfer = false,
        minApi = 24,
        requiresArm64 = false
    ),
    EXISTING_LITERT(
        id = "existing_litert",
        label = "UAO LiteRT",
        supportedFormats = setOf("tflite", "litert"),
        isOmniInfer = false,
        minApi = 24,
        requiresArm64 = false
    ),
    CUSTOM_OPENAI_API(
        id = "custom_openai_api",
        label = "API OpenAI-compatible (personnalisée)",
        supportedFormats = setOf("remote"),
        isOmniInfer = false,
        minApi = 24,
        requiresArm64 = false
    ),
    OFFLINE_GUARD(
        id = "offline_guard",
        label = "UAO Smart Intelligence (Hors ligne)",
        supportedFormats = setOf("rules"),
        isOmniInfer = false,
        minApi = 24,
        requiresArm64 = false
    )
}

data class ModelCompatibilityDecision(
    val compatible: Boolean,
    val selectedBackend: UaoInferenceBackend,
    val fallbackBackend: UaoInferenceBackend,
    val status: EngineAvailabilityStatus,
    val reason: String,
    val availableRamMb: Long,
    val requiredRamMb: Long,
    val warning: String? = null
)

/**
 * Evaluates backend compatibility strictly using:
 * - Android API level (OmniInfer requires API 26+, API 24–25 safely fall back)
 * - CPU ABI (OmniInfer Android requires ARM64)
 * - File extension / format to backend mapping (no false GGUF/ONNX claims)
 * - LIVE available RAM (not total RAM alone) and NO artificial 900 MiB file cap
 */
object UaoModelCompatibility {

    fun formatFromFileName(fileNameOrExt: String): String =
        fileNameOrExt.trim().lowercase().substringAfterLast('.', fileNameOrExt.trim().lowercase())

    fun evaluate(
        fileNameOrFormat: String,
        estimatedPeakRamMb: Long,
        apiLevel: Int = Build.VERSION.SDK_INT,
        supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
        availableRamMb: Long,
        totalRamMb: Long,
        lowMemory: Boolean = false,
        omniInferAvailable: Boolean = false
    ): ModelCompatibilityDecision {
        val ext = formatFromFileName(fileNameOrFormat)
        val isArm64 = supportedAbis.any { it.contains("arm64", ignoreCase = true) }
        val reserveMb = maxOf(192L, totalRamMb / 16L)
        val usableRamMb = (availableRamMb - reserveMb).coerceAtLeast(0L)
        val ramOk = !lowMemory && estimatedPeakRamMb <= usableRamMb

        // Map format strictly to its real primary backend
        val target = when (ext) {
            "gguf" -> if (omniInferAvailable && apiLevel >= 26 && isArm64) {
                UaoInferenceBackend.OMNI_INFER_LLAMA_CPP
            } else {
                UaoInferenceBackend.EXISTING_LLAMA_CPP
            }
            "litertlm" -> UaoInferenceBackend.OMNI_INFER_LITERT_LM
            "mnn" -> UaoInferenceBackend.OMNI_INFER_MNN
            "pte" -> UaoInferenceBackend.OMNI_INFER_EXECUTORCH_QNN
            "tflite", "litert" -> UaoInferenceBackend.EXISTING_LITERT
            "onnx" -> return ModelCompatibilityDecision(
                compatible = false,
                selectedBackend = UaoInferenceBackend.OFFLINE_GUARD,
                fallbackBackend = UaoInferenceBackend.OFFLINE_GUARD,
                status = EngineAvailabilityStatus.MISSING_DEPENDENCY,
                reason = "ONNX n'est pas pris en charge nativement par OmniInfer. Un adaptateur ONNX Runtime séparé est requis.",
                availableRamMb = availableRamMb,
                requiredRamMb = estimatedPeakRamMb
            )
            else -> return ModelCompatibilityDecision(
                compatible = false,
                selectedBackend = UaoInferenceBackend.OFFLINE_GUARD,
                fallbackBackend = UaoInferenceBackend.OFFLINE_GUARD,
                status = EngineAvailabilityStatus.UNAVAILABLE,
                reason = "Format de modèle non reconnu (.$ext).",
                availableRamMb = availableRamMb,
                requiredRamMb = estimatedPeakRamMb
            )
        }

        val fallback = when (ext) {
            "gguf" -> UaoInferenceBackend.EXISTING_LLAMA_CPP
            "tflite", "litert" -> UaoInferenceBackend.EXISTING_LITERT
            else -> UaoInferenceBackend.OFFLINE_GUARD
        }

        if (target.isOmniInfer && apiLevel < target.minApi) {
            val canFallback = ext == "gguf"
            return ModelCompatibilityDecision(
                compatible = canFallback && ramOk,
                selectedBackend = if (canFallback) UaoInferenceBackend.EXISTING_LLAMA_CPP else UaoInferenceBackend.OFFLINE_GUARD,
                fallbackBackend = UaoInferenceBackend.OFFLINE_GUARD,
                status = EngineAvailabilityStatus.UNSUPPORTED_ABI,
                reason = "OmniInfer requiert Android API ${target.minApi}+ (appareil : API $apiLevel). Fallback sécurisé appliqué.",
                availableRamMb = availableRamMb,
                requiredRamMb = estimatedPeakRamMb
            )
        }

        if (target.isOmniInfer && target.requiresArm64 && !isArm64) {
            return ModelCompatibilityDecision(
                compatible = false,
                selectedBackend = fallback,
                fallbackBackend = UaoInferenceBackend.OFFLINE_GUARD,
                status = EngineAvailabilityStatus.UNSUPPORTED_ABI,
                reason = "OmniInfer requiert ARM64 (arm64-v8a). Architecture détectée : ${supportedAbis.joinToString()}.",
                availableRamMb = availableRamMb,
                requiredRamMb = estimatedPeakRamMb
            )
        }

        if (target.isOmniInfer && !omniInferAvailable) {
            return ModelCompatibilityDecision(
                compatible = false,
                selectedBackend = target,
                fallbackBackend = fallback,
                status = EngineAvailabilityStatus.MISSING_DEPENDENCY,
                reason = "Backend ${target.label} non présent sur cet appareil (aucun AAR Maven Central public ; module Gradle/NDK ou serveur localhost requis).",
                availableRamMb = availableRamMb,
                requiredRamMb = estimatedPeakRamMb
            )
        }

        if (!ramOk) {
            val msg = if (lowMemory) {
                "Pression mémoire critique signalée par Android."
            } else {
                "Pic estimé ${estimatedPeakRamMb} Mo > RAM libre utile (${usableRamMb} Mo après réserve de ${reserveMb} Mo sur ${availableRamMb} Mo libres)."
            }
            return ModelCompatibilityDecision(
                compatible = false,
                selectedBackend = target,
                fallbackBackend = UaoInferenceBackend.OFFLINE_GUARD,
                status = EngineAvailabilityStatus.UNAVAILABLE,
                reason = msg,
                availableRamMb = availableRamMb,
                requiredRamMb = estimatedPeakRamMb,
                warning = "Chargement automatique bloqué pour éviter un crash OOM."
            )
        }

        return ModelCompatibilityDecision(
            compatible = true,
            selectedBackend = target,
            fallbackBackend = fallback,
            status = EngineAvailabilityStatus.AVAILABLE,
            reason = "Compatible avec ${target.label} (RAM libre utile : ${usableRamMb} Mo).",
            availableRamMb = availableRamMb,
            requiredRamMb = estimatedPeakRamMb
        )
    }

    fun evaluateForProfile(
        spec: LocalModelSpec,
        profile: DynamicHardwareProfile,
        apiLevel: Int = Build.VERSION.SDK_INT,
        omniInferAvailable: Boolean = false
    ): ModelCompatibilityDecision = evaluate(
        fileNameOrFormat = spec.fileName.ifBlank { spec.quantization },
        estimatedPeakRamMb = spec.ramInferenceEstimateMb.toLong().coerceAtLeast(spec.ramLoadEstimateMb.toLong()),
        apiLevel = apiLevel,
        supportedAbis = listOf(profile.primaryAbi),
        availableRamMb = profile.availableRamMb,
        totalRamMb = profile.totalRamMb,
        lowMemory = profile.lowMemory,
        omniInferAvailable = omniInferAvailable
    )
}

/**
 * Clean interfaces decoupling UI from AI runtime implementations (Phase 1.3).
 */
interface UaoModelRepository {
    fun listCatalog(): List<LocalModelSpec>
    fun listCustomModels(context: Context): List<LocalModelSpec>
    fun findById(context: Context, modelId: String): LocalModelSpec?
}

interface UaoModelManager {
    fun assessCompatibility(context: Context, spec: LocalModelSpec): ModelCompatibilityDecision
    fun activeModelId(): String?
    fun loadedState(modelId: String): ModelRuntimeEntry
    fun unloadActive()
}

interface UaoInferenceService {
    suspend fun generate(
        context: Context,
        prompt: String,
        systemPrompt: String? = null,
        maxTokens: Int = 256,
        onChunk: (String) -> Unit = {}
    ): Result<Pair<String, UaoInferenceBackend>>
}

/**
 * Honest adapter for omnimind-ai/OmniInfer (Apache-2.0).
 * - Does NOT invent any non-existent native OmniInfer Java/Kotlin SDK class or Maven coordinate.
 * - Supports a strictly loopback-only (127.0.0.1 / localhost) OpenAI-compatible OmniInfer local server
 *   if the user runs OmniInfer on-device, rejecting non-loopback endpoints for security.
 */
object OmniInferAdapter {

    const val OFFICIAL_REPO_URL = "https://github.com/omnimind-ai/OmniInfer"
    const val LICENSE = "Apache-2.0"
    const val DEFAULT_LOCAL_ENDPOINT = "http://127.0.0.1:8080"

    private val client = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(20_000, TimeUnit.MILLISECONDS)
        .build()

    fun isLocalClassPresent(): Boolean = runCatching {
        Class.forName("ai.omnimind.omniinfer.OmniInfer")
    }.isSuccess

    fun isLoopbackUrl(baseUrl: String): Boolean {
        val lower = baseUrl.trim().lowercase()
        return lower.startsWith("http://127.0.0.1:") ||
            lower.startsWith("http://localhost:") ||
            lower == "http://127.0.0.1" ||
            lower == "http://localhost"
    }

    suspend fun probeLocalServer(baseUrl: String = DEFAULT_LOCAL_ENDPOINT): Boolean = withContext(Dispatchers.IO) {
        if (!isLoopbackUrl(baseUrl)) return@withContext false
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/models")
                .get()
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun chatCompletion(
        baseUrl: String = DEFAULT_LOCAL_ENDPOINT,
        modelId: String = "default",
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 256
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isLoopbackUrl(baseUrl)) {
            return@withContext Result.failure(SecurityException("Seul un endpoint localhost (127.0.0.1) est autorisé pour le serveur local OmniInfer."))
        }
        runCatching {
            val payload = JSONObject().apply {
                put("model", modelId)
                put("max_tokens", maxTokens.coerceIn(16, 2048))
                put("temperature", 0.35)
                put("stream", false)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                })
            }
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/chat/completions")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("OmniInfer HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val choices = json.optJSONArray("choices") ?: error("Réponse OmniInfer invalide (choices absent)")
                val content = choices.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                if (content.isBlank()) error("Réponse OmniInfer vide")
                content
            }
        }
    }
}

/**
 * Default repository/manager/runtime facade unifying OmniInfer, existing llama.cpp, LiteRT,
 * custom OpenAI-compatible APIs, and offline UAO Smart Intelligence without duplicating engines.
 */
object UaoAiRuntime : UaoModelRepository, UaoModelManager, UaoInferenceService {

    override fun listCatalog(): List<LocalModelSpec> = ModelCatalog.v12Catalog

    override fun listCustomModels(context: Context): List<LocalModelSpec> = ModelCatalog.loadCustomModels(context)

    override fun findById(context: Context, modelId: String): LocalModelSpec? =
        (listCatalog() + listCustomModels(context)).firstOrNull { it.id == modelId }

    override fun assessCompatibility(context: Context, spec: LocalModelSpec): ModelCompatibilityDecision {
        val hw = HardwareAdaptationEngine.assessDevice(context)
        return UaoModelCompatibility.evaluateForProfile(
            spec = spec,
            profile = hw,
            apiLevel = Build.VERSION.SDK_INT,
            omniInferAvailable = OmniInferAdapter.isLocalClassPresent()
        )
    }

    override fun activeModelId(): String? = LocalLlmRuntimeEngine.getLoadedModelId()

    override fun loadedState(modelId: String): ModelRuntimeEntry = ModelOrchestrator.getState(modelId)

    override fun unloadActive() {
        LocalLlmRuntimeEngine.cancelActiveGeneration()
        val id = LocalLlmRuntimeEngine.getLoadedModelId()
        LocalLlmRuntimeEngine.unloadModel()
        if (id != null) ModelOrchestrator.unloadCurrent(id) else ModelOrchestrator.unloadCurrent()
    }

    fun inspectLocalModelFile(file: File): GgufMetadataInfo = LocalLlmRuntimeEngine.parseGgufHeader(file)

    override suspend fun generate(
        context: Context,
        prompt: String,
        systemPrompt: String?,
        maxTokens: Int,
        onChunk: (String) -> Unit
    ): Result<Pair<String, UaoInferenceBackend>> = runCatching {
        val sys = systemPrompt ?: "Tu es UAO System V13. Utilise uniquement le contexte audio fourni."
        // 1. Optional localhost OmniInfer server if active and API 26+ ARM64
        val isArm64 = Build.SUPPORTED_ABIS.any { it.contains("arm64", ignoreCase = true) }
        if (Build.VERSION.SDK_INT >= 26 && isArm64 && OmniInferAdapter.probeLocalServer()) {
            val omni = OmniInferAdapter.chatCompletion(
                systemPrompt = sys,
                userPrompt = prompt,
                maxTokens = maxTokens
            )
            if (omni.isSuccess) {
                val text = omni.getOrThrow()
                onChunk(text)
                return@runCatching text to UaoInferenceBackend.OMNI_INFER_LLAMA_CPP
            }
        }
        // 2. Existing llama.cpp runtime if a model is loaded
        if (LocalLlmRuntimeEngine.isModelLoaded()) {
            val acc = StringBuilder()
            val text = LocalLlmRuntimeEngine.generateText(
                prompt = prompt,
                maxTokens = maxTokens,
                systemPromptOverride = sys
            ) { tok ->
                acc.append(tok)
                onChunk(acc.toString())
            }
            if (text.isNotBlank()) return@runCatching text to UaoInferenceBackend.EXISTING_LLAMA_CPP
        }
        // 3. Existing routed UaoAiService (Custom OpenAI-compatible API / offline guard)
        val (routedText, providerTag) = UaoAiService.streamAdviceRouted(
            context = context,
            prompt = prompt,
            onChunk = onChunk
        )
        val backend = if (providerTag.startsWith("gguf:")) {
            UaoInferenceBackend.EXISTING_LLAMA_CPP
        } else if (providerTag.contains("offline", ignoreCase = true) || providerTag.contains("uao", ignoreCase = true)) {
            UaoInferenceBackend.OFFLINE_GUARD
        } else {
            UaoInferenceBackend.CUSTOM_OPENAI_API
        }
        routedText to backend
    }
}
