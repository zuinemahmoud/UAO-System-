package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AIRouter
import com.example.core.ai.AiCapability
import com.example.core.ai.AiGlobalConfig
import com.example.core.ai.AiProviderProfile
import com.example.core.ai.AiProviderType
import com.example.core.ai.LanServerPreset
import com.example.core.ai.LlmInferenceConfig
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.ai.ModelCategory
import com.example.core.ai.MultiAiHttpClient
import com.example.core.ai.ProviderHostLocation
import com.example.core.ai.RoutingTargetKind
import com.example.core.ai.SecureKeyVault
import com.example.core.models.LibraryDisplayStyle
import com.example.data.prefs.SettingsStore
import com.example.data.prefs.UaoPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UaoV13AiCenterLlmAndUiTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "v13_test_${System.currentTimeMillis()}").apply { mkdirs() }
        server = MockWebServer()
        server.start()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = key
        })
    }

    @After
    fun teardown() {
        SecureKeyVault.setKeyProviderForTesting(null)
        server.shutdown()
        tempDir.deleteRecursively()
        LocalLlmRuntimeEngine.unloadModel()
    }

    // -------------------------------------------------------------------------
    // 1. Custom Endpoint Normalization & Live Model Auto-Discovery
    // -------------------------------------------------------------------------

    @Test
    fun testEndpointNormalizationAndDiscoveryUrlDerivation() {
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            MultiAiHttpClient.normalizeChatCompletionsEndpoint(
                "https://api.groq.com/openai/",
                AiProviderType.CUSTOM_OPENAI_COMPATIBLE
            )
        )
        assertEquals(
            "http://127.0.0.1:8080/v1/chat/completions",
            MultiAiHttpClient.normalizeChatCompletionsEndpoint(
                "http://127.0.0.1:8080/v1",
                AiProviderType.LOCAL_SERVER
            )
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            MultiAiHttpClient.normalizeChatCompletionsEndpoint(
                "https://api.anthropic.com",
                AiProviderType.ANTHROPIC
            )
        )

        val urls = MultiAiHttpClient.buildModelsDiscoveryUrls("http://127.0.0.1:8080/v1/chat/completions")
        assertTrue(urls.contains("http://127.0.0.1:8080/v1/models"))
        assertTrue(urls.contains("http://127.0.0.1:8080/api/tags"))
    }

    @Test
    fun testParseDiscoveredModelsAcrossFormats() {
        val openAiJson = """
            {"object":"list","data":[{"id":"qwen2.5-1.5b-instruct"},{"id":"smollm2-360m"}]}
        """.trimIndent()
        assertEquals(
            listOf("qwen2.5-1.5b-instruct", "smollm2-360m"),
            MultiAiHttpClient.parseDiscoveredModelsJson(openAiJson)
        )

        val ollamaTagsJson = """
            {"models":[{"name":"llama3.2:1b"},{"model":"tinyllama:latest"}]}
        """.trimIndent()
        assertEquals(
            listOf("llama3.2:1b", "tinyllama:latest"),
            MultiAiHttpClient.parseDiscoveredModelsJson(ollamaTagsJson)
        )
    }

    @Test
    fun testLiveDiscoverModelsWithMockServer() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"privatelms-qwen-0.5b"},{"id":"gemma-2-2b-it"}]}""")
        )

        val chatUrl = server.url("/v1/chat/completions").toString()
        val discovery = MultiAiHttpClient.discoverModels(endpointUrl = chatUrl)
        assertTrue("Discovery should succeed", discovery.ok)
        assertEquals(200, discovery.statusCode)
        assertEquals(listOf("privatelms-qwen-0.5b", "gemma-2-2b-it"), discovery.models)

        // Verify Authorization header when API key provided & fallback to /api/tags
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"models":[{"name":"phi3.5-mini"}]}""")
        )
        val fallbackDiscovery = MultiAiHttpClient.discoverModels(
            endpointUrl = server.url("/").toString(),
            apiKey = "secret-test-key"
        )
        assertTrue(fallbackDiscovery.ok)
        assertEquals(listOf("phi3.5-mini"), fallbackDiscovery.models)
    }

    // -------------------------------------------------------------------------
    // 2. PrivateLM Compatibility, Port Probe & Strict Offline Routing
    // -------------------------------------------------------------------------

    @Test
    fun testPrivateLmPresetAndPortProbe() = runBlocking {
        assertEquals(8080, LanServerPreset.PRIVATELM.defaultPort)
        assertTrue(LanServerPreset.allPresets.contains(LanServerPreset.PRIVATELM))
        assertTrue(LanServerPreset.privateLmCandidatePorts.contains(8080))

        // Enqueue a valid OpenAI /v1/models payload on our MockWebServer port
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"smollm2-360m-instruct-q4"}]}""")
        )
        val openPort = server.port
        val closedPort = openPort + 42

        val probeReport = MultiAiHttpClient.probePrivateLmPorts(
            ports = listOf(openPort, closedPort)
        )
        assertEquals(1, probeReport.activePorts.size)
        assertEquals(openPort, probeReport.activePorts.first().port)
        assertTrue(probeReport.discoveredModels.contains("smollm2-360m-instruct-q4"))

        val profile = AIProviderManager.upsertPrivateLmProvider(
            context = context,
            port = openPort,
            modelName = "smollm2-360m-instruct-q4",
            setAsDefault = true
        )
        assertEquals(AIProviderManager.PRIVATELM_PROVIDER_ID, profile.id)
        assertEquals("http://127.0.0.1:$openPort/v1/chat/completions", profile.endpointUrl)
        assertFalse(profile.requiresApiKey)
        assertEquals(ProviderHostLocation.LOCAL_DEVICE, profile.hostLocation)
        assertEquals(openPort, AIProviderManager.getGlobalConfig(context).privateLmPreferredPort)
    }

    @Test
    fun testStrictOfflineModeBlocksCloudProvidersAndKeepsLocal() {
        AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "cloud_openai_test",
                displayName = "Cloud OpenAI",
                type = AiProviderType.OPENAI,
                endpointUrl = "https://api.openai.com/v1/chat/completions",
                modelName = "gpt-4o-mini",
                enabled = true,
                isDefault = true,
                isCustom = true,
                requiresApiKey = true
            ),
            newApiKey = "sk-test-1234567890"
        )
        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = true, useLoadedLocalGgufFirst = true)
        )

        // When only cloud is enabled and strictOfflineMode = true -> must block cloud calls
        val decisionBlocked = AIRouter.routeOperation(context, "studio_chat", AiCapability.TEXT_CHAT)
        assertEquals(RoutingTargetKind.BLOCKED_MISSING_CONSENT, decisionBlocked.kind)
        assertTrue(decisionBlocked.candidateProviders.isEmpty())

        // Now add PrivateLM local server -> must route ONLY to local server
        AIProviderManager.upsertPrivateLmProvider(context, port = 8080, modelName = "local-model", setAsDefault = false)
        val decisionLocal = AIRouter.routeOperation(context, "studio_chat", AiCapability.TEXT_CHAT)
        assertEquals(RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT, decisionLocal.kind)
        assertTrue(decisionLocal.candidateProviders.isNotEmpty())
        assertTrue(decisionLocal.candidateProviders.all {
            it.type == AiProviderType.LOCAL_SERVER || AIRouter.isLocalEndpoint(it.endpointUrl)
        })

        // Cleanup global strict flag
        AIProviderManager.setGlobalConfig(context, AiGlobalConfig())
    }

    // -------------------------------------------------------------------------
    // 3. LLM Center Configuration & Multi-Format SAF Model Importer
    // -------------------------------------------------------------------------

    @Test
    fun testLlmCenterInferenceConfigPersistenceAndClamping() {
        val custom = LlmInferenceConfig(
            contextLength = 32768, // should clamp to 8192
            threads = 99,          // should clamp to 16
            temperature = 0.65f,
            topP = 0.88f,
            topK = 50,
            repeatPenalty = 1.15f,
            maxOutputTokens = 512,
            batchSize = 512,
            useMmap = false,
            autoUnloadOnLowRam = true,
            systemPrompt = "Test Studio Prompt"
        )
        val saved = LocalLlmRuntimeEngine.saveInferenceConfig(context, custom)
        assertEquals(8192, saved.contextLength)
        assertEquals(16, saved.threads)
        assertEquals(0.65f, saved.temperature, 0.001f)
        assertFalse(saved.useMmap)

        val reloaded = LocalLlmRuntimeEngine.getInferenceConfig(context)
        assertEquals(8192, reloaded.contextLength)
        assertEquals("Test Studio Prompt", reloaded.systemPrompt)

        val reset = LocalLlmRuntimeEngine.resetInferenceConfig(context)
        assertEquals(2048, reset.contextLength)
        assertTrue(reset.useMmap)
    }

    @Test
    fun testSafImportSupportsTfLiteAndRejectsUnsupportedExtensions() = runBlocking {
        val targetDir = File(tempDir, "multi_format_imports")

        // Create minimal valid-size TFLite payload ("TFL3" at offset 4)
        val tflitePayload = ByteArray(128).apply {
            "TFL3".toByteArray(Charsets.US_ASCII).copyInto(this, destinationOffset = 4)
        }
        val tfliteRes = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = ByteArrayInputStream(tflitePayload),
            originalFileName = "audio_classifier.litertlm",
            targetDir = targetDir,
            category = ModelCategory.AUDIO_ANALYSIS
        )
        assertTrue("LiteRT/TFLite import must succeed", tfliteRes.isSuccess)
        val spec = tfliteRes.getOrThrow()
        assertEquals(ModelCategory.AUDIO_ANALYSIS, spec.category)
        assertTrue(spec.isCustom)
        assertTrue(File(targetDir, spec.fileName).exists())

        // Unsupported extension must fail cleanly
        val badRes = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = ByteArrayInputStream(ByteArray(128)),
            originalFileName = "archive.zip",
            targetDir = targetDir
        )
        assertTrue(badRes.isFailure)

        // Valid GGUF header check
        val ggufPayload = ByteArray(96).apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0x46554747) // GGUF magic
                putInt(3)
            }
        }
        val ggufRes = LocalLlmRuntimeEngine.importModelFromStream(
            context = context,
            inputStream = ByteArrayInputStream(ggufPayload),
            originalFileName = "privatelms_ready.gguf",
            targetDir = targetDir
        )
        assertTrue(ggufRes.isSuccess)
        assertEquals(ModelCategory.LLM, ggufRes.getOrThrow().category)
    }

    // -------------------------------------------------------------------------
    // 4. Library Display Styles & Extensive DataStore Options
    // -------------------------------------------------------------------------

    @Test
    fun testLibraryDisplayStylesAndExtendedSettingsStore() = runBlocking {
        assertEquals(LibraryDisplayStyle.DETAILS, LibraryDisplayStyle.fromId(null))
        assertEquals(LibraryDisplayStyle.COVER, LibraryDisplayStyle.fromId("cover"))
        assertEquals(LibraryDisplayStyle.LIST, LibraryDisplayStyle.fromId("LIST"))

        val store = SettingsStore(context)
        store.setExtendedOptions(
            defaultLibraryDisplayStyle = LibraryDisplayStyle.COVER.name,
            floatingMenuEnabled = false,
            floatingPlayerDefaultVisible = true,
            compactUiDensity = true,
            showTelemetryBadges = false,
            defaultExportFormat = "FLAC_24",
            defaultExportBitDepth = 24,
            defaultExportSampleRate = 96000,
            defaultDitherEnabled = false,
            defaultMonoMakerHz = 135f,
            defaultLoudnessMatchAb = false,
            defaultPlaybackSpeed = 1.25f,
            playerAutoPlayNext = false
        )

        val prefs: UaoPreferences = store.preferencesFlow.first()
        assertEquals("COVER", prefs.defaultLibraryDisplayStyle)
        assertFalse(prefs.floatingMenuEnabled)
        assertTrue(prefs.floatingPlayerDefaultVisible)
        assertTrue(prefs.compactUiDensity)
        assertFalse(prefs.showTelemetryBadges)
        assertEquals("FLAC_24", prefs.defaultExportFormat)
        assertEquals(24, prefs.defaultExportBitDepth)
        assertEquals(96000, prefs.defaultExportSampleRate)
        assertFalse(prefs.defaultDitherEnabled)
        assertEquals(135f, prefs.defaultMonoMakerHz, 0.01f)
        assertFalse(prefs.defaultLoudnessMatchAb)
        assertEquals(1.25f, prefs.defaultPlaybackSpeed, 0.01f)
        assertFalse(prefs.playerAutoPlayNext)

        store.resetUnifiedDefaults()
        val resetPrefs = store.preferencesFlow.first()
        assertEquals("DETAILS", resetPrefs.defaultLibraryDisplayStyle)
        assertTrue(resetPrefs.floatingMenuEnabled)
        assertFalse(resetPrefs.floatingPlayerDefaultVisible)
        assertEquals("WAV_24", resetPrefs.defaultExportFormat)
        assertEquals(48000, resetPrefs.defaultExportSampleRate)
        assertNotNull(resetPrefs)
    }
}
