package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiCapability
import com.example.core.ai.AiProviderProfile
import com.example.core.ai.AiProviderType
import com.example.core.ai.CloudConsentState
import com.example.core.ai.SecureKeyVault
import com.example.core.audio.WavCodec
import com.example.core.autopilot.DINWorkflowEngine
import com.example.core.autopilot.DinControlMode
import com.example.core.autopilot.DinWorkflowRequest
import com.example.core.autopilot.DinWorkflowStage
import com.example.core.autopilot.PauseControlState
import com.example.core.autopilot.ProcessingCheckpointStore
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.models.SyntheticSignalType
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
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
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7DinWorkflowTest {

    private lateinit var context: Context
    private lateinit var storage: UaoStorageManager
    private lateinit var server: MockWebServer
    private val tempFiles = mutableListOf<File>()

    private val testKey: SecretKey = SecretKeySpec(ByteArray(32) { (it * 7 + 3).toByte() }, "AES")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        ProcessingCheckpointStore.clear(storage.tempDir)
        SecureKeyVault.setKeyProviderForTesting(object : SecureKeyVault.VaultKeyProvider {
            override fun getOrCreateSecretKey(): SecretKey = testKey
        })
        server = MockWebServer()
        server.start()
        AIProviderManager.setConsentState(context, CloudConsentState())
    }

    @After
    fun tearDown() {
        server.shutdown()
        ProcessingCheckpointStore.clear(storage.tempDir)
        tempFiles.forEach { if (it.exists()) it.deleteRecursively() }
        storage.clearTemp()
        SecureKeyVault.setKeyProviderForTesting(null)
    }

    @Test
    fun automaticModeRunsFullPipelineOfflineWithWatermarkAndSingleCanonicalFlac() = runBlocking<Unit> {
        val src = File(storage.musicDir, "din7_auto_src_${System.nanoTime()}.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 44100, durationSeconds = 2.0)
        tempFiles.add(src)
        val shaBefore = PathSecurity.sha256(src)

        val result = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = DinWorkflowRequest(
                sourceFile = src,
                commandText = DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE,
                mode = DinControlMode.AUTOMATIQUE,
                enableMultiAiPlanning = false,
                enableMetadataWrite = true,
                enableWatermark = true,
                watermarkOwnerLabel = "MFTH Studio",
                metadataOverride = AudioMetadataRecord(
                    title = "Din7 Anthem",
                    artist = "MFTH",
                    mfthProfileId = "MFTH-MASTER-24"
                )
            )
        )

        assertEquals("COMPLETED", result.finalStatus)
        assertTrue("Original source must remain byte-identical", result.sourceIntegrityOk)
        assertEquals(shaBefore, result.sourceSha256After)
        val master = result.canonicalMasterFile!!
        assertTrue("Canonical FLAC master must exist", master.exists())
        assertEquals("flac", master.extension.lowercase())
        assertNotNull(result.masteringResult)
        assertEquals(48000, result.masteringResult?.canonicalRecord?.sampleRate)
        assertEquals(24, result.masteringResult?.canonicalRecord?.bitDepth)
        assertTrue("Metadata should be written & verified", result.metadataAfterWrite?.verified == true)
        assertTrue("Watermark should be embedded & verified", result.watermarkOutcome?.postEmbedVerified == true)
        assertNotNull(result.fingerprintBefore)
        assertTrue("Post-master identity should match", result.postMasterIdentityOk == true)
        assertNull("Completed workflow must clear active checkpoint", ProcessingCheckpointStore.load(storage.tempDir))
        tempFiles.add(master)
        tempFiles.add(File("${master.absolutePath}.uao-meta.json"))
    }

    @Test
    fun assistedModeSavesAtomicCheckpointAndResumesToCompletionOnApproval() = runBlocking<Unit> {
        val src = File(storage.musicDir, "din7_assiste_${System.nanoTime()}.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 1.2)
        tempFiles.add(src)

        val request = DinWorkflowRequest(
            sourceFile = src,
            mode = DinControlMode.ASSISTE,
            enableMultiAiPlanning = false
        )

        // Step 1: Runs forensic + plan, then pauses waiting for user approval
        val paused = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = request,
            planApprovedInAssistedMode = false
        )
        assertEquals("PAUSED_AWAITING_APPROVAL", paused.finalStatus)
        assertNull(paused.canonicalMasterFile)
        val loadedCp = ProcessingCheckpointStore.load(storage.tempDir)
        assertNotNull(loadedCp)
        assertEquals("PAUSED_AWAITING_APPROVAL", loadedCp!!.status)
        assertTrue(ProcessingCheckpointStore.validateIntegrityForResume(loadedCp, storage.dataRoot, storage.tempDir))

        // Step 2: Approve and resume from atomic checkpoint
        val resumed = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = request,
            resumeCheckpoint = loadedCp,
            planApprovedInAssistedMode = true
        )
        assertEquals("COMPLETED", resumed.finalStatus)
        assertTrue(resumed.sourceIntegrityOk)
        assertNotNull(resumed.canonicalMasterFile)
        assertNull(ProcessingCheckpointStore.load(storage.tempDir))
        resumed.canonicalMasterFile?.let {
            tempFiles.add(it)
            tempFiles.add(File("${it.absolutePath}.uao-meta.json"))
        }
    }

    @Test
    fun manualModeExecutesOnlySelectedStagesAndMultiAiFallbackWorks() = runBlocking<Unit> {
        // Configure Consent + Primary failing AI + Secondary working AI via MockWebServer
        AIProviderManager.setConsentState(
            context,
            CloudConsentState(allowExternalAiTextMetrics = true, allowAudioOrFingerprintUpload = false)
        )
        val endpoint = server.url("/v1/chat/completions").toString()
        val customPrimary = AiProviderProfile(
            id = "test_primary",
            displayName = "Primary AI",
            type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = endpoint,
            modelName = "primary-m",
            enabled = true,
            isDefault = true,
            priority = 1,
            fallbackProviderId = "test_fallback",
            capabilities = setOf(AiCapability.PLANNING)
        )
        val customFallback = AiProviderProfile(
            id = "test_fallback",
            displayName = "Fallback AI",
            type = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = endpoint,
            modelName = "fallback-m",
            enabled = true,
            priority = 2,
            capabilities = setOf(AiCapability.PLANNING)
        )
        AIProviderManager.saveProvider(context, customPrimary, "primary-secret-token")
        AIProviderManager.saveProvider(context, customFallback, "fallback-secret-token")

        server.enqueue(MockResponse().setResponseCode(503).setBody("{\"error\":\"overloaded\"}"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"content":"{\"applyClean\":false,\"applyEnhance\":false,\"applyMaster\":true,\"preferMfth\":false,\"reason\":\"Signal clean, apply only mastering\"}"}}]}"""
            )
        )

        val src = File(storage.musicDir, "din7_manual_${System.nanoTime()}.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 1.0)
        tempFiles.add(src)

        val res = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = DinWorkflowRequest(
                sourceFile = src,
                mode = DinControlMode.MANUEL,
                manualSelectedStages = setOf(
                    DinWorkflowStage.FORENSIC_ANALYSIS,
                    DinWorkflowStage.MULTI_AI_PLANNING,
                    DinWorkflowStage.FINGERPRINT_HISTORY
                ),
                enableMultiAiPlanning = true
            )
        )

        assertEquals("COMPLETED", res.finalStatus)
        assertTrue(res.aiFallbackResult?.succeeded == true)
        assertEquals(2, res.aiFallbackResult?.attempts?.size)
        assertEquals("test_fallback", res.planUsed.planSource)
        assertNull("Mastering was excluded in manual mode", res.canonicalMasterFile)
        assertNotNull(res.fingerprintBefore)
        assertTrue(res.skippedStageReasons.containsKey(DinWorkflowStage.MASTERING_CANONICAL_FLAC))
    }

    @Test
    fun cancelStopsCleanlyAndPreservesOriginalIntegrity() = runBlocking<Unit> {
        val src = File(storage.musicDir, "din7_cancel_${System.nanoTime()}.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 1.0)
        tempFiles.add(src)

        val res = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = DinWorkflowRequest(sourceFile = src, enableMultiAiPlanning = false),
            controlState = { PauseControlState.CANCELED }
        )

        assertEquals("CANCELED", res.finalStatus)
        assertTrue(res.sourceIntegrityOk)
        assertNull(res.canonicalMasterFile)
    }
}
