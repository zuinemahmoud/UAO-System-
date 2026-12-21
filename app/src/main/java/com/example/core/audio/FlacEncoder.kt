package com.example.core.audio

import com.example.core.models.MetadataDraft
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin RFC 9639 lossless FLAC encoder (16-bit & 24-bit PCM, mono/stereo).
 * - Streams WAV input in bounded 4096-frame blocks (constant ~250 KB RAM footprint).
 * - Evaluates FIXED predictors (order 0..4) with Partitioned Rice / Rice2 coding and
 *   automatic VERBATIM fallback so any 16-bit or 24-bit waveform encodes bit-exactly.
 * - Writes exact STREAMINFO totalSamples + 16-byte PCM MD5 signature and optional VORBIS_COMMENT tags.
 */
object FlacEncoder {

    private const val BLOCK_SIZE = 4096

    fun encodeWavToFlac(
        wavFile: File,
        targetFlac: File,
        metadata: MetadataDraft = MetadataDraft(),
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ) {
        val header = WavCodec.readHeader(wavFile)
        val sr = header.sampleRate.coerceIn(8000, 192000)
        val ch = header.channels.coerceIn(1, 2)
        val bps = if (header.bitsPerSample > 16) 24 else 16
        val totalFrames = header.totalFrames.coerceAtLeast(0L)

        val mergedMeta = MetadataDraft(
            title = metadata.title.ifBlank { header.metadata["title"].orEmpty() },
            artist = metadata.artist.ifBlank { header.metadata["artist"].orEmpty() },
            album = metadata.album.ifBlank { header.metadata["album"].orEmpty() },
            genre = metadata.genre.ifBlank { header.metadata["genre"].orEmpty() },
            year = metadata.year.ifBlank { header.metadata["year"].orEmpty() },
            trackNumber = metadata.trackNumber.ifBlank { header.metadata["trackNumber"].orEmpty() },
            comment = metadata.comment.ifBlank { header.metadata["comment"].orEmpty() }
        )
        val vorbisCommentBlock = buildVorbisCommentPayload(mergedMeta)

        val md5 = MessageDigest.getInstance("MD5")
        val blockSamples = Array(ch) { IntArray(BLOCK_SIZE) }
        val pcmDigestChunk = ByteArray(BLOCK_SIZE * ch * (bps / 8))
        var fill = 0
        var frameNumber = 0L
        var encodedFrames = 0L
        var minBlockSeen = Int.MAX_VALUE
        var maxBlockSeen = 0
        var minFrameBytes = Int.MAX_VALUE
        var maxFrameBytes = 0

        val maxVal = (1L shl (bps - 1)) - 1L
        val minVal = -(1L shl (bps - 1))
        val scale = (1L shl (bps - 1)).toDouble()

        BufferedOutputStream(FileOutputStream(targetFlac), 64 * 1024).use { out ->
            // 1. fLaC stream marker
            out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))

            // 2. Placeholder STREAMINFO block (patched on finalize at offset 4..41)
            val streamInfoLast = vorbisCommentBlock == null
            writeMetadataHeader(out, isLast = streamInfoLast, type = 0, length = 34)
            out.write(ByteArray(34))

            // 3. Optional VORBIS_COMMENT block (type = 4)
            if (vorbisCommentBlock != null) {
                writeMetadataHeader(out, isLast = true, type = 4, length = vorbisCommentBlock.size)
                out.write(vorbisCommentBlock)
            }

            fun flushBlock(count: Int) {
                if (count <= 0) return
                minBlockSeen = min(minBlockSeen, count)
                maxBlockSeen = max(maxBlockSeen, count)

                // Update raw little-endian interleaved PCM MD5
                var digestPos = 0
                for (f in 0 until count) {
                    for (c in 0 until ch) {
                        val v = blockSamples[c][f]
                        pcmDigestChunk[digestPos++] = (v and 0xFF).toByte()
                        pcmDigestChunk[digestPos++] = ((v ushr 8) and 0xFF).toByte()
                        if (bps == 24) {
                            pcmDigestChunk[digestPos++] = ((v ushr 16) and 0xFF).toByte()
                        }
                    }
                }
                md5.update(pcmDigestChunk, 0, digestPos)

                val frameBytes = encodeFrame(
                    samples = blockSamples,
                    blockSize = count,
                    channels = ch,
                    sampleRate = sr,
                    bitsPerSample = bps,
                    frameNumber = frameNumber
                )
                minFrameBytes = min(minFrameBytes, frameBytes.size)
                maxFrameBytes = max(maxFrameBytes, frameBytes.size)
                out.write(frameBytes)
                frameNumber++
                encodedFrames += count
            }

