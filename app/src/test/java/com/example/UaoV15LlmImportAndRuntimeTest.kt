package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.arm.aichat.InferenceEngine
import com.example.core.ai.*
import com.example.core.security.PathSecurity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UaoV15LlmImportAndRuntimeTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "v15_llm_test_${System.currentTimeMillis()}").apply { mkdirs() }
        ModelCatalog.loadCustomModels(context).forEach {
            ModelCatalog.removeCustomModel(context, it.id)
        }
    }

    @After
    fun teardown() {
        ModelCatalog.loadCustomModels(context).forEach {
            ModelCatalog.removeCustomModel(context, it.id)
        }
        LocalLlmRuntimeEngine.unloadModel()
        tempDir.deleteRecursively()
    }

    @Test
    fun testLongFilenamePreservesGgufExtension() {
        val longName = "${"Very_Long_HuggingFace_Repository_Model_Name_".repeat(4)}Q4_K_M.gguf"
        assertTrue(longName.length > 120)

        val sanitized = PathSecurity.sanitizeFileName(longName, "fallback.gguf")
        assertTrue("Sanitized filename must stay <= 120 chars", sanitized.length <= 120)
        assertTrue("Sanitized filename must preserve .gguf extension: $sanitized", sanitized.endsWith(".gguf"))
    }

    @Test
    fun testGgufParserHandlesLargeTokenArraysAndLongChatTemplate() {
        val ggufBytes = buildRichGgufBytes(
            arch = "qwen2",
            name = "Qwen2.5-0.5B-Instruct",
            tokenCount = 2500,
            chatTemplateLen = 3200,
            contextLength = 32768,
            embeddingLength = 896
        )
        val ggufFile = File(tempDir, "Qwen2.5-0.5B-Instruct-IQ4_XS.gguf").apply {
            writeBytes(ggufBytes)
        }

        val meta = LocalLlmRuntimeEngine.parseGgufHeader(ggufFile)
        assertTrue("GGUF must parse cleanly past >1000 token arrays", meta.isValidGguf)
        assertEquals("qwen2", meta.architecture)
        assertEquals("Qwen2.5-0.5B-Instruct", meta.modelName)
        assertEquals(32768, meta.contextLength)
        assertEquals(896, meta.embeddingLength)
        assertTrue(meta.quantization.contains("IQ4_XS"))
    }

    @Test
    fun testImportDetectsGgufMagicOnBinAndExtensionlessFiles() = runBlocking {
        val modelsDir = File(tempDir, "models").apply { mkdirs() }
        val ggufBytes = buildRichGgufBytes(
            arch = "llama",
            name = "Custom-Saf-Model",
            tokenCount = 128,
            chatTemplateLen = 512,
            contextLength = 4096,
            embeddingLength = 512
        )

        val resExtensionless = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = ByteArrayInputStream(ggufBytes),
            originalFileName = "msf:987654",
            targetDir = modelsDir
        )
        assertTrue("Extensionless GGUF SAF URI must import", resExtensionless.isSuccess)
        val spec1 = resExtensionless.getOrThrow()
        assertTrue("Normalized fileName must end with .gguf", spec1.fileName.endsWith(".gguf"))
        assertTrue(File(modelsDir, spec1.fileName).exists())

        val resBin = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = ByteArrayInputStream(ggufBytes),
            originalFileName = "downloaded_model.gguf.bin",
            targetDir = modelsDir
        )
        assertTrue(".gguf.bin GGUF must import cleanly", resBin.isSuccess)
        val spec2 = resBin.getOrThrow()
        assertTrue("Renamed GGUF must end with .gguf", spec2.fileName.endsWith(".gguf"))

        val custom = ModelCatalog.loadCustomModels(context)
        ModelOrchestrator.refreshInstalledStates(modelsDir, custom)
        assertEquals(ModelInstallState.INSTALLED, ModelOrchestrator.states.value[spec1.id]?.state)
        assertEquals(ModelInstallState.INSTALLED, ModelOrchestrator.states.value[spec2.id]?.state)
    }

    @Test
    fun testDiscoverOrphanedModelFilesRegistersUnlistedGgufs() {
        val modelsDir = File(tempDir, "orphan_models").apply { mkdirs() }
        val orphanFile = File(modelsDir, "orphan_smol.gguf")
        orphanFile.writeBytes(
            buildRichGgufBytes(
                arch = "smollm",
                name = "Orphan SmolLM",
                tokenCount = 64,
                chatTemplateLen = 256,
                contextLength = 2048,
                embeddingLength = 576
            )
        )

        val added = ModelCatalog.discoverOrphanedModelFiles(context, modelsDir)
        assertEquals(1, added.size)
        assertEquals("Orphan SmolLM", added.first().name)
        assertEquals("orphan_smol.gguf", added.first().fileName)

        val custom = ModelCatalog.loadCustomModels(context)
        assertTrue(custom.any { it.fileName == "orphan_smol.gguf" })

        ModelOrchestrator.refreshInstalledStates(modelsDir, custom)
        assertEquals(ModelInstallState.INSTALLED, ModelOrchestrator.states.value[added.first().id]?.state)
    }

    @Test
    fun testLocalEndpointAndUserRamOverrideBehavior() {
        val localSpec = LocalModelSpec(
            id = "local_privatelms_url",
            name = "PrivateLM LAN Model",
            developer = "User",
            family = "GGUF",
            category = ModelCategory.LLM,
            sizeMb = 1200,
            ramLoadEstimateMb = 1280,
            ramInferenceEstimateMb = 1520,
            tempStorageMb = 1200,
            quantization = "Q4_K_M",
            license = "User",
            sourceUrl = "http://127.0.0.1:8080/model.gguf",
            downloadUrl = "http://127.0.0.1:8080/model.gguf",
            fileName = "local_privatelms.gguf",
            compatibility = RamCompatibility.CAUTION,
            tasks = "Local LLM",
            runtimeStatus = "Registered",
            isCustom = true
        )
        val (registered, err) = ModelCatalog.registerCustomModel(context, localSpec)
        assertTrue("Local loopback URL must be allowed: $err", registered)

        val strictCheck = ModelOrchestrator.canLoadModel(
            spec = localSpec,
            availableRamMb = 900L,
            lowMemory = false,
            totalRamMb = 4096L,
            allowUserOverride = false
        )
        assertFalse("Strict heuristic check blocks model exceeding available RAM", strictCheck.first)

        val userOverrideCheck = ModelOrchestrator.canLoadModel(
            spec = localSpec,
            availableRamMb = 900L,
            lowMemory = false,
            totalRamMb = 4096L,
            allowUserOverride = true
        )
        assertTrue("Explicit user-initiated load must not be blocked by tight RAM estimate", userOverrideCheck.first)
    }

    @Test
    fun testInferenceEngineContextBoundsSupportModernContexts() {
        assertEquals(256, InferenceEngine.MIN_CONTEXT_SIZE)
        assertEquals(2048, InferenceEngine.DEFAULT_CONTEXT_SIZE)
        assertEquals(8192, InferenceEngine.MAX_CONTEXT_SIZE)
    }

    private fun buildRichGgufBytes(
        arch: String,
        name: String,
        tokenCount: Int,
        chatTemplateLen: Int,
        contextLength: Int,
        embeddingLength: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun putIntLE(v: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        fun putLongLE(v: Long) {
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        }
        fun putStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            putLongLE(b.size.toLong())
            out.write(b)
        }

        // GGUF v3 header: 6 KV pairs
        putIntLE(0x46554747)
        putIntLE(3)
        putLongLE(16L)
        putLongLE(6L)

        // 1. general.architecture
        putStr("general.architecture")
        putIntLE(8)
        putStr(arch)

        // 2. general.name
        putStr("general.name")
        putIntLE(8)
        putStr(name)

        // 3. tokenizer.ggml.tokens (large string array > 1000)
        putStr("tokenizer.ggml.tokens")
        putIntLE(9) // ARRAY
        putIntLE(8) // STRING
        putLongLE(tokenCount.toLong())
        for (i in 0 until tokenCount) {
            putStr("tok_$i")
        }

        // 4. tokenizer.chat_template (long string > 2048)
        putStr("tokenizer.chat_template")
        putIntLE(8)
        putStr("x".repeat(chatTemplateLen))

        // 5. $arch.context_length
        putStr("$arch.context_length")
        putIntLE(4) // UINT32
        putIntLE(contextLength)

        // 6. $arch.embedding_length
        putStr("$arch.embedding_length")
        putIntLE(4) // UINT32
        putIntLE(embeddingLength)

        return out.toByteArray()
    }
}
