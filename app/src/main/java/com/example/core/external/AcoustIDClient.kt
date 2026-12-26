package com.example.core.external

import android.content.Context
import com.example.core.ai.AIProviderManager
import com.example.core.ai.MultiAiHttpClient
import com.example.core.ai.NetworkPurpose
import com.example.core.ai.PrivacyNetworkGuard
import com.example.core.ai.SecureKeyVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class AcoustIdRecordingCandidate(
    val recordingMbid: String,
    val title: String,
    val artistName: String,
    val artistMbid: String?,
    val releaseGroupMbid: String?,
    val releaseTitle: String?
)

data class AcoustIdLookupMatch(
    val acoustId: String,
    val score: Double,
    val recordings: List<AcoustIdRecordingCandidate>
)

data class AcoustIdResponse(
    val status: String, // "ok" | "error" | "blocked_consent" | "missing_key" | "chromaprint_unavailable"
    val httpCode: Int,
    val matches: List<AcoustIdLookupMatch>,
    val submissionId: String? = null,
    val diagnosticMessage: String
)

/**
 * Real AcoustID v2 HTTP Client (`https://api.acoustid.org/v2/`).
 * Enforces explicit consent before sending fingerprint data externally and isolates user API keys
 * inside [SecureKeyVault]. Never invents fake AcoustID or MBID identifiers.
 */
object AcoustIDClient {

    private const val DEFAULT_BASE_URL = "https://api.acoustid.org/v2"

    suspend fun lookupByFingerprint(
        context: Context,
        chromaprintFingerprint: String?,
        durationSeconds: Int,
        explicitConsentOverride: Boolean? = null,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): AcoustIdResponse = withContext(Dispatchers.IO) {
        val targetUrl = "${baseUrl.trimEnd('/')}/lookup"
        val policy = PrivacyNetworkGuard.evaluateRequest(
            context = context,
            targetUrl = targetUrl,
            purpose = NetworkPurpose.ACOUSTID_LOOKUP,
            explicitConsentOverride = explicitConsentOverride
        )
        if (!policy.allowed) {
            return@withContext AcoustIdResponse(
                status = "blocked_consent",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = policy.reason
            )
        }

        val fp = chromaprintFingerprint?.trim().orEmpty()
        if (fp.isEmpty()) {
            return@withContext AcoustIdResponse(
                status = "chromaprint_unavailable",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = "Chromaprint (fpcalc) fingerprint is not available; real AcoustID lookup cannot execute without Chromaprint."
            )
        }

        val apiKey = SecureKeyVault.readSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext AcoustIdResponse(
                status = "missing_key",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = "AcoustID client API key is not configured in Keystore vault."
            )
        }

        val body = FormBody.Builder()
            .add("client", apiKey)
            .add("duration", durationSeconds.coerceAtLeast(1).toString())
            .add("fingerprint", fp)
            .add("meta", "recordings releasegroups compress")
            .build()

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/lookup")
            .post(body)
            .build()

