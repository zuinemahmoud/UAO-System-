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
    UAO_SMART_INTELLIGENCE(
        id = "uao_smart_intelligence",
        label = "UAO Smart Intelligence (Hors ligne)",
        requiresUserKey = false,
        isLiveAdapter = true,
        note = "Moteur natif hors ligne · Arbres de décision · Règles · Bandit contextuel"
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
        val PRIVATELM = LanServerPreset(
            "PrivateLM (Android Local)",
            8080,
            "/v1/chat/completions",
            "local-model",
            "Serveur HTTP local PrivateLM / llama.cpp sur Android (ports 8080, 11434, 8081, 1234, 5000)"
        )
        val OLLAMA = LanServerPreset("Ollama", 11434, "/v1/chat/completions", "llama3.2", "Default Ollama REST port 11434")
        val LM_STUDIO = LanServerPreset("LM Studio", 1234, "/v1/chat/completions", "local-model", "Default LM Studio port 1234")
        val LOCAL_AI = LanServerPreset("LocalAI", 8080, "/v1/chat/completions", "gpt-4", "Default LocalAI port 8080")
        val CUSTOM = LanServerPreset("Custom OpenAI Server", 8000, "/v1/chat/completions", "model", "Custom host and port")

        val allPresets: List<LanServerPreset> = listOf(PRIVATELM, OLLAMA, LM_STUDIO, LOCAL_AI, CUSTOM)
        val privateLmCandidatePorts: List<Int> = listOf(8080, 11434, 8081, 1234, 5000)

        fun buildEndpoint(host: String, port: Int, path: String): String {
            val cleanHost = host.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
            val cleanPath = if (path.startsWith("/")) path else "/$path"
            return "http://$cleanHost:$port$cleanPath"
        }
    }
}

enum class FreeQuotaCategory(val label: String) {
    ALL("Tous"),
    FREE_CLOUD("Cloud Quota Gratuit"),
    LOCAL_UNLIMITED("Local 100 % Gratuit")
}

data class FreeQuotaAiPreset(
    val id: String,
    val name: String,
    val providerType: AiProviderType,
    val endpointUrl: String,
    val suggestedModel: String,
    val quotaSummary: String,
    val requiresApiKey: Boolean,
    val suggestedQuotaLimit: Int,
    val category: FreeQuotaCategory,
    val signupHint: String
)

/**
 * Extensive directory of real OpenAI-compatible & local endpoints offering free quotas or 0-cost local inference.
 * Strictly Gemini-free & Firebase-free. Users supply their own free API key via Keystore vault (or 0 key locally).
 */
