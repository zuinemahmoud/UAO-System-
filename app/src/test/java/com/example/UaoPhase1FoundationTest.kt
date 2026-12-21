package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.MfthReferenceChain
import com.example.core.models.ArtistProfileTemplates
import com.example.core.models.SyntheticSignalType
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UaoPhase1FoundationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `mfth reference filter string matches protected specification exactly`() {
        assertEquals(
            "highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true",
            MfthReferenceChain.FFMPEG_FILTER_STRING
        )
    }

    @Test
    fun `artist profiles remain universal and mfth is optional non-default`() {
        val universal = ArtistProfileTemplates.universalBlank()
        val mfth = ArtistProfileTemplates.mfthStudioReference()

        assertFalse("Universal profile must not force default identity", universal.isDefault)
        assertTrue(universal.artistName.isEmpty())
        assertTrue(universal.studio.isEmpty())

        assertFalse("MFTH Studio must never be imposed as global default", mfth.isDefault)
        assertTrue(mfth.isReferencePreset)
        assertEquals("Mahmoud Zuine", mfth.artistName)
        assertEquals("MFTH Studio", mfth.studio)
        assertEquals("MUSIC FROM THE HEART", mfth.signature)
        assertEquals("Morocco", mfth.country)
    }

    @Test
    fun `mfth reference chain renders transparently respects ceiling and preserves original`() {
        val src = tempFolder.newFile("mfth_src.wav")
        val mid = File(tempFolder.root, "mfth_mid.wav")
        val out = File(tempFolder.root, "mfth_out.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.DYNAMIC_CHORD, sampleRate = 48000, durationSeconds = 3.0)

        val hashBefore = PathSecurity.sha256(src)
        val stats = MfthReferenceChain.processWav(src, mid, out, chunkFrames = 1024, outputBitDepth = 24)
        val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, out, expectedChannels = 2)
        val after = AudioAnalyzer.analyzeWav(out)

        assertTrue("QA report must pass: ${qa.errors}", qa.passed)
        assertTrue("Original source must remain byte-identical", qa.sourceIntegrityOk)
        assertEquals(24, after.bitDepth)
        assertEquals(48000, after.sampleRate)
        assertTrue("True peak must respect -1.15 dBTP ceiling (+margin), got ${after.truePeakDbtp}", after.truePeakDbtp <= -0.8)
        assertEquals(MfthReferenceChain.FFMPEG_FILTER_STRING, stats.filterSpec)
    }

    @Test
    fun `quality verifier detects missing empty and mutated source files`() {
        val src = tempFolder.newFile("qa_src.wav")
        WavCodec.generateSyntheticWav(src, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 1.0)
        val originalHash = PathSecurity.sha256(src)

        val missing = File(tempFolder.root, "does_not_exist.wav")
        val rMissing = AudioQualityVerifier.verifyWavOutput(src, originalHash, missing)
        assertFalse(rMissing.passed)
        assertFalse(rMissing.outputExists)

        val empty = tempFolder.newFile("empty.wav")
        val rEmpty = AudioQualityVerifier.verifyWavOutput(src, originalHash, empty)
        assertFalse(rEmpty.passed)

        val validOut = tempFolder.newFile("valid_out.wav")
        WavCodec.generateSyntheticWav(validOut, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 1.0)
        val rMutated = AudioQualityVerifier.verifyWavOutput(src, "0".repeat(64), validOut)
        assertFalse(rMutated.passed)
        assertFalse(rMutated.sourceIntegrityOk)
    }
}
