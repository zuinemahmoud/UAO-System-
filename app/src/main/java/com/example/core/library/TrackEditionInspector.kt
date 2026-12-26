package com.example.core.library

import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.data.db.OperationReportEntity
import java.util.Locale

enum class TrackEditBadge(
    val shortLabel: String,
    val fullLabel: String
) {
    CLEANED("Clean", "Nettoyé"),
    MASTERED("Master", "Masterisé V9"),
    MFTH("MFTH", "MFTH Ref"),
    ENHANCED("Enhance", "Sublimé"),
    TAGGED("Tags", "Tags édités"),
    WATERMARKED("Mark", "Watermark"),
    EXPORTED("Export", "Converti / Exporté"),
    FINGERPRINTED("FP", "Empreinte Chromaprint"),
    VERIFIED("Vérifié", "Vérifié SHA-256 / Export")
}

data class TrackEditionInfo(
    val isOutput: Boolean,
    val isOriginal: Boolean,
    val badges: Set<TrackEditBadge>,
    val parentTrackName: String?,
    val effectiveArtist: String,
    val effectiveAlbum: String,
    val effectiveGenre: String,
    val hasTags: Boolean,
    val inheritedTagsFromParent: Boolean,
    val lastEditSummary: String?,
    val lastEditTimestamp: Long?,
    val editHistoryCount: Int,
    val historyEntries: List<String> = emptyList()
)

/**
 * Inspects library tracks together with [OperationReportEntity] history to surface:
 * - Original vs Output lineage icon/state
 * - Applied processing icons (Clean, Master, MFTH, Enhance, Tags, Watermark, Export)
 * - Existing / inherited metadata tags & latest edit metrics summary
 */
object TrackEditionInspector {

    fun inspectAll(
        tracks: List<AudioTrackItem>,
        reports: List<OperationReportEntity>
    ): Map<Long, TrackEditionInfo> {
        val byId = tracks.associateBy { it.id }
        val reportsByOutputPath = reports
            .filter { it.outputPath.isNotBlank() && it.status.equals("SUCCESS", ignoreCase = true) }
            .groupBy { it.outputPath }
        val reportsByInputPath = reports
            .filter { it.inputPath.isNotBlank() && it.status.equals("SUCCESS", ignoreCase = true) }
            .groupBy { it.inputPath }

        return tracks.associate { track ->
            track.id to inspectSingle(
                track = track,
                parent = track.parentTrackId?.let { byId[it] },
                outputReports = reportsByOutputPath[track.filePath].orEmpty(),
                inputReports = reportsByInputPath[track.filePath].orEmpty()
            )
        }
    }

