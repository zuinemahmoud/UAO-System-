package com.example.core.autopilot

import com.example.core.models.MasterParams
import org.json.JSONObject

data class ParsedDspProposal(
    val targetLufs: Double,
    val peakCeilingDb: Double,
    val highPassHz: Double,
    val lowShelfGainDb: Double,
    val highShelfGainDb: Double,
    val compressionRatio: Double,
    val compressionThresholdDb: Double,
    val reasoning: String,
    val source: String, // "LLM_JSON" or "DETERMINISTIC_FALLBACK"
    val usedFallback: Boolean,
    val warnings: List<String> = emptyList()
) {
    fun toMasterParams(base: MasterParams = MasterParams()): MasterParams = base.copy(
        targetLufs = targetLufs.toFloat().coerceIn(-30f, -6f),
        ceilingDbtp = peakCeilingDb.toFloat().coerceIn(-6f, -0.1f),
        highPassHz = highPassHz.toFloat().coerceIn(16f, 180f),
        lowShelfDb = lowShelfGainDb.toFloat().coerceIn(-6f, 6f),
        airShelfDb = highShelfGainDb.toFloat().coerceIn(-6f, 6f),
        compRatio = compressionRatio.toFloat().coerceIn(1.0f, 10.0f),
        compThresholdDb = compressionThresholdDb.toFloat().coerceIn(-40f, 0f)
    )
}

/**
 * Safely parses structured JSON mastering recommendations emitted by local GGUF or opt-in AI providers.
 * Enforces hard anti-clipping DSP bounds and falls back transparently to deterministic parameters when
 * the reply does not contain valid JSON.
 */
object LlmDspPlanParser {

    const val SOURCE_LLM_JSON = "LLM_JSON"
    const val SOURCE_DETERMINISTIC_FALLBACK = "DETERMINISTIC_FALLBACK"

    fun buildJsonInstructionSuffix(): String =
        """
        Return a single JSON object (no extra commentary required) using these keys:
        {"targetLufs":-14.0,"peakCeilingDb":-1.0,"highPassHz":30.0,"lowShelfGainDb":0.0,"highShelfGainDb":0.5,"compressionRatio":2.0,"compressionThresholdDb":-18.0,"reasoning":"concise justification"}
        """.trimIndent()

