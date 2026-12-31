package com.example.core.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.R
import com.example.core.playback.UaoPlaybackService
import com.example.core.runtime.UaoErrorLogStore

data class StudioWidgetUiModel(
    val title: String,
    val subtitle: String,
    val isPlaying: Boolean,
    val hasActiveTrack: Boolean
)

object UaoStudioWidgetStateHelper {
    fun buildModel(
        title: String,
        artist: String,
        isPlaying: Boolean,
        posMs: Long,
        durMs: Long,
        idleTitle: String,
        idleSubtitle: String,
        playingLabel: String,
        pausedLabel: String
    ): StudioWidgetUiModel {
        val hasTrack = title.isNotBlank() && (isPlaying || posMs > 0L || durMs > 0L)
        if (!hasTrack) {
            return StudioWidgetUiModel(
                title = idleTitle,
                subtitle = idleSubtitle,
                isPlaying = false,
                hasActiveTrack = false
            )
        }
        val stateTxt = if (isPlaying) playingLabel else pausedLabel
        val timeSegment = if (durMs > 0L) {
            "${UaoQuickTileStateHelper.formatTimeMs(posMs.coerceAtMost(durMs))} / ${UaoQuickTileStateHelper.formatTimeMs(durMs)}"
        } else ""
        val sub = buildString {
            append(stateTxt)
            if (timeSegment.isNotEmpty()) append(" · ").append(timeSegment)
            if (artist.isNotBlank()) append(" · ").append(artist.trim())
        }
        return StudioWidgetUiModel(
            title = title.trim(),
            subtitle = sub,
            isPlaying = isPlaying,
            hasActiveTrack = true
        )
    }
}

class UaoStudioWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { widgetId ->
            runCatching {
                appWidgetManager.updateAppWidget(widgetId, buildRemoteViews(context))
            }.onFailure { err ->
                UaoErrorLogStore.log(context, "WIDGET", "Mise à jour widget impossible : ${err.message}", err)
            }
        }
    }

    companion object {
        fun buildRemoteViews(context: Context): RemoteViews {
            val (title, artist, _) = UaoPlaybackService.snapshotMetadata()
            val (isPlaying, posMs, durMs) = UaoPlaybackService.snapshotPlayback()
            val model = UaoStudioWidgetStateHelper.buildModel(
                title = title,
                artist = artist,
                isPlaying = isPlaying,
                posMs = posMs,
                durMs = durMs,
                idleTitle = context.getString(R.string.widget_idle_title),
                idleSubtitle = context.getString(R.string.widget_idle_subtitle),
                playingLabel = context.getString(R.string.player_state_playing),
                pausedLabel = context.getString(R.string.player_state_paused)
            )

            val views = RemoteViews(context.packageName, R.layout.widget_uao_studio)
            views.setTextViewText(R.id.widget_title, model.title)
            views.setTextViewText(R.id.widget_subtitle, model.subtitle)
            views.setImageViewResource(
                R.id.widget_btn_play_pause,
                if (model.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            )

            val openPlayerPi = PendingIntent.getActivity(
                context,
                501,
                UaoLaunchRouter.buildLaunchIntent(context, UaoLaunchTarget.PLAYER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_logo, openPlayerPi)
            views.setOnClickPendingIntent(R.id.widget_track_info, openPlayerPi)

            val quickActionsPi = PendingIntent.getActivity(
                context,
                502,
                UaoLaunchRouter.buildLaunchIntent(context, UaoLaunchTarget.QUICK_ACTIONS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_quick_actions, quickActionsPi)

            if (model.hasActiveTrack) {
                val prevPi = PendingIntent.getService(
                    context,
                    503,
                    Intent(context, UaoPlaybackService::class.java).setAction(UaoPlaybackService.ACTION_PREV),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val togglePi = PendingIntent.getService(
                    context,
                    504,
                    Intent(context, UaoPlaybackService::class.java).setAction(UaoPlaybackService.ACTION_TOGGLE_PAUSE),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val nextPi = PendingIntent.getService(
                    context,
                    505,
                    Intent(context, UaoPlaybackService::class.java).setAction(UaoPlaybackService.ACTION_NEXT),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_btn_prev, prevPi)
                views.setOnClickPendingIntent(R.id.widget_btn_play_pause, togglePi)
                views.setOnClickPendingIntent(R.id.widget_btn_next, nextPi)
            } else {
                views.setOnClickPendingIntent(R.id.widget_btn_prev, openPlayerPi)
                views.setOnClickPendingIntent(R.id.widget_btn_play_pause, openPlayerPi)
                views.setOnClickPendingIntent(R.id.widget_btn_next, openPlayerPi)
            }

            return views
        }

        fun requestRefresh(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                val manager = AppWidgetManager.getInstance(appCtx) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(appCtx, UaoStudioWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = buildRemoteViews(appCtx)
                ids.forEach { id -> manager.updateAppWidget(id, views) }
            }
        }
    }
}
