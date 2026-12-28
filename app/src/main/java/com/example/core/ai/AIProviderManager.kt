package com.example.core.ai

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Multi-IA Provider & Consent Registry.
 * Stores non-secret provider metadata in app preferences and delegates all API keys
 * and watermark secrets exclusively to [SecureKeyVault] (Android Keystore AES-256-GCM).
 */
object AIProviderManager {

    private const val PREFS_PROVIDERS = "uao_v7_ai_providers"
    private const val KEY_PROVIDERS_JSON = "providers_json"
    private const val KEY_ROUTING_CHAIN_JSON = "routing_chain_json"
    private const val KEY_GLOBAL_CONFIG_JSON = "global_ai_config_json"
    private const val PREFS_CONSENT = "uao_v7_cloud_consent"
    private const val KEY_CONSENT_AI_METRICS = "allow_ai_metrics"
    private const val KEY_CONSENT_AUDIO_UPLOAD = "allow_audio_fp_upload"
    private const val KEY_CONSENT_ACOUSTID = "allow_acoustid"
    private const val KEY_CONSENT_MUSICBRAINZ = "allow_musicbrainz"

    const val PRIVATELM_PROVIDER_ID = "privatelms_local"

    const val ACOUSTID_SECRET_SLOT = "acoustid"
    const val WATERMARK_SECRET_SLOT = "watermark_master_secret"

    fun secretSlotId(providerId: String): String = when (providerId) {
        "openai", "anthropic", "acoustid", "remote_compute" -> providerId
        else -> "v7_ai_$providerId"
    }

    fun defaultSeedProviders(): List<AiProviderProfile> = listOf(
        AiProviderProfile(
            id = "openai",
            displayName = "OpenAI",
            type = AiProviderType.OPENAI,
            endpointUrl = AiProviderType.OPENAI.defaultEndpoint,
            modelName = AiProviderType.OPENAI.defaultModel,
            temperature = 0.2f,
            maxTokens = 1536,
            quotaLimitRequests = 200,
            timeoutMs = 20_000L,
            priority = 3,
            enabled = false,
            isDefault = false,
            isCustom = false,
            requiresApiKey = true,
            fallbackProviderId = "deepseek",
            capabilities = AiCapability.entries.toSet()
        ),
        AiProviderProfile(
            id = "deepseek",
            displayName = "DeepSeek",
            type = AiProviderType.DEEPSEEK,
            endpointUrl = AiProviderType.DEEPSEEK.defaultEndpoint,
            modelName = AiProviderType.DEEPSEEK.defaultModel,
            temperature = 0.2f,
            maxTokens = 1536,
            quotaLimitRequests = 200,
            timeoutMs = 20_000L,
            priority = 3,
            enabled = false,
            isDefault = false,
            isCustom = false,
            requiresApiKey = true,
            fallbackProviderId = "anthropic",
            capabilities = AiCapability.entries.toSet()
        ),
        AiProviderProfile(
            id = "anthropic",
            displayName = "Anthropic Claude",
            type = AiProviderType.ANTHROPIC,
            endpointUrl = AiProviderType.ANTHROPIC.defaultEndpoint,
            modelName = AiProviderType.ANTHROPIC.defaultModel,
            temperature = 0.2f,
            maxTokens = 1536,
            quotaLimitRequests = 200,
            timeoutMs = 22_000L,
            priority = 4,
            enabled = false,
            isDefault = false,
            isCustom = false,
            requiresApiKey = true,
            fallbackProviderId = "local_server",
            capabilities = AiCapability.entries.toSet()
        ),
        AiProviderProfile(
            id = "local_server",
            displayName = "Local OpenAI Server",
            type = AiProviderType.LOCAL_SERVER,
            endpointUrl = AiProviderType.LOCAL_SERVER.defaultEndpoint,
            modelName = AiProviderType.LOCAL_SERVER.defaultModel,
            temperature = 0.2f,
            maxTokens = 1024,
            quotaLimitRequests = 0,
            timeoutMs = 15_000L,
            priority = 5,
            enabled = false,
            isDefault = false,
            isCustom = false,
            requiresApiKey = false,
            fallbackProviderId = null,
            capabilities = AiCapability.entries.toSet()
        )
    )

