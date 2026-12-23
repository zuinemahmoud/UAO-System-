package com.example.core.intelligence

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class PersonalAudioProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val targetLufs: Float = -14.0f,
    val ceilingDbtp: Float = -1.0f,
    val preferredLraLu: Float = 6.5f,
    val lowBiasDb: Float = 0.0f,
    val midBiasDb: Float = 0.0f,
    val highBiasDb: Float = 0.0f,
    val stereoWidth: Float = 1.05f,
    val compressionIntensity: Float = 0.35f, // 0.0 = minimal, 1.0 = firm
    val masteringStyle: String = "Balanced",
    val preferredExportFormat: String = "FLAC",
    val preferredExportQuality: String = "VERY_HIGH",
    val validatedSessionsCount: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * V8 Personal Audio Profile Manager.
 * Stores multiple independent user sonic preference profiles, supports JSON export/import,
 * and learns gradually ONLY from explicitly validated user sessions.
 */
object PersonalAudioProfileManager {

    private const val PREFS = "uao_v8_personal_profiles"
    private const val KEY_PROFILES_JSON = "profiles_json"
    private const val KEY_ACTIVE_ID = "active_profile_id"

    fun defaultProfiles(): List<PersonalAudioProfile> = listOf(
        PersonalAudioProfile(
            id = "streaming_balanced",
            name = "Streaming Balanced",
            targetLufs = -14.0f,
            ceilingDbtp = -1.0f,
            preferredLraLu = 7.0f,
            lowBiasDb = 0.2f,
            midBiasDb = 0.0f,
            highBiasDb = 0.3f,
            stereoWidth = 1.04f,
            compressionIntensity = 0.30f,
            masteringStyle = "Balanced",
            preferredExportFormat = "FLAC",
            preferredExportQuality = "VERY_HIGH"
        ),
        PersonalAudioProfile(
            id = "dynamic_acoustic",
            name = "Dynamic Acoustic",
            targetLufs = -16.0f,
            ceilingDbtp = -1.2f,
            preferredLraLu = 10.0f,
            lowBiasDb = 0.0f,
            midBiasDb = 0.2f,
            highBiasDb = 0.4f,
            stereoWidth = 1.06f,
            compressionIntensity = 0.15f,
            masteringStyle = "Natural Dynamic",
            preferredExportFormat = "WAV_24",
            preferredExportQuality = "MAXIMUM"
        ),
        PersonalAudioProfile(
            id = "punchy_urban",
            name = "Punchy Urban",
            targetLufs = -11.5f,
            ceilingDbtp = -0.8f,
            preferredLraLu = 5.0f,
            lowBiasDb = 1.0f,
            midBiasDb = 0.3f,
            highBiasDb = 0.6f,
            stereoWidth = 1.08f,
            compressionIntensity = 0.55f,
            masteringStyle = "Modern Punch",
            preferredExportFormat = "FLAC",
            preferredExportQuality = "MAXIMUM"
        )
    )

