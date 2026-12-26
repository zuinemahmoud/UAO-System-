package com.example.core.autopilot

import android.content.Context
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.HardwareAdaptationEngine
import java.io.File
import java.util.Locale
import java.util.UUID

enum class UnifiedWorkflowMode(val label: String, val skipsUserApproval: Boolean) {
    AUTO("Automatique", skipsUserApproval = true),
    ASSISTED("Assisté (Validation)", skipsUserApproval = false),
    HYBRID_AI("Hybride IA + Léa", skipsUserApproval = false),
    BATCH("Lot / Album", skipsUserApproval = true)
}

enum class UnifiedWorkflowStep(
    val order: Int,
    val title: String,
    val targetModule: ModuleType
) {
    SELECT_IMPORT(1, "Sélection / Import", ModuleType.QUICK_ACTIONS),
    ANALYZE(2, "Analyse & métriques", ModuleType.ANALYZE),
    DIAGNOSE_COMPARE(3, "Diagnostic & Plateformes", ModuleType.COMPARE),
    PROPOSE_AI_LEA(4, "Proposition IA / Léa", ModuleType.AI_CREATIVE),
    USER_APPROVAL(5, "Validation utilisateur", ModuleType.MASTER),
    CLEAN_RESTORE_EDIT(6, "Nettoyage / Restauration", ModuleType.CLEANING),
    MASTER_EXPORT_META(7, "Mastering / Conversion / Tags", ModuleType.MASTER),
    QUALITY_VERIFY(8, "Contrôle Qualité & SHA-256", ModuleType.ANALYZE),
    COMPARE_REPORT(9, "Comparaison A/B/C & Rapport", ModuleType.REPORTS)
}

enum class UnifiedStepStatus {
    PENDING,
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
    SKIPPED,
    FAILED
}

data class UnifiedStepState(
    val step: UnifiedWorkflowStep,
    val status: UnifiedStepStatus = UnifiedStepStatus.PENDING,
    val note: String = ""
)

data class UnifiedWorkflowSession(
    val jobId: String,
    val mode: UnifiedWorkflowMode,
    val goalId: String,
    val commandText: String,
    val targetReleaseFormat: String,
    val sourceFilePath: String,
    val workingAudioPath: String,
    val sourceSha256: String,
    val batchFilePaths: List<String> = emptyList(),
    val recommendedParallelism: Int = 1,
    val steps: List<UnifiedStepState> = UnifiedWorkflowStep.entries.map { UnifiedStepState(it) },
    val analysis: AnalysisResult? = null,
    val leaPlans: List<LeaWorkflowPlan> = emptyList(),
    val hybridPlan: HybridDspPlan? = null,
    val pausedAwaitingApproval: Boolean = false,
    val overallStatus: String = "PENDING", // PENDING, RUNNING, PAUSED_AWAITING_APPROVAL, COMPLETED, FAILED, CANCELED
    val updatedAt: Long = System.currentTimeMillis()
) {
    val completedCount: Int
        get() = steps.count { it.status == UnifiedStepStatus.COMPLETED || it.status == UnifiedStepStatus.SKIPPED }

    val progressFraction: Float
        get() = (completedCount.toFloat() / UnifiedWorkflowStep.entries.size.toFloat()).coerceIn(0f, 1f)

    val nextIncompleteStep: UnifiedWorkflowStep?
        get() = steps.firstOrNull {
            it.status == UnifiedStepStatus.PENDING ||
                it.status == UnifiedStepStatus.AWAITING_APPROVAL ||
                it.status == UnifiedStepStatus.RUNNING
        }?.step
}

/**
 * Unified 9-step audio workflow coordinator consolidating Autopilot, DIN, Léa,
 * Hybrid AI, Simple Mode, and Batch processing around [ProcessingCheckpointStore]
 * without duplicating underlying DSP engines.
 */
object UnifiedWorkflowEngine {

