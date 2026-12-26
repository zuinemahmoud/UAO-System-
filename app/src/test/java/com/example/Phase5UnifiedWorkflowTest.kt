package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.autopilot.LlmDspPlanParser
import com.example.core.autopilot.ProcessingCheckpointStore
import com.example.core.autopilot.UnifiedStepStatus
import com.example.core.autopilot.UnifiedWorkflowEngine
import com.example.core.autopilot.UnifiedWorkflowMode
import com.example.core.autopilot.UnifiedWorkflowStep
import com.example.core.models.AnalysisResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase5UnifiedWorkflowTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sampleAnalysis() = AnalysisResult(
        fileName = "wf_demo.wav",
        filePath = "/tmp/wf_demo.wav",
        format = "WAV",
        codec = "PCM 24-bit",
        containerDetails = "RIFF WAVE",
        durationMs = 120_000L,
        sampleRate = 48_000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 12_000_000L,
        samplePeakDbfs = -0.3,
        truePeakDbtp = 0.2,
        rmsDbfs = -12.0,
        lufsIntegrated = -11.5,
        lufsShortTermMax = -9.1,
        loudnessRangeLu = 5.2,
        crestFactorDb = 11.2,
        dcOffsetDb = -70.0,
        dcOffsetLinear = 0.0003,
        stereoCorrelation = 0.85,
        clippingSamples = 4L,
        clippingEvents = 1,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -18.0 },
        waveformPeaks = List(96) { 0.4f },
        sha256 = "sha_wf_demo",
        issues = listOf("True peak élevé"),
        analyzedAt = 100L
    )

    @Test
    fun llmParserExtractsFencedJsonAndAppliesValues() {
        val raw = """
            Voici ma recommandation :
            ```json
            {"targetLufs":-15.5,"peakCeilingDb":-1.2,"highPassHz":40.0,"lowShelfGainDb":-0.5,"highShelfGainDb":1.0,"compressionRatio":2.5,"compressionThresholdDb":-20.0,"reasoning":"Mix trop fort"}
            ```
        """.trimIndent()

        val parsed = LlmDspPlanParser.parse(raw)
        assertEquals(LlmDspPlanParser.SOURCE_LLM_JSON, parsed.source)
        assertFalse(parsed.usedFallback)
        assertEquals(-15.5, parsed.targetLufs, 0.001)
        assertEquals(-1.2, parsed.peakCeilingDb, 0.001)
        assertEquals(40.0, parsed.highPassHz, 0.001)
        assertEquals(-0.5, parsed.lowShelfGainDb, 0.001)
        assertEquals(1.0, parsed.highShelfGainDb, 0.001)
        assertEquals(2.5, parsed.compressionRatio, 0.001)
        assertEquals(-20.0, parsed.compressionThresholdDb, 0.001)
        assertEquals("Mix trop fort", parsed.reasoning)
        assertTrue(parsed.warnings.isEmpty())

        val master = parsed.toMasterParams()
        assertEquals(-15.5f, master.targetLufs, 0.01f)
        assertEquals(-1.2f, master.ceilingDbtp, 0.01f)
        assertEquals(40.0f, master.highPassHz, 0.01f)
    }

    @Test
    fun llmParserClampsOutOfRangeValuesToSafeDspBounds() {
        val raw = """{"targetLufs":5.0,"peakCeilingDb":3.0,"highPassHz":999.0,"lowShelfGainDb":24.0,"highShelfGainDb":-30.0,"compressionRatio":50.0,"compressionThresholdDb":-99.0}"""
        val parsed = LlmDspPlanParser.parse(raw)
        assertEquals(LlmDspPlanParser.SOURCE_LLM_JSON, parsed.source)
        assertEquals(-6.0, parsed.targetLufs, 0.001)
        assertEquals(-0.1, parsed.peakCeilingDb, 0.001)
        assertEquals(180.0, parsed.highPassHz, 0.001)
        assertEquals(6.0, parsed.lowShelfGainDb, 0.001)
        assertEquals(-6.0, parsed.highShelfGainDb, 0.001)
        assertEquals(10.0, parsed.compressionRatio, 0.001)
        assertEquals(-40.0, parsed.compressionThresholdDb, 0.001)
        assertTrue("Expected clamping warnings", parsed.warnings.size >= 5)
    }

    @Test
    fun llmParserFallsBackCleanlyOnInvalidOrMissingJson() {
        val plainText = LlmDspPlanParser.parse("Reduce gain and apply a soft limiter.", fallbackTargetLufs = -16.0)
        assertEquals(LlmDspPlanParser.SOURCE_DETERMINISTIC_FALLBACK, plainText.source)
        assertTrue(plainText.usedFallback)
        assertEquals(-16.0, plainText.targetLufs, 0.001)

        val brokenJson = LlmDspPlanParser.parse("{targetLufs: nope", fallbackTargetLufs = -14.0)
        assertEquals(LlmDspPlanParser.SOURCE_DETERMINISTIC_FALLBACK, brokenJson.source)
        assertTrue(brokenJson.usedFallback)

        val emptyObject = LlmDspPlanParser.parse("""{"unrelated":"value"}""", fallbackTargetLufs = -14.0)
        assertEquals(LlmDspPlanParser.SOURCE_DETERMINISTIC_FALLBACK, emptyObject.source)
        assertTrue(emptyObject.usedFallback)
    }

    @Test
    fun unifiedWorkflowPausesAtApprovalCheckpointsAndResumesInAssistedMode() = runBlocking {
        val src = File(tempFolder.root, "track.wav").apply { writeBytes(ByteArray(128)) }
        val ckDir = File(tempFolder.root, "ckpt")

        val initial = UnifiedWorkflowEngine.createInitialSession(
            mode = UnifiedWorkflowMode.ASSISTED,
            sourceFile = src,
            sourceSha256 = "sha_track",
            totalRamMb = 4096L,
            availableRamMb = 2000L
        )
        assertEquals(9, initial.steps.size)

        val planned = UnifiedWorkflowEngine.executePlanningSteps(
            context = context,
            initial = initial,
            track = null,
            precomputedAnalysis = sampleAnalysis(),
            checkpointTempDir = ckDir
        )
        assertTrue(planned.pausedAwaitingApproval)
        assertEquals("PAUSED_AWAITING_APPROVAL", planned.overallStatus)
        assertEquals(4, planned.completedCount)
        assertEquals(UnifiedWorkflowStep.USER_APPROVAL, planned.nextIncompleteStep)
        assertTrue("Expected offline Léa plans", planned.leaPlans.isNotEmpty())

        val loadedCk = ProcessingCheckpointStore.load(ckDir)
        assertTrue(loadedCk != null)
        val resumed = UnifiedWorkflowEngine.resumeFromCheckpoint(loadedCk!!)
        assertTrue(resumed.pausedAwaitingApproval)
        assertEquals(4, resumed.completedCount)

        val approved = UnifiedWorkflowEngine.approveUserGate(resumed)
        assertFalse(approved.pausedAwaitingApproval)
        assertEquals(UnifiedStepStatus.COMPLETED, approved.steps[4].status)
        assertEquals(UnifiedWorkflowStep.CLEAN_RESTORE_EDIT, approved.nextIncompleteStep)

        val report = UnifiedWorkflowEngine.buildSummaryReport(approved)
        assertTrue(report.contains("5/9"))
        assertTrue(report.contains("Validation utilisateur"))
    }

    @Test
    fun unifiedWorkflowAutoModeSkipsApprovalGate() = runBlocking {
        val src = File(tempFolder.root, "auto_track.wav").apply { writeBytes(ByteArray(128)) }
        val initial = UnifiedWorkflowEngine.createInitialSession(
            mode = UnifiedWorkflowMode.AUTO,
            sourceFile = src,
            sourceSha256 = "sha_auto"
        )
        val planned = UnifiedWorkflowEngine.executePlanningSteps(
            context = context,
            initial = initial,
            track = null,
            precomputedAnalysis = sampleAnalysis()
        )
        assertFalse(planned.pausedAwaitingApproval)
        assertEquals(UnifiedStepStatus.SKIPPED, planned.steps[4].status)
        assertEquals(5, planned.completedCount)
        assertEquals(UnifiedWorkflowStep.CLEAN_RESTORE_EDIT, planned.nextIncompleteStep)
    }

    @Test
    fun parallelismScalesDynamicallyWithRam() {
        assertEquals(1, UnifiedWorkflowEngine.computeRecommendedParallelism(4096L, 1800L, 6))
        assertEquals(1, UnifiedWorkflowEngine.computeRecommendedParallelism(2048L, 900L, 4))
        assertEquals(2, UnifiedWorkflowEngine.computeRecommendedParallelism(8192L, 4000L, 6))
        assertEquals(3, UnifiedWorkflowEngine.computeRecommendedParallelism(12288L, 7000L, 6))
        assertEquals(4, UnifiedWorkflowEngine.computeRecommendedParallelism(24576L, 16000L, 8))
        assertEquals(1, UnifiedWorkflowEngine.computeRecommendedParallelism(32768L, 20000L, 1))
    }
}
