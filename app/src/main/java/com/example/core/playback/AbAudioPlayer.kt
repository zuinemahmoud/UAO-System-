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
import com.example.core.live.LiveAudioPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import kotlin.math.pow

data class PlaybackState(
    val isPlaying: Boolean = false,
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
    val monoPreview: Boolean = false,
    val gainCompensationDb: Float = 0f,
    val volume: Float = 1.0f,
    val error: String? = null
)

/**
 * Unified non-destructive A/B/C comparative audio player (V4.3):
 * - Coordinates mutual exclusion with [LiveAudioPlayer] (never plays two tracks simultaneously!).
 * - Uses non-blocking `prepareAsync()` to eliminate main-thread ANRs.
 * - Integrates Android [AudioManager] Audio Focus (loss/duck/gain) and
 *   [AudioManager.ACTION_AUDIO_BECOMING_NOISY] auto-pause on headphone/Bluetooth unplug.
 * - Preserves instant position-matched A/B/C switching, loudness gain comp, loop & speed.
 */
class AbAudioPlayer(private val context: Context? = null) {

    private var player: MediaPlayer? = null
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
                resumeAfterTransientLoss = false
                pauseForInterruption()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeAfterTransientLoss = _state.value.isPlaying
                pauseForInterruption()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                player?.let { runCatching { it.setVolume(0.25f, 0.25f) } }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                player?.let { mp ->
                    applyGainAndSpeed(mp, _state.value.gainCompensationDb, _state.value.playbackSpeed, _state.value.volume)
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
        // Also pause LIVE player if active during interruption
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
            _state.value = _state.value.copy(error = "Audio file not found: ${file.name}")
            return
        }
        // Mutual exclusion: never overlap two AbAudioPlayer instances or LiveAudioPlayer!
        synchronized(instanceLock) {
            val prev = activeInstance
            if (prev != null && prev !== this) {
                runCatching { prev.pauseForMutualExclusion() }
            }
            activeInstance = this
        }
        LiveAudioPlayer.stop()
        if (!requestFocus()) {
            _state.value = _state.value.copy(isPlaying = false, error = "Audio focus denied by system")
            return
        }
        registerNoisyReceiver()

