package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiCapability
import com.example.core.ai.AiProviderId
import com.example.core.ai.UaoAiService
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.ui.ActiveJobState
import com.example.ui.components.AiCommandAction
import com.example.ui.components.AiCommandCenterHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase4UnifiedAiCommandCenterTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sampleAnalysis() = AnalysisResult(
        fileName = "Demo_Master_Check.wav",
        filePath = "/tmp/demo.wav",
        format = "WAV",
        codec = "PCM 24-bit",
        containerDetails = "RIFF WAVE",
        durationMs = 180_000L,
        sampleRate = 48_000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 25_000_000L,
        samplePeakDbfs = 0.0,
        truePeakDbtp = 0.4,
        rmsDbfs = -10.8,
        lufsIntegrated = -9.2,
        lufsShortTermMax = -7.5,
        loudnessRangeLu = 4.1,
        crestFactorDb = 8.4,
        dcOffsetDb = -74.0,
        dcOffsetLinear = 0.0002,
        stereoCorrelation = 0.88,
        clippingSamples = 18L,
        clippingEvents = 3,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -18.0 },
        waveformPeaks = List(96) { 0.5f },
        sha256 = "abc123",
        issues = listOf("Réduire le true peak sous -1.0 dBTP"),
        analyzedAt = 123456L
    )

    private fun sampleTrack() = AudioTrackItem(
        id = 1L,
        displayName = "Demo_Master_Check.wav",
        filePath = "/tmp/demo.wav",
        format = "WAV",
        codec = "PCM 24-bit",
        sampleRate = 48_000,
        bitDepth = 24,
        channels = 2,
        durationMs = 180_000L,
        sizeBytes = 25_000_000L,
        sha256 = "abc123",
        lastLufs = -9.2,
        lastTruePeakDb = 0.4
    )

    @Test
    fun quickStudioCommandsExposeAllCoreActionsWithoutDuplicates() {
        val cmds = AiCommandCenterHelper.quickStudioCommands()
        assertTrue("Expected at least 16 wired commands, got ${cmds.size}", cmds.size >= 16)
        assertEquals("Command IDs must be unique", cmds.size, cmds.map { it.id }.toSet().size)

        val labels = cmds.map { it.label }
        listOf(
            "Analyse", "Diagnostic", "Workflow", "Presets",
            "Nettoyer", "Restaurer", "Master", "Convertir",
            "Tags", "Pochette", "Fingerprinting", "Watermark",
            "Export", "Comparer", "Calculs Léa", "Rapports"
        ).forEach { expected ->
            assertTrue("Missing command: $expected", expected in labels)
        }

        cmds.filter { it.action == AiCommandAction.OPEN_MODULE }.forEach { cmd ->
            assertTrue("OPEN_MODULE command ${cmd.id} must specify targetModule", cmd.targetModule != null)
        }
    }

    @Test
    fun buildContextualPromptIncludesModuleTrackMetricsAndActiveJob() {
        val prompt = AiCommandCenterHelper.buildContextualAiPrompt(
            userPrompt = "Optimise pour Spotify",
            activeModule = ModuleType.MASTER,
            activeTrack = sampleTrack(),
            latestAnalysis = sampleAnalysis(),
            activeJob = ActiveJobState(running = true, moduleTitle = "Mastering", stage = "Limiteur", progress = 0.6f)
        )
        assertTrue(prompt.contains(ModuleType.MASTER.title))
        assertTrue(prompt.contains("Demo_Master_Check.wav"))
        assertTrue(prompt.contains("-9.20"))
        assertTrue(prompt.contains("0.40"))
        assertTrue(prompt.contains("Mastering"))
        assertTrue(prompt.contains("60%"))
        assertTrue(prompt.contains("Optimise pour Spotify"))
    }

    @Test
    fun capabilityRoutingMatchesModuleAndPrompt() {
        assertEquals(AiCapability.MASTERING_ADVICE, AiCommandCenterHelper.capabilityForPrompt("cible -14 LUFS", ModuleType.ANALYZE))
        assertEquals(AiCapability.METADATA_REVIEW, AiCommandCenterHelper.capabilityForPrompt("aide", ModuleType.METADATA))
        assertEquals(AiCapability.DIAGNOSIS, AiCommandCenterHelper.capabilityForPrompt("réduire le bruit", null))
        assertEquals(AiCapability.PLANNING, AiCommandCenterHelper.capabilityForPrompt("plan workflow complet", null))
        assertEquals(AiCapability.TEXT_CHAT, AiCommandCenterHelper.capabilityForPrompt("bonjour", null))
    }

    @Test
    fun contextualSuggestionsStayRelevantAndBounded() {
        val withAnalysis = AiCommandCenterHelper.contextualSuggestions(ModuleType.MASTER, sampleAnalysis())
        assertEquals(3, withAnalysis.size)
        assertTrue(withAnalysis.first().contains("-9.2"))

        val withoutAnalysis = AiCommandCenterHelper.contextualSuggestions(null, null)
        assertEquals(3, withoutAnalysis.size)
        assertTrue(withoutAnalysis.first().contains("analyser", ignoreCase = true))
    }

    @Test
    fun streamAdviceRoutedUsesOfflineEngineInStrictOfflineModeAndBuildsActions() = runBlocking {
        val cfg = AIProviderManager.getGlobalConfig(context)
        AIProviderManager.setGlobalConfig(context, cfg.copy(strictOfflineMode = true, useLoadedLocalGgufFirst = false))

        var streamed = ""
        val (reply, providerId) = UaoAiService.streamAdviceRouted(
            context = context,
            prompt = "Diagnostique cette piste -9.2 LUFS",
            capability = AiCapability.DIAGNOSIS
        ) { chunk -> streamed = chunk }

        assertEquals(AiProviderId.UAO_SMART_INTELLIGENCE.id, providerId)
        assertTrue(reply.isNotBlank())
        assertEquals(reply, streamed)

        val actions = UaoAiService.evaluateSmartActions(
            context = context,
            analysis = sampleAnalysis(),
            goalPrompt = "Master streaming -14 LUFS"
        )
        assertFalse("Expected structured DSP actions for clipping loud analysis", actions.isEmpty())
        assertTrue(actions.all { it.parameters.isNotEmpty() || it.targetEngine.module in ModuleType.entries })
    }

    @Test
    fun cancellingCommandCenterStreamPropagatesCancellation() = runBlocking {
        var cancelledProperly = false
        val job = async {
            try {
                delay(500)
                UaoAiService.streamAdviceRouted(context, "test", AiCapability.DIAGNOSIS) {}
            } catch (_: CancellationException) {
                cancelledProperly = true
                throw CancellationException("cancelled")
            }
        }
        delay(30)
        job.cancelAndJoin()
        assertTrue(cancelledProperly)
    }
}
