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
        isLiveAdapter = false,
        note = "Encrypted Keystore slot · Adapter standby"
    ),
    ANTHROPIC(
        id = "anthropic",
        label = "Anthropic (BYO Key)",
        requiresUserKey = true,
        isLiveAdapter = false,
        note = "Encrypted Keystore slot · Adapter standby"
    ),
    REMOTE_COMPUTE(
        id = "remote_compute",
        label = "Remote Compute Endpoint",
        requiresUserKey = true,
        isLiveAdapter = false,
        note = "Self-hosted adapter slot · Local DSP active"
    ),
    ACOUSTID(
        id = "acoustid",
        label = "AcoustID Lookup (Optional)",
        requiresUserKey = true,
        isLiveAdapter = false,
        note = "Optional external lookup · Local fingerprint active"
    );
}

data class AiUsageSnapshot(
    val requestCount: Int = 0,
    val inputChars: Long = 0L,
    val outputChars: Long = 0L,
    val lastProviderId: String = AiProviderId.GEMINI_FIREBASE.id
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
