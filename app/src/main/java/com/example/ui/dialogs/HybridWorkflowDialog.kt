package com.example.ui.dialogs

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.ai.AiAudioActionBridge
import com.example.core.ai.AiAudioExecutionResult
import com.example.core.ai.AiParseStatus
import com.example.core.ai.AiRecommendationStatus
import com.example.core.ai.V10AiRecommendedAction
import com.example.core.ai.AiStructuredAnalysis
import com.example.core.autopilot.HybridAudioAiWorkflowEngine
import com.example.core.autopilot.HybridDspPlan
import com.example.core.autopilot.HybridWorkflowResult
import com.example.core.dsp.AudioComparator
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.playback.AbAudioPlayer
import com.example.core.security.PathSecurity
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HybridWorkflowDialog(
    track: AudioTrackItem,
    onDismissRequest: () -> Unit,
    onPlayFile: ((file: File, label: String, slot: String, gainDb: Float) -> Unit)? = null,
    onIndexOutputFile: ((file: File, parentTrackId: Long?) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val appSharedPlayer = remember(context) {
        (context.applicationContext as? com.example.UaoApplication)?.audioPlayer
    }
    val ownsFallbackPlayer = onPlayFile == null && appSharedPlayer == null
    val localFallbackPlayer = remember(onPlayFile, appSharedPlayer) {
        if (onPlayFile == null) appSharedPlayer ?: AbAudioPlayer(context) else null
    }

    DisposableEffect(localFallbackPlayer, ownsFallbackPlayer) {
        onDispose {
            if (ownsFallbackPlayer) {
                localFallbackPlayer?.stop()
            }
        }
    }

    fun playAudio(file: File, label: String, slot: String, gainDb: Float = 0f) {
        if (onPlayFile != null) {
            onPlayFile(file, label, slot, gainDb)
        } else {
            localFallbackPlayer?.play(file.absolutePath, label, slot = slot, gainDb = gainDb)
        }
    }

    var stage by remember { mutableIntStateOf(0) } // 0: Start, 1: Review Structured Actions, 2: Executing, 3: Results & Compare
    var isBusy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var targetFormat by remember { mutableStateOf("Streaming (-14 LUFS)") }

    var initialMetrics by remember { mutableStateOf<AnalysisResult?>(null) }
    var currentPlan by remember { mutableStateOf<HybridDspPlan?>(null) }
    var structuredAnalysis by remember { mutableStateOf<AiStructuredAnalysis?>(null) }
    var executionResult by remember { mutableStateOf<AiAudioExecutionResult?>(null) }
    var workflowResult by remember { mutableStateOf<HybridWorkflowResult?>(null) }

    var editingAction by remember { mutableStateOf<V10AiRecommendedAction?>(null) }
    var showComparePanel by remember { mutableStateOf(false) }
    var showFinalReportDialog by remember { mutableStateOf(false) }
    var abPlayingProcessed by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun updateRecommendation(updated: V10AiRecommendedAction) {
        val cur = structuredAnalysis ?: return
        val nextList = cur.recommendations.map { if (it.id == updated.id) updated else it }
        val nextStructured = cur.copy(recommendations = nextList)
        structuredAnalysis = nextStructured
        currentPlan = currentPlan?.copy(structuredAnalysis = nextStructured)
    }

    fun startDiagnosis() {
        scope.launch {
            isBusy = true
            busyMessage = "Mesure DSP réelle & analyse IA structurée…"
            errorMessage = null
            statusMessage = null
            try {
                val (metrics, plan) = HybridAudioAiWorkflowEngine.diagnoseAndPlan(context, track.file, targetFormat)
                initialMetrics = metrics
                currentPlan = plan
                structuredAnalysis = plan.structuredAnalysis
                stage = 1
            } catch (e: Exception) {
                errorMessage = "Erreur de diagnostic DSP : ${e.message}"
            } finally {
                isBusy = false
                busyMessage = null
            }
        }
    }

    fun switchToLocalDeterministicPlan() {
        val metrics = initialMetrics ?: return
        val localStructured = AiAudioActionBridge.buildDeterministicFallbackAnalysis(metrics, targetFormat)
        structuredAnalysis = localStructured
        currentPlan = currentPlan?.copy(
            modelUsed = localStructured.modelUsed,
            reasoningExplanation = localStructured.summaryText,
            structuredAnalysis = localStructured
        )
        statusMessage = "Plan déterministe local activé (${localStructured.recommendations.size} action(s))."
    }

    fun previewSingleAction(action: V10AiRecommendedAction) {
        scope.launch {
            isBusy = true
            busyMessage = "Rendu de prévisualisation (8 s) : ${action.engineDisplayName}…"
            errorMessage = null
            try {
                val previewWav = HybridAudioAiWorkflowEngine.previewAction(context, track.file, action)
                playAudio(previewWav, "Aperçu · ${action.engineDisplayName}", "B", 0f)
                statusMessage = "Aperçu en lecture : ${action.engineDisplayName} (8 s sur copie temporaire)."
            } catch (e: Exception) {
                errorMessage = "Prévisualisation impossible : ${e.message}"
            } finally {
                isBusy = false
                busyMessage = null
            }
        }
    }

    fun applySingleAction(action: V10AiRecommendedAction) {
        val metrics = initialMetrics ?: return
        scope.launch {
            isBusy = true
            busyMessage = "Application : ${action.engineDisplayName}…"
            errorMessage = null
            stage = 2
            try {
                val outDir = File(context.filesDir, "UAO-DATA/OUTPUT").apply { mkdirs() }
                val res = HybridAudioAiWorkflowEngine.applySingleAction(
                    context = context,
                    sourceFile = track.file,
                    initialMetrics = metrics,
                    action = action,
                    targetOutputDir = outDir
                )
                if (!res.succeeded || res.outputFile == null) {
                    errorMessage = res.errorMessage ?: "Échec de l'application du traitement."
                    updateRecommendation(action.copy(status = AiRecommendationStatus.FAILED))
                    stage = 1
                } else {
                    executionResult = res
                    updateRecommendation(action.copy(status = AiRecommendationStatus.APPLIED))
                    onIndexOutputFile?.invoke(res.outputFile, track.id)
                    statusMessage = "Correction appliquée : ${res.outputFile.name} (UAO-DATA/OUTPUT/)"
                    showComparePanel = true
                    stage = 3
                }
            } catch (e: Exception) {
                errorMessage = "Erreur DSP : ${e.message}"
                stage = 1
            } finally {
                isBusy = false
                busyMessage = null
            }
        }
    }

    fun applySelectedActions() {
        val plan = currentPlan ?: return
        val metrics = initialMetrics ?: return
        val structured = structuredAnalysis
        scope.launch {
            isBusy = true
            busyMessage = "Exécution des corrections sélectionnées…"
            errorMessage = null
            stage = 2
            try {
                val outDir = File(context.filesDir, "UAO-DATA/OUTPUT").apply { mkdirs() }
                if (structured != null && structured.recommendations.any { it.executable && it.selected && it.status != AiRecommendationStatus.IGNORED }) {
                    val res = HybridAudioAiWorkflowEngine.applySelectedActions(
                        context = context,
                        sourceFile = track.file,
                        initialMetrics = metrics,
                        actions = structured.recommendations,
                        targetOutputDir = outDir
                    )
                    if (!res.succeeded || res.outputFile == null) {
                        errorMessage = res.errorMessage ?: "Aucune correction n'a pu être appliquée."
                        stage = 1
                    } else {
                        executionResult = res
                        val appliedSet = res.appliedActionIds.toSet()
                        val updatedList = structured.recommendations.map { rec ->
                            if (rec.id in appliedSet) rec.copy(status = AiRecommendationStatus.APPLIED) else rec
                        }
                        val nextStructured = structured.copy(recommendations = updatedList)
                        structuredAnalysis = nextStructured
                        currentPlan = plan.copy(structuredAnalysis = nextStructured)
                        onIndexOutputFile?.invoke(res.outputFile, track.id)
                        statusMessage = "${res.appliedActionIds.size} correction(s) appliquée(s) dans UAO-DATA/OUTPUT/."
                        showComparePanel = true
                        stage = 3
                    }
                } else {
                    val result = HybridAudioAiWorkflowEngine.executeProcessingAndQc(
                        context = context,
                        sourceFile = track.file,
                        initialMetrics = metrics,
                        plan = plan,
                        targetOutputDir = outDir
                    )
                    workflowResult = result
                    executionResult = result.executionResult
                    onIndexOutputFile?.invoke(result.outputFile, track.id)
                    showComparePanel = true
                    stage = 3
                }
            } catch (e: Exception) {
                errorMessage = "Erreur de traitement DSP : ${e.message}"
                stage = 1
            } finally {
                isBusy = false
                busyMessage = null
            }
        }
    }

    fun undoLastExecution() {
        val exec = executionResult ?: return
        val (ok, msg) = HybridAudioAiWorkflowEngine.undoExecution(exec)
        if (ok) {
            executionResult = null
            workflowResult = null
            abPlayingProcessed = false
            localFallbackPlayer?.stop()
            structuredAnalysis?.let { cur ->
                val reset = cur.recommendations.map {
                    if (it.status == AiRecommendationStatus.APPLIED || it.status == AiRecommendationStatus.FAILED) {
                        it.copy(status = if (it.executable) AiRecommendationStatus.PENDING else AiRecommendationStatus.UNSUPPORTED)
                    } else it
                }
                structuredAnalysis = cur.copy(recommendations = reset)
            }
            statusMessage = msg
            stage = 1
        } else {
            errorMessage = msg
        }
    }

    fun toggleAbPlayback(exec: AiAudioExecutionResult) {
        val outFile = exec.outputFile ?: return
        val after = exec.afterMetrics ?: return
        val gains = AudioComparator.loudnessMatchGainsDb(
            listOf(exec.beforeMetrics.lufsIntegrated, after.lufsIntegrated)
        )
        val nextProcessed = !abPlayingProcessed
        abPlayingProcessed = nextProcessed
        if (nextProcessed) {
            playAudio(outFile, "Après IA · ${outFile.name}", "B", gains.getOrElse(1) { 0f })
        } else {
            playAudio(exec.sourceFile, "Avant · ${exec.sourceFile.name}", "A", gains.getOrElse(0) { 0f })
        }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.AutoFixHigh,
                                    contentDescription = "Hybrid Audio AI",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Pont IA → Actions Audio UAO",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Analyse chiffrée → Actions exécutables → Contrôle QC",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier.testTag("hybrid_workflow_close_btn")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                errorMessage?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                statusMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF2E7D32).copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF2E7D32),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (isBusy && busyMessage != null && stage != 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(busyMessage!!, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }

                // Workflow Steps Tracker
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StepChip(number = "1", label = "Mesure", active = stage == 0, completed = stage > 0)
                    StepChip(number = "2", label = "Actions IA", active = stage == 1, completed = stage > 1)
                    StepChip(number = "3", label = "DSP", active = stage == 2, completed = stage > 2)
                    StepChip(number = "4", label = "A/B & QC", active = stage == 3, completed = stage >= 3)
                }

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (stage) {
                        0 -> {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Fichier Source Sélectionné", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    Text("Titre : ${track.displayName}", style = MaterialTheme.typography.bodyMedium)
                                    Text("Chemin : ${track.file.name}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)

                                    Text("Cible de sortie :", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("Streaming (-14 LUFS)", "CD Audio (-10 LUFS)", "Haute Dynamique (-16 LUFS)").forEach { fmt ->
                                            FilterChip(
                                                selected = targetFormat == fmt,
                                                onClick = { targetFormat = fmt },
                                                label = { Text(fmt, style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "Sécurité & Confidentialité : seules les métriques chiffrées sont envoyées à l'IA. Chaque action reste soumise à votre validation et s'exécute uniquement sur une copie dans UAO-DATA/OUTPUT/.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    Button(
                                        onClick = { startDiagnosis() },
                                        enabled = !isBusy,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("start_hybrid_diagnosis_btn")
                                    ) {
                                        if (isBusy) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Calcul DSP & Consultation IA…")
                                        } else {
                                            Icon(Icons.Default.Analytics, contentDescription = null)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Analyser & Générer Actions IA")
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            val plan = currentPlan
                            val metrics = initialMetrics
                            val structured = structuredAnalysis
                            if (plan != null && metrics != null) {
                                // Real DSP metrics
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("1. Mesures DSP Réelles (${metrics.fileName})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                        MetricLine("LUFS Intégré", "${fmt2(metrics.lufsIntegrated)} LUFS")
                                        MetricLine("True Peak 4x", "${fmt2(metrics.truePeakDbtp)} dBTP")
                                        MetricLine("Dynamique (LRA) / Crest", "${fmt2(metrics.loudnessRangeLu)} LU · ${fmt2(metrics.crestFactorDb)} dB")
                                        MetricLine("Écrêtage / Corrélation", "${metrics.clippingSamples} éch. · ${fmt2(metrics.stereoCorrelation)}")
                                    }
                                }

                                // AI summary + parse warning
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("2. Diagnostic (${structured?.providerName ?: plan.modelUsed})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = structured?.summaryText ?: plan.reasoningExplanation,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (structured != null && structured.warnings.isNotEmpty()) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    structured.warnings.forEach { w ->
                                                        Text("• $w", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                                    }
                                                }
                                            }
                                        }
                                        if (structured != null && (structured.parseStatus == AiParseStatus.INVALID_FALLBACK_TEXT || structured.parseStatus == AiParseStatus.EMPTY_OR_MALFORMED)) {
                                            OutlinedButton(
                                                onClick = { switchToLocalDeterministicPlan() },
                                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("fallback_deterministic_btn")
                                            ) {
                                                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Générer des actions locales depuis les mesures DSP")
                                            }
                                        }
                                    }
                                }

                                // Structured Recommendations list
                                if (structured != null && structured.recommendations.isNotEmpty()) {
                                    Text(
                                        text = "3. Recommandations Structurées (${structured.executableCount} exécutables · ${structured.unsupportedCount} non supportées)",
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    structured.recommendations.forEach { rec ->
                                        RecommendationActionCard(
                                            action = rec,
                                            isBusy = isBusy,
                                            onToggleSelect = { checked ->
                                                updateRecommendation(rec.copy(selected = checked))
                                            },
                                            onApplySingle = { applySingleAction(rec) },
                                            onPreviewSingle = { previewSingleAction(rec) },
                                            onEditParams = { editingAction = rec },
                                            onToggleIgnore = {
                                                val nextStatus = if (rec.status == AiRecommendationStatus.IGNORED) {
                                                    AiRecommendationStatus.PENDING
                                                } else {
                                                    AiRecommendationStatus.IGNORED
                                                }
                                                updateRecommendation(
                                                    rec.copy(
                                                        status = nextStatus,
                                                        selected = nextStatus != AiRecommendationStatus.IGNORED && rec.executable
                                                    )
                                                )
                                            }
                                        )
                                    }
                                } else if (structured == null || structured.parseStatus == AiParseStatus.STRUCTURED_JSON_OK) {
                                    // Healthy track or manual fallback sliders
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text("3. Ajustement Manuel DSP", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                            Text("Passe-Haut : ${plan.highPassHz.toInt()} Hz", style = MaterialTheme.typography.labelSmall)
                                            Slider(
                                                value = plan.highPassHz.toFloat(),
                                                onValueChange = { currentPlan = plan.copy(highPassHz = it.toDouble()) },
                                                valueRange = 20f..60f
                                            )
                                            Text("Plafond Limiteur : ${String.format(Locale.US, "%.1f", plan.peakCeilingDb)} dBTP", style = MaterialTheme.typography.labelSmall)
                                            Slider(
                                                value = plan.peakCeilingDb.toFloat(),
                                                onValueChange = { currentPlan = plan.copy(peakCeilingDb = it.toDouble()) },
                                                valueRange = -2.0f..-0.3f
                                            )
                                            Text("High-Shelf EQ : ${String.format(Locale.US, "%.1f", plan.highShelfGainDb)} dB", style = MaterialTheme.typography.labelSmall)
                                            Slider(
                                                value = plan.highShelfGainDb.toFloat(),
                                                onValueChange = { currentPlan = plan.copy(highShelfGainDb = it.toDouble()) },
                                                valueRange = -2.0f..3.0f
                                            )
                                        }
                                    }
                                }

                                // Global batch execution button
                                val selectedCount = structured?.selectedExecutableCount ?: 0
                                Button(
                                    onClick = { applySelectedActions() },
                                    enabled = !isBusy && (structured == null || structured.recommendations.isEmpty() || selectedCount > 0),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("approve_hybrid_plan_btn")
                                ) {
                                    Icon(Icons.Default.DoneAll, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (selectedCount > 0) "Appliquer toutes les corrections sélectionnées ($selectedCount)"
                                        else "Approuver & Exécuter le Plan DSP"
                                    )
                                }

                                if (executionResult != null) {
                                    OutlinedButton(
                                        onClick = { stage = 3 },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) {
                                        Text("Voir le dernier résultat & Comparer avant/après")
                                    }
                                }
                            }
                        }

                        2 -> {
                            Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator()
                                    Text(busyMessage ?: "Traitement DSP haute précision en cours…")
                                    Text(
                                        "Rendu non-destructif vers UAO-DATA/OUTPUT/ + Contrôle Qualité SHA-256",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        3 -> {
                            val exec = executionResult
                            val res = workflowResult
                            val before = exec?.beforeMetrics ?: res?.initialMetrics
                            val after = exec?.afterMetrics ?: res?.finalMetrics
                            val outFile = exec?.outputFile ?: res?.outputFile
                            val qa = exec?.qaReport ?: res?.qaReport
                            val cmp = exec?.comparison ?: if (before != null && after != null) AudioComparator.compare(before, after) else null

                            if (before != null && after != null && outFile != null && qa != null) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Résultats Objectifs & Intégrité", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        MetricLine("Sortie OUTPUT", outFile.name)
                                        MetricLine("Contrôle Qualité (QA)", if (qa.passed) "PASSED (intègre)" else "ÉCHEC QA")
                                        MetricLine("Original intact (SHA-256)", if (qa.sourceIntegrityOk) "VÉRIFIÉ IDENTIQUE" else "ERREUR")
                                        if (exec != null) {
                                            MetricLine("Corrections appliquées", "${exec.appliedActionIds.size} appliquée(s), ${exec.skippedUnsupportedIds.size} ignorée(s)")
                                        }
                                    }
                                }

                                // Global Compare Before/After + Audio A/B
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showComparePanel = !showComparePanel },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("compare_before_after_btn")
                                    ) {
                                        Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (showComparePanel) "Masquer Diff" else "Comparer avant/après", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (exec != null) {
                                        FilledTonalButton(
                                            onClick = { toggleAbPlayback(exec) },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("compare_ab_toggle_btn")
                                        ) {
                                            Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (abPlayingProcessed) "Écoute: Après (B)" else "Écouter A / B", maxLines = 1)
                                        }
                                    }
                                }

                                if (showComparePanel && cmp != null) {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("Comparaison Avant / Après (Δ réel)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                            MetricLine("LUFS Intégré", "${fmt2(before.lufsIntegrated)} -> ${fmt2(after.lufsIntegrated)} (${fmtDelta(cmp.lufsDelta)} LU)")
                                            MetricLine("True Peak 4x", "${fmt2(before.truePeakDbtp)} -> ${fmt2(after.truePeakDbtp)} dBTP (${fmtDelta(cmp.truePeakDelta)})")
                                            MetricLine("RMS", "${fmt2(before.rmsDbfs)} -> ${fmt2(after.rmsDbfs)} dBFS (${fmtDelta(cmp.rmsDelta)})")
                                            MetricLine("LRA", "${fmt2(before.loudnessRangeLu)} -> ${fmt2(after.loudnessRangeLu)} LU (${fmtDelta(cmp.lraDelta)})")
                                            MetricLine("Crest Factor", "${fmt2(before.crestFactorDb)} -> ${fmt2(after.crestFactorDb)} dB (${fmtDelta(cmp.crestDelta)})")
                                            MetricLine("Clipping", "${before.clippingSamples} -> ${after.clippingSamples} éch.")
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showFinalReportDialog = true },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("view_final_report_btn")
                                    ) {
                                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Rapport final", maxLines = 1)
                                    }
                                    if (exec != null) {
                                        OutlinedButton(
                                            onClick = { undoLastExecution() },
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("undo_execution_btn")
                                        ) {
                                            Icon(Icons.Default.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Annuler", maxLines = 1)
                                        }
                                    }
                                }

                                Button(
                                    onClick = onDismissRequest,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("hybrid_done_btn")
                                ) {
                                    Text("Terminer")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingAction?.let { actionToEdit ->
        AiActionParamsEditorDialog(
            action = actionToEdit,
            onDismiss = { editingAction = null },
            onSave = { newParams ->
                updateRecommendation(actionToEdit.copy(params = newParams))
                editingAction = null
                statusMessage = "Paramètres mis à jour pour ${actionToEdit.engineDisplayName}."
            }
        )
    }

    if (showFinalReportDialog) {
        val reportText = executionResult?.finalReportText ?: workflowResult?.dinReportSnippet ?: "Aucun rapport disponible."
        AlertDialog(
            onDismissRequest = { showFinalReportDialog = false },
            title = { Text("Rapport Final Audio-IA") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(reportText, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val reportsDir = File(context.filesDir, "UAO-DATA/REPORTS").apply { mkdirs() }
                    val file = PathSecurity.uniqueNonOverwritingFile(reportsDir, "ai_action_report_${System.currentTimeMillis()}.txt")
                    file.writeText(reportText, Charsets.UTF_8)
                    statusMessage = "Rapport sauvegardé : ${file.name}"
                    showFinalReportDialog = false
                }) {
                    Text("Sauvegarder TXT")
                }
            },
            dismissButton = {
                TextButton(onClick = { showFinalReportDialog = false }) { Text("Fermer") }
            }
        )
    }
}

