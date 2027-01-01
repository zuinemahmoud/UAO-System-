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
        val q = goalPrompt.lowercase()
        val wantsVoice = "voix" in q || "voice" in q || "podcast" in q
        val wantsVinyl = "vinyle" in q || "vinyl" in q || "clic" in q || "click" in q || "pop" in q
        val wantsHum = "hum" in q || "50hz" in q || "50 hz" in q || "60hz" in q || "60 hz" in q || "ronflement" in q || "buzz" in q
        val wantsNoise = "bruit" in q || "noise" in q || "souffle" in q || "hiss" in q || wantsVoice
        val wantsProminence = "prominence" in q || "résonan" in q || "resonan" in q || "pic" in q || "agressif" in q || "siffl" in q || "spectral" in q
        val wantsCleanPrompt = "clean" in q || "nettoy" in q || "doux" in q || "gentle" in q ||
            "dc" in q || "clip" in q || "rumble" in q || "hpf" in q ||
            wantsVoice || wantsVinyl || wantsHum || wantsNoise || wantsProminence

        if (analysis == null) {
            if (!wantsCleanPrompt) return actions
            val hpfTarget = if (wantsVoice) 80f else 32f
            actions += AiRecommendedAction(
                id = "act_dc_hpf",
                problemIdentified = "Préparation non destructive (DC & passe-haut)",
                explanation = "Sans analyse complète préalable, une suppression DC et un passe-haut propre libèrent du headroom sans altérer le timbre.",
                recommendedCorrection = "Activer la suppression DC et le filtre passe-haut à ${hpfTarget.toInt()} Hz.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter("dcRemove", "Suppression DC", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                    AiActionParameter("cleanHighPassHz", "Passe-haut", "Hz", hpfTarget, 20f, 120f)
                ),
                expectedResult = "Signal centré et infra-graves propres.",
                confidence = 0.84f,
                sourceLabel = providerLabel
            )
            if (wantsHum) {
                val humFreq = if ("60" in q) 60f else 50f
                actions += AiRecommendedAction(
                    id = "act_dehum",
                    problemIdentified = "Ronflement secteur demandé (${humFreq.toInt()} Hz)",
                    explanation = "Un notch ciblé sur ${humFreq.toInt()} Hz et sa 2e harmonique élimine le bourdonnement secteur.",
                    recommendedCorrection = "Activer De-Hum à ${humFreq.toInt()} Hz.",
                    targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                    category = AiActionCategory.CLEANING,
                    parameters = listOf(
                        AiActionParameter("deHumEnabled", "Activer De-Hum", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                        AiActionParameter("deHumHz", "Fréquence secteur", "Hz", humFreq, 50f, 60f)
                    ),
                    expectedResult = "Atténuation propre du buzz secteur.",
                    confidence = 0.88f,
                    sourceLabel = providerLabel
                )
            }
            if (wantsVinyl || "clip" in q) {
                actions += AiRecommendedAction(
                    id = "act_click_repair",
                    problemIdentified = "Réparation clics & écrêtage demandée",
                    explanation = "Supprime les micro-impulsions et reconstruit les crêtes saturées en préservant les transitoires.",
                    recommendedCorrection = "Activer Click Repair (78 %) et De-Clip doux.",
                    targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                    category = AiActionCategory.CLEANING,
                    parameters = listOf(
                        AiActionParameter("clickRepairEnabled", "Activer Click Repair", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                        AiActionParameter("clickSensitivity", "Sensibilité", "", 0.78f, 0.2f, 0.95f),
                        AiActionParameter("declipEnabled", "Activer De-Clip", "", 1f, 0f, 1f, isBoolean = true, boolValue = true)
                    ),
                    expectedResult = "Disparition des clics secs sans perte d'attaque.",
                    confidence = 0.85f,
                    sourceLabel = providerLabel
                )
            }
            if (wantsNoise) {
                val gateDb = if (wantsVoice) -46f else -54f
                actions += AiRecommendedAction(
                    id = "act_noise_gate",
                    problemIdentified = "Réduction bruit de fond / souffle",
                    explanation = "Un gate doux atténue le souffle entre les phrases sans couper les queues naturelles.",
                    recommendedCorrection = "Activer Soft Noise Gate (seuil ${gateDb.toInt()} dB).",
                    targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                    category = AiActionCategory.CLEANING,
                    parameters = listOf(
                        AiActionParameter("noiseGateEnabled", "Activer Noise Gate", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                        AiActionParameter("noiseGateThresholdDb", "Seuil Gate", "dB", gateDb, -70f, -28f)
                    ),
                    expectedResult = "Pauses silencieuses et meilleure intelligibilité.",
                    confidence = 0.82f,
                    sourceLabel = providerLabel
                )
            }
            if (wantsProminence) {
                actions += AiRecommendedAction(
                    id = "act_spectral_prominence",
                    problemIdentified = "Prominence spectrale / résonances agressives demandée",
                    explanation = "L'atténuateur STFT (Hann 1024 pts) lisse les pics de résonance dépassant la moyenne spectrale sans ternir le reste du spectre.",
                    recommendedCorrection = "Activer Anti-Prominence Spectrale (65 %, seuil 6.0 dB).",
                    targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                    category = AiActionCategory.CLEANING,
                    parameters = listOf(
                        AiActionParameter("spectralProminenceEnabled", "Activer Anti-Prominence", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                        AiActionParameter("spectralProminenceStrength", "Intensité", "", 0.65f, 0.15f, 1.0f),
                        AiActionParameter("spectralProminenceThresholdDb", "Seuil excès", "dB", 6.0f, 2.5f, 14.0f)
                    ),
                    expectedResult = "Réduction nette des résonances étroites tout en conservant le corps naturel.",
                    confidence = 0.87f,
                    sourceLabel = providerLabel
                )
            }
            return actions
        }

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

        val subBand = analysis.spectrumBandsDb.getOrNull(0) ?: -40.0
        val lowBand = analysis.spectrumBandsDb.getOrNull(1) ?: -35.0
        val hissBand = analysis.spectrumBandsDb.getOrNull(9) ?: -45.0

        if (subBand > -22.0 || wantsVoice || "rumble" in q || "boum" in q) {
            val hpfTarget = if (wantsVoice) 80f else 42f
            actions += AiRecommendedAction(
                id = "act_sub_rumble",
                problemIdentified = if (subBand > -22.0) "Énergie infra-grave élevée (${"%.1f".format(subBand)} dB)" else "Filtrage infra-grave conseillé",
                explanation = "Les fréquences sub-soniques consomment du headroom sans enrichir la clarté.",
                recommendedCorrection = "Activer le filtre passe-haut Butterworth à ${hpfTarget.toInt()} Hz.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "highPassEnabled",
                        label = "Activer HPF",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "cleanHighPassHz",
                        label = "Coupure HPF",
                        unit = "Hz",
                        value = hpfTarget,
                        minValue = 20f,
                        maxValue = 120f
                    )
                ),
                expectedResult = "Grave plus propre et headroom libéré avant compression/limiteur.",
                confidence = if (subBand > -22.0) 0.87f else 0.78f,
                sourceLabel = providerLabel
            )
        }

        if (wantsHum || (subBand > -16.0 && lowBand > -16.0)) {
            val humFreq = if ("60" in q) 60f else 50f
            actions += AiRecommendedAction(
                id = "act_dehum",
                problemIdentified = if (wantsHum) "Ronflement secteur demandé (${humFreq.toInt()} Hz)" else "Résonance grave basse suspectée",
                explanation = "Un notch sur ${humFreq.toInt()} Hz et sa 2e harmonique réduit le bourdonnement secteur.",
                recommendedCorrection = "Activer le filtre De-Hum à ${humFreq.toInt()} Hz.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "deHumEnabled",
                        label = "Activer De-Hum",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "deHumHz",
                        label = "Fréquence secteur",
                        unit = "Hz",
                        value = humFreq,
                        minValue = 50f,
                        maxValue = 60f
                    )
                ),
                expectedResult = "Atténuation ciblée du buzz 50/60 Hz sans creuser le mix.",
                confidence = if (wantsHum) 0.89f else 0.72f,
                sourceLabel = providerLabel
            )
        }

        if (analysis.clippingEvents >= 2 || wantsVinyl) {
            val sens = if (wantsVinyl || analysis.clippingEvents >= 5) 0.78f else 0.65f
            actions += AiRecommendedAction(
                id = "act_click_repair",
                problemIdentified = if (analysis.clippingEvents >= 2) "${analysis.clippingEvents} transitoires / clics détectés" else "Réparation préventive clics & pops",
                explanation = "L'interpolation d'impulsions supprime les micro-clics secs tout en préservant les attaques.",
                recommendedCorrection = "Activer Impulse Click Repair (sensibilité ${(sens * 100).toInt()}%).",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "clickRepairEnabled",
                        label = "Activer Click Repair",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "clickSensitivity",
                        label = "Sensibilité",
                        unit = "",
                        value = sens,
                        minValue = 0.2f,
                        maxValue = 0.95f
                    )
                ),
                expectedResult = "Disparition des crépitements et micro-clics numériques.",
                confidence = if (analysis.clippingEvents >= 2) 0.86f else 0.79f,
                sourceLabel = providerLabel
            )
        }

        if (wantsNoise || (hissBand > -26.0 && analysis.crestFactorDb > 10.0)) {
            val gateDb = if (wantsVoice) -46f else -54f
            actions += AiRecommendedAction(
                id = "act_noise_gate",
                problemIdentified = if (wantsNoise) "Réduction du bruit de fond / souffle" else "Niveau aigu résiduel élevé (${"%.1f".format(hissBand)} dB)",
                explanation = "Un noise gate doux réduit le souffle dans les pauses sans couper les fins de phrases.",
                recommendedCorrection = "Activer Soft Noise Gate (seuil ${gateDb.toInt()} dB).",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "noiseGateEnabled",
                        label = "Activer Noise Gate",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "noiseGateThresholdDb",
                        label = "Seuil Gate",
                        unit = "dB",
                        value = gateDb,
                        minValue = -70f,
                        maxValue = -28f
                    )
                ),
                expectedResult = "Pauses plus silencieuses et meilleure intelligibilité vocale.",
                confidence = if (wantsVoice) 0.85f else 0.74f,
                sourceLabel = providerLabel
            )
        }

        val specBands = analysis.spectrumBandsDb
        val activeSpecBands = specBands.filter { it > -65.0 }
        val bandNames = listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
        val maxBandIdx = if (specBands.size == 10) specBands.indices.maxByOrNull { specBands[it] } ?: 5 else -1
        val promExcess = if (specBands.size == 10 && activeSpecBands.size >= 4 && maxBandIdx in 0..9) {
            (specBands[maxBandIdx] - activeSpecBands.average()).coerceAtLeast(0.0)
        } else 0.0
        val hasPromIssue = promExcess > 8.5 || analysis.issues.any { "prominence" in it.lowercase() }
        if (hasPromIssue || wantsProminence) {
            val strength = if (promExcess > 8.5) (0.55f + ((promExcess - 8.5).toFloat() * 0.04f)).coerceIn(0.55f, 0.90f) else 0.65f
            val bandDesc = if (maxBandIdx in 0..9) "${bandNames[maxBandIdx]} (+${"%.1f".format(promExcess)} dB vs moyenne)" else "bande détectée"
            actions += AiRecommendedAction(
                id = "act_spectral_prominence",
                problemIdentified = if (hasPromIssue) "Prominence spectrale autour de $bandDesc" else "Lissage résonances & prominence spectrale",
                explanation = "Une bande étroite domine excessivement le spectre et crée une dureté/résonance artificielle.",
                recommendedCorrection = "Activer Anti-Prominence Spectrale STFT (${(strength * 100).toInt()}%, seuil 6.0 dB).",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter("spectralProminenceEnabled", "Activer Anti-Prominence", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                    AiActionParameter("spectralProminenceStrength", "Intensité", "", strength, 0.15f, 1.0f),
                    AiActionParameter("spectralProminenceThresholdDb", "Seuil excès", "dB", 6.0f, 2.5f, 14.0f)
                ),
                expectedResult = "Spectre équilibré sans pic agressif avant sublimer ou masteriser.",
                confidence = if (promExcess > 12.0) 0.93f else if (hasPromIssue) 0.87f else 0.80f,
                sourceLabel = providerLabel
            )
        }

        if (analysis.silenceRegions.isNotEmpty()) {
            val totalSilenceMs = analysis.silenceRegions.sumOf { it.durationMs }
            actions += AiRecommendedAction(
                id = "act_trim_silence",
                problemIdentified = "${analysis.silenceRegions.size} silence(s) détecté(s) (${totalSilenceMs} ms)",
                explanation = "Des blancs de début ou de fin peuvent rallonger inutilement la piste.",
                recommendedCorrection = "Activer la coupe automatique des silences d'extrémités.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter(
                        key = "trimEdges",
                        label = "Couper silences début/fin",
                        unit = "",
                        value = 1f,
                        minValue = 0f,
                        maxValue = 1f,
                        isBoolean = true,
                        boolValue = true
                    ),
                    AiActionParameter(
                        key = "silenceDetectThresholdDb",
                        label = "Seuil silence",
                        unit = "dB",
                        value = -48f,
                        minValue = -66f,
                        maxValue = -30f
                    )
                ),
                expectedResult = "Démarrage et fin nets sans supprimer les respirations internes.",
                confidence = 0.88f,
                sourceLabel = providerLabel
            )
        }

        if (wantsCleanPrompt && actions.none { it.targetEngine == UaoTargetEngine.CLEANING_ENGINE }) {
            actions += AiRecommendedAction(
                id = "act_gentle_clean",
                problemIdentified = "Piste globalement saine — nettoyage transparent",
                explanation = "Aucun défaut critique détecté ; une suppression DC + passe-haut doux à 26 Hz protège le headroom.",
                recommendedCorrection = "Activer DC-Remove et HPF doux à 26 Hz.",
                targetEngine = UaoTargetEngine.CLEANING_ENGINE,
                category = AiActionCategory.CLEANING,
                parameters = listOf(
                    AiActionParameter("dcRemove", "Suppression DC", "", 1f, 0f, 1f, isBoolean = true, boolValue = true),
                    AiActionParameter("cleanHighPassHz", "Passe-haut doux", "Hz", 26f, 20f, 60f)
                ),
                expectedResult = "Assainissement transparent sans toucher aux transitoires.",
                confidence = 0.86f,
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
                    if (action.targetEngine == UaoTargetEngine.CLEANING_ENGINE) {
                        c = c.copy(highPassEnabled = true, highPassHz = v.coerceIn(20f, 120f))
                    } else {
                        m = m.copy(highPassHz = v)
                    }
                    appliedParts += "HPF=${"%.0f".format(v)}Hz"
                }
                "highPassEnabled" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(highPassEnabled = b)
                    appliedParts += "HPF=${if (b) "ON" else "OFF"}"
                }
                "cleanHighPassHz" -> {
                    val clamped = v.coerceIn(20f, 120f)
                    c = c.copy(highPassEnabled = true, highPassHz = clamped)
                    appliedParts += "CleanHPF=${"%.0f".format(clamped)}Hz"
                }
                "deHumEnabled" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(deHumEnabled = b)
                    appliedParts += "De-Hum=${if (b) "ON" else "OFF"}"
                }
                "deHumHz" -> {
                    val hz = if (v >= 55f) 60 else 50
                    c = c.copy(deHumEnabled = true, deHumHz = hz)
                    appliedParts += "De-Hum=${hz}Hz"
                }
                "clickRepairEnabled" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(clickRepairEnabled = b)
                    appliedParts += "ClickRepair=${if (b) "ON" else "OFF"}"
                }
                "clickSensitivity" -> {
                    val clamped = v.coerceIn(0.2f, 0.95f)
                    c = c.copy(clickRepairEnabled = true, clickSensitivity = clamped)
                    appliedParts += "ClickSens=${(clamped * 100).toInt()}%"
                }
                "noiseGateEnabled" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(noiseGateEnabled = b)
                    appliedParts += "Gate=${if (b) "ON" else "OFF"}"
                }
                "noiseGateThresholdDb" -> {
                    val clamped = v.coerceIn(-70f, -28f)
                    c = c.copy(noiseGateEnabled = true, noiseGateThresholdDb = clamped)
                    appliedParts += "Gate=${"%.0f".format(clamped)}dB"
                }
                "trimEdges" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(trimEdges = b)
                    appliedParts += "TrimEdges=${if (b) "ON" else "OFF"}"
                }
                "silenceDetectThresholdDb" -> {
                    val clamped = v.coerceIn(-66f, -30f)
                    c = c.copy(silenceDetectThresholdDb = clamped)
                    appliedParts += "SilenceThresh=${"%.0f".format(clamped)}dB"
                }
                "spectralProminenceEnabled" -> {
                    val b = p.boolValue || v >= 0.5f
                    c = c.copy(spectralProminenceEnabled = b)
                    appliedParts += "AntiProminence=${if (b) "ON" else "OFF"}"
                }
                "spectralProminenceStrength" -> {
                    val clamped = v.coerceIn(0.15f, 1.0f)
                    c = c.copy(spectralProminenceEnabled = true, spectralProminenceStrength = clamped)
                    appliedParts += "PromStrength=${(clamped * 100).toInt()}%"
                }
                "spectralProminenceThresholdDb" -> {
                    val clamped = v.coerceIn(2.5f, 16.0f)
                    c = c.copy(spectralProminenceEnabled = true, spectralProminenceThresholdDb = clamped)
                    appliedParts += "PromThresh=${"%.1f".format(clamped)}dB"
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
