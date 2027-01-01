package com.example.core.reports

import com.example.core.models.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Generates structured, auditable local JSON reports for all UAO System operations.
 */
object UaoJsonReportBuilder {

    private fun isoNow(timestampMs: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(timestampMs))
    }

    fun analysisToJson(a: AnalysisResult): JSONObject = JSONObject().apply {
        put("file_name", a.fileName)
        put("format", a.format)
        put("codec", a.codec)
        put("duration_ms", a.durationMs)
        put("sample_rate_hz", a.sampleRate)
        put("bit_depth", a.bitDepth)
        put("channels", a.channels)
        put("bitrate_kbps", a.bitrateKbps)
        put("size_bytes", a.sizeBytes)
        put("sample_peak_dbfs", round2(a.samplePeakDbfs))
        put("true_peak_dbtp", round2(a.truePeakDbtp))
        put("rms_dbfs", round2(a.rmsDbfs))
        put("lufs_integrated", round2(a.lufsIntegrated))
        put("lufs_short_term_max", round2(a.lufsShortTermMax))
        put("lufs_momentary_max", round2(a.lufsMomentaryMax))
        put("loudness_range_lu", round2(a.loudnessRangeLu))
        put("crest_factor_db", round2(a.crestFactorDb))
        put("dc_offset_db", round2(a.dcOffsetDb))
        put("stereo_correlation", round3(a.stereoCorrelation))
        put("stereo_balance_db", round2(a.stereoBalanceDb))
        put("clipping_samples", a.clippingSamples)
        put("clipping_events", a.clippingEvents)
        put("silence_region_count", a.silenceRegions.size)
        put("total_silence_ms", a.totalSilenceMs)
        put("sha256", a.sha256)
        put("lossy_decoded_via_mediacodec", a.isLossyDecoded)
        put("data_status", if (a.durationMs > 0L) "MEASURED" else "UNCONFIRMED")
        put("measurement_source", if (a.isLossyDecoded) "BS.1770-4 / EBU R128 / FIR-64x4 (MediaCodec decoded)" else "BS.1770-4 / EBU R128 / FIR-64x4 (Direct PCM)")
        put("measured_at_utc", isoNow(a.analyzedAt))
        put("spectrum_bands_db", JSONArray().apply { a.spectrumBandsDb.forEach { put(round2(it)) } })
        put("issues", JSONArray().apply { a.issues.forEach { put(it) } })
    }

    fun buildOperationReportJson(
        module: ModuleType,
        inputName: String,
        outputName: String,
        status: String,
        summary: String,
        parameters: JSONObject = JSONObject(),
        before: AnalysisResult? = null,
        after: AnalysisResult? = null,
        errorMessage: String = "",
        timestamp: Long = System.currentTimeMillis(),
        originalPreserved: Boolean = true
    ): String {
        val root = JSONObject().apply {
            put("app", "UAO System")
            put("engine_version", "13.1.0-android-offline")
            put("module_id", module.id)
            put("module_number", module.number)
            put("module_title", module.title)
            put("timestamp_utc", isoNow(timestamp))
            put("status", status)
            put("summary", summary)
            put("input_file", inputName)
            put("output_file", outputName)
            put("original_preserved", originalPreserved)
            put("metrics_data_status", if (before != null || after != null) "MEASURED" else "UNCONFIRMED")
            put("parameters", parameters)
            if (before != null) put("before_analysis", analysisToJson(before))
            if (after != null) put("after_analysis", analysisToJson(after))
            if (errorMessage.isNotBlank()) put("error", errorMessage)
        }
        return root.toString(2)
    }

    fun fingerprintToJson(fp: FingerprintResult): String = JSONObject().apply {
        put("app", "UAO System")
        put("module", "07_FINGERPRINT")
        put("track_name", fp.trackName)
        put("algorithm", fp.algorithm)
        put("compact_code", fp.compactCode)
        put("signature_hex", fp.signatureHex)
        put("peak_count", fp.peakCount)
        put("duration_ms", fp.durationMs)
        put("sample_rate_hz", fp.sampleRate)
        put("file_sha256", fp.sha256)
        put("external_fpcalc_bundled", fp.externalFpcalcAvailable)
        put("auto_upload_disabled", true)
        put("created_at_utc", isoNow(fp.createdAt))
    }.toString(2)

    fun presetExportJson(presets: List<com.example.data.db.PresetEntity>): String {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("module_id", p.moduleId)
                put("description", p.description)
                put("parameters_json", p.parametersJson)
            })
        }
        return JSONObject().apply {
            put("schema", "uao-system-presets-v1")
            put("exported_at_utc", isoNow())
            put("presets", arr)
        }.toString(2)
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0
    private fun round3(v: Double): Double = kotlin.math.round(v * 1000.0) / 1000.0
}
