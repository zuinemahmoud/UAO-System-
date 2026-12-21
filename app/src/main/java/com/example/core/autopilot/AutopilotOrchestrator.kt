package com.example.core.autopilot

import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.*
import com.example.core.models.*
import com.example.core.qa.AudioQualityVerifier
import com.example.core.qa.ExportVerificationReport
import com.example.core.security.PathSecurity
import com.example.data.UaoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class PauseControlState { RUNNING, PAUSED, CANCELED }

data class AutopilotExecutionResult(
    val din: DinReport,
    val exportFiles: DinExportFiles,
    val finalOutputTrack: AudioTrackItem?,
    val plan: AutopilotPlan,
    val reportId: Long,
    val paused: Boolean = false
)

/**
 * Central V5.0 AI Audio Autopilot Orchestrator:
 * Implements the closed-loop state machine:
 *   MEASURE -> DECIDE -> ACT -> VERIFY -> ROLLBACK/ADAPT -> DELIVER (DIN + Atomic Output)
 *
 * Strictly non-destructive:
 * - Source file in UAO-DATA/MUSIC/ is never altered (SHA-256 verified before & after).
 * - All intermediate WAV stages happen in UAO-DATA/TEMP/ and are rollback-protected by QualityGuardian.
 * - Supports Pause/Cancel/Resume via AutopilotJobStore checkpoints.
 */
object AutopilotOrchestrator {

    suspend fun runTrackAutopilot(
        repository: UaoRepository,
        track: AudioTrackItem,
        prefs: AutopilotPreferences,
        allTracks: List<AudioTrackItem>,
        existingMetadata: MetadataDraft = MetadataDraft(),
        hasExistingCover: Boolean = false,
        availability: EngineAvailability = EngineAvailability(),
        lowRamMode: Boolean = true,
        albumTargetLufs: Float? = null,
        minRequiredStorageMb: Long = AutopilotJobStore.MIN_REQUIRED_MB,
        simulatedStorageFreeMbOverride: Long? = null,
        resumeCheckpoint: AutopilotCheckpoint? = null,
        controlState: () -> PauseControlState = { PauseControlState.RUNNING },
        onStepUpdate: (List<AutopilotPlanStep>, Float, String) -> Unit = { _, _, _ -> }
    ): AutopilotExecutionResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val storage = repository.storage
        val jobId = resumeCheckpoint?.jobId ?: "din_${UUID.randomUUID().toString().take(8)}"
        val src = File(track.filePath)
        val shaBefore = PathSecurity.sha256(src)
        require(shaBefore.isNotBlank() && src.exists()) { "Source file missing or unreadable: ${track.displayName}" }

        // 1. Storage headroom check & Single-heavy-engine lock
        AutopilotJobStore.acquireSingleHeavyEngineLock()
        val headroom = if (simulatedStorageFreeMbOverride != null) {
            if (simulatedStorageFreeMbOverride < minRequiredStorageMb) {
                StorageHeadroomCheck(
                    ok = false,
                    freeMb = simulatedStorageFreeMbOverride,
                    requiredMb = minRequiredStorageMb,
                    message = "Insufficient storage space: $simulatedStorageFreeMbOverride MB free (minimum $minRequiredStorageMb MB required)."
                )
            } else {
                StorageHeadroomCheck(true, simulatedStorageFreeMbOverride, minRequiredStorageMb, "OK")
            }
        } else {
            AutopilotJobStore.checkAvailableStorageMb(storage.dataRoot, minRequiredStorageMb)
        }
        if (!headroom.ok) {
            throw IllegalStateException(headroom.message)
        }

        val chunk = if (lowRamMode) 1024 else 4096
        val tempFiles = mutableListOf<File>()
        fun newTemp(prefix: String, ext: String = "wav"): File = storage.createTempFile(prefix, ext).also { tempFiles.add(it) }

        val srcInfo = MediaDecoder.probe(src)
        val decodedInitialWav = if (WavCodec.isWavFile(src)) {
            src
        } else {
            val dec = newTemp("ap_decode", "wav")
            MediaDecoder.decodeToTempWav(src, dec) { controlState() == PauseControlState.CANCELED }
            dec
        }

        onStepUpdate(emptyList(), 0.08f, "Measuring baseline audio (BS.1770-4 / FFT)…")
        val beforeAnalysis = AudioAnalyzer.analyzeWav(
            wavFile = decodedInitialWav,
            originalFile = src,
            containerInfo = srcInfo,
            silenceThresholdDb = -48.0,
            silenceMinDurationMs = 350,
            isLossyDecoded = !WavCodec.isWavFile(src),
            chunkFrames = chunk,
            isCancelled = { controlState() == PauseControlState.CANCELED }
        )

