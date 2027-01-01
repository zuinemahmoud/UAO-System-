package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.core.jobs.SmartActionEntry
import com.example.core.jobs.SmartActionVisualState
import com.example.core.jobs.StudioJob
import com.example.core.jobs.StudioJobManager
import com.example.core.jobs.StudioJobStatus
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.models.ProcessOutcome
import com.example.ui.ActiveJobState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.formatBytes
import com.example.ui.components.formatDuration
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

/**
 * Dedicated bottom-bar "Output" hub:
 * - Immediate visibility into active / in-progress DSP work (ActiveJobState, StudioJobManager, pending Workflow actions)
 * - Immediate access & playback for the latest processed Output track / ProcessOutcome
 * - Browsable history of Output tracks in UAO-DATA/OUTPUT/ and recent jobs
 */
@Composable
fun OutputScreen(
    activeJob: ActiveJobState,
    studioJobs: List<StudioJob>,
    pendingActions: List<SmartActionEntry>,
    latestOutcome: ProcessOutcome?,
    latestOutputTrack: AudioTrackItem?,
    tracks: List<AudioTrackItem>,
    currentlyPlayingPath: String?,
    isPlaying: Boolean,
    onCancelActiveJob: () -> Unit,
    onOpenWorkflowCenter: () -> Unit,
    onPlayOutput: (String, String) -> Unit,
    onSelectTrack: (AudioTrackItem) -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenLibrary: () -> Unit,
    onBack: (() -> Unit)? = null
) {
    val tokens = LocalUaoTokens.current
    val activeStudioJobs = remember(studioJobs) { studioJobs.filter { it.isActive } }
    val recentFinishedJobs = remember(studioJobs) { studioJobs.filter { !it.isActive }.take(8) }
    val outputTracks = remember(tracks) {
        tracks
            .filter { it.isProcessed || it.folderCategory.equals("OUTPUT", ignoreCase = true) }
            .sortedWith(compareByDescending<AudioTrackItem> { it.importedAt }.thenByDescending { it.id })
    }
    val hasWorkInProgress = activeJob.running || activeStudioJobs.isNotEmpty() || pendingActions.any { it.hasPendingChanges }

    Column(modifier = Modifier.fillMaxSize().testTag("output_screen")) {
        StudioTopHeader(
            title = "Output · Rendus",
            subtitle = "TRAVAIL EN COURS · DERNIER MORCEAU · UAO-DATA/OUTPUT/",
            onBack = onBack
        )
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 860.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .testTag("output_screen_list"),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. TRAVAIL EN COURS
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "TRAVAIL EN COURS",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (hasWorkInProgress) tokens.topBarAccents.workflow else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        if (pendingActions.isNotEmpty()) {
                            TextButton(
                                onClick = onOpenWorkflowCenter,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("output_open_workflow_button")
                            ) {
                                Text("Workflow (${pendingActions.count { it.hasPendingChanges }})")
                            }
                        }
                    }
                }

                if (!activeJob.running && activeStudioJobs.isEmpty() && pendingActions.none { it.hasPendingChanges }) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().testTag("output_idle_work_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(tokens.success.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = tokens.success,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Aucun rendu en cours",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            "Le moteur DSP est prêt. Lancez un module ci-dessous ou ouvrez Workflow.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = { onOpenModule(ModuleType.CLEANING) },
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("output_quick_clean")
                                    ) {
                                        Text("Cleaning", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    FilledTonalButton(
                                        onClick = { onOpenModule(ModuleType.MASTER) },
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("output_quick_master")
                                    ) {
                                        Text("Master V9", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = { onOpenModule(ModuleType.EXPORT) },
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("output_quick_export")
                                    ) {
                                        Text("Export", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (activeJob.running) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.5.dp, tokens.topBarAccents.workflow),
                                modifier = Modifier.fillMaxWidth().testTag("output_active_job_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = activeJob.moduleTitle.ifBlank { "Traitement audio en cours" },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (activeJob.fileLabel.isNotBlank()) {
                                                Text(
                                                    text = activeJob.fileLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${(activeJob.progress * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = tokens.topBarAccents.workflow
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { activeJob.progress.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = activeJob.stage.ifBlank { "Traitement…" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                        OutlinedButton(
                                            onClick = onCancelActiveJob,
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("output_cancel_active_job")
                                        ) {
                                            Text("Annuler", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(activeStudioJobs, key = { it.id }) { job ->
                        OutputStudioJobCard(job = job)
                    }

                    val pendingOnly = pendingActions.filter { it.hasPendingChanges }
                    if (pendingOnly.isNotEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, PeakAmber.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth().testTag("output_pending_workflow_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "${pendingOnly.size} calcul(s) en attente d'envoi",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Button(
                                            onClick = onOpenWorkflowCenter,
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("output_launch_workflow_button")
                                        ) {
                                            Text("Ouvrir Workflow", maxLines = 1)
                                        }
                                    }
                                    pendingOnly.take(3).forEach { entry ->
                                        Text(
                                            "• ${entry.moduleLabel} (${entry.fileName}) : ${entry.diffs.size} paramètre(s)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. DERNIER MORCEAU OUTPUT
                item {
                    Text(
                        text = "DERNIER MORCEAU OUTPUT",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = tokens.topBarAccents.output,
                        modifier = Modifier.semantics { heading() }
                    )
                }

                if (latestOutputTrack == null && latestOutcome == null) {
                    item {
                        EmptyStatePanel(
                            icon = Icons.Default.AudioFile,
                            title = "Aucun morceau Output généré",
                            subtitle = "Traitez une piste via Cleaning, Master V9, Enhance ou Export : le dernier rendu apparaîtra ici avec lecture directe et métriques comparatives.",
                            actionLabel = "Choisir une piste",
                            onAction = onOpenLibrary
                        )
                    }
                } else {
                    item {
                        val displayName = latestOutcome?.outputName ?: latestOutputTrack?.displayName ?: "Output"
                        val outputPath = latestOutcome?.outputPath ?: latestOutputTrack?.filePath.orEmpty()
                        val isCurrentlyPlayingThis = isPlaying && currentlyPlayingPath == outputPath && outputPath.isNotBlank()
                        val accent = tokens.topBarAccents.output
                        val playFg = if (accent.luminance() > 0.5f) MaterialTheme.colorScheme.onPrimary else Color.White

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.5.dp, accent.copy(alpha = 0.7f)),
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth().testTag("output_latest_track_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(accent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.GraphicEq,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val metaLine = buildString {
                                            latestOutputTrack?.let { tr ->
                                                append("${tr.format.uppercase()} · ${tr.sampleRate / 1000}kHz ${tr.bitDepth}-bit · ${formatDuration(tr.durationMs)} · ${formatBytes(tr.sizeBytes)}")
                                            } ?: append("UAO-DATA/OUTPUT/")
                                        }
                                        Text(
                                            text = metaLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (latestOutcome != null) {
                                    Text(
                                        text = latestOutcome.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        MetricTile(
                                            label = "LUFS Avant → Après",
                                            value = "%.1f → %.1f".format(
                                                latestOutcome.beforeAnalysis.lufsIntegrated,
                                                latestOutcome.afterAnalysis.lufsIntegrated
                                            ),
                                            modifier = Modifier.weight(1f)
                                        )
                                        MetricTile(
                                            label = "True Peak Après",
                                            value = "%.2f dBTP".format(latestOutcome.afterAnalysis.truePeakDbtp),
                                            subtext = "Avant ${"%.2f".format(latestOutcome.beforeAnalysis.truePeakDbtp)}",
                                            accentColor = NominalGreen,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    val measuredDate = remember(latestOutcome.afterAnalysis.analyzedAt) {
                                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(latestOutcome.afterAnalysis.analyzedAt))
                                    }
                                    Text(
                                        text = buildString {
                                            append(stringResource(R.string.metrics_provenance_measured, measuredDate))
                                            if (latestOutcome.afterAnalysis.isLossyDecoded) {
                                                append(" · ").append(stringResource(R.string.metrics_provenance_lossy_note))
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NominalGreen,
                                        modifier = Modifier.testTag("output_provenance_measured")
                                    )
                                } else if (latestOutputTrack?.lastLufs != null || latestOutputTrack?.lastTruePeakDb != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        latestOutputTrack.lastLufs?.let { lufs ->
                                            MetricTile("Loudness", "%.1f LUFS".format(lufs), Modifier.weight(1f))
                                        }
                                        latestOutputTrack.lastTruePeakDb?.let { tp ->
                                            MetricTile("True Peak", "%.2f dBTP".format(tp), Modifier.weight(1f), accentColor = NominalGreen)
                                        }
                                    }
                                    Text(
                                        text = stringResource(R.string.metrics_provenance_cached),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PeakAmber,
                                        modifier = Modifier.testTag("output_provenance_cached")
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.metrics_provenance_unconfirmed),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("output_provenance_unconfirmed")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            if (latestOutputTrack != null) {
                                                onSelectTrack(latestOutputTrack)
                                            }
                                            if (outputPath.isNotBlank()) {
                                                onPlayOutput(outputPath, displayName)
                                            }
                                        },
                                        enabled = outputPath.isNotBlank(),
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = playFg),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("output_play_latest_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isCurrentlyPlayingThis) Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (isCurrentlyPlayingThis) "Lecture en cours" else "Écouter Output",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            latestOutputTrack?.let(onSelectTrack)
                                            onOpenModule(ModuleType.COMPARE)
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("output_compare_latest_button")
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Comparer", maxLines = 1)
                                    }
                                }

                                ModuleInterconnectStrip(
                                    targets = listOf(
                                        ModuleType.CLEANING to "Cleaning",
                                        ModuleType.MASTER to "Master V9",
                                        ModuleType.ENHANCE to "Enhance",
                                        ModuleType.EXPORT to "Export",
                                        ModuleType.METADATA to "Metadata"
                                    ),
                                    onOpenModule = { mod ->
                                        latestOutputTrack?.let(onSelectTrack)
                                        onOpenModule(mod)
                                    },
                                    title = "CONTINUER SUR CE MORCEAU OUTPUT"
                                )
                            }
                        }
                    }
                }

                // 3. HISTORIQUE DES MORCEAUX OUTPUT
                if (outputTracks.isNotEmpty()) {
                    item {
                        Text(
                            text = "MORCEAUX OUTPUT RÉCENTS (${outputTracks.size})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                    items(outputTracks.take(15), key = { "out_${it.id}" }) { tr ->
                        val isPlayingThis = isPlaying && currentlyPlayingPath == tr.filePath
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (isPlayingThis) tokens.topBarAccents.output else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("output_track_item_${tr.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        onSelectTrack(tr)
                                        onPlayOutput(tr.filePath, tr.displayName)
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlayingThis) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = "Lire ${tr.displayName}",
                                        tint = tokens.topBarAccents.output
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tr.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val stats = buildString {
                                        append("${tr.format.uppercase()} · ${tr.sampleRate / 1000}kHz · ${formatDuration(tr.durationMs)}")
                                        tr.lastLufs?.let { append(" · ${"%.1f".format(it)} LUFS") }
                                    }
                                    Text(
                                        text = stats,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        onSelectTrack(tr)
                                        onOpenModule(ModuleType.EXPORT)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Export", maxLines = 1)
                                }
                            }
                        }
                    }
                }

                // 4. HISTORIQUE RÉCENT DES JOBS
                if (recentFinishedJobs.isNotEmpty()) {
                    item {
                        Text(
                            text = "DERNIERS TRAITEMENTS STUDIO",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                    items(recentFinishedJobs, key = { "hist_${it.id}" }) { job ->
                        OutputStudioJobCard(job = job)
                    }
                }
            }
        }
    }
}

@Composable
private fun OutputStudioJobCard(job: StudioJob) {
    val statusColor = when (job.status) {
        StudioJobStatus.COMPLETED -> NominalGreen
        StudioJobStatus.FAILED -> MaterialTheme.colorScheme.error
        StudioJobStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
        StudioJobStatus.PAUSED -> PeakAmber
        StudioJobStatus.RUNNING, StudioJobStatus.QUEUED -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().testTag("output_job_${job.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${job.type.label} · ${job.title}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (job.fileLabel.isNotBlank()) {
                        Text(
                            text = job.fileLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = job.status.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            if (job.isActive) {
                val frac = job.progressFraction
                if (frac != null) {
                    LinearProgressIndicator(progress = { frac.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = job.stepLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (job.pausable && job.status == StudioJobStatus.RUNNING) {
                            OutlinedButton(
                                onClick = { StudioJobManager.pause(job.id) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Pause") }
                        } else if (job.pausable && job.status == StudioJobStatus.PAUSED) {
                            OutlinedButton(
                                onClick = { StudioJobManager.resume(job.id) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Reprendre") }
                        }
                        if (job.cancellable) {
                            OutlinedButton(
                                onClick = { StudioJobManager.cancel(job.id) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Annuler") }
                        }
                    }
                }
            } else {
                Text(
                    text = job.errorMessage ?: job.stepLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (job.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
