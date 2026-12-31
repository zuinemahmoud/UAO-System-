package com.example.core.autopilot

import com.example.core.ai.SmartAutoEngine
import com.example.core.models.*
import kotlin.math.abs

enum class AutomationLevel(val label: String, val subtitle: String) {
    AUTO_ANALYZE("Auto Analyse", "Inspect, diagnose & propose plan without modifying files"),
    AUTO_EXECUTE("Auto Execute", "Execute approved steps with post-render QA verification"),
    AUTO_INTELLIGENT("Auto Intelligent", "Measure -> Decide -> Act -> Verify -> Rollback/Adapt -> Deliver DIN")
}

enum class AutopilotGoal(
    val id: String,
    val label: String,
    val description: String
) {
    STREAMING_RELEASE(
        "streaming_release",
        "Streaming Release (-14 LUFS)",
        "Spotify / YouTube ready with -1.0 dBTP true-peak guard"
    ),
    GENTLE_MASTER(
        "gentle_master",
        "Gentle Master",
        "Dynamic preservation without aggressive limiting or saturation"
    ),
    CLEAN_AUDIBLE_ONLY(
        "clean_audible_only",
        "Clean Audible Defects Only",
        "Repairs DC offset, rumble, hum, clicks or clipping only when detected"
    ),
    CONVERT_BIT_PERFECT_WAV(
        "convert_bit_perfect_wav",
        "Bit-Perfect WAV Export",
        "Exports clean PCM WAV without unnecessary DSP or resampling"
    ),
    PODCAST_VOICE(
        "podcast_voice",
        "Voice / Podcast (-16 LUFS)",
        "Speech-focused cleanup, clarity & broadcast loudness"
    ),
    ALBUM_PREPARE(
        "album_prepare",
        "Album Coherence",
        "Balances multi-track loudness cleanly while skipping intact tracks"
    ),
    ANALYZE_ONLY(
        "analyze_only",
        "Diagnostic Only",
        "Full BS.1770-4, spectrum, fingerprint & metadata audit without DSP writes"
    )
}

enum class AutopilotStepType(val title: String, val engineId: String) {
    ANALYZE("Initial Technical Analysis", "uao_analyzer_bs1770"),
    CLEAN("Targeted Defect Cleaning", "uao_cleaner"),
    ENHANCE("Tonal Balance Enhancement", "uao_enhancer"),
    MASTER("Loudness & True-Peak Mastering", "uao_master_v9"),
    METADATA("Metadata Audit & Safe Copy", "uao_metadata_riff"),
    COVER("Cover Artwork Check", "uao_cover_studio"),
    FINGERPRINT("Local Acoustic Fingerprint", "uao_fingerprinter_fft"),
    WATERMARK("Digital Watermark & Verify", "uao_watermarker_bpsk"),
    EXPORT("Format Conversion & Post-Decode QA", "uao_converter_wav_aac")
}

enum class AutopilotStepStatus {
    PLANNED,
    SKIPPED,
    RUNNING,
    COMPLETED,
    ROLLED_BACK,
    NEEDS_VALIDATION,
    FAILED
}

data class AutopilotPlanStep(
    val stepType: AutopilotStepType,
    val status: AutopilotStepStatus,
    val reason: String,
    val exactParameters: Map<String, String> = emptyMap(),
    val fallbackNote: String? = null,
    val durationMs: Long = 0L
)

data class AutopilotPreferences(
    val level: AutomationLevel = AutomationLevel.AUTO_INTELLIGENT,
    val goal: AutopilotGoal = AutopilotGoal.STREAMING_RELEASE,
    val forceRemaster: Boolean = false,
    val includeFingerprint: Boolean = true,
    val includeWatermark: Boolean = false,
    val watermarkPayload: String = "UAO-OWNER-2026",
    val watermarkStrength: WatermarkStrength = WatermarkStrength.STANDARD,
    val targetExportFormat: ExportFormat = ExportFormat.WAV_24,
    val targetExportQuality: ExportQualityLevel = ExportQualityLevel.VERY_HIGH,
    val preserveSourceSampleRate: Boolean = true,
    val generateMetadataCopyIfMissing: Boolean = true,
    val autoGenerateCoverWhenMissing: Boolean = false,
    val userArtworkUri: String = ""
)

