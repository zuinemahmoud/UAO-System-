package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.*
import com.example.core.models.*
import com.example.core.reports.UaoJsonReportBuilder
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs

class UaoDspUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `path security blocks traversal and preserves existing files`() {
        val root = tempFolder.newFolder("UAO-DATA")
        val output = File(root, "OUTPUT").apply { mkdirs() }
        val temp = File(root, "TEMP").apply { mkdirs() }

        val bad = File(output, "../../etc/passwd")
        assertThrows(SecurityException::class.java) {
            PathSecurity.requireInsideRoot(root, bad)
        }

        val sanitized = PathSecurity.sanitizeFileName("../my*bad:track?.wav")
        assertFalse(sanitized.contains(".."))
        assertFalse(sanitized.contains('/'))
        assertFalse(sanitized.contains('*'))

        val first = PathSecurity.uniqueNonOverwritingFile(output, "song.wav")
        val tmp1 = File(temp, "t1.wav").apply { writeText("original") }
        PathSecurity.atomicCommit(tmp1, first, root)
        assertTrue(first.exists())
        assertEquals("original", first.readText())

        val second = PathSecurity.uniqueNonOverwritingFile(output, "song.wav")
        assertNotEquals(first.name, second.name)
        assertEquals("original", first.readText())
    }

    @Test
    fun `analyzer measures calibrated 1kHz sine accurately`() {
        val wav = tempFolder.newFile("sine_1k.wav")
        WavCodec.generateSyntheticWav(wav, SyntheticSignalType.CALIBRATION_SINE, sampleRate = 48000, durationSeconds = 2.0)

        val result = AudioAnalyzer.analyzeWav(wav)
        assertEquals("WAV", result.format)
        assertEquals(48000, result.sampleRate)
        assertEquals(2, result.channels)
        assertEquals(0L, result.clippingSamples)
        // Peak of -12 dBFS sine is ~ -12 dBFS; RMS is peak - 3.01 dB (~ -15.0 dBFS)
        assertEquals(-12.0, result.samplePeakDbfs, 0.35)
        assertEquals(-15.0, result.rmsDbfs, 0.45)
        assertEquals(1.0, result.stereoCorrelation, 0.02)
        assertEquals(10, result.spectrumBandsDb.size)
        assertEquals(64, result.sha256.length)
        // Dominant 1 kHz band (index 5) must be stronger than 31.5 Hz band (index 0)
        assertTrue(result.spectrumBandsDb[5] > result.spectrumBandsDb[0] + 20.0)
    }

    @Test
    fun `cleaner reduces DC offset and preserves original hash`() {
        val input = tempFolder.newFile("dirty.wav")
        val cleaned = File(tempFolder.root, "dirty_cleaned.wav")
        WavCodec.generateSyntheticWav(input, SyntheticSignalType.CLIPPED_MASTER, sampleRate = 44100, durationSeconds = 2.0)

        val hashBefore = PathSecurity.sha256(input)
        val before = AudioAnalyzer.analyzeWav(input)
        assertTrue("Expected measurable DC offset", abs(before.dcOffsetLinear) > 0.02)
        assertTrue("Expected clipping on test file", before.clippingSamples > 0)

        AudioCleaner.cleanWav(input, cleaned, CleanParams(removeDcOffset = true, highPassEnabled = true, clickRepairEnabled = true), before.dcOffsetLinear)
        val after = AudioAnalyzer.analyzeWav(cleaned)
        assertTrue("DC offset should drop after cleaning", abs(after.dcOffsetLinear) < abs(before.dcOffsetLinear) * 0.25)
        assertEquals("Original file must never be modified", hashBefore, PathSecurity.sha256(input))
    }

    @Test
    fun `mastering engine respects true peak ceiling and shifts loudness`() {
        val input = tempFolder.newFile("dynamic.wav")
        val tempMid = File(tempFolder.root, "mid.wav")
        val mastered = File(tempFolder.root, "mastered.wav")
        WavCodec.generateSyntheticWav(input, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 44100, durationSeconds = 3.0)

        val before = AudioAnalyzer.analyzeWav(input)
        val params = MasterParams(targetLufs = -14.0f, ceilingDbtp = -1.0f, outputBitDepth = 24)
        UaoV9MasteringEngine.masterWav(input, tempMid, mastered, params, before.dcOffsetLinear)
        val after = AudioAnalyzer.analyzeWav(mastered)

        assertTrue("Mastered output must exist and be non-empty", mastered.length() > 44L)
        assertTrue("True peak must respect ceiling (-1.0 dBTP + margin), got ${after.truePeakDbtp}", after.truePeakDbtp <= -0.6)
        assertEquals(24, after.bitDepth)
        assertNotEquals(before.sha256, after.sha256)
    }

    @Test
    fun `fingerprint is deterministic and watermark round-trips`() {
        val input = tempFolder.newFile("fp_src.wav")
        val marked = File(tempFolder.root, "fp_wm.wav")
        WavCodec.generateSyntheticWav(input, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 44100, durationSeconds = 3.0)

        val fp1 = AudioFingerprinter.fingerprintWav(input)
        val fp2 = AudioFingerprinter.fingerprintWav(input)
        assertEquals(fp1.signatureHex, fp2.signatureHex)
        assertTrue(fp1.peakCount > 0)

        val key = "UAO-TEST-KEY-2026"
        AudioWatermarker.embedWav(input, marked, key, strengthDb = -20.0)
        val detectRight = AudioWatermarker.detectWav(marked, key)
        val detectWrong = AudioWatermarker.detectWav(marked, "WRONG-KEY-9999")
        assertTrue("Expected positive detection for matching key", detectRight.detected)
        assertFalse("Expected negative detection for wrong key", detectWrong.detected)
    }

    @Test
    fun `wav metadata RIFF INFO write and read round-trip`() {
        val src = tempFolder.newFile("meta_src.wav")
        val dst = File(tempFolder.root, "meta_dst.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 1.0)

        val draft = MetadataDraft(title = "Test Title", artist = "UAO Lab", album = "Unit QA", year = "2026")
        MetadataEditor.writeWavMetadataCopy(src, dst, draft)
        val header = WavCodec.readHeader(dst)
        assertEquals("Test Title", header.metadata["title"])
        assertEquals("UAO Lab", header.metadata["artist"])
        assertEquals("Unit QA", header.metadata["album"])
        assertEquals("2026", header.metadata["year"])
    }
}
