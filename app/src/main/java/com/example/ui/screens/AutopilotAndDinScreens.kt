package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.autopilot.*
import com.example.core.models.*
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.MetricTile
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

@Composable
fun AutopilotAndDinScreen(
    activeTrack: AudioTrackItem?,
    prefs: AutopilotPreferences,
    steps: List<AutopilotPlanStep>,
    isRunning: Boolean,
    resumableCheckpoint: AutopilotCheckpoint?,
    latestResult: AutopilotExecutionResult?,
    companionHistory: List<CompanionResponse>,
    availability: EngineAvailability,
    storage: UaoStorageManager,
    onUpdatePrefs: (AutopilotPreferences) -> Unit,
    onRunAutopilot: (AudioTrackItem) -> Unit,
    onPauseAutopilot: () -> Unit,
    onCancelAutopilot: () -> Unit,
    onResumeAutopilot: () -> Unit,
    onAskCompanion: (String) -> Unit,
    onApplyCompanionCommand: (CompanionCommand) -> Unit,
    onPlayOutput: (String, String) -> Unit,
    onChangeTrack: () -> Unit,
    onBack: () -> Unit,
    thermalSnapshot: ThermalSnapshot = ThermalSnapshot(),
    backgroundWorkStatus: String = "",
    backgroundWorkRunning: Boolean = false,
    onRunBackgroundAutopilot: (AudioTrackItem) -> Unit = {},
    onCancelBackgroundAutopilot: () -> Unit = {},
    // --- V7 DIN Orchestrator & 20-Section Audit ---
    dinControlMode: DinControlMode = DinControlMode.AUTOMATIQUE,
    dinCommandText: String = DINWorkflowEngine.COMMAND_ANALYZE_OPTIMIZE,
    dinEnableMultiAi: Boolean = true,
    dinEnableExternalLookup: Boolean = false,
    dinEnableWatermark: Boolean = false,
    dinEnableStemsAudit: Boolean = false,
    resumableV7Checkpoint: ProcessingCheckpoint? = null,
    dinV7Result: DinWorkflowResult? = null,
    comprehensiveAuditReport: com.example.core.reports.ComprehensiveAuditReport? = null,
    comprehensiveAuditBundle: com.example.core.reports.AuditExportBundle? = null,
    onSelectDinV7Mode: (DinControlMode) -> Unit = {},
    onUpdateDinV7Options: (String, Boolean, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _, _ -> },
    onRunDinV7: (AudioTrackItem) -> Unit = {},
    onApproveDinV7Assisted: () -> Unit = {},
    latestAnalysis: AnalysisResult? = null,
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit = {}
) {
    val context = LocalContext.current
    var pendingBgTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    val notificationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        pendingBgTrack?.let(onRunBackgroundAutopilot)
        pendingBgTrack = null
    }
    var companionInput by remember { mutableStateOf("") }
    var dinViewMode by remember { mutableStateOf(0) } // 0 = User Summary, 1 = Technical Dossier
    var showRegistry by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "UAO Intelligent Auto",
            subtitle = "AUTOPILOT V5 · QUALITY GUARDIAN · DIN PROOF · AI COMPANION",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ActiveTrackBanner(track = activeTrack, onChangeTrack = onChangeTrack)
            }

            // V7 Central DIN Command Panel (Automatique / Assisté / Manuel -> FLAC 24b/48kHz + 20-section Audit)
            item {
                DinV7CommandPanel(
                    activeTrack = activeTrack,
                    isRunning = isRunning,
                    mode = dinControlMode,
                    commandText = dinCommandText,
                    enableMultiAi = dinEnableMultiAi,
                    enableExternalLookup = dinEnableExternalLookup,
                    enableWatermark = dinEnableWatermark,
                    enableStemsAudit = dinEnableStemsAudit,
                    resumableCheckpoint = resumableV7Checkpoint,
                    result = dinV7Result,
                    auditReport = comprehensiveAuditReport,
                    auditBundle = comprehensiveAuditBundle,
                    storage = storage,
                    onSelectMode = onSelectDinV7Mode,
                    onUpdateOptions = onUpdateDinV7Options,
                    onLaunch = { activeTrack?.let(onRunDinV7) },
                    onApproveResume = onApproveDinV7Assisted,
                    onPlayOutput = onPlayOutput
                )
            }

            if (resumableCheckpoint != null && !isRunning) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth().border(1.dp, PeakAmber, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("INTERRUPTED CHECKPOINT READY", style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                            Text(
                                "Track: ${resumableCheckpoint.trackName} · Completed steps: ${resumableCheckpoint.completedStepNames.joinToString().ifBlank { "Initial analysis" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Button(
                                onClick = onResumeAutopilot,
                                modifier = Modifier.fillMaxWidth().testTag("autopilot_resume_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Resume Interrupted Autopilot")
                            }
                        }
                    }
                }
            }

            // 1. Automation Level + Goal Configuration
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("1 · AUTOMATION LEVEL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            AutomationLevel.entries.forEach { lvl ->
                                FilterChip(
                                    selected = prefs.level == lvl,
                                    onClick = { onUpdatePrefs(prefs.copy(level = lvl)) },
                                    label = { Text(lvl.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.weight(1f).testTag("autopilot_level_${lvl.name.lowercase()}")
                                )
                            }
                        }
                        Text(prefs.level.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Text("2 · TARGET GOAL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(AutopilotGoal.entries) { goal ->
                                FilterChip(
                                    selected = prefs.goal == goal,
                                    onClick = { onUpdatePrefs(prefs.copy(goal = goal)) },
                                    label = { Text(goal.label) },
                                    modifier = Modifier.testTag("autopilot_goal_${goal.id}")
                                )
                            }
                        }
                        Text(prefs.goal.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Text("3 · EXPORT & OPTIONS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(ExportFormat.entries.filter { it.supportedNatively }) { fmt ->
                                FilterChip(
                                    selected = prefs.targetExportFormat == fmt,
                                    onClick = { onUpdatePrefs(prefs.copy(targetExportFormat = fmt)) },
                                    label = { Text(fmt.label) }
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = prefs.includeFingerprint,
                                onClick = { onUpdatePrefs(prefs.copy(includeFingerprint = !prefs.includeFingerprint)) },
                                label = { Text("Fingerprint", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = prefs.includeWatermark,
                                onClick = { onUpdatePrefs(prefs.copy(includeWatermark = !prefs.includeWatermark)) },
                                label = { Text("Watermark", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = prefs.forceRemaster,
                                onClick = { onUpdatePrefs(prefs.copy(forceRemaster = !prefs.forceRemaster)) },
                                label = { Text("Force Master", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (!isRunning) {
                            Button(
                                onClick = { activeTrack?.let(onRunAutopilot) },
                                enabled = activeTrack != null,
                                modifier = Modifier.fillMaxWidth().testTag("run_autopilot_button")
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Run UAO Autopilot (${prefs.level.label})")
                            }
                            if (!backgroundWorkRunning) {
                                OutlinedButton(
                                    onClick = {
                                        val t = activeTrack ?: return@OutlinedButton
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            pendingBgTrack = t
                                            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            onRunBackgroundAutopilot(t)
                                        }
                                    },
                                    enabled = activeTrack != null,
                                    modifier = Modifier.fillMaxWidth().testTag("run_autopilot_bg_button")
                                ) {
                                    Icon(Icons.Default.WorkHistory, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Queue in Background (WorkManager)")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onCancelBackgroundAutopilot,
                                    modifier = Modifier.fillMaxWidth().testTag("cancel_autopilot_bg_button")
                                ) {
                                    Text("Annuler la tâche en arrière-plan")
                                }
                            }
                        } else {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = onPauseAutopilot,
                                    modifier = Modifier.weight(1f).testTag("autopilot_pause_button")
                                ) { Text("Pause") }
                                Button(
                                    onClick = onCancelAutopilot,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.weight(1f).testTag("autopilot_cancel_button")
                                ) { Text("Annuler") }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Thermal Guard: ${thermalSnapshot.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (thermalSnapshot.shouldThrottle) PeakAmber else NominalGreen
                            )
                            if (backgroundWorkStatus.isNotBlank()) {
                                Text(
                                    backgroundWorkStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            // 2. Live Plan & Step Execution Tracker
            if (steps.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("EXECUTION PLAN & GUARDIAN VERDICTS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            steps.forEach { st ->
                                val statusColor = when (st.status) {
                                    AutopilotStepStatus.COMPLETED -> NominalGreen
                                    AutopilotStepStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                                    AutopilotStepStatus.ROLLED_BACK, AutopilotStepStatus.NEEDS_VALIDATION -> PeakAmber
                                    AutopilotStepStatus.FAILED -> MaterialTheme.colorScheme.error
                                    AutopilotStepStatus.RUNNING -> MaterialTheme.colorScheme.primary
                                    AutopilotStepStatus.PLANNED -> MaterialTheme.colorScheme.tertiary
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(st.stepType.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        Text(st.status.name, style = MaterialTheme.typography.labelSmall, color = statusColor)
                                    }
                                    Text(st.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    st.fallbackNote?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                                    }
                                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                        }
                    }
                }
            }

            // 3. Dossier Intelligent de Production (DIN) Viewer & Exporters
            if (latestResult != null) {
                val din = latestResult.din
                val files = latestResult.exportFiles
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.5.dp, NominalGreen, RoundedCornerShape(14.dp)).testTag("din_result_card")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("DIN · ${din.dinId}", style = MaterialTheme.typography.labelMedium, color = NominalGreen)
                                Text(din.finalStatus, style = MaterialTheme.typography.labelSmall, color = if (din.finalStatus.startsWith("COMPLETED")) NominalGreen else PeakAmber)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricTile("Executed", "${din.executedSteps.size}", Modifier.weight(1f), "${din.skippedSteps.size} skipped")
                                MetricTile(
                                    "LUFS",
                                    if (din.afterMetrics != null) "%.1f->%.1f".format(din.beforeMetrics.lufsIntegrated, din.afterMetrics.lufsIntegrated)
                                    else "%.1f".format(din.beforeMetrics.lufsIntegrated),
                                    Modifier.weight(1f),
                                    "TP ${"%.2f".format((din.afterMetrics ?: din.beforeMetrics).truePeakDbtp)} dBTP"
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = dinViewMode == 0,
                                    onClick = { dinViewMode = 0 },
                                    label = { Text("Simple Summary", maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("din_tab_summary")
                                )
                                FilterChip(
                                    selected = dinViewMode == 1,
                                    onClick = { dinViewMode = 1 },
                                    label = { Text("Technical Dossier", maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("din_tab_technical")
                                )
                            }
                            Text(
                                text = if (dinViewMode == 0) DinReportGenerator.buildUserSummary(din) else DinReportGenerator.buildTechnicalDossierText(din),
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            latestResult.finalOutputTrack?.let { outTrack ->
                                OutlinedButton(
                                    onClick = { onPlayOutput(outTrack.filePath, outTrack.displayName) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Audition Output: ${outTrack.displayName}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        runCatching {
                                            val intent = storage.buildShareIntent(files.pdfFile, "application/pdf")
                                            context.startActivity(Intent.createChooser(intent, "Share DIN PDF"))
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("din_share_pdf_button")
                                ) {
                                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("PDF")
                                }
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val intent = storage.buildShareIntent(files.jsonFile, "application/json")
                                            context.startActivity(Intent.createChooser(intent, "Share DIN JSON"))
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("din_share_json_button")
                                ) {
                                    Text("JSON")
                                }
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val intent = storage.buildShareIntent(files.technicalTextFile, "text/plain")
                                            context.startActivity(Intent.createChooser(intent, "Share DIN TXT"))
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Text("TXT")
                                }
                            }
                        }
                    }
                }
            }

            // 4. UAO AI Companion (Offline Conversational Intent Parser)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("UAO AI COMPANION (OFFLINE INTENT ENGINE)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            "Interprets FR/EN audio instructions into validated DSP plans governed by Quality Guardian.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val quick = listOf(
                                "Prépare pour Spotify",
                                "Masterise doucement",
                                "Nettoie défauts audibles",
                                "Convertis en WAV sans altérer",
                                "Pourquoi nettoyage ignoré ?",
                                "Compare avec original"
                            )
                            items(quick) { prompt ->
                                SuggestionChip(
                                    onClick = { onAskCompanion(prompt) },
                                    label = { Text(prompt, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = companionInput,
                                onValueChange = { companionInput = it },
                                label = { Text("Ask Companion (FR / EN)…") },
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("companion_input")
                            )
                            Button(
                                onClick = {
                                    val q = companionInput.trim()
                                    if (q.isNotEmpty()) {
                                        onAskCompanion(q)
                                        companionInput = ""
                                    }
                                },
                                modifier = Modifier.testTag("companion_send_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to Companion")
                            }
                        }
                        companionHistory.forEach { resp ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("You: ${resp.userPrompt}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(resp.replyText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                    resp.command?.let { cmd ->
                                        Button(
                                            onClick = { onApplyCompanionCommand(cmd) },
                                            modifier = Modifier.fillMaxWidth().testTag("companion_exec_button")
                                        ) {
                                            Text(cmd.label)
                                        }
                                    }
                                }
                            }
                        }
                        val leaPlans = remember(activeTrack?.id, latestAnalysis?.analyzedAt, companionInput) {
                            LeaWorkflowEngine.proposeWorkflows(
                                track = activeTrack,
                                analysis = latestAnalysis,
                                userQuery = companionInput
                            ).take(2)
                        }
                        Text(
                            "LÉA · CALCULS & WORKFLOWS APPLICABLES (1 CLIC)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        leaPlans.forEachIndexed { idx, plan ->
                            com.example.ui.components.LeaWorkflowPlanCard(
                                plan = plan,
                                onApplyWorkflow = onApplyLeaWorkflow,
                                initiallyExpanded = idx == 0
                            )
                        }
                    }
                }
            }

            // 5. Audio Tool Registry Transparency Card
            item {
                val tools = remember(availability) { AudioToolRegistry.allTools(availability) }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { showRegistry = !showRegistry },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("TOOL REGISTRY (${tools.count { it.available }}/${tools.size} ACTIVE)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(if (showRegistry) "Hide" else "Inspect", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        if (showRegistry) {
                            tools.forEach { t ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${t.name} (v${t.version})", style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            if (t.available) "${t.category} · ~${t.estimatedRamMb} MB RAM · Offline=${t.offlineCapable}"
                                            else (t.unavailableReason ?: "Unavailable"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        if (t.available) "ACTIVE" else "ABSENT",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (t.available) NominalGreen else PeakAmber
                                    )
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ContextualAutoModuleCard(
    moduleTitle: String,
    suggestion: ContextualAutoSuggestion? = null,
    onRunAuto: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("CONTEXTUAL AUTO · ${moduleTitle.uppercase()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                FilledTonalButton(
                    onClick = onRunAuto,
                    modifier = Modifier.testTag("contextual_auto_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Auto")
                }
            }
            if (suggestion != null) {
                Text(suggestion.title, style = MaterialTheme.typography.titleSmall, color = if (suggestion.shouldProcess) NominalGreen else PeakAmber)
                Text(suggestion.rationale, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DinV7CommandPanel(
    activeTrack: AudioTrackItem?,
    isRunning: Boolean,
    mode: DinControlMode,
    commandText: String,
    enableMultiAi: Boolean,
    enableExternalLookup: Boolean,
    enableWatermark: Boolean,
    enableStemsAudit: Boolean,
    resumableCheckpoint: ProcessingCheckpoint?,
    result: DinWorkflowResult?,
    auditReport: com.example.core.reports.ComprehensiveAuditReport?,
    auditBundle: com.example.core.reports.AuditExportBundle?,
    storage: UaoStorageManager,
    onSelectMode: (DinControlMode) -> Unit,
    onUpdateOptions: (String, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onLaunch: () -> Unit,
    onApproveResume: () -> Unit,
    onPlayOutput: (String, String) -> Unit
) {
    val context = LocalContext.current
    var showAllAuditSections by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "DIN V7 · ORCHESTRATEUR MULTI-IA & MASTER FLAC 24b/48k",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "CANONICAL",
                    style = MaterialTheme.typography.labelSmall,
                    color = NominalGreen
                )
            }

            OutlinedTextField(
                value = commandText,
                onValueChange = { onUpdateOptions(it, enableMultiAi, enableExternalLookup, enableWatermark, enableStemsAudit) },
                label = { Text("Commande centrale DIN V7") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("din_v7_command_input")
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DinControlMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { onSelectMode(m) },
                        label = { Text(m.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f).testTag("din_v7_mode_${m.name.lowercase()}")
                    )
                }
            }
            Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = enableMultiAi,
                        onClick = { onUpdateOptions(commandText, !enableMultiAi, enableExternalLookup, enableWatermark, enableStemsAudit) },
                        label = { Text("Multi-IA") },
                        modifier = Modifier.testTag("din_v7_opt_multiai")
                    )
                }
                item {
                    FilterChip(
                        selected = enableWatermark,
                        onClick = { onUpdateOptions(commandText, enableMultiAi, enableExternalLookup, !enableWatermark, enableStemsAudit) },
                        label = { Text("Watermark Keystore") },
                        modifier = Modifier.testTag("din_v7_opt_watermark")
                    )
                }
                item {
                    FilterChip(
                        selected = enableStemsAudit,
                        onClick = { onUpdateOptions(commandText, enableMultiAi, enableExternalLookup, enableWatermark, !enableStemsAudit) },
                        label = { Text("Stems & Interop") },
                        modifier = Modifier.testTag("din_v7_opt_stems")
                    )
                }
                item {
                    FilterChip(
                        selected = enableExternalLookup,
                        onClick = { onUpdateOptions(commandText, enableMultiAi, !enableExternalLookup, enableWatermark, enableStemsAudit) },
                        label = { Text("MusicBrainz / AcoustID") },
                        modifier = Modifier.testTag("din_v7_opt_external")
                    )
                }
            }

            if (resumableCheckpoint != null && !isRunning) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().border(1.dp, PeakAmber, RoundedCornerShape(10.dp))
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "CHECKPOINT DIN V7 (${resumableCheckpoint.status})",
                            style = MaterialTheme.typography.labelSmall,
                            color = PeakAmber
                        )
                        Text(
                            "Étapes complétées : ${resumableCheckpoint.completedStages.joinToString().ifBlank { "Analyse initiale" }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            onClick = onApproveResume,
                            modifier = Modifier.fillMaxWidth().testTag("din_v7_approve_resume_button")
                        ) {
                            Text(
                                if (resumableCheckpoint.status == "PAUSED_AWAITING_APPROVAL") {
                                    "Approuver le plan & générer Master FLAC 24b/48k"
                                } else {
                                    "Reprendre le workflow DIN V7"
                                }
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onLaunch,
                enabled = activeTrack != null && !isRunning,
                modifier = Modifier.fillMaxWidth().testTag("din_v7_launch_button")
            ) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Lancer DIN V7 (${mode.label})")
            }

            if (result != null) {
                HorizontalDivider()
                Text(
                    "Résultat DIN V7 · ${result.finalStatus} · Route: ${result.aiRouteKind.name}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (result.finalStatus == "COMPLETED") NominalGreen else PeakAmber
                )
                result.canonicalMasterFile?.let { master ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Master canonique: ${master.name}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        OutlinedButton(onClick = { onPlayOutput(master.absolutePath, master.name) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Audition canonical master", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Écouter")
                        }
                    }
                }
            }

            if (auditReport != null && auditBundle != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().testTag("din_v7_audit_card")
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "AUDIT COMPLET V7 (${auditReport.sections.size}/20 SECTIONS)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TextButton(onClick = { showAllAuditSections = !showAllAuditSections }) {
                                Text(if (showAllAuditSections) "Réduire" else "Tout voir (20)")
                            }
                        }
                        val displayedSections = if (showAllAuditSections) auditReport.sections else auditReport.sections.take(4)
                        displayedSections.forEach { sec ->
                            Text(
                                "[${sec.number}/20] ${sec.title} — [${sec.status.badge}]",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    runCatching {
                                        val intent = storage.buildShareIntent(auditBundle.pdfFile, "application/pdf")
                                        context.startActivity(Intent.createChooser(intent, "Share Audit PDF"))
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("din_v7_export_pdf")
                            ) { Text("PDF") }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val intent = storage.buildShareIntent(auditBundle.jsonFile, "application/json")
                                        context.startActivity(Intent.createChooser(intent, "Share Audit JSON"))
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("din_v7_export_json")
                            ) { Text("JSON") }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val intent = storage.buildShareIntent(auditBundle.txtFile, "text/plain")
                                        context.startActivity(Intent.createChooser(intent, "Share Audit TXT"))
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("din_v7_export_txt")
                            ) { Text("TXT") }
                        }
                    }
                }
            }
        }
    }
}

