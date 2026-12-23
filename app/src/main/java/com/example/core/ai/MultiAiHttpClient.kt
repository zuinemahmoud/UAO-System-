package com.example.core.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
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

        if (provider.type == AiProviderType.GEMINI_FIREBASE) {
            val start = System.currentTimeMillis()
            val text = try {
                UaoAiService.streamAdvice("$systemPrompt\n\n$userPrompt") {}
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val message = "Firebase AI Logic request failed (${e.javaClass.simpleName})."
                AIProviderManager.recordUsageAndStatus(
                    context = context,
                    providerId = provider.id,
                    inputChars = userPrompt.length,
                    outputChars = 0,
                    latencyMs = latency,
                    success = false,
                    errorSummary = message
                )
                throw AiProviderCallException(
                    providerId = provider.id,
                    failureKind = AiFailureKind.NETWORK_ERROR,
                    isRetryable = true,
                    message = message
                )
            }
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            AIProviderManager.recordUsageAndStatus(
                context = context,
                providerId = provider.id,
                inputChars = userPrompt.length,
                outputChars = text.length,
                latencyMs = latency,
                success = text.isNotBlank(),
                errorSummary = if (text.isBlank()) "Firebase AI Logic returned an empty response" else null
            )
            return@withContext AiCompletionResponse(
                providerId = provider.id,
                providerName = provider.displayName,
                modelUsed = provider.modelName,
                text = text,
                latencyMs = latency,
                statusCode = 0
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

        val request = buildRequest(provider, url, apiKey, systemPrompt, userPrompt)
        val start = System.currentTimeMillis()
        try {
            client.newCall(request).execute().use { resp ->
                val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val sanitizedBody = SecureKeyVault.redactSecrets(body, listOf(apiKey)).take(180)
                    val kind = classifyHttpStatus(resp.code)
                    val retryable = kind == AiFailureKind.RATE_LIMITED || kind == AiFailureKind.SERVER_ERROR || kind == AiFailureKind.TIMEOUT
                    val msg = "HTTP ${resp.code} from ${provider.displayName}${if (sanitizedBody.isNotBlank()) ": $sanitizedBody" else ""}"
                    AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
                    throw AiProviderCallException(provider.id, kind, resp.code, retryable, msg)
                }
                val parsed = parseResponseText(provider.type, body, provider.modelName)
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
            val msg = "Timeout after ${provider.timeoutMs}ms calling ${provider.displayName}."
            AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, msg)
            throw AiProviderCallException(provider.id, AiFailureKind.TIMEOUT, 408, true, msg)
        } catch (e: IOException) {
            val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val safe = SecureKeyVault.redactSecrets(e.message ?: "Network I/O error", listOf(apiKey))
            AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, safe)
            throw AiProviderCallException(provider.id, AiFailureKind.NETWORK_ERROR, 0, true, safe)
        }
    }

    suspend fun testConnection(
        context: Context,
        provider: AiProviderProfile,
        baseClient: OkHttpClient = sharedClient
    ): AiConnectionTestResult {
        if (provider.type == AiProviderType.GEMINI_FIREBASE) {
            val startedAt = System.currentTimeMillis()
            val probePrompt = "UAO ping. Reply with OK."
            return try {
                val response = UaoAiService.probeModel(
                    modelName = provider.modelName,
                    prompt = probePrompt
                )
                val latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val success = response.isNotBlank()
                val diagnostic = if (success) {
                    "Firebase AI Logic returned a response in ${latencyMs}ms; HTTP status is unavailable from the SDK"
                } else {
                    "Firebase AI Logic returned an empty response"
                }
                AIProviderManager.recordUsageAndStatus(
                    context = context,
                    providerId = provider.id,
                    inputChars = probePrompt.length,
                    outputChars = response.length,
                    latencyMs = latencyMs,
                    success = success,
                    errorSummary = if (success) null else diagnostic
                )
                AIProviderManager.recordVerificationResult(
                    context = context,
                    providerId = provider.id,
                    success = success,
                    latencyMs = latencyMs,
                    reportedModel = provider.modelName,
                    errorMessage = if (success) null else diagnostic
                )
                AiConnectionTestResult(
                    providerId = provider.id,
                    ok = success,
                    statusCode = 0,
                    latencyMs = latencyMs,
                    modelReported = provider.modelName,
                    failureKind = if (success) AiFailureKind.NONE else AiFailureKind.SERVER_ERROR,
                    diagnosticMessage = diagnostic
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                val diagnostic = "Firebase AI Logic request failed (${e.javaClass.simpleName})"
                AIProviderManager.recordUsageAndStatus(
                    context = context,
                    providerId = provider.id,
                    inputChars = probePrompt.length,
                    outputChars = 0,
                    latencyMs = latencyMs,
                    success = false,
                    errorSummary = diagnostic
                )
                AIProviderManager.recordVerificationResult(
                    context = context,
                    providerId = provider.id,
                    success = false,
                    latencyMs = latencyMs,
                    reportedModel = provider.modelName,
                    errorMessage = diagnostic
                )
                AiConnectionTestResult(
                    providerId = provider.id,
                    ok = false,
                    statusCode = 0,
                    latencyMs = latencyMs,
                    modelReported = provider.modelName,
                    failureKind = AiFailureKind.NETWORK_ERROR,
                    diagnosticMessage = diagnostic
                )
            }
        }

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
                    if (res.statusCode == 0) {
                        "Connected via Firebase AI Logic in ${res.latencyMs}ms · model=${res.modelUsed} · response received; HTTP status unavailable from SDK"
                    } else {
                        "Connected (HTTP ${res.statusCode}) in ${res.latencyMs}ms · model=${res.modelUsed} · response received"
                    }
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
        userPrompt: String
    ): Request {
        val resolvedUrl = if (provider.type == AiProviderType.GEMINI_DIRECT_API) {
            url.replace("{model}", provider.modelName.trim())
        } else url
        val builder = Request.Builder().url(resolvedUrl)
        return when (provider.type) {
            AiProviderType.GEMINI_DIRECT_API -> {
                val payload = JSONObject().apply {
                    if (systemPrompt.isNotBlank()) {
                        put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                    }
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                        )
                    )
                    put(
                        "generationConfig",
                        JSONObject()
                            .put("temperature", provider.temperature.toDouble())
                            .put("maxOutputTokens", provider.maxTokens)
                    )
                }
                if (apiKey.isNotBlank()) builder.header("x-goog-api-key", apiKey)
                builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
            }
            AiProviderType.ANTHROPIC -> {
                val payload = JSONObject().apply {
                    put("model", provider.modelName)
                    put("max_tokens", provider.maxTokens)
                    put("temperature", provider.temperature.toDouble())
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
                }
                if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
                builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
            }
        }
    }

    private fun parseResponseText(type: AiProviderType, body: String, fallbackModel: String): Pair<String, String> {
        val root = JSONObject(body)
        val modelReported = root.optString("modelVersion").ifBlank {
            root.optString("model", fallbackModel).ifBlank { fallbackModel }
        }
        val text = when (type) {
            AiProviderType.GEMINI_DIRECT_API -> {
                val candidates = root.optJSONArray("candidates")
                val parts = candidates?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null && parts.length() > 0) {
                    buildString {
                        for (i in 0 until parts.length()) {
                            append(parts.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                } else ""
            }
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
}
