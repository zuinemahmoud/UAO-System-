package com.example.core.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

enum class AiFailureKind {
    NONE,
    AUTH_FAILED,
    RATE_LIMITED,
    QUOTA_EXCEEDED,
    TIMEOUT,
    NETWORK_ERROR,
    SERVER_ERROR,
    INVALID_CONFIG,
    CONSENT_REQUIRED
}

data class AiCompletionResponse(
    val providerId: String,
    val providerName: String,
    val modelUsed: String,
    val text: String,
    val latencyMs: Long,
    val statusCode: Int
)

data class AiConnectionTestResult(
    val providerId: String,
    val ok: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val modelReported: String,
    val failureKind: AiFailureKind,
    val diagnosticMessage: String
)

data class AiModelDiscoveryResult(
    val ok: Boolean,
    val endpointQueried: String,
    val models: List<String>,
    val latencyMs: Long,
    val statusCode: Int = 0,
    val diagnosticMessage: String
)

data class PrivateLmPortProbe(
    val port: Int,
    val endpointUrl: String,
    val reachable: Boolean,
    val models: List<String>,
    val latencyMs: Long,
    val note: String
)

data class PrivateLmProbeReport(
    val activePorts: List<PrivateLmPortProbe>,
    val scannedPorts: List<PrivateLmPortProbe>,
    val discoveredModels: List<String>,
    val summary: String
)

class AiProviderCallException(
    val providerId: String,
    val failureKind: AiFailureKind,
    val statusCode: Int = 0,
    val isRetryable: Boolean,
    message: String
) : IOException(message)

/**
 * Real HTTP client adapter for OpenAI, DeepSeek, Anthropic, Custom OpenAI-compatible endpoints,
 * and local servers (Ollama/LM Studio). Secrets are retrieved only at call time from [SecureKeyVault]
 * and never written to logs or exceptions.
 */
object MultiAiHttpClient {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun completeText(
        context: Context,
        provider: AiProviderProfile,
        systemPrompt: String,
        userPrompt: String,
        baseClient: OkHttpClient = sharedClient
    ): AiCompletionResponse = withContext(Dispatchers.IO) {
        if (AIProviderManager.isQuotaExceeded(provider)) {
            throw AiProviderCallException(
                providerId = provider.id,
                failureKind = AiFailureKind.QUOTA_EXCEEDED,
                isRetryable = false,
                message = "Quota limit reached (${provider.usageRequests}/${provider.quotaLimitRequests}) for ${provider.displayName}."
            )
        }

        val url = provider.endpointUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw AiProviderCallException(
                providerId = provider.id,
                failureKind = AiFailureKind.INVALID_CONFIG,
                isRetryable = false,
                message = "Invalid HTTP endpoint for ${provider.displayName}."
            )
        }

        val apiKey = if (provider.requiresApiKey) {
            AIProviderManager.readApiKey(context, provider)?.trim()
                ?: throw AiProviderCallException(
                    providerId = provider.id,
                    failureKind = AiFailureKind.AUTH_FAILED,
                    statusCode = 401,
                    isRetryable = false,
                    message = "No API key stored in Keystore for ${provider.displayName}."
                )
        } else {
            AIProviderManager.readApiKey(context, provider)?.trim().orEmpty()
        }

        val client = baseClient.newBuilder()
            .connectTimeout(provider.timeoutMs.coerceIn(1_000L, 60_000L), TimeUnit.MILLISECONDS)
            .readTimeout(provider.timeoutMs.coerceIn(1_000L, 60_000L), TimeUnit.MILLISECONDS)
            .writeTimeout(15_000L, TimeUnit.MILLISECONDS)
            .build()

