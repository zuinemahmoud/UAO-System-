package com.example.core.watermark

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.SecureKeyVault
import com.example.core.audio.WavCodec
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import org.junit.After
import org.junit.Assert.*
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
class UaoV7WatermarkEngineTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_secure_vault_enc", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_watermark_audit", Context.MODE_PRIVATE).edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = key
        })
        workDir = File(context.cacheDir, "v7_wm_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun teardown() {
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun embedsVerifiesAndTestsRobustnessWithoutLeakingKeystoreSecret() {
        val customSecret = "wm-super-secret-do-not-leak-999"
        assertTrue(SecureKeyVault.storeSecret(context, AIProviderManager.WATERMARK_SECRET_SLOT, customSecret))

        val src = File(workDir, "master.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, 48000, 3.0, 2, 24)
        val shaSrc = PathSecurity.sha256(src)

        val protId = WatermarkEngine.buildProtectionId("MFTH Studio", shaSrc)
        val spec = WatermarkProtectionSpec(
            protectionId = protId,
            ownerLabel = "MFTH Studio",
            mfthProfileId = "mfth-studio-reference",
            trackIdentifier = shaSrc.take(16),
            strengthDb = -20.0
        )

        val dst = File(workDir, "master_wm.wav")
        val outcome = WatermarkEngine.embedAndVerifyWav(
            context = context,
            sourceWav = src,
            outputWav = dst,
            spec = spec,
            tempDir = File(workDir, "tmp"),
            runRobustnessSuite = true
        )

        assertTrue(outcome.sourceFileIntact)
        assertEquals(shaSrc, PathSecurity.sha256(src))
        assertTrue(outcome.postEmbedVerified)
        assertTrue(outcome.detectResult.detected)
        assertTrue(outcome.robustnessChecks.size >= 4)
        val gainCheck = outcome.robustnessChecks.firstOrNull { it.scenario == "gain_attenuation_-3dB" }
        val flacCheck = outcome.robustnessChecks.firstOrNull { it.scenario == "flac_reencode_roundtrip" }
        val opusCheck = outcome.robustnessChecks.firstOrNull { it.scenario == "ogg_opus_roundtrip" }
        val mp3Check = outcome.robustnessChecks.firstOrNull { it.scenario == "mp3_reencode_192kbps" }

        assertNotNull(gainCheck); assertTrue(gainCheck!!.executed && gainCheck.detected)
        assertNotNull(flacCheck); assertTrue(flacCheck!!.executed && flacCheck.detected)
        assertNotNull(opusCheck); assertTrue("OGG/Opus round-trip must execute via pure-Kotlin codec", opusCheck!!.executed)
        assertNotNull(mp3Check)
        if (mp3Check!!.executed) {
            assertTrue("Executed MP3 check must carry real diagnostic notes", mp3Check.notes.isNotBlank())
        } else {
            assertTrue("Skipped MP3 decode on JVM must explain MediaCodec unavailability honestly", mp3Check.notes.contains("MediaCodec"))
        }

        // Verify wrong owner / wrong spec fails detection
        val wrongDet = WatermarkEngine.detectProtectedWav(
            context,
            dst,
            spec.copy(ownerLabel = "Unauthorized Third Party")
        )
        assertFalse(wrongDet.detected)

        // Verify Keystore secret NEVER appears in audit log or diagnostic text
        val auditRaw = context.getSharedPreferences("uao_v7_watermark_audit", Context.MODE_PRIVATE)
            .getString("audit_json", "")!!
        assertFalse(auditRaw.contains(customSecret))
        assertFalse(outcome.auditMessage.contains(customSecret))
        assertFalse(outcome.detectResult.details.contains(customSecret))
    }
}
