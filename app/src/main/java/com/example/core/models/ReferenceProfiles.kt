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