    /**
     * Scales batch parallelism dynamically from device RAM (sequential on <= 4.5 GB,
     * controlled parallelism on 8-32 GB). Never applies a fixed global RAM cap.
     */
    fun computeRecommendedParallelism(
        totalRamMb: Long,
        availableRamMb: Long,
        batchCount: Int
    ): Int {
        if (batchCount <= 1) return 1
        return when {
            totalRamMb <= 4608L || availableRamMb < 1400L -> 1
            totalRamMb <= 8192L || availableRamMb < 2800L -> minOf(2, batchCount)
            totalRamMb <= 14336L -> minOf(3, batchCount)
            else -> minOf(4, batchCount)
        }
    }

    fun createInitialSession(
        mode: UnifiedWorkflowMode,
        sourceFile: File,
        sourceSha256: String,
        goalId: String = AutopilotGoal.STREAMING_RELEASE.id,
        commandText: String = DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE,
        targetReleaseFormat: String = "Streaming (-14 LUFS)",
        batchFiles: List<File> = emptyList(),
        totalRamMb: Long = 4096L,
        availableRamMb: Long = 2048L
    ): UnifiedWorkflowSession {
        val paths = if (batchFiles.isNotEmpty()) batchFiles.map { it.absolutePath } else listOf(sourceFile.absolutePath)
        val parallelism = computeRecommendedParallelism(totalRamMb, availableRamMb, paths.size)
        return UnifiedWorkflowSession(
            jobId = "wf_${UUID.randomUUID().toString().take(8)}",
            mode = mode,
            goalId = goalId,
            commandText = commandText,
            targetReleaseFormat = targetReleaseFormat,
            sourceFilePath = sourceFile.absolutePath,
            workingAudioPath = sourceFile.absolutePath,
            sourceSha256 = sourceSha256,
            batchFilePaths = paths,
            recommendedParallelism = parallelism
        )
    }

    fun toDinControlMode(mode: UnifiedWorkflowMode): DinControlMode =
        if (mode.skipsUserApproval) DinControlMode.AUTOMATIQUE else DinControlMode.ASSISTE

    fun buildCheckpoint(session: UnifiedWorkflowSession): ProcessingCheckpoint {
        val completed = session.steps
            .filter { it.status == UnifiedStepStatus.COMPLETED || it.status == UnifiedStepStatus.SKIPPED }
            .map { it.step.name }
        val notes = linkedMapOf<String, String>()
        session.steps.filter { it.note.isNotBlank() }.forEach { notes[it.step.name] = it.note }
        return ProcessingCheckpoint(
            jobId = session.jobId,
            commandText = session.commandText,
            mode = toDinControlMode(session.mode),
            goalId = session.goalId,
            sourceFilePath = session.sourceFilePath,
            sourceSha256 = session.sourceSha256,
            workingAudioPath = session.workingAudioPath,
            canonicalMasterPath = session.workingAudioPath.takeIf { it != session.sourceFilePath },
            completedStages = completed,
            stageNotes = notes,
            status = session.overallStatus,
            updatedAt = session.updatedAt
        )
    }

    fun resumeFromCheckpoint(
        checkpoint: ProcessingCheckpoint,
        modeOverride: UnifiedWorkflowMode? = null,
        targetReleaseFormat: String = "Streaming (-14 LUFS)"
    ): UnifiedWorkflowSession {
        val completedSet = checkpoint.completedStages.toSet()
        val resolvedMode = modeOverride ?: if (checkpoint.mode == DinControlMode.ASSISTE) {
            UnifiedWorkflowMode.ASSISTED
        } else {
            UnifiedWorkflowMode.AUTO
        }
        val restoredSteps = UnifiedWorkflowStep.entries.map { step ->
            val note = checkpoint.stageNotes[step.name].orEmpty()
            val status = if (step.name in completedSet) {
                UnifiedStepStatus.COMPLETED
            } else if (step == UnifiedWorkflowStep.USER_APPROVAL && checkpoint.status == "PAUSED_AWAITING_APPROVAL") {
                UnifiedStepStatus.AWAITING_APPROVAL
            } else {
                UnifiedStepStatus.PENDING
            }
            UnifiedStepState(step, status, note)
        }
        return UnifiedWorkflowSession(
            jobId = checkpoint.jobId,
            mode = resolvedMode,
            goalId = checkpoint.goalId,
            commandText = checkpoint.commandText,
            targetReleaseFormat = targetReleaseFormat,
            sourceFilePath = checkpoint.sourceFilePath,
            workingAudioPath = checkpoint.workingAudioPath,
            sourceSha256 = checkpoint.sourceSha256,
            batchFilePaths = listOf(checkpoint.sourceFilePath),
            steps = restoredSteps,
            pausedAwaitingApproval = checkpoint.status == "PAUSED_AWAITING_APPROVAL",
            overallStatus = checkpoint.status,
            updatedAt = checkpoint.updatedAt
        )
    }

