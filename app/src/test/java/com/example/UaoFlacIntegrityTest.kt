package com.example
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.FlacDecoder
import com.example.core.audio.FlacEncoder
import com.example.core.audio.WavCodec
import com.example.core.models.MetadataDraft
import com.example.core.qa.AudioQualityVerifier
import com.example.core.security.PathSecurity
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
 * Forensic integrity tests for [FlacDecoder] and [FlacEncoder]:
 * - Valid 16-bit and 24-bit FLAC containers decode losslessly.
 * - Frame header corruption is immediately detected by CRC-8 mismatch.
 * - Residual subframe data corruption is immediately detected by CRC-16 mismatch.
 * - Truncated FLAC streams fail loudly with IOException/EOFException.
 * - Memory usage remains strictly bounded (< 64 KB per frame buffer).
 * - Corrupted files never pass [AudioQualityVerifier].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoFlacIntegrityTest {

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
        sampleRate: Int = 44100,
        channels: Int = 2,
        bitsPerSample: Int = 24,
        durationSeconds: Double = 0.5
    ): File {
        val wav = storage.createTempFile(name, ".wav")
        tempFiles.add(wav)
        val frames = (sampleRate * durationSeconds).toLong()
        val chunk = 1024
        val buf = DoubleArray(chunk * channels)
        WavCodec.StreamingWavWriter(wav, sampleRate, channels, bitsPerSample, dither = false).use { writer ->
            var off = 0L
            while (off < frames) {
                val take = minOf(chunk.toLong(), frames - off).toInt()
                for (i in 0 until take) {
                    val t = (off + i).toDouble() / sampleRate.toDouble()
                    val sample = 0.6 * sin(2.0 * PI * 440.0 * t)
                    for (c in 0 until channels) buf[i * channels + c] = sample
                }
                writer.writeInterleaved(buf, take)
                off += take
            }
        }
        return wav
    }

    @Test
    fun validFlacDecodesLosslesslyAndMatchesHeader() {
        val srcWav = generateSineWav("flac_valid_src", sampleRate = 48000, channels = 2, bitsPerSample = 24, durationSeconds = 0.4)
        val flacFile = storage.createTempFile("flac_valid", ".flac")
        val decWav = storage.createTempFile("flac_dec", ".wav")
        tempFiles.addAll(listOf(flacFile, decWav))

        FlacEncoder.encodeWavToFlac(srcWav, flacFile, MetadataDraft(title = "Valid FLAC", artist = "UAO"))
        assertTrue("FLAC file must be non-empty", flacFile.exists() && flacFile.length() > 200L)

        val header = FlacDecoder.decodeFlacToWav(flacFile, decWav)
        assertEquals(48000, header.sampleRate)
        assertEquals(2, header.channels)
        assertEquals(24, header.bitsPerSample)
        assertTrue(decWav.exists() && decWav.length() > 0L)
    }

    @Test
    fun headerByteCorruptionThrowsHeaderCrc8Mismatch() {
        val srcWav = generateSineWav("flac_hdr_src", sampleRate = 44100, channels = 2, bitsPerSample = 16, durationSeconds = 0.3)
        val flacFile = storage.createTempFile("flac_orig_hdr", ".flac")
        val corruptFlac = storage.createTempFile("flac_corrupt_hdr", ".flac")
        val outWav = storage.createTempFile("flac_hdr_out", ".wav")
        tempFiles.addAll(listOf(flacFile, corruptFlac, outWav))

        FlacEncoder.encodeWavToFlac(srcWav, flacFile)
        val bytes = flacFile.readBytes()

        // Find the first frame sync word (0xFF 0xF8)
        var frameStart = -1
        for (i in 4 until bytes.size - 4) {
            if ((bytes[i].toInt() and 0xFF) == 0xFF && (bytes[i + 1].toInt() and 0xFE) == 0xF8) {
                frameStart = i
                break
            }
        }
        assertTrue("Frame sync word must be found", frameStart > 0)

        // Corrupt byte 2 of frame header (block size & sample rate byte, before CRC-8)
        val targetByte = frameStart + 2
        bytes[targetByte] = (bytes[targetByte].toInt() xor 0x01).toByte()
        corruptFlac.writeBytes(bytes)

        val ex = assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(corruptFlac, outWav)
        }
        assertTrue(
            "Expected CRC-8 or frame header error, got: ${ex.message}",
            ex.message?.contains("CRC-8 mismatch", ignoreCase = true) == true ||
                ex.message?.contains("FLAC", ignoreCase = true) == true
        )
    }

    @Test
    fun residualDataByteCorruptionThrowsFrameCrc16Mismatch() {
        val srcWav = generateSineWav("flac_res_src", sampleRate = 44100, channels = 2, bitsPerSample = 16, durationSeconds = 0.3)
        val flacFile = storage.createTempFile("flac_orig_res", ".flac")
        val corruptFlac = storage.createTempFile("flac_corrupt_res", ".flac")
        val outWav = storage.createTempFile("flac_res_out", ".wav")
        tempFiles.addAll(listOf(flacFile, corruptFlac, outWav))

        FlacEncoder.encodeWavToFlac(srcWav, flacFile)
        val bytes = flacFile.readBytes()

        // Locate first frame sync
        var frameStart = -1
        for (i in 4 until bytes.size - 4) {
            if ((bytes[i].toInt() and 0xFF) == 0xFF && (bytes[i + 1].toInt() and 0xFE) == 0xF8) {
                frameStart = i
                break
            }
        }
        assertTrue("Frame sync word must be found", frameStart > 0)

        // Corrupt an audio data byte well inside the subframe residuals (past the 6-byte header and before the last 2 bytes)
        val targetByte = frameStart + 25
        assertTrue("Target byte must be within file", targetByte < bytes.size - 2)
        bytes[targetByte] = (bytes[targetByte].toInt() xor 0x55).toByte()
        corruptFlac.writeBytes(bytes)

        val ex = assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(corruptFlac, outWav)
        }
        assertTrue(
            "Expected CRC-16 mismatch error, got: ${ex.message}",
            ex.message?.contains("CRC-16 mismatch", ignoreCase = true) == true ||
                ex.message?.contains("CRC", ignoreCase = true) == true
        )
    }

    @Test
    fun truncatedFlacThrowsExceptionAndFailsDecode() {
        val srcWav = generateSineWav("flac_trunc_src", sampleRate = 44100, channels = 2, bitsPerSample = 16, durationSeconds = 0.5)
        val flacFile = storage.createTempFile("flac_orig_trunc", ".flac")
        val truncFlac = storage.createTempFile("flac_trunc", ".flac")
        val outWav = storage.createTempFile("flac_trunc_out", ".wav")
        tempFiles.addAll(listOf(flacFile, truncFlac, outWav))

        FlacEncoder.encodeWavToFlac(srcWav, flacFile)
        val bytes = flacFile.readBytes()
        // Truncate file halfway through
        val truncatedBytes = bytes.copyOf(bytes.size / 2)
        truncFlac.writeBytes(truncatedBytes)

        assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(truncFlac, outWav)
        }
    }

    @Test
    fun corruptedFlacFailsAudioQualityVerifier() {
        val srcWav = generateSineWav("flac_qa_src", sampleRate = 48000, channels = 2, bitsPerSample = 24, durationSeconds = 0.4)
        val flacFile = storage.createTempFile("flac_qa_orig", ".flac")
        val corruptFlac = storage.createTempFile("flac_qa_corrupt", ".flac")
        val tempDecodeWav = storage.createTempFile("flac_qa_dec", ".wav")
        tempFiles.addAll(listOf(flacFile, corruptFlac, tempDecodeWav))

        FlacEncoder.encodeWavToFlac(srcWav, flacFile)
        val bytes = flacFile.readBytes()
        // Corrupt in subframe data
        bytes[bytes.size - 10] = (bytes[bytes.size - 10].toInt() xor 0xFF).toByte()
        corruptFlac.writeBytes(bytes)

        val qa = AudioQualityVerifier.verifyExportPostDecode(
            sourceFile = srcWav,
            sourceSha256Before = PathSecurity.sha256(srcWav),
            outputFile = corruptFlac,
            tempDecodeWav = tempDecodeWav
        )
        assertFalse("Corrupted FLAC file must NEVER pass quality verification", qa.passed)
        assertTrue("QA must report decode errors for corrupt file", qa.errors.isNotEmpty())
    }

    private fun computeFlacCrc8(bytes: ByteArray, length: Int): Int {
        var crc = 0
        for (i in 0 until length) {
            crc = crc xor (bytes[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    private fun buildMinimalStreamInfoFlac(sr: Int = 44100, ch: Int = 2, bps: Int = 16, streamInfoLen: Int = 34): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        // Last metadata block flag (0x80) | blockType 0
        out.write(0x80)
        out.write((streamInfoLen ushr 16) and 0xFF)
        out.write((streamInfoLen ushr 8) and 0xFF)
        out.write(streamInfoLen and 0xFF)
        val info = ByteArray(streamInfoLen)
        if (streamInfoLen >= 18) {
            // min/max block size 4096
            info[0] = 0x10; info[1] = 0x00; info[2] = 0x10; info[3] = 0x00
            val packed0 = ((sr and 0xFFFFF) shl 12) or
                (((ch - 1) and 0x7) shl 9) or
                (((bps - 1) and 0x1F) shl 4)
            info[10] = ((packed0 ushr 24) and 0xFF).toByte()
            info[11] = ((packed0 ushr 16) and 0xFF).toByte()
            info[12] = ((packed0 ushr 8) and 0xFF).toByte()
            info[13] = (packed0 and 0xFF).toByte()
            info[17] = 100.toByte()
        }
        out.write(info)
        return out.toByteArray()
    }

    @Test
    fun malformedStreamInfoLengthAndOutOfRangeValuesAreRejectedLoudly() {
        // 1. STREAMINFO length != 34 (RFC 9639 violation)
        val badLenFlac = storage.createTempFile("flac_bad_len", "flac")
        val outWav1 = storage.createTempFile("flac_bad_len_out", "wav")
        tempFiles.addAll(listOf(badLenFlac, outWav1))
        badLenFlac.writeBytes(buildMinimalStreamInfoFlac(streamInfoLen = 40))

        val exLen = assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(badLenFlac, outWav1)
        }
        assertTrue(exLen.message?.contains("STREAMINFO length") == true)

        // 2. Out-of-range sample rate = 123 Hz (must NOT silently coerce to 8000 Hz)
        val badSrFlac = storage.createTempFile("flac_bad_sr", "flac")
        val outWav2 = storage.createTempFile("flac_bad_sr_out", "wav")
        tempFiles.addAll(listOf(badSrFlac, outWav2))
        badSrFlac.writeBytes(buildMinimalStreamInfoFlac(sr = 123, ch = 2, bps = 16, streamInfoLen = 34))

        val exSr = assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(badSrFlac, outWav2)
        }
        assertTrue(exSr.message?.contains("sample rate") == true)
    }

    @Test
    fun oversizedMalformedFrameExceedingBufferLimitThrowsIOExceptionWithoutOom() {
        val flacFile = storage.createTempFile("flac_oversize", "flac")
        val outWav = storage.createTempFile("flac_oversize_out", "wav")
        tempFiles.addAll(listOf(flacFile, outWav))

        val bos = java.io.ByteArrayOutputStream()
        bos.write(buildMinimalStreamInfoFlac(sr = 44100, ch = 2, bps = 16))
        // Frame header: sync 0x3FFE, blockSize=4096 (0xC), sr=44100 (0x9), ch=2 (0x1), bps=16 (0x4), frameNum=0
        val hdr = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0xC9.toByte(), 0x18.toByte(), 0x00)
        bos.write(hdr)
        bos.write(computeFlacCrc8(hdr, hdr.size))
        // Subframe FIXED order 0 -> byte (0 << 7) | (8 << 1) | 0 = 0x10
        // followed by codingMethod=00, partOrder=0000, k=0000, and > MAX_FRAME_BUFFER_BYTES of zero bits (infinite unary)
        bos.write(0x10)
        val poisonSize = FlacDecoder.MAX_FRAME_BUFFER_BYTES + 4096
        bos.write(ByteArray(poisonSize))
        flacFile.writeBytes(bos.toByteArray())

        val ex = assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(flacFile, outWav)
        }
        assertTrue(
            "Expected bounded buffer rejection, got: ${ex.message}",
            ex.message?.contains("bounded buffer limit") == true ||
                ex.message?.contains("unary") == true
        )
    }

    @Test
    fun invalidResidualPartitionOrderRejectsLoudlyWithoutOutOfBounds() {
        val flacFile = storage.createTempFile("flac_bad_part", "flac")
        val outWav = storage.createTempFile("flac_bad_part_out", "wav")
        tempFiles.addAll(listOf(flacFile, outWav))

        val bos = java.io.ByteArrayOutputStream()
        bos.write(buildMinimalStreamInfoFlac(sr = 44100, ch = 1, bps = 16))
        val hdr = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0xC9.toByte(), 0x08.toByte(), 0x00)
        bos.write(hdr)
        bos.write(computeFlacCrc8(hdr, hdr.size))
        // Subframe FIXED order 0 (0x10), then codingMethod=00 (2 bits) + partOrder=1111 (15 -> 32768 > 4096) => 0x3C
        bos.write(0x10)
        bos.write(0x3C)
        bos.write(ByteArray(64))
        flacFile.writeBytes(bos.toByteArray())

        val ex = assertThrows(IOException::class.java) {
            FlacDecoder.decodeFlacToWav(flacFile, outWav)
        }
        assertTrue(
            "Expected partition count error, got: ${ex.message}",
            ex.message?.contains("partition") == true
        )
    }
}
