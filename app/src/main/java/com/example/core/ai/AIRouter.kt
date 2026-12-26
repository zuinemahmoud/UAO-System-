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
 * builds a loop-free ordered provider chain, and enforces strict offline/consent gates
 * strictly based on the parsed endpoint host via [PrivacyNetworkGuard] (never trusting
 * a declarative `LOCAL_SERVER` provider type alone).
 */
object AIRouter {

    fun isLocalEndpoint(endpointUrl: String): Boolean =
        PrivacyNetworkGuard.isStrictlyLoopbackHost(endpointUrl)

    fun routeOperation(
        context: Context,
        taskKind: String,
        capability: AiCapability = AiCapability.PLANNING,
        includesPrivateAudioOrFingerprint: Boolean = false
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
        val chain = buildCandidateChain(
            context = context,
            providers = allProviders,
            capability = capability,
            includesPrivateAudioOrFingerprint = includesPrivateAudioOrFingerprint,
            consent = consent,
            routingChain = AIProviderManager.getRoutingChain(context),
            globalConfig = globalCfg
        )

        if (globalCfg.strictOfflineMode) {
            val offlineLocalOnly = chain.filter {
                PrivacyNetworkGuard.isAllowedLocalEndpoint(it.endpointUrl, globalCfg.allowLanEndpoints)
            }
            if (offlineLocalOnly.isEmpty()) {
                return AiRouteDecision(
                    kind = RoutingTargetKind.BLOCKED_MISSING_CONSENT,
                    capability = capability,
                    candidateProviders = emptyList(),
                    reason = "Mode strict hors-ligne activé : appels cloud bloqués (serveur loopback local / PrivateLM / GGUF uniquement)."
                )
            }
            return AiRouteDecision(
                kind = RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT,
                capability = capability,
                candidateProviders = offlineLocalOnly,
                reason = "Mode strict hors-ligne : routage vers serveur local vérifié (${offlineLocalOnly.first().displayName})."
            )
        }

        if (includesPrivateAudioOrFingerprint && !consent.allowAudioOrFingerprintUpload && chain.isEmpty()) {
            return AiRouteDecision(
                kind = RoutingTargetKind.BLOCKED_MISSING_CONSENT,
                capability = capability,
                candidateProviders = emptyList(),
                reason = "Consentement explicite requis avant tout envoi d'audio ou d'empreinte acoustique vers un serveur externe."
            )
        }

        if (!consent.allowExternalAiTextMetrics) {
            val localOnly = chain.filter {
                PrivacyNetworkGuard.isAllowedLocalEndpoint(it.endpointUrl, globalCfg.allowLanEndpoints)
            }
            if (localOnly.isEmpty()) {
                return AiRouteDecision(
                    kind = RoutingTargetKind.BLOCKED_MISSING_CONSENT,
                    capability = capability,
                    candidateProviders = emptyList(),
                    reason = "IA externe désactivée (consentement requis) et aucun serveur local vérifié actif."
                )
            }
            return AiRouteDecision(
                kind = RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT,
                capability = capability,
                candidateProviders = localOnly,
                reason = "Routage strictement local selon la politique de confidentialité."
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
        routingChain: AiRoutingChainConfig = AIProviderManager.getRoutingChain(context),
        globalConfig: AiGlobalConfig = AIProviderManager.getGlobalConfig(context)
    ): List<AiProviderProfile> {
        val byId = providers.associateBy { it.id }
        val eligible = providers.filter { p ->
            AIProviderManager.isProviderReady(context, p) &&
                capability in p.capabilities &&
                isAllowedByConsent(p, includesPrivateAudioOrFingerprint, consent, globalConfig)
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
        consent: CloudConsentState,
        globalConfig: AiGlobalConfig
    ): Boolean {
        val local = PrivacyNetworkGuard.isAllowedLocalEndpoint(provider.endpointUrl, globalConfig.allowLanEndpoints)
        if (local) return true
        if (globalConfig.strictOfflineMode) return false
        if (!consent.allowExternalAiTextMetrics) return false
        if (includesPrivateAudioOrFingerprint && !consent.allowAudioOrFingerprintUpload) return false
        return true
    }
}
