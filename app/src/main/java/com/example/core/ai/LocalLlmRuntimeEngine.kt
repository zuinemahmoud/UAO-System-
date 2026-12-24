package com.example.core.ai

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.example.core.security.PathSecurity
import kotlinx.coroutines.Dispatchers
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

/**
 * GGUF metadata parser and safe model-file utilities backed by llama.cpp inference.
 */
object LocalLlmRuntimeEngine {

    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF" in little-endian ASCII ('G', 'G', 'U', 'F')
    private const val GGUF_MAGIC_BE = 0x47554646 // Big-endian fallback
    private val runtimeMutex = Mutex()
    private var llamaEngine: InferenceEngine? = null
    private val _activeModel = MutableStateFlow<ActiveLoadedModel?>(null)
    val activeModel: StateFlow<ActiveLoadedModel?> = _activeModel.asStateFlow()

    fun isModelLoaded(): Boolean = _activeModel.value != null

    fun getLoadedModelId(): String? = _activeModel.value?.spec?.id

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
                val keyList = mutableListOf<String>()

                // Read first 64 metadata KV pairs safely
                val maxKeysToRead = minOf(kvCount, 64L).toInt()
                for (k in 0 until maxKeysToRead) {
                    if (raf.filePointer >= raf.length() - 8L) break
                    val keyLen = readGgufString(raf) ?: break
                    keyList.add(keyLen)

                    val type = raf.readIntLittleEndian()
                    when (keyLen) {
                        "general.architecture" -> {
                            if (type == 8) arch = readGgufString(raf) ?: arch else skipGgufValue(raf, type)
                        }
                        "general.name" -> {
                            if (type == 8) modelName = readGgufString(raf) ?: modelName else skipGgufValue(raf, type)
                        }
                        "$arch.context_length", "general.context_length" -> {
                            contextLen = readGgufUintAsInt(raf, type) ?: contextLen
                        }
                        "$arch.embedding_length" -> {
                            embLen = readGgufUintAsInt(raf, type) ?: embLen
                        }
                        else -> {
                            skipGgufValue(raf, type)
                        }
                    }
                }

                // Detect quantization hint from filename
                val quant = detectQuantization(file.name)

