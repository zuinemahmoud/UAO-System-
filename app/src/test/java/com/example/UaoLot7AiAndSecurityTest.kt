package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.SecureKeyVault
import com.example.core.runtime.DynamicHardwareProfile
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.PerformanceMode
import com.example.core.runtime.RamTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * LOT 7 — Verification suite for AI safety, Keystore vault encryption/redaction,
 * zero Firebase/Gemini SDK dependencies, and Galaxy A05s (4 GB RAM) hardware adaptation.
 */
@RunWith(RobolectricTestRunner::class)
class UaoLot7AiAndSecurityTest {

    private lateinit var context: Context
    private lateinit var testKey: SecretKey

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        testKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = testKey
        })
    }

    @After
    fun tearDown() {
        SecureKeyVault.clearSecret(context, "lot7_test_key")
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun gradleFiles_containZeroFirebaseOrGeminiSdkDependencies() {
        val candidates = listOf(
            "build.gradle.kts",
            "app/build.gradle.kts",
            "gradle/libs.versions.toml",
            "../build.gradle.kts",
            "../gradle/libs.versions.toml"
        ).map(::File).filter { it.exists() }
        assertTrue("Expected at least one Gradle file to inspect", candidates.isNotEmpty())
        for (file in candidates) {
            val content = file.readText().lowercase()
            assertFalse("Firebase reference found in ${file.path}", content.contains("com.google.firebase"))
            assertFalse("Gemini SDK reference found in ${file.path}", content.contains("com.google.ai.client.generativeai"))
        }
    }

    @Test
    fun secureKeyVault_encryptsRotatesClearsAndRedactsSecrets() {
        val raw = "sk-test-secret-9876543210-abcdef"
        assertTrue(SecureKeyVault.storeSecret(context, "lot7_test_key", raw))
        assertTrue(SecureKeyVault.hasSecret(context, "lot7_test_key"))

        // Stored SharedPreferences value must NOT be plaintext
        val rawPref = context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE)
            .getString("lot7_test_key", "")
            .orEmpty()
        assertFalse("Secret must be encrypted, never stored in plaintext", rawPref.contains(raw))
        assertEquals(raw, SecureKeyVault.readSecret(context, "lot7_test_key"))
        assertTrue(SecureKeyVault.maskedPreview(context, "lot7_test_key").contains("••••"))

        val rotated = "sk-rotated-key-000011112222"
        assertTrue(SecureKeyVault.rotateSecret(context, "lot7_test_key", rotated))
        assertEquals(rotated, SecureKeyVault.readSecret(context, "lot7_test_key"))

        val redacted = SecureKeyVault.redactSecrets(
            "Auth header: Bearer eyJhbGciOiJIUzI1NiJ9.payload and $rotated",
            listOf(rotated)
        )
        assertFalse(redacted.contains(rotated))
        assertTrue(redacted.contains("[REDACTED_KEY]"))

        SecureKeyVault.clearSecret(context, "lot7_test_key")
        assertFalse(SecureKeyVault.hasSecret(context, "lot7_test_key"))
        assertNull(SecureKeyVault.readSecret(context, "lot7_test_key"))
    }

    @Test
    fun hardwareAdaptation_appliesSafeLimitsFor2GbAndGalaxyA05s4Gb() {
        val profile2Gb = DynamicHardwareProfile(
            totalRamMb = 2048L,
            availableRamMb = 768L,
            cpuCores = 4,
            primaryAbi = "arm64-v8a",
            ramTier = RamTier.TIER_2GB,
            recommendedMode = PerformanceMode.ECO_2GB,
            maxModelSizeBytes = 1024L * 1024L * 1024L,
            maxConcurrentThreads = 2,
            allowGpuOffload = false
        )
        val eco = HardwareAdaptationEngine.resolveDspConfig(profile2Gb)
        assertEquals(512, eco.chunkFrames)
        assertEquals(1, eco.parallelWorkers)
        assertFalse(eco.allowGpuOffload)
        assertTrue(eco.unloadIdleModels)

        val profile4Gb = DynamicHardwareProfile(
            totalRamMb = 4096L,
            availableRamMb = 1800L,
            cpuCores = 8,
            primaryAbi = "arm64-v8a",
            ramTier = RamTier.TIER_4GB,
            recommendedMode = PerformanceMode.BALANCED_4GB,
            maxModelSizeBytes = 2048L * 1024L * 1024L,
            maxConcurrentThreads = 4,
            allowGpuOffload = true
        )
        val bal = HardwareAdaptationEngine.resolveDspConfig(profile4Gb)
        assertEquals(1024, bal.chunkFrames)
        assertEquals(2, bal.parallelWorkers)
        assertTrue(bal.unloadIdleModels)
        assertTrue(bal.maxModelPeakRamMb <= 2048L)
    }
}
