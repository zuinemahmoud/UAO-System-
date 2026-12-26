package com.example

import com.example.core.analysis.ComplianceVerdict
import com.example.core.analysis.PlatformCategory
import com.example.core.analysis.PlatformComplianceEngine
import com.example.core.analysis.TargetProvenance
import com.example.core.models.AnalysisResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase8PlatformAndAnalysisTest {

    private fun sampleAnalysis(
        lufs: Double = -14.2,
        truePeak: Double = -1.2,
        samplePeak: Double = -1.5,
        rms: Double = -16.0,
        lra: Double = 6.5,
        corr: Double = 0.85
    ) = AnalysisResult(
        fileName = "master.wav",
        filePath = "/tmp/master.wav",
        format = "WAV",
        codec = "PCM_24",
        containerDetails = "RIFF WAVE",
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        durationMs = 120_000L,
        sizeBytes = 34_560_000L,
        samplePeakDbfs = samplePeak,
        truePeakDbtp = truePeak,
        rmsDbfs = rms,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 1.8,
        loudnessRangeLu = lra,
        crestFactorDb = samplePeak - rms,
        dcOffsetDb = -74.0,
        dcOffsetLinear = 0.0002,
        stereoCorrelation = corr,
        clippingSamples = 0L,
        clippingEvents = 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -18.0 },
        waveformPeaks = List(96) { 0.5f },
        sha256 = "abc",
        issues = emptyList()
    )

    @Test
    fun catalogCoversStreamingAndBroadcastAndDistinguishesProvenance() {
        val ids = PlatformComplianceEngine.allSpecs.map { it.id }.toSet()
        assertTrue("spotify" in ids)
        assertTrue("apple_music" in ids)
        assertTrue("youtube" in ids)
        assertTrue("tidal" in ids)
        assertTrue("amazon_music" in ids)
        assertTrue("deezer" in ids)
        assertTrue("soundcloud" in ids)
        assertTrue("ebu_r128" in ids)
        assertTrue("atsc_a85" in ids)

        val byId = PlatformComplianceEngine.allSpecs.associateBy { it.id }
        assertEquals(TargetProvenance.OFFICIAL_STANDARD, byId.getValue("spotify").provenance)
        assertEquals(TargetProvenance.OFFICIAL_STANDARD, byId.getValue("ebu_r128").provenance)
        assertEquals(TargetProvenance.OFFICIAL_STANDARD, byId.getValue("atsc_a85").provenance)
        assertEquals(TargetProvenance.MEASURED_COMMUNITY, byId.getValue("youtube").provenance)
        assertEquals(TargetProvenance.MEASURED_COMMUNITY, byId.getValue("tidal").provenance)
    }

    @Test
    fun complianceEvaluatesAttenuationPeakViolationAndBroadcastRules() {
        val streamingReady = sampleAnalysis(lufs = -14.1, truePeak = -1.1)
        val evalSpotify = PlatformComplianceEngine.evaluateTrack(streamingReady, PlatformCategory.STREAMING)
            .first { it.spec.id == "spotify" }
        assertEquals(ComplianceVerdict.CONFORME, evalSpotify.verdict)

        val evalAmazon = PlatformComplianceEngine.evaluateTrack(streamingReady, PlatformCategory.STREAMING)
            .first { it.spec.id == "amazon_music" }
        // At -14.1 LUFS with -1.1 dBTP, Spotify won't attenuate, Amazon threshold -2.0 dBTP triggers PEAK_EXCEEDED
        assertEquals(ComplianceVerdict.PEAK_EXCEEDED, evalAmazon.verdict)

        val hotMaster = sampleAnalysis(lufs = -9.0, truePeak = -0.3)
        val hotSpotify = PlatformComplianceEngine.evaluateTrack(hotMaster)
            .first { it.spec.id == "spotify" }
        assertEquals(ComplianceVerdict.ATTENUATION, hotSpotify.verdict)
        assertEquals(-5.0, hotSpotify.appliedGainDeltaDb, 0.05)

        val broadcastEbu = PlatformComplianceEngine.evaluateTrack(hotMaster, PlatformCategory.BROADCAST)
            .first { it.spec.id == "ebu_r128" }
        assertEquals(ComplianceVerdict.ATTENUATION, broadcastEbu.verdict)
    }

    @Test
    fun advancedDiagnosticsBuildsExplicitLeaMathAndDetectsPhaseOrIsp() {
        val risky = sampleAnalysis(
            lufs = -18.0,
            truePeak = -0.2,
            samplePeak = -1.5,
            rms = -16.0,
            corr = -0.35
        )
        val diag = PlatformComplianceEngine.buildAdvancedDiagnostics(risky)
        assertTrue(diag.ispOverheadDb > 1.0)
        assertTrue(diag.stereoHealth.contains("hors-phase", ignoreCase = true))
        assertTrue(diag.mathBreakdown.size >= 5)
        assertTrue(diag.mathBreakdown.any { it.formula.contains("ΔG =") })
        assertTrue(diag.mathBreakdown.any { it.formula.contains("ISP =") && it.isWarning })
    }
}
