package com.example.core.live

import androidx.core.util.AtomicFile
import com.example.core.security.PathSecurity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class LivePreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val category: String = "Custom",
    val version: Int = 1,
    val isFavorite: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val params: LiveDspParams = LiveDspParams()
)

sealed class LivePresetLoadResult {
    data class Empty(val presets: List<LivePreset>) : LivePresetLoadResult()
    data class Loaded(val presets: List<LivePreset>) : LivePresetLoadResult()
    data class Corrupted(
        val reason: String,
        val backupFile: File?,
        val fallbackPresets: List<LivePreset>
    ) : LivePresetLoadResult()
}

/**
 * Versioned LIVE Preset Manager backed by AndroidX [AtomicFile].
 * - Never silently swallows corrupted JSON: preserves raw bytes in a deduplicated `.corrupt.bak`
 *   and refuses blind overwrites until explicitly confirmed.
 * - Supports CRUD, duplicate, favorites, categories, and JSON import/export.
 */
object LivePresetManager {

    private const val FILE_NAME = "uao_live_presets.json"
    private const val CURRENT_SCHEMA_VERSION = 1

    val BUILT_IN_PRESETS: List<LivePreset> = listOf(
        LivePreset(
            id = "builtin_flat",
            name = "Reference Flat",
            description = "Neutral monitoring with protective peak ceiling",
            category = "Reference",
            params = LiveDspParams(liveEnabled = true, compRatio = 1.0f, limiterCeilingDb = -0.5f)
        ),
        LivePreset(
            id = "builtin_warm_master",
            name = "Warm Club Punch",
            description = "Low-end fullness, subtle tape saturation & glue",
            category = "Mastering",
            params = LiveDspParams(
                lowEqDb = 2.0f,
                midEqDb = -0.5f,
                highEqDb = 1.2f,
                compThresholdDb = -16f,
                compRatio = 2.8f,
                saturationDrive = 0.22f,
                limiterCeilingDb = -0.8f
            )
        ),
        LivePreset(
            id = "builtin_podcast",
            name = "Broadcast Voice",
            description = "Clear midrange presence & controlled dynamics",
            category = "Voice",
            params = LiveDspParams(
                lowEqDb = -2.0f,
                midEqDb = 2.5f,
                highEqDb = 1.8f,
                compThresholdDb = -20f,
                compRatio = 3.5f,
                limiterCeilingDb = -1.0f
            )
        ),
        LivePreset(
            id = "builtin_night",
            name = "Night Headphones",
            description = "Gentle loudness leveling for low-volume listening",
            category = "Listening",
            params = LiveDspParams(
                lowEqDb = 1.5f,
                highEqDb = 0.8f,
                compThresholdDb = -22f,
                compRatio = 3.0f,
                outputGainDb = -3.0f
            )
        ),
        LivePreset(
            id = "builtin_acoustic_live",
            name = "Acoustic Live",
            description = "Open shimmer, tight low-mid & transparent compression",
            category = "Acoustic",
            params = LiveDspParams(
                lowEqDb = 0.5f,
                midEqDb = -0.8f,
                highEqDb = 2.0f,
                compThresholdDb = -18f,
                compRatio = 1.8f,
                saturationDrive = 0.05f,
                limiterCeilingDb = -1.0f
            )
        ),
        LivePreset(
            id = "builtin_trap_808",
            name = "Trap / 808 Punch",
            description = "Sub weight, crisp top & tight peak saturation",
            category = "Urban",
            params = LiveDspParams(
                lowEqDb = 3.5f,
                midEqDb = -1.2f,
                highEqDb = 1.8f,
                compThresholdDb = -14f,
                compRatio = 3.2f,
                saturationDrive = 0.34f,
                limiterCeilingDb = -0.6f
            )
        ),
        LivePreset(
            id = "builtin_vocal_air",
            name = "Vocal Air Studio",
            description = "Bright presence lift with gentle rumble cut",
            category = "Voice",
            params = LiveDspParams(
                lowEqDb = -2.5f,
                midEqDb = 2.0f,
                highEqDb = 3.0f,
                compThresholdDb = -19f,
                compRatio = 2.6f,
                saturationDrive = 0.08f,
                limiterCeilingDb = -1.0f
            )
        ),
        LivePreset(
            id = "builtin_lofi_chill",
            name = "Lo-Fi Chill Tape",
            description = "Rolled-off highs, warm mids & rich analog drive",
            category = "Creative",
            params = LiveDspParams(
                lowEqDb = 1.8f,
                midEqDb = 1.0f,
                highEqDb = -3.2f,
                compThresholdDb = -20f,
                compRatio = 2.5f,
                saturationDrive = 0.45f,
                limiterCeilingDb = -1.2f
            )
        ),
        LivePreset(
            id = "builtin_monitor_bright",
            name = "Studio Monitor Bright",
            description = "Analytical upper-mid check for harshness & mix translation",
            category = "Reference",
            params = LiveDspParams(
                lowEqDb = -0.5f,
                midEqDb = 0.8f,
                highEqDb = 2.4f,
                compRatio = 1.0f,
                limiterCeilingDb = -0.8f
            )
        ),
        LivePreset(
            id = "builtin_club_dj",
            name = "Club DJ Energy",
            description = "High-energy bass boost, bright highs & firm limiter",
            category = "Club",
            params = LiveDspParams(
                lowEqDb = 3.0f,
                midEqDb = -0.5f,
                highEqDb = 2.5f,
                compThresholdDb = -13f,
                compRatio = 3.8f,
                saturationDrive = 0.28f,
                limiterCeilingDb = -0.5f
            )
        ),
        LivePreset(
            id = "builtin_classical_wide",
            name = "Classical Dynamic",
            description = "Uncompressed dynamic contour with subtle concert warmth",
            category = "Listening",
            params = LiveDspParams(
                lowEqDb = 0.6f,
                midEqDb = 0.0f,
                highEqDb = 0.6f,
                compRatio = 1.2f,
                compThresholdDb = -12f,
                limiterCeilingDb = -1.5f
            )
        ),
        LivePreset(
            id = "builtin_mono_check",
            name = "Mono Phase Check",
            description = "Instant mono fold-down to verify stereo phase compatibility",
            category = "Reference",
            params = LiveDspParams(
                liveEnabled = true,
                monoFoldDown = true,
                compRatio = 1.0f,
                limiterCeilingDb = -0.8f
            )
        )
    )

