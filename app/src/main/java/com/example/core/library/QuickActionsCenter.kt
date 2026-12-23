package com.example.core.library

import android.content.Context
import androidx.core.content.edit
import com.example.core.intelligence.AudioIntelligenceReport
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import org.json.JSONArray
import org.json.JSONObject

data class QuickActionSpec(
    val id: String,
    val title: String,
    val category: String,
    val targetModule: ModuleType,
    val compatibleFormats: String,
    val prerequisites: String,
    val supportsBatch: Boolean,
    val requiresConfirmation: Boolean,
    val description: String
)

data class AiQuickActionRecommendation(
    val actionId: String,
    val title: String,
    val reason: String,
    val requiresConfirmation: Boolean,
    val basedOnNumericMetricsOnly: Boolean = true
)

data class QuickActionHistoryEntry(
    val actionId: String,
    val title: String,
    val trackName: String,
    val timestampMs: Long
)

/**
 * V9 Quick Actions Center Registry & Contextual AI Recommender.
 * Every action maps strictly to an existing real UAO module/engine — zero decorative placeholders.
 */
object QuickActionsCenter {

    private const val PREFS = "uao_v9_quick_actions"
    private const val KEY_FAVORITES = "favorite_actions_json"
    private const val KEY_HISTORY = "action_history_json"

    val allActions: List<QuickActionSpec> = listOf(
        QuickActionSpec("analyze", "Analyze", "Core", ModuleType.ANALYZE, "All supported", "None (offline)", true, false, "BS.1770-4 LUFS, True Peak, LRA, FFT spectrum & phase"),
        QuickActionSpec("compare", "Compare A/B", "Core", ModuleType.COMPARE, "All supported", "2+ tracks", false, false, "Loudness-matched A/B/C comparison & delta metrics"),
        QuickActionSpec("ai_assistant", "AI Assistant", "AI", ModuleType.AI_CREATIVE, "Text / Metrics", "Opt-in AI / Key or Firebase", false, false, "Multi-turn assistant, scripts & lyrics"),
        QuickActionSpec("mastering", "Mastering V9", "DSP", ModuleType.MASTER, "WAV, FLAC, MP3, M4A, OGG", "None (creates copy)", true, true, "Adaptive LUFS/TP mastering preserving original"),
        QuickActionSpec("clean_restore", "Clean / Restore", "DSP", ModuleType.CLEANING, "WAV, FLAC, MP3, M4A, OGG", "None (creates copy)", true, true, "DC fix, HPF, de-hum, de-clip, click repair & gate"),
        QuickActionSpec("convert", "Convert / Export", "Export", ModuleType.EXPORT, "WAV/FLAC/MP3/Opus/AAC", "MediaCodec for AAC", true, true, "Verified transcode with bit-depth & TPDF dither"),
        QuickActionSpec("fingerprint", "Fingerprint", "Identity", ModuleType.FINGERPRINT, "All supported", "None (offline)", true, false, "SHA-256 + FFT constellation signature"),
        QuickActionSpec("chromaprint", "Chromaprint FP1", "Identity", ModuleType.FINGERPRINT, "All supported", "None (pure-Kotlin offline)", true, false, "FP1 chroma/Haar fingerprint & duplicate check"),
        QuickActionSpec("watermark", "Watermark", "Identity", ModuleType.WATERMARK, "WAV, FLAC (copy)", "Keystore HMAC secret", false, true, "16.2 kHz BPSK embed/detect & overwrite guard"),
        QuickActionSpec("metadata", "Metadata Editor", "Identity", ModuleType.METADATA, "FLAC, MP3, WAV, OGG, M4A*", "Sidecar for M4A/APE", true, true, "Multi-container tag edit with unknown-tag preservation"),
        QuickActionSpec("cover_editor", "Cover Editor", "Media", ModuleType.COVER_STUDIO, "Images + Audio", "Photo Picker", false, false, "Crop, typography overlay & PNG artwork export"),
        QuickActionSpec("track_identify", "Track Identification", "Identity", ModuleType.METADATA, "All supported", "Consent + network", false, false, "MusicBrainz WS/2 & AcoustID v2 lookup"),
        QuickActionSpec("duplicate_scan", "Duplicate Detection", "Identity", ModuleType.FINGERPRINT, "Library tracks", "2+ tracks", true, false, "Exact SHA-256 & acoustic similarity scan"),
        QuickActionSpec("generate_report", "Generate Report", "Reports", ModuleType.REPORTS, "All analyzed", "Analysis run", false, false, "JSON, TXT & multi-page PDF dossier"),
        QuickActionSpec("batch_queue", "Batch Processing", "Workflow", ModuleType.BATCH, "All supported", "1+ tracks", true, true, "Sequential low-RAM queue with isolated errors"),
        QuickActionSpec("midi_extract", "Audio-to-MIDI", "Creative", ModuleType.MIDI_STUDIO, "WAV, FLAC, MP3, M4A", "Bundled Basic Pitch LiteRT", false, true, "Polyphonic transcription & piano roll"),
        QuickActionSpec("vocal_stems", "Vocal & 4-Stem DSP", "Creative", ModuleType.VOCAL_STUDIO, "WAV, FLAC, MP3, M4A", "Offline DSP (low RAM)", false, true, "HPSS/Mid-Side stem split & vocal chain")
    )

