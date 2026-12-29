package com.example

import com.example.core.ai.AiActionBridge
import com.example.core.ai.UaoAiService
import com.example.core.ai.UaoTargetEngine
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.intelligence.SmartIntelligenceOrchestrator
import com.example.core.models.AnalysisResult
import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.models.SilenceRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoAiCleanAnalyzeAndMenuTest {

    private fun sampleAnalysis(
        lufs: Double = -14.2,
        tp: Double = -1.2,
        clips: Long = 0L,
        clipEvents: Int = 0,
        dcLinear: Double = 0.0005,
        corr: Double = 0.82,
        silences: List<SilenceRegion> = emptyList(),
        bands: List<Double> = listOf(-32.0, -28.0, -24.0, -25.0, -26.0, -27.0, -28.0, -30.0, -32.0, -36.0)
    ): AnalysisResult = AnalysisResult(
        fileName = "test_track.wav",
        filePath = "/tmp/test_track.wav",
        format = "WAV",
        codec = "PCM_16",
        containerDetails = "RIFF WAVE",
        durationMs = 120_000L,
        sampleRate = 48_000,
        bitDepth = 16,
        channels = 2,
        bitrateKbps = 1536,
        sizeBytes = 23_040_000L,
        samplePeakDbfs = tp - 0.1,
        truePeakDbtp = tp,
        rmsDbfs = lufs - 1.5,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 2.0,
        loudnessRangeLu = 7.5,
        crestFactorDb = 11.0,
        dcOffsetDb = -60.0,
        dcOffsetLinear = dcLinear,
        stereoCorrelation = corr,
        clippingSamples = clips,
        clippingEvents = clipEvents,
        silenceRegions = silences,
        totalSilenceMs = silences.sumOf { it.durationMs },
        spectrumBandsDb = bands,
        waveformPeaks = List(96) { 0.4f },
        sha256 = "abcdef1234567890",
        issues = listOf("Nominal")
    )

    @Test
    fun suggestOfflineCleanParams_detectsClippingDcAndSilences() {
        val analysis = sampleAnalysis(
            clips = 42L,
            clipEvents = 6,
            dcLinear = 0.012,
            silences = listOf(SilenceRegion(0L, 1200L, 1200L))
        )
        val (rationale, suggested) = UaoAiService.suggestOfflineCleanParams(
            goalPrompt = "Nettoyage adapté aux défauts mesurés",
            baseParams = CleanParams(deClipEnabled = false, trimEdges = false),
            analysis = analysis
        )
        assertTrue(suggested.removeDcOffset)
        assertTrue(suggested.deClipEnabled)
        assertTrue(suggested.clickRepairEnabled)
        assertTrue(suggested.trimEdges)
        assertTrue(suggested.highPassHz in 20f..120f)
        assertTrue(rationale.contains("hors ligne", ignoreCase = true))
        assertTrue(rationale.contains("Score santé", ignoreCase = true))
    }

    @Test
    fun suggestOfflineCleanParams_voiceAndHum60Hz() {
        val analysis = sampleAnalysis()
        val (_, voiceParams) = UaoAiService.suggestOfflineCleanParams(
            goalPrompt = "Auto-Clean voix podcast hum 60 Hz",
            baseParams = CleanParams(),
            analysis = analysis
        )
        assertTrue(voiceParams.highPassEnabled)
        assertEquals(80f, voiceParams.highPassHz, 0.01f)
        assertTrue(voiceParams.deHumEnabled)
        assertEquals(60, voiceParams.deHumHz)
        assertTrue(voiceParams.noiseGateEnabled)
        assertTrue(voiceParams.noiseGateThresholdDb in -70f..-28f)
    }

    @Test
    fun buildCleanProfile_returnsFourValidProfiles() {
        val analysis = sampleAnalysis(clips = 5L)
        listOf("gentle", "voice", "repair", "studio").forEach { profileId ->
            val (label, params) = UaoAiService.buildCleanProfile(profileId, CleanParams(), analysis)
            assertTrue(label.isNotBlank())
            assertTrue(params.highPassHz in 20f..120f)
            assertTrue(params.clickSensitivity in 0.2f..0.95f)
            assertTrue(params.noiseGateThresholdDb in -70f..-28f)
            assertTrue(params.silenceDetectThresholdDb in -66f..-30f)
        }
        val (_, repair) = UaoAiService.buildCleanProfile("repair", CleanParams(), analysis)
        assertTrue(repair.deClipEnabled)
        assertTrue(repair.clickRepairEnabled)
    }

    @Test
    fun aiActionBridge_emitsCleaningActionsAndPatchesCleanParams() {
        val analysis = sampleAnalysis(
            clips = 10L,
            clipEvents = 4,
            dcLinear = 0.02,
            corr = 0.1,
            silences = listOf(SilenceRegion(0L, 900L, 900L)),
            bands = listOf(-14.0, -15.0, -24.0, -20.0, -24.0, -25.0, -27.0, -28.0, -25.0, -22.0)
        )
        val actions = AiActionBridge.buildStructuredActions(
            context = null,
            analysis = analysis,
            goalPrompt = "Auto-Clean voix vinyle hum 50 Hz"
        )
        val ids = actions.map { it.id }.toSet()
        assertTrue("act_declip" in ids)
        assertTrue("act_dc_hpf" in ids)
        assertTrue("act_sub_rumble" in ids)
        assertTrue("act_dehum" in ids)
        assertTrue("act_click_repair" in ids)
        assertTrue("act_noise_gate" in ids)
        assertTrue("act_trim_silence" in ids)
        assertTrue("act_stereo_phase" in ids)

        var clean = CleanParams(
            removeDcOffset = false,
            highPassEnabled = false,
            deHumEnabled = false,
            deClipEnabled = false,
            clickRepairEnabled = false,
            noiseGateEnabled = false,
            trimEdges = false
        )
        var master = MasterParams()
        var enhance = EnhanceParams()
        actions.forEach { act ->
            val patch = AiActionBridge.toEnginePatch(act, clean, master, enhance)
            patch.updatedClean?.let { clean = it }
            patch.updatedMaster?.let { master = it }
            patch.updatedEnhance?.let { enhance = it }
        }
        assertTrue(clean.deClipEnabled)
        assertTrue(clean.removeDcOffset)
        assertTrue(clean.highPassEnabled)
        assertTrue(clean.deHumEnabled)
        assertEquals(50, clean.deHumHz)
        assertTrue(clean.clickRepairEnabled)
        assertTrue(clean.noiseGateEnabled)
        assertTrue(clean.trimEdges)
        assertEquals(UaoTargetEngine.CLEANING_ENGINE.module, ModuleType.CLEANING)
    }

    @Test
    fun smartOrchestrator_and_leaWorkflows_produceBoundedValidOutputs() {
        val cleanAnalysis = sampleAnalysis(lufs = -14.0, tp = -1.2, clips = 0L, corr = 0.85)
        val clippedAnalysis = sampleAnalysis(lufs = -8.5, tp = 0.3, clips = 120L, clipEvents = 12, corr = -0.1)

        val cleanScore = SmartIntelligenceOrchestrator.score(cleanAnalysis)
        val clippedScore = SmartIntelligenceOrchestrator.score(clippedAnalysis)
        assertTrue(cleanScore.overallScore in 1..100)
        assertTrue(clippedScore.overallScore in 1..100)
        assertTrue(cleanScore.overallScore > clippedScore.overallScore)

        val plans = LeaWorkflowEngine.proposeWorkflows(
            track = null,
            analysis = clippedAnalysis,
            availableRamMb = 2048,
            totalRamMb = 4096
        )
        assertNotNull(plans)
        assertFalse(plans.isEmpty())
    }
}