        val request = buildRequest(provider, url, apiKey, systemPrompt, userPrompt, stream = false)
        val start = System.currentTimeMillis()
        try {
            client.newCall(request).execute().use { resp ->
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val sanitizedBody = SecureKeyVault.redactSecrets(body, listOf(apiKey)).take(180)
                    val kind = classifyHttpStatus(resp.code)
                    val retryable = kind == AiFailureKind.RATE_LIMITED || kind == AiFailureKind.SERVER_ERROR || kind == AiFailureKind.TIMEOUT
                    val msg = formatHttpError(provider.displayName, resp.code, kind, sanitizedBody)
                    AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
                    throw AiProviderCallException(provider.id, kind, resp.code, retryable, msg)
                }
                val parsed = parseResponseText(provider.type, body, provider.modelName)
                if (parsed.first.isBlank()) {
                    val msg = "Réponse vide renvoyée par ${provider.displayName} (${parsed.second})."
                    AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
                    throw AiProviderCallException(provider.id, AiFailureKind.SERVER_ERROR, resp.code, true, msg)
                }
                AIProviderManager.recordUsageAndStatus(
                    context = context,
                    providerId = provider.id,
                    inputChars = userPrompt.length,
                    outputChars = parsed.first.length,
                    latencyMs = latency,
                    success = true
                )
                AiCompletionResponse(
                    providerId = provider.id,
                    providerName = provider.displayName,
                    modelUsed = parsed.second,
                    text = parsed.first,
                    latencyMs = latency,
                    statusCode = resp.code
                )
            }
        } catch (e: AiProviderCallException) {
            throw e
        } catch (e: SocketTimeoutException) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val msg = "Délai d'attente dépassé (${provider.timeoutMs} ms) pour ${provider.displayName}."
            AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
            throw AiProviderCallException(provider.id, AiFailureKind.TIMEOUT, 408, true, msg)
        } catch (e: IOException) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val rawSafe = SecureKeyVault.redactSecrets(e.message ?: "Réseau coupé ou hôte injoignable", listOf(apiKey))
            val msg = "Réseau coupé / hôte injoignable (${provider.displayName}) : $rawSafe"
            AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
            throw AiProviderCallException(provider.id, AiFailureKind.NETWORK_ERROR, 0, true, msg)
        }
    }

    suspend fun completeTextStreaming(
        context: Context,
        provider: AiProviderProfile,
        systemPrompt: String,
        userPrompt: String,
        baseClient: OkHttpClient = sharedClient,
        onChunk: (String) -> Unit
    ): AiCompletionResponse = withContext(Dispatchers.IO) {
        if (AIProviderManager.isQuotaExceeded(provider)) {
            throw AiProviderCallException(
                providerId = provider.id,
                failureKind = AiFailureKind.QUOTA_EXCEEDED,
                isRetryable = false,
                message = "Quota atteint (${provider.usageRequests}/${provider.quotaLimitRequests}) pour ${provider.displayName}."
            )
        }

        val url = provider.endpointUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw AiProviderCallException(
                providerId = provider.id,
                failureKind = AiFailureKind.INVALID_CONFIG,
                isRetryable = false,
                message = "URL endpoint invalide pour ${provider.displayName}."
            )
        }

        val apiKey = if (provider.requiresApiKey) {
            AIProviderManager.readApiKey(context, provider)?.trim()
                ?: throw AiProviderCallException(
                    providerId = provider.id,
                    failureKind = AiFailureKind.AUTH_FAILED,
                    statusCode = 401,
                    isRetryable = false,
                    message = "Clé API manquante dans le coffre Keystore pour ${provider.displayName}."
                )
        } else {
            AIProviderManager.readApiKey(context, provider)?.trim().orEmpty()
        }

        val client = baseClient.newBuilder()
            .connectTimeout(provider.timeoutMs.coerceIn(1_000L, 60_000L), TimeUnit.MILLISECONDS)
            .readTimeout(provider.timeoutMs.coerceIn(1_000L, 60_000L), TimeUnit.MILLISECONDS)
            .writeTimeout(15_000L, TimeUnit.MILLISECONDS)
            .build()

        val request = buildRequest(provider, url, apiKey, systemPrompt, userPrompt, stream = true)
        val start = System.currentTimeMillis()
        try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    val body = resp.body?.string().orEmpty()
                    val sanitizedBody = SecureKeyVault.redactSecrets(body, listOf(apiKey)).take(180)
                    val kind = classifyHttpStatus(resp.code)
                    val retryable = kind == AiFailureKind.RATE_LIMITED || kind == AiFailureKind.SERVER_ERROR || kind == AiFailureKind.TIMEOUT
                    val msg = formatHttpError(provider.displayName, resp.code, kind, sanitizedBody)
                    AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
                    throw AiProviderCallException(provider.id, kind, resp.code, retryable, msg)
                }

                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val bodyObj = resp.body ?: throw AiProviderCallException(
                    provider.id, AiFailureKind.SERVER_ERROR, resp.code, true,
                    "Réponse vide renvoyée par ${provider.displayName}."
                )

                val finalText: String
                var reportedModel = provider.modelName

                if (contentType.contains("application/json") && !contentType.contains("text/event-stream")) {
                    val rawBody = bodyObj.string()
                    val parsed = parseResponseText(provider.type, rawBody, provider.modelName)
                    finalText = parsed.first
                    reportedModel = parsed.second
                    if (finalText.isNotBlank()) onChunk(finalText)
                } else {
                    val acc = StringBuilder()
                    val nonSseBuf = StringBuilder()
                    var sawSseEvent = false
                    BufferedReader(InputStreamReader(bodyObj.byteStream(), Charsets.UTF_8)).use { reader ->
                        while (true) {
                            kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                                if (ctx[kotlinx.coroutines.Job]?.isActive == false) throw CancellationException()
                            }
                            val line = reader.readLine() ?: break
                            val trimmed = line.trim()
                            if (trimmed.isEmpty()) continue
                            if (trimmed.startsWith("data:")) {
                                sawSseEvent = true
                                val payload = trimmed.removePrefix("data:").trim()
                                if (payload == "[DONE]") break
                                val delta = parseSseDelta(provider.type, payload)
                                delta.second?.let { reportedModel = it }
                                if (delta.first.isNotEmpty()) {
                                    acc.append(delta.first)
                                    onChunk(acc.toString())
                                }
                            } else if (!trimmed.startsWith("event:") && !trimmed.startsWith(":")) {
                                nonSseBuf.append(trimmed)
                            }
                        }
                    }
                    finalText = if (sawSseEvent) {
                        acc.toString().trim()
                    } else {
                        val fallbackRaw = nonSseBuf.toString().trim()
                        if (fallbackRaw.startsWith("{")) {
                            val parsed = parseResponseText(provider.type, fallbackRaw, provider.modelName)
                            reportedModel = parsed.second
                            if (parsed.first.isNotBlank()) onChunk(parsed.first)
                            parsed.first
                        } else ""
                    }
                }

                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                if (finalText.isBlank()) {
                    val msg = "Réponse vide renvoyée par ${provider.displayName} ($reportedModel)."
                    AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
                    throw AiProviderCallException(provider.id, AiFailureKind.SERVER_ERROR, resp.code, true, msg)
                }

                AIProviderManager.recordUsageAndStatus(
                    context = context,
                    providerId = provider.id,
                    inputChars = userPrompt.length,
                    outputChars = finalText.length,
                    latencyMs = latency,
                    success = true
                )
                AiCompletionResponse(
                    providerId = provider.id,
                    providerName = provider.displayName,
                    modelUsed = reportedModel,
                    text = finalText,
                    latencyMs = latency,
                    statusCode = resp.code
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiProviderCallException) {
            throw e
        } catch (e: SocketTimeoutException) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val msg = "Délai d'attente dépassé (${provider.timeoutMs} ms) pour ${provider.displayName}."
            AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
            throw AiProviderCallException(provider.id, AiFailureKind.TIMEOUT, 408, true, msg)
        } catch (e: IOException) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val rawSafe = SecureKeyVault.redactSecrets(e.message ?: "Réseau coupé ou hôte injoignable", listOf(apiKey))
            val msg = "Réseau coupé / hôte injoignable (${provider.displayName}) : $rawSafe"
            AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
            throw AiProviderCallException(provider.id, AiFailureKind.NETWORK_ERROR, 0, true, msg)
        }
    }

    suspend fun testConnection(
        context: Context,
        provider: AiProviderProfile,
        baseClient: OkHttpClient = sharedClient
    ): AiConnectionTestResult {
        return try {
            val res = completeText(
                context = context,
                provider = provider.copy(maxTokens = 32),
                systemPrompt = "You are a healthcheck probe. Reply concisely with OK.",
                userPrompt = "UAO ping",
                baseClient = baseClient
            )
            val success = res.text.isNotBlank()
            AIProviderManager.recordVerificationResult(
                context = context,
                providerId = provider.id,
                success = success,
                latencyMs = res.latencyMs,
                reportedModel = res.modelUsed,
                errorMessage = if (!success) "Empty response from provider" else null
            )
            AiConnectionTestResult(
                providerId = provider.id,
                ok = success,
                statusCode = res.statusCode,
                latencyMs = res.latencyMs,
                modelReported = res.modelUsed,
                failureKind = if (success) AiFailureKind.NONE else AiFailureKind.SERVER_ERROR,
                diagnosticMessage = if (success) {
                    "Connected (HTTP ${res.statusCode}) in ${res.latencyMs}ms · model=${res.modelUsed} · response received"
                } else "Empty response from provider"
            )
        } catch (e: AiProviderCallException) {
            AIProviderManager.recordVerificationResult(
                context = context,
                providerId = provider.id,
                success = false,
                latencyMs = 0L,
                reportedModel = provider.modelName,
                errorMessage = e.message ?: e.failureKind.name
            )
            AiConnectionTestResult(
                providerId = provider.id,
                ok = false,
                statusCode = e.statusCode,
                latencyMs = 0L,
                modelReported = provider.modelName,
                failureKind = e.failureKind,
                diagnosticMessage = e.message ?: e.failureKind.name
            )
        }
    }

    private fun buildRequest(
        provider: AiProviderProfile,
        url: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        stream: Boolean = false
    ): Request {
        val builder = Request.Builder().url(url)
        if (stream) builder.header("Accept", "text/event-stream")
        return when (provider.type) {
            AiProviderType.ANTHROPIC -> {
                val payload = JSONObject().apply {
                    put("model", provider.modelName)
                    put("max_tokens", provider.maxTokens)
                    put("temperature", provider.temperature.toDouble())
                    if (stream) put("stream", true)
                    if (systemPrompt.isNotBlank()) put("system", systemPrompt)
                    put("messages", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    }))
                }
                if (apiKey.isNotBlank()) builder.header("x-api-key", apiKey)
                builder.header("anthropic-version", "2023-06-01")
                builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
            }
            else -> {
                val msgs = JSONArray().apply {
                    if (systemPrompt.isNotBlank()) {
                        put(JSONObject().apply {
                            put("role", "system")
                            put("content", systemPrompt)
                        })
                    }
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }
                val payload = JSONObject().apply {
                    put("model", provider.modelName)
                    put("messages", msgs)
                    put("temperature", provider.temperature.toDouble())
                    put("max_tokens", provider.maxTokens)
                    if (stream) put("stream", true)
                }
                if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
                builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
            }
        }
    }

    private fun parseSseDelta(type: AiProviderType, jsonPayload: String): Pair<String, String?> {
        return runCatching {
            val root = JSONObject(jsonPayload)
            val model = root.optString("model").takeIf { it.isNotBlank() }
            val text = when (type) {
                AiProviderType.ANTHROPIC -> {
                    val deltaObj = root.optJSONObject("delta")
                    deltaObj?.optString("text").orEmpty()
                }
                else -> {
                    val choices = root.optJSONArray("choices")
                    val first = choices?.optJSONObject(0)
                    val delta = first?.optJSONObject("delta")?.optString("content").orEmpty()
                    delta.ifEmpty {
                        first?.optJSONObject("message")?.optString("content").orEmpty()
                    }
                }
            }
            text to model
        }.getOrDefault("" to null)
    }

    private fun formatHttpError(
        providerName: String,
        code: Int,
        kind: AiFailureKind,
        sanitizedBody: String
    ): String {
        val label = when (kind) {
            AiFailureKind.AUTH_FAILED -> "Clé API invalide ou expirée (HTTP $code)"
            AiFailureKind.RATE_LIMITED -> "Quota ou limite de débit dépassée (HTTP $code)"
            AiFailureKind.TIMEOUT -> "Délai d'attente dépassé (HTTP $code)"
            AiFailureKind.SERVER_ERROR -> "Erreur serveur distant (HTTP $code)"
            else -> "Erreur HTTP $code"
        }
        return "$label sur $providerName${if (sanitizedBody.isNotBlank()) " : $sanitizedBody" else ""}"
    }

    private fun parseResponseText(type: AiProviderType, body: String, fallbackModel: String): Pair<String, String> {
        val root = JSONObject(body)
        val modelReported = root.optString("modelVersion").ifBlank {
            root.optString("model", fallbackModel).ifBlank { fallbackModel }
        }
        val text = when (type) {
            AiProviderType.ANTHROPIC -> {
                val content = root.optJSONArray("content")
                if (content != null && content.length() > 0) {
                    content.optJSONObject(0)?.optString("text").orEmpty()
                } else ""
            }
            else -> {
                val choices = root.optJSONArray("choices")
                if (choices != null && choices.length() > 0) {
                    val first = choices.optJSONObject(0)
                    first?.optJSONObject("message")?.optString("content")
                        ?: first?.optString("text").orEmpty()
                } else ""
            }
        }
        return text.trim() to modelReported
    }

    private fun classifyHttpStatus(code: Int): AiFailureKind = when (code) {
        401, 403 -> AiFailureKind.AUTH_FAILED
        408 -> AiFailureKind.TIMEOUT
        429 -> AiFailureKind.RATE_LIMITED
        in 500..599 -> AiFailureKind.SERVER_ERROR
        else -> AiFailureKind.INVALID_CONFIG
    }

    /**
     * Normalizes a user-entered custom API URL so users can enter either a base host
     * (e.g. https://api.groq.com/openai or http://127.0.0.1:8080) or a full chat completions URL.
     */
    fun normalizeChatCompletionsEndpoint(rawUrl: String, type: AiProviderType): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return type.defaultEndpoint
        if (type == AiProviderType.ANTHROPIC) {
            return when {
                trimmed.endsWith("/messages") -> trimmed
                trimmed.endsWith("/v1") -> "$trimmed/messages"
                else -> "$trimmed/v1/messages"
            }
        }
        return when {
            trimmed.endsWith("/chat/completions") -> trimmed
            trimmed.endsWith("/completions") -> trimmed
            trimmed.endsWith("/v1") -> "$trimmed/chat/completions"
            trimmed.endsWith("/api/chat") -> trimmed
            else -> "$trimmed/v1/chat/completions"
        }
    }

    /**
     * Derives candidate model discovery URLs (OpenAI /v1/models and Ollama /api/tags)
     * from any custom or local endpoint URL.
     */
    fun buildModelsDiscoveryUrls(endpointUrl: String): List<String> {
        val trimmed = endpointUrl.trim().trimEnd('/')
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return emptyList()
        val candidates = linkedSetOf<String>()
        val baseStripPaths = listOf(
            "/v1/chat/completions",
            "/chat/completions",
            "/v1/completions",
            "/completions",
            "/v1/messages",
            "/v1/models",
            "/api/tags",
            "/api/chat",
            "/api/generate"
        )
        var base = trimmed
        for (suffix in baseStripPaths) {
            if (base.endsWith(suffix, ignoreCase = true)) {
                base = base.removeSuffix(suffix).trimEnd('/')
                break
            }
        }
        if (base.endsWith("/v1", ignoreCase = true)) {
            val rootBase = base.dropLast(3).trimEnd('/')
            candidates.add("$base/models")
            if (rootBase.isNotBlank()) {
                candidates.add("$rootBase/api/tags")
                candidates.add("$rootBase/models")
            }
        } else {
            candidates.add("$base/v1/models")
            candidates.add("$base/models")
            candidates.add("$base/api/tags")
        }
        return candidates.toList()
    }

    /**
     * Parses model IDs from OpenAI (/v1/models -> data[].id), Ollama (/api/tags -> models[].name),
     * or PrivateLM/llama.cpp list payloads.
     */
    fun parseDiscoveredModelsJson(body: String): List<String> {
        if (body.isBlank()) return emptyList()
        return try {
            val root = JSONObject(body.trim())
            val found = linkedSetOf<String>()
            val dataArr = root.optJSONArray("data")
            if (dataArr != null) {
                for (i in 0 until dataArr.length()) {
                    val item = dataArr.opt(i)
                    when (item) {
                        is JSONObject -> {
                            val id = item.optString("id").ifBlank { item.optString("name") }.trim()
                            if (id.isNotBlank()) found.add(id)
                        }
                        is String -> if (item.isNotBlank()) found.add(item.trim())
                    }
                }
            }
            val modelsArr = root.optJSONArray("models")
            if (modelsArr != null) {
                for (i in 0 until modelsArr.length()) {
                    val item = modelsArr.opt(i)
                    when (item) {
                        is JSONObject -> {
                            val name = item.optString("id").ifBlank {
                                item.optString("name").ifBlank { item.optString("model") }
                            }.trim()
                            if (name.isNotBlank()) found.add(name)
                        }
                        is String -> if (item.isNotBlank()) found.add(item.trim())
                    }
                }
            }
            val single = root.optString("model").ifBlank { root.optString("model_id") }.trim()
            if (single.isNotBlank()) found.add(single)
            found.toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun discoverModels(
        endpointUrl: String,
        apiKey: String = "",
        timeoutMs: Long = 6_000L,
        baseClient: OkHttpClient = sharedClient
    ): AiModelDiscoveryResult = withContext(Dispatchers.IO) {
        val urls = buildModelsDiscoveryUrls(endpointUrl)
        if (urls.isEmpty()) {
            return@withContext AiModelDiscoveryResult(
                ok = false,
                endpointQueried = endpointUrl,
                models = emptyList(),
                latencyMs = 0L,
                diagnosticMessage = "Endpoint invalide : utilisez http:// ou https://"
            )
        }

        val client = baseClient.newBuilder()
            .connectTimeout(timeoutMs.coerceIn(800L, 20_000L), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.coerceIn(800L, 20_000L), TimeUnit.MILLISECONDS)
            .build()

        var lastCode = 0
        var lastErr = "Aucun endpoint /v1/models ou /api/tags n'a répondu"
        for (probeUrl in urls) {
            val reqBuilder = Request.Builder().url(probeUrl).get()
            if (apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
                reqBuilder.header("x-api-key", apiKey.trim())
            }
            val start = System.currentTimeMillis()
            try {
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    lastCode = resp.code
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val models = parseDiscoveredModelsJson(body)
                        if (models.isNotEmpty()) {
                            return@withContext AiModelDiscoveryResult(
                                ok = true,
                                endpointQueried = probeUrl,
                                models = models,
                                latencyMs = latency,
                                statusCode = resp.code,
                                diagnosticMessage = "${models.size} modèle(s) détecté(s) via $probeUrl en ${latency}ms"
                            )
                        }
                        lastErr = "HTTP ${resp.code} sur $probeUrl mais liste de modèles vide"
                    } else {
                        val safe = SecureKeyVault.redactSecrets(body, listOf(apiKey)).take(120)
                        lastErr = "HTTP ${resp.code} sur $probeUrl${if (safe.isNotBlank()) ": $safe" else ""}"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = SecureKeyVault.redactSecrets(e.message ?: "Erreur réseau", listOf(apiKey)).take(120)
            }
        }
        AiModelDiscoveryResult(
            ok = false,
            endpointQueried = urls.first(),
            models = emptyList(),
            latencyMs = 0L,
            statusCode = lastCode,
            diagnosticMessage = lastErr
        )
    }

    /**
     * Probes local PrivateLM / llama.cpp / Ollama HTTP server ports on 127.0.0.1.
     * Never invents running servers: reports only ports that respond cleanly over HTTP.
     */
    suspend fun probePrivateLmPorts(
        ports: List<Int> = LanServerPreset.privateLmCandidatePorts,
        baseClient: OkHttpClient = sharedClient
    ): PrivateLmProbeReport = withContext(Dispatchers.IO) {
        val uniquePorts = ports.distinct()
        val probes = coroutineScope {
            uniquePorts.map { port ->
                async {
                    val chatEndpoint = LanServerPreset.buildEndpoint("127.0.0.1", port, "/v1/chat/completions")
                    val res = discoverModels(
                        endpointUrl = chatEndpoint,
                        timeoutMs = 950L,
                        baseClient = baseClient
                    )
                    PrivateLmPortProbe(
                        port = port,
                        endpointUrl = chatEndpoint,
                        reachable = res.ok,
                        models = res.models,
                        latencyMs = res.latencyMs,
                        note = if (res.ok) "${res.models.size} modèle(s) prêt(s)" else res.diagnosticMessage
                    )
                }
            }.awaitAll()
        }
        val active = probes.filter { it.reachable }
        val models = active.flatMap { it.models }.distinct()
        val summary = if (active.isNotEmpty()) {
            "PrivateLM / Serveur local actif sur port(s) ${active.joinToString(", ") { it.port.toString() }} · ${models.size} modèle(s) découvert(s)."
        } else {
            "Aucun serveur PrivateLM détecté sur 127.0.0.1 (${ports.joinToString("/")}). Démarrez le serveur HTTP local dans PrivateLM ou utilisez un modèle GGUF directement dans le Centre LLM."
        }
        PrivateLmProbeReport(
            activePorts = active,
            scannedPorts = probes,
            discoveredModels = models,
            summary = summary
        )
    }
}
