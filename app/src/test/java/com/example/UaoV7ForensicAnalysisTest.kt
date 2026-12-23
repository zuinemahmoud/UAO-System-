package com.example.core.analysis

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.FlacEncoder
import com.example.core.audio.Jump3rMp3Encoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.models.SyntheticSignalType
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV7ForensicAnalysisTest {

    private lateinit var workDir: File

    @Before
    fun setup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        workDir = File(ctx.cacheDir, "v7_forensic_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun analyzesWavFlacMp3OpusContainersAndDetectsDefects() {
        val clippedWav = File(workDir, "clipped.wav")
        WavCodec.generateSyntheticWav(
            targetFile = clippedWav,
            signalType = SyntheticSignalType.CLIPPED_MASTER,
            sampleRate = 44100,
            durationSeconds = 2.0,
            channels = 2,
            bitsPerSample = 16
        )

        val wavReport = AudioAnalysisEngine.analyzeFile(clippedWav, File(workDir, "tmp"))
        assertEquals("WAV", wavReport.container.detectedContainer)
        assertTrue(wavReport.container.isLossless)
        assertFalse(wavReport.container.extensionMismatch)
        assertTrue(wavReport.metrics.clippingSamples > 0L)
        assertTrue(abs(wavReport.metrics.dcOffsetLinear) > 0.01)
        assertTrue(wavReport.objectiveFindings.any { it.code == "HARD_CLIPPING" && it.severity == FindingSeverity.CRITICAL })
        assertTrue(wavReport.aiInterpretations.isEmpty())

        // FLAC round-trip analysis
        val cleanWav = File(workDir, "clean_48k.wav")
        WavCodec.generateSyntheticWav(
            targetFile = cleanWav,
            signalType = SyntheticSignalType.DYNAMIC_CHORD,
            sampleRate = 48000,
            durationSeconds = 2.0,
            channels = 2,
            bitsPerSample = 24
        )
        val flacFile = File(workDir, "clean_48k.flac")
        FlacEncoder.encodeWavToFlac(cleanWav, flacFile)
        val flacReport = AudioAnalysisEngine.analyzeFile(flacFile, File(workDir, "tmp"))
        assertEquals("FLAC", flacReport.container.detectedContainer)
        assertTrue(flacReport.container.isLossless)
        assertEquals(48000, flacReport.container.sampleRate)
        assertTrue(flacReport.metrics.leadingSilenceMs >= 300L)

        // Extension mismatch detection: disguise FLAC bytes under .mp3 name
        val disguisedFlac = File(workDir, "disguised.mp3")
        flacFile.copyTo(disguisedFlac, overwrite = true)
        val mismatchContainer = AudioAnalysisEngine.inspectContainer(disguisedFlac)
        assertEquals("FLAC", mismatchContainer.detectedContainer)
        assertEquals("mp3", mismatchContainer.fileExtension)
        assertTrue(mismatchContainer.extensionMismatch)

        // MP3 & Ogg/Opus forensic analysis
        val mp3File = File(workDir, "clean.mp3")
        Jump3rMp3Encoder.encodeWavToMp3(cleanWav, mp3File, bitrateKbps = 192)
        val mp3Container = AudioAnalysisEngine.inspectContainer(mp3File)
        assertEquals("MP3", mp3Container.detectedContainer)
        assertFalse(mp3Container.isLossless)

        val opusFile = File(workDir, "clean.opus")
        OggOpusEncoder.encodeWavToOggOpus(cleanWav, opusFile, bitrateKbps = 128)
        val opusReport = AudioAnalysisEngine.analyzeFile(opusFile, File(workDir, "tmp"))
        assertEquals("OGG/OPUS", opusReport.container.detectedContainer)
        assertFalse(opusReport.container.isLossless)
        assertEquals(48000, opusReport.container.sampleRate)
        assertFalse(opusReport.toJsonObject().toString().isBlank())
    }
}
