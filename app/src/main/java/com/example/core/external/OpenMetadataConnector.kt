package com.example.core.external

import android.content.Context
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.metadata.MetadataDiffEntry

data class ExternalTrackMatch(
    val sourceConnectorId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val year: String = "",
    val trackNumber: String = "",
    val publisherOrLabel: String = "",
    val isrc: String = "",
    val iswc: String = "",
    val upc: String = "",
    val acoustId: String = "",
    val musicBrainzRecordingId: String = "",
    val musicBrainzReleaseId: String = "",
    val musicBrainzReleaseGroupId: String = "",
    val musicBrainzArtistId: String = "",
    val musicBrainzWorkId: String = "",
    val musicBrainzLabelId: String = "",
    val confidence: Double = 0.0
)

data class SafeMergePlan(
    val proposedRecord: AudioMetadataRecord,
    val diffs: List<MetadataDiffEntry>,
    val skippedConfirmedFields: List<String>
)

/**
 * Extensible connector contract for external music & metadata databases
 * (MusicBrainz, AcoustID, Discogs, Apple Music, Spotify, Custom APIs).
 */
interface OpenMetadataConnector {
    val connectorId: String
    val displayName: String
    val requiresApiKey: Boolean

    suspend fun searchByMetadata(
        context: Context,
        title: String,
        artist: String,
        album: String = ""
    ): Result<List<ExternalTrackMatch>>

    suspend fun lookupByExternalId(
        context: Context,
        idType: String,
        idValue: String
    ): Result<ExternalTrackMatch?>
}

/**
 * Non-destructive metadata merge helper: never overwrites confirmed local fields unless explicitly requested.
 */
object MetadataMergePlanner {

    fun planSafeMerge(
        local: AudioMetadataRecord,
        external: ExternalTrackMatch,
        overwriteConfirmedLocalFields: Boolean = false
    ): SafeMergePlan {
        val diffs = mutableListOf<MetadataDiffEntry>()
        val skipped = mutableListOf<String>()

        fun choose(field: String, cur: String, incoming: String): String {
            val inc = incoming.trim()
            if (inc.isEmpty()) return cur
            val c = cur.trim()
            if (c.isEmpty()) {
                diffs.add(MetadataDiffEntry(field, "", inc))
                return inc
            }
            if (c == inc) return cur
            return if (overwriteConfirmedLocalFields) {
                diffs.add(MetadataDiffEntry(field, c, inc))
                inc
            } else {
                skipped.add(field)
                cur
            }
        }

        val merged = local.copy(
            title = choose("title", local.title, external.title),
            artist = choose("artist", local.artist, external.artist),
            album = choose("album", local.album, external.album),
            year = choose("year", local.year, external.year),
            trackNumber = choose("trackNumber", local.trackNumber, external.trackNumber),
            publisherOrLabel = choose("publisherOrLabel", local.publisherOrLabel, external.publisherOrLabel),
            isrc = choose("isrc", local.isrc, external.isrc),
            iswc = choose("iswc", local.iswc, external.iswc),
            upc = choose("upc", local.upc, external.upc),
            acoustId = choose("acoustId", local.acoustId, external.acoustId),
            musicBrainzRecordingId = choose("musicBrainzRecordingId", local.musicBrainzRecordingId, external.musicBrainzRecordingId),
            musicBrainzReleaseId = choose("musicBrainzReleaseId", local.musicBrainzReleaseId, external.musicBrainzReleaseId),
            musicBrainzReleaseGroupId = choose("musicBrainzReleaseGroupId", local.musicBrainzReleaseGroupId, external.musicBrainzReleaseGroupId),
            musicBrainzArtistId = choose("musicBrainzArtistId", local.musicBrainzArtistId, external.musicBrainzArtistId),
            musicBrainzWorkId = choose("musicBrainzWorkId", local.musicBrainzWorkId, external.musicBrainzWorkId),
            musicBrainzLabelId = choose("musicBrainzLabelId", local.musicBrainzLabelId, external.musicBrainzLabelId)
        )
        return SafeMergePlan(merged, diffs, skipped)
    }
}
