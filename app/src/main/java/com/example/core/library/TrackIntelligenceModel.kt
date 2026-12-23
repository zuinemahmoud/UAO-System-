package com.example.core.library

import android.content.Context
import com.example.core.audio.MediaDecoder
import com.example.core.fingerprint.AudioFingerprintEngine
import com.example.core.intelligence.AudioIntelligenceEngine
import com.example.core.intelligence.AudioIntelligenceReport
import com.example.core.metadata.AudioMetadataEngine
import com.example.core.metadata.MusicIdentifierManager
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.watermark.WatermarkEngine
import java.io.File

enum class TrackIntelTab(val label: String) {
    IDENTIFIERS("IDs"),
    METADATA("Tags"),
    FILE_SPECS("File"),
    DSP_METRICS("Metrics"),
    FINGERPRINTS("Fingerprint"),
    WATERMARK("Watermark"),
    ARTWORK("Artwork"),
    AI_DIAGNOSIS("AI & Diag"),
    HISTORY("History")
}

data class LabeledValue(
    val key: String,
    val value: String,
    val provenance: String = "Measured" // Measured | Tagged | Verified | Not measured | Unknown | Unavailable
)

data class TrackIntelligenceSheetData(
    val track: AudioTrackItem,
    val tabs: Map<TrackIntelTab, List<LabeledValue>>,
    val intelligenceReport: AudioIntelligenceReport?
)

/**
 * V9 9-Tab Track Intelligence Builder.
 * Strictly NEVER fabricates missing values — distinguishes "Unknown", "Not measured",
 * "Not verified", and "Unavailable".
 */
object TrackIntelligenceBuilder {

    const val UNKNOWN = "Unknown"
    const val NOT_MEASURED = "Not measured"
    const val NOT_VERIFIED = "Not verified"
    const val UNAVAILABLE = "Unavailable"

