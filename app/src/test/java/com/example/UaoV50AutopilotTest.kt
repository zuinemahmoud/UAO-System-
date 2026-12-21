package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.WavCodec
import com.example.core.autopilot.*
import com.example.core.dsp.AudioAnalyzer
import com.example.core.models.*
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * Comprehensive V5.0 Intelligent Audio Autopilot verification suite:
 * Covers all 16 functional scenarios requested in UAO V5.0 specification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UaoV50AutopilotTest {

    private lateinit var context: Context
    private lateinit var db: UaoDatabase
    private lateinit var storage: UaoStorageManager
    private lateinit var repository: UaoRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, UaoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storage = UaoStorageManager(context)
        storage.clearTemp()
        repository = UaoRepository(db, storage)
    }

    @After
    fun tearDown() {
        db.close()
        storage.clearTemp()
    }

    private fun writeCustomWav(
        name: String,
        sr: Int = 44100,
        ch: Int = 2,
        bits: Int = 24,
        seconds: Double = 1.5,
        dcOffset: Double = 0.0,
        amp1: Double = 0.25,
        freq1: Double = 440.0,
        amp2: Double = 0.08,
        freq2: Double = 6000.0,
        clipHard: Boolean = false,
        meta: MetadataDraft? = null
    ): AudioTrackItem {
        val file = storage.createUniqueMusicFile(name)
        val totalFrames = (sr * seconds).toLong()
        val buf = DoubleArray(1024 * ch)
        WavCodec.StreamingWavWriter(file, sr, ch, bits, dither = false, infoMetadata = meta).use { writer ->
            var off = 0L
            while (off < totalFrames) {
                val take = minOf(1024L, totalFrames - off).toInt()
                for (f in 0 until take) {
                    val t = (off + f).toDouble() / sr
                    var v = dcOffset + amp1 * sin(2.0 * PI * freq1 * t) + amp2 * sin(2.0 * PI * freq2 * t)
                    if (clipHard) v = v.coerceIn(-0.9999, 0.9999)
                    for (c in 0 until ch) {
                        buf[f * ch + c] = v
                    }
                }
                writer.writeInterleaved(buf, take)
                off += take
            }
        }
        val sha = PathSecurity.sha256(file)
        return AudioTrackItem(
            id = System.nanoTime(),
            displayName = file.name,
            filePath = file.absolutePath,
            format = "WAV",
            codec = "PCM",
            sampleRate = sr,
            bitDepth = bits,
            channels = ch,
            durationMs = (seconds * 1000).toLong(),
            sizeBytes = file.length(),
            sha256 = sha
        )
    }

    private fun fakeAnalysis(
        lufs: Double = -14.0,
        truePeak: Double = -1.2,
        crest: Double = 9.0,
        dc: Double = 0.0,
        clipping: Long = 0L,
        corr: Double = 0.95,
        bands: List<Double> = listOf(-28.0, -24.0, -22.0, -22.0, -22.0, -23.0, -24.0, -25.0, -26.0, -27.0)
    ): AnalysisResult = AnalysisResult(
        fileName = "test.wav",
        filePath = "/tmp/test.wav",
        format = "WAV",
        codec = "PCM",
        containerDetails = "WAV 24b",
        durationMs = 6000L,
        sampleRate = 44100,
        bitDepth = 24,
        channels = 2,
        bitrateKbps = 2116,
        sizeBytes = 102400L,
        samplePeakDbfs = truePeak,
        truePeakDbtp = truePeak,
        rmsDbfs = lufs - 1.0,
        lufsIntegrated = lufs,
        lufsShortTermMax = lufs + 1.0,
        loudnessRangeLu = 5.0,
        crestFactorDb = crest,
        dcOffsetDb = -70.0,
        dcOffsetLinear = dc,
        stereoCorrelation = corr,
        clippingSamples = clipping,
        clippingEvents = if (clipping > 0L) 3 else 0,
        silenceRegions = emptyList(),
        totalSilenceMs = 0L,
        spectrumBandsDb = bands,
        waveformPeaks = List(96) { 0.4f },
        sha256 = "abc",
        issues = emptyList()
    )

    @Test
    fun scenario01_cleanBalancedTrack_becomesValidNoOpWithSkippedExplanation() = runBlocking {
        // -14 LUFS clean tone with balanced HF/mid & zero clipping -> NO-OP
        val track = writeCustomWav("clean_balanced.wav", amp1 = 0.19, freq1 = 800.0, amp2 = 0.12, freq2 = 7500.0)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = track,
            prefs = AutopilotPreferences(
                level = AutomationLevel.AUTO_INTELLIGENT,
                goal = AutopilotGoal.STREAMING_RELEASE,
                includeFingerprint = true,
                generateMetadataCopyIfMissing = false
            ),
            allTracks = listOf(track)
        )
        assertTrue("Clean track should be flagged as valid audio no-op", res.plan.isValidNoOpAudio)
        assertEquals("COMPLETED_NO_OP", res.din.finalStatus)
        assertNull("No redundant DSP output file should be generated for clean no-op", res.finalOutputTrack)
        assertTrue("Source file integrity must be verified", res.din.sourceIntegrityOk)
        assertTrue("Skipped steps must explain why Clean & Master were skipped", res.din.skippedSteps.any { it.stepName.contains("Clean") })
        assertTrue(res.din.skippedSteps.any { it.stepName.contains("Master") })
    }

    @Test
    fun scenario02_noisyClippedDcTrack_repairsDefectsAndNeverSaturatesClippedInput() = runBlocking {
        val track = writeCustomWav(
            "clipped_dc.wav",
            dcOffset = 0.08,
            amp1 = 1.15,
            amp2 = 0.25,
            clipHard = true
        )
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = track,
            prefs = AutopilotPreferences(
                level = AutomationLevel.AUTO_INTELLIGENT,
                goal = AutopilotGoal.STREAMING_RELEASE,
                generateMetadataCopyIfMissing = false
            ),
            allTracks = listOf(track)
        )
        assertEquals("COMPLETED", res.din.finalStatus)
        assertTrue(res.din.initialDiagnosis.hasDcOffset)
        assertTrue(res.din.initialDiagnosis.hasClipping)
        assertNotNull(res.din.recommendedCleanOrMasterOutputCheck(res))
        assertEquals("Zero saturation must be used on clipped signal", "0.00", res.plan.recommendedMasterParams?.let { "%.2f".format(it.saturationDrive) } ?: "0.00")
        val after = res.din.afterMetrics!!
        assertTrue("True peak must be controlled <= -0.5 dBTP, got ${after.truePeakDbtp}", after.truePeakDbtp <= -0.5)
        assertTrue("DC offset must be eliminated, got ${after.dcOffsetLinear}", kotlin.math.abs(after.dcOffsetLinear) < 0.005)
        assertTrue(res.din.sourceIntegrityOk)
    }

    private fun DinReport.recommendedCleanOrMasterOutputCheck(res: AutopilotExecutionResult): File? =
        res.finalOutputTrack?.let { File(it.filePath) }

    @Test
    fun scenario03_alreadyMasteredTrack_skipsRemasteringUnlessForced() {
        val track = AudioTrackItem(1L, "mastered.wav", "/tmp/m.wav", format = "WAV", codec = "PCM", sampleRate = 48000, bitDepth = 24, channels = 2, durationMs = 5000, sizeBytes = 1000, sha256 = "abc")
        val masteredAnalysis = fakeAnalysis(lufs = -13.8, truePeak = -1.0, crest = 8.0)

        val defaultPlan = AutopilotDecisionEngine.buildPlan(
            track = track,
            analysis = masteredAnalysis,
            prefs = AutopilotPreferences(goal = AutopilotGoal.STREAMING_RELEASE, forceRemaster = false)
        )
        assertTrue(defaultPlan.diagnosis.isAlreadyMastered)
        assertNull("Already-mastered track must not be remastered automatically", defaultPlan.recommendedMasterParams)
        assertEquals(AutopilotStepStatus.SKIPPED, defaultPlan.steps.first { it.stepType == AutopilotStepType.MASTER }.status)

        val forcedPlan = AutopilotDecisionEngine.buildPlan(
            track = track,
            analysis = masteredAnalysis,
            prefs = AutopilotPreferences(goal = AutopilotGoal.STREAMING_RELEASE, forceRemaster = true)
        )
        assertNotNull("Forced remaster must plan mastering when explicitly requested", forcedPlan.recommendedMasterParams)
    }

    @Test
    fun scenario04_badTonalBalance_triggersCorrectiveEnhanceWithoutSaturation() {
        val track = AudioTrackItem(2L, "dull_boomy.wav", "/tmp/db.wav", format = "WAV", codec = "PCM", sampleRate = 44100, bitDepth = 24, channels = 2, durationMs = 5000, sizeBytes = 1000, sha256 = "def")
        val boomyDull = fakeAnalysis(
            lufs = -14.5,
            truePeak = -2.0,
            crest = 10.0,
            bands = listOf(-20.0, -14.0, -13.0, -15.0, -21.0, -22.0, -24.0, -36.0, -38.0, -40.0)
        )
        val plan = AutopilotDecisionEngine.buildPlan(track, boomyDull, AutopilotPreferences())
        assertTrue(plan.diagnosis.isTonallyImbalanced)
        assertTrue(plan.diagnosis.needsEnhance)
        assertNotNull(plan.recommendedEnhanceParams)
        assertTrue("Boomy lows should receive negative warmth cut", plan.recommendedEnhanceParams!!.warmthDb < 0f)
    }

    @Test
    fun scenario05_quietTrack_stagesLoudnessTowardGoalLufs() = runBlocking {
        val quiet = writeCustomWav("quiet_track.wav", amp1 = 0.03, freq1 = 500.0, amp2 = 0.02, freq2 = 5000.0)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = quiet,
            prefs = AutopilotPreferences(goal = AutopilotGoal.STREAMING_RELEASE, generateMetadataCopyIfMissing = false),
            allTracks = listOf(quiet)
        )
        assertTrue(res.din.initialDiagnosis.isTooQuiet)
        assertNotNull(res.finalOutputTrack)
        val beforeLufs = res.din.beforeMetrics.lufsIntegrated
        val after = res.din.afterMetrics!!
        val afterLufs = after.lufsIntegrated
        assertTrue("Quiet track LUFS ($beforeLufs) should rise noticeably -> $afterLufs", afterLufs > beforeLufs + 4.0)
        assertTrue("True peak must remain safe <= -0.5 dBTP", after.truePeakDbtp <= -0.5)
    }

    @Test
    fun scenario06_conversionOnlyGoal_skipsDspAndPreservesWavBitPerfect() = runBlocking {
        val track = writeCustomWav("raw_mix.wav", sr = 44100, bits = 24, amp1 = 0.04, clipHard = false)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = track,
            prefs = AutopilotPreferences(
                goal = AutopilotGoal.CONVERT_BIT_PERFECT_WAV,
                targetExportFormat = ExportFormat.WAV_24,
                preserveSourceSampleRate = true,
                generateMetadataCopyIfMissing = false
            ),
            allTracks = listOf(track)
        )
        assertEquals("COMPLETED", res.din.finalStatus)
        assertNull(res.plan.recommendedCleanParams)
        assertNull(res.plan.recommendedEnhanceParams)
        assertNull(res.plan.recommendedMasterParams)
        assertTrue(res.din.skippedSteps.any { it.stepName.contains("Clean") })
        assertTrue(res.din.skippedSteps.any { it.stepName.contains("Master") })
        assertNotNull(res.finalOutputTrack)
        val outFile = File(res.finalOutputTrack!!.filePath)
        val after = AudioAnalyzer.analyzeWav(outFile)
        assertEquals(44100, after.sampleRate)
        assertEquals(24, after.bitDepth)
    }

    @Test
    fun scenario07_incompleteMetadata_separatesConfirmedTagsFromProposedTags() = runBlocking {
        val track = writeCustomWav("session_draft_07.wav", amp1 = 0.05)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = track,
            prefs = AutopilotPreferences(
                goal = AutopilotGoal.ANALYZE_ONLY,
                generateMetadataCopyIfMissing = true
            ),
            existingMetadata = MetadataDraft(title = "", artist = "Suggested Artist", album = ""),
            allTracks = listOf(track)
        )
        assertTrue("Confirmed artist on blank WAV must stay empty", res.din.metadataReport.confirmedTags.artist.isEmpty())
        assertEquals("Suggested Artist", res.din.metadataReport.proposedTags.artist)
        assertTrue(res.din.metadataReport.proposedTags.title.isNotBlank())
    }

    @Test
    fun scenario08_coverMissingVsExisting_neverOverwritesExistingCover() {
        val track = AudioTrackItem(3L, "song.wav", "/tmp/s.wav", format = "WAV", codec = "PCM", sampleRate = 44100, bitDepth = 24, channels = 2, durationMs = 5000, sizeBytes = 1000, sha256 = "xyz")
        val a = fakeAnalysis()

        val withExistingCover = AutopilotDecisionEngine.buildPlan(
            track = track,
            analysis = a,
            prefs = AutopilotPreferences(autoGenerateCoverWhenMissing = true),
            hasExistingCover = true
        )
        val coverStep = withExistingCover.steps.first { it.stepType == AutopilotStepType.COVER }
        assertEquals(AutopilotStepStatus.SKIPPED, coverStep.status)
        assertTrue(coverStep.reason.contains("preserved", ignoreCase = true))

        val missingCover = AutopilotDecisionEngine.buildPlan(
            track = track,
            analysis = a,
            prefs = AutopilotPreferences(autoGenerateCoverWhenMissing = true),
            hasExistingCover = false
        )
        assertEquals(AutopilotStepStatus.PLANNED, missingCover.steps.first { it.stepType == AutopilotStepType.COVER }.status)
    }

    @Test
    fun scenario09_localFingerprintAndDuplicateDetection() = runBlocking {
        val t1 = writeCustomWav("song_a.wav", amp1 = 0.20, amp2 = 0.12)
        val copyFile = storage.createUniqueMusicFile("song_a_dup.wav")
        File(t1.filePath).copyTo(copyFile, overwrite = true)
        val t2 = t1.copy(id = t1.id + 1, displayName = copyFile.name, filePath = copyFile.absolutePath, sha256 = PathSecurity.sha256(copyFile))

        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = t1,
            prefs = AutopilotPreferences(goal = AutopilotGoal.ANALYZE_ONLY, includeFingerprint = true),
            allTracks = listOf(t1, t2)
        )
        assertTrue(res.din.fingerprintReport.executed)
        assertTrue(
            "Expected 16-hex grouped fingerprint code, got '${res.din.fingerprintReport.compactCode}'",
            res.din.fingerprintReport.compactCode.matches(Regex("[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}"))
        )
        assertEquals(64, res.din.fingerprintReport.signatureHex.length)
        assertTrue(res.din.fingerprintReport.duplicateFiles.contains(t2.displayName))
    }

    @Test
    fun scenario10_watermarkEmbedAndRealVerification() = runBlocking {
        val track = writeCustomWav("wm_source.wav", seconds = 2.0, amp1 = 0.08, amp2 = 0.05)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = track,
            prefs = AutopilotPreferences(
                goal = AutopilotGoal.STREAMING_RELEASE,
                includeWatermark = true,
                watermarkPayload = "UAO-V5-TEST",
                watermarkStrength = WatermarkStrength.STANDARD,
                generateMetadataCopyIfMissing = false
            ),
            allTracks = listOf(track)
        )
        assertTrue(res.din.watermarkReport.requested)
        assertTrue(res.din.watermarkReport.embedded)
        assertTrue("Embedded BPSK watermark must pass post-embed detection", res.din.watermarkReport.verified)
        assertEquals("COMPLETED", res.din.finalStatus)
    }

    @Test
    fun scenario11_qualityGuardian_detectsDegradationAndTriggersRollback() {
        val before = fakeAnalysis(
            lufs = -14.0,
            truePeak = -1.2,
            crest = 10.0,
            clipping = 0L,
            bands = listOf(-24.0, -22.0, -21.0, -20.0, -20.0, -21.0, -21.0, -20.0, -21.0, -22.0)
        )
        val dulledByClean = before.copy(
            spectrumBandsDb = listOf(-24.0, -22.0, -21.0, -20.0, -20.0, -21.0, -22.0, -29.0, -32.0, -35.0)
        )
        val cleanVerdict = QualityGuardian.evaluateStep(
            AutopilotStepType.CLEAN, before, dulledByClean, cleanParams = CleanParams()
        )
        assertFalse(cleanVerdict.accepted)
        assertTrue(cleanVerdict.triggerRollback)
        assertEquals(GuardianSeverity.ROLLBACK_REQUIRED, cleanVerdict.severity)
        assertNotNull(cleanVerdict.fallbackCleanParams)

        val clippedByMaster = before.copy(
            lufsIntegrated = -8.0,
            truePeakDbtp = 0.4,
            clippingSamples = 250L,
            crestFactorDb = 4.0
        )
        val masterVerdict = QualityGuardian.evaluateStep(
            AutopilotStepType.MASTER, before, clippedByMaster, masterParams = MasterParams()
        )
        assertFalse(masterVerdict.accepted)
        assertTrue(masterVerdict.triggerRollback)
        assertNotNull(masterVerdict.fallbackMasterParams)
    }

    @Test
    fun scenario12_albumBatchAuto_skipsCleanTrackAndNormalizesOutlier() {
        val cleanAlbumTrack = writeCustomWav("01_clean.wav", amp1 = 0.19, freq1 = 800.0, amp2 = 0.12, freq2 = 7500.0)
        val quietAlbumTrack = writeCustomWav("02_quiet.wav", amp1 = 0.025, freq1 = 700.0, amp2 = 0.018, freq2 = 6500.0)

        val albumPlan = ContextualAutoEngine.planAlbumBatchAuto(listOf(cleanAlbumTrack, quietAlbumTrack))
        assertEquals(2, albumPlan.trackCount)
        assertTrue("Clean coherent track should be skipped in album mode", albumPlan.items.first { it.track.id == cleanAlbumTrack.id }.isCleanNoOp)
        assertFalse("Quiet outlier track must be flagged for level alignment", albumPlan.items.first { it.track.id == quietAlbumTrack.id }.isCleanNoOp)
    }

    @Test
    fun scenario13_pauseAndResumeViaCheckpoint_completesWithoutReprocessingCompletedStage() = runBlocking {
        val noisyTrack = writeCustomWav("pause_resume.wav", dcOffset = 0.07, amp1 = 0.04, clipHard = false)

        // Run with PAUSED state before Master stage after Cleaning completes via explicit checkpoint test
        val cpWav = storage.createTempFile("cp_clean", "wav")
        WavCodec.generateSyntheticWav(cpWav, SyntheticSignalType.CALIBRATION_SINE, durationSeconds = 1.0)
        val cp = AutopilotCheckpoint(
            jobId = "cp_test_01",
            trackId = noisyTrack.id,
            trackName = noisyTrack.displayName,
            goalId = AutopilotGoal.STREAMING_RELEASE.id,
            automationLevel = AutomationLevel.AUTO_INTELLIGENT,
            currentWavPath = cpWav.absolutePath,
            completedStepNames = listOf(AutopilotStepType.CLEAN.name),
            status = "PAUSED"
        )
        AutopilotJobStore.saveCheckpoint(storage.tempDir, cp)
        val loaded = AutopilotJobStore.loadCheckpoint(storage.tempDir)
        assertNotNull(loaded)
        assertEquals("cp_test_01", loaded!!.jobId)

        val resumed = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = noisyTrack,
            prefs = AutopilotPreferences(goal = AutopilotGoal.STREAMING_RELEASE, generateMetadataCopyIfMissing = false),
            allTracks = listOf(noisyTrack),
            resumeCheckpoint = loaded
        )
        assertTrue(resumed.din.validations.any { it.contains("Resumed cleanly") })
        assertNull("Completed resume must clear checkpoint", AutopilotJobStore.loadCheckpoint(storage.tempDir))
    }

    @Test
    fun scenario14_insufficientStorageAndUnavailableEngines_handledGracefullyOffline() = runBlocking {
        val track = writeCustomWav("low_space.wav", amp1 = 0.1)
        var threwStorage = false
        try {
            AutopilotOrchestrator.runTrackAutopilot(
                repository = repository,
                track = track,
                prefs = AutopilotPreferences(),
                allTracks = listOf(track),
                simulatedStorageFreeMbOverride = 8L
            )
        } catch (e: IllegalStateException) {
            threwStorage = e.message?.contains("Insufficient storage") == true
        }
        assertTrue("Low headroom (< 32 MB) must refuse execution clearly", threwStorage)

        val tools = AudioToolRegistry.allTools()
        assertTrue(AudioToolRegistry.isExportFormatAvailable(ExportFormat.FLAC))
        assertTrue(AudioToolRegistry.isExportFormatAvailable(ExportFormat.MP3))
        assertTrue(AudioToolRegistry.isExportFormatAvailable(ExportFormat.OPUS))
        assertFalse(AudioToolRegistry.isExportFormatAvailable(ExportFormat.OGG_VORBIS))
        assertFalse(tools.first { it.id == "runtime_litert_lm" }.available)
        assertFalse(tools.first { it.id == "external_ffmpeg" }.available)
        assertTrue(tools.first { it.id == "uao_master_v9" }.offlineCapable)
    }

    @Test
    fun scenario15_dinReport_generatesSimpleSummaryTechnicalDossierJsonAndPdf() = runBlocking {
        val quiet = writeCustomWav("din_full.wav", amp1 = 0.03, amp2 = 0.02)
        val res = AutopilotOrchestrator.runTrackAutopilot(
            repository = repository,
            track = quiet,
            prefs = AutopilotPreferences(goal = AutopilotGoal.STREAMING_RELEASE, includeFingerprint = true),
            allTracks = listOf(quiet)
        )
        val summary = DinReportGenerator.buildUserSummary(res.din)
        val tech = DinReportGenerator.buildTechnicalDossierText(res.din)
        val json = res.din.toJsonObject()

        assertTrue(summary.contains("ÉTAPES IGNORÉES"))
        assertTrue(tech.contains("SKIPPED STEPS"))
        assertTrue(tech.contains("SHA-256 Before"))
        assertEquals("5.0", json.getString("din_version"))
        assertTrue(res.exportFiles.jsonFile.exists() && res.exportFiles.jsonFile.length() > 100L)
        assertTrue(res.exportFiles.pdfFile.exists() && res.exportFiles.pdfFile.length() > 100L)
    }

    @Test
    fun scenario16_uaoAiCompanion_parsesFrEnIntentsIntoValidatedCommands() {
        val spotify = UaoAiCompanionEngine.parseAndRespond("Prépare ce morceau pour Spotify")
        assertEquals(CompanionIntent.PREPARE_SPOTIFY, spotify.intent)
        assertEquals(AutopilotGoal.STREAMING_RELEASE, spotify.command?.autopilotPrefs?.goal)

        val gentle = UaoAiCompanionEngine.parseAndRespond("Master gently without crushing")
        assertEquals(CompanionIntent.GENTLE_MASTER, gentle.intent)
        assertEquals(AutopilotGoal.GENTLE_MASTER, gentle.command?.autopilotPrefs?.goal)

        val cleanOnly = UaoAiCompanionEngine.parseAndRespond("Nettoie uniquement les défauts audibles")
        assertEquals(CompanionIntent.CLEAN_AUDIBLE_ONLY, cleanOnly.intent)

        val convert = UaoAiCompanionEngine.parseAndRespond("Convert to WAV without modifying sound")
        assertEquals(CompanionIntent.CONVERT_BIT_PERFECT_WAV, convert.intent)
        assertEquals(AutopilotGoal.CONVERT_BIT_PERFECT_WAV, convert.command?.autopilotPrefs?.goal)

        val album = UaoAiCompanionEngine.parseAndRespond("Prepare the album coherently")
        assertEquals(CompanionIntent.PREPARE_ALBUM, album.intent)
        assertTrue(album.command?.runAlbumBatch == true)

        val whySkip = UaoAiCompanionEngine.parseAndRespond("Pourquoi tu n'as pas nettoyé ce fichier ?")
        assertEquals(CompanionIntent.EXPLAIN_SKIPPED_CLEAN, whySkip.intent)
        assertFalse(whySkip.usedCloudAi)

        val compare = UaoAiCompanionEngine.parseAndRespond("Compare avec l'original")
        assertEquals(CompanionIntent.COMPARE_ORIGINAL, compare.intent)
        assertTrue(compare.command?.openCompare == true)

        val resume = UaoAiCompanionEngine.parseAndRespond("Resume interrupted job", hasResumableCheckpoint = true)
        assertEquals(CompanionIntent.RESUME_INTERRUPTED, resume.intent)
        assertTrue(resume.command?.resumeJob == true)
    }
}
