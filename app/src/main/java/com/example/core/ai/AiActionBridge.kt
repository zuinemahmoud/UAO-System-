package com.example.core.ai

import android.content.Context
import com.example.core.models.AnalysisResult
import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.MasterParams
import com.example.core.models.ModuleType
import org.json.JSONArray
import org.json.JSONObject

data class EnginePatch(
    val targetModule: ModuleType,
    val summary: String,
    val updatedClean: CleanParams? = null,
    val updatedMaster: MasterParams? = null,
    val updatedEnhance: EnhanceParams? = null
)

/**
 * Bridge connecting structured AI / Smart Intelligence recommendations to real UAO DSP engines.
 * Uses the canonical [AiActionParameter] and [AiRecommendedAction] declared in `UaoAiService.kt`.
 */
object AiActionBridge {

    private const val PREFS_FEEDBACK = "uao_ai_action_feedback"

    fun buildStructuredActions(
        context: Context?,
        analysis: AnalysisResult?,
        goalPrompt: String = "",
        externalResponseText: String? = null,
        providerLabel: String = "UAO Smart Intelligence (Hors ligne)"
    ): List<AiRecommendedAction> {
        val parsed = if (!externalResponseText.isNullOrBlank()) {
            parseActions(externalResponseText, providerLabel)
        } else emptyList()
        if (parsed.isNotEmpty()) return parsed

        val actions = mutableListOf<AiRecommendedAction>()
        if (analysis == null) return actions

        val q = goalPrompt.lowercase()
        val targetLufs = when {
            "club" in q || "cd" in q || "loud" in q -> -10.5f
            "apple" in q || "podcast" in q || "voix" in q -> -16.0f
            "broadcast" in q -> -23.0f
            else -> -14.0f
        }

        if (analysis.clippingSamples > 0L) {
            actions += AiRecommendedAction(
                id = "act_declip",
                problemIdentified = "Écrêtage détecté (${analysis.clippingSamples} échantillons)",
                explanation = "Des crêtes saturées dégradent la clarté et provoquent une distorsion numérique.",
                recommendedCorrection = "Activer le De-Clip doux et un limiteur True-Peak à -1.0 dBTP.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "declipEnabled",
                        label = "Activer De-Clip",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "ceilingDbtp",
                        label = "Plafond True-Peak",
                        unit = "dBTP",
                        value = -1.0f,
                        minValue = -3.0f,
                        maxValue = -0.1f
                    )
                ),
                expectedResult = "Suppression des crêtes écrêtées et marge inter-échantillons sécurisée.",
                confidence = 0.94f,
                sourceLabel = providerLabel
            )
        }

        if (kotlin.math.abs(analysis.dcOffsetLinear) > 0.004) {
            actions += AiRecommendedAction(
                id = "act_dc_hpf",
                problemIdentified = "Offset DC / infra-graves excessifs",
                explanation = "Un décalage continu (${"%.4f".format(analysis.dcOffsetLinear)}) réduit le headroom utile.",
                recommendedCorrection = "Activer la suppression DC et un filtre passe-haut à 30 Hz.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "dcRemove",
                        label = "Suppression DC",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "highPassHz",
                        label = "Passe-haut",
                        unit = "Hz",
                        value = 30f,
                        minValue = 20f,
                        maxValue = 80f
                    )
                ),
                expectedResult = "Centrage de la forme d'onde et gain de headroom.",
                confidence = 0.90f,
                sourceLabel = providerLabel
            )
        }

        val lufsDelta = targetLufs - analysis.lufsIntegrated.toFloat()
        if (kotlin.math.abs(lufsDelta) >= 0.8f || analysis.truePeakDbtp > -1.0) {
            actions += AiRecommendedAction(
                id = "act_loudness_limiter",
                problemIdentified = "Niveau ${"%.1f".format(analysis.lufsIntegrated)} LUFS · Peak ${"%.2f".format(analysis.truePeakDbtp)} dBTP",
                explanation = "Le niveau intégré ou les crêtes s'écartent de la cible (${"%.1f".format(targetLufs)} LUFS / -1.0 dBTP).",
                recommendedCorrection = "Normaliser vers ${"%.1f".format(targetLufs)} LUFS avec limiteur True-Peak à -1.0 dBTP.",
                targetEngine = UaoTargetEngine.MASTER_EQ_DYNAMICS,
                category = AiActionCategory.LOUDNESS,
                parameters = listOf(
                    AiActionParameter("targetLufs", "Cible Loudness", "LUFS", targetLufs, -24f, -6f),
                    AiActionParameter("ceilingDbtp", "Plafond Limiteur", "dBTP", -1.0f, -3.0f, -0.1f)
                ),
                expectedResult = "Loudness conforme au streaming sans écrêtage.",
                confidence = 0.92f,
                sourceLabel = providerLabel
            )
        }

        if (analysis.loudnessRangeLu > 10.0) {
            actions += AiRecommendedAction(
                id = "act_compression",
                problemIdentified = "Plage dynamique large (LRA ${"%.1f".format(analysis.loudnessRangeLu)} LU)",
                explanation = "Une dynamique importante peut rendre les passages faibles peu audibles en écoute mobile.",
                recommendedCorrection = "Appliquer une compression bus douce (ratio 2.6:1, seuil -18 dB).",
                targetEngine = UaoTargetEngine.MASTER_EQ_DYNAMICS,
                category = AiActionCategory.COMPRESSION,
                parameters = listOf(
                    AiActionParameter("compThresholdDb", "Seuil Compresseur", "dB", -18f, -36f, 0f),
                    AiActionParameter("compRatio", "Ratio", ":1", 2.6f, 1.0f, 8.0f)
                ),
                expectedResult = "Cohérence dynamique améliorée sans écraser les transitoires.",
                confidence = 0.84f,
                sourceLabel = providerLabel
            )
        }

        val lowMidBand = analysis.spectrumBandsDb.getOrNull(3) ?: -26.0
        val highBand = analysis.spectrumBandsDb.getOrNull(8) ?: -34.0
        if (lowMidBand > -22.0 || highBand < -38.0) {
            actions += AiRecommendedAction(
                id = "act_eq_balance",
                problemIdentified = "Déséquilibre spectral détecté",
                explanation = "Énergie bas-médiums=${"%.1f".format(lowMidBand)} dB, aigus=${"%.1f".format(highBand)} dB.",
                recommendedCorrection = "Atténuer légèrement les bas-médiums et ouvrir le haut du spectre.",
                targetEngine = UaoTargetEngine.MASTER_EQ_DYNAMICS,
                category = AiActionCategory.EQ,
                parameters = listOf(
                    AiActionParameter(
                        key = "lowMidDipDb",
                        label = "Creux Bas-Médiums",
                        unit = "dB",
                        value = if (lowMidBand > -22.0) -1.5f else -0.4f,
                        minValue = -6f,
                        maxValue = 3f
                    ),
                    AiActionParameter(
                        key = "airShelfDb",
                        label = "Shelf Air / Aigus",
                        unit = "dB",
                        value = if (highBand < -38.0) 1.6f else 0.6f,
                        minValue = -4f,
                        maxValue = 6f
                    )
                ),
                expectedResult = "Mix plus clair et mieux défini.",
                confidence = 0.82f,
                sourceLabel = providerLabel
            )
        }

        if (analysis.channels >= 2 && analysis.stereoCorrelation < 0.25) {
            actions += AiRecommendedAction(
                id = "act_stereo_phase",
                problemIdentified = "Corrélation stéréo basse (${"%.2f".format(analysis.stereoCorrelation)})",
                explanation = "Risque d'annulation de phase lors de la sommation en mono.",
                recommendedCorrection = "Recentrer les graves en mono sous 120 Hz et modérer la largeur stéréo.",
                targetEngine = UaoTargetEngine.ENHANCE_ENGINE,
                category = AiActionCategory.STEREO,
                parameters = listOf(
                    AiActionParameter("stereoWidth", "Largeur Stéréo", "x", 0.90f, 0.5f, 1.6f),
                    AiActionParameter("monoMakerHz", "Mono-Maker", "Hz", 120f, 40f, 250f)
                ),
                expectedResult = "Compatibilité mono sécurisée et grave centré.",
                confidence = 0.88f,
                sourceLabel = providerLabel
            )
        }

        return actions
    }

    fun parseActions(
        jsonText: String,
        sourceLabel: String = "IA Externe"
    ): List<AiRecommendedAction> {
        val list = mutableListOf<AiRecommendedAction>()
        try {
            val cleaned = jsonText.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyList()
            val root = JSONObject(cleaned.substring(start, end + 1))
            val arr = root.optJSONArray("recommendations") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "rec_$i")
                val problem = obj.optString("problemIdentified", "Problème audio détecté")
                val explanation = obj.optString("explanation", "")
                val correction = obj.optString("recommendedCorrection", "")
                val rawEngine = obj.optString("targetEngine", "MASTER").uppercase()
                val engine = when {
                    "CLEAN" in rawEngine || "NOISE" in rawEngine || "CLIP" in rawEngine -> UaoTargetEngine.CLEANING_ENGINE
                    "ENHANCE" in rawEngine || "STEREO" in rawEngine -> UaoTargetEngine.ENHANCE_ENGINE
                    "EXPORT" in rawEngine -> UaoTargetEngine.EXPORT_ENGINE
                    else -> UaoTargetEngine.MASTER_EQ_DYNAMICS
                }
                val rawCat = obj.optString("category", "EQ").uppercase()
                val category = when {
                    "COMP" in rawCat -> AiActionCategory.COMPRESSION
                    "LOUD" in rawCat || "NORM" in rawCat -> AiActionCategory.LOUDNESS
                    "LIMIT" in rawCat || "PEAK" in rawCat -> AiActionCategory.LIMITER
                    "STEREO" in rawCat -> AiActionCategory.STEREO
                    "CLEAN" in rawCat || "NOISE" in rawCat || "CLIP" in rawCat -> AiActionCategory.CLEANING
                    else -> AiActionCategory.EQ
                }
                val expected = obj.optString("expectedResult", "Amélioration de la qualité audio")
                val confidence = obj.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)

                val paramArr = obj.optJSONArray("parameters") ?: JSONArray()
                val parameters = mutableListOf<AiActionParameter>()
                for (j in 0 until paramArr.length()) {
                    val pObj = paramArr.optJSONObject(j) ?: continue
                    val isBool = pObj.optBoolean("isBoolean", false)
                    val valNum = pObj.optDouble("value", 0.0).toFloat()
                    parameters.add(
                        AiActionParameter(
                            key = pObj.optString("key", "gainDb"),
                            label = pObj.optString("label", "Paramètre"),
                            unit = pObj.optString("unit", ""),
                            value = valNum,
                            minValue = pObj.optDouble("minValue", -12.0).toFloat(),
                            maxValue = pObj.optDouble("maxValue", 12.0).toFloat(),
                            isBoolean = isBool,
                            boolValue = isBool && (pObj.optBoolean("boolValue", valNum >= 0.5f))
                        )
                    )
                }

                list.add(
                    AiRecommendedAction(
                        id = id,
                        problemIdentified = problem,
                        explanation = explanation,
                        recommendedCorrection = correction,
                        targetEngine = engine,
                        category = category,
                        parameters = parameters,
                        expectedResult = expected,
                        confidence = confidence,
                        sourceLabel = sourceLabel
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun toEnginePatch(
        action: AiRecommendedAction,
        baseClean: CleanParams,
        baseMaster: MasterParams,
        baseEnhance: EnhanceParams
    ): EnginePatch {
        var c = baseClean
        var m = baseMaster
        var e = baseEnhance
        val appliedParts = mutableListOf<String>()

        action.parameters.forEach { p ->
            val v = p.value.coerceIn(p.minValue, p.maxValue)
            when (p.key) {
                "declipEnabled" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(deClipEnabled = b)
                    appliedParts += "De-Clip=${if (b) "ON" else "OFF"}"
                }
                "dcRemove" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(removeDcOffset = b)
                    appliedParts += "DC-Remove=${if (b) "ON" else "OFF"}"
                }
                "highPassHz" -> {
                    m = m.copy(highPassHz = v)
                    appliedParts += "HPF=${"%.0f".format(v)}Hz"
                }
                "lowShelfDb" -> {
                    m = m.copy(lowShelfDb = v)
                    appliedParts += "LowShelf=${"%.1f".format(v)}dB"
                }
                "lowMidDipDb" -> {
                    m = m.copy(lowMidDipDb = v)
                    appliedParts += "LowMid=${"%.1f".format(v)}dB"
                }
                "presenceDb" -> {
                    m = m.copy(presenceDb = v)
                    appliedParts += "Presence=${"%.1f".format(v)}dB"
                }
                "airShelfDb" -> {
                    m = m.copy(airShelfDb = v)
                    appliedParts += "Air=${"%.1f".format(v)}dB"
                }
                "targetLufs" -> {
                    m = m.copy(targetLufs = v)
                    appliedParts += "LUFS=${"%.1f".format(v)}"
                }
                "ceilingDbtp" -> {
                    m = m.copy(ceilingDbtp = v)
                    appliedParts += "Ceiling=${"%.1f".format(v)}dBTP"
                }
                "compThresholdDb" -> {
                    m = m.copy(compThresholdDb = v)
                    appliedParts += "Thresh=${"%.1f".format(v)}dB"
                }
                "compRatio" -> {
                    m = m.copy(compRatio = v)
                    appliedParts += "Ratio=${"%.1f".format(v)}:1"
                }
                "stereoWidth" -> {
                    m = m.copy(stereoWidth = v)
                    e = e.copy(stereoWidth = v)
                    appliedParts += "Width=${"%.2f".format(v)}x"
                }
                "monoMakerHz" -> {
                    m = m.copy(monoMakerHz = v)
                    appliedParts += "MonoMaker=${"%.0f".format(v)}Hz"
                }
            }
        }

        val summary = if (appliedParts.isNotEmpty()) {
            "${action.targetEngine.label} : ${appliedParts.joinToString(", ")}"
        } else {
            "${action.targetEngine.label} : ${action.recommendedCorrection}"
        }

        return EnginePatch(
            targetModule = action.targetEngine.module,
            summary = summary,
            updatedClean = if (c != baseClean) c else null,
            updatedMaster = if (m != baseMaster) m else null,
            updatedEnhance = if (e != baseEnhance) e else null
        )
    }

    fun recordUserFeedback(
        context: Context,
        action: AiRecommendedAction,
        reward: Double
    ) {
        val prefs = context.getSharedPreferences(PREFS_FEEDBACK, Context.MODE_PRIVATE)
        val key = "fb_${action.category.name}_${action.id}"
        val prev = prefs.getFloat(key, 0f)
        val updated = (prev * 0.8f + reward.toFloat() * 0.2f).coerceIn(-1f, 1f)
        prefs.edit().putFloat(key, updated).apply()
    }
}