data class SignalDiagnosis(
    val signalProfile: String,
    val confidencePercent: Int,
    val isCleanBalanced: Boolean,
    val isAlreadyMastered: Boolean,
    val needsCleaning: Boolean,
    val needsEnhance: Boolean,
    val needsMastering: Boolean,
    val hasClipping: Boolean,
    val hasDcOffset: Boolean,
    val hasSubRumbleOrHum: Boolean,
    val hasClicksOrNoise: Boolean,
    val isOverCompressed: Boolean,
    val isTooQuiet: Boolean,
    val isTonallyImbalanced: Boolean,
    val hasNegativePhase: Boolean,
    val hasSpectralProminence: Boolean = false,
    val detectedDefects: List<String>,
    val tonalSummary: String
)

data class AutopilotPlan(
    val trackId: Long,
    val trackName: String,
    val level: AutomationLevel,
    val goal: AutopilotGoal,
    val diagnosis: SignalDiagnosis,
    val isValidNoOpAudio: Boolean,
    val noOpReason: String?,
    val recommendedCleanParams: CleanParams?,
    val recommendedEnhanceParams: EnhanceParams?,
    val recommendedMasterParams: MasterParams?,
    val recommendedExportParams: ExportParams?,
    val steps: List<AutopilotPlanStep>,
    val warnings: List<String>
)

/**
 * Deterministic Decision Engine for UAO V5.0 Autopilot.
 * Reuses [SmartAutoEngine.analyzeAndRecommend] and strictly enforces:
 * - Zero processing on genuinely clean balanced tracks unless requested/forced (valid NO-OP).
 * - Already-mastered tracks are protected from redundant remastering.
 * - Clipped or over-compressed inputs never receive saturation-heavy presets.
 * - Conversion-only requests skip Cleaning / Enhance / Master completely.
 * - Existing metadata and cover art are never overwritten blindly.
 */
object AutopilotDecisionEngine {

