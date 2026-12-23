package com.example.core.intelligence

import com.example.core.metadata.AudioMetadataRecord
import com.example.core.models.AnalysisResult
import kotlin.math.abs

data class AlbumTrackInput(
    val trackId: String,
    val displayName: String,
    val analysis: AnalysisResult,
    val metadata: AudioMetadataRecord? = null,
    val hasArtwork: Boolean = false,
    val sha256: String = analysis.sha256,
    val compactFingerprint: String = ""
)

data class TrackHomogenizationSuggestion(
    val trackId: String,
    val displayName: String,
    val measuredLufs: Double,
    val suggestedGainTrimDb: Double,
    val note: String
)

data class AlbumCoherenceReport(
    val trackCount: Int,
    val meanLufs: Double,
    val loudnessSpreadLu: Double,
    val loudnessOutliers: List<String>,
    val dynamicSpreadCrestDb: Double,
    val tonalInconsistencies: List<String>,
    val duplicatePairs: List<String>,
    val tagInconsistencies: List<String>,
    val missingArtworkTracks: List<String>,
    val coherenceScore: Int,
    val homogenizationSuggestions: List<TrackHomogenizationSuggestion>,
    val summary: String,
    val artisticIntegrityNote: String = "Suggestions preserve relative dynamics between ballads, intros, and loud tracks — tracks are never flattened identically."
)

/**
 * V8 Album Intelligence Engine.
 * Evaluates collective loudness, spectral balance, dynamics, duplicates, tags, and cover artwork.
 */
object AlbumIntelligenceEngine {

    fun analyzeAlbum(tracks: List<AlbumTrackInput>): AlbumCoherenceReport {
        if (tracks.isEmpty()) {
            return AlbumCoherenceReport(
                trackCount = 0,
                meanLufs = 0.0,
                loudnessSpreadLu = 0.0,
                loudnessOutliers = emptyList(),
                dynamicSpreadCrestDb = 0.0,
                tonalInconsistencies = emptyList(),
                duplicatePairs = emptyList(),
                tagInconsistencies = emptyList(),
                missingArtworkTracks = emptyList(),
                coherenceScore = 0,
                homogenizationSuggestions = emptyList(),
                summary = "No tracks provided for album analysis."
            )
        }

        val lufsValues = tracks.map { it.analysis.lufsIntegrated }
        val meanLufs = lufsValues.average()
        val spreadLu = (lufsValues.maxOrNull() ?: 0.0) - (lufsValues.minOrNull() ?: 0.0)

        val outliers = tracks.filter { abs(it.analysis.lufsIntegrated - meanLufs) > 2.5 }
            .map { "${it.displayName} (${"%.1f".format(it.analysis.lufsIntegrated)} LUFS, Δ=${"%.1f".format(it.analysis.lufsIntegrated - meanLufs)} LU)" }

        val crests = tracks.map { it.analysis.crestFactorDb }
        val crestSpread = (crests.maxOrNull() ?: 0.0) - (crests.minOrNull() ?: 0.0)

        // Spectral consistency check (compare low-vs-high tilt across album)
        val tilts = tracks.map { t ->
            val b = t.analysis.spectrumBandsDb
            if (b.size >= 10) ((b[8] + b[9]) / 2.0) - ((b[0] + b[1]) / 2.0) else 0.0
        }
        val avgTilt = tilts.average()
        val tonalIssues = tracks.mapIndexedNotNull { idx, t ->
            val diff = tilts[idx] - avgTilt
            if (abs(diff) > 5.0) "${t.displayName} tonal tilt deviates by ${"%.1f".format(diff)} dB from album average" else null
        }

        // Exact & compact fingerprint duplicate detection
        val dupes = mutableListOf<String>()
        for (i in tracks.indices) {
            for (j in i + 1 until tracks.size) {
                val a = tracks[i]
                val b = tracks[j]
                if (a.sha256.isNotBlank() && a.sha256 == b.sha256) {
                    dupes.add("Exact SHA-256 duplicate: ${a.displayName} == ${b.displayName}")
                } else if (a.compactFingerprint.isNotBlank() && a.compactFingerprint == b.compactFingerprint) {
                    dupes.add("Similar acoustic signature: ${a.displayName} ~ ${b.displayName}")
                }
            }
        }

        // Tag consistency check
        val tagIssues = mutableListOf<String>()
        val albums = tracks.mapNotNull { it.metadata?.album?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
        val years = tracks.mapNotNull { it.metadata?.year?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
        val albumArtists = tracks.mapNotNull { it.metadata?.albumArtist?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
        if (albums.size > 1) tagIssues.add("Mixed album tags: ${albums.joinToString(" | ")}")
        if (years.size > 1) tagIssues.add("Mixed release years: ${years.joinToString(", ")}")
        if (albumArtists.size > 1) tagIssues.add("Mixed album artist tags: ${albumArtists.joinToString(" | ")}")
        val untaggedCount = tracks.count { it.metadata == null || it.metadata.title.isBlank() || it.metadata.artist.isBlank() }
        if (untaggedCount > 0) tagIssues.add("$untaggedCount track(s) missing core title/artist metadata")

        val missingArt = tracks.filter { !it.hasArtwork }.map { it.displayName }

        // Artistic non-uniform homogenization: pull only outliers halfway toward album mean, cap ±3.0 dB
        val suggestions = tracks.map { t ->
            val delta = meanLufs - t.analysis.lufsIntegrated
            val trim = if (abs(delta) <= 1.5) 0.0 else (delta * 0.65).coerceIn(-3.0, 3.0)
            TrackHomogenizationSuggestion(
                trackId = t.trackId,
                displayName = t.displayName,
                measuredLufs = t.analysis.lufsIntegrated,
                suggestedGainTrimDb = trim,
                note = when {
                    trim == 0.0 -> "Already cohesive within ±1.5 LU"
                    trim > 0.0 -> "Gentle +${"%.1f".format(trim)} dB lift suggested (preserves headroom)"
                    else -> "Gentle ${"%.1f".format(trim)} dB trim suggested (avoids loudness jump)"
                }
            )
        }

        val penalty = (outliers.size * 10) + (tonalIssues.size * 8) + (dupes.size * 15) +
            (tagIssues.size * 6) + (if (missingArt.isNotEmpty()) 5 else 0) +
            (if (spreadLu > 6.0) 15 else 0)
        val score = (100 - penalty).coerceIn(0, 100)

        val summary = "Album (${tracks.size} tracks): mean=${"%.1f".format(meanLufs)} LUFS, spread=${"%.1f".format(spreadLu)} LU, " +
            "outliers=${outliers.size}, dupes=${dupes.size}, tagIssues=${tagIssues.size}, score=$score/100."

        return AlbumCoherenceReport(
            trackCount = tracks.size,
            meanLufs = meanLufs,
            loudnessSpreadLu = spreadLu,
            loudnessOutliers = outliers,
            dynamicSpreadCrestDb = crestSpread,
            tonalInconsistencies = tonalIssues,
            duplicatePairs = dupes,
            tagInconsistencies = tagIssues,
            missingArtworkTracks = missingArt,
            coherenceScore = score,
            homogenizationSuggestions = suggestions,
            summary = summary
        )
    }
}
