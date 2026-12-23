package com.example.core.playback

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

enum class RepeatMode(val label: String) {
    OFF("Off"),
    ONE("Repeat One"),
    ALL("Repeat All")
}

data class PlayerGestureConfig(
    val swipeUpForNowPlaying: Boolean = true,
    val swipeLeftToRightForQueue: Boolean = true,
    val swipeRightToLeftForIntel: Boolean = true
)

data class PlaybackHistoryEntry(
    val trackId: Long,
    val displayName: String,
    val playedAtMs: Long
)

data class SmartQueueState(
    val queueTrackIds: List<Long> = emptyList(),
    val currentIndex: Int = -1,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffleEnabled: Boolean = false,
    val playbackSpeed: Float = 1.0f
) {
    val currentTrackId: Long?
        get() = queueTrackIds.getOrNull(currentIndex)
}

/**
 * V9 VLC-Class Queue, Favorites, Resume Positions, History & Gesture Preferences Controller.
 * Coordinates directly with [AbAudioPlayer] and [UaoPlaybackService] — zero duplicate audio player.
 */
object SmartPlaybackQueue {

    private const val PREFS = "uao_v9_smart_player"
    private const val KEY_FAVORITES = "favorites_json"
    private const val KEY_RESUME = "resume_positions_json"
    private const val KEY_HISTORY = "playback_history_json"
    private const val KEY_GESTURES = "gesture_config_json"

    private val SUPPORTED_LOCAL_EXTENSIONS = setOf("wav", "flac", "mp3", "m4a", "aac", "ogg", "opus")

    fun isExtensionSupported(extension: String): Boolean =
        extension.trim().lowercase().removePrefix(".") in SUPPORTED_LOCAL_EXTENSIONS

    fun nextIndex(state: SmartQueueState, randomIndexProvider: (Int) -> Int = { (0 until it).random() }): Int {
        val size = state.queueTrackIds.size
        if (size == 0) return -1
        if (state.repeatMode == RepeatMode.ONE && state.currentIndex in 0 until size) return state.currentIndex
        if (state.shuffleEnabled && size > 1) {
            var candidate = randomIndexProvider(size).coerceIn(0, size - 1)
            if (candidate == state.currentIndex) candidate = (candidate + 1) % size
            return candidate
        }
        val next = state.currentIndex + 1
        return when {
            next < size -> next
            state.repeatMode == RepeatMode.ALL -> 0
            else -> -1
        }
    }

    fun previousIndex(state: SmartQueueState): Int {
        val size = state.queueTrackIds.size
        if (size == 0) return -1
        val prev = state.currentIndex - 1
        return when {
            prev >= 0 -> prev
            state.repeatMode == RepeatMode.ALL -> size - 1
            else -> 0
        }
    }

    fun cycleRepeatMode(current: RepeatMode): RepeatMode = when (current) {
        RepeatMode.OFF -> RepeatMode.ALL
        RepeatMode.ALL -> RepeatMode.ONE
        RepeatMode.ONE -> RepeatMode.OFF
    }

    fun cyclePlaybackSpeed(current: Float): Float = when {
        current < 0.8f -> 1.0f
        current < 1.1f -> 1.25f
        current < 1.4f -> 1.5f
        current < 1.8f -> 2.0f
        else -> 0.75f
    }

    // --- Favorites ---
    fun loadFavorites(context: Context): Set<Long> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FAVORITES, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildSet { for (i in 0 until arr.length()) add(arr.getLong(i)) }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun toggleFavorite(context: Context, trackId: Long): Set<Long> {
        val cur = loadFavorites(context).toMutableSet()
        if (!cur.add(trackId)) cur.remove(trackId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_FAVORITES, JSONArray(cur.toList()).toString())
        }
        return cur
    }

    // --- Resume Positions ---
    fun saveResumePosition(context: Context, trackId: Long, positionMs: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val obj = try { JSONObject(prefs.getString(KEY_RESUME, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        if (positionMs <= 1000) obj.remove(trackId.toString()) else obj.put(trackId.toString(), positionMs)
        prefs.edit { putString(KEY_RESUME, obj.toString()) }
    }

    fun loadResumePosition(context: Context, trackId: Long): Int {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RESUME, "{}") ?: "{}"
        return try { JSONObject(raw).optInt(trackId.toString(), 0) } catch (_: Exception) { 0 }
    }

    // --- Playback History ---
    fun recordPlayback(context: Context, trackId: Long, displayName: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = try { JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val next = JSONArray().put(
            JSONObject()
                .put("trackId", trackId)
                .put("displayName", displayName)
                .put("playedAtMs", System.currentTimeMillis())
        )
        for (i in 0 until minOf(arr.length(), 99)) {
            val prev = arr.optJSONObject(i) ?: continue
            if (prev.optLong("trackId") != trackId) next.put(prev)
        }
        prefs.edit { putString(KEY_HISTORY, next.toString()) }
    }

    fun loadPlaybackHistory(context: Context): List<PlaybackHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        PlaybackHistoryEntry(
                            trackId = o.optLong("trackId"),
                            displayName = o.optString("displayName"),
                            playedAtMs = o.optLong("playedAtMs")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --- Gesture Config ---
    fun loadGestureConfig(context: Context): PlayerGestureConfig {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_GESTURES, null) ?: return PlayerGestureConfig()
        return try {
            val o = JSONObject(raw)
            PlayerGestureConfig(
                swipeUpForNowPlaying = o.optBoolean("swipeUpForNowPlaying", true),
                swipeLeftToRightForQueue = o.optBoolean("swipeLeftToRightForQueue", true),
                swipeRightToLeftForIntel = o.optBoolean("swipeRightToLeftForIntel", true)
            )
        } catch (_: Exception) {
            PlayerGestureConfig()
        }
    }

    fun saveGestureConfig(context: Context, cfg: PlayerGestureConfig) {
        val obj = JSONObject()
            .put("swipeUpForNowPlaying", cfg.swipeUpForNowPlaying)
            .put("swipeLeftToRightForQueue", cfg.swipeLeftToRightForQueue)
            .put("swipeRightToLeftForIntel", cfg.swipeRightToLeftForIntel)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY_GESTURES, obj.toString()) }
    }
}
