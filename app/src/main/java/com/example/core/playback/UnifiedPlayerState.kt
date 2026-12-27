package com.example.core.playback

import com.example.core.models.AudioTrackItem
import com.example.core.models.FullscreenPlayerMode
import com.example.core.models.MiniPlayerStyle

/**
 * Single source of truth for all player surfaces:
 * mini-player bar, 3-mode fullscreen player, smart floating button, notification & lockscreen.
 * Backed exclusively by the shared [AbAudioPlayer] + [SmartPlaybackQueue] + [UaoPlaybackService].
 */
data class UnifiedPlayerState(
    val playback: PlaybackState = PlaybackState(),
    val activeTrack: AudioTrackItem? = null,
    val queueTrackIds: List<Long> = emptyList(),
    val queueCurrentIndex: Int = -1,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffleEnabled: Boolean = false,
    val volume: Float = 1.0f,
    val fullscreenMode: FullscreenPlayerMode = FullscreenPlayerMode.COVER,
    val miniPlayerStyle: MiniPlayerStyle = MiniPlayerStyle.AUTO,
    val sleepTimer: SleepTimerState = SleepTimerState(),
    val canUndoQueueRemoval: Boolean = false,
    val lastRemovedTrackTitle: String? = null,
    val waveformPeaks: FloatArray? = null
) {
    val hasActiveTrack: Boolean
        get() = activeTrack != null || !playback.activePath.isNullOrBlank()

    val isPlaying: Boolean
        get() = playback.isPlaying

    val positionMs: Int
        get() = playback.positionMs.coerceAtLeast(0)

    val durationMs: Int
        get() = playback.durationMs.takeIf { it > 0 }
            ?: activeTrack?.durationMs?.toInt()?.coerceAtLeast(0)
            ?: 0

    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val speed: Float
        get() = playback.playbackSpeed

    val displayTitle: String
        get() = playback.activeLabel.ifBlank { activeTrack?.displayName ?: "" }

    val displayArtist: String
        get() = activeTrack?.artist?.takeIf { it.isNotBlank() }
            ?: playback.activeArtist.takeIf { it.isNotBlank() }
            ?: ""

    val displayAlbum: String
        get() = activeTrack?.album?.takeIf { it.isNotBlank() }
            ?: playback.activeAlbum.takeIf { it.isNotBlank() }
            ?: ""

    val artworkPath: String?
        get() = playback.artworkPath

    val isFavorite: Boolean
        get() = activeTrack?.isFavorite == true

    /**
     * Computes remaining duration across the active track (from current position) plus queued tracks ahead.
     */
    fun remainingQueueDurationMs(tracksById: Map<Long, AudioTrackItem>): Long {
        if (queueTrackIds.isEmpty()) return 0L
        val currentRemaining = (durationMs - positionMs).coerceAtLeast(0).toLong()
        var total = currentRemaining
        val startIdx = (queueCurrentIndex + 1).coerceAtLeast(0)
        for (i in startIdx until queueTrackIds.size) {
            total += tracksById[queueTrackIds[i]]?.durationMs?.coerceAtLeast(0L) ?: 0L
        }
        return total
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UnifiedPlayerState) return false
        return playback == other.playback &&
            activeTrack == other.activeTrack &&
            queueTrackIds == other.queueTrackIds &&
            queueCurrentIndex == other.queueCurrentIndex &&
            repeatMode == other.repeatMode &&
            shuffleEnabled == other.shuffleEnabled &&
            volume == other.volume &&
            fullscreenMode == other.fullscreenMode &&
            miniPlayerStyle == other.miniPlayerStyle &&
            sleepTimer == other.sleepTimer &&
            canUndoQueueRemoval == other.canUndoQueueRemoval &&
            lastRemovedTrackTitle == other.lastRemovedTrackTitle &&
            (waveformPeaks === other.waveformPeaks || (waveformPeaks != null && other.waveformPeaks != null && waveformPeaks.contentEquals(other.waveformPeaks)))
    }

    override fun hashCode(): Int {
        var result = playback.hashCode()
        result = 31 * result + (activeTrack?.hashCode() ?: 0)
        result = 31 * result + queueTrackIds.hashCode()
        result = 31 * result + queueCurrentIndex
        result = 31 * result + repeatMode.hashCode()
        result = 31 * result + shuffleEnabled.hashCode()
        result = 31 * result + volume.hashCode()
        result = 31 * result + fullscreenMode.hashCode()
        result = 31 * result + miniPlayerStyle.hashCode()
        result = 31 * result + sleepTimer.hashCode()
        result = 31 * result + canUndoQueueRemoval.hashCode()
        result = 31 * result + (lastRemovedTrackTitle?.hashCode() ?: 0)
        result = 31 * result + (waveformPeaks?.contentHashCode() ?: 0)
        return result
    }
}
