package com.example.core.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Purpose category for outbound HTTP calls so [PrivacyNetworkGuard] can enforce
 * strict offline mode and explicit per-category consent before any socket opens.
 */
enum class NetworkPurpose {
    AI_TEXT_METRICS,
    AI_AUDIO_OR_FINGERPRINT,
    MODEL_DISCOVERY,
    ACOUSTID_LOOKUP,
    MUSICBRAINZ_LOOKUP,
    PRIVATELM_PROBE
}

/**
 * Result of validating a target URL against UAO privacy and offline policies.
 */
data class NetworkPolicyDecision(
    val allowed: Boolean,
    val isLoopback: Boolean,
    val isLanPrivate: Boolean,
    val reason: String
)

/**
 * Single centralized network privacy & offline enforcement gateway.
 *
 * Guarantees:
 * - Strict URL parsing via OkHttp [HttpUrl] (no naive `startsWith` prefix checks).
 * - Rejects credentials embedded in URLs (`userInfo`, e.g. `http://localhost@evil.com`).
 * - Never trusts declarative provider types (`LOCAL_SERVER`) over the actual parsed host.
 * - Blocks redirects on hardened OkHttp clients so `Authorization` / `x-api-key` headers
 *   and strict offline rules cannot be bypassed via HTTP 301/302/307/308.
 * - Private RFC1918 LAN addresses (`10.x`, `172.16-31.x`, `192.168.x`) are allowed in
 *   strict offline mode ONLY when the user explicitly enables `allowLanEndpoints`.
 */
object PrivacyNetworkGuard {

    private val LOOPBACK_HOSTS = setOf(
        "127.0.0.1",
        "localhost",
        "::1",
        "0:0:0:0:0:0:0:1"
    )

