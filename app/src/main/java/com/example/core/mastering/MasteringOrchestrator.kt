package com.example.core.mastering

import android.content.Context
import androidx.core.content.edit
import com.example.core.analysis.AudioAnalysisEngine
import com.example.core.analysis.ForensicAudioReport
import com.example.core.audio.FlacDecoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.OggOpusEncoder
import com.example.core.audio.WavCodec
import com.example.core.autopilot.AutopilotGoal
import com.example.core.autopilot.AutopilotStepType
import com.example.core.autopilot.QualityGuardian
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.AudioCleaner
import com.example.core.dsp.AudioConverter
import com.example.core.dsp.AudioEnhancer
import com.example.core.dsp.MfthReferenceChain
import com.example.core.dsp.UaoV9MasteringEngine
import com.example.core.models.AnalysisResult
import com.example.core.models.CleanParams
import com.example.core.models.EnhanceParams
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.models.ExportQualityLevel
import com.example.core.models.MasterParams
import com.example.core.security.PathSecurity
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

data class MasteringExecutionPlan(
    val planSource: String, // "DETERMINISTIC_OFFLINE" or AI provider ID
    val applyClean: Boolean,
    val cleanParams: CleanParams?,
    val applyEnhance: Boolean,
    val enhanceParams: EnhanceParams?,
    val applyMaster: Boolean,
    val masterParams: MasterParams?,
    val targetSampleRateHz: Int = 48000,
    val targetBitDepth: Int = 24,
    val skippedReasons: List<String> = emptyList(),
    val notes: String = ""
)

data class CanonicalMasterRecord(
    val sourceSha256: String,
    val sourceFileName: String,
    val masterFlacPath: String,
    val masterFlacSha256: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val channels: Int,
    val lufsIntegrated: Double,
    val truePeakDbtp: Double,
    val createdAt: Long
)

data class MasteringOrchestrationResult(
    val canonicalMasterFile: File,
    val canonicalRecord: CanonicalMasterRecord,
    val sourceSha256Before: String,
    val sourceIntegrityOk: Boolean,
    val planUsed: MasteringExecutionPlan,
    val beforeMetrics: AnalysisResult,
    val afterMetrics: AnalysisResult,
    val executedStages: List<String>,
    val skippedStages: List<String>,
    val warnings: List<String>,
    val qaPassed: Boolean,
    val replacedPreviousConflictingMaster: Boolean
)

/**
 * V7 Independent Mastering Orchestrator.
 * - Deterministic DSP execution independent of cloud/AI availability.
 * - Supports AI-generated mastering plans & skipping unnecessary/harmful processing.
 * - Enforces QualityGuardian checks with automatic rollback.
 * - Enforces the single verified canonical Master rule per track: **FLAC 24-bit / 48 kHz**.
 */
object MasteringOrchestrator {

    private const val PREFS_MASTER_LEDGER = "uao_v7_canonical_masters"
    const val CANONICAL_SAMPLE_RATE = 48000
    const val CANONICAL_BIT_DEPTH = 24