            WavCodec.streamFrames(wavFile, chunkFrames = 2048) { h, interleaved, framesRead, _ ->
                if (isCancelled()) throw InterruptedException("FLAC encoding canceled")
                val inCh = h.channels
                for (f in 0 until framesRead) {
                    val base = f * inCh
                    val s0 = interleaved[base]
                    val s1 = if (inCh >= 2) interleaved[base + 1] else s0
                    blockSamples[0][fill] = (s0 * scale).roundToInt().toLong().coerceIn(minVal, maxVal).toInt()
                    if (ch >= 2) {
                        blockSamples[1][fill] = (s1 * scale).roundToInt().toLong().coerceIn(minVal, maxVal).toInt()
                    }
                    fill++
                    if (fill == BLOCK_SIZE) {
                        flushBlock(fill)
                        fill = 0
                        if (totalFrames > 0L) {
                            onProgress((encodedFrames.toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.96f))
                        }
                    }
                }
                true
            }
            if (fill > 0) {
                flushBlock(fill)
            }
            out.flush()
        }

        // Patch exact STREAMINFO metadata header/payload
        val digest = md5.digest()
        val finalMinBlock = if (minBlockSeen == Int.MAX_VALUE) 16 else minBlockSeen.coerceIn(16, 65535)
        val finalMaxBlock = if (maxBlockSeen <= 0) 16 else maxBlockSeen.coerceIn(finalMinBlock, 65535)
        val finalMinFrame = if (minFrameBytes == Int.MAX_VALUE) 0 else minFrameBytes
        val finalMaxFrame = maxFrameBytes
        val streamInfo = buildStreamInfo(
            minBlock = finalMinBlock,
            maxBlock = finalMaxBlock,
            minFrame = finalMinFrame,
            maxFrame = finalMaxFrame,
            sampleRate = sr,
            channels = ch,
            bps = bps,
            totalSamples = encodedFrames,
            md5 = digest
        )
        RandomAccessFile(targetFlac, "rw").use { raf ->
            raf.seek(8L) // 4 ("fLaC") + 4 (metadata block header)
            raf.write(streamInfo)
        }
        onProgress(1f)
    }

    private fun writeMetadataHeader(out: BufferedOutputStream, isLast: Boolean, type: Int, length: Int) {
        val b0 = ((if (isLast) 0x80 else 0x00) or (type and 0x7F))
        out.write(b0)
        out.write((length ushr 16) and 0xFF)
        out.write((length ushr 8) and 0xFF)
        out.write(length and 0xFF)
    }

    private fun buildStreamInfo(
        minBlock: Int,
        maxBlock: Int,
        minFrame: Int,
        maxFrame: Int,
        sampleRate: Int,
        channels: Int,
        bps: Int,
        totalSamples: Long,
        md5: ByteArray
    ): ByteArray {
        val bw = BitWriter(34)
        bw.writeBits(minBlock, 16)
        bw.writeBits(maxBlock, 16)
        bw.writeBits(minFrame, 24)
        bw.writeBits(maxFrame, 24)
        bw.writeBits(sampleRate, 20)
        bw.writeBits(channels - 1, 3)
        bw.writeBits(bps - 1, 5)
        bw.writeBitsLong(totalSamples, 36)
        val out = bw.toByteArray()
        require(out.size == 18)
        return out + md5.copyOf(16)
    }

    private fun buildVorbisCommentPayload(meta: MetadataDraft): ByteArray? {
        val tags = buildList {
            if (meta.title.isNotBlank()) add("TITLE=${meta.title.trim()}")
            if (meta.artist.isNotBlank()) add("ARTIST=${meta.artist.trim()}")
            if (meta.album.isNotBlank()) add("ALBUM=${meta.album.trim()}")
            if (meta.genre.isNotBlank()) add("GENRE=${meta.genre.trim()}")
            if (meta.year.isNotBlank()) add("DATE=${meta.year.trim()}")
            if (meta.trackNumber.isNotBlank()) add("TRACKNUMBER=${meta.trackNumber.trim()}")
            if (meta.comment.isNotBlank()) add("COMMENT=${meta.comment.trim()}")
        }
        if (tags.isEmpty()) return null
        val vendor = "UAO-System FLAC 1.0".toByteArray(Charsets.UTF_8)
        val baos = ByteArrayOutputStream()
        fun writeLe32(v: Int) {
            baos.write(v and 0xFF)
            baos.write((v ushr 8) and 0xFF)
            baos.write((v ushr 16) and 0xFF)
            baos.write((v ushr 24) and 0xFF)
        }
        writeLe32(vendor.size)
        baos.write(vendor)
        writeLe32(tags.size)
        for (tag in tags) {
            val bytes = tag.toByteArray(Charsets.UTF_8)
            writeLe32(bytes.size)
            baos.write(bytes)
        }
        return baos.toByteArray()
    }

    private fun encodeFrame(
        samples: Array<IntArray>,
        blockSize: Int,
        channels: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        frameNumber: Long
    ): ByteArray {
        val bw = BitWriter(blockSize * channels * 3 + 64)
        // Frame sync (14 bits = 0x3FFE) + reserved (1 bit = 0) + blocking strategy (1 bit = 0 fixed)
        bw.writeBits(0xFFF8, 16)

        val blockCode = when (blockSize) {
            192 -> 1
            576 -> 2
            1152 -> 3
            2304 -> 4
            4608 -> 5
            256 -> 8
            512 -> 9
            1024 -> 10
            2048 -> 11
            4096 -> 12
            8192 -> 13
            16384 -> 14
            32768 -> 15
            else -> 7 // 16-bit (blockSize - 1) stored in frame header
        }
        val srCode = when (sampleRate) {
            88200 -> 1
            176400 -> 2
            192000 -> 3
            8000 -> 4
            16000 -> 5
            22050 -> 6
            24000 -> 7
            32000 -> 8
            44100 -> 9
            48000 -> 10
            96000 -> 11
            else -> 0 // Read from STREAMINFO
        }
        bw.writeBits(blockCode, 4)
        bw.writeBits(srCode, 4)

        val chAssign = if (channels == 1) 0 else 1 // 0 = mono, 1 = independent L/R
        val bpsCode = when (bitsPerSample) {
            8 -> 1
            12 -> 2
            16 -> 4
            20 -> 5
            24 -> 6
            else -> 0
        }
        bw.writeBits(chAssign, 4)
        bw.writeBits(bpsCode, 3)
        bw.writeBits(0, 1) // reserved

        writeUtf8Long(bw, frameNumber)
        if (blockCode == 7) {
            bw.writeBits(blockSize - 1, 16)
        }
        val headerBytes = bw.currentAlignedBytes()
        bw.writeBits(crc8(headerBytes), 8)

        // Subframes
        for (c in 0 until channels) {
            encodeSubframe(bw, samples[c], blockSize, bitsPerSample)
        }
        bw.alignToByte()
        val frameBody = bw.currentAlignedBytes()
        val c16 = crc16(frameBody)
        bw.writeBits(c16, 16)
        return bw.toByteArray()
    }

    private fun encodeSubframe(bw: BitWriter, data: IntArray, n: Int, bps: Int) {
        // Choose optimal FIXED predictor order 0..4 vs VERBATIM
        val residuals = LongArray(n)
        var bestOrder = -1
        var bestPartOrder = 0
        var bestCostBits = n.toLong() * bps.toLong() // VERBATIM bit budget

        for (order in 0..4) {
            if (n <= order) continue
            var overflow = false
            for (i in order until n) {
                val r: Long = when (order) {
                    0 -> data[i].toLong()
                    1 -> data[i].toLong() - data[i - 1].toLong()
                    2 -> data[i].toLong() - 2L * data[i - 1].toLong() + data[i - 2].toLong()
                    3 -> data[i].toLong() - 3L * data[i - 1].toLong() + 3L * data[i - 2].toLong() - data[i - 3].toLong()
                    else -> data[i].toLong() - 4L * data[i - 1].toLong() + 6L * data[i - 2].toLong() - 4L * data[i - 3].toLong() + data[i - 4].toLong()
                }
                if (abs(r) > 0x1FFFFFFFL) {
                    overflow = true
                    break
                }
                residuals[i] = r
            }
            if (overflow) continue

            // Evaluate valid partition orders (0..4)
            for (pOrder in 0..4) {
                val numParts = 1 shl pOrder
                if (n % numParts != 0) continue
                val partLen = n / numParts
                if (partLen <= order) continue
                var estBits = order.toLong() * bps.toLong() + 6L
                var partOk = true
                for (part in 0 until numParts) {
                    val startIdx = if (part == 0) order else part * partLen
                    val endIdx = (part + 1) * partLen
                    val cnt = endIdx - startIdx
                    var absSum = 0L
                    var maxU = 0L
                    for (i in startIdx until endIdx) {
                        val r = residuals[i]
                        val u = if (r >= 0L) (r shl 1) else ((-r shl 1) - 1L)
                        absSum += u
                        if (u > maxU) maxU = u
                    }
                    val avgU = if (cnt > 0) absSum.toDouble() / cnt.toDouble() else 0.0
                    var k = 0
                    while ((1L shl k) < avgU * 0.7 && k < 28) k++
                    // Ensure quotient (maxU ushr k) stays fast & compact
                    while ((maxU ushr k) > 256L && k < 28) k++
                    if (k > 30) {
                        partOk = false
                        break
                    }
                    estBits += 5L + cnt.toLong() * (k + 1).toLong() + (absSum ushr k)
                }
                if (partOk && estBits < bestCostBits) {
                    bestCostBits = estBits
                    bestOrder = order
                    bestPartOrder = pOrder
                }
            }
        }

        if (bestOrder < 0) {
            // SUBFRAME_VERBATIM (0b0_000001_0 = type 1)
            bw.writeBits(0b00000010, 8)
            for (i in 0 until n) {
                bw.writeSignedBits(data[i], bps)
            }
            return
        }

        // Recompute chosen FIXED residuals
        for (i in bestOrder until n) {
            residuals[i] = when (bestOrder) {
                0 -> data[i].toLong()
                1 -> data[i].toLong() - data[i - 1].toLong()
                2 -> data[i].toLong() - 2L * data[i - 1].toLong() + data[i - 2].toLong()
                3 -> data[i].toLong() - 3L * data[i - 1].toLong() + 3L * data[i - 2].toLong() - data[i - 3].toLong()
                else -> data[i].toLong() - 4L * data[i - 1].toLong() + 6L * data[i - 2].toLong() - 4L * data[i - 3].toLong() + data[i - 4].toLong()
            }
        }

        val numParts = 1 shl bestPartOrder
        val partLen = n / numParts
        var needRice2 = false
        val partK = IntArray(numParts)
        for (part in 0 until numParts) {
            val startIdx = if (part == 0) bestOrder else part * partLen
            val endIdx = (part + 1) * partLen
            val cnt = endIdx - startIdx
            var absSum = 0L
            var maxU = 0L
            for (i in startIdx until endIdx) {
                val r = residuals[i]
                val u = if (r >= 0L) (r shl 1) else ((-r shl 1) - 1L)
                absSum += u
                if (u > maxU) maxU = u
            }
            val avgU = if (cnt > 0) absSum.toDouble() / cnt.toDouble() else 0.0
            var k = 0
            while ((1L shl k) < avgU * 0.7 && k < 28) k++
            while ((maxU ushr k) > 256L && k < 28) k++
            partK[part] = k
            if (k >= 15) needRice2 = true
        }

        // Subframe header: 1-bit pad(0) + 6-bit type(001000 + bestOrder = 8 + bestOrder) + 1-bit wastedBits(0)
        bw.writeBits(0, 1)
        bw.writeBits(8 + bestOrder, 6)
        bw.writeBits(0, 1)

        // Warm-up unencoded samples
        for (i in 0 until bestOrder) {
            bw.writeSignedBits(data[i], bps)
        }

        // Residual coding method: 0 = 4-bit Rice param (<15), 1 = 5-bit Rice2 param (<31)
        val codingMethod = if (needRice2) 1 else 0
        val paramBits = if (needRice2) 5 else 4
        bw.writeBits(codingMethod, 2)
        bw.writeBits(bestPartOrder, 4)

        for (part in 0 until numParts) {
            val k = partK[part]
            bw.writeBits(k, paramBits)
            val startIdx = if (part == 0) bestOrder else part * partLen
            val endIdx = (part + 1) * partLen
            val mask = (1L shl k) - 1L
            for (i in startIdx until endIdx) {
                val r = residuals[i]
                val u = if (r >= 0L) (r shl 1) else ((-r shl 1) - 1L)
                val q = (u ushr k).toInt()
                bw.writeUnary(q)
                if (k > 0) {
                    bw.writeBitsLong(u and mask, k)
                }
            }
        }
    }

    private fun writeUtf8Long(bw: BitWriter, v: Long) {
        if (v < 0x80L) {
            bw.writeBits(v.toInt(), 8)
            return
        }
        val bytesNeeded = when {
            v < 0x800L -> 2
            v < 0x10000L -> 3
            v < 0x200000L -> 4
            v < 0x4000000L -> 5
            v < 0x80000000L -> 6
            else -> 7
        }
        val topMask = ((0xFF shl (8 - bytesNeeded)) and 0xFF)
        val topShift = 6 * (bytesNeeded - 1)
        bw.writeBits(topMask or ((v ushr topShift).toInt() and 0xFF), 8)
        for (i in bytesNeeded - 2 downTo 0) {
            bw.writeBits(0x80 or (((v ushr (6 * i)) and 0x3FL).toInt()), 8)
        }
    }

    private val CRC8_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var crc = i
            for (b in 0 until 8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) else (crc shl 1)
            }
            table[i] = crc and 0xFF
        }
    }

    private val CRC16_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var crc = i shl 8
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) else (crc shl 1)
            }
            table[i] = crc and 0xFFFF
        }
    }

    private fun crc8(bytes: ByteArray): Int {
        var crc = 0
        for (b in bytes) {
            crc = CRC8_TABLE[(crc xor (b.toInt() and 0xFF)) and 0xFF]
        }
        return crc
    }

    private fun crc16(bytes: ByteArray): Int {
        var crc = 0
        for (b in bytes) {
            crc = ((crc shl 8) xor CRC16_TABLE[((crc ushr 8) xor (b.toInt() and 0xFF)) and 0xFF]) and 0xFFFF
        }
        return crc
    }

    private class BitWriter(initialBytes: Int) {
        private var buf = ByteArray(initialBytes.coerceAtLeast(64))
        private var bytePos = 0
        private var bitAcc = 0L
        private var bitCount = 0

        private fun ensure(extraBytes: Int) {
            if (bytePos + extraBytes >= buf.size) {
                buf = buf.copyOf(max(buf.size * 2, bytePos + extraBytes + 256))
            }
        }

        fun writeBits(value: Int, count: Int) {
            writeBitsLong(value.toLong() and ((1L shl count) - 1L), count)
        }

        fun writeSignedBits(value: Int, count: Int) {
            val mask = if (count >= 32) 0xFFFFFFFFL else (1L shl count) - 1L
            writeBitsLong(value.toLong() and mask, count)
        }

        fun writeBitsLong(value: Long, count: Int) {
            if (count <= 0) return
            var rem = count
            val mask = if (count >= 64) -1L else (1L shl count) - 1L
            val v = value and mask
            // Fast path when adding <= 32 bits into 64-bit accumulator
            if (bitCount + rem <= 64) {
                bitAcc = (bitAcc shl rem) or v
                bitCount += rem
                flushFullBytes()
            } else {
                val first = 64 - bitCount
                val shift = rem - first
                bitAcc = (bitAcc shl first) or (v ushr shift)
                bitCount = 64
                flushFullBytes()
                rem = shift
                bitAcc = (bitAcc shl rem) or (v and ((1L shl rem) - 1L))
                bitCount += rem
                flushFullBytes()
            }
        }

        fun writeUnary(zeros: Int) {
            var z = zeros
            while (z >= 16) {
                writeBits(0, 16)
                z -= 16
            }
            writeBits(1, z + 1)
        }

        private fun flushFullBytes() {
            ensure((bitCount / 8) + 2)
            while (bitCount >= 8) {
                bitCount -= 8
                buf[bytePos++] = ((bitAcc ushr bitCount) and 0xFFL).toByte()
            }
            bitAcc = if (bitCount > 0) bitAcc and ((1L shl bitCount) - 1L) else 0L
        }

        fun alignToByte() {
            if (bitCount > 0) {
                writeBits(0, 8 - bitCount)
            }
        }

        fun currentAlignedBytes(): ByteArray {
            alignToByte()
            return buf.copyOf(bytePos)
        }

        fun toByteArray(): ByteArray {
            alignToByte()
            return buf.copyOf(bytePos)
        }
    }
}
