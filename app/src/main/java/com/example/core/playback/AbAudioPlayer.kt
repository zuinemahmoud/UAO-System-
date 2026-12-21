package com.example.core.playback

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class PlaybackState(
    val isPlaying: Boolean = false,
    val activeSlot: String = "A", // "A" or "B"
    val activePath: String? = null,
    val activeLabel: String = "",
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val error: String? = null
)

/**
 * Non-destructive A/B comparative audio player backed by Android MediaPlayer.
 * Preserves playback position when switching between A (Original) and B (Processed).
 */
class AbAudioPlayer {

    private var player: MediaPlayer? = null
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun play(filePath: String, label: String, slot: String = "A", seekToMs: Int = 0) {
        val file = File(filePath)
        if (!file.exists()) {
            _state.value = _state.value.copy(error = "Audio file not found: ${file.name}")
            return
        }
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
                prepare()
                if (seekToMs in 1 until duration) seekTo(seekToMs)
                setOnCompletionListener {
                    _state.value = _state.value.copy(isPlaying = false, positionMs = 0)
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
                error = null
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(isPlaying = false, error = e.message ?: "Playback failed")
        }
    }

    fun switchAb(pathA: String, labelA: String, pathB: String, labelB: String) {
        val currentPos = currentPositionMs()
        val nextSlot = if (_state.value.activeSlot == "A") "B" else "A"
        if (nextSlot == "A") {
            play(pathA, labelA, slot = "A", seekToMs = currentPos)
        } else {
            play(pathB, labelB, slot = "B", seekToMs = currentPos)
        }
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
        try {
            player?.stop()
        } catch (_: Exception) {
        }
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null
    }
}
