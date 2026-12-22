package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.FlacEncoder
import com.example.core.audio.Jump3rMp3Encoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.models.MetadataDraft
import com.example.core.storage.UaoStorageManager
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin

/**
 * Forensic unit tests for [MediaDecoder.probe] and [MediaDecoder.probeOrNull]:
 * - Valid WAV, MP3, and FLAC return exact sample rates, channels, bit depths, and formats.
 * - Corrupted files throw explicit IOException and NEVER silently return dummy default values (44.1 kHz / 2 ch).
 * - Unknown format files (e.g. text or arbitrary binaries) are rejected with clear errors.
 * - Non-existent files throw explicit IOException.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoMediaDecoderProbeTest {

    private lateinit var context: Context
    private lateinit var storage: UaoStorageManager
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        tempFiles.clear()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { if (it.exists()) it.delete() }
        storage.clearTemp()
    }

    private fun generateSineWav(
        name: String,
        sampleRate: Int = 48000,
        channels: Int = 2,
        bitsPerSample: Int = 24,
        durationSeconds: Double = 0.5,
        title: String = "Test Probe Track",
        artist: String = "UAO Engineering"
    ): File {
        val wav = storage.createTempFile(name, ".wav")
        tempFiles.add(wav)
        val frames = (sampleRate * durationSeconds).toLong()
        val chunk = 1024
        val buf = DoubleArray(chunk * channels)
        WavCodec.StreamingWavWriter(
            targetFile = wav,
            sampleRate = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample,
            dither = false,
            infoMetadata = MetadataDraft(title = title, artist = artist)
        ).use { writer ->
            var off = 0L
            while (off < frames) {
                val take = minOf(chunk.toLong(), frames - off).toInt()
                for (i in 0 until take) {
                    val t = (off + i).toDouble() / sampleRate.toDouble()
                    val s = 0.4 * sin(2.0 * PI * 440.0 * t)
                    for (c in 0 until channels) buf[i * channels + c] = s
                }
                writer.writeInterleaved(buf, take)
                off += take
            }
        }
        return wav
    }

    @Test
    fun validWavFileReturnsExactMetadata() {
        val wav = generateSineWav("probe_wav", sampleRate = 48000, channels = 2, bitsPerSample = 24, durationSeconds = 0.5)
        val info = MediaDecoder.probe(wav)

        assertEquals("WAV", info.format)
        assertEquals(48000, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(24, info.bitDepth)
        assertEquals(500L, info.durationMs)
        assertEquals("Test Probe Track", info.title)
        assertEquals("UAO Engineering", info.artist)
    }

    @Test
    fun validFlacFileReturnsExactMetadata() {
        val wav = generateSineWav("probe_flac_src", sampleRate = 48000, channels = 2, bitsPerSample = 24, durationSeconds = 0.5)
        val flac = storage.createTempFile("probe_flac", ".flac")
        tempFiles.add(flac)

        FlacEncoder.encodeWavToFlac(wav, flac, MetadataDraft(title = "FLAC Probe", artist = "UAO Flac"))
        val info = MediaDecoder.probe(flac)

        assertEquals("FLAC", info.format)
        assertEquals(48000, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(24, info.bitDepth)
        assertEquals(500L, info.durationMs)
    }

    @Test
    fun validMp3FileReturnsExactMetadata() {
        val wav = generateSineWav("probe_mp3_src", sampleRate = 44100, channels = 2, bitsPerSample = 16, durationSeconds = 0.5)
        val mp3 = storage.createTempFile("probe_mp3", ".mp3")
        tempFiles.add(mp3)

        Jump3rMp3Encoder.encodeWavToMp3(wav, mp3, bitrateKbps = 192, metadata = MetadataDraft(title = "MP3 Probe", artist = "UAO"))
        val info = MediaDecoder.probe(mp3)

        assertEquals("MP3", info.format)
        assertEquals(44100, info.sampleRate)
        assertEquals(2, info.channels)
        assertTrue("Duration must be approximately 500 ms", info.durationMs in 400L..600L)
    }

    @Test
    fun corruptFileThrowsExceptionAndNeverDefaults() {
        val corrupt = storage.createTempFile("corrupt_audio", ".bin")
        tempFiles.add(corrupt)
        // Write random corrupted pseudo-header and junk
        corrupt.writeBytes(byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte(), 0x99.toByte(), 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()))

        val ex = assertThrows(IOException::class.java) {
            MediaDecoder.probe(corrupt)
        }
        assertTrue("Exception must be descriptive, got: ${ex.message}", ex.message?.isNotBlank() == true)
        assertNull("probeOrNull must return null on corrupt file", MediaDecoder.probeOrNull(corrupt))
    }

    @Test
    fun unknownFormatFileIsRejectedWithClearError() {
        val textFile = storage.createTempFile("readme", ".txt")
        tempFiles.add(textFile)
        textFile.writeText("This is plain text document that should never be identified as an audio track.")

        val ex = assertThrows(IOException::class.java) {
            MediaDecoder.probe(textFile)
        }
        assertTrue("Exception must reject unknown format, got: ${ex.message}", ex.message?.contains("Unsupported or corrupt") == true || ex.message?.contains("audio track") == true)
    }

    @Test
    fun nonExistentFileThrowsIOException() {
        val nonExistent = File(context.filesDir, "does_not_exist_at_all_${System.nanoTime()}.wav")
        assertThrows(IOException::class.java) {
            MediaDecoder.probe(nonExistent)
        }
    }
}
