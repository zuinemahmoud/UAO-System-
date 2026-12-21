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
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

data class LivePlaybackStatus(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val activeTrackName: String = "",
    val sampleRate: Int = 44100,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferSizeFrames: Int = 0,
    val estimatedLatencyMs: Double = 0.0,
    val underrunCount: Int = 0,
    val writeErrors: Int = 0,
    val error: String? = null
)

/**
 * Hardened streaming PCM playback engine (V4.3) routing audio frames through [LiveDspChain]
 * into Android [AudioTrack]:
 * - Session generation ID eliminates race conditions between `stop()` and immediate `playWav()`.
 * - Real `AudioTrack.pause()` / `play()` (no busy-polling idle stream).
 * - Reports TRUE buffer latency (`2 * minBufBytes`), `underrunCount`, and `track.write()` errors.
 * - Throttled [telemetrySequence] (~25 Hz) backed by zero-alloc double-buffer in [dspChain].
 * - Automatic cleanup of temporary decoded WAV files & mutual exclusion callback.
 */
object LiveAudioPlayer {

    val dspChain = LiveDspChain(44100)

    /** Optional hook invoked right before LIVE playback starts to stop any other player (e.g. AbAudioPlayer). */
    @Volatile
    var onPlaybackStarting: (() -> Unit)? = null

    private val _status = MutableStateFlow(LivePlaybackStatus())
    val status: StateFlow<LivePlaybackStatus> = _status.asStateFlow()

    private val _telemetrySequence = MutableStateFlow(0L)
    val telemetrySequence: StateFlow<Long> = _telemetrySequence.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveAudioTelemetry())
    val telemetry: StateFlow<LiveAudioTelemetry> = _telemetry.asStateFlow()

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private val sessionCounter = AtomicLong(0L)
    private val paused = AtomicBoolean(false)
    private val seekRequestMs = AtomicLong(-1L)
    private var activeTempFile: File? = null
    private var activeTrack: AudioTrack? = null

    fun updateParams(params: LiveDspParams) {
        dspChain.updateParams(params)
    }

    fun togglePause() {
        val next = !paused.get()
        paused.set(next)
        val t = activeTrack
        if (t != null) {
            runCatching { if (next) t.pause() else t.play() }
        }
        _status.value = _status.value.copy(isPlaying = !next, isPaused = next)
    }

    fun seekToMs(ms: Long) {
        seekRequestMs.set(ms.coerceAtLeast(0L))
    }

    fun stop() {
        sessionCounter.incrementAndGet()
        playJob?.cancel()
        playJob = null
        paused.set(false)
        seekRequestMs.set(-1L)
        activeTrack = null
        cleanupActiveTemp()
        _status.value = _status.value.copy(isPlaying = false, isPaused = false, positionMs = 0L)
    }

    private fun cleanupActiveTemp() {
        val f = activeTempFile
        activeTempFile = null
        if (f != null && f.exists()) {
            runCatching { f.delete() }
        }
    }

    /**
     * Plays [wavFile] through [LiveDspChain]. If [deleteTempOnFinish] is true,
     * [wavFile] is safely deleted once playback stops or completes.
     */
    fun playWav(
        wavFile: File,
        displayName: String = wavFile.name,
        deleteTempOnFinish: Boolean = false
    ) {
        stop()
        onPlaybackStarting?.invoke()
        if (!wavFile.exists() || !WavCodec.isWavFile(wavFile)) {
            if (deleteTempOnFinish) runCatching { wavFile.delete() }
            _status.value = LivePlaybackStatus(error = "LIVE Player streams PCM WAV directly.")
            return
        }

        val mySession = sessionCounter.incrementAndGet()
        if (deleteTempOnFinish) activeTempFile = wavFile
        paused.set(false)
        seekRequestMs.set(-1L)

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
                val actualBufBytes = minBufBytes * 2
                val actualBufFrames = actualBufBytes / (chOut * 2)
                val chunkFrames = min(1024, max(256, minBufBytes / (chOut * 2)))
                val estLatMs = (actualBufFrames.toDouble() / sr.toDouble()) * 1000.0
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
                    .setBufferSizeInBytes(actualBufBytes)
                    .build()

                if (sessionCounter.get() != mySession) return@launch
                activeTrack = track
                track.play()

                _status.value = LivePlaybackStatus(
                    isPlaying = true,
                    isPaused = false,
                    activeTrackName = displayName,
                    sampleRate = sr,
                    durationMs = durMs,
                    bufferSizeFrames = actualBufFrames,
                    estimatedLatencyMs = estLatMs
                )

                val rawBuf = ByteArray(chunkFrames * header.blockAlign)
                val doubleBuf = DoubleArray(chunkFrames * header.channels)
                val floatStereo = FloatArray(chunkFrames * 2)
                val pcmOut = ShortArray(chunkFrames * 2)
                var framePos = 0L
                var writeErrors = 0
                var lastUiPushNs = 0L

                RandomAccessFile(wavFile, "r").use { raf ->
                    while (isActive && sessionCounter.get() == mySession && framePos < header.totalFrames) {
                        val seekReq = seekRequestMs.getAndSet(-1L)
                        if (seekReq >= 0L) {
                            framePos = ((seekReq * sr.toLong()) / 1000L).coerceIn(0L, max(0L, header.totalFrames - 1L))
                            dspChain.reset()
                        }
                        if (paused.get()) {
                            delay(50)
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

                        // True zero-allocation DSP processing + double-buffered telemetry
                        val nowNs = System.nanoTime()
                        val shouldEmitUi = (nowNs - lastUiPushNs) >= 40_000_000L // ~25 Hz max UI update
                        dspChain.processInterleaved(floatStereo, got, channels = 2, publishTelemetry = shouldEmitUi)

                        val sampleCount = got * 2
                        for (i in 0 until sampleCount) {
                            val s = floatStereo[i].coerceIn(-1f, 1f)
                            pcmOut[i] = (if (s < 0f) s * 32768f else s * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                        }
                        val written = track.write(pcmOut, 0, sampleCount)
                        if (written < 0) {
                            writeErrors++
                        }
                        framePos += got

                        if (shouldEmitUi && sessionCounter.get() == mySession) {
                            lastUiPushNs = nowNs
                            val tSnap = dspChain.latestTelemetry
                            _telemetry.value = tSnap
                            _telemetrySequence.value = tSnap.sequence
                            val posMs = (framePos * 1000L) / sr.toLong()
                            val underruns = runCatching { track.underrunCount }.getOrDefault(0)
                            _status.value = _status.value.copy(
                                positionMs = posMs,
                                underrunCount = underruns,
                                writeErrors = writeErrors
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Clean stop requested
            } catch (e: Exception) {
                if (sessionCounter.get() == mySession) {
                    _status.value = _status.value.copy(
                        isPlaying = false,
                        isPaused = false,
                        error = e.message ?: "LIVE playback error"
                    )
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.release() }
                if (sessionCounter.get() == mySession) {
                    cleanupActiveTemp()
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false)
                } else if (deleteTempOnFinish && activeTempFile === wavFile) {
                    cleanupActiveTemp()
                }
            }
        }
    }
}
