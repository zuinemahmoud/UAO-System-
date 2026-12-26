package com.example

import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioConverter
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.models.ExportQualityLevel
import com.example.core.models.MetadataDraft
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * UAO V4.4 verification suite — Audio Arbitration & High-Quality Pipeline:
 * - Bit-perfect WAV passthrough & metadata preservation
 * - Single final quantization & TPDF strictly on reduction to 16-bit PCM
 * - Default preservation of source sample rate (no silent upsampling)
 * - Offline Hann-sinc anti-aliasing resampling
 * - Four real ExportQualityLevel codec tiers & honest optional formats
 * - Post-encode/decode verification detecting clipping & True Peak overshoot
 * - Clean cancellation handling
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV44AudioPipelineTest {

    private fun writeSineWav(
        file: File,
        sr: Int,
        ch: Int,
        bits: Int,
        sec: Double,
        freq: Double,
        amp: Double = 0.5,
        meta: MetadataDraft? = null
    ) {
        val frames = (sr * sec).toLong()
        val buf = DoubleArray(1024 * ch)
        WavCodec.StreamingWavWriter(file, sr, ch, bits, dither = false, infoMetadata = meta).use { w ->
            var off = 0L
            while (off < frames) {
                val take = minOf(1024L, frames - off).toInt()
                for (f in 0 until take) {
                    val v = amp * sin(2.0 * PI * freq * ((off + f).toDouble() / sr))
                    for (c in 0 until ch) buf[f * ch + c] = v
                }
                w.writeInterleaved(buf, take)
                off += take
            }
        }
    }

    private fun readPcmBytes(wav: File): ByteArray {
        val hdr = WavCodec.readHeader(wav)
        val out = ByteArray(hdr.dataSize.toInt())
        RandomAccessFile(wav, "r").use { raf ->
            raf.seek(hdr.dataOffset)
            raf.readFully(out)
        }
        return out
    }

    private fun rmsOf(wav: File): Double {
        val hdr = WavCodec.readHeader(wav)
        var sumSq = 0.0
        var n = 0L
        WavCodec.streamFrames(wav, chunkFrames = 1024) { _, data, frames, _ ->
            for (f in 0 until frames) {
                val s = data[f * hdr.channels]
                sumSq += s * s
                n++
            }
            true
        }
        return sqrt(sumSq / n.coerceAtLeast(1L))
    }

    @Test
    fun bitPerfectWavPassthroughPreservesPcmBytesAndMetadata() {
        val dir = createTempDirectory("uao_v44_bitperfect").toFile()
        try {
            val meta = MetadataDraft(title = "Atlas Breeze", artist = "MFTH Studio", album = "Morocco Sessions", comment = "Master Test")
            val src = File(dir, "src_24.wav")
            val out = File(dir, "out_24.wav")
            writeSineWav(src, sr = 44100, ch = 2, bits = 24, sec = 0.25, freq = 1000.0, amp = 0.4, meta = meta)

            val msg = AudioConverter.convertWav(
                inputWav = src,
                outputFile = out,
                tempWavForAac = null,
                params = ExportParams(
                    format = ExportFormat.WAV_24,
                    preserveSourceSampleRate = true,
                    sampleRate = 96000, // MUST be ignored because preserveSourceSampleRate = true
                    channels = 2,
                    dither = true
                )
            )
            assertTrue("Expected bit-perfect message, got: $msg", msg.contains("Bit-perfect"))
            assertArrayEquals("PCM bytes must be bit-for-bit identical", readPcmBytes(src), readPcmBytes(out))

            val outHdr = WavCodec.readHeader(out)
            assertEquals(44100, outHdr.sampleRate)
            assertEquals(24, outHdr.bitsPerSample)
            assertEquals("Atlas Breeze", outHdr.metadata["title"])
            assertEquals("MFTH Studio", outHdr.metadata["artist"])
            assertEquals("Morocco Sessions", outHdr.metadata["album"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tpdfDitherAppliesOnlyOnReductionTo16BitAndNeverOn24BitOr16To16() {
        val dir = createTempDirectory("uao_v44_tpdf").toFile()
        try {
            // 1) 16-bit -> 16-bit with dither=true MUST stay bit-perfect (no repeated dithering!)
            val src16 = File(dir, "src_16.wav")
            val out16 = File(dir, "out_16.wav")
            writeSineWav(src16, sr = 44100, ch = 2, bits = 16, sec = 0.2, freq = 440.0, amp = 0.05)
            AudioConverter.convertWav(
                src16, out16, null,
                ExportParams(format = ExportFormat.WAV_16, preserveSourceSampleRate = true, channels = 2, dither = true)
            )
            assertArrayEquals("16->16 must NOT re-dither", readPcmBytes(src16), readPcmBytes(out16))

            // 2) StreamingWavWriter with 24-bit and dither=true vs dither=false MUST be identical
            val w24On = File(dir, "w24_on.wav")
            val w24Off = File(dir, "w24_off.wav")
            val buf = DoubleArray(1024) { i -> 0.001 * sin(2.0 * PI * 440.0 * i / 44100.0) }
            WavCodec.StreamingWavWriter(w24On, 44100, 1, 24, dither = true).use { it.writeInterleaved(buf, 1024) }
            WavCodec.StreamingWavWriter(w24Off, 44100, 1, 24, dither = false).use { it.writeInterleaved(buf, 1024) }
            assertArrayEquals("24-bit output must NEVER apply TPDF dither", readPcmBytes(w24Off), readPcmBytes(w24On))

            // 3) 24-bit -> 16-bit reduction: dither=true MUST differ from dither=false
            val src24 = File(dir, "src_24_quiet.wav")
            val out16Dither = File(dir, "out_16_dither.wav")
            val out16Trunc = File(dir, "out_16_trunc.wav")
            writeSineWav(src24, sr = 44100, ch = 2, bits = 24, sec = 0.2, freq = 440.0, amp = 0.002)
            AudioConverter.convertWav(
                src24, out16Dither, null,
                ExportParams(format = ExportFormat.WAV_16, preserveSourceSampleRate = true, channels = 2, dither = true)
            )
            AudioConverter.convertWav(
                src24, out16Trunc, null,
                ExportParams(format = ExportFormat.WAV_16, preserveSourceSampleRate = true, channels = 2, dither = false)
            )
            assertFalse("24->16 reduction with TPDF must differ from undithered quantization", readPcmBytes(out16Dither).contentEquals(readPcmBytes(out16Trunc)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun exportConverterUsesHannSincAntiAliasingWhenResampling() {
        val dir = createTempDirectory("uao_v44_src").toFile()
        try {
            val pass96 = File(dir, "pass_1k_96k.wav")
            val stop96 = File(dir, "stop_30k_96k.wav")
            val pass44 = File(dir, "pass_44k.wav")
            val stop44 = File(dir, "stop_44k.wav")
            writeSineWav(pass96, sr = 96000, ch = 2, bits = 24, sec = 0.25, freq = 1000.0, amp = 0.5)
            writeSineWav(stop96, sr = 96000, ch = 2, bits = 24, sec = 0.25, freq = 30000.0, amp = 0.5)

            val resParams = ExportParams(
                format = ExportFormat.WAV_24,
                preserveSourceSampleRate = false,
                sampleRate = 44100,
                channels = 2
            )
            val msg = AudioConverter.convertWav(pass96, pass44, null, resParams)
            AudioConverter.convertWav(stop96, stop44, null, resParams)
            assertTrue(
                "Expected windowed-sinc SRC note, got: $msg",
                msg.contains("Blackman-Harris SRC") || msg.contains("Hann-sinc SRC")
            )

            val hdr = WavCodec.readHeader(pass44)
            assertEquals(44100, hdr.sampleRate)
            assertEquals(0.25, hdr.totalFrames.toDouble() / 44100.0, 0.01)

            val passRms = rmsOf(pass44)
            val stopRms = rmsOf(stop44)
            assertTrue("1 kHz passband must stay strong ($passRms)", passRms > 0.30)
            assertTrue("30 kHz stopband must be heavily rejected above 22.05 kHz Nyquist (stop=$stopRms, pass=$passRms)", stopRms < passRms * 0.10)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun verifyExportPostDecodeDetectsClippingAndTruePeakOvershootAndPreservesSource() {
        val dir = createTempDirectory("uao_v44_verify").toFile()
        try {
            val clean = File(dir, "clean.wav")
            val clipped = File(dir, "clipped.wav")
            writeSineWav(clean, sr = 44100, ch = 2, bits = 24, sec = 0.3, freq = 1000.0, amp = 0.5)
            writeSineWav(clipped, sr = 44100, ch = 2, bits = 16, sec = 0.3, freq = 1000.0, amp = 1.35)

            val cleanSha = PathSecurity.sha256(clean)
            val cleanRep = AudioQualityVerifier.verifyExportPostDecode(clean, cleanSha, clean)
            assertTrue(cleanRep.passed)
            assertTrue(cleanRep.sourceIntegrityOk)
            assertEquals(0L, cleanRep.clippingSamples)
            assertTrue(cleanRep.truePeakDbtp < -1.0)
            assertEquals(44100, cleanRep.sampleRate)
            assertTrue(cleanRep.warnings.isEmpty())

            val clipSha = PathSecurity.sha256(clipped)
            val clipRep = AudioQualityVerifier.verifyExportPostDecode(clipped, clipSha, clipped)
            assertTrue(clipRep.sourceIntegrityOk)
            assertTrue("Clipping must be detected post-export", clipRep.clippingSamples > 0L)
            assertTrue("Overshoot warning expected, got ${clipRep.warnings}", clipRep.warnings.any { it.contains("clipping", ignoreCase = true) })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun exportQualityLevelsMapToRealBitratesAndOptionalEncodersStayHonest() {
        val bitrates = ExportQualityLevel.entries.map { it.aacBitrateKbps }
        assertEquals(listOf(128, 192, 256, 320), bitrates)
        assertTrue(ExportParams().preserveSourceSampleRate)
        assertTrue(ExportFormat.WAV_16.supportedNatively && ExportFormat.WAV_16.lossless)
        assertTrue(ExportFormat.WAV_24.supportedNatively && ExportFormat.WAV_24.lossless)
        listOf(ExportFormat.WAV_16, ExportFormat.WAV_24, ExportFormat.FLAC, ExportFormat.AAC_M4A, ExportFormat.MP3, ExportFormat.OPUS).forEach { fmt ->
            assertTrue("${fmt.name} must now be embedded natively", fmt.supportedNatively)
        }
        assertFalse("OGG_VORBIS remains optional (not bundled)", ExportFormat.OGG_VORBIS.supportedNatively)
    }

    @Test
    fun exportConverterHandlesCancellationCleanly() {
        val dir = createTempDirectory("uao_v44_cancel").toFile()
        try {
            val src = File(dir, "src.wav")
            val out = File(dir, "out.wav")
            writeSineWav(src, sr = 44100, ch = 2, bits = 24, sec = 0.5, freq = 1000.0)
            assertThrows(InterruptedException::class.java) {
                AudioConverter.convertWav(
                    src, out, null,
                    ExportParams(format = ExportFormat.WAV_24, preserveSourceSampleRate = true),
                    isCancelled = { true }
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
