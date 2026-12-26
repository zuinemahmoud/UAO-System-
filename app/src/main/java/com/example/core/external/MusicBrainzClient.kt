package com.example.core.external

import android.content.Context
import com.example.core.ai.AIProviderManager
import com.example.core.ai.MultiAiHttpClient
import com.example.core.ai.NetworkPurpose
import com.example.core.ai.PrivacyNetworkGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

data class MusicBrainzQueryResult(
    val ok: Boolean,
    val httpCode: Int,
    val blockedByConsent: Boolean = false,
    val matches: List<ExternalTrackMatch> = emptyList(),
    val rawJson: String? = null,
    val diagnosticMessage: String
)

/**
 * Real MusicBrainz WS/2 JSON API Client.
 * - Sends compliant User-Agent identifying UAO System V7.
 * - Strictly enforces >= 1000 ms minimum spacing between WS/2 requests.
 * - Gates calls on explicit user consent and never fabricates MBIDs.
 */
object MusicBrainzClient : OpenMetadataConnector {

    override val connectorId: String = "musicbrainz"
    override val displayName: String = "MusicBrainz WS/2"
    override val requiresApiKey: Boolean = false

    const val USER_AGENT = "UAOSystem/7.0 (https://github.com/zuinemahmoud/UAO-System-)"
    private const val DEFAULT_BASE_URL = "https://musicbrainz.org/ws/2"

    @Volatile
    private var lastRequestTimestampMs: Long = 0L
    private val rateLock = Any()

    override suspend fun searchByMetadata(
        context: Context,
        title: String,
        artist: String,
        album: String
    ): Result<List<ExternalTrackMatch>> {
        val res = searchRecordings(context, title, artist, album)
        return if (res.ok) Result.success(res.matches)
        else Result.failure(IOException(res.diagnosticMessage))
    }

    override suspend fun lookupByExternalId(
        context: Context,
        idType: String,
        idValue: String
    ): Result<ExternalTrackMatch?> {
        val res = when (idType.lowercase()) {
            "recording", "mbid" -> lookupRecording(context, idValue)
            "release" -> lookupRelease(context, idValue)
            else -> return Result.failure(IllegalArgumentException("Unsupported MusicBrainz lookup type: $idType"))
        }
        return if (res.ok) Result.success(res.matches.firstOrNull())
        else Result.failure(IOException(res.diagnosticMessage))
    }

