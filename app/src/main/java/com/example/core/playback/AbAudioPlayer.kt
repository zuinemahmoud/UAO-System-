package com.example.core.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.live.LiveAudioPlayer
import com.example.core.runtime.UaoErrorLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.pow

data class PlaybackState(
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val usingCompatibilityDecode: Boolean = false,
    val activeSlot: String = "A", // "A", "B", or "C"
    val activeTrackId: Long? = null,
    val activePath: String? = null,
    val activeLabel: String = "",
    val activeArtist: String = "",
    val activeAlbum: String = "",
    val artworkPath: String? = null,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val isLooping: Boolean = false,
    val isRegionLooping: Boolean = false,
    val loopStartMs: Int? = null,
    val loopEndMs: Int? = null,
    val monoPreview: Boolean = false,
    val gainCompensationDb: Float = 0f,
    val volume: Float = 1.0f,
    val error: String? = null
)

/**
 * Pure helper returning the loop start timestamp when playback crosses the end of
 * an active A–B region loop, or null when no jump is needed.
 */
fun computeRegionLoopSeekMs(
    positionMs: Int,
    durationMs: Int,
    loopStartMs: Int?,
    loopEndMs: Int?,
    enabled: Boolean
): Int? {
    if (!enabled || loopStartMs == null || loopEndMs == null) return null
    val safeDur = durationMs.coerceAtLeast(0)
    val start = if (safeDur > 0) loopStartMs.coerceIn(0, safeDur) else loopStartMs.coerceAtLeast(0)
    val end = if (safeDur > 0) loopEndMs.coerceIn(0, safeDur) else loopEndMs.coerceAtLeast(0)
    if (end - start < 100) return null
    return if (positionMs >= end) start else null
}

/**
 * Unified non-destructive A/B/C comparative audio player (hardened audio comfort edition):
 * - Coordinates mutual exclusion with [LiveAudioPlayer] (never plays two tracks simultaneously).
 * - Uses non-blocking `prepareAsync()` and background `MediaPlayer.release()` to avoid UI freezes/clicks.
 * - Separates volume/gain updates from `playbackParams` so dragging volume never triggers Sonic resampling pops.
 * - Waits for `OnSeekCompleteListener` before starting playback at a non-zero offset (prevents 0:00 audio bursts).
 * - Fixes audio focus ducking so quiet volume never jumps louder on notifications.
 * - Automatically falls back to a cached 16-bit PCM WAV compatibility decode when `MediaPlayer` fails
 *   on 24/32-bit WAV, FLAC, or unsupported containers.
 * - Preserves track metadata across A/B/C slot switches.
 */
class AbAudioPlayer(private val context: Context? = null) {