        val plan = AutopilotDecisionEngine.buildPlan(
            track = track,
            analysis = beforeAnalysis,
            prefs = prefs,
            existingMetadata = existingMetadata,
            hasExistingCover = hasExistingCover,
            availability = availability,
            albumTargetLufs = albumTargetLufs
        )

        val liveSteps = plan.steps.toMutableList()
        val executedDin = mutableListOf<DinStepRecord>()
        val skippedDin = mutableListOf<DinSkippedStepRecord>()
        val validations = mutableListOf<String>()
        val warnings = plan.warnings.toMutableList()
        val errors = mutableListOf<String>()

        fun markStep(type: AutopilotStepType, status: AutopilotStepStatus, reason: String? = null, note: String? = null, dur: Long = 0L) {
            val idx = liveSteps.indexOfFirst { it.stepType == type }
            if (idx >= 0) {
                val cur = liveSteps[idx]
                liveSteps[idx] = cur.copy(
                    status = status,
                    reason = reason ?: cur.reason,
                    fallbackNote = note ?: cur.fallbackNote,
                    durationMs = dur
                )
            }
            onStepUpdate(liveSteps.toList(), 0.2f + (idx.coerceAtLeast(0).toFloat() / liveSteps.size.coerceAtLeast(1)) * 0.7f, type.title)
        }

        // Log initial Analyze execution
        val analyzeTool = AudioToolRegistry.getTool("uao_analyzer_bs1770", availability)!!
        executedDin.add(
            DinStepRecord(
                stepName = AutopilotStepType.ANALYZE.title,
                engineId = analyzeTool.id,
                engineVersion = analyzeTool.version,
                status = AutopilotStepStatus.COMPLETED,
                reason = "Initial signal inspection",
                parameters = plan.steps.firstOrNull()?.exactParameters ?: emptyMap(),
                durationMs = System.currentTimeMillis() - startMs,
                verdictNote = "${plan.diagnosis.signalProfile} (${plan.diagnosis.confidencePercent}%)"
            )
        )

        var currentCheckpointWav = decodedInitialWav
        var currentAnalysis = beforeAnalysis
        val completedStepNames = resumeCheckpoint?.completedStepNames?.toMutableList() ?: mutableListOf()
        if (resumeCheckpoint != null &&
            AutopilotJobStore.validateCheckpointResumeWav(storage.tempDir, storage.dataRoot, resumeCheckpoint.currentWavPath)
        ) {
            currentCheckpointWav = File(resumeCheckpoint.currentWavPath)
            currentAnalysis = AudioAnalyzer.analyzeWav(
                currentCheckpointWav, currentCheckpointWav, MediaDecoder.probe(currentCheckpointWav),
                -48.0, 350, false, chunk, { controlState() == PauseControlState.CANCELED }
            )
            validations.add("Resumed cleanly from checkpoint (${completedStepNames.joinToString(", ")})")
        }

        var pausedNow = false
        var finalExportTrack: AudioTrackItem? = null
        var exportReport: ExportVerificationReport? = null
        var savedMetaPath: String? = null
        var fpReport = DinFingerprintReport(executed = false)
        var wmReport = DinWatermarkReport(requested = prefs.includeWatermark, embedded = false, verified = false)

        // Helper for checkpoint updates
        fun saveCheckpointSnapshot(status: String) {
            AutopilotJobStore.saveCheckpoint(
                storage.tempDir,
                AutopilotCheckpoint(
                    jobId = jobId,
                    trackId = track.id,
                    trackName = track.displayName,
                    goalId = prefs.goal.id,
                    automationLevel = prefs.level,
                    currentWavPath = currentCheckpointWav.absolutePath,
                    completedStepNames = completedStepNames,
                    status = status
                )
            )
        }

        // Handle read-only / skipped steps cleanly
        fun recordSkipped(step: AutopilotPlanStep) {
            skippedDin.add(DinSkippedStepRecord(step.stepType.title, step.reason))
        }

