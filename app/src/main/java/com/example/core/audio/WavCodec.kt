package com.example.core.audio

import com.example.core.models.MetadataDraft
import com.example.core.models.SyntheticSignalType
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import kotlin.math.*
import kotlin.random.Random

/**
 * Pure-Kotlin streaming RIFF/WAV reader, writer, RIFF INFO metadata editor,
 * and calibrated synthetic test-signal generator.
 * Designed for low RAM footprint: processes audio in small frame chunks.
 */
object WavCodec {

    data class WavHeader(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val audioFormat: Int, // 1 = PCM, 3 = IEEE float
        val dataOffset: Long,
        val dataSize: Long,
        val totalFrames: Long,
        val metadata: Map<String, String> = emptyMap()
    ) {
        val bytesPerSample: Int get() = (bitsPerSample / 8).coerceAtLeast(1)
        val blockAlign: Int get() = channels * bytesPerSample
        val durationMs: Long
            get() = if (sampleRate > 0) (totalFrames * 1000L) / sampleRate else 0L
        val bitrateKbps: Int
            get() = (sampleRate * channels * bitsPerSample) / 1000
    }

    private val INFO_TAG_MAP = mapOf(
        "INAM" to "title",
        "IART" to "artist",
        "IPRD" to "album",
        "IGNR" to "genre",
        "ICRD" to "year",
        "IPRT" to "trackNumber",
        "ICMT" to "comment"
    )