    private var player: MediaPlayer? = null
    private var activePlayerSpeedApplied: Float = 1.0f
    private var activePlayerHasCustomSpeed: Boolean = false
    @Volatile
    private var isDucked: Boolean = false
    private val requestCounter = AtomicLong(0L)
    private val mainHandler by lazy { runCatching { Handler(Looper.getMainLooper()) }.getOrNull() }

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val audioManager: AudioManager? =
        context?.applicationContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var noisyReceiverRegistered = false
    private var resumeAfterTransientLoss = false
    var onTrackCompleted: (() -> Unit)? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pauseForInterruption()
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                isDucked = false
                resumeAfterTransientLoss = false
                pauseForInterruption()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeAfterTransientLoss = _state.value.isPlaying
                pauseForInterruption()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                player?.let { mp ->
                    applyVolume(mp, _state.value.gainCompensationDb, _state.value.volume, ducked = true)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                isDucked = false
                player?.let { mp ->
                    applyVolume(mp, _state.value.gainCompensationDb, _state.value.volume, ducked = false)
                    if (resumeAfterTransientLoss) {
                        resumeAfterTransientLoss = false
                        runCatching {
                            mp.start()
                            _state.value = _state.value.copy(isPlaying = true)
                        }
                    }
                }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val am = audioManager ?: return true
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
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        isDucked = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusChangeListener) }
        }
    }

    private fun registerNoisyReceiver() {
        val ctx = context?.applicationContext ?: return
        if (!noisyReceiverRegistered) {
            runCatching {
                ctx.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                noisyReceiverRegistered = true
            }
        }
    }

    private fun unregisterNoisyReceiver() {
        val ctx = context?.applicationContext ?: return
        if (noisyReceiverRegistered) {
            runCatching { ctx.unregisterReceiver(noisyReceiver) }
            noisyReceiverRegistered = false
        }
    }

    private fun pauseForInterruption() {
        val mp = player
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) {
                    mp.pause()
                    _state.value = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition)
                }
            }
        }
        if (LiveAudioPlayer.status.value.isPlaying) {
            LiveAudioPlayer.togglePause()
        }
    }

    fun play(
        filePath: String,
        label: String,
        slot: String = "A",
        seekToMs: Int = 0,
        gainDb: Float = 0f,
        trackId: Long? = null,
        artist: String = "",
        album: String = "",
        artworkPath: String? = null
    ) {
        val file = File(filePath)
        if (!file.exists()) {
            _state.value = _state.value.copy(
                isPlaying = false,
                isPreparing = false,
                error = "Fichier audio introuvable : ${file.name}"
            )
            return
        }
        synchronized(instanceLock) {
            val prev = activeInstance
            if (prev != null && prev !== this) {
                runCatching { prev.pauseForMutualExclusion() }
            }
            activeInstance = this
        }
        LiveAudioPlayer.stop()
        if (!requestFocus()) {
            val msg = "Focus audio refusé par le système"
            UaoErrorLogStore.log(context, "AB_PLAYER", "$msg ($label)")
            _state.value = _state.value.copy(
                isPlaying = false,
                isPreparing = false,
                activeSlot = slot,
                activeTrackId = trackId,
                activePath = filePath,
                activeLabel = label,
                activeArtist = artist,
                activeAlbum = album,
                artworkPath = artworkPath,
                positionMs = seekToMs.coerceAtLeast(0),
                gainCompensationDb = gainDb,
                error = msg
            )
            return
        }
        registerNoisyReceiver()

        val myRequestId = requestCounter.incrementAndGet()
        playInternal(
            requestId = myRequestId,
            sourcePath = filePath,
            playbackFile = file,
            label = label,
            slot = slot,
            seekToMs = seekToMs,
            gainDb = gainDb,
            trackId = trackId,
            artist = artist,
            album = album,
            artworkPath = artworkPath,
            isCompatibilityDecode = false,
            fallbackAttempted = false
        )
    }

    private fun playInternal(
        requestId: Long,
        sourcePath: String,
        playbackFile: File,
        label: String,
        slot: String,
        seekToMs: Int,
        gainDb: Float,
        trackId: Long?,
        artist: String,
        album: String,
        artworkPath: String?,
        isCompatibilityDecode: Boolean,
        fallbackAttempted: Boolean
    ) {
        if (requestCounter.get() != requestId) return

        val currentLoop = _state.value.isLooping
        val currentSpeed = _state.value.playbackSpeed
        val currentMono = _state.value.monoPreview
        val currentVolume = _state.value.volume

        try {
            releasePlayerAsync()
            val mp = MediaPlayer()
            player = mp
            activePlayerSpeedApplied = 1.0f
            activePlayerHasCustomSpeed = false

            _state.value = PlaybackState(
                isPlaying = false,
                isPreparing = true,
                usingCompatibilityDecode = isCompatibilityDecode,
                activeSlot = slot,
                activeTrackId = trackId,
                activePath = sourcePath,
                activeLabel = label,
                activeArtist = artist,
                activeAlbum = album,
                artworkPath = artworkPath,
                positionMs = seekToMs.coerceAtLeast(0),
                durationMs = 0,
                playbackSpeed = currentSpeed,
                isLooping = currentLoop,
                monoPreview = currentMono,
                gainCompensationDb = gainDb,
                volume = currentVolume,
                error = null
            )

            mp.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(playbackFile.absolutePath)
                isLooping = currentLoop
                val startedOnce = AtomicBoolean(false)

                fun startReadyPlayer(ready: MediaPlayer, effectivePosMs: Int) {
                    if (player !== ready || requestCounter.get() != requestId) return
                    if (!startedOnce.compareAndSet(false, true)) return
                    runCatching {
                        applyVolume(ready, gainDb, _state.value.volume, ducked = isDucked)
                        if (abs(_state.value.playbackSpeed - 1.0f) > 0.005f) {
                            applySpeed(ready, _state.value.playbackSpeed, forceApply = true)
                        }
                        ready.start()
                        val dur = ready.duration.coerceAtLeast(0)
                        val curPos = effectivePosMs.coerceIn(0, dur.coerceAtLeast(0))
                        _state.value = _state.value.copy(
                            isPlaying = true,
                            isPreparing = false,
                            positionMs = curPos,
                            durationMs = dur,
                            error = null
                        )
                        UaoPlaybackService.syncPlayback(
                            context = context,
                            title = label,
                            isPlaying = true,
                            isPaused = false,
                            positionMs = curPos.toLong(),
                            durationMs = dur.toLong(),
                            isLiveEngine = false,
                            artist = artist,
                            album = album,
                            artworkPath = artworkPath,
                            playbackSpeed = _state.value.playbackSpeed
                        )
                    }.onFailure { err ->
                        val msg = err.message ?: "Impossible de démarrer la lecture"
                        UaoErrorLogStore.log(context, "AB_PLAYER", "startReadyPlayer failed ($label): $msg", err)
                        _state.value = _state.value.copy(
                            isPlaying = false,
                            isPreparing = false,
                            error = msg
                        )
                    }
                }

                setOnPreparedListener { ready ->
                    if (player !== ready || requestCounter.get() != requestId) return@setOnPreparedListener
                    val dur = ready.duration.coerceAtLeast(0)
                    _state.value = _state.value.copy(durationMs = dur)
                    if (seekToMs in 1 until dur) {
                        setOnSeekCompleteListener { seeked ->
                            setOnSeekCompleteListener(null)
                            startReadyPlayer(seeked, seekToMs)
                        }
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                ready.seekTo(seekToMs.toLong(), MediaPlayer.SEEK_CLOSEST)
                            } else {
                                ready.seekTo(seekToMs)
                            }
                        }.onFailure {
                            setOnSeekCompleteListener(null)
                            startReadyPlayer(ready, 0)
                        }
                    } else {
                        startReadyPlayer(ready, 0)
                    }
                }

                setOnErrorListener { errMp, what, extra ->
                    if (player !== errMp || requestCounter.get() != requestId) return@setOnErrorListener true
                    if (!fallbackAttempted && context != null && shouldAttemptCompatibilityDecode(File(sourcePath))) {
                        scheduleCompatibilityDecodeFallback(
                            requestId = requestId,
                            sourcePath = sourcePath,
                            label = label,
                            slot = slot,
                            seekToMs = seekToMs,
                            gainDb = gainDb,
                            trackId = trackId,
                            artist = artist,
                            album = album,
                            artworkPath = artworkPath
                        )
                        return@setOnErrorListener true
                    }
                    val msg = "Erreur de lecture audio ($what/$extra)"
                    UaoErrorLogStore.log(context, "AB_PLAYER", "$msg — $label")
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        isPreparing = false,
                        error = msg
                    )
                    UaoPlaybackService.syncPlayback(
                        context, label, false, false, 0L, 0L, isLiveEngine = false,
                        artist = artist, album = album, artworkPath = artworkPath, playbackSpeed = currentSpeed
                    )
                    true
                }

                setOnCompletionListener {
                    if (!isLooping && player === mp && requestCounter.get() == requestId) {
                        _state.value = _state.value.copy(isPlaying = false, isPreparing = false, positionMs = 0)
                        abandonFocus()
                        UaoPlaybackService.syncPlayback(
                            context, label, false, false, 0L, 0L, isLiveEngine = false,
                            artist = artist, album = album, artworkPath = artworkPath, playbackSpeed = currentSpeed
                        )
                        onTrackCompleted?.invoke()
                    }
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            if (!fallbackAttempted && context != null && shouldAttemptCompatibilityDecode(File(sourcePath))) {
                scheduleCompatibilityDecodeFallback(
                    requestId = requestId,
                    sourcePath = sourcePath,
                    label = label,
                    slot = slot,
                    seekToMs = seekToMs,
                    gainDb = gainDb,
                    trackId = trackId,
                    artist = artist,
                    album = album,
                    artworkPath = artworkPath
                )
            } else {
                val msg = e.message ?: "Échec de lecture audio"
                UaoErrorLogStore.log(context, "AB_PLAYER", "playInternal exception ($label): $msg", e)
                _state.value = _state.value.copy(
                    isPlaying = false,
                    isPreparing = false,
                    error = msg
                )
            }
        }
    }

    private fun scheduleCompatibilityDecodeFallback(
        requestId: Long,
        sourcePath: String,
        label: String,
        slot: String,
        seekToMs: Int,
        gainDb: Float,
        trackId: Long?,
        artist: String,
        album: String,
        artworkPath: String?
    ) {
        val ctx = context?.applicationContext ?: return
        _state.value = _state.value.copy(
            isPlaying = false,
            isPreparing = true,
            usingCompatibilityDecode = true,
            error = null
        )
        decodeFallbackExecutor.execute {
            val result = runCatching {
                val src = File(sourcePath)
                val cacheDir = File(ctx.cacheDir, "uao_playback_cache").apply { mkdirs() }
                prunePlaybackCache(cacheDir, maxFiles = 3, maxTotalBytes = 64L * 1024L * 1024L)
                val cacheKey = "${src.absolutePath.hashCode()}_${src.length()}_${src.lastModified()}"
                val cachedWav = File(cacheDir, "compat_$cacheKey.wav")
                if (!cachedWav.exists() || cachedWav.length() <= 44L) {
                    val tmpWav = File(cacheDir, "tmp_$cacheKey.wav")
                    try {
                        if (WavCodec.isWavFile(src)) {
                            convertWavToPcm16(src, tmpWav) { requestCounter.get() != requestId }
                        } else {
                            MediaDecoder.decodeToTempWav(src, tmpWav) { requestCounter.get() != requestId }
                        }
                        if (requestCounter.get() != requestId) {
                            runCatching { tmpWav.delete() }
                            return@runCatching null
                        }
                        if (cachedWav.exists()) cachedWav.delete()
                        if (!tmpWav.renameTo(cachedWav)) {
                            tmpWav.copyTo(cachedWav, overwrite = true)
                            runCatching { tmpWav.delete() }
                        }
                    } finally {
                        if (tmpWav.exists()) runCatching { tmpWav.delete() }
                    }
                }
                cachedWav
            }
            val handler = mainHandler
            val dispatch = Runnable {
                if (requestCounter.get() != requestId) return@Runnable
                val wav = result.getOrNull()
                if (wav != null && wav.exists() && wav.length() > 44L) {
                    playInternal(
                        requestId = requestId,
                        sourcePath = sourcePath,
                        playbackFile = wav,
                        label = label,
                        slot = slot,
                        seekToMs = seekToMs,
                        gainDb = gainDb,
                        trackId = trackId,
                        artist = artist,
                        album = album,
                        artworkPath = artworkPath,
                        isCompatibilityDecode = true,
                        fallbackAttempted = true
                    )
                } else {
                    val err = result.exceptionOrNull()
                    val errMsg = err?.message
                    val fullMsg = "Format audio incompatible ou corrompu${if (!errMsg.isNullOrBlank()) " : $errMsg" else ""}"
                    UaoErrorLogStore.log(context, "AB_PLAYER", "Compat decode failed ($label): $fullMsg", err)
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        isPreparing = false,
                        usingCompatibilityDecode = false,
                        error = fullMsg
                    )
                }
            }
            if (handler != null) handler.post(dispatch) else dispatch.run()
        }
    }

    fun retryLastPlay() {
        val st = _state.value
        val path = st.activePath ?: return
        play(
            filePath = path,
            label = st.activeLabel,
            slot = st.activeSlot,
            seekToMs = st.positionMs,
            gainDb = st.gainCompensationDb,
            trackId = st.activeTrackId,
            artist = st.activeArtist,
            album = st.activeAlbum,
            artworkPath = st.artworkPath
        )
    }

    fun updateActiveMetadata(artist: String, album: String, artworkPath: String?) {
        val cur = _state.value
        if (cur.activeArtist == artist && cur.activeAlbum == album && cur.artworkPath == artworkPath) return
        val next = cur.copy(activeArtist = artist, activeAlbum = album, artworkPath = artworkPath)
        _state.value = next
        if (next.isPlaying || (next.activePath != null && next.durationMs > 0)) {
            UaoPlaybackService.syncPlayback(
                context = context,
                title = next.activeLabel,
                isPlaying = next.isPlaying,
                isPaused = !next.isPlaying && next.activePath != null,
                positionMs = next.positionMs.toLong(),
                durationMs = next.durationMs.toLong(),
                isLiveEngine = false,
                artist = artist,
                album = album,
                artworkPath = artworkPath,
                playbackSpeed = next.playbackSpeed
            )
        }
    }

    private fun applyVolume(mp: MediaPlayer, gainDb: Float, volume: Float, ducked: Boolean) {
        val finalVol = computeLinearVolume(gainDb, volume, ducked)
        runCatching { mp.setVolume(finalVol, finalVol) }
    }

    private fun applySpeed(mp: MediaPlayer, speed: Float, forceApply: Boolean = false) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        val isNormal = abs(clamped - 1.0f) <= 0.005f
        if (!forceApply && abs(clamped - activePlayerSpeedApplied) <= 0.005f) return
        // Avoid engaging Android's Sonic time-stretcher at 1.0x if never modified on this player instance.
        if (isNormal && !activePlayerHasCustomSpeed) {
            activePlayerSpeedApplied = 1.0f
            return
        }
        runCatching {
            val wasPlaying = mp.isPlaying
            val params = mp.playbackParams.setSpeed(clamped).setPitch(1.0f)
            mp.playbackParams = params
            if (!wasPlaying && mp.isPlaying) {
                mp.pause()
            }
            activePlayerSpeedApplied = clamped
            activePlayerHasCustomSpeed = true
        }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _state.value = _state.value.copy(volume = clamped)
        player?.let { applyVolume(it, _state.value.gainCompensationDb, clamped, ducked = isDucked) }
    }

    fun switchSlot(slot: String, path: String, label: String, gainDb: Float = 0f) {
        val cur = _state.value
        val pos = currentPositionMs()
        play(
            filePath = path,
            label = label,
            slot = slot,
            seekToMs = pos,
            gainDb = gainDb,
            trackId = cur.activeTrackId,
            artist = cur.activeArtist,
            album = cur.activeAlbum,
            artworkPath = cur.artworkPath
        )
    }

    fun switchAb(pathA: String, labelA: String, pathB: String, labelB: String, gainADb: Float = 0f, gainBDb: Float = 0f) {
        val cur = _state.value
        val currentPos = currentPositionMs()
        val nextSlot = if (cur.activeSlot == "A") "B" else "A"
        if (nextSlot == "A") {
            play(
                filePath = pathA,
                label = labelA,
                slot = "A",
                seekToMs = currentPos,
                gainDb = gainADb,
                trackId = cur.activeTrackId,
                artist = cur.activeArtist,
                album = cur.activeAlbum,
                artworkPath = cur.artworkPath
            )
        } else {
            play(
                filePath = pathB,
                label = labelB,
                slot = "B",
                seekToMs = currentPos,
                gainDb = gainBDb,
                trackId = cur.activeTrackId,
                artist = cur.activeArtist,
                album = cur.activeAlbum,
                artworkPath = cur.artworkPath
            )
        }
    }

    fun setLooping(enabled: Boolean) {
        runCatching { player?.isLooping = enabled }
        _state.value = _state.value.copy(isLooping = enabled)
    }

    fun toggleLoop() = setLooping(!_state.value.isLooping)

    fun setRegionLoop(startMs: Int?, endMs: Int?, enabled: Boolean) {
        val dur = _state.value.durationMs.coerceAtLeast(0)
        val safeStart = startMs?.let { if (dur > 0) it.coerceIn(0, dur) else it.coerceAtLeast(0) }
        val safeEnd = endMs?.let { if (dur > 0) it.coerceIn(0, dur) else it.coerceAtLeast(0) }
        val valid = enabled && safeStart != null && safeEnd != null && (safeEnd - safeStart) >= 100
        _state.value = _state.value.copy(
            isRegionLooping = valid,
            loopStartMs = safeStart,
            loopEndMs = safeEnd
        )
    }

    fun clearRegionLoop() {
        _state.value = _state.value.copy(
            isRegionLooping = false,
            loopStartMs = null,
            loopEndMs = null
        )
    }

    fun toggleMonoPreview() {
        val next = !_state.value.monoPreview
        _state.value = _state.value.copy(monoPreview = next)
        LiveAudioPlayer.updateParams(LiveAudioPlayer.dspChain.getParams().copy(monoFoldDown = next))
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        player?.let { applySpeed(it, clamped) }
        val next = _state.value.copy(playbackSpeed = clamped)
        _state.value = next
        if (next.activePath != null) {
            UaoPlaybackService.syncPlayback(
                context = context,
                title = next.activeLabel,
                isPlaying = next.isPlaying,
                isPaused = !next.isPlaying && next.durationMs > 0,
                positionMs = currentPositionMs().toLong(),
                durationMs = next.durationMs.toLong(),
                isLiveEngine = false,
                artist = next.activeArtist,
                album = next.activeAlbum,
                artworkPath = next.artworkPath,
                playbackSpeed = clamped
            )
        }
    }

    fun cycleSpeed() {
        val next = when (_state.value.playbackSpeed) {
            0.75f -> 1.0f
            1.0f -> 1.25f
            else -> 0.75f
        }
        setPlaybackSpeed(next)
    }

    fun pauseIfPlaying() {
        val mp = player ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                val st = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition.coerceAtLeast(0))
                _state.value = st
                UaoPlaybackService.syncPlayback(
                    context, st.activeLabel, false, true, st.positionMs.toLong(), st.durationMs.toLong(),
                    isLiveEngine = false, artist = st.activeArtist, album = st.activeAlbum,
                    artworkPath = st.artworkPath, playbackSpeed = st.playbackSpeed
                )
            }
        }
    }

    fun togglePause() {
        val mp = player ?: run {
            if (_state.value.error != null && _state.value.activePath != null) {
                retryLastPlay()
            }
            return
        }
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                val st = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition.coerceAtLeast(0))
                _state.value = st
                UaoPlaybackService.syncPlayback(
                    context, st.activeLabel, false, true, st.positionMs.toLong(), st.durationMs.toLong(),
                    isLiveEngine = false, artist = st.activeArtist, album = st.activeAlbum,
                    artworkPath = st.artworkPath, playbackSpeed = st.playbackSpeed
                )
            } else {
                if (_state.value.isPreparing) return
                if (requestFocus()) {
                    LiveAudioPlayer.stop()
                    applyVolume(mp, _state.value.gainCompensationDb, _state.value.volume, ducked = isDucked)
                    mp.start()
                    val st = _state.value.copy(isPlaying = true, positionMs = mp.currentPosition.coerceAtLeast(0), error = null)
                    _state.value = st
                    UaoPlaybackService.syncPlayback(
                        context, st.activeLabel, true, false, st.positionMs.toLong(), st.durationMs.toLong(),
                        isLiveEngine = false, artist = st.activeArtist, album = st.activeAlbum,
                        artworkPath = st.artworkPath, playbackSpeed = st.playbackSpeed
                    )
                }
            }
        }
    }

    fun seekTo(ms: Int) {
        val mp = player ?: return
        runCatching {
            val dur = mp.duration.coerceAtLeast(0)
            val safe = if (dur > 0) ms.coerceIn(0, dur) else ms.coerceAtLeast(0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mp.seekTo(safe.toLong(), MediaPlayer.SEEK_CLOSEST)
            } else {
                mp.seekTo(safe)
            }
            _state.value = _state.value.copy(positionMs = safe)
        }
    }

    fun seekByDelta(deltaMs: Int) {
        val cur = currentPositionMs()
        val dur = _state.value.durationMs.coerceAtLeast(0)
        val target = if (dur > 0) (cur + deltaMs).coerceIn(0, dur) else (cur + deltaMs).coerceAtLeast(0)
        seekTo(target)
    }

    fun currentPositionMs(): Int = runCatching {
        player?.currentPosition?.coerceAtLeast(0) ?: _state.value.positionMs
    }.getOrDefault(_state.value.positionMs)

    fun refreshPosition() {
        val mp = player ?: return
        runCatching {
            if (mp.isPlaying) {
                val curPos = mp.currentPosition.coerceAtLeast(0)
                val curDur = mp.duration.coerceAtLeast(0)
                val curState = _state.value
                val wrapTarget = computeRegionLoopSeekMs(
                    positionMs = curPos,
                    durationMs = curDur,
                    loopStartMs = curState.loopStartMs,
                    loopEndMs = curState.loopEndMs,
                    enabled = curState.isRegionLooping
                )
                if (wrapTarget != null) {
                    seekTo(wrapTarget)
                } else {
                    _state.value = curState.copy(
                        positionMs = curPos,
                        durationMs = curDur
                    )
                }
            }
        }
    }

    private fun pauseForMutualExclusion() {
        val mp = player
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) {
                    mp.pause()
                    _state.value = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition.coerceAtLeast(0))
                }
            }
        }
        abandonFocus()
    }

    fun stop() {
        requestCounter.incrementAndGet()
        resumeAfterTransientLoss = false
        releasePlayerAsync()
        abandonFocus()
        unregisterNoisyReceiver()
        synchronized(instanceLock) {
            if (activeInstance === this) activeInstance = null
        }
        val prevLabel = _state.value.activeLabel
        _state.value = PlaybackState()
        UaoPlaybackService.syncPlayback(context, prevLabel, false, false, 0L, 0L, isLiveEngine = false)
    }

    private fun releasePlayerAsync() {
        val old = player
        player = null
        activePlayerSpeedApplied = 1.0f
        activePlayerHasCustomSpeed = false
        if (old != null) {
            playerReleaseExecutor.execute {
                runCatching { old.setOnPreparedListener(null) }
                runCatching { old.setOnSeekCompleteListener(null) }
                runCatching { old.setOnErrorListener(null) }
                runCatching { old.setOnCompletionListener(null) }
                runCatching { if (old.isPlaying) old.stop() }
                runCatching { old.release() }
            }
        }
    }

    companion object {
        private val instanceLock = Any()
        @Volatile
        private var activeInstance: AbAudioPlayer? = null

        private val playerReleaseExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "uao-player-release").apply { isDaemon = true }
        }
        private val decodeFallbackExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "uao-playback-compat").apply { isDaemon = true }
        }

        /**
         * Pure volume computation helper factoring gain compensation, user slider, and focus ducking.
         * Ensures quiet user volume never jumps louder when the OS requests transient ducking.
         */
        fun computeLinearVolume(gainDb: Float, userVolume: Float, isDucked: Boolean): Float {
            val gainLinear = 10.0.pow(gainDb.coerceIn(-24f, 0f) / 20.0).toFloat().coerceIn(0.05f, 1f)
            val base = (gainLinear * userVolume.coerceIn(0f, 1f)).coerceIn(0f, 1f)
            return if (isDucked) (base * 0.25f).coerceIn(0f, 1f) else base
        }

        fun shouldAttemptCompatibilityDecode(file: File): Boolean {
            if (!file.exists() || !file.isFile) return false
            val ext = file.extension.lowercase()
            return ext in setOf("wav", "wave", "flac", "mp3", "m4a", "aac", "ogg", "opus")
        }

        private fun convertWavToPcm16(src: File, dst: File, isCancelled: () -> Boolean) {
            val header = WavCodec.readHeader(src)
            val ch = header.channels.coerceIn(1, 2)
            val frames = DoubleArray(4096 * ch)
            WavCodec.StreamingWavWriter(dst, header.sampleRate, ch, 16).use { writer ->
                java.io.RandomAccessFile(src, "r").use { raf ->
                    var pos = 0L
                    val raw = ByteArray(4096 * header.blockAlign)
                    while (pos < header.totalFrames) {
                        if (isCancelled()) throw InterruptedException("Compatibility decode canceled")
                        val got = com.example.core.dsp.AudioEditorEngine.decodeFrameChunk(raf, header, pos, 4096, raw, frames)
                        if (got <= 0) break
                        if (header.channels == ch) {
                            writer.writeInterleaved(frames, got)
                        } else {
                            val stereo = DoubleArray(got * ch)
                            for (f in 0 until got) {
                                stereo[f * ch] = frames[f * header.channels]
                                if (ch == 2) stereo[f * ch + 1] = frames[f * header.channels + 1]
                            }
                            writer.writeInterleaved(stereo, got)
                        }
                        pos += got
                    }
                }
            }
        }

        private fun prunePlaybackCache(cacheDir: File, maxFiles: Int, maxTotalBytes: Long) {
            val files = cacheDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("compat_") }
                ?.sortedByDescending { it.lastModified() }
                ?: return
            var keptBytes = 0L
            files.forEachIndexed { idx, f ->
                val len = f.length()
                if (idx >= maxFiles || keptBytes + len > maxTotalBytes) {
                    runCatching { f.delete() }
                } else {
                    keptBytes += len
                }
            }
        }
    }
}
