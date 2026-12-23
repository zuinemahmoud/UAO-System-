package com.example.core.audio

import com.example.core.dsp.AudioEditorEngine
import com.example.core.models.MetadataDraft
import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusBandwidth
import io.github.jaredmdobson.concentus.OpusEncoder
import io.github.jaredmdobson.concentus.OpusSignal
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Java RFC 7845 OggOpus (.opus) encoder powered by `io.github.jaredmdobson:concentus:1.0.2`.
 * - Encodes at canonical 48 kHz Opus rate (Hann-sinc resamples non-48k sources cleanly on the fly).
 * - Writes compliant Ogg pages (`OggS` + unreflected CRC-32 `0x04C11DB7`), `OpusHead`, `OpusTags`,
 *   20 ms Opus packets (960 samples/ch), lookahead tail flush, and accurate EOS granule position.
 */
object OggOpusEncoder {

    private const val OPUS_RATE = 48000
    private const val FRAME_SAMPLES = 960 // 20 ms at 48 kHz
    private const val MAX_PACKET_BYTES = 1275

    fun encodeWavToOggOpus(
        wavFile: File,
        targetOpus: File,
        bitrateKbps: Int = 160,
        metadata: MetadataDraft = MetadataDraft(),
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ) {
        val header = WavCodec.readHeader(wavFile)
        val inSr = header.sampleRate.coerceAtLeast(8000)
        val ch = header.channels.coerceIn(1, 2)
        val bps = (bitrateKbps.coerceIn(32, 320) * 1000)

        val encoder = OpusEncoder(OPUS_RATE, ch, OpusApplication.OPUS_APPLICATION_AUDIO).apply {
            bitrate = bps
            complexity = 8
            useVBR = true
            useConstrainedVBR = true
            signalType = OpusSignal.OPUS_SIGNAL_MUSIC
            maxBandwidth = OpusBandwidth.OPUS_BANDWIDTH_FULLBAND
        }
        val preSkip = encoder.lookahead.coerceAtLeast(0)
        val serialNo = ((System.nanoTime() xor wavFile.name.hashCode().toLong()) and 0x7FFFFFFFL).toInt().coerceAtLeast(1)

        val mergedMeta = MetadataDraft(
            title = metadata.title.ifBlank { header.metadata["title"].orEmpty() },
            artist = metadata.artist.ifBlank { header.metadata["artist"].orEmpty() },
            album = metadata.album.ifBlank { header.metadata["album"].orEmpty() },
            genre = metadata.genre.ifBlank { header.metadata["genre"].orEmpty() },
            year = metadata.year.ifBlank { header.metadata["year"].orEmpty() },
            trackNumber = metadata.trackNumber.ifBlank { header.metadata["trackNumber"].orEmpty() },
            comment = metadata.comment.ifBlank { header.metadata["comment"].orEmpty() }
        )

        BufferedOutputStream(FileOutputStream(targetOpus), 64 * 1024).use { out ->
            var pageSeq = 0
            // 1. Page 0: OpusHead (BOS)
            val headPacket = buildOpusHead(channels = ch, preSkip = preSkip, inputSampleRate = inSr)
            out.write(buildOggPage(listOf(headPacket), headerType = 0x02, granulePos = 0L, serial = serialNo, seq = pageSeq++))

            // 2. Page 1: OpusTags
            val tagsPacket = buildOpusTags(mergedMeta)
            out.write(buildOggPage(listOf(tagsPacket), headerType = 0x00, granulePos = 0L, serial = serialNo, seq = pageSeq++))

            // 3. Stream & encode 20 ms 48 kHz frames
            val pcmShort = ShortArray(FRAME_SAMPLES * ch)
            val packetScratch = ByteArray(MAX_PACKET_BYTES * 2)
            val pendingPackets = ArrayList<ByteArray>(25)
            var fillSamples = 0
            var total48kSamples = 0L
            var pendingEndGranule = 0L

            fun flushPackets(isEos: Boolean) {
                if (pendingPackets.isEmpty()) return
                val hType = if (isEos) 0x04 else 0x00
                out.write(
                    buildOggPage(
                        packets = pendingPackets,
                        headerType = hType,
                        granulePos = pendingEndGranule,
                        serial = serialNo,
                        seq = pageSeq++
                    )
                )
                pendingPackets.clear()
            }

            fun pushSample48k(l: Double, r: Double) {
                val sl = (l.coerceIn(-1.0, 1.0) * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
                if (ch == 1) {
                    pcmShort[fillSamples] = sl
                } else {
                    val sr = (r.coerceIn(-1.0, 1.0) * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
                    pcmShort[fillSamples * 2] = sl
                    pcmShort[fillSamples * 2 + 1] = sr
                }
                fillSamples++
                total48kSamples++
                if (fillSamples == FRAME_SAMPLES) {
                    val encodedLen = encoder.encode(pcmShort, 0, FRAME_SAMPLES, packetScratch, 0, packetScratch.size)
                    pendingPackets.add(packetScratch.copyOf(encodedLen))
                    pendingEndGranule += FRAME_SAMPLES.toLong()
                    fillSamples = 0
                    if (pendingPackets.size >= 25) {
                        flushPackets(isEos = false)
                    }
                }
            }

            if (inSr == OPUS_RATE) {
                val totalFrames = header.totalFrames.coerceAtLeast(1L)
                WavCodec.streamFrames(wavFile, chunkFrames = 1920) { h, interleaved, framesRead, framesOffset ->
                    if (isCancelled()) throw InterruptedException("Opus encoding canceled")
                    val inCh = h.channels
                    for (f in 0 until framesRead) {
                        val base = f * inCh
                        val l = interleaved[base]
                        val r = if (inCh >= 2) interleaved[base + 1] else l
                        if (ch == 1) {
                            pushSample48k((l + r) * 0.5, 0.0)
                        } else {
                            pushSample48k(l, r)
                        }
                    }
                    onProgress(((framesOffset + framesRead).toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.94f))
                    true
                }
            } else {
                // Constant-RAM Hann-sinc resampler directly into 48 kHz Opus stream
                val inCh = header.channels
                val stepRatio = inSr.toDouble() / OPUS_RATE.toDouble()
                val outFrames = ceil(header.totalFrames.toDouble() / stepRatio).toLong().coerceAtLeast(1L)
                val lastFrame = (header.totalFrames - 1L).coerceAtLeast(0L)
                val halfTaps = if (stepRatio > 1.02) min(20, max(10, ceil(5.0 * stepRatio).toInt())) else 8
                val cutoff = if (stepRatio > 1.02) (0.90 / stepRatio) else 1.0
                val span = halfTaps.toDouble()
                val winFrames = 4096
                val rawBuf = ByteArray(winFrames * header.blockAlign)
                val sampleBuf = DoubleArray(winFrames * inCh)
                var winStart = -1L
                var winValid = 0

                RandomAccessFile(wavFile, "r").use { raf ->
                    fun ensureWindow(lo: Long, hi: Long): Boolean {
                        if (winStart >= 0L && lo >= winStart && hi < winStart + winValid) return true
                        val newStart = lo.coerceIn(0L, lastFrame)
                        val toRead = min(winFrames.toLong(), header.totalFrames - newStart).toInt().coerceAtLeast(0)
                        if (toRead <= 0) return false
                        val got = AudioEditorEngine.decodeFrameChunk(raf, header, newStart, toRead, rawBuf, sampleBuf)
                        winStart = newStart
                        winValid = got
                        return got > 0
                    }

                    for (outIdx in 0L until outFrames) {
                        if ((outIdx and 1023L) == 0L) {
                            if (isCancelled()) throw InterruptedException("Opus encoding canceled")
                            onProgress((outIdx.toFloat() / outFrames.toFloat()).coerceIn(0f, 0.94f))
                        }
                        val srcPos = outIdx.toDouble() * stepRatio
                        val center = floor(srcPos).toLong()
                        val lo = (center - halfTaps + 1L).coerceAtLeast(0L)
                        val hi = (center + halfTaps).coerceAtMost(lastFrame)
                        if (!ensureWindow(lo, hi)) break

                        var sumL = 0.0
                        var sumR = 0.0
                        var wSum = 0.0
                        for (k in lo..hi) {
                            val dx = srcPos - k.toDouble()
                            val sincArg = dx * cutoff
                            val sinc = if (kotlin.math.abs(sincArg) < 1e-7) 1.0 else sin(PI * sincArg) / (PI * sincArg)
                            val normWin = (dx / span).coerceIn(-1.0, 1.0)
                            val hann = 0.5 * (1.0 + cos(PI * normWin))
                            val w = sinc * hann
                            val rIdx = (k - winStart).toInt().coerceIn(0, (winValid - 1).coerceAtLeast(0))
                            val sL = sampleBuf[rIdx * inCh]
                            val sR = if (inCh >= 2) sampleBuf[rIdx * inCh + 1] else sL
                            sumL += sL * w
                            sumR += sR * w
                            wSum += w
                        }
                        val inv = if (kotlin.math.abs(wSum) > 1e-9) 1.0 / wSum else 0.0
                        val l = (sumL * inv).coerceIn(-1.0, 1.0)
                        val r = (sumR * inv).coerceIn(-1.0, 1.0)
                        if (ch == 1) pushSample48k((l + r) * 0.5, 0.0) else pushSample48k(l, r)
                    }
                }
            }

            // Pad lookahead + partial final frame to flush MDCT/SILK cleanly
            val realSampleTotal = total48kSamples
            val padSamples = preSkip + if (fillSamples > 0) (FRAME_SAMPLES - fillSamples) else 0
            val remainder = (fillSamples + padSamples) % FRAME_SAMPLES
            val extraPad = padSamples + if (remainder > 0) (FRAME_SAMPLES - remainder) else 0
            for (i in 0 until extraPad) {
                pushSample48k(0.0, 0.0)
            }
            if (fillSamples > 0) {
                while (fillSamples > 0) pushSample48k(0.0, 0.0)
            }
            // RFC 7845: EOS page granule position equals preSkip + original 48k sample count
            pendingEndGranule = preSkip.toLong() + realSampleTotal
            flushPackets(isEos = true)
            out.flush()
        }
        onProgress(1f)
    }

    private fun buildOpusHead(channels: Int, preSkip: Int, inputSampleRate: Int): ByteArray {
        val out = ByteArray(19)
        "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(out, 0)
        out[8] = 1 // version
        out[9] = channels.toByte()
        writeLe16(out, 10, preSkip)
        writeLe32(out, 12, inputSampleRate)
        writeLe16(out, 16, 0) // output gain
        out[18] = 0 // mapping family 0
        return out
    }

    private fun buildOpusTags(meta: MetadataDraft): ByteArray {
        val baos = ByteArrayOutputStream()
        baos.write("OpusTags".toByteArray(Charsets.US_ASCII))
        val vendor = "UAO-System Concentus 1.0.2".toByteArray(Charsets.UTF_8)
        fun writeLe32Stream(v: Int) {
            baos.write(v and 0xFF)
            baos.write((v ushr 8) and 0xFF)
            baos.write((v ushr 16) and 0xFF)
            baos.write((v ushr 24) and 0xFF)
        }
        writeLe32Stream(vendor.size)
        baos.write(vendor)

        val tags = buildList {
            if (meta.title.isNotBlank()) add("TITLE=${meta.title.trim()}")
            if (meta.artist.isNotBlank()) add("ARTIST=${meta.artist.trim()}")
            if (meta.album.isNotBlank()) add("ALBUM=${meta.album.trim()}")
            if (meta.genre.isNotBlank()) add("GENRE=${meta.genre.trim()}")
            if (meta.year.isNotBlank()) add("DATE=${meta.year.trim()}")
            if (meta.trackNumber.isNotBlank()) add("TRACKNUMBER=${meta.trackNumber.trim()}")
            if (meta.comment.isNotBlank()) add("COMMENT=${meta.comment.trim()}")
        }
        writeLe32Stream(tags.size)
        for (tag in tags) {
            val bytes = tag.toByteArray(Charsets.UTF_8)
            writeLe32Stream(bytes.size)
            baos.write(bytes)
        }
        return baos.toByteArray()
    }

    private fun buildOggPage(
        packets: List<ByteArray>,
        headerType: Int,
        granulePos: Long,
        serial: Int,
        seq: Int
    ): ByteArray {
        val lacing = ArrayList<Byte>(packets.size * 2)
        var payloadSize = 0
        for (pkt in packets) {
            payloadSize += pkt.size
            var rem = pkt.size
            while (rem >= 255) {
                lacing.add(255.toByte())
                rem -= 255
            }
            lacing.add(rem.toByte())
        }
        val headerSize = 27 + lacing.size
        val page = ByteArray(headerSize + payloadSize)
        page[0] = 'O'.code.toByte()
        page[1] = 'g'.code.toByte()
        page[2] = 'g'.code.toByte()
        page[3] = 'S'.code.toByte()
        page[4] = 0 // version
        page[5] = headerType.toByte()
        writeLe64(page, 6, granulePos)
        writeLe32(page, 14, serial)
        writeLe32(page, 18, seq)
        writeLe32(page, 22, 0) // CRC placeholder
        page[26] = lacing.size.toByte()
        for (i in lacing.indices) {
            page[27 + i] = lacing[i]
        }
        var offset = headerSize
        for (pkt in packets) {
            pkt.copyInto(page, offset)
            offset += pkt.size
        }
        val crc = oggCrc32(page)
        writeLe32(page, 22, crc)
        return page
    }

    private val OGG_CRC_TABLE = IntArray(256).also { table ->
        for (i in 0 until 256) {
            var r = i shl 24
            for (b in 0 until 8) {
                r = if ((r and Int.MIN_VALUE) != 0) ((r shl 1) xor 0x04C11DB7) else (r shl 1)
            }
            table[i] = r
        }
    }

    private fun oggCrc32(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor OGG_CRC_TABLE[idx]
        }
        return crc
    }

    private fun writeLe16(dst: ByteArray, off: Int, v: Int) {
        dst[off] = (v and 0xFF).toByte()
        dst[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun writeLe32(dst: ByteArray, off: Int, v: Int) {
        dst[off] = (v and 0xFF).toByte()
        dst[off + 1] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeLe64(dst: ByteArray, off: Int, v: Long) {
        for (i in 0 until 8) {
            dst[off + i] = ((v ushr (8 * i)) and 0xFFL).toByte()
        }
    }

    private fun readLe16(src: ByteArray, off: Int): Int =
        (src[off].toInt() and 0xFF) or ((src[off + 1].toInt() and 0xFF) shl 8)

    private fun readLe32(src: ByteArray, off: Int): Int =
        (src[off].toInt() and 0xFF) or
            ((src[off + 1].toInt() and 0xFF) shl 8) or
            ((src[off + 2].toInt() and 0xFF) shl 16) or
            ((src[off + 3].toInt() and 0xFF) shl 24)

    private fun readLe64(src: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = v or ((src[off + i].toLong() and 0xFFL) shl (8 * i))
        }
        return v
    }

    private fun updateOggCrc32(currentCrc: Int, data: ByteArray, off: Int = 0, len: Int = data.size): Int {
        var crc = currentCrc
        val end = off + len
        for (i in off until end) {
            val idx = ((crc ushr 24) xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor OGG_CRC_TABLE[idx]
        }
        return crc
    }

    private fun parseOggPages(
        file: File,
        verifyCrc: Boolean = true,
        onPage: (granulePos: Long, isEos: Boolean, packets: List<ByteArray>) -> Boolean
    ) {
        java.io.BufferedInputStream(java.io.FileInputStream(file), 64 * 1024).use { bis ->
            val pending = ByteArrayOutputStream()
            val headerBuf = ByteArray(27)
            while (true) {
                var found = false
                var b = bis.read()
                while (b != -1) {
                    if (b == 'O'.code) {
                        bis.mark(4)
                        val next3 = ByteArray(3)
                        if (bis.read(next3) == 3 && next3[0] == 'g'.code.toByte() && next3[1] == 'g'.code.toByte() && next3[2] == 'S'.code.toByte()) {
                            found = true
                            break
                        }
                        bis.reset()
                    }
                    b = bis.read()
                }
                if (!found) break

                headerBuf[0] = 'O'.code.toByte()
                headerBuf[1] = 'g'.code.toByte()
                headerBuf[2] = 'g'.code.toByte()
                headerBuf[3] = 'S'.code.toByte()
                if (bis.readNBytesCompat(headerBuf, 4, 23) < 23) {
                    throw java.io.EOFException("Truncated Ogg page header in ${file.name}")
                }

                val headerType = headerBuf[5].toInt() and 0xFF
                val isEos = (headerType and 0x04) != 0
                val granule = readLe64(headerBuf, 6)
                val expectedCrc = readLe32(headerBuf, 22)
                val segCount = headerBuf[26].toInt() and 0xFF
                val lacing = ByteArray(segCount)
                if (bis.readNBytesCompat(lacing, 0, segCount) < segCount) {
                    throw java.io.EOFException("Truncated Ogg page lacing in ${file.name}")
                }

                var totalPayload = 0
                val segLens = IntArray(segCount)
                for (i in 0 until segCount) {
                    val sl = lacing[i].toInt() and 0xFF
                    segLens[i] = sl
                    totalPayload += sl
                }

                val payload = ByteArray(totalPayload)
                if (bis.readNBytesCompat(payload, 0, totalPayload) < totalPayload) {
                    throw java.io.EOFException("Truncated Ogg page payload in ${file.name}")
                }

                if (verifyCrc) {
                    headerBuf[22] = 0
                    headerBuf[23] = 0
                    headerBuf[24] = 0
                    headerBuf[25] = 0
                    var runningCrc = updateOggCrc32(0, headerBuf, 0, 27)
                    runningCrc = updateOggCrc32(runningCrc, lacing, 0, segCount)
                    runningCrc = updateOggCrc32(runningCrc, payload, 0, totalPayload)
                    if (runningCrc != expectedCrc) {
                        throw java.io.IOException(
                            "Corrupt Ogg page in ${file.name}: CRC-32 mismatch (expected 0x${expectedCrc.toUInt().toString(16)}, got 0x${runningCrc.toUInt().toString(16)})"
                        )
                    }
                }

                var payOff = 0
                val packets = mutableListOf<ByteArray>()
                for (s in 0 until segCount) {
                    val segLen = segLens[s]
                    pending.write(payload, payOff, segLen)
                    payOff += segLen
                    if (segLen < 255) {
                        packets.add(pending.toByteArray())
                        pending.reset()
                    }
                }
                if (packets.isNotEmpty() && !onPage(granule, isEos, packets)) break
                if (isEos) break
            }
        }
    }

    private fun InputStream.readNBytesCompat(buf: ByteArray, off: Int, len: Int): Int {
        var total = 0
        while (total < len) {
            val r = read(buf, off + total, len - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    fun probeOggOpus(file: File): AudioContainerInfo? {
        if (!file.exists() || file.length() < 40L) return null
        val headCheck = ByteArray(4)
        file.inputStream().use { if (it.read(headCheck) < 4) return null }
        if (headCheck[0] != 'O'.code.toByte() || headCheck[1] != 'g'.code.toByte() ||
            headCheck[2] != 'g'.code.toByte() || headCheck[3] != 'S'.code.toByte()
        ) return null

        var channels = 0
        var preSkip = 0
        var lastGranule = 0L
        var foundOpus = false
        var title = ""
        var artist = ""
        var album = ""
        var genre = ""
        var year = ""

        try {
            parseOggPages(file, verifyCrc = true) { granule, _, packets ->
                if (granule > 0L) lastGranule = granule
                for (pkt in packets) {
                    if (pkt.size >= 19 &&
                        pkt[0] == 'O'.code.toByte() && pkt[1] == 'p'.code.toByte() &&
                        pkt[2] == 'u'.code.toByte() && pkt[3] == 's'.code.toByte() &&
                        pkt[4] == 'H'.code.toByte() && pkt[5] == 'e'.code.toByte() &&
                        pkt[6] == 'a'.code.toByte() && pkt[7] == 'd'.code.toByte()
                    ) {
                        val rawChannels = pkt[9].toInt() and 0xFF
                        if (rawChannels !in 1..8) return@parseOggPages false
                        foundOpus = true
                        channels = rawChannels
                        preSkip = readLe16(pkt, 10)
                    } else if (pkt.size >= 16 &&
                        pkt[0] == 'O'.code.toByte() && pkt[1] == 'p'.code.toByte() &&
                        pkt[2] == 'u'.code.toByte() && pkt[3] == 's'.code.toByte() &&
                        pkt[4] == 'T'.code.toByte() && pkt[5] == 'a'.code.toByte() &&
                        pkt[6] == 'g'.code.toByte() && pkt[7] == 's'.code.toByte()
                    ) {
                        var off = 8
                        if (off + 4 <= pkt.size) {
                            val vendorLen = readLe32(pkt, off)
                            off += 4 + vendorLen.coerceAtLeast(0)
                        }
                        if (off + 4 <= pkt.size) {
                            val count = readLe32(pkt, off).coerceIn(0, 128)
                            off += 4
                            repeat(count) {
                                if (off + 4 <= pkt.size) {
                                    val len = readLe32(pkt, off).coerceIn(0, pkt.size - off - 4)
                                    off += 4
                                    val comment = String(pkt, off, len, Charsets.UTF_8)
                                    off += len
                                    val eq = comment.indexOf('=')
                                    if (eq > 0) {
                                        val k = comment.substring(0, eq).uppercase()
                                        val v = comment.substring(eq + 1)
                                        when (k) {
                                            "TITLE" -> title = v
                                            "ARTIST" -> artist = v
                                            "ALBUM" -> album = v
                                            "GENRE" -> genre = v
                                            "DATE" -> year = v
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                true
            }
        } catch (_: Exception) {
            return null
        }

        if (!foundOpus || channels <= 0) return null
        val totalSamples = (lastGranule - preSkip).coerceAtLeast(0L)
        val durationMs = (totalSamples * 1000L) / OPUS_RATE
        val bitrateKbps = if (durationMs > 0L) ((file.length() * 8L) / durationMs).toInt() else 0
        return AudioContainerInfo(
            format = "OPUS",
            codec = "audio/opus",
            sampleRate = OPUS_RATE,
            bitDepth = 0, // Lossy MDCT/Opus stream has no fixed PCM bit depth
            channels = channels,
            durationMs = durationMs,
            bitrateKbps = bitrateKbps,
            title = title,
            artist = artist,
            album = album,
            genre = genre,
            year = year,
            bitDepthProvenance = MetadataProvenance.UNKNOWN,
            channelsProvenance = MetadataProvenance.CONTAINER_HEADER,
            bitrateProvenance = if (bitrateKbps > 0) MetadataProvenance.ESTIMATED else MetadataProvenance.UNKNOWN
        )
    }

    fun decodeOggOpusToWav(
        opusFile: File,
        targetWav: File,
        isCancelled: () -> Boolean = { false }
    ): WavCodec.WavHeader {
        var channels = 2
        var initialPreSkip = 0
        var preSkipRemaining = 0
        var decoder: io.github.jaredmdobson.concentus.OpusDecoder? = null
        var totalFramesWritten = 0L
        val pcmShort = ShortArray(5760 * 2)
        val pcmDouble = DoubleArray(5760 * 2)

        var writer: WavCodec.StreamingWavWriter? = null
        try {
            parseOggPages(opusFile, verifyCrc = true) { granule, isEos, packets ->
                if (isCancelled()) throw InterruptedException("Opus decode canceled")
                for (pkt in packets) {
                    if (pkt.size >= 8 &&
                        pkt[0] == 'O'.code.toByte() && pkt[1] == 'p'.code.toByte() &&
                        pkt[2] == 'u'.code.toByte() && pkt[3] == 's'.code.toByte() &&
                        pkt[4] == 'H'.code.toByte() && pkt[5] == 'e'.code.toByte() &&
                        pkt[6] == 'a'.code.toByte() && pkt[7] == 'd'.code.toByte()
                    ) {
                        channels = (pkt[9].toInt() and 0xFF).coerceIn(1, 2)
                        initialPreSkip = readLe16(pkt, 10).coerceAtLeast(0)
                        preSkipRemaining = initialPreSkip
                        decoder = io.github.jaredmdobson.concentus.OpusDecoder(OPUS_RATE, channels)
                        writer = WavCodec.StreamingWavWriter(targetWav, OPUS_RATE, channels, 16)
                    } else if (pkt.size >= 8 &&
                        pkt[0] == 'O'.code.toByte() && pkt[1] == 'p'.code.toByte() &&
                        pkt[2] == 'u'.code.toByte() && pkt[3] == 's'.code.toByte() &&
                        pkt[4] == 'T'.code.toByte() && pkt[5] == 'a'.code.toByte() &&
                        pkt[6] == 'g'.code.toByte() && pkt[7] == 's'.code.toByte()
                    ) {
                        // metadata packet
                    } else {
                        val dec = decoder ?: continue
                        val wr = writer ?: continue
                        val decodedFrames = dec.decode(pkt, 0, pkt.size, pcmShort, 0, 5760, false)
                        if (decodedFrames > 0) {
                            val skip = min(preSkipRemaining, decodedFrames)
                            preSkipRemaining -= skip
                            val usable = decodedFrames - skip
                            if (usable > 0) {
                                val maxAllowed = if (isEos && granule > initialPreSkip) {
                                    val targetTotal = (granule - initialPreSkip).coerceAtLeast(0L)
                                    ((targetTotal - totalFramesWritten).coerceAtLeast(0L)).coerceAtMost(usable.toLong()).toInt()
                                } else usable

                                if (maxAllowed > 0) {
                                    val totalSamples = maxAllowed * channels
                                    val startSample = skip * channels
                                    for (i in 0 until totalSamples) {
                                        pcmDouble[i] = pcmShort[startSample + i] / 32768.0
                                    }
                                    wr.writeInterleaved(pcmDouble, maxAllowed)
                                    totalFramesWritten += maxAllowed
                                }
                            }
                        }
                    }
                }
                true
            }
        } finally {
            writer?.close()
        }
        return WavCodec.readHeader(targetWav)
    }
}
