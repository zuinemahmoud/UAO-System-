package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.luminance
import com.example.core.jobs.SmartActionCenterStore
import com.example.core.jobs.SmartActionEntry
import com.example.core.jobs.SmartActionVisualState
import com.example.core.jobs.StudioJob
import com.example.core.jobs.StudioJobManager
import com.example.core.jobs.StudioJobStatus
import com.example.core.models.ModuleType
import com.example.ui.theme.LocalUaoTokens

/**
 * Smart Action Center (Phase 9) — shows pending calculations, diagnostic diffs, and AI proposals,
 * with a distinct theme-aware action button to review and send work to the DSP engine.
 */
@Composable
fun SmartActionCenterDialog(
    onDismiss: () -> Unit,
    onApplyEntry: (SmartActionEntry) -> Unit,
    onApplyAllPending: (List<SmartActionEntry>) -> Unit = { list -> list.forEach(onApplyEntry) },
    activeTrackName: String? = null,
    onQuickLaunchModule: (ModuleType) -> Unit = {},
    onRunAutoHq: (() -> Unit)? = null
) {
    val entriesMap by SmartActionCenterStore.entries.collectAsStateWithLifecycle()
    val entries = entriesMap.values.sortedByDescending { it.updatedAtMs }
    val pendingEntries = entries.filter { it.hasPendingChanges }
    val tokens = LocalUaoTokens.current
    val sendButtonBg = tokens.success
    val sendButtonFg = if (sendButtonBg.luminance() > 0.5f) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        androidx.compose.ui.graphics.Color.White
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .testTag("smart_action_center_dialog")
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        AnimatedSendJobIcon(
                            tint = sendButtonBg,
                            stripeColor = sendButtonFg,
                            size = 24.dp,
                            active = pendingEntries.isNotEmpty()
                        )
                        Column {
                            Text(
                                text = "Workflow · Calculs & Envoi",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                text = if (activeTrackName != null) "Titre : $activeTrackName" else "Aucun titre sélectionné",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp).testTag("smart_action_close_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer Workflow")
                    }
                }
                Text(
                    text = "Vérifiez les calculs, diagnostics et corrections proposées avant de lancer le traitement non destructif.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (entries.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = sendButtonBg)
                                Text(
                                    "Aucun calcul en attente. Lancez directement une action sur le titre actif :",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onDismiss(); onQuickLaunchModule(ModuleType.ANALYZE) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_action_quick_analyze")
                                ) {
                                    Icon(Icons.Filled.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Diagnostic", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onDismiss(); onQuickLaunchModule(ModuleType.CLEANING) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_action_quick_cleaning")
                                ) {
                                    Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Cleaning", maxLines = 1)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onDismiss(); onQuickLaunchModule(ModuleType.MASTER) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_action_quick_master")
                                ) {
                                    Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Master V9", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onDismiss(); onQuickLaunchModule(ModuleType.ENHANCE) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("smart_action_quick_enhance")
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Enhance", maxLines = 1)
                                }
                            }
                            if (onRunAutoHq != null && activeTrackName != null) {
                                Button(
                                    onClick = { onDismiss(); onRunAutoHq() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = sendButtonBg,
                                        contentColor = sendButtonFg
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("smart_action_send_auto_hq")
                                ) {
                                    Icon(Icons.Filled.HighQuality, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Envoyer Auto HQ (-14 LUFS)", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 340.dp)
                    ) {
                        items(entries, key = { it.compositeKey }) { entry ->
                            SmartActionEntryCard(
                                entry = entry,
                                onApply = { onApplyEntry(entry) },
                                onDiscard = { SmartActionCenterStore.discardPending(entry.fileId, entry.moduleId) }
                            )
                        }
                    }
                    if (pendingEntries.isNotEmpty()) {
                        Button(
                            onClick = {
                                onApplyAllPending(pendingEntries)
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = sendButtonBg,
                                contentColor = sendButtonFg
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("smart_action_send_all_button")
                        ) {
                            AnimatedSendJobIcon(
                                tint = sendButtonFg,
                                stripeColor = sendButtonBg,
                                size = 20.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Lancer Workflow (${pendingEntries.size})",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartActionEntryCard(
    entry: SmartActionEntry,
    onApply: () -> Unit,
    onDiscard: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when (entry.visualState) {
                SmartActionVisualState.ERROR -> MaterialTheme.colorScheme.errorContainer
                SmartActionVisualState.PENDING_CHANGES -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "${entry.moduleLabel} · ${entry.fileName}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = entry.visualState.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            entry.diffs.forEach { diff ->
                Text(
                    text = "• ${diff.label} : ${diff.previousValue} → ${diff.nextValue}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            entry.resultSummary?.let {
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            entry.errorMessage?.let {
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (entry.hasPendingChanges) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    OutlinedButton(
                        onClick = onDiscard,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("smart_action_discard_${entry.moduleId}")
                    ) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                        Spacer(modifier = Modifier.widthIn(min = 6.dp))
                        Text("Ignorer")
                    }
                    Spacer(modifier = Modifier.widthIn(min = 8.dp))
                    val tokens = LocalUaoTokens.current
                    val applyBg = tokens.success
                    val applyFg = if (applyBg.luminance() > 0.5f) MaterialTheme.colorScheme.onPrimary else androidx.compose.ui.graphics.Color.White
                    Button(
                        onClick = onApply,
                        colors = ButtonDefaults.buttonColors(containerColor = applyBg, contentColor = applyFg),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("smart_action_apply_${entry.moduleId}")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.widthIn(min = 6.dp))
                        Text("Appliquer & Envoyer", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Smart Progress Center (Phase 10) — displays real progress (determinate or indeterminate)
 * from [StudioJobManager] without ever fabricating percentages.
 */
@Composable
fun SmartProgressCenterDialog(onDismiss: () -> Unit) {
    val jobs by StudioJobManager.jobs.collectAsStateWithLifecycle()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .testTag("smart_progress_center_dialog")
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Centre de progression",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() }
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("smart_progress_close_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Fermer le centre de progression")
                    }
                }
                if (jobs.any { !it.isActive }) {
                    TextButton(
                        onClick = { StudioJobManager.clearHistory() },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("smart_progress_clear_history")
                    ) {
                        Text("Effacer l'historique terminé")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (jobs.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Filled.TaskAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Aucune tâche active ou récente.", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 380.dp)
                    ) {
                        items(jobs, key = { it.id }) { job ->
                            StudioJobCard(job)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioJobCard(job: StudioJob) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when (job.status) {
                StudioJobStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${job.type.label} · ${job.title}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = job.status.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = "${job.stepLabel}${if (job.engineName.isNotBlank()) " · ${job.engineName}" else ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (job.isActive) {
                Spacer(modifier = Modifier.height(6.dp))
                val p = job.progressFraction
                if (p != null) {
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "${(p * 100).toInt()} % (mesuré)",
                        style = MaterialTheme.typography.labelSmall
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Progression indéterminée",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            job.errorMessage?.let {
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (job.isActive && job.cancellable) {
                    TextButton(
                        onClick = { StudioJobManager.cancel(job.id) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Cancel, contentDescription = null)
                        Spacer(modifier = Modifier.widthIn(min = 4.dp))
                        Text("Annuler")
                    }
                }
                if (job.status == StudioJobStatus.FAILED || job.status == StudioJobStatus.CANCELLED) {
                    TextButton(
                        onClick = { StudioJobManager.retry(job.id) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.widthIn(min = 4.dp))
                        Text("Réessayer")
                    }
                }
            }
        }
    }
}
