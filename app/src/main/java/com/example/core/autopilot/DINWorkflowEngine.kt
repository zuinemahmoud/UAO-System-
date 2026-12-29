package com.example.core.autopilot

import android.content.Context
import com.example.core.ai.AIFallbackManager
import com.example.core.ai.AIRouter
import com.example.core.ai.AiCapability
import com.example.core.ai.AiFallbackExecutionResult
import com.example.core.ai.RoutingTargetKind
import com.example.core.analysis.AudioAnalysisEngine
import com.example.core.analysis.ForensicAudioReport
import com.example.core.audio.FlacDecoder
import com.example.core.audio.FlacEncoder
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.dsp.AudioAnalyzer
import com.example.core.dsp.StemInteropAuditResult
import com.example.core.dsp.StemInteropValidator
import com.example.core.dsp.StemSeparationResult
import com.example.core.dsp.StemSeparatorEngine
import com.example.core.external.AcoustIDClient
import com.example.core.external.AcoustIdResponse
import com.example.core.external.MetadataMergePlanner
import com.example.core.external.MusicBrainzClient
import com.example.core.external.MusicBrainzQueryResult
import com.example.core.external.SafeMergePlan
import com.example.core.fingerprint.AudioFingerprintEngine
import com.example.core.fingerprint.AudioFingerprintProfile
import com.example.core.fingerprint.FingerprintComparisonResult
import com.example.core.mastering.MasteringExecutionPlan
import com.example.core.mastering.MasteringOrchestrationResult
import com.example.core.mastering.MasteringOrchestrator
import com.example.core.metadata.AudioMetadataEngine
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.metadata.EmbeddedArtworkData
import com.example.core.metadata.MetadataInventory
import com.example.core.metadata.MetadataWriteVerificationResult
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.core.watermark.WatermarkEngine
import com.example.core.watermark.WatermarkProtectionOutcome
import com.example.core.watermark.WatermarkProtectionSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class DinControlMode(val label: String, val description: String) {
    AUTOMATIQUE("Automatique", "Exécution autonome complète jusqu'au Master FLAC 24b/48kHz vérifié"),
    ASSISTE("Assisté", "Analyse et planification IA/DSP puis pause pour approbation avant écriture"),
    MANUEL("Manuel", "Exécution sélective des étapes cochées avec paramètres personnalisables")
}

enum class DinWorkflowStage(val label: String) {
    FORENSIC_ANALYSIS("Analyse forensique complète"),
    MULTI_AI_PLANNING("Planification Multi-IA / Offline"),
    MASTERING_CANONICAL_FLAC("Mastering & Master canonique FLAC 24b/48k"),
    WATERMARK_PROTECTION("Watermark cryptographique & vérification"),
    FINGERPRINT_HISTORY("Empreinte acoustique & historique"),
    EXTERNAL_IDENTIFICATION("Identification AcoustID / MusicBrainz"),
    METADATA_INTEGRITY("Métadonnées multi-conteneurs & vérification"),
    STEMS_INTEROP_AUDIT("Audit Stems & interopérabilité codecs"),
    ARTWORK_RELEASE_PREP("Couverture & préparation publication"),
    FINAL_VERIFICATION("Vérification intégrité SHA-256 finale")
}

data class DinWorkflowRequest(
    val sourceFile: File,
    val commandText: String = DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE,
    val mode: DinControlMode = DinControlMode.AUTOMATIQUE,
    val goal: AutopilotGoal = AutopilotGoal.STREAMING_RELEASE,
    val preferMfthReference: Boolean = false,
    val manualSelectedStages: Set<DinWorkflowStage> = DinWorkflowStage.entries.toSet(),
    val manualPlanOverride: MasteringExecutionPlan? = null,
    val metadataOverride: AudioMetadataRecord? = null,
    val overwriteConfirmedTags: Boolean = false,
    val enableMultiAiPlanning: Boolean = true,
    val enableExternalLookup: Boolean = false,
    val enableMetadataWrite: Boolean = true,
    val enableWatermark: Boolean = false,
    val watermarkOwnerLabel: String = "MFTH Studio",
    val watermarkStrengthDb: Double = -24.0,
    val runWatermarkRobustness: Boolean = false,
    val enableStemsAndInteropAudit: Boolean = false,
    val artworkToEmbed: EmbeddedArtworkData? = null,
    val acoustIdBaseUrl: String = "https://api.acoustid.org/v2",
    val musicBrainzBaseUrl: String = "https://musicbrainz.org/ws/2",
    val musicBrainzMinIntervalMs: Long = 1000L
)

data class DinWorkflowProgress(
    val stage: DinWorkflowStage,
    val progress: Float,
    val message: String,
    val mode: DinControlMode
)

data class DinWorkflowResult(
    val jobId: String,
    val commandText: String,
    val mode: DinControlMode,
    val goal: AutopilotGoal,
    val finalStatus: String,
    val sourceFilePath: String,
    val sourceFileName: String,
    val sourceSha256Before: String,
    val sourceSha256After: String,
    val sourceIntegrityOk: Boolean,
    val forensicReport: ForensicAudioReport,
    val aiRouteKind: RoutingTargetKind,
    val aiFallbackResult: AiFallbackExecutionResult?,
    val planUsed: MasteringExecutionPlan,
    val masteringResult: MasteringOrchestrationResult?,
    val canonicalMasterFile: File?,
    val canonicalMasterSha256: String,
    val watermarkOutcome: WatermarkProtectionOutcome?,
    val fingerprintBefore: AudioFingerprintProfile?,
    val fingerprintAfter: AudioFingerprintProfile?,
    val duplicateMatches: List<FingerprintComparisonResult>,
    val postMasterIdentityOk: Boolean?,
    val acoustIdResponse: AcoustIdResponse?,
    val musicBrainzResult: MusicBrainzQueryResult?,
    val mergePlan: SafeMergePlan?,
    val metadataBefore: MetadataInventory?,
    val metadataAfterWrite: MetadataWriteVerificationResult?,
    val stemSeparationResult: StemSeparationResult?,
    val stemInteropAudit: StemInteropAuditResult?,
    val artworkPresentOrEmbedded: Boolean,
    val artworkNote: String,
    val executedStages: List<DinWorkflowStage>,
    val skippedStageReasons: Map<DinWorkflowStage, String>,
    val warnings: List<String>,
    val errors: List<String>,
    val checkpointSaved: ProcessingCheckpoint?,
    val totalDurationMs: Long
)

