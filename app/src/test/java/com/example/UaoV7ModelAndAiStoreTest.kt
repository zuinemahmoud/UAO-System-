package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7ModelAndAiStoreTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_model_catalog", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_ai_conversation", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_ai_providers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_meta", Context.MODE_PRIVATE).edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = key
        })
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        SecureKeyVault.setKeyProviderForTesting(null)
        server.shutdown()
    }

    @Test
    fun llmCatalogEnforcesStrict900MiBCapAndCustomModelPersists() {
        ModelCatalog.entries.filter { it.category == ModelCategory.LLM }.forEach { llm ->
            assertTrue("LLM ${llm.id} must be < 900 MiB", llm.sizeMb < 900)
        }
        val custom = LocalModelSpec(
            id = "custom_test_model",
            name = "Custom Test Audio",
            developer = "Test",
            family = "Test",
            category = ModelCategory.AUDIO_ANALYSIS,
            sizeMb = 1,
            ramLoadEstimateMb = 16,
            ramInferenceEstimateMb = 32,
            tempStorageMb = 4,
            quantization = "FP32",
            license = "MIT",
            sourceUrl = "https://example.com",
            downloadUrl = "https://example.com/custom_test.tflite",
            expectedSha256 = "a".repeat(64),
            fileName = "custom_test.tflite",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Test",
            runtimeStatus = "Candidate",
            isCustom = true,
            sourceType = "custom-url"
        )
        val (ok, _) = ModelCatalog.registerCustomModel(context, custom)
        assertTrue(ok)
        assertTrue(ModelCatalog.loadAllEntries(context).any { it.id == "custom_test_model" })
        ModelCatalog.removeCustomModel(context, "custom_test_model")
        assertFalse(ModelCatalog.loadAllEntries(context).any { it.id == "custom_test_model" })
    }

    @Test
    fun modelOrchestratorSupportsHttpRangeResumeAndSha256Verification() = runBlocking {
        val payload = ByteArray(2048) { (it % 127).toByte() }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val url = server.url("/model.bin").toString()
        val spec = LocalModelSpec(
            id = "range_test_model",
            name = "Range Test",
            developer = "Test",
            family = "Test",
            category = ModelCategory.AUDIO_ANALYSIS,
            sizeMb = 1,
            ramLoadEstimateMb = 8,
            ramInferenceEstimateMb = 16,
            tempStorageMb = 2,
            quantization = "FP32",
            license = "MIT",
            sourceUrl = url,
            downloadUrl = url,
            expectedSha256 = sha256,
            fileName = "range_test_model.bin",
            compatibility = RamCompatibility.RECOMMENDED,
            tasks = "Test",
            runtimeStatus = "Candidate",
            isCustom = true,
            sourceType = "custom-url"
        )

        val modelsDir = File(context.cacheDir, "models_test").apply { deleteRecursively(); mkdirs() }
        val tempDir = File(context.cacheDir, "models_tmp").apply { deleteRecursively(); mkdirs() }
        File(tempDir, "${spec.id}.download.part").writeBytes(payload.copyOfRange(0, 1024))

        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 1024-2047/2048")
                .setBody(okio.Buffer().write(payload.copyOfRange(1024, 2048)))
        )

        val result = ModelOrchestrator.downloadModel(
            spec = spec,
            modelsDir = modelsDir,
            tempDir = tempDir,
            cancelFlag = AtomicBoolean(false),
            allowHttpForLocalTests = true,
            freeSpaceMbOverride = 512L
        )
        assertTrue("Resumed download should pass SHA-256 check: ${result.error}", result.success)
        assertEquals("1024", server.takeRequest().getHeader("Range")?.substringAfter("bytes=")?.substringBefore("-"))

        ModelOrchestrator.setMaxMemoryLimitMb(context, 384)
        assertEquals(384, ModelOrchestrator.getMaxMemoryLimitMb(context))
    }

    @Test
    fun conversationStoreClassifiesIntentsAndGatesConfirmation() {
        assertEquals(ChatIntent.MASTERING, AiConversationStore.classifyIntent("Master this track to -14 LUFS"))
        assertEquals(ChatIntent.IDENTIFY, AiConversationStore.classifyIntent("Compute Chromaprint fingerprint"))
        AiConversationStore.appendMessage(
            context,
            AiChatMessage(role = "user", content = "Master my track to -14 LUFS", requiresConfirmation = true, confirmedByUser = false)
        )
        val loaded = AiConversationStore.loadMessages(context)
        assertEquals(1, loaded.size)
        assertTrue(loaded[0].requiresConfirmation)
    }

    @Test
    fun routingChainExportContainsNoSecretsAndRespectsPaidFallbackToggle() {
        val cfg = AiRoutingChainConfig(
            primaryId = "gemini_firebase",
            backup1Id = "gemini_direct",
            backup2Id = "groq",
            allowPaidFallback = false
        )
        AIProviderManager.setRoutingChain(context, cfg)
        val loaded = AIProviderManager.getRoutingChain(context)
        assertEquals("gemini_firebase", loaded.primaryId)
        assertFalse(loaded.allowPaidFallback)

        SecureKeyVault.storeSecret(context, "gemini_direct", "SUPER_SECRET_KEY_999")
        val exported = AIProviderManager.exportProvidersConfigJsonWithoutSecrets(context)
        assertFalse(exported.contains("SUPER_SECRET_KEY_999"))
        assertTrue(exported.contains("gemini_direct"))
    }
}
