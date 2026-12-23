package com.example.ui.dialogs

import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.autopilot.HybridAudioAiWorkflowEngine
import com.example.core.autopilot.HybridDspPlan
import com.example.core.autopilot.HybridWorkflowResult
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HybridWorkflowDialog(
    track: AudioTrackItem,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var stage by remember { mutableIntStateOf(0) } // 0: Start/Diagnose, 1: Review Plan, 2: Executing, 3: Completed QC
    var isBusy by remember { mutableStateOf(false) }
    var targetFormat by remember { mutableStateOf("Streaming (-14 LUFS)") }

    var initialMetrics by remember { mutableStateOf<AnalysisResult?>(null) }
    var currentPlan by remember { mutableStateOf<HybridDspPlan?>(null) }
    var workflowResult by remember { mutableStateOf<HybridWorkflowResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun startDiagnosis() {
        scope.launch {
            isBusy = true
            errorMessage = null
            try {
                val (metrics, plan) = HybridAudioAiWorkflowEngine.diagnoseAndPlan(context, track.file, targetFormat)
                initialMetrics = metrics
                currentPlan = plan
                stage = 1
            } catch (e: Exception) {
                errorMessage = "Erreur de diagnostic DSP : ${e.message}"
            } finally {
                isBusy = false
            }
        }
    }

    fun executeMastering() {
        val plan = currentPlan ?: return
        val metrics = initialMetrics ?: return
        scope.launch {
            isBusy = true
            stage = 2
            try {
                val outDir = File(context.filesDir, "UAO-DATA/MASTERS").apply { mkdirs() }
                val result = HybridAudioAiWorkflowEngine.executeProcessingAndQc(
                    context = context,
                    sourceFile = track.file,
                    initialMetrics = metrics,
                    plan = plan,
                    targetOutputDir = outDir
                )
                workflowResult = result
                stage = 3
            } catch (e: Exception) {
                errorMessage = "Erreur de traitement DSP : ${e.message}"
                stage = 1
            } finally {
                isBusy = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 20.dp),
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
                                text = "Workflow Audio-IA Hybride",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "DSP Réel -> Raisonnement IA -> Validation -> Mastering -> QC",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier.testTag("hybrid_workflow_close_btn")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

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

                // Workflow Steps Tracker
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StepChip(number = "1", label = "Mesure DSP", active = stage == 0, completed = stage > 0)
                    StepChip(number = "2", label = "Conseil IA", active = stage == 1, completed = stage > 1)
                    StepChip(number = "3", label = "Mastering", active = stage == 2, completed = stage > 2)
                    StepChip(number = "4", label = "Contrôle QC", active = stage == 3, completed = stage >= 3)
                }

                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (stage) {
                        0 -> {
                            // Stage 0: Initial Start
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Fichier Source Sélectionné", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    Text("Titre : ${track.displayName}", style = MaterialTheme.typography.bodyMedium)
                                    Text("Chemin : ${track.file.name}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)

                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("Cible de sortie :", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf("Streaming (-14 LUFS)", "CD Audio (-10 LUFS)", "Haute Dynamique (-16 LUFS)").forEach { fmt ->
                                            FilterChip(
                                                selected = targetFormat == fmt,
                                                onClick = { targetFormat = fmt },
                                                label = { Text(fmt, style = MaterialTheme.typography.labelSmall) }
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Règle stricte UAO : Seules les mesures chiffrées (LUFS, True Peak, SNR, THD) sont transmises au modèle IA. Le fichier audio source ne quitte jamais l'appareil sans consentement explicite.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    Button(
                                        onClick = { startDiagnosis() },
                                        enabled = !isBusy,
                                        modifier = Modifier.fillMaxWidth().testTag("start_hybrid_diagnosis_btn")
                                    ) {
                                        if (isBusy) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Calcul des métriques DSP & Requête IA...")
                                        } else {
                                            Icon(Icons.Default.Analytics, contentDescription = null)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Calculer Mesures DSP & Consulter l'IA")
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            // Stage 1: Review Plan & Adjust
                            val plan = currentPlan
                            val metrics = initialMetrics
                            if (plan != null && metrics != null) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("1. Mesures DSP Réelles Constatées", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("LUFS Intégré :", style = MaterialTheme.typography.bodyMedium)
                                            Text("${String.format("%.2f", metrics.lufsIntegrated)} LUFS", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("True Peak :", style = MaterialTheme.typography.bodyMedium)
                                            Text("${String.format("%.2f", metrics.truePeakDbtp)} dBTP", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Dynamique (LRA) :", style = MaterialTheme.typography.bodyMedium)
                                            Text("${String.format("%.2f", metrics.loudnessRangeLu)} LU", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                }

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("2. Raisonnement de l'IA (${plan.modelUsed})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = plan.reasoningExplanation,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("3. Ajustement Manuel du Plan DSP", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)

                                        Text("Filtre Passe-Haut : ${plan.highPassHz.toInt()} Hz", style = MaterialTheme.typography.labelSmall)
                                        Slider(
                                            value = plan.highPassHz.toFloat(),
                                            onValueChange = { currentPlan = plan.copy(highPassHz = it.toDouble()) },
                                            valueRange = 20f..60f
                                        )

                                        Text("Plafond Limiteur : ${String.format("%.1f", plan.peakCeilingDb)} dBTP", style = MaterialTheme.typography.labelSmall)
                                        Slider(
                                            value = plan.peakCeilingDb.toFloat(),
                                            onValueChange = { currentPlan = plan.copy(peakCeilingDb = it.toDouble()) },
                                            valueRange = -2.0f..-0.3f
                                        )

                                        Text("High-Shelf EQ : ${String.format("%.1f", plan.highShelfGainDb)} dB", style = MaterialTheme.typography.labelSmall)
                                        Slider(
                                            value = plan.highShelfGainDb.toFloat(),
                                            onValueChange = { currentPlan = plan.copy(highShelfGainDb = it.toDouble()) },
                                            valueRange = -2.0f..3.0f
                                        )
                                    }
                                }

                                Button(
                                    onClick = { executeMastering() },
                                    modifier = Modifier.fillMaxWidth().testTag("approve_hybrid_plan_btn")
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Approuver & Exécuter le Mastering DSP")
                                }
                            }
                        }
                        2 -> {
                            // Stage 2: Processing in progress
                            Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator()
                                    Text("Traitement DSP haute précision en cours...")
                                    Text("Application HPF -> EQ -> Limiteur -> Écriture WAV", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        3 -> {
                            // Stage 3: Results & DIN report
                            val res = workflowResult
                            if (res != null) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Résultats Objectifs & Contrôle Qualité", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("LUFS :", style = MaterialTheme.typography.bodyMedium)
                                            Text("${String.format("%.2f", res.initialMetrics.lufsIntegrated)} -> ${String.format("%.2f", res.finalMetrics.lufsIntegrated)}", fontWeight = FontWeight.Bold)
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("True Peak :", style = MaterialTheme.typography.bodyMedium)
                                            Text("${String.format("%.2f", res.initialMetrics.truePeakDbtp)} dBTP -> ${String.format("%.2f", res.finalMetrics.truePeakDbtp)} dBTP", fontWeight = FontWeight.Bold)
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Vérification QA :", style = MaterialTheme.typography.bodyMedium)
                                            Text(if (res.qaReport.passed) "PASSED (0 écretage)" else "ATTENTION", color = if (res.qaReport.passed) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                        }
                                        Text("Fichier généré : ${res.outputFile.name}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text("Journal de Session DIN", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(res.dinReportSnippet, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                    }
                                }

                                Button(
                                    onClick = onDismissRequest,
                                    modifier = Modifier.fillMaxWidth().testTag("hybrid_done_btn")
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