/**
 * V7 Central DIN / Multi-AI Workflow Orchestrator.
 * Executes `"Analyser et optimiser automatiquement cet audio"` across Automatique / Assisté / Manuel modes
 * with atomic checkpoints, Pause/Cancel/Resume, AI-independent DSP fallback, and single FLAC 24b/48kHz governance.
 */
object DINWorkflowEngine {

    const val COMMAND_ANALYZE_OPTIMIZE = "Analyser et optimiser automatiquement cet audio"

    suspend fun runWorkflow(
        context: Context,
        storage: UaoStorageManager,
        request: DinWorkflowRequest,
        resumeCheckpoint: ProcessingCheckpoint? = null,
        planApprovedInAssistedMode: Boolean = false,
        controlState: () -> PauseControlState = { PauseControlState.RUNNING },
        httpClient: OkHttpClient? = null,
        onProgress: (DinWorkflowProgress) -> Unit = {}
    ): DinWorkflowResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val src = request.sourceFile
        require(src.exists() && src.isFile) { "Source audio missing: ${src.absolutePath}" }

        val shaBefore = PathSecurity.sha256(src)
        val jobId = resumeCheckpoint?.jobId ?: "din7_${UUID.randomUUID().toString().take(8)}"
        val completedStages = resumeCheckpoint?.completedStages?.toMutableSet() ?: mutableSetOf()
        val stageNotes = resumeCheckpoint?.stageNotes?.toMutableMap() ?: mutableMapOf()
        val executedStages = mutableListOf<DinWorkflowStage>()
        val skippedReasons = linkedMapOf<DinWorkflowStage, String>()
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val tempArtifacts = mutableListOf<File>()

        fun emit(stage: DinWorkflowStage, pct: Float, msg: String) {
            onProgress(DinWorkflowProgress(stage, pct.coerceIn(0f, 1f), msg, request.mode))
        }

        fun isStageAllowed(stage: DinWorkflowStage): Boolean {
            if (request.mode != DinControlMode.MANUEL) return true
            return stage in request.manualSelectedStages
        }

        var workingTarget = resumeCheckpoint
            ?.takeIf { ProcessingCheckpointStore.validateIntegrityForResume(it, storage.dataRoot, storage.tempDir) }
            ?.let { File(it.workingAudioPath) }
            ?: src

        var canonicalMasterFile: File? = resumeCheckpoint?.canonicalMasterPath?.let { File(it) }?.takeIf { it.exists() }

        fun saveCheckpoint(status: String): ProcessingCheckpoint {
            val cp = ProcessingCheckpoint(
                jobId = jobId,
                commandText = request.commandText,
                mode = request.mode,
                goalId = request.goal.id,
                sourceFilePath = src.absolutePath,
                sourceSha256 = shaBefore,
                workingAudioPath = workingTarget.absolutePath,
                canonicalMasterPath = canonicalMasterFile?.absolutePath,
                completedStages = completedStages.toList(),
                stageNotes = stageNotes.toMap(),
                status = status
            )
            ProcessingCheckpointStore.save(storage.tempDir, cp)
            return cp
        }

        var cachedForensic: ForensicAudioReport? = null
        fun decodeAudioToWav(source: File, outWav: File, isCancelled: () -> Boolean) {
            when {
                WavCodec.isWavFile(source) -> WavCodec.copyWavBitPerfect(source, outWav)
                source.extension.equals("flac", ignoreCase = true) ->
                    FlacDecoder.decodeFlacToWav(source, outWav, isCancelled)
                else -> MediaDecoder.decodeToTempWav(source, outWav, isCancelled)
            }
        }

