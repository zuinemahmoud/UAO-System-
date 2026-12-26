package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIFallbackManager
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AIRouter
import com.example.core.ai.AiCapability
import com.example.core.ai.AiCompletionResponse
import com.example.core.ai.AiGlobalConfig
import com.example.core.ai.AiProviderProfile
import com.example.core.ai.AiProviderType
import com.example.core.ai.CloudConsentState
import com.example.core.ai.MultiAiHttpClient
import com.example.core.ai.NetworkPurpose
import com.example.core.ai.PrivacyNetworkGuard
import com.example.core.ai.RoutingTargetKind
import com.example.core.ai.SecureKeyVault
import com.example.core.ai.runCatchingCancellable
import com.example.core.external.AcoustIDClient
import com.example.core.external.MusicBrainzClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase1SecurityOfflineCancellationTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var secondaryServer: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_ai_providers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_cloud_consent", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_meta", Context.MODE_PRIVATE).edit().clear().commit()
        AIFallbackManager.clearIdempotencyCache()
        AIFallbackManager.resetCircuitBreaker()

        val testAesKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = testAesKey
        })
        server = MockWebServer()
        server.start()
        secondaryServer = MockWebServer()
        secondaryServer.start()
    }

    @After
    fun teardown() {
        SecureKeyVault.setKeyProviderForTesting(null)
        AIFallbackManager.clearIdempotencyCache()
        AIFallbackManager.resetCircuitBreaker()
        server.shutdown()
        secondaryServer.shutdown()
    }

    @Test
    fun loopbackAndPrivateLanParsingRejectsSpoofedAndUnsafeUrls() {
        assertTrue(PrivacyNetworkGuard.isStrictlyLoopbackHost("http://127.0.0.1:8080/v1/chat/completions"))
        assertTrue(PrivacyNetworkGuard.isStrictlyLoopbackHost("http://localhost:11434/api/tags"))
        assertTrue(PrivacyNetworkGuard.isStrictlyLoopbackHost("http://[::1]:8080/v1/models"))

        assertFalse(PrivacyNetworkGuard.isStrictlyLoopbackHost("http://localhost.attacker.com/v1/models"))
        assertFalse(PrivacyNetworkGuard.isStrictlyLoopbackHost("http://127.0.0.1.nip.io/v1/models"))
        assertFalse(PrivacyNetworkGuard.isStrictlyLoopbackHost("http://localhost@evil.example.com/v1/models"))
        assertFalse(PrivacyNetworkGuard.isStrictlyLoopbackHost("file:///etc/passwd"))

        assertTrue(PrivacyNetworkGuard.isPrivateLanHost("http://192.168.1.42:8080/v1/chat/completions"))
        assertTrue(PrivacyNetworkGuard.isPrivateLanHost("http://10.0.0.5:11434/v1/models"))
        assertTrue(PrivacyNetworkGuard.isPrivateLanHost("http://172.16.4.8:8000/v1/models"))
        assertFalse(PrivacyNetworkGuard.isPrivateLanHost("http://172.32.0.1:8000/v1/models"))
        assertFalse(PrivacyNetworkGuard.isPrivateLanHost("https://api.openai.com/v1/chat/completions"))
    }

    @Test
    fun localServerTypePointingToExternalHostIsBlockedInOfflineModeAndTreatedAsPaid() {
        val spoofed = AiProviderProfile(
            id = "spoofed_local",
            displayName = "Spoofed Local",
            type = AiProviderType.LOCAL_SERVER,
            endpointUrl = "https://evil.example.com/v1/chat/completions",
            modelName = "fake-local",
            enabled = true,
            requiresApiKey = false,
            priority = 1
        )
        AIProviderManager.saveProvider(context, spoofed)
        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = true, allowLanEndpoints = false, useLoadedLocalGgufFirst = true)
        )
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowExternalAiTextMetrics = true, allowAudioOrFingerprintUpload = true)
        )

        assertTrue(
            "LOCAL_SERVER pointing to external host must not be exempt as local",
            AIProviderManager.isPaidProvider(spoofed.copy(requiresApiKey = true))
        )
        assertFalse(AIRouter.isLocalEndpoint(spoofed.endpointUrl))

        val decision = AIRouter.routeOperation(context, taskKind = "chat", capability = AiCapability.TEXT_CHAT)
        assertEquals(RoutingTargetKind.BLOCKED_MISSING_CONSENT, decision.kind)
        assertTrue(decision.candidateProviders.isEmpty())

        val guard = PrivacyNetworkGuard.evaluateRequest(context, spoofed.endpointUrl, NetworkPurpose.AI_TEXT_METRICS)
        assertFalse(guard.allowed)
    }

    @Test
    fun defaultConsentIsOptInFalseAndBlocksExternalMetrics() {
        val consent = AIProviderManager.getConsentState(context)
        assertFalse("External AI text/metrics consent must default to opt-in false", consent.allowExternalAiTextMetrics)
        assertFalse(consent.allowAudioOrFingerprintUpload)
        assertFalse(consent.allowAcoustIdLookup)
        assertFalse(consent.allowMusicBrainzLookup)
    }

    @Test
    fun lanEndpointRespectsAllowLanEndpointsToggleInStrictOfflineMode() {
        val lanUrl = "http://192.168.1.50:11434/v1/chat/completions"
        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = true, allowLanEndpoints = false)
        )
        assertFalse(PrivacyNetworkGuard.evaluateRequest(context, lanUrl, NetworkPurpose.AI_TEXT_METRICS).allowed)

        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = true, allowLanEndpoints = true)
        )
        assertTrue(PrivacyNetworkGuard.evaluateRequest(context, lanUrl, NetworkPurpose.AI_TEXT_METRICS).allowed)
    }

    @Test
    fun idempotencyCacheDoesNotBypassRevokedConsentOrStrictOfflineMode() = runBlocking {
        val remoteProvider = AiProviderProfile(
            id = "remote_ai",
            displayName = "Remote Test",
            type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.example-audio.invalid/v1/chat/completions",
            modelName = "test-model",
            enabled = true,
            requiresApiKey = false,
            priority = 1
        )
        AIProviderManager.saveProvider(context, remoteProvider)
        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = false, useLoadedLocalGgufFirst = false)
        )
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowExternalAiTextMetrics = true)
        )

        var invocationCount = 0
        val fakeInvoker = AIFallbackManager.AiProviderInvoker { _, provider, _, _ ->
            invocationCount++
            AiCompletionResponse(provider.id, provider.displayName, provider.modelName, "OK", 10L, 200)
        }

        val first = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "mastering_advice",
            capability = AiCapability.MASTERING_ADVICE,
            systemPrompt = "sys",
            userPrompt = "metrics",
            idempotencyKey = "job-123",
            invoker = fakeInvoker
        )
        assertTrue(first.succeeded)
        assertEquals(1, invocationCount)

        // Switching to strict offline mode must NOT serve the cached remote answer.
        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = true, useLoadedLocalGgufFirst = false)
        )
        val offlineAttempt = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "mastering_advice",
            capability = AiCapability.MASTERING_ADVICE,
            systemPrompt = "sys",
            userPrompt = "metrics",
            idempotencyKey = "job-123",
            invoker = fakeInvoker
        )
        assertFalse(offlineAttempt.succeeded)
        assertEquals(1, invocationCount)

        // Disabling offline mode but revoking consent must still block cached remote answer.
        AIProviderManager.setGlobalConfig(
            context,
            AiGlobalConfig(strictOfflineMode = false, useLoadedLocalGgufFirst = false)
        )
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowExternalAiTextMetrics = false)
        )
        val revokedAttempt = AIFallbackManager.executeWithFallback(
            context = context,
            taskKind = "mastering_advice",
            capability = AiCapability.MASTERING_ADVICE,
            systemPrompt = "sys",
            userPrompt = "metrics",
            idempotencyKey = "job-123",
            invoker = fakeInvoker
        )
        assertFalse(revokedAttempt.succeeded)
        assertTrue(revokedAttempt.blockedByConsent)
        assertEquals(1, invocationCount)
    }

    @Test
    fun httpRedirectsAndCleartextApiKeysAreBlocked() = runBlocking {
        // 1) Redirect blocking on discoverModels (no request may reach secondaryServer)
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", secondaryServer.url("/v1/models").toString())
        )
        secondaryServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"id":"leaked-model"}]}""")
        )
        val discoveryRes = MultiAiHttpClient.discoverModels(
            endpointUrl = server.url("/v1/chat/completions").toString(),
            apiKey = "sk-test-123",
            baseClient = OkHttpClient.Builder().followRedirects(true).build(),
            context = context
        )
        assertFalse("HTTP 302 redirect must be rejected", discoveryRes.ok)
        assertEquals(302, discoveryRes.statusCode)
        assertEquals("Secondary server must never receive redirected request", 0, secondaryServer.requestCount)

        // 2) Cleartext API key on non-loopback HTTP must be blocked before opening a socket
        AIProviderManager.setGlobalConfig(context, AiGlobalConfig(strictOfflineMode = false, allowLanEndpoints = true))
        AIProviderManager.setConsentState(context, CloudConsentState(allowExternalAiTextMetrics = true))
        val cleartextRes = MultiAiHttpClient.discoverModels(
            endpointUrl = "http://192.168.1.99:8080/v1/chat/completions",
            apiKey = "sk-secret-cleartext",
            context = context
        )
        assertFalse(cleartextRes.ok)
        assertTrue(cleartextRes.diagnosticMessage.contains("HTTP non chiffré", ignoreCase = true))
    }

    @Test
    fun externalLookupClientsRespectStrictOfflineEvenWithConsentOverride() = runBlocking {
        AIProviderManager.setGlobalConfig(context, AiGlobalConfig(strictOfflineMode = true, allowLanEndpoints = false))
        SecureKeyVault.storeSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT, "acoustid-test-key")

        val lookupRes = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = "AQADt...",
            durationSeconds = 180,
            explicitConsentOverride = true,
            baseUrl = "https://api.acoustid.org/v2"
        )
        assertEquals("blocked_consent", lookupRes.status)

        val statusRes = AcoustIDClient.checkSubmissionStatus(
            context = context,
            submissionId = "42",
            explicitConsentOverride = true,
            baseUrl = "https://api.acoustid.org/v2"
        )
        assertEquals("blocked_consent", statusRes.status)

        val mbRes = MusicBrainzClient.searchRecordings(
            context = context,
            title = "Test Track",
            explicitConsentOverride = true,
            baseUrl = "https://musicbrainz.org/ws/2"
        )
        assertFalse(mbRes.ok)
    }

    @Test
    fun cancellationExceptionPropagatesWithoutFallbackToCloudProvider() = runBlocking {
        // Verify runCatchingCancellable rethrows CancellationException
        var caughtCancel = false
        try {
            runCatchingCancellable { throw CancellationException("User cancelled") }
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)

        // Verify AIFallbackManager stops immediately and NEVER invokes secondary provider on CancellationException
        val p1 = AiProviderProfile(
            id = "p1_primary",
            displayName = "Primary",
            type = AiProviderType.LOCAL_SERVER,
            endpointUrl = server.url("/v1/chat/completions").toString(),
            modelName = "m1",
            enabled = true,
            requiresApiKey = false,
            priority = 1
        )
        val p2 = AiProviderProfile(
            id = "p2_fallback",
            displayName = "Cloud Fallback",
            type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://cloud.example.invalid/v1/chat/completions",
            modelName = "m2",
            enabled = true,
            requiresApiKey = false,
            priority = 2
        )
        AIProviderManager.saveProvider(context, p1)
        AIProviderManager.saveProvider(context, p2)
        AIProviderManager.setGlobalConfig(context, AiGlobalConfig(strictOfflineMode = false, useLoadedLocalGgufFirst = true))
        AIProviderManager.setConsentState(context, CloudConsentState(allowExternalAiTextMetrics = true))

        val invoked = mutableListOf<String>()
        val cancelInvoker = AIFallbackManager.AiProviderInvoker { _, provider, _, _ ->
            invoked.add(provider.id)
            throw CancellationException("Cancelled mid-flight")
        }

        var fallbackPropagatedCancel = false
        try {
            AIFallbackManager.executeWithFallback(
                context = context,
                taskKind = "chat",
                capability = AiCapability.TEXT_CHAT,
                systemPrompt = "sys",
                userPrompt = "hello",
                invoker = cancelInvoker
            )
        } catch (_: CancellationException) {
            fallbackPropagatedCancel = true
        }
        assertTrue("CancellationException must propagate", fallbackPropagatedCancel)
        assertEquals("Secondary cloud provider must never be called after cancellation", listOf("p1_primary"), invoked)
    }

    @Test
    fun xmlSecurityAndBackupExclusionRulesArePresent() {
        val projectRoot = generateSequence(File(".").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "app/src/main/res/xml/network_security_config.xml").exists() }
        assertNotNull("Could not locate app/src/main/res/xml directory", projectRoot)
        val xmlDir = File(projectRoot!!, "app/src/main/res/xml")

        val netSec = File(xmlDir, "network_security_config.xml").readText()
        assertTrue(netSec.contains("""cleartextTrafficPermitted="false""""))
        assertTrue(netSec.contains("127.0.0.1"))
        assertTrue(netSec.contains("localhost"))

        val backupRules = File(xmlDir, "backup_rules.xml").readText()
        val dataExtraction = File(xmlDir, "data_extraction_rules.xml").readText()
        val requiredExclusions = listOf(
            "uao_secure_vault_enc.xml",
            "uao_secure_vault_meta.xml",
            "uao_v7_ai_providers.xml",
            "uao_v7_cloud_consent.xml",
            "uao_v7_watermark_audit.xml",
            "uao_llm_center_config.xml"
        )
        requiredExclusions.forEach { fileName ->
            assertTrue("backup_rules.xml must exclude $fileName", backupRules.contains(fileName))
            assertTrue("data_extraction_rules.xml must exclude $fileName", dataExtraction.contains(fileName))
        }
    }
}