object FreeQuotaAiCatalog {
    val entries: List<FreeQuotaAiPreset> = listOf(
        FreeQuotaAiPreset(
            id = "groq_free",
            name = "Groq Cloud",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.groq.com/openai/v1/chat/completions",
            suggestedModel = "llama-3.1-8b-instant",
            quotaSummary = "Quota gratuit rapide (~14 400 req/j selon modèle)",
            requiresApiKey = true,
            suggestedQuotaLimit = 1000,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "console.groq.com"
        ),
        FreeQuotaAiPreset(
            id = "openrouter_free",
            name = "OpenRouter (:free)",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
            suggestedModel = "meta-llama/llama-3.2-3b-instruct:free",
            quotaSummary = "Pool multi-modèles :free sans facturation",
            requiresApiKey = true,
            suggestedQuotaLimit = 200,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "openrouter.ai/models?max_price=0"
        ),
        FreeQuotaAiPreset(
            id = "github_models_free",
            name = "GitHub Models",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://models.inference.ai.azure.com/chat/completions",
            suggestedModel = "gpt-4o-mini",
            quotaSummary = "Quota gratuit développeur via GitHub PAT",
            requiresApiKey = true,
            suggestedQuotaLimit = 150,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "github.com/marketplace/models"
        ),
        FreeQuotaAiPreset(
            id = "cerebras_free",
            name = "Cerebras Cloud",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.cerebras.ai/v1/chat/completions",
            suggestedModel = "llama3.1-8b",
            quotaSummary = "Palier gratuit ultra-rapide (tokens/sec élevés)",
            requiresApiKey = true,
            suggestedQuotaLimit = 500,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "cloud.cerebras.ai"
        ),
        FreeQuotaAiPreset(
            id = "sambanova_free",
            name = "SambaNova Cloud",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.sambanova.ai/v1/chat/completions",
            suggestedModel = "Meta-Llama-3.1-8B-Instruct",
            quotaSummary = "Palier développeur gratuit (Llama / Qwen)",
            requiresApiKey = true,
            suggestedQuotaLimit = 300,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "cloud.sambanova.ai"
        ),
        FreeQuotaAiPreset(
            id = "mistral_experiment_free",
            name = "Mistral AI (Experiment)",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.mistral.ai/v1/chat/completions",
            suggestedModel = "mistral-small-latest",
            quotaSummary = "Palier Experiment gratuit (RPM limité)",
            requiresApiKey = true,
            suggestedQuotaLimit = 250,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "console.mistral.ai"
        ),
        FreeQuotaAiPreset(
            id = "huggingface_router_free",
            name = "Hugging Face Router",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://router.huggingface.co/v1/chat/completions",
            suggestedModel = "Qwen/Qwen2.5-7B-Instruct",
            quotaSummary = "Crédits mensuels gratuits avec HF Token",
            requiresApiKey = true,
            suggestedQuotaLimit = 300,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "huggingface.co/settings/tokens"
        ),
        FreeQuotaAiPreset(
            id = "nvidia_nim_free",
            name = "NVIDIA NIM API",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://integrate.api.nvidia.com/v1/chat/completions",
            suggestedModel = "meta/llama-3.1-8b-instruct",
            quotaSummary = "Crédits gratuits NVIDIA Developer NIM",
            requiresApiKey = true,
            suggestedQuotaLimit = 300,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "build.nvidia.com"
        ),
        FreeQuotaAiPreset(
            id = "cohere_trial_free",
            name = "Cohere (Compat OpenAI)",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.cohere.com/compatibility/v1/chat/completions",
            suggestedModel = "command-r7b-12-2024",
            quotaSummary = "Clé Trial gratuite à débit modéré",
            requiresApiKey = true,
            suggestedQuotaLimit = 200,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "dashboard.cohere.com"
        ),
        FreeQuotaAiPreset(
            id = "cloudflare_workers_free",
            name = "Cloudflare Workers AI",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.cloudflare.com/client/v4/accounts/{ACCOUNT_ID}/ai/v1/chat/completions",
            suggestedModel = "@cf/meta/llama-3.1-8b-instruct",
            quotaSummary = "10 000 Neurons gratuits/jour (remplacer ACCOUNT_ID)",
            requiresApiKey = true,
            suggestedQuotaLimit = 300,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "dash.cloudflare.com"
        ),
        FreeQuotaAiPreset(
            id = "together_ai_free",
            name = "Together AI",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.together.xyz/v1/chat/completions",
            suggestedModel = "meta-llama/Llama-3.2-3B-Instruct-Turbo",
            quotaSummary = "Crédits d'essai offerts à l'inscription",
            requiresApiKey = true,
            suggestedQuotaLimit = 200,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "api.together.xyz"
        ),
        FreeQuotaAiPreset(
            id = "fireworks_ai_free",
            name = "Fireworks AI",
            providerType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE,
            endpointUrl = "https://api.fireworks.ai/inference/v1/chat/completions",
            suggestedModel = "accounts/fireworks/models/llama-v3p1-8b-instruct",
            quotaSummary = "Crédits gratuits de démarrage API",
            requiresApiKey = true,
            suggestedQuotaLimit = 200,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "fireworks.ai"
        ),
        FreeQuotaAiPreset(
            id = "deepseek_starter",
            name = "DeepSeek API",
            providerType = AiProviderType.DEEPSEEK,
            endpointUrl = AiProviderType.DEEPSEEK.defaultEndpoint,
            suggestedModel = AiProviderType.DEEPSEEK.defaultModel,
            quotaSummary = "Bonus de démarrage gratuit selon compte",
            requiresApiKey = true,
            suggestedQuotaLimit = 200,
            category = FreeQuotaCategory.FREE_CLOUD,
            signupHint = "platform.deepseek.com"
        ),
        FreeQuotaAiPreset(
            id = "privatelms_local_preset",
            name = "PrivateLM (Android Local)",
            providerType = AiProviderType.LOCAL_SERVER,
            endpointUrl = "http://127.0.0.1:8080/v1/chat/completions",
            suggestedModel = "local-model",
            quotaSummary = "100 % gratuit & illimité hors ligne (0 clé API)",
            requiresApiKey = false,
            suggestedQuotaLimit = 0,
            category = FreeQuotaCategory.LOCAL_UNLIMITED,
            signupHint = "127.0.0.1:8080"
        ),
        FreeQuotaAiPreset(
            id = "ollama_local_preset",
            name = "Ollama / LM Studio Local",
            providerType = AiProviderType.LOCAL_SERVER,
            endpointUrl = "http://127.0.0.1:11434/v1/chat/completions",
            suggestedModel = "llama3.2",
            quotaSummary = "100 % gratuit & illimité sur appareil ou LAN (0 clé)",
            requiresApiKey = false,
            suggestedQuotaLimit = 0,
            category = FreeQuotaCategory.LOCAL_UNLIMITED,
            signupHint = "127.0.0.1:11434"
        )
    )
}

