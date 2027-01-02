package com.example.core.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState as PlatformPlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.core.live.LiveAudioPlayer
import com.example.core.metadata.TrackArtworkCache
import java.util.concurrent.Executors

/**
 * Foreground MediaPlayback Service + Android platform [MediaSession] integration.
 * - Offloads artwork bitmap decoding to a background executor to eliminate UI jank/ANRs.
 * - Caches the last decoded notification artwork bitmap so rapid state updates are instantaneous.
 * - Guards Android 12+ foreground service starts safely when playback is paused/stopped.
 */
class UaoPlaybackService : Service() {

    private var mediaSession: MediaSession? = null
    private val mainHandler by lazy { runCatching { Handler(Looper.getMainLooper()) }.getOrNull() }
    @Volatile
    private var lastLoadedArtworkPath: String? = null
    @Volatile
    private var lastLoadedArtworkBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        isServiceActive = true
        ensureChannel(this)
        mediaSession = MediaSession(this, "UaoSystemMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    if (lastIsLive) {
                        if (LiveAudioPlayer.status.value.isPaused) LiveAudioPlayer.togglePause()
                    } else {
                        onTogglePauseCallback?.invoke()
                    }
                }

                override fun onPause() {
                    if (lastIsLive) {
                        if (LiveAudioPlayer.status.value.isPlaying) LiveAudioPlayer.togglePause()
                    } else {
                        onTogglePauseCallback?.invoke()
                    }
                }

                override fun onStop() {
                    stopActivePlaybackAndService()
                }

                override fun onSkipToNext() {
                    onNextCallback?.invoke()
                }

                override fun onSkipToPrevious() {
                    onPrevCallback?.invoke()
                }

                override fun onSeekTo(pos: Long) {
                    if (lastIsLive) {
                        LiveAudioPlayer.seekToMs(pos)
                    } else {
                        onSeekCallback?.invoke(pos.toInt())
                    }
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_PAUSE -> {
                if (lastIsLive) LiveAudioPlayer.togglePause() else onTogglePauseCallback?.invoke()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                onPrevCallback?.invoke()
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                onNextCallback?.invoke()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopActivePlaybackAndService()
                return START_NOT_STICKY
            }
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: lastTitle
        val artist = intent?.getStringExtra(EXTRA_ARTIST) ?: lastArtist
        val album = intent?.getStringExtra(EXTRA_ALBUM) ?: lastAlbum
        val artworkPath = intent?.getStringExtra(EXTRA_ARTWORK_PATH) ?: lastArtworkPath
        val speed = intent?.getFloatExtra(EXTRA_SPEED, lastSpeed) ?: lastSpeed
        val isPlaying = intent?.getBooleanExtra(EXTRA_IS_PLAYING, lastIsPlaying) ?: lastIsPlaying
        val isPaused = intent?.getBooleanExtra(EXTRA_IS_PAUSED, lastIsPaused) ?: lastIsPaused
        val posMs = intent?.getLongExtra(EXTRA_POS_MS, lastPosMs) ?: lastPosMs
        val durMs = intent?.getLongExtra(EXTRA_DUR_MS, lastDurMs) ?: lastDurMs

        val cachedBitmap = if (artworkPath == lastLoadedArtworkPath) lastLoadedArtworkBitmap else null
        updateSessionState(title, artist, album, cachedBitmap, speed, isPlaying, isPaused, posMs, durMs)
        val notification = buildNotification(title, artist, cachedBitmap, isPlaying)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Throwable) {
            // Safe fallback if system disallows startForeground in unit tests
        }

        // Load new notification artwork off the main thread and refresh notification when ready
        if (!artworkPath.isNullOrBlank() && artworkPath != lastLoadedArtworkPath && (isPlaying || isPaused)) {
            artworkExecutor.execute {
                val bmp = runCatching {
                    TrackArtworkCache.loadNotificationBitmap(artworkPath, maxDimPx = 384)
                }.getOrNull()
                if (artworkPath != lastArtworkPath) return@execute
                lastLoadedArtworkPath = artworkPath
                lastLoadedArtworkBitmap = bmp
                val refresh = Runnable {
                    if (mediaSession == null) return@Runnable
                    updateSessionState(lastTitle, lastArtist, lastAlbum, bmp, lastSpeed, lastIsPlaying, lastIsPaused, lastPosMs, lastDurMs)
                    val updatedNotif = buildNotification(lastTitle, lastArtist, bmp, lastIsPlaying)
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    runCatching { nm?.notify(NOTIF_ID, updatedNotif) }
                }
                mainHandler?.post(refresh)
            }
        } else if (artworkPath.isNullOrBlank()) {
            lastLoadedArtworkPath = null
            lastLoadedArtworkBitmap = null
        }

        if (!isPlaying && !isPaused) {
            stopForegroundCompat()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun stopActivePlaybackAndService() {
        LiveAudioPlayer.stop()
        onStopCallback?.invoke()
        lastIsPlaying = false
        lastIsPaused = false
        lastPosMs = 0L
        com.example.core.system.UaoStudioWidgetProvider.requestRefresh(this)
        com.example.core.system.UaoQuickTileService.requestRefresh(this)
        stopForegroundCompat()
        stopSelf()
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    private fun updateSessionState(
        title: String,
        artist: String,
        album: String,
        artworkBitmap: Bitmap?,
        speed: Float,
        isPlaying: Boolean,
        isPaused: Boolean,
        posMs: Long,
        durMs: Long
    ) {
        val session = mediaSession ?: return
        val stateCode = when {
            isPlaying -> PlatformPlaybackState.STATE_PLAYING
            isPaused -> PlatformPlaybackState.STATE_PAUSED
            else -> PlatformPlaybackState.STATE_STOPPED
        }
        val actions = PlatformPlaybackState.ACTION_PLAY or
            PlatformPlaybackState.ACTION_PAUSE or
            PlatformPlaybackState.ACTION_PLAY_PAUSE or
            PlatformPlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlatformPlaybackState.ACTION_SKIP_TO_NEXT or
            PlatformPlaybackState.ACTION_STOP or
            PlatformPlaybackState.ACTION_SEEK_TO
        session.setPlaybackState(
            PlatformPlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, posMs.coerceAtLeast(0L), if (isPlaying) speed.coerceIn(0.5f, 2.0f) else 0f)
                .build()
        )
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title.ifBlank { getString(com.example.R.string.app_name) })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist.ifBlank { getString(com.example.R.string.player_unknown_artist) })
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durMs.coerceAtLeast(0L))
        if (artworkBitmap != null) {
            meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artworkBitmap)
        }
        session.setMetadata(meta.build())
    }

    private fun buildNotification(
        title: String,
        artist: String,
        artworkBitmap: Bitmap?,
        isPlaying: Boolean
    ): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this, 0, launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prevPi = PendingIntent.getService(
            this, 3, Intent(this, UaoPlaybackService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val togglePi = PendingIntent.getService(
            this, 1, Intent(this, UaoPlaybackService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextPi = PendingIntent.getService(
            this, 4, Intent(this, UaoPlaybackService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 2, Intent(this, UaoPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val toggleLabel = if (isPlaying) "Pause" else "Play"

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder.setContentTitle(title.ifBlank { getString(com.example.R.string.app_name) })
            .setContentText(
                artist.ifBlank {
                    if (lastIsLive) getString(com.example.R.string.player_live_engine)
                    else getString(com.example.R.string.player_unknown_artist)
                }
            )
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(contentPi)
            .setOngoing(isPlaying)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_previous), getString(com.example.R.string.player_prev), prevPi).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, toggleIcon), toggleLabel, togglePi).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_next), getString(com.example.R.string.player_next), nextPi).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), getString(com.example.R.string.cd_stop), stopPi).build())

        if (artworkBitmap != null) {
            builder.setLargeIcon(artworkBitmap)
        }

        mediaSession?.let { session ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        }
        return builder.build()
    }

    override fun onDestroy() {
        isServiceActive = false
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "uao_playback"
        const val NOTIF_ID = 4402
        const val ACTION_TOGGLE_PAUSE = "com.example.uao.action.TOGGLE_PAUSE"
        const val ACTION_PREV = "com.example.uao.action.PREV_TRACK"
        const val ACTION_NEXT = "com.example.uao.action.NEXT_TRACK"
        const val ACTION_STOP = "com.example.uao.action.STOP_PLAYBACK"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_ARTIST = "extra_artist"
        private const val EXTRA_ALBUM = "extra_album"
        private const val EXTRA_ARTWORK_PATH = "extra_artwork_path"
        private const val EXTRA_SPEED = "extra_speed"
        private const val EXTRA_IS_PLAYING = "extra_playing"
        private const val EXTRA_IS_PAUSED = "extra_paused"
        private const val EXTRA_POS_MS = "extra_pos"
        private const val EXTRA_DUR_MS = "extra_dur"

        private val artworkExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "uao-notif-art").apply { isDaemon = true }
        }

        @Volatile var onTogglePauseCallback: (() -> Unit)? = null
        @Volatile var onPrevCallback: (() -> Unit)? = null
        @Volatile var onNextCallback: (() -> Unit)? = null
        @Volatile var onStopCallback: (() -> Unit)? = null
        @Volatile var onSeekCallback: ((Int) -> Unit)? = null

        @Volatile private var isServiceActive: Boolean = false
        @Volatile private var lastTitle: String = "UAO Audio"
        @Volatile private var lastArtist: String = ""
        @Volatile private var lastAlbum: String = ""
        @Volatile private var lastArtworkPath: String? = null
        @Volatile private var lastSpeed: Float = 1.0f
        @Volatile private var lastIsPlaying: Boolean = false
        @Volatile private var lastIsPaused: Boolean = false
        @Volatile private var lastPosMs: Long = 0L
        @Volatile private var lastDurMs: Long = 0L
        @Volatile private var lastIsLive: Boolean = false

        fun snapshotMetadata(): Triple<String, String, String?> =
            Triple(lastTitle, lastArtist, lastArtworkPath)

        fun snapshotPlayback(): Triple<Boolean, Long, Long> =
            Triple(lastIsPlaying, lastPosMs, lastDurMs)

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "UAO Audio Playback", NotificationManager.IMPORTANCE_LOW).apply {
                            description = "Playback & MediaSession lockscreen controls"
                        }
                    )
                }
            }
        }

        fun syncPlayback(
            context: Context?,
            title: String,
            isPlaying: Boolean,
            isPaused: Boolean,
            positionMs: Long,
            durationMs: Long,
            isLiveEngine: Boolean,
            artist: String = "",
            album: String = "",
            artworkPath: String? = null,
            playbackSpeed: Float = 1.0f
        ) {
            val ctx = context?.applicationContext ?: return
            lastTitle = title
            lastArtist = artist
            lastAlbum = album
            lastArtworkPath = artworkPath
            lastSpeed = playbackSpeed
            lastIsPlaying = isPlaying
            lastIsPaused = isPaused
            lastPosMs = positionMs
            lastDurMs = durationMs
            lastIsLive = isLiveEngine

            runCatching {
                val intent = Intent(ctx, UaoPlaybackService::class.java).apply {
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_ARTIST, artist)
                    putExtra(EXTRA_ALBUM, album)
                    putExtra(EXTRA_ARTWORK_PATH, artworkPath)
                    putExtra(EXTRA_SPEED, playbackSpeed)
                    putExtra(EXTRA_IS_PLAYING, isPlaying)
                    putExtra(EXTRA_IS_PAUSED, isPaused)
                    putExtra(EXTRA_POS_MS, positionMs)
                    putExtra(EXTRA_DUR_MS, durationMs)
                }
                if (isPlaying || (isPaused && isServiceActive)) {
                    ContextCompat.startForegroundService(ctx, intent)
                } else if (!isPlaying && !isPaused && isServiceActive) {
                    ctx.stopService(Intent(ctx, UaoPlaybackService::class.java))
                }
            }.onFailure { err ->
                com.example.core.runtime.UaoErrorLogStore.log(
                    ctx,
                    "PLAYBACK_SERVICE",
                    "Démarrage notification lecture bloqué : ${err.message}",
                    err
                )
            }
            com.example.core.system.UaoStudioWidgetProvider.requestRefresh(ctx)
            com.example.core.system.UaoQuickTileService.requestRefresh(ctx)
        }
    }
}