    fun loadAllDetailed(dir: File): LivePresetLoadResult {
        val target = File(dir, FILE_NAME)
        val backup = File("${target.absolutePath}.bak")
        if (!target.exists() && !backup.exists()) {
            return LivePresetLoadResult.Empty(BUILT_IN_PRESETS)
        }
        val text = try {
            val bytes = AtomicFile(target).readFully()
            if (bytes.isEmpty()) {
                return LivePresetLoadResult.Corrupted(
                    reason = "LIVE presets file is empty (0 bytes)",
                    backupFile = preserveCorruptCopy(target),
                    fallbackPresets = BUILT_IN_PRESETS
                )
            }
            String(bytes, Charsets.UTF_8)
        } catch (e: IOException) {
            return LivePresetLoadResult.Corrupted(
                reason = "Read error: ${e.message ?: "IO failure"}",
                backupFile = preserveCorruptCopy(target),
                fallbackPresets = BUILT_IN_PRESETS
            )
        }

        return try {
            val custom = parsePresetsJson(text)
            LivePresetLoadResult.Loaded(
                BUILT_IN_PRESETS + custom.filter { c -> BUILT_IN_PRESETS.none { it.id == c.id } }
            )
        } catch (e: Exception) {
            LivePresetLoadResult.Corrupted(
                reason = "Corrupted JSON: ${e.message ?: "Parse error"}",
                backupFile = preserveCorruptCopy(target),
                fallbackPresets = BUILT_IN_PRESETS
            )
        }
    }

    fun loadAll(dir: File): List<LivePreset> = when (val res = loadAllDetailed(dir)) {
        is LivePresetLoadResult.Loaded -> res.presets
        is LivePresetLoadResult.Empty -> res.presets
        is LivePresetLoadResult.Corrupted -> res.fallbackPresets
    }

    fun saveCustom(dir: File, presets: List<LivePreset>, allowOverwriteCorrupt: Boolean = false) {
        dir.mkdirs()
        val target = File(dir, FILE_NAME)
        if (!allowOverwriteCorrupt && target.exists()) {
            val status = loadAllDetailed(dir)
            if (status is LivePresetLoadResult.Corrupted) {
                throw IllegalStateException(
                    "Refusing to overwrite corrupted LIVE presets file (${status.reason}). " +
                        "Backup saved to: ${status.backupFile?.name ?: "none"}"
                )
            }
        }
        val onlyCustom = presets.filter { p -> BUILT_IN_PRESETS.none { it.id == p.id } }
        val payload = exportToJson(onlyCustom).toByteArray(Charsets.UTF_8)
        val atomic = AtomicFile(target)
        val fos = atomic.startWrite()
        try {
            fos.write(payload)
            fos.flush()
            runCatching { fos.fd.sync() }
            atomic.finishWrite(fos)
        } catch (e: Exception) {
            atomic.failWrite(fos)
            throw e
        }
    }

