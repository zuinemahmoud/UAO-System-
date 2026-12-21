package com.example

import com.example.core.dsp.AudioComparator
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.SilenceRegion
import com.example.core.reports.UaoTxtReportBuilder
import com.example.data.db.OperationReportEntity
import com.example.ui.screens.DashboardMetricsCalculator
import org.junit.Assert.*
import org.junit.Test

class UaoPhase4DashboardAnalysisTest {

    private fun sampleAnalysis() = AnalysisResult(
        fileName = "studio_mix.wav",
        filePath = "/tmp/studio_mix.wav",
        format = "WAV",
        codec = "PCM 24-bit",
        containerDetails = "Direct PCM WAV",
        durationMs = 125_000L,
        sampleRate = 48_000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 36_000_000L,
        samplePeakDbfs = -1.2,
        truePeakDbtp = -0.9,
        rmsDbfs = -15.4,
        lufsIntegrated = -13.8,
        lufsShortTermMax = -10.5,
        loudnessRangeLu = 6.2,
        crestFactorDb = 14.2,
        dcOffsetDb = -72.0,
        dcOffsetLinear = 0.00025,
        stereoCorrelation = 0.84,
        clippingSamples = 0L,
        clippingEvents = 0,
        silenceRegions = listOf(SilenceRegion(0L, 650L, 650L)),
        totalSilenceMs = 650L,
        spectrumBandsDb = listOf(-24.0, -18.5, -15.0, -14.2, -13.5, -12.8, -14.0, -16.5, -20.0, -25.0),
        waveformPeaks = List(96) { 0.5f },
        sha256 = "abcdef1234567890abcdef1234567890",
        issues = listOf("True peak slightly above -1.0 dBTP for streaming.")
    )

    @Test
    fun `txt analysis report includes specs loudness compliance spectrum and sha256`() {
        val txt = UaoTxtReportBuilder.formatAnalysisReport(sampleAnalysis())
        assertTrue(txt.contains("UAO SYSTEM — AUDIO ANALYSIS REPORT"))
        assertTrue(txt.contains("studio_mix.wav"))
        assertTrue(txt.contains("48000 Hz"))
        assertTrue(txt.contains("-13.80 LUFS"))
        assertTrue(txt.contains("-0.90 dBTP"))
        assertTrue(txt.contains("Spotify"))
        assertTrue(txt.contains("TP HIGH"))
        assertTrue(txt.contains("31 Hz"))
        assertTrue(txt.contains("16 kHz"))
        assertTrue(txt.contains("abcdef1234567890abcdef1234567890"))
        assertTrue(txt.contains("0 ms -> 650 ms"))
    }

    @Test
    fun `txt operation report includes module status summary and io names`() {
        val entity = OperationReportEntity(
            id = 1L,
            moduleId = "master",
            moduleTitle = "03 · Master V9",
            inputName = "raw.wav",
            inputPath = "/tmp/raw.wav",
            outputName = "raw_master.wav",
            outputPath = "/tmp/raw_master.wav",
            status = "SUCCESS",
            summary = "LUFS -18.0 -> -14.0",
            parametersJson = """{"targetLufs":-14.0}""",
            metricsBeforeJson = "",
            metricsAfterJson = "",
            fullReportJson = "{}",
            reportFilePath = "/tmp/report.json",
            errorMessage = "",
            timestamp = 1_700_000_000_000L
        )
        val txt = UaoTxtReportBuilder.formatOperationReport(entity)
        assertTrue(txt.contains("03 · Master V9"))
        assertTrue(txt.contains("SUCCESS"))
        assertTrue(txt.contains("raw.wav"))
        assertTrue(txt.contains("raw_master.wav"))
        assertTrue(txt.contains("LUFS -18.0 -> -14.0"))
    }

    @Test
    fun `loudnessMatchGainsDb attenuates louder tracks strictly to quietest reference`() {
        val gains = AudioComparator.loudnessMatchGainsDb(listOf(-18.0, -14.0, -10.0))
        assertEquals(3, gains.size)
        assertEquals(0.0f, gains[0], 0.01f)
        assertEquals(-4.0f, gains[1], 0.01f)
        assertEquals(-8.0f, gains[2], 0.01f)

        val clamped = AudioComparator.loudnessMatchGainsDb(listOf(-32.0, -6.0))
        assertEquals(0.0f, clamped[0], 0.01f)
        assertEquals(-18.0f, clamped[1], 0.01f)

        val withSilence = AudioComparator.loudnessMatchGainsDb(listOf(-14.0, -90.0))
        assertEquals(listOf(0f, 0f), withSilence)
    }

    @Test
    fun `dashboard metrics calculator aggregates library storage and latest status`() {
        val tracks = listOf(
            AudioTrackItem(1, "a.wav", "/a.wav", "", "WAV", "PCM", 44100, 16, 2, 1000, 100, "h1", isProcessed = false),
            AudioTrackItem(2, "a_master.wav", "/am.wav", "", "WAV", "PCM", 44100, 24, 2, 1000, 150, "h2", isProcessed = true)
        )
        val reports = listOf(
            OperationReportEntity(
                id = 5L, moduleId = "analyze", moduleTitle = "01 · Analyze",
                inputName = "a.wav", inputPath = "/a.wav", outputName = "", outputPath = "",
                status = "SUCCESS", summary = "ok", parametersJson = "{}",
                metricsBeforeJson = "", metricsAfterJson = "", fullReportJson = "{}",
                reportFilePath = "", errorMessage = "", timestamp = 1234L
            )
        )
        val usage = mapOf("MUSIC" to 1000L, "OUTPUT" to 2000L, "REFERENCES" to 500L, "REPORTS" to 250L, "TEMP" to 400L)
        val metrics = DashboardMetricsCalculator.compute(tracks, reports, usage, profileCount = 2, playlistCount = 3)
        assertEquals(2, metrics.totalTracks)
        assertEquals(1, metrics.processedTracks)
        assertEquals(3750L, metrics.totalLibraryBytes)
        assertEquals(400L, metrics.tempBytes)
        assertEquals(1, metrics.reportCount)
        assertEquals(2, metrics.profileCount)
        assertEquals(3, metrics.playlistCount)
        assertEquals("SUCCESS", metrics.latestStatus)
    }
}
