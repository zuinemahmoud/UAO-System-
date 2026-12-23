package com.example.core.fingerprint

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.FlacEncoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.models.MasterParams
import com.example.core.models.SyntheticSignalType
import com.example.core.dsp.UaoV9MasteringEngine
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7FingerprintTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v7_fingerprint_history", Context.MODE_PRIVATE).edit().clear().commit()
        workDir = File(context.cacheDir, "v7_fp_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun detectsIdenticalAcrossCodecsNearVersionsAfterMasteringAndPersistsHistory() {
        val wav = File(workDir, "track.wav")
        WavCodec.generateSyntheticWav(wav, SyntheticSignalType.DYNAMIC_CHORD, 48000, 3.0, 2, 16)
        val fpWav = AudioFingerprintEngine.fingerprintFile(wav, File(workDir, "tmp"), mfthReferenceProtected = true)

        assertNull("AcoustID must remain null when no external lookup occurred", fpWav.acoustId)
        assertNull("MusicBrainz ID must remain null without verified lookup", fpWav.musicBrainzRecordingId)
        assertTrue(fpWav.mfthReferenceProtected)

        val flac = File(workDir, "track.flac")
        FlacEncoder.encodeWavToFlac(wav, flac)
        val fpFlac = AudioFingerprintEngine.fingerprintFile(flac, File(workDir, "tmp"))
        val flacCmp = AudioFingerprintEngine.compareProfiles(fpWav, fpFlac)
        assertFalse(flacCmp.sameSha256)
        assertEquals(FingerprintMatchKind.IDENTICAL_ACOUSTIC_CONTENT, flacCmp.matchKind)
        assertTrue(flacCmp.acousticSimilarity >= 0.90)

        // Post-conversion to Ogg/Opus
        val opus = File(workDir, "track.opus")
        OggOpusEncoder.encodeWavToOggOpus(wav, opus, bitrateKbps = 128)
        val fpOpus = AudioFingerprintEngine.fingerprintFile(opus, File(workDir, "tmp"))
        val (opusOk, _) = AudioFingerprintEngine.verifyPostProcessingIdentity(fpWav, fpOpus)
        assertTrue(opusOk)

        // Post-mastering check
        val midWav = File(workDir, "mid.wav")
        val masteredWav = File(workDir, "mastered.wav")
        UaoV9MasteringEngine.masterWav(
            inputWav = wav,
            tempMidWav = midWav,
            outputWav = masteredWav,
            params = MasterParams(targetLufs = -14f, ceilingDbtp = -1f)
        )
        val fpMastered = AudioFingerprintEngine.fingerprintFile(masteredWav, File(workDir, "tmp"))
        val (masterOk, _) = AudioFingerprintEngine.verifyPostProcessingIdentity(fpWav, fpMastered)
        assertTrue(masterOk)

        // Distinct signal must NOT falsely match
        val noiseWav = File(workDir, "pink.wav")
        WavCodec.generateSyntheticWav(noiseWav, SyntheticSignalType.PINK_NOISE, 48000, 3.0, 2, 16)
        val fpNoise = AudioFingerprintEngine.fingerprintFile(noiseWav, File(workDir, "tmp"))
        val noiseCmp = AudioFingerprintEngine.compareProfiles(fpWav, fpNoise)
        assertEquals(FingerprintMatchKind.DISTINCT_AUDIO, noiseCmp.matchKind)

        // Persistence & history lookup
        AudioFingerprintEngine.saveToHistory(context, fpWav)
        AudioFingerprintEngine.saveToHistory(context, fpMastered)
        val matches = AudioFingerprintEngine.findSimilarInHistory(context, fpFlac)
        assertFalse(matches.isEmpty())
        assertTrue(matches.any { it.matchedProfile.mfthReferenceProtected })
    }
}
