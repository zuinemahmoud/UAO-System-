package com.example.core.playback

import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Bounded-RAM real waveform peak extractor and cache for player progress bars.
 * Reads actual RIFF/WAV PCM samples off the main thread in small chunks.
 * Returns `null` when the file is missing or not a directly decodable WAV PCM stream —
 * never fabricates fake animated waveforms.
 */
object WaveformCache {

    private val memoryCache = LruCache<String, FloatArray>(32)

    private fun keyFor(file: File, barCount: Int): String =
        "${file.absolutePath}|${file.length()}|${file.lastModified()}|$barCount"

    fun getCached(filePath: String?, barCount: Int = 72): FloatArray? {
        if (filePath.isNullOrBlank()) return null
        val file = File(filePath)
        if (!file.exists()) return null
        return memoryCache.get(keyFor(file, barCount))
    }

    fun clear() {
        memoryCache.evictAll()
    }

    suspend fun loadPeaks(filePath: String?, barCount: Int = 72): FloatArray? = withContext(Dispatchers.IO) {
        if (filePath.isNullOrBlank()) return@withContext null
        val file = File(filePath)
        if (!file.exists() || !file.isFile || file.length() < 44L) return@withContext null
        val safeBars = barCount.coerceIn(16, 128)
        val key = keyFor(file, safeBars)
        memoryCache.get(key)?.let { return@withContext it }

        val peaks = runCatching { extractWavPeaks(file, safeBars) }.getOrNull()
        if (peaks != null && peaks.isNotEmpty()) {
            memoryCache.put(key, peaks)
        }
        peaks
    }

    private fun extractWavPeaks(file: File, barCount: Int): FloatArray? {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 44L) return null
            val header = ByteArray(12)
            raf.readFully(header)
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") return null

            var channels = 0
            var bitsPerSample = 0
            var audioFormat = 0
            var dataOffset = -1L
            var dataSize = 0L

            var pos = 12L
            val chunkHeader = ByteArray(8)
            while (pos + 8L <= raf.length()) {
                raf.seek(pos)
                raf.readFully(chunkHeader)
                val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val payloadStart = pos + 8L
                if (chunkId == "fmt " && chunkSize >= 16L && payloadStart + 16L <= raf.length()) {
                    val fmt = ByteArray(16)
                    raf.seek(payloadStart)
                    raf.readFully(fmt)
                    val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                    audioFormat = bb.short.toInt() and 0xFFFF
                    channels = bb.short.toInt() and 0xFFFF
                    bb.int // sampleRate
                    bb.int // byteRate
                    bb.short // blockAlign
                    bitsPerSample = bb.short.toInt() and 0xFFFF
                } else if (chunkId == "data") {
                    dataOffset = payloadStart
                    dataSize = minOf(chunkSize, (raf.length() - payloadStart).coerceAtLeast(0L))
                    break
                }
                val padded = chunkSize + (chunkSize and 1L)
                if (padded < 0L || payloadStart + padded <= pos) break
                pos = payloadStart + padded
            }

            if (dataOffset < 0L || dataSize <= 0L || channels <= 0) return null
            if (audioFormat != 1 && audioFormat != 3) return null // PCM or IEEE float only
            val bytesPerSample = bitsPerSample / 8
            if (bytesPerSample !in listOf(2, 3, 4)) return null

            val frameBytes = bytesPerSample * channels
            val totalFrames = dataSize / frameBytes
            if (totalFrames <= 0L) return null

            val framesPerBar = (totalFrames / barCount).coerceAtLeast(1L)
            val peaks = FloatArray(barCount)
            val maxSampleFrames = 96 // sample evenly inside each bar for O(1) bounded memory & speed
            val readBuf = ByteArray(frameBytes)
            var maxOverall = 0.0001f

            for (bar in 0 until barCount) {
                val barStartFrame = bar * framesPerBar
                if (barStartFrame >= totalFrames) break
                val barEndFrame = minOf(totalFrames, barStartFrame + framesPerBar)
                val step = ((barEndFrame - barStartFrame) / maxSampleFrames).coerceAtLeast(1L)
                var barPeak = 0f
                var frame = barStartFrame
                while (frame < barEndFrame) {
                    raf.seek(dataOffset + frame * frameBytes)
                    val read = raf.read(readBuf)
                    if (read < frameBytes) break
                    val sampleAbs = when {
                        audioFormat == 3 && bytesPerSample == 4 -> {
                            val f = ByteBuffer.wrap(readBuf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).float
                            abs(if (f.isFinite()) f else 0f).coerceIn(0f, 1.5f)
                        }
                        bytesPerSample == 2 -> {
                            val s = ByteBuffer.wrap(readBuf, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                            abs(s / 32768f)
                        }
                        bytesPerSample == 3 -> {
                            val b0 = readBuf[0].toInt() and 0xFF
                            val b1 = readBuf[1].toInt() and 0xFF
                            val b2 = readBuf[2].toInt()
                            val v = (b2 shl 16) or (b1 shl 8) or b0
                            abs(v / 8388608f)
                        }
                        else -> {
                            val i = ByteBuffer.wrap(readBuf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            abs(i / 2147483648.0).toFloat()
                        }
                    }
                    if (sampleAbs > barPeak) barPeak = sampleAbs
                    frame += step
                }
                peaks[bar] = barPeak
                if (barPeak > maxOverall) maxOverall = barPeak
            }

            // Normalize 0.08..1.0 so quiet real tracks stay legible
            for (i in peaks.indices) {
                peaks[i] = (peaks[i] / maxOverall).coerceIn(0.06f, 1f)
            }
            return peaks
        }
    }
}
