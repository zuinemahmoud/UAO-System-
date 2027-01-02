package com.example

import com.example.core.models.AudioTrackItem
import com.example.data.db.OperationReportEntity
import com.example.ui.components.SpectrumDisplayMode
import com.example.ui.components.SpectrumSignalSource
import com.example.ui.components.buildTonalBalanceSummary
import com.example.ui.components.downsampleSpectrumToOctaves
import com.example.ui.components.inspectSpectrumBand
import com.example.ui.components.liveLinearToDb
import com.example.ui.components.normalizeSpectrumDb
import com.example.ui.screens.DashboardMetricsCalculator
import com.example.ui.screens.UAO_WIKI_ENTRIES
import com.example.ui.screens.findMatchingWikiEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UaoSession8VisualizerDashboardTest {

    @Test
    fun `normalizeSpectrumDb handles bounds, NaN, and Infinity safely`() {
        assertEquals(0.03f, normalizeSpectrumDb(Double.NaN), 0.0001f)
        assertEquals(0.03f, normalizeSpectrumDb(Double.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.03f, normalizeSpectrumDb(-120.0), 0.0001f)
        assertEquals(1.0f, normalizeSpectrumDb(0.0), 0.0001f)
        assertEquals(1.0f, normalizeSpectrumDb(6.0), 0.0001f)
        assertEquals(0.5f, normalizeSpectrumDb(-42.0), 0.001f)
    }

    @Test
    fun `liveLinearToDb maps normalized amplitudes cleanly into dB range`() {
        assertEquals(-84.0, liveLinearToDb(0f), 0.001)
        assertEquals(-84.0, liveLinearToDb(-0.5f), 0.001)
        assertEquals(0.0, liveLinearToDb(1f), 0.001)
        assertEquals(0.0, liveLinearToDb(2.5f), 0.001)
        assertEquals(-6.0206, liveLinearToDb(0.5f), 0.05)
    }

    @Test
    fun `downsampleSpectrumToOctaves preserves peak per pair and handles empty input`() {
        assertEquals(emptyList<Double>(), downsampleSpectrumToOctaves(FloatArray(0), 10))
        assertEquals(emptyList<Double>(), downsampleSpectrumToOctaves(FloatArray(20) { 0.5f }, 0))

        val bands = FloatArray(20) { idx ->
            if (idx == 0) 1.0f else if (idx == 19) 0.5f else 0.0001f
        }
        val octaves = downsampleSpectrumToOctaves(bands, 10)
        assertEquals(10, octaves.size)
        assertEquals(0.0, octaves[0], 0.001)
        assertEquals(-84.0, octaves[1], 0.001)
        assertEquals(-6.02, octaves[9], 0.05)
    }

    @Test
    fun `inspectSpectrumBand gives tailored diagnostic verdicts and clamps indices`() {
        val subHot = inspectSpectrumBand(0, -10.0)
        assertTrue(subHot.isHot)
        assertEquals("31 Hz", subHot.frequencyLabel)
        assertTrue(subHot.verdict.contains("Sous-graves"))

        val lowMidHot = inspectSpectrumBand(2, -15.0)
        assertTrue(lowMidHot.isHot)
        assertTrue(lowMidHot.verdict.contains("Bas-médiums"))

        val midHot = inspectSpectrumBand(5, -12.0)
        assertTrue(midHot.isHot)
        assertTrue(midHot.verdict.contains("médiums"))

        val airHot = inspectSpectrumBand(9, -14.0)
        assertTrue(airHot.isHot)
        assertEquals("16kHz", airHot.frequencyLabel)
        assertTrue(airHot.verdict.contains("Aigus"))

        val quiet = inspectSpectrumBand(4, -70.0)
        assertFalse(quiet.isHot)
        assertTrue(quiet.verdict.contains("faible"))

        val clamped = inspectSpectrumBand(99, -24.0)
        assertEquals(9, clamped.index)
        assertFalse(clamped.isHot)
    }

    @Test
    fun `buildTonalBalanceSummary identifies dominant tonal profiles`() {
        assertTrue(buildTonalBalanceSummary(listOf(-20.0, -20.0)).contains("Touchez"))

        val bassHeavy = listOf(-8.0, -9.0, -10.0, -22.0, -24.0, -25.0, -26.0, -28.0, -30.0, -34.0)
        assertTrue(buildTonalBalanceSummary(bassHeavy).contains("Dominante grave"))

        val bright = listOf(-30.0, -28.0, -26.0, -24.0, -24.0, -23.0, -22.0, -12.0, -11.0, -13.0)
        assertTrue(buildTonalBalanceSummary(bright).contains("brillant"))

        val midFocused = listOf(-28.0, -27.0, -26.0, -12.0, -11.0, -12.0, -13.0, -25.0, -27.0, -29.0)
        assertTrue(buildTonalBalanceSummary(midFocused).contains("Focus médiums"))

        val balanced = List(10) { -18.0 }
        assertTrue(buildTonalBalanceSummary(balanced).contains("homogène"))
    }

    @Test
    fun `DashboardMetricsCalculator computes library, storage, and latest status accurately`() {
        val tracks = listOf(
            AudioTrackItem(
                id = 1L,
                displayName = "A.wav",
                filePath = "/tmp/a.wav",
                format = "WAV",
                codec = "PCM",
                sampleRate = 48000,
                bitDepth = 24,
                channels = 2,
                durationMs = 12000L,
                sizeBytes = 1024L,
                sha256 = "abc",
                isProcessed = true
            ),
            AudioTrackItem(
                id = 2L,
                displayName = "B.wav",
                filePath = "/tmp/b.wav",
                format = "WAV",
                codec = "PCM",
                sampleRate = 44100,
                bitDepth = 16,
                channels = 2,
                durationMs = 8000L,
                sizeBytes = 512L,
                sha256 = "def",
                isProcessed = false
            )
        )
        val reports = listOf(
            OperationReportEntity(
                moduleId = "master",
                moduleTitle = "Master V9",
                inputName = "A.wav",
                inputPath = "/tmp/a.wav",
                outputName = "A_master.wav",
                outputPath = "/tmp/a_master.wav",
                status = "SUCCESS",
                summary = "Done",
                parametersJson = "{}",
                metricsBeforeJson = "{}",
                metricsAfterJson = "{}",
                fullReportJson = "{}",
                reportFilePath = "/tmp/r.json",
                errorMessage = "",
                timestamp = 100L
            )
        )
        val metrics = DashboardMetricsCalculator.compute(
            tracks = tracks,
            reports = reports,
            storageUsage = mapOf(
                "MUSIC" to 1000L,
                "OUTPUT" to 2000L,
                "REFERENCES" to 300L,
                "REPORTS" to 200L,
                "TEMP" to 450L
            ),
            profileCount = 3,
            playlistCount = 2
        )
        assertEquals(2, metrics.totalTracks)
        assertEquals(1, metrics.processedTracks)
        assertEquals(3500L, metrics.totalLibraryBytes)
        assertEquals(450L, metrics.tempBytes)
        assertEquals(1, metrics.reportCount)
        assertEquals(3, metrics.profileCount)
        assertEquals(2, metrics.playlistCount)
        assertEquals("SUCCESS", metrics.latestStatus)
    }

    @Test
    fun `wiki documents main screen audio spectrum visualizer and enum modes are valid`() {
        assertEquals(2, SpectrumDisplayMode.entries.size)
        assertEquals(4, SpectrumSignalSource.entries.size)

        val matches = findMatchingWikiEntries("visualiseur spectre accueil barres courbe")
        assertTrue(matches.any { it.topic.contains("Visualiseur de Spectre Audio") })
        assertTrue(UAO_WIKI_ENTRIES.none { it.topic.contains("firebase", true) })
    }
}