        try {
            // 1. FORENSIC ANALYSIS (Always baseline)
            emit(DinWorkflowStage.FORENSIC_ANALYSIS, 0.08f, "Analyse forensique conteneur & BS.1770-4…")
            val forensic = AudioAnalysisEngine.analyzeFile(
                sourceFile = src,
                tempDir = storage.tempDir,
                isCancelled = { controlState() == PauseControlState.CANCELED }
            )
            cachedForensic = forensic
            completedStages.add(DinWorkflowStage.FORENSIC_ANALYSIS.name)
            executedStages.add(DinWorkflowStage.FORENSIC_ANALYSIS)
            stageNotes[DinWorkflowStage.FORENSIC_ANALYSIS.name] =
                "${forensic.container.detectedContainer} ${forensic.container.sampleRate}Hz ${forensic.metrics.lufsIntegrated} LUFS"

            val deterministicPlan = MasteringOrchestrator.buildDeterministicPlan(
                forensic = forensic,
                goal = request.goal,
                preferMfthReference = request.preferMfthReference
            )

            // 2. MULTI-IA PLANNING (Advisory on numeric metrics ONLY — never sends audio/fingerprint)
            var aiRouteKind = RoutingTargetKind.LOCAL_DETERMINISTIC_DSP
            var aiFallbackResult: AiFallbackExecutionResult? = null
            var effectivePlan = request.manualPlanOverride ?: deterministicPlan

            if (controlState() == PauseControlState.CANCELED) throw InterruptedException("DIN V7 canceled")

            if (request.enableMultiAiPlanning && isStageAllowed(DinWorkflowStage.MULTI_AI_PLANNING) &&
                request.manualPlanOverride == null
            ) {
                emit(DinWorkflowStage.MULTI_AI_PLANNING, 0.16f, "Consultation Multi-IA (métriques uniquement)…")
                val route = AIRouter.routeOperation(
                    context = context,
                    taskKind = "mastering_planning",
                    capability = AiCapability.PLANNING,
                    includesPrivateAudioOrFingerprint = false
                )
                aiRouteKind = route.kind
                if (route.kind == RoutingTargetKind.MULTI_AI_CLOUD_OR_LOCAL_TEXT && route.candidateProviders.isNotEmpty()) {
                    val sysPrompt = "You are UAO mastering planner. Respond ONLY compact JSON: " +
                        "{\"applyClean\":bool,\"applyEnhance\":bool,\"applyMaster\":bool,\"preferMfth\":bool,\"reason\":string}."
                    val userPrompt = buildMetricsPrompt(forensic, request.goal)
                    val invoker = if (httpClient != null) AIFallbackManager.invokerWithClient(httpClient)
                    else AIFallbackManager.invokerWithClient(com.example.core.ai.MultiAiHttpClient.sharedClient)
                    val fbRes = AIFallbackManager.executeWithFallback(
                        context = context,
                        taskKind = "mastering_planning",
                        capability = AiCapability.PLANNING,
                        systemPrompt = sysPrompt,
                        userPrompt = userPrompt,
                        includesPrivateAudioOrFingerprint = false,
                        invoker = invoker
                    )
                    aiFallbackResult = fbRes
                    if (fbRes.succeeded && fbRes.response != null) {
                        effectivePlan = mergeAiAdvisoryIntoPlan(deterministicPlan, fbRes.response.text, fbRes.response.providerId)
                        stageNotes[DinWorkflowStage.MULTI_AI_PLANNING.name] = "AI ${fbRes.response.providerId}: ${effectivePlan.notes}"
                    } else {
                        warnings.add("Multi-IA indisponible (${fbRes.fallbackSummary}) — plan déterministe conservé.")
                        stageNotes[DinWorkflowStage.MULTI_AI_PLANNING.name] = "Fallback déterministe (${fbRes.attempts.size} tentative(s))"
                    }
                } else {
                    stageNotes[DinWorkflowStage.MULTI_AI_PLANNING.name] = route.reason
                }
                completedStages.add(DinWorkflowStage.MULTI_AI_PLANNING.name)
                executedStages.add(DinWorkflowStage.MULTI_AI_PLANNING)
            } else {
                skippedReasons[DinWorkflowStage.MULTI_AI_PLANNING] = "Désactivé ou plan manuel fourni"
            }

            // Assisted Mode Pause Gate before mutating / writing files
            if (request.mode == DinControlMode.ASSISTE && !planApprovedInAssistedMode) {
                val pausedCp = saveCheckpoint("PAUSED_AWAITING_APPROVAL")
                return@withContext DinWorkflowResult(
                    jobId = jobId,
                    commandText = request.commandText,
                    mode = request.mode,
                    goal = request.goal,
                    finalStatus = "PAUSED_AWAITING_APPROVAL",
                    sourceFilePath = src.absolutePath,
                    sourceFileName = src.name,
                    sourceSha256Before = shaBefore,
                    sourceSha256After = PathSecurity.sha256(src),
                    sourceIntegrityOk = true,
                    forensicReport = forensic,
                    aiRouteKind = aiRouteKind,
                    aiFallbackResult = aiFallbackResult,
                    planUsed = effectivePlan,
                    masteringResult = null,
                    canonicalMasterFile = null,
                    canonicalMasterSha256 = "",
                    watermarkOutcome = null,
                    fingerprintBefore = null,
                    fingerprintAfter = null,
                    duplicateMatches = emptyList(),
                    postMasterIdentityOk = null,
                    acoustIdResponse = null,
                    musicBrainzResult = null,
                    mergePlan = null,
                    metadataBefore = AudioMetadataEngine.inspectFile(src),
                    metadataAfterWrite = null,
                    stemSeparationResult = null,
                    stemInteropAudit = null,
                    artworkPresentOrEmbedded = false,
                    artworkNote = "En attente d'approbation utilisateur (mode Assisté)",
                    executedStages = executedStages,
                    skippedStageReasons = skippedReasons,
                    warnings = warnings,
                    errors = errors,
                    checkpointSaved = pausedCp,
                    totalDurationMs = System.currentTimeMillis() - t0
                )
            }

            // Pause Gate helper for Automatique / Manuel
            if (controlState() == PauseControlState.PAUSED) {
                val pausedCp = saveCheckpoint("PAUSED")
                return@withContext pausedSnapshotResult(
                    jobId, request, shaBefore, forensic, aiRouteKind, aiFallbackResult, effectivePlan,
                    canonicalMasterFile, executedStages, skippedReasons, warnings, errors, pausedCp, t0
                )
            }

            // 3. MASTERING -> SINGLE CANONICAL FLAC 24b/48kHz
            var masteringResult: MasteringOrchestrationResult? = null
            if (isStageAllowed(DinWorkflowStage.MASTERING_CANONICAL_FLAC)) {
                if (DinWorkflowStage.MASTERING_CANONICAL_FLAC.name in completedStages && canonicalMasterFile != null) {
                    executedStages.add(DinWorkflowStage.MASTERING_CANONICAL_FLAC)
                } else {
                    emit(DinWorkflowStage.MASTERING_CANONICAL_FLAC, 0.34f, "Mastering et génération du Master FLAC 24b/48kHz…")
                    val masterRes = MasteringOrchestrator.executeToCanonicalMaster(
                        context = context,
                        sourceFile = src,
                        masterOutputDir = storage.outputDir,
                        tempDir = storage.tempDir,
                        planOverride = effectivePlan,
                        goal = request.goal,
                        preferMfthReference = request.preferMfthReference,
                        isCancelled = { controlState() == PauseControlState.CANCELED }
                    )
                    masteringResult = masterRes
                    canonicalMasterFile = masterRes.canonicalMasterFile
                    workingTarget = masterRes.canonicalMasterFile
                    warnings.addAll(masterRes.warnings)
                    completedStages.add(DinWorkflowStage.MASTERING_CANONICAL_FLAC.name)
                    executedStages.add(DinWorkflowStage.MASTERING_CANONICAL_FLAC)
                    stageNotes[DinWorkflowStage.MASTERING_CANONICAL_FLAC.name] =
                        "${masterRes.canonicalMasterFile.name} (${masterRes.canonicalRecord.bitDepth}b/${masterRes.canonicalRecord.sampleRate}Hz)"
                    saveCheckpoint("RUNNING")
                }
            } else {
                skippedReasons[DinWorkflowStage.MASTERING_CANONICAL_FLAC] = "Exclu par sélection manuelle"
            }

            if (controlState() == PauseControlState.CANCELED) throw InterruptedException("DIN V7 canceled")
            if (controlState() == PauseControlState.PAUSED) {
                val pausedCp = saveCheckpoint("PAUSED")
                return@withContext pausedSnapshotResult(
                    jobId, request, shaBefore, forensic, aiRouteKind, aiFallbackResult, effectivePlan,
                    canonicalMasterFile, executedStages, skippedReasons, warnings, errors, pausedCp, t0
                )
            }

            // 4. WATERMARKING (Re-seals canonical FLAC cleanly if canonical FLAC exists, else creates watermarked copy)
            var watermarkOutcome: WatermarkProtectionOutcome? = null
            if (request.enableWatermark && isStageAllowed(DinWorkflowStage.WATERMARK_PROTECTION)) {
                emit(DinWorkflowStage.WATERMARK_PROTECTION, 0.50f, "Tatouage cryptographique Keystore & vérification…")
                val targetAudio = canonicalMasterFile ?: workingTarget
                val decWav = File.createTempFile("v7_wm_in_", ".wav", storage.tempDir).also { tempArtifacts.add(it) }
                val wmWav = File.createTempFile("v7_wm_out_", ".wav", storage.tempDir).also { tempArtifacts.add(it) }
                decodeAudioToWav(targetAudio, decWav) { controlState() == PauseControlState.CANCELED }
                val protId = WatermarkEngine.buildProtectionId(request.watermarkOwnerLabel, shaBefore)
                val spec = WatermarkProtectionSpec(
                    protectionId = protId,
                    ownerLabel = request.watermarkOwnerLabel,
                    mfthProfileId = request.metadataOverride?.mfthProfileId?.ifBlank { "MFTH-STUDIO" } ?: "MFTH-STUDIO",
                    trackIdentifier = src.nameWithoutExtension,
                    strengthDb = request.watermarkStrengthDb
                )
                val wmRes = WatermarkEngine.embedAndVerifyWav(
                    context = context,
                    sourceWav = decWav,
                    outputWav = wmWav,
                    spec = spec,
                    tempDir = storage.tempDir,
                    runRobustnessSuite = request.runWatermarkRobustness,
                    isCancelled = { controlState() == PauseControlState.CANCELED }
                )
                watermarkOutcome = wmRes
                if (wmRes.postEmbedVerified && canonicalMasterFile != null) {
                    val tmpFlac = File.createTempFile("v7_wm_flac_", ".flac", storage.tempDir).also { tempArtifacts.add(it) }
                    FlacEncoder.encodeWavToFlac(wmWav, tmpFlac, isCancelled = { controlState() == PauseControlState.CANCELED })
                    PathSecurity.atomicCommit(tmpFlac, canonicalMasterFile, storage.outputDir)
                }
                if (!wmRes.postEmbedVerified) {
                    warnings.add("Vérification watermark faible (${(wmRes.verificationConfidence * 100).toInt()}%)")
                }
                completedStages.add(DinWorkflowStage.WATERMARK_PROTECTION.name)
                executedStages.add(DinWorkflowStage.WATERMARK_PROTECTION)
                stageNotes[DinWorkflowStage.WATERMARK_PROTECTION.name] = wmRes.auditMessage
            } else {
                skippedReasons[DinWorkflowStage.WATERMARK_PROTECTION] =
                    if (!request.enableWatermark) "Non activé dans la requête" else "Exclu par sélection manuelle"
            }

            if (controlState() == PauseControlState.CANCELED) throw InterruptedException("DIN V7 canceled")

            // 5. FINGERPRINT & VERSION HISTORY
            var fpBefore: AudioFingerprintProfile? = null
            var fpAfter: AudioFingerprintProfile? = null
            var duplicateMatches: List<FingerprintComparisonResult> = emptyList()
            var postMasterIdentityOk: Boolean? = null

            if (isStageAllowed(DinWorkflowStage.FINGERPRINT_HISTORY)) {
                emit(DinWorkflowStage.FINGERPRINT_HISTORY, 0.62f, "Empreinte acoustique locale & historique versions…")
                val beforeProf = AudioFingerprintEngine.fingerprintFile(
                    sourceFile = src,
                    tempDir = storage.tempDir,
                    mfthReferenceProtected = request.preferMfthReference,
                    isCancelled = { controlState() == PauseControlState.CANCELED }
                )
                fpBefore = beforeProf
                duplicateMatches = AudioFingerprintEngine.findSimilarInHistory(context, beforeProf)
                AudioFingerprintEngine.saveToHistory(context, beforeProf)

                canonicalMasterFile?.let { canon ->
                    val afterProf = AudioFingerprintEngine.fingerprintFile(
                        sourceFile = canon,
                        tempDir = storage.tempDir,
                        mfthReferenceProtected = request.preferMfthReference,
                        isCancelled = { controlState() == PauseControlState.CANCELED }
                    )
                    fpAfter = afterProf
                    val (ok, note) = AudioFingerprintEngine.verifyPostProcessingIdentity(beforeProf, afterProf)
                    postMasterIdentityOk = ok
                    if (!ok) warnings.add("Drift identité acoustique post-mastering: $note")
                    AudioFingerprintEngine.saveToHistory(context, afterProf)
                }
                completedStages.add(DinWorkflowStage.FINGERPRINT_HISTORY.name)
                executedStages.add(DinWorkflowStage.FINGERPRINT_HISTORY)
                stageNotes[DinWorkflowStage.FINGERPRINT_HISTORY.name] =
                    "Code ${beforeProf.compactCode}, doublons/versions=${duplicateMatches.size}"
            } else {
                skippedReasons[DinWorkflowStage.FINGERPRINT_HISTORY] = "Exclu par sélection manuelle"
            }

            // 6. EXTERNAL IDENTIFICATION (Consent-gated AcoustID + MusicBrainz)
            var acoustIdRes: AcoustIdResponse? = null
            var mbRes: MusicBrainzQueryResult? = null
            var mergePlan: SafeMergePlan? = null
            val metaBefore = AudioMetadataEngine.inspectFile(src)

            if (request.enableExternalLookup && isStageAllowed(DinWorkflowStage.EXTERNAL_IDENTIFICATION)) {
                emit(DinWorkflowStage.EXTERNAL_IDENTIFICATION, 0.72f, "Identification AcoustID / MusicBrainz (consentement vérifié)…")
                val fp = fpBefore
                if (fp != null) {
                    acoustIdRes = AcoustIDClient.lookupByFingerprint(
                        context = context,
                        chromaprintFingerprint = fp.chromaprintFingerprint,
                        durationSeconds = fp.durationSeconds,
                        baseUrl = request.acoustIdBaseUrl,
                        httpClient = httpClient ?: com.example.core.ai.MultiAiHttpClient.sharedClient
                    )
                }
                val searchTitle = request.metadataOverride?.title?.ifBlank { metaBefore.normalized.title }
                    ?: metaBefore.normalized.title.ifBlank { src.nameWithoutExtension }
                val searchArtist = request.metadataOverride?.artist?.ifBlank { metaBefore.normalized.artist }
                    ?: metaBefore.normalized.artist
                if (searchTitle.isNotBlank() || searchArtist.isNotBlank()) {
                    mbRes = MusicBrainzClient.searchRecordings(
                        context = context,
                        title = searchTitle,
                        artist = searchArtist,
                        minIntervalMs = request.musicBrainzMinIntervalMs,
                        baseUrl = request.musicBrainzBaseUrl,
                        httpClient = httpClient ?: com.example.core.ai.MultiAiHttpClient.sharedClient
                    )
                    val top = mbRes.matches.firstOrNull()
                    if (top != null) {
                        val enriched = acoustIdRes?.matches?.firstOrNull()?.acoustId?.let {
                            top.copy(acoustId = it)
                        } ?: top
                        mergePlan = MetadataMergePlanner.planSafeMerge(
                            local = request.metadataOverride ?: metaBefore.normalized,
                            external = enriched,
                            overwriteConfirmedLocalFields = request.overwriteConfirmedTags
                        )
                    }
                }
                completedStages.add(DinWorkflowStage.EXTERNAL_IDENTIFICATION.name)
                executedStages.add(DinWorkflowStage.EXTERNAL_IDENTIFICATION)
                stageNotes[DinWorkflowStage.EXTERNAL_IDENTIFICATION.name] =
                    "AcoustID=${acoustIdRes?.status ?: "skipped"}, MB=${mbRes?.diagnosticMessage ?: "skipped"}"
            } else {
                skippedReasons[DinWorkflowStage.EXTERNAL_IDENTIFICATION] =
                    if (!request.enableExternalLookup) "Lookup externe désactivé (mode offline respecté)" else "Exclu par sélection manuelle"
            }

            // 7. METADATA WRITE & VERIFICATION (Non-destructive onto canonical master or copy)
            var metadataAfterWrite: MetadataWriteVerificationResult? = null
            if (request.enableMetadataWrite && isStageAllowed(DinWorkflowStage.METADATA_INTEGRITY)) {
                emit(DinWorkflowStage.METADATA_INTEGRITY, 0.80f, "Écriture et vérification des métadonnées…")
                val baseRecord = mergePlan?.proposedRecord
                    ?: request.metadataOverride
                    ?: metaBefore.normalized.let { norm ->
                        norm.copy(
                            title = norm.title.ifBlank { src.nameWithoutExtension },
                            comment = norm.comment.ifBlank { "Mastered by UAO V7 Canonical FLAC 24b/48kHz" }
                        )
                    }
                val masterTarget = canonicalMasterFile
                if (masterTarget != null && masterTarget.exists()) {
                    val taggedTmp = File.createTempFile("v7_meta_", ".${masterTarget.extension}", storage.tempDir)
                        .also { tempArtifacts.add(it) }
                    val writeRes = AudioMetadataEngine.writeMetadataCopy(
                        sourceFile = masterTarget,
                        targetFile = taggedTmp,
                        record = baseRecord,
                        artwork = request.artworkToEmbed,
                        preserveUnknownTags = true
                    )
                    PathSecurity.atomicCommit(taggedTmp, masterTarget, storage.outputDir)
                    val refreshedInv = AudioMetadataEngine.inspectFile(masterTarget)
                    metadataAfterWrite = writeRes.copy(outputFile = masterTarget, readBackInventory = refreshedInv)
                    warnings.addAll(writeRes.warnings)
                    // Refresh canonical SHA-256 after metadata/artwork embed
                    MasteringOrchestrator.getCanonicalMasterForSource(context, shaBefore)?.let { rec ->
                        MasteringOrchestrator.saveCanonicalMasterRecord(
                            context,
                            rec.copy(masterFlacSha256 = PathSecurity.sha256(masterTarget))
                        )
                    }
                }
                completedStages.add(DinWorkflowStage.METADATA_INTEGRITY.name)
                executedStages.add(DinWorkflowStage.METADATA_INTEGRITY)
                stageNotes[DinWorkflowStage.METADATA_INTEGRITY.name] =
                    if (metadataAfterWrite?.verified == true) "Tags écrits et vérifiés en relecture" else "Inspection métadonnées complétée"
            } else {
                skippedReasons[DinWorkflowStage.METADATA_INTEGRITY] = "Désactivé ou exclu"
            }

            // 8. STEMS & INTEROP AUDIT (if requested; lightweight bounded check otherwise)
            var stemRes: StemSeparationResult? = null
            var stemInteropAudit: StemInteropAuditResult? = null
            if (request.enableStemsAndInteropAudit && isStageAllowed(DinWorkflowStage.STEMS_INTEROP_AUDIT)) {
                emit(DinWorkflowStage.STEMS_INTEROP_AUDIT, 0.88f, "Séparation 4 Stems & audit interopérabilité…")
                val auditWav = File.createTempFile("v7_audit_src_", ".wav", storage.tempDir).also { tempArtifacts.add(it) }
                val targetAudio = canonicalMasterFile ?: src
                decodeAudioToWav(targetAudio, auditWav) { controlState() == PauseControlState.CANCELED }

                val stemsDir = File(storage.outputDir, "stems_${PathSecurity.sanitizeBaseName(src.nameWithoutExtension)}").apply { mkdirs() }
                val sep = StemSeparatorEngine.separate4Stems(
                    inputWav = auditWav,
                    outputDir = stemsDir,
                    baseName = src.nameWithoutExtension,
                    sourceFileForIntegrity = src,
                    isCancelled = { controlState() == PauseControlState.CANCELED }
                )
                stemRes = sep
                stemInteropAudit = StemInteropValidator.runFullAudit(
                    sourceWav = auditWav,
                    workDir = storage.tempDir,
                    stemResult = sep,
                    isCancelled = { controlState() == PauseControlState.CANCELED }
                )
                completedStages.add(DinWorkflowStage.STEMS_INTEROP_AUDIT.name)
                executedStages.add(DinWorkflowStage.STEMS_INTEROP_AUDIT)
                stageNotes[DinWorkflowStage.STEMS_INTEROP_AUDIT.name] = stemInteropAudit.summaryNote
            } else {
                skippedReasons[DinWorkflowStage.STEMS_INTEROP_AUDIT] =
                    if (!request.enableStemsAndInteropAudit) "Audit stems/codecs non demandé dans cette passe" else "Exclu par sélection manuelle"
            }

            // 9. ARTWORK & RELEASE CHECK
            var artworkOk = false
            val artworkNote: String
            if (isStageAllowed(DinWorkflowStage.ARTWORK_RELEASE_PREP)) {
                emit(DinWorkflowStage.ARTWORK_RELEASE_PREP, 0.94f, "Contrôle pochette & préparation release…")
                val postInv = metadataAfterWrite?.readBackInventory ?: metaBefore
                artworkOk = postInv.hasEmbeddedArtwork || request.artworkToEmbed != null
                artworkNote = if (artworkOk) {
                    "Couverture présente (${postInv.artworkMime.ifBlank { request.artworkToEmbed?.mimeType ?: "image" }}, ${postInv.artworkBytesSize} B)"
                } else {
                    "Aucune couverture embarquée (Cover Studio disponible sans altérer le master)"
                }
                completedStages.add(DinWorkflowStage.ARTWORK_RELEASE_PREP.name)
                executedStages.add(DinWorkflowStage.ARTWORK_RELEASE_PREP)
                stageNotes[DinWorkflowStage.ARTWORK_RELEASE_PREP.name] = artworkNote
            } else {
                artworkNote = "Étape pochette exclue manuellement"
                skippedReasons[DinWorkflowStage.ARTWORK_RELEASE_PREP] = "Exclu par sélection manuelle"
            }

            // 10. FINAL INTEGRITY CHECK
            emit(DinWorkflowStage.FINAL_VERIFICATION, 0.98f, "Vérification finale SHA-256 du fichier original…")
            val shaAfter = PathSecurity.sha256(src)
            val sourceIntegrityOk = shaBefore.isNotBlank() && shaBefore == shaAfter
            if (!sourceIntegrityOk) {
                errors.add("CRITIQUE: Le hash SHA-256 du fichier source a changé!")
            }
            executedStages.add(DinWorkflowStage.FINAL_VERIFICATION)
            val masterSha = canonicalMasterFile?.takeIf { it.exists() }?.let { PathSecurity.sha256(it) }.orEmpty()

            val finalStatus = when {
                errors.isNotEmpty() || !sourceIntegrityOk -> "FAILED"
                request.enableWatermark && watermarkOutcome?.postEmbedVerified == false -> "NEEDS_VALIDATION"
                else -> "COMPLETED"
            }
            ProcessingCheckpointStore.clear(storage.tempDir)
            emit(DinWorkflowStage.FINAL_VERIFICATION, 1.0f, "Workflow V7 terminé ($finalStatus)")

            return@withContext DinWorkflowResult(
                jobId = jobId,
                commandText = request.commandText,
                mode = request.mode,
                goal = request.goal,
                finalStatus = finalStatus,
                sourceFilePath = src.absolutePath,
                sourceFileName = src.name,
                sourceSha256Before = shaBefore,
                sourceSha256After = shaAfter,
                sourceIntegrityOk = sourceIntegrityOk,
                forensicReport = forensic,
                aiRouteKind = aiRouteKind,
                aiFallbackResult = aiFallbackResult,
                planUsed = effectivePlan,
                masteringResult = masteringResult,
                canonicalMasterFile = canonicalMasterFile,
                canonicalMasterSha256 = masterSha,
                watermarkOutcome = watermarkOutcome,
                fingerprintBefore = fpBefore,
                fingerprintAfter = fpAfter,
                duplicateMatches = duplicateMatches,
                postMasterIdentityOk = postMasterIdentityOk,
                acoustIdResponse = acoustIdRes,
                musicBrainzResult = mbRes,
                mergePlan = mergePlan,
                metadataBefore = metaBefore,
                metadataAfterWrite = metadataAfterWrite,
                stemSeparationResult = stemRes,
                stemInteropAudit = stemInteropAudit,
                artworkPresentOrEmbedded = artworkOk,
                artworkNote = artworkNote,
                executedStages = executedStages,
                skippedStageReasons = skippedReasons,
                warnings = warnings,
                errors = errors,
                checkpointSaved = null,
                totalDurationMs = System.currentTimeMillis() - t0
            )
        } catch (_: InterruptedException) {
            ProcessingCheckpointStore.clear(storage.tempDir)
            val shaAfterCancel = runCatching { if (src.exists()) PathSecurity.sha256(src) else "" }.getOrDefault("")
            val minimalForensic = cachedForensic
                ?: runCatching { AudioAnalysisEngine.analyzeFile(src, storage.tempDir) }.getOrNull()
                ?: emptyCanceledForensicReport(src, shaBefore)
            val fallbackPlan = MasteringOrchestrator.buildDeterministicPlan(minimalForensic, request.goal, request.preferMfthReference)
            return@withContext DinWorkflowResult(
                jobId = jobId,
                commandText = request.commandText,
                mode = request.mode,
                goal = request.goal,
                finalStatus = "CANCELED",
                sourceFilePath = src.absolutePath,
                sourceFileName = src.name,
                sourceSha256Before = shaBefore,
                sourceSha256After = shaAfterCancel,
                sourceIntegrityOk = shaBefore == shaAfterCancel,
                forensicReport = minimalForensic,
                aiRouteKind = RoutingTargetKind.LOCAL_DETERMINISTIC_DSP,
                aiFallbackResult = null,
                planUsed = fallbackPlan,
                masteringResult = null,
                canonicalMasterFile = null,
                canonicalMasterSha256 = "",
                watermarkOutcome = null,
                fingerprintBefore = null,
                fingerprintAfter = null,
                duplicateMatches = emptyList(),
                postMasterIdentityOk = null,
                acoustIdResponse = null,
                musicBrainzResult = null,
                mergePlan = null,
                metadataBefore = null,
                metadataAfterWrite = null,
                stemSeparationResult = null,
                stemInteropAudit = null,
                artworkPresentOrEmbedded = false,
                artworkNote = "Annulé proprement",
                executedStages = executedStages,
                skippedStageReasons = skippedReasons,
                warnings = warnings + "Traitement annulé proprement à la demande utilisateur.",
                errors = emptyList(),
                checkpointSaved = null,
                totalDurationMs = System.currentTimeMillis() - t0
            )
        } finally {
            tempArtifacts.forEach { if (it.exists()) it.delete() }
        }
    }

    private fun buildMetricsPrompt(forensic: ForensicAudioReport, goal: AutopilotGoal): String {
        val m = forensic.metrics
        return "Audio container=${forensic.container.detectedContainer}, sr=${forensic.container.sampleRate}, " +
            "ch=${forensic.container.channels}, lufs=${"%.2f".format(m.lufsIntegrated)}, " +
            "tp=${"%.2f".format(m.truePeakDbtp)}, lra=${"%.2f".format(m.loudnessRangeLu)}, " +
            "crest=${"%.2f".format(m.crestFactorDb)}, clip=${m.clippingSamples}, dc=${"%.4f".format(m.dcOffsetLinear)}, " +
            "corr=${"%.2f".format(m.stereoCorrelation)}, goal=${goal.id}."
    }

    private fun mergeAiAdvisoryIntoPlan(
        base: MasteringExecutionPlan,
        rawContent: String,
        providerId: String
    ): MasteringExecutionPlan {
        return try {
            val cleaned = rawContent.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val jsonStart = cleaned.indexOf('{')
            val jsonEnd = cleaned.lastIndexOf('}')
            if (jsonStart < 0 || jsonEnd <= jsonStart) {
                return base.copy(planSource = providerId, notes = "${base.notes} [AI response non-JSON — kept deterministic bounds]")
            }
            val o = JSONObject(cleaned.substring(jsonStart, jsonEnd + 1))
            val aiClean = o.optBoolean("applyClean", base.applyClean)
            val aiEnhance = o.optBoolean("applyEnhance", base.applyEnhance)
            val aiMaster = o.optBoolean("applyMaster", base.applyMaster)
            val aiReason = o.optString("reason", "AI validated mastering bounds")

            val skipped = base.skippedReasons.toMutableList()
            if (base.applyClean && !aiClean) skipped.add("CLEAN skipped per AI recommendation ($aiReason)")
            if (base.applyEnhance && !aiEnhance) skipped.add("ENHANCE skipped per AI recommendation ($aiReason)")
            if (base.applyMaster && !aiMaster) skipped.add("MASTER skipped per AI recommendation ($aiReason)")

            base.copy(
                planSource = providerId,
                applyClean = aiClean && base.cleanParams != null,
                applyEnhance = aiEnhance && base.enhanceParams != null,
                applyMaster = aiMaster && base.masterParams != null,
                skippedReasons = skipped,
                notes = "$aiReason (validated within QualityGuardian bounds)"
            )
        } catch (_: Exception) {
            base.copy(planSource = providerId)
        }
    }

    private fun pausedSnapshotResult(
        jobId: String,
        request: DinWorkflowRequest,
        shaBefore: String,
        forensic: ForensicAudioReport,
        aiRouteKind: RoutingTargetKind,
        aiFallbackResult: AiFallbackExecutionResult?,
        effectivePlan: MasteringExecutionPlan,
        canonicalMasterFile: File?,
        executedStages: List<DinWorkflowStage>,
        skippedReasons: Map<DinWorkflowStage, String>,
        warnings: List<String>,
        errors: List<String>,
        cp: ProcessingCheckpoint,
        t0: Long
    ): DinWorkflowResult = DinWorkflowResult(
        jobId = jobId,
        commandText = request.commandText,
        mode = request.mode,
        goal = request.goal,
        finalStatus = "PAUSED",
        sourceFilePath = request.sourceFile.absolutePath,
        sourceFileName = request.sourceFile.name,
        sourceSha256Before = shaBefore,
        sourceSha256After = PathSecurity.sha256(request.sourceFile),
        sourceIntegrityOk = true,
        forensicReport = forensic,
        aiRouteKind = aiRouteKind,
        aiFallbackResult = aiFallbackResult,
        planUsed = effectivePlan,
        masteringResult = null,
        canonicalMasterFile = canonicalMasterFile,
        canonicalMasterSha256 = canonicalMasterFile?.takeIf { it.exists() }?.let { PathSecurity.sha256(it) }.orEmpty(),
        watermarkOutcome = null,
        fingerprintBefore = null,
        fingerprintAfter = null,
        duplicateMatches = emptyList(),
        postMasterIdentityOk = null,
        acoustIdResponse = null,
        musicBrainzResult = null,
        mergePlan = null,
        metadataBefore = null,
        metadataAfterWrite = null,
        stemSeparationResult = null,
        stemInteropAudit = null,
        artworkPresentOrEmbedded = false,
        artworkNote = "En pause — checkpoint atomique enregistré",
        executedStages = executedStages,
        skippedStageReasons = skippedReasons,
        warnings = warnings,
        errors = errors,
        checkpointSaved = cp,
        totalDurationMs = System.currentTimeMillis() - t0
    )

    private fun emptyCanceledForensicReport(src: File, sha: String): ForensicAudioReport {
        val ext = src.extension.lowercase()
        val container = com.example.core.analysis.ContainerForensicReport(
            fileName = src.name,
            filePath = src.absolutePath,
            fileExtension = ext,
            detectedContainer = ext.uppercase().ifBlank { "UNKNOWN" },
            detectedCodec = "UNKNOWN",
            detectedMime = "audio/*",
            extensionMismatch = false,
            isLossless = ext == "wav" || ext == "flac",
            sizeBytes = if (src.exists()) src.length() else 0L,
            durationMs = 0L,
            sampleRate = 48000,
            channels = 2,
            bitDepth = 16,
            bitrateKbps = 0,
            totalFrames = 0L,
            totalSamples = 0L,
            sha256 = sha,
            presentTagSummary = emptyMap()
        )
        val metrics = com.example.core.analysis.AcousticForensicMetrics(
            lufsIntegrated = -99.0,
            lufsMomentaryMax = -99.0,
            lufsShortTermMax = -99.0,
            loudnessRangeLu = 0.0,
            truePeakDbtp = -99.0,
            samplePeakDbfs = -99.0,
            rmsDbfs = -99.0,
            dynamicRangeDb = 0.0,
            crestFactorDb = 0.0,
            dcOffsetLinear = 0.0,
            dcOffsetDb = -99.0,
            clippingSamples = 0L,
            clippingEvents = 0,
            potentialClippingSamples = 0L,
            leadingSilenceMs = 0L,
            trailingSilenceMs = 0L,
            totalSilenceMs = 0L,
            spectrumBandsDb = List(10) { -60.0 },
            stereoBalanceDb = 0.0,
            stereoCorrelation = 1.0,
            stereoWidthRatio = 0.0,
            noiseFloorDbfs = -99.0,
            hum50HzRatio = 0.0,
            hum60HzRatio = 0.0,
            clickTransientsDetected = 0
        )
        val baseAnalysis = com.example.core.models.AnalysisResult(
            fileName = src.name,
            filePath = src.absolutePath,
            format = container.detectedContainer,
            codec = container.detectedCodec,
            containerDetails = "Annulé avant inspection complète",
            durationMs = 0L,
            sampleRate = 48000,
            bitDepth = 16,
            channels = 2,
            bitrateKbps = 0,
            sizeBytes = container.sizeBytes,
            samplePeakDbfs = -99.0,
            truePeakDbtp = -99.0,
            rmsDbfs = -99.0,
            lufsIntegrated = -99.0,
            lufsShortTermMax = -99.0,
            loudnessRangeLu = 0.0,
            crestFactorDb = 0.0,
            dcOffsetDb = -99.0,
            dcOffsetLinear = 0.0,
            stereoCorrelation = 1.0,
            clippingSamples = 0L,
            clippingEvents = 0,
            silenceRegions = emptyList(),
            totalSilenceMs = 0L,
            spectrumBandsDb = List(10) { -60.0 },
            waveformPeaks = emptyList(),
            sha256 = sha,
            issues = emptyList(),
            isLossyDecoded = !container.isLossless
        )
        return ForensicAudioReport(
            container = container,
            metrics = metrics,
            baseAnalysis = baseAnalysis,
            objectiveFindings = emptyList()
        )
    }
}
