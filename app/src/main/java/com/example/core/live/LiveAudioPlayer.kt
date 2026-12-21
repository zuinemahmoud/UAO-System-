package com.example.core.live

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioEditorEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

data class LivePlaybackStatus(
    val isPlaying: Boolean = false,
    val activeTrackName: String = "",
    val sampleRate: Int = 44100,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferSizeFrames: Int = 0,
    val estimatedLatencyMs: Double = 0.0,
    val error: String? = null
)

/**
 * Real streaming PCM playback engine routing audio frames through [LiveDspChain]
 * into Android [AudioTrack] — zero full-file RAM loading.
 */
object LiveAudioPlayer {

    val dspChain = LiveDspChain(44100)

    private val _status = MutableStateFlow(LivePlaybackStatus())
    val status: StateFlow<LivePlaybackStatus> = _status.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveAudioTelemetry())
    val telemetry: StateFlow<LiveAudioTelemetry> = _telemetry.asStateFlow()

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private val paused = AtomicBoolean(false)

    fun updateParams(params: LiveDspParams) {
        dspChain.updateParams(params)
    }

    fun togglePause() {
        val next = !paused.get()
        paused.set(next)
        _status.value = _status.value.copy(isPlaying = !next)
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        paused.set(false)
        _status.value = _status.value.copy(isPlaying = false, positionMs = 0L)
    }

    fun playWav(wavFile: File, displayName: String = wavFile.name) {
        stop()
        if (!wavFile.exists() || !WavCodec.isWavFile(wavFile)) {
            _status.value = LivePlaybackStatus(error = "LIVE Player currently streams PCM WAV directly (convert/decode non-WAV first).")
            return
        }

        paused.set(false)
        playJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val header = WavCodec.readHeader(wavFile)
                val sr = header.sampleRate.coerceIn(8000, 96000)
                val chOut = 2
                dspChain.setSampleRate(sr)

                val minBufBytes = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)
                val bufFrames = minBufBytes / (chOut * 2)
                val chunkFrames = min(1024, max(256, bufFrames))
                val estLatMs = (bufFrames.toDouble() / sr.toDouble()) * 1000.0
                val durMs = (header.totalFrames * 1000L) / sr.toLong()

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(minBufBytes * 2)
                    .build()

                track.play()
                _status.value = LivePlaybackStatus(
                    isPlaying = true,
                    activeTrackName = displayName,
                    sampleRate = sr,
                    durationMs = durMs,
                    bufferSizeFrames = bufFrames,
                    estimatedLatencyMs = estLatMs
                )

                val rawBuf = ByteArray(chunkFrames * header.blockAlign)
                val doubleBuf = DoubleArray(chunkFrames * header.channels)
                val floatStereo = FloatArray(chunkFrames * 2)
                val pcmOut = ShortArray(chunkFrames * 2)
                var framePos = 0L

                RandomAccessFile(wavFile, "r").use { raf ->
                    while (isActive && framePos < header.totalFrames) {
                        if (paused.get()) {
                            delay(40)
                            continue
                        }
                        val got = AudioEditorEngine.decodeFrameChunk(raf, header, framePos, chunkFrames, rawBuf, doubleBuf)
                        if (got <= 0) break

                        val srcCh = header.channels
                        for (f in 0 until got) {
                            val l = doubleBuf[f * srcCh].toFloat()
                            val r = if (srcCh >= 2) doubleBuf[f * srcCh + 1].toFloat() else l
                            floatStereo[f * 2] = l
                            floatStereo[f * 2 + 1] = r
                        }

                        // Real zero-allocation DSP processing
                        dspChain.processInterleaved(floatStereo, got, channels = 2, publishTelemetry = true)
                        _telemetry.value = dspChain.latestTelemetry

                        val sampleCount = got * 2
                        for (i in 0 until sampleCount) {
                            pcmOut[i] = (floatStereo[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                        }
                        track.write(pcmOut, 0, sampleCount)
                        framePos += got

                        val posMs = (framePos * 1000L) / sr.toLong()
                        if ((framePos / chunkFrames) % 4L == 0L) {
                            _status.value = _status.value.copy(positionMs = posMs)
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Clean stop requested
            } catch (e: Exception) {
                _status.value = _status.value.copy(isPlaying = false, error = e.message ?: "LIVE playback error")
            } finally {
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.release() }
                _status.value = _status.value.copy(isPlaying = false)
            }
        }
    }
}