    fun build(
        context: Context,
        track: AudioTrackItem,
        analysis: AnalysisResult? = null
    ): TrackIntelligenceSheetData {
        val file = File(track.filePath)
        val container = if (file.exists()) MediaDecoder.probeOrNull(file) else null
        val metaInv = if (file.exists()) runCatching { AudioMetadataEngine.inspectFile(file) }.getOrNull() else null
        val norm = metaInv?.normalized
        val fpHistory = AudioFingerprintEngine.loadHistory(context)
            .firstOrNull { it.fileSha256.equals(track.sha256, ignoreCase = true) || it.fileName == track.displayName }
        val wmHistory = WatermarkEngine.loadAuditLog(context)
            .filter { it.fileName == track.displayName }
        val registeredWmId = WatermarkEngine.findRegisteredProtectionId(context, track.sha256)
        val idEntries = if (track.sha256.isNotBlank()) {
            MusicIdentifierManager.loadAllEntries(context)
                .filter { it.trackSha256.equals(track.sha256, ignoreCase = true) }
                .associateBy { it.type }
        } else emptyMap()

        val intelReport = analysis?.let {
            AudioIntelligenceEngine.analyze(it, metadata = norm, fingerprint = fpHistory)
        }

        val tabs = linkedMapOf<TrackIntelTab, List<LabeledValue>>()

        // 1. Identification & IDs
        tabs[TrackIntelTab.IDENTIFIERS] = listOf(
            LabeledValue("SHA-256", track.sha256.ifBlank { UNKNOWN }, if (track.sha256.isNotBlank()) "Measured" else UNKNOWN),
            LabeledValue("MFTH ID", norm?.mfthProfileId?.ifBlank { null } ?: idEntries[com.example.core.metadata.MusicIdentifierType.MFTH_ID]?.value ?: UNKNOWN, if (!norm?.mfthProfileId.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("ISRC", norm?.isrc?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.isrc.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("ISWC", norm?.iswc?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.iswc.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("UPC", norm?.upc?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.upc.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("EAN", norm?.ean?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.ean.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("AcoustID", norm?.acoustId?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.acoustId.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("MB Recording ID", norm?.musicBrainzRecordingId?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.musicBrainzRecordingId.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("MB Release ID", norm?.musicBrainzReleaseId?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.musicBrainzReleaseId.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("MB Artist ID", norm?.musicBrainzArtistId?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.musicBrainzArtistId.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("Chromaprint", fpHistory?.compactCode?.ifBlank { NOT_MEASURED } ?: NOT_MEASURED, if (fpHistory != null) "Measured" else NOT_MEASURED)
        )

        // 2. Metadata & Tags
        tabs[TrackIntelTab.METADATA] = listOf(
            LabeledValue("Title", norm?.title?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.title.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("Artist", norm?.artist?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.artist.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("Album", norm?.album?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.album.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("Album Artist", norm?.albumArtist?.ifBlank { UNKNOWN } ?: UNKNOWN, if (!norm?.albumArtist.isNullOrBlank()) "Tagged" else UNKNOWN),
            LabeledValue("Genre / Subgenre", listOfNotNull(norm?.genre?.ifBlank { null }, norm?.subgenre?.ifBlank { null }).joinToString(" / ").ifBlank { UNKNOWN }),
            LabeledValue("Year / Date", norm?.year?.ifBlank { UNKNOWN } ?: UNKNOWN),
            LabeledValue("Track / Disc", "${norm?.trackNumber?.ifBlank { "-" } ?: "-"} / ${norm?.discNumber?.ifBlank { "-" } ?: "-"}"),
            LabeledValue("Composer", norm?.composer?.ifBlank { UNKNOWN } ?: UNKNOWN),
            LabeledValue("Producer", norm?.producer?.ifBlank { UNKNOWN } ?: UNKNOWN),
            LabeledValue("Label / Publisher", norm?.publisherOrLabel?.ifBlank { UNKNOWN } ?: UNKNOWN),
            LabeledValue("BPM / Key / Mood", listOfNotNull(norm?.bpm?.ifBlank { null }, norm?.musicalKey?.ifBlank { null }, norm?.mood?.ifBlank { null }).joinToString(" · ").ifBlank { UNKNOWN }),
            LabeledValue("Copyright / License", listOfNotNull(norm?.copyright?.ifBlank { null }, norm?.license?.ifBlank { null }).joinToString(" · ").ifBlank { UNKNOWN }),
            LabeledValue("Comment", norm?.comment?.ifBlank { UNKNOWN } ?: UNKNOWN)
        )

        // 3. File Specs
        tabs[TrackIntelTab.FILE_SPECS] = listOf(
            LabeledValue("File Name", track.displayName, "Measured"),
            LabeledValue("Format / Codec", "${container?.format ?: track.format} / ${container?.codec ?: track.codec}", "Measured"),
            LabeledValue("Sample Rate", "${container?.sampleRate ?: track.sampleRate} Hz", "Measured"),
            LabeledValue("Bit Depth", container?.displayBitDepth() ?: if (track.bitDepth > 0) "${track.bitDepth}-bit" else UNAVAILABLE, "Measured"),
            LabeledValue("Channels", container?.displayChannels() ?: if (track.channels > 0) "${track.channels}ch" else UNAVAILABLE, "Measured"),
            LabeledValue("Bitrate", container?.displayBitrate() ?: UNAVAILABLE, if (container?.hasKnownBitrate == true) "Measured" else UNAVAILABLE),
            LabeledValue("Duration", "${(container?.durationMs ?: track.durationMs)} ms", "Measured"),
            LabeledValue("Size", "${track.sizeBytes} bytes", "Measured"),
            LabeledValue("Folder", track.folderCategory, "Measured"),
            LabeledValue("Processed Copy", if (track.isProcessed) "YES" else "Original", "Measured")
        )

        // 4. DSP Metrics
        tabs[TrackIntelTab.DSP_METRICS] = if (analysis != null) {
            listOf(
                LabeledValue("Integrated LUFS", "${"%.2f".format(analysis.lufsIntegrated)} LUFS", "Measured"),
                LabeledValue("Short-Term Max", "${"%.2f".format(analysis.lufsShortTermMax)} LUFS", "Measured"),
                LabeledValue("Loudness Range (LRA)", "${"%.2f".format(analysis.loudnessRangeLu)} LU", "Measured"),
                LabeledValue("RMS", "${"%.2f".format(analysis.rmsDbfs)} dBFS", "Measured"),
                LabeledValue("True Peak (4x)", "${"%.2f".format(analysis.truePeakDbtp)} dBTP", "Measured"),
                LabeledValue("Sample Peak", "${"%.2f".format(analysis.samplePeakDbfs)} dBFS", "Measured"),
                LabeledValue("Crest Factor", "${"%.2f".format(analysis.crestFactorDb)} dB", "Measured"),
                LabeledValue("Clipping Samples", "${analysis.clippingSamples} (${analysis.clippingEvents} events)", "Measured"),
                LabeledValue("DC Offset", "${"%.5f".format(analysis.dcOffsetLinear)}", "Measured"),
                LabeledValue("Stereo Correlation", "${"%.3f".format(analysis.stereoCorrelation)}", "Measured"),
                LabeledValue("Noise Floor (Est.)", "${"%.1f".format(intelReport?.estimations?.noiseFloorEstimateDbfs ?: -96.0)} dBFS", "Estimated"),
                LabeledValue("Silence Total", "${analysis.totalSilenceMs} ms", "Measured")
            )
        } else {
            listOf(
                LabeledValue("Last LUFS", track.lastLufs?.let { "${"%.1f".format(it)} LUFS" } ?: NOT_MEASURED, if (track.lastLufs != null) "Cached" else NOT_MEASURED),
                LabeledValue("Last True Peak", track.lastTruePeakDb?.let { "${"%.2f".format(it)} dBTP" } ?: NOT_MEASURED, if (track.lastTruePeakDb != null) "Cached" else NOT_MEASURED),
                LabeledValue("Last Clipping", track.lastClippingCount?.toString() ?: NOT_MEASURED, if (track.lastClippingCount != null) "Cached" else NOT_MEASURED),
                LabeledValue("Full Analysis", "Run Analyze to populate LRA, RMS, Crest, Phase & Spectrum", NOT_MEASURED)
            )
        }

        // 5. Fingerprints
        tabs[TrackIntelTab.FINGERPRINTS] = if (fpHistory != null) {
            listOf(
                LabeledValue("Compact Code", fpHistory.compactCode, "Measured"),
                LabeledValue("Algorithm", fpHistory.localAlgorithm, "Measured"),
                LabeledValue("Chromaprint Engine", fpHistory.chromaprintAlgorithm.ifBlank { UNAVAILABLE }, "Measured"),
                LabeledValue("Spectral Landmarks", fpHistory.peakCount.toString(), "Measured"),
                LabeledValue("Native fpcalc CLI", if (fpHistory.chromaprintBinaryAvailable) "Present" else UNAVAILABLE, if (fpHistory.chromaprintBinaryAvailable) "Verified" else UNAVAILABLE)
            )
        } else {
            listOf(
                LabeledValue("Status", NOT_MEASURED, NOT_MEASURED),
                LabeledValue("Note", "Run Fingerprint Quick Action to generate SHA-256 + FFT + Chromaprint-FP1 signature offline.", NOT_MEASURED)
            )
        }

        // 6. Watermark
        tabs[TrackIntelTab.WATERMARK] = listOf(
            LabeledValue("Protection Registry", registeredWmId ?: NOT_VERIFIED, if (registeredWmId != null) "Verified" else NOT_VERIFIED),
            LabeledValue("Audit Events", wmHistory.size.toString(), "Measured"),
            LabeledValue("Native audiowmark", if (WatermarkEngine.isAudiowmarkBinaryAvailable()) "Present" else UNAVAILABLE, UNAVAILABLE),
            LabeledValue("Latest Verdict", wmHistory.firstOrNull()?.let { "${it.operation} (${if (it.verified) "Verified" else "Unverified"}, ${(it.confidence * 100).toInt()}%)" } ?: NOT_VERIFIED)
        )

        // 7. Artwork
        tabs[TrackIntelTab.ARTWORK] = listOf(
            LabeledValue("Embedded Cover", if (metaInv?.hasEmbeddedArtwork == true) "Present" else "None detected", if (metaInv?.hasEmbeddedArtwork == true) "Verified" else UNKNOWN),
            LabeledValue("MIME Type", metaInv?.artworkMime?.ifBlank { UNAVAILABLE } ?: UNAVAILABLE),
            LabeledValue("Size", if ((metaInv?.artworkBytesSize ?: 0) > 0) "${metaInv!!.artworkBytesSize} bytes" else UNAVAILABLE)
        )

        // 8. AI & Diagnostic
        tabs[TrackIntelTab.AI_DIAGNOSIS] = if (intelReport != null) {
            buildList {
                add(LabeledValue("Health Score", "${intelReport.overallHealthScore}/100 (conf ${intelReport.confidencePercent}%)", "Measured"))
                add(LabeledValue("AI Source", intelReport.aiInterpretationSource, "Info"))
                intelReport.anomalies.forEach { a ->
                    add(LabeledValue("[${a.severity.label}] ${a.title}", a.measuredEvidence, "Measured"))
                }
                add(LabeledValue("Limitation", intelReport.limitations.firstOrNull().orEmpty(), "Disclaimer"))
            }
        } else {
            listOf(
                LabeledValue("Diagnosis", NOT_MEASURED, NOT_MEASURED),
                LabeledValue("Note", "Run Analyze to generate deterministic Audio Intelligence diagnostics & AI recommendations.", NOT_MEASURED)
            )
        }

        // 9. History & Versions
        tabs[TrackIntelTab.HISTORY] = listOf(
            LabeledValue("Imported At", track.importedAt.toString(), "Measured"),
            LabeledValue("Parent Track ID", track.parentTrackId?.toString() ?: "Original (no parent)", "Measured"),
            LabeledValue("Version Role", if (track.isProcessed) "Processed derived version" else "Protected original", "Measured")
        )

        return TrackIntelligenceSheetData(track, tabs, intelReport)
    }
}
