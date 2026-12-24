package com.example.core.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7MultiAiTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_ai_providers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_cloud_consent", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_meta", Context.MODE_PRIVATE).edit().clear().commit()

        val testAesKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = testAesKey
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
    fun keystoreVaultEncryptsRotatesMasksAndRedactsSecrets() {
        val raw = "sk-test-secret-alpha-987654321"
        assertTrue(SecureKeyVault.storeSecret(context, "openai", raw))
        assertTrue(SecureKeyVault.hasSecret(context, "openai"))
        assertEquals(raw, SecureKeyVault.readSecret(context, "openai"))

        val storedCipher = context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE)
            .getString("openai", "")!!
        assertFalse("Ciphertext must not contain plaintext API key", storedCipher.contains(raw))
        assertEquals("sk-••••321", SecureKeyVault.maskedPreview(context, "openai"))

        val rotated = "sk-rotated-beta-11223344"
        assertTrue(SecureKeyVault.rotateSecret(context, "openai", rotated))
        assertEquals(rotated, SecureKeyVault.readSecret(context, "openai"))

        val redacted = SecureKeyVault.redactSecrets("Auth failed using $rotated on endpoint", listOf(rotated))
        assertFalse(redacted.contains(rotated))
        assertTrue(redacted.contains("[REDACTED_KEY]"))

        SecureKeyVault.clearSecret(context, "openai")
        assertFalse(SecureKeyVault.hasSecret(context, "openai"))
        assertEquals("Not configured", SecureKeyVault.maskedPreview(context, "openai"))
    }

    @Test
    fun customProvidersPersistConfigWithoutExposingKeysInJson() {
        val created = AIProviderManager.createCustomProvider(
            context = context,
            displayName = "DeepSeek Staging",
            endpointUrl = server.url("/v1/chat/completions").toString(),
            modelName = "deepseek-chat",
            apiKey = "ds-secret-key-xyz-999",
            type = AiProviderType.DEEPSEEK,
            priority = 2
        )
        val reloaded = AIProviderManager.getProvider(context, created.id)
        assertNotNull(reloaded)
        assertEquals("DeepSeek Staging", reloaded!!.displayName)
        assertEquals("ds-secret-key-xyz-999", AIProviderManager.readApiKey(context, reloaded))

        val rawConfigJson = context.getSharedPreferences("uao_v7_ai_providers", Context.MODE_PRIVATE)
            .getString("providers_json", "")!!
        assertFalse("Provider metadata JSON must NEVER contain API keys", rawConfigJson.contains("ds-secret-key-xyz-999"))
    }

    @Test
    fun httpClientTestsOpenAiAndAnthropicAndDiagnosticsMaskSecrets() = runBlocking {
        val openAiKey = "sk-live-secret-abcdef1234"
        val openAiUrl = server.url("/v1/chat/completions").toString()
        val profile = AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "openai",
                displayName = "OpenAI",
                type = AiProviderType.OPENAI,
                endpointUrl = openAiUrl,
                modelName = "gpt-4o-mini",
                enabled = true,
                isDefault = true,
                priority = 1
            ),
            newApiKey = openAiKey
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"model":"gpt-4o-mini-2026","choices":[{"message":{"content":"OK - studio ready"}}]}""")
        )
        val okRes = MultiAiHttpClient.testConnection(context, profile)
        assertTrue(okRes.ok)
        assertEquals(200, okRes.statusCode)
        assertEquals("gpt-4o-mini-2026", okRes.modelReported)
        val recordedReq = server.takeRequest()
        assertEquals("Bearer $openAiKey", recordedReq.getHeader("Authorization"))

        // Verify 401 unauthorized redacts secret if echoed back by broken proxy
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":"Invalid key $openAiKey"}""")
        )
        val failRes = MultiAiHttpClient.testConnection(context, profile)
        assertFalse(failRes.ok)
        assertEquals(401, failRes.statusCode)
        assertEquals(AiFailureKind.AUTH_FAILED, failRes.failureKind)
        assertFalse(failRes.diagnosticMessage.contains(openAiKey))
        server.takeRequest() // consume 401 request from queue

        // Verify Anthropic protocol headers and response parsing
        val anthropicKey = "sk-ant-99887766"
        val antProfile = AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "anthropic",
                displayName = "Anthropic Claude",
                type = AiProviderType.ANTHROPIC,
                endpointUrl = server.url("/v1/messages").toString(),
                modelName = "claude-3-5-sonnet-latest",
                enabled = true,
                priority = 2
            ),
            newApiKey = anthropicKey
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"model":"claude-3-5-sonnet","content":[{"type":"text","text":"Mastering looks balanced."}]}""")
        )
        val antResp = MultiAiHttpClient.completeText(context, antProfile, "sys", "analyze metrics")
        assertEquals("Mastering looks balanced.", antResp.text)
        val antReq = server.takeRequest()
        assertEquals(anthropicKey, antReq.getHeader("x-api-key"))
        assertEquals("2023-06-01", antReq.getHeader("anthropic-version"))
    }

    @Test
    fun fallbackManagerHandles429TimeoutAndCyclicAntiLoopBillingProtection() = runBlocking {

        val primary = AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "custom_primary",
                displayName = "Primary AI",
                type = AiProviderType.OPENAI,
                endpointUrl = server.url("/primary").toString(),
                modelName = "m1",
                priority = 1,
                timeoutMs = 1_000L,
                quotaLimitRequests = 10,
                enabled = true,
                isDefault = true,
                fallbackProviderId = "custom_secondary"
            ),
            newApiKey = "sk-primary-1234"
        )
        AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "custom_secondary",
                displayName = "Secondary AI",
                type = AiProviderType.DEEPSEEK,
                endpointUrl = server.url("/secondary").toString(),
                modelName = "m2",
                priority = 2,
                timeoutMs = 1_000L,
                quotaLimitRequests = 10,
                enabled = true,
                isDefault = false,
                fallbackProviderId = primary.id // Intentional cycle A -> B -> A!
            ),
            newApiKey = "sk-secondary-5678"
        )

        // Primary returns HTTP 429 rate limit, secondary succeeds!
        server.enqueue(MockResponse().setResponseCode(429).setBody("Rate limit"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"model":"m2","choices":[{"message":{"content":"Fallback reply ok"}}]}"""))

        val shortClient = OkHttpClient.Builder()
            .connectTimeout(1, TimeUnit.SECONDS)
            .readTimeout(1, TimeUnit.SECONDS)
            .build()

        val result = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "planning",
            capability = AiCapability.PLANNING,
            systemPrompt = "sys",
            userPrompt = "plan audio",
            maxProviderAttempts = 4,
            invoker = AIFallbackManager.invokerWithClient(shortClient)
        )

        assertTrue(result.succeeded)
        assertEquals("custom_secondary", result.response?.providerId)
        assertEquals("Fallback reply ok", result.response?.text)
        assertEquals(2, result.attempts.size)
        assertEquals(AiFailureKind.RATE_LIMITED, result.attempts[0].failureKind)
        assertTrue(result.attempts[1].success)

        // Now verify both failing -> cyclic fallback must stop at 2 attempts (never loop back to primary)
        server.enqueue(MockResponse().setResponseCode(503).setBody("Down"))
        server.enqueue(MockResponse().setBody("Still hanging").setHeadersDelay(1500, TimeUnit.MILLISECONDS))
        val failAll = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "planning",
            capability = AiCapability.PLANNING,
            systemPrompt = "sys",
            userPrompt = "plan audio",
            maxProviderAttempts = 4,
            invoker = AIFallbackManager.invokerWithClient(shortClient)
        )
        assertFalse(failAll.succeeded)
        assertEquals(2, failAll.attempts.size)
        assertEquals(AiFailureKind.SERVER_ERROR, failAll.attempts[0].failureKind)
        assertEquals(AiFailureKind.TIMEOUT, failAll.attempts[1].failureKind)
    }

    @Test
    fun routerClassifiesDspOfflineAndEnforcesPrivateAudioCloudConsent() = runBlocking {
        val dspRoute = AIRouter.routeOperation(context, "master_dsp")
        assertEquals(RoutingTargetKind.LOCAL_DETERMINISTIC_DSP, dspRoute.kind)
        assertTrue(dspRoute.candidateProviders.isEmpty())

        // Default consent denies sending private audio/fingerprints to cloud providers
        val blocked = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "ai_audio_analysis",
            capability = AiCapability.DIAGNOSIS,
            systemPrompt = "sys",
            userPrompt = "inspect private audio",
            includesPrivateAudioOrFingerprint = true
        )
        assertFalse(blocked.succeeded)
        assertTrue(blocked.blockedByConsent)

        // Configure an enabled external cloud provider to test explicit consent gate
        AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "openai",
                displayName = "OpenAI",
                type = AiProviderType.OPENAI,
                endpointUrl = server.url("/v1/chat/completions").toString(),
                modelName = "gpt-4o-mini",
                enabled = true,
                isDefault = true,
                priority = 1
            ),
            newApiKey = "sk-consent-test-123"
        )

        // Grant explicit consent -> unblocked route
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowExternalAiTextMetrics = true, allowAudioOrFingerprintUpload = true)
        )
        val allowedRoute = AIRouter.routeOperation(
            context = context,
            taskKind = "ai_audio_analysis",
            capability = AiCapability.DIAGNOSIS,
            includesPrivateAudioOrFingerprint = true
        )
        assertEquals(RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT, allowedRoute.kind)
        assertFalse(allowedRoute.candidateProviders.isEmpty())
    }

    @Test
    fun idempotencyKeyPreventsDuplicateBillingAndUsageSurvivesDefaultProviderSwitch() = runBlocking {
        AIFallbackManager.clearIdempotencyCache()

        val p1 = AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "custom_idem_a",
                displayName = "Idem A",
                type = AiProviderType.OPENAI,
                endpointUrl = server.url("/idem_a").toString(),
                modelName = "m-a",
                priority = 1,
                enabled = true,
                isDefault = true
            ),
            newApiKey = "sk-idem-a"
        )
        val p2 = AIProviderManager.saveProvider(
            context,
            AiProviderProfile(
                id = "custom_idem_b",
                displayName = "Idem B",
                type = AiProviderType.DEEPSEEK,
                endpointUrl = server.url("/idem_b").toString(),
                modelName = "m-b",
                priority = 2,
                enabled = true,
                isDefault = false
            ),
            newApiKey = "sk-idem-b"
        )

        assertTrue(AIProviderManager.setFallbackProvider(context, p1.id, p2.id))
        assertFalse(AIProviderManager.setFallbackProvider(context, p1.id, p1.id))
        assertTrue(AIProviderManager.setFallbackProvider(context, p2.id, p1.id))
        assertTrue(AIProviderManager.detectFallbackCycle(AIProviderManager.listProviders(context), p1.id))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"model":"m-a","choices":[{"message":{"content":"Once only"}}]}"""))
        val key = "req-idem-001"
        val first = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "advice",
            capability = AiCapability.DIAGNOSIS,
            systemPrompt = "sys",
            userPrompt = "prompt",
            idempotencyKey = key
        )
        val second = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "advice",
            capability = AiCapability.DIAGNOSIS,
            systemPrompt = "sys",
            userPrompt = "prompt",
            idempotencyKey = key
        )

        assertTrue(first.succeeded)
        assertTrue(second.succeeded)
        assertEquals("Once only", second.response?.text)
        assertEquals("HTTP server must be hit ONLY ONCE for same idempotency key", 1, server.requestCount)
        assertTrue(second.fallbackSummary.contains("Idempotent cache hit"))

        // Switch default provider -> previous session usage counter must persist
        val beforeSwitch = AIProviderManager.getProvider(context, p1.id)!!.usageRequests
        AIProviderManager.setDefaultProvider(context, p2.id)
        val afterSwitch = AIProviderManager.getProvider(context, p1.id)!!.usageRequests
        assertEquals(beforeSwitch, afterSwitch)
        assertTrue(AIProviderManager.getProvider(context, p2.id)!!.isDefault)
    }
}
