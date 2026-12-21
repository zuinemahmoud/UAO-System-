package com.example.core.autopilot

import com.example.core.models.AnalysisResult
import com.example.core.models.MetadataDraft
import com.example.core.qa.ExportVerificationReport
import org.json.JSONArray
import org.json.JSONObject

data class DinStepRecord(
    val stepName: String,
    val engineId: String,
    val engineVersion: String,
    val status: AutopilotStepStatus,
    val reason: String,
    val parameters: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val verdictNote: String = ""
)

data class DinSkippedStepRecord(
    val stepName: String,
    val reason: String
)

data class DinMetadataReport(
    val confirmedTags: MetadataDraft,
    val proposedTags: MetadataDraft,
    val savedCopyPath: String? = null,
    val statusNote: String
)

enum class DinCoverStatus {
    PRESENT_KEPT,
    PROPOSED_CREATE,
    CREATED_NON_DESTRUCTIVE,
    MISSING
}

data class DinFingerprintReport(
    val executed: Boolean,
    val compactCode: String = "",
    val peakCount: Int = 0,
    val signatureHex: String = "",
    val sha256Digest: String = "",
    val duplicateFiles: List<String> = emptyList(),
    val acoustIdNote: String = "Local FFT acoustic fingerprint (separate from SHA-256 file hash)"
)

data class DinWatermarkReport(
    val requested: Boolean,
    val embedded: Boolean,
    val verified: Boolean,
    val confidence: Double = 0.0,
    val layerNote: String = "Not requested"
)

data class DinExportSummary(
    val performed: Boolean,
    val format: String = "UNCHANGED_SOURCE",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val destinationPath: String = "",
    val outputSizeBytes: Long = 0L,
    val postDecodeVerified: Boolean = false
)

/**
 * Dossier Intelligent de Production (DIN) — V5.0 Proof-Grade Audit Record.
 */