                GgufMetadataInfo(
                    isValidGguf = true,
                    version = version,
                    architecture = arch,
                    modelName = modelName,
                    tensorCount = tensorCount,
                    kvCount = kvCount,
                    contextLength = contextLen.coerceIn(512, 32768),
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
            "Q4_K_M" in upper -> "Q4_K_M (4-bit Medium)"
            "Q4_K_S" in upper -> "Q4_K_S (4-bit Small)"
            "Q4_0" in upper -> "Q4_0 (4-bit Standard)"
            "Q4_1" in upper -> "Q4_1 (4-bit)"
            "Q2_K" in upper -> "Q2_K (2-bit Ultra-compact)"
            "Q3_K_M" in upper -> "Q3_K_M (3-bit Medium)"
            "Q5_K_M" in upper -> "Q5_K_M (5-bit High)"
            "Q6_K" in upper -> "Q6_K (6-bit High)"
            "Q8_0" in upper -> "Q8_0 (8-bit High Precision)"
            "F16" in upper || "FP16" in upper -> "FP16 (Half Float)"
            "F32" in upper || "FP32" in upper -> "FP32 (Full Precision)"
            else -> "Q4_K_M (Default)"
        }
    }

    private fun readGgufString(raf: RandomAccessFile): String? {
        val len = raf.readLongLittleEndian()
        if (len < 0 || len > 2048) return null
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

    private fun readGgufUintAsInt(raf: RandomAccessFile, type: Int): Int? {
        return when (type) {
            0, 1 -> raf.read().coerceAtLeast(0) // UINT8/INT8
            2, 3 -> { // UINT16/INT16
                val b0 = raf.read(); val b1 = raf.read()
                (b0 or (b1 shl 8))
            }
            4, 5 -> raf.readIntLittleEndian() // UINT32/INT32
            6 -> raf.readIntLittleEndian() // FLOAT32
            10, 11 -> raf.readLongLittleEndian().toInt() // UINT64/INT64
            else -> {
                skipGgufValue(raf, type)
                null
            }
        }
    }

    private fun skipGgufValue(raf: RandomAccessFile, type: Int) {
        when (type) {
            0, 1, 7 -> raf.skipBytes(1) // UINT8, INT8, BOOL
            2, 3 -> raf.skipBytes(2) // UINT16, INT16
            4, 5, 6 -> raf.skipBytes(4) // UINT32, INT32, FLOAT32
            8 -> { // STRING
                val len = raf.readLongLittleEndian()
                if (len in 0L..65536L) raf.skipBytes(len.toInt())
            }
            9 -> { // ARRAY
                val itemType = raf.readIntLittleEndian()
                val count = raf.readLongLittleEndian()
                if (count in 0L..1000L) {
                    for (i in 0 until count.toInt()) skipGgufValue(raf, itemType)
                }
            }
            10, 11, 12 -> raf.skipBytes(8) // UINT64, INT64, FLOAT64
            else -> raf.skipBytes(4)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Runtime lifecycle
    // -------------------------------------------------------------------------

    suspend fun loadModel(
        context: Context,
        spec: LocalModelSpec,
        modelFile: File,
        contextLimit: Int = 1024
    ): Result<ActiveLoadedModel> = runtimeMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val metadata = parseGgufHeader(modelFile)
                require(metadata.isValidGguf) { metadata.error ?: "Invalid GGUF model file" }

                unloadModelInternal()

                val profile = com.example.core.runtime.HardwareAdaptationEngine.detect(context)
                val adaptiveCfg = com.example.core.runtime.HardwareAdaptationEngine.resolveDspConfig(profile)
                val mem = ModelOrchestrator.readDeviceMemory(context)
                val memoryCheck = ModelOrchestrator.canLoadModel(spec, mem.availableRamMb, mem.lowMemory, profile.totalRamMb)
                require(memoryCheck.first) { memoryCheck.second ?: "Insufficient memory for model" }

                val engine = llamaEngine ?: AiChat.getInferenceEngine(context).also { llamaEngine = it }
                withTimeout(15_000) {
                    engine.state.first { it is InferenceEngine.State.Initialized || it is InferenceEngine.State.Error }
                }
                val initState = engine.state.value
                if (initState is InferenceEngine.State.Error) {
                    throw initState.exception
                }

                val targetCtx = if (contextLimit == 1024) adaptiveCfg.defaultLlmContextTokens else contextLimit
                val effectiveContextLimit = minOf(
                    targetCtx.coerceIn(512, 8192),
                    metadata.contextLength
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
                    contextLimit = effectiveContextLimit
                )
                _activeModel.value = active
                active
            }
        }
    }

    fun unloadModel() {
        val engine = llamaEngine
        if (engine != null) {
            if (engine.state.value is InferenceEngine.State.ModelReady ||
                engine.state.value is InferenceEngine.State.Error
            ) {
                engine.cleanUp()
            }
        }
        _activeModel.value = null
        System.gc()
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
        val engine = llamaEngine
        if (engine != null) {
            if (engine.state.value is InferenceEngine.State.ModelReady ||
                engine.state.value is InferenceEngine.State.Error
            ) {
                engine.cleanUp()
            }
        }
        _activeModel.value = null
        System.gc()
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
            val loadResult = loadModel(context, spec, modelFile, contextLimit = 512)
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
        maxTokens: Int = 128,
        onToken: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        val engine = llamaEngine ?: throw IllegalStateException("No local llama.cpp model loaded")
        if (_activeModel.value == null) throw IllegalStateException("No local llama.cpp model loaded")
        if (engine.state.value !is InferenceEngine.State.ModelReady) {
            throw IllegalStateException("Loaded model is not ready")
        }
        engine.setSystemPrompt("You are UAO Audio Studio. Use only the supplied technical context.")
        val response = StringBuilder()
        engine.sendUserPrompt(prompt, predictLength = minOf(maxTokens, 512)).collect { token ->
            if (token.isNotEmpty()) {
                response.append(token)
                onToken(token)
            }
        }
        response.toString()
    }

    // -------------------------------------------------------------------------
    // 4. Safe Model Import from Android SAF (Content Uri / InputStream)
    // -------------------------------------------------------------------------

    suspend fun importModelFromStream(
        context: Context,
        inputStream: InputStream,
        originalFileName: String,
        targetDir: File,
        category: ModelCategory = ModelCategory.LLM
    ): Result<LocalModelSpec> = withContext(Dispatchers.IO) {
        runCatching {
            targetDir.mkdirs()
            val sanitized = PathSecurity.sanitizeFileName(originalFileName, "imported_model.gguf")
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
                require(sizeBytes > 32L) { "Imported model file is empty or corrupted" }

                val sha256 = PathSecurity.sha256(tempFile)
                val meta = parseGgufHeader(tempFile)
                require(meta.isValidGguf) { meta.error ?: "Only GGUF model files can be imported here." }

                PathSecurity.atomicCreateNew(tempFile, targetFile, targetDir) { f ->
                    require(f.length() == sizeBytes) { "Atomicity failure during model import" }
                }

                val sizeMb = (sizeBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)
                val ramLoad = maxOf(sizeMb + 120, 200)
                val ramInf = maxOf(sizeMb * 2, 450)
                val spec = LocalModelSpec(
                    id = "imported_${sha256.take(8)}",
                    name = meta.modelName.ifBlank { targetFile.nameWithoutExtension },
                    developer = "Imported (User SAF)",
                    family = meta.architecture,
                    category = category,
                    sizeMb = sizeMb,
                    ramLoadEstimateMb = ramLoad,
                    ramInferenceEstimateMb = ramInf,
                    tempStorageMb = sizeMb,
                    quantization = meta.quantization,
                    license = "User provided",
                    sourceUrl = "SAF Storage",
                    fileName = targetFile.name,
                    expectedSha256 = sha256,
                    compatibility = if (ramInf > 1200) RamCompatibility.CAUTION else RamCompatibility.RECOMMENDED,
                    tasks = "Modèle ${meta.architecture} importé par l'utilisateur",
                    runtimeStatus = "Importé hors ligne · SHA-256 vérifié · Prêt pour llama.cpp",
                    selectable = true,
                    version = "1.0",
                    runtimeName = "llama.cpp (GGUF Android)",
                    compatibleFormats = "GGUF v2/v3",
                    isCustom = true,
                    sourceType = "SAF_IMPORT",
                    architecture = meta.architecture,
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
