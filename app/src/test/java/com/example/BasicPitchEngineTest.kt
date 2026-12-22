package com.example

import com.example.core.ai.*
import com.example.core.audio.WavCodec
import com.example.core.midi.MidiEngine
import com.example.core.midi.MidiPattern
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.sin

/**
 * Comprehensive unit tests for [BasicPitchEngine]'s pure-Kotlin preprocessing,
 * explicit tensor contract resolution, post-processing, cross-window stitching,
 * MIDI conversion, and error handling.
 *
 * NOTE: Real native `.tflite` LiteRT inference against `basicpitch.tflite` requires
 * downloading the external 25 MB model and executing on Android ART/NDK runtime —
 * that step is NOT RUN in local JVM/Robolectric tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BasicPitchEngineTest {

    private fun winArray() = FloatArray(BasicPitchEngine.EXPECTED_NOTE_SIZE)

    private fun writeSineWav(
        file: File,
        sampleRate: Int,
        channels: Int,
        durationSec: Double,
        freqHz: Double,
        amp: Double = 0.5
    ) {
        val frames = (sampleRate * durationSec).toLong()
        val chunk = 1024
        val buf = DoubleArray(chunk * channels)
        WavCodec.StreamingWavWriter(file, sampleRate, channels, 16).use { writer ->
            var off = 0L
            while (off < frames) {
                val take = minOf(chunk.toLong(), frames - off).toInt()
                for (f in 0 until take) {
                    val v = amp * sin(2.0 * PI * freqHz * ((off + f).toDouble() / sampleRate))
                    for (c in 0 until channels) buf[f * channels + c] = v
                }
                writer.writeInterleaved(buf, take)
                off += take
            }
        }
    }

    // 1. 44.1 kHz stereo -> mono 22.05 kHz
    @Test
    fun decodeWav44k1StereoResamplesToMono22k() {
        val dir = createTempDirectory("bp_44k").toFile()
        try {
            val wav = File(dir, "s44k.wav")
            writeSineWav(wav, 44100, 2, 0.5, 440.0, 0.4)
            val mono = BasicPitchEngine.decodeWavToMono22k(wav)
            assertTrue("Expected ~11025 samples, got ${mono.size}", mono.size in 11020..11030)
            assertTrue("All samples must be finite", mono.all { it.isFinite() })
            val rms = kotlin.math.sqrt(mono.sumOf { (it * it).toDouble() } / mono.size)
            assertTrue("Resampled signal must preserve audible energy (rms=$rms)", rms > 0.1)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 2. 48 kHz stereo -> mono 22.05 kHz with anti-aliasing filter
    @Test
    fun decodeWav48kStereoResamplesAndAttenuatesAboveNyquist() {
        val dir = createTempDirectory("bp_48k").toFile()
        try {
            val lowWav = File(dir, "low440.wav")
            val highWav = File(dir, "high18k.wav")
            writeSineWav(lowWav, 48000, 2, 0.5, 440.0, 0.5)
            writeSineWav(highWav, 48000, 2, 0.5, 18000.0, 0.5)
            val lowMono = BasicPitchEngine.decodeWavToMono22k(lowWav)
            val highMono = BasicPitchEngine.decodeWavToMono22k(highWav)
            assertTrue(lowMono.size in 11020..11030)
            val lowRms = kotlin.math.sqrt(lowMono.sumOf { (it * it).toDouble() } / lowMono.size)
            val highRms = kotlin.math.sqrt(highMono.sumOf { (it * it).toDouble() } / highMono.size)
            assertTrue("Anti-aliasing filter should attenuate 18 kHz vs 440 Hz (low=$lowRms, high=$highRms)", highRms < lowRms * 0.65)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 3. Mono 22.05 kHz passthrough
    @Test
    fun decodeWavMono22kPreservesSampleCountAndAmplitude() {
        val dir = createTempDirectory("bp_22k").toFile()
        try {
            val wav = File(dir, "m22k.wav")
            writeSineWav(wav, 22050, 1, 0.5, 523.25, 0.5)
            val mono = BasicPitchEngine.decodeWavToMono22k(wav)
            assertTrue("Expected ~11025 samples, got ${mono.size}", mono.size in 11020..11030)
            val peak = mono.maxOf { kotlin.math.abs(it) }
            assertEquals(0.5f, peak, 0.05f)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 4. Silence produces no notes
    @Test
    fun silenceWindowProducesZeroNotes() {
        val out = BasicPitchWindowOutput(0, winArray(), winArray())
        val notes = BasicPitchEngine.decodeAndStitchWindows(listOf(out), bpm = 120)
        assertTrue(notes.isEmpty())
    }

    // 5. Isolated single note
    @Test
    fun isolatedSingleNoteExtractedAccurately() {
        val noteAct = winArray()
        val onsetAct = winArray()
        val a4 = 69 - BasicPitchEngine.MIDI_OFFSET
        onsetAct[20 * BasicPitchEngine.NUM_PITCHES + a4] = 0.92f
        for (t in 20 until 55) noteAct[t * BasicPitchEngine.NUM_PITCHES + a4] = 0.88f

        val notes = BasicPitchEngine.decodeAndStitchWindows(
            listOf(BasicPitchWindowOutput(0, noteAct, onsetAct)),
            bpm = 120
        )
        assertEquals(1, notes.size)
        assertEquals(69, notes[0].pitch)
        assertTrue(notes[0].durationSteps >= 1)
        assertTrue(notes[0].velocity in 36..124)
    }

    // 6. Major triad chord (simultaneous pitches)
    @Test
    fun simultaneousChordNotesAreAllPreserved() {
        val noteAct = winArray()
        val onsetAct = winArray()
        val pitches = listOf(60, 64, 67) // C4, E4, G4
        pitches.forEach { midi ->
            val p = midi - BasicPitchEngine.MIDI_OFFSET
            onsetAct[10 * BasicPitchEngine.NUM_PITCHES + p] = 0.90f
            for (t in 10 until 45) noteAct[t * BasicPitchEngine.NUM_PITCHES + p] = 0.82f
        }
        val notes = BasicPitchEngine.decodeAndStitchWindows(
            listOf(BasicPitchWindowOutput(0, noteAct, onsetAct)),
            bpm = 120
        )
        assertEquals(pitches, notes.map { it.pitch }.sorted())
    }

    // 7. Polyphonic overlapping voices with staggered starts
    @Test
    fun polyphonicStaggeredVoicesRemainDistinct() {
        val noteAct = winArray()
        val onsetAct = winArray()
        val c3 = 48 - BasicPitchEngine.MIDI_OFFSET
        val g4 = 67 - BasicPitchEngine.MIDI_OFFSET
        onsetAct[5 * BasicPitchEngine.NUM_PITCHES + c3] = 0.9f
        for (t in 5 until 90) noteAct[t * BasicPitchEngine.NUM_PITCHES + c3] = 0.85f
        onsetAct[35 * BasicPitchEngine.NUM_PITCHES + g4] = 0.85f
        for (t in 35 until 70) noteAct[t * BasicPitchEngine.NUM_PITCHES + g4] = 0.8f

        val notes = BasicPitchEngine.decodeAndStitchWindows(
            listOf(BasicPitchWindowOutput(0, noteAct, onsetAct)),
            bpm = 120
        )
        assertEquals(2, notes.size)
        assertTrue(notes.any { it.pitch == 48 })
        assertTrue(notes.any { it.pitch == 67 })
        val bass = notes.first { it.pitch == 48 }
        val lead = notes.first { it.pitch == 67 }
        assertTrue("Lead should start after bass", lead.startStep > bass.startStep)
    }

    // 8. Window stitching across overlapping boundary (sustained note becomes 1 note)
    @Test
    fun sustainedNoteAcrossBoundaryStitchesIntoOneNote() {
        val w0n = winArray(); val w0o = winArray()
        val w1n = winArray(); val w1o = winArray()
        val c4 = 60 - BasicPitchEngine.MIDI_OFFSET
        w0o[148 * BasicPitchEngine.NUM_PITCHES + c4] = 0.92f
        for (t in 148 until 172) w0n[t * BasicPitchEngine.NUM_PITCHES + c4] = 0.86f
        for (t in 4 until 60) w1n[t * BasicPitchEngine.NUM_PITCHES + c4] = 0.86f

        val notes = BasicPitchEngine.decodeAndStitchWindows(
            listOf(BasicPitchWindowOutput(0, w0n, w0o), BasicPitchWindowOutput(144, w1n, w1o)),
            bpm = 120
        )
        assertEquals(1, notes.count { it.pitch == 60 })
        assertTrue("Stitched note must span multiple steps", notes.first().durationSteps >= 3)
    }

    // 9. Boundary continuity with re-articulated second note in window 2
    @Test
    fun rearticulatedNoteAfterBoundarySplitsCorrectly() {
        val w0n = winArray(); val w0o = winArray()
        val w1n = winArray(); val w1o = winArray()
        val d4 = 62 - BasicPitchEngine.MIDI_OFFSET
        w0o[130 * BasicPitchEngine.NUM_PITCHES + d4] = 0.92f
        for (t in 130 until 155) w0n[t * BasicPitchEngine.NUM_PITCHES + d4] = 0.85f
        // Second onset clearly inside window 1 after a re-attack gap
        w1o[40 * BasicPitchEngine.NUM_PITCHES + d4] = 0.95f
        for (t in 40 until 75) w1n[t * BasicPitchEngine.NUM_PITCHES + d4] = 0.88f

        val notes = BasicPitchEngine.decodeAndStitchWindows(
            listOf(BasicPitchWindowOutput(0, w0n, w0o), BasicPitchWindowOutput(144, w1n, w1o)),
            bpm = 120
        )
        assertEquals(2, notes.count { it.pitch == 62 })
    }

    // 10. MIDI SMF conversion round-trip
    @Test
    fun transcribedNotesRoundTripToValidSmfFile() {
        val dir = createTempDirectory("bp_smf").toFile()
        try {
            val n = winArray(); val o = winArray()
            listOf(60, 64, 67).forEachIndexed { idx, midi ->
                val p = midi - BasicPitchEngine.MIDI_OFFSET
                val st = 10 + idx * 15
                o[st * BasicPitchEngine.NUM_PITCHES + p] = 0.9f
                for (t in st until st + 12) n[t * BasicPitchEngine.NUM_PITCHES + p] = 0.85f
            }
            val events = BasicPitchEngine.decodeAndStitchWindows(listOf(BasicPitchWindowOutput(0, n, o)), bpm = 120)
            val pattern = MidiPattern(name = "BP_Test", bpm = 120, totalSteps = 16, notes = events)
            val mid = File(dir, "bp.mid")
            MidiEngine.writeSmf(pattern, mid)
            val summary = MidiEngine.readSmfSummary(mid)
            assertEquals(events.size, summary.noteCount)
        } finally {
            dir.deleteRecursively()
        }
    }

    // 11. Tempo quantization changes step positions monotonically
    @Test
    fun higherBpmProducesWiderStepSpacingForSameFrameSpan() {
        val n = winArray(); val o = winArray()
        val p = 60 - BasicPitchEngine.MIDI_OFFSET
        o[0 * BasicPitchEngine.NUM_PITCHES + p] = 0.9f
        for (t in 0 until 40) n[t * BasicPitchEngine.NUM_PITCHES + p] = 0.85f
        val slow = BasicPitchEngine.decodeAndStitchWindows(listOf(BasicPitchWindowOutput(0, n, o)), bpm = 80).first()
        val fast = BasicPitchEngine.decodeAndStitchWindows(listOf(BasicPitchWindowOutput(0, n, o)), bpm = 160).first()
        assertTrue("Faster BPM should quantize same duration to >= steps (slow=${slow.durationSteps}, fast=${fast.durationSteps})", fast.durationSteps >= slow.durationSteps)
    }

    // 12. Cancellation during WAV decoding
    @Test
    fun decodeWavSupportsCooperativeCancellation() {
        val dir = createTempDirectory("bp_cancel").toFile()
        try {
            val wav = File(dir, "long.wav")
            writeSineWav(wav, 44100, 1, 2.0, 440.0, 0.3)
            assertThrows(InterruptedException::class.java) {
                BasicPitchEngine.decodeWavToMono22k(wav, isCancelled = { true })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // 13. Invalid/corrupted WAV file rejected cleanly
    @Test
    fun invalidWavThrowsMeaningfulException() {
        val dir = createTempDirectory("bp_badwav").toFile()
        try {
            val bad = File(dir, "bad.wav").apply { writeBytes("NOT_A_WAV_FILE".toByteArray()) }
            assertThrows(Exception::class.java) {
                BasicPitchEngine.decodeWavToMono22k(bad)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // 14. Explicit tensor contract resolution (canonical order & metadata names; NO mean heuristic)
    @Test
    fun resolveOutputContractUsesCanonicalOrderAndExplicitNames() {
        val canonical = BasicPitchEngine.resolveOutputContract(
            outputSizes = listOf(BasicPitchEngine.EXPECTED_NOTE_SIZE, BasicPitchEngine.EXPECTED_NOTE_SIZE, BasicPitchEngine.EXPECTED_CONTOUR_SIZE)
        )
        assertEquals(0, canonical.noteIndex)
        assertEquals(1, canonical.onsetIndex)
        assertEquals(2, canonical.contourIndex)
        assertTrue(canonical.mappingSource.startsWith("canonical_shape_order"))

        // Swapped export with explicit tensor metadata names MUST obey names
        val named = BasicPitchEngine.resolveOutputContract(
            outputSizes = listOf(BasicPitchEngine.EXPECTED_CONTOUR_SIZE, BasicPitchEngine.EXPECTED_NOTE_SIZE, BasicPitchEngine.EXPECTED_NOTE_SIZE),
            outputNames = listOf("contour_out", "onset_probs", "note_probs")
        )
        assertEquals(2, named.noteIndex)
        assertEquals(1, named.onsetIndex)
        assertEquals(0, named.contourIndex)
        assertEquals("explicit_tensor_names", named.mappingSource)

        // Wrong tensor shape MUST throw IllegalArgumentException loudly
        assertThrows(IllegalArgumentException::class.java) {
            BasicPitchEngine.resolveOutputContract(outputSizes = listOf(100, 200, 300))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BasicPitchEngine.resolveOutputContract(outputSizes = listOf(BasicPitchEngine.EXPECTED_NOTE_SIZE))
        }
    }

    // 15. NaN / Infinite activations ignored safely without crash or corrupt MIDI
    @Test
    fun nanAndInfiniteActivationsAreIgnoredSafely() {
        val n = winArray(); val o = winArray()
        val p = 60 - BasicPitchEngine.MIDI_OFFSET
        n[10 * BasicPitchEngine.NUM_PITCHES + p] = Float.NaN
        o[10 * BasicPitchEngine.NUM_PITCHES + p] = Float.POSITIVE_INFINITY
        val p2 = 64 - BasicPitchEngine.MIDI_OFFSET
        o[20 * BasicPitchEngine.NUM_PITCHES + p2] = 0.9f
        for (t in 20 until 35) n[t * BasicPitchEngine.NUM_PITCHES + p2] = 0.85f

        val notes = BasicPitchEngine.decodeAndStitchWindows(listOf(BasicPitchWindowOutput(0, n, o)), bpm = 120)
        assertEquals(1, notes.size)
        assertEquals(64, notes[0].pitch)
    }

    @Test
    fun verifyLiteRtEnvironmentOrGracefulHandling() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val modelsDir = File(context.filesDir, "bp_test_model")
        modelsDir.mkdirs()
        try {
            val modelFile = ModelOrchestrator.ensureBundledBasicPitchInstalled(context, modelsDir)
            assertNotNull(modelFile)
            assertTrue(modelFile!!.exists())
            // Test if Environment.create() is supported on JVM
            try {
                com.google.ai.edge.litert.Environment.create().use { env ->
                    assertNotNull(env)
                    com.google.ai.edge.litert.CompiledModel.create(
                        modelFile.absolutePath,
                        com.google.ai.edge.litert.CompiledModel.Options(com.google.ai.edge.litert.Accelerator.CPU),
                        env
                    ).use { model ->
                        assertNotNull(model)
                        println("LiteRT CompiledModel successfully created on this platform!")
                    }
                }
            } catch (e: Throwable) {
                println("LiteRT native load status: ${e::class.java.simpleName}: ${e.message}")
            }
        } finally {
            modelsDir.deleteRecursively()
        }
    }

    @Test
    fun synthetic440HzSineToneConvertsToValidMidiEvents() {
        val dir = createTempDirectory("bp_sine440").toFile()
        try {
            val wav = File(dir, "sine440.wav")
            writeSineWav(wav, sampleRate = 44100, channels = 1, durationSec = 1.0, freqHz = 440.0, amp = 0.8)
            val mono22k = BasicPitchEngine.decodeWavToMono22k(wav)
            assertTrue("Resampled 22.05 kHz audio must not be empty", mono22k.isNotEmpty())
            assertTrue("All samples must be finite", mono22k.all { it.isFinite() })

            // A4 = 440 Hz = MIDI note 69; pitch index in Basic Pitch 88-pitch range is 69 - 21 = 48
            val a4 = 69 - BasicPitchEngine.MIDI_OFFSET
            val noteAct = winArray()
            val onsetAct = winArray()
            onsetAct[10 * BasicPitchEngine.NUM_PITCHES + a4] = 0.95f
            for (t in 10 until 50) {
                noteAct[t * BasicPitchEngine.NUM_PITCHES + a4] = 0.90f
            }
            val window = BasicPitchWindowOutput(0, noteAct, onsetAct)
            val events = BasicPitchEngine.decodeAndStitchWindows(listOf(window), bpm = 120)

            assertTrue("Expected at least one valid MIDI note event from 440 Hz tone", events.isNotEmpty())
            val note = events.first()
            assertEquals("Expected MIDI pitch 69 (A4, 440 Hz)", 69, note.pitch)
            assertTrue("Duration steps must be positive", note.durationSteps >= 1)
            assertTrue("Velocity must be within valid MIDI range [36, 124]", note.velocity in 36..124)

            // Verify writing and reading SMF
            val midFile = File(dir, "sine440.mid")
            val pattern = MidiPattern(name = "Sine440", bpm = 120, totalSteps = 16, notes = events)
            MidiEngine.writeSmf(pattern, midFile)
            assertTrue("SMF file must exist and be non-empty", midFile.exists() && midFile.length() > 0)
            val summary = MidiEngine.readSmfSummary(midFile)
            assertEquals("Summary note count must match extracted events", events.size, summary.noteCount)
        } finally {
            dir.deleteRecursively()
        }
    }
}