    fun inspectSingle(
        track: AudioTrackItem,
        parent: AudioTrackItem?,
        outputReports: List<OperationReportEntity>,
        inputReports: List<OperationReportEntity>
    ): TrackEditionInfo {
        val isOutput = track.isProcessed || track.folderCategory.equals("OUTPUT", ignoreCase = true)
        val badges = linkedSetOf<TrackEditBadge>()

        val nameLower = track.displayName.lowercase(Locale.ROOT)
        if ("_clean" in nameLower || "_restore" in nameLower) badges += TrackEditBadge.CLEANED
        if ("_mfth" in nameLower) {
            badges += TrackEditBadge.MFTH
            badges += TrackEditBadge.MASTERED
        } else if ("_master" in nameLower || "_hybrid_master" in nameLower || "_uaov9" in nameLower) {
            badges += TrackEditBadge.MASTERED
        }
        if ("_enhanced" in nameLower || "_enhance" in nameLower) badges += TrackEditBadge.ENHANCED
        if ("_tagged" in nameLower || "_meta" in nameLower) badges += TrackEditBadge.TAGGED
        if ("_wm" in nameLower || "_watermark" in nameLower) badges += TrackEditBadge.WATERMARKED
        if (isOutput && track.format.lowercase(Locale.ROOT) in setOf("flac", "mp3", "opus", "ogg", "m4a", "aac")) {
            badges += TrackEditBadge.EXPORTED
        }

        // Only count outputReports for badges on output tracks, plus direct reports on output files
        outputReports.forEach { rep ->
            val sumLower = rep.summary.lowercase(Locale.ROOT)
            val paramLower = rep.parametersJson.lowercase(Locale.ROOT)
            when (rep.moduleId) {
                ModuleType.CLEANING.id -> badges += TrackEditBadge.CLEANED
                ModuleType.MASTER.id -> {
                    if ("mfth" in sumLower || "mfth" in paramLower) badges += TrackEditBadge.MFTH
                    badges += TrackEditBadge.MASTERED
                }
                ModuleType.ENHANCE.id -> badges += TrackEditBadge.ENHANCED
                ModuleType.METADATA.id -> badges += TrackEditBadge.TAGGED
                ModuleType.WATERMARK.id -> badges += TrackEditBadge.WATERMARKED
                ModuleType.EXPORT.id -> badges += TrackEditBadge.EXPORTED
                ModuleType.BATCH.id -> {
                    if ("clean" in sumLower || "clean" in paramLower) badges += TrackEditBadge.CLEANED
                    if ("enhance" in sumLower || "enhance" in paramLower) badges += TrackEditBadge.ENHANCED
                    if ("mfth" in sumLower || "\"mfthprotectedchain\":true" in paramLower) {
                        badges += TrackEditBadge.MFTH
                        badges += TrackEditBadge.MASTERED
                    } else if ("master" in sumLower) {
                        badges += TrackEditBadge.MASTERED
                    }
                    if ("watermark" in sumLower) badges += TrackEditBadge.WATERMARKED
                    if ("export" in sumLower) badges += TrackEditBadge.EXPORTED
                }
            }
        }

        // Surface real fingerprint reports on either input or output files
        val combinedReports = (outputReports + inputReports)
            .distinctBy { it.id.takeIf { id -> id > 0L } ?: (it.timestamp + it.moduleId.hashCode()) }
            .sortedByDescending { it.timestamp }
        if (combinedReports.any { it.moduleId == ModuleType.FINGERPRINT.id }) {
            badges += TrackEditBadge.FINGERPRINTED
        }
        val hasVerifiedOutput = outputReports.any { rep ->
            val sumLower = rep.summary.lowercase(Locale.ROOT)
            "sha" in sumLower || "vérif" in sumLower || "verif" in sumLower || "audit" in sumLower ||
                rep.moduleId in setOf(ModuleType.MASTER.id, ModuleType.EXPORT.id, ModuleType.CLEANING.id, ModuleType.ENHANCE.id)
        }
        if (isOutput && track.sha256.isNotBlank() && hasVerifiedOutput) {
            badges += TrackEditBadge.VERIFIED
        }

        val effectiveArtist = track.artist.ifBlank { parent?.artist.orEmpty() }
        val effectiveAlbum = track.album.ifBlank { parent?.album.orEmpty() }
        val effectiveGenre = track.genre.ifBlank { parent?.genre.orEmpty() }
        val inheritedFromParent = (track.artist.isBlank() && parent?.artist?.isNotBlank() == true) ||
            (track.album.isBlank() && parent?.album?.isNotBlank() == true) ||
            (track.genre.isBlank() && parent?.genre?.isNotBlank() == true)

        val latestOutputReport = outputReports.maxByOrNull { it.timestamp }
        val latestInputReport = inputReports.maxByOrNull { it.timestamp }
        val relevantReport = latestOutputReport ?: latestInputReport

        val resolvedParentName = parent?.displayName
            ?: latestOutputReport?.inputName?.takeIf { it.isNotBlank() }

        val historyEntries = combinedReports
            .take(6)
            .map { rep ->
                val modLabel = rep.moduleTitle.ifBlank { rep.moduleId.uppercase(Locale.ROOT) }
                val summary = rep.summary.ifBlank { "Opération réussie" }
                "$modLabel · $summary"
            }

        return TrackEditionInfo(
            isOutput = isOutput,
            isOriginal = !isOutput,
            badges = badges,
            parentTrackName = resolvedParentName,
            effectiveArtist = effectiveArtist,
            effectiveAlbum = effectiveAlbum,
            effectiveGenre = effectiveGenre,
            hasTags = effectiveArtist.isNotBlank() || effectiveAlbum.isNotBlank() || effectiveGenre.isNotBlank(),
            inheritedTagsFromParent = inheritedFromParent,
            lastEditSummary = relevantReport?.summary?.takeIf { it.isNotBlank() },
            lastEditTimestamp = relevantReport?.timestamp,
            editHistoryCount = combinedReports.size,
            historyEntries = historyEntries
        )
    }
}
