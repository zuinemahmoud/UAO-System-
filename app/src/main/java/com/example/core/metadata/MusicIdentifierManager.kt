package com.example.core.metadata

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

enum class MusicIdentifierType(val key: String, val label: String) {
    MUSICBRAINZ_RECORDING_ID("musicbrainz_recording_id", "MusicBrainz Recording ID"),
    MUSICBRAINZ_RELEASE_ID("musicbrainz_release_id", "MusicBrainz Release ID"),
    MUSICBRAINZ_RELEASE_GROUP_ID("musicbrainz_release_group_id", "MusicBrainz Release Group ID"),
    MUSICBRAINZ_ARTIST_ID("musicbrainz_artist_id", "MusicBrainz Artist ID"),
    MUSICBRAINZ_WORK_ID("musicbrainz_work_id", "MusicBrainz Work ID"),
    MUSICBRAINZ_LABEL_ID("musicbrainz_label_id", "MusicBrainz Label ID"),
    MUSICBRAINZ_TRACK_ID("musicbrainz_track_id", "MusicBrainz Track ID"),
    ACOUSTID("acoustid", "AcoustID"),
    ISRC("isrc", "ISRC"),
    ISWC("iswc", "ISWC"),
    UPC("upc", "UPC"),
    EAN("ean", "EAN"),
    MFTH_ID("mfth_id", "MFTH ID"),
    CUSTOM("custom", "Custom Identifier")
}

enum class IdentifierProvenance(val label: String) {
    MANUAL("Manual entry"),
    FILE_TAG("Embedded file tag"),
    MUSICBRAINZ("MusicBrainz WS/2"),
    ACOUSTID("AcoustID v2"),
    SIDECAR("UAO JSON sidecar"),
    IMPORTED("External import")
}

data class IdentifierValidationResult(
    val valid: Boolean,
    val normalizedValue: String,
    val reason: String? = null
)

data class StoredIdentifierEntry(
    val trackSha256: String,
    val type: MusicIdentifierType,
    val customKey: String = "",
    val value: String,
    val provenance: IdentifierProvenance,
    val verifiedAtMs: Long,
    val confirmed: Boolean = false,
    val previousValues: List<IdentifierHistoryItem> = emptyList()
) {
    fun slotKey(): String = if (type == MusicIdentifierType.CUSTOM) "custom:${customKey.trim().uppercase()}" else type.key

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("trackSha256", trackSha256)
        put("type", type.name)
        put("customKey", customKey)
        put("value", value)
        put("provenance", provenance.name)
        put("verifiedAtMs", verifiedAtMs)
        put("confirmed", confirmed)
        put("previousValues", JSONArray().apply {
            previousValues.forEach { put(it.toJsonObject()) }
        })
    }

    companion object {
        fun fromJsonObject(o: JSONObject): StoredIdentifierEntry? {
            val type = MusicIdentifierType.entries.firstOrNull { it.name == o.optString("type") } ?: return null
            val prov = IdentifierProvenance.entries.firstOrNull { it.name == o.optString("provenance") }
                ?: IdentifierProvenance.MANUAL
            val prevArr = o.optJSONArray("previousValues")
            val prev = buildList {
                if (prevArr != null) {
                    for (i in 0 until prevArr.length()) {
                        prevArr.optJSONObject(i)?.let { IdentifierHistoryItem.fromJsonObject(it)?.let(::add) }
                    }
                }
            }
            return StoredIdentifierEntry(
                trackSha256 = o.optString("trackSha256"),
                type = type,
                customKey = o.optString("customKey"),
                value = o.optString("value"),
                provenance = prov,
                verifiedAtMs = o.optLong("verifiedAtMs"),
                confirmed = o.optBoolean("confirmed", false),
                previousValues = prev
            )
        }
    }
}

data class IdentifierHistoryItem(
    val value: String,
    val provenance: IdentifierProvenance,
    val recordedAtMs: Long,
    val replacedAtMs: Long
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("value", value)
        put("provenance", provenance.name)
        put("recordedAtMs", recordedAtMs)
        put("replacedAtMs", replacedAtMs)
    }

    companion object {
        fun fromJsonObject(o: JSONObject): IdentifierHistoryItem? {
            val valStr = o.optString("value")
            if (valStr.isBlank()) return null
            val prov = IdentifierProvenance.entries.firstOrNull { it.name == o.optString("provenance") }
                ?: IdentifierProvenance.MANUAL
            return IdentifierHistoryItem(
                value = valStr,
                provenance = prov,
                recordedAtMs = o.optLong("recordedAtMs"),
                replacedAtMs = o.optLong("replacedAtMs")
            )
        }
    }
}

