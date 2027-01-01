package com.example.core.ai

import android.content.Context

enum class RoutingTargetKind {
    LOCAL_DETERMINISTIC_DSP,
    MULTI_AI_CLOUD_OR_LOCAL_TEXT,
    BLOCKED_MISSING_CONSENT
}

data class AiRouteDecision(
    val kind: RoutingTargetKind,
    val capability: AiCapability,
    val candidateProviders: List<AiProviderProfile>,
    val reason: String
)

/**
 * Classifies UAO operations between deterministic local DSP and Multi-IA reasoning,
 * builds a loop-free ordered provider chain, and enforces private audio consent gates.
 */
object AIRouter {

    fun isLocalEndpoint(endpointUrl: String): Boolean {
        val lower = endpointUrl.trim().lowercase()
        return lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://localhost") ||
            lower.startsWith("http://[::1]")
    }

    fun routeOperation(
        context: Context,
        taskKind: String,
        capability: AiCapability = AiCapability.PLANNING,
        includesPrivateAudioOrFingerprint: Boolean = false,
        localOnly: Boolean = false
    ): AiRouteDecision {
        val normalizedTask = taskKind.trim().lowercase()
        val isDeterministicDsp = normalizedTask in setOf(
            "analyze_dsp",
            "clean_dsp",
            "enhance_dsp",
            "master_dsp",
            "convert_dsp",
            "fingerprint_local",
            "watermark_local",
            "metadata_local",
            "stems_local"
        )
        if (isDeterministicDsp) {
            return AiRouteDecision(
                kind = RoutingTargetKind.LOCAL_DETERMINISTIC_DSP,
                capability = capability,
                candidateProviders = emptyList(),
                reason = "Task '$taskKind' is deterministic local DSP/audio processing (offline capable, zero AI dependency)."
            )
        }

        val consent = AIProviderManager.getConsentState(context)
        val globalCfg = AIProviderManager.getGlobalConfig(context)
        val allProviders = AIProviderManager.listProviders(context)
        val chain = buildCandidateChain(context, allProviders, capability, includesPrivateAudioOrFingerprint, consent)

        if (globalCfg.strictOfflineMode || localOnly) {
            val offlineLocalOnly = chain.filter { it.type == AiProviderType.LOCAL_SERVER || isLocalEndpoint(it.endpointUrl) }
            if (offlineLocalOnly.isEmpty()) {
                return AiRouteDecision(
                    kind = RoutingTargetKind.BLOCKED_MISSING_CONSENT,
                    capability = capability,
                    candidateProviders = emptyList(),
                    reason = "Mode hors-ligne : appels cloud bloqués (serveur local / PrivateLM / GGUF uniquement)."
                )
            }
            return AiRouteDecision(
                kind = RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT,
                capability = capability,
                candidateProviders = offlineLocalOnly,
                reason = "Mode hors-ligne : routage vers serveur local / PrivateLM (${offlineLocalOnly.first().displayName})."
            )
        }

        if (includesPrivateAudioOrFingerprint && !consent.allowAudioOrFingerprintUpload && chain.isEmpty()) {
            return AiRouteDecision(
                kind = RoutingTargetKind.BLOCKED_MISSING_CONSENT,
                capability = capability,
                candidateProviders = emptyList(),
                reason = "Explicit consent required before sending private audio or acoustic fingerprints to external cloud providers."
            )
        }

        if (!consent.allowExternalAiTextMetrics) {
            val localOnly = chain.filter { it.type == AiProviderType.LOCAL_SERVER || isLocalEndpoint(it.endpointUrl) }
            if (localOnly.isEmpty()) {
                return AiRouteDecision(
                    kind = RoutingTargetKind.BLOCKED_MISSING_CONSENT,
                    capability = capability,
                    candidateProviders = emptyList(),
                    reason = "External AI reasoning disabled by user consent and no local LLM server is active."
                )
            }
            return AiRouteDecision(
                kind = RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT,
                capability = capability,
                candidateProviders = localOnly,
                reason = "Routed strictly to local endpoint(s) per user consent policy."
            )
        }

        return AiRouteDecision(
            kind = RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT,
            capability = capability,
            candidateProviders = chain,
            reason = if (chain.isEmpty()) {
                "No enabled/ready AI provider available; caller should fall back to deterministic engine."
            } else {
                "Ordered ${chain.size} ready provider(s): ${chain.joinToString(" -> ") { it.id }}"
            }
        )
    }

    /**
     * Deterministic loop-free candidate ordering:
     * 1) Default ready provider -> explicit fallback chain (visited-guarded)
     * 2) Remaining ready & capable providers sorted by priority
     */
    fun buildCandidateChain(
        context: Context,
        providers: List<AiProviderProfile>,
        capability: AiCapability,
        includesPrivateAudioOrFingerprint: Boolean = false,
        consent: CloudConsentState = AIProviderManager.getConsentState(context),
        routingChain: AiRoutingChainConfig = AIProviderManager.getRoutingChain(context)
    ): List<AiProviderProfile> {
        val byId = providers.associateBy { it.id }
        val eligible = providers.filter { p ->
            AIProviderManager.isProviderReady(context, p) &&
                capability in p.capabilities &&
                isAllowedByConsent(p, includesPrivateAudioOrFingerprint, consent)
        }
        val eligibleIds = eligible.map { it.id }.toSet()
        val ordered = mutableListOf<AiProviderProfile>()
        val visited = mutableSetOf<String>()

        fun addIfEligible(p: AiProviderProfile?, isFallback: Boolean) {
            if (p == null || p.id !in eligibleIds) return
            if (isFallback && !routingChain.allowPaidFallback && AIProviderManager.isPaidProvider(p)) return
            if (visited.add(p.id)) ordered.add(p)
        }

        // 1) Explicit Primary -> Backup 1 -> Backup 2 from AiRoutingChainConfig
        val primary = byId[routingChain.primaryId]?.takeIf { it.id in eligibleIds }
            ?: eligible.firstOrNull { it.isDefault }
            ?: eligible.minByOrNull { it.priority }
        addIfEligible(primary, isFallback = false)
        routingChain.backup1Id?.let { addIfEligible(byId[it], isFallback = ordered.isNotEmpty()) }
        routingChain.backup2Id?.let { addIfEligible(byId[it], isFallback = ordered.isNotEmpty()) }

        // 2) Follow per-provider explicit fallback link chain (cycle-guarded, unbounded)
        var cursor = primary
        val walked = mutableSetOf<String>()
        if (cursor != null) walked.add(cursor.id)
        while (cursor != null) {
            val nextId = cursor.fallbackProviderId
            if (nextId.isNullOrBlank() || !walked.add(nextId)) break
            val next = byId[nextId] ?: break
            addIfEligible(next, isFallback = true)
            cursor = next
        }

        // 3) Remaining eligible providers sorted by priority
        eligible.sortedBy { it.priority }.forEach { addIfEligible(it, isFallback = ordered.isNotEmpty()) }
        return ordered
    }

    private fun isAllowedByConsent(
        provider: AiProviderProfile,
        includesPrivateAudioOrFingerprint: Boolean,
        consent: CloudConsentState
    ): Boolean {
        val local = provider.type == AiProviderType.LOCAL_SERVER || isLocalEndpoint(provider.endpointUrl)
        if (local) return true
        if (!consent.allowExternalAiTextMetrics) return false
        if (includesPrivateAudioOrFingerprint && !consent.allowAudioOrFingerprintUpload) return false
        return true
    }
}
