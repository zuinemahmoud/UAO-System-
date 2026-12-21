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

/**
 * Versioned LIVE Preset Manager backed by AndroidX [AtomicFile].
 * Supports CRUD, duplicate, favorites, categories, JSON import/export, and schema migration.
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
        )
    )

    fun loadAll(dir: File): List<LivePreset> {
        val target = File(dir, FILE_NAME)
        val backup = File("${target.absolutePath}.bak")
        if (!target.exists() && !backup.exists()) return BUILT_IN_PRESETS
        return try {
            val bytes = AtomicFile(target).readFully()
            if (bytes.isEmpty()) return BUILT_IN_PRESETS
            val custom = parsePresetsJson(String(bytes, Charsets.UTF_8))
            BUILT_IN_PRESETS + custom.filter { c -> BUILT_IN_PRESETS.none { it.id == c.id } }
        } catch (_: IOException) {
            BUILT_IN_PRESETS
        } catch (_: Exception) {
            BUILT_IN_PRESETS
        }
    }

    fun saveCustom(dir: File, presets: List<LivePreset>) {
        dir.mkdirs()
        val onlyCustom = presets.filter { p -> BUILT_IN_PRESETS.none { it.id == p.id } }
        val payload = exportToJson(onlyCustom).toByteArray(Charsets.UTF_8)
        val target = File(dir, FILE_NAME)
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
                    put("inputGainDb", p.params.inputGainDb.toDouble())
                    put("lowEqDb", p.params.lowEqDb.toDouble())
                    put("midEqDb", p.params.midEqDb.toDouble())
                    put("highEqDb", p.params.highEqDb.toDouble())
                    put("compThresholdDb", p.params.compThresholdDb.toDouble())
                    put("compRatio", p.params.compRatio.toDouble())
                    put("saturationDrive", p.params.saturationDrive.toDouble())
                    put("limiterCeilingDb", p.params.limiterCeilingDb.toDouble())
                    put("outputGainDb", p.params.outputGainDb.toDouble())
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
                            inputGainDb = pr.optDouble("inputGainDb", 0.0).toFloat(),
                            lowEqDb = pr.optDouble("lowEqDb", 0.0).toFloat(),
                            midEqDb = pr.optDouble("midEqDb", 0.0).toFloat(),
                            highEqDb = pr.optDouble("highEqDb", 0.0).toFloat(),
                            compThresholdDb = pr.optDouble("compThresholdDb", -14.0).toFloat(),
                            compRatio = pr.optDouble("compRatio", 2.0).toFloat(),
                            saturationDrive = pr.optDouble("saturationDrive", 0.0).toFloat(),
                            limiterCeilingDb = pr.optDouble("limiterCeilingDb", -0.5).toFloat(),
                            outputGainDb = pr.optDouble("outputGainDb", 0.0).toFloat()
                        )
                    )
                )
            }
        }
    }
}