    fun isCompatible(spec: QuickActionSpec, track: AudioTrackItem?): Boolean {
        if (track == null) return true
        return when (spec.id) {
            "watermark" -> track.format.lowercase() in setOf("wav", "flac") || track.filePath.endsWith(".wav", true)
            else -> true
        }
    }

    fun recommendActionsForTrack(
        track: AudioTrackItem,
        intelligence: AudioIntelligenceReport?
    ): List<AiQuickActionRecommendation> {
        if (intelligence == null) {
            return listOf(
                AiQuickActionRecommendation(
                    actionId = "analyze",
                    title = "Analyze First",
                    reason = "No full DSP telemetry available yet for ${track.displayName}. Run Analyze to collect LUFS, True Peak, spectrum & phase.",
                    requiresConfirmation = false
                ),
                AiQuickActionRecommendation(
                    actionId = "fingerprint",
                    title = "Fingerprint & Duplicate Check",
                    reason = "Generate offline SHA-256 + Chromaprint-FP1 signature to protect track identity.",
                    requiresConfirmation = false
                )
            )
        }

        val recs = mutableListOf<AiQuickActionRecommendation>()
        val codes = intelligence.anomalies.map { it.code }.toSet()
        if ("CLIPPING_OR_TP_OVERSHOOT" in codes || "DC_OFFSET" in codes || "ELEVATED_NOISE_FLOOR" in codes) {
            recs.add(
                AiQuickActionRecommendation(
                    actionId = "clean_restore",
                    title = "Clean / Restore",
                    reason = "Numeric telemetry detected clipping/DC/noise anomalies. Create a restored non-destructive copy.",
                    requiresConfirmation = true
                )
            )
        }
        if ("LOW_LOUDNESS" in codes || "EXCESS_BASS" in codes || "HARSH_HIGHS" in codes || "PHASE_PROBLEM" in codes) {
            recs.add(
                AiQuickActionRecommendation(
                    actionId = "mastering",
                    title = "Mastering V9",
                    reason = "Measured loudness/tonal/phase targets can be improved safely (original preserved).",
                    requiresConfirmation = true
                )
            )
        }
        if (recs.isEmpty()) {
            recs.add(
                AiQuickActionRecommendation(
                    actionId = "generate_report",
                    title = "Export Audit Report",
                    reason = "Signal metrics appear balanced (score ${intelligence.overallHealthScore}/100); preserve audio and save report.",
                    requiresConfirmation = false
                )
            )
        }
        return recs
    }

    fun loadFavoriteIds(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FAVORITES, null)
            ?: return setOf("analyze", "mastering", "fingerprint", "metadata")
        return try {
            val arr = JSONArray(raw)
            buildSet { for (i in 0 until arr.length()) add(arr.getString(i)) }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun toggleFavorite(context: Context, actionId: String): Set<String> {
        val cur = loadFavoriteIds(context).toMutableSet()
        if (!cur.add(actionId)) cur.remove(actionId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_FAVORITES, JSONArray(cur.toList()).toString())
        }
        return cur
    }

    fun recordUsage(context: Context, spec: QuickActionSpec, trackName: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = try { JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val next = JSONArray().put(
            JSONObject()
                .put("actionId", spec.id)
                .put("title", spec.title)
                .put("trackName", trackName)
                .put("timestampMs", System.currentTimeMillis())
        )
        for (i in 0 until minOf(arr.length(), 49)) next.put(arr.get(i))
        prefs.edit { putString(KEY_HISTORY, next.toString()) }
    }

    fun loadHistory(context: Context): List<QuickActionHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(QuickActionHistoryEntry(o.optString("actionId"), o.optString("title"), o.optString("trackName"), o.optLong("timestampMs")))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
