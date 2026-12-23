package com.example.core.ai

import android.content.Context
import androidx.core.content.edit

enum class AiProviderId(
    val id: String,
    val label: String,
    val requiresUserKey: Boolean,
    val isLiveAdapter: Boolean,
    val note: String
) {
    GEMINI_FIREBASE(
        id = "gemini_firebase",
        label = "Gemini (Firebase AI Logic)",
        requiresUserKey = false,
        isLiveAdapter = true,
        note = "Active built-in · App Check · No API key required"
    ),
    OPENAI(
        id = "openai",
        label = "OpenAI (BYO Key)",
        requiresUserKey = true,
        isLiveAdapter = true,
        note = "Encrypted Keystore · Live HTTP adapter"
    ),
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek (BYO Key)",
        requiresUserKey = true,
        isLiveAdapter = true,
        note = "Encrypted Keystore · Live OpenAI-compatible HTTP"
    ),
    ANTHROPIC(
        id = "anthropic",
        label = "Anthropic Claude (BYO Key)",
        requiresUserKey = true,
        isLiveAdapter = true,
        note = "Encrypted Keystore · Live Messages HTTP adapter"
    ),
    REMOTE_COMPUTE(
        id = "remote_compute",
        label = "Custom / Local OpenAI-Compatible Endpoint",
        requiresUserKey = false,
        isLiveAdapter = true,
        note = "Custom URL · Local server or OpenAI-compatible API"
    ),
    ACOUSTID(
        id = "acoustid",
        label = "AcoustID Lookup (Optional)",
        requiresUserKey = true,
        isLiveAdapter = true,
        note = "Real AcoustID v2 client · Consent gated"
    );
}

enum class AiProviderType(
    val id: String,
    val label: String,
    val defaultEndpoint: String,
    val defaultModel: String,
    val defaultRequiresKey: Boolean
) {
    GEMINI_FIREBASE(
        id = "gemini_firebase",
        label = "Gemini (Firebase AI Logic)",
        defaultEndpoint = "firebase://ai-logic",
        defaultModel = "gemini-4-hydrogen",
        defaultRequiresKey = false
    ),
    GEMINI_DIRECT_API(
        id = "gemini_direct_api",
        label = "Gemini Direct API (BYO Key)",
        defaultEndpoint = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
        defaultModel = "gemini-2.0-flash",
        defaultRequiresKey = true
    ),
    OPENAI(
        id = "openai",
        label = "OpenAI",
        defaultEndpoint = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
        defaultRequiresKey = true
    ),
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek",
        defaultEndpoint = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-chat",
        defaultRequiresKey = true
    ),
    ANTHROPIC(
        id = "anthropic",
        label = "Anthropic Claude",
        defaultEndpoint = "https://api.anthropic.com/v1/messages",
        defaultModel = "claude-3-5-sonnet-latest",
        defaultRequiresKey = true
    ),
    CUSTOM_OPENAI_COMPATIBLE(
        id = "custom_openai_compatible",
        label = "Custom OpenAI-Compatible",
        defaultEndpoint = "https://api.example.com/v1/chat/completions",
        defaultModel = "custom-model",
        defaultRequiresKey = true
    ),
    LOCAL_SERVER(
        id = "local_server",
        label = "Local Server (Ollama / LM Studio / LocalAI)",
        defaultEndpoint = "http://127.0.0.1:11434/v1/chat/completions",
        defaultModel = "llama3.2",
        defaultRequiresKey = false
    );

    companion object {
        fun fromId(raw: String?): AiProviderType =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: CUSTOM_OPENAI_COMPATIBLE
    }
}

enum class AiCapability(val label: String) {
    DIAGNOSIS("Audio Diagnosis"),
    PLANNING("DIN Orchestration"),
    MASTERING_ADVICE("Mastering Plan"),
    METADATA_REVIEW("Metadata & Tag Review"),
    REPORT_SYNTHESIS("Audit Synthesis"),
    TEXT_CHAT("Studio Assistant")
}

enum class ProviderHostLocation(val label: String) {
    CLOUD_API("Cloud API"),
    LAN_SERVER("LAN Server (WiFi/Ethernet)"),
    LOCAL_DEVICE("On-Device (Localhost)")
}

