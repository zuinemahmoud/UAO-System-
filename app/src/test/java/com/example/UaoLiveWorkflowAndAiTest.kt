package com.example

import com.example.core.live.LiveAiCopilotParser
import com.example.core.live.LiveAiReactionEngine
import com.example.core.live.LiveAiReactionLevel
import com.example.core.live.LiveAiTransportCmd
import com.example.core.live.LiveAudioPlayer
import com.example.core.live.LiveAudioTelemetry
import com.example.core.live.LiveCustomWorkflow
import com.example.core.live.LiveDspChain
import com.example.core.live.LiveDspParams
import com.example.core.live.LivePlaybackStatus
import com.example.core.live.LivePreset
import com.example.core.live.LivePresetManager
import com.example.core.live.LiveWorkflowStore
import com.example.core.models.ModuleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UaoLiveWorkflowAndAiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun liveDsp_highPassAttenuatesSubBass_andStereoWidthZeroProducesMono() {
        val sr = 48000
        val frames = 4096

        fun rms(buf: FloatArray): Double {
            var s = 0.0
            for (v in buf) s += v * v
            return sqrt(s / buf.size)
        }

        // 1) Low 40 Hz sine should be strongly attenuated by 140 Hz HPF
        val subBuf = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val v = (0.5 * sin(2.0 * PI * 40.0 * f / sr)).toFloat()
            subBuf[f * 2] = v
            subBuf[f * 2 + 1] = v
        }
        val origRms = rms(subBuf)
        val chain = LiveDspChain(sr)
        chain.updateParams(LiveDspParams(highPassHz = 140f, compRatio = 1f))
        chain.processInterleaved(subBuf, frames, channels = 2)
        val hpfRms = rms(subBuf.copyOfRange(frames, frames * 2)) // after settle
        assertTrue("HPF 140 Hz must attenuate 40 Hz significantly (orig=$origRms, hpf=$hpfRms)", hpfRms < origRms * 0.35)

        // 2) Stereo width = 0 collapses L/R difference to mono
        val stBuf = FloatArray(frames * 2)
        for (f in 0 until frames) {
            stBuf[f * 2] = (0.4 * sin(2.0 * PI * 440.0 * f / sr)).toFloat()
            stBuf[f * 2 + 1] = (-0.4 * sin(2.0 * PI * 440.0 * f / sr)).toFloat()
        }
        val monoChain = LiveDspChain(sr)
        monoChain.updateParams(LiveDspParams(stereoWidth = 0f, compRatio = 1f))
        monoChain.processInterleaved(stBuf, frames, channels = 2)
        val diff = abs(stBuf[(frames - 1) * 2] - stBuf[(frames - 1) * 2 + 1])
        assertTrue("Stereo width 0 should collapse out-of-phase signal to mono (diff=$diff)", diff < 0.01f)
    }

    @Test
    fun liveAiReaction_reportsRealStatesAndActionableFixes() {
        val stopped = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = false),
            telemetry = LiveAudioTelemetry(),
            params = LiveDspParams()
        )
        assertEquals(LiveAiReactionLevel.IDLE, stopped.level)

        val clip = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = true),
            telemetry = LiveAudioTelemetry(peakL = 0.999f, peakR = 0.98f, rmsL = 0.5f, rmsR = 0.5f, limiterGrDb = -7.5f),
            params = LiveDspParams(outputGainDb = 2f)
        )
        assertEquals(LiveAiReactionLevel.CRITICAL, clip.level)
        assertEquals("CLIP", clip.badge)
        assertNotNull(clip.optionalQuickFix)
        val fixed = clip.optionalQuickFix!!.invoke(LiveDspParams(outputGainDb = 2f))
        assertEquals(0f, fixed.outputGainDb, 0.01f)

        val phase = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = true),
            telemetry = LiveAudioTelemetry(peakL = 0.4f, peakR = 0.4f, rmsL = 0.15f, rmsR = 0.15f, correlation = -0.35f),
            params = LiveDspParams(stereoWidth = 1.4f)
        )
        assertEquals(LiveAiReactionLevel.ATTENTION, phase.level)
        assertEquals("Φ!", phase.badge)
        assertEquals(0.85f, phase.optionalQuickFix!!.invoke(LiveDspParams(stereoWidth = 1.4f)).stereoWidth, 0.01f)

        val bassBands = FloatArray(12) { idx -> if (idx < 4) 0.85f else 0.25f }
        val sub = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = true),
            telemetry = LiveAudioTelemetry(peakL = 0.5f, peakR = 0.5f, rmsL = 0.2f, rmsR = 0.2f, correlation = 0.9f),
            params = LiveDspParams(highPassHz = 0f),
            fftBands = bassBands
        )
        assertEquals(LiveAiReactionLevel.ATTENTION, sub.level)
        assertEquals("SUB", sub.badge)
        assertEquals(65f, sub.optionalQuickFix!!.invoke(LiveDspParams()).highPassHz, 0.01f)

        val balanced = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = true),
            telemetry = LiveAudioTelemetry(peakL = 0.5f, peakR = 0.5f, rmsL = 0.18f, rmsR = 0.18f, correlation = 0.88f, compGrDb = -1.2f, limiterGrDb = -0.4f),
            params = LiveDspParams()
        )
        assertEquals(LiveAiReactionLevel.NOMINAL, balanced.level)
        assertEquals("OK", balanced.badge)
    }

    @Test
    fun livePresetManager_roundTripsExtendedFields() {
        val original = LivePreset(
            id = "custom_ext_1",
            name = "Club Wide",
            params = LiveDspParams(
                highPassHz = 65f,
                stereoWidth = 1.35f,
                targetLufs = -11.5f,
                aiReactionSensitivity = 1.4f,
                fftSmoothing = 0.55f,
                monoFoldDown = true
            )
        )
        val json = LivePresetManager.exportToJson(listOf(original))
        val parsed = LivePresetManager.parsePresetsJson(json)
        assertEquals(1, parsed.size)
        val p = parsed.first().params
        assertEquals(65f, p.highPassHz, 0.01f)
        assertEquals(1.35f, p.stereoWidth, 0.01f)
        assertEquals(-11.5f, p.targetLufs, 0.01f)
        assertEquals(1.4f, p.aiReactionSensitivity, 0.01f)
        assertEquals(0.55f, p.fftSmoothing, 0.01f)
        assertTrue(p.monoFoldDown)
    }

    @Test
    fun liveWorkflowStore_persistsAndConvertsToLeaWorkflowPlan() {
        val dir = tempFolder.newFolder("projects")
        val wf = LiveCustomWorkflow(
            name = "Live Studio Test",
            category = "Master",
            targetModule = ModuleType.MASTER,
            sourceTrackName = "demo.wav",
            lastTelemetrySummary = "Équilibre nominal",
            params = LiveDspParams(
                highPassHz = 55f,
                lowEqDb = 2.0f,
                midEqDb = -1.0f,
                highEqDb = 1.5f,
                stereoWidth = 1.25f,
                compThresholdDb = -16f,
                compRatio = 3.0f,
                saturationDrive = 0.2f,
                limiterCeilingDb = -0.8f,
                targetLufs = -12.5f
            )
        )
        LiveWorkflowStore.addOrUpdate(dir, wf)
        val loaded = LiveWorkflowStore.load(dir)
        assertEquals(1, loaded.size)
        assertEquals("Live Studio Test", loaded.first().name)

        val plan = loaded.first().toLeaWorkflowPlan()
        assertEquals(ModuleType.MASTER, plan.targetModule)
        assertEquals(-12.5f, plan.targetLufs ?: 0f, 0.01f)
        assertEquals(-0.8f, plan.ceilingDbtp ?: 0f, 0.01f)
        val masterParams = plan.recommendedMasterParams
        assertNotNull(masterParams)
        assertNotNull(plan.recommendedCleanParams)
        assertEquals(55f, masterParams!!.highPassHz, 0.01f)
        assertEquals(1.25f, masterParams.stereoWidth, 0.01f)
        assertTrue(plan.steps.size >= 3)

        val afterDelete = LiveWorkflowStore.delete(dir, wf.id)
        assertTrue(afterDelete.isEmpty())
    }

    @Test
    fun multiSelect_inversion_flipsSelectionAcrossTrackPool() {
        val allIds = setOf(101L, 102L, 103L, 104L, 105L)
        val selected = setOf(101L, 103L)

        val inverted = allIds.filter { it !in selected }.toSet()
        assertEquals(setOf(102L, 104L, 105L), inverted)

        val doubleInverted = allIds.filter { it !in inverted }.toSet()
        assertEquals(selected, doubleInverted)

        val fromEmpty = allIds.filter { it !in emptySet<Long>() }.toSet()
        assertEquals(allIds, fromEmpty)

        val fromFull = allIds.filter { it !in allIds }.toSet()
        assertTrue(fromFull.isEmpty())
    }

    @Test
    fun liveAiCopilotParser_parsesStructuredJsonAndStripsStreamingTagsSafely() {
        val partialRaw = "Voici le réglage idéal pour ton mix :\n[UAO_LIVE_ACTION]{\"dspPatch\":{\"highPassHz\":80"
        assertEquals("Voici le réglage idéal pour ton mix :", LiveAiCopilotParser.stripActionMarkupForDisplay(partialRaw))

        val completedRaw = """
            J'ai nettoyé le bas du spectre et préparé ton workflow Spotify.
            [UAO_LIVE_ACTION]{
              "dspPatch": {"highPassHz": 75, "lowEqDb": -2.5, "stereoWidth": 1.3, "limiterCeilingDb": -1.0, "targetLufs": -14.0, "outputGainDb": 99.0},
              "transport": "MONO_OFF",
              "targetModule": "MASTER",
              "workflow": {"name": "Spotify Club Live", "category": "Master", "targetModule": "MASTER", "description": "HPF 75Hz + -14 LUFS"}
            }[/UAO_LIVE_ACTION]
        """.trimIndent()

        val reaction = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = true),
            telemetry = LiveAudioTelemetry(peakL = 0.5f, peakR = 0.5f, rmsL = 0.18f, rmsR = 0.18f),
            params = LiveDspParams()
        )
        val (display, bundle) = LiveAiCopilotParser.parseAssistantResponse(
            rawReply = completedRaw,
            userQuery = "Nettoie le sub et fais un workflow Spotify",
            currentParams = LiveDspParams(monoFoldDown = true),
            reaction = reaction,
            track = null,
            analysis = null
        )

        assertTrue(display.contains("J'ai nettoyé le bas du spectre"))
        assertTrue("[UAO_LIVE_ACTION]" !in display)
        val dsp = bundle?.dspPatch
        assertNotNull(dsp)
        requireNotNull(dsp)
        assertEquals(75f, dsp.highPassHz, 0.01f)
        assertEquals(-2.5f, dsp.lowEqDb, 0.01f)
        assertEquals(1.3f, dsp.stereoWidth, 0.01f)
        // Clamped output gain (never exceeds +6 dB)
        assertEquals(6.0f, dsp.outputGainDb, 0.01f)
        assertEquals(LiveAiTransportCmd.MONO_OFF, bundle.transportCmd)
        val wf = bundle.workflow
        assertNotNull(wf)
        assertEquals("Spotify Club Live", wf!!.name)
        assertEquals(ModuleType.MASTER, wf.targetModule)
    }

    @Test
    fun liveAiCopilotParser_frenchNaturalLanguageFallbackBuildsDspPatchAndWorkflow() {
        val reaction = LiveAiReactionEngine.evaluate(
            status = LivePlaybackStatus(isPlaying = true),
            telemetry = LiveAudioTelemetry(peakL = 0.995f, peakR = 0.95f, rmsL = 0.45f, rmsR = 0.45f, limiterGrDb = -7.0f),
            params = LiveDspParams()
        )

        val (reply, bundle) = LiveAiCopilotParser.parseAssistantResponse(
            rawReply = "",
            userQuery = "Enlève le sub à 85 hz, rends ça plus large et crée un workflow Master Spotify",
            currentParams = LiveDspParams(),
            reaction = reaction,
            track = null,
            analysis = null
        )

        assertTrue(reply.isNotBlank())
        val dsp = bundle?.dspPatch
        assertNotNull(dsp)
        requireNotNull(dsp)
        assertEquals(85f, dsp.highPassHz, 0.01f)
        assertTrue(dsp.stereoWidth > 1.05f)
        assertEquals(-14.0f, dsp.targetLufs, 0.01f)
        val wf = bundle.workflow
        assertNotNull(wf)
        val plan = wf!!.toLeaWorkflowPlan()
        assertEquals(ModuleType.MASTER, plan.targetModule)
        assertEquals(-14.0f, plan.targetLufs ?: 0f, 0.01f)
    }

    @Test
    fun liveAudioPlayer_liveParamsFlowReflectsUpdatesImmediately() {
        val custom = LiveDspParams(highPassHz = 72f, lowEqDb = -1.5f, stereoWidth = 1.25f)
        LiveAudioPlayer.updateParams(custom)
        assertEquals(72f, LiveAudioPlayer.liveParams.value.highPassHz, 0.01f)
        assertEquals(1.25f, LiveAudioPlayer.liveParams.value.stereoWidth, 0.01f)
        LiveAudioPlayer.updateParams(LiveDspParams())
    }
}
