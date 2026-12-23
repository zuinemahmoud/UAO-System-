package com.example.core.external

import com.example.core.analysis.FindingStatus
import com.example.core.mastering.CanonicalMasterRecord
import com.example.core.metadata.ArtworkValidationResult
import com.example.core.metadata.AudioMetadataRecord
import org.json.JSONArray
import org.json.JSONObject

enum class ReleaseReadinessStatus(val label: String) {
    READY_LOCAL_BUNDLE("Prêt en local (bundle vérifié — non publié en ligne)"),
    INCOMPLETE_REQUIREMENTS("Prérequis manquants pour sortie release"),
    SUBMITTED_REMOTE("Soumis au connecteur configuré")
}

data class ReleaseRequirementItem(
    val key: String,
    val label: String,
    val satisfied: Boolean,
    val badge: FindingStatus,
    val detail: String
)

data class ReleaseReadinessReport(
    val status: ReleaseReadinessStatus,
    val requirements: List<ReleaseRequirementItem>,
    val missingItems: List<String>,
    val summaryNote: String
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("status", status.name)
        put("status_label", status.label)
        put("summary_note", summaryNote)
        put("missing_items", JSONArray(missingItems))
        put("requirements", JSONArray().apply {
            requirements.forEach { r ->
                put(JSONObject().apply {
                    put("key", r.key)
                    put("label", r.label)
                    put("satisfied", r.satisfied)
                    put("badge", r.badge.badge)
                    put("detail", r.detail)
                })
            }
        })
    }
}

/**
 * Extensible contract for future DSP/distributor submission connectors.
 * Never simulates live publication: offline evaluation strictly checks local bundle completeness.
 */
interface ExtensiblePublisherConnector {
    val connectorId: String
    val displayName: String

    fun supportsFormat(format: String, sampleRate: Int, bitDepth: Int): Boolean

    suspend fun prepareReleaseBundle(
        canonicalMaster: CanonicalMasterRecord,
        metadata: AudioMetadataRecord,
        artwork: ArtworkValidationResult?
    ): ReleaseReadinessReport
}

object ReleaseReadinessEvaluator {

    fun evaluate(
        canonicalMaster: CanonicalMasterRecord?,
        metadata: AudioMetadataRecord,
        artwork: ArtworkValidationResult?,
        watermarkVerified: Boolean
    ): ReleaseReadinessReport {
        val items = mutableListOf<ReleaseRequirementItem>()

        val masterOk = canonicalMaster != null &&
            canonicalMaster.sampleRate == 48000 &&
            canonicalMaster.bitDepth == 24 &&
            canonicalMaster.masterFlacSha256.isNotBlank()
        items.add(
            ReleaseRequirementItem(
                key = "canonical_master",
                label = "Master canonique FLAC 24-bit / 48 kHz",
                satisfied = masterOk,
                badge = if (masterOk) FindingStatus.VERIFIE else FindingStatus.NON_DISPONIBLE,
                detail = if (canonicalMaster != null) {
                    "${canonicalMaster.bitDepth}b/${canonicalMaster.sampleRate}Hz (SHA=${canonicalMaster.masterFlacSha256.take(12)}…)"
                } else {
                    "Aucun master canonique généré"
                }
            )
        )

        val coreMetaOk = metadata.title.isNotBlank() && metadata.artist.isNotBlank()
        items.add(
            ReleaseRequirementItem(
                key = "core_metadata",
                label = "Métadonnées cœur (Titre + Artiste)",
                satisfied = coreMetaOk,
                badge = if (coreMetaOk) FindingStatus.VERIFIE else FindingStatus.DETECTE,
                detail = "Titre='${metadata.title}', Artiste='${metadata.artist}'"
            )
        )

        val codesPresent = metadata.isrc.isNotBlank() || metadata.musicBrainzRecordingId.isNotBlank()
        items.add(
            ReleaseRequirementItem(
                key = "identifiers",
                label = "Identifiants ISRC / MusicBrainz",
                satisfied = codesPresent,
                badge = if (codesPresent) FindingStatus.VERIFIE else FindingStatus.NON_DISPONIBLE,
                detail = "ISRC=${metadata.isrc.ifBlank { "-" }}, MBID=${metadata.musicBrainzRecordingId.ifBlank { "-" }}"
            )
        )

        val artOk = artwork != null && artwork.validImage && artwork.isSquare && artwork.meetsReleaseResolution
        items.add(
            ReleaseRequirementItem(
                key = "artwork",
                label = "Pochette carrée >= 1000x1000",
                satisfied = artOk,
                badge = artwork?.status ?: FindingStatus.NON_DISPONIBLE,
                detail = artwork?.notes ?: "Aucune pochette fournie"
            )
        )

        items.add(
            ReleaseRequirementItem(
                key = "watermark",
                label = "Protection Watermark vérifiée",
                satisfied = watermarkVerified,
                badge = if (watermarkVerified) FindingStatus.VERIFIE else FindingStatus.NON_TESTE,
                detail = if (watermarkVerified) "Signature vérifiée" else "Protection non appliquée ou non vérifiée"
            )
        )

        val missing = items.filterNot { it.satisfied }.map { it.label }
        val status = if (masterOk && coreMetaOk && artOk) {
            ReleaseReadinessStatus.READY_LOCAL_BUNDLE
        } else {
            ReleaseReadinessStatus.INCOMPLETE_REQUIREMENTS
        }

        val summary = if (status == ReleaseReadinessStatus.READY_LOCAL_BUNDLE) {
            "Bundle local conforme (FLAC 24b/48kHz + métadonnées + artwork vérifié). Aucune publication distante exécutée."
        } else {
            "Préparation release incomplète: ${missing.joinToString(", ")}."
        }

        return ReleaseReadinessReport(
            status = status,
            requirements = items,
            missingItems = missing,
            summaryNote = summary
        )
    }
}