    /**
     * Pure deterministic offline planner grounded strictly in measured [ForensicAudioReport].
     * Guarantees full autonomous operation even when all AI providers are unreachable.
     */
    fun buildDeterministicPlan(
        forensic: ForensicAudioReport,
        goal: AutopilotGoal = AutopilotGoal.STREAMING_RELEASE,
        preferMfthReference: Boolean = false
    ): MasteringExecutionPlan {
        val m = forensic.metrics
        val activeBands = m.spectrumBandsDb.filter { it > -65.0 }
        val promExcess = if (m.spectrumBandsDb.size == 10 && activeBands.size >= 4) {
            ((m.spectrumBandsDb.maxOrNull() ?: -96.0) - activeBands.average()).coerceAtLeast(0.0)
        } else 0.0
        val hasProminence = promExcess > 9.5

        val needsClean = m.clippingSamples > 0L ||
            abs(m.dcOffsetLinear) > 0.005 ||
            m.hum50HzRatio > 3.2 ||
            m.hum60HzRatio > 3.2 ||
            m.clickTransientsDetected > 6 ||
            hasProminence

        val cleanParams = if (needsClean) {
            CleanParams(
                removeDcOffset = abs(m.dcOffsetLinear) > 0.003,
                highPassHz = 28f,
                deHumEnabled = m.hum50HzRatio > 3.2 || m.hum60HzRatio > 3.2,
                deHumHz = if (m.hum60HzRatio > m.hum50HzRatio) 60 else 50,
                deClipEnabled = m.clippingSamples > 0L,
                clickRepairEnabled = m.clickTransientsDetected > 6,
                noiseGateEnabled = false,
                trimEdges = false,
                spectralProminenceEnabled = hasProminence,
                spectralProminenceStrength = if (promExcess > 13.0) 0.78f else 0.62f,
                spectralProminenceThresholdDb = 6.0f
            )
        } else null

        val targetLufs = when (goal) {
            AutopilotGoal.GENTLE_MASTER -> -15.5f
            AutopilotGoal.CLEAN_AUDIBLE_ONLY -> m.lufsIntegrated.toFloat().coerceIn(-18f, -12f)
            AutopilotGoal.PODCAST_VOICE -> -16.0f
            else -> if (preferMfthReference) -13.0f else -14.0f
        }
        val lufsDelta = abs(m.lufsIntegrated - targetLufs.toDouble())
        val needsMaster = goal != AutopilotGoal.ANALYZE_ONLY &&
            goal != AutopilotGoal.CONVERT_BIT_PERFECT_WAV &&
            (lufsDelta > 1.0 || m.truePeakDbtp > -1.0 || m.truePeakDbtp < -3.0)

        // Skip Enhance if already bright/dense or over-compressed
        val overCompressed = m.crestFactorDb < 6.0 && m.lufsIntegrated > -9.5
        val applyEnhance = goal == AutopilotGoal.PODCAST_VOICE ||
            (goal == AutopilotGoal.STREAMING_RELEASE && !preferMfthReference && !overCompressed && m.loudnessRangeLu > 5.0 && m.lufsIntegrated < -18.0)

        val enhanceParams = if (applyEnhance) {
            EnhanceParams(
                warmthDb = 0.6f,
                presenceDb = if (goal == AutopilotGoal.PODCAST_VOICE) 1.5f else 0.7f,
                clarityDb = 0.8f,
                stereoWidth = if (forensic.container.channels >= 2) 1.04f else 1.0f,
                targetRmsDbfs = -16.0f,
                limiterCeilingDb = -1.2f,
                exciterAmount = 0.08f,
                transientPunch = 0.12f
            )
        } else null

        val useMfthChain = preferMfthReference || overCompressed
        val masterParams = if (needsMaster) {
            MasterParams(
                presetName = "V7 Canonical 24b/48k (${goal.label})",
                targetLufs = targetLufs,
                ceilingDbtp = -1.0f,
                highPassHz = 28f,
                lowShelfDb = if (useMfthChain) 0f else 0.4f,
                lowMidDipDb = if (useMfthChain) 0f else -0.5f,
                presenceDb = if (useMfthChain) 0f else 0.5f,
                airShelfDb = if (useMfthChain) 0f else 0.5f,
                compThresholdDb = -16.0f,
                compRatio = if (overCompressed) 1.2f else 1.8f,
                stereoWidth = if (forensic.metrics.stereoCorrelation < 0.15) 1.0f else 1.04f,
                saturationDrive = if (overCompressed) 0f else 0.05f,
                multibandEnabled = !overCompressed,
                useMfthReferenceChain = useMfthChain,
                deEsserAmount = 0.15f,
                monoMakerHz = 95f
            )
        } else null

        val skipped = mutableListOf<String>()
        if (!needsClean) skipped.add("CLEAN skipped (no clipping, DC bias, mains hum, or spectral prominence detected)")
        if (!applyEnhance) skipped.add("ENHANCE skipped (preserving natural tonal balance & dynamics)")
        if (!needsMaster) skipped.add("MASTER skipped (loudness/true-peak already aligned — converting cleanly to single 24-bit/48kHz FLAC)")

        return MasteringExecutionPlan(
            planSource = "DETERMINISTIC_OFFLINE",
            applyClean = needsClean,
            cleanParams = cleanParams,
            applyEnhance = applyEnhance,
            enhanceParams = enhanceParams,
            applyMaster = needsMaster,
            masterParams = masterParams,
            targetSampleRateHz = CANONICAL_SAMPLE_RATE,
            targetBitDepth = CANONICAL_BIT_DEPTH,
            skippedReasons = skipped,
            notes = "Plan generated purely from measured forensic metrics (AI-independent)."
        )
    }