    fun listProfiles(context: Context): List<PersonalAudioProfile> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PROFILES_JSON, null)
        if (raw.isNullOrBlank()) {
            val seed = defaultProfiles()
            persist(context, seed)
            return seed
        }
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    parse(arr.optJSONObject(i) ?: continue)?.let { add(it) }
                }
            }.ifEmpty { defaultProfiles() }
        } catch (_: Exception) {
            defaultProfiles()
        }
    }

    fun getActiveProfile(context: Context): PersonalAudioProfile {
        val activeId = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_ID, null)
        val all = listProfiles(context)
        return all.firstOrNull { it.id == activeId } ?: all.first()
    }

    fun setActiveProfile(context: Context, profileId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY_ACTIVE_ID, profileId) }
    }

    @Synchronized
    fun saveProfile(context: Context, profile: PersonalAudioProfile): PersonalAudioProfile {
        val normalized = profile.copy(
            name = profile.name.trim().ifBlank { "Custom Profile" },
            targetLufs = profile.targetLufs.coerceIn(-23f, -8f),
            ceilingDbtp = profile.ceilingDbtp.coerceIn(-3.0f, -0.3f),
            preferredLraLu = profile.preferredLraLu.coerceIn(2.0f, 18.0f),
            lowBiasDb = profile.lowBiasDb.coerceIn(-4f, 4f),
            midBiasDb = profile.midBiasDb.coerceIn(-4f, 4f),
            highBiasDb = profile.highBiasDb.coerceIn(-4f, 4f),
            stereoWidth = profile.stereoWidth.coerceIn(0.75f, 1.30f),
            compressionIntensity = profile.compressionIntensity.coerceIn(0f, 1f),
            updatedAtMs = System.currentTimeMillis()
        )
        val list = listProfiles(context).toMutableList()
        val idx = list.indexOfFirst { it.id == normalized.id }
        if (idx >= 0) list[idx] = normalized else list.add(normalized)
        persist(context, list)
        return normalized
    }

    @Synchronized
    fun deleteProfile(context: Context, profileId: String): Boolean {
        val list = listProfiles(context)
        if (list.size <= 1) return false
        val remaining = list.filterNot { it.id == profileId }
        if (remaining.size == list.size) return false
        persist(context, remaining)
        return true
    }

    /**
     * Learns smoothly (EMA α=0.20) ONLY from user-approved final parameters.
     */
    @Synchronized
    fun recordValidatedAdjustment(
        context: Context,
        profileId: String,
        approvedTargetLufs: Float,
        approvedCeilingDbtp: Float,
        approvedStereoWidth: Float,
        approvedLowBiasDb: Float = 0f,
        approvedHighBiasDb: Float = 0f
    ): PersonalAudioProfile? {
        val current = listProfiles(context).firstOrNull { it.id == profileId } ?: return null
        val alpha = 0.20f
        fun ema(old: Float, obs: Float) = old * (1f - alpha) + obs * alpha
        val updated = current.copy(
            targetLufs = ema(current.targetLufs, approvedTargetLufs).coerceIn(-23f, -8f),
            ceilingDbtp = ema(current.ceilingDbtp, approvedCeilingDbtp).coerceIn(-3.0f, -0.3f),
            stereoWidth = ema(current.stereoWidth, approvedStereoWidth).coerceIn(0.75f, 1.30f),
            lowBiasDb = ema(current.lowBiasDb, approvedLowBiasDb).coerceIn(-4f, 4f),
            highBiasDb = ema(current.highBiasDb, approvedHighBiasDb).coerceIn(-4f, 4f),
            validatedSessionsCount = current.validatedSessionsCount + 1,
            updatedAtMs = System.currentTimeMillis()
        )
        return saveProfile(context, updated)
    }

    fun exportProfilesJson(context: Context): String {
        val arr = JSONArray()
        listProfiles(context).forEach { arr.put(toJson(it)) }
        return JSONObject()
            .put("schemaVersion", 8)
            .put("profiles", arr)
            .toString(2)
    }

    fun importProfilesJson(context: Context, jsonText: String): Pair<Int, String?> {
        return try {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("profiles") ?: return 0 to "Missing 'profiles' array"
            var count = 0
            for (i in 0 until arr.length()) {
                val p = parse(arr.optJSONObject(i) ?: continue) ?: continue
                saveProfile(context, p)
                count++
            }
            count to null
        } catch (e: Exception) {
            0 to "Invalid profile JSON: ${e.message}"
        }
    }

    private fun toJson(p: PersonalAudioProfile): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("targetLufs", p.targetLufs.toDouble())
        put("ceilingDbtp", p.ceilingDbtp.toDouble())
        put("preferredLraLu", p.preferredLraLu.toDouble())
        put("lowBiasDb", p.lowBiasDb.toDouble())
        put("midBiasDb", p.midBiasDb.toDouble())
        put("highBiasDb", p.highBiasDb.toDouble())
        put("stereoWidth", p.stereoWidth.toDouble())
        put("compressionIntensity", p.compressionIntensity.toDouble())
        put("masteringStyle", p.masteringStyle)
        put("preferredExportFormat", p.preferredExportFormat)
        put("preferredExportQuality", p.preferredExportQuality)
        put("validatedSessionsCount", p.validatedSessionsCount)
        put("updatedAtMs", p.updatedAtMs)
    }

    private fun parse(o: JSONObject): PersonalAudioProfile? {
        val name = o.optString("name").trim()
        if (name.isEmpty()) return null
        return PersonalAudioProfile(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = name,
            targetLufs = o.optDouble("targetLufs", -14.0).toFloat(),
            ceilingDbtp = o.optDouble("ceilingDbtp", -1.0).toFloat(),
            preferredLraLu = o.optDouble("preferredLraLu", 6.5).toFloat(),
            lowBiasDb = o.optDouble("lowBiasDb", 0.0).toFloat(),
            midBiasDb = o.optDouble("midBiasDb", 0.0).toFloat(),
            highBiasDb = o.optDouble("highBiasDb", 0.0).toFloat(),
            stereoWidth = o.optDouble("stereoWidth", 1.05).toFloat(),
            compressionIntensity = o.optDouble("compressionIntensity", 0.35).toFloat(),
            masteringStyle = o.optString("masteringStyle", "Balanced"),
            preferredExportFormat = o.optString("preferredExportFormat", "FLAC"),
            preferredExportQuality = o.optString("preferredExportQuality", "VERY_HIGH"),
            validatedSessionsCount = o.optInt("validatedSessionsCount", 0),
            updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis())
        )
    }

    private fun persist(context: Context, list: List<PersonalAudioProfile>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_PROFILES_JSON, arr.toString())
        }
    }
}
