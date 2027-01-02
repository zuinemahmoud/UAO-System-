package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.arm.aichat.AiChat
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.ai.LocalModelSpec
import com.example.core.ai.ModelCatalog
import com.example.core.ai.ModelCategory
import com.example.core.ai.ModelInstallState
import com.example.core.ai.ModelOrchestrator
import com.example.core.ai.RamCompatibility
import com.example.core.runtime.EmbeddedComponentRegistry
import com.example.core.runtime.HardwareAdaptationEngine
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UaoLlmRuntimeFixTest {

    private fun writeGgufLeInt(out: ByteArrayOutputStream, value: Int) {
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
    }

    private fun writeGgufLeLong(out: ByteArrayOutputStream, value: Long) {
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array())
    }

    private fun writeGgufString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeGgufLeLong(out, bytes.size.toLong())
        out.write(bytes)
    }

    @Test
    fun parseGgufHeader_readsMetadataBeyond128Keys() {
        val dir = Files.createTempDirectory("uao_gguf_ext_").toFile()
        try {
            val file = File(dir, "qwen2.5-0.5b-instruct-q4_k_m.gguf")
            val buf = ByteArrayOutputStream()
            // Magic "GGUF" LE
            writeGgufLeInt(buf, 0x46554747)
            // Version 3
            writeGgufLeInt(buf, 3)
            // Tensor count 10
            writeGgufLeLong(buf, 10L)
            // KV count: 140 dummy + 4 real = 144 (> 128 old cap!)
            writeGgufLeLong(buf, 144L)

            writeGgufString(buf, "general.architecture")
            writeGgufLeInt(buf, 8) // string
            writeGgufString(buf, "qwen2")

            writeGgufString(buf, "general.name")
            writeGgufLeInt(buf, 8)
            writeGgufString(buf, "Qwen2.5-0.5B-Test")

            for (i in 0 until 140) {
                writeGgufString(buf, "dummy.pad_$i")
                writeGgufLeInt(buf, 4) // uint32
                writeGgufLeInt(buf, i)
            }

            writeGgufString(buf, "qwen2.context_length")
            writeGgufLeInt(buf, 4)
            writeGgufLeInt(buf, 4096)

            writeGgufString(buf, "qwen2.embedding_length")
            writeGgufLeInt(buf, 4)
            writeGgufLeInt(buf, 896)

            // Trailing pad so filePointer stays < length - 8
            buf.write(ByteArray(32))
            file.writeBytes(buf.toByteArray())

            val meta = LocalLlmRuntimeEngine.parseGgufHeader(file)
            assertTrue("Should parse valid GGUF", meta.isValidGguf)
            assertEquals("qwen2", meta.architecture)
            assertEquals("Qwen2.5-0.5B-Test", meta.modelName)
            assertEquals(4096, meta.contextLength)
            assertEquals(896, meta.embeddingLength)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun parseGgufHeader_handlesTruncatedKvSafely() {
        val dir = Files.createTempDirectory("uao_gguf_trunc_").toFile()
        try {
            val file = File(dir, "truncated.gguf")
            val buf = ByteArrayOutputStream()
            writeGgufLeInt(buf, 0x46554747)
            writeGgufLeInt(buf, 3)
            writeGgufLeLong(buf, 0L)
            writeGgufLeLong(buf, 5L)
            writeGgufString(buf, "general.architecture")
            // Missing value type + value bytes (truncated EOF!)
            file.writeBytes(buf.toByteArray())

            val meta = LocalLlmRuntimeEngine.parseGgufHeader(file)
            assertTrue(meta.isValidGguf)
            assertEquals("generic", meta.architecture)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun modelCatalog_hasNoKnownBrokenSafetensorsUrls() {
        val forbiddenFragments = listOf(
            "facebook/MobileLLM-125M/resolve",
            "facebook/MobileLLM-350M/resolve",
            "apple/OpenELM-270M-Instruct/resolve",
            "apple/OpenELM-450M-Instruct/resolve",
            "ibm-granite/granite-3.0-1b-instruct/resolve",
            "stabilityai/stablelm-2-1_6b-chat/resolve",
            "meta-llama/Llama-3.2-3B-Instruct/resolve",
            "HuggingFaceTB/SmolLM2-135M-Instruct-GGUF/resolve",
            "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF/resolve",
            "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve"
        )
        ModelCatalog.v12Catalog.forEach { spec ->
            forbiddenFragments.forEach { bad ->
                assertFalse(
                    "Model ${spec.id} still uses broken URL fragment $bad: ${spec.downloadUrl}",
                    spec.downloadUrl.contains(bad)
                )
            }
            if (spec.downloadUrl.isNotBlank()) {
                assertTrue(
                    "Model ${spec.id} URL must be HTTPS: ${spec.downloadUrl}",
                    spec.downloadUrl.startsWith("https://")
                )
            }
        }
    }

    @Test
    fun smallLlms_areSafeToLoadOnGalaxyA05s4GbProfile() {
        val a05s = HardwareAdaptationEngine.profileForSimulatedRam(
            totalRamMb = 3800L,
            availableRamMb = 1400L,
            lowMemory = false
        )
        val smallIds = listOf("mobilellm_125m_q4", "smollm2_135m_q4", "openelm_270m_q4", "smollm2_360m_q4", "qwen25_05b_q4")
        smallIds.forEach { id ->
            val spec = ModelCatalog.findById(id)
            assertNotNull("Expected catalog model $id", spec)
            val assessment = HardwareAdaptationEngine.assessModel(spec!!, a05s, ModelCatalog.v12Catalog)
            assertTrue(
                "Expected $id to be loadable safely on 4 GB Galaxy A05s (got ${assessment.tier}: ${assessment.warningMessage})",
                assessment.canLoadSafely
            )
        }
    }

    @Test
    fun probeNativeLibrary_detectsMissingAndPresentSoInApkZip() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val probeDefault = AiChat.probeNativeLibrary(context)
        assertFalse(probeDefault.libraryAvailable)
        assertTrue(probeDefault.diagnosticMessage.contains("libai-chat.so"))

        // Verify APK zip detection path using a temporary APK archive containing lib/<abi>/libai-chat.so
        val dir = Files.createTempDirectory("uao_apk_probe_").toFile()
        try {
            val fakeApk = File(dir, "app.apk")
            val abi = probeDefault.supportedAbis.firstOrNull() ?: "arm64-v8a"
            ZipOutputStream(fakeApk.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("lib/$abi/libai-chat.so"))
                zos.write(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
                zos.closeEntry()
            }
            val origSourceDir = context.applicationInfo.sourceDir
            try {
                context.applicationInfo.sourceDir = fakeApk.absolutePath
                val probeFound = AiChat.probeNativeLibrary(context)
                assertTrue(probeFound.libraryAvailable)
                assertTrue(probeFound.presentInApkZip)
                assertEquals(abi, probeFound.matchedAbi)
            } finally {
                context.applicationInfo.sourceDir = origSourceDir
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadModel_preservesPartialFileOnTransientHttpError() = runBlocking {
        val dir = Files.createTempDirectory("uao_dl_resume_").toFile()
        val modelsDir = File(dir, "MODELS").apply { mkdirs() }
        val tempDir = File(dir, "TEMP").apply { mkdirs() }
        val server = MockWebServer()
        server.start()
        try {
            // Seed a partial file simulating an interrupted download
            val spec = LocalModelSpec(
                id = "test_resume_llm",
                name = "Test Resume LLM",
                developer = "Test",
                family = "Test",
                category = ModelCategory.LLM,
                sizeMb = 1,
                ramLoadEstimateMb = 100,
                ramInferenceEstimateMb = 150,
                tempStorageMb = 16,
                quantization = "Q4_K_M",
                license = "Apache 2.0",
                sourceUrl = server.url("/").toString(),
                downloadUrl = server.url("/model.gguf").toString(),
                fileName = "test_resume.gguf",
                compatibility = RamCompatibility.RECOMMENDED,
                tasks = "Test",
                runtimeStatus = "Test"
            )
            val partFile = File(tempDir, "test_resume_llm.download.part")
            partFile.writeBytes(ByteArray(4096) { 0x42 })

            // Server returns transient 503
            server.enqueue(MockResponse().setResponseCode(503))

            val outcome = ModelOrchestrator.downloadModel(
                spec = spec,
                modelsDir = modelsDir,
                tempDir = tempDir,
                cancelFlag = AtomicBoolean(false),
                allowHttpForLocalTests = true,
                freeSpaceMbOverride = 2048L
            )
            assertFalse(outcome.success)
            assertTrue("Partial file must be preserved for Range resume on transient 503", partFile.exists())
            assertEquals(4096L, partFile.length())
            assertEquals(ModelInstallState.PAUSED, ModelOrchestrator.getState(spec.id).state)
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun embeddedDiagnostics_includesLlamaCppNativeReport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = Files.createTempDirectory("uao_diag_llm_").toFile()
        try {
            val reports = EmbeddedComponentRegistry.runDiagnostics(context, tempDir)
            val llama = reports.firstOrNull { it.id == "llama_cpp_native" }
            assertNotNull("Expected llama_cpp_native diagnostic entry", llama)
            assertTrue(llama!!.installNote.contains("libai-chat.so"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
