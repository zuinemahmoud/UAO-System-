package com.example

import com.example.core.ai.OmniInferAdapter
import com.example.core.ai.UaoInferenceBackend
import com.example.core.ai.UaoModelCompatibility
import com.example.core.analysis.LoopIntelligenceEngine
import com.example.core.jobs.PendingParamDiff
import com.example.core.jobs.SmartActionCenterStore
import com.example.core.jobs.SmartActionVisualState
import com.example.core.jobs.StudioJobManager
import com.example.core.jobs.StudioJobStatus
import com.example.core.jobs.StudioJobType
import com.example.core.runtime.EngineAvailabilityStatus
import com.example.core.runtime.EngineCapabilityRegistry
import com.example.core.runtime.UaoRuntimeDiagnostics
import com.example.core.voice.VoiceCommandIntent
import com.example.core.voice.VoiceCommandParser
import com.example.core.voice.VoiceLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV13ArchitectureAndVoiceTest {

    @After
    fun tearDown() {
        StudioJobManager.resetForTest()
        SmartActionCenterStore.resetForTest()
    }

    @Test
    fun engineRegistryNeverReportsMissingNativeBinariesAsAvailable() {
        val tempDir = Files.createTempDirectory("uao_v13_reg_").toFile()
        try {
            val entries = EngineCapabilityRegistry.collectSnapshot(
                context = null,
                tempDir = tempDir,
                apiLevel = 25,
                supportedAbis = listOf("armeabi-v7a"),
                omniServerReachable = false
            )
            val omni = entries.first { it.id == "omni_infer" }
            assertEquals(EngineAvailabilityStatus.UNSUPPORTED_ABI, omni.status)

            val ffmpegPresentOnHost = listOf("/system/bin/ffmpeg", "/usr/bin/ffmpeg", "/data/data/com.termux/files/usr/bin/ffmpeg")
                .any { java.io.File(it).let { f -> f.exists() && f.canExecute() } }
            val ffmpeg = entries.first { it.id == "native_ffmpeg" }
            assertEquals(
                if (ffmpegPresentOnHost) EngineAvailabilityStatus.AVAILABLE else EngineAvailabilityStatus.MISSING_DEPENDENCY,
                ffmpeg.status
            )

            val essentia = entries.first { it.id == "native_essentia" }
            assertEquals(EngineAvailabilityStatus.LICENSE_RESTRICTED, essentia.status)

            val wav = entries.first { it.id == "wav_codec" }
            assertEquals(EngineAvailabilityStatus.AVAILABLE, wav.status)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun modelCompatibilityRespectsApiLevelAbiFormatsAndAvailableRam() {
        // API 25 falls back safely for GGUF
        val api25 = UaoModelCompatibility.evaluate(
            fileNameOrFormat = "model.gguf",
            estimatedPeakRamMb = 600L,
            apiLevel = 25,
            supportedAbis = listOf("arm64-v8a"),
            availableRamMb = 2200L,
            totalRamMb = 4096L,
            omniInferAvailable = true
        )
        assertEquals(UaoInferenceBackend.EXISTING_LLAMA_CPP, api25.selectedBackend)
        assertTrue(api25.compatible)

        // API 26+ arm64 with OmniInfer absent reports MISSING_DEPENDENCY for .litertlm
        val missingOmni = UaoModelCompatibility.evaluate(
            fileNameOrFormat = "gemma.litertlm",
            estimatedPeakRamMb = 1200L,
            apiLevel = 33,
            supportedAbis = listOf("arm64-v8a"),
            availableRamMb = 3000L,
            totalRamMb = 6144L,
            omniInferAvailable = false
        )
        assertFalse(missingOmni.compatible)
        assertEquals(EngineAvailabilityStatus.MISSING_DEPENDENCY, missingOmni.status)

        // ONNX is NOT falsely claimed supported by OmniInfer
        val onnx = UaoModelCompatibility.evaluate(
            fileNameOrFormat = "audio.onnx",
            estimatedPeakRamMb = 300L,
            apiLevel = 33,
            supportedAbis = listOf("arm64-v8a"),
            availableRamMb = 4000L,
            totalRamMb = 8192L,
            omniInferAvailable = true
        )
        assertFalse(onnx.compatible)
        assertEquals(EngineAvailabilityStatus.MISSING_DEPENDENCY, onnx.status)

        // Large model (> 900 MB) allowed when available RAM permits (no artificial 900 MB cap)
        val largeAllowed = UaoModelCompatibility.evaluate(
            fileNameOrFormat = "studio-7b-q4.gguf",
            estimatedPeakRamMb = 4200L,
            apiLevel = 34,
            supportedAbis = listOf("arm64-v8a"),
            availableRamMb = 9000L,
            totalRamMb = 16384L,
            omniInferAvailable = false
        )
        assertTrue(largeAllowed.compatible)

        // Low available RAM blocks auto-load even when total RAM is 4 GB (Galaxy A05s scenario)
        val tightRam = UaoModelCompatibility.evaluate(
            fileNameOrFormat = "model.gguf",
            estimatedPeakRamMb = 1800L,
            apiLevel = 34,
            supportedAbis = listOf("arm64-v8a"),
            availableRamMb = 1400L,
            totalRamMb = 4096L,
            omniInferAvailable = false
        )
        assertFalse(tightRam.compatible)
    }

    @Test
    fun omniInferLoopbackGuardBlocksRemoteUrls() {
        assertTrue(OmniInferAdapter.isLoopbackUrl("http://127.0.0.1:8080"))
        assertTrue(OmniInferAdapter.isLoopbackUrl("http://localhost:11434"))
        assertFalse(OmniInferAdapter.isLoopbackUrl("https://evil.example.com:8080"))
        assertFalse(OmniInferAdapter.isLoopbackUrl("http://192.168.1.42:8080"))
    }

    @Test
    fun studioJobManagerTracksTruthfulProgressAndLifecycle() {
        var cancelled = false
        var retried = false
        val job = StudioJobManager.enqueue(
            type = StudioJobType.MASTERING,
            title = "Track A",
            fileLabel = "track_a.wav",
            engineName = "UaoV9MasteringEngine",
            initialProgress = null,
            onCancel = { cancelled = true },
            onRetry = { retried = true }
        )
        assertNull(StudioJobManager.activeJobs().first().progressFraction)

        StudioJobManager.updateProgress(job.id, stepLabel = "Normalisation", progressFraction = 0.5f)
        assertEquals(0.5f, StudioJobManager.activeJobs().first().progressFraction ?: 0f, 0.001f)

        assertTrue(StudioJobManager.cancel(job.id))
        assertTrue(cancelled)
        assertEquals(StudioJobStatus.CANCELLED, StudioJobManager.jobs.value.first().status)

        assertTrue(StudioJobManager.retry(job.id))
        assertTrue(retried)
        assertEquals(StudioJobStatus.RUNNING, StudioJobManager.jobs.value.first().status)

        StudioJobManager.complete(job.id, "Export vérifié")
        assertEquals(StudioJobStatus.COMPLETED, StudioJobManager.jobs.value.first().status)
    }

    @Test
    fun smartActionCenterIsolatesFilesAndPendingVsAppliedState() {
        SmartActionCenterStore.stagePendingChanges(
            fileId = "f1",
            fileName = "beat1.wav",
            moduleId = "master",
            moduleLabel = "Mastering",
            diffs = listOf(PendingParamDiff("lufs", "LUFS cible", "-14.0", "-11.0"))
        )
        SmartActionCenterStore.stagePendingChanges(
            fileId = "f2",
            fileName = "vocal2.wav",
            moduleId = "clean",
            moduleLabel = "Cleaning",
            diffs = listOf(PendingParamDiff("denoise", "Denoise", "0%", "25%"))
        )
        assertEquals(2, SmartActionCenterStore.pendingCount())
        assertEquals(1, SmartActionCenterStore.pendingCount("f1"))
        assertEquals(SmartActionVisualState.PENDING_CHANGES, SmartActionCenterStore.entriesForFile("f1").first().visualState)

        SmartActionCenterStore.markResultReady("f1", "master", "Rendu master créé")
        assertEquals(1, SmartActionCenterStore.pendingCount())
        assertEquals(SmartActionVisualState.RESULT_READY, SmartActionCenterStore.entriesForFile("f1").first().visualState)
    }

    @Test
    fun loopIntelligenceScoresSeamlessLoopHigherThanClickJumpLoop() {
        val sr = 16000
        val seamless = FloatArray(sr) { i -> (0.3 * sin(2.0 * PI * 220.0 * i / sr)).toFloat() }
        val clicky = seamless.copyOf()
        clicky[0] = -0.95f
        clicky[clicky.lastIndex] = 0.95f

        val goodReport = LoopIntelligenceEngine.analyzeMonoPcm(seamless, sr)
        val badReport = LoopIntelligenceEngine.analyzeMonoPcm(clicky, sr)

        assertFalse(goodReport.loopAnalysis.clickRiskDetected)
        assertTrue(badReport.loopAnalysis.clickRiskDetected)
        assertTrue("Expected seamless (${goodReport.totalScore}) > clicky (${badReport.totalScore})", goodReport.totalScore > badReport.totalScore)
        assertTrue(goodReport.totalScore in 0..100)
        assertEquals(goodReport.breakdown.total, goodReport.totalScore)
        assertNotNull(goodReport.tonalAnalysis.estimatedKey)
    }

    @Test
    fun voiceCommandParserSupportsMultiLanguageOfflineAndBlocksDestructiveActions() {
        assertEquals(VoiceCommandIntent.READ_BPM, VoiceCommandParser.parse("Quel est le BPM ?", VoiceLanguage.FR).intent)
        assertEquals(VoiceCommandIntent.READ_KEY, VoiceCommandParser.parse("Tell me the key", VoiceLanguage.EN).intent)
        assertEquals(VoiceCommandIntent.OPEN_CLEANING, VoiceCommandParser.parse("تنظيف الصوت", VoiceLanguage.AR).intent)
        assertEquals(VoiceCommandIntent.OPEN_MASTERING, VoiceCommandParser.parse("abrir masterizar", VoiceLanguage.ES).intent)
        assertEquals(VoiceCommandIntent.STOP_SPEAKING, VoiceCommandParser.parse("stop", VoiceLanguage.EN).intent)

        val destructive = VoiceCommandParser.parse("Supprime tout", VoiceLanguage.FR)
        assertEquals(VoiceCommandIntent.DESTRUCTIVE_REJECTED, destructive.intent)
        assertTrue(destructive.requiresConfirmation)
    }

    @Test
    fun runtimeDiagnosticsExportTxtAndJsonWithoutSecrets() {
        val tempDir = Files.createTempDirectory("uao_v13_diag_").toFile()
        try {
            val json = UaoRuntimeDiagnostics.exportJson(null, tempDir, apiLevel = 34, supportedAbis = listOf("arm64-v8a"))
            val txt = UaoRuntimeDiagnostics.exportText(null, tempDir, apiLevel = 34, supportedAbis = listOf("arm64-v8a"))
            assertTrue(json.contains("\"secretsIncluded\": false"))
            assertTrue(json.contains("\"omni_infer\""))
            assertTrue(txt.contains("Clés API / secrets inclus : NON"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun autoInternationalQualityProposalEnablesFullChainAndRespectsNorms() {
        val clippedAnalysis = com.example.core.models.AnalysisResult(
            fileName = "demo.wav",
            filePath = "/tmp/demo.wav",
            format = "WAV",
            codec = "PCM",
            containerDetails = "WAV 24-bit",
            durationMs = 120_000L,
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            bitrateKbps = 2304,
            sizeBytes = 10_000_000L,
            samplePeakDbfs = 0.0,
            truePeakDbtp = 0.2,
            rmsDbfs = -18.5,
            lufsIntegrated = -20.5,
            lufsShortTermMax = -16.0,
            loudnessRangeLu = 8.0,
            crestFactorDb = 11.0,
            dcOffsetDb = -40.0,
            dcOffsetLinear = 0.01,
            stereoCorrelation = 0.15,
            clippingSamples = 42L,
            clippingEvents = 3,
            silenceRegions = emptyList(),
            totalSilenceMs = 0L,
            spectrumBandsDb = List(10) { -18.0 },
            waveformPeaks = List(96) { 0.5f },
            sha256 = "abc123",
            issues = listOf("50 Hz hum detected", "Clipping detected")
        )
        val proposal = com.example.core.autopilot.SimpleModeEngine.buildAutoInternationalProposal(
            track = null,
            analysis = clippedAnalysis,
            goalTarget = com.example.core.autopilot.SimpleGoalTarget.STREAMING,
            exportFormat = com.example.core.models.ExportFormat.FLAC
        )
        assertTrue(proposal.pipelineConfig.enableCleaning)
        assertTrue(proposal.pipelineConfig.enableEnhance)
        assertTrue(proposal.pipelineConfig.enableMaster)
        assertTrue(proposal.pipelineConfig.enableExport)
        assertTrue(proposal.cleanParams.deClipEnabled)
        assertTrue(proposal.cleanParams.deHumEnabled)
        assertEquals(50, proposal.cleanParams.deHumHz)
        assertEquals(-14.0f, proposal.masterParams.targetLufs, 0.01f)
        assertEquals(-1.0f, proposal.masterParams.ceilingDbtp, 0.01f)
        assertTrue(proposal.masterParams.stereoWidth <= 1.02f)
        assertEquals(com.example.core.models.ExportFormat.FLAC, proposal.exportParams.format)
        assertTrue(proposal.exportParams.verifyAfterExport)
    }

    @Test
    fun smartActionSupportsDiscardErrorAndVoiceConfirmationGuard() {
        SmartActionCenterStore.stagePendingChanges(
            fileId = "track_42",
            fileName = "session.wav",
            moduleId = "cleaning",
            moduleLabel = "Cleaning",
            diffs = listOf(PendingParamDiff("deClip", "De-Clip", "false", "true"))
        )
        assertEquals(1, SmartActionCenterStore.pendingCount("track_42"))
        SmartActionCenterStore.markError("track_42", "cleaning", "Espace disque insuffisant")
        assertEquals(SmartActionVisualState.ERROR, SmartActionCenterStore.entriesForFile("track_42").first().visualState)
        SmartActionCenterStore.discardPending("track_42", "cleaning")
        assertEquals(0, SmartActionCenterStore.pendingCount("track_42"))

        var paused = false
        var resumed = false
        val job = StudioJobManager.enqueue(
            type = StudioJobType.CLEANING,
            title = "session.wav",
            onPause = { paused = true },
            onResume = { resumed = true }
        )
        assertTrue(StudioJobManager.pause(job.id))
        assertTrue(paused)
        assertEquals(StudioJobStatus.PAUSED, StudioJobManager.jobs.value.first().status)
        assertTrue(StudioJobManager.resume(job.id))
        assertTrue(resumed)
        assertEquals(StudioJobStatus.RUNNING, StudioJobManager.jobs.value.first().status)

        val applyCmd = VoiceCommandParser.parse("Applique les changements", VoiceLanguage.FR)
        assertEquals(VoiceCommandIntent.APPLY_CHANGES_CONFIRMED, applyCmd.intent)
        assertTrue(applyCmd.requiresConfirmation)
    }

    @Test
    fun resolveLatestOutputTrackPrioritizesOutcomeThenNewestProcessedTrack() {
        val raw = com.example.core.models.AudioTrackItem(
            id = 1L,
            displayName = "raw.wav",
            filePath = "/music/raw.wav",
            format = "WAV",
            codec = "pcm_s24le",
            sampleRate = 48000,
            bitDepth = 24,
            channels = 2,
            durationMs = 120000L,
            sizeBytes = 1000L,
            sha256 = "a",
            folderCategory = "MUSIC",
            isProcessed = false,
            importedAt = 5000L
        )
        assertNull(com.example.core.models.resolveLatestOutputTrack(listOf(raw), null))

        val olderOut = raw.copy(
            id = 2L,
            displayName = "older_master.wav",
            filePath = "/output/older_master.wav",
            folderCategory = "OUTPUT",
            isProcessed = true,
            importedAt = 2000L
        )
        val newerOut = raw.copy(
            id = 3L,
            displayName = "newer_master.wav",
            filePath = "/output/newer_master.wav",
            folderCategory = "MUSIC",
            isProcessed = true,
            importedAt = 4000L
        )
        val tracks = listOf(raw, olderOut, newerOut)

        assertEquals(olderOut.id, com.example.core.models.resolveLatestOutputTrack(tracks, olderOut.filePath)?.id)
        assertEquals(newerOut.id, com.example.core.models.resolveLatestOutputTrack(tracks, null)?.id)
        assertEquals(newerOut.id, com.example.core.models.resolveLatestOutputTrack(tracks, "/output/missing.wav")?.id)
    }

    @Test
    fun simpleAiQuickOptionsAndStartupTimingAreConsistent() {
        val defaults = com.example.data.prefs.SimpleAiQuickOption.defaultSet()
        assertEquals(defaults, com.example.data.prefs.SimpleAiQuickOption.parseSet(""))
        assertEquals(defaults, com.example.data.prefs.SimpleAiQuickOption.parseSet(null))
        assertTrue(com.example.data.prefs.SimpleAiQuickOption.parseSet("NONE").isEmpty())
        assertEquals("NONE", com.example.data.prefs.SimpleAiQuickOption.serialize(emptySet()))

        val custom = setOf(
            com.example.data.prefs.SimpleAiQuickOption.VOICE_AI,
            com.example.data.prefs.SimpleAiQuickOption.QUICK_EXPORT,
            com.example.data.prefs.SimpleAiQuickOption.STUDIO_TOOLS
        )
        val csv = com.example.data.prefs.SimpleAiQuickOption.serialize(custom)
        assertEquals(custom, com.example.data.prefs.SimpleAiQuickOption.parseSet(csv))

        assertTrue(com.example.ui.components.StartupTiming.SPLASH_DELAY_NORMAL_MS >= 2000L)
        assertTrue(com.example.ui.components.StartupTiming.SPLASH_DELAY_REDUCED_MS in 500L..com.example.ui.components.StartupTiming.SPLASH_DELAY_NORMAL_MS)
        assertTrue(com.example.ui.components.StartupTiming.LAUNCH_CHOOSER_DELAY_MS > 0L)
        assertEquals(
            com.example.ui.components.StartupTiming.SPLASH_DELAY_NORMAL_MS,
            com.example.ui.components.StartupTiming.splashDurationMs(reducedMotion = false)
        )
        assertEquals(
            com.example.ui.components.StartupTiming.SPLASH_DELAY_REDUCED_MS,
            com.example.ui.components.StartupTiming.splashDurationMs(reducedMotion = true)
        )
    }

    @Test
    fun themesInclude28PresetsAndAtLeast8HighContrastWithValidTokens() {
        val allThemes = com.example.ui.theme.UaoThemeId.entries
        assertEquals(34, allThemes.size)
        assertTrue(allThemes.count { it.isHighContrast } >= 8)

        allThemes.forEach { themeId ->
            val scheme = com.example.ui.theme.colorSchemeForTheme(themeId)
            val tokens = com.example.ui.theme.tokensForTheme(themeId)
            assertNotNull(scheme.primary)
            assertNotNull(scheme.background)
            assertNotNull(tokens.success)
            assertTrue("Theme ${themeId.name} label must not be blank", themeId.label.isNotBlank())
        }

        // Verify all 26 modules exist for the home screen directory
        assertEquals(26, com.example.core.models.ModuleType.entries.size)
    }
}