        executeLookupCall(httpClient, req, apiKey)
    }

    suspend fun submitFingerprint(
        context: Context,
        userApiKey: String,
        chromaprintFingerprint: String?,
        durationSeconds: Int,
        trackTitle: String,
        artistName: String,
        albumName: String = "",
        mbRecordingId: String = "",
        explicitConsentOverride: Boolean? = null,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): AcoustIdResponse = withContext(Dispatchers.IO) {
        val targetUrl = "${baseUrl.trimEnd('/')}/submit"
        val policy = PrivacyNetworkGuard.evaluateRequest(
            context = context,
            targetUrl = targetUrl,
            purpose = NetworkPurpose.ACOUSTID_LOOKUP,
            explicitConsentOverride = explicitConsentOverride
        )
        if (!policy.allowed) {
            return@withContext AcoustIdResponse(
                status = "blocked_consent",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = policy.reason
            )
        }

        val fp = chromaprintFingerprint?.trim().orEmpty()
        if (fp.isEmpty()) {
            return@withContext AcoustIdResponse(
                status = "chromaprint_unavailable",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = "Chromaprint fingerprint is unavailable for submission."
            )
        }

        val clientKey = SecureKeyVault.readSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT)?.trim().orEmpty()
        if (clientKey.isEmpty() || userApiKey.isBlank()) {
            return@withContext AcoustIdResponse(
                status = "missing_key",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = "AcoustID client key and user submission key are required."
            )
        }

        val form = FormBody.Builder()
            .add("client", clientKey)
            .add("user", userApiKey.trim())
            .add("duration.0", durationSeconds.coerceAtLeast(1).toString())
            .add("fingerprint.0", fp)
            .apply {
                if (trackTitle.isNotBlank()) add("track.0", trackTitle.trim())
                if (artistName.isNotBlank()) add("artist.0", artistName.trim())
                if (albumName.isNotBlank()) add("album.0", albumName.trim())
                if (mbRecordingId.isNotBlank()) add("mbid.0", mbRecordingId.trim())
            }
            .build()

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/submit")
            .post(form)
            .build()

        val timedClient = PrivacyNetworkGuard.hardenClient(httpClient).newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
        try {
            timedClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code in 300..399) {
                    return@withContext AcoustIdResponse("error", resp.code, emptyList(), diagnosticMessage = "HTTP redirect (${resp.code}) blocked by privacy guard.")
                }
                if (!resp.isSuccessful) {
                    val safe = SecureKeyVault.redactSecrets(raw, listOf(clientKey, userApiKey))
                    val prefix = if (resp.code == 429) "Rate limit / quota (HTTP 429)" else "HTTP ${resp.code}"
                    return@withContext AcoustIdResponse("error", resp.code, emptyList(), diagnosticMessage = "$prefix: $safe")
                }
                val root = JSONObject(raw)
                val status = root.optString("status", "error")
                val subs = root.optJSONArray("submissions")
                val subId = subs?.optJSONObject(0)?.optString("id")?.ifBlank { null }
                AcoustIdResponse(
                    status = status,
                    httpCode = resp.code,
                    matches = emptyList(),
                    submissionId = subId,
                    diagnosticMessage = if (status == "ok") "Submitted to AcoustID (id=${subId ?: "pending"})" else "AcoustID status: $status"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JSONException) {
            AcoustIdResponse("error", 0, emptyList(), diagnosticMessage = "Malformed JSON response from AcoustID: ${e.message ?: "invalid JSON"}")
        } catch (e: IOException) {
            val safe = SecureKeyVault.redactSecrets(e.message ?: "Network error", listOf(clientKey, userApiKey))
            AcoustIdResponse("error", 0, emptyList(), diagnosticMessage = safe)
        }
    }

    suspend fun checkSubmissionStatus(
        context: Context,
        submissionId: String,
        explicitConsentOverride: Boolean? = null,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = MultiAiHttpClient.sharedClient
    ): AcoustIdResponse = withContext(Dispatchers.IO) {
        val statusUrlBase = "${baseUrl.trimEnd('/')}/submission_status"
        val policy = PrivacyNetworkGuard.evaluateRequest(
            context = context,
            targetUrl = statusUrlBase,
            purpose = NetworkPurpose.ACOUSTID_LOOKUP,
            explicitConsentOverride = explicitConsentOverride
        )
        if (!policy.allowed) {
            return@withContext AcoustIdResponse(
                status = "blocked_consent",
                httpCode = 0,
                matches = emptyList(),
                diagnosticMessage = policy.reason
            )
        }
        val clientKey = SecureKeyVault.readSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT)?.trim().orEmpty()
        if (clientKey.isEmpty()) {
            return@withContext AcoustIdResponse("missing_key", 0, emptyList(), diagnosticMessage = "AcoustID client API key missing.")
        }
        val encodedKey = URLEncoder.encode(clientKey, "UTF-8")
        val encodedId = URLEncoder.encode(submissionId.trim(), "UTF-8")
        val req = Request.Builder()
            .url("$statusUrlBase?client=$encodedKey&id=$encodedId")
            .get()
            .build()
        executeLookupCall(httpClient, req, clientKey, defaultSubmissionId = submissionId)
    }

    private fun executeLookupCall(
        httpClient: OkHttpClient,
        req: Request,
        secretToRedact: String,
        defaultSubmissionId: String? = null
    ): AcoustIdResponse {
        val client = PrivacyNetworkGuard.hardenClient(httpClient).newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code in 300..399) {
                    return AcoustIdResponse("error", resp.code, emptyList(), diagnosticMessage = "HTTP redirect (${resp.code}) blocked by privacy guard.")
                }
                if (!resp.isSuccessful) {
                    val safe = SecureKeyVault.redactSecrets(raw, listOf(secretToRedact))
                    val prefix = if (resp.code == 429) "Rate limit / quota (HTTP 429)" else "HTTP ${resp.code}"
                    return AcoustIdResponse("error", resp.code, emptyList(), diagnosticMessage = "$prefix: $safe")
                }
                val root = JSONObject(raw)
                val status = root.optString("status", "error")
                if (status != "ok") {
                    val err = root.optJSONObject("error")?.optString("message").orEmpty()
                    return AcoustIdResponse("error", resp.code, emptyList(), diagnosticMessage = "AcoustID error: ${SecureKeyVault.redactSecrets(err, listOf(secretToRedact))}")
                }
                val resultsArr = root.optJSONArray("results")
                val matches = buildList {
                    if (resultsArr != null) {
                        for (i in 0 until resultsArr.length()) {
                            val r = resultsArr.optJSONObject(i) ?: continue
                            val id = r.optString("id").ifBlank { continue }
                            val score = r.optDouble("score", 0.0)
                            val recsArr = r.optJSONArray("recordings")
                            val recs = buildList {
                                if (recsArr != null) {
                                    for (j in 0 until recsArr.length()) {
                                        val rec = recsArr.optJSONObject(j) ?: continue
                                        val mbid = rec.optString("id").ifBlank { continue }
                                        val title = rec.optString("title")
                                        val artistsArr = rec.optJSONArray("artists")
                                        val firstArtist = artistsArr?.optJSONObject(0)
                                        val rgs = rec.optJSONArray("releasegroups")
                                        val firstRg = rgs?.optJSONObject(0)
                                        add(
                                            AcoustIdRecordingCandidate(
                                                recordingMbid = mbid,
                                                title = title,
                                                artistName = firstArtist?.optString("name").orEmpty(),
                                                artistMbid = firstArtist?.optString("id")?.ifBlank { null },
                                                releaseGroupMbid = firstRg?.optString("id")?.ifBlank { null },
                                                releaseTitle = firstRg?.optString("title")?.ifBlank { null }
                                            )
                                        )
                                    }
                                }
                            }
                            add(AcoustIdLookupMatch(id, score, recs))
                        }
                    }
                }
                AcoustIdResponse(
                    status = "ok",
                    httpCode = resp.code,
                    matches = matches,
                    submissionId = defaultSubmissionId,
                    diagnosticMessage = "${matches.size} AcoustID candidate(s) returned."
                )
            }
        } catch (e: JSONException) {
            AcoustIdResponse("error", 0, emptyList(), diagnosticMessage = "Malformed JSON response from AcoustID: ${e.message ?: "invalid JSON"}")
        } catch (e: IOException) {
            val safe = SecureKeyVault.redactSecrets(e.message ?: "Network error", listOf(secretToRedact))
            AcoustIdResponse("error", 0, emptyList(), diagnosticMessage = safe)
        }
    }
}