        try {
            // Execute planned DSP & ancillary stages if not read-only
            if (prefs.level != AutomationLevel.AUTO_ANALYZE && prefs.goal != AutopilotGoal.ANALYZE_ONLY) {

                // STAGE 1: CLEANING
                val cleanStep = plan.steps.first { it.stepType == AutopilotStepType.CLEAN }
                if (cleanStep.status == AutopilotStepStatus.SKIPPED || plan.recommendedCleanParams == null) {
                    recordSkipped(cleanStep)
                } else if (AutopilotStepType.CLEAN.name in completedStepNames) {
                    markStep(AutopilotStepType.CLEAN, AutopilotStepStatus.COMPLETED, "Completed in previous checkpoint")
                } else if (controlState() == PauseControlState.PAUSED) {
                    pausedNow = true
                    saveCheckpointSnapshot("PAUSED")
                } else if (controlState() != PauseControlState.CANCELED) {
                    val t0 = System.currentTimeMillis()
                    markStep(AutopilotStepType.CLEAN, AutopilotStepStatus.RUNNING)
                    val outClean = newTemp("ap_clean")
                    val cParams = plan.recommendedCleanParams
                    val stats = AudioCleaner.cleanWav(
                        currentCheckpointWav, outClean, cParams, currentAnalysis.dcOffsetLinear,
                        { controlState() == PauseControlState.CANCELED }
                    )
                    val afterClean = AudioAnalyzer.analyzeWav(
                        outClean, outClean, MediaDecoder.probe(outClean), -48.0, 350, false, chunk,
                        { controlState() == PauseControlState.CANCELED }
                    )
                    val verdict = QualityGuardian.evaluateStep(AutopilotStepType.CLEAN, currentAnalysis, afterClean, cleanParams = cParams)
                    val tool = AudioToolRegistry.getTool("uao_cleaner", availability)!!
                    if (verdict.triggerRollback) {
                        warnings.add("Cleaning rollback: ${verdict.reason}")
                        val fb = verdict.fallbackCleanParams
                        if (fb != null) {
                            val fbOut = newTemp("ap_clean_fb")
                            AudioCleaner.cleanWav(currentCheckpointWav, fbOut, fb, currentAnalysis.dcOffsetLinear) { controlState() == PauseControlState.CANCELED }
                            val fbAfter = AudioAnalyzer.analyzeWav(fbOut, fbOut, MediaDecoder.probe(fbOut), -48.0, 350, false, chunk)
                            val fbVerdict = QualityGuardian.evaluateStep(AutopilotStepType.CLEAN, currentAnalysis, fbAfter, cleanParams = fb)
                            if (fbVerdict.accepted) {
                                currentCheckpointWav = fbOut
                                currentAnalysis = fbAfter
                                completedStepNames.add(AutopilotStepType.CLEAN.name)
                                markStep(AutopilotStepType.CLEAN, AutopilotStepStatus.COMPLETED, "Conservative fallback applied after Guardian rollback", fbVerdict.reason, System.currentTimeMillis() - t0)
                                executedDin.add(DinStepRecord(AutopilotStepType.CLEAN.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED, "Fallback clean succeeded", cleanStep.exactParameters, System.currentTimeMillis() - t0, fbVerdict.reason))
                            } else {
                                outClean.delete()
                                fbOut.delete()
                                markStep(AutopilotStepType.CLEAN, AutopilotStepStatus.ROLLED_BACK, verdict.reason, "Kept clean pre-step buffer", System.currentTimeMillis() - t0)
                                executedDin.add(DinStepRecord(AutopilotStepType.CLEAN.title, tool.id, tool.version, AutopilotStepStatus.ROLLED_BACK, verdict.reason, cleanStep.exactParameters, System.currentTimeMillis() - t0, verdict.metricsDeltaSummary))
                            }
                        } else {
                            outClean.delete()
                            markStep(AutopilotStepType.CLEAN, AutopilotStepStatus.ROLLED_BACK, verdict.reason, null, System.currentTimeMillis() - t0)
                            executedDin.add(DinStepRecord(AutopilotStepType.CLEAN.title, tool.id, tool.version, AutopilotStepStatus.ROLLED_BACK, verdict.reason, cleanStep.exactParameters, System.currentTimeMillis() - t0, verdict.metricsDeltaSummary))
                        }
                    } else {
                        currentCheckpointWav = outClean
                        currentAnalysis = afterClean
                        completedStepNames.add(AutopilotStepType.CLEAN.name)
                        validations.add("Cleaning Guardian: ${verdict.metricsDeltaSummary}")
                        val dur = System.currentTimeMillis() - t0
                        markStep(AutopilotStepType.CLEAN, AutopilotStepStatus.COMPLETED, cleanStep.reason, verdict.reason, dur)
                        executedDin.add(
                            DinStepRecord(
                                AutopilotStepType.CLEAN.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED,
                                "Clicks=${stats.clicksRepaired}, DeClip=${stats.deClippedSamples}, DC=${"%.4f".format(stats.dcRemovedLinear)}",
                                cleanStep.exactParameters, dur, verdict.reason
                            )
                        )
                        saveCheckpointSnapshot("RUNNING")
                    }
                }

                // STAGE 2: ENHANCE
                val enhStep = plan.steps.first { it.stepType == AutopilotStepType.ENHANCE }
                if (!pausedNow && controlState() != PauseControlState.CANCELED) {
                    if (enhStep.status == AutopilotStepStatus.SKIPPED || plan.recommendedEnhanceParams == null) {
                        recordSkipped(enhStep)
                    } else if (AutopilotStepType.ENHANCE.name in completedStepNames) {
                        markStep(AutopilotStepType.ENHANCE, AutopilotStepStatus.COMPLETED, "Completed in previous checkpoint")
                    } else if (controlState() == PauseControlState.PAUSED) {
                        pausedNow = true
                        saveCheckpointSnapshot("PAUSED")
                    } else {
                        val t0 = System.currentTimeMillis()
                        markStep(AutopilotStepType.ENHANCE, AutopilotStepStatus.RUNNING)
                        val outEnh = newTemp("ap_enh")
                        val eParams = plan.recommendedEnhanceParams
                        AudioEnhancer.enhanceWav(currentCheckpointWav, outEnh, eParams, currentAnalysis.rmsDbfs) { controlState() == PauseControlState.CANCELED }
                        val afterEnh = AudioAnalyzer.analyzeWav(outEnh, outEnh, MediaDecoder.probe(outEnh), -48.0, 350, false, chunk)
                        val verdict = QualityGuardian.evaluateStep(AutopilotStepType.ENHANCE, currentAnalysis, afterEnh)
                        val tool = AudioToolRegistry.getTool("uao_enhancer", availability)!!
                        val dur = System.currentTimeMillis() - t0
                        if (verdict.triggerRollback) {
                            outEnh.delete()
                            warnings.add("Enhance rollback: ${verdict.reason}")
                            markStep(AutopilotStepType.ENHANCE, AutopilotStepStatus.ROLLED_BACK, verdict.reason, "Kept checkpoint before Enhance", dur)
                            executedDin.add(DinStepRecord(AutopilotStepType.ENHANCE.title, tool.id, tool.version, AutopilotStepStatus.ROLLED_BACK, verdict.reason, enhStep.exactParameters, dur, verdict.metricsDeltaSummary))
                        } else {
                            currentCheckpointWav = outEnh
                            currentAnalysis = afterEnh
                            completedStepNames.add(AutopilotStepType.ENHANCE.name)
                            validations.add("Enhance Guardian: ${verdict.metricsDeltaSummary}")
                            markStep(AutopilotStepType.ENHANCE, AutopilotStepStatus.COMPLETED, enhStep.reason, verdict.reason, dur)
                            executedDin.add(DinStepRecord(AutopilotStepType.ENHANCE.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED, enhStep.reason, enhStep.exactParameters, dur, verdict.reason))
                            saveCheckpointSnapshot("RUNNING")
                        }
                    }
                }

                // STAGE 3: MASTER
                val masterStep = plan.steps.first { it.stepType == AutopilotStepType.MASTER }
                if (!pausedNow && controlState() != PauseControlState.CANCELED) {
                    if (masterStep.status == AutopilotStepStatus.SKIPPED || plan.recommendedMasterParams == null) {
                        recordSkipped(masterStep)
                    } else if (AutopilotStepType.MASTER.name in completedStepNames) {
                        markStep(AutopilotStepType.MASTER, AutopilotStepStatus.COMPLETED, "Completed in previous checkpoint")
                    } else if (controlState() == PauseControlState.PAUSED) {
                        pausedNow = true
                        saveCheckpointSnapshot("PAUSED")
                    } else {
                        val t0 = System.currentTimeMillis()
                        markStep(AutopilotStepType.MASTER, AutopilotStepStatus.RUNNING)
                        val outMaster = newTemp("ap_master")
                        val midMaster = newTemp("ap_master_mid")
                        val mParams = plan.recommendedMasterParams
                        if (mParams.useMfthReferenceChain) {
                            MfthReferenceChain.processWav(
                                inputWav = currentCheckpointWav,
                                tempMidWav = midMaster,
                                outputWav = outMaster,
                                chunkFrames = chunk,
                                outputBitDepth = mParams.outputBitDepth,
                                isCancelled = { controlState() == PauseControlState.CANCELED }
                            )
                        } else {
                            UaoV9MasteringEngine.masterWav(
                                inputWav = currentCheckpointWav,
                                tempMidWav = midMaster,
                                outputWav = outMaster,
                                params = mParams,
                                preMeasuredDc = currentAnalysis.dcOffsetLinear,
                                preMeasuredSpectrumDb = currentAnalysis.spectrumBandsDb,
                                isCancelled = { controlState() == PauseControlState.CANCELED }
                            )
                        }
                        val afterMaster = AudioAnalyzer.analyzeWav(outMaster, outMaster, MediaDecoder.probe(outMaster), -48.0, 350, false, chunk)
                        val verdict = QualityGuardian.evaluateStep(AutopilotStepType.MASTER, currentAnalysis, afterMaster, masterParams = mParams)
                        val toolId = if (mParams.useMfthReferenceChain) "mfth_reference_chain" else "uao_master_v9"
                        val tool = AudioToolRegistry.getTool(toolId, availability)!!
                        val dur = System.currentTimeMillis() - t0
                        if (verdict.triggerRollback) {
                            warnings.add("Master rollback: ${verdict.reason}")
                            val fb = verdict.fallbackMasterParams
                            if (fb != null) {
                                val fbOut = newTemp("ap_master_fb")
                                val fbMid = newTemp("ap_master_fb_mid")
                                MfthReferenceChain.processWav(currentCheckpointWav, fbMid, fbOut, chunk, fb.outputBitDepth, { controlState() == PauseControlState.CANCELED })
                                val fbAfter = AudioAnalyzer.analyzeWav(fbOut, fbOut, MediaDecoder.probe(fbOut), -48.0, 350, false, chunk)
                                val fbVerdict = QualityGuardian.evaluateStep(AutopilotStepType.MASTER, currentAnalysis, fbAfter, masterParams = fb)
                                if (fbVerdict.accepted) {
                                    currentCheckpointWav = fbOut
                                    currentAnalysis = fbAfter
                                    completedStepNames.add(AutopilotStepType.MASTER.name)
                                    validations.add("Master fallback verified: ${fbVerdict.metricsDeltaSummary}")
                                    markStep(AutopilotStepType.MASTER, AutopilotStepStatus.COMPLETED, "MFTH gentle fallback applied after rollback", fbVerdict.reason, System.currentTimeMillis() - t0)
                                    executedDin.add(DinStepRecord(AutopilotStepType.MASTER.title, "mfth_reference_chain", "1.0", AutopilotStepStatus.COMPLETED, "Fallback after Guardian rollback", masterStep.exactParameters, System.currentTimeMillis() - t0, fbVerdict.reason))
                                } else {
                                    outMaster.delete()
                                    fbOut.delete()
                                    markStep(AutopilotStepType.MASTER, AutopilotStepStatus.ROLLED_BACK, verdict.reason, null, dur)
                                    executedDin.add(DinStepRecord(AutopilotStepType.MASTER.title, tool.id, tool.version, AutopilotStepStatus.ROLLED_BACK, verdict.reason, masterStep.exactParameters, dur, verdict.metricsDeltaSummary))
                                }
                            } else {
                                outMaster.delete()
                                markStep(AutopilotStepType.MASTER, AutopilotStepStatus.ROLLED_BACK, verdict.reason, null, dur)
                                executedDin.add(DinStepRecord(AutopilotStepType.MASTER.title, tool.id, tool.version, AutopilotStepStatus.ROLLED_BACK, verdict.reason, masterStep.exactParameters, dur, verdict.metricsDeltaSummary))
                            }
                        } else {
                            currentCheckpointWav = outMaster
                            currentAnalysis = afterMaster
                            completedStepNames.add(AutopilotStepType.MASTER.name)
                            validations.add("Master Guardian: ${verdict.metricsDeltaSummary}")
                            markStep(AutopilotStepType.MASTER, AutopilotStepStatus.COMPLETED, masterStep.reason, verdict.reason, dur)
                            executedDin.add(DinStepRecord(AutopilotStepType.MASTER.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED, masterStep.reason, masterStep.exactParameters, dur, verdict.reason))
                            saveCheckpointSnapshot("RUNNING")
                        }
                    }
                }

                // STAGE 4: WATERMARK (EMBED + MANDATORY REAL DETECTION)
                val wmStep = plan.steps.first { it.stepType == AutopilotStepType.WATERMARK }
                if (!pausedNow && controlState() != PauseControlState.CANCELED) {
                    if (wmStep.status == AutopilotStepStatus.SKIPPED) {
                        recordSkipped(wmStep)
                    } else {
                        val t0 = System.currentTimeMillis()
                        markStep(AutopilotStepType.WATERMARK, AutopilotStepStatus.RUNNING)
                        val outWm = newTemp("ap_wm")
                        val wmEmbed = AudioWatermarker.embedWav(
                            currentCheckpointWav, outWm, prefs.watermarkPayload, prefs.watermarkStrength.gainDb,
                            { controlState() == PauseControlState.CANCELED }
                        )
                        val wmDetect = AudioWatermarker.detectWav(
                            outWm, prefs.watermarkPayload, { controlState() == PauseControlState.CANCELED }
                        )
                        val dur = System.currentTimeMillis() - t0
                        val tool = AudioToolRegistry.getTool("uao_watermarker_bpsk", availability)!!
                        if (wmDetect.detected) {
                            currentCheckpointWav = outWm
                            wmReport = DinWatermarkReport(
                                requested = true,
                                embedded = true,
                                verified = true,
                                confidence = wmDetect.confidence,
                                layerNote = "Layer C BPSK embedded (${prefs.watermarkStrength.gainDb.toInt()} dB) and verified by detector (${(wmDetect.confidence * 100).toInt()}%)."
                            )
                            validations.add("Watermark verified (${(wmDetect.confidence * 100).toInt()}% match)")
                            markStep(AutopilotStepType.WATERMARK, AutopilotStepStatus.COMPLETED, wmReport.layerNote, "Verified", dur)
                            executedDin.add(DinStepRecord(AutopilotStepType.WATERMARK.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED, wmReport.layerNote, wmStep.exactParameters, dur, "DETECTED"))
                        } else {
                            outWm.delete()
                            wmReport = DinWatermarkReport(
                                requested = true,
                                embedded = wmEmbed.detected,
                                verified = false,
                                confidence = wmDetect.confidence,
                                layerNote = "Watermark NOT verified after embed (confidence ${(wmDetect.confidence * 100).toInt()}%) — marked NEEDS_VALIDATION."
                            )
                            warnings.add(wmReport.layerNote)
                            markStep(AutopilotStepType.WATERMARK, AutopilotStepStatus.NEEDS_VALIDATION, wmReport.layerNote, "Not verified", dur)
                            executedDin.add(DinStepRecord(AutopilotStepType.WATERMARK.title, tool.id, tool.version, AutopilotStepStatus.NEEDS_VALIDATION, wmReport.layerNote, wmStep.exactParameters, dur, "NOT_VERIFIED"))
                        }
                    }
                }

                // STAGE 5: EXPORT
                val expStep = plan.steps.first { it.stepType == AutopilotStepType.EXPORT }
                if (!pausedNow && controlState() != PauseControlState.CANCELED) {
                    val eParams = plan.recommendedExportParams
                    if (expStep.status == AutopilotStepStatus.SKIPPED || eParams == null) {
                        recordSkipped(expStep)
                    } else {
                        val t0 = System.currentTimeMillis()
                        markStep(AutopilotStepType.EXPORT, AutopilotStepStatus.RUNNING)
                        val sr = if (eParams.preserveSourceSampleRate && currentAnalysis.sampleRate > 0) currentAnalysis.sampleRate else eParams.sampleRate
                        val base = PathSecurity.sanitizeBaseName(track.displayName)
                        val suffix = if (plan.isValidNoOpAudio) "autopilot_copy" else "autopilot"
                        val finalOut = storage.createUniqueOutputFile("${base}_${suffix}_${sr / 1000}k.${eParams.format.extension}")
                        val tempOut = newTemp("ap_exp", eParams.format.extension)
                        val tempAacWav = if (eParams.format == ExportFormat.AAC_M4A) newTemp("ap_aac_wav") else null
                        val tempVerifyDec = if (eParams.format == ExportFormat.AAC_M4A) newTemp("ap_verify_dec") else null

                        val msg = AudioConverter.convertWav(currentCheckpointWav, tempOut, tempAacWav, eParams) { controlState() == PauseControlState.CANCELED }
                        PathSecurity.atomicCommit(tempOut, finalOut, storage.dataRoot)
                        exportReport = AudioQualityVerifier.verifyExportPostDecode(src, shaBefore, finalOut, tempVerifyDec)
                        finalExportTrack = repository.registerOutputFile(finalOut, track.id)

                        val tool = AudioToolRegistry.getTool("uao_converter_wav_aac", availability)!!
                        val dur = System.currentTimeMillis() - t0
                        validations.add("Export Post-Decode QA: ${exportReport.formatSummary()}")
                        markStep(AutopilotStepType.EXPORT, AutopilotStepStatus.COMPLETED, msg, exportReport.formatSummary(), dur)
                        executedDin.add(DinStepRecord(AutopilotStepType.EXPORT.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED, msg, expStep.exactParameters, dur, exportReport.formatSummary()))
                    }
                }
            } else {
                plan.steps.filter { it.status == AutopilotStepStatus.SKIPPED }.forEach { recordSkipped(it) }
            }

            // STAGE 6: FINGERPRINT & DUPLICATES
            val fpStep = plan.steps.firstOrNull { it.stepType == AutopilotStepType.FINGERPRINT }
            if (fpStep != null && !pausedNow && controlState() != PauseControlState.CANCELED) {
                if (fpStep.status == AutopilotStepStatus.SKIPPED) {
                    recordSkipped(fpStep)
                } else {
                    val t0 = System.currentTimeMillis()
                    val fp = AudioFingerprinter.fingerprintWav(decodedInitialWav, src) { controlState() == PauseControlState.CANCELED }
                    val dupes = allTracks.filter { it.id != track.id && it.sha256 == shaBefore }.map { it.displayName }
                    fpReport = DinFingerprintReport(
                        executed = true,
                        compactCode = fp.compactCode,
                        peakCount = fp.peakCount,
                        signatureHex = fp.signatureHex,
                        duplicateFiles = dupes
                    )
                    val tool = AudioToolRegistry.getTool("uao_fingerprinter_fft", availability)!!
                    val dur = System.currentTimeMillis() - t0
                    markStep(AutopilotStepType.FINGERPRINT, AutopilotStepStatus.COMPLETED, "Fingerprint ${fp.compactCode} (${fp.peakCount} peaks)", null, dur)
                    executedDin.add(DinStepRecord(AutopilotStepType.FINGERPRINT.title, tool.id, tool.version, AutopilotStepStatus.COMPLETED, "Signature ${fp.compactCode}, duplicates=${dupes.size}", emptyMap(), dur, fp.compactCode))
                }
            }

            // STAGE 7: METADATA (Confirmed vs Proposed strict separation)
            val confirmedTags = readConfirmedMetadata(src)
            val proposedTags = MetadataDraft(
                title = confirmedTags.title.ifBlank { existingMetadata.title.ifBlank { PathSecurity.sanitizeBaseName(track.displayName) } },
                artist = confirmedTags.artist.ifBlank { existingMetadata.artist },
                album = confirmedTags.album.ifBlank { existingMetadata.album },
                genre = confirmedTags.genre.ifBlank { existingMetadata.genre },
                year = confirmedTags.year.ifBlank { existingMetadata.year },
                trackNumber = confirmedTags.trackNumber.ifBlank { existingMetadata.trackNumber },
                comment = confirmedTags.comment.ifBlank { "Processed with UAO V5.0 Autopilot" },
                artworkUri = existingMetadata.artworkUri
            )
            val metaStep = plan.steps.firstOrNull { it.stepType == AutopilotStepType.METADATA }
            if (metaStep != null && metaStep.status == AutopilotStepStatus.SKIPPED) {
                recordSkipped(metaStep)
            } else if (metaStep != null && !pausedNow && controlState() != PauseControlState.CANCELED && prefs.level != AutomationLevel.AUTO_ANALYZE) {
                val sidecarFile = storage.writeJsonReportFile(
                    "meta_proposed_${PathSecurity.sanitizeBaseName(track.displayName)}",
                    JSONObject().apply {
                        put("source_file", track.displayName)
                        put("confirmed_title", confirmedTags.title)
                        put("confirmed_artist", confirmedTags.artist)
                        put("proposed_title", proposedTags.title)
                        put("proposed_artist", proposedTags.artist)
                        put("proposed_album", proposedTags.album)
                        put("note", "Confirmed source tags kept distinct from proposed defaults.")
                    }.toString(2)
                )
                savedMetaPath = sidecarFile.absolutePath
                markStep(AutopilotStepType.METADATA, AutopilotStepStatus.COMPLETED, "Saved non-destructive metadata audit sidecar", null, 5L)
                executedDin.add(DinStepRecord(AutopilotStepType.METADATA.title, "uao_metadata_riff", "4.4", AutopilotStepStatus.COMPLETED, "Confirmed vs proposed tags recorded cleanly", metaStep.exactParameters, 5L, sidecarFile.name))
            }

            // STAGE 8: COVER CHECK
            val coverStep = plan.steps.firstOrNull { it.stepType == AutopilotStepType.COVER }
            val coverStatus = when {
                hasExistingCover || existingMetadata.artworkUri.isNotBlank() || prefs.userArtworkUri.isNotBlank() -> {
                    if (coverStep?.status == AutopilotStepStatus.SKIPPED) recordSkipped(coverStep)
                    DinCoverStatus.PRESENT_KEPT
                }
                else -> {
                    if (coverStep?.status == AutopilotStepStatus.SKIPPED) recordSkipped(coverStep)
                    DinCoverStatus.PROPOSED_CREATE
                }
            }

            val shaAfter = PathSecurity.sha256(src)
            val srcIntegrityOk = shaAfter == shaBefore
            if (!srcIntegrityOk) errors.add("CRITICAL: Source SHA-256 mismatch!")

            val finalAfterMetrics = if (finalExportTrack != null) currentAnalysis else null
            val destPath = finalExportTrack?.filePath ?: src.absolutePath
            val outSha = finalExportTrack?.sha256 ?: shaBefore

            val finalStatus = when {
                pausedNow -> "PAUSED"
                controlState() == PauseControlState.CANCELED -> "CANCELED"
                errors.isNotEmpty() -> "FAILED"
                wmReport.requested && !wmReport.verified -> "NEEDS_VALIDATION"
                plan.isValidNoOpAudio && finalExportTrack == null -> "COMPLETED_NO_OP"
                else -> "COMPLETED"
            }

            if (finalStatus == "COMPLETED" || finalStatus == "COMPLETED_NO_OP") {
                AutopilotJobStore.clearCheckpoint(storage.tempDir)
            }

            val exportSummary = if (exportReport != null && finalExportTrack != null) {
                DinExportSummary(
                    performed = true,
                    format = exportReport.format,
                    sampleRate = exportReport.sampleRate,
                    bitDepth = exportReport.bitDepth,
                    bitrateKbps = exportReport.bitrateKbps,
                    destinationPath = finalExportTrack.filePath,
                    outputSizeBytes = exportReport.fileSizeBytes,
                    postDecodeVerified = exportReport.passed
                )
            } else {
                DinExportSummary(performed = false, format = "SOURCE_PRESERVED", sampleRate = beforeAnalysis.sampleRate, bitDepth = beforeAnalysis.bitDepth, destinationPath = src.absolutePath)
            }

            val limitations = buildList {
                if (!availability.ffmpegBundled) add("FFmpeg/libFLAC/LAME/libvorbis/libopus native encoders are not bundled (WAV 16/24-bit & MediaCodec AAC-LC available).")
                if (!availability.fpcalcBundled) add("Acoustic fingerprint is local FFT constellation only (no Chromaprint/AcoustID cloud lookup).")
                add("LiteRT-LM LLM runtime not bundled; Autopilot intelligence runs 100% deterministically on-device.")
            }

            val din = DinReport(
                dinId = jobId,
                createdAt = System.currentTimeMillis(),
                automationLevel = prefs.level,
                goal = prefs.goal,
                finalStatus = finalStatus,
                sourceFileName = track.displayName,
                sourceFilePath = track.filePath,
                sourceSha256Before = shaBefore,
                sourceSha256After = shaAfter,
                sourceIntegrityOk = srcIntegrityOk,
                initialDiagnosis = plan.diagnosis,
                detectedDefects = plan.diagnosis.detectedDefects,
                executedSteps = executedDin,
                skippedSteps = skippedDin,
                validations = validations,
                beforeMetrics = beforeAnalysis,
                afterMetrics = finalAfterMetrics,
                metadataReport = DinMetadataReport(
                    confirmedTags = confirmedTags,
                    proposedTags = proposedTags,
                    savedCopyPath = savedMetaPath,
                    statusNote = if (savedMetaPath != null) "Sidecar written with confirmed/proposed separation" else "Confirmed source metadata audited"
                ),
                coverStatus = coverStatus,
                coverPath = null,
                fingerprintReport = fpReport,
                watermarkReport = wmReport,
                exportSummary = exportSummary,
                outputSha256 = outSha,
                destinationPath = destPath,
                warnings = warnings,
                errors = errors,
                totalDurationMs = System.currentTimeMillis() - startMs,
                realLimitations = limitations
            )

            val exportFiles = DinReportGenerator.persistDinBundle(din, storage)
            val (reportId, _) = repository.persistReport(
                module = ModuleType.REPORTS,
                inputName = track.displayName,
                inputPath = track.filePath,
                outputName = finalExportTrack?.displayName ?: "",
                outputPath = destPath,
                status = if (finalStatus.startsWith("COMPLETED")) "SUCCESS" else finalStatus,
                summary = "DIN [$finalStatus] · ${executedDin.size} executed, ${skippedDin.size} skipped · ${din.initialDiagnosis.signalProfile}",
                paramsJson = din.toJsonObject(),
                before = beforeAnalysis,
                after = finalAfterMetrics
            )

            AutopilotExecutionResult(
                din = din,
                exportFiles = exportFiles,
                finalOutputTrack = finalExportTrack,
                plan = plan.copy(steps = liveSteps),
                reportId = reportId,
                paused = pausedNow
            )
        } finally {
            // Keep paused checkpoint WAV if paused so Resume works; clean all temp buffers on terminal states
            if (!pausedNow) {
                tempFiles.forEach { if (it.exists()) it.delete() }
            }
        }
    }

    private fun readConfirmedMetadata(src: File): MetadataDraft {
        val probed = MediaDecoder.probe(src)
        val wavMeta = try {
            if (WavCodec.isWavFile(src)) WavCodec.readHeader(src).metadata else emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        return MetadataDraft(
            title = wavMeta["title"] ?: probed.title,
            artist = wavMeta["artist"] ?: probed.artist,
            album = wavMeta["album"] ?: probed.album,
            genre = wavMeta["genre"] ?: probed.genre,
            year = wavMeta["year"] ?: probed.year,
            trackNumber = wavMeta["trackNumber"] ?: "",
            comment = wavMeta["comment"] ?: ""
        )
    }
}
