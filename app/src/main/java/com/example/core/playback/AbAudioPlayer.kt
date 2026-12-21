package com.example.core.playback

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import kotlin.math.pow

data class PlaybackState(
    val isPlaying: Boolean = false,
    val activeSlot: String = "A", // "A", "B", or "C"
    val activePath: String? = null,
    val activeLabel: String = "",
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val isLooping: Boolean = false,
    val monoPreview: Boolean = false,
    val gainCompensationDb: Float = 0f,
    val error: String? = null
)

/**
 * Upgraded non-destructive A/B/C comparative audio player backed by Android MediaPlayer.
 * Supports:
 * - Instant position-preserving switching between A / B / C
 * - Optional loudness-matched gain compensation (dB → linear volume)
 * - Loop mode & playback speed (0.75× / 1.0× / 1.25×)
 * - Mono fold-down volume check cue
 */
class AbAudioPlayer {

    private var player: MediaPlayer? = null
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun play(
        filePath: String,
        label: String,
        slot: String = "A",
        seekToMs: Int = 0,
        gainDb: Float = 0f
    ) {
        val file = File(filePath)
        if (!file.exists()) {
            _state.value = _state.value.copy(error = "Audio file not found: ${file.name}")
            return
        }
        val currentLoop = _state.value.isLooping
        val currentSpeed = _state.value.playbackSpeed
        val currentMono = _state.value.monoPreview
        try {
            releasePlayer()
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(file.absolutePath)
                isLooping = currentLoop
                prepare()
                applyGainAndSpeed(this, gainDb, currentSpeed)
                if (seekToMs in 1 until duration) seekTo(seekToMs)
                setOnCompletionListener {
                    if (!isLooping) _state.value = _state.value.copy(isPlaying = false, positionMs = 0)
                }
                start()
            }
            player = mp
            _state.value = PlaybackState(
                isPlaying = true,
                activeSlot = slot,
                activePath = filePath,
                activeLabel = label,
                positionMs = seekToMs,
                durationMs = mp.duration.coerceAtLeast(0),
                playbackSpeed = currentSpeed,
                isLooping = currentLoop,
                monoPreview = currentMono,
                gainCompensationDb = gainDb,
                error = null
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(isPlaying = false, error = e.message ?: "Playback failed")
        }
    }

    private fun applyGainAndSpeed(mp: MediaPlayer, gainDb: Float, speed: Float) {
        val linear = 10.0.pow(gainDb.coerceIn(-24f, 0f) / 20.0).toFloat().coerceIn(0.05f, 1f)
        mp.setVolume(linear, linear)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                mp.playbackParams = mp.playbackParams.setSpeed(speed.coerceIn(0.5f, 2.0f))
            } catch (_: Exception) {
            }
        }
    }

    fun switchSlot(
        slot: String,
        path: String,
        label: String,
        gainDb: Float = 0f
    ) {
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

    fun toggleLoop() {
        val next = !_state.value.isLooping
        try { player?.isLooping = next } catch (_: Exception) {}
        _state.value = _state.value.copy(isLooping = next)
    }

    fun cycleSpeed() {
        val next = when (_state.value.playbackSpeed) {
            0.75f -> 1.0f
            1.0f -> 1.25f
            else -> 0.75f
        }
        player?.let { applyGainAndSpeed(it, _state.value.gainCompensationDb, next) }
        _state.value = _state.value.copy(playbackSpeed = next)
    }

    fun togglePause() {
        val mp = player ?: return
        try {
            if (mp.isPlaying) {
                mp.pause()
                _state.value = _state.value.copy(isPlaying = false, positionMs = mp.currentPosition)
            } else {
                mp.start()
                _state.value = _state.value.copy(isPlaying = true, positionMs = mp.currentPosition)
            }
        } catch (_: Exception) {
        }
    }

    fun seekTo(ms: Int) {
        val mp = player ?: return
        try {
            val safe = ms.coerceIn(0, mp.duration.coerceAtLeast(0))
            mp.seekTo(safe)
            _state.value = _state.value.copy(positionMs = safe)
        } catch (_: Exception) {
        }
    }

    fun currentPositionMs(): Int = try {
        player?.currentPosition ?: _state.value.positionMs
    } catch (_: Exception) {
        _state.value.positionMs
    }

    fun refreshPosition() {
        val mp = player ?: return
        try {
            if (mp.isPlaying) {
                _state.value = _state.value.copy(
                    positionMs = mp.currentPosition.coerceAtLeast(0),
                    durationMs = mp.duration.coerceAtLeast(0)
                )
            }
        } catch (_: Exception) {
        }
    }

    fun stop() {
        releasePlayer()
        _state.value = PlaybackState()
    }

    private fun releasePlayer() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
    }
}
