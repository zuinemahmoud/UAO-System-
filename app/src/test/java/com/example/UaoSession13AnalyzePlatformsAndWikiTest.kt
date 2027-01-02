package com.example

import com.example.core.intelligence.PlatformComplianceEvaluator
import com.example.core.intelligence.PlatformFitStatus
import com.example.core.live.LiveAudioTelemetry
import com.example.core.models.AnalysisResult
import com.example.core.models.MasteringPlatformTarget
import com.example.core.models.ModuleType
import com.example.core.models.PlatformCategory
import com.example.core.playback.computeMusicDecibelSnapshot
import com.example.ui.components.JobPopupPhase
import com.example.ui.components.JobPopupSnapshot
import com.example.ui.components.computeTopProcessingGauge
import com.example.ui.screens.UAO_BEGINNER_TUTORIALS
import com.example.ui.screens.UAO_SPLASH_TIPS
import com.example.ui.screens.UAO_WIKI_ENTRIES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UaoSession13AnalyzePlatformsAndWikiTest {

    private fun fakeAnalysis(
        lufs: Double = -14.0,
        truePeak: Double = -1.2,
        lra: Double = 8.0
    ) = AnalysisResult(
        fileName = "master_check.wav",
        filePath = "/tmp/master_check.wav",
        format = "WAV",
        codec = "PCM 24-bit",
        containerDetails = "RIFF PCM",
        durationMs = 185_000L,
        sampleRate = 48000,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2304,
        sizeBytes = 53_280_000L,
        samplePeakDbfs = -1.4,
        truePeakDbtp = truePeak,
        rmsDbfs = -16.2,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 1.5,
        loudnessRangeLu = lra,
        crestFactorDb = 12.0,
        dcOffsetDb = -78.0,
        dcOffsetLinear = 0.00012,
        stereoCorrelation = 0.65,
        clippingSamples = 0L,
        clippingEvents = 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = List(10) { -18.0 },
        waveformPeaks = List(96) { 0.5f },
        sha256 = "0123456789abcdef",
        issues = emptyList()
    )

    @Test
    fun masteringPlatformTargetsInclude18GlobalPlatformsWithCompleteMetadata() {
        assertEquals(18, MasteringPlatformTarget.entries.size)
        PlatformCategory.entries.filter { it != PlatformCategory.ALL }.forEach { category ->
            val items = PlatformComplianceEvaluator.targetsForCategory(category)
            assertTrue("Category $category should not be empty", items.isNotEmpty())
        }
        assertEquals(18, PlatformComplianceEvaluator.targetsForCategory(PlatformCategory.ALL).size)
        assertEquals(6, PlatformComplianceEvaluator.defaultSelectedTargets.size)

        MasteringPlatformTarget.entries.forEach { target ->
            assertTrue("${target.name} shortCode blank", target.shortCode.isNotBlank())
            assertTrue("${target.name} region blank", target.region.isNotBlank())
            assertTrue("${target.name} codecNote blank", target.codecNote.isNotBlank())
            assertTrue("${target.name} normalizationRule blank", target.normalizationRule.isNotBlank())
            assertTrue("${target.name} LRA min >= max", target.recommendedLraMin < target.recommendedLraMax)
            assertTrue("${target.name} ceilingDbtp must be <= 0", target.ceilingDbtp <= 0f)
        }
    }

    @Test
    fun platformComplianceEvaluatorDetectsAllStatusBranches() {
        val unanalyzed = PlatformComplianceEvaluator.evaluate(MasteringPlatformTarget.SPOTIFY, null)
        assertEquals(PlatformFitStatus.UNANALYZED, unanalyzed.status)
        assertNull(unanalyzed.deltaLufs)
        assertNull(unanalyzed.estimatedNormalizationGainDb)

        val compliant = PlatformComplianceEvaluator.evaluate(
            MasteringPlatformTarget.SPOTIFY,
            fakeAnalysis(lufs = -14.0, truePeak = -1.2, lra = 8.5)
        )
        assertEquals(PlatformFitStatus.COMPLIANT, compliant.status)
        assertNotNull(compliant.deltaLufs)
        assertEquals(0.0, compliant.deltaLufs!!, 0.01)

        val highTp = PlatformComplianceEvaluator.evaluate(
            MasteringPlatformTarget.APPLE_MUSIC,
            fakeAnalysis(lufs = -16.0, truePeak = -0.3, lra = 9.0)
        )
        assertEquals(PlatformFitStatus.TRUE_PEAK_HIGH, highTp.status)

        val loudDelta = PlatformComplianceEvaluator.evaluate(
            MasteringPlatformTarget.EBU_BROADCAST,
            fakeAnalysis(lufs = -14.0, truePeak = -1.2, lra = 9.0)
        )
        assertEquals(PlatformFitStatus.LOUDNESS_DELTA, loudDelta.status)
        assertEquals(-9.0, loudDelta.estimatedNormalizationGainDb!!, 0.01)

        val lraMismatch = PlatformComplianceEvaluator.evaluate(
            MasteringPlatformTarget.BEATPORT_DJ,
            fakeAnalysis(lufs = -8.5, truePeak = -0.8, lra = 13.0)
        )
        assertEquals(PlatformFitStatus.LRA_OUT_OF_RANGE, lraMismatch.status)

        val bandcamp = PlatformComplianceEvaluator.evaluate(
            MasteringPlatformTarget.BANDCAMP,
            fakeAnalysis(lufs = -11.0, truePeak = -1.2, lra = 8.0)
        )
        assertEquals(0.0, bandcamp.estimatedNormalizationGainDb!!, 0.001)
    }

    @Test
    fun wikiAndGuideReflectLatestStudioFeaturesWithoutFirebase() {
        assertTrue(UAO_WIKI_ENTRIES.any { it.topic.contains("Visualizer Studio", ignoreCase = true) })
        assertTrue(UAO_WIKI_ENTRIES.any { it.beginner.contains("pentagramme", ignoreCase = true) })
        assertTrue(UAO_WIKI_ENTRIES.any { it.beginner.contains("Workflow", ignoreCase = true) })
        assertTrue(UAO_WIKI_ENTRIES.none { it.topic.contains("firebase", ignoreCase = true) })

        assertEquals(12, UAO_BEGINNER_TUTORIALS.size)
        val analyzeTut = UAO_BEGINNER_TUTORIALS.first { it.id == 11 }
        assertEquals(ModuleType.ANALYZE, analyzeTut.module)
        assertTrue(analyzeTut.titleFr.contains("18 Plateformes"))
        assertTrue(analyzeTut.titleAr.isNotBlank())

        val liveTut = UAO_BEGINNER_TUTORIALS.first { it.id == 12 }
        assertEquals(ModuleType.LIVE_CONSOLE, liveTut.module)
        assertTrue(liveTut.bodyFr.contains("workflow", ignoreCase = true))
    }

    @Test
    fun splashScreenHasCleanCenterWithSquareEnterAndBottomCredits() {
        val splashSource = resolveProjectFile("src/main/java/com/example/ui/components/StartupAndPortableOverlays.kt")
            .readText()
            .substringAfter("fun MfthSplashOverlay(")
            .substringBefore("fun FirstLaunchOnboardingDialog(")

        // Center keeps only Pentagram, UAO System, and lower-height square-edged ENTRER button
        assertTrue(splashSource.contains("PentagramEmblem("))
        assertTrue(splashSource.contains("append(\"UAO \")"))
        assertTrue(splashSource.contains("append(\"System\")"))
        assertTrue(splashSource.contains(".height(60.dp)"))
        assertTrue(splashSource.contains("shape = RoundedCornerShape(6.dp)"))
        assertTrue(splashSource.contains("text = \"ENTRER\""))

        // Center no longer displays MFTH badges or Founder pill in the middle
        assertTrue(!splashSource.contains("splash_brand_mfth_badge"))
        assertTrue(!splashSource.contains("splash_brand_mfth"))
        assertTrue(!splashSource.contains("splash_founder_badge"))

        // Bottom credits remain intact without MUSIC FROM THE HEART
        assertTrue(splashSource.contains("splash_credits_block"))
        assertTrue(!splashSource.contains("MUSIC FROM THE HEART"))
        assertTrue(splashSource.contains("Developed by MFTH Studio"))
        assertTrue(splashSource.contains("Founder: Mahmoud Zuine · Made in Morocco"))
    }

    @Test
    fun musicDecibelMeterComputesRealDbfsFromLiveAndWaveformPeaks() {
        val idle = computeMusicDecibelSnapshot(
            hasTrack = false,
            isPlaying = false,
            progress = 0f,
            volume = 1f,
            gainCompensationDb = 0f,
            waveformPeaks = null,
            knownLufs = null,
            livePlaying = false,
            liveTelemetry = null
        )
        assertEquals(0f, idle.gaugeFraction, 0.001f)
        assertEquals("— dB", idle.compactLabel)
        assertNull(idle.peakDbfs)

        val liveSnap = computeMusicDecibelSnapshot(
            hasTrack = true,
            isPlaying = false,
            progress = 0.2f,
            volume = 1f,
            gainCompensationDb = 0f,
            waveformPeaks = null,
            knownLufs = null,
            livePlaying = true,
            liveTelemetry = LiveAudioTelemetry(
                peakL = 0.5f,
                peakR = 0.25f,
                rmsL = 0.25f,
                rmsR = 0.25f
            )
        )
        assertTrue(liveSnap.isLiveActive)
        assertEquals("LIVE", liveSnap.sourceLabel)
        assertEquals(-6.02f, liveSnap.peakDbfs!!, 0.1f)
        assertTrue(liveSnap.gaugeFraction in 0.85f..0.95f)

        val pcmSnap = computeMusicDecibelSnapshot(
            hasTrack = true,
            isPlaying = true,
            progress = 0.5f,
            volume = 1f,
            gainCompensationDb = 0f,
            waveformPeaks = floatArrayOf(0.05f, 0.5f, 0.1f),
            knownLufs = -14.0,
            livePlaying = false,
            liveTelemetry = null
        )
        assertEquals("PCM", pcmSnap.sourceLabel)
        assertEquals(-6.02f, pcmSnap.peakDbfs!!, 0.1f)
        assertTrue(pcmSnap.compactLabel.contains("dB"))
    }

    @Test
    fun dockedBottomPlayerIntegratesWithBottomNavAndPlatforms() {
        val mainSource = resolveProjectFile("src/main/java/com/example/MainActivity.kt").readText()
        assertTrue(mainSource.contains("DockedBottomPlayer("))
        assertTrue(mainSource.contains("renderDockedBottomPlayer("))

        val dockedSource = resolveProjectFile("src/main/java/com/example/ui/components/DockedBottomPlayer.kt").readText()
        assertTrue(dockedSource.contains("CompactDecibelGaugePill("))
        assertTrue(dockedSource.contains("docked_player_db_gauge"))
        assertTrue(dockedSource.contains("docked_player_platforms_card"))
        assertTrue(dockedSource.contains("PlatformComplianceEvaluator"))
        assertTrue(dockedSource.contains("ACTIONS RAPIDES"))
    }

    @Test
    fun minecraftSplashTipsAllMatchWikiEntriesAndGateAfterFirstUse() {
        assertEquals(16, UAO_SPLASH_TIPS.size)
        assertEquals(16, UAO_SPLASH_TIPS.map { it.id }.distinct().size)

        UAO_SPLASH_TIPS.forEach { tip ->
            assertTrue("Tip ${tip.id} quote blank", tip.quote.isNotBlank())
            assertTrue("Tip ${tip.id} subHint blank", tip.subHint.isNotBlank())
            assertTrue("Tip ${tip.id} wikiQuery blank", tip.wikiQuery.isNotBlank())

            val q = tip.wikiQuery.trim().lowercase()
            val matches = UAO_WIKI_ENTRIES.filter { entry ->
                entry.topic.lowercase().contains(q) ||
                    entry.beginner.lowercase().contains(q) ||
                    entry.technical.lowercase().contains(q)
            }
            assertTrue(
                "Splash tip #${tip.id} wikiQuery '${tip.wikiQuery}' must match at least 1 WikiEntry",
                matches.isNotEmpty()
            )
        }

        val splashSource = resolveProjectFile("src/main/java/com/example/ui/components/StartupAndPortableOverlays.kt").readText()
        assertTrue(splashSource.contains("showSplashTips: Boolean = false"))
        assertTrue(splashSource.contains("if (showSplashTips && UAO_SPLASH_TIPS.isNotEmpty())"))
        assertTrue(splashSource.contains("splash_minecraft_tip_card"))
        assertTrue(splashSource.contains("splash_minecraft_quote"))
        assertTrue(splashSource.contains("splash_tip_open_wiki"))
        assertTrue(splashSource.contains("splash_tip_next"))

        val mainSource = resolveProjectFile("src/main/java/com/example/MainActivity.kt").readText()
        assertTrue(mainSource.contains("showSplashTips = prefs.setupCompleted"))
        assertTrue(mainSource.contains("helpAboutInitialQuery = wikiQuery"))
        assertTrue(mainSource.contains("initialQuery = helpAboutInitialQuery"))
        assertTrue(mainSource.contains("viewModel.markFirstUseCompleted()"))
    }

    @Test
    fun unifiedTopCommandBarReplacesFloatingPopupAndGroupsAllModuleTopButtons() {
        // 1. Gauge calculation across idle, pending, output-ready, running (det/indet), and terminal states
        val idle = computeTopProcessingGauge(snapshot = null, pendingActionCount = 0, hasLatestOutput = false)
        assertEquals("Prêt", idle.valueText)
        assertEquals(0f, idle.fraction, 0.001f)
        assertFalse(idle.isRunning)

        val pending = computeTopProcessingGauge(snapshot = null, pendingActionCount = 3, hasLatestOutput = false)
        assertEquals("3 file", pending.valueText)

        val outputReady = computeTopProcessingGauge(snapshot = null, pendingActionCount = 0, hasLatestOutput = true)
        assertEquals("Rendu prêt", outputReady.valueText)
        assertEquals(1f, outputReady.fraction, 0.001f)

        val runningDet = computeTopProcessingGauge(
            snapshot = JobPopupSnapshot(
                id = "job1",
                title = "Master V9",
                typeLabel = "Master",
                stage = "Limiter 4x",
                progressFraction = 0.64f,
                phase = JobPopupPhase.RUNNING,
                startedAtMs = 1_000L
            ),
            pendingActionCount = 0,
            hasLatestOutput = false
        )
        assertTrue(runningDet.isRunning)
        assertFalse(runningDet.indeterminate)
        assertEquals("64 %", runningDet.valueText)
        assertEquals(0.64f, runningDet.fraction, 0.001f)

        val runningIndet = computeTopProcessingGauge(
            snapshot = JobPopupSnapshot(
                id = "job2",
                title = "Analyse",
                typeLabel = "Analyse",
                stage = "FFT",
                progressFraction = null,
                phase = JobPopupPhase.RUNNING,
                startedAtMs = 1_000L
            ),
            pendingActionCount = 0,
            hasLatestOutput = false
        )
        assertTrue(runningIndet.isRunning)
        assertTrue(runningIndet.indeterminate)
        assertEquals("Actif", runningIndet.valueText)

        val completed = computeTopProcessingGauge(
            snapshot = JobPopupSnapshot(
                id = "job3",
                title = "Export",
                typeLabel = "Export",
                stage = "OK",
                progressFraction = 1f,
                phase = JobPopupPhase.COMPLETED,
                startedAtMs = 1_000L
            ),
            pendingActionCount = 0,
            hasLatestOutput = true
        )
        assertEquals("100 %", completed.valueText)
        assertEquals(JobPopupPhase.COMPLETED, completed.phase)

        // 2. MainActivity uses UnifiedTopCommandBar + LocalStudioHeaderActionsRegistry, no TopJobPopupOverlay
        val mainSource = resolveProjectFile("src/main/java/com/example/MainActivity.kt").readText()
        assertTrue(mainSource.contains("UnifiedTopCommandBar("))
        assertTrue(mainSource.contains("LocalStudioHeaderActionsRegistry"))
        assertFalse(mainSource.contains("TopJobPopupOverlay("))
        assertFalse(mainSource.contains("TopBarActionIconButton("))

        // 3. UnifiedTopCommandBar cleanly separates Principales, Outils & IA, Traitement Gauge, and Module Actions
        val unifiedSource = resolveProjectFile("src/main/java/com/example/ui/components/UnifiedTopCommandBar.kt").readText()
        assertTrue(unifiedSource.contains("unified_top_command_bar"))
        assertTrue(unifiedSource.contains("unified_top_progress_gauge"))
        assertTrue(unifiedSource.contains("unified_top_primary_section"))
        assertTrue(unifiedSource.contains("unified_top_tools_section"))
        assertTrue(unifiedSource.contains("unified_top_module_actions_section"))
        assertTrue(unifiedSource.contains("AnimatedProcessingIcon"))
        assertTrue(unifiedSource.contains("AnimatedMicWaveIcon"))
        assertTrue(unifiedSource.contains("AnimatedStudioGearIcon"))

        // 4. All 7 module screens use unified moduleActions instead of scattered header actions
        val moduleScreens = listOf(
            "src/main/java/com/example/ui/screens/DashboardScreen.kt",
            "src/main/java/com/example/ui/screens/LibraryScreen.kt",
            "src/main/java/com/example/ui/screens/ModulesHubScreen.kt",
            "src/main/java/com/example/ui/screens/SimpleModeScreen.kt",
            "src/main/java/com/example/ui/screens/CoverStudioScreen.kt",
            "src/main/java/com/example/ui/screens/QuickActionModuleScreen.kt",
            "src/main/java/com/example/ui/screens/OptionsScreen.kt"
        )
        moduleScreens.forEach { path ->
            val text = resolveProjectFile(path).readText()
            assertTrue("$path should register moduleActions into UnifiedTopCommandBar", text.contains("moduleActions = listOf("))
        }
    }

    private fun resolveProjectFile(relative: String): File {
        val direct = File(relative)
        if (direct.exists()) return direct
        val fromRoot = File("app/$relative")
        assertTrue("Missing file $relative", fromRoot.exists())
        return fromRoot
    }
}
