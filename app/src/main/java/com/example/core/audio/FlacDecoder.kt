package com.example.core.audio

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

/**
 * Pure-Kotlin RFC 9639 lossless FLAC decoder (8/16/24-bit PCM, mono/stereo)
 * with strict CRC-8 header and CRC-16 frame verification.
 */
object FlacDecoder {

    /**
     * Strict 1 MiB per-frame buffer cap: comfortably exceeds valid 24-bit/192kHz stereo
     * 65,535-sample frames (~400 KiB) while preventing OOM on corrupt or adversarial streams.
     */
    const val MAX_FRAME_BUFFER_BYTES = 1024 * 1024
    const val MAX_SUPPORTED_BLOCK_SIZE = 65536
    const val MAX_METADATA_SKIP_BYTES = 64L * 1024L * 1024L

    private val CRC8_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var crc = i
            for (b in 0 until 8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
            table[i] = crc
        }
    }

    private val CRC16_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var crc = i shl 8
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
            table[i] = crc
        }
    }

    fun decodeFlacToWav(
        flacFile: File,
        targetWav: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): WavCodec.WavHeader {
        BufferedInputStream(FileInputStream(flacFile), 64 * 1024).use { bis ->
            val magic = ByteArray(4)
            if (bis.readNBytesCompat(magic, 4) < 4 || String(magic, Charsets.US_ASCII) != "fLaC") {
                throw IOException("Not a valid FLAC file: ${flacFile.name}")
            }

            var streamSr = 0
            var streamCh = 0
            var streamBps = 0
            var streamTotalSamples = 0L
            var hasStreamInfo = false
            var blockIndex = 0

            var isLastMeta = false
            while (!isLastMeta) {
                val hdr = ByteArray(4)
                if (bis.readNBytesCompat(hdr, 4) < 4) throw EOFException("Truncated FLAC metadata header")
                val b0 = hdr[0].toInt() and 0xFF
                isLastMeta = (b0 and 0x80) != 0
                val blockType = b0 and 0x7F
                val length = ((hdr[1].toInt() and 0xFF) shl 16) or
                    ((hdr[2].toInt() and 0xFF) shl 8) or
                    (hdr[3].toInt() and 0xFF)

                if (blockType == 127) {
                    throw IOException("Forbidden FLAC metadata block type 127")
                }

                if (blockType == 0) {
                    if (hasStreamInfo || blockIndex != 0) {
                        throw IOException("Unexpected duplicate or misplaced FLAC STREAMINFO block")
                    }
                    if (length != 34) {
                        throw IOException("Invalid FLAC STREAMINFO length: $length (expected 34)")
                    }
                    val info = ByteArray(34)
                    if (bis.readNBytesCompat(info, 34) < 34) throw EOFException("Truncated STREAMINFO")
                    val packed0 = ((info[10].toInt() and 0xFF) shl 24) or
                        ((info[11].toInt() and 0xFF) shl 16) or
                        ((info[12].toInt() and 0xFF) shl 8) or
                        (info[13].toInt() and 0xFF)
                    val rawSr = (packed0 ushr 12) and 0xFFFFF
                    val rawCh = ((packed0 ushr 9) and 0x7) + 1
                    val rawBps = ((packed0 ushr 4) and 0x1F) + 1
                    if (rawSr !in 8000..655350) {
                        throw IOException("Invalid FLAC STREAMINFO sample rate: $rawSr Hz")
                    }
                    if (rawCh !in 1..2) {
                        throw IOException("Unsupported FLAC STREAMINFO channel count: $rawCh")
                    }
                    if (rawBps !in 4..32) {
                        throw IOException("Unsupported FLAC STREAMINFO bit depth: $rawBps")
                    }
                    streamSr = rawSr
                    streamCh = rawCh
                    streamBps = rawBps
                    val totalHigh = (packed0 and 0xF).toLong() shl 32
                    val totalLow = ((info[14].toLong() and 0xFFL) shl 24) or
                        ((info[15].toLong() and 0xFFL) shl 16) or
                        ((info[16].toLong() and 0xFFL) shl 8) or
                        (info[17].toLong() and 0xFFL)
                    streamTotalSamples = totalHigh or totalLow
                    hasStreamInfo = true
                } else {
                    if (!hasStreamInfo) {
                        throw IOException("FLAC metadata block type $blockType preceded STREAMINFO")
                    }
                    var rem = length.toLong()
                    if (rem > MAX_METADATA_SKIP_BYTES) {
                        throw IOException("FLAC metadata block exceeds safe skip limit ($rem bytes)")
                    }
                    while (rem > 0L) {
                        val skipped = bis.skip(rem)
                        if (skipped > 0L) {
                            rem -= skipped
                        } else {
                            if (bis.read() < 0) throw EOFException("Truncated FLAC metadata block")
                            rem--
                        }
                    }
                }
                blockIndex++
            }

            if (!hasStreamInfo) {
                throw IOException("Missing FLAC STREAMINFO block in ${flacFile.name}")
            }

            val outWavBits = if (streamBps > 16) 24 else 16
            val br = BitReader(bis)
            var decodedFrames = 0L

            WavCodec.StreamingWavWriter(
                targetFile = targetWav,
                sampleRate = streamSr,
                channels = streamCh,
                bitsPerSample = outWavBits,
                dither = false
            ).use { writer ->
                var pcmOut = DoubleArray(4096 * streamCh)
                val subSamples = Array(2) { IntArray(4096) }

                while (true) {
                    if (isCancelled()) throw InterruptedException("FLAC decode canceled")
                    br.startNewFrame()
                    val peek = br.peekByteOrEof()
                    if (peek < 0) {
                        if (streamTotalSamples > 0L && decodedFrames < streamTotalSamples) {
                            throw EOFException("Truncated FLAC stream: decoded $decodedFrames of $streamTotalSamples samples")
                        }
                        break
                    }

                    val sync = br.readBits(14)
                    if (sync != 0x3FFE) {
                        if (decodedFrames > 0L && streamTotalSamples > 0L && decodedFrames >= streamTotalSamples) break
                        throw IOException("Invalid FLAC frame sync 0x${sync.toString(16)} at frame=$decodedFrames")
                    }
                    val reservedHeaderBit = br.readBits(1)
                    if (reservedHeaderBit != 0) {
                        throw IOException("Invalid FLAC frame header reserved bit = 1")
                    }
                    br.readBits(1) // blocking strategy

                    val blockCode = br.readBits(4)
                    val srCode = br.readBits(4)
                    val chAssign = br.readBits(4)
                    val bpsCode = br.readBits(3)
                    val reservedFooterBit = br.readBits(1)
                    if (reservedFooterBit != 0) {
                        throw IOException("Invalid FLAC frame header trailing reserved bit = 1")
                    }
                    if (srCode == 15) {
                        throw IOException("Forbidden FLAC sample rate code 15")
                    }

                    val frameCh = when (chAssign) {
                        in 0..7 -> chAssign + 1
                        8, 9, 10 -> 2
                        else -> throw IOException("Unsupported FLAC channel assignment: $chAssign")
                    }
                    if (frameCh > 2) throw IOException("Multi-channel FLAC ($frameCh ch) unsupported")

                    readUtf8Number(br)

                    val blockSize = when (blockCode) {
                        1 -> 192
                        in 2..5 -> 576 shl (blockCode - 2)
                        6 -> br.readBits(8) + 1
                        7 -> br.readBits(16) + 1
                        in 8..15 -> 256 shl (blockCode - 8)
                        else -> throw IOException("Reserved FLAC blockSize code $blockCode")
                    }
                    if (blockSize !in 1..MAX_SUPPORTED_BLOCK_SIZE) {
                        throw IOException("Unsupported FLAC block size: $blockSize")
                    }

                    when (srCode) {
                        12 -> br.readBits(8)
                        13 -> br.readBits(16)
                        14 -> br.readBits(16)
                        else -> Unit
                    }

                    val expectedCrc8 = br.readBits(8)
                    val computedCrc8 = br.computeHeaderCrc8()
                    if (computedCrc8 != expectedCrc8) {
                        throw IOException("FLAC frame header CRC-8 mismatch: expected 0x${expectedCrc8.toString(16)}, got 0x${computedCrc8.toString(16)}")
                    }

                    val frameBps = when (bpsCode) {
                        0 -> streamBps
                        1 -> 8
                        2 -> 12
                        4 -> 16
                        5 -> 20
                        6 -> 24
                        else -> throw IOException("Reserved FLAC bit depth code $bpsCode")
                    }
                    if (frameBps !in 4..32) {
                        throw IOException("Unsupported FLAC frame bit depth: $frameBps")
                    }

                    if (subSamples[0].size < blockSize) {
                        subSamples[0] = IntArray(blockSize)
                        subSamples[1] = IntArray(blockSize)
                    }
                    if (pcmOut.size < blockSize * streamCh) {
                        pcmOut = DoubleArray(blockSize * streamCh)
                    }

                    for (c in 0 until frameCh) {
                        val extraBit = when {
                            chAssign == 8 && c == 1 -> 1
                            chAssign == 9 && c == 0 -> 1
                            chAssign == 10 && c == 1 -> 1
                            else -> 0
                        }
                        decodeSubframe(br, subSamples[c], blockSize, frameBps + extraBit)
                    }

                    br.alignToByte()
                    val expectedCrc16 = br.readBits(16)
                    val computedCrc16 = br.computeFrameCrc16()
                    if (computedCrc16 != expectedCrc16) {
                        throw IOException("FLAC frame CRC-16 mismatch: expected 0x${expectedCrc16.toString(16)}, got 0x${computedCrc16.toString(16)}")
                    }

                    val scaleInv = 1.0 / (1L shl (frameBps - 1)).toDouble()
                    val leftArr = subSamples[0]
                    val rightArr = subSamples[1]
                    for (i in 0 until blockSize) {
                        if (frameCh == 1) {
                            val v = (leftArr[i].toDouble() * scaleInv).coerceIn(-1.0, 1.0)
                            if (streamCh == 1) {
                                pcmOut[i] = v
                            } else {
                                pcmOut[i * 2] = v
                                pcmOut[i * 2 + 1] = v
                            }
                        } else {
                            var l = leftArr[i]
                            var r = rightArr[i]
                            when (chAssign) {
                                8 -> r = l - r
                                9 -> l = r + l
                                10 -> {
                                    val mid = (l shl 1) + (r and 1)
                                    val side = r
                                    l = (mid + side) shr 1
                                    r = (mid - side) shr 1
                                }
                            }
                            if (streamCh == 1) {
                                pcmOut[i] = (((l + r) * 0.5) * scaleInv).coerceIn(-1.0, 1.0)
                            } else {
                                pcmOut[i * 2] = (l.toDouble() * scaleInv).coerceIn(-1.0, 1.0)
                                pcmOut[i * 2 + 1] = (r.toDouble() * scaleInv).coerceIn(-1.0, 1.0)
                            }
                        }
                    }

                    val toWrite = if (streamTotalSamples > 0L) {
                        min(blockSize.toLong(), (streamTotalSamples - decodedFrames).coerceAtLeast(0L)).toInt()
                    } else {
                        blockSize
                    }
                    if (toWrite > 0) {
                        writer.writeInterleaved(pcmOut, toWrite)
                        decodedFrames += toWrite.toLong()
                    }
                    if (streamTotalSamples > 0L) {
                        onProgress((decodedFrames.toFloat() / streamTotalSamples.toFloat()).coerceIn(0f, 1f))
                        if (decodedFrames >= streamTotalSamples) break
                    }
                }
            }
        }
        onProgress(1f)
        return WavCodec.readHeader(targetWav)
    }

    private fun decodeSubframe(br: BitReader, dst: IntArray, n: Int, subBps: Int) {
        if (br.readBits(1) != 0) {
            throw IOException("Invalid FLAC subframe zero padding bit")
        }
        val type = br.readBits(6)
        val hasWasted = br.readBits(1) == 1
        val wasted = if (hasWasted) br.readUnary() + 1 else 0
        val effBps = subBps - wasted
        if (effBps !in 1..32) {
            throw IOException("Invalid FLAC effective subframe bit depth $effBps (subBps=$subBps, wasted=$wasted)")
        }

        when {
            type == 0 -> {
                val cVal = br.readSignedBits(effBps)
                for (i in 0 until n) dst[i] = cVal
            }
            type == 1 -> {
                for (i in 0 until n) dst[i] = br.readSignedBits(effBps)
            }
            type in 8..12 -> {
                val order = type - 8
                if (order > n) {
                    throw IOException("FLAC FIXED predictor order $order exceeds blockSize $n")
                }
                for (i in 0 until order) dst[i] = br.readSignedBits(effBps)
                decodeResiduals(br, dst, n, order)
                when (order) {
                    0 -> Unit
                    1 -> for (i in 1 until n) dst[i] = dst[i] + dst[i - 1]
                    2 -> for (i in 2 until n) dst[i] = dst[i] + 2 * dst[i - 1] - dst[i - 2]
                    3 -> for (i in 3 until n) dst[i] = dst[i] + 3 * dst[i - 1] - 3 * dst[i - 2] + dst[i - 3]
                    4 -> for (i in 4 until n) dst[i] = dst[i] + 4 * dst[i - 1] - 6 * dst[i - 2] + 4 * dst[i - 3] - dst[i - 4]
                }
            }
            type in 32..63 -> {
                val order = type - 31
                if (order > n) {
                    throw IOException("FLAC LPC predictor order $order exceeds blockSize $n")
                }
                for (i in 0 until order) dst[i] = br.readSignedBits(effBps)
                val coeffPrec = br.readBits(4) + 1
                if (coeffPrec >= 16) {
                    throw IOException("Reserved FLAC LPC coefficient precision $coeffPrec")
                }
                val shift = br.readSignedBits(5)
                val coeffs = IntArray(order) { br.readSignedBits(coeffPrec) }
                decodeResiduals(br, dst, n, order)
                for (i in order until n) {
                    var sum = 0L
                    for (j in 0 until order) {
                        sum += coeffs[j].toLong() * dst[i - 1 - j].toLong()
                    }
                    val pred = if (shift >= 0) (sum shr shift) else (sum shl (-shift))
                    dst[i] = (dst[i].toLong() + pred).toInt()
                }
            }
            else -> throw IOException("Reserved/unsupported FLAC subframe type: $type")
        }

        if (wasted > 0) {
            for (i in 0 until n) dst[i] = dst[i] shl wasted
        }
    }

    private fun decodeResiduals(br: BitReader, dst: IntArray, n: Int, order: Int) {
        val codingMethod = br.readBits(2)
        if (codingMethod > 1) throw IOException("Reserved FLAC residual coding method $codingMethod")
        val paramBits = if (codingMethod == 0) 4 else 5
        val escapeCode = if (codingMethod == 0) 15 else 31

        val partOrder = br.readBits(4)
        val numParts = 1 shl partOrder
        if (numParts > n || n % numParts != 0) {
            throw IOException("Invalid FLAC residual partition count $numParts for blockSize $n")
        }
        val partLen = n / numParts
        if (partLen < order) {
            throw IOException("Invalid FLAC residual partition length $partLen < predictor order $order")
        }

        for (part in 0 until numParts) {
            val k = br.readBits(paramBits)
            val startIdx = if (part == 0) order else part * partLen
            val endIdx = (part + 1) * partLen
            if (k == escapeCode) {
                val rawBits = br.readBits(5)
                for (i in startIdx until endIdx) {
                    dst[i] = if (rawBits == 0) 0 else br.readSignedBits(rawBits)
                }
            } else {
                for (i in startIdx until endIdx) {
                    val q = br.readUnary().toLong()
                    val r = if (k > 0) br.readBitsLong(k) else 0L
                    val u = (q shl k) or r
                    dst[i] = if ((u and 1L) == 0L) (u ushr 1).toInt() else (-((u ushr 1) + 1L)).toInt()
                }
            }
        }
    }

    private fun readUtf8Number(br: BitReader): Long {
        val b0 = br.readBits(8)
        if ((b0 and 0x80) == 0) return b0.toLong()
        var ones = 0
        var mask = 0x80
        while ((b0 and mask) != 0) {
            ones++
            mask = mask ushr 1
        }
        if (ones !in 2..6) {
            throw IOException("Invalid UTF-8 coded frame/sample index prefix (ones=$ones)")
        }
        var value = (b0 and ((1 shl (7 - ones)) - 1)).toLong()
        for (i in 1 until ones) {
            val bx = br.readBits(8)
            if ((bx and 0xC0) != 0x80) {
                throw IOException("Invalid UTF-8 continuation byte 0x${bx.toString(16)}")
            }
            value = (value shl 6) or (bx and 0x3F).toLong()
        }
        return value
    }

    private fun InputStream.readNBytesCompat(buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val r = read(buf, total, len - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private class BitReader(private val input: InputStream) {
        private var bitAcc = 0L
        private var bitCount = 0
        private var frameBuf = ByteArray(65536)
        var frameLen = 0
            private set

        fun startNewFrame() {
            frameLen = 0
        }

        private fun appendFrameByte(b: Int) {
            if (frameLen >= MAX_FRAME_BUFFER_BYTES) {
                throw IOException("FLAC frame exceeds bounded buffer limit ($MAX_FRAME_BUFFER_BYTES bytes)")
            }
            if (frameLen >= frameBuf.size) {
                val nextSize = (frameBuf.size * 2).coerceAtMost(MAX_FRAME_BUFFER_BYTES)
                frameBuf = frameBuf.copyOf(nextSize)
            }
            frameBuf[frameLen++] = b.toByte()
        }

        fun peekByteOrEof(): Int {
            if (bitCount >= 8) {
                return ((bitAcc ushr (bitCount - 8)) and 0xFFL).toInt()
            }
            val next = input.read()
            if (next < 0) return -1
            bitAcc = (bitAcc shl 8) or (next and 0xFF).toLong()
            bitCount += 8
            appendFrameByte(next)
            return next
        }

        private fun ensure(needed: Int) {
            while (bitCount < needed) {
                val b = input.read()
                if (b < 0) throw EOFException("Unexpected EOF in FLAC stream")
                bitAcc = (bitAcc shl 8) or (b and 0xFF).toLong()
                bitCount += 8
                appendFrameByte(b)
            }
        }

        fun readBits(count: Int): Int = readBitsLong(count).toInt()

        fun readBitsLong(count: Int): Long {
            if (count <= 0) return 0L
            if (count <= 32) {
                ensure(count)
                bitCount -= count
                val mask = if (count == 32) 0xFFFFFFFFL else (1L shl count) - 1L
                val v = (bitAcc ushr bitCount) and mask
                bitAcc = if (bitCount > 0) bitAcc and ((1L shl bitCount) - 1L) else 0L
                return v
            }
            val hi = readBitsLong(count - 16)
            val lo = readBitsLong(16)
            return (hi shl 16) or lo
        }

        fun readSignedBits(count: Int): Int {
            if (count !in 1..32) {
                throw IOException("Invalid signed bit width: $count")
            }
            val raw = readBits(count)
            val shift = 32 - count
            return (raw shl shift) shr shift
        }

        fun readUnary(): Int {
            var zeros = 0
            while (true) {
                if (bitCount == 0) ensure(8)
                val topBit = ((bitAcc ushr (bitCount - 1)) and 1L)
                bitCount--
                bitAcc = if (bitCount > 0) bitAcc and ((1L shl bitCount) - 1L) else 0L
                if (topBit == 1L) return zeros
                zeros++
                if (zeros > MAX_FRAME_BUFFER_BYTES * 8) {
                    throw IOException("FLAC Rice unary quotient exceeds frame limit")
                }
            }
        }

        fun alignToByte() {
            val drop = bitCount and 7
            if (drop > 0) {
                bitCount -= drop
                bitAcc = if (bitCount > 0) bitAcc and ((1L shl bitCount) - 1L) else 0L
            }
        }

        fun computeHeaderCrc8(): Int {
            var crc = 0
            val end = (frameLen - 1).coerceAtLeast(0)
            for (i in 0 until end) {
                crc = CRC8_TABLE[(crc xor (frameBuf[i].toInt() and 0xFF)) and 0xFF]
            }
            return crc
        }

        fun computeFrameCrc16(): Int {
            var crc = 0
            val end = (frameLen - 2).coerceAtLeast(0)
            for (i in 0 until end) {
                val byteVal = frameBuf[i].toInt() and 0xFF
                crc = ((crc shl 8) xor CRC16_TABLE[((crc ushr 8) xor byteVal) and 0xFF]) and 0xFFFF
            }
            return crc
        }
    }
}
