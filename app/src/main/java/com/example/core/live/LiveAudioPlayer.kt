package com.example.core.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import com.example.core.audio.MediaDecoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioEditorEngine
import com.example.core.playback.UaoPlaybackService
import com.example.core.runtime.UaoErrorLogStore
import io.github.jaredmdobson.concentus.OpusDecoder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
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
    val bufferLoadPct: Float = 0f,
    val dspBlockTimeMs: Double = 0.0,
    val underrunCount: Int = 0,
    val writeErrors: Int = 0,
    val streamingMode: String = "WAV",
    val error: String? = null
)

/**
 * Pure helper computing real-time audio buffer load percentage from measured DSP
 * block processing duration versus the block's real-time playback deadline.
 */
fun computeAudioBufferLoadPct(
    dspDurationNs: Long,
    framesProcessed: Int,
    sampleRate: Int
): Float {
    if (dspDurationNs <= 0L || framesProcessed <= 0 || sampleRate <= 0) return 0f
    val budgetNs = (framesProcessed.toDouble() / sampleRate.toDouble()) * 1_000_000_000.0
    if (budgetNs <= 0.0) return 0f
    return ((dspDurationNs.toDouble() / budgetNs) * 100.0).toFloat().coerceIn(0f, 150f)
}

/**
 * Hardened streaming PCM playback engine (V5.1) routing audio frames through [LiveDspChain]
 * into Android [AudioTrack]:
 * - Plays WAV files directly via block RandomAccessFile streaming.
 * - Streams MP3, AAC/M4A, FLAC, and OGG incrementally via Android [MediaExtractor] + [MediaCodec]
 *   directly into [LiveDspChain] -> [AudioTrack] (zero temporary WAV files on disk).
 * - Streams `.opus` OggOpus files incrementally via Concentus [OpusDecoder] in constant RAM.
 * - Syncs transport state & lockscreen controls with [UaoPlaybackService] (`MediaSession`).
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

    private val _liveParams = MutableStateFlow(dspChain.getParams())
    val liveParams: StateFlow<LiveDspParams> = _liveParams.asStateFlow()

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private val sessionCounter = AtomicLong(0L)
    private val paused = AtomicBoolean(false)
    private val seekRequestMs = AtomicLong(-1L)
    private var activeTempFile: File? = null
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var appContextRef: Context? = null
    @Volatile
    private var isDucked: Boolean = false
    @Volatile
    private var resumeAfterTransientLoss: Boolean = false
    private var focusRequest: AudioFocusRequest? = null
    @Volatile
    private var noisyReceiverRegistered: Boolean = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pauseForAudioInterruption()
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                isDucked = false
                resumeAfterTransientLoss = false
                stop()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeAfterTransientLoss = _status.value.isPlaying && !paused.get()
                pauseForAudioInterruption()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                runCatching { activeTrack?.setVolume(0.30f) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                isDucked = false
                runCatching { activeTrack?.setVolume(1.0f) }
                if (resumeAfterTransientLoss && paused.get()) {
                    resumeAfterTransientLoss = false
                    togglePause()
                }
            }
        }
    }

    private fun pauseForAudioInterruption() {
        if (_status.value.isPlaying && !paused.get()) {
            paused.set(true)
            runCatching { activeTrack?.pause() }
            val cur = _status.value.copy(isPlaying = false, isPaused = true)
            _status.value = cur
            UaoPlaybackService.syncPlayback(
                appContextRef, cur.activeTrackName, false, true, cur.positionMs, cur.durationMs, isLiveEngine = true
            )
        }
    }

    private fun requestFocusAndNoisy(): Boolean {
        val ctx = appContextRef ?: return true
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(focusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted && !noisyReceiverRegistered) {
            runCatching {
                ctx.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                noisyReceiverRegistered = true
            }
        }
        return granted
    }

    private fun abandonFocusAndNoisy() {
        val ctx = appContextRef
        isDucked = false
        resumeAfterTransientLoss = false
        val am = ctx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                runCatching { am.abandonAudioFocus(focusChangeListener) }
            }
        }
        if (ctx != null && noisyReceiverRegistered) {
            runCatching { ctx.unregisterReceiver(noisyReceiver) }
            noisyReceiverRegistered = false
        }
    }

    fun publishExternalTelemetry(snap: LiveAudioTelemetry) {
        _telemetry.value = snap
        _telemetrySequence.value = snap.sequence
    }

    fun updateParams(params: LiveDspParams) {
        dspChain.updateParams(params)
        _liveParams.value = params
    }

    fun togglePause() {
        val next = !paused.get()
        if (!next) {
            if (!requestFocusAndNoisy()) {
                val msg = "Focus audio refusé par le système"
                UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", msg)
                _status.value = _status.value.copy(error = msg)
                return
            }
        }
        paused.set(next)
        val t = activeTrack
        if (t != null) {
            runCatching { if (next) t.pause() else t.play() }
        }
        val cur = _status.value.copy(isPlaying = !next, isPaused = next, error = if (!next) null else _status.value.error)
        _status.value = cur
        UaoPlaybackService.syncPlayback(
            appContextRef, cur.activeTrackName, cur.isPlaying, cur.isPaused, cur.positionMs, cur.durationMs, isLiveEngine = true
        )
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
        abandonFocusAndNoisy()
        cleanupActiveTemp()
        val cur = _status.value.copy(
            isPlaying = false,
            isPaused = false,
            positionMs = 0L,
            bufferLoadPct = 0f,
            dspBlockTimeMs = 0.0
        )
        _status.value = cur
        UaoPlaybackService.syncPlayback(
            appContextRef, cur.activeTrackName, isPlaying = false, isPaused = false, positionMs = 0L, durationMs = 0L, isLiveEngine = true
        )
    }

    private fun cleanupActiveTemp() {
        val f = activeTempFile
        activeTempFile = null
        if (f != null && f.exists()) {
            runCatching { f.delete() }
        }
    }

    /**
     * Streams any supported audio file (WAV, MP3, AAC/M4A, FLAC, OGG, OPUS) directly through [LiveDspChain]
     * without decoding an intermediate temp WAV file on disk.
     */
    fun playFile(
        file: File,
        displayName: String = file.name,
        context: Context? = null
    ) {
        if (context != null) appContextRef = context.applicationContext
        if (!file.exists()) {
            _status.value = LivePlaybackStatus(error = "Audio file not found: ${file.name}")
            return
        }
        if (WavCodec.isWavFile(file)) {
            playWav(file, displayName, deleteTempOnFinish = false, context = context)
            return
        }
        if (OggOpusEncoder.probeOggOpus(file) != null) {
            playOggOpusStream(file, displayName)
            return
        }
        playMediaCodecStream(file, displayName)
    }

    fun playWav(
        wavFile: File,
        displayName: String = wavFile.name,
        deleteTempOnFinish: Boolean = false,
        context: Context? = null
    ) {
        if (context != null) appContextRef = context.applicationContext
        stop()
        onPlaybackStarting?.invoke()
        if (!wavFile.exists() || !WavCodec.isWavFile(wavFile)) {
            if (deleteTempOnFinish) runCatching { wavFile.delete() }
            _status.value = LivePlaybackStatus(error = "LIVE Player requires a valid PCM WAV.")
            return
        }

        if (!requestFocusAndNoisy()) {
            val msg = "Focus audio refusé par le système"
            UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", "$msg ($displayName)")
            _status.value = LivePlaybackStatus(error = msg)
            return
        }

        val mySession = sessionCounter.incrementAndGet()
        if (deleteTempOnFinish) activeTempFile = wavFile
        paused.set(false)
        seekRequestMs.set(-1L)

        playJob = scope.launch {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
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
                val actualBufBytes = (minBufBytes * 4).coerceAtMost(196_608)
                val actualBufFrames = actualBufBytes / (chOut * 2)
                val chunkFrames = min(1024, max(256, minBufBytes / (chOut * 2)))
                val estLatMs = (actualBufFrames.toDouble() / sr.toDouble()) * 1000.0
                val durMs = (header.totalFrames * 1000L) / sr.toLong()

                track = createStereoTrack(sr, actualBufBytes)
                if (sessionCounter.get() != mySession) return@launch
                activeTrack = track
                if (isDucked) runCatching { track.setVolume(0.30f) }
                track.play()

                _status.value = LivePlaybackStatus(
                    isPlaying = true,
                    isPaused = false,
                    activeTrackName = displayName,
                    sampleRate = sr,
                    durationMs = durMs,
                    bufferSizeFrames = actualBufFrames,
                    estimatedLatencyMs = estLatMs,
                    streamingMode = "WAV-Direct"
                )
                UaoPlaybackService.syncPlayback(appContextRef, displayName, true, false, 0L, durMs, isLiveEngine = true)

                val rawBuf = ByteArray(chunkFrames * header.blockAlign)
                val doubleBuf = DoubleArray(chunkFrames * header.channels)
                val floatStereo = FloatArray(chunkFrames * 2)
                val pcmOut = ShortArray(chunkFrames * 2)
                var framePos = 0L
                var writeErrors = 0
                var lastUiPushNs = 0L
                var fadeInRemaining = 192 // ~4ms anti-click fade-in ramp
                val fadeInTotal = 192

                RandomAccessFile(wavFile, "r").use { raf ->
                    while (isActive && sessionCounter.get() == mySession && framePos < header.totalFrames) {
                        val seekReq = seekRequestMs.getAndSet(-1L)
                        if (seekReq >= 0L) {
                            framePos = ((seekReq * sr.toLong()) / 1000L).coerceIn(0L, max(0L, header.totalFrames - 1L))
                            dspChain.reset()
                            fadeInRemaining = fadeInTotal
                        }
                        if (paused.get()) {
                            fadeInRemaining = fadeInTotal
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

                        val nowNs = System.nanoTime()
                        val shouldEmitUi = (nowNs - lastUiPushNs) >= 40_000_000L
                        val dspStartNs = System.nanoTime()
                        dspChain.processInterleaved(floatStereo, got, channels = 2, publishTelemetry = shouldEmitUi)
                        val dspElapsedNs = (System.nanoTime() - dspStartNs).coerceAtLeast(0L)

                        val sampleCount = got * 2
                        for (f in 0 until got) {
                            val ramp = if (fadeInRemaining > 0) {
                                val r = (fadeInTotal - fadeInRemaining + 1).toFloat() / fadeInTotal.toFloat()
                                fadeInRemaining--
                                r
                            } else 1f
                            val sl = (floatStereo[f * 2] * ramp).coerceIn(-1f, 1f)
                            val srVal = (floatStereo[f * 2 + 1] * ramp).coerceIn(-1f, 1f)
                            pcmOut[f * 2] = (if (sl < 0f) sl * 32768f else sl * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                            pcmOut[f * 2 + 1] = (if (srVal < 0f) srVal * 32768f else srVal * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                        }
                        val written = track.write(pcmOut, 0, sampleCount)
                        if (written < 0) {
                            writeErrors++
                            if (writeErrors >= 10) break
                        }
                        framePos += got

                        if (shouldEmitUi && sessionCounter.get() == mySession) {
                            lastUiPushNs = nowNs
                            publishExternalTelemetry(dspChain.latestTelemetry)
                            val posMs = (framePos * 1000L) / sr.toLong()
                            val underruns = runCatching { track.underrunCount }.getOrDefault(0)
                            val loadPct = computeAudioBufferLoadPct(dspElapsedNs, got, sr)
                            _status.value = _status.value.copy(
                                positionMs = posMs,
                                bufferLoadPct = loadPct,
                                dspBlockTimeMs = dspElapsedNs / 1_000_000.0,
                                underrunCount = underruns,
                                writeErrors = writeErrors
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                if (sessionCounter.get() == mySession) {
                    val msg = e.message ?: "LIVE playback error"
                    UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", "playWav failed ($displayName): $msg", e)
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false, error = msg)
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.release() }
                if (sessionCounter.get() == mySession) {
                    abandonFocusAndNoisy()
                    cleanupActiveTemp()
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false)
                    UaoPlaybackService.syncPlayback(appContextRef, displayName, false, false, 0L, 0L, isLiveEngine = true)
                } else if (deleteTempOnFinish && activeTempFile === wavFile) {
                    cleanupActiveTemp()
                }
            }
        }
    }

    private fun playMediaCodecStream(file: File, displayName: String) {
        stop()
        onPlaybackStarting?.invoke()
        if (!requestFocusAndNoisy()) {
            val msg = "Focus audio refusé par le système"
            UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", "$msg ($displayName)")
            _status.value = LivePlaybackStatus(error = msg)
            return
        }
        val mySession = sessionCounter.incrementAndGet()
        paused.set(false)
        seekRequestMs.set(-1L)

        playJob = scope.launch {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            var track: AudioTrack? = null
            try {
                val probe = MediaDecoder.probe(file)
                extractor.setDataSource(file.absolutePath)
                var trackIdx = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val tf = extractor.getTrackFormat(i)
                    val m = tf.getString(MediaFormat.KEY_MIME) ?: continue
                    if (m.startsWith("audio/")) {
                        trackIdx = i
                        format = tf
                        break
                    }
                }
                if (trackIdx < 0 || format == null) throw IllegalStateException("No audio track in ${file.name}")
                extractor.selectTrack(trackIdx)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IllegalStateException("Missing audio MIME")
                var sr = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else probe.sampleRate
                var srcCh = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2) else 2
                val durMs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000L else probe.durationMs

                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(format, null, null, 0)
                codec.start()

                fun initAudioTrackFor(sampleRate: Int): AudioTrack {
                    val safeSr = sampleRate.coerceIn(8000, 96000)
                    dspChain.setSampleRate(safeSr)
                    val minBuf = AudioTrack.getMinBufferSize(safeSr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
                    val bufBytes = (minBuf * 4).coerceAtMost(196_608)
                    val bufFrames = bufBytes / 4
                    val estLat = (bufFrames.toDouble() / safeSr.toDouble()) * 1000.0
                    val tr = createStereoTrack(safeSr, bufBytes)
                    if (isDucked) runCatching { tr.setVolume(0.30f) }
                    tr.play()
                    activeTrack = tr
                    _status.value = LivePlaybackStatus(
                        isPlaying = true,
                        isPaused = false,
                        activeTrackName = displayName,
                        sampleRate = safeSr,
                        durationMs = durMs,
                        bufferSizeFrames = bufFrames,
                        estimatedLatencyMs = estLat,
                        streamingMode = "MediaCodec-Direct"
                    )
                    UaoPlaybackService.syncPlayback(appContextRef, displayName, true, false, 0L, durMs, isLiveEngine = true)
                    return tr
                }

                track = initAudioTrackFor(sr)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var floatScratch = FloatArray(4096)
                var pcmScratch = ShortArray(4096)
                var writeErrors = 0
                var lastUiPushNs = 0L
                var stalledIterations = 0
                var fadeInRemaining = 192
                val fadeInTotal = 192

                while (isActive && sessionCounter.get() == mySession && !outputDone) {
                    val seekReq = seekRequestMs.getAndSet(-1L)
                    if (seekReq >= 0L) {
                        extractor.seekTo(seekReq * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        codec.flush()
                        dspChain.reset()
                        inputDone = false
                        stalledIterations = 0
                        fadeInRemaining = fadeInTotal
                    }
                    if (paused.get()) {
                        fadeInRemaining = fadeInTotal
                        delay(40)
                        continue
                    }
                    var progressed = false
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(8_000)
                        if (inIdx >= 0) {
                            progressed = true
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val size = extractor.readSampleData(inBuf, 0)
                                if (size < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            } else {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 8_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            progressed = true
                            val outFmt = codec.outputFormat
                            val newSr = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            srcCh = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                            if (newSr != sr) {
                                sr = newSr
                                runCatching { track?.pause(); track?.flush(); track?.release() }
                                track = initAudioTrackFor(sr)
                                fadeInRemaining = fadeInTotal
                            }
                        }
                        outIdx >= 0 -> {
                            progressed = true
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val shortCount = sb.remaining()
                                    val frames = shortCount / srcCh
                                    if (frames > 0) {
                                        val stereoSamples = frames * 2
                                        if (floatScratch.size < stereoSamples) floatScratch = FloatArray(stereoSamples)
                                        if (pcmScratch.size < stereoSamples) pcmScratch = ShortArray(stereoSamples)
                                        if (srcCh == 2) {
                                            for (i in 0 until stereoSamples) {
                                                floatScratch[i] = sb.get(i) / 32768f
                                            }
                                        } else {
                                            for (f in 0 until frames) {
                                                val v = sb.get(f) / 32768f
                                                floatScratch[f * 2] = v
                                                floatScratch[f * 2 + 1] = v
                                            }
                                        }
                                        val nowNs = System.nanoTime()
                                        val emitUi = (nowNs - lastUiPushNs) >= 40_000_000L
                                        val dspStartNs = System.nanoTime()
                                        dspChain.processInterleaved(floatScratch, frames, channels = 2, publishTelemetry = emitUi)
                                        val dspElapsedNs = (System.nanoTime() - dspStartNs).coerceAtLeast(0L)
                                        for (f in 0 until frames) {
                                            val ramp = if (fadeInRemaining > 0) {
                                                val r = (fadeInTotal - fadeInRemaining + 1).toFloat() / fadeInTotal.toFloat()
                                                fadeInRemaining--
                                                r
                                            } else 1f
                                            val sl = (floatScratch[f * 2] * ramp).coerceIn(-1f, 1f)
                                            val srVal = (floatScratch[f * 2 + 1] * ramp).coerceIn(-1f, 1f)
                                            pcmScratch[f * 2] = (if (sl < 0f) sl * 32768f else sl * 32767f)
                                                .toInt().coerceIn(-32768, 32767).toShort()
                                            pcmScratch[f * 2 + 1] = (if (srVal < 0f) srVal * 32768f else srVal * 32767f)
                                                .toInt().coerceIn(-32768, 32767).toShort()
                                        }
                                        val written = track?.write(pcmScratch, 0, stereoSamples) ?: -1
                                        if (written < 0) {
                                            writeErrors++
                                            if (writeErrors >= 10) outputDone = true
                                        }
                                        if (emitUi && sessionCounter.get() == mySession) {
                                            lastUiPushNs = nowNs
                                            publishExternalTelemetry(dspChain.latestTelemetry)
                                            val underruns = runCatching { track?.underrunCount ?: 0 }.getOrDefault(0)
                                            val loadPct = computeAudioBufferLoadPct(dspElapsedNs, frames, sr)
                                            _status.value = _status.value.copy(
                                                positionMs = (info.presentationTimeUs / 1000L).coerceAtLeast(0L),
                                                bufferLoadPct = loadPct,
                                                dspBlockTimeMs = dspElapsedNs / 1_000_000.0,
                                                underrunCount = underruns,
                                                writeErrors = writeErrors
                                            )
                                        }
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                        }
                    }
                    if (progressed) {
                        stalledIterations = 0
                    } else {
                        stalledIterations++
                        if (stalledIterations > 400) {
                            throw IllegalStateException("Décodeur audio bloqué — arrêt sécurisé.")
                        }
                    }
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                if (sessionCounter.get() == mySession) {
                    val msg = e.message ?: "MediaCodec stream error"
                    UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", "MediaCodec failed ($displayName): $msg", e)
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false, error = msg)
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor.release() }
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.release() }
                if (sessionCounter.get() == mySession) {
                    abandonFocusAndNoisy()
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false)
                    UaoPlaybackService.syncPlayback(appContextRef, displayName, false, false, 0L, 0L, isLiveEngine = true)
                }
            }
        }
    }

    private fun playOggOpusStream(file: File, displayName: String) {
        stop()
        onPlaybackStarting?.invoke()
        if (!requestFocusAndNoisy()) {
            val msg = "Focus audio refusé par le système"
            UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", "$msg ($displayName)")
            _status.value = LivePlaybackStatus(error = msg)
            return
        }
        val mySession = sessionCounter.incrementAndGet()
        paused.set(false)
        seekRequestMs.set(-1L)

        playJob = scope.launch {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            var track: AudioTrack? = null
            try {
                val info = OggOpusEncoder.probeOggOpus(file) ?: throw IllegalStateException("Invalid OggOpus stream")
                val sr = 48000
                dspChain.setSampleRate(sr)
                val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
                val bufBytes = (minBuf * 4).coerceAtMost(196_608)
                val bufFrames = bufBytes / 4
                track = createStereoTrack(sr, bufBytes)
                activeTrack = track
                if (isDucked) runCatching { track.setVolume(0.30f) }
                track.play()

                _status.value = LivePlaybackStatus(
                    isPlaying = true,
                    isPaused = false,
                    activeTrackName = displayName,
                    sampleRate = sr,
                    durationMs = info.durationMs,
                    bufferSizeFrames = bufFrames,
                    estimatedLatencyMs = (bufFrames.toDouble() / sr) * 1000.0,
                    streamingMode = "Concentus-Direct"
                )
                UaoPlaybackService.syncPlayback(appContextRef, displayName, true, false, 0L, info.durationMs, isLiveEngine = true)

                val pending = ByteArrayOutputStream(4096)
                val segTable = ByteArray(255)
                val pageHdr = ByteArray(27)
                val pktPayload = ByteArray(65536)
                var channels = 2
                var preSkip = 0
                var decoder: OpusDecoder? = null
                val pcmShort = ShortArray(5760 * 2)
                val floatStereo = FloatArray(5760 * 2)
                val pcmOut = ShortArray(5760 * 2)
                var playedFrames = 0L
                var skipTargetFrames = 0L
                var lastUiPushNs = 0L
                var writeErrors = 0
                val fadeInTotal = 192
                var fadeInRemaining = fadeInTotal

                RandomAccessFile(file, "r").use { raf ->
                    val fileLen = raf.length()
                    while (isActive && sessionCounter.get() == mySession) {
                        val seekReq = seekRequestMs.getAndSet(-1L)
                        if (seekReq >= 0L) {
                            skipTargetFrames = ((seekReq * sr.toLong()) / 1000L).coerceAtLeast(0L)
                            raf.seek(0L)
                            pending.reset()
                            decoder = null
                            preSkip = 0
                            playedFrames = 0L
                            dspChain.reset()
                            fadeInRemaining = fadeInTotal
                        }
                        if (paused.get()) {
                            fadeInRemaining = fadeInTotal
                            delay(40)
                            continue
                        }
                        val pageStart = raf.filePointer
                        if (pageStart + 27L > fileLen) break
                        raf.readFully(pageHdr)
                        if (pageHdr[0] != 'O'.code.toByte() || pageHdr[1] != 'g'.code.toByte() ||
                            pageHdr[2] != 'g'.code.toByte() || pageHdr[3] != 'S'.code.toByte()
                        ) {
                            raf.seek(pageStart + 1L)
                            continue
                        }
                        val segCount = pageHdr[26].toInt() and 0xFF
                        if (raf.filePointer + segCount > fileLen) break
                        if (segCount > 0) raf.readFully(segTable, 0, segCount)

                        for (s in 0 until segCount) {
                            if (!isActive || sessionCounter.get() != mySession) break
                            val segLen = segTable[s].toInt() and 0xFF
                            if (raf.filePointer + segLen > fileLen) break
                            if (segLen > 0) {
                                raf.readFully(pktPayload, 0, segLen)
                                pending.write(pktPayload, 0, segLen)
                            }
                            if (segLen < 255) {
                                val pkt = pending.toByteArray()
                                pending.reset()
                                while (paused.get() && isActive && sessionCounter.get() == mySession) {
                                    fadeInRemaining = fadeInTotal
                                    delay(40)
                                }
                                if (pkt.size >= 19 && pkt[0] == 'O'.code.toByte() && pkt[4] == 'H'.code.toByte()) {
                                    channels = (pkt[9].toInt() and 0xFF).coerceIn(1, 2)
                                    preSkip = ((pkt[10].toInt() and 0xFF) or ((pkt[11].toInt() and 0xFF) shl 8)).coerceAtLeast(0)
                                    decoder = OpusDecoder(sr, channels)
                                } else if (pkt.size >= 8 && pkt[0] == 'O'.code.toByte() && pkt[4] == 'T'.code.toByte()) {
                                    // tags
                                } else {
                                    val dec = decoder ?: continue
                                    val decoded = dec.decode(pkt, 0, pkt.size, pcmShort, 0, 5760, false)
                                    if (decoded > 0) {
                                        val skip = min(preSkip, decoded)
                                        preSkip -= skip
                                        val usable = decoded - skip
                                        if (usable > 0) {
                                            if (playedFrames + usable <= skipTargetFrames) {
                                                playedFrames += usable
                                                continue
                                            }
                                            if (channels == 2) {
                                                for (i in 0 until usable * 2) {
                                                    floatStereo[i] = pcmShort[skip * 2 + i] / 32768f
                                                }
                                            } else {
                                                for (f in 0 until usable) {
                                                    val v = pcmShort[skip + f] / 32768f
                                                    floatStereo[f * 2] = v
                                                    floatStereo[f * 2 + 1] = v
                                                }
                                            }
                                            val nowNs = System.nanoTime()
                                            val emitUi = (nowNs - lastUiPushNs) >= 40_000_000L
                                            val dspStartNs = System.nanoTime()
                                            dspChain.processInterleaved(floatStereo, usable, channels = 2, publishTelemetry = emitUi)
                                            val dspElapsedNs = (System.nanoTime() - dspStartNs).coerceAtLeast(0L)
                                            for (f in 0 until usable) {
                                                val ramp = if (fadeInRemaining > 0) {
                                                    val r = (fadeInTotal - fadeInRemaining + 1).toFloat() / fadeInTotal.toFloat()
                                                    fadeInRemaining--
                                                    r
                                                } else 1f
                                                val sl = (floatStereo[f * 2] * ramp).coerceIn(-1f, 1f)
                                                val srVal = (floatStereo[f * 2 + 1] * ramp).coerceIn(-1f, 1f)
                                                pcmOut[f * 2] = (if (sl < 0f) sl * 32768f else sl * 32767f)
                                                    .toInt().coerceIn(-32768, 32767).toShort()
                                                pcmOut[f * 2 + 1] = (if (srVal < 0f) srVal * 32768f else srVal * 32767f)
                                                    .toInt().coerceIn(-32768, 32767).toShort()
                                            }
                                            val written = track.write(pcmOut, 0, usable * 2)
                                            if (written < 0) {
                                                writeErrors++
                                                if (writeErrors >= 10) break
                                            }
                                            playedFrames += usable
                                            if (emitUi) {
                                                lastUiPushNs = nowNs
                                                publishExternalTelemetry(dspChain.latestTelemetry)
                                                val underruns = runCatching { track.underrunCount }.getOrDefault(0)
                                                val loadPct = computeAudioBufferLoadPct(dspElapsedNs, usable, sr)
                                                _status.value = _status.value.copy(
                                                    positionMs = (playedFrames * 1000L) / sr,
                                                    bufferLoadPct = loadPct,
                                                    dspBlockTimeMs = dspElapsedNs / 1_000_000.0,
                                                    underrunCount = underruns,
                                                    writeErrors = writeErrors
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                if (sessionCounter.get() == mySession) {
                    val msg = e.message ?: "Opus stream error"
                    UaoErrorLogStore.log(appContextRef, "LIVE_AUDIO", "OggOpus failed ($displayName): $msg", e)
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false, error = msg)
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                runCatching { track?.pause() }
                runCatching { track?.flush() }
                runCatching { track?.release() }
                if (sessionCounter.get() == mySession) {
                    abandonFocusAndNoisy()
                    _status.value = _status.value.copy(isPlaying = false, isPaused = false)
                    UaoPlaybackService.syncPlayback(appContextRef, displayName, false, false, 0L, 0L, isLiveEngine = true)
                }
            }
        }
    }

    private fun createStereoTrack(sampleRate: Int, bufferSizeInBytes: Int): AudioTrack {
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferSizeInBytes)
            .build()
    }
}
