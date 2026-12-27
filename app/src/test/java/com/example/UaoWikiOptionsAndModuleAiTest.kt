package com.example

import com.example.core.ai.UaoAiService
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.dsp.SampleAnalysis
import com.example.core.midi.HarmonicAnalysis
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.MetadataDraft
import com.example.core.models.ModuleType
import com.example.core.models.SilenceRegion
import com.example.ui.screens.UAO_WIKI_ENTRIES
import com.example.ui.screens.WikiCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoWikiOptionsAndModuleAiTest {

    private fun sampleTrack(name: String = "lead_vocal_take.wav"): AudioTrackItem = AudioTrackItem(
        id = 42L,
        displayName = name,
        filePath = "/tmp/$name",
        format = "WAV",
        codec = "PCM_16",
        sampleRate = 48000,
        bitDepth = 16,
        channels = 2,
        durationMs = 12000L,
        sizeBytes = 2_304_000L,
        sha256 = "abc123def456",
        artist = "MFTH"
    )

    private fun sampleAnalysis(
        lufs: Double = -22.5,
        truePeak: Double = -0.2,
        corr: Double = 0.08,
        clipSamples: Long = 12L
    ): AnalysisResult = AnalysisResult(
        fileName = "lead_vocal_take.wav",
        filePath = "/tmp/lead_vocal_take.wav",
        format = "WAV",
        codec = "PCM_16",
        containerDetails = "RIFF WAV",
        durationMs = 12000L,
        sampleRate = 48000,
        bitDepth = 16,
        channels = 2,
        bitrateKbps = 1536,
        sizeBytes = 2_304_000L,
        samplePeakDbfs = -0.3,
        truePeakDbtp = truePeak,
        rmsDbfs = -20.0,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 2.0,
        loudnessRangeLu = 10.5,
        crestFactorDb = 11.2,
        dcOffsetDb = -52.0,
        dcOffsetLinear = 0.002,
        stereoCorrelation = corr,
        clippingSamples = clipSamples,
        clippingEvents = 2,
        silenceRegions = listOf(SilenceRegion(0L, 1200L, 1200L), SilenceRegion(10800L, 12000L, 1200L)),
        totalSilenceMs = 2400L,
        spectrumBandsDb = listOf(-21.0, -24.0, -27.0, -25.0, -23.0, -22.0, -31.0, -23.0, -29.0, -35.0),
        waveformPeaks = List(96) { 0.45f },
        sha256 = "abc123def456",
        issues = listOf("Écrêtage détecté", "Corrélation stéréo basse")
    )

    @Test
    fun `wiki covers all 26 modules except self with non-empty bilingual technical guides and zero firebase`() {
        val coveredModules = UAO_WIKI_ENTRIES.mapNotNull { it.module }.toSet()
        val expectedModules = ModuleType.entries.filter { it != ModuleType.HELP_ABOUT }.toSet()
        assertEquals("Wiki must cover every module", expectedModules, coveredModules)

        UAO_WIKI_ENTRIES.forEach { entry ->
            assertTrue("Beginner text missing for ${entry.topic}", entry.beginner.isNotBlank())
            assertTrue("Technical text missing for ${entry.topic}", entry.technical.isNotBlank())
            assertFalse("Firebase reference forbidden in ${entry.topic}", entry.beginner.contains("firebase", true))
            assertFalse("Firebase reference forbidden in ${entry.topic}", entry.technical.contains("firebase", true))
        }
        assertTrue(UAO_WIKI_ENTRIES.any { it.category == WikiCategory.AI_AUTOPILOT })
        assertTrue(UAO_WIKI_ENTRIES.any { it.category == WikiCategory.UI_SETTINGS })
    }

    @Test
    fun `contextual auto engine generates bounded recommendations for modules 13 to 25`() {
        val track = sampleTrack()
        val analysis = sampleAnalysis()

        val editor = ContextualAutoEngine.suggestForAudioEditor(track, analysis)
        assertEquals(ModuleType.AUDIO_EDITOR, editor.module)
        assertNotNull(editor.editorSuggestedRange)
        val range = editor.editorSuggestedRange!!
        assertTrue(range.first in 0f..0.25f && range.second in 0.75f..1f && range.first < range.second)

        val vocal = ContextualAutoEngine.suggestForVocal(track, analysis)
        assertEquals(ModuleType.VOCAL_STUDIO, vocal.module)
        assertNotNull(vocal.vocalParams)
        assertTrue(vocal.vocalParams!!.hpfHz in 75f..120f)
        assertTrue(vocal.vocalParams!!.deEssAmount in 0.2f..0.6f)

        val sample = ContextualAutoEngine.suggestForSample(
            track = track,
            sampleAnalysis = SampleAnalysis(124.0, listOf(0.1f, 0.4f, 0.7f), 12000L),
            analysis = analysis
        )
        assertEquals(ModuleType.SAMPLE_STUDIO, sample.module)
        assertTrue((sample.sampleSuggestedCrossfadeMs ?: 0) in 45..120)

        val fx = ContextualAutoEngine.suggestFxChain(track, analysis)
        assertEquals(ModuleType.FX_RACK, fx.module)
        assertTrue(fx.recommendedFxModules.isNotEmpty())

        val midi = ContextualAutoEngine.suggestForMidi(
            track = track,
            harmonicAnalysis = HarmonicAnalysis("A", "Minor", 0.91, List(12) { 0.2 }, emptyList()),
            analysis = analysis
        )
        assertEquals(ModuleType.MIDI_STUDIO, midi.module)
        assertTrue((midi.midiSuggestedBpm ?: 0) in 90..160)
        assertNotNull(midi.midiSuggestedScale)
        assertNotNull(midi.midiSuggestedRole)

        val live = ContextualAutoEngine.suggestForLive(track, analysis)
        assertEquals(ModuleType.LIVE_CONSOLE, live.module)
        assertNotNull(live.liveParams)
        assertTrue(live.liveParams!!.limiterCeilingDb <= -0.5f)

        val vis = ContextualAutoEngine.suggestForVisualizer(track, 0.96f, 0.95f, 0.05f, analysis)
        assertEquals(ModuleType.VISUALIZER_STUDIO, vis.module)
        assertTrue(vis.shouldProcess)

        val cover = ContextualAutoEngine.suggestForCoverStyle(sampleTrack("electro_club.wav"), analysis)
        assertEquals(ModuleType.COVER_STUDIO, cover.module)
        assertNotNull(cover.coverSuggestedPattern)
        assertNotNull(cover.coverSuggestedPaletteId)

        val proj = ContextualAutoEngine.suggestForProjectRelease(track, analysis)
        assertEquals(ModuleType.PROJECT_MANAGER, proj.module)
        assertTrue(proj.rationale.contains("LUFS") || proj.rationale.contains("Analyse") || proj.rationale.contains("True Peak"))

        val sc = ContextualAutoEngine.suggestForSoundCloud(track, analysis)
        assertEquals(ModuleType.SOUNDCLOUD, sc.module)
        assertTrue(sc.shouldProcess)
    }

    @Test
    fun `ai service builds module specific prompts for newly integrated modules`() {
        val track = sampleTrack()
        val analysis = sampleAnalysis()
        val modules = listOf(
            ModuleType.AUDIO_EDITOR,
            ModuleType.VOCAL_STUDIO,
            ModuleType.SAMPLE_STUDIO,
            ModuleType.FX_RACK,
            ModuleType.MIDI_STUDIO,
            ModuleType.PROJECT_MANAGER,
            ModuleType.LIVE_CONSOLE,
            ModuleType.VISUALIZER_STUDIO,
            ModuleType.COVER_STUDIO,
            ModuleType.SOUNDCLOUD
        )
        val prompts = modules.map { mod ->
            UaoAiService.buildModulePrompt(
                module = mod,
                track = track,
                analysis = analysis,
                compare = null,
                fingerprint = null,
                watermark = null,
                metadata = MetadataDraft(title = "Test", artist = "MFTH"),
                batchSummary = "",
                userQuestion = "Quelle optimisation conseilles-tu ?"
            )
        }
        assertEquals(modules.size, prompts.toSet().size)
        prompts.forEach { p ->
            assertTrue(p.contains("Contexte module:"))
            assertTrue(p.contains("LUFS="))
        }
    }
}
