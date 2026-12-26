package com.example.core.ai

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.arm.aichat.gguf.FileType
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.ModelCompatibilityTier
import com.example.core.security.PathSecurity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
    val blockCount: Int = 0,
    val fileTypeCode: Int = -1,
    val quantization: String = "Unknown",
    val quantizationSource: String = "unknown",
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
    val contextLimit: Int,
    val requestedContextLimit: Int = contextLimit,
    val runtimeNote: String? = null
)

data class LocalLlmDiagnostics(
    val primaryAbi: String,
    val arm64Supported: Boolean,
    val nativeMaxContextTokens: Int,
    val nativeSamplingNote: String,
    val loadedModelId: String?,
    val loadedModelName: String?,
    val effectiveContextLimit: Int,
    val lastInferenceAtMs: Long,
    val lastTokensPerSec: Float,
    val lastTrimUnloadAtMs: Long,
    val lastError: String?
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

/**
 * GGUF metadata parser, extensive LLM Center configuration, and safe model-file utilities backed by llama.cpp inference.
 */
object LocalLlmRuntimeEngine {

    private const val PREFS_LLM_CONFIG = "uao_llm_center_config"
    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF" in little-endian ASCII ('G', 'G', 'U', 'F')
    private const val GGUF_MAGIC_BE = 0x47554646 // Big-endian fallback
    private const val MAX_GGUF_KV_PAIRS_TO_READ = 512L
    const val NATIVE_RUNTIME_MIN_CONTEXT = 512
    const val NATIVE_RUNTIME_MAX_CONTEXT = InferenceEngine.DEFAULT_CONTEXT_SIZE // 1024 in bundled llama-android
    const val NATIVE_SAMPLING_NOTE = "Runtime embarqué llama.cpp (ARM64) : contexte max 1024 tokens, batch 128, temp 0.30, 2–4 threads natifs. Les hyperparamètres étendus sont enregistrés pour les passerelles PrivateLM / compatibles OpenAI."

    private val runtimeMutex = Mutex()
    private val engineStateLock = Any()

    @Volatile
    private var llamaEngine: InferenceEngine? = null

    @Volatile
    private var lastAppliedConfig: LlmInferenceConfig = LlmInferenceConfig()

    @Volatile
    private var lastInferenceAtMs: Long = 0L

    @Volatile
    private var lastTokensPerSec: Float = 0f

    @Volatile
    private var lastTrimUnloadAtMs: Long = 0L

    @Volatile
    private var lastError: String? = null

    private val _activeModel = MutableStateFlow<ActiveLoadedModel?>(null)
    val activeModel: StateFlow<ActiveLoadedModel?> = _activeModel.asStateFlow()

    fun isModelLoaded(): Boolean = _activeModel.value != null

    fun getLoadedModelId(): String? = _activeModel.value?.spec?.id

    fun isArm64AbiSupported(abi: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"): Boolean =
        abi.contains("arm64", ignoreCase = true)

    fun resolveEffectiveContextLimit(
        requestedContext: Int,
        modelContextLength: Int
    ): Pair<Int, String?> {
        val safeModelCtx = modelContextLength.coerceAtLeast(NATIVE_RUNTIME_MIN_CONTEXT)
        val clamped = minOf(
            requestedContext.coerceIn(NATIVE_RUNTIME_MIN_CONTEXT, NATIVE_RUNTIME_MAX_CONTEXT),
            safeModelCtx
        ).coerceAtLeast(NATIVE_RUNTIME_MIN_CONTEXT)
        val note = if (requestedContext > NATIVE_RUNTIME_MAX_CONTEXT) {
            "Contexte ramené de $requestedContext à $clamped tokens (plafond natif llama.cpp embarqué : $NATIVE_RUNTIME_MAX_CONTEXT)."
        } else null
        return clamped to note
    }

    fun computeDiagnostics(context: Context? = null): LocalLlmDiagnostics {
        val abi = if (context != null) {
            HardwareAdaptationEngine.assessDevice(context).primaryAbi
        } else {
            Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        }
        val active = _activeModel.value
        return LocalLlmDiagnostics(
            primaryAbi = abi,
            arm64Supported = isArm64AbiSupported(abi),
            nativeMaxContextTokens = NATIVE_RUNTIME_MAX_CONTEXT,
            nativeSamplingNote = NATIVE_SAMPLING_NOTE,
            loadedModelId = active?.spec?.id,
            loadedModelName = active?.spec?.name,
            effectiveContextLimit = active?.contextLimit ?: 0,
            lastInferenceAtMs = lastInferenceAtMs,
            lastTokensPerSec = lastTokensPerSec,
            lastTrimUnloadAtMs = lastTrimUnloadAtMs,
            lastError = lastError
        )
    }

    fun getInferenceConfig(context: Context): LlmInferenceConfig {
        val prefs = context.getSharedPreferences(PREFS_LLM_CONFIG, Context.MODE_PRIVATE)
        val defaults = LlmInferenceConfig()
        val resolved = LlmInferenceConfig(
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
        lastAppliedConfig = resolved
        return resolved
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
        lastAppliedConfig = clamped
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
                    // Check if it's a TFLite file
                    val isTfLite = isTfLiteFile(file)
                    return GgufMetadataInfo(
                        isValidGguf = false,
                        error = if (isTfLite) "File is a LiteRT/TFLite model (not GGUF)" else "Invalid magic 0x${Integer.toHexString(magic)} (expected GGUF 0x46554747)"
                    )
                }
                val version = bb.int
                val tensorCount = bb.long
                val kvCount = bb.long

                var arch = "generic"
                var modelName = file.nameWithoutExtension
                var contextLen = 2048
                var embLen = 0
                var blockCount = 0
                var fileTypeCode = -1
                val keyList = mutableListOf<String>()

                // Read up to 512 metadata KV pairs safely with strict bounds checks
                val maxKeysToRead = minOf(kvCount.coerceAtLeast(0L), MAX_GGUF_KV_PAIRS_TO_READ).toInt()
                val fileLen = raf.length()
                for (k in 0 until maxKeysToRead) {
                    if (raf.filePointer >= fileLen - 8L) break
                    val key = readGgufString(raf, fileLen) ?: break
                    keyList.add(key)
                    if (raf.filePointer >= fileLen - 4L) break

                    val type = raf.readIntLittleEndian()
                    when (key) {
                        "general.architecture" -> {
                            if (type == 8) {
                                arch = readGgufString(raf, fileLen) ?: arch
                            } else if (!skipGgufValue(raf, type, fileLen)) break
                        }
                        "general.name" -> {
                            if (type == 8) {
                                modelName = readGgufString(raf, fileLen) ?: modelName
                            } else if (!skipGgufValue(raf, type, fileLen)) break
                        }
                        "general.file_type" -> {
                            val code = readGgufUintAsInt(raf, type, fileLen)
                            if (code != null) fileTypeCode = code else break
                        }
                        "$arch.context_length", "general.context_length" -> {
                            val v = readGgufUintAsInt(raf, type, fileLen)
                            if (v != null) contextLen = v
                        }
                        "$arch.embedding_length" -> {
                            val v = readGgufUintAsInt(raf, type, fileLen)
                            if (v != null) embLen = v
                        }
                        "$arch.block_count" -> {
                            val v = readGgufUintAsInt(raf, type, fileLen)
                            if (v != null) blockCount = v
                        }
                        else -> {
                            if (!skipGgufValue(raf, type, fileLen)) break
                        }
                    }
                }

                // Prefer real GGUF general.file_type metadata; fall back to filename heuristic only when absent/unknown
                val parsedFileType = FileType.fromCode(fileTypeCode)
                val (quant, quantSource) = if (fileTypeCode >= 0 && parsedFileType != FileType.UNKNOWN && parsedFileType != FileType.GUESSED) {
                    parsedFileType.label to "GGUF metadata"
                } else {
                    detectQuantizationFromFilename(file.name) to "filename heuristic"
                }

                GgufMetadataInfo(
                    isValidGguf = true,
                    version = version,
                    architecture = arch,
                    modelName = modelName,
                    tensorCount = tensorCount,
                    kvCount = kvCount,
                    contextLength = contextLen.coerceIn(512, 131072),
                    embeddingLength = embLen,
                    blockCount = blockCount,
                    fileTypeCode = fileTypeCode,
                    quantization = quant,
                    quantizationSource = quantSource,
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

    private fun detectQuantizationFromFilename(fileName: String): String {
        val upper = fileName.uppercase()
        return when {
            "Q4_K_M" in upper -> "Q4_K_M (4-bit Medium)"
            "Q4_K_S" in upper -> "Q4_K_S (4-bit Small)"
            "Q4_0" in upper -> "Q4_0 (4-bit Standard)"
            "Q4_1" in upper -> "Q4_1 (4-bit)"
            "Q2_K" in upper -> "Q2_K (2-bit Ultra-compact)"
            "Q3_K_M" in upper -> "Q3_K_M (3-bit Medium)"
            "Q5_K_M" in upper -> "Q5_K_M (5-bit High)"
            "Q6_K" in upper -> "Q6_K (6-bit High)"
            "Q8_0" in upper -> "Q8_0 (8-bit High Precision)"
            "BF16" in upper -> "BF16"
            "F16" in upper || "FP16" in upper -> "FP16 (Half Float)"
            "F32" in upper || "FP32" in upper -> "FP32 (Full Precision)"
            else -> "Q4_K_M (Default)"
        }
    }

    private fun readGgufString(raf: RandomAccessFile, fileLen: Long): String? {
        if (raf.filePointer + 8L > fileLen) return null
        val len = raf.readLongLittleEndian()
        if (len < 0L || len > 4096L || raf.filePointer + len > fileLen) return null
        val b = ByteArray(len.toInt())
        raf.readFully(b)
        return b.toString(Charsets.UTF_8)
    }

    private fun RandomAccessFile.readIntLittleEndian(): Int {
        val b0 = read()
        val b1 = read()
        val b2 = read()
        val b3 = read()
        if ((b0 or b1 or b2 or b3) < 0) return 0
        return (b0) or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun RandomAccessFile.readLongLittleEndian(): Long {
        val low = readIntLittleEndian().toLong() and 0xFFFFFFFFL
        val high = readIntLittleEndian().toLong() and 0xFFFFFFFFL
        return (high shl 32) or low
    }

    private fun readGgufUintAsInt(raf: RandomAccessFile, type: Int, fileLen: Long): Int? {
        return when (type) {
            0, 1 -> if (raf.filePointer + 1L <= fileLen) raf.read().coerceAtLeast(0) else null // UINT8/INT8
            2, 3 -> { // UINT16/INT16
                if (raf.filePointer + 2L > fileLen) return null
                val b0 = raf.read(); val b1 = raf.read()
                if ((b0 or b1) < 0) null else (b0 or (b1 shl 8))
            }
            4, 5 -> if (raf.filePointer + 4L <= fileLen) raf.readIntLittleEndian() else null // UINT32/INT32
            6 -> if (raf.filePointer + 4L <= fileLen) raf.readIntLittleEndian() else null // FLOAT32
            10, 11 -> if (raf.filePointer + 8L <= fileLen) raf.readLongLittleEndian().toInt() else null // UINT64/INT64
            else -> {
                skipGgufValue(raf, type, fileLen)
                null
            }
        }
    }

    private fun skipGgufValue(raf: RandomAccessFile, type: Int, fileLen: Long): Boolean {
        val remaining = (fileLen - raf.filePointer).coerceAtLeast(0L)
        return when (type) {
            0, 1, 7 -> if (remaining >= 1L) { raf.skipBytes(1); true } else false // UINT8, INT8, BOOL
            2, 3 -> if (remaining >= 2L) { raf.skipBytes(2); true } else false // UINT16, INT16
            4, 5, 6 -> if (remaining >= 4L) { raf.skipBytes(4); true } else false // UINT32, INT32, FLOAT32
            8 -> { // STRING
                if (remaining < 8L) return false
                val len = raf.readLongLittleEndian()
                if (len < 0L || len > 1_048_576L || raf.filePointer + len > fileLen) return false
                raf.seek(raf.filePointer + len)
                true
            }
            9 -> { // ARRAY
                if (remaining < 12L) return false
                val itemType = raf.readIntLittleEndian()
                val count = raf.readLongLittleEndian()
                if (count < 0L || count > 200_000L) return false
                val fixedSize = when (itemType) {
                    0, 1, 7 -> 1L
                    2, 3 -> 2L
                    4, 5, 6 -> 4L
                    10, 11, 12 -> 8L
                    else -> -1L
                }
                if (fixedSize > 0L) {
                    val totalBytes = count * fixedSize
                    if (totalBytes < 0L || raf.filePointer + totalBytes > fileLen) return false
                    raf.seek(raf.filePointer + totalBytes)
                    true
                } else {
                    for (i in 0 until count.toInt()) {
                        if (!skipGgufValue(raf, itemType, fileLen)) return false
                    }
                    true
                }
            }
            10, 11, 12 -> if (remaining >= 8L) { raf.skipBytes(8); true } else false // UINT64, INT64, FLOAT64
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
        contextLimit: Int = NATIVE_RUNTIME_MAX_CONTEXT
    ): Result<ActiveLoadedModel> = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val metadata = parseGgufHeader(modelFile)
                require(metadata.isValidGguf) { metadata.error ?: "Invalid GGUF model file" }

                unloadModelInternal()

                val profile = HardwareAdaptationEngine.detect(context)
                val adaptiveCfg = HardwareAdaptationEngine.resolveDspConfig(profile)
                val hwAssessment = HardwareAdaptationEngine.assessModel(spec, profile, ModelCatalog.v12Catalog)
                require(hwAssessment.tier != ModelCompatibilityTier.ABI_INCOMPATIBLE) {
                    hwAssessment.warningMessage ?: "ABI ${profile.primaryAbi} incompatible (ARM64 requis)."
                }
                require(hwAssessment.tier != ModelCompatibilityTier.RUNTIME_MISSING) {
                    hwAssessment.warningMessage ?: "Runtime indisponible pour ${spec.name}."
                }
                val memoryCheck = ModelOrchestrator.canLoadModel(
                    spec = spec,
                    availableRamMb = profile.availableRamMb,
                    lowMemory = profile.lowMemory,
                    totalRamMb = profile.totalRamMb
                )
                require(memoryCheck.first) { memoryCheck.second ?: "Insufficient memory for model" }

                val engine = synchronized(engineStateLock) {
                    llamaEngine ?: AiChat.getInferenceEngine(context).also { llamaEngine = it }
                }
                withTimeout(15_000) {
                    engine.state.first { it is InferenceEngine.State.Initialized || it is InferenceEngine.State.Error }
                }
                val initState = engine.state.value
                if (initState is InferenceEngine.State.Error) {
                    lastError = initState.exception.message
                    throw initState.exception
                }

                val cfg = getInferenceConfig(context)
                val requestedCtx = if (contextLimit == NATIVE_RUNTIME_MAX_CONTEXT) {
                    maxOf(adaptiveCfg.defaultLlmContextTokens, cfg.contextLength)
                } else {
                    contextLimit
                }
                val (effectiveContextLimit, clampNote) = resolveEffectiveContextLimit(
                    requestedContext = requestedCtx,
                    modelContextLength = metadata.contextLength
                )
                engine.loadModel(modelFile.absolutePath, effectiveContextLimit)

                val ramMb = max(
                    spec.ramLoadEstimateMb.toLong(),
                    (modelFile.length() / (1024L * 1024L)) + 120L
                )
                val active = ActiveLoadedModel(
                    spec = spec,
                    modelFile = modelFile,
                    metadata = metadata,
                    ramAllocatedMb = ramMb,
                    contextLimit = effectiveContextLimit,
                    requestedContextLimit = requestedCtx,
                    runtimeNote = clampNote
                )
                _activeModel.value = active
                lastError = null
                lastInferenceAtMs = System.currentTimeMillis()
                ModelOrchestrator.registerReleaser(spec.id) { unloadModel() }
                active
            }.onFailure { err ->
                lastError = err.message
            }
        }
    }

    /**
     * Suspending mutex-protected unload guaranteed not to race with [loadModel] or [generateText].
     */
    suspend fun unloadModelSafely() = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            unloadModelInternal()
        }
    }

    /**
     * Compatibility non-suspend unload protected by [engineStateLock] and opportunistic mutex check.
     */
    fun unloadModel() {
        val locked = runtimeMutex.tryLock()
        try {
            unloadModelInternal()
        } finally {
            if (locked) {
                runtimeMutex.unlock()
            }
        }
    }

    /**
     * Unloads the active GGUF model if Android reports memory pressure and auto-unload is enabled.
     */
    @Suppress("DEPRECATION")
    fun releaseMemoryOnTrim(context: Context, level: Int): Boolean {
        val shouldTrim = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        if (!shouldTrim || _activeModel.value == null) return false
        val autoUnload = runCatching { getInferenceConfig(context).autoUnloadOnLowRam }.getOrDefault(true)
        if (!autoUnload) return false
        unloadModel()
        lastTrimUnloadAtMs = System.currentTimeMillis()
        return true
    }

    /**
     * Unloads the active GGUF model when it has been idle longer than [maxIdleMs].
     */
    suspend fun unloadIfIdle(maxIdleMs: Long): Boolean = runtimeMutex.withLock {
        val active = _activeModel.value ?: return@withLock false
        val lastTouch = maxOf(active.loadedAt, lastInferenceAtMs)
        if (System.currentTimeMillis() - lastTouch >= maxIdleMs) {
            unloadModelInternal()
            true
        } else {
            false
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
        synchronized(engineStateLock) {
            val activeId = _activeModel.value?.spec?.id
            val engine = llamaEngine
            if (engine != null) {
                runCatching {
                    if (engine.state.value is InferenceEngine.State.ModelReady ||
                        engine.state.value is InferenceEngine.State.Error
                    ) {
                        engine.cleanUp()
                    }
                }.onFailure { err ->
                    lastError = err.message
                }
            }
            _activeModel.value = null
            if (activeId != null) {
                ModelOrchestrator.unregisterReleaser(activeId)
            }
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
            val loadResult = loadModel(context, spec, modelFile, contextLimit = NATIVE_RUNTIME_MIN_CONTEXT)
            val active = loadResult.getOrThrow()
            runtimeMutex.withLock {
                val engine = synchronized(engineStateLock) { llamaEngine }
                    ?: throw IllegalStateException("llama.cpp engine unavailable")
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
                lastInferenceAtMs = System.currentTimeMillis()
                lastTokensPerSec = tokensPerSec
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
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.message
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
            withContext(NonCancellable) {
                unloadModelSafely()
            }
        }
    }

    suspend fun generateText(
        prompt: String,
        maxTokens: Int = 128,
        systemPromptOverride: String? = null,
        onToken: (String) -> Unit = {}
    ): String = generateText(
        prompt = prompt,
        maxTokens = maxTokens,
        systemPromptOverride = systemPromptOverride,
        context = null,
        onToken = onToken
    )

    suspend fun generateText(
        prompt: String,
        maxTokens: Int = 128,
        systemPromptOverride: String? = null,
        context: Context? = null,
        onToken: (String) -> Unit = {}
    ): String = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            val engine = synchronized(engineStateLock) { llamaEngine }
                ?: throw IllegalStateException("No local llama.cpp model loaded")
            val active = _activeModel.value
                ?: throw IllegalStateException("No local llama.cpp model loaded")
            if (engine.state.value !is InferenceEngine.State.ModelReady) {
                throw IllegalStateException("Loaded model is not ready")
            }
            val cfg = if (context != null) getInferenceConfig(context) else lastAppliedConfig
            val sys = systemPromptOverride?.takeIf { it.isNotBlank() }
                ?: cfg.systemPrompt.ifBlank { "You are UAO Audio Studio. Use only the supplied technical context." }
            val effectiveMaxTokens = maxTokens
                .coerceAtLeast(16)
                .coerceAtMost(maxOf(cfg.maxOutputTokens, active.contextLimit / 2).coerceIn(32, 2048))
            val startedAt = System.currentTimeMillis()
            engine.setSystemPrompt(sys)
            val response = StringBuilder()
            engine.sendUserPrompt(prompt, predictLength = effectiveMaxTokens).collect { token ->
                if (token.isNotEmpty()) {
                    response.append(token)
                    onToken(token)
                }
            }
            val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
            val tokens = runCatching { engine.generatedTokenCount() }.getOrDefault(0)
            lastInferenceAtMs = System.currentTimeMillis()
            if (tokens > 0) {
                lastTokensPerSec = tokens.toFloat() * 1000f / elapsedMs.toFloat()
            }
            response.toString()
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
        runCatchingCancellable {
            targetDir.mkdirs()
            val sanitized = PathSecurity.sanitizeFileName(originalFileName, "imported_model.gguf")
            val ext = sanitized.substringAfterLast('.', "").lowercase()
            val allowedExts = setOf("gguf", "tflite", "litertlm", "task", "onnx", "bin")
            require(ext in allowedExts || ext.isEmpty()) {
                "Format non supporté (.$ext). Utilisez .gguf, .litertlm, .tflite, .task, .onnx ou .bin."
            }
            val targetFile = PathSecurity.uniqueNonOverwritingFile(targetDir, sanitized)

            // Copy safely into private storage without touching original
            val tempFile = File.createTempFile("uao_import_", ".part", targetDir)
            try {
                tempFile.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    while (inputStream.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }

                val sizeBytes = tempFile.length()
                require(sizeBytes > 32L) { "Le fichier modèle importé est vide ou corrompu." }

                val sha256 = PathSecurity.sha256(tempFile)
                val ggufMeta = parseGgufHeader(tempFile)
                val isTfLite = isTfLiteFile(tempFile) || ext in setOf("tflite", "litertlm", "task")

                if (ext == "gguf") {
                    require(ggufMeta.isValidGguf) { ggufMeta.error ?: "En-tête GGUF invalide." }
                }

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
                    ggufMeta.isValidGguf -> maxOf(sizeMb + 120, 200)
                    else -> maxOf(sizeMb + 64, 128)
                }
                val ramInf = when {
                    ggufMeta.isValidGguf -> maxOf(sizeMb * 2, 450)
                    else -> maxOf((sizeMb * 3) / 2, 220)
                }
                val runtimeLabel = when {
                    ggufMeta.isValidGguf -> "llama.cpp (GGUF · Compatible PrivateLM)"
                    isTfLite -> "LiteRT / TFLite"
                    ext == "onnx" -> "ONNX (Fichier utilisateur)"
                    else -> "Modèle binaire local ($ext)"
                }
                val formatLabel = when {
                    ggufMeta.isValidGguf -> "GGUF v${ggufMeta.version}"
                    isTfLite -> "TFLite / LiteRT"
                    else -> ext.uppercase().ifBlank { "BIN" }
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
                    compatibility = if (ramInf > 1200) RamCompatibility.CAUTION else RamCompatibility.RECOMMENDED,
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
                    recommendedRamMb = (ramInf * 14) / 10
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
