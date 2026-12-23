package com.example.core.ai

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ChatIntent(
    val label: String,
    val requiresUserConfirmation: Boolean,
    val targetModuleHint: String
) {
    ANALYSIS("Audio Analysis", false, "01 · Analyze"),
    DEFECTS("Defect Detection", false, "01 · Analyze"),
    MASTERING("Mastering Plan", true, "03 · Master V9"),
    RESTORATION("Cleaning / Restoration", true, "02 · Cleaning"),
    METADATA("Metadata & Tags", true, "06 · Metadata"),
    IDENTIFY("Identification & Fingerprint", false, "07 · Fingerprint"),
    EXPORT("Export / Conversion", true, "09 · Export"),
    LYRICS("Lyrics Assistance", false, "17 · Scripts & Lyrics"),
    SCRIPTS("Workflow Script", false, "17 · Scripts & Lyrics"),
    MIDI("Audio-to-MIDI", true, "21 · MIDI Studio"),
    DIN_REPORT("DIN Production Report", false, "DIN Orchestrator"),
    GENERAL("Studio Discussion", false, "Assistant")
}

data class AiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant" | "system"
    val content: String,
    val intent: ChatIntent = ChatIntent.GENERAL,
    val providerId: String = "",
    val requiresConfirmation: Boolean = false,
    val confirmedByUser: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Persistent multi-turn AI conversation store with:
 * - Secret redaction before persistence
 * - Deterministic intent classification for UAO audio studio tasks
 * - Mandatory confirmation flag before DSP/destructive/costly actions
 */
object AiConversationStore {

    private const val PREFS = "uao_v7_ai_conversation"
    private const val KEY_MESSAGES_JSON = "messages_json"
    private const val MAX_MESSAGES = 80

    fun classifyIntent(text: String): ChatIntent {
        val q = text.trim().lowercase()
        return when {
            q.contains("lyric") || q.contains("paroles") || q.contains("couplet") || q.contains("refrain") -> ChatIntent.LYRICS
            q.contains("script") || q.contains("json") || q.contains("recette") -> ChatIntent.SCRIPTS
            q.contains("midi") || q.contains("piano roll") || q.contains("notes") -> ChatIntent.MIDI
            q.contains("master") || q.contains("lufs") || q.contains("loudness") || q.contains("limiter") -> ChatIntent.MASTERING
            q.contains("clean") || q.contains("bruit") || q.contains("noise") || q.contains("hum") || q.contains("de-clip") || q.contains("restor") -> ChatIntent.RESTORATION
            q.contains("tag") || q.contains("metadata") || q.contains("métadonn") || q.contains("isrc") || q.contains("album") -> ChatIntent.METADATA
            q.contains("fingerprint") || q.contains("empreinte") || q.contains("chromaprint") || q.contains("identif") || q.contains("doublon") -> ChatIntent.IDENTIFY
            q.contains("export") || q.contains("convert") || q.contains("flac") || q.contains("mp3") || q.contains("opus") || q.contains("aac") -> ChatIntent.EXPORT
            q.contains("défaut") || q.contains("defect") || q.contains("clip") || q.contains("phase") || q.contains("satura") -> ChatIntent.DEFECTS
            q.contains("din") || q.contains("rapport") || q.contains("report") || q.contains("pdf") -> ChatIntent.DIN_REPORT
            q.contains("analy") || q.contains("spectr") || q.contains("bpm") || q.contains("key") || q.contains("tonalit") -> ChatIntent.ANALYSIS
            else -> ChatIntent.GENERAL
        }
    }

    fun buildContextPrompt(history: List<AiChatMessage>, userMessage: String, maxTurns: Int = 8): String {
        val recent = history.takeLast(maxTurns)
        return buildString {
            if (recent.isNotEmpty()) {
                appendLine("Historique récent de la conversation studio:")
                recent.forEach { m ->
                    val label = if (m.role == "user") "Utilisateur" else "Assistant"
                    appendLine("$label: ${m.content.take(400)}")
                }
                appendLine()
            }
            appendLine("Nouvelle demande (${classifyIntent(userMessage).label}): $userMessage")
        }
    }

    fun loadMessages(context: Context): List<AiChatMessage> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val intent = ChatIntent.entries.firstOrNull { it.name == o.optString("intent") } ?: ChatIntent.GENERAL
                    add(
                        AiChatMessage(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            role = o.optString("role", "user"),
                            content = o.optString("content"),
                            intent = intent,
                            providerId = o.optString("providerId"),
                            requiresConfirmation = o.optBoolean("requiresConfirmation", false),
                            confirmedByUser = o.optBoolean("confirmedByUser", false),
                            timestampMs = o.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun appendMessage(context: Context, message: AiChatMessage): List<AiChatMessage> {
        val sanitizedContent = AIProviderManager.sanitizeDiagnostic(context, null, message.content)
            .let { if (message.content.length > 320) SecureKeyVault.redactSecrets(message.content, collectKnownSecrets(context)) else it }
        val cleanMsg = message.copy(content = sanitizedContent)
        val updated = (loadMessages(context) + cleanMsg).takeLast(MAX_MESSAGES)
        persist(context, updated)
        return updated
    }

    @Synchronized
    fun markConfirmed(context: Context, messageId: String): List<AiChatMessage> {
        val updated = loadMessages(context).map { m ->
            if (m.id == messageId) m.copy(confirmedByUser = true) else m
        }
        persist(context, updated)
        return updated
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove(KEY_MESSAGES_JSON) }
    }

    private fun collectKnownSecrets(context: Context): List<String?> = buildList {
        AIProviderManager.listProviders(context).forEach { p ->
            add(SecureKeyVault.readSecret(context, AIProviderManager.secretSlotId(p.id)))
        }
        add(SecureKeyVault.readSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT))
        add(SecureKeyVault.readSecret(context, AIProviderManager.WATERMARK_SECRET_SLOT))
    }

    private fun persist(context: Context, messages: List<AiChatMessage>) {
        val arr = JSONArray()
        messages.forEach { m ->
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("role", m.role)
                put("content", m.content)
                put("intent", m.intent.name)
                put("providerId", m.providerId)
                put("requiresConfirmation", m.requiresConfirmation)
                put("confirmedByUser", m.confirmedByUser)
                put("timestampMs", m.timestampMs)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString(KEY_MESSAGES_JSON, arr.toString()) }
    }
}