        val currentLoop = _state.value.isLooping
        val currentSpeed = _state.value.playbackSpeed
        val currentMono = _state.value.monoPreview
        val currentVolume = _state.value.volume
        try {
            releasePlayer()
            val mp = MediaPlayer()
            player = mp
            _state.value = PlaybackState(
                isPlaying = false,
                activeSlot = slot,
                activeTrackId = trackId,
                activePath = filePath,
                activeLabel = label,
                activeArtist = artist,
                activeAlbum = album,
                artworkPath = artworkPath,
                positionMs = seekToMs,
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
                setDataSource(file.absolutePath)
                isLooping = currentLoop
                setOnPreparedListener { ready ->
                    if (player !== ready) return@setOnPreparedListener
                    applyGainAndSpeed(ready, gainDb, currentSpeed, currentVolume)
                    if (seekToMs in 1 until ready.duration) ready.seekTo(seekToMs)
                    ready.start()
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        durationMs = ready.duration.coerceAtLeast(0),
                        error = null
                    )
                    UaoPlaybackService.syncPlayback(
                        context = context,
                        title = label,
                        isPlaying = true,
                        isPaused = false,
                        positionMs = seekToMs.toLong(),
                        durationMs = ready.duration.coerceAtLeast(0).toLong(),
                        isLiveEngine = false,
                        artist = artist,
                        album = album,
                        artworkPath = artworkPath,
                        playbackSpeed = currentSpeed
                    )
                }
                setOnErrorListener { errMp, what, extra ->
                    if (player === errMp) {
                        _state.value = _state.value.copy(isPlaying = false, error = "MediaPlayer error ($what/$extra)")
                        UaoPlaybackService.syncPlayback(
                            context, label, false, false, 0L, 0L, isLiveEngine = false,
                            artist = artist, album = album, artworkPath = artworkPath, playbackSpeed = currentSpeed
                        )
                    }
                    true
                }
                setOnCompletionListener {
                    if (!isLooping && player === mp) {
                        _state.value = _state.value.copy(isPlaying = false, positionMs = 0)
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
            _state.value = _state.value.copy(isPlaying = false, error = e.message ?: "Playback failed")
        }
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

    private fun applyGainAndSpeed(mp: MediaPlayer, gainDb: Float, speed: Float, volume: Float = _state.value.volume) {
        val gainLinear = 10.0.pow(gainDb.coerceIn(-24f, 0f) / 20.0).toFloat().coerceIn(0.05f, 1f)
        val finalVol = (gainLinear * volume.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        runCatching { mp.setVolume(finalVol, finalVol) }
        runCatching { mp.playbackParams = mp.playbackParams.setSpeed(speed.coerceIn(0.5f, 2.0f)) }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _state.value = _state.value.copy(volume = clamped)
        player?.let { applyGainAndSpeed(it, _state.value.gainCompensationDb, _state.value.playbackSpeed, clamped) }
    }

    fun switchSlot(slot: String, path: String, label: String, gainDb: Float = 0f) {
        val pos = currentPositionMs()
        play(path, label, slot = slot, seekToMs = pos, gainDb = gainDb)
    }

    fun switchAb(pathA: String, labelA: String, pathB: String, labelB: String, gainADb: Float = 0f, gainBDb: Float = 0f) {
        val currentPos = currentPositionMs()
        val nextSlot = if (_state.value.activeSlot == "A") "B" else "A"
        if (nextSlot == "A") {
            play(pathA, labelA, slot = "A", seekToMs = currentPos, gainDb = gainADb)
        } else {
            play(pathB, labelB, slot = "B", seekToMs = currentPos, gainDb = gainBDb)
        }
    }

    fun setLooping(enabled: Boolean) {
        runCatching { player?.isLooping = enabled }
        _state.value = _state.value.copy(isLooping = enabled)
    }

    fun toggleLoop() = setLooping(!_state.value.isLooping)

    fun toggleMonoPreview() {
        val next = !_state.value.monoPreview
        _state.value = _state.value.copy(monoPreview = next)
        LiveAudioPlayer.updateParams(LiveAudioPlayer.dspChain.getParams().copy(monoFoldDown = next))
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        player?.let { applyGainAndSpeed(it, _state.value.gainCompensationDb, clamped) }
        _state.value = _state.value.copy(playbackSpeed = clamped)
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
                val st = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition)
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
        val mp = player ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                val st = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition)
                _state.value = st
                UaoPlaybackService.syncPlayback(
                    context, st.activeLabel, false, true, st.positionMs.toLong(), st.durationMs.toLong(),
                    isLiveEngine = false, artist = st.activeArtist, album = st.activeAlbum,
                    artworkPath = st.artworkPath, playbackSpeed = st.playbackSpeed
                )
            } else {
                if (requestFocus()) {
                    LiveAudioPlayer.stop()
                    mp.start()
                    val st = _state.value.copy(isPlaying = true, positionMs = mp.currentPosition)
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
            val safe = ms.coerceIn(0, mp.duration.coerceAtLeast(0))
            mp.seekTo(safe)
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
        player?.currentPosition ?: _state.value.positionMs
    }.getOrDefault(_state.value.positionMs)

    fun refreshPosition() {
        val mp = player ?: return
        runCatching {
            if (mp.isPlaying) {
                _state.value = _state.value.copy(
                    positionMs = mp.currentPosition.coerceAtLeast(0),
                    durationMs = mp.duration.coerceAtLeast(0)
                )
            }
        }
    }

    private fun pauseForMutualExclusion() {
        val mp = player
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) {
                    mp.pause()
                    _state.value = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition)
                }
            }
        }
        abandonFocus()
    }

    fun stop() {
        resumeAfterTransientLoss = false
        releasePlayer()
        abandonFocus()
        unregisterNoisyReceiver()
        synchronized(instanceLock) {
            if (activeInstance === this) activeInstance = null
        }
        val prevLabel = _state.value.activeLabel
        _state.value = PlaybackState()
        UaoPlaybackService.syncPlayback(context, prevLabel, false, false, 0L, 0L, isLiveEngine = false)
    }

    private fun releasePlayer() {
        val old = player
        player = null
        runCatching { old?.stop() }
        runCatching { old?.release() }
    }

    companion object {
        private val instanceLock = Any()
        @Volatile
        private var activeInstance: AbAudioPlayer? = null
    }
}
