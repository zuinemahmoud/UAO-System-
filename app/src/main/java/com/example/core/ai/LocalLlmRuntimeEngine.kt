package com.example.core.ai

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.example.core.security.PathSecurity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.max

data class GgufMetadataInfo(
    val isValidGguf: Boolean,
    val version: Int = 0,
    val architecture: String = "unknown",
    val modelName: String = "",
    val tensorCount: Long = 0L,
    val kvCount: Long = 0L,
    val contextLength: Int = 2048,
    val embeddingLength: Int = 0,
    val quantization: String = "Unknown",
    val rawKeys: List<String> = emptyList(),
    val error: String? = null
)

data class ModelSelfTestResult(
    val ok: Boolean,
    val modelId: String,
    val modelName: String,
    val latencyMs: Long,
    val tokensGenerated: Int,
    val tokensPerSec: Float,
    val peakRamMb: Long,
    val responseText: String,
    val error: String? = null
)

data class ActiveLoadedModel(
    val spec: LocalModelSpec,
    val modelFile: File,
    val metadata: GgufMetadataInfo,
    val loadedAt: Long = System.currentTimeMillis(),
    val ramAllocatedMb: Long,
    val contextLimit: Int
)

data class LlmInferenceConfig(
    val contextLength: Int = 2048,
    val threads: Int = 4,
    val temperature: Float = 0.35f,
    val topP: Float = 0.90f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.12f,
    val maxOutputTokens: Int = 256,
    val batchSize: Int = 256,
    val useMmap: Boolean = true,
    val autoUnloadOnLowRam: Boolean = true,
    val systemPrompt: String = "You are UAO Audio Studio. Use only the supplied technical context."
)

enum class LlmRuntimeStatus(val label: String) {
    STOPPED("Arrêté"),
    LOADING("Chargement…"),
    RUNNING("Actif"),
    ERROR("Erreur")
}

/**
 * GGUF metadata parser, extensive LLM Center configuration, and safe model-file utilities backed by llama.cpp inference.
 */
object LocalLlmRuntimeEngine {

    private const val PREFS_LLM_CONFIG = "uao_llm_center_config"
    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF" in little-endian ASCII ('G', 'G', 'U', 'F')
    private const val GGUF_MAGIC_BE = 0x47554646 // Big-endian fallback
    private val runtimeMutex = Mutex()
    private var llamaEngine: InferenceEngine? = null
    private val _activeModel = MutableStateFlow<ActiveLoadedModel?>(null)
    val activeModel: StateFlow<ActiveLoadedModel?> = _activeModel.asStateFlow()

    private val _runtimeStatus = MutableStateFlow(LlmRuntimeStatus.STOPPED)
    val runtimeStatus: StateFlow<LlmRuntimeStatus> = _runtimeStatus.asStateFlow()

    private val _lastRuntimeError = MutableStateFlow<String?>(null)
    val lastRuntimeError: StateFlow<String?> = _lastRuntimeError.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    @Volatile
    private var activeGenerationJob: Job? = null

    @Volatile
    private var activeInferenceConfig: LlmInferenceConfig = LlmInferenceConfig()

    @Volatile
    private var lastAppliedSystemPrompt: String? = null

    private val generationMutex = Mutex()

    fun probeNativeRuntime(context: Context): com.arm.aichat.NativeLlmProbe =
        AiChat.probeNativeLibrary(context)

    fun isModelLoaded(): Boolean = _activeModel.value != null

    fun getLoadedModelId(): String? = _activeModel.value?.spec?.id

    fun cancelActiveGeneration() {
        runCatching { llamaEngine?.abortGeneration() }
        activeGenerationJob?.cancel(CancellationException("Génération annulée par l'utilisateur"))
        activeGenerationJob = null
        _isGenerating.value = false
    }