    @Synchronized
    fun listProviders(context: Context): List<AiProviderProfile> {
        val prefs = context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PROVIDERS_JSON, null)
        if (raw.isNullOrBlank()) {
            val seed = defaultSeedProviders()
            persistProviders(context, seed)
            return seed
        }
        return try {
            val arr = JSONArray(raw)
            val list = buildList {
                for (i in 0 until arr.length()) {
                    parseProvider(arr.optJSONObject(i) ?: continue)?.let { add(it) }
                }
            }
            val baseList = if (list.isEmpty()) defaultSeedProviders() else list
            val cleaned = baseList.filterNot { it.id == "gemini_firebase" || it.id == "gemini_direct" }
            (if (cleaned.isEmpty()) defaultSeedProviders() else cleaned).sortedBy { it.priority }
        } catch (_: Exception) {
            defaultSeedProviders()
        }
    }

    @Synchronized
    fun getProvider(context: Context, providerId: String): AiProviderProfile? =
        listProviders(context).firstOrNull { it.id == providerId }

    @Synchronized
    fun saveProvider(
        context: Context,
        profile: AiProviderProfile,
        newApiKey: String? = null
    ): AiProviderProfile {
        val current = listProviders(context).toMutableList()
        val cleanId = profile.id.trim().ifBlank { "custom_${UUID.randomUUID().toString().take(8)}" }
        val normalized = profile.copy(
            id = cleanId,
            displayName = profile.displayName.trim().ifBlank { profile.type.label },
            endpointUrl = profile.endpointUrl.trim().ifBlank { profile.type.defaultEndpoint },
            modelName = profile.modelName.trim().ifBlank { profile.type.defaultModel },
            temperature = profile.temperature.coerceIn(0f, 1.5f),
            maxTokens = profile.maxTokens.coerceIn(128, 8192),
            quotaLimitRequests = profile.quotaLimitRequests.coerceAtLeast(0),
            timeoutMs = profile.timeoutMs.coerceIn(1_000L, 60_000L),
            priority = profile.priority.coerceIn(1, 999)
        )

        if (!newApiKey.isNullOrBlank()) {
            SecureKeyVault.storeSecret(context, secretSlotId(cleanId), newApiKey)
        }

        val updatedList = current.map { existing ->
            if (normalized.isDefault && existing.id != cleanId) existing.copy(isDefault = false) else existing
        }.toMutableList()

        val idx = updatedList.indexOfFirst { it.id == cleanId }
        if (idx >= 0) {
            updatedList[idx] = normalized
        } else {
            updatedList.add(normalized)
        }
        persistProviders(context, updatedList.sortedBy { it.priority })
        if (normalized.isDefault) {
            syncRoutingPrimary(context, normalized.id)
        }
        return normalized
    }

    @Synchronized
    fun createCustomProvider(
        context: Context,
        displayName: String,
        endpointUrl: String,
        modelName: String,
        apiKey: String?,
        requiresApiKey: Boolean = !apiKey.isNullOrBlank(),
        type: AiProviderType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
        priority: Int = 6,
        timeoutMs: Long = 20_000L,
        quotaLimitRequests: Int = 100,
        temperature: Float = 0.25f,
        maxTokens: Int = 1024,
        hostLocation: ProviderHostLocation? = null,
        setAsDefault: Boolean = false
    ): AiProviderProfile {
        val id = "custom_${UUID.randomUUID().toString().take(8)}"
        val resolvedLocation = hostLocation ?: when {
            AIRouter.isLocalEndpoint(endpointUrl) -> ProviderHostLocation.LOCAL_DEVICE
            type == AiProviderType.LOCAL_SERVER -> ProviderHostLocation.LAN_SERVER
            else -> ProviderHostLocation.CLOUD_API
        }
        val profile = AiProviderProfile(
            id = id,
            displayName = displayName.trim().ifBlank { "Custom AI Endpoint" },
            type = type,
            endpointUrl = endpointUrl.trim(),
            modelName = modelName.trim().ifBlank { "gpt-4o-mini" },
            temperature = temperature,
            maxTokens = maxTokens,
            timeoutMs = timeoutMs,
            quotaLimitRequests = quotaLimitRequests,
            priority = priority,
            enabled = true,
            isDefault = setAsDefault,
            isCustom = true,
            requiresApiKey = requiresApiKey,
            fallbackProviderId = "local_server",
            hostLocation = resolvedLocation
        )
        return saveProvider(context, profile, apiKey)
    }

    @Synchronized
    fun upsertPrivateLmProvider(
        context: Context,
        port: Int = LanServerPreset.PRIVATELM.defaultPort,
        modelName: String = LanServerPreset.PRIVATELM.defaultModel,
        setAsDefault: Boolean = true
    ): AiProviderProfile {
        val endpoint = LanServerPreset.buildEndpoint("127.0.0.1", port, LanServerPreset.PRIVATELM.path)
        val existing = getProvider(context, PRIVATELM_PROVIDER_ID)
        val profile = (existing ?: AiProviderProfile(
            id = PRIVATELM_PROVIDER_ID,
            displayName = "PrivateLM (Android Local)",
            type = AiProviderType.LOCAL_SERVER,
            endpointUrl = endpoint,
            modelName = modelName,
            temperature = 0.25f,
            maxTokens = 1024,
            quotaLimitRequests = 0,
            timeoutMs = 15_000L,
            priority = 1,
            enabled = true,
            isDefault = setAsDefault,
            isCustom = false,
            requiresApiKey = false,
            fallbackProviderId = "local_server",
            hostLocation = ProviderHostLocation.LOCAL_DEVICE
        )).copy(
            endpointUrl = endpoint,
            modelName = modelName.trim().ifBlank { existing?.modelName ?: LanServerPreset.PRIVATELM.defaultModel },
            enabled = true,
            isDefault = setAsDefault
        )
        val saved = saveProvider(context, profile, null)
        val global = getGlobalConfig(context)
        setGlobalConfig(context, global.copy(privateLmPreferredPort = port))
        return saved
    }

    @Synchronized
    fun getGlobalConfig(context: Context): AiGlobalConfig {
        val raw = context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
            .getString(KEY_GLOBAL_CONFIG_JSON, null) ?: return AiGlobalConfig()
        return try {
            val o = JSONObject(raw)
            val strict = o.optBoolean("strictOfflineMode", false)
            val ggufFirst = o.optBoolean("useLoadedLocalGgufFirst", true)
            val modeId = o.optString("preferredMode", "").ifBlank {
                when {
                    strict -> AiPreferredMode.OFFLINE_ONLY.id
                    !ggufFirst -> AiPreferredMode.API_FIRST.id
                    else -> AiPreferredMode.AUTO.id
                }
            }
            AiGlobalConfig(
                strictOfflineMode = strict,
                useLoadedLocalGgufFirst = ggufFirst,
                globalSystemPrompt = o.optString("globalSystemPrompt").ifBlank { AiGlobalConfig().globalSystemPrompt },
                defaultTemperature = o.optDouble("defaultTemperature", 0.25).toFloat().coerceIn(0f, 1.5f),
                defaultMaxTokens = o.optInt("defaultMaxTokens", 1024).coerceIn(128, 8192),
                defaultTimeoutMs = o.optLong("defaultTimeoutMs", 20_000L).coerceIn(2_000L, 60_000L),
                privateLmPreferredPort = o.optInt("privateLmPreferredPort", 8080).coerceIn(1, 65535),
                preferredMode = AiPreferredMode.fromId(modeId).id,
                allowCrossModeFallback = o.optBoolean("allowCrossModeFallback", true)
            )
        } catch (_: Exception) {
            AiGlobalConfig()
        }
    }

    @Synchronized
    fun setGlobalConfig(context: Context, config: AiGlobalConfig) {
        val mode = AiPreferredMode.fromId(config.preferredMode)
        val o = JSONObject().apply {
            put("strictOfflineMode", config.strictOfflineMode || mode == AiPreferredMode.OFFLINE_ONLY)
            put("useLoadedLocalGgufFirst", config.useLoadedLocalGgufFirst)
            put("globalSystemPrompt", config.globalSystemPrompt.trim().ifBlank { AiGlobalConfig().globalSystemPrompt })
            put("defaultTemperature", config.defaultTemperature.coerceIn(0f, 1.5f).toDouble())
            put("defaultMaxTokens", config.defaultMaxTokens.coerceIn(128, 8192))
            put("defaultTimeoutMs", config.defaultTimeoutMs.coerceIn(2_000L, 60_000L))
            put("privateLmPreferredPort", config.privateLmPreferredPort.coerceIn(1, 65535))
            put("preferredMode", mode.id)
            put("allowCrossModeFallback", config.allowCrossModeFallback)
        }
        context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
            .edit { putString(KEY_GLOBAL_CONFIG_JSON, o.toString()) }
    }

    @Synchronized
    fun deleteCustomProvider(context: Context, providerId: String): Boolean {
        val current = listProviders(context)
        val target = current.firstOrNull { it.id == providerId } ?: return false
        if (!target.isCustom) return false
        SecureKeyVault.clearSecret(context, secretSlotId(providerId))
        val remaining = current.filterNot { it.id == providerId }
        val ensuredDefault = if (remaining.none { it.isDefault } && remaining.isNotEmpty()) {
            remaining.mapIndexed { idx, p -> if (idx == 0) p.copy(isDefault = true) else p }
        } else remaining
        persistProviders(context, ensuredDefault)
        return true
    }

    @Synchronized
    fun setDefaultProvider(context: Context, providerId: String) {
        val updated = listProviders(context).map { p ->
            if (p.id == providerId) p.copy(isDefault = true, enabled = true)
            else p.copy(isDefault = false)
        }
        persistProviders(context, updated)
        syncRoutingPrimary(context, providerId)
    }

    private fun syncRoutingPrimary(context: Context, providerId: String) {
        val prefs = context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ROUTING_CHAIN_JSON, null)
        val o = try {
            if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        o.put("primaryId", providerId)
        if (!o.has("backup1Id")) o.put("backup1Id", "")
        if (!o.has("backup2Id")) o.put("backup2Id", "")
        if (!o.has("allowPaidFallback")) o.put("allowPaidFallback", false)
        prefs.edit { putString(KEY_ROUTING_CHAIN_JSON, o.toString()) }
    }

    @Synchronized
    fun setProviderEnabled(context: Context, providerId: String, enabled: Boolean) {
        val updated = listProviders(context).map { p ->
            if (p.id == providerId) p.copy(enabled = enabled) else p
        }
        persistProviders(context, updated)
    }

    @Synchronized
    fun setFallbackProvider(
        context: Context,
        providerId: String,
        fallbackProviderId: String?
    ): Boolean {
        val cleanFb = fallbackProviderId?.trim()?.ifBlank { null }
        if (cleanFb == providerId) return false
        val current = listProviders(context)
        if (current.none { it.id == providerId }) return false
        if (cleanFb != null && current.none { it.id == cleanFb }) return false
        val updated = current.map { p ->
            if (p.id == providerId) p.copy(fallbackProviderId = cleanFb) else p
        }
        persistProviders(context, updated)
        return true
    }

    fun detectFallbackCycle(providers: List<AiProviderProfile>, startId: String): Boolean {
        val byId = providers.associateBy { it.id }
        val visited = mutableSetOf<String>()
        var cursor: String? = startId
        while (cursor != null) {
            if (!visited.add(cursor)) return true
            cursor = byId[cursor]?.fallbackProviderId
        }
        return false
    }

    @Synchronized
    fun recordUsageAndStatus(
        context: Context,
        providerId: String,
        inputChars: Int,
        outputChars: Int,
        latencyMs: Long?,
        success: Boolean,
        errorSummary: String? = null
    ) {
        val cleanError = errorSummary?.let { sanitizeDiagnostic(context, providerId, it) }
        val updated = listProviders(context).map { p ->
            if (p.id == providerId) {
                p.copy(
                    usageRequests = p.usageRequests + 1,
                    usageInputChars = p.usageInputChars + inputChars.coerceAtLeast(0),
                    usageOutputChars = p.usageOutputChars + outputChars.coerceAtLeast(0),
                    lastLatencyMs = latencyMs ?: p.lastLatencyMs,
                    lastTestedOk = success,
                    lastError = if (success) null else cleanError
                )
            } else p
        }
        persistProviders(context, updated)
        if (success) {
            AiUsageTracker.record(context, providerId, inputChars, outputChars)
        }
    }

    @Synchronized
    fun resetQuotasAndDiagnostics(context: Context) {
        val updated = listProviders(context).map {
            it.copy(usageRequests = 0, usageInputChars = 0L, usageOutputChars = 0L, lastError = null)
        }
        persistProviders(context, updated)
    }

    fun hasApiKey(context: Context, provider: AiProviderProfile): Boolean {
        if (!provider.requiresApiKey) return true
        return SecureKeyVault.hasSecret(context, secretSlotId(provider.id))
    }

    fun readApiKey(context: Context, provider: AiProviderProfile): String? =
        SecureKeyVault.readSecret(context, secretSlotId(provider.id))

    fun maskedApiKey(context: Context, provider: AiProviderProfile): String {
        if (!provider.requiresApiKey) return "Optional"
        return SecureKeyVault.maskedPreview(context, secretSlotId(provider.id))
    }

    fun storeApiKey(context: Context, providerId: String, rawKey: String): Boolean =
        SecureKeyVault.storeSecret(context, secretSlotId(providerId), rawKey)

    fun clearApiKey(context: Context, providerId: String) {
        SecureKeyVault.clearSecret(context, secretSlotId(providerId))
    }

    fun isQuotaExceeded(provider: AiProviderProfile): Boolean =
        provider.quotaLimitRequests > 0 && provider.usageRequests >= provider.quotaLimitRequests

    fun isProviderReady(context: Context, provider: AiProviderProfile): Boolean =
        provider.enabled && !isQuotaExceeded(provider) && hasApiKey(context, provider)

    fun sanitizeDiagnostic(context: Context, providerId: String?, message: String): String {
        val secrets = buildList {
            if (!providerId.isNullOrBlank()) {
                add(SecureKeyVault.readSecret(context, secretSlotId(providerId)))
            }
            add(SecureKeyVault.readSecret(context, ACOUSTID_SECRET_SLOT))
            add(SecureKeyVault.readSecret(context, WATERMARK_SECRET_SLOT))
        }
        return SecureKeyVault.redactSecrets(message, secrets).take(320)
    }

    // --- Explicit Cloud / Privacy Consent Gates ---
    fun getConsentState(context: Context): CloudConsentState {
        val prefs = context.getSharedPreferences(PREFS_CONSENT, Context.MODE_PRIVATE)
        return CloudConsentState(
            allowExternalAiTextMetrics = prefs.getBoolean(KEY_CONSENT_AI_METRICS, true),
            allowAudioOrFingerprintUpload = prefs.getBoolean(KEY_CONSENT_AUDIO_UPLOAD, false),
            allowAcoustIdLookup = prefs.getBoolean(KEY_CONSENT_ACOUSTID, false),
            allowMusicBrainzLookup = prefs.getBoolean(KEY_CONSENT_MUSICBRAINZ, false)
        )
    }

    fun setConsentState(context: Context, state: CloudConsentState) {
        context.getSharedPreferences(PREFS_CONSENT, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_CONSENT_AI_METRICS, state.allowExternalAiTextMetrics)
            putBoolean(KEY_CONSENT_AUDIO_UPLOAD, state.allowAudioOrFingerprintUpload)
            putBoolean(KEY_CONSENT_ACOUSTID, state.allowAcoustIdLookup)
            putBoolean(KEY_CONSENT_MUSICBRAINZ, state.allowMusicBrainzLookup)
        }
    }

    fun hasPrivateAudioCloudConsent(context: Context): Boolean =
        getConsentState(context).allowAudioOrFingerprintUpload

    fun isPaidProvider(profile: AiProviderProfile): Boolean {
        if (profile.type == AiProviderType.LOCAL_SERVER) return false
        if (AIRouter.isLocalEndpoint(profile.endpointUrl)) return false
        return profile.requiresApiKey
    }

    fun getRoutingChain(context: Context): AiRoutingChainConfig {
        val raw = context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
            .getString(KEY_ROUTING_CHAIN_JSON, null) ?: return AiRoutingChainConfig()
        return try {
            val o = JSONObject(raw)
            AiRoutingChainConfig(
                primaryId = o.optString("primaryId", "local_server").ifBlank { "local_server" },
                backup1Id = o.optString("backup1Id").ifBlank { null },
                backup2Id = o.optString("backup2Id").ifBlank { null },
                allowPaidFallback = o.optBoolean("allowPaidFallback", false)
            )
        } catch (_: Exception) {
            AiRoutingChainConfig()
        }
    }

    fun setRoutingChain(context: Context, chain: AiRoutingChainConfig) {
        val o = JSONObject().apply {
            put("primaryId", chain.primaryId)
            put("backup1Id", chain.backup1Id ?: "")
            put("backup2Id", chain.backup2Id ?: "")
            put("allowPaidFallback", chain.allowPaidFallback)
        }
        context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
            .edit { putString(KEY_ROUTING_CHAIN_JSON, o.toString()) }
        setDefaultProvider(context, chain.primaryId)
    }

    /**
     * Exports provider configuration JSON with ZERO API keys or Keystore secrets included.
     */
    fun exportProvidersConfigJsonWithoutSecrets(context: Context): String {
        val providers = listProviders(context)
        val chain = getRoutingChain(context)
        val arr = JSONArray()
        providers.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("displayName", p.displayName)
                put("type", p.type.id)
                put("endpointUrl", p.endpointUrl)
                put("modelName", p.modelName)
                put("temperature", p.temperature.toDouble())
                put("maxTokens", p.maxTokens)
                put("quotaLimitRequests", p.quotaLimitRequests)
                put("timeoutMs", p.timeoutMs)
                put("priority", p.priority)
                put("enabled", p.enabled)
                put("isDefault", p.isDefault)
                put("isCustom", p.isCustom)
                put("requiresApiKey", p.requiresApiKey)
                put("fallbackProviderId", p.fallbackProviderId ?: "")
                put("capabilities", JSONArray(p.capabilities.map { it.name }))
            })
        }
        val root = JSONObject().apply {
            put("schemaVersion", 7)
            put("secretsIncluded", false)
            put("routingChain", JSONObject().apply {
                put("primaryId", chain.primaryId)
                put("backup1Id", chain.backup1Id ?: "")
                put("backup2Id", chain.backup2Id ?: "")
                put("allowPaidFallback", chain.allowPaidFallback)
            })
            put("providers", arr)
        }
        return root.toString(2)
    }

    fun importProvidersConfigJson(context: Context, jsonText: String): Pair<Int, String?> {
        return try {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("providers") ?: return 0 to "Missing 'providers' array"
            var imported = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                // Never import any accidental secret/apiKey fields from JSON
                val p = parseProvider(o) ?: continue
                saveProvider(context, p, newApiKey = null)
                imported++
            }
            root.optJSONObject("routingChain")?.let { c ->
                setRoutingChain(
                    context,
                    AiRoutingChainConfig(
                        primaryId = c.optString("primaryId", "local_server").ifBlank { "local_server" },
                        backup1Id = c.optString("backup1Id").ifBlank { null },
                        backup2Id = c.optString("backup2Id").ifBlank { null },
                        allowPaidFallback = c.optBoolean("allowPaidFallback", false)
                    )
                )
            }
            imported to null
        } catch (e: Exception) {
            0 to "Invalid JSON: ${e.message}"
        }
    }

    private fun persistProviders(context: Context, providers: List<AiProviderProfile>) {
        val arr = JSONArray()
        providers.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("displayName", p.displayName)
                    put("type", p.type.id)
                    put("endpointUrl", p.endpointUrl)
                    put("modelName", p.modelName)
                    put("temperature", p.temperature.toDouble())
                    put("maxTokens", p.maxTokens)
                    put("quotaLimitRequests", p.quotaLimitRequests)
                    put("timeoutMs", p.timeoutMs)
                    put("priority", p.priority)
                    put("enabled", p.enabled)
                    put("isDefault", p.isDefault)
                    put("isCustom", p.isCustom)
                    put("requiresApiKey", p.requiresApiKey)
                    put("fallbackProviderId", p.fallbackProviderId ?: "")
                    put("capabilities", JSONArray(p.capabilities.map { it.name }))
                    put("hostLocation", p.hostLocation.name)
                    put("verifiedConnected", p.verifiedConnected)
                    if (p.lastVerifiedTimestamp != null) put("lastVerifiedTimestamp", p.lastVerifiedTimestamp)
                    if (p.verifiedModel != null) put("verifiedModel", p.verifiedModel)
                    put("usageRequests", p.usageRequests)
                    put("usageInputChars", p.usageInputChars)
                    put("usageOutputChars", p.usageOutputChars)
                    if (p.lastLatencyMs != null) put("lastLatencyMs", p.lastLatencyMs)
                    if (p.lastError != null) put("lastError", p.lastError)
                    if (p.lastTestedOk != null) put("lastTestedOk", p.lastTestedOk)
                }
            )
        }
        context.getSharedPreferences(PREFS_PROVIDERS, Context.MODE_PRIVATE)
            .edit { putString(KEY_PROVIDERS_JSON, arr.toString()) }
    }

    private fun parseProvider(o: JSONObject): AiProviderProfile? {
        val id = o.optString("id").trim()
        if (id.isEmpty()) return null
        val type = AiProviderType.fromId(o.optString("type"))
        val capArr = o.optJSONArray("capabilities")
        val caps = if (capArr != null && capArr.length() > 0) {
            buildSet {
                for (i in 0 until capArr.length()) {
                    AiCapability.entries.firstOrNull { it.name == capArr.optString(i) }?.let { add(it) }
                }
            }.ifEmpty { AiCapability.entries.toSet() }
        } else {
            AiCapability.entries.toSet()
        }
        val fb = o.optString("fallbackProviderId").trim().ifBlank { null }
        val location = runCatching {
            ProviderHostLocation.valueOf(o.optString("hostLocation", if (type == AiProviderType.LOCAL_SERVER) "LOCAL_DEVICE" else "CLOUD_API"))
        }.getOrDefault(if (type == AiProviderType.LOCAL_SERVER) ProviderHostLocation.LOCAL_DEVICE else ProviderHostLocation.CLOUD_API)

        return AiProviderProfile(
            id = id,
            displayName = o.optString("displayName", type.label),
            type = type,
            endpointUrl = o.optString("endpointUrl", type.defaultEndpoint),
            modelName = o.optString("modelName", type.defaultModel),
            temperature = o.optDouble("temperature", 0.25).toFloat().coerceIn(0f, 1.5f),
            maxTokens = o.optInt("maxTokens", 1024).coerceIn(128, 8192),
            quotaLimitRequests = o.optInt("quotaLimitRequests", 200).coerceAtLeast(0),
            timeoutMs = o.optLong("timeoutMs", 20_000L).coerceIn(1_000L, 60_000L),
            priority = o.optInt("priority", 10).coerceIn(1, 999),
            enabled = o.optBoolean("enabled", false),
            isDefault = o.optBoolean("isDefault", false),
            isCustom = o.optBoolean("isCustom", false),
            requiresApiKey = o.optBoolean("requiresApiKey", type.defaultRequiresKey),
            fallbackProviderId = fb,
            capabilities = caps,
            hostLocation = location,
            verifiedConnected = o.optBoolean("verifiedConnected", false),
            lastVerifiedTimestamp = if (o.has("lastVerifiedTimestamp")) o.optLong("lastVerifiedTimestamp") else null,
            verifiedModel = if (o.has("verifiedModel")) o.optString("verifiedModel").ifBlank { null } else null,
            usageRequests = o.optInt("usageRequests", 0),
            usageInputChars = o.optLong("usageInputChars", 0L),
            usageOutputChars = o.optLong("usageOutputChars", 0L),
            lastLatencyMs = if (o.has("lastLatencyMs")) o.optLong("lastLatencyMs") else null,
            lastError = if (o.has("lastError")) o.optString("lastError").ifBlank { null } else null,
            lastTestedOk = if (o.has("lastTestedOk")) o.optBoolean("lastTestedOk") else null
        )
    }

    @Synchronized
    fun recordVerificationResult(
        context: Context,
        providerId: String,
        success: Boolean,
        latencyMs: Long,
        reportedModel: String?,
        errorMessage: String? = null
    ) {
        val cleanError = errorMessage?.let { sanitizeDiagnostic(context, providerId, it) }
        val updated = listProviders(context).map { p ->
            if (p.id == providerId) {
                p.copy(
                    verifiedConnected = success,
                    lastVerifiedTimestamp = System.currentTimeMillis(),
                    verifiedModel = if (success) reportedModel else p.verifiedModel,
                    lastLatencyMs = latencyMs,
                    lastTestedOk = success,
                    lastError = if (success) null else cleanError
                )
            } else p
        }
        persistProviders(context, updated)
    }
}