    fun updateStep(
        session: UnifiedWorkflowSession,
        step: UnifiedWorkflowStep,
        status: UnifiedStepStatus,
        note: String = ""
    ): UnifiedWorkflowSession {
        val updated = session.steps.map {
            if (it.step == step) it.copy(status = status, note = note.ifBlank { it.note }) else it
        }
        val nowAwaiting = updated.any { it.status == UnifiedStepStatus.AWAITING_APPROVAL }
        val overall = when {
            updated.any { it.status == UnifiedStepStatus.FAILED } -> "FAILED"
            nowAwaiting -> "PAUSED_AWAITING_APPROVAL"
            updated.all { it.status == UnifiedStepStatus.COMPLETED || it.status == UnifiedStepStatus.SKIPPED } -> "COMPLETED"
            updated.any { it.status == UnifiedStepStatus.RUNNING } -> "RUNNING"
            else -> session.overallStatus
        }
        return session.copy(
            steps = updated,
            pausedAwaitingApproval = nowAwaiting,
            overallStatus = overall,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun approveUserGate(session: UnifiedWorkflowSession, note: String = "Paramètres validés par l'utilisateur"): UnifiedWorkflowSession {
        return updateStep(session, UnifiedWorkflowStep.USER_APPROVAL, UnifiedStepStatus.COMPLETED, note)
            .copy(pausedAwaitingApproval = false, overallStatus = "RUNNING")
    }

    /**
     * Executes the planning phase (Steps 1 to 4) and either pauses at Step 5 (ASSISTED / HYBRID_AI)
     * or auto-skips Step 5 (AUTO / BATCH). Saves an atomic checkpoint after each completed step.
     */
    suspend fun executePlanningSteps(
        context: Context,
        initial: UnifiedWorkflowSession,
        track: AudioTrackItem?,
        precomputedAnalysis: AnalysisResult? = null,
        checkpointTempDir: File? = null,
        onProgress: (UnifiedWorkflowSession) -> Unit = {}
    ): UnifiedWorkflowSession {
        val hw = HardwareAdaptationEngine.assessDevice(context)
        var s = initial.copy(
            recommendedParallelism = computeRecommendedParallelism(
                hw.totalRamMb,
                hw.availableRamMb,
                initial.batchFilePaths.size
            ),
            overallStatus = "RUNNING"
        )

        fun persist() {
            if (checkpointTempDir != null) {
                ProcessingCheckpointStore.save(checkpointTempDir, buildCheckpoint(s))
            }
            onProgress(s)
        }

        // Step 1: Select / Import
        if (s.steps[0].status != UnifiedStepStatus.COMPLETED) {
            s = updateStep(s, UnifiedWorkflowStep.SELECT_IMPORT, UnifiedStepStatus.COMPLETED, "${s.batchFilePaths.size} fichier(s) · parallélisme x${s.recommendedParallelism}")
            persist()
        }

        // Step 2: Analyze
        val analysis = if (s.steps[1].status != UnifiedStepStatus.COMPLETED) {
            val measured = precomputedAnalysis ?: com.example.core.dsp.AudioAnalyzer.analyzeWav(
                wavFile = File(s.sourceFilePath),
                originalFile = File(s.sourceFilePath)
            )
            s = s.copy(analysis = measured)
            s = updateStep(
                s,
                UnifiedWorkflowStep.ANALYZE,
                UnifiedStepStatus.COMPLETED,
                "${"%.1f".format(Locale.US, measured.lufsIntegrated)} LUFS · ${"%.1f".format(Locale.US, measured.truePeakDbtp)} dBTP"
            )
            persist()
            measured
        } else {
            s.analysis
        }

        // Step 3: Diagnose & Platform Comparison
        if (s.steps[2].status != UnifiedStepStatus.COMPLETED) {
            val diagNote = if (analysis != null) {
                val deltaSpotify = -14.0 - analysis.lufsIntegrated
                "Écart Spotify : ${if (deltaSpotify >= 0) "+" else ""}${"%.1f".format(Locale.US, deltaSpotify)} LU · Clip : ${analysis.clippingSamples}"
            } else {
                "Diagnostic prêt"
            }
            s = updateStep(s, UnifiedWorkflowStep.DIAGNOSE_COMPARE, UnifiedStepStatus.COMPLETED, diagNote)
            persist()
        }

        // Step 4: AI / Léa Proposal with transparent math & bounded JSON DSP parsing
        if (s.steps[3].status != UnifiedStepStatus.COMPLETED) {
            val leaPlans = LeaWorkflowEngine.proposeWorkflows(
                track = track,
                analysis = analysis,
                userQuery = s.commandText,
                availableRamMb = hw.availableRamMb,
                totalRamMb = hw.totalRamMb
            )
            val hybridPlan = if (s.mode == UnifiedWorkflowMode.HYBRID_AI && File(s.sourceFilePath).exists()) {
                HybridAudioAiWorkflowEngine.diagnoseAndPlan(
                    context = context,
                    audioFile = File(s.sourceFilePath),
                    targetReleaseFormat = s.targetReleaseFormat
                ).second
            } else null

            s = s.copy(leaPlans = leaPlans, hybridPlan = hybridPlan)
            val proposalNote = when {
                hybridPlan != null -> hybridPlan.modelUsed
                leaPlans.isNotEmpty() -> "${leaPlans.size} plan(s) Léa calculés hors ligne"
                else -> "Plan déterministe prêt"
            }
            s = updateStep(s, UnifiedWorkflowStep.PROPOSE_AI_LEA, UnifiedStepStatus.COMPLETED, proposalNote)
            persist()
        }

        // Step 5: Approval gate (paused in ASSISTED/HYBRID_AI, auto-skipped in AUTO/BATCH)
        s = if (s.mode.skipsUserApproval) {
            updateStep(s, UnifiedWorkflowStep.USER_APPROVAL, UnifiedStepStatus.SKIPPED, "Mode ${s.mode.label} : validation auto")
        } else {
            updateStep(s, UnifiedWorkflowStep.USER_APPROVAL, UnifiedStepStatus.AWAITING_APPROVAL, "En attente de validation des paramètres")
        }
        persist()
        return s
    }

    fun buildSummaryReport(session: UnifiedWorkflowSession): String = buildString {
        appendLine("=== UAO WORKFLOW UNIFIÉ #${session.jobId} ===")
        appendLine("Mode : ${session.mode.label} · Statut : ${session.overallStatus}")
        appendLine("Progression : ${session.completedCount}/${UnifiedWorkflowStep.entries.size} étapes (${(session.progressFraction * 100).toInt()} %)")
        appendLine("Fichiers : ${session.batchFilePaths.size} · Parallélisme RAM-adaptatif : x${session.recommendedParallelism}")
        session.hybridPlan?.let {
            appendLine("IA / DSP : ${it.modelUsed} · Cible ${it.targetLufs} LUFS / Plafond ${it.peakCeilingDb} dBTP")
        }
        appendLine("Étapes :")
        session.steps.forEach { st ->
            appendLine("  ${st.step.order}. [${st.status.name}] ${st.step.title}${if (st.note.isNotBlank()) " — ${st.note}" else ""}")
        }
        appendLine("======================================")
    }
}