    fun diagnose(
        analysis: AnalysisResult,
        track: AudioTrackItem? = null,
        goal: AutopilotGoal = AutopilotGoal.STREAMING_RELEASE
    ): SignalDiagnosis {
        val smart = SmartAutoEngine.analyzeAndRecommend(analysis, track)
        val hasClipping = analysis.clippingSamples > 0L || analysis.truePeakDbtp > -0.1
        val hasDcOffset = abs(analysis.dcOffsetLinear) > 0.005
        val hasPhase = analysis.channels >= 2 && analysis.stereoCorrelation < 0.0
        val isOverCompressed = analysis.lufsIntegrated > -9.5 || analysis.crestFactorDb < 6.0

        val targetLufs = when (goal) {
            AutopilotGoal.PODCAST_VOICE -> -16.0
            AutopilotGoal.GENTLE_MASTER -> -14.5
            else -> smart.suggestedTargetLufs.toDouble()
        }

        val bands = analysis.spectrumBandsDb
        var isDull = false
        var isBoomy = false
        var hasSpectralProminence = false
        var promBandLabel = ""
        var promExcess = 0.0
        var lowMidAvg = -40.0
        var highAvg = -40.0
        if (bands.size >= 10) {
            lowMidAvg = bands.subList(1, 4).average()
            val midAvg = bands.subList(4, 7).average()
            highAvg = bands.subList(7, 10).average()
            isDull = (midAvg - highAvg) > 10.5 || (lowMidAvg - highAvg) > 13.0
            isBoomy = (bands[0] > bands[4] + 8.5) || (lowMidAvg > bands[5] + 7.5)
            val activeBands = bands.filter { it > -65.0 }
            if (activeBands.size >= 4) {
                val maxIdx = bands.indices.maxByOrNull { bands[it] } ?: 0
                promExcess = (bands[maxIdx] - activeBands.average()).coerceAtLeast(0.0)
                if (promExcess > 9.0) {
                    hasSpectralProminence = true
                    val bandLabels = listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
                    promBandLabel = bandLabels[maxIdx]
                }
            }
        }
        val hasSubRumbleOrHum = bands.size >= 4 && (bands[0] > bands[3] + 8.5 || (bands.size >= 2 && bands[0] > bands[1] + 5.5))
        val hasClicksOrNoise = analysis.clippingEvents >= 3 && hasClipping

        val needsCleaning = hasClipping || hasDcOffset || hasSubRumbleOrHum || hasClicksOrNoise || hasSpectralProminence
        val isAlreadyMastered = !hasClipping &&
            !hasDcOffset &&
            !hasPhase &&
            !hasSpectralProminence &&
            analysis.lufsIntegrated in -16.5..-10.0 &&
            analysis.truePeakDbtp <= -0.35 &&
            analysis.crestFactorDb >= 5.5

        val isTooQuiet = analysis.lufsIntegrated < (targetLufs - 2.5)
        val isTonallyImbalanced = (isDull || isBoomy) && !hasClipping && !isOverCompressed
        val isCleanBalanced = !needsCleaning &&
            !hasPhase &&
            !isOverCompressed &&
            !isTooQuiet &&
            !isTonallyImbalanced &&
            analysis.lufsIntegrated in -18.5..-10.5 &&
            analysis.truePeakDbtp <= -0.5

        val needsEnhance = isTonallyImbalanced && !isOverCompressed
        val needsMastering = when {
            goal == AutopilotGoal.ANALYZE_ONLY -> false
            goal == AutopilotGoal.CLEAN_AUDIBLE_ONLY -> false
            goal == AutopilotGoal.CONVERT_BIT_PERFECT_WAV -> false
            isAlreadyMastered -> false
            isCleanBalanced -> false
            isOverCompressed && analysis.truePeakDbtp > -0.3 -> true // Safety ceiling fix only
            isTooQuiet || abs(analysis.lufsIntegrated - targetLufs) > 2.2 -> true
            else -> false
        }

        val defects = buildList {
            if (hasClipping) add("Clipping / True Peak high (${analysis.clippingSamples} samples, ${"%.2f".format(analysis.truePeakDbtp)} dBTP)")
            if (hasDcOffset) add("DC offset (${"%.4f".format(analysis.dcOffsetLinear)} linear)")
            if (hasSubRumbleOrHum) add("Low-frequency rumble excess (31 Hz band elevated)")
            if (hasSpectralProminence) add("Spectral prominence around $promBandLabel (+${"%.1f".format(promExcess)} dB vs mean)")
            if (hasPhase) add("Negative stereo correlation (${"%.2f".format(analysis.stereoCorrelation)})")
            if (isOverCompressed) add("Over-compressed / low crest (${"%.1f".format(analysis.crestFactorDb)} dB crest)")
            if (isTooQuiet) add("Low integrated loudness (${"%.1f".format(analysis.lufsIntegrated)} LUFS)")
            if (isDull) add("Muted high-frequency balance (bands 8–16 kHz low)")
            if (isBoomy) add("Low-mid mud / sub buildup")
        }

        val tonalSummary = when {
            isBoomy && isDull -> "Warm/Boomy lows with dull highs"
            isBoomy -> "Low-mid buildup"
            isDull -> "High-frequency roll-off / dull"
            hasSpectralProminence -> "Resonant spike around $promBandLabel (+${"%.1f".format(promExcess)} dB)"
            else -> "Balanced spectral envelope (${"%.1f".format(lowMidAvg)} dB low-mid / ${"%.1f".format(highAvg)} dB air)"
        }

        return SignalDiagnosis(
            signalProfile = smart.signalProfile,
            confidencePercent = smart.confidencePercent,
            isCleanBalanced = isCleanBalanced,
            isAlreadyMastered = isAlreadyMastered,
            needsCleaning = needsCleaning,
            needsEnhance = needsEnhance,
            needsMastering = needsMastering,
            hasClipping = hasClipping,
            hasDcOffset = hasDcOffset,
            hasSubRumbleOrHum = hasSubRumbleOrHum,
            hasClicksOrNoise = hasClicksOrNoise,
            isOverCompressed = isOverCompressed,
            isTooQuiet = isTooQuiet,
            isTonallyImbalanced = isTonallyImbalanced,
            hasNegativePhase = hasPhase,
            hasSpectralProminence = hasSpectralProminence,
            detectedDefects = defects,
            tonalSummary = tonalSummary
        )
    }

