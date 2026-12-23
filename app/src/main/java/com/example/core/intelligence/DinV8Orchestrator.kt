package com.example.core.intelligence

import android.content.Context
import com.example.core.analysis.AudioAnalysisEngine
import com.example.core.autopilot.DINWorkflowEngine
import com.example.core.autopilot.DinControlMode
import com.example.core.autopilot.DinWorkflowRequest
import com.example.core.autopilot.DinWorkflowResult
import com.example.core.autopilot.PauseControlState
import com.example.core.autopilot.ProcessingCheckpoint
import com.example.core.models.AnalysisResult
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import java.io.File

enum class DinV8Stage(val index: Int, val title: String) {
    FILE_SELECTION(1, "Sélection des fichiers"),
    INVENTORY_ID(2, "Identification et inventaire"),
    TECH_ANALYSIS(3, "Analyse technique"),
    AI_INTERPRETATION(4, "Interprétation IA"),
    REFERENCE_COMPARISON(5, "Comparaison références"),
    DIAGNOSIS(6, "Diagnostic"),
    TREATMENT_PLAN(7, "Plan de traitement"),
    USER_VALIDATION(8, "Validation utilisateur"),
    DSP_EXECUTION(9, "Exécution DSP"),
    RE_ANALYSIS(10, "Nouvelle analyse"),
    QUALITY_CONTROL(11, "Contrôle qualité indépendant"),
    FINGERPRINT_WATERMARK(12, "Fingerprint & Watermark"),
    METADATA_VERIFY(13, "Vérification métadonnées"),
    EXPORT(14, "Export"),
    FINAL_REPORT(15, "Rapport final")
}

data class DinV8Result(
    val stagesCompleted: List<DinV8Stage>,
    val workflowResult: DinWorkflowResult,
    val intelligenceBefore: AudioIntelligenceReport,
    val intelligenceAfter: AudioIntelligenceReport?,
    val adaptivePlan: AdaptiveProcessingPlan,
    val comparisonBeforeAfter: ComparisonDelta?,
    val qcVerdict: QualityControlVerdict?,
    val sessionReport: V8SessionReport,
    val reportFiles: V8ReportFiles
)

/**
 * V8 15-stage DIN Intelligent Workflow Orchestrator.
 * Enriches [DINWorkflowEngine] without duplicating DSP/metadata/watermark logic,
 * adding Audio Intelligence diagnosis, Adaptive Planning, Independent Quality Control,
 * Personal Audio Profile awareness, and professional JSON/TXT/PDF session reporting.
 */
object DinV8Orchestrator {

