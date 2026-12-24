package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderId
import com.example.core.ai.AiUsageTracker
import com.example.core.ai.SecureKeyVault
import com.example.core.audio.WavCodec
import com.example.core.batch.BatchExecutionManager
import com.example.core.dsp.MfthReferenceChain
import com.example.core.models.BatchItemStatus
import com.example.core.models.BatchQueueItem
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.models.SyntheticSignalType
import com.example.core.models.WatermarkLayer
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import kotlin.io.path.createTempDirectory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhases5To9Test {

    @Test
    fun masterParamsDefaultsUniversalAndMfthChainPassesQa() {
        assertFalse("MFTH protected chain must remain opt-in", MasterParams().useMfthReferenceChain)
        assertEquals(
            "highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true",
            MfthReferenceChain.FFMPEG_FILTER_STRING
        )
        val dir = createTempDirectory("uao_p5_mfth").toFile()
        try {
            val src = File(dir, "source.wav")
            val mid = File(dir, "mid.wav")
            val out = File(dir, "master_mfth.wav")
            WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 1.5)
            val hashBefore = PathSecurity.sha256(src)

            val stats = MfthReferenceChain.processWav(src, mid, out, chunkFrames = 1024, outputBitDepth = 24, isCancelled = { false })
            assertTrue(stats.appliedGainDb.isFinite())

            val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, out, expectedChannels = 2)
            assertTrue("Expected source integrity OK", qa.sourceIntegrityOk)
            assertTrue("Expected QA pass: ${qa.errors}", qa.passed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun audioQualityVerifierDetectsSourceDriftAndCorruptOutput() {
        val dir = createTempDirectory("uao_p5_qa").toFile()
        try {
            val src = File(dir, "src.wav")
            val badOut = File(dir, "bad.wav")
            WavCodec.generateSyntheticWav(src, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 44100, durationSeconds = 1.0)
            badOut.writeBytes(byteArrayOf(0x01, 0x02, 0x03))

            val qa = AudioQualityVerifier.verifyWavOutput(src, "deadbeef_wrong_hash", badOut)
            assertFalse(qa.sourceIntegrityOk)
            assertFalse(qa.passed)
            assertTrue(qa.errors.isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun batchExecutionManagerRoundTripsAndClearsCheckpoint() {
        val dir = createTempDirectory("uao_p8_batch").toFile()
        try {
            val items = listOf(
                BatchQueueItem(trackId = 1L, displayName = "a.wav", status = BatchItemStatus.COMPLETED, progress = 1f, outputPath = "/tmp/a_out.wav", message = "OK"),
                BatchQueueItem(trackId = 2L, displayName = "b.wav", status = BatchItemStatus.PENDING, progress = 0f, message = "Waiting")
            )
            BatchExecutionManager.saveCheckpoint(dir, ModuleType.MASTER, items)
            val loaded = BatchExecutionManager.loadCheckpoint(dir)
            assertNotNull(loaded)
            assertEquals(ModuleType.MASTER, loaded!!.module)
            assertEquals(2, loaded.items.size)
            assertEquals(BatchItemStatus.COMPLETED, loaded.items[0].status)
            assertEquals("/tmp/a_out.wav", loaded.items[0].outputPath)
            assertEquals(BatchItemStatus.PENDING, loaded.items[1].status)

            BatchExecutionManager.clearCheckpoint(dir)
            assertNull(BatchExecutionManager.loadCheckpoint(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aiProviderRegistryUsageTrackerAndKeyMaskingWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(AiProviderId.UAO_SMART_INTELLIGENCE.requiresUserKey)
        assertTrue(AiProviderId.UAO_SMART_INTELLIGENCE.isLiveAdapter)
        assertTrue(AiProviderId.OPENAI.requiresUserKey)
        assertTrue(AiProviderId.OPENAI.isLiveAdapter)

        assertEquals("Not configured", SecureKeyVault.maskKey(""))
        assertEquals("••••••", SecureKeyVault.maskKey("123456"))
        assertEquals("sk-••••xyz", SecureKeyVault.maskKey("sk-123456789xyz"))

        AiUsageTracker.reset(context)
        AiUsageTracker.record(context, AiProviderId.UAO_SMART_INTELLIGENCE.id, 120, 480)
        AiUsageTracker.record(context, AiProviderId.UAO_SMART_INTELLIGENCE.id, 80, 220)
        val snap = AiUsageTracker.snapshot(context)
        assertEquals(2, snap.requestCount)
        assertEquals(200L, snap.inputChars)
        assertEquals(700L, snap.outputChars)
        assertEquals(AiProviderId.UAO_SMART_INTELLIGENCE.id, snap.lastProviderId)

        AiUsageTracker.reset(context)
        assertEquals(0, AiUsageTracker.snapshot(context).requestCount)
    }

    @Test
    fun watermarkLayersAndFrenchLocalizationResourcesExist() {
        val layers = WatermarkLayer.entries
        assertEquals(3, layers.size)
        assertTrue(layers.contains(WatermarkLayer.A_METADATA))
        assertTrue(layers.contains(WatermarkLayer.B_AUDIBLE))
        assertTrue(layers.contains(WatermarkLayer.C_DIGITAL))

        val base = ApplicationProvider.getApplicationContext<Context>()
        val frConfig = Configuration(base.resources.configuration).apply { setLocale(Locale.FRENCH) }
        val frContext = base.createConfigurationContext(frConfig)
        assertEquals("Bibliothèque", frContext.getString(R.string.nav_library))
        assertEquals("Accueil", frContext.getString(R.string.nav_dashboard))
        assertEquals("Réglages", frContext.getString(R.string.nav_settings))
    }
}
