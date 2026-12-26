package com.example.core.ai

import android.content.Context
import okhttp3.OkHttpClient

data class AiFallbackAttempt(
    val providerId: String,
    val providerName: String,
    val modelName: String,
    val success: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val failureKind: AiFailureKind,
    val sanitizedMessage: String
)

data class AiFallbackExecutionResult(
    val succeeded: Boolean,
    val response: AiCompletionResponse?,
    val attempts: List<AiFallbackAttempt>,
    val blockedByConsent: Boolean = false,
    val fallbackSummary: String
)

/**
 * Sequential Multi-IA execution engine with:
 * - Ordered primary -> secondary -> tertiary fallback
 * - Visited-provider anti-loop protection & strict billing attempt cap
 * - Secret redaction across all attempt diagnostics
 * - Graceful exhaustion summary allowing deterministic DSP continuation
 */
object AIFallbackManager {

    private const val MAX_IDEMPOTENCY_ENTRIES = 64
    private const val IDEMPOTENCY_TTL_MS = 5 * 60 * 1000L

    private data class CachedExecution(val timestampMs: Long, val result: AiFallbackExecutionResult)

    private val idempotencyCache = object : LinkedHashMap<String, CachedExecution>(MAX_IDEMPOTENCY_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedExecution>?): Boolean =
            size > MAX_IDEMPOTENCY_ENTRIES
    }

    @Synchronized
    fun clearIdempotencyCache() {
        idempotencyCache.clear()
    }

    @Synchronized
    private fun lookupCachedResult(key: String?): AiFallbackExecutionResult? {
        if (key.isNullOrBlank()) return null
        val entry = idempotencyCache[key] ?: return null
        if (System.currentTimeMillis() - entry.timestampMs > IDEMPOTENCY_TTL_MS) {
            idempotencyCache.remove(key)
            return null
        }
        return entry.result
    }

    @Synchronized
    private fun storeCachedResult(key: String?, result: AiFallbackExecutionResult) {
        if (key.isNullOrBlank() || !result.succeeded) return
        idempotencyCache[key] = CachedExecution(System.currentTimeMillis(), result)
    }

    fun interface AiProviderInvoker {
        suspend fun invoke(
            context: Context,
            provider: AiProviderProfile,
            systemPrompt: String,
            userPrompt: String
        ): AiCompletionResponse
    }

    private val defaultInvoker = AiProviderInvoker { ctx, provider, sys, usr ->
        MultiAiHttpClient.completeText(ctx, provider, sys, usr, MultiAiHttpClient.sharedClient)
    }

    fun invokerWithClient(client: OkHttpClient): AiProviderInvoker =
        AiProviderInvoker { ctx, provider, sys, usr ->
            MultiAiHttpClient.completeText(ctx, provider, sys, usr, client)
        }

    data class CircuitBreakerState(
        val failureCount: Int = 0,
        val openUntilMs: Long = 0L
    ) {
        fun isOpen(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < openUntilMs
    }

    private const val CIRCUIT_FAILURE_THRESHOLD = 3
    private const val CIRCUIT_COOLDOWN_MS = 60_000L
    private const val MAX_TRANSIENT_RETRIES = 2
    private const val INITIAL_BACKOFF_MS = 120L

    private val circuitBreakers = mutableMapOf<String, CircuitBreakerState>()

    @Synchronized
    fun getCircuitState(providerId: String): CircuitBreakerState =
        circuitBreakers[providerId] ?: CircuitBreakerState()

    @Synchronized
    fun resetCircuitBreaker(providerId: String? = null) {
        if (providerId == null) circuitBreakers.clear() else circuitBreakers.remove(providerId)
    }

    @Synchronized
    private fun recordCircuitSuccess(providerId: String) {
        circuitBreakers.remove(providerId)
    }

    @Synchronized
    private fun recordCircuitFailure(providerId: String) {
        val prev = circuitBreakers[providerId] ?: CircuitBreakerState()
        val nextCount = prev.failureCount + 1
        val openUntil = if (nextCount >= CIRCUIT_FAILURE_THRESHOLD) {
            System.currentTimeMillis() + CIRCUIT_COOLDOWN_MS
        } else 0L
        circuitBreakers[providerId] = CircuitBreakerState(nextCount, openUntil)
    }

    suspend fun executeWithFallback(
        context: Context,
        taskKind: String,
        capability: AiCapability,
        systemPrompt: String,
        userPrompt: String,
        includesPrivateAudioOrFingerprint: Boolean = false,
        maxProviderAttempts: Int = 8,
        maxTransientRetries: Int = MAX_TRANSIENT_RETRIES,
        backoffBaseMs: Long = INITIAL_BACKOFF_MS,
        idempotencyKey: String? = null,
        invoker: AiProviderInvoker = defaultInvoker
    ): AiFallbackExecutionResult {
        val route = AIRouter.routeOperation(
            context = context,
            taskKind = taskKind,
            capability = capability,
            includesPrivateAudioOrFingerprint = includesPrivateAudioOrFingerprint
        )

        if (route.kind == RoutingTargetKind.BLOCKED_MISSING_CONSENT) {
            return AiFallbackExecutionResult(
                succeeded = false,
                response = null,
                attempts = emptyList(),
                blockedByConsent = true,
                fallbackSummary = route.reason
            )
        }

        if (route.kind == RoutingTargetKind.LOCAL_DETERMINISTIC_DSP || route.candidateProviders.isEmpty()) {
            return AiFallbackExecutionResult(
                succeeded = false,
                response = null,
                attempts = emptyList(),
                blockedByConsent = false,
                fallbackSummary = route.reason
            )
        }

        val globalCfg = AIProviderManager.getGlobalConfig(context)
        val consent = AIProviderManager.getConsentState(context)
        val scopedIdempotencyKey = idempotencyKey?.takeIf { it.isNotBlank() }?.let { raw ->
            val scope = buildString {
                append(if (globalCfg.strictOfflineMode) "off" else "on")
                append('_')
                append(if (globalCfg.allowLanEndpoints) "lan" else "nolan")
                append('_')
                append(if (consent.allowExternalAiTextMetrics) "txt" else "notxt")
                append('_')
                append(if (consent.allowAudioOrFingerprintUpload) "aud" else "noaud")
                append('_')
                append(route.candidateProviders.joinToString(",") { it.id })
            }
            "$raw|$scope"
        }

        lookupCachedResult(scopedIdempotencyKey)?.let { cached ->
            return cached.copy(
                fallbackSummary = "Idempotent cache hit (no duplicate billing) — ${cached.fallbackSummary}"
            )
        }

        val cap = maxProviderAttempts.coerceIn(1, 50)
        val attemptedIds = mutableSetOf<String>()
        val attempts = mutableListOf<AiFallbackAttempt>()

        for (provider in route.candidateProviders) {
            kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                if (ctx[kotlinx.coroutines.Job]?.isActive == false) throw kotlinx.coroutines.CancellationException()
            }
            if (attempts.size >= cap) break
            if (!attemptedIds.add(provider.id)) continue // Strict anti-loop guard

            if (getCircuitState(provider.id).isOpen()) {
                attempts.add(
                    AiFallbackAttempt(
                        providerId = provider.id,
                        providerName = provider.displayName,
                        modelName = provider.modelName,
                        success = false,
                        statusCode = 503,
                        latencyMs = 0L,
                        failureKind = AiFailureKind.SERVER_ERROR,
                        sanitizedMessage = "Circuit breaker open for ${provider.displayName} (temporary cooldown)"
                    )
                )
                continue
            }

            var retryIndex = 0
            while (true) {
                val start = System.currentTimeMillis()
                try {
                    val res = invoker.invoke(context, provider, systemPrompt, userPrompt)
                    recordCircuitSuccess(provider.id)
                    attempts.add(
                        AiFallbackAttempt(
                            providerId = provider.id,
                            providerName = provider.displayName,
                            modelName = res.modelUsed,
                            success = true,
                            statusCode = res.statusCode,
                            latencyMs = res.latencyMs,
                            failureKind = AiFailureKind.NONE,
                            sanitizedMessage = "OK (${res.latencyMs}ms)"
                        )
                    )
                    val successResult = AiFallbackExecutionResult(
                        succeeded = true,
                        response = res,
                        attempts = attempts,
                        fallbackSummary = "Succeeded on ${provider.displayName} after ${attempts.size} attempt(s)."
                    )
                    storeCachedResult(scopedIdempotencyKey, successResult)
                    return successResult
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: AiProviderCallException) {
                    val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    val cleanMsg = AIProviderManager.sanitizeDiagnostic(context, provider.id, e.message ?: e.failureKind.name)
                    val hasFallbackAvailable = route.candidateProviders.size > 1 &&
                        route.candidateProviders.any { it.id !in attemptedIds }
                    val shouldRetry = !hasFallbackAvailable && e.isRetryable && retryIndex < maxTransientRetries &&
                        (e.failureKind == AiFailureKind.RATE_LIMITED ||
                            e.failureKind == AiFailureKind.SERVER_ERROR ||
                            e.failureKind == AiFailureKind.TIMEOUT)
                    if (shouldRetry) {
                        val waitMs = backoffBaseMs * (1L shl retryIndex)
                        retryIndex++
                        if (waitMs > 0L) kotlinx.coroutines.delay(waitMs)
                        continue
                    }
                    recordCircuitFailure(provider.id)
                    attempts.add(
                        AiFallbackAttempt(
                            providerId = provider.id,
                            providerName = provider.displayName,
                            modelName = provider.modelName,
                            success = false,
                            statusCode = e.statusCode,
                            latencyMs = latency,
                            failureKind = e.failureKind,
                            sanitizedMessage = cleanMsg
                        )
                    )
                    break
                } catch (e: Exception) {
                    val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    val cleanMsg = AIProviderManager.sanitizeDiagnostic(context, provider.id, e.message ?: "Unexpected failure")
                    AIProviderManager.recordUsageAndStatus(context, provider.id, userPrompt.length, 0, latency, false, cleanMsg)
                    recordCircuitFailure(provider.id)
                    attempts.add(
                        AiFallbackAttempt(
                            providerId = provider.id,
                            providerName = provider.displayName,
                            modelName = provider.modelName,
                            success = false,
                            statusCode = 0,
                            latencyMs = latency,
                            failureKind = AiFailureKind.SERVER_ERROR,
                            sanitizedMessage = cleanMsg
                        )
                    )
                    break
                }
            }
        }

        val detail = attempts.joinToString(" | ") { "${it.providerId}:${it.failureKind.name}" }
        return AiFallbackExecutionResult(
            succeeded = false,
            response = null,
            attempts = attempts,
            blockedByConsent = false,
            fallbackSummary = "All ${attempts.size} AI attempt(s) failed [$detail] — continue with deterministic local DSP."
        )
    }
}