    suspend fun searchRecordings(
        context: Context,
        title: String,
        artist: String = "",
        album: String = "",
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val qParts = buildList {
            if (title.isNotBlank()) add("recording:\"${title.trim()}\"")
            if (artist.isNotBlank()) add("artist:\"${artist.trim()}\"")
            if (album.isNotBlank()) add("release:\"${album.trim()}\"")
        }
        if (qParts.isEmpty()) {
            return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Provide at least title or artist for MusicBrainz search.")
        }
        val encoded = URLEncoder.encode(qParts.joinToString(" AND "), "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/recording/?query=$encoded&fmt=json&limit=10"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res

        return try {
            val root = JSONObject(res.rawJson)
            val arr = root.optJSONArray("recordings")
            val matches = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(parseRecordingObject(it)) }
                    }
                }
            }
            res.copy(matches = matches, diagnosticMessage = "${matches.size} MusicBrainz recording match(es).")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    suspend fun searchReleases(
        context: Context,
        albumTitle: String,
        artist: String = "",
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val qParts = buildList {
            if (albumTitle.isNotBlank()) add("release:\"${albumTitle.trim()}\"")
            if (artist.isNotBlank()) add("artist:\"${artist.trim()}\"")
        }
        if (qParts.isEmpty()) return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Release title required.")
        val encoded = URLEncoder.encode(qParts.joinToString(" AND "), "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/release/?query=$encoded&fmt=json&limit=10"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res
        return try {
            val root = JSONObject(res.rawJson)
            val arr = root.optJSONArray("releases")
            val matches = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(parseReleaseObject(it)) }
                    }
                }
            }
            res.copy(matches = matches, diagnosticMessage = "${matches.size} MusicBrainz release(s).")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    suspend fun searchArtists(
        context: Context,
        artistName: String,
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val clean = artistName.trim()
        if (clean.isEmpty()) return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Artist name required.")
        val encoded = URLEncoder.encode("artist:\"$clean\"", "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/artist/?query=$encoded&fmt=json&limit=10"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res
        return try {
            val arr = JSONObject(res.rawJson).optJSONArray("artists")
            val matches = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            ExternalTrackMatch(
                                sourceConnectorId = connectorId,
                                title = "",
                                artist = o.optString("name"),
                                musicBrainzArtistId = o.optString("id"),
                                confidence = (o.optDouble("score", 100.0) / 100.0).coerceIn(0.0, 1.0)
                            )
                        )
                    }
                }
            }
            res.copy(matches = matches, diagnosticMessage = "${matches.size} MusicBrainz artist(s).")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    suspend fun searchWorks(
        context: Context,
        workTitle: String,
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val clean = workTitle.trim()
        if (clean.isEmpty()) return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Work title required.")
        val encoded = URLEncoder.encode("work:\"$clean\"", "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/work/?query=$encoded&fmt=json&limit=10"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res
        return try {
            val arr = JSONObject(res.rawJson).optJSONArray("works")
            val matches = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val iswc = o.optJSONArray("iswcs")?.optString(0).orEmpty().ifBlank { o.optString("iswc") }
                        add(
                            ExternalTrackMatch(
                                sourceConnectorId = connectorId,
                                title = o.optString("title"),
                                artist = "",
                                iswc = iswc,
                                musicBrainzWorkId = o.optString("id"),
                                confidence = (o.optDouble("score", 100.0) / 100.0).coerceIn(0.0, 1.0)
                            )
                        )
                    }
                }
            }
            res.copy(matches = matches, diagnosticMessage = "${matches.size} MusicBrainz work(s).")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    suspend fun searchLabels(
        context: Context,
        labelName: String,
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val clean = labelName.trim()
        if (clean.isEmpty()) return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Label name required.")
        val encoded = URLEncoder.encode("label:\"$clean\"", "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/label/?query=$encoded&fmt=json&limit=10"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res
        return try {
            val arr = JSONObject(res.rawJson).optJSONArray("labels")
            val matches = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            ExternalTrackMatch(
                                sourceConnectorId = connectorId,
                                title = "",
                                artist = "",
                                publisherOrLabel = o.optString("name"),
                                musicBrainzLabelId = o.optString("id"),
                                confidence = (o.optDouble("score", 100.0) / 100.0).coerceIn(0.0, 1.0)
                            )
                        )
                    }
                }
            }
            res.copy(matches = matches, diagnosticMessage = "${matches.size} MusicBrainz label(s).")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    suspend fun lookupRecording(
        context: Context,
        recordingMbid: String,
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val cleanId = recordingMbid.trim()
        if (cleanId.isEmpty()) return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Recording MBID missing.")
        val url = "${baseUrl.trimEnd('/')}/recording/$cleanId?inc=artists+releases+isrcs+release-groups+work-rels&fmt=json"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res
        return try {
            val parsed = parseRecordingObject(JSONObject(res.rawJson))
            res.copy(matches = listOf(parsed), diagnosticMessage = "MusicBrainz recording lookup succeeded.")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    suspend fun lookupRelease(
        context: Context,
        releaseMbid: String,
        explicitConsentOverride: Boolean? = null,
        minIntervalMs: Long = 1000L,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): MusicBrainzQueryResult {
        val cleanId = releaseMbid.trim()
        if (cleanId.isEmpty()) return MusicBrainzQueryResult(false, 0, diagnosticMessage = "Release MBID missing.")
        val url = "${baseUrl.trimEnd('/')}/release/$cleanId?inc=artists+labels+release-groups+recordings&fmt=json"
        val res = executeGet(context, url, explicitConsentOverride, minIntervalMs, httpClient)
        if (!res.ok || res.rawJson == null) return res
        return try {
            val parsed = parseReleaseObject(JSONObject(res.rawJson))
            res.copy(matches = listOf(parsed), diagnosticMessage = "MusicBrainz release lookup succeeded.")
        } catch (e: JSONException) {
            res.copy(ok = false, matches = emptyList(), diagnosticMessage = "Malformed JSON from MusicBrainz: ${e.message ?: "invalid JSON"}")
        }
    }

    private suspend fun executeGet(
        context: Context,
        url: String,
        explicitConsentOverride: Boolean?,
        minIntervalMs: Long,
        httpClient: OkHttpClient
    ): MusicBrainzQueryResult = withContext(Dispatchers.IO) {
        val policy = PrivacyNetworkGuard.evaluateRequest(
            context = context,
            targetUrl = url,
            purpose = NetworkPurpose.MUSICBRAINZ_LOOKUP,
            explicitConsentOverride = explicitConsentOverride
        )
        if (!policy.allowed) {
            return@withContext MusicBrainzQueryResult(
                ok = false,
                httpCode = 0,
                blockedByConsent = true,
                diagnosticMessage = policy.reason
            )
        }

        // Rate-limit strictly per MusicBrainz guidelines (>= 1 request / sec)
        val waitMs = synchronized(rateLock) {
            val now = System.currentTimeMillis()
            val elapsed = now - lastRequestTimestampMs
            val wait = if (lastRequestTimestampMs > 0L && elapsed < minIntervalMs) minIntervalMs - elapsed else 0L
            lastRequestTimestampMs = now + wait
            wait
        }
        if (waitMs > 0L) delay(waitMs)

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        val client = PrivacyNetworkGuard.hardenClient(httpClient)
        try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code in 300..399) {
                    return@withContext MusicBrainzQueryResult(
                        ok = false,
                        httpCode = resp.code,
                        diagnosticMessage = "MusicBrainz HTTP redirect (${resp.code}) blocked by privacy guard."
                    )
                }
                if (!resp.isSuccessful) {
                    val label = when (resp.code) {
                        429 -> "MusicBrainz rate limit / quota (HTTP 429)"
                        503 -> "MusicBrainz temporarily unavailable (HTTP 503)"
                        else -> "MusicBrainz HTTP ${resp.code}"
                    }
                    return@withContext MusicBrainzQueryResult(
                        ok = false,
                        httpCode = resp.code,
                        diagnosticMessage = "$label: ${raw.take(180)}"
                    )
                }
                MusicBrainzQueryResult(
                    ok = true,
                    httpCode = resp.code,
                    rawJson = raw,
                    diagnosticMessage = "OK"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            MusicBrainzQueryResult(
                ok = false,
                httpCode = 0,
                diagnosticMessage = "MusicBrainz network error: ${e.message ?: "unknown"}"
            )
        }
    }

    private fun parseRecordingObject(o: JSONObject): ExternalTrackMatch {
        val recId = o.optString("id")
        val title = o.optString("title")
        val creditArr = o.optJSONArray("artist-credit")
        val firstCredit = creditArr?.optJSONObject(0)
        val artistObj = firstCredit?.optJSONObject("artist")
        val artistName = artistObj?.optString("name") ?: firstCredit?.optString("name").orEmpty()
        val artistId = artistObj?.optString("id").orEmpty()

        val relArr = o.optJSONArray("releases")
        val firstRel = relArr?.optJSONObject(0)
        val relId = firstRel?.optString("id").orEmpty()
        val albumTitle = firstRel?.optString("title").orEmpty()
        val relDate = firstRel?.optString("date").orEmpty().take(4)
        val rgId = firstRel?.optJSONObject("release-group")?.optString("id").orEmpty()

        val isrcArr = o.optJSONArray("isrcs")
        val isrc = isrcArr?.optString(0).orEmpty()

        var workId = ""
        val relsArr = o.optJSONArray("relations")
        if (relsArr != null) {
            for (i in 0 until relsArr.length()) {
                val rel = relsArr.optJSONObject(i) ?: continue
                if (rel.optString("target-type") == "work") {
                    workId = rel.optJSONObject("work")?.optString("id").orEmpty()
                    if (workId.isNotBlank()) break
                }
            }
        }

        val score = o.optDouble("score", 100.0) / 100.0
        return ExternalTrackMatch(
            sourceConnectorId = connectorId,
            title = title,
            artist = artistName,
            album = albumTitle,
            year = relDate,
            isrc = isrc,
            musicBrainzRecordingId = recId,
            musicBrainzReleaseId = relId,
            musicBrainzReleaseGroupId = rgId,
            musicBrainzArtistId = artistId,
            musicBrainzWorkId = workId,
            confidence = score.coerceIn(0.0, 1.0)
        )
    }

    private fun parseReleaseObject(o: JSONObject): ExternalTrackMatch {
        val relId = o.optString("id")
        val albumTitle = o.optString("title")
        val relDate = o.optString("date").take(4)
        val upc = o.optString("barcode")
        val creditArr = o.optJSONArray("artist-credit")
        val firstCredit = creditArr?.optJSONObject(0)
        val artistObj = firstCredit?.optJSONObject("artist")
        val artistName = artistObj?.optString("name") ?: firstCredit?.optString("name").orEmpty()
        val artistId = artistObj?.optString("id").orEmpty()
        val rgId = o.optJSONObject("release-group")?.optString("id").orEmpty()
        val labelInfoArr = o.optJSONArray("label-info")
        val firstLabel = labelInfoArr?.optJSONObject(0)?.optJSONObject("label")
        val labelName = firstLabel?.optString("name").orEmpty()
        val labelId = firstLabel?.optString("id").orEmpty()

        return ExternalTrackMatch(
            sourceConnectorId = connectorId,
            title = "",
            artist = artistName,
            album = albumTitle,
            year = relDate,
            publisherOrLabel = labelName,
            upc = upc,
            musicBrainzReleaseId = relId,
            musicBrainzReleaseGroupId = rgId,
            musicBrainzArtistId = artistId,
            musicBrainzLabelId = labelId,
            confidence = (o.optDouble("score", 100.0) / 100.0).coerceIn(0.0, 1.0)
        )
    }
}