    fun buildPlan(
        track: AudioTrackItem,
        analysis: AnalysisResult,
        prefs: AutopilotPreferences,
        existingMetadata: MetadataDraft = MetadataDraft(),
        hasExistingCover: Boolean = false,
        availability: EngineAvailability = EngineAvailability(),
        albumTargetLufs: Float? = null
    ): AutopilotPlan {
        val diag = diagnose(analysis, track, prefs.goal)
        val steps = mutableListOf<AutopilotPlanStep>()
        val warnings = mutableListOf<String>()

        steps.add(
            AutopilotPlanStep(
                stepType = AutopilotStepType.ANALYZE,
                status = AutopilotStepStatus.COMPLETED,
                reason = "Measured BS.1770-4 loudness (${"%.1f".format(analysis.lufsIntegrated)} LUFS), 4x True Peak (${"%.2f".format(analysis.truePeakDbtp)} dBTP), FFT-1024, DC & stereo correlation.",
                exactParameters = mapOf(
                    "lufs" to "%.2f".format(analysis.lufsIntegrated),
                    "truePeakDbtp" to "%.2f".format(analysis.truePeakDbtp),
                    "clippingSamples" to "${analysis.clippingSamples}",
                    "sampleRate" to "${analysis.sampleRate}"
                )
            )
        )

        if (prefs.goal == AutopilotGoal.ANALYZE_ONLY || prefs.level == AutomationLevel.AUTO_ANALYZE) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.CLEAN,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only ${prefs.level.label} / ${prefs.goal.label} mode: no audio modification performed."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.ENHANCE,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only mode: enhancement not executed."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.MASTER,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only mode: mastering not executed."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.EXPORT,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only mode: original audio kept untouched."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.METADATA,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only mode: metadata tags audited without writing a modified copy."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.COVER,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only mode: cover artwork checked without modification."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.FINGERPRINT,
                    status = if (prefs.includeFingerprint) AutopilotStepStatus.PLANNED else AutopilotStepStatus.SKIPPED,
                    reason = if (prefs.includeFingerprint) "Read-only local FFT acoustic signature & SHA-256 duplicate check." else "Local acoustic fingerprinting disabled."
                )
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.WATERMARK,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Read-only mode: digital watermark embedding skipped."
                )
            )
            return AutopilotPlan(
                trackId = track.id,
                trackName = track.displayName,
                level = prefs.level,
                goal = prefs.goal,
                diagnosis = diag,
                isValidNoOpAudio = true,
                noOpReason = "Read-only diagnostic complete.",
                recommendedCleanParams = null,
                recommendedEnhanceParams = null,
                recommendedMasterParams = null,
                recommendedExportParams = null,
                steps = steps,
                warnings = warnings
            )
        }

        val conversionOnly = prefs.goal == AutopilotGoal.CONVERT_BIT_PERFECT_WAV
        val cleanOnly = prefs.goal == AutopilotGoal.CLEAN_AUDIBLE_ONLY

        // 1. CLEANING decision
        var cleanParams: CleanParams? = null
        if (conversionOnly) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.CLEAN,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Bit-perfect conversion goal requested: audio restoration skipped to keep PCM untouched."
                )
            )
        } else if (!diag.needsCleaning) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.CLEAN,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Track has no DC offset, clipping, hum, rumble, or spectral prominence defect; cleaning skipped to avoid degrading highs or transients."
                )
            )
        } else {
            val humHint = track.displayName.contains("hum", ignoreCase = true)
            val clickHint = diag.hasClicksOrNoise || track.displayName.contains("click", ignoreCase = true)
            cleanParams = CleanParams(
                removeDcOffset = diag.hasDcOffset,
                highPassEnabled = diag.hasSubRumbleOrHum || diag.hasDcOffset,
                highPassHz = if (diag.hasSubRumbleOrHum) 30f else 24f,
                deHumEnabled = humHint,
                deHumHz = 50,
                deClipEnabled = diag.hasClipping,
                clickRepairEnabled = clickHint,
                clickSensitivity = 0.60f,
                noiseGateEnabled = false,
                trimEdges = false,
                spectralProminenceEnabled = diag.hasSpectralProminence,
                spectralProminenceStrength = if (diag.hasSpectralProminence) 0.68f else 0.65f,
                spectralProminenceThresholdDb = 6.0f
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.CLEAN,
                    status = AutopilotStepStatus.PLANNED,
                    reason = "Detected audible/technical defect(s): ${diag.detectedDefects.joinToString("; ")}.",
                    exactParameters = mapOf(
                        "removeDcOffset" to "${cleanParams.removeDcOffset}",
                        "highPassHz" to "${cleanParams.highPassHz.toInt()}",
                        "deClipEnabled" to "${cleanParams.deClipEnabled}",
                        "clickRepairEnabled" to "${cleanParams.clickRepairEnabled}",
                        "spectralProminenceEnabled" to "${cleanParams.spectralProminenceEnabled}",
                        "noiseGateEnabled" to "false"
                    )
                )
            )
        }

        // 2. ENHANCE decision
        var enhanceParams: EnhanceParams? = null
        if (conversionOnly || cleanOnly) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.ENHANCE,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Skipped per goal (${prefs.goal.label}): only ${if (conversionOnly) "format export" else "defect repair"} requested."
                )
            )
        } else if (!diag.needsEnhance) {
            val reason = when {
                diag.hasClipping || diag.isOverCompressed -> "Skipped: signal is already hot/clipped; harmonic exciter would add distortion."
                else -> "Skipped: spectral balance is already even (${diag.tonalSummary})."
            }
            steps.add(AutopilotPlanStep(AutopilotStepType.ENHANCE, AutopilotStepStatus.SKIPPED, reason))
        } else {
            val isBoomy = analysis.spectrumBandsDb.size >= 6 &&
                analysis.spectrumBandsDb.subList(1, 4).average() > analysis.spectrumBandsDb[5] + 6.5
            enhanceParams = EnhanceParams(
                profileName = if (diag.signalProfile.contains("Voice")) "Voice / Podcast" else "Balanced",
                warmthDb = if (isBoomy) -1.2f else 0.4f,
                presenceDb = if (diag.signalProfile.contains("Voice")) 1.5f else 0.9f,
                clarityDb = 1.4f,
                exciterAmount = 0.10f,
                transientPunch = 0.10f,
                stereoWidth = if (diag.hasNegativePhase) 0.95f else 1.04f,
                targetRmsDbfs = -16.0f,
                limiterCeilingDb = -1.2f
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.ENHANCE,
                    status = AutopilotStepStatus.PLANNED,
                    reason = "Measured tonal imbalance (${diag.tonalSummary}); applying gentle corrective EQ without saturation.",
                    exactParameters = mapOf(
                        "warmthDb" to "%.1f".format(enhanceParams.warmthDb),
                        "presenceDb" to "%.1f".format(enhanceParams.presenceDb),
                        "clarityDb" to "%.1f".format(enhanceParams.clarityDb),
                        "exciterAmount" to "%.2f".format(enhanceParams.exciterAmount)
                    )
                )
            )
        }

        // 3. MASTER decision
        var masterParams: MasterParams? = null
        val effectiveNeedsMaster = !conversionOnly && !cleanOnly && (diag.needsMastering || prefs.forceRemaster)
        if (conversionOnly || cleanOnly) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.MASTER,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Skipped per goal (${prefs.goal.label}): mastering intentionally bypassed."
                )
            )
        } else if (!effectiveNeedsMaster) {
            val reason = when {
                diag.isAlreadyMastered -> "Already mastered (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP, crest ${"%.1f".format(analysis.crestFactorDb)} dB); remastering skipped to prevent double limiting."
                diag.isCleanBalanced -> "Track is clean and balanced (${"%.1f".format(analysis.lufsIntegrated)} LUFS); mastering unnecessary (valid no-op)."
                else -> "Loudness already near target range."
            }
            steps.add(AutopilotPlanStep(AutopilotStepType.MASTER, AutopilotStepStatus.SKIPPED, reason))
        } else {
            val safeTargetLufs = when {
                albumTargetLufs != null -> albumTargetLufs.coerceIn(-18f, -12f)
                prefs.goal == AutopilotGoal.PODCAST_VOICE -> -16.0f
                prefs.goal == AutopilotGoal.GENTLE_MASTER -> -14.5f
                else -> -14.0f
            }
            val safeMode = diag.hasClipping || diag.isOverCompressed || prefs.goal == AutopilotGoal.GENTLE_MASTER
            masterParams = MasterParams(
                presetName = if (safeMode) "Autopilot Clean Ceiling" else "Autopilot Streaming Balanced",
                targetLufs = safeTargetLufs,
                ceilingDbtp = -1.0f,
                highPassHz = if (diag.hasSubRumbleOrHum) 28f else 22f,
                lowShelfDb = 0.0f,
                lowMidDipDb = if (diag.isTonallyImbalanced) -0.5f else 0.0f,
                presenceDb = if (prefs.goal == AutopilotGoal.PODCAST_VOICE) 0.8f else 0.3f,
                airShelfDb = if (safeMode) 0.0f else 0.5f,
                sideAirDb = 0.0f,
                monoMakerHz = if (diag.hasNegativePhase) 130f else 90f,
                deEsserAmount = if (safeMode) 0.0f else 0.15f,
                multibandEnabled = !safeMode,
                saturationDrive = 0.0f, // Strict V4.3/V5 safety: zero saturation unless explicitly added by user
                softClipEnabled = !safeMode,
                compThresholdDb = if (safeMode) -12f else -16f,
                compRatio = if (safeMode) 1.3f else 2.0f,
                stereoWidth = if (diag.hasNegativePhase) 0.92f else 1.0f,
                outputBitDepth = if (analysis.bitDepth <= 16) 16 else 24,
                useMfthReferenceChain = prefs.goal == AutopilotGoal.GENTLE_MASTER && !diag.hasClipping
            )
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.MASTER,
                    status = AutopilotStepStatus.PLANNED,
                    reason = if (diag.isTooQuiet) {
                        "Quiet level (${"%.1f".format(analysis.lufsIntegrated)} LUFS); transparent loudness staging to ${"%.1f".format(safeTargetLufs)} LUFS with -1.0 dBTP guard."
                    } else if (diag.hasClipping || diag.isOverCompressed) {
                        "True peak/clipping guard (${"%.2f".format(analysis.truePeakDbtp)} dBTP): transparent limiter without saturation."
                    } else {
                        "Controlled streaming loudness normalization to ${"%.1f".format(safeTargetLufs)} LUFS."
                    },
                    exactParameters = mapOf(
                        "targetLufs" to "%.1f".format(masterParams.targetLufs),
                        "ceilingDbtp" to "%.1f".format(masterParams.ceilingDbtp),
                        "saturationDrive" to "0.00",
                        "compRatio" to "%.1f".format(masterParams.compRatio),
                        "outputBitDepth" to "${masterParams.outputBitDepth}",
                        "mfthChain" to "${masterParams.useMfthReferenceChain}"
                    )
                )
            )
        }

        val isNoOpAudio = cleanParams == null && enhanceParams == null && masterParams == null && !conversionOnly

        // 4. EXPORT decision
        var exportParams: ExportParams? = null
        val requestedFormat = prefs.targetExportFormat
        if (!AudioToolRegistry.isExportFormatAvailable(requestedFormat, availability)) {
            warnings.add("Requested format ${requestedFormat.label} is not bundled in APK; falling back to WAV 24-bit PCM.")
            exportParams = ExportParams(
                format = if (analysis.bitDepth <= 16) ExportFormat.WAV_16 else ExportFormat.WAV_24,
                qualityLevel = prefs.targetExportQuality,
                preserveSourceSampleRate = prefs.preserveSourceSampleRate,
                sampleRate = analysis.sampleRate.coerceAtLeast(8000),
                channels = analysis.channels.coerceIn(1, 2),
                dither = analysis.bitDepth > 16,
                verifyAfterExport = true
            )
        } else if (conversionOnly || !isNoOpAudio) {
            exportParams = ExportParams(
                format = requestedFormat,
                qualityLevel = prefs.targetExportQuality,
                preserveSourceSampleRate = prefs.preserveSourceSampleRate,
                sampleRate = if (prefs.preserveSourceSampleRate && analysis.sampleRate > 0) analysis.sampleRate else 48000,
                channels = analysis.channels.coerceIn(1, 2),
                bitrateKbps = prefs.targetExportQuality.aacBitrateKbps,
                dither = requestedFormat == ExportFormat.WAV_16,
                verifyAfterExport = true
            )
        }

        if (exportParams != null) {
            val isSameWav = track.format.equals("WAV", true) &&
                exportParams.format.lossless &&
                exportParams.preserveSourceSampleRate &&
                ((exportParams.format == ExportFormat.WAV_16 && analysis.bitDepth == 16) ||
                    (exportParams.format == ExportFormat.WAV_24 && analysis.bitDepth == 24)) &&
                exportParams.channels == analysis.channels
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.EXPORT,
                    status = AutopilotStepStatus.PLANNED,
                    reason = if (isNoOpAudio || (conversionOnly && isSameWav)) {
                        "Bit-perfect WAV export preserving ${analysis.sampleRate} Hz / ${analysis.bitDepth}-bit PCM without unnecessary resampling."
                    } else {
                        "Export verified ${exportParams.format.label} (${if (exportParams.preserveSourceSampleRate) "${analysis.sampleRate} Hz source preserved" else "${exportParams.sampleRate} Hz"})."
                    },
                    exactParameters = mapOf(
                        "format" to exportParams.format.name,
                        "preserveSourceSampleRate" to "${exportParams.preserveSourceSampleRate}",
                        "sampleRate" to "${exportParams.sampleRate}",
                        "quality" to exportParams.qualityLevel.name
                    )
                )
            )
        } else {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.EXPORT,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Track is already clean and balanced (valid NO-OP); source file remains untouched with no redundant copy."
                )
            )
        }

        // 5. METADATA audit
        val metaMissingFields = buildList {
            if (existingMetadata.title.isBlank()) add("title")
            if (existingMetadata.artist.isBlank()) add("artist")
            if (existingMetadata.album.isBlank()) add("album")
        }
        if (prefs.generateMetadataCopyIfMissing && metaMissingFields.isNotEmpty()) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.METADATA,
                    status = AutopilotStepStatus.PLANNED,
                    reason = "Missing metadata field(s): ${metaMissingFields.joinToString(", ")}. Proposed defaults separated from confirmed file tags.",
                    exactParameters = mapOf("missing" to metaMissingFields.joinToString(","))
                )
            )
        } else {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.METADATA,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = if (metaMissingFields.isEmpty()) "Confirmed file tags present; existing metadata preserved." else "Metadata copy generation disabled by preference."
                )
            )
        }

        // 6. COVER check (never overwrite existing cover automatically)
        val hasCover = hasExistingCover || existingMetadata.artworkUri.isNotBlank() || prefs.userArtworkUri.isNotBlank()
        if (hasCover) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.COVER,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Existing cover artwork preserved untouched (automatic overwrite blocked by safety policy)."
                )
            )
        } else if (prefs.autoGenerateCoverWhenMissing) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.COVER,
                    status = AutopilotStepStatus.PLANNED,
                    reason = "Cover missing: generating 1080px PNG proposal in UAO-DATA/OUTPUT/ without overwriting audio artwork.",
                    exactParameters = mapOf("resolution" to "1080x1080")
                )
            )
        } else {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.COVER,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "No cover artwork attached; Cover Studio creation proposed in DIN without forcing auto-render."
                )
            )
        }

        // 7. FINGERPRINT
        if (prefs.includeFingerprint) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.FINGERPRINT,
                    status = AutopilotStepStatus.PLANNED,
                    reason = "Generating offline FFT acoustic signature & SHA-256 duplicate check."
                )
            )
        } else {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.FINGERPRINT,
                    status = AutopilotStepStatus.SKIPPED,
                    reason = "Local acoustic fingerprinting disabled in preferences."
                )
            )
        }

        // 8. WATERMARK
        if (prefs.includeWatermark && !isNoOpAudio && !conversionOnly) {
            steps.add(
                AutopilotPlanStep(
                    stepType = AutopilotStepType.WATERMARK,
                    status = AutopilotStepStatus.PLANNED,
                    reason = "Embedding BPSK digital watermark + mandatory post-embed verification.",
                    exactParameters = mapOf(
                        "strengthDb" to "%.1f".format(prefs.watermarkStrength.gainDb),
                        "payloadLen" to "${prefs.watermarkPayload.length}"
                    )
                )
            )
        } else {
            val wmReason = when {
                !prefs.includeWatermark -> "Watermark disabled (opt-in only)."
                conversionOnly -> "Skipped in bit-perfect conversion mode."
                else -> "Skipped because track required no audio modification (valid no-op)."
            }
            steps.add(AutopilotPlanStep(AutopilotStepType.WATERMARK, AutopilotStepStatus.SKIPPED, wmReason))
        }

        val noOpReason = if (isNoOpAudio) {
            "Track is already clean and balanced (${"%.1f".format(analysis.lufsIntegrated)} LUFS, ${"%.2f".format(analysis.truePeakDbtp)} dBTP, 0 clipping): DSP skipped intentionally."
        } else null

        if (diag.hasNegativePhase) {
            warnings.add("Negative stereo phase correlation (${"%.2f".format(analysis.stereoCorrelation)}): verify mono compatibility.")
        }

        return AutopilotPlan(
            trackId = track.id,
            trackName = track.displayName,
            level = prefs.level,
            goal = prefs.goal,
            diagnosis = diag,
            isValidNoOpAudio = isNoOpAudio,
            noOpReason = noOpReason,
            recommendedCleanParams = cleanParams,
            recommendedEnhanceParams = enhanceParams,
            recommendedMasterParams = masterParams,
            recommendedExportParams = exportParams,
            steps = steps,
            warnings = warnings
        )
    }
}