    /**
     * Parses an HTTP/HTTPS URL strictly and rejects URLs with embedded `username` or `password`.
     */
    fun parseSafeHttpUrl(rawUrl: String): HttpUrl? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val parsed = trimmed.toHttpUrlOrNull() ?: return null
        val scheme = parsed.scheme.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        return parsed
    }

    /**
     * Returns `true` strictly when the parsed host is the local device loopback interface
     * (`127.0.0.1`, `localhost`, or IPv6 `::1`). Subdomains such as `localhost.attacker.com`
     * or `127.0.0.1.nip.io` return `false`.
     */
    fun isStrictlyLoopbackHost(rawUrl: String): Boolean {
        val url = parseSafeHttpUrl(rawUrl) ?: return false
        val host = url.host.trim().trim('[', ']').lowercase()
        return host in LOOPBACK_HOSTS
    }

    /**
     * Returns `true` strictly when the parsed host is an IPv4 RFC1918 private LAN literal
     * (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`).
     */
    fun isPrivateLanHost(rawUrl: String): Boolean {
        val url = parseSafeHttpUrl(rawUrl) ?: return false
        val host = url.host.trim()
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return false
            val v = part.toIntOrNull() ?: return false
            if (v !in 0..255) return false
            v
        }
        val a = octets[0]
        val b = octets[1]
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168)
    }

    /**
     * Checks whether [rawUrl] qualifies as local under the active LAN setting.
     */
    fun isAllowedLocalEndpoint(rawUrl: String, allowLanEndpoints: Boolean): Boolean {
        if (isStrictlyLoopbackHost(rawUrl)) return true
        return allowLanEndpoints && isPrivateLanHost(rawUrl)
    }

    /**
     * Flags endpoints that would transmit an API key over unencrypted HTTP to a non-loopback host.
     */
    fun isCleartextCredentialRisk(rawUrl: String, hasApiKey: Boolean): Boolean {
        if (!hasApiKey) return false
        val url = parseSafeHttpUrl(rawUrl) ?: return false
        return url.scheme.equals("http", ignoreCase = true) && !isStrictlyLoopbackHost(rawUrl)
    }

    /**
     * Returns a hardened copy of [baseClient] that refuses HTTP/HTTPS redirects so headers
     * and offline policy checks cannot be bypassed by a redirecting endpoint.
     */
    fun hardenClient(baseClient: OkHttpClient): OkHttpClient =
        baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    /**
     * Evaluates whether an outbound HTTP request to [targetUrl] is permitted under the
     * user's active offline mode, LAN toggle, and explicit consent state.
     */
    fun evaluateRequest(
        context: Context?,
        targetUrl: String,
        purpose: NetworkPurpose,
        explicitConsentOverride: Boolean? = null
    ): NetworkPolicyDecision {
        val parsed = parseSafeHttpUrl(targetUrl)
            ?: return NetworkPolicyDecision(
                allowed = false,
                isLoopback = false,
                isLanPrivate = false,
                reason = "URL invalide ou non sécurisée (seuls http:// et https:// sans identifiants intégrés sont autorisés)."
            )

        val loopback = isStrictlyLoopbackHost(parsed.toString())
        val lanPrivate = !loopback && isPrivateLanHost(parsed.toString())

        if (purpose == NetworkPurpose.PRIVATELM_PROBE) {
            return if (loopback) {
                NetworkPolicyDecision(true, isLoopback = true, isLanPrivate = false, reason = "Sonde PrivateLM locale (127.0.0.1) autorisée.")
            } else {
                NetworkPolicyDecision(false, isLoopback = false, isLanPrivate = lanPrivate, reason = "Sonde PrivateLM bloquée : seul loopback local (127.0.0.1/localhost) est autorisé.")
            }
        }

        if (context == null) {
            return if (loopback) {
                NetworkPolicyDecision(true, isLoopback = true, isLanPrivate = false, reason = "Endpoint loopback local autorisé.")
            } else {
                NetworkPolicyDecision(false, isLoopback = false, isLanPrivate = lanPrivate, reason = "Requête externe bloquée : contexte de confidentialité absent.")
            }
        }

        val globalCfg = AIProviderManager.getGlobalConfig(context)
        val consent = AIProviderManager.getConsentState(context)

        val isLocalLlmPurpose = purpose == NetworkPurpose.AI_TEXT_METRICS ||
            purpose == NetworkPurpose.MODEL_DISCOVERY ||
            purpose == NetworkPurpose.PRIVATELM_PROBE

        if (loopback && isLocalLlmPurpose) {
            return NetworkPolicyDecision(
                allowed = true,
                isLoopback = true,
                isLanPrivate = false,
                reason = "Endpoint loopback local autorisé (même en mode hors ligne strict)."
            )
        }

        if (lanPrivate && globalCfg.allowLanEndpoints && isLocalLlmPurpose) {
            return NetworkPolicyDecision(
                allowed = true,
                isLoopback = false,
                isLanPrivate = true,
                reason = "Endpoint réseau local LAN (RFC1918) explicitement autorisé."
            )
        }

        if (globalCfg.strictOfflineMode) {
            val detail = if (lanPrivate) {
                "Mode hors ligne strict actif : hôte LAN bloqué tant que l'option « Autoriser réseau local LAN » est désactivée."
            } else {
                "Mode hors ligne strict actif : tout accès réseau externe (${parsed.host}) est bloqué."
            }
            return NetworkPolicyDecision(
                allowed = false,
                isLoopback = false,
                isLanPrivate = lanPrivate,
                reason = detail
            )
        }

        val consentAllowed = when (purpose) {
            NetworkPurpose.AI_TEXT_METRICS,
            NetworkPurpose.MODEL_DISCOVERY ->
                explicitConsentOverride ?: consent.allowExternalAiTextMetrics

            NetworkPurpose.AI_AUDIO_OR_FINGERPRINT ->
                explicitConsentOverride ?: (consent.allowExternalAiTextMetrics && consent.allowAudioOrFingerprintUpload)

            NetworkPurpose.ACOUSTID_LOOKUP ->
                explicitConsentOverride ?: (consent.allowAcoustIdLookup && consent.allowAudioOrFingerprintUpload)

            NetworkPurpose.MUSICBRAINZ_LOOKUP ->
                explicitConsentOverride ?: consent.allowMusicBrainzLookup

            NetworkPurpose.PRIVATELM_PROBE -> false
        }

        return if (consentAllowed) {
            NetworkPolicyDecision(
                allowed = true,
                isLoopback = false,
                isLanPrivate = lanPrivate,
                reason = "Autorisé selon le consentement explicite de l'utilisateur."
            )
        } else {
            val label = when (purpose) {
                NetworkPurpose.AI_TEXT_METRICS -> "l'envoi de texte/métriques vers une IA externe"
                NetworkPurpose.MODEL_DISCOVERY -> "la découverte de modèles sur un serveur externe"
                NetworkPurpose.AI_AUDIO_OR_FINGERPRINT -> "l'envoi d'audio/empreintes privées vers le cloud"
                NetworkPurpose.ACOUSTID_LOOKUP -> "la recherche AcoustID externe"
                NetworkPurpose.MUSICBRAINZ_LOOKUP -> "la recherche MusicBrainz externe"
                NetworkPurpose.PRIVATELM_PROBE -> "la sonde externe"
            }
            NetworkPolicyDecision(
                allowed = false,
                isLoopback = false,
                isLanPrivate = lanPrivate,
                reason = "Requête bloquée : consentement explicite requis pour $label (${parsed.host})."
            )
        }
    }
}

/**
 * Cancellation-safe replacement for `runCatching`: immediately rethrows [CancellationException]
 * so coroutine cancellations never silently fall back to remote cloud providers.
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