    fun getInferenceConfig(context: Context): LlmInferenceConfig {
        val prefs = context.getSharedPreferences(PREFS_LLM_CONFIG, Context.MODE_PRIVATE)
        val defaults = LlmInferenceConfig()
        return LlmInferenceConfig(
            contextLength = prefs.getInt("contextLength", defaults.contextLength).coerceIn(512, 8192),
            threads = prefs.getInt("threads", defaults.threads).coerceIn(1, 16),
            temperature = prefs.getFloat("temperature", defaults.temperature).coerceIn(0f, 2.0f),
            topP = prefs.getFloat("topP", defaults.topP).coerceIn(0.05f, 1.0f),
            topK = prefs.getInt("topK", defaults.topK).coerceIn(1, 200),
            repeatPenalty = prefs.getFloat("repeatPenalty", defaults.repeatPenalty).coerceIn(1.0f, 2.0f),
            maxOutputTokens = prefs.getInt("maxOutputTokens", defaults.maxOutputTokens).coerceIn(32, 2048),
            batchSize = prefs.getInt("batchSize", defaults.batchSize).coerceIn(32, 1024),
            useMmap = prefs.getBoolean("useMmap", defaults.useMmap),
            autoUnloadOnLowRam = prefs.getBoolean("autoUnloadOnLowRam", defaults.autoUnloadOnLowRam),
            systemPrompt = prefs.getString("systemPrompt", defaults.systemPrompt)?.ifBlank { defaults.systemPrompt }
                ?: defaults.systemPrompt
        )
    }

    fun saveInferenceConfig(context: Context, config: LlmInferenceConfig): LlmInferenceConfig {
        val clamped = config.copy(
            contextLength = config.contextLength.coerceIn(512, 8192),
            threads = config.threads.coerceIn(1, 16),
            temperature = config.temperature.coerceIn(0f, 2.0f),
            topP = config.topP.coerceIn(0.05f, 1.0f),
            topK = config.topK.coerceIn(1, 200),
            repeatPenalty = config.repeatPenalty.coerceIn(1.0f, 2.0f),
            maxOutputTokens = config.maxOutputTokens.coerceIn(32, 2048),
            batchSize = config.batchSize.coerceIn(32, 1024),
            systemPrompt = config.systemPrompt.trim().ifBlank { LlmInferenceConfig().systemPrompt }
        )
        context.getSharedPreferences(PREFS_LLM_CONFIG, Context.MODE_PRIVATE).edit().apply {
            putInt("contextLength", clamped.contextLength)
            putInt("threads", clamped.threads)
            putFloat("temperature", clamped.temperature)
            putFloat("topP", clamped.topP)
            putInt("topK", clamped.topK)
            putFloat("repeatPenalty", clamped.repeatPenalty)
            putInt("maxOutputTokens", clamped.maxOutputTokens)
            putInt("batchSize", clamped.batchSize)
            putBoolean("useMmap", clamped.useMmap)
            putBoolean("autoUnloadOnLowRam", clamped.autoUnloadOnLowRam)
            putString("systemPrompt", clamped.systemPrompt)
        }.apply()
        activeInferenceConfig = clamped
        return clamped
    }

    fun resetInferenceConfig(context: Context): LlmInferenceConfig =
        saveInferenceConfig(context, LlmInferenceConfig())

    // -------------------------------------------------------------------------
    // 1. GGUF Binary File Header Parser
    // -------------------------------------------------------------------------