    suspend fun runPipeline(
        context: Context,
        storage: UaoStorageManager,
        request: DinWorkflowRequest,
        mode: AdaptiveAutomationMode = AdaptiveAutomationMode.ASSISTED,
        profile: PersonalAudioProfile? = null,
        referenceAnalysis: AnalysisResult? = null,
        resumeCheckpoint: ProcessingCheckpoint? = null,
        planApproved: Boolean = false,
        controlState: () -> PauseControlState = { PauseControlState.RUNNING },
        onStage: (DinV8Stage, String) -> Unit = { _, _ -> }
    ): DinV8Result {
        val completed = mutableListOf<DinV8Stage>()
        val src = request.sourceFile
        onStage(DinV8Stage.FILE_SELECTION, src.name)
        completed.add(DinV8Stage.FILE_SELECTION)

        onStage(DinV8Stage.INVENTORY_ID, "SHA-256 & container inventory")
        val shaBefore = PathSecurity.sha256(src)
        completed.add(DinV8Stage.INVENTORY_ID)

        onStage(DinV8Stage.TECH_ANALYSIS, "Measuring BS.1770-4 / FFT / Stereo")
        val preForensic = AudioAnalysisEngine.analyzeFile(src, storage.tempDir) { controlState() == PauseControlState.CANCELED }
        val preAnalysis = preForensic.toAnalysisResultCompat(src)
        completed.add(DinV8Stage.TECH_ANALYSIS)

        val dinMode = when (mode) {
            AdaptiveAutomationMode.AUTO -> DinControlMode.AUTOMATIQUE
            AdaptiveAutomationMode.ASSISTED -> DinControlMode.ASSISTE
            AdaptiveAutomationMode.MANUAL -> DinControlMode.MANUEL
        }

        // Execute V7 DIN pipeline (handles AI interpretation, checkpoint pause/resume, DSP, WM, FP, Metadata, Export)
        onStage(DinV8Stage.AI_INTERPRETATION, "Consulting Multi-AI or offline fallback")
        val v7Result = DINWorkflowEngine.runWorkflow(
            context = context,
            storage = storage,
            request = request.copy(mode = dinMode),
            resumeCheckpoint = resumeCheckpoint,
            planApprovedInAssistedMode = planApproved,
            controlState = controlState
        )
        completed.add(DinV8Stage.AI_INTERPRETATION)

        val aiText = v7Result.aiFallbackResult?.response?.text
        val aiSource = v7Result.aiFallbackResult?.response?.providerId ?: "offline_deterministic"

        onStage(DinV8Stage.REFERENCE_COMPARISON, if (referenceAnalysis != null) "Comparing against reference" else "No reference supplied")
        if (referenceAnalysis != null) {
            AdvancedAudioComparisonEngine.comparePair(referenceAnalysis, preAnalysis, ComparisonMode.TRACK_VS_REFERENCE)
        }
        completed.add(DinV8Stage.REFERENCE_COMPARISON)

        onStage(DinV8Stage.DIAGNOSIS, "Building Audio Intelligence report")
        val intelBefore = AudioIntelligenceEngine.analyze(
            analysis = preAnalysis,
            metadata = v7Result.metadataBefore?.normalized,
            fingerprint = v7Result.fingerprintBefore,
            aiInterpretation = aiText,
            aiProviderLabel = aiSource
        )
        completed.add(DinV8Stage.DIAGNOSIS)

        onStage(DinV8Stage.TREATMENT_PLAN, "Generating adaptive processing plan")
        val activeProfile = profile ?: PersonalAudioProfileManager.getActiveProfile(context)
        val adaptivePlan = AdaptiveProcessingPlanner.buildPlan(intelBefore, mode, activeProfile)
        completed.add(DinV8Stage.TREATMENT_PLAN)

        if (v7Result.finalStatus == "PAUSED_AWAITING_APPROVAL" || v7Result.finalStatus == "PAUSED") {
            val report = V8SessionReport(
                sourceFileName = src.name,
                outputFileName = "",
                sourceSha256 = shaBefore,
                outputSha256 = "",
                intelligenceBefore = intelBefore,
                plan = adaptivePlan,
                intelligenceAfter = null,
                qcVerdict = null,
                aiDecisionsNote = v7Result.aiFallbackResult?.fallbackSummary ?: "Offline deterministic plan prepared.",
                fingerprintCode = v7Result.fingerprintBefore?.compactCode,
                identifiersSummary = null,
                warnings = v7Result.warnings,
                errors = v7Result.errors,
                finalStatus = v7Result.finalStatus
            )
            val files = V8SessionReportGenerator.exportAll(report, storage.reportsDir)
            V8SessionReportGenerator.recordHistory(context, report)
            return DinV8Result(completed, v7Result, intelBefore, null, adaptivePlan, null, null, report, files)
        }

        completed.add(DinV8Stage.USER_VALIDATION)
        completed.add(DinV8Stage.DSP_EXECUTION)

        val masterFile = v7Result.canonicalMasterFile
        val afterAnalysis: AnalysisResult? = if (masterFile != null && masterFile.exists()) {
            onStage(DinV8Stage.RE_ANALYSIS, "Re-analyzing rendered output")
            val postForensic = AudioAnalysisEngine.analyzeFile(masterFile, storage.tempDir)
            completed.add(DinV8Stage.RE_ANALYSIS)
            postForensic.toAnalysisResultCompat(masterFile)
        } else null

        val intelAfter = afterAnalysis?.let {
            AudioIntelligenceEngine.analyze(
                analysis = it,
                metadata = v7Result.metadataAfterWrite?.readBackInventory?.normalized,
                fingerprint = v7Result.fingerprintAfter
            )
        }

        val delta = if (afterAnalysis != null) {
            AdvancedAudioComparisonEngine.comparePair(preAnalysis, afterAnalysis, ComparisonMode.ORIGINAL_VS_PROCESSED)
        } else null

        val qcVerdict = if (masterFile != null && masterFile.exists()) {
            onStage(DinV8Stage.QUALITY_CONTROL, "Running independent QC checks")
            completed.add(DinV8Stage.QUALITY_CONTROL)
            QualityControlEngine.inspect(
                QualityControlRequest(
                    exportedFile = masterFile,
                    beforeAnalysis = preAnalysis,
                    afterAnalysis = afterAnalysis,
                    targetLufs = activeProfile.targetLufs.toDouble(),
                    maxTruePeakDbtp = activeProfile.ceilingDbtp.toDouble() + 0.3,
                    fingerprintValid = v7Result.postMasterIdentityOk,
                    watermarkRequested = request.enableWatermark,
                    watermarkVerified = v7Result.watermarkOutcome?.postEmbedVerified
                )
            )
        } else null

        completed.add(DinV8Stage.FINGERPRINT_WATERMARK)
        completed.add(DinV8Stage.METADATA_VERIFY)
        if (masterFile != null && masterFile.exists()) completed.add(DinV8Stage.EXPORT)

        onStage(DinV8Stage.FINAL_REPORT, "Writing JSON/TXT/PDF session report")
        val finalStatus = when {
            !v7Result.sourceIntegrityOk || v7Result.finalStatus == "FAILED" -> "FAILED"
            qcVerdict?.overallStatus == QcCheckStatus.FAIL -> "QC_FAILED"
            else -> v7Result.finalStatus
        }
        val report = V8SessionReport(
            sourceFileName = src.name,
            outputFileName = masterFile?.name.orEmpty(),
            sourceSha256 = shaBefore,
            outputSha256 = v7Result.canonicalMasterSha256,
            intelligenceBefore = intelBefore,
            plan = adaptivePlan,
            intelligenceAfter = intelAfter,
            qcVerdict = qcVerdict,
            aiDecisionsNote = v7Result.aiFallbackResult?.fallbackSummary ?: "Offline numeric intelligence only.",
            fingerprintCode = v7Result.fingerprintAfter?.compactCode ?: v7Result.fingerprintBefore?.compactCode,
            identifiersSummary = v7Result.metadataAfterWrite?.readBackInventory?.normalized?.let {
                "ISRC=${it.isrc.ifBlank { "-" }}, MBID=${it.musicBrainzRecordingId.ifBlank { "-" }}"
            },
            warnings = v7Result.warnings,
            errors = v7Result.errors,
            finalStatus = finalStatus
        )
        val files = V8SessionReportGenerator.exportAll(report, storage.reportsDir)
        V8SessionReportGenerator.recordHistory(context, report)
        completed.add(DinV8Stage.FINAL_REPORT)

        return DinV8Result(
            stagesCompleted = completed,
            workflowResult = v7Result,
            intelligenceBefore = intelBefore,
            intelligenceAfter = intelAfter,
            adaptivePlan = adaptivePlan,
            comparisonBeforeAfter = delta,
            qcVerdict = qcVerdict,
            sessionReport = report,
            reportFiles = files
        )
    }

    private fun com.example.core.analysis.ForensicAudioReport.toAnalysisResultCompat(file: File): AnalysisResult {
        return this.baseAnalysis.copy(filePath = file.absolutePath, fileName = file.name)
    }
}
