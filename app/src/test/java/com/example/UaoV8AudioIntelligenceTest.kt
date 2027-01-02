package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.intelligence.*
import com.example.core.models.AnalysisResult
import com.example.core.models.SyntheticSignalType
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV8AudioIntelligenceTest {

    private lateinit var context: Context
    private lateinit var workDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("uao_v8_profiles", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("uao_v8_session_history", Context.MODE_PRIVATE).edit().clear().commit()
        workDir = File(context.cacheDir, "v8_intel_test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    private fun baseAnalysis(
        lufs: Double = -14.0,
        tp: Double = -1.0,
        crest: Double = 11.0,
        clipping: Long = 0,
        corr: Double = 0.85,
        dc: Double = 0.0,
        spectrum: List<Double> = List(10) { -18.0 }
    ) = AnalysisResult(
        fileName = "test.wav",
        filePath = File(workDir, "test.wav").absolutePath,
        format = "WAV",
        codec = "PCM",
        containerDetails = "RIFF WAV",
        durationMs = 4000L,
        sampleRate = 44100,
        bitDepth = 16,
        channels = 2,
        bitrateKbps = 1411,
        sizeBytes = 705600L,
        samplePeakDbfs = tp - 0.1,
        truePeakDbtp = tp,
        rmsDbfs = lufs - 0.5,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 1.0,
        loudnessRangeLu = 6.0,
        crestFactorDb = crest,
        dcOffsetDb = if (dc == 0.0) -96.0 else -20.0,
        dcOffsetLinear = dc,
        stereoCorrelation = corr,
        clippingSamples = clipping,
        clippingEvents = if (clipping > 0) 4 else 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = spectrum,
        waveformPeaks = List(64) { if (it < 10) 0.0005f else 0.5f },
        sha256 = "a".repeat(64),
        issues = emptyList()
    )

    @Test
    fun intelligenceDetectsCleanClippedQuietPhaseAndCrushedProfiles() {
        val clean = AudioIntelligenceEngine.analyze(baseAnalysis())
        assertTrue(clean.overallHealthScore >= 85)
        assertTrue(clean.anomalies.none { it.severity != AnomalySeverity.INFO })

        val clipped = AudioIntelligenceEngine.analyze(baseAnalysis(tp = 0.4, clipping = 120))
        assertTrue(clipped.anomalies.any { it.code == "CLIPPING_OR_TP_OVERSHOOT" })

        val phase = AudioIntelligenceEngine.analyze(baseAnalysis(corr = -0.3))
        assertTrue(phase.anomalies.any { it.code == "PHASE_PROBLEM" })

        val quiet = AudioIntelligenceEngine.analyze(baseAnalysis(lufs = -28.0))
        assertTrue(quiet.anomalies.any { it.code == "LOW_LOUDNESS" })

        val crushed = AudioIntelligenceEngine.analyze(baseAnalysis(crest = 4.2))
        assertTrue(crushed.anomalies.any { it.code == "OVER_COMPRESSED" })

        val plan = AdaptiveProcessingPlanner.buildPlan(crushed, AdaptiveAutomationMode.AUTO)
        assertTrue("Planner must refuse extra compression on crushed audio", plan.avoidedTreatments.isNotEmpty())
    }

    @Test
    fun comparisonEngineMatchesLoudnessWithoutBias() {
        val a = baseAnalysis(lufs = -18.0, tp = -4.0)
        val b = baseAnalysis(lufs = -12.0, tp = -0.5)
        val delta = AdvancedAudioComparisonEngine.comparePair(a, b)
        assertEquals(-6.0, delta.loudnessCompensationGainDb, 0.05)
        assertTrue(delta.antiLoudnessBiasNote.isNotBlank())
    }

    @Test
    fun albumIntelligenceSuggestsCappedHomogenizationGains() {
        val tracks = listOf(
            AlbumTrackInput("1", "t1.wav", baseAnalysis(lufs = -14.0)),
            AlbumTrackInput("2", "t2.wav", baseAnalysis(lufs = -20.0)),
            AlbumTrackInput("3", "t3.wav", baseAnalysis(lufs = -13.5))
        )
        val report = AlbumIntelligenceEngine.analyzeAlbum(tracks)
        assertTrue(report.loudnessOutliers.any { it.startsWith("t2.wav") })
        report.homogenizationSuggestions.forEach { s ->
            assertTrue("Gain adjustment must be capped ±3 dB", kotlin.math.abs(s.suggestedGainTrimDb) <= 3.01)
        }
    }

    @Test
    fun personalProfileEmaLearnsAndPersists() {
        val defaults = PersonalAudioProfileManager.listProfiles(context)
        assertTrue(defaults.size >= 3)
        val target = defaults.first()
        val updated = PersonalAudioProfileManager.recordValidatedAdjustment(
            context,
            target.id,
            approvedTargetLufs = -13.0f,
            approvedCeilingDbtp = -1.0f,
            approvedStereoWidth = 1.05f
        )
        assertNotNull(updated)
        val json = PersonalAudioProfileManager.exportProfilesJson(context)
        assertTrue(json.contains(target.name))
    }

    @Test
    fun qcGateFailsMissingFileAndExportsJsonTxtPdfReports() {
        val missing = File(workDir, "missing.wav")
        val verdictFail = QualityControlEngine.inspect(QualityControlRequest(missing, null, null))
        assertFalse(verdictFail.passed)
        assertEquals(QcCheckStatus.FAIL, verdictFail.overallStatus)

        val wav = File(workDir, "ok.wav")
        WavCodec.generateSyntheticWav(wav, SyntheticSignalType.DYNAMIC_CHORD, durationSeconds = 3.0)
        val analysis = AudioAnalyzer.analyzeWav(wav)
        val intel = AudioIntelligenceEngine.analyze(analysis)
        val qc = QualityControlEngine.inspect(QualityControlRequest(wav, analysis, analysis, expectedFormat = "WAV"))
        val sessionReport = V8SessionReport(
            sourceFileName = wav.name,
            outputFileName = wav.name,
            sourceSha256 = analysis.sha256,
            outputSha256 = analysis.sha256,
            intelligenceBefore = intel,
            plan = AdaptiveProcessingPlanner.buildPlan(intel, AdaptiveAutomationMode.AUTO),
            intelligenceAfter = intel,
            qcVerdict = qc,
            aiDecisionsNote = "Test note",
            fingerprintCode = null,
            identifiersSummary = null,
            warnings = emptyList(),
            errors = emptyList(),
            finalStatus = qc.overallStatus.label
        )
        val bundle = V8SessionReportGenerator.exportAll(sessionReport, workDir)
        assertTrue(bundle.jsonFile.exists() && bundle.jsonFile.length() > 50)
        assertTrue(bundle.txtFile.exists() && bundle.txtFile.length() > 50)
        assertTrue(bundle.pdfFile.exists() && bundle.pdfFile.length() > 100)
        val pdfHdr = bundle.pdfFile.readBytes().take(5).toByteArray().toString(Charsets.US_ASCII)
        assertEquals("%PDF-", pdfHdr)
    }

    @Test
    fun intelligenceDetectsDspAcousticAnomaliesAndPlansPreciseCorrections() {
        // 1. Infrasonic sub rumble: 31.5 Hz is +12 dB above 63 Hz and mids
        val rumbleSpectrum = listOf(-10.0, -22.0, -22.0, -24.0, -24.0, -25.0, -25.0, -26.0, -27.0, -28.0)
        val rumbleReport = AudioIntelligenceEngine.analyze(baseAnalysis(spectrum = rumbleSpectrum))
        assertTrue("Expected INFRASONIC_SUB_RUMBLE", rumbleReport.anomalies.any { it.code == "INFRASONIC_SUB_RUMBLE" })
        assertTrue("Sub rumble excess should be > 6 dB", rumbleReport.estimations.subBassRumbleExcessDb > 6.0)
        assertEquals(40f, rumbleReport.estimations.recommendedHpfHz)

        val rumblePlan = AdaptiveProcessingPlanner.buildPlan(rumbleReport, AdaptiveAutomationMode.AUTO)
        assertTrue(rumblePlan.recommendedCleanParams?.highPassEnabled == true)
        assertEquals(40f, rumblePlan.recommendedCleanParams?.highPassHz ?: 0f)

        // 2. Midrange boxiness: 250-500 Hz (bands 3 & 4) +10 dB above adjacent bands
        val boxySpectrum = listOf(-26.0, -25.0, -24.0, -14.0, -14.0, -26.0, -25.0, -26.0, -27.0, -28.0)
        val boxyReport = AudioIntelligenceEngine.analyze(baseAnalysis(spectrum = boxySpectrum))
        assertTrue("Expected MIDRANGE_BOXINESS", boxyReport.anomalies.any { it.code == "MIDRANGE_BOXINESS" })
        assertTrue("Boxiness excess should be > 4 dB", boxyReport.estimations.midrangeBoxinessExcessDb > 4.0)

        val boxyPlan = AdaptiveProcessingPlanner.buildPlan(boxyReport, AdaptiveAutomationMode.AUTO)
        assertTrue("Expected lowMidDipDb to be negative", (boxyPlan.recommendedMasterParams?.lowMidDipDb ?: 0f) < -0.5f)

        // 3. Dull air deficit: highs (> 8 kHz) steeply attenuated (-36 dB vs -18 dB mids)
        val dullSpectrum = listOf(-18.0, -18.0, -18.0, -18.0, -18.0, -18.0, -22.0, -26.0, -36.0, -38.0)
        val dullReport = AudioIntelligenceEngine.analyze(baseAnalysis(spectrum = dullSpectrum))
        assertTrue("Expected DULL_SPECTRAL_ROLLOFF", dullReport.anomalies.any { it.code == "DULL_SPECTRAL_ROLLOFF" })
        assertTrue("Air deficit should be > 5.5 dB", dullReport.estimations.highAirDeficitDb > 5.5)

        val dullPlan = AdaptiveProcessingPlanner.buildPlan(dullReport, AdaptiveAutomationMode.AUTO)
        assertTrue("Expected airShelfDb to be positive", (dullPlan.recommendedMasterParams?.airShelfDb ?: 0f) > 0.5f)
    }
}