    fun parseGgufHeader(file: File): GgufMetadataInfo {
        if (!file.exists() || file.length() < 24L) {
            return GgufMetadataInfo(isValidGguf = false, error = "File too small or does not exist")
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val headerBuf = ByteArray(24)
                raf.readFully(headerBuf)
                val bb = ByteBuffer.wrap(headerBuf).order(ByteOrder.LITTLE_ENDIAN)

                val magic = bb.int
                if (magic != GGUF_MAGIC_LE && magic != GGUF_MAGIC_BE) {
                    val isTfLite = isTfLiteFile(file)
                    return GgufMetadataInfo(
                        isValidGguf = false,
                        error = if (isTfLite) {
                            "File is a LiteRT/TFLite model (not GGUF)"
                        } else {
                            "Invalid magic 0x${Integer.toHexString(magic)} (expected GGUF 0x46554747)"
                        }
                    )
                }
                val version = bb.int
                val tensorCount = bb.long
                val kvCount = bb.long

                var arch = "generic"
                var modelName = file.nameWithoutExtension
                var contextLen = 2048
                var embLen = 0
                val keyList = mutableListOf<String>()

                val maxKeysToRead = minOf(kvCount.coerceAtLeast(0L), 512L).toInt()
                for (k in 0 until maxKeysToRead) {
                    if (raf.filePointer >= raf.length() - 8L) break
                    val key = readGgufString(raf, maxLen = 4096) ?: break
                    keyList.add(key)

                    val type = readIntLittleEndianOrNull(raf) ?: break
                    when {
                        key == "general.architecture" -> {
                            if (type == 8) arch = readGgufString(raf, maxLen = 512) ?: arch
                            else if (!skipGgufValue(raf, type)) break
                        }
                        key == "general.name" -> {
                            if (type == 8) modelName = readGgufString(raf, maxLen = 2048) ?: modelName
                            else if (!skipGgufValue(raf, type)) break
                        }
                        key == "general.context_length" ||
                            key == "$arch.context_length" ||
                            key.endsWith(".context_length") -> {
                            contextLen = readGgufUintAsInt(raf, type) ?: contextLen
                        }
                        key == "$arch.embedding_length" ||
                            key.endsWith(".embedding_length") -> {
                            embLen = readGgufUintAsInt(raf, type) ?: embLen
                        }
                        else -> {
                            if (!skipGgufValue(raf, type)) break
                        }
                    }
                }

                val quant = detectQuantization(file.name)

                GgufMetadataInfo(
                    isValidGguf = true,
                    version = version,
                    architecture = arch,
                    modelName = modelName,
                    tensorCount = tensorCount,
                    kvCount = kvCount,
                    contextLength = contextLen.coerceIn(512, 131072),
                    embeddingLength = embLen,
                    quantization = quant,
                    rawKeys = keyList
                )
            }
        } catch (e: Exception) {
            GgufMetadataInfo(isValidGguf = false, error = "GGUF parse error: ${e.message}")
        }
    }

    private fun isTfLiteFile(file: File): Boolean {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 8L) return false
                raf.seek(4L)
                val tag = ByteArray(4)
                raf.readFully(tag)
                tag.toString(Charsets.US_ASCII) == "TFL3"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun detectQuantization(fileName: String): String {
        val upper = fileName.uppercase()
        return when {
            "IQ4_XS" in upper -> "IQ4_XS (4-bit I-Quant)"
            "IQ4_NL" in upper -> "IQ4_NL (4-bit I-Quant)"
            "IQ3_M" in upper || "IQ3_XS" in upper || "IQ3_XXS" in upper -> "IQ3 (3-bit I-Quant)"
            "IQ2_" in upper -> "IQ2 (2-bit I-Quant)"
            "Q4_K_M" in upper -> "Q4_K_M (4-bit Medium)"
            "Q4_K_S" in upper -> "Q4_K_S (4-bit Small)"
            "Q4_K" in upper -> "Q4_K (4-bit K-Quant)"
            "Q4_0" in upper -> "Q4_0 (4-bit Standard)"
            "Q4_1" in upper -> "Q4_1 (4-bit)"
            "Q2_K" in upper -> "Q2_K (2-bit Ultra-compact)"
            "Q3_K_L" in upper -> "Q3_K_L (3-bit Large)"
            "Q3_K_M" in upper -> "Q3_K_M (3-bit Medium)"
            "Q3_K_S" in upper -> "Q3_K_S (3-bit Small)"
            "Q5_K_M" in upper -> "Q5_K_M (5-bit High)"
            "Q5_K_S" in upper -> "Q5_K_S (5-bit)"
            "Q5_0" in upper -> "Q5_0 (5-bit)"
            "Q6_K" in upper -> "Q6_K (6-bit High)"
            "Q8_0" in upper -> "Q8_0 (8-bit High Precision)"
            "BF16" in upper -> "BF16 (Brain Float 16)"
            "F16" in upper || "FP16" in upper -> "FP16 (Half Float)"
            "F32" in upper || "FP32" in upper -> "FP32 (Full Precision)"
            else -> "GGUF Quantized"
        }
    }

    private fun readGgufString(raf: RandomAccessFile, maxLen: Int = 8192): String? {
        val len = readLongLittleEndianOrNull(raf) ?: return null
        if (len < 0L || raf.filePointer + len > raf.length()) return null
        if (len > maxLen.toLong()) {
            skipBytesExact(raf, len)
            return null
        }
        val b = ByteArray(len.toInt())
        raf.readFully(b)
        return b.toString(Charsets.UTF_8)
    }

    private fun readIntLittleEndianOrNull(raf: RandomAccessFile): Int? {
        val b0 = raf.read()
        val b1 = raf.read()
        val b2 = raf.read()
        val b3 = raf.read()
        if ((b0 or b1 or b2 or b3) < 0) return null
        return (b0) or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun readLongLittleEndianOrNull(raf: RandomAccessFile): Long? {
        val low = readIntLittleEndianOrNull(raf) ?: return null
        val high = readIntLittleEndianOrNull(raf) ?: return null
        return ((high.toLong() and 0xFFFFFFFFL) shl 32) or (low.toLong() and 0xFFFFFFFFL)
    }

    private fun RandomAccessFile.readIntLittleEndian(): Int =
        readIntLittleEndianOrNull(this) ?: 0

    private fun RandomAccessFile.readLongLittleEndian(): Long =
        readLongLittleEndianOrNull(this) ?: 0L

    private fun readGgufUintAsInt(raf: RandomAccessFile, type: Int): Int? {
        return when (type) {
            0, 1 -> raf.read().coerceAtLeast(0)
            2, 3 -> {
                val b0 = raf.read()
                val b1 = raf.read()
                if (b0 < 0 || b1 < 0) null else (b0 or (b1 shl 8))
            }
            4, 5 -> raf.readIntLittleEndian()
            6 -> java.lang.Float.intBitsToFloat(raf.readIntLittleEndian()).toInt()
            10, 11 -> raf.readLongLittleEndian().toInt()
            else -> {
                skipGgufValue(raf, type)
                null
            }
        }
    }

    private fun ggufFixedElementSize(type: Int): Long = when (type) {
        0, 1, 7 -> 1L
        2, 3 -> 2L
        4, 5, 6 -> 4L
        10, 11, 12 -> 8L
        else -> -1L
    }

    private fun skipBytesExact(raf: RandomAccessFile, bytesToSkip: Long): Boolean {
        if (bytesToSkip < 0L) return false
        if (bytesToSkip == 0L) return true
        val target = raf.filePointer + bytesToSkip
        if (target < 0L || target > raf.length()) return false
        raf.seek(target)
        return true
    }

    private fun skipGgufValue(raf: RandomAccessFile, type: Int, depth: Int = 0): Boolean {
        if (depth > 8 || raf.filePointer >= raf.length()) return false
        val fixed = ggufFixedElementSize(type)
        if (fixed > 0L) {
            return skipBytesExact(raf, fixed)
        }
        return when (type) {
            8 -> {
                val len = raf.readLongLittleEndian()
                len in 0L..8_388_608L && skipBytesExact(raf, len)
            }
            9 -> {
                val itemType = raf.readIntLittleEndian()
                val count = raf.readLongLittleEndian()
                if (count < 0L) return false
                if (count == 0L) return true
                val elemSize = ggufFixedElementSize(itemType)
                if (elemSize > 0L) {
                    val totalBytes = if (count <= Long.MAX_VALUE / elemSize) count * elemSize else return false
                    return skipBytesExact(raf, totalBytes)
                }
                if (count > 500_000L) return false
                for (i in 0 until count.toInt()) {
                    if (!skipGgufValue(raf, itemType, depth + 1)) return false
                }
                true
            }
            else -> false
        }
    }

    // -------------------------------------------------------------------------
    // 2. Runtime lifecycle
    // -------------------------------------------------------------------------

    suspend fun loadModel(
        context: Context,
        spec: LocalModelSpec,
        modelFile: File,
        contextLimit: Int = -1,
        allowRamOverride: Boolean = true
    ): Result<ActiveLoadedModel> = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            _runtimeStatus.value = LlmRuntimeStatus.LOADING
            _lastRuntimeError.value = null
            runCatching {
                val metadata = parseGgufHeader(modelFile)
                require(metadata.isValidGguf) { metadata.error ?: "Invalid GGUF model file" }

                unloadModelInternal()

                val profile = com.example.core.runtime.HardwareAdaptationEngine.detect(context)
                val adaptiveCfg = com.example.core.runtime.HardwareAdaptationEngine.resolveDspConfig(profile)
                val mem = ModelOrchestrator.readDeviceMemory(context)
                val memoryCheck = ModelOrchestrator.canLoadModel(
                    spec = spec,
                    availableRamMb = mem.availableRamMb,
                    lowMemory = mem.lowMemory,
                    totalRamMb = profile.totalRamMb,
                    allowUserOverride = allowRamOverride
                )
                require(memoryCheck.first) { memoryCheck.second ?: "Insufficient memory for model" }

                val prevEngine = llamaEngine
                if (prevEngine != null && prevEngine.state.value is InferenceEngine.State.Error) {
                    AiChat.resetIfFailedInit()
                    llamaEngine = null
                }
                val engine = llamaEngine ?: AiChat.getInferenceEngine(context).also { llamaEngine = it }
                withTimeout(15_000) {
                    engine.state.first { it is InferenceEngine.State.Initialized || it is InferenceEngine.State.Error }
                }
                val initState = engine.state.value
                if (initState is InferenceEngine.State.Error) {
                    AiChat.resetIfFailedInit()
                    llamaEngine = null
                    throw initState.exception
                }
                if (engine.state.value is InferenceEngine.State.ModelReady) {
                    runCatching { engine.cleanUp() }
                }

                val cfg = getInferenceConfig(context)
                activeInferenceConfig = cfg
                engine.configure(
                    threads = cfg.threads,
                    batchSize = cfg.batchSize,
                    useMmap = cfg.useMmap,
                    temperature = cfg.temperature,
                    topP = cfg.topP,
                    topK = cfg.topK,
                    repeatPenalty = cfg.repeatPenalty
                )

                val requestedCtx = if (contextLimit > 0) {
                    contextLimit
                } else {
                    maxOf(adaptiveCfg.defaultLlmContextTokens, cfg.contextLength)
                }
                val memoryCappedCtx = if (contextLimit <= 0 && mem.availableRamMb in 1L..1500L && spec.ramInferenceEstimateMb > mem.availableRamMb) {
                    minOf(requestedCtx, 1024)
                } else {
                    requestedCtx
                }
                val effectiveContextLimit = minOf(
                    memoryCappedCtx.coerceIn(InferenceEngine.MIN_CONTEXT_SIZE, InferenceEngine.MAX_CONTEXT_SIZE),
                    metadata.contextLength.coerceAtLeast(InferenceEngine.MIN_CONTEXT_SIZE)
                )
                var usedMmap = cfg.useMmap
                try {
                    engine.loadModel(modelFile.absolutePath, effectiveContextLimit)
                } catch (firstErr: Exception) {
                    if (!cfg.useMmap) throw firstErr
                    // Retry without mmap (some Android storage layers reject mmap on large GGUF files)
                    usedMmap = false
                    engine.configure(
                        threads = cfg.threads,
                        batchSize = cfg.batchSize.coerceAtMost(128),
                        useMmap = false,
                        temperature = cfg.temperature,
                        topP = cfg.topP,
                        topK = cfg.topK,
                        repeatPenalty = cfg.repeatPenalty
                    )
                    engine.loadModel(modelFile.absolutePath, effectiveContextLimit)
                }

                val sizeMb = (modelFile.length() / (1024L * 1024L)).coerceAtLeast(1L)
                val ramMb = if (usedMmap) {
                    maxOf(sizeMb + 96L, 180L)
                } else {
                    maxOf(spec.ramLoadEstimateMb.toLong(), sizeMb + 140L)
                }
                val active = ActiveLoadedModel(
                    spec = spec,
                    modelFile = modelFile,
                    metadata = metadata,
                    ramAllocatedMb = ramMb,
                    contextLimit = effectiveContextLimit
                )
                lastAppliedSystemPrompt = null
                _activeModel.value = active
                _runtimeStatus.value = LlmRuntimeStatus.RUNNING
                active
            }.onFailure { err ->
                val rawMsg = err.message ?: "Échec de chargement du modèle"
                val friendlyMsg = when {
                    err is UnsatisfiedLinkError ||
                        rawMsg.contains("Failed to link llama.cpp", ignoreCase = true) ||
                        rawMsg.contains("libai-chat.so", ignoreCase = true) -> {
                        val probe = runCatching { AiChat.probeNativeLibrary(context) }.getOrNull()
                        val detail = probe?.diagnosticMessage ?: rawMsg
                        "$detail (détail : $rawMsg)"
                    }
                    else -> rawMsg
                }
                lastAppliedSystemPrompt = null
                _lastRuntimeError.value = friendlyMsg
                _runtimeStatus.value = LlmRuntimeStatus.ERROR
                com.example.core.runtime.UaoErrorLogStore.log(context, "LOCAL_LLM", "loadModel failed (${spec.name}): $friendlyMsg", err)
            }
        }
    }

    fun unloadModel() {
        cancelActiveGeneration()
        synchronized(this) {
            val engine = llamaEngine
            if (engine != null) {
                runCatching {
                    val st = engine.state.value
                    if (st !is InferenceEngine.State.Uninitialized &&
                        st !is InferenceEngine.State.Initializing &&
                        st !is InferenceEngine.State.Initialized
                    ) {
                        engine.cleanUp()
                    }
                }
            }
            lastAppliedSystemPrompt = null
            _activeModel.value = null
            _lastRuntimeError.value = null
            _runtimeStatus.value = LlmRuntimeStatus.STOPPED
        }
    }

    suspend fun deleteModelFile(file: File, specId: String): Boolean = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            if (_activeModel.value?.spec?.id == specId) {
                unloadModelInternal()
            }
            if (file.exists() && file.isFile) file.delete() else false
        }
    }

    private fun unloadModelInternal() {
        cancelActiveGeneration()
        synchronized(this) {
            val engine = llamaEngine
            if (engine != null) {
                runCatching {
                    val st = engine.state.value
                    if (st !is InferenceEngine.State.Uninitialized &&
                        st !is InferenceEngine.State.Initializing &&
                        st !is InferenceEngine.State.Initialized
                    ) {
                        engine.cleanUp()
                    }
                }
            }
            lastAppliedSystemPrompt = null
            _activeModel.value = null
            _runtimeStatus.value = LlmRuntimeStatus.STOPPED
        }
    }

    // -------------------------------------------------------------------------
    // 3. In-App Execution & Self-Test
    // -------------------------------------------------------------------------

    suspend fun runSelfTest(
        context: Context,
        spec: LocalModelSpec,
        modelFile: File
    ): ModelSelfTestResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val memoryBefore = ModelOrchestrator.readDeviceMemory(context)
        try {
            val loadResult = loadModel(context, spec, modelFile, contextLimit = 512, allowRamOverride = true)
            val active = loadResult.getOrThrow()
            val engine = llamaEngine ?: throw IllegalStateException("llama.cpp engine unavailable")
            engine.setSystemPrompt(
                "You are UAO Audio Studio. Answer technical questions concisely."
            )
            val response = StringBuilder()
            engine.sendUserPrompt(
                "Ping UAO Audio Studio. Summarize 44.1 kHz sample rate.",
                predictLength = 24
            ).collect { token ->
                if (token.isNotEmpty()) {
                    response.append(token)
                }
            }
            val tokenCount = engine.generatedTokenCount()
            val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
            val memoryAfter = ModelOrchestrator.readDeviceMemory(context)
            val peakRam = max(
                active.ramAllocatedMb,
                (memoryBefore.availableRamMb - memoryAfter.availableRamMb).coerceAtLeast(0L)
            )
            val tokensPerSec = if (elapsedMs > 0L) {
                tokenCount.toFloat() * 1000f / elapsedMs.toFloat()
            } else {
                0f
            }
            ModelSelfTestResult(
                ok = tokenCount > 0 && response.isNotEmpty(),
                modelId = spec.id,
                modelName = spec.name,
                latencyMs = elapsedMs,
                tokensGenerated = tokenCount,
                tokensPerSec = tokensPerSec,
                peakRamMb = peakRam,
                responseText = response.toString(),
                error = if (tokenCount > 0) null else "No tokens generated by llama.cpp"
            )
        } catch (e: Exception) {
            ModelSelfTestResult(
                ok = false,
                modelId = spec.id,
                modelName = spec.name,
                latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
                tokensGenerated = 0,
                tokensPerSec = 0f,
                peakRamMb = 0L,
                responseText = "",
                error = e.message ?: "llama.cpp self-test failed"
            )
        } finally {
            unloadModel()
        }
    }

    suspend fun generateText(
        prompt: String,
        maxTokens: Int = activeInferenceConfig.maxOutputTokens,
        systemPromptOverride: String? = null,
        onToken: (String) -> Unit = {}
    ): String = generationMutex.withLock {
        withContext(Dispatchers.IO) {
            val engine = llamaEngine ?: throw IllegalStateException("No local llama.cpp model loaded")
            if (_activeModel.value == null) throw IllegalStateException("No local llama.cpp model loaded")
            if (engine.state.value !is InferenceEngine.State.ModelReady) {
                throw IllegalStateException("Loaded model is not ready")
            }
            val sys = systemPromptOverride?.takeIf { it.isNotBlank() }
                ?: activeInferenceConfig.systemPrompt.ifBlank {
                    "You are UAO Audio Studio. Use only the supplied technical context."
                }
            activeGenerationJob = coroutineContext[Job]
            _isGenerating.value = true
            _runtimeStatus.value = LlmRuntimeStatus.RUNNING
            _lastRuntimeError.value = null
            try {
                if (lastAppliedSystemPrompt != sys) {
                    engine.setSystemPrompt(sys)
                    lastAppliedSystemPrompt = sys
                }
                val response = StringBuilder()
                engine.sendUserPrompt(prompt, predictLength = maxTokens.coerceIn(16, 2048)).collect { token ->
                    if (token.isNotEmpty()) {
                        response.append(token)
                        onToken(token)
                    }
                }
                response.toString()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastAppliedSystemPrompt = null
                _lastRuntimeError.value = e.message ?: "Erreur inférence LLM locale"
                _runtimeStatus.value = LlmRuntimeStatus.ERROR
                throw e
            } finally {
                activeGenerationJob = null
                _isGenerating.value = false
                if (_activeModel.value != null && _runtimeStatus.value != LlmRuntimeStatus.ERROR) {
                    _runtimeStatus.value = LlmRuntimeStatus.RUNNING
                } else if (_activeModel.value == null) {
                    _runtimeStatus.value = LlmRuntimeStatus.STOPPED
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. Safe Model Import from Android SAF (GGUF / LiteRT / TFLite / ONNX / BIN)
    // -------------------------------------------------------------------------

    suspend fun importModelFromStream(
        context: Context,
        inputStream: InputStream,
        originalFileName: String,
        targetDir: File,
        category: ModelCategory? = null
    ): Result<LocalModelSpec> = withContext(Dispatchers.IO) {
        runCatching {
            targetDir.mkdirs()
            val sanitized = PathSecurity.sanitizeFileName(originalFileName, "imported_model.gguf")
            val rawExt = sanitized.substringAfterLast('.', "").lowercase()
            val blockedNonModelExts = setOf(
                "zip", "rar", "7z", "tar", "gz", "bz2", "xz",
                "pdf", "doc", "docx", "txt", "md", "json", "xml", "csv", "html",
                "jpg", "jpeg", "png", "gif", "webp", "svg",
                "mp3", "wav", "flac", "ogg", "m4a", "aac", "mp4", "mkv", "mov",
                "apk", "aab", "dex", "so"
            )

            // Copy safely into private storage while streaming SHA-256 hash in a single pass
            val tempFile = File.createTempFile("uao_import_", ".part", targetDir)
            try {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                tempFile.outputStream().use { out ->
                    val buf = ByteArray(128 * 1024)
                    var read: Int
                    while (inputStream.read(buf).also { read = it } != -1) {
                        if (read > 0) {
                            digest.update(buf, 0, read)
                            out.write(buf, 0, read)
                        }
                    }
                    out.flush()
                }

                val sizeBytes = tempFile.length()
                require(sizeBytes > 32L) { "Le fichier modèle importé est vide ou corrompu." }

                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val ggufMeta = parseGgufHeader(tempFile)
                val isTfLiteHeader = isTfLiteFile(tempFile)

                val knownModelExts = setOf("gguf", "tflite", "litertlm", "task", "onnx", "bin", "model", "weights")
                val hasValidMagic = ggufMeta.isValidGguf || isTfLiteHeader
                if (!hasValidMagic && (rawExt in blockedNonModelExts || (rawExt.isNotEmpty() && rawExt !in knownModelExts))) {
                    throw IllegalArgumentException(
                        "Format non supporté (.$rawExt). Utilisez .gguf, .litertlm, .tflite, .task, .onnx ou .bin."
                    )
                }

                if (rawExt == "gguf") {
                    require(ggufMeta.isValidGguf) { ggufMeta.error ?: "En-tête GGUF invalide." }
                }

                val normalizedFileName = when {
                    ggufMeta.isValidGguf && !sanitized.endsWith(".gguf", ignoreCase = true) -> {
                        PathSecurity.sanitizeFileName("${sanitized.substringBeforeLast('.', sanitized)}.gguf", "imported_model.gguf")
                    }
                    isTfLiteHeader && rawExt.isEmpty() -> {
                        PathSecurity.sanitizeFileName("$sanitized.tflite", "imported_model.tflite")
                    }
                    else -> sanitized
                }
                val finalExt = normalizedFileName.substringAfterLast('.', "").lowercase()
                val isTfLite = isTfLiteHeader || finalExt in setOf("tflite", "litertlm", "task")

                val targetFile = PathSecurity.uniqueNonOverwritingFile(targetDir, normalizedFileName)
                PathSecurity.atomicCreateNew(tempFile, targetFile, targetDir) { f ->
                    require(f.length() == sizeBytes) { "Échec d'atomicité lors de l'import du modèle." }
                }

                val sizeMb = (sizeBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
                val resolvedCategory = category ?: when {
                    ggufMeta.isValidGguf -> ModelCategory.LLM
                    isTfLite -> ModelCategory.AUDIO_ANALYSIS
                    else -> ModelCategory.LLM
                }
                val ramLoad = when {
                    ggufMeta.isValidGguf -> maxOf(sizeMb + 80, 160)
                    else -> maxOf(sizeMb + 48, 128)
                }
                val ramInf = when {
                    ggufMeta.isValidGguf -> maxOf((sizeMb * 115) / 100 + 140, 280)
                    else -> maxOf((sizeMb * 12) / 10 + 96, 200)
                }
                val runtimeLabel = when {
                    ggufMeta.isValidGguf -> "llama.cpp (GGUF · Compatible PrivateLM)"
                    isTfLite -> "LiteRT / TFLite"
                    finalExt == "onnx" -> "ONNX (Fichier utilisateur)"
                    else -> "Modèle binaire local ($finalExt)"
                }
                val formatLabel = when {
                    ggufMeta.isValidGguf -> "GGUF v${ggufMeta.version}"
                    isTfLite -> "TFLite / LiteRT"
                    else -> finalExt.uppercase().ifBlank { "BIN" }
                }
                val displayModelName = if (ggufMeta.isValidGguf && ggufMeta.modelName.isNotBlank()) {
                    ggufMeta.modelName
                } else {
                    targetFile.nameWithoutExtension
                }
                val archLabel = if (ggufMeta.isValidGguf) ggufMeta.architecture else formatLabel

                val spec = LocalModelSpec(
                    id = "imported_${sha256.take(8)}",
                    name = displayModelName,
                    developer = "Importé (Utilisateur SAF)",
                    family = archLabel,
                    category = resolvedCategory,
                    sizeMb = sizeMb,
                    ramLoadEstimateMb = ramLoad,
                    ramInferenceEstimateMb = ramInf,
                    tempStorageMb = sizeMb,
                    quantization = if (ggufMeta.isValidGguf) ggufMeta.quantization else formatLabel,
                    license = "User provided",
                    sourceUrl = "SAF Storage",
                    fileName = targetFile.name,
                    expectedSha256 = sha256,
                    compatibility = if (ramInf > 2800) RamCompatibility.CAUTION else RamCompatibility.RECOMMENDED,
                    tasks = if (ggufMeta.isValidGguf) {
                        "Modèle GGUF ($archLabel · ctx ${ggufMeta.contextLength}) compatible UAO & PrivateLM"
                    } else {
                        "Modèle local $formatLabel importé via Android SAF"
                    },
                    runtimeStatus = "Importé hors ligne · SHA-256 vérifié · $runtimeLabel",
                    selectable = true,
                    version = "1.0",
                    runtimeName = runtimeLabel,
                    compatibleFormats = formatLabel,
                    isCustom = true,
                    sourceType = "SAF_IMPORT",
                    architecture = archLabel,
                    recommendedRamMb = ramInf + 256
                )

                ModelCatalog.registerCustomModel(context, spec)
                spec
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }

    // -------------------------------------------------------------------------
    // 5. Model Deletion
    // -------------------------------------------------------------------------

    suspend fun deleteModelFile(context: Context, spec: LocalModelSpec, modelsDir: File): Boolean = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            if (_activeModel.value?.spec?.id == spec.id) {
                unloadModelInternal()
            }
            val file = File(modelsDir, spec.fileName)
            val deleted = if (file.exists() && file.isFile) file.delete() else false
            if (spec.isCustom) {
                ModelCatalog.removeCustomModel(context, spec.id)
            }
            deleted
        }
    }
}
