package com.example.core.system

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R
import com.example.core.playback.UaoPlaybackService
import com.example.core.runtime.UaoErrorLogStore

data class QuickTileSnapshot(
    val tileState: Int,
    val label: String,
    val subtitle: String,
    val hasActivePlayback: Boolean
)

object UaoQuickTileStateHelper {
    fun formatTimeMs(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "$min:${sec.toString().padStart(2, '0')}"
    }

    fun computeSnapshot(
        title: String,
        artist: String,
        isPlaying: Boolean,
        posMs: Long,
        durMs: Long,
        defaultLabel: String,
        playingLabel: String,
        pausedLabel: String,
        openStudioLabel: String
    ): QuickTileSnapshot {
        val hasTrack = title.isNotBlank() && (isPlaying || posMs > 0L || durMs > 0L)
        val state = when {
            isPlaying -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        val cleanTitle = if (hasTrack) title.trim() else defaultLabel
        val timeSegment = if (durMs > 0L) "${formatTimeMs(posMs.coerceAtMost(durMs))} / ${formatTimeMs(durMs)}" else ""
        val sub = when {
            isPlaying -> when {
                timeSegment.isNotEmpty() -> "$playingLabel · $timeSegment"
                artist.isNotBlank() -> "$playingLabel · ${artist.trim()}"
                else -> playingLabel
            }
            hasTrack -> when {
                timeSegment.isNotEmpty() -> "$pausedLabel · $timeSegment"
                artist.isNotBlank() -> "$pausedLabel · ${artist.trim()}"
                else -> pausedLabel
            }
            else -> openStudioLabel
        }
        return QuickTileSnapshot(
            tileState = state,
            label = cleanTitle.take(28),
            subtitle = sub.take(36),
            hasActivePlayback = hasTrack
        )
    }
}

class UaoQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val (title, _, _) = UaoPlaybackService.snapshotMetadata()
        val (isPlaying, posMs, durMs) = UaoPlaybackService.snapshotPlayback()
        val hasActive = title.isNotBlank() && (isPlaying || posMs > 0L || durMs > 0L)

        if (hasActive) {
            val toggled = runCatching {
                val toggleIntent = Intent(this, UaoPlaybackService::class.java).setAction(UaoPlaybackService.ACTION_TOGGLE_PAUSE)
                startService(toggleIntent)
                true
            }.onFailure { err ->
                UaoErrorLogStore.log(this, "QS_TILE", "Impossible de basculer lecture depuis la tuile : ${err.message}", err)
            }.getOrDefault(false)
            if (toggled) {
                refreshTile()
                return
            }
        }

        // No active track (or service unavailable): open UAO Player / Library cleanly and collapse panel
        val launchIntent = UaoLaunchRouter.buildLaunchIntent(this, UaoLaunchTarget.PLAYER)
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(
                    this,
                    401,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        }.onFailure { err ->
            UaoErrorLogStore.log(this, "QS_TILE", "Ouverture studio depuis la tuile impossible : ${err.message}", err)
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val (title, artist, _) = UaoPlaybackService.snapshotMetadata()
        val (isPlaying, posMs, durMs) = UaoPlaybackService.snapshotPlayback()
        val snap = UaoQuickTileStateHelper.computeSnapshot(
            title = title,
            artist = artist,
            isPlaying = isPlaying,
            posMs = posMs,
            durMs = durMs,
            defaultLabel = getString(R.string.qs_tile_label),
            playingLabel = getString(R.string.player_state_playing),
            pausedLabel = getString(R.string.player_state_paused),
            openStudioLabel = getString(R.string.qs_tile_open_studio)
        )
        tile.state = snap.tileState
        tile.label = snap.label
        tile.icon = Icon.createWithResource(this, R.drawable.ic_uao_tile_wave)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = snap.subtitle
        }
        runCatching { tile.updateTile() }
    }

    companion object {
        fun requestRefresh(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestListeningState(
                        context.applicationContext,
                        ComponentName(context.applicationContext, UaoQuickTileService::class.java)
                    )
                }
            }
        }
    }
}
