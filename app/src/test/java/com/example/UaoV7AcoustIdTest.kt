package com.example.core.external

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.CloudConsentState
import com.example.core.ai.SecureKeyVault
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
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7AcoustIdTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_cloud_consent", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE).edit().clear().commit()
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
    fun acoustIdLookupEnforcesConsentRequiresChromaprintParsesMbidAndRedactsKey() = runBlocking {
        val secretKey = "acoustid-client-key-888"
        SecureKeyVault.storeSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT, secretKey)

        // 1. Blocked without consent
        val blocked = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = "AQAA-FAKE-IN-TEST",
            durationSeconds = 180,
            baseUrl = server.url("/v2").toString()
        )
        assertEquals("blocked_consent", blocked.status)
        assertEquals(0, server.requestCount)

        // 2. Grant consent -> fails clearly if chromaprint missing
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowAudioOrFingerprintUpload = true, allowAcoustIdLookup = true)
        )
        val noFp = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = null,
            durationSeconds = 180,
            baseUrl = server.url("/v2").toString()
        )
        assertEquals("chromaprint_unavailable", noFp.status)

        // 3. Valid MockWebServer lookup parses MBIDs cleanly
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "status": "ok",
                  "results": [
                    {
                      "id": "b62f5a12-9000-4000-8000-abcdef123456",
                      "score": 0.94,
                      "recordings": [
                        {
                          "id": "rec-mbid-1111",
                          "title": "Atlas V7",
                          "artists": [{"id": "art-mbid-2222", "name": "MFTH Studio"}],
                          "releasegroups": [{"id": "rg-mbid-3333", "title": "V7 LP"}]
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val okRes = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = "AQADtNQyRUmRSUKS",
            durationSeconds = 180,
            baseUrl = server.url("/v2").toString()
        )
        assertEquals("ok", okRes.status)
        assertEquals(1, okRes.matches.size)
        assertEquals("b62f5a12-9000-4000-8000-abcdef123456", okRes.matches[0].acoustId)
        assertEquals(0.94, okRes.matches[0].score, 0.001)
        assertEquals("rec-mbid-1111", okRes.matches[0].recordings[0].recordingMbid)
        assertEquals("MFTH Studio", okRes.matches[0].recordings[0].artistName)

        // Consume request and verify HTTP error redacts key
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden for key $secretKey"))
        val errRes = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = "AQADtNQyRUmRSUKS",
            durationSeconds = 180,
            baseUrl = server.url("/v2").toString()
        )
        assertEquals("error", errRes.status)
        assertEquals(403, errRes.httpCode)
        assertFalse(errRes.diagnosticMessage.contains(secretKey))
    }

    @Test
    fun acoustIdHandles429RateLimitAndMalformedJsonGracefully() = runBlocking {
        val secretKey = "acoustid-rate-key-999"
        SecureKeyVault.storeSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT, secretKey)
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowAudioOrFingerprintUpload = true, allowAcoustIdLookup = true)
        )

        server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests for $secretKey"))
        val rateRes = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = "AQADtNQyRUmRSUKS",
            durationSeconds = 120,
            baseUrl = server.url("/v2").toString()
        )
        assertEquals("error", rateRes.status)
        assertEquals(429, rateRes.httpCode)
        assertTrue(rateRes.diagnosticMessage.contains("429"))
        assertFalse(rateRes.diagnosticMessage.contains(secretKey))

        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{not-valid-json"))
        val badJsonRes = AcoustIDClient.lookupByFingerprint(
            context = context,
            chromaprintFingerprint = "AQADtNQyRUmRSUKS",
            durationSeconds = 120,
            baseUrl = server.url("/v2").toString()
        )
        assertEquals("error", badJsonRes.status)
        assertTrue(badJsonRes.diagnosticMessage.contains("Malformed JSON"))
    }
}
