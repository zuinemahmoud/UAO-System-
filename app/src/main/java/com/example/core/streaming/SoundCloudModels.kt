package com.example.core.streaming

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class StreamContentOrigin(val label: String) {
    STREAMED("Streamed (Online)"),
    AUTHORIZED_DOWNLOAD("Authorized Download"),
    LOCAL_IMPORT("Local Import"),
    USER_ORIGINAL("User Original")
}

data class StreamingReferenceItem(
    val id: String,
    val platform: String,
    val title: String,
    val artist: String,
    val playlistName: String,
    val url: String,
    val origin: StreamContentOrigin = StreamContentOrigin.STREAMED,
    val addedAt: Long = System.currentTimeMillis()
)

/**
 * Modular interface allowing SoundCloud and future authorized streaming platforms
 * to plug in without mixing online playlists into the local audio library.
 */
interface StreamingPlatformAdapter {
    val platformId: String
    val platformName: String
    fun buildSearchUrl(query: String): String
    fun isValidPlatformUrl(url: String): Boolean
}

object SoundCloudAdapter : StreamingPlatformAdapter {
    override val platformId: String = "soundcloud"
    override val platformName: String = "SoundCloud"

    override fun buildSearchUrl(query: String): String {
        val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        return "https://soundcloud.com/search?q=$encoded"
    }

    override fun isValidPlatformUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("https://soundcloud.com/") ||
            lower.startsWith("https://on.soundcloud.com/") ||
            lower.startsWith("https://m.soundcloud.com/")
    }
}

/**
 * Separate JSON persistence for online references & playlists so they NEVER mix with
 * local imported audio files in UAO-DATA/MUSIC/.
 */
object SoundCloudReferenceStore {
    private const val FILE_NAME = "soundcloud_refs.json"

    fun load(dir: File): List<StreamingReferenceItem> {
        val file = File(dir, FILE_NAME)
        if (!file.exists() || file.length() == 0L) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val originName = o.optString("origin", StreamContentOrigin.STREAMED.name)
                    val origin = StreamContentOrigin.entries.firstOrNull { it.name == originName } ?: StreamContentOrigin.STREAMED
                    add(
                        StreamingReferenceItem(
                            id = o.optString("id"),
                            platform = o.optString("platform", "soundcloud"),
                            title = o.optString("title"),
                            artist = o.optString("artist"),
                            playlistName = o.optString("playlistName", "Saved References"),
                            url = o.optString("url"),
                            origin = origin,
                            addedAt = o.optLong("addedAt", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(dir: File, items: List<StreamingReferenceItem>) {
        dir.mkdirs()
        val arr = JSONArray().apply {
            items.forEach { item ->
                put(JSONObject().apply {
                    put("id", item.id)
                    put("platform", item.platform)
                    put("title", item.title)
                    put("artist", item.artist)
                    put("playlistName", item.playlistName)
                    put("url", item.url)
                    put("origin", item.origin.name)
                    put("addedAt", item.addedAt)
                })
            }
        }
        val tmp = File(dir, "$FILE_NAME.tmp")
        val target = File(dir, FILE_NAME)
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(arr.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }
}
