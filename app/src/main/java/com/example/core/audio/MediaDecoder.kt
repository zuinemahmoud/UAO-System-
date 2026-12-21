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

    fun probe(file: File): AudioContainerInfo {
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

        val extractor = MediaExtractor()
        var sampleRate = 44100
        var channels = 2
        var durationMs = 0L
        var mime = "audio/unknown"
        var bitrateKbps = 0
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("audio/")) {
                    mime = trackMime
                    sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
                    channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                    if (format.containsKey(MediaFormat.KEY_DURATION)) durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    if (format.containsKey(MediaFormat.KEY_BIT_RATE)) bitrateKbps = format.getInteger(MediaFormat.KEY_BIT_RATE) / 1000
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
        try {
            retriever.setDataSource(file.absolutePath)
            if (durationMs <= 0L) {
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            }
            if (bitrateKbps <= 0) {
                bitrateKbps = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000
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

        val ext = file.extension.uppercase().ifBlank {
            when {
                mime.contains("mpeg") -> "MP3"
                mime.contains("mp4a") || mime.contains("aac") -> "M4A"
                mime.contains("flac") -> "FLAC"
                mime.contains("ogg") || mime.contains("vorbis") -> "OGG"
                else -> "AUDIO"
            }
        }
        return AudioContainerInfo(
            format = ext,
            codec = mime,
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
        return try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                if (raf.read(magic) < 4) return null
                if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
                    magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
                ) return null
                val blockHead = ByteArray(4)
                if (raf.read(blockHead) < 4) return null
                val blockType = blockHead[0].toInt() and 0x7F
                if (blockType != 0) return null
                val si = ByteArray(34)
                if (raf.read(si) < 34) return null
                // STREAMINFO bytes 10..17 hold SR(20b), Ch-1(3b), Bps-1(5b), TotalSamples(36b)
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
                if (sampleRate <= 0) return null
                val durationMs = if (totalSamples > 0L) (totalSamples * 1000L) / sampleRate else 0L
                val bitrateKbps = if (durationMs > 0L) ((file.length() * 8L) / durationMs).toInt() else 0
                AudioContainerInfo(
                    format = "FLAC",
                    codec = "FLAC $bitDepth-bit Lossless",
                    sampleRate = sampleRate,
                    bitDepth = bitDepth,
                    channels = channels,
                    durationMs = durationMs,
                    bitrateKbps = bitrateKbps
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}
