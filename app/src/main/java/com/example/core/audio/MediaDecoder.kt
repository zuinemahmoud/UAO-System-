package com.example.core.audio

import android.media.*
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class AudioContainerInfo(
    val format: String,
    val codec: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val durationMs: Long,
    val bitrateKbps: Int,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val year: String = ""
)

/**
 * Real Android MediaExtractor / MediaCodec / MediaMetadataRetriever bridge
 * for decoding compressed formats (MP3, AAC, M4A, FLAC, OGG) into temporary PCM WAV
 * and encoding WAV to real AAC (.m4a) via MediaCodec + MediaMuxer.
 */
object MediaDecoder {

    fun probeOrNull(file: File): AudioContainerInfo? = try {
        probe(file)
    } catch (_: Exception) {
        null
    }

    fun probe(file: File): AudioContainerInfo {
        if (!file.exists() || !file.isFile) {
            throw IOException("File does not exist or is not a regular file: ${file.absolutePath}")
        }
        if (file.length() < 12L) {
            throw IOException("File is too small to be a valid audio container (${file.length()} bytes): ${file.name}")
        }

        if (WavCodec.isWavFile(file)) {
            val h = WavCodec.readHeader(file)
            val codecLabel = if (h.audioFormat == 3) "IEEE Float ${h.bitsPerSample}-bit" else "PCM ${h.bitsPerSample}-bit"
            return AudioContainerInfo(
                format = "WAV",
                codec = codecLabel,
                sampleRate = h.sampleRate,
                bitDepth = h.bitsPerSample,
                channels = h.channels,
                durationMs = h.durationMs,
                bitrateKbps = h.bitrateKbps,
                title = h.metadata["title"] ?: "",
                artist = h.metadata["artist"] ?: "",
                album = h.metadata["album"] ?: "",
                genre = h.metadata["genre"] ?: "",
                year = h.metadata["year"] ?: ""
            )
        }

        probeFlac(file)?.let { return it }
        OggOpusEncoder.probeOggOpus(file)?.let { return it }
        probeMp3(file)?.let { return it }

        val extractor = MediaExtractor()
        var sampleRate = 0
        var channels = 0
        var durationMs = 0L
        var mime = ""
        var bitrateKbps = 0
        var extractorFoundAudio = false

        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("audio/")) {
                    extractorFoundAudio = true
                    mime = trackMime
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        bitrateKbps = format.getInteger(MediaFormat.KEY_BIT_RATE) / 1000
                    }
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }

        var title = ""
        var artist = ""
        var album = ""
        var genre = ""
        var year = ""
        val retriever = MediaMetadataRetriever()
        var retrieverFoundAudio = false

        try {
            retriever.setDataSource(file.absolutePath)
            if (sampleRate <= 0) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()?.let {
                    if (it > 0) sampleRate = it
                }
            }
            if (durationMs <= 0L) {
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            }
            if (bitrateKbps <= 0) {
                val br = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                bitrateKbps = if (br > 0) br / 1000 else 0
            }
            val m = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
            if (m.startsWith("audio/")) {
                retrieverFoundAudio = true
                if (mime.isBlank()) mime = m
            }
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: ""
            genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE) ?: ""
            year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR) ?: ""
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        if (!extractorFoundAudio && !retrieverFoundAudio && mime.isBlank()) {
            throw IOException("Unsupported or corrupt audio file: no audio track found in '${file.name}'")
        }
        if (sampleRate <= 0) {
            throw IOException("Corrupted audio track in '${file.name}': sample rate is invalid ($sampleRate Hz)")
        }
        if (channels <= 0) {
            channels = 2
        }

        if (durationMs <= 0L && bitrateKbps > 0) {
            val calcDuration = (file.length() * 8L) / (bitrateKbps.toLong() * 1000L) * 1000L
            if (calcDuration > 0L) durationMs = calcDuration
        }

        val ext = when {
            mime.contains("mpeg") || file.extension.equals("mp3", ignoreCase = true) -> "MP3"
            mime.contains("mp4a") || mime.contains("aac") || file.extension in listOf("m4a", "aac") -> "AAC/M4A"
            mime.contains("flac") || file.extension.equals("flac", ignoreCase = true) -> "FLAC"
            mime.contains("ogg") || file.extension.equals("ogg", ignoreCase = true) -> "OGG"
            else -> file.extension.uppercase().ifBlank { "AUDIO" }
        }

        return AudioContainerInfo(
            format = ext,
            codec = mime.ifBlank { "audio/$ext" },
            sampleRate = sampleRate,
            bitDepth = 16,
            channels = channels.coerceIn(1, 2),
            durationMs = durationMs,
            bitrateKbps = bitrateKbps,
            title = title,
            artist = artist,
            album = album,
            genre = genre,
            year = year
        )
    }

    /**
     * Decodes a compressed audio file into a temporary 16-bit PCM WAV using Android MediaCodec.
     */
    fun decodeToTempWav(
        sourceFile: File,
        tempWavFile: File,
        isCancelled: () -> Boolean = { false }
    ): WavCodec.WavHeader {
        if (probeFlac(sourceFile) != null) {
            return FlacDecoder.decodeFlacToWav(sourceFile, tempWavFile, isCancelled)
        }
        if (OggOpusEncoder.probeOggOpus(sourceFile) != null) {
            return OggOpusEncoder.decodeOggOpusToWav(sourceFile, tempWavFile, isCancelled)
        }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val tf = extractor.getTrackFormat(i)
                val mime = tf.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = tf
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                throw IOException("No decodable audio track found in ${sourceFile.name}")
            }
            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Audio track missing MIME type in ${sourceFile.name}")
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var writer: WavCodec.StreamingWavWriter? = null
            var doubleScratch = DoubleArray(4096)

            try {
                while (!outputDone) {
                    if (isCancelled()) throw InterruptedException("Decoding canceled")

                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                        }
                        outIdx >= 0 -> {
                            if (writer == null) {
                                writer = WavCodec.StreamingWavWriter(tempWavFile, sampleRate, channels, 16)
                            }
                            if (bufferInfo.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val count = shortBuf.remaining()
                                    if (doubleScratch.size < count) doubleScratch = DoubleArray(count)
                                    for (i in 0 until count) {
                                        doubleScratch[i] = shortBuf.get(i) / 32768.0
                                    }
                                    writer.writeInterleaved(doubleScratch, count / channels)
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            } finally {
                writer?.close()
            }
            if (!tempWavFile.exists() || tempWavFile.length() <= 44L) {
                throw IOException("Decoded PCM output is empty")
            }
            return WavCodec.readHeader(tempWavFile)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /**
     * Real AAC-LC (.m4a) encoding using Android MediaCodec + MediaMuxer.
     */
    fun encodeWavToAacM4a(
        wavFile: File,
        targetM4a: File,
        bitrateKbps: Int = 256,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ) {
        val header = WavCodec.readHeader(wavFile)
        val mime = MediaFormat.MIMETYPE_AUDIO_AAC
        val format = MediaFormat.createAudioFormat(mime, header.sampleRate, header.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps.coerceIn(64, 320) * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val encoder = MediaCodec.createEncoderByType(mime)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        val info = MediaCodec.BufferInfo()

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            muxer = MediaMuxer(targetM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            var presentationUs = 0L
            val drainOutput = { eos: Boolean ->
                var done = false
                while (!done) {
                    val outIdx = encoder.dequeueOutputBuffer(info, if (eos) 10_000 else 0)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val encoded = encoder.getOutputBuffer(outIdx)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                info.size = 0
                            }
                            if (encoded != null && info.size > 0 && muxerStarted) {
                                encoded.position(info.offset)
                                encoded.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, encoded, info)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                done = true
                            }
                        }
                        else -> if (!eos) done = true
                    }
                }
            }

            WavCodec.streamFrames(wavFile, chunkFrames = 1024) { h, interleaved, framesRead, framesOffset ->
                if (isCancelled()) throw InterruptedException("AAC export canceled")
                var sampleOffset = 0
                val totalSamples = framesRead * h.channels
                while (sampleOffset < totalSamples) {
                    val inIdx = encoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer? = encoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            inBuf.order(ByteOrder.LITTLE_ENDIAN)
                            val maxShorts = inBuf.remaining() / 2
                            val toWrite = minOf(maxShorts, totalSamples - sampleOffset)
                            for (i in 0 until toWrite) {
                                val s = (interleaved[sampleOffset + i].coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                                inBuf.putShort(s)
                            }
                            encoder.queueInputBuffer(inIdx, 0, toWrite * 2, presentationUs, 0)
                            val frameDelta = toWrite / h.channels
                            presentationUs += (frameDelta * 1_000_000L) / h.sampleRate
                            sampleOffset += toWrite
                        }
                    }
                    drainOutput(false)
                }
                if (h.totalFrames > 0) {
                    onProgress((framesOffset + framesRead).toFloat() / h.totalFrames.toFloat())
                }
                true
            }

            // Signal EOS
            var eosSent = false
            while (!eosSent) {
                val inIdx = encoder.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    encoder.queueInputBuffer(inIdx, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eosSent = true
                }
            }
            drainOutput(true)
            onProgress(1f)
        } finally {
            try { encoder.stop() } catch (_: Exception) {}
            try { encoder.release() } catch (_: Exception) {}
            if (muxerStarted) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun probeFlac(file: File): AudioContainerInfo? {
        if (!file.exists() || file.length() < 42L) return null
        var isFlacMagic = false
        try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                if (raf.read(magic) < 4) return null
                if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
                    magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
                ) return null
                isFlacMagic = true
                val blockHead = ByteArray(4)
                if (raf.read(blockHead) < 4) throw IOException("Truncated FLAC metadata header in ${file.name}")
                val blockType = blockHead[0].toInt() and 0x7F
                if (blockType != 0) throw IOException("Corrupted FLAC: first metadata block must be STREAMINFO in ${file.name}")
                val si = ByteArray(34)
                if (raf.read(si) < 34) throw IOException("Truncated FLAC STREAMINFO in ${file.name}")

                val b10 = si[10].toInt() and 0xFF
                val b11 = si[11].toInt() and 0xFF
                val b12 = si[12].toInt() and 0xFF
                val b13 = si[13].toInt() and 0xFF
                val b14 = si[14].toInt() and 0xFF
                val b15 = si[15].toInt() and 0xFF
                val b16 = si[16].toInt() and 0xFF
                val b17 = si[17].toInt() and 0xFF

                val sampleRate = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                val channels = (((b12 ushr 1) and 0x07) + 1).coerceIn(1, 2)
                val bitDepth = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                val totalSamples = ((b13.toLong() and 0x0FL) shl 32) or
                    (b14.toLong() shl 24) or
                    (b15.toLong() shl 16) or
                    (b16.toLong() shl 8) or
                    b17.toLong()
                if (sampleRate <= 0) {
                    throw IOException("Invalid FLAC sample rate ($sampleRate Hz) in ${file.name}")
                }
                val durationMs = if (totalSamples > 0L) (totalSamples * 1000L) / sampleRate else 0L
                val bitrateKbps = if (durationMs > 0L) ((file.length() * 8L) / durationMs).toInt() else 0
                return AudioContainerInfo(
                    format = "FLAC",
                    codec = "FLAC $bitDepth-bit Lossless",
                    sampleRate = sampleRate,
                    bitDepth = bitDepth,
                    channels = channels,
                    durationMs = durationMs,
                    bitrateKbps = bitrateKbps
                )
            }
        } catch (e: IOException) {
            if (isFlacMagic) throw e else return null
        }
    }

    private fun probeMp3(file: File): AudioContainerInfo? {
        if (!file.exists() || file.length() < 32L) return null
        return try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                var audioStart = 0L
                var title = ""
                var artist = ""
                var album = ""
                var genre = ""
                var year = ""

                val id3Head = ByteArray(10)
                if (raf.read(id3Head) >= 10 && id3Head[0] == 'I'.code.toByte() &&
                    id3Head[1] == 'D'.code.toByte() && id3Head[2] == '3'.code.toByte()
                ) {
                    val s0 = id3Head[6].toInt() and 0x7F
                    val s1 = id3Head[7].toInt() and 0x7F
                    val s2 = id3Head[8].toInt() and 0x7F
                    val s3 = id3Head[9].toInt() and 0x7F
                    val id3BodySize = (s0 shl 21) or (s1 shl 14) or (s2 shl 7) or s3
                    audioStart = (10 + id3BodySize).toLong()

                    val tagBytes = ByteArray(minOf(id3BodySize, 65536))
                    val readLen = raf.read(tagBytes)
                    var pos = 0
                    while (pos + 10 <= readLen) {
                        val frameId = String(tagBytes, pos, 4, Charsets.US_ASCII)
                        if (frameId.any { it !in 'A'..'Z' && it !in '0'..'9' }) break
                        val f0 = tagBytes[pos + 4].toInt() and 0xFF
                        val f1 = tagBytes[pos + 5].toInt() and 0xFF
                        val f2 = tagBytes[pos + 6].toInt() and 0xFF
                        val f3 = tagBytes[pos + 7].toInt() and 0xFF
                        val frameLen = (f0 shl 24) or (f1 shl 16) or (f2 shl 8) or f3
                        if (frameLen <= 0 || pos + 10 + frameLen > readLen) break
                        val contentOffset = pos + 10
                        val enc = tagBytes[contentOffset].toInt() and 0xFF
                        val strCharset = when (enc) {
                            1 -> Charsets.UTF_16
                            2 -> Charsets.UTF_16BE
                            3 -> Charsets.UTF_8
                            else -> Charsets.ISO_8859_1
                        }
                        val strBytes = tagBytes.copyOfRange(contentOffset + 1, contentOffset + frameLen)
                        val text = String(strBytes, strCharset).trim('\u0000', ' ')
                        when (frameId) {
                            "TIT2" -> title = text
                            "TPE1" -> artist = text
                            "TALB" -> album = text
                            "TCON" -> genre = text
                            "TYER", "TDRC" -> year = text
                        }
                        pos += 10 + frameLen
                    }
                }

                raf.seek(audioStart)
                val scanBuf = ByteArray(8192)
                val got = raf.read(scanBuf)
                if (got < 4) return null

                var syncIdx = -1
                for (i in 0 until got - 4) {
                    val b0 = scanBuf[i].toInt() and 0xFF
                    val b1 = scanBuf[i + 1].toInt() and 0xFF
                    val b2 = scanBuf[i + 2].toInt() and 0xFF
                    if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                        val version = (b1 ushr 3) and 0x03
                        val layer = (b1 ushr 1) and 0x03
                        val brIdx = (b2 ushr 4) and 0x0F
                        val srIdx = (b2 ushr 2) and 0x03
                        if (version != 1 && layer == 1 && brIdx in 1..14 && srIdx in 0..2) {
                            syncIdx = i
                            break
                        }
                    }
                }
                if (syncIdx < 0) return null

                val b1 = scanBuf[syncIdx + 1].toInt() and 0xFF
                val b2 = scanBuf[syncIdx + 2].toInt() and 0xFF
                val b3 = scanBuf[syncIdx + 3].toInt() and 0xFF
                val version = (b1 ushr 3) and 0x03
                val brIdx = (b2 ushr 4) and 0x0F
                val srIdx = (b2 ushr 2) and 0x03
                val chMode = (b3 ushr 6) and 0x03
                val channels = if (chMode == 3) 1 else 2

                val sampleRate = when (version) {
                    3 -> when (srIdx) { 0 -> 44100; 1 -> 48000; 2 -> 32000; else -> 44100 }
                    2 -> when (srIdx) { 0 -> 22050; 1 -> 24000; 2 -> 16000; else -> 22050 }
                    else -> when (srIdx) { 0 -> 11025; 1 -> 12000; 2 -> 8000; else -> 11025 }
                }
                val bitrateTable = when (version) {
                    3 -> intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
                    else -> intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
                }
                val bitrateKbps = bitrateTable.getOrElse(brIdx) { 128 }.coerceAtLeast(32)

                val xingOffset = syncIdx + 4 + if (version == 3) (if (channels == 1) 17 else 32) else (if (channels == 1) 9 else 17)
                var durationMs = 0L
                if (xingOffset + 12 <= got) {
                    val tag = String(scanBuf, xingOffset, 4, Charsets.US_ASCII)
                    if (tag == "Xing" || tag == "Info") {
                        val flags = (scanBuf[xingOffset + 4].toInt() and 0xFF shl 24) or
                            (scanBuf[xingOffset + 5].toInt() and 0xFF shl 16) or
                            (scanBuf[xingOffset + 6].toInt() and 0xFF shl 8) or
                            (scanBuf[xingOffset + 7].toInt() and 0xFF)
                        if ((flags and 0x01) != 0) {
                            val frames = (scanBuf[xingOffset + 8].toLong() and 0xFFL shl 24) or
                                (scanBuf[xingOffset + 9].toLong() and 0xFFL shl 16) or
                                (scanBuf[xingOffset + 10].toLong() and 0xFFL shl 8) or
                                (scanBuf[xingOffset + 11].toLong() and 0xFFL)
                            val samplesPerFrame = if (version == 3) 1152L else 576L
                            durationMs = (frames * samplesPerFrame * 1000L) / sampleRate
                        }
                    }
                }
                if (durationMs <= 0L && bitrateKbps > 0) {
                    val audioBytes = (file.length() - (audioStart + syncIdx)).coerceAtLeast(0L)
                    durationMs = (audioBytes * 8L) / bitrateKbps
                }

                AudioContainerInfo(
                    format = "MP3",
                    codec = "audio/mpeg",
                    sampleRate = sampleRate,
                    bitDepth = 16,
                    channels = channels,
                    durationMs = durationMs,
                    bitrateKbps = bitrateKbps,
                    title = title,
                    artist = artist,
                    album = album,
                    genre = genre,
                    year = year
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}
