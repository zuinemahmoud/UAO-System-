package com.example

import android.content.ComponentCallbacks2
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.ai.LocalModelSpec
import com.example.core.ai.ModelCategory
import com.example.core.ai.RamCompatibility
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.ModelCompatibilityTier
import com.example.core.storage.UaoStorageManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase3LocalLlmRuntimeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LocalLlmRuntimeEngine.unloadModel()
    }

    private fun writeLeInt(out: ByteArrayOutputStream, value: Int) {
        val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
        out.write(bb.array())
    }

    private fun writeLeLong(out: ByteArrayOutputStream, value: Long) {
        val bb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value)
        out.write(bb.array())
    }

    private fun writeGgufString(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeLeLong(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeGgufKvString(out: ByteArrayOutputStream, key: String, value: String) {
        writeGgufString(out, key)
        writeLeInt(out, 8) // GGUF_TYPE_STRING
        writeGgufString(out, value)
    }

    private fun writeGgufKvUint32(out: ByteArrayOutputStream, key: String, value: Int) {
        writeGgufString(out, key)
        writeLeInt(out, 4) // GGUF_TYPE_UINT32
        writeLeInt(out, value)
    }

    private fun writeGgufFileWithManyKvs(file: File, fileTypeCode: Int, contextLen: Int, blockCount: Int) {
        val kvBuf = ByteArrayOutputStream()
        var kvCount = 0L

        writeGgufKvString(kvBuf, "general.architecture", "qwen2"); kvCount++
        writeGgufKvString(kvBuf, "general.name", "UAO Phase3 Test Model"); kvCount++

        // Push critical metadata well past the old 64-KV limit
        for (i in 0 until 72) {
            writeGgufKvUint32(kvBuf, "meta.padding_$i", i)
            kvCount++
        }
        writeGgufKvUint32(kvBuf, "general.file_type", fileTypeCode); kvCount++
        writeGgufKvUint32(kvBuf, "qwen2.context_length", contextLen); kvCount++
        writeGgufKvUint32(kvBuf, "qwen2.embedding_length", 1536); kvCount++
        writeGgufKvUint32(kvBuf, "qwen2.block_count", blockCount); kvCount++

        val header = ByteArrayOutputStream()
        writeLeInt(header, 0x46554747) // "GGUF"
        writeLeInt(header, 3)          // version 3
        writeLeLong(header, 250L)      // tensor count
        writeLeLong(header, kvCount)   // 78 KV pairs

        file.outputStream().use { out ->
            out.write(header.toByteArray())
            out.write(kvBuf.toByteArray())
        }
    }

    @Test
    fun ggufParserReadsBeyond64KvsAndUsesGeneralFileType() {
        // Deliberately misleading filename (Q8_0) while header says file_type=15 (Q4_K - Medium)
        val file = File(tempFolder.root, "misleading_Q8_0.gguf")
        writeGgufFileWithManyKvs(file, fileTypeCode = 15, contextLen = 4096, blockCount = 28)

        val meta = LocalLlmRuntimeEngine.parseGgufHeader(file)
        assertTrue(meta.isValidGguf)
        assertEquals("qwen2", meta.architecture)
        assertEquals("UAO Phase3 Test Model", meta.modelName)
        assertEquals(4096, meta.contextLength)
        assertEquals(1536, meta.embeddingLength)
        assertEquals(28, meta.blockCount)
        assertEquals(15, meta.fileTypeCode)
        assertEquals("Q4_K - Medium", meta.quantization)
        assertEquals("GGUF metadata", meta.quantizationSource)
        assertTrue("Expected > 64 parsed keys, got ${meta.rawKeys.size}", meta.rawKeys.size > 64)
    }

    @Test
    fun ggufParserFallsBackToFilenameWhenFileTypeMissing() {
        val file = File(tempFolder.root, "small_model_Q8_0.gguf")
        val header = ByteArrayOutputStream()
        writeLeInt(header, 0x46554747)
        writeLeInt(header, 3)
        writeLeLong(header, 10L)
        writeLeLong(header, 1L)
        writeGgufKvString(header, "general.architecture", "llama")
        file.writeBytes(header.toByteArray())

        val meta = LocalLlmRuntimeEngine.parseGgufHeader(file)
        assertTrue(meta.isValidGguf)
        assertEquals(-1, meta.fileTypeCode)
        assertEquals("filename heuristic", meta.quantizationSource)
        assertTrue(meta.quantization.contains("Q8_0"))
    }

    @Test
    fun ggufParserHandlesMalformedArrayAndStringLengthsSafely() {
        val file = File(tempFolder.root, "corrupt_kv.gguf")
        val out = ByteArrayOutputStream()
        writeLeInt(out, 0x46554747)
        writeLeInt(out, 3)
        writeLeLong(out, 5L)
        writeLeLong(out, 2L)
        writeGgufString(out, "huge.array")
        writeLeInt(out, 9) // ARRAY
        writeLeInt(out, 4) // UINT32
        writeLeLong(out, 999_999_999L) // absurd length
        file.writeBytes(out.toByteArray())

        val meta = LocalLlmRuntimeEngine.parseGgufHeader(file)
        assertTrue("Valid magic header parsed without crashing", meta.isValidGguf)
        assertEquals("filename heuristic", meta.quantizationSource)
    }

    @Test
    fun resolveEffectiveContextLimitClampsToNativeMaxWithNote() {
        val (clamped, note) = LocalLlmRuntimeEngine.resolveEffectiveContextLimit(
            requestedContext = 4096,
            modelContextLength = 8192
        )
        assertEquals(LocalLlmRuntimeEngine.NATIVE_RUNTIME_MAX_CONTEXT, clamped)
        assertEquals(1024, clamped)
        assertNotNull(note)
        assertTrue(note!!.contains("1024"))

        val (modelBounded, note2) = LocalLlmRuntimeEngine.resolveEffectiveContextLimit(
            requestedContext = 1024,
            modelContextLength = 768
        )
        assertEquals(768, modelBounded)
        assertNull(note2)
    }

    @Test
    fun concurrentUnloadAndLoadOperationsDoNotDeadlock() = runBlocking {
        val file = File(tempFolder.root, "concurrent_test.gguf")
        writeGgufFileWithManyKvs(file, fileTypeCode = 15, contextLen = 2048, blockCount = 24)
        val spec = LocalModelSpec(
            id = "conc_test",
            name = "Concurrent Test",
            developer = "UAO",
            family = "qwen2",
            category = ModelCategory.LLM,
            sizeMb = 10,
            ramLoadEstimateMb = 100,
            ramInferenceEstimateMb = 200,
            tempStorageMb = 20,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "",
            fileName = file.name,
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Test",
            runtimeStatus = "Installed",
            supportedAbis = "arm64-v8a"
        )

        val jobs = (0 until 6).map { idx ->
            async {
                when (idx % 3) {
                    0 -> LocalLlmRuntimeEngine.loadModel(context, spec, file, 4096)
                    1 -> LocalLlmRuntimeEngine.unloadModelSafely()
                    else -> {
                        LocalLlmRuntimeEngine.unloadModel()
                        LocalLlmRuntimeEngine.unloadIfIdle(0L)
                    }
                }
            }
        }
        jobs.awaitAll()
        assertFalse(LocalLlmRuntimeEngine.isModelLoaded())
        assertFalse(LocalLlmRuntimeEngine.releaseMemoryOnTrim(context, ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
    }

    @Test
    fun hardwareAdaptationRejectsNonArm64AbiForGgufModels() {
        val spec = LocalModelSpec(
            id = "gguf_arm64",
            name = "Arm64 Model",
            developer = "UAO",
            family = "llama",
            category = ModelCategory.LLM,
            sizeMb = 300,
            ramLoadEstimateMb = 450,
            ramInferenceEstimateMb = 700,
            tempStorageMb = 350,
            quantization = "Q4_K_M",
            license = "Apache 2.0",
            sourceUrl = "",
            fileName = "arm64.gguf",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Chat",
            runtimeStatus = "Available",
            supportedAbis = "arm64-v8a"
        )
        val x86Profile = HardwareAdaptationEngine.profileForSimulatedRam(
            totalRamMb = 8192L,
            availableRamMb = 5000L,
            primaryAbi = "x86_64"
        )
        val arm64Profile = HardwareAdaptationEngine.profileForSimulatedRam(
            totalRamMb = 8192L,
            availableRamMb = 5000L,
            primaryAbi = "arm64-v8a"
        )

        val x86Assessment = HardwareAdaptationEngine.assessModel(spec, x86Profile)
        assertEquals(ModelCompatibilityTier.ABI_INCOMPATIBLE, x86Assessment.tier)
        assertFalse(x86Assessment.canLoadSafely)

        val arm64Assessment = HardwareAdaptationEngine.assessModel(spec, arm64Profile)
        assertEquals(ModelCompatibilityTier.RECOMMENDED, arm64Assessment.tier)
        assertTrue(arm64Assessment.canLoadSafely)
    }

    @Test
    fun storageCleanupPurgesStaleTempAndAiArtifactsOnly() {
        val storage = UaoStorageManager(context)
        storage.ensureDirectories()

        val originalMusic = File(storage.musicDir, "keep_original.wav").apply { writeText("audio") }
        val outputExport = File(storage.outputDir, "keep_export.wav").apply { writeText("out") }
        val finalModel = File(storage.modelsDir, "keep_model.gguf").apply { writeText("gguf") }

        val oldTemp = File(storage.tempDir, "old_work.wav").apply {
            writeText("stale")
            setLastModified(System.currentTimeMillis() - 48L * 60L * 60L * 1000L)
        }
        val freshTemp = File(storage.tempDir, "fresh_work.wav").apply {
            writeText("active")
        }
        val partialDownload = File(storage.tempDir, "model.download.part").apply {
            writeText("partial")
        }
        val partialImport = File(storage.modelsDir, "uao_import_123.part").apply {
            writeText("partial_import")
        }

        val removedStale = storage.cleanupStaleTempFiles(maxAgeMs = 24L * 60L * 60L * 1000L)
        assertEquals(1, removedStale)
        assertFalse(oldTemp.exists())
        assertTrue(freshTemp.exists())

        val removedAi = storage.cleanupAiTempArtifacts(maxAgeMs = 0L)
        assertEquals(2, removedAi)
        assertFalse(partialDownload.exists())
        assertFalse(partialImport.exists())

        assertTrue(originalMusic.exists())
        assertTrue(outputExport.exists())
        assertTrue(finalModel.exists())

        // Diagnostics accurately expose native limit
        val diag = LocalLlmRuntimeEngine.computeDiagnostics(context)
        assertEquals(1024, diag.nativeMaxContextTokens)
        assertTrue(diag.nativeSamplingNote.contains("1024"))
    }
}