    private fun preserveCorruptCopy(target: File): File? {
        if (!target.exists() || target.length() <= 0L) return null
        return try {
            val dir = target.parentFile ?: return null
            val targetHash = PathSecurity.sha256(target)
            val existing = dir.listFiles { f ->
                f.isFile && f.name.startsWith("${FILE_NAME}.") && f.name.endsWith(".corrupt.bak")
            }?.firstOrNull { f ->
                f.length() == target.length() && runCatching { PathSecurity.sha256(f) == targetHash }.getOrDefault(false)
            }
            if (existing != null) return existing
            val bak = PathSecurity.uniqueNonOverwritingFile(
                dir,
                "${FILE_NAME}.${System.currentTimeMillis()}.corrupt.bak"
            )
            target.copyTo(bak, overwrite = false)
            bak
        } catch (_: Exception) {
            null
        }
    }

    fun duplicate(preset: LivePreset): LivePreset = preset.copy(
        id = UUID.randomUUID().toString(),
        name = "${preset.name} (Copy)",
        isFavorite = false,
        updatedAt = System.currentTimeMillis()
    )

    fun exportToJson(presets: List<LivePreset>): String {
        val arr = JSONArray()
        for (p in presets) {
            arr.put(JSONObject().apply {
                put("schemaVersion", CURRENT_SCHEMA_VERSION)
                put("id", p.id)
                put("name", p.name)
                put("description", p.description)
                put("category", p.category)
                put("version", p.version)
                put("isFavorite", p.isFavorite)
                put("updatedAt", p.updatedAt)
                put("params", JSONObject().apply {
                    put("liveEnabled", p.params.liveEnabled)
                    put("bypass", p.params.bypass)
                    put("monoFoldDown", p.params.monoFoldDown)
                    put("inputGainDb", p.params.inputGainDb.toDouble())
                    put("lowEqDb", p.params.lowEqDb.toDouble())
                    put("midEqDb", p.params.midEqDb.toDouble())
                    put("highEqDb", p.params.highEqDb.toDouble())
                    put("compThresholdDb", p.params.compThresholdDb.toDouble())
                    put("compRatio", p.params.compRatio.toDouble())
                    put("saturationDrive", p.params.saturationDrive.toDouble())
                    put("limiterCeilingDb", p.params.limiterCeilingDb.toDouble())
                    put("outputGainDb", p.params.outputGainDb.toDouble())
                    put("highPassHz", p.params.highPassHz.toDouble())
                    put("stereoWidth", p.params.stereoWidth.toDouble())
                    put("targetLufs", p.params.targetLufs.toDouble())
                    put("aiReactionSensitivity", p.params.aiReactionSensitivity.toDouble())
                    put("fftSmoothing", p.params.fftSmoothing.toDouble())
                })
            })
        }
        return arr.toString(2)
    }

    fun parsePresetsJson(rawJson: String): List<LivePreset> {
        val arr = JSONArray(rawJson)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pr = o.optJSONObject("params") ?: JSONObject()
                add(
                    LivePreset(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        name = PathSecurity.sanitizeBaseName(o.optString("name", "Preset")).ifBlank { "Preset" },
                        description = o.optString("description", ""),
                        category = o.optString("category", "Custom"),
                        version = o.optInt("version", 1),
                        isFavorite = o.optBoolean("isFavorite", false),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                        params = LiveDspParams(
                            liveEnabled = pr.optBoolean("liveEnabled", true),
                            bypass = pr.optBoolean("bypass", false),
                            monoFoldDown = pr.optBoolean("monoFoldDown", false),
                            inputGainDb = pr.optDouble("inputGainDb", 0.0).toFloat(),
                            lowEqDb = pr.optDouble("lowEqDb", 0.0).toFloat(),
                            midEqDb = pr.optDouble("midEqDb", 0.0).toFloat(),
                            highEqDb = pr.optDouble("highEqDb", 0.0).toFloat(),
                            compThresholdDb = pr.optDouble("compThresholdDb", -14.0).toFloat(),
                            compRatio = pr.optDouble("compRatio", 2.0).toFloat(),
                            saturationDrive = pr.optDouble("saturationDrive", 0.0).toFloat(),
                            limiterCeilingDb = pr.optDouble("limiterCeilingDb", -0.5).toFloat(),
                            outputGainDb = pr.optDouble("outputGainDb", 0.0).toFloat(),
                            highPassHz = pr.optDouble("highPassHz", 0.0).toFloat().coerceIn(0f, 250f),
                            stereoWidth = pr.optDouble("stereoWidth", 1.0).toFloat().coerceIn(0f, 2.0f),
                            targetLufs = pr.optDouble("targetLufs", -14.0).toFloat().coerceIn(-24f, -6f),
                            aiReactionSensitivity = pr.optDouble("aiReactionSensitivity", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                            fftSmoothing = pr.optDouble("fftSmoothing", 0.65).toFloat().coerceIn(0.2f, 0.92f)
                        )
                    )
                )
            }
        }
    }
}