data class LanServerPreset(
    val name: String,
    val defaultPort: Int,
    val path: String,
    val defaultModel: String,
    val notes: String
) {
    companion object {
        val OLLAMA = LanServerPreset("Ollama", 11434, "/v1/chat/completions", "llama3.2", "Default Ollama REST port 11434")
        val LM_STUDIO = LanServerPreset("LM Studio", 1234, "/v1/chat/completions", "local-model", "Default LM Studio port 1234")
        val LOCAL_AI = LanServerPreset("LocalAI", 8080, "/v1/chat/completions", "gpt-4", "Default LocalAI port 8080")
        val CUSTOM = LanServerPreset("Custom OpenAI Server", 8000, "/v1/chat/completions", "model", "Custom host and port")

        fun buildEndpoint(host: String, port: Int, path: String): String {
            val cleanHost = host.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
            val cleanPath = if (path.startsWith("/")) path else "/$path"
            return "http://$cleanHost:$port$cleanPath"
        }
    }
}

data class AiRoutingChainConfig(
    val primaryId: String = "gemini_firebase",
    val backup1Id: String? = "openai",
    val backup2Id: String? = "deepseek",
    val allowPaidFallback: Boolean = false
)

data class AiProviderProfile(
    val id: String,
    val displayName: String,
    val type: AiProviderType,
    val endpointUrl: String,
    val modelName: String,
    val temperature: Float = 0.25f,
    val maxTokens: Int = 1024,
    val quotaLimitRequests: Int = 200,
    val timeoutMs: Long = 20_000L,
    val priority: Int = 10,
    val enabled: Boolean = false,
    val isDefault: Boolean = false,
    val isCustom: Boolean = false,
    val requiresApiKey: Boolean = type.defaultRequiresKey,
    val fallbackProviderId: String? = null,
    val capabilities: Set<AiCapability> = AiCapability.entries.toSet(),
    val hostLocation: ProviderHostLocation = if (type == AiProviderType.LOCAL_SERVER) ProviderHostLocation.LOCAL_DEVICE else ProviderHostLocation.CLOUD_API,
    val verifiedConnected: Boolean = false,
    val lastVerifiedTimestamp: Long? = null,
    val verifiedModel: String? = null,
    val usageRequests: Int = 0,
    val usageInputChars: Long = 0L,
    val usageOutputChars: Long = 0L,
    val lastLatencyMs: Long? = null,
    val lastError: String? = null,
    val lastTestedOk: Boolean? = null
)

data class AiUsageSnapshot(
    val requestCount: Int = 0,
    val inputChars: Long = 0L,
    val outputChars: Long = 0L,
    val lastProviderId: String = AiProviderId.GEMINI_FIREBASE.id
)

data class CloudConsentState(
    val allowExternalAiTextMetrics: Boolean = true,
    val allowAudioOrFingerprintUpload: Boolean = false,
    val allowAcoustIdLookup: Boolean = false,
    val allowMusicBrainzLookup: Boolean = false
)

/**
 * Tracks real local AI text request & character counts (no fabricated cost estimates).
 */
object AiUsageTracker {
    private const val PREFS = "uao_ai_usage_stats"
    private const val KEY_REQUESTS = "requests"
    private const val KEY_INPUT_CHARS = "input_chars"
    private const val KEY_OUTPUT_CHARS = "output_chars"
    private const val KEY_LAST_PROVIDER = "last_provider"

    fun record(context: Context, providerId: String, inputLen: Int, outputLen: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit {
            putInt(KEY_REQUESTS, prefs.getInt(KEY_REQUESTS, 0) + 1)
            putLong(KEY_INPUT_CHARS, prefs.getLong(KEY_INPUT_CHARS, 0L) + inputLen.coerceAtLeast(0))
            putLong(KEY_OUTPUT_CHARS, prefs.getLong(KEY_OUTPUT_CHARS, 0L) + outputLen.coerceAtLeast(0))
            putString(KEY_LAST_PROVIDER, providerId)
        }
    }

    fun snapshot(context: Context): AiUsageSnapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AiUsageSnapshot(
            requestCount = prefs.getInt(KEY_REQUESTS, 0),
            inputChars = prefs.getLong(KEY_INPUT_CHARS, 0L),
            outputChars = prefs.getLong(KEY_OUTPUT_CHARS, 0L),
            lastProviderId = prefs.getString(KEY_LAST_PROVIDER, AiProviderId.GEMINI_FIREBASE.id)
                ?: AiProviderId.GEMINI_FIREBASE.id
        )
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { clear() }
    }
}