@Composable
fun RecommendationActionCard(
    action: V10AiRecommendedAction,
    isBusy: Boolean,
    onToggleSelect: (Boolean) -> Unit,
    onApplySingle: () -> Unit,
    onPreviewSingle: () -> Unit,
    onEditParams: () -> Unit,
    onToggleIgnore: () -> Unit
) {
    val isIgnored = action.status == AiRecommendationStatus.IGNORED
    val isApplied = action.status == AiRecommendationStatus.APPLIED
    val borderColor = when {
        !action.executable -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
        isApplied -> Color(0xFF2E7D32)
        isIgnored -> MaterialTheme.colorScheme.outlineVariant
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .testTag("ai_rec_card_${action.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = action.selected && !isIgnored && action.executable,
                        onCheckedChange = onToggleSelect,
                        enabled = action.executable && !isIgnored && !isBusy,
                        modifier = Modifier.testTag("rec_select_${action.id}")
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = action.issueIdentified,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Moteur UAO : ${action.engineDisplayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (action.executable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = when {
                        !action.executable -> MaterialTheme.colorScheme.errorContainer
                        isApplied -> Color(0xFF2E7D32).copy(alpha = 0.16f)
                        isIgnored -> MaterialTheme.colorScheme.surfaceVariant
                        else -> MaterialTheme.colorScheme.primaryContainer
                    }
                ) {
                    Text(
                        text = when {
                            !action.executable -> "NON SUPPORTÉ · ${action.confidencePercent}%"
                            isApplied -> "APPLIQUÉ · ${action.confidencePercent}%"
                            isIgnored -> "IGNORÉ"
                            else -> "PRÊT · ${action.confidencePercent}%"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            !action.executable -> MaterialTheme.colorScheme.onErrorContainer
                            isApplied -> Color(0xFF2E7D32)
                            isIgnored -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }

            Text("Explication : ${action.explanation}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Correction : ${action.recommendedCorrection}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text("Paramètres & limites : ${action.formatParamsSummary()}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            Text("Résultat attendu : ${action.expectedResult}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)

            if (action.wasClamped && action.clampingNotes.isNotEmpty()) {
                Text(
                    text = "Sécurité limites appliquée : ${action.clampingNotes.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE65100)
                )
            }

            if (!action.executable) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = action.unsupportedReason ?: "Moteur indisponible dans UAO.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = onApplySingle,
                        enabled = !isBusy && !isIgnored,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("apply_rec_btn_${action.id}")
                    ) {
                        Text("Appliquer", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                    FilledTonalButton(
                        onClick = onPreviewSingle,
                        enabled = !isBusy && !isIgnored,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("preview_rec_btn_${action.id}")
                    ) {
                        Text("Prévisu", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = onEditParams,
                        enabled = !isBusy && action.paramSpecs.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("edit_rec_btn_${action.id}")
                    ) {
                        Text("Modifier", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = onToggleIgnore,
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ignore_rec_btn_${action.id}")
                    ) {
                        Text(if (isIgnored) "Rétablir" else "Ignorer", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
fun AiActionParamsEditorDialog(
    action: V10AiRecommendedAction,
    onDismiss: () -> Unit,
    onSave: (Map<String, Double>) -> Unit
) {
    val editable = remember(action) { mutableStateMapOf<String, Double>().apply { putAll(action.params) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Modifier : ${action.engineDisplayName}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(action.recommendedCorrection, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                action.paramSpecs.forEach { spec ->
                    val current = (editable[spec.key] ?: spec.defaultValue).coerceIn(spec.min, spec.max)
                    val unitSuffix = if (spec.unit.isNotBlank()) " ${spec.unit}" else ""
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(spec.label, style = MaterialTheme.typography.labelMedium)
                            Text(
                                "${String.format(Locale.US, "%.2f", current)}$unitSuffix",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = current.toFloat(),
                            onValueChange = { editable[spec.key] = it.toDouble().coerceIn(spec.min, spec.max) },
                            valueRange = spec.min.toFloat()..spec.max.toFloat()
                        )
                        Text(
                            "Limites autorisées : ${spec.min} .. ${spec.max}$unitSuffix",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(editable.toMap()) },
                modifier = Modifier.testTag("save_rec_params_btn")
            ) {
                Text("Valider")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Annuler") }
        }
    )
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun StepChip(
    number: String,
    label: String,
    active: Boolean,
    completed: Boolean
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = when {
            completed -> Color(0xFF2E7D32).copy(alpha = 0.15f)
            active -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        },
        contentColor = when {
            completed -> Color(0xFF2E7D32)
            active -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(text = number, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            Spacer(modifier = Modifier.width(4.dp))
            Text(text = label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun fmtDelta(v: Double): String =
    if (v >= 0.0) "+${String.format(Locale.US, "%.2f", v)}" else String.format(Locale.US, "%.2f", v)
