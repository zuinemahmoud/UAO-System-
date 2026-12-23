package com.example.core.mastering

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.autopilot.AutopilotGoal
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7MasteringOrchestratorTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_canonical_masters", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v7_ai_providers", Context.MODE_PRIVATE).edit().clear().commit()
        workDir = File(context.cacheDir, "v7_master_orch_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun producesSingleVerifiedFlac24Bit48kMasterEvenWhenAllAiProvidersDisabled() {
        // Disable ALL AI providers to prove deterministic mastering works 100% independently
        AIProviderManager.listProviders(context).forEach {
            AIProviderManager.setProviderEnabled(context, it.id, false)
        }

        val sourceWav = File(workDir, "raw_44k.wav")
        WavCodec.generateSyntheticWav(sourceWav, SyntheticSignalType.DYNAMIC_CHORD, 44100, 2.0, 2, 16)
        val shaBefore = PathSecurity.sha256(sourceWav)

        val masterDir = File(workDir, "masters")
        val tmpDir = File(workDir, "tmp")

        val res1 = MasteringOrchestrator.executeToCanonicalMaster(
            context = context,
            sourceFile = sourceWav,
            masterOutputDir = masterDir,
            tempDir = tmpDir,
            goal = AutopilotGoal.STREAMING_RELEASE
        )

        assertTrue(res1.sourceIntegrityOk)
        assertEquals(shaBefore, PathSecurity.sha256(sourceWav))
        assertTrue(res1.qaPassed)
        assertTrue(res1.canonicalMasterFile.exists())

        val probed = MediaDecoder.probe(res1.canonicalMasterFile)
        assertEquals("FLAC", probed.format)
        assertEquals(48000, probed.sampleRate)
        assertEquals(24, probed.bitDepth)
        assertEquals("DETERMINISTIC_OFFLINE", res1.planUsed.planSource)

        // Single canonical master rule: running again for same source replaces previous entry atomically
        val res2 = MasteringOrchestrator.executeToCanonicalMaster(
            context = context,
            sourceFile = sourceWav,
            masterOutputDir = masterDir,
            tempDir = tmpDir,
            goal = AutopilotGoal.STREAMING_RELEASE,
            preferMfthReference = true
        )
        assertTrue(res2.replacedPreviousConflictingMaster)
        assertEquals(1, masterDir.listFiles()?.count { it.extension == "flac" })
        val ledger = MasteringOrchestrator.getCanonicalMasterForSource(context, shaBefore)
        assertNotNull(ledger)
        assertEquals(res2.canonicalRecord.masterFlacSha256, ledger!!.masterFlacSha256)
    }
}
