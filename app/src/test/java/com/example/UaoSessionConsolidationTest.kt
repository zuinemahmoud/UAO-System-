package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiCapability
import com.example.core.ai.AiFailureKind
import com.example.core.ai.AiGlobalConfig
import com.example.core.ai.AiPreferredMode
import com.example.core.ai.AiProviderCallException
import com.example.core.ai.AiProviderId
import com.example.core.ai.AiProviderProfile
import com.example.core.ai.AiProviderType
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.ai.MultiAiHttpClient
import com.example.core.ai.SecureKeyVault
import com.example.core.ai.UaoAiService
import com.example.core.models.ArtistProfile
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.PortableProfileManager
import com.example.data.db.PresetEntity
import com.example.data.prefs.SettingsStore
import com.example.data.prefs.UaoPreferences
import com.example.ui.screens.buildWikiAssistantPrompt
import com.example.ui.screens.findMatchingWikiEntries
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoSessionConsolidationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): javax.crypto.SecretKey = key
        })
        UaoErrorLogStore.clear(context)
        AIProviderManager.resetQuotasAndDiagnostics(context)
        LocalLlmRuntimeEngine.unloadModel()
    }

    @After
    fun tearDown() {
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun `completeTextStreaming handles OpenAI SSE chunks and non-SSE fallback`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val sseBody = listOf(
                """data: {"choices":[{"delta":{"content":"Bonjour "}}]}""",
                "",
                """data: {"choices":[{"delta":{"content":"Studio UAO."}}]}""",
                "",
                "data: [DONE]",
                ""
            ).joinToString("\n")
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .setBody(sseBody)
            )
            val provider = AiProviderProfile(
                id = "test_sse_openai",
                displayName = "Test SSE OpenAI",
                type = AiProviderType.LOCAL_SERVER,
                endpointUrl = server.url("/v1/chat/completions").toString(),
                modelName = "test-model",
                enabled = true,
                isDefault = true,
                requiresApiKey = false
            )
            val chunks = mutableListOf<String>()
            val response = MultiAiHttpClient.completeTextStreaming(
                context = context,
                provider = provider,
                systemPrompt = "System",
                userPrompt = "Prompt",
                onChunk = { chunks.add(it) }
            )
            assertEquals("Bonjour Studio UAO.", response.text)
            assertTrue(chunks.size >= 2)
            assertEquals("Bonjour Studio UAO.", chunks.last())

            // Non-SSE JSON fallback
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/json")
                    .setBody("""{"choices":[{"message":{"content":"Réponse JSON directe."}}]}""")
            )
            val jsonChunks = mutableListOf<String>()
            val jsonResp = MultiAiHttpClient.completeTextStreaming(
                context = context,
                provider = provider,
                systemPrompt = "System",
                userPrompt = "Prompt2",
                onChunk = { jsonChunks.add(it) }
            )
            assertEquals("Réponse JSON directe.", jsonResp.text)
            assertEquals("Réponse JSON directe.", jsonChunks.last())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `completeTextStreaming handles Anthropic SSE and clear French 401 and 429 errors`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val anthropicSse = listOf(
                """event: content_block_delta""",
                """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Mastering "}}""",
                "",
                """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"OK."}}""",
                "",
                """data: {"type":"message_stop"}""",
                ""
            ).joinToString("\n")
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .setBody(anthropicSse)
            )
            val anthProvider = AiProviderProfile(
                id = "test_anth_sse",
                displayName = "Test Anthropic",
                type = AiProviderType.ANTHROPIC,
                endpointUrl = server.url("/v1/messages").toString(),
                modelName = "claude-test",
                enabled = true,
                requiresApiKey = false
            )
            val res = MultiAiHttpClient.completeTextStreaming(
                context = context,
                provider = anthProvider,
                systemPrompt = "Sys",
                userPrompt = "User",
                onChunk = {}
            )
            assertEquals("Mastering OK.", res.text)

            // 401 error -> clear French error message
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid api key"}}"""))
            val err401 = runCatching {
                MultiAiHttpClient.completeTextStreaming(context, anthProvider, "Sys", "User", onChunk = {})
            }.exceptionOrNull() as? AiProviderCallException
            assertEquals(AiFailureKind.AUTH_FAILED, err401?.failureKind)
            assertTrue(err401?.message?.contains("Clé API invalide", ignoreCase = true) == true)

            // 429 error -> clear French quota error
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limit"}}"""))
            val err429 = runCatching {
                MultiAiHttpClient.completeTextStreaming(context, anthProvider, "Sys", "User", onChunk = {})
            }.exceptionOrNull() as? AiProviderCallException
            assertEquals(AiFailureKind.RATE_LIMITED, err429?.failureKind)
            assertTrue(err429?.message?.contains("Quota", ignoreCase = true) == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `UaoAiService routes API_FIRST LOCAL_FIRST and OFFLINE_ONLY modes properly`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val provider = AIProviderManager.createCustomProvider(
                context = context,
                displayName = "Local SSE Mock",
                endpointUrl = server.url("/v1/chat/completions").toString(),
                modelName = "uao-local-chat",
                apiKey = null,
                requiresApiKey = false,
                type = AiProviderType.LOCAL_SERVER,
                priority = 1,
                setAsDefault = true
            )
            try {
                // 1. API_FIRST calls Mode A SSE
                AIProviderManager.setGlobalConfig(
                    context,
                    AiGlobalConfig(
                        strictOfflineMode = false,
                        preferredMode = AiPreferredMode.API_FIRST.id,
                        allowCrossModeFallback = true
                    )
                )
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "text/event-stream")
                        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Mode A OK\"}}]}\n\ndata: [DONE]\n")
                )
                val chunks = mutableListOf<String>()
                val (text1, prov1) = UaoAiService.streamAdviceRouted(
                    context = context,
                    prompt = "Conseil mastering",
                    capability = AiCapability.DIAGNOSIS
                ) { chunks.add(it) }
                assertEquals("Mode A OK", text1)
                assertEquals(provider.id, prov1)

                // 2. LOCAL_FIRST falls back to Mode A when no GGUF is loaded and cross-mode fallback enabled
                AIProviderManager.setGlobalConfig(
                    context,
                    AiGlobalConfig(
                        strictOfflineMode = false,
                        preferredMode = AiPreferredMode.LOCAL_FIRST.id,
                        allowCrossModeFallback = true
                    )
                )
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "text/event-stream")
                        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Fallback A OK\"}}]}\n\ndata: [DONE]\n")
                )
                val (text2, prov2) = UaoAiService.streamAdviceRouted(
                    context = context,
                    prompt = "Conseil cleaning",
                    capability = AiCapability.DIAGNOSIS
                ) {}
                assertEquals("Fallback A OK", text2)
                assertEquals(provider.id, prov2)

                // 3. OFFLINE_ONLY with cloud endpoint blocked falls back cleanly to UAO offline advisor
                AIProviderManager.setProviderEnabled(context, provider.id, false)
                AIProviderManager.setGlobalConfig(
                    context,
                    AiGlobalConfig(
                        strictOfflineMode = true,
                        preferredMode = AiPreferredMode.OFFLINE_ONLY.id
                    )
                )
                val (text3, prov3) = UaoAiService.streamAdviceRouted(
                    context = context,
                    prompt = "Quel objectif LUFS ?",
                    capability = AiCapability.DIAGNOSIS
                ) {}
                assertTrue(text3.isNotBlank())
                assertEquals(AiProviderId.UAO_SMART_INTELLIGENCE.id, prov3)
            } finally {
                AIProviderManager.deleteCustomProvider(context, provider.id)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `PortableProfileManager exports without secrets validates malformed JSON and roundtrips`() {
        AIProviderManager.storeApiKey(context, "openai", "sk-secret-do-not-export-99999")
        try {
            val prefs = UaoPreferences(
                themeId = "MONOCHROME_OLED",
                darkTheme = true,
                appExperienceTier = "EXPERT",
                ecoPowerMode = true,
                defaultTargetLufs = -13.5f,
                setupCompleted = true,
                setupUserName = "Mahmoud",
                setupStudio = "MFTH Studio"
            )
            val profiles = listOf(
                ArtistProfile(
                    id = 1L,
                    profileName = "Artiste Portable",
                    artistName = "Youssef",
                    studio = "Atlas Lab",
                    isReferencePreset = false
                )
            )
            val presets = listOf(
                PresetEntity(
                    id = 10L,
                    name = "Master Club Custom",
                    moduleId = "master",
                    description = "Custom",
                    parametersJson = """{"targetLufs":-11.0}""",
                    isBuiltIn = false,
                    updatedAt = 12345L
                )
            )

            val json = PortableProfileManager.exportJson(context, prefs, profiles, presets)
            assertFalse("Secret key must never appear in portable export", json.contains("sk-secret-do-not-export-99999"))
            val root = JSONObject(json)
            assertEquals(1, root.getInt("schemaVersion"))
            assertFalse(root.getBoolean("secretsIncluded"))

            val parsed = PortableProfileManager.validateAndParse(json)
            assertTrue(parsed.isSuccess)
            val bundle = parsed.getOrThrow()
            assertEquals("MONOCHROME_OLED", bundle.preferencesJson.getString("themeId"))
            assertTrue(bundle.preferencesJson.getBoolean("ecoPowerMode"))
            assertEquals(1, bundle.artistProfiles.size)
            assertEquals("Artiste Portable", bundle.artistProfiles.first().profileName)
            assertEquals(1, bundle.customPresets.size)
            assertEquals("Master Club Custom", bundle.customPresets.first().name)

            // Reject invalid JSON / missing schemaVersion
            assertTrue(PortableProfileManager.validateAndParse("").isFailure)
            assertTrue(PortableProfileManager.validateAndParse("{invalid").isFailure)
            assertTrue(PortableProfileManager.validateAndParse("""{"preferences":{}}""").isFailure)
        } finally {
            AIProviderManager.clearApiKey(context, "openai")
        }
    }

    @Test
    fun `UaoErrorLogStore logs orders exports redacts and clears entries`() {
        AIProviderManager.storeApiKey(context, "openai", "sk-1234567890abcdef")
        try {
            UaoErrorLogStore.log(context, "AUDIO", "Premier message test")
            UaoErrorLogStore.log(context, "AI_MODE_A", "Echec avec sk-1234567890abcdef", IllegalStateException("boom"))

            val entries = UaoErrorLogStore.readEntries(context)
            assertEquals(2, entries.size)
            assertEquals("AI_MODE_A", entries.first().category)
            assertFalse(entries.first().message.contains("sk-1234567890abcdef"))

            val report = UaoErrorLogStore.exportReport(context)
            assertTrue(report.contains("UAO SYSTEM — JOURNAL INTERNE D'ERREURS"))
            assertTrue(report.contains("Premier message test"))

            UaoErrorLogStore.clear(context)
            assertTrue(UaoErrorLogStore.readEntries(context).isEmpty())
        } finally {
            AIProviderManager.clearApiKey(context, "openai")
        }
    }

    @Test
    fun `SettingsStore persists ecoPowerMode and resets cleanly`() = runBlocking {
        val store = SettingsStore(context)
        store.setEcoPowerMode(true)
        assertTrue(store.preferencesFlow.first().ecoPowerMode)

        store.resetUnifiedDefaults()
        assertFalse(store.preferencesFlow.first().ecoPowerMode)
    }

    @Test
    fun `Wiki AI assistant matcher finds relevant modules and HelpWikiAboutScreen stays free of forbidden strings`() {
        val matches = findMatchingWikiEntries("Comment régler le mastering -14 LUFS et nettoyer les clics ?")
        assertTrue(matches.isNotEmpty())
        val prompt = buildWikiAssistantPrompt("Quel LUFS viser ?", matches)
        assertTrue(prompt.contains("Assistant Wiki", ignoreCase = true))
        assertTrue(prompt.contains("LUFS"))

        val helpFile = File("app/src/main/java/com/example/ui/screens/HelpWikiAboutScreen.kt")
            .takeIf { it.exists() }
            ?: File("src/main/java/com/example/ui/screens/HelpWikiAboutScreen.kt")
        assertTrue(helpFile.exists())
        val contentLower = helpFile.readText().lowercase()
        assertFalse("HelpWikiAboutScreen must not mention firebase", contentLower.contains("firebase"))
    }
}
