package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiActionBridge
import com.example.core.ai.AiUiState
import com.example.core.ai.SmartAutoEngine
import com.example.core.ai.UaoAiService
import com.example.core.analysis.AudioAnalysisEngine
import com.example.core.audio.WavCodec
import com.example.core.autopilot.AutopilotDecisionEngine
import com.example.core.autopilot.AutopilotGoal
import com.example.core.autopilot.AutopilotPreferences
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.SimpleModeEngine
import com.example.core.autopilot.SimpleModeSelections
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.intelligence.AdaptiveProcessingPlanner
import com.example.core.intelligence.AudioIntelligenceEngine
import com.example.core.intelligence.FunctionGemmaCommandRouter
import com.example.core.library.QuickActionsCenter
import com.example.core.mastering.MasteringOrchestrator
import com.example.core.mastering.V10ChainNode
import com.example.core.mastering.V10ModularDspChain
import com.example.core.mastering.V10ProcessingCatalog
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.security.PathSecurity
import com.example.data.db.PresetEntity
import com.example.ui.screens.CleanScreen
import com.example.ui.screens.computePresetParamDiffs
import com.example.ui.theme.UaoSystemTheme
import com.example.ui.theme.UaoThemeId
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV17SpectralProminenceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun writeProminentResonanceWav(file: File, sampleRate: Int = 44_100, seconds: Double = 2.0) {
        val frames = (sampleRate * seconds).toInt()
        val freqs = doubleArrayOf(110.0, 220.0, 440.0, 880.0, 4200.0)
        val samples = DoubleArray(frames) { i ->
            var base = 0.0
            for (f in freqs) {
                base += 0.045 * sin(2.0 * PI * f * i / sampleRate)
            }
            // Strong narrowband prominence resonance at 2000 Hz (octave band 6)
            val resonantPeak = 0.58 * sin(2.0 * PI * 2000.0 * i / sampleRate)
            (base + resonantPeak).coerceIn(-0.95, 0.95)
        }
        WavCodec.StreamingWavWriter(file, sampleRate, 1, 16).use { writer ->
            writer.writeInterleaved(samples, frames)
        }
    }

    private fun writeBalancedChordWav(file: File, sampleRate: Int = 44_100, seconds: Double = 2.0) {
        val frames = (sampleRate * seconds).toInt()
        val freqs = doubleArrayOf(65.0, 130.0, 261.63, 523.25, 1046.5, 2093.0, 4186.0, 7902.0)
        val samples = DoubleArray(frames) { i ->
            var s = 0.0
            for (f in freqs) {
                s += 0.075 * sin(2.0 * PI * f * i / sampleRate)
            }
            s.coerceIn(-0.9, 0.9)
        }
        WavCodec.StreamingWavWriter(file, sampleRate, 1, 16).use { writer ->
            writer.writeInterleaved(samples, frames)
        }
    }

    private fun sampleTrack(filePath: String = "/tmp/prom_track.wav"): AudioTrackItem = AudioTrackItem(
        id = 42L,
        displayName = "prom_track.wav",
        filePath = filePath,
        format = "WAV",
        codec = "PCM_16",
        sampleRate = 44_100,
        bitDepth = 16,
        channels = 1,
        durationMs = 4_000L,
        sizeBytes = 352_800L,
        sha256 = "sha_prom_42",
        folderCategory = "MUSIC",
        isProcessed = false,
        importedAt = 1_700_000_000_000L
    )

    private fun prominentAnalysis(bands: List<Double> = listOf(-28.0, -27.0, -26.0, -26.0, -25.0, -25.0, -9.0, -26.0, -27.0, -28.0)): AnalysisResult =
        AnalysisResult(
            fileName = "prom_track.wav",
            filePath = "/tmp/prom_track.wav",
            format = "WAV",
            codec = "PCM_16",
            containerDetails = "RIFF WAVE",
            durationMs = 4_000L,
            sampleRate = 44_100,
            bitDepth = 16,
            channels = 1,
            bitrateKbps = 705,
            sizeBytes = 352_800L,
            samplePeakDbfs = -3.2,
            truePeakDbtp = -3.1,
            rmsDbfs = -16.5,
            lufsIntegrated = -14.2,
            lufsShortTermMax = -12.8,
            loudnessRangeLu = 3.5,
            crestFactorDb = 13.3,
            dcOffsetDb = -74.0,
            dcOffsetLinear = 0.0002,
            stereoCorrelation = 1.0,
            clippingSamples = 0L,
            clippingEvents = 0,
            silenceRegions = emptyList(),
            totalSilenceMs = 0L,
            spectrumBandsDb = bands,
            waveformPeaks = List(64) { 0.4f },
            sha256 = "sha_prom_42",
            issues = emptyList()
        )

    private fun prominenceExcessDb(analysis: AnalysisResult): Double {
        val active = analysis.spectrumBandsDb.filter { it > -65.0 }
        return if (analysis.spectrumBandsDb.size == 10 && active.size >= 4) {
            ((analysis.spectrumBandsDb.maxOrNull() ?: -96.0) - active.average()).coerceAtLeast(0.0)
        } else 0.0
    }

    @Test
    fun dsp_spectralProminenceCleaner_attenuatesNarrowbandPeakAndPreservesBalancedSignal() {
        val tmpDir = kotlin.io.path.createTempDirectory("uao_prom_dsp").toFile()
        try {
            val promIn = File(tmpDir, "prom_in.wav")
            val promOut = File(tmpDir, "prom_out.wav")
            writeProminentResonanceWav(promIn)
            val shaBefore = PathSecurity.sha256(promIn)

            val before = AudioAnalyzer.analyzeWav(promIn)
            val excessBefore = prominenceExcessDb(before)
            assertTrue("Expected measurable prominence before cleaning, got $excessBefore dB", excessBefore > 9.5)

            val stats = AudioCleaner.cleanWav(
                inputWav = promIn,
                outputWav = promOut,
                params = CleanParams(
                    removeDcOffset = false,
                    highPassEnabled = false,
                    deHumEnabled = false,
                    deClipEnabled = false,
                    clickRepairEnabled = false,
                    noiseGateEnabled = false,
                    trimEdges = false,
                    spectralProminenceEnabled = true,
                    spectralProminenceStrength = 0.80f,
                    spectralProminenceThresholdDb = 5.0f
                )
            )

            assertTrue("Spectral prominence stage should have run", stats.spectralProminenceApplied)
            assertTrue("Average attenuation should be positive", stats.spectralProminenceReductionDb > 0.5)
            assertEquals("Source file must stay untouched", shaBefore, PathSecurity.sha256(promIn))
            assertTrue("Output WAV must be non-empty", promOut.exists() && promOut.length() > 44L)

            val after = AudioAnalyzer.analyzeWav(promOut)
            val excessAfter = prominenceExcessDb(after)
            assertTrue(
                "Expected prominence excess to drop by >= 3 dB (before=$excessBefore, after=$excessAfter)",
                excessAfter < excessBefore - 3.0
            )

            // Balanced signal transparency check
            val balIn = File(tmpDir, "bal_in.wav")
            val balOut = File(tmpDir, "bal_out.wav")
            writeBalancedChordWav(balIn)
            val balBefore = AudioAnalyzer.analyzeWav(balIn)
            AudioCleaner.cleanWav(
                inputWav = balIn,
                outputWav = balOut,
                params = CleanParams(
                    removeDcOffset = false,
                    highPassEnabled = false,
                    deHumEnabled = false,
                    deClipEnabled = false,
                    clickRepairEnabled = false,
                    noiseGateEnabled = false,
                    trimEdges = false,
                    spectralProminenceEnabled = true,
                    spectralProminenceStrength = 0.65f,
                    spectralProminenceThresholdDb = 6.0f
                )
            )
            val balAfter = AudioAnalyzer.analyzeWav(balOut)
            assertTrue(
                "Balanced mix RMS should shift < 1.5 dB (before=${balBefore.rmsDbfs}, after=${balAfter.rmsDbfs})",
                abs(balBefore.rmsDbfs - balAfter.rmsDbfs) < 1.5
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun modularChain_andCatalog_executeSpectralProminenceEffect() {
        val spec = V10ProcessingCatalog.specById("spectral_prominence")
        assertNotNull(spec)
        val preset = V10ProcessingCatalog.builtInPresets().firstOrNull { it.id == "spectral_prominence_rescue" }
        assertNotNull(preset)

        val tmpDir = kotlin.io.path.createTempDirectory("uao_v10_prom").toFile()
        try {
            val input = File(tmpDir, "in.wav")
            val output = File(tmpDir, "out.wav")
            writeProminentResonanceWav(input, seconds = 1.5)
            val before = AudioAnalyzer.analyzeWav(input)

            val summary = V10ModularDspChain.renderChainWav(
                inputWav = input,
                outputWav = output,
                nodes = listOf(
                    V10ChainNode("n1", "spectral_prominence", params = mapOf("strength" to 0.78, "thresholdDb" to 5.0))
                ),
                tempDir = tmpDir
            )
            assertTrue("spectral_prominence" in summary.appliedNodeIds)
            val after = AudioAnalyzer.analyzeWav(output)
            assertTrue(prominenceExcessDb(after) < prominenceExcessDb(before) - 2.5)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun aiIntelligenceWorkflowAutopilotAndMastering_integrateSpectralProminence() {
        val tmpDir = kotlin.io.path.createTempDirectory("uao_prom_orch").toFile()
        try {
            val wavFile = File(tmpDir, "prom.wav")
            writeProminentResonanceWav(wavFile, seconds = 1.5)
            val track = sampleTrack(wavFile.absolutePath)
            val analysis = prominentAnalysis()

            // 1. AudioIntelligenceEngine + AdaptiveProcessingPlanner
            val intel = AudioIntelligenceEngine.analyze(analysis)
            assertTrue(intel.anomalies.any { it.code == "SPECTRAL_PROMINENCE" })
            val adaptivePlan = AdaptiveProcessingPlanner.buildPlan(intel)
            assertTrue(adaptivePlan.recommendedCleanParams?.spectralProminenceEnabled == true)

            // 2. FunctionGemmaCommandRouter
            val route = FunctionGemmaCommandRouter.routeCommand("enlever la prominence spectrale et résonance")
            assertEquals("CLEAN_RESTORE", route.intent)
            assertTrue(route.extractedParams.containsKey("spectralProminenceStrength"))

            // 3. AiActionBridge + patch
            val actions = AiActionBridge.buildStructuredActions(
                context = context,
                analysis = analysis,
                goalPrompt = "Supprimer prominence spectrale"
            )
            val promAction = actions.firstOrNull { it.id == "act_spectral_prominence" }
            assertNotNull(promAction)
            val patched = AiActionBridge.toEnginePatch(
                promAction!!,
                CleanParams(spectralProminenceEnabled = false),
                MasterParams(),
                EnhanceParams()
            )
            assertTrue(patched.updatedClean?.spectralProminenceEnabled == true)

            // 4. UaoAiService profile + offline suggest
            val (profLabel, profParams) = UaoAiService.buildCleanProfile("prominence", CleanParams(), analysis)
            assertTrue(profLabel.contains("Prominence", ignoreCase = true))
            assertTrue(profParams.spectralProminenceEnabled)

            val (_, offlineClean) = UaoAiService.suggestOfflineCleanParams(
                goalPrompt = "Nettoyer prominence spectrale",
                baseParams = CleanParams(),
                analysis = analysis
            )
            assertTrue(offlineClean.spectralProminenceEnabled)

            // Balanced track stays disabled on gentle offline clean
            val balancedAnalysis = prominentAnalysis(bands = listOf(-24.0, -23.0, -23.5, -24.0, -24.5, -24.0, -23.5, -24.0, -24.5, -25.0))
            val (_, gentleBalanced) = UaoAiService.suggestOfflineCleanParams(
                goalPrompt = "Nettoyage doux recommandé",
                baseParams = CleanParams(spectralProminenceEnabled = false),
                analysis = balancedAnalysis
            )
            assertFalse(gentleBalanced.spectralProminenceEnabled)

            // 5. SmartAutoEngine + QuickActionsCenter
            val smart = SmartAutoEngine.analyzeAndRecommend(analysis, track)
            assertTrue(smart.rankedActions.any { it.title.contains("Prominence", ignoreCase = true) })
            val quickFromIntel = QuickActionsCenter.recommendActionsForTrack(track, intel)
            assertTrue(quickFromIntel.any { it.actionId == "clean_restore" })
            val quickFromAnalysis = QuickActionsCenter.recommendActionsFromAnalysis(track, analysis)
            assertTrue(quickFromAnalysis.any { it.actionId == "clean_restore" && it.title.contains("Prominence", ignoreCase = true) })

            // 6. ContextualAutoEngine + AutopilotDecisionEngine + LeaWorkflowEngine + SimpleModeEngine
            val ctxClean = ContextualAutoEngine.suggestForCleaning(track, analysis)
            assertTrue(ctxClean.cleanParams?.spectralProminenceEnabled == true)

            val autoDiag = AutopilotDecisionEngine.diagnose(analysis, track, AutopilotGoal.STREAMING_RELEASE)
            assertTrue(autoDiag.hasSpectralProminence)
            val autoPlan = AutopilotDecisionEngine.buildPlan(track, analysis, AutopilotPreferences())
            assertTrue(autoPlan.recommendedCleanParams?.spectralProminenceEnabled == true)

            val leaPlans = LeaWorkflowEngine.proposeWorkflows(track, analysis, "clean prominence spectrale")
            assertTrue(leaPlans.any { it.id == "lea_spectral_prominence_clean" && it.recommendedCleanParams?.spectralProminenceEnabled == true })

            val simpleDefaults = SimpleModeEngine.defaultSelectionsFromAnalysis(analysis)
            assertTrue(simpleDefaults.wantSpectralProminence)
            val simpleProp = runBlocking {
                SimpleModeEngine.buildProposal(
                    context = context,
                    track = track,
                    analysis = analysis,
                    selections = SimpleModeSelections(wantSpectralProminence = true)
                )
            }
            assertTrue(simpleProp.cleanParams.spectralProminenceEnabled)

            // 7. MasteringOrchestrator deterministic plan from real prominent WAV
            val forensic = AudioAnalysisEngine.analyzeFile(wavFile, tmpDir)
            val masterPlan = MasteringOrchestrator.buildDeterministicPlan(forensic, AutopilotGoal.STREAMING_RELEASE)
            assertTrue(masterPlan.applyClean)
            assertTrue(masterPlan.cleanParams?.spectralProminenceEnabled == true)

            // 8. Preset diff helper
            val presetEntity = PresetEntity(
                name = "Anti-Prominence Spectrale",
                moduleId = ModuleType.CLEANING.id,
                description = "STFT prominence cleanup",
                parametersJson = JSONObject().apply {
                    put("spectralProminenceEnabled", true)
                    put("spectralProminenceStrength", 0.72)
                    put("spectralProminenceThresholdDb", 5.5)
                }.toString(),
                isBuiltIn = true,
                updatedAt = 0L
            )
            val diffs = computePresetParamDiffs(presetEntity, currentClean = CleanParams(spectralProminenceEnabled = false))
            assertTrue(diffs.any { it.label == "Anti-Prominence" && it.changed && it.presetValue == "ON" })
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun cleanScreen_rendersProminenceControlsDiagnosticIssuesAiAndCalcTabs() {
        var currentParams = CleanParams()
        var aiPrompt = ""
        val track = sampleTrack()
        val analysis = prominentAnalysis()

        composeRule.setContent {
            UaoSystemTheme(darkTheme = true, themeId = UaoThemeId.DARK_STUDIO) {
                CleanScreen(
                    track = track,
                    params = currentParams,
                    outcome = null,
                    aiState = AiUiState.Idle,
                    onAskAi = {},
                    onClearAi = {},
                    onBack = {},
                    onChangeTrack = {},
                    onParamsChange = { currentParams = it },
                    onPreviewAndRun = {},
                    onPlayOutput = { _, _ -> },
                    analysis = analysis,
                    onSuggestCleanSetup = { aiPrompt = it }
                )
            }
        }

        // Tab 0: toggle spectral prominence visible even in Normal mode
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_toggle_spectral_prominence"))
        composeRule.onNodeWithTag("clean_toggle_spectral_prominence")
            .assertIsDisplayed()
            .performClick()
        assertTrue(currentParams.spectralProminenceEnabled)

        // Tab 1: Diagnostic shows Prominence spectrale
        composeRule.onNodeWithTag("clean_tabs_row")
            .performScrollToNode(hasTestTag("clean_tab_diagnostic"))
        composeRule.onNodeWithTag("clean_tab_diagnostic").performClick()
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasText("Prominence spectrale"))
        composeRule.onNodeWithText("Prominence spectrale").assertIsDisplayed()

        // Tab 3: Issues lists Prominence issue & 1-tap fix button works
        composeRule.onNodeWithTag("clean_tabs_row")
            .performScrollToNode(hasTestTag("clean_tab_issues"))
        composeRule.onNodeWithTag("clean_tab_issues").performClick()
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_fix_prominence_button"))
        composeRule.onNodeWithTag("clean_fix_prominence_button")
            .assertIsDisplayed()
            .performClick()

        // Tab 2: AI & Actions exposes Anti-Prominence button
        composeRule.onNodeWithTag("clean_tabs_row")
            .performScrollToNode(hasTestTag("clean_tab_ai"))
        composeRule.onNodeWithTag("clean_tab_ai").performClick()
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_ai_prominence_button"))
        composeRule.onNodeWithTag("clean_ai_prominence_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(aiPrompt.contains("prominence", ignoreCase = true))

        // Tab 5: Calculations & Send shows row 8 Anti-Prominence Spectrale
        composeRule.onNodeWithTag("clean_tabs_row")
            .performScrollToNode(hasTestTag("clean_tab_send"))
        composeRule.onNodeWithTag("clean_tab_send").performClick()
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasText("8. Anti-Prominence Spectrale"))
        composeRule.onNodeWithText("8. Anti-Prominence Spectrale").assertIsDisplayed()
    }
}
