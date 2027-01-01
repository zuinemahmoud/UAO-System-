package com.example

import com.example.core.models.AnalysisResult
import com.example.core.models.ModuleType
import com.example.core.reports.UaoJsonReportBuilder
import com.example.core.reports.UaoTxtReportBuilder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * LOT 6 — Verification suite for truthful provenance, version alignment, and
 * measured-vs-unconfirmed reporting across JSON/TXT reports and Output metadata.
 */
@RunWith(RobolectricTestRunner::class)
class UaoLot6ReportsOutputTest {

    private fun sampleAnalysis(
        durationMs: Long = 180_000L,
        isLossyDecoded: Boolean = false
    ) = AnalysisResult(
        fileName = "master_check.wav",
        filePath = "/tmp/master_check.wav",
        format = if (isLossyDecoded) "MP3" else "WAV",
        codec = if (isLossyDecoded) "MPEG Layer 3" else "PCM 24-bit",
        containerDetails = "RIFF/WAVE",
        durationMs = durationMs,
        sampleRate = 48_000,
        bitDepth = if (isLossyDecoded) 16 else 24,
        channels = 2,
        bitrateKbps = if (isLossyDecoded) 320 else 2304,
        sizeBytes = 4_000_000L,
        samplePeakDbfs = -1.25,
        truePeakDbtp = -0.95,
        rmsDbfs = -15.4,
        lufsIntegrated = -14.1,
        lufsShortTermMax = -11.3,
        loudnessRangeLu = 6.8,
        crestFactorDb = 14.15,
        dcOffsetDb = -72.0,
        dcOffsetLinear = 0.00025,
        stereoCorrelation = 0.87,
        clippingSamples = 0L,
        clippingEvents = 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -18.0 - it },
        waveformPeaks = List(96) { 0.5f },
        sha256 = "deadbeef1234",
        issues = emptyList(),
        analyzedAt = 1_767_225_600_000L,
        isLossyDecoded = isLossyDecoded,
        lufsMomentaryMax = -9.6,
        stereoBalanceDb = -0.4
    )

    @Test
    fun jsonReport_includesProvenanceLot2MetricsAndAccurateOriginalPreservedFlag() {
        val pcmJson = UaoJsonReportBuilder.analysisToJson(sampleAnalysis(isLossyDecoded = false))
        assertEquals("MEASURED", pcmJson.getString("data_status"))
        assertTrue(pcmJson.getString("measurement_source").contains("Direct PCM"))
        assertEquals(-9.6, pcmJson.getDouble("lufs_momentary_max"), 0.01)
        assertEquals(-0.4, pcmJson.getDouble("stereo_balance_db"), 0.01)
        assertTrue(pcmJson.getString("measured_at_utc").endsWith("Z"))

        val lossyJson = UaoJsonReportBuilder.analysisToJson(sampleAnalysis(isLossyDecoded = true))
        assertTrue(lossyJson.getString("measurement_source").contains("MediaCodec decoded"))

        val zeroDurJson = UaoJsonReportBuilder.analysisToJson(sampleAnalysis(durationMs = 0L))
        assertEquals("UNCONFIRMED", zeroDurJson.getString("data_status"))

        val opSafe = JSONObject(
            UaoJsonReportBuilder.buildOperationReportJson(
                module = ModuleType.MASTER,
                inputName = "a.wav",
                outputName = "a_master.wav",
                status = "SUCCESS",
                summary = "Master done",
                before = sampleAnalysis(),
                after = sampleAnalysis(),
                originalPreserved = true
            )
        )
        assertEquals("13.1.0-android-offline", opSafe.getString("engine_version"))
        assertTrue(opSafe.getBoolean("original_preserved"))
        assertEquals("MEASURED", opSafe.getString("metrics_data_status"))

        val opDestructive = JSONObject(
            UaoJsonReportBuilder.buildOperationReportJson(
                module = ModuleType.CLEANING,
                inputName = "a.wav",
                outputName = "a.wav",
                status = "SUCCESS",
                summary = "Replaced safely",
                originalPreserved = false
            )
        )
        assertFalse(opDestructive.getBoolean("original_preserved"))
        assertEquals("UNCONFIRMED", opDestructive.getString("metrics_data_status"))
    }

    @Test
    fun txtReport_includesDataStatusBasisMomentaryMaxAndStereoBalance() {
        val pcmTxt = UaoTxtReportBuilder.formatAnalysisReport(sampleAnalysis(isLossyDecoded = false))
        assertTrue(pcmTxt.contains("Data Status   : MEASURED"))
        assertTrue(pcmTxt.contains("Direct PCM"))
        assertTrue(pcmTxt.contains("Momentary Max : -9.60 LUFS"))
        assertTrue(pcmTxt.contains("Stereo Balance: -0.40 dB (R vs L)"))

        val lossyTxt = UaoTxtReportBuilder.formatAnalysisReport(sampleAnalysis(isLossyDecoded = true))
        assertTrue(lossyTxt.contains("MediaCodec lossy decode"))

        val unconfirmedTxt = UaoTxtReportBuilder.formatAnalysisReport(sampleAnalysis(durationMs = 0L))
        assertTrue(unconfirmedTxt.contains("Data Status   : UNCONFIRMED"))
    }
}
