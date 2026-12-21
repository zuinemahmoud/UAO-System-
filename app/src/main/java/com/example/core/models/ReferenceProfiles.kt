package com.example.core.models

/**
 * Independent, editable artist/studio profile template (Master Spec sections 1, 7 & 8).
 * UAO System stays universal: no artist, studio, label, or copyright is imposed by default.
 */
data class ArtistProfile(
    val id: Long = 0,
    val profileName: String = "",
    val artistName: String = "",
    val stageName: String = "",
    val legalName: String = "",
    val studio: String = "",
    val label: String = "",
    val copyright: String = "",
    val rightsOwner: String = "",
    val country: String = "",
    val city: String = "",
    val year: String = "",
    val primaryGenre: String = "",
    val secondaryGenres: String = "",
    val defaultAlbum: String = "",
    val composer: String = "",
    val producer: String = "",
    val masteringEngineer: String = "",
    val comment: String = "",
    val signature: String = "",
    val language: String = "fr",
    val defaultArtworkUri: String = "",
    val musicBrainzArtistId: String = "",
    val isDefault: Boolean = false,
    val isReferencePreset: Boolean = false
)

object ArtistProfileTemplates {

    /**
     * Neutral empty profile for any independent artist, studio, label, or listener.
     */
    fun universalBlank(): ArtistProfile = ArtistProfile(
        profileName = "Universal",
        isDefault = false,
        isReferencePreset = false
    )

    /**
     * Optional, editable MFTH Studio reference profile (Master Spec sections 1, 6, 8 & 11).
     * Never applied automatically unless explicitly selected by the user.
     */
    fun mfthStudioReference(): ArtistProfile = ArtistProfile(
        profileName = "MFTH Studio",
        artistName = "Mahmoud Zuine",
        stageName = "Mahmoud Zuine",
        studio = "MFTH Studio",
        signature = "MUSIC FROM THE HEART",
        country = "Morocco",
        comment = "MFTH Studio · MUSIC FROM THE HEART · Made in Morocco",
        language = "fr",
        isDefault = false,
        isReferencePreset = true
    )
}

/**
 * Preview snapshot before applying a profile to one audio file copy via QUICK TAG.
 */
data class QuickTagPreviewItem(
    val trackId: Long,
    val trackName: String,
    val existing: MetadataDraft,
    val draft: MetadataDraft,
    val fieldsToApply: List<String>,
    val fieldsPreserved: List<String>
)

object QuickTagPlanner {

    fun buildProfileComment(profile: ArtistProfile): String {
        val parts = mutableListOf<String>()
        if (profile.comment.isNotBlank()) {
            parts.add(profile.comment.trim())
        } else {
            val base = listOf(profile.studio, profile.signature, profile.country)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" · ")
            if (base.isNotEmpty()) parts.add(base)
        }
        val label = profile.label.trim()
        if (label.isNotEmpty() && parts.none { it.contains(label, ignoreCase = true) }) {
            parts.add("Label: $label")
        }
        val copyright = profile.copyright.trim()
        if (copyright.isNotEmpty() && parts.none { it.contains(copyright, ignoreCase = true) }) {
            parts.add(copyright)
        }
        val rightsOwner = profile.rightsOwner.trim()
        if (rightsOwner.isNotEmpty() && parts.none { it.contains(rightsOwner, ignoreCase = true) }) {
            parts.add("Rights: $rightsOwner")
        }
        return parts.joinToString(" · ")
    }

    fun planForTrack(
        trackId: Long,
        trackName: String,
        existing: MetadataDraft,
        profile: ArtistProfile,
        overwriteExisting: Boolean = false
    ): QuickTagPreviewItem {
        val applied = mutableListOf<String>()
        val preserved = mutableListOf<String>()

        fun merge(fieldLabel: String, current: String, incoming: String): String {
            val cleanIncoming = incoming.trim()
            if (cleanIncoming.isEmpty()) return current
            return if (overwriteExisting || current.isBlank()) {
                if (current != cleanIncoming) {
                    applied.add("$fieldLabel: $cleanIncoming")
                }
                cleanIncoming
            } else {
                preserved.add("$fieldLabel: $current")
                current
            }
        }

        val draft = MetadataDraft(
            title = existing.title,
            artist = merge("Artist", existing.artist, profile.artistName.ifBlank { profile.stageName }),
            album = merge("Album", existing.album, profile.defaultAlbum),
            genre = merge("Genre", existing.genre, profile.primaryGenre),
            year = merge("Year", existing.year, profile.year),
            trackNumber = existing.trackNumber,
            comment = merge("Comment", existing.comment, buildProfileComment(profile)),
            artworkUri = merge("Artwork", existing.artworkUri, profile.defaultArtworkUri)
        )

        return QuickTagPreviewItem(
            trackId = trackId,
            trackName = trackName,
            existing = existing,
            draft = draft,
            fieldsToApply = applied,
            fieldsPreserved = preserved
        )
    }
}

