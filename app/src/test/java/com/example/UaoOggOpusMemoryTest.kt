package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.OggOpusEncoder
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
import kotlin.math.abs
import kotlin.math.sin

/**
 * Forensic tests for [OggOpusEncoder]:
 * - Streaming Ogg page parser with unreflected CRC-32 (0x04C11DB7) validation.
 * - Single-pass bounded-memory decoding without full-file read or heap spike (< 10 MB heap delta).
 * - Immediate rejection of corrupt pages (CRC-32 mismatch) and truncated streams.
 * - Accuracy of decoded WAV sample rate (48 kHz) and duration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoOggOpusMemoryTest {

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
        durationSeconds: Double = 5.0,
        freqHz: Double = 440.0
    ): File {
        val wav = storage.createTempFile(name, ".wav")
        tempFiles.add(wav)
        val frames = (sampleRate * durationSeconds).toLong()
        val chunk = 1024
        val buf = DoubleArray(chunk * channels)
        WavCodec.StreamingWavWriter(wav, sampleRate, channels, 16, dither = false).use { writer ->
            var off = 0L
            while (off < frames) {
                val take = minOf(chunk.toLong(), frames - off).toInt()
                for (i in 0 until take) {
                    val t = (off + i).toDouble() / sampleRate.toDouble()
                    val s = 0.5 * sin(2.0 * PI * freqHz * t)
                    for (c in 0 until channels) buf[i * channels + c] = s
                }
                writer.writeInterleaved(buf, take)
                off += take
            }
        }
        return wav
    }

    @Test
    fun oggOpusEncodeDecodeStreamingPreservesFormatAndBoundedMemory() {
        // 10-second test audio to stress streaming pages and measure memory
        val srcWav = generateSineWav("opus_stream_src", sampleRate = 48000, channels = 2, durationSeconds = 10.0, freqHz = 440.0)
        val opusFile = storage.createTempFile("opus_stream", ".opus")
        val decWav = storage.createTempFile("opus_dec", ".wav")
        tempFiles.addAll(listOf(opusFile, decWav))

        OggOpusEncoder.encodeWavToOggOpus(
            wavFile = srcWav,
            targetOpus = opusFile,
            bitrateKbps = 128,
            metadata = MetadataDraft(title = "Streaming Test", artist = "UAO")
        )
        assertTrue(opusFile.exists() && opusFile.length() > 5000L)

        // Measure heap before and after decode
        System.gc()
        Thread.sleep(50)
        val runtime = Runtime.getRuntime()
        val memBefore = runtime.totalMemory() - runtime.freeMemory()

        val header = OggOpusEncoder.decodeOggOpusToWav(opusFile, decWav)

        System.gc()
        Thread.sleep(50)
        val memAfter = runtime.totalMemory() - runtime.freeMemory()
        val deltaMb = (memAfter - memBefore) / (1024L * 1024L)

        assertEquals("Decoded sample rate must match canonical 48000 Hz Opus rate", 48000, header.sampleRate)
        assertEquals(2, header.channels)
        assertEquals(16, header.bitsPerSample)
        val durationSec = header.totalFrames.toDouble() / header.sampleRate.toDouble()
        assertEquals("Duration must be preserved within 50 ms of source 10.0s", 10.0, durationSec, 0.05)

        // Verify heap delta remains small (< 10 MB)
        assertTrue("Heap delta during decode must remain bounded (< 10 MB, got $deltaMb MB)", deltaMb < 10L)
    }

    @Test
    fun corruptOggPageFailsWithCrc32Mismatch() {
        val srcWav = generateSineWav("opus_corrupt_src", sampleRate = 48000, channels = 1, durationSeconds = 1.0)
        val opusFile = storage.createTempFile("opus_orig", ".opus")
        val corruptOpus = storage.createTempFile("opus_corrupt", ".opus")
        val outWav = storage.createTempFile("opus_corrupt_out", ".wav")
        tempFiles.addAll(listOf(opusFile, corruptOpus, outWav))

        OggOpusEncoder.encodeWavToOggOpus(srcWav, opusFile)
        val bytes = opusFile.readBytes()

        // Locate page 2 or page 3 (audio data page) by finding 'OggS'
        var secondPagePos = -1
        var count = 0
        for (i in 0 until bytes.size - 4) {
            if (bytes[i] == 'O'.code.toByte() && bytes[i + 1] == 'g'.code.toByte() &&
                bytes[i + 2] == 'g'.code.toByte() && bytes[i + 3] == 'S'.code.toByte()
            ) {
                count++
                if (count == 3) {
                    secondPagePos = i
                    break
                }
            }
        }
        assertTrue("At least 3 Ogg pages must be present in encoded stream", secondPagePos > 0)

        // Corrupt a byte in the page body
        bytes[secondPagePos + 35] = (bytes[secondPagePos + 35].toInt() xor 0xFF).toByte()
        corruptOpus.writeBytes(bytes)

        val ex = assertThrows(IOException::class.java) {
            OggOpusEncoder.decodeOggOpusToWav(corruptOpus, outWav)
        }
        assertTrue("Error must mention CRC-32 mismatch, got: ${ex.message}", ex.message?.contains("CRC-32 mismatch") == true)
    }

    @Test
    fun truncatedOggOpusFailsCleanly() {
        val srcWav = generateSineWav("opus_trunc_src", sampleRate = 48000, channels = 1, durationSeconds = 2.0)
        val opusFile = storage.createTempFile("opus_orig_trunc", ".opus")
        val truncOpus = storage.createTempFile("opus_trunc", ".opus")
        val outWav = storage.createTempFile("opus_trunc_out", ".wav")
        tempFiles.addAll(listOf(opusFile, truncOpus, outWav))

        OggOpusEncoder.encodeWavToOggOpus(srcWav, opusFile)
        val bytes = opusFile.readBytes()
        // Cut file in the middle of a page
        truncOpus.writeBytes(bytes.copyOf(bytes.size / 2 + 10))

        assertThrows(IOException::class.java) {
            OggOpusEncoder.decodeOggOpusToWav(truncOpus, outWav)
        }
    }

    @Test
    fun probeOggOpusExtractsMetadataAndAccurateDurationWithoutFullDecode() {
        val srcWav = generateSineWav("opus_probe_src", sampleRate = 48000, channels = 2, durationSeconds = 3.5)
        val opusFile = storage.createTempFile("opus_probe", ".opus")
        tempFiles.add(opusFile)

        OggOpusEncoder.encodeWavToOggOpus(
            wavFile = srcWav,
            targetOpus = opusFile,
            bitrateKbps = 160,
            metadata = MetadataDraft(title = "Probe Title", artist = "Probe Artist", album = "Probe Album")
        )

        val info = OggOpusEncoder.probeOggOpus(opusFile)
        assertNotNull(info)
        assertEquals("OPUS", info!!.format)
        assertEquals(48000, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals("Probe Title", info.title)
        assertEquals("Probe Artist", info.artist)
        assertEquals("Probe Album", info.album)
        assertEquals(3500L, info.durationMs)
    }
}