data class IdentifierConflict(
    val trackSha256: String,
    val type: MusicIdentifierType,
    val existingValue: String,
    val incomingValue: String,
    val existingProvenance: IdentifierProvenance,
    val incomingProvenance: IdentifierProvenance,
    val description: String
)

data class IdentifierWriteOutcome(
    val applied: Boolean,
    val entry: StoredIdentifierEntry?,
    val conflict: IdentifierConflict? = null,
    val validationError: String? = null
)

/**
 * Central persistent Music Identifier Registry (embedded, offline-capable).
 * Enforces:
 * - Zero fabricated identifiers.
 * - Format validation (UUID, ISRC, ISWC, UPC/EAN GTIN check digits).
 * - Never silently overwrites an existing identifier (requires explicit `allowOverwrite = true`).
 * - Full historical value audit trail with provenance & verification timestamps.
 */
object MusicIdentifierManager {

    private const val PREFS_NAME = "uao_v7_music_identifiers"
    private const val KEY_ENTRIES = "entries_json"

    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val ISRC_REGEX = Regex("^[A-Z]{2}[A-Z0-9]{3}\\d{7}$")
    private val ISWC_REGEX = Regex("^T\\d{9}\\d$")

    fun validate(type: MusicIdentifierType, rawValue: String): IdentifierValidationResult {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) {
            return IdentifierValidationResult(false, "", "Identifier value cannot be empty.")
        }
        return when (type) {
            MusicIdentifierType.MUSICBRAINZ_RECORDING_ID,
            MusicIdentifierType.MUSICBRAINZ_RELEASE_ID,
            MusicIdentifierType.MUSICBRAINZ_RELEASE_GROUP_ID,
            MusicIdentifierType.MUSICBRAINZ_ARTIST_ID,
            MusicIdentifierType.MUSICBRAINZ_WORK_ID,
            MusicIdentifierType.MUSICBRAINZ_LABEL_ID,
            MusicIdentifierType.MUSICBRAINZ_TRACK_ID,
            MusicIdentifierType.ACOUSTID -> {
                val lower = trimmed.lowercase()
                if (UUID_REGEX.matches(lower)) IdentifierValidationResult(true, lower)
                else IdentifierValidationResult(false, trimmed, "Expected valid UUID format for ${type.label}.")
            }
            MusicIdentifierType.ISRC -> {
                val compact = trimmed.replace("-", "").uppercase()
                if (ISRC_REGEX.matches(compact)) IdentifierValidationResult(true, compact)
                else IdentifierValidationResult(false, trimmed, "Expected ISO 3901 ISRC (12 chars, e.g. USRC17607839).")
            }
            MusicIdentifierType.ISWC -> {
                val compact = trimmed.replace("-", "").replace(".", "").uppercase()
                if (ISWC_REGEX.matches(compact)) {
                    val formatted = "T-${compact.substring(1, 10)}-${compact.substring(10)}"
                    IdentifierValidationResult(true, formatted)
                } else {
                    IdentifierValidationResult(false, trimmed, "Expected ISWC format T-NNNNNNNNN-C.")
                }
            }
            MusicIdentifierType.UPC -> {
                val digits = trimmed.filter { it.isDigit() }
                if (digits.length == 12 && isValidGtinCheckDigit(digits)) {
                    IdentifierValidationResult(true, digits)
                } else {
                    IdentifierValidationResult(false, trimmed, "Expected valid 12-digit UPC-A with valid check digit.")
                }
            }
            MusicIdentifierType.EAN -> {
                val digits = trimmed.filter { it.isDigit() }
                if (digits.length == 13 && isValidGtinCheckDigit(digits)) {
                    IdentifierValidationResult(true, digits)
                } else {
                    IdentifierValidationResult(false, trimmed, "Expected valid 13-digit EAN-13 with valid check digit.")
                }
            }
            MusicIdentifierType.MFTH_ID,
            MusicIdentifierType.CUSTOM -> {
                if (trimmed.length in 2..128) IdentifierValidationResult(true, trimmed)
                else IdentifierValidationResult(false, trimmed, "Identifier length must be between 2 and 128 characters.")
            }
        }
    }

    private fun isValidGtinCheckDigit(digits: String): Boolean {
        if (digits.isEmpty() || digits.any { !it.isDigit() }) return false
        val body = digits.dropLast(1)
        val expected = digits.last().digitToInt()
        var sum = 0
        var weight = 3
        for (i in body.lastIndex downTo 0) {
            sum += body[i].digitToInt() * weight
            weight = if (weight == 3) 1 else 3
        }
        val check = (10 - (sum % 10)) % 10
        return check == expected
    }

    @Synchronized
    fun setIdentifier(
        context: Context,
        trackSha256: String,
        type: MusicIdentifierType,
        rawValue: String,
        provenance: IdentifierProvenance,
        customKey: String = "",
        confirmed: Boolean = provenance == IdentifierProvenance.MANUAL,
        allowOverwrite: Boolean = false
    ): IdentifierWriteOutcome {
        val cleanSha = trackSha256.trim().lowercase()
        if (cleanSha.isEmpty()) {
            return IdentifierWriteOutcome(false, null, validationError = "Track SHA-256 is required.")
        }
        val validation = validate(type, rawValue)
        if (!validation.valid) {
            return IdentifierWriteOutcome(false, null, validationError = validation.reason)
        }
        val cleanCustomKey = if (type == MusicIdentifierType.CUSTOM) customKey.trim().uppercase() else ""
        if (type == MusicIdentifierType.CUSTOM && cleanCustomKey.isBlank()) {
            return IdentifierWriteOutcome(false, null, validationError = "Custom identifier key name is required.")
        }

        val all = loadAllEntries(context).toMutableList()
        val slot = if (type == MusicIdentifierType.CUSTOM) "custom:$cleanCustomKey" else type.key
        val existingIdx = all.indexOfFirst { it.trackSha256 == cleanSha && it.slotKey() == slot }
        val now = System.currentTimeMillis()

        if (existingIdx >= 0) {
            val existing = all[existingIdx]
            if (existing.value == validation.normalizedValue) {
                val updated = existing.copy(
                    verifiedAtMs = now,
                    confirmed = existing.confirmed || confirmed
                )
                all[existingIdx] = updated
                persistAllEntries(context, all)
                return IdentifierWriteOutcome(true, updated)
            }
            if (!allowOverwrite) {
                return IdentifierWriteOutcome(
                    applied = false,
                    entry = existing,
                    conflict = IdentifierConflict(
                        trackSha256 = cleanSha,
                        type = type,
                        existingValue = existing.value,
                        incomingValue = validation.normalizedValue,
                        existingProvenance = existing.provenance,
                        incomingProvenance = provenance,
                        description = "Conflict for ${type.label}: keeping '${existing.value}' (${existing.provenance.label}) over '${validation.normalizedValue}' (${provenance.label})."
                    )
                )
            }
            val archived = IdentifierHistoryItem(
                value = existing.value,
                provenance = existing.provenance,
                recordedAtMs = existing.verifiedAtMs,
                replacedAtMs = now
            )
            val replaced = StoredIdentifierEntry(
                trackSha256 = cleanSha,
                type = type,
                customKey = cleanCustomKey,
                value = validation.normalizedValue,
                provenance = provenance,
                verifiedAtMs = now,
                confirmed = confirmed,
                previousValues = (listOf(archived) + existing.previousValues).take(25)
            )
            all[existingIdx] = replaced
            persistAllEntries(context, all)
            return IdentifierWriteOutcome(true, replaced)
        }

        val created = StoredIdentifierEntry(
            trackSha256 = cleanSha,
            type = type,
            customKey = cleanCustomKey,
            value = validation.normalizedValue,
            provenance = provenance,
            verifiedAtMs = now,
            confirmed = confirmed
        )
        all.add(created)
        persistAllEntries(context, all)
        return IdentifierWriteOutcome(true, created)
    }

    @Synchronized
    fun getIdentifiersForTrack(context: Context, trackSha256: String): List<StoredIdentifierEntry> {
        val cleanSha = trackSha256.trim().lowercase()
        return loadAllEntries(context).filter { it.trackSha256 == cleanSha }
    }

    /**
     * Detects duplicate MusicBrainz Recording IDs / ISRCs assigned to different audio file hashes
     * (possible incorrect association check).
     */
    @Synchronized
    fun detectCrossTrackConflicts(context: Context): List<IdentifierConflict> {
        val all = loadAllEntries(context)
        val conflicts = mutableListOf<IdentifierConflict>()
        val uniqueTypes = setOf(
            MusicIdentifierType.MUSICBRAINZ_RECORDING_ID,
            MusicIdentifierType.ISRC
        )
        all.filter { it.type in uniqueTypes }
            .groupBy { it.type to it.value }
            .forEach { (key, entries) ->
                val distinctTracks = entries.map { it.trackSha256 }.distinct()
                if (distinctTracks.size > 1) {
                    val first = entries[0]
                    val second = entries.first { it.trackSha256 != first.trackSha256 }
                    conflicts.add(
                        IdentifierConflict(
                            trackSha256 = second.trackSha256,
                            type = key.first,
                            existingValue = first.value,
                            incomingValue = second.value,
                            existingProvenance = first.provenance,
                            incomingProvenance = second.provenance,
                            description = "${key.first.label} '${key.second}' is assigned to ${distinctTracks.size} distinct files."
                        )
                    )
                }
            }
        return conflicts
    }

    @Synchronized
    fun syncFromMetadataRecord(
        context: Context,
        trackSha256: String,
        record: AudioMetadataRecord,
        provenance: IdentifierProvenance
    ): List<IdentifierWriteOutcome> {
        val pairs = listOf(
            MusicIdentifierType.MUSICBRAINZ_RECORDING_ID to record.musicBrainzRecordingId,
            MusicIdentifierType.MUSICBRAINZ_RELEASE_ID to record.musicBrainzReleaseId,
            MusicIdentifierType.MUSICBRAINZ_RELEASE_GROUP_ID to record.musicBrainzReleaseGroupId,
            MusicIdentifierType.MUSICBRAINZ_ARTIST_ID to record.musicBrainzArtistId,
            MusicIdentifierType.MUSICBRAINZ_WORK_ID to record.musicBrainzWorkId,
            MusicIdentifierType.MUSICBRAINZ_LABEL_ID to record.musicBrainzLabelId,
            MusicIdentifierType.MUSICBRAINZ_TRACK_ID to record.musicBrainzTrackId,
            MusicIdentifierType.ACOUSTID to record.acoustId,
            MusicIdentifierType.ISRC to record.isrc,
            MusicIdentifierType.ISWC to record.iswc,
            MusicIdentifierType.UPC to record.upc,
            MusicIdentifierType.EAN to record.ean,
            MusicIdentifierType.MFTH_ID to record.mfthProfileId
        )
        return pairs.filter { it.second.isNotBlank() }.map { (type, value) ->
            setIdentifier(context, trackSha256, type, value, provenance, allowOverwrite = false)
        }
    }

    fun applyToMetadataRecord(record: AudioMetadataRecord, entries: List<StoredIdentifierEntry>): AudioMetadataRecord {
        var r = record
        entries.forEach { e ->
            r = when (e.type) {
                MusicIdentifierType.MUSICBRAINZ_RECORDING_ID -> r.copy(musicBrainzRecordingId = e.value)
                MusicIdentifierType.MUSICBRAINZ_RELEASE_ID -> r.copy(musicBrainzReleaseId = e.value)
                MusicIdentifierType.MUSICBRAINZ_RELEASE_GROUP_ID -> r.copy(musicBrainzReleaseGroupId = e.value)
                MusicIdentifierType.MUSICBRAINZ_ARTIST_ID -> r.copy(musicBrainzArtistId = e.value)
                MusicIdentifierType.MUSICBRAINZ_WORK_ID -> r.copy(musicBrainzWorkId = e.value)
                MusicIdentifierType.MUSICBRAINZ_LABEL_ID -> r.copy(musicBrainzLabelId = e.value)
                MusicIdentifierType.MUSICBRAINZ_TRACK_ID -> r.copy(musicBrainzTrackId = e.value)
                MusicIdentifierType.ACOUSTID -> r.copy(acoustId = e.value)
                MusicIdentifierType.ISRC -> r.copy(isrc = e.value)
                MusicIdentifierType.ISWC -> r.copy(iswc = e.value)
                MusicIdentifierType.UPC -> r.copy(upc = e.value)
                MusicIdentifierType.EAN -> r.copy(ean = e.value)
                MusicIdentifierType.MFTH_ID -> r.copy(mfthProfileId = e.value)
                MusicIdentifierType.CUSTOM -> r.copy(extraCustomTags = r.extraCustomTags + (e.customKey to e.value))
            }
        }
        return r
    }

    @Synchronized
    fun exportRegistryJson(context: Context): String {
        val all = loadAllEntries(context)
        return JSONObject().apply {
            put("schema", "uao_music_identifiers_v7")
            put("count", all.size)
            put("exportedAtMs", System.currentTimeMillis())
            put("identifiers", JSONArray().apply {
                all.forEach { put(it.toJsonObject()) }
            })
        }.toString(2)
    }

    @Synchronized
    fun loadAllEntries(context: Context): List<StoredIdentifierEntry> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { StoredIdentifierEntry.fromJsonObject(it)?.let(::add) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistAllEntries(context: Context, entries: List<StoredIdentifierEntry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJsonObject()) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putString(KEY_ENTRIES, arr.toString()) }
    }
}
