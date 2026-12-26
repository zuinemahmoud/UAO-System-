package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioConverter
import com.example.core.dsp.MetadataEditor
import com.example.core.dsp.WindowedSincResampler
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.models.MetadataDraft
import com.example.data.prefs.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2AudioEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resample192kTo48kPreservesPassbandAndAttenuatesAlias() {
        val sr = 192000
        val frames = sr / 5 // 0.2 s (fast in JVM)
        val src = tempFolder.newFile("src_192k.wav")
        val dst = tempFolder.newFile("dst_48k.wav")

        WavCodec.StreamingWavWriter(src, sr, channels = 2, bitsPerSample = 24).use { w ->
            val buf = DoubleArray(frames * 2)
            for (i in 0 until frames) {
                val pass = 0.5 * sin(2.0 * PI * 1000.0 * i / sr)
                buf[i * 2] = pass
                buf[i * 2 + 1] = pass
            }
            w.writeInterleaved(buf, frames)
        }

        val summary = AudioConverter.convertWav(
            inputWav = src,
            outputFile = dst,
            tempWavForAac = null,
            params = ExportParams(
                format = ExportFormat.WAV_24,
                preserveSourceSampleRate = false,
                sampleRate = 48000,
                channels = 2
            )
        )
        assertTrue(summary.contains("48000 Hz"))
        val outHeader = WavCodec.readHeader(dst)
        assertEquals(48000, outHeader.sampleRate)
        val passRms = computeRms(dst)
        assertEquals("1 kHz passband RMS must match input ~0.3535", 0.5 / sqrt(2.0), passRms, 0.025)

        val ultraSrc = tempFolder.newFile("ultra_192k.wav")
        val ultraDst = tempFolder.newFile("ultra_48k.wav")
        WavCodec.StreamingWavWriter(ultraSrc, sr, channels = 2, bitsPerSample = 24).use { w ->
            val buf = DoubleArray(frames * 2)
            for (i in 0 until frames) {
                val ultra = 0.5 * sin(2.0 * PI * 40000.0 * i / sr)
                buf[i * 2] = ultra
                buf[i * 2 + 1] = ultra
            }
            w.writeInterleaved(buf, frames)
        }
        AudioConverter.convertWav(
            inputWav = ultraSrc,
            outputFile = ultraDst,
            tempWavForAac = null,
            params = ExportParams(
                format = ExportFormat.WAV_24,
                preserveSourceSampleRate = false,
                sampleRate = 48000,
                channels = 2
            )
        )
        val ultraRms = computeRms(ultraDst)
        val attenuationDb = 20.0 * log10((passRms / ultraRms.coerceAtLeast(1e-9)).coerceAtLeast(1.0))
        assertTrue("40 kHz stopband attenuation should exceed 40 dB (got %.1f dB)".format(attenuationDb), attenuationDb > 40.0)
    }

    @Test
    fun wav32FloatRoundTripAndMetadataCopyPreserveFloatFormat() {
        val sr = 96000
        val frames = 4800
        val src = tempFolder.newFile("float32_src.wav")
        val out = tempFolder.newFile("float32_out.wav")
        val metaCopy = tempFolder.newFile("float32_meta.wav")

        WavCodec.StreamingWavWriter(src, sr, channels = 2, bitsPerSample = 32).use { w ->
            val buf = DoubleArray(frames * 2)
            for (i in 0 until frames) {
                val s = 0.25 * sin(2.0 * PI * 440.0 * i / sr)
                buf[i * 2] = s
                buf[i * 2 + 1] = -s
            }
            w.writeInterleaved(buf, frames)
        }

        val hIn = WavCodec.readHeader(src)
        assertEquals(3, hIn.audioFormat)
        assertEquals(32, hIn.bitsPerSample)
        assertEquals(96000, hIn.sampleRate)

        val msg = AudioConverter.convertWav(
            inputWav = src,
            outputFile = out,
            tempWavForAac = null,
            params = ExportParams(
                format = ExportFormat.WAV_32F,
                preserveSourceSampleRate = true,
                sampleRate = 96000,
                channels = 2
            )
        )
        assertTrue(msg.contains("32f"))
        val hOut = WavCodec.readHeader(out)
        assertEquals(3, hOut.audioFormat)
        assertEquals(32, hOut.bitsPerSample)

        MetadataEditor.writeWavMetadataCopy(
            inputWav = out,
            outputWav = metaCopy,
            draft = MetadataDraft(title = "Float Master", artist = "MFTH Studio")
        )
        val hMeta = WavCodec.readHeader(metaCopy)
        assertEquals("Metadata copy must keep IEEE float format tag 3", 3, hMeta.audioFormat)
        assertEquals("Metadata copy must keep 32-bit depth", 32, hMeta.bitsPerSample)
        assertEquals("Float Master", hMeta.metadata["title"])
    }

    @Test
    fun multichannelDownmixPreservesSurroundAndCenterAndExcludesLfe() {
        val lfeOnly = doubleArrayOf(0.0, 0.0, 0.0, 0.9, 0.0, 0.0)
        val (lLfe, rLfe) = WindowedSincResampler.downmixToStereo(lfeOnly, 0, 6)
        assertEquals(0.0, lLfe, 1e-9)
        assertEquals(0.0, rLfe, 1e-9)

        val centerOnly = doubleArrayOf(0.0, 0.0, 1.0, 0.0, 0.0, 0.0)
        val (lC, rC) = WindowedSincResampler.downmixToStereo(centerOnly, 0, 6)
        assertTrue(lC > 0.25)
        assertEquals(lC, rC, 1e-9)

        val surround71 = doubleArrayOf(0.0, 0.0, 0.0, 0.9, 1.0, 0.0, 0.0, 1.0)
        val (l71, r71) = WindowedSincResampler.downmixToStereo(surround71, 0, 8)
        assertTrue(l71 > 0.2)
        assertTrue(r71 > 0.2)
        assertEquals(l71, r71, 1e-9)
    }

    @Test
    fun bs1770WeightingExcludesLfeAndBoostsSurroundBy1p5Db() {
        val sr = 48000
        val frames = sr // 1 s

        fun writeSingleChannel51(name: String, activeChannel: Int): File {
            val f = tempFolder.newFile(name)
            WavCodec.StreamingWavWriter(f, sr, channels = 6, bitsPerSample = 24).use { w ->
                val buf = DoubleArray(frames * 6)
                for (i in 0 until frames) {
                    buf[i * 6 + activeChannel] = 0.25 * sin(2.0 * PI * 1000.0 * i / sr)
                }
                w.writeInterleaved(buf, frames)
            }
            return f
        }

        val lfeAnalysis = AudioAnalyzer.analyzeWav(writeSingleChannel51("lfe.wav", 3))
        val frontAnalysis = AudioAnalyzer.analyzeWav(writeSingleChannel51("front.wav", 0))
        val surroundAnalysis = AudioAnalyzer.analyzeWav(writeSingleChannel51("surround.wav", 4))

        assertEquals("LFE-only 5.1 track must measure -70 LUFS", -70.0, lfeAnalysis.lufsIntegrated, 0.1)
        val diffDb = surroundAnalysis.lufsIntegrated - frontAnalysis.lufsIntegrated
        assertEquals("Surround channel must weigh +1.5 dB over front channel", 1.5, diffDb, 0.2)
    }

    @Test
    fun ebuTech3342LraIgnoresVeryQuietTailBelowRelativeGate() {
        val sr = 16000
        val mainFrames = sr * 6 // 6 s steady program
        val tailFrames = sr * 4 // 4 s very quiet tail (~-44 dB quieter)
        val total = mainFrames + tailFrames
        val file = tempFolder.newFile("lra_tail.wav")
        WavCodec.StreamingWavWriter(file, sr, channels = 2, bitsPerSample = 24).use { w ->
            val buf = DoubleArray(total * 2)
            for (i in 0 until total) {
                val amp = if (i < mainFrames) 0.4 else 0.0025
                val s = amp * sin(2.0 * PI * 1000.0 * i / sr)
                buf[i * 2] = s
                buf[i * 2 + 1] = s
            }
            w.writeInterleaved(buf, total)
        }
        val analysis = AudioAnalyzer.analyzeWav(file)
        assertTrue(
            "EBU Tech 3342 relative gate should exclude the -44 dB quiet tail (LRA=${analysis.loudnessRangeLu}; ungated would be >35 LU)",
            analysis.loudnessRangeLu < 16.0
        )
    }

    @Test
    fun settingsStoreAccepts32BitFloatAnd192kHz() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = SettingsStore(context)
        store.setExtendedOptions(
            defaultLibraryDisplayStyle = "DETAILS",
            floatingMenuEnabled = true,
            floatingPlayerDefaultVisible = false,
            compactUiDensity = false,
            showTelemetryBadges = true,
            defaultExportFormat = ExportFormat.WAV_32F.name,
            defaultExportBitDepth = 32,
            defaultExportSampleRate = 192000,
            defaultDitherEnabled = false,
            defaultMonoMakerHz = 110f,
            defaultLoudnessMatchAb = true,
            defaultPlaybackSpeed = 1.0f,
            playerAutoPlayNext = true
        )
        val prefs = store.preferencesFlow.first()
        assertEquals(32, prefs.defaultExportBitDepth)
        assertEquals(192000, prefs.defaultExportSampleRate)
        assertEquals(ExportFormat.WAV_32F.name, prefs.defaultExportFormat)
    }

    @Test
    fun opusEncoderHandles51MultichannelAnd96kSourceViaUnifiedResampler() {
        val src96 = tempFolder.newFile("opus_src_96k.wav")
        val outOpus96 = tempFolder.newFile("out_96k.opus")
        WavCodec.StreamingWavWriter(src96, 96000, channels = 6, bitsPerSample = 24).use { w ->
            val frames = 96000 / 4 // 0.25 s
            val buf = DoubleArray(frames * 6)
            for (i in 0 until frames) {
                val tone = 0.35 * sin(2.0 * PI * 440.0 * i / 96000.0)
                buf[i * 6 + 4] = tone
                buf[i * 6 + 5] = tone
            }
            w.writeInterleaved(buf, frames)
        }
        OggOpusEncoder.encodeWavToOggOpus(src96, outOpus96, bitrateKbps = 128)
        assertTrue(outOpus96.exists() && outOpus96.length() > 100L)
    }

    private fun computeRms(wavFile: File): Double {
        var sumSq = 0.0
        var count = 0L
        WavCodec.streamFrames(wavFile, chunkFrames = 2048) { h, data, frames, _ ->
            val n = frames * h.channels
            for (i in 0 until n) {
                sumSq += data[i] * data[i]
            }
            count += n
            true
        }
        return if (count > 0) sqrt(sumSq / count.toDouble()) else 0.0
    }
}
