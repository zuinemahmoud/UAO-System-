package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioEditorEngine
import com.example.core.dsp.EditorOpType
import com.example.core.dsp.MultitrackLayer
import com.example.core.dsp.SampleStudioEngine
import com.example.core.dsp.VocalParams
import com.example.core.dsp.VocalPreset
import com.example.core.dsp.VocalStudioEngine
import com.example.core.midi.MidiEngine
import com.example.core.midi.MidiNoteEvent
import com.example.core.midi.MidiPattern
import com.example.core.models.ModuleType
import com.example.core.models.SyntheticSignalType
import com.example.core.projects.ProjectStore
import com.example.core.projects.UaoProject
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoDeepMissionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun audioAnalyzer_countsStereoChannelClippingPerChannel() {
        val wav = tempFolder.newFile("r_clip.wav")
        val sr = 44100
        val frames = 1000
        WavCodec.StreamingWavWriter(wav, sr, 2, 16).use { writer ->
            val buf = DoubleArray(frames * 2)
            for (f in 0 until frames) {
                buf[f * 2] = 0.0 // Left is quiet
                buf[f * 2 + 1] = if (f in 100..119) 1.0 else 0.1 // Right clips contiguously for 20 frames
            }
            writer.writeInterleaved(buf, frames)
        }
        val res = AudioAnalyzer.analyzeWav(wav)
        assertEquals(20L, res.clippingSamples)
        assertEquals(1, res.clippingEvents)
    }

    @Test
    fun editorEngine_streamedReverseAndCrossfadeAndMixdownWork() {
        val a = tempFolder.newFile("track_a.wav")
        val b = tempFolder.newFile("track_b.wav")
        WavCodec.generateSyntheticWav(a, SyntheticSignalType.CALIBRATION_SINE, 44100, 1.0, 2, 16)
        WavCodec.generateSyntheticWav(b, SyntheticSignalType.DYNAMIC_CHORD, 44100, 1.0, 2, 16)
        val hashA = PathSecurity.sha256(a)
        val hashB = PathSecurity.sha256(b)

        val rev = tempFolder.newFile("rev.wav")
        val revFrames = AudioEditorEngine.applyOperation(a, rev, EditorOpType.REVERSE, 0f, 1f)
        assertEquals(44100L, revFrames)
        assertTrue(AudioQualityVerifier.verifyWavOutput(a, hashA, rev).passed)

        val xfade = tempFolder.newFile("xfade.wav")
        val xfFrames = AudioEditorEngine.crossfadeJoinWav(a, b, xfade, crossfadeMs = 200)
        assertTrue(xfFrames in 78000L..81000L)
        assertTrue(WavCodec.readHeader(xfade).durationMs in 1700L..1900L)

        val mix = tempFolder.newFile("mix.wav")
        val mixFrames = AudioEditorEngine.mixTracksWav(
            listOf(
                MultitrackLayer(a, "A", gainDb = -3f, pan = -0.3f, mute = false, solo = false),
                MultitrackLayer(b, "B", gainDb = -3f, pan = 0.3f, mute = false, solo = false)
            ),
            mix,
            sampleRate = 44100
        )
        assertEquals(44100L, mixFrames)
        assertEquals(hashA, PathSecurity.sha256(a))
        assertEquals(hashB, PathSecurity.sha256(b))
    }

    @Test
    fun vocalAndSampleEngines_cleanupTempAndExportLoopAndPitchShift() {
        val src = tempFolder.newFile("vocal_src.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, 44100, 1.5, 2, 16)
        val hashSrc = PathSecurity.sha256(src)

        val vocOut = tempFolder.newFile("voc_out.wav")
        VocalStudioEngine.processWav(
            src, vocOut,
            VocalParams(
                presetName = VocalPreset.LEAD_VOCAL.label,
                reverbMix = 0.15f,
                delayMs = 120f,
                normalizeToMinus1Db = true
            )
        )
        assertTrue(vocOut.exists() && vocOut.length() > 1000L)
        assertFalse(File(vocOut.parentFile, "${vocOut.name}.tmp_raw").exists())
        assertTrue(AudioQualityVerifier.verifyWavOutput(src, hashSrc, vocOut).passed)

        val shifted = tempFolder.newFile("shifted.wav")
        SampleStudioEngine.pitchShiftWav(src, shifted, semitones = 12f)
        val shiftedHdr = WavCodec.readHeader(shifted)
        assertTrue(shiftedHdr.durationMs in 650L..850L)

        val loop = tempFolder.newFile("loop.wav")
        val loopFrames = SampleStudioEngine.exportLoopWithCrossfade(src, loop, crossfadeMs = 100)
        assertTrue(loopFrames > 50_000L)
        assertEquals(hashSrc, PathSecurity.sha256(src))
    }

    @Test
    fun midiEngine_writesReadsSmfSynthesizesWavAndEstimatesKey() {
        val pattern = MidiPattern(
            name = "Test Arp",
            bpm = 128,
            totalSteps = 16,
            notes = listOf(
                MidiNoteEvent(60, 0, 2, 100),
                MidiNoteEvent(64, 4, 2, 95),
                MidiNoteEvent(67, 8, 2, 105),
                MidiNoteEvent(72, 12, 4, 110)
            )
        )
        val midFile = tempFolder.newFile("test.mid")
        MidiEngine.writeSmf(pattern, midFile)
        val summary = MidiEngine.readSmfSummary(midFile)
        assertEquals(0, summary.format)
        assertEquals(1, summary.trackCount)
        assertEquals(4, summary.noteCount)
        assertEquals(60, summary.minPitch)
        assertEquals(72, summary.maxPitch)
        assertTrue(summary.estimatedBpm in 126..130)

        val wav = tempFolder.newFile("midi_preview.wav")
        val frames = MidiEngine.renderPatternToWav(pattern, wav)
        assertTrue(frames > 44100L)
        val analysis = MidiEngine.analyzeAudioToMidi(wav, steps = 16)
        assertTrue(analysis.suggestedNotes.isNotEmpty())
        assertTrue(analysis.confidence in 0.0..1.0)
    }

    @Test
    fun projectStore_createsSnapshotsRestoresDuplicatesAndPersists() {
        val dir = tempFolder.newFolder("projects")
        val p = UaoProject(title = "Atlas Beat", artist = "MFTH Studio", masteringStyle = "UNIVERSAL", bpm = 118, notes = "Draft 1")
        val v1 = ProjectStore.createSnapshot(p, "v1")
        val edited = v1.copy(masteringStyle = "FIRE", bpm = 124, notes = "Loud pass")
        val v2 = ProjectStore.createSnapshot(edited, "v2")
        ProjectStore.saveAll(dir, listOf(v2))

        val loaded = ProjectStore.loadAll(dir)
        assertEquals(1, loaded.size)
        assertEquals(2, loaded.first().snapshots.size)

        val restored = ProjectStore.restoreSnapshot(loaded.first(), 1)
        assertEquals("UNIVERSAL", restored.masteringStyle)
        assertEquals(118, restored.bpm)

        val copy = ProjectStore.duplicate(restored)
        assertTrue(copy.id != restored.id)
        val exported = ProjectStore.exportSingleProjectJson(dir, copy)
        assertTrue(exported.exists() && exported.readText().contains("uao_project_v1"))
    }

    @Test
    fun localizationAndModuleRegistry_covers25ModulesInEnFrAr() {
        assertEquals(26, ModuleType.entries.size)
        assertTrue(ModuleType.entries.contains(ModuleType.LIVE_CONSOLE))
        assertTrue(ModuleType.entries.contains(ModuleType.VISUALIZER_STUDIO))
        assertTrue(ModuleType.entries.contains(ModuleType.COVER_STUDIO))
        assertTrue(ModuleType.entries.contains(ModuleType.QUICK_ACTIONS))
        val base = RuntimeEnvironment.getApplication()
        val frCfg = android.content.res.Configuration(base.resources.configuration).apply { setLocale(Locale.FRENCH) }
        val arCfg = android.content.res.Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag("ar")) }
        val frCtx = base.createConfigurationContext(frCfg)
        val arCtx = base.createConfigurationContext(arCfg)

        assertEquals("21 · Studio MIDI", frCtx.getString(R.string.midi_studio_title))
        assertEquals("22 · Projets", frCtx.getString(R.string.projects_title))
        assertTrue(arCtx.getString(R.string.midi_studio_title).contains("MIDI"))
        assertTrue(arCtx.getString(R.string.projects_title).isNotBlank())
    }
}