    fun extractJsonObject(rawText: String): String? {
        if (rawText.isBlank()) return null

        // Prefer fenced ```json ... ``` blocks when present
        val fenceRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```", RegexOption.IGNORE_CASE)
        fenceRegex.find(rawText)?.groupValues?.getOrNull(1)?.let { return it.trim() }

        // Otherwise locate balanced outer { ... }
        val start = rawText.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until rawText.length) {
            val ch = rawText[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return rawText.substring(start, i + 1)
                }
            }
        }
        return null
    }

    fun parse(
        rawText: String,
        fallbackTargetLufs: Double = -14.0,
        fallbackPeakCeilingDb: Double = -1.0,
        fallbackHighPassHz: Double = 30.0,
        fallbackLowShelfGainDb: Double = 0.0,
        fallbackHighShelfGainDb: Double = 0.5,
        fallbackCompressionRatio: Double = 2.0,
        fallbackCompressionThresholdDb: Double = -18.0,
        fallbackReasoning: String = ""
    ): ParsedDspProposal {
        val jsonSlice = extractJsonObject(rawText)
        if (jsonSlice == null) {
            return ParsedDspProposal(
                targetLufs = fallbackTargetLufs.coerceIn(-30.0, -6.0),
                peakCeilingDb = fallbackPeakCeilingDb.coerceIn(-6.0, -0.1),
                highPassHz = fallbackHighPassHz.coerceIn(16.0, 180.0),
                lowShelfGainDb = fallbackLowShelfGainDb.coerceIn(-6.0, 6.0),
                highShelfGainDb = fallbackHighShelfGainDb.coerceIn(-6.0, 6.0),
                compressionRatio = fallbackCompressionRatio.coerceIn(1.0, 10.0),
                compressionThresholdDb = fallbackCompressionThresholdDb.coerceIn(-40.0, 0.0),
                reasoning = fallbackReasoning.ifBlank { rawText.trim() },
                source = SOURCE_DETERMINISTIC_FALLBACK,
                usedFallback = true,
                warnings = listOf("Aucun bloc JSON DSP valide détecté dans la réponse IA : repli déterministe appliqué.")
            )
        }

        return try {
            val obj = JSONObject(jsonSlice)
            val warnings = mutableListOf<String>()
            var parsedFieldCount = 0

            fun readClamped(key: String, min: Double, max: Double, fallback: Double): Double {
                if (!obj.has(key) || obj.isNull(key)) return fallback.coerceIn(min, max)
                val raw = obj.optDouble(key, Double.NaN)
                if (!raw.isFinite()) {
                    warnings += "Champ '$key' non numérique : valeur de secours utilisée."
                    return fallback.coerceIn(min, max)
                }
                parsedFieldCount++
                val clamped = raw.coerceIn(min, max)
                if (clamped != raw) {
                    warnings += "Champ '$key' borné de $raw à $clamped (sécurité anti-clipping)."
                }
                return clamped
            }

            val targetLufs = readClamped("targetLufs", -30.0, -6.0, fallbackTargetLufs)
            val peakCeilingDb = readClamped("peakCeilingDb", -6.0, -0.1, fallbackPeakCeilingDb)
            val highPassHz = readClamped("highPassHz", 16.0, 180.0, fallbackHighPassHz)
            val lowShelfDb = readClamped("lowShelfGainDb", -6.0, 6.0, fallbackLowShelfGainDb)
            val highShelfDb = readClamped("highShelfGainDb", -6.0, 6.0, fallbackHighShelfGainDb)
            val compRatio = readClamped("compressionRatio", 1.0, 10.0, fallbackCompressionRatio)
            val compThreshDb = readClamped("compressionThresholdDb", -40.0, 0.0, fallbackCompressionThresholdDb)
            val reasoning = obj.optString("reasoning", "").trim().ifBlank { fallbackReasoning.ifBlank { rawText.trim() } }

            if (parsedFieldCount == 0) {
                return ParsedDspProposal(
                    targetLufs = targetLufs,
                    peakCeilingDb = peakCeilingDb,
                    highPassHz = highPassHz,
                    lowShelfGainDb = lowShelfDb,
                    highShelfGainDb = highShelfDb,
                    compressionRatio = compRatio,
                    compressionThresholdDb = compThreshDb,
                    reasoning = reasoning,
                    source = SOURCE_DETERMINISTIC_FALLBACK,
                    usedFallback = true,
                    warnings = warnings + "JSON détecté mais aucun paramètre DSP reconnu : repli déterministe appliqué."
                )
            }

            ParsedDspProposal(
                targetLufs = targetLufs,
                peakCeilingDb = peakCeilingDb,
                highPassHz = highPassHz,
                lowShelfGainDb = lowShelfDb,
                highShelfGainDb = highShelfDb,
                compressionRatio = compRatio,
                compressionThresholdDb = compThreshDb,
                reasoning = reasoning,
                source = SOURCE_LLM_JSON,
                usedFallback = false,
                warnings = warnings
            )
        } catch (e: Exception) {
            ParsedDspProposal(
                targetLufs = fallbackTargetLufs.coerceIn(-30.0, -6.0),
                peakCeilingDb = fallbackPeakCeilingDb.coerceIn(-6.0, -0.1),
                highPassHz = fallbackHighPassHz.coerceIn(16.0, 180.0),
                lowShelfGainDb = fallbackLowShelfGainDb.coerceIn(-6.0, 6.0),
                highShelfGainDb = fallbackHighShelfGainDb.coerceIn(-6.0, 6.0),
                compressionRatio = fallbackCompressionRatio.coerceIn(1.0, 10.0),
                compressionThresholdDb = fallbackCompressionThresholdDb.coerceIn(-40.0, 0.0),
                reasoning = fallbackReasoning.ifBlank { rawText.trim() },
                source = SOURCE_DETERMINISTIC_FALLBACK,
                usedFallback = true,
                warnings = listOf("Erreur de parsing JSON IA (${e.message}) : repli déterministe appliqué.")
            )
        }
    }
}
