package com.example

import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.dsp.AudioEditorEngine
import com.example.core.dsp.EditorOpType
import com.example.core.dsp.EditorProjectSnapshot
import com.example.core.dsp.EditorStepRecord
import com.example.core.live.LiveDspParams
import com.example.core.live.LivePreset
import com.example.core.live.LivePresetLoadResult
import com.example.core.live.LivePresetManager
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.SilenceRegion
import com.example.core.projects.ProjectLoadResult
import com.example.core.projects.ProjectStore
import com.example.core.projects.UaoProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoPhase3CreationAndLiveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleTrack(): AudioTrackItem = AudioTrackItem(
        id = 101L,
        displayName = "Atlas_Mix_124.wav",
        filePath = "/tmp/Atlas_Mix_124.wav",
        format = "WAV",
        codec = "PCM_24",
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        durationMs = 180_000L,
        sizeBytes = 51_840_000L,
        sha256 = "phase3hash101",
        artist = "MFTH Studio",
        album = "Studio Session"
    )

    private fun sampleAnalysis(): AnalysisResult = AnalysisResult(
        fileName = "Atlas_Mix_124.wav",
        filePath = "/tmp/Atlas_Mix_124.wav",
        format = "WAV",
        codec = "PCM_24",
        containerDetails = "RIFF WAV",
        durationMs = 180_000L,
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 51_840_000L,
        samplePeakDbfs = -0.4,
        truePeakDbtp = -0.3,
        rmsDbfs = -18.5,
        lufsIntegrated = -16.5,
        lufsShortTermMax = -14.2,
        loudnessRangeLu = 9.5,
        crestFactorDb = 11.2,
        dcOffsetDb = -60.0,
        dcOffsetLinear = 0.001,
        stereoCorrelation = 0.72,
        clippingSamples = 0L,
        clippingEvents = 0,
        silenceRegions = listOf(SilenceRegion(0L, 600L, 600L)),
        totalSilenceMs = 600L,
        spectrumBandsDb = listOf(-24.0, -22.0, -23.0, -22.0, -20.0, -21.0, -24.0, -26.0, -30.0, -34.0),
        waveformPeaks = List(96) { 0.5f },
        sha256 = "phase3hash101",
        issues = emptyList()
    )

    @Test
    fun editorStepRecordPreservesGainAndFadeForUndoRedoAndJsonExport() {
        val gainStep = EditorStepRecord(
            op = EditorOpType.GAIN,
            startFraction = 0.15f,
            endFraction = 0.85f,
            paramDb = -3.5f,
            fadeMs = 750
        )
        val snap = EditorProjectSnapshot(
            trackName = "Atlas_Mix_124.wav",
            startFraction = gainStep.startFraction,
            endFraction = gainStep.endFraction,
            markers = listOf(0.25f, 0.75f),
            history = listOf(gainStep)
        )
        val json = AudioEditorEngine.exportProjectJson(snap)
        assertTrue(json.contains("\"op\": \"GAIN\""))
        assertTrue(json.contains("-3.5"))
        assertTrue(json.contains("750"))
        assertEquals(-3.5f, gainStep.paramDb, 0.001f)
        assertEquals(750, gainStep.fadeMs)
    }

    @Test
    fun livePresetManagerSavesLoadsAndDuplicatesSafely() {
        val dir = tempFolder.newFolder("live_presets")
        val initial = LivePresetManager.loadAllDetailed(dir)
        assertTrue(initial is LivePresetLoadResult.Empty)

        val custom = LivePreset(
            name = "Moroccan Club",
            category = "Custom",
            isFavorite = true,
            params = LiveDspParams(lowEqDb = 1.8f, compRatio = 3.0f, limiterCeilingDb = -0.9f)
        )
        val combined = LivePresetManager.BUILT_IN_PRESETS + custom
        LivePresetManager.saveCustom(dir, combined)

        val reloaded = LivePresetManager.loadAllDetailed(dir)
        assertTrue(reloaded is LivePresetLoadResult.Loaded)
        val loadedList = (reloaded as LivePresetLoadResult.Loaded).presets
        val found = loadedList.firstOrNull { it.name == "Moroccan Club" }
        assertNotNull(found)
        assertEquals(1.8f, found!!.params.lowEqDb, 0.01f)

        val dup = LivePresetManager.duplicate(found)
        assertNotEquals(found.id, dup.id)
        assertTrue(dup.name.contains("Moroccan Club"))
    }

    @Test
    fun projectStoreCreatesRestoresSnapshotsAndPersistsRoundTrip() {
        val dir = tempFolder.newFolder("projects")
        val created = ProjectStore.createSnapshot(
            UaoProject(
                title = "Sahara Groove",
                artist = "Mahmoud Zuine",
                masteringStyle = "UNIVERSAL",
                bpm = 122,
                notes = "Initial mix"
            ),
            "v1"
        )
        val edited = created.copy(masteringStyle = "FIRE", bpm = 128, notes = "Club pass")
        val withV2 = ProjectStore.createSnapshot(edited, "v2")
        assertEquals(2, withV2.snapshots.size)

        val restored = ProjectStore.restoreSnapshot(withV2, 1)
        assertEquals("UNIVERSAL", restored.masteringStyle)
        assertEquals(122, restored.bpm)

        ProjectStore.saveAll(dir, listOf(restored))
        val loaded = ProjectStore.loadAllDetailed(dir)
        assertTrue(loaded is ProjectLoadResult.Loaded)
        assertEquals(1, (loaded as ProjectLoadResult.Loaded).projects.size)
    }

    @Test
    fun contextualAutoEngineSupportsCreationAndLiveModules() {
        val track = sampleTrack()
        val analysis = sampleAnalysis()

        val ed = ContextualAutoEngine.suggestForAudioEditor(track, analysis)
        val voc = ContextualAutoEngine.suggestForVocal(track, analysis)
        val samp = ContextualAutoEngine.suggestForSample(track, null, analysis)
        val fx = ContextualAutoEngine.suggestFxChain(track, analysis)
        val midi = ContextualAutoEngine.suggestForMidi(track, null, analysis)
        val live = ContextualAutoEngine.suggestForLive(track, analysis)
        val vis = ContextualAutoEngine.suggestForVisualizer(track, peakL = 0.85f, peakR = 0.82f, correlation = 0.72f, analysis = analysis)
        val proj = ContextualAutoEngine.suggestForProjectRelease(track, analysis)

        listOf(ed, voc, samp, fx, midi, live, vis, proj).forEach { s ->
            assertTrue("Suggestion title must not be blank", s.title.isNotBlank())
            assertTrue("Suggestion rationale must not be blank", s.rationale.isNotBlank())
        }
        assertNotNull(live.liveParams)
    }
}
