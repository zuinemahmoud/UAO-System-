package com.example

import com.example.core.audio.SoftSynth
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.live.LivePresetManager
import com.example.core.mastering.V10ProcessingCatalog
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.EnhanceProfile
import com.example.core.models.ModuleType
import com.example.ui.ActiveJobState
import com.example.ui.theme.UaoThemeId
import com.example.ui.theme.colorSchemeForTheme
import com.example.ui.theme.tokensForTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoThemesPresetsLeaTest {

    @Test
    fun allFourteenThemesHaveDistinctIdsLabelsAndSchemes() {
        val entries = UaoThemeId.entries
        assertTrue(entries.size >= 22)
        assertEquals(entries.size, entries.map { it.name }.toSet().size)
        assertEquals(entries.size, entries.map { it.label }.toSet().size)
        assertTrue(entries.count { it.isMonochrome } >= 7)

        entries.forEach { tid ->
            assertEquals(tid, UaoThemeId.fromId(tid.name))
            assertTrue("Subtitle blank for ${tid.name}", tid.subtitle.isNotBlank())
            val cs = colorSchemeForTheme(tid)
            val tokens = tokensForTheme(tid)
            assertEquals(cs.primary, tokens.primary)
            assertTrue("Primary == Background in ${tid.name}", cs.primary != cs.background)
            assertTrue("OnSurface == Surface in ${tid.name}", cs.onSurface != cs.surface)
        }
    }

    @Test
    fun enrichedPresetCatalogsHaveValidUniqueEntriesAndParamBounds() {
        // V10 Mastering / Restoration presets
        val v10Presets = V10ProcessingCatalog.builtInPresets()
        assertTrue("Expected >= 22 V10 presets, got ${v10Presets.size}", v10Presets.size >= 22)
        assertEquals(v10Presets.size, v10Presets.map { it.id }.toSet().size)

        val effectsById = V10ProcessingCatalog.allEffects.associateBy { it.id }
        v10Presets.forEach { preset ->
            assertTrue("Preset ${preset.id} has no nodes", preset.nodes.isNotEmpty())
            preset.nodes.forEach { node ->
                val spec = effectsById[node.effectId]
                assertNotNull("Unknown effectId '${node.effectId}' in preset '${preset.id}'", spec)
                val paramMap = spec!!.params.associateBy { it.key }
                node.params.forEach { (key, value) ->
                    val pSpec = paramMap[key]
                    assertNotNull("Unknown param '$key' on '${node.effectId}' in preset '${preset.id}'", pSpec)
                    assertTrue(
                        "Param '$key'=$value out of range [${pSpec!!.min}, ${pSpec.max}] in preset '${preset.id}'",
                        value in pSpec.min..pSpec.max
                    )
                }
            }
        }

        // LIVE Console presets
        val livePresets = LivePresetManager.BUILT_IN_PRESETS
        assertTrue("Expected >= 12 LIVE presets, got ${livePresets.size}", livePresets.size >= 12)
        assertEquals(livePresets.size, livePresets.map { it.id }.toSet().size)

        // MIDI SoftSynth presets
        val synthPresets = SoftSynth.BUILT_IN_PRESETS
        assertTrue("Expected >= 15 Synth presets, got ${synthPresets.size}", synthPresets.size >= 15)
        assertEquals(synthPresets.size, synthPresets.map { it.id }.toSet().size)

        // Enhance profiles
        assertTrue("Expected >= 10 Enhance profiles", EnhanceProfile.entries.size >= 10)
    }

    @Test
    fun leaWorkflowEngineCalculatesMetricsAndPrioritizesQueries() {
        val sampleTrack = AudioTrackItem(
            id = 42L,
            displayName = "demo_mix.wav",
            filePath = "/tmp/demo_mix.wav",
            format = "wav",
            codec = "pcm_s24le",
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            durationMs = 180_000L,
            sizeBytes = 25_000_000L,
            sha256 = "abc123",
            lastLufs = -19.5,
            lastTruePeakDb = 0.4,
            lastClippingCount = 12L
        )
        val sampleAnalysis = AnalysisResult(
            fileName = "demo_mix.wav",
            filePath = "/tmp/demo_mix.wav",
            format = "wav",
            codec = "pcm_s24le",
            containerDetails = "RIFF WAV",
            durationMs = 180_000L,
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            bitrateKbps = 2304,
            sizeBytes = 25_000_000L,
            samplePeakDbfs = 0.0,
            truePeakDbtp = 0.4,
            rmsDbfs = -17.0,
            lufsIntegrated = -19.5,
            lufsShortTermMax = -16.0,
            loudnessRangeLu = 7.5,
            crestFactorDb = 17.0,
            dcOffsetDb = -36.0,
            dcOffsetLinear = 0.015,
            stereoCorrelation = 0.15,
            clippingSamples = 12L,
            clippingEvents = 4,
            silenceRegions = emptyList(),
            totalSilenceMs = 0L,
            spectrumBandsDb = List(10) { -18.0 },
            waveformPeaks = List(96) { 0.5f },
            sha256 = "abc123",
            issues = listOf("Clipping detected")
        )

        val defaultPlans = LeaWorkflowEngine.proposeWorkflows(
            track = sampleTrack,
            analysis = sampleAnalysis,
            availableRamMb = 600L,
            totalRamMb = 2048L
        )
        assertTrue(defaultPlans.size >= 5)
        // Clipping + DC detected -> restoration rescue should be top priority
        assertEquals("lea_restore_rescue", defaultPlans.first().id)
        assertTrue(defaultPlans.first().recommendedCleanParams?.deClipEnabled == true)
        assertTrue(defaultPlans.first().calculations.any { it.isWarning })

        val streaming = defaultPlans.first { it.id == "lea_streaming_14" }
        assertEquals(ModuleType.MASTER, streaming.targetModule)
        assertTrue(streaming.calculations.any { it.value.contains("+5.5 dB") })
        assertEquals(140f, streaming.recommendedMasterParams?.monoMakerHz)
        assertTrue(streaming.calculations.any { it.value.contains("512 frames") })

        val podcastPlans = LeaWorkflowEngine.proposeWorkflows(
            track = sampleTrack,
            analysis = sampleAnalysis,
            userQuery = "podcast voix broadcast",
            availableRamMb = 3500L,
            totalRamMb = 8192L
        )
        assertEquals("lea_podcast_voice", podcastPlans.first().id)
        assertNotNull(podcastPlans.first().recommendedEnhanceParams)
        assertTrue(podcastPlans.first().calculations.any { it.value.contains("4096 frames") })
    }

    @Test
    fun activeJobStateResolvesTargetModule() {
        assertEquals(ModuleType.MASTER, ActiveJobState(running = true, moduleTitle = "Mastering V9").resolvedModule())
        assertEquals(ModuleType.CLEANING, ActiveJobState(running = true, moduleTitle = "Clean & Restore").resolvedModule())
        assertEquals(ModuleType.EXPORT, ActiveJobState(running = true, moduleTitle = "FLAC Export").resolvedModule())
        assertEquals(ModuleType.QUICK_ACTIONS, ActiveJobState(running = true, moduleTitle = "Custom", moduleType = ModuleType.QUICK_ACTIONS).resolvedModule())
    }
}