data class DinReport(
    val dinId: String,
    val createdAt: Long,
    val automationLevel: AutomationLevel,
    val goal: AutopilotGoal,
    val finalStatus: String, // "COMPLETED", "COMPLETED_NO_OP", "CANCELED", "FAILED", "NEEDS_VALIDATION"
    val sourceFileName: String,
    val sourceFilePath: String,
    val sourceSha256Before: String,
    val sourceSha256After: String,
    val sourceIntegrityOk: Boolean,
    val initialDiagnosis: SignalDiagnosis,
    val detectedDefects: List<String>,
    val executedSteps: List<DinStepRecord>,
    val skippedSteps: List<DinSkippedStepRecord>,
    val validations: List<String>,
    val beforeMetrics: AnalysisResult,
    val afterMetrics: AnalysisResult?,
    val afterExportMetrics: ExportVerificationReport? = null,
    val metadataReport: DinMetadataReport,
    val coverStatus: DinCoverStatus,
    val coverPath: String? = null,
    val fingerprintReport: DinFingerprintReport,
    val watermarkReport: DinWatermarkReport,
    val exportSummary: DinExportSummary,
    val outputSha256: String,
    val destinationPath: String,
    val warnings: List<String>,
    val errors: List<String>,
    val totalDurationMs: Long,
    val realLimitations: List<String>
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("din_version", "5.0")
        put("din_id", dinId)
        put("created_at", createdAt)
        put("automation_level", automationLevel.name)
        put("goal", goal.id)
        put("final_status", finalStatus)
        put("source", JSONObject().apply {
            put("file_name", sourceFileName)
            put("file_path", sourceFilePath)
            put("sha256_before", sourceSha256Before)
            put("sha256_after", sourceSha256After)
            put("integrity_ok", sourceIntegrityOk)
        })
        put("initial_diagnosis", JSONObject().apply {
            put("signal_profile", initialDiagnosis.signalProfile)
            put("confidence_percent", initialDiagnosis.confidencePercent)
            put("is_clean_balanced", initialDiagnosis.isCleanBalanced)
            put("is_already_mastered", initialDiagnosis.isAlreadyMastered)
            put("tonal_summary", initialDiagnosis.tonalSummary)
            put("defects", JSONArray(detectedDefects))
        })
        put("executed_steps", JSONArray().apply {
            executedSteps.forEach { s ->
                put(JSONObject().apply {
                    put("step", s.stepName)
                    put("engine_id", s.engineId)
                    put("engine_version", s.engineVersion)
                    put("status", s.status.name)
                    put("reason", s.reason)
                    put("duration_ms", s.durationMs)
                    put("verdict", s.verdictNote)
                    put("parameters", JSONObject(s.parameters))
                })
            }
        })
        put("skipped_steps", JSONArray().apply {
            skippedSteps.forEach { s ->
                put(JSONObject().apply {
                    put("step", s.stepName)
                    put("reason", s.reason)
                })
            }
        })
        put("validations", JSONArray(validations))
        put("metrics_source_container", JSONObject().apply {
            put("format", beforeMetrics.format)
            put("codec", beforeMetrics.codec)
            put("sample_rate", beforeMetrics.sampleRate)
            put("bit_depth", beforeMetrics.bitDepth)
            put("channels", beforeMetrics.channels)
            put("size_bytes", beforeMetrics.sizeBytes)
            put("lossy_decoded_baseline", beforeMetrics.isLossyDecoded)
        })
        put("metrics_before", metricsJson(beforeMetrics))
        if (afterMetrics != null) put("metrics_after", metricsJson(afterMetrics))
        if (afterExportMetrics != null) put("metrics_after_export_decoded", afterExportMetrics.toJson())
        put("metadata", JSONObject().apply {
            put("status_note", metadataReport.statusNote)
            put("saved_copy_path", metadataReport.savedCopyPath ?: "")
            put("confirmed_title", metadataReport.confirmedTags.title)
            put("confirmed_artist", metadataReport.confirmedTags.artist)
            put("proposed_title", metadataReport.proposedTags.title)
            put("proposed_artist", metadataReport.proposedTags.artist)
        })
        put("cover_status", coverStatus.name)
        put("cover_path", coverPath ?: "")
        put("fingerprint", JSONObject().apply {
            put("executed", fingerprintReport.executed)
            put("acoustic_compact_code", fingerprintReport.compactCode)
            put("acoustic_signature_hex", fingerprintReport.signatureHex)
            put("sha256_file_digest", fingerprintReport.sha256Digest)
            put("compact_code", fingerprintReport.compactCode)
            put("peak_count", fingerprintReport.peakCount)
            put("duplicates", JSONArray(fingerprintReport.duplicateFiles))
            put("note", fingerprintReport.acoustIdNote)
        })
        put("watermark", JSONObject().apply {
            put("requested", watermarkReport.requested)
            put("embedded", watermarkReport.embedded)
            put("verified", watermarkReport.verified)
            put("confidence", watermarkReport.confidence)
            put("note", watermarkReport.layerNote)
        })
        put("export", JSONObject().apply {
            put("performed", exportSummary.performed)
            put("format", exportSummary.format)
            put("sample_rate", exportSummary.sampleRate)
            put("bit_depth", exportSummary.bitDepth)
            put("bitrate_kbps", exportSummary.bitrateKbps)
            put("destination_path", exportSummary.destinationPath)
            put("output_size_bytes", exportSummary.outputSizeBytes)
            put("post_decode_verified", exportSummary.postDecodeVerified)
        })
        put("output_sha256", outputSha256)
        put("destination_path", destinationPath)
        put("warnings", JSONArray(warnings))
        put("errors", JSONArray(errors))
        put("total_duration_ms", totalDurationMs)
        put("real_limitations", JSONArray(realLimitations))
    }

    private fun metricsJson(a: AnalysisResult): JSONObject = JSONObject().apply {
        put("lufs_integrated", a.lufsIntegrated)
        put("true_peak_dbtp", a.truePeakDbtp)
        put("sample_peak_dbfs", a.samplePeakDbfs)
        put("rms_dbfs", a.rmsDbfs)
        put("crest_factor_db", a.crestFactorDb)
        put("loudness_range_lu", a.loudnessRangeLu)
        put("clipping_samples", a.clippingSamples)
        put("dc_offset_linear", a.dcOffsetLinear)
        put("stereo_correlation", a.stereoCorrelation)
        put("sample_rate", a.sampleRate)
        put("bit_depth", a.bitDepth)
    }
}
