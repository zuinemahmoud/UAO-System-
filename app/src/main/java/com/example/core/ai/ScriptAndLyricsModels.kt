package com.example.core.ai

import com.example.core.models.ModuleType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Controlled, allowlisted UAO workflow script schema.
 * Guarantees ZERO arbitrary code/shell execution or unauthorized file access.
 */
data class ScriptStep(
    val action: String,
    val note: String = ""
)

data class UaoScriptRecipe(
    val name: String,
    val description: String,
    val steps: List<ScriptStep>
)

data class ScriptValidationResult(
    val valid: Boolean,
    val recipe: UaoScriptRecipe? = null,
    val errors: List<String> = emptyList()
)

object ScriptValidator {
    val ALLOWED_ACTIONS = setOf(
        "ANALYZE",
        "CLEAN",
        "ENHANCE",
        "MASTER_UNIVERSAL",
        "MASTER_MFTH",
        "WATERMARK_META",
        "FINGERPRINT",
        "EXPORT_WAV_24",
        "EXPORT_AAC"
    )

    fun validate(rawJson: String): ScriptValidationResult {
        val errors = mutableListOf<String>()
        return try {
            val root = JSONObject(rawJson.trim())
            val name = root.optString("name", "").trim()
            if (name.isEmpty()) errors.add("Missing non-empty 'name'.")
            val stepsArr = root.optJSONArray("steps")
            if (stepsArr == null || stepsArr.length() == 0) {
                errors.add("Script must contain a non-empty 'steps' array.")
                return ScriptValidationResult(false, null, errors)
            }
            val parsed = mutableListOf<ScriptStep>()
            for (i in 0 until stepsArr.length()) {
                val obj = stepsArr.optJSONObject(i)
                if (obj == null) {
                    errors.add("Step #${i + 1} is not a JSON object.")
                    continue
                }
                val action = obj.optString("action", "").trim().uppercase()
                if (action !in ALLOWED_ACTIONS) {
                    errors.add("Disallowed or unknown action '$action' at step #${i + 1}. Allowed: ${ALLOWED_ACTIONS.joinToString()}")
                } else {
                    parsed.add(ScriptStep(action = action, note = obj.optString("note", "")))
                }
            }
            if (errors.isNotEmpty()) {
                ScriptValidationResult(false, null, errors)
            } else {
                ScriptValidationResult(
                    valid = true,
                    recipe = UaoScriptRecipe(name, root.optString("description", ""), parsed)
                )
            }
        } catch (e: Exception) {
            ScriptValidationResult(false, null, listOf("Invalid JSON syntax: ${e.message ?: "Parse error"}"))
        }
    }

    fun toModuleList(recipe: UaoScriptRecipe): List<ModuleType> = recipe.steps.mapNotNull { step ->
        when (step.action) {
            "ANALYZE" -> ModuleType.ANALYZE
            "CLEAN" -> ModuleType.CLEANING
            "ENHANCE" -> ModuleType.ENHANCE
            "MASTER_UNIVERSAL", "MASTER_MFTH" -> ModuleType.MASTER
            "WATERMARK_META" -> ModuleType.WATERMARK
            "FINGERPRINT" -> ModuleType.FINGERPRINT
            "EXPORT_WAV_24", "EXPORT_AAC" -> ModuleType.EXPORT
            else -> null
        }
    }

    val TEMPLATES: List<Pair<String, String>> = listOf(
        "Streaming Master Safe" to JSONObject().apply {
            put("name", "Streaming Master Safe")
            put("description", "Analyze → Clean → Universal Master → WAV 24-bit export")
            put("steps", JSONArray().apply {
                put(JSONObject().put("action", "ANALYZE").put("note", "Check LUFS & clipping"))
                put(JSONObject().put("action", "CLEAN").put("note", "DC & sub-rumble"))
                put(JSONObject().put("action", "MASTER_UNIVERSAL").put("note", "UAO-V9 balanced"))
                put(JSONObject().put("action", "EXPORT_WAV_24").put("note", "24-bit lossless"))
            })
        }.toString(2),
        "MFTH Reference Pass" to JSONObject().apply {
            put("name", "MFTH Reference Pass")
            put("description", "Protected 3-stage transparent MFTH mastering pass")
            put("steps", JSONArray().apply {
                put(JSONObject().put("action", "ANALYZE").put("note", "Pre-check SHA-256"))
                put(JSONObject().put("action", "MASTER_MFTH").put("note", "HPF24 + Comp + -13 LUFS"))
                put(JSONObject().put("action", "FINGERPRINT").put("note", "Local offline ID"))
            })
        }.toString(2),
        "Release Delivery AAC" to JSONObject().apply {
            put("name", "Release Delivery AAC")
            put("description", "Full non-destructive delivery recipe")
            put("steps", JSONArray().apply {
                put(JSONObject().put("action", "CLEAN").put("note", "Noise & click repair"))
                put(JSONObject().put("action", "ENHANCE").put("note", "Presence & width"))
                put(JSONObject().put("action", "MASTER_UNIVERSAL").put("note", "Target -14 LUFS"))
                put(JSONObject().put("action", "WATERMARK_META").put("note", "RIFF INFO tag"))
                put(JSONObject().put("action", "EXPORT_AAC").put("note", "Delivery .m4a"))
            })
        }.toString(2)
    )
}

object LyricsPromptBuilder {
    fun buildPrompt(
        language: String,
        genre: String,
        mood: String,
        theme: String,
        structure: String,
        existingDraft: String
    ): String = buildString {
        appendLine("You are an original songwriting assistant inside UAO System.")
        appendLine("Write strictly original lyrics — never reproduce protected or copyrighted songs.")
        appendLine("Language: $language | Genre: $genre | Mood: $mood")
        appendLine("Theme: $theme")
        appendLine("Structure: $structure")
        if (existingDraft.isNotBlank()) {
            appendLine("Rewrite/improve this user-written draft while preserving their intent:")
            appendLine(existingDraft.take(2000))
        }
        appendLine("Include clear section tags like [Intro], [Verse 1], [Chorus], [Bridge], [Outro].")
    }
}
