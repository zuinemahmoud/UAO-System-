package com.example.core.library

import com.example.core.models.AudioTrackItem
import java.io.File

data class DuplicateGroup(
    val sha256: String,
    val tracks: List<AudioTrackItem>
)

data class TrackHealthIssue(
    val trackId: Long,
    val displayName: String,
    val severity: String, // "ERROR" or "WARNING"
    val reasons: List<String>
)

data class LibraryHealthSummary(
    val totalTracks: Int,
    val totalSizeBytes: Long,
    val duplicateGroups: List<DuplicateGroup>,
    val issueTracks: List<TrackHealthIssue>
)

/**
 * Pure local library scanner for Phase 2:
 * - Detects exact duplicate audio files via SHA-256 even when filenames differ
 * - Flags missing, 0-byte, truncated, or invalid-metadata tracks without touching originals
 */
object LibraryDiagnostics {

    fun findDuplicateGroups(tracks: List<AudioTrackItem>): List<DuplicateGroup> {
        return tracks
            .filter { it.sha256.isNotBlank() }
            .groupBy { it.sha256.lowercase() }
            .filterValues { it.size > 1 }
            .map { (hash, group) -> DuplicateGroup(sha256 = hash, tracks = group) }
    }

    fun inspectTrackHealth(track: AudioTrackItem): TrackHealthIssue? {
        val reasons = mutableListOf<String>()
        var hasError = false

        val file = File(track.filePath)
        if (!file.exists() || !file.isFile) {
            reasons.add("Fichier introuvable sur le stockage")
            hasError = true
        } else if (file.length() == 0L) {
            reasons.add("Fichier vide (0 octet)")
            hasError = true
        } else if (track.format.equals("WAV", ignoreCase = true) && file.length() <= 44L) {
            reasons.add("En-tête WAV incomplet ou tronqué")
            hasError = true
        }

        if (track.durationMs <= 0L) {
            reasons.add("Durée nulle ou non détectée")
            hasError = true
        }
        if (track.sampleRate <= 0) {
            reasons.add("Fréquence d'échantillonnage invalide")
            hasError = true
        }
        if (track.channels <= 0) {
            reasons.add("Nombre de canaux invalide")
            hasError = true
        }

        return if (reasons.isEmpty()) null else TrackHealthIssue(
            trackId = track.id,
            displayName = track.displayName,
            severity = if (hasError) "ERROR" else "WARNING",
            reasons = reasons
        )
    }

    fun scanLibrary(tracks: List<AudioTrackItem>): LibraryHealthSummary {
        val duplicates = findDuplicateGroups(tracks)
        val issues = tracks.mapNotNull(::inspectTrackHealth)
        val totalSize = tracks.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        return LibraryHealthSummary(
            totalTracks = tracks.size,
            totalSizeBytes = totalSize,
            duplicateGroups = duplicates,
            issueTracks = issues
        )
    }
}