    /**
     * Executes the planned DSP chain deterministically, validates every stage via QualityGuardian,
     * produces the single canonical **FLAC 24-bit / 48 kHz** master, verifies it by decoding,
     * and replaces any older conflicting master file for the same source SHA-256.
     */
    fun executeToCanonicalMaster(
        context: Context,
        sourceFile: File,
        masterOutputDir: File,
        tempDir: File,
        planOverride: MasteringExecutionPlan? = null,
        goal: AutopilotGoal = AutopilotGoal.STREAMING_RELEASE,
        preferMfthReference: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): MasteringOrchestrationResult {
        if (!sourceFile.exists()) throw IllegalArgumentException("Source audio missing: ${sourceFile.absolutePath}")
        val sourceShaBefore = PathSecurity.sha256(sourceFile)

        masterOutputDir.mkdirs()
        tempDir.mkdirs()

        onProgress(0.08f, "Running forensic pre-analysis…")
        val forensic = AudioAnalysisEngine.analyzeFile(sourceFile, tempDir, isCancelled)
        val plan = planOverride ?: buildDeterministicPlan(forensic, goal, preferMfthReference)
        val beforeAnalysis = forensic.baseAnalysis

        val scratchFiles = mutableListOf<File>()
        fun newTempWav(prefix: String): File =
            File.createTempFile(prefix, ".wav", tempDir).also { scratchFiles.add(it) }

        val executed = mutableListOf<String>()
        val skipped = plan.skippedReasons.toMutableList()
        val warnings = mutableListOf<String>()

        try {
            var workingWav = if (WavCodec.isWavFile(sourceFile)) {
                sourceFile
            } else {
                newTempWav("v7_src_").also { tmp ->
                    val probe = MediaDecoder.probe(sourceFile)
                    when (probe.format) {
                        "FLAC" -> FlacDecoder.decodeFlacToWav(sourceFile, tmp, isCancelled)
                        "OGG/OPUS" -> OggOpusEncoder.decodeOggOpusToWav(sourceFile, tmp, isCancelled)
                        else -> MediaDecoder.decodeToTempWav(sourceFile, tmp, isCancelled)
                    }
                }
            }

            // Stage 1: Cleaning (optional / skippable)
            if (plan.applyClean && plan.cleanParams != null) {
                onProgress(0.25f, "Executing AudioCleaner…")
                val cleanedWav = newTempWav("v7_clean_")
                AudioCleaner.cleanWav(workingWav, cleanedWav, plan.cleanParams, beforeAnalysis.dcOffsetLinear, isCancelled)
                val postClean = AudioAnalyzer.analyzeWav(cleanedWav, isCancelled = isCancelled)
                val verdict = QualityGuardian.evaluateStep(
                    stepType = AutopilotStepType.CLEAN,
                    before = beforeAnalysis,
                    after = postClean,
                    cleanParams = plan.cleanParams
                )
                if (verdict.accepted) {
                    workingWav = cleanedWav
                    executed.add("CLEAN")
                } else {
                    warnings.add("CLEAN rolled back by QualityGuardian: ${verdict.reason}")
                    skipped.add("CLEAN rolled back (${verdict.reason})")
                }
            }

            // Stage 2: Enhance (optional / skippable)
            if (plan.applyEnhance && plan.enhanceParams != null) {
                onProgress(0.45f, "Executing AudioEnhancer…")
                val currentAnalysis = AudioAnalyzer.analyzeWav(workingWav, isCancelled = isCancelled)
                val enhancedWav = newTempWav("v7_enh_")
                AudioEnhancer.enhanceWav(workingWav, enhancedWav, plan.enhanceParams, currentAnalysis.rmsDbfs, isCancelled)
                val postEnh = AudioAnalyzer.analyzeWav(enhancedWav, isCancelled = isCancelled)
                val verdict = QualityGuardian.evaluateStep(AutopilotStepType.ENHANCE, currentAnalysis, postEnh)
                if (verdict.accepted) {
                    workingWav = enhancedWav
                    executed.add("ENHANCE")
                } else {
                    warnings.add("ENHANCE rolled back by QualityGuardian: ${verdict.reason}")
                    skipped.add("ENHANCE rolled back (${verdict.reason})")
                }
            }

            // Stage 3: Master (optional / skippable)
            if (plan.applyMaster && plan.masterParams != null) {
                onProgress(0.65f, "Executing UAO Mastering Engine…")
                val currentAnalysis = AudioAnalyzer.analyzeWav(workingWav, isCancelled = isCancelled)
                val masteredWav = newTempWav("v7_master_")
                val midWav = newTempWav("v7_mid_")
                if (plan.masterParams.useMfthReferenceChain) {
                    MfthReferenceChain.processWav(
                        inputWav = workingWav,
                        tempMidWav = midWav,
                        outputWav = masteredWav,
                        outputBitDepth = 24,
                        isCancelled = isCancelled
                    )
                } else {
                    UaoV9MasteringEngine.masterWav(
                        inputWav = workingWav,
                        tempMidWav = midWav,
                        outputWav = masteredWav,
                        params = plan.masterParams,
                        preMeasuredDc = currentAnalysis.dcOffsetLinear,
                        preMeasuredSpectrumDb = currentAnalysis.spectrumBandsDb,
                        isCancelled = isCancelled
                    )
                }
                val postMaster = AudioAnalyzer.analyzeWav(masteredWav, isCancelled = isCancelled)
                val verdict = QualityGuardian.evaluateStep(
                    stepType = AutopilotStepType.MASTER,
                    before = currentAnalysis,
                    after = postMaster,
                    masterParams = plan.masterParams
                )
                if (verdict.accepted) {
                    workingWav = masteredWav
                    executed.add("MASTER")
                } else if (verdict.fallbackMasterParams != null) {
                    warnings.add("Primary master rolled back; applying gentle QualityGuardian fallback.")
                    val safeWav = newTempWav("v7_master_safe_")
                    val safeMid = newTempWav("v7_mid_safe_")
                    UaoV9MasteringEngine.masterWav(
                        inputWav = workingWav,
                        tempMidWav = safeMid,
                        outputWav = safeWav,
                        params = verdict.fallbackMasterParams,
                        preMeasuredDc = currentAnalysis.dcOffsetLinear,
                        isCancelled = isCancelled
                    )
                    workingWav = safeWav
                    executed.add("MASTER_SAFE_FALLBACK")
                } else {
                    warnings.add("MASTER skipped due to QualityGuardian verdict: ${verdict.reason}")
                }
            }

            // Stage 4: Canonical Single Master Export -> FLAC 24-bit / 48 kHz
            onProgress(0.84f, "Encoding canonical Master FLAC 24-bit / 48 kHz…")
            val existingCanonical = getCanonicalMasterForSource(context, sourceShaBefore)
            var replacedOld = false
            val baseName = PathSecurity.sanitizeBaseName(sourceFile.name)
            val canonicalFile = File(masterOutputDir, "${baseName}_MASTER_24b_48k.flac")
            val tmpFlac = File.createTempFile("v7_canon_", ".flac", tempDir).also { scratchFiles.add(it) }

            val exportParams = ExportParams(
                format = ExportFormat.FLAC,
                sampleRate = CANONICAL_SAMPLE_RATE,
                channels = forensic.container.channels.coerceIn(1, 2),
                preserveSourceSampleRate = false,
                qualityLevel = ExportQualityLevel.VERY_HIGH,
                dither = false
            )
            val stageStageWav = newTempWav("v7_pre_flac_")
            AudioConverter.convertWav(workingWav, tmpFlac, stageStageWav, exportParams, isCancelled)

            val oldPathToCleanup = if (existingCanonical != null && existingCanonical.masterFlacPath != canonicalFile.absolutePath) {
                existingCanonical.masterFlacPath
            } else {
                if (canonicalFile.exists()) replacedOld = true
                null
            }

            PathSecurity.atomicCommit(tmpFlac, canonicalFile, masterOutputDir)

            if (oldPathToCleanup != null) {
                File(oldPathToCleanup).let { oldF ->
                    if (oldF.exists() && oldF.canonicalPath != canonicalFile.canonicalPath) {
                        if (oldF.delete()) replacedOld = true
                    }
                }
            }

            // Post-export verification: decode canonical FLAC back to WAV and measure exact 24-bit / 48kHz metrics
            onProgress(0.95f, "Verifying canonical Master FLAC 24-bit / 48 kHz…")
            val probed = MediaDecoder.probe(canonicalFile)
            val verifiedDecodeWav = newTempWav("v7_verify_")
            FlacDecoder.decodeFlacToWav(canonicalFile, verifiedDecodeWav, isCancelled)
            val afterAnalysis = AudioAnalyzer.analyzeWav(verifiedDecodeWav, canonicalFile, probed, isCancelled = isCancelled)

            val formatValid = probed.format == "FLAC" &&
                probed.sampleRate == CANONICAL_SAMPLE_RATE &&
                probed.bitDepth == CANONICAL_BIT_DEPTH
            if (!formatValid) {
                warnings.add("Canonical master format check mismatch: ${probed.format} ${probed.bitDepth}-bit/${probed.sampleRate}Hz")
            }

            val sourceIntact = PathSecurity.sha256(sourceFile) == sourceShaBefore
            val masterSha = PathSecurity.sha256(canonicalFile)
            val canonRec = CanonicalMasterRecord(
                sourceSha256 = sourceShaBefore,
                sourceFileName = sourceFile.name,
                masterFlacPath = canonicalFile.absolutePath,
                masterFlacSha256 = masterSha,
                sampleRate = probed.sampleRate,
                bitDepth = probed.bitDepth,
                channels = probed.channels,
                lufsIntegrated = afterAnalysis.lufsIntegrated,
                truePeakDbtp = afterAnalysis.truePeakDbtp,
                createdAt = System.currentTimeMillis()
            )
            saveCanonicalMasterRecord(context, canonRec)

            executed.add("EXPORT_CANONICAL_FLAC_24B_48K")
            onProgress(1f, "Canonical Master ready.")
            return MasteringOrchestrationResult(
                canonicalMasterFile = canonicalFile,
                canonicalRecord = canonRec,
                sourceSha256Before = sourceShaBefore,
                sourceIntegrityOk = sourceIntact,
                planUsed = plan,
                beforeMetrics = beforeAnalysis,
                afterMetrics = afterAnalysis,
                executedStages = executed,
                skippedStages = skipped,
                warnings = warnings,
                qaPassed = sourceIntact && formatValid && afterAnalysis.truePeakDbtp <= -0.1,
                replacedPreviousConflictingMaster = replacedOld
            )
        } finally {
            scratchFiles.forEach { if (it.exists()) it.delete() }
        }
    }