enum class AiPreferredMode(val id: String, val label: String) {
    AUTO("AUTO", "Auto Hybride"),
    LOCAL_FIRST("LOCAL_FIRST", "Mode B · Local GGUF"),
    API_FIRST("API_FIRST", "Mode A · API Streaming"),
    OFFLINE_ONLY("OFFLINE_ONLY", "Hors-ligne natif (0 Cloud)");

    companion object {
        fun fromId(raw: String?): AiPreferredMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

data class AiSystemPromptPreset(
    val id: String,
    val label: String,
    val prompt: String
)

object AiSystemPromptPresets {
    val entries: List<AiSystemPromptPreset> = listOf(
        AiSystemPromptPreset(
            id = "studio_general",
            label = "Studio Général",
            prompt = "Tu es l'ingénieur audio principal de UAO System. Réponds en français de façon claire et actionnable, strictement basée sur les mesures audio réelles fournies."
        ),
        AiSystemPromptPreset(
            id = "mastering_lufs",
            label = "Mastering & Loudness",
            prompt = "Tu es spécialiste mastering (EBU R128 / ITU BS.1770). Propose des cibles LUFS, plafond dBTP, EQ corrective, compression et Mono-Maker adaptées aux mesures exactes de la piste."
        ),
        AiSystemPromptPreset(
            id = "restoration_voice",
            label = "Restauration & Voix",
            prompt = "Tu es expert restauration sonore et voix (DC, passe-haut, De-Hum 50/60 Hz, De-Clip, réparation clics, De-Esser). Priorise la préservation du timbre naturel."
        ),
        AiSystemPromptPreset(
            id = "beginner_coach",
            label = "Mode Débutant Pédagogue",
            prompt = "Tu es coach audio bienveillant dans UAO System. Explique chaque terme simplement (LUFS, True Peak, stéréo) en 3 étapes concrètes."
        ),
        AiSystemPromptPreset(
            id = "mix_spectrum",
            label = "Analyse Spectrale & EQ",
            prompt = "Tu es ingénieur mixage spécialisé en équilibre spectral 10 octaves (31 Hz à 16 kHz). Interprète chaque bande chaude (> -18 dB) et propose des corrections EQ précises et modérées."
        ),
        AiSystemPromptPreset(
            id = "album_release",
            label = "Cohérence Album & Release",
            prompt = "Tu es ingénieur de préparation à la sortie (album, EP, streaming). Vérifie la cohérence LUFS/LRA entre pistes, la marge dBTP, les métadonnées et la protection Watermark."
        )
    )
}

data class AiGlobalConfig(
    val strictOfflineMode: Boolean = false,
    val useLoadedLocalGgufFirst: Boolean = true,
    val globalSystemPrompt: String = "You are UAO Studio Engineer, a concise senior mastering & DSP assistant inside UAO System. Respond in the user's language strictly grounded in measured audio values.",
    val defaultTemperature: Float = 0.25f,
    val defaultMaxTokens: Int = 1024,
    val defaultTimeoutMs: Long = 20_000L,
    val privateLmPreferredPort: Int = 8080,
    val preferredMode: String = AiPreferredMode.AUTO.id,
    val allowCrossModeFallback: Boolean = true
) {
    fun resolvedPreferredMode(): AiPreferredMode = when {
        strictOfflineMode -> AiPreferredMode.OFFLINE_ONLY
        preferredMode != AiPreferredMode.AUTO.id -> AiPreferredMode.fromId(preferredMode)
        !useLoadedLocalGgufFirst -> AiPreferredMode.API_FIRST
        else -> AiPreferredMode.AUTO
    }
}

data class AiRoutingChainConfig(
    val primaryId: String = "local_server",
    val backup1Id: String? = null,
    val backup2Id: String? = null,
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
    val lastProviderId: String = AiProviderId.UAO_SMART_INTELLIGENCE.id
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
            lastProviderId = prefs.getString(KEY_LAST_PROVIDER, AiProviderId.UAO_SMART_INTELLIGENCE.id)
                ?: AiProviderId.UAO_SMART_INTELLIGENCE.id
        )
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { clear() }
    }
}