    fun isWavFile(file: File): Boolean {
        if (!file.exists() || file.length() < 44L) return false
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(12)
                if (raf.read(header) != 12) return false
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                riff == "RIFF" && wave == "WAVE"
            }
        } catch (_: Exception) {
            false
        }
    }

    fun readHeader(file: File): WavHeader {
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 12L) throw IOException("Invalid WAV: file too small")
            val riffHeader = ByteArray(12)
            raf.readFully(riffHeader)
            val riff = String(riffHeader, 0, 4, Charsets.US_ASCII)
            val wave = String(riffHeader, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") {
                throw IOException("Unsupported container (expected RIFF/WAVE)")
            }

            var fmtFound = false
            var audioFormat = 0
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var dataOffset = -1L
            var dataSize = 0L
            val metadata = mutableMapOf<String, String>()

            var pos = 12L
            val chunkHeader = ByteArray(8)
            while (pos + 8L <= fileLen) {
                raf.seek(pos)
                if (raf.read(chunkHeader) < 8) break
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHeader, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val payloadStart = pos + 8L
                when (id) {
                    "fmt " -> {
                        if (size < 16L || payloadStart + 16L > fileLen) {
                            throw IOException("Corrupted or truncated WAV fmt chunk")
                        }
                        fmtFound = true
                        val fmt = ByteArray(16)
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        val rawChannels = bb.short.toInt() and 0xFFFF
                        val rawSampleRate = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                        if (rawChannels !in 1..8) {
                            throw IOException("Invalid WAV channel count: $rawChannels")
                        }
                        if (rawSampleRate !in 8000..384000) {
                            throw IOException("Invalid WAV sample rate: $rawSampleRate Hz")
                        }
                        channels = rawChannels
                        sampleRate = rawSampleRate
                        // Handle WAVE_FORMAT_EXTENSIBLE (0xFFFE)
                        if (audioFormat == 0xFFFE && size >= 40L && payloadStart + 40L <= fileLen) {
                            raf.seek(payloadStart + 24L)
                            val subFormat = ByteArray(2)
                            raf.readFully(subFormat)
                            val sf = ByteBuffer.wrap(subFormat).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                            if (sf == 1 || sf == 3) audioFormat = sf
                        }
                    }
                    "data" -> {
                        dataOffset = payloadStart
                        dataSize = size.coerceAtMost(fileLen - payloadStart)
                    }
                    "LIST" -> {
                        if (size >= 4L && size <= 1024 * 1024L && payloadStart + size <= fileLen) {
                            val listType = ByteArray(4)
                            raf.readFully(listType)
                            if (String(listType, Charsets.US_ASCII) == "INFO") {
                                parseInfoChunk(raf, payloadStart + 4L, payloadStart + size, metadata)
                            }
                        }
                    }
                }
                val padded = if (size % 2L == 1L) size + 1L else size
                val next = payloadStart + padded
                if (next <= pos) break
                pos = next
            }

            if (!fmtFound) throw IOException("Invalid WAV: missing fmt chunk")
            if (dataOffset < 0L) throw IOException("Invalid WAV: missing data chunk")
            if (audioFormat != 1 && audioFormat != 3) {
                throw IOException("Unsupported WAV encoding format: $audioFormat")
            }
            if (bitsPerSample !in listOf(8, 16, 24, 32)) {
                throw IOException("Unsupported WAV bit depth: $bitsPerSample")
            }
            val blockAlign = channels * (bitsPerSample / 8)
            val totalFrames = if (blockAlign > 0) dataSize / blockAlign else 0L
            return WavHeader(
                sampleRate = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                audioFormat = audioFormat,
                dataOffset = dataOffset,
                dataSize = dataSize,
                totalFrames = totalFrames,
                metadata = metadata
            )
        }
    }

    private fun parseInfoChunk(
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        out: MutableMap<String, String>
    ) {
        var cursor = start
        val hdr = ByteArray(8)
        while (cursor + 8L <= end) {
            raf.seek(cursor)
            if (raf.read(hdr) < 8) break
            val id = String(hdr, 0, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(hdr, 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val dataStart = cursor + 8L
            if (dataStart + size <= end && size > 0 && size <= 8192) {
                val data = ByteArray(size.toInt())
                raf.readFully(data)
                val key = INFO_TAG_MAP[id]
                if (key != null) {
                    val value = String(data, Charset.forName("UTF-8")).trimEnd('\u0000').trim()
                    if (value.isNotEmpty()) out[key] = value
                }
            }
            val padded = if (size % 2L == 1L) size + 1L else size
            val next = dataStart + padded
            if (next <= cursor) break
            cursor = next
        }
    }

    /**
     * Streams normalized double frames [-1.0..+1.0] (interleaved by channel) without loading the file in RAM.
     */
    fun streamFrames(
        file: File,
        chunkFrames: Int = 2048,
        onChunk: (header: WavHeader, interleaved: DoubleArray, framesRead: Int, framesOffset: Long) -> Boolean
    ): WavHeader {
        val header = readHeader(file)
        val blockAlign = header.blockAlign
        val bytes = ByteArray(chunkFrames * blockAlign)
        val samples = DoubleArray(chunkFrames * header.channels)

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(header.dataOffset)
            var framesProcessed = 0L
            while (framesProcessed < header.totalFrames) {
                val toReadFrames = minOf(chunkFrames.toLong(), header.totalFrames - framesProcessed).toInt()
                val toReadBytes = toReadFrames * blockAlign
                val readBytes = raf.read(bytes, 0, toReadBytes)
                if (readBytes <= 0) break
                val actualFrames = readBytes / blockAlign
                if (actualFrames <= 0) break
                decodeSamples(bytes, actualFrames * header.channels, header, samples)
                val keepGoing = onChunk(header, samples, actualFrames, framesProcessed)
                framesProcessed += actualFrames
                if (!keepGoing) break
            }
        }
        return header
    }

    private fun decodeSamples(
        src: ByteArray,
        sampleCount: Int,
        header: WavHeader,
        dst: DoubleArray
    ) {
        when {
            header.audioFormat == 3 && header.bitsPerSample == 32 -> {
                var offset = 0
                for (i in 0 until sampleCount) {
                    val bits = (src[offset].toInt() and 0xFF) or
                        ((src[offset + 1].toInt() and 0xFF) shl 8) or
                        ((src[offset + 2].toInt() and 0xFF) shl 16) or
                        ((src[offset + 3].toInt() and 0xFF) shl 24)
                    val v = java.lang.Float.intBitsToFloat(bits).toDouble()
                    dst[i] = if (v.isFinite()) v else 0.0
                    offset += 4
                }
            }
            header.bitsPerSample == 8 -> {
                for (i in 0 until sampleCount) {
                    val u = src[i].toInt() and 0xFF
                    dst[i] = (u - 128) / 128.0
                }
            }
            header.bitsPerSample == 16 -> {
                var offset = 0
                for (i in 0 until sampleCount) {
                    val lo = src[offset].toInt() and 0xFF
                    val hi = src[offset + 1].toInt()
                    dst[i] = ((hi shl 8) or lo) / 32768.0
                    offset += 2
                }
            }
            header.bitsPerSample == 24 -> {
                var offset = 0
                for (i in 0 until sampleCount) {
                    val b0 = src[offset].toInt() and 0xFF
                    val b1 = src[offset + 1].toInt() and 0xFF
                    val b2 = src[offset + 2].toInt() // sign-extended
                    val v = (b2 shl 16) or (b1 shl 8) or b0
                    dst[i] = v / 8388608.0
                    offset += 3
                }
            }
            header.bitsPerSample == 32 -> {
                var offset = 0
                for (i in 0 until sampleCount) {
                    val v = (src[offset].toInt() and 0xFF) or
                        ((src[offset + 1].toInt() and 0xFF) shl 8) or
                        ((src[offset + 2].toInt() and 0xFF) shl 16) or
                        (src[offset + 3].toInt() shl 24)
                    dst[i] = v / 2147483648.0
                    offset += 4
                }
            }
        }
    }

    /**
     * Streaming WAV writer supporting 16-bit PCM, 24-bit PCM, and 32-bit IEEE float
     * with optional TPDF dither (applied STRICTLY on 16-bit PCM reduction — never on 24-bit or 32-bit float)
     * and optional RIFF LIST/INFO metadata chunk appended cleanly.
     */
    class StreamingWavWriter(
        private val targetFile: File,
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int = 24,
        private val dither: Boolean = false,
        private val infoMetadata: MetadataDraft? = null
    ) : Closeable {
        private val out: BufferedOutputStream
        private val isFloat32 = bitsPerSample == 32
        private val bytesPerSample = when (bitsPerSample) {
            16 -> 2
            24 -> 3
            32 -> 4
            else -> 2
        }
        private val actualBits = bytesPerSample * 8
        private val rng = Random(42)
        private var dataBytesWritten = 0L
        private var closed = false
        private var byteBuf = ByteArray(4096)

        init {
            targetFile.parentFile?.mkdirs()
            out = BufferedOutputStream(FileOutputStream(targetFile), 32 * 1024)
            writeHeaderPlaceholder()
        }

        private fun writeHeaderPlaceholder() {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(if (isFloat32) 3 else 1) // 3 = IEEE Float, 1 = PCM
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            val blockAlign = channels * bytesPerSample
            header.putInt(sampleRate * blockAlign)
            header.putShort(blockAlign.toShort())
            header.putShort(actualBits.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(0)
            out.write(header.array())
        }

        fun writeInterleaved(samples: DoubleArray, frameCount: Int) {
            val sampleCount = frameCount * channels
            val neededBytes = sampleCount * bytesPerSample
            if (byteBuf.size < neededBytes) byteBuf = ByteArray(neededBytes)

            var off = 0
            when (bytesPerSample) {
                2 -> {
                    for (i in 0 until sampleCount) {
                        var s = samples[i].coerceIn(-1.0, 1.0)
                        if (dither) {
                            val tpdf = (rng.nextDouble() - rng.nextDouble()) / 32768.0
                            s = (s + tpdf).coerceIn(-1.0, 1.0)
                        }
                        val v = (s * 32767.0).roundToInt().coerceIn(-32768, 32767)
                        byteBuf[off++] = (v and 0xFF).toByte()
                        byteBuf[off++] = ((v shr 8) and 0xFF).toByte()
                    }
                }
                4 -> {
                    for (i in 0 until sampleCount) {
                        val s = samples[i]
                        val f = if (s.isFinite()) s.toFloat() else 0f
                        val bits = java.lang.Float.floatToRawIntBits(f)
                        byteBuf[off++] = (bits and 0xFF).toByte()
                        byteBuf[off++] = ((bits shr 8) and 0xFF).toByte()
                        byteBuf[off++] = ((bits shr 16) and 0xFF).toByte()
                        byteBuf[off++] = ((bits shr 24) and 0xFF).toByte()
                    }
                }
                else -> {
                    for (i in 0 until sampleCount) {
                        val s = samples[i].coerceIn(-1.0, 1.0)
                        val v = (s * 8388607.0).roundToInt().coerceIn(-8388608, 8388607)
                        byteBuf[off++] = (v and 0xFF).toByte()
                        byteBuf[off++] = ((v shr 8) and 0xFF).toByte()
                        byteBuf[off++] = ((v shr 16) and 0xFF).toByte()
                    }
                }
            }
            out.write(byteBuf, 0, neededBytes)
            dataBytesWritten += neededBytes
        }

        override fun close() {
            if (closed) return
            closed = true
            if (dataBytesWritten % 2L == 1L) {
                out.write(0)
            }
            var extraBytes = if (dataBytesWritten % 2L == 1L) 1L else 0L
            val infoChunk = infoMetadata?.let { buildInfoChunk(it) }
            if (infoChunk != null && infoChunk.isNotEmpty()) {
                out.write(infoChunk)
                extraBytes += infoChunk.size
            }
            out.flush()
            out.close()

            RandomAccessFile(targetFile, "rw").use { raf ->
                val riffSize = (36L + dataBytesWritten + extraBytes).coerceAtMost(0xFFFFFFFFL).toInt()
                val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                raf.seek(4L)
                bb.putInt(riffSize)
                raf.write(bb.array())

                raf.seek(40L)
                bb.clear()
                bb.putInt(dataBytesWritten.coerceAtMost(0xFFFFFFFFL).toInt())
                raf.write(bb.array())
            }
        }
    }

    /**
     * Bit-perfect streaming WAV passthrough copy (zero float conversion, zero resampling, zero dithering).
     * Preserves source PCM payload byte-for-byte, copying existing RIFF LIST/INFO tags if [overrideMetadata] is null.
     */
    fun copyWavBitPerfect(
        inputWav: File,
        outputWav: File,
        overrideMetadata: MetadataDraft? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): WavHeader {
        val header = readHeader(inputWav)
        val meta = overrideMetadata ?: if (header.metadata.isNotEmpty()) {
            MetadataDraft(
                title = header.metadata["title"].orEmpty(),
                artist = header.metadata["artist"].orEmpty(),
                album = header.metadata["album"].orEmpty(),
                genre = header.metadata["genre"].orEmpty(),
                year = header.metadata["year"].orEmpty(),
                trackNumber = header.metadata["trackNumber"].orEmpty(),
                comment = header.metadata["comment"].orEmpty()
            )
        } else null
        val infoChunk = meta?.let { buildInfoChunk(it) } ?: ByteArray(0)

        outputWav.parentFile?.mkdirs()
        val dataBytes = header.dataSize
        val padByte = if (dataBytes % 2L == 1L) 1L else 0L
        val riffSize = (36L + dataBytes + padByte + infoChunk.size).coerceAtMost(0xFFFFFFFFL).toInt()
        val byteRate = header.sampleRate * header.blockAlign

        BufferedOutputStream(FileOutputStream(outputWav), 32 * 1024).use { out ->
            val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
            hdr.putInt(riffSize)
            hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
            hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
            hdr.putInt(16)
            hdr.putShort(header.audioFormat.toShort())
            hdr.putShort(header.channels.toShort())
            hdr.putInt(header.sampleRate)
            hdr.putInt(byteRate)
            hdr.putShort(header.blockAlign.toShort())
            hdr.putShort(header.bitsPerSample.toShort())
            hdr.put("data".toByteArray(Charsets.US_ASCII))
            hdr.putInt(dataBytes.coerceAtMost(0xFFFFFFFFL).toInt())
            out.write(hdr.array())

            val buf = ByteArray(16 * 1024)
            var remaining = dataBytes
            val total = dataBytes.coerceAtLeast(1L).toFloat()
            RandomAccessFile(inputWav, "r").use { raf ->
                raf.seek(header.dataOffset)
                while (remaining > 0L) {
                    if (isCancelled()) throw InterruptedException("Export canceled")
                    val ask = minOf(buf.size.toLong(), remaining).toInt()
                    val got = raf.read(buf, 0, ask)
                    if (got <= 0) break
                    out.write(buf, 0, got)
                    remaining -= got
                    onProgress(0.95f * (1f - remaining.toFloat() / total))
                }
            }
            if (padByte == 1L) out.write(0)
            if (infoChunk.isNotEmpty()) out.write(infoChunk)
            out.flush()
        }
        onProgress(1f)
        return header
    }

    fun buildInfoChunk(draft: MetadataDraft): ByteArray {
        val pairs = listOf(
            "INAM" to draft.title,
            "IART" to draft.artist,
            "IPRD" to draft.album,
            "IGNR" to draft.genre,
            "ICRD" to draft.year,
            "IPRT" to draft.trackNumber,
            "ICMT" to draft.comment
        ).filter { it.second.isNotBlank() }
        if (pairs.isEmpty()) return ByteArray(0)

        val baos = ByteArrayOutputStream()
        baos.write("INFO".toByteArray(Charsets.US_ASCII))
        val sizeBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        for ((tag, value) in pairs) {
            val textBytes = value.trim().toByteArray(Charsets.UTF_8) + byteArrayOf(0)
            baos.write(tag.toByteArray(Charsets.US_ASCII))
            sizeBuf.clear()
            sizeBuf.putInt(textBytes.size)
            baos.write(sizeBuf.array())
            baos.write(textBytes)
            if (textBytes.size % 2 == 1) baos.write(0)
        }
        val payload = baos.toByteArray()
        val result = ByteArrayOutputStream()
        result.write("LIST".toByteArray(Charsets.US_ASCII))
        sizeBuf.clear()
        sizeBuf.putInt(payload.size)
        result.write(sizeBuf.array())
        result.write(payload)
        return result.toByteArray()
    }

    /**
     * Generates a clean, reproducible synthetic WAV file for testing & QA.
     * Never uses personal master audio files.
     */
    fun generateSyntheticWav(
        targetFile: File,
        signalType: SyntheticSignalType,
        sampleRate: Int = 44100,
        durationSeconds: Double = 6.0,
        channels: Int = 2,
        bitsPerSample: Int = 16
    ) {
        val totalFrames = (sampleRate * durationSeconds).toInt()
        val chunkFrames = 1024
        val buf = DoubleArray(chunkFrames * channels)
        val rng = Random(2026)

        // Pink noise state (Voss-McCartney style Paul Kellet filter)
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0; var b4 = 0.0; var b5 = 0.0; var b6 = 0.0

        val meta = MetadataDraft(
            title = signalType.label,
            artist = "UAO Synthetic Reference",
            album = "QA Test Signals",
            genre = "Test Tone",
            year = "2026",
            comment = "Generated locally by UAO System"
        )

        StreamingWavWriter(targetFile, sampleRate, channels, bitsPerSample, dither = false, infoMetadata = meta).use { writer ->
            var offset = 0
            while (offset < totalFrames) {
                val n = minOf(chunkFrames, totalFrames - offset)
                for (f in 0 until n) {
                    val idx = offset + f
                    val t = idx.toDouble() / sampleRate.toDouble()
                    var left = 0.0
                    var right = 0.0
                    when (signalType) {
                        SyntheticSignalType.CALIBRATION_SINE -> {
                            val amp = 10.0.pow(-12.0 / 20.0)
                            val s = sin(2.0 * PI * 1000.0 * t) * amp
                            left = s
                            right = s
                        }
                        SyntheticSignalType.DYNAMIC_CHORD -> {
                            // Leading and trailing short silence for silence detection tests
                            if (t < 0.45 || t > durationSeconds - 0.5) {
                                left = 0.0
                                right = 0.0
                            } else {
                                val beatPos = t % 1.0
                                val env = exp(-beatPos * 3.2) * 0.55 + 0.16
                                val kick = sin(2.0 * PI * (55.0 + 70.0 * exp(-beatPos * 22.0)) * beatPos) * exp(-beatPos * 8.5) * 0.42
                                val chordL = 0.18 * sin(2.0 * PI * 220.0 * t) +
                                    0.14 * sin(2.0 * PI * 261.63 * t) +
                                    0.12 * sin(2.0 * PI * 329.63 * t) +
                                    0.07 * sin(2.0 * PI * 659.25 * t)
                                val chordR = 0.18 * sin(2.0 * PI * 220.0 * t + 0.25) +
                                    0.14 * sin(2.0 * PI * 261.63 * t + 0.15) +
                                    0.12 * sin(2.0 * PI * 392.00 * t) +
                                    0.07 * sin(2.0 * PI * 783.99 * t)
                                left = (kick + chordL * env) * 0.72
                                right = (kick + chordR * env) * 0.72
                            }
                        }
                        SyntheticSignalType.CLIPPED_MASTER -> {
                            val dc = 0.08
                            val rumble = 0.14 * sin(2.0 * PI * 19.0 * t)
                            val tone = 1.28 * sin(2.0 * PI * 220.0 * t) + 0.35 * sin(2.0 * PI * 880.0 * t)
                            val click = if (idx % (sampleRate / 2) == 100) 0.95 else 0.0
                            val raw = (tone + rumble + dc + click)
                            left = raw.coerceIn(-1.0, 1.0)
                            right = (raw - 0.04).coerceIn(-1.0, 1.0)
                        }
                        SyntheticSignalType.PINK_NOISE -> {
                            val white = rng.nextDouble() * 2.0 - 1.0
                            b0 = 0.99886 * b0 + white * 0.0555179
                            b1 = 0.99332 * b1 + white * 0.0750759
                            b2 = 0.96900 * b2 + white * 0.1538520
                            b3 = 0.86650 * b3 + white * 0.3104856
                            b4 = 0.55000 * b4 + white * 0.5329522
                            b5 = -0.7616 * b5 - white * 0.0168980
                            val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362) * 0.045
                            b6 = white * 0.115926
                            left = pink
                            right = pink * 0.97 + (rng.nextDouble() * 2.0 - 1.0) * 0.008
                        }
                    }
                    if (channels == 1) {
                        buf[f] = ((left + right) * 0.5).coerceIn(-1.0, 1.0)
                    } else {
                        buf[f * channels] = left.coerceIn(-1.0, 1.0)
                        buf[f * channels + 1] = right.coerceIn(-1.0, 1.0)
                        for (c in 2 until channels) buf[f * channels + c] = 0.0
                    }
                }
                writer.writeInterleaved(buf, n)
                offset += n
            }
        }
    }
}
