package com.example

import com.example.core.ai.*
import com.example.core.audio.*
import com.example.core.dsp.*
import com.example.core.midi.*
import com.example.core.projects.ProjectStore
import com.example.core.projects.UaoProject
import com.example.core.security.PathSecurity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV2DirectiveTest {

    // ────────────────────────── P0-1: Adaptive Hardware Policy (No Arbitrary 900 MiB Cap) ──────────────────────────

    @Test
    fun modelCatalogAdaptsDynamicallyWithout900MiBCap() {
        val selectable = ModelCatalog.selectableEntries
        assertTrue("Catalog must expose models across RAM tiers", selectable.size >= 10)
        // Models > 900 MiB (e.g. Qwen 2.5 1.5B, Gemma 2 2B, Qwen 2.5 3B) are now present and selectable
        assertNotNull(ModelCatalog.findById("qwen25_15b_q4"))
        assertNotNull(ModelCatalog.findById("gemma2_2b_q4"))
        assertNotNull(ModelCatalog.findById("qwen25_3b_q4"))

        // Verify hardware adaptation across 2 GB vs 12 GB RAM profiles
        val profile2Gb = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(2048L, 900L)
        val profile12Gb = com.example.core.runtime.HardwareAdaptationEngine.profileForSimulatedRam(12288L, 8000L)

        val gemma2b = ModelCatalog.findById("gemma2_2b_q4")!!
        val assess2Gb = com.example.core.runtime.HardwareAdaptationEngine.assessModel(gemma2b, profile2Gb, ModelCatalog.v12Catalog)
        val assess12Gb = com.example.core.runtime.HardwareAdaptationEngine.assessModel(gemma2b, profile12Gb, ModelCatalog.v12Catalog)

        assertFalse("2B model must not be safe on 2 GB device", assess2Gb.canLoadSafely)
        assertNotNull("Lighter alternative should be suggested on 2 GB", assess2Gb.lighterAlternativeId)
        assertTrue("2B model must be compatible on 12 GB device", assess12Gb.canLoadSafely)

        selectable.forEach { m ->
            assertTrue("${m.id} load RAM must be reported", m.ramLoadEstimateMb > 0)
            assertTrue("${m.id} inference RAM must be >= load RAM", m.ramInferenceEstimateMb >= m.ramLoadEstimateMb)
            assertTrue("${m.id} temp disk must be > 0", m.tempStorageMb > 0)
        }

        // Basic Pitch pinned revision & SHA-256 present
        val bp = ModelCatalog.findById("basic_pitch_litert")
        assertNotNull(bp)
        assertEquals(64, bp!!.expectedSha256.length)
        assertEquals(40, bp.pinnedRevision.length)
        assertTrue(bp.downloadUrl.startsWith("https://huggingface.co/"))
    }

    @Test
    fun modelFileValidationRejectsShaMismatchAndEmptyFiles() {
        val dir = createTempDirectory("uao_v2_model_val").toFile()
        try {
            val empty = File(dir, "empty.bin").apply { writeBytes(ByteArray(0)) }
            assertFalse(ModelCatalog.validateModelFileForInstall(empty, ModelCategory.MIDI).valid)

            val small = File(dir, "small.tflite").apply { writeBytes("basic-pitch-mock".toByteArray()) }
            val realSha = PathSecurity.sha256(small)
            assertTrue(ModelCatalog.validateModelFileForInstall(small, ModelCategory.MIDI, realSha).valid)
            val badHashRes = ModelCatalog.validateModelFileForInstall(small, ModelCategory.MIDI, "0".repeat(64))
            assertFalse(badHashRes.valid)
            assertTrue(badHashRes.error!!.contains("SHA-256 mismatch"))
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P0-2: Real Resampling mixTracksWav ──────────────────────────

    @Test
    fun mixTracksWavPreservesDurationAndPitchAcrossMixedSampleRates() {
        val dir = createTempDirectory("uao_v2_src_mix").toFile()
        try {
            val tone440At48k = File(dir, "a440_48k.wav")
            val tone880At44k = File(dir, "a880_44k.wav")
            val toneMono22k = File(dir, "a440_22k_mono.wav")

            writeSineWav(tone440At48k, sampleRate = 48000, channels = 2, durationSec = 1.0, freqHz = 440.0, amp = 0.4)
            writeSineWav(tone880At44k, sampleRate = 44100, channels = 2, durationSec = 1.0, freqHz = 880.0, amp = 0.3)
            writeSineWav(toneMono22k, sampleRate = 22050, channels = 1, durationSec = 0.5, freqHz = 440.0, amp = 0.4)

            // 1) Single 48 kHz track resampled to 44.1 kHz output must keep 1.0s duration and ~440 Hz pitch
            val out48To44 = File(dir, "out_48_to_44.wav")
            AudioEditorEngine.mixTracksWav(
                layers = listOf(MultitrackLayer(tone440At48k, name = "48k", gainDb = 0f, pan = 0f)),
                outputWav = out48To44,
                sampleRate = 44100
            )
            val hdr1 = WavCodec.readHeader(out48To44)
            assertEquals(44100, hdr1.sampleRate)
            assertEquals(44100.0, hdr1.totalFrames.toDouble(), 8.0)
            val estFreq1 = estimateFrequencyZeroCrossings(out48To44)
            assertEquals("Pitch must remain 440 Hz after 48k->44.1k SRC", 440.0, estFreq1, 12.0)

            // 2) Mixed 48k + 44.1k with startOffsetMs alignment
            val outMixed = File(dir, "out_mixed.wav")
            AudioEditorEngine.mixTracksWav(
                layers = listOf(
                    MultitrackLayer(tone440At48k, name = "48k", gainDb = -3f, pan = -0.3f, startOffsetMs = 0L),
                    MultitrackLayer(tone880At44k, name = "44k", gainDb = -3f, pan = 0.3f, startOffsetMs = 250L)
                ),
                outputWav = outMixed,
                sampleRate = 44100
            )
            val hdr2 = WavCodec.readHeader(outMixed)
            val dur2 = hdr2.totalFrames.toDouble() / hdr2.sampleRate.toDouble()
            assertEquals(1.25, dur2, 0.02)
            // First 200 ms should contain only left-biased 440 Hz energy
            val rightEarly = computeWindowRms(outMixed, startSec = 0.05, endSec = 0.15, channel = 1)
            val leftEarly = computeWindowRms(outMixed, startSec = 0.05, endSec = 0.15, channel = 0)
            assertTrue("Pan alignment failed: left=$leftEarly right=$rightEarly", leftEarly > rightEarly)

            // 3) Mono 22.05 kHz -> 48 kHz stereo
            val out22To48 = File(dir, "out_22_to_48.wav")
            AudioEditorEngine.mixTracksWav(
                layers = listOf(MultitrackLayer(toneMono22k, name = "22kMono", gainDb = 0f, pan = 0f)),
                outputWav = out22To48,
                sampleRate = 48000
            )
            val hdr3 = WavCodec.readHeader(out22To48)
            assertEquals(48000, hdr3.sampleRate)
            val dur3 = hdr3.totalFrames.toDouble() / hdr3.sampleRate.toDouble()
            assertEquals(0.5, dur3, 0.02)
            val estFreq3 = estimateFrequencyZeroCrossings(out22To48)
            assertEquals("Pitch must remain 440 Hz after 22.05k->48k SRC", 440.0, estFreq3, 15.0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mixTracksWavSupportsCancellation() {
        val dir = createTempDirectory("uao_v2_cancel").toFile()
        try {
            val src = File(dir, "long.wav")
            writeSineWav(src, 44100, 2, 1.5, 440.0, 0.4)
            val out = File(dir, "cancelled.wav")
            var calls = 0
            assertThrows(InterruptedException::class.java) {
                AudioEditorEngine.mixTracksWav(
                    layers = listOf(MultitrackLayer(src, name = "L")),
                    outputWav = out,
                    isCancelled = { ++calls >= 3 }
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P0-3: AtomicFile ProjectStore ──────────────────────────

    @Test
    fun projectStoreWritesAtomicallyAndPreservesPreviousFileOnWriteFailure() {
        val dir = createTempDirectory("uao_v2_proj").toFile()
        try {
            val p1 = UaoProject(id = "p1", title = "Session Alpha", notes = "First save")
            ProjectStore.saveAll(dir, listOf(p1))
            val loaded1 = ProjectStore.loadAll(dir)
            assertEquals(1, loaded1.size)
            assertEquals("Session Alpha", loaded1.first().title)

            val p2 = p1.copy(notes = "Updated cleanly", updatedAt = System.currentTimeMillis() + 50L)
            ProjectStore.saveAll(dir, listOf(p2))
            val loaded2 = ProjectStore.loadAll(dir)
            assertEquals(1, loaded2.size)
            assertEquals("Updated cleanly", loaded2.first().notes)

            val target = File(dir, "uao_projects.json")
            val validBefore = target.readText()
            assertThrows(IllegalStateException::class.java) {
                ProjectStore.writeAtomic(target) { fos ->
                    fos.write("{partial".toByteArray(Charsets.UTF_8))
                    throw IllegalStateException("Simulated disk write failure")
                }
            }
            assertEquals("AtomicFile failWrite must preserve previous valid content", validBefore, target.readText())

            val exported = ProjectStore.exportSingleProjectJson(dir, p2)
            assertTrue(exported.exists())
            assertTrue(exported.readText().contains("Updated cleanly"))
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P1-1 & P1-2: MidiGenerator & SoftSynth ──────────────────────────

    @Test
    fun midiGeneratorIsDeterministicCoversAllRolesAndRoundTripsSmf() {
        val dir = createTempDirectory("uao_v2_midigen").toFile()
        try {
            MidiGenRole.entries.forEach { role ->
                val p1 = MidiGenerator.generate(MidiGenParams(role = role, rootPitchClass = 2, scale = MidiScaleType.MINOR, bars = 2, seed = 99L))
                val p2 = MidiGenerator.generate(MidiGenParams(role = role, rootPitchClass = 2, scale = MidiScaleType.MINOR, bars = 2, seed = 99L))
                assertTrue("Role $role should emit notes", p1.notes.isNotEmpty())
                assertEquals("Deterministic seed failed for $role", p1.notes, p2.notes)
                assertEquals(32, p1.totalSteps)

                val mid = File(dir, "${role.name.lowercase()}.mid")
                MidiEngine.writeSmf(p1, mid)
                val summary = MidiEngine.readSmfSummary(mid)
                assertEquals(p1.notes.size, summary.noteCount)
            }

            val base = MidiGenerator.generate(MidiGenParams(role = MidiGenRole.MELODY, seed = 7L))
            val varied = MidiGenerator.generateVariation(base, intensity = 0.75f, seed = 13L)
            assertTrue(varied.notes.isNotEmpty())
            assertNotEquals("Variation should alter base melody", base.notes, varied.notes)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun softSynthRendersAllOscillatorsPresetsAndMatchesTargetFrequency() {
        val dir = createTempDirectory("uao_v2_synth").toFile()
        try {
            OscillatorType.entries.forEach { osc ->
                val v = SoftSynth.sampleOscillator(osc, 0.25)
                assertTrue("Oscillator $osc output finite", v.isFinite() && v in -1.01..1.01)
            }

            SoftSynth.BUILT_IN_PRESETS.forEach { preset ->
                val out = File(dir, "${preset.id}.wav")
                val testPitch = if (preset.id == "percussion") 36 else 69
                val frames = SoftSynth.renderNotePreviewWav(midiPitch = testPitch, preset = preset, outputWav = out, durationSeconds = 0.5)
                assertTrue("Preset ${preset.id} produced no frames", frames > 10_000L)
                val hdr = WavCodec.readHeader(out)
                assertEquals(44100, hdr.sampleRate)
                val winStart = if (preset.id == "percussion") 0.00 else 0.05
                val winEnd = if (preset.id == "percussion") 0.15 else 0.25
                assertTrue("Preset ${preset.id} output is silent", computeWindowRms(out, winStart, winEnd, 0) > 0.01)
            }

            // Verify sine oscillator accuracy (A4 = 440 Hz)
            val pureSine = SynthPreset("sine_test", "Pure Sine", OscillatorType.SINE, attackMs = 5f, decayMs = 10f, sustain = 1f, releaseMs = 20f, filterCutoffHz = 12000f, gain = 0.5f)
            val sineWav = File(dir, "sine_a4.wav")
            SoftSynth.renderNotePreviewWav(midiPitch = 69, preset = pureSine, outputWav = sineWav, durationSeconds = 0.6)
            val estHz = estimateFrequencyZeroCrossings(sineWav)
            assertEquals("A4 pitch must be ~440 Hz", 440.0, estHz, 12.0)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ────────────────────────── P2: BasicPitch Stitching & Orchestrator ──────────────────────────

    @Test
    fun basicPitchPostProcessorStitchesPolyphonyAcrossWindowBoundaries() {
        val winSize = BasicPitchEngine.FRAMES_PER_WINDOW * BasicPitchEngine.NUM_PITCHES
        val w0Note = FloatArray(winSize)
        val w0Onset = FloatArray(winSize)
        val w1Note = FloatArray(winSize)
        val w1Onset = FloatArray(winSize)

        val c4Idx = 60 - BasicPitchEngine.MIDI_OFFSET // 39
        val e4Idx = 64 - BasicPitchEngine.MIDI_OFFSET // 43

        // Sustained C4 starting at abs frame 150 (w0[150..171]) and continuing seamlessly in w1[6..48] (abs 150..192)
        w0Onset[150 * BasicPitchEngine.NUM_PITCHES + c4Idx] = 0.90f
        for (t in 150 until 172) w0Note[t * BasicPitchEngine.NUM_PITCHES + c4Idx] = 0.85f
        for (t in 6 until 48) w1Note[t * BasicPitchEngine.NUM_PITCHES + c4Idx] = 0.85f

        // Simultaneous E4 note inside window 1 (polyphony)
        w1Onset[50 * BasicPitchEngine.NUM_PITCHES + e4Idx] = 0.88f
        for (t in 50 until 75) w1Note[t * BasicPitchEngine.NUM_PITCHES + e4Idx] = 0.80f

        val notes = BasicPitchEngine.decodeAndStitchWindows(
            windows = listOf(
                BasicPitchWindowOutput(0, w0Note, w0Onset),
                BasicPitchWindowOutput(144, w1Note, w1Onset) // 28-frame overlap
            ),
            bpm = 120
        )
        assertTrue("Expected stitched C4", notes.any { it.pitch == 60 })
        assertTrue("Expected polyphonic E4", notes.any { it.pitch == 64 })
        assertEquals("Sustained C4 across boundary must stitch into 1 note", 1, notes.count { it.pitch == 60 })
        assertTrue("Empty windows yield no notes", BasicPitchEngine.decodeAndStitchWindows(emptyList()).isEmpty())
    }

    @Test
    fun basicPitchResamplerOutputs22kMono() {
        val dir = createTempDirectory("uao_v2_bp_sr").toFile()
        try {
            val wav = File(dir, "in48k.wav")
            writeSineWav(wav, 48000, 2, 0.5, 440.0, 0.5)
            val mono = BasicPitchEngine.decodeWavToMono22k(wav)
            assertEquals(11025, mono.size.coerceIn(11020, 11030))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun modelOrchestratorChecksRamMarginAndAcquiresSingleEngineLock() = runBlocking {
        val bp = ModelCatalog.findById("basic_pitch_litert")!!
        val (okEnough, _) = ModelOrchestrator.canLoadModel(bp, availableRamMb = 1500L, lowMemory = false)
        assertTrue(okEnough)
        val (okTight, tightMsg) = ModelOrchestrator.canLoadModel(bp, availableRamMb = 250L, lowMemory = false)
        assertFalse(okTight)
        assertNotNull(tightMsg)

        val (okLowMem, _) = ModelOrchestrator.canLoadModel(bp, availableRamMb = 2000L, lowMemory = true)
        assertFalse(okLowMem)

        val result = ModelOrchestrator.withSingleEngine(bp.id) {
            assertEquals(bp.id, ModelOrchestrator.activeEngineId.value)
            "ok"
        }
        assertEquals("ok", result)
        assertNull("Engine lock must release cleanly", ModelOrchestrator.activeEngineId.value)

        // Zero / negative available RAM must always fail safely
        val (okZero, zeroMsg) = ModelOrchestrator.canLoadModel(bp, availableRamMb = 0L, lowMemory = false)
        assertFalse(okZero)
        assertNotNull(zeroMsg)

        // Tight boundary: 260 MB peak on 400 MB free with 4096 MB total (reserve 204 MB -> usable 196 MB) must fail
        val (okReserve, _) = ModelOrchestrator.canLoadModel(bp, availableRamMb = 400L, totalRamMb = 4096L)
        assertFalse(okReserve)

        // Engine lock must release cleanly even if the guarded block throws
        val thrown = runCatching {
            ModelOrchestrator.withSingleEngine(bp.id) {
                throw IllegalStateException("boom")
            }
        }
        assertTrue(thrown.isFailure)
        assertNull("Engine lock must release after exception", ModelOrchestrator.activeEngineId.value)
    }

    // ────────────────────────── Audio Test Helpers ──────────────────────────

    private fun writeSineWav(file: File, sampleRate: Int, channels: Int, durationSec: Double, freqHz: Double, amp: Double) {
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

    private fun estimateFrequencyZeroCrossings(wav: File): Double {
        val header = WavCodec.readHeader(wav)
        val take = minOf(header.totalFrames.toInt(), header.sampleRate)
        val raw = ByteArray(take * header.blockAlign)
        val buf = DoubleArray(take * header.channels)
        java.io.RandomAccessFile(wav, "r").use { raf ->
            val got = AudioEditorEngine.decodeFrameChunk(raf, header, 0L, take, raw, buf)
            var crossings = 0
            val start = (got * 0.1).toInt()
            val end = (got * 0.7).toInt()
            for (i in (start + 1) until end) {
                val prev = buf[(i - 1) * header.channels]
                val curr = buf[i * header.channels]
                if (prev <= 0.0 && curr > 0.0) crossings++
            }
            val windowSec = (end - start).toDouble() / header.sampleRate
            return crossings / windowSec
        }
    }

    private fun computeWindowRms(wav: File, startSec: Double, endSec: Double, channel: Int): Double {
        val header = WavCodec.readHeader(wav)
        val s = (startSec * header.sampleRate).toLong().coerceIn(0L, header.totalFrames - 1L)
        val len = ((endSec - startSec) * header.sampleRate).toInt().coerceIn(1, (header.totalFrames - s).toInt())
        val raw = ByteArray(len * header.blockAlign)
        val buf = DoubleArray(len * header.channels)
        java.io.RandomAccessFile(wav, "r").use { raf ->
            val got = AudioEditorEngine.decodeFrameChunk(raf, header, s, len, raw, buf)
            var sumSq = 0.0
            val c = channel.coerceIn(0, header.channels - 1)
            for (i in 0 until got) {
                val v = buf[i * header.channels + c]
                sumSq += v * v
            }
            return kotlin.math.sqrt(sumSq / got.coerceAtLeast(1))
        }
    }
}