    @Synchronized
    fun saveCanonicalMasterRecord(context: Context, rec: CanonicalMasterRecord) {
        val obj = JSONObject().apply {
            put("sourceSha256", rec.sourceSha256)
            put("sourceFileName", rec.sourceFileName)
            put("masterFlacPath", rec.masterFlacPath)
            put("masterFlacSha256", rec.masterFlacSha256)
            put("sampleRate", rec.sampleRate)
            put("bitDepth", rec.bitDepth)
            put("channels", rec.channels)
            put("lufsIntegrated", rec.lufsIntegrated)
            put("truePeakDbtp", rec.truePeakDbtp)
            put("createdAt", rec.createdAt)
        }
        context.getSharedPreferences(PREFS_MASTER_LEDGER, Context.MODE_PRIVATE)
            .edit { putString("master_${rec.sourceSha256}", obj.toString()) }
    }

    @Synchronized
    fun getCanonicalMasterForSource(context: Context, sourceSha256: String): CanonicalMasterRecord? {
        val raw = context.getSharedPreferences(PREFS_MASTER_LEDGER, Context.MODE_PRIVATE)
            .getString("master_$sourceSha256", null) ?: return null
        return try {
            val o = JSONObject(raw)
            CanonicalMasterRecord(
                sourceSha256 = o.optString("sourceSha256"),
                sourceFileName = o.optString("sourceFileName"),
                masterFlacPath = o.optString("masterFlacPath"),
                masterFlacSha256 = o.optString("masterFlacSha256"),
                sampleRate = o.optInt("sampleRate"),
                bitDepth = o.optInt("bitDepth"),
                channels = o.optInt("channels"),
                lufsIntegrated = o.optDouble("lufsIntegrated"),
                truePeakDbtp = o.optDouble("truePeakDbtp"),
                createdAt = o.optLong("createdAt")
            )
        } catch (_: Exception) {
            null
        }
    }
}
