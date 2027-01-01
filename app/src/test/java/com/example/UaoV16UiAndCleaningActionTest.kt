package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.core.ai.AiActionBridge
import com.example.core.ai.AiUiState
import com.example.core.ai.UaoAiService
import com.example.core.ai.UaoTargetEngine
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioCleaner
import com.example.core.jobs.PendingParamDiff
import com.example.core.jobs.SmartActionEntry
import com.example.core.jobs.SmartActionVisualState
import com.example.core.jobs.StudioJob
import com.example.core.jobs.StudioJobStatus
import com.example.core.jobs.StudioJobType
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import com.example.core.models.ProcessOutcome
import com.example.core.models.SilenceRegion
import com.example.ui.screens.CleanScreen
import com.example.ui.screens.OutputScreen
import com.example.ui.theme.UaoSystemTheme
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.tokensForTheme
import com.example.ui.ActiveJobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV16UiAndCleaningActionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleTrack(id: Long = 1L, isProcessed: Boolean = false, folder: String = "MUSIC"): AudioTrackItem =
        AudioTrackItem(
            id = id,
            displayName = "track_$id.wav",
            filePath = "/tmp/track_$id.wav",
            format = "WAV",
            codec = "PCM_24",
            sampleRate = 48_000,
            bitDepth = 24,
            channels = 2,
            durationMs = 15_000L,
            sizeBytes = 2_880_000L,
            sha256 = "sha_$id",
            folderCategory = folder,
            isProcessed = isProcessed,
            importedAt = 1_700_000_000_000L + id,
            lastLufs = -14.1,
            lastTruePeakDb = -1.0
        )

    private fun sampleAnalysis(clips: Long = 8L, clipEvents: Int = 3): AnalysisResult = AnalysisResult(
        fileName = "track_1.wav",
        filePath = "/tmp/track_1.wav",
        format = "WAV",
        codec = "PCM_24",
        containerDetails = "RIFF WAVE",
        durationMs = 15_000L,
        sampleRate = 48_000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 2_880_000L,
        samplePeakDbfs = -0.3,
        truePeakDbtp = -0.2,
        rmsDbfs = -15.4,
        lufsIntegrated = -14.0,
        lufsShortTermMax = -11.5,
        loudnessRangeLu = 7.2,
        crestFactorDb = 11.4,
        dcOffsetDb = -46.0,
        dcOffsetLinear = 0.008,
        stereoCorrelation = 0.76,
        clippingSamples = clips,
        clippingEvents = clipEvents,
        silenceRegions = listOf(SilenceRegion(0L, 450L, 450L)),
        totalSilenceMs = 450L,
        spectrumBandsDb = listOf(-19.0, -24.0, -25.0, -26.0, -27.0, -28.0, -30.0, -31.0, -33.0, -24.0),
        waveformPeaks = List(64) { 0.4f },
        sha256 = "sha_1",
        issues = listOf("DC Offset", "Sub Rumble")
    )

    @Test
    fun topBarButtonAccents_areDistinctOnColorThemesAndNeutralOnMonochrome() {
        val studioAccents = tokensForTheme(UaoThemeId.DARK_STUDIO).topBarAccents
        val colors = setOf(
            studioAccents.output,
            studioAccents.workflow,
            studioAccents.floatingPlayer,
            studioAccents.voiceMic,
            studioAccents.smartPopup,
            studioAccents.quickAccess,
            studioAccents.aiLauncher,
            studioAccents.settings
        )
        assertEquals("Each top bar icon button must have a distinct accent color", 8, colors.size)

        val lightAccents = tokensForTheme(UaoThemeId.LIGHT_STUDIO).topBarAccents
        assertEquals(
            8,
            setOf(
                lightAccents.output,
                lightAccents.workflow,
                lightAccents.floatingPlayer,
                lightAccents.voiceMic,
                lightAccents.smartPopup,
                lightAccents.quickAccess,
                lightAccents.aiLauncher,
                lightAccents.settings
            ).size
        )

        val monoAccents = tokensForTheme(UaoThemeId.MONOCHROME_PRO).topBarAccents
        val allMono = listOf(
            monoAccents.output,
            monoAccents.workflow,
            monoAccents.floatingPlayer,
            monoAccents.voiceMic,
            monoAccents.smartPopup,
            monoAccents.quickAccess,
            monoAccents.aiLauncher,
            monoAccents.settings
        )
        allMono.forEach { c ->
            assertEquals("Monochrome accent red/green must match", c.red, c.green, 0.01f)
            assertEquals("Monochrome accent green/blue must match", c.green, c.blue, 0.01f)
        }
    }

    @Test
    fun aiActionBridge_withoutPriorAnalysis_generatesPromptDrivenCleaningActionsAndPatches() {
        val actions = AiActionBridge.buildStructuredActions(
            context = null,
            analysis = null,
            goalPrompt = "Auto-Clean voix vinyle hum 60 Hz"
        )
        assertTrue(actions.isNotEmpty())
        assertTrue(actions.all { it.targetEngine == UaoTargetEngine.CLEANING_ENGINE })
        val ids = actions.map { it.id }.toSet()
        assertTrue("act_dc_hpf" in ids)
        assertTrue("act_dehum" in ids)
        assertTrue("act_click_repair" in ids)
        assertTrue("act_noise_gate" in ids)

        var clean = CleanParams(
            removeDcOffset = false,
            highPassEnabled = false,
            deHumEnabled = false,
            deClipEnabled = false,
            clickRepairEnabled = false,
            noiseGateEnabled = false
        )
        actions.forEach { act ->
            val patch = AiActionBridge.toEnginePatch(act, clean, MasterParams(), EnhanceParams())
            patch.updatedClean?.let { clean = it }
        }
        assertTrue(clean.removeDcOffset)
        assertTrue(clean.highPassEnabled)
        assertEquals(80f, clean.highPassHz, 0.01f)
        assertTrue(clean.deHumEnabled)
        assertEquals(60, clean.deHumHz)
        assertTrue(clean.clickRepairEnabled)
        assertTrue(clean.deClipEnabled)
        assertTrue(clean.noiseGateEnabled)
    }

    @Test
    fun suggestOfflineCleanParams_gentleProfileDoesNotLeaveClickRepairStuckOn() {
        val healthyAnalysis = sampleAnalysis(clips = 0L, clipEvents = 0)
        val (_, gentleParams) = UaoAiService.suggestOfflineCleanParams(
            goalPrompt = "Nettoyage doux recommandé",
            baseParams = CleanParams(clickRepairEnabled = true),
            analysis = healthyAnalysis
        )
        assertFalse(gentleParams.clickRepairEnabled)
        assertTrue(gentleParams.removeDcOffset)
    }

    @Test
    fun audioCleaner_emitsMonotonicWeightedProgressAcrossPasses() {
        val tmpDir = kotlin.io.path.createTempDirectory("uao_clean_prog").toFile()
        try {
            val input = File(tmpDir, "in.wav")
            val output = File(tmpDir, "out.wav")
            val sr = 44_100
            val totalFrames = 4410
            val samples = DoubleArray(totalFrames) { i ->
                0.35 * sin(2.0 * PI * 440.0 * i / sr) + 0.02
            }
            WavCodec.StreamingWavWriter(input, sr, 1, 16).use { writer ->
                writer.writeInterleaved(samples, totalFrames)
            }

            val recorded = mutableListOf<Float>()
            AudioCleaner.cleanWav(
                inputWav = input,
                outputWav = output,
                params = CleanParams(
                    removeDcOffset = true,
                    highPassEnabled = true,
                    deClipEnabled = true,
                    clickRepairEnabled = true
                ),
                preMeasuredDc = 0.02,
                onProgress = { p -> recorded += p }
            )
            assertTrue(output.exists() && output.length() > 44L)
            assertTrue(recorded.size >= 3)
            for (i in 1 until recorded.size) {
                assertTrue("Progress must not move backwards", recorded[i] + 1e-4f >= recorded[i - 1])
            }
            assertTrue(recorded.last() >= 0.99f)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun cleanScreen_calculsButtonNavigatesToCalculationsAndAiActionButtonsRespond() {
        var suggestedPrompt = ""
        val track = sampleTrack(id = 7L)
        val analysis = sampleAnalysis()

        composeRule.setContent {
            UaoSystemTheme(darkTheme = true, themeId = UaoThemeId.DARK_STUDIO) {
                CleanScreen(
                    track = track,
                    params = CleanParams(),
                    outcome = null,
                    aiState = AiUiState.Idle,
                    onAskAi = {},
                    onClearAi = {},
                    onBack = {},
                    onChangeTrack = {},
                    onParamsChange = {},
                    onPreviewAndRun = {},
                    onPlayOutput = { _, _ -> },
                    analysis = analysis,
                    onSuggestCleanSetup = { suggestedPrompt = it }
                )
            }
        }

        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_view_calcs_button"))
        composeRule.onNodeWithTag("clean_view_calcs_button")
            .assertIsDisplayed()
            .assertTextContains("Calculs")
            .performClick()

        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_calculations_send_view"))
        composeRule.onNodeWithTag("clean_calculations_send_view").assertIsDisplayed()
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_send_job_button"))
        composeRule.onNodeWithTag("clean_send_job_button").assertIsDisplayed()

        composeRule.onNodeWithTag("clean_tabs_row")
            .performScrollToNode(hasTestTag("clean_tab_ai"))
        composeRule.onNodeWithTag("clean_tab_ai").performClick()
        composeRule.onNodeWithTag("clean_screen_list")
            .performScrollToNode(hasTestTag("clean_ai_auto_button"))
        composeRule.onNodeWithTag("clean_ai_auto_button").performClick()
        assertTrue(suggestedPrompt.isNotBlank())
    }

    @Test
    fun outputScreen_displaysInProgressWorkAndLatestOutputTrackCard() {
        val outputTrack = sampleTrack(id = 99L, isProcessed = true, folder = "OUTPUT")
        val before = sampleAnalysis(clips = 12L)
        val after = sampleAnalysis(clips = 0L).copy(lufsIntegrated = -14.0, truePeakDbtp = -1.0)
        val outcome = ProcessOutcome(
            outputPath = outputTrack.filePath,
            outputName = outputTrack.displayName,
            beforeAnalysis = before,
            afterAnalysis = after,
            reportId = 5L,
            summary = "Master V9 OK",
            jsonReport = "{}"
        )
        var canceled = false
        var playedPath = ""

        composeRule.setContent {
            UaoSystemTheme(darkTheme = true, themeId = UaoThemeId.DARK_STUDIO) {
                OutputScreen(
                    activeJob = ActiveJobState(
                        running = true,
                        moduleTitle = "02 · Cleaning",
                        stage = "De-Clip en cours…",
                        progress = 0.45f,
                        startedAtMs = 1000L,
                        fileLabel = "track_1.wav"
                    ),
                    studioJobs = listOf(
                        StudioJob(
                            id = "job_1",
                            type = StudioJobType.CLEANING,
                            title = "Cleaning Studio",
                            fileLabel = "track_1.wav",
                            engineName = "AudioCleaner",
                            status = StudioJobStatus.RUNNING,
                            progressFraction = 0.45f,
                            stepLabel = "Passe 2/3"
                        )
                    ),
                    pendingActions = listOf(
                        SmartActionEntry(
                            fileId = "7",
                            fileName = "track_1.wav",
                            moduleId = ModuleType.CLEANING.id,
                            moduleLabel = "Cleaning",
                            visualState = SmartActionVisualState.PENDING_CHANGES,
                            diffs = listOf(PendingParamDiff("dc", "DC Offset", "false", "true"))
                        )
                    ),
                    latestOutcome = outcome,
                    latestOutputTrack = outputTrack,
                    tracks = listOf(sampleTrack(id = 1L), outputTrack),
                    currentlyPlayingPath = null,
                    isPlaying = false,
                    onCancelActiveJob = { canceled = true },
                    onOpenWorkflowCenter = {},
                    onPlayOutput = { p, _ -> playedPath = p },
                    onSelectTrack = {},
                    onOpenModule = {},
                    onOpenLibrary = {}
                )
            }
        }

        composeRule.onNodeWithTag("output_active_job_card").assertIsDisplayed()
        composeRule.onNodeWithTag("output_cancel_active_job").performClick()
        assertTrue(canceled)

        composeRule.onNodeWithTag("output_screen_list")
            .performScrollToNode(hasTestTag("output_latest_track_card"))
        composeRule.onNodeWithTag("output_latest_track_card").assertIsDisplayed()
        composeRule.onNodeWithTag("output_screen_list")
            .performScrollToNode(hasTestTag("output_play_latest_button"))
        composeRule.onNodeWithTag("output_play_latest_button").performClick()
        assertEquals(outputTrack.filePath, playedPath)
    }
}
