package com.example.core.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * MP3-to-WAV decoder bridge for UAO's offline audio pipeline.
 * Uses Android's hardware/software MediaCodec MPEG decoder directly (zero external binary requirement)
 * so [EmbeddedComponentRegistry] and [MediaDecoder] always receive a valid [WavCodec.WavHeader].
 */
object Jump3rMp3Decoder {

    fun decodeMp3ToWav(
        sourceFile: File,
        targetWav: File,
        isCancelled: () -> Boolean = { false }
    ): WavCodec.WavHeader {
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            throw IOException("Fichier MP3 introuvable ou vide : ${sourceFile.name}")
        }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val tf = extractor.getTrackFormat(i)
                val mime = tf.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = tf
                    break
                }
            }
            if (trackIndex < 0 || format == null) {
                throw IOException("Aucune piste audio MP3 décodable dans ${sourceFile.name}")
            }
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("MIME manquant dans ${sourceFile.name}")
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            targetWav.parentFile?.mkdirs()
            RandomAccessFile(targetWav, "rw").use { raf ->
                raf.setLength(0L)
                raf.write(ByteArray(44))

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var totalPcmBytes = 0L

                while (!sawOutputEos) {
                    if (isCancelled()) throw InterruptedException("Décodage MP3 annulé")
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val size = extractor.readSampleData(inBuf, 0)
                                if (size < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    sawInputEos = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val chunk = ByteArray(bufferInfo.size)
                                outBuf.get(chunk)
                                raf.write(chunk)
                                totalPcmBytes += chunk.size.toLong()
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                    }
                }

                val headerBytes = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    val byteRate = sampleRate * channels * 2
                    val blockAlign = (channels * 2).toShort()
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt((36L + totalPcmBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(1)
                    putShort(channels.toShort())
                    putInt(sampleRate)
                    putInt(byteRate)
                    putShort(blockAlign)
                    putShort(16)
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(totalPcmBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                }.array()
                raf.seek(0L)
                raf.write(headerBytes)

                val frameCount = totalPcmBytes / (channels * 2L).coerceAtLeast(2L)
                return WavCodec.WavHeader(
                    sampleRate = sampleRate,
                    channels = channels,
                    bitsPerSample = 16,
                    audioFormat = 1,
                    dataOffset = 44L,
                    dataSize = totalPcmBytes,
                    totalFrames = frameCount
                )
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
