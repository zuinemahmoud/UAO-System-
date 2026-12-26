package com.example.core.models

import org.json.JSONArray
import org.json.JSONObject

data class CuratedPresetTemplate(
    val id: String,
    val name: String,
    val category: String,
    val module: ModuleType,
    val description: String,
    val parametersJson: String
)

/**
 * Rich built-in template catalog and JSON validation utilities complementing
 * the 8 original [UaoMasterStyle] profiles and user presets stored in Room.
 */
object UaoPresetCatalog {

    val curatedTemplates: List<CuratedPresetTemplate> = listOf(
        CuratedPresetTemplate(
            id = "tpl_broadcast_r128",
            name = "Broadcast EBU R128 (-23 LUFS)",
            category = "Broadcast",
            module = ModuleType.MASTER,
            description = "Norme TV/Radio européenne (-23.0 LUFS / -1.0 dBTP · LRA large).",
            parametersJson = JSONObject().apply {
                put("targetLufs", -23.0); put("ceilingDbtp", -1.0)
                put("highPassHz", 24.0); put("lowShelfDb", 0.0); put("airShelfDb", 0.3)
                put("compThresholdDb", -22.0); put("compRatio", 1.6); put("stereoWidth", 1.0)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_amazon_safe",
            name = "Streaming Safe (-14 LUFS / -2 dBTP)",
            category = "Streaming",
            module = ModuleType.MASTER,
            description = "Marge inter-échantillons généreuse pour Amazon Music, YouTube & codecs lossy.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -14.0); put("ceilingDbtp", -2.0)
                put("highPassHz", 28.0); put("lowShelfDb", 0.6); put("airShelfDb", 0.9)
                put("compThresholdDb", -16.0); put("compRatio", 2.2); put("stereoWidth", 1.06)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_vinyl_warm",
            name = "Analog Warmth & Mono Bass",
            category = "Studio",
            module = ModuleType.MASTER,
            description = "Basses centrées sous 140 Hz, saturation harmonique douce et aigus soyeux.",
            parametersJson = JSONObject().apply {
                put("targetLufs", -15.0); put("ceilingDbtp", -1.2)
                put("highPassHz", 25.0); put("lowShelfDb", 1.1); put("airShelfDb", 0.5)
                put("monoMakerHz", 140.0); put("saturationDrive", 0.28)
                put("compThresholdDb", -17.0); put("compRatio", 2.1); put("stereoWidth", 1.03)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_podcast_voice",
            name = "Podcast & Voix (-16 LUFS)",
            category = "Voix",
            module = ModuleType.CLEANING,
            description = "Passe-haut 60 Hz, suppression DC, réparation clics et gate doux.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 60.0)
                put("deHumEnabled", true); put("deHumHz", 50)
                put("deClipEnabled", true); put("clickRepairEnabled", true)
                put("noiseGateEnabled", true); put("noiseGateThresholdDb", -50.0)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_archive_restore",
            name = "Restauration Vinyle / Cassette",
            category = "Nettoyage",
            module = ModuleType.CLEANING,
            description = "De-click sensible, de-hum 50 Hz et récupération douce des crêtes écrêtées.",
            parametersJson = JSONObject().apply {
                put("removeDcOffset", true); put("highPassEnabled", true); put("highPassHz", 30.0)
                put("deHumEnabled", true); put("deHumHz", 50)
                put("deClipEnabled", true); put("clickRepairEnabled", true); put("clickSensitivity", 0.78)
                put("noiseGateEnabled", false)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_enhance_vocal",
            name = "Clarté Vocale & Présence",
            category = "Sublimation",
            module = ModuleType.ENHANCE,
            description = "Présence +1.8 dB, clarté maîtrisée et punch léger sur les voix.",
            parametersJson = JSONObject().apply {
                put("warmthDb", -0.3); put("presenceDb", 1.8); put("clarityDb", 1.2)
                put("exciterAmount", 0.14); put("transientPunch", 0.12); put("stereoWidth", 1.02)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_enhance_afro_urban",
            name = "Groove & Sub-Impact",
            category = "Sublimation",
            module = ModuleType.ENHANCE,
            description = "Assise grave contrôlée, attaque transitoire +26% et largeur stéréo mesurée.",
            parametersJson = JSONObject().apply {
                put("warmthDb", 1.4); put("presenceDb", 1.0); put("clarityDb", 1.4)
                put("exciterAmount", 0.22); put("transientPunch", 0.26); put("stereoWidth", 1.11)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_export_wav32f_96k",
            name = "Master Studio 96 kHz · WAV 32f",
            category = "Export",
            module = ModuleType.EXPORT,
            description = "Archive flottante IEEE 32-bit à 96 kHz avec pré-normalisation -1.0 dBTP.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.WAV_32F.name)
                put("sampleRate", 96000)
                put("channels", 2)
                put("ditherEnabled", false)
                put("normalizeBeforeExport", false)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_export_flac_48k",
            name = "Distribution Lossless FLAC 48 kHz",
            category = "Export",
            module = ModuleType.EXPORT,
            description = "FLAC sans perte compatible toutes plateformes (48 kHz stéréo, tags inclus).",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.FLAC.name)
                put("sampleRate", 48000)
                put("channels", 2)
                put("ditherEnabled", true)
            }.toString()
        ),
        CuratedPresetTemplate(
            id = "tpl_export_opus_hq",
            name = "Streaming Mobile OGG/Opus",
            category = "Export",
            module = ModuleType.EXPORT,
            description = "Opus 48 kHz haute transparence pour écoute mobile économe.",
            parametersJson = JSONObject().apply {
                put("format", ExportFormat.OPUS.name)
                put("sampleRate", 48000)
                put("channels", 2)
                put("ditherEnabled", true)
            }.toString()
        )
    )

    data class ParsedPresetItem(
        val name: String,
        val moduleId: String,
        val description: String,
        val parametersJson: String
    )

    /**
     * Parses both wrapped `{"presets":[...]}` payloads and top-level JSON arrays safely,
     * rejecting entries missing a valid name, supported moduleId, or valid JSON parameter object.
     */
    fun parseImportJson(rawJson: String): List<ParsedPresetItem> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val arr: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> {
                val root = JSONObject(trimmed)
                root.optJSONArray("presets") ?: return emptyList()
            }
        }
        val allowedModules = setOf(
            ModuleType.CLEANING.id,
            ModuleType.MASTER.id,
            ModuleType.ENHANCE.id,
            ModuleType.EXPORT.id
        )
        val out = mutableListOf<ParsedPresetItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim()
            val moduleId = obj.optString("module_id", obj.optString("moduleId")).trim()
            val rawParams = obj.opt("parameters_json") ?: obj.opt("parametersJson")
            val paramsStr = when (rawParams) {
                is JSONObject -> rawParams.toString()
                is String -> rawParams.trim()
                else -> ""
            }
            if (name.isEmpty() || moduleId !in allowedModules || paramsStr.isEmpty()) continue
            val validJson = runCatching { JSONObject(paramsStr) }.isSuccess
            if (!validJson) continue
            out += ParsedPresetItem(
                name = name.take(80),
                moduleId = moduleId,
                description = obj.optString("description").trim().take(240),
                parametersJson = paramsStr
            )
        }
        return out
    }
}
