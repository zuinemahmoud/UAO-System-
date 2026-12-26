package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.autopilot.ThermalSnapshot
import com.example.core.autopilot.UnifiedStepStatus
import com.example.core.autopilot.UnifiedWorkflowSession
import com.example.core.models.ModuleType
import com.example.core.runtime.DynamicHardwareProfile
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.ui.ActiveJobState
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Pure Kotlin helpers for real-time progress telemetry, ETA estimation,
 * and step labeling (zero fabricated guesses).
 */
object ProgressTelemetryHelper {

    fun estimateRemainingMs(startedAtMs: Long, nowMs: Long, progress: Float): Long? {
        if (startedAtMs <= 0L || nowMs <= startedAtMs) return null
        val p = progress.coerceIn(0f, 1f)
        if (p < 0.03f || p >= 0.999f) return null
        val elapsed = nowMs - startedAtMs
        if (elapsed < 1000L) return null
        val totalEstimated = (elapsed / p.toDouble()).toLong()
        return (totalEstimated - elapsed).coerceAtLeast(0L)
    }

    fun formatDurationShort(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return when {
            hours > 0L -> String.format(Locale.FRANCE, "%d h %02d min", hours, minutes)
            minutes > 0L -> String.format(Locale.FRANCE, "%d min %02d s", minutes, seconds)
            else -> "$seconds s"
        }
    }

    fun formatStepLabel(stepIndex: Int, totalSteps: Int): String? {
        if (totalSteps <= 0) return null
        val clamped = stepIndex.coerceIn(1, totalSteps)
        return "Étape $clamped/$totalSteps"
    }

    fun formatRamMb(ramMb: Long): String {
        return if (ramMb >= 1024L) {
            String.format(Locale.FRANCE, "%.1f Go", ramMb / 1024.0)
        } else {
            "$ramMb Mo"
        }
    }
}

/**
 * Non-blocking compact / expandable progress pop-up showing live step count,
 * real ETA, device RAM/thermal pressure, pause/resume/cancel controls,
 * and quick jumps to the owning module or Reports.
 */
@Composable
fun ProgressPopup(
    job: ActiveJobState,
    thermal: ThermalSnapshot,
    workflowSession: UnifiedWorkflowSession? = null,
    onPauseResume: () -> Unit,
    onCancel: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenReports: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember(job.running, job.moduleTitle) { mutableStateOf(false) }
    var nowMs by remember(job.running, job.startedAtMs) { mutableLongStateOf(System.currentTimeMillis()) }
    var hwProfile by remember(job.running) { mutableStateOf<DynamicHardwareProfile?>(null) }
    val context = LocalContext.current

    // Collapse detailed view on Back instead of leaving the active screen.
    BackHandler(enabled = job.running && expanded) {
        expanded = false
    }

    LaunchedEffect(job.running, job.startedAtMs) {
        if (!job.running) return@LaunchedEffect
        hwProfile = runCatching { HardwareAdaptationEngine.assessDevice(context) }.getOrNull()
        while (job.running) {
            nowMs = System.currentTimeMillis()
            if (expanded) {
                hwProfile = runCatching { HardwareAdaptationEngine.assessDevice(context) }.getOrNull()
            }
            delay(1000L)
        }
    }

    AnimatedVisibility(
        visible = job.running,
        enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
        exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut()
    ) {
        val progress = job.progress.coerceIn(0f, 1f)
        val pct = (progress * 100f).toInt().coerceIn(0, 100)
        val elapsedMs = if (job.startedAtMs > 0L) (nowMs - job.startedAtMs).coerceAtLeast(0L) else 0L
        val etaMs = if (!job.paused) {
            ProgressTelemetryHelper.estimateRemainingMs(job.startedAtMs, nowMs, progress)
        } else null
        val stepBadge = ProgressTelemetryHelper.formatStepLabel(
            stepIndex = workflowSession?.completedCount?.let { (it + 1).coerceAtMost(9) } ?: job.stepIndex,
            totalSteps = if (workflowSession != null) 9 else job.totalSteps
        )
        val targetModule = job.resolvedModule()
        val hasPressure = thermal.shouldThrottle || (hwProfile?.lowMemory == true)
        val borderColor = when {
            thermal.coolDownRecommended -> MaterialTheme.colorScheme.error
            hasPressure -> MaterialTheme.colorScheme.tertiary
            job.paused -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.primary
        }

        Surface(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .border(1.dp, borderColor.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                .pointerInput(expanded) {
                    var totalDrag = 0f
                    detectVerticalDragGestures(
                        onDragStart = { totalDrag = 0f },
                        onDragEnd = {
                            if (totalDrag > 40f) expanded = true
                            else if (totalDrag < -40f) expanded = false
                        }
                    ) { _, dragAmount ->
                        totalDrag += dragAmount
                    }
                }
                .testTag("progress_popup"),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Compact header row (always visible while job runs)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (job.paused) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.primary
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = job.moduleTitle.ifBlank { "Traitement audio" },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (stepBadge != null) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = stepBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        maxLines = 1
                                    )
                                }
                            }
                            if (hasPressure) {
                                Icon(
                                    imageVector = Icons.Default.Thermostat,
                                    contentDescription = "Pression thermique ou mémoire détectée",
                                    tint = if (thermal.coolDownRecommended) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (job.paused) "En pause · checkpoint actif" else job.stage.ifBlank { "En cours…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                text = buildString {
                                    append("$pct %")
                                    if (etaMs != null) {
                                        append(" · ~")
                                        append(ProgressTelemetryHelper.formatDurationShort(etaMs))
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }

                    if (job.pausable) {
                        IconButton(
                            onClick = onPauseResume,
                            modifier = Modifier.testTag("progress_popup_pause_resume")
                        ) {
                            Icon(
                                imageVector = if (job.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (job.paused) "Reprendre" else "Mettre en pause",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("progress_popup_toggle_expand")
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (expanded) "Réduire la progression" else "Afficher les détails de progression",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("cancel_job_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Annuler le traitement",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Thin live progress bar
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = if (job.paused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                // Expanded details drawer (RAM, thermal, ETA, workflow steps, deep-links)
                if (expanded) {
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Hardware & timing telemetry chips
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TelemetryPill(
                                icon = Icons.Default.Schedule,
                                label = "Écoulé",
                                value = if (elapsedMs > 0L) ProgressTelemetryHelper.formatDurationShort(elapsedMs) else "—",
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryPill(
                                icon = Icons.Default.Memory,
                                label = "RAM dispo",
                                value = hwProfile?.let {
                                    "${ProgressTelemetryHelper.formatRamMb(it.availableRamMb)} / ${ProgressTelemetryHelper.formatRamMb(it.totalRamMb)}"
                                } ?: "—",
                                alert = hwProfile?.lowMemory == true,
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryPill(
                                icon = Icons.Default.Thermostat,
                                label = "Thermique",
                                value = thermal.label,
                                alert = thermal.shouldThrottle,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // 9-step visual strip when a UnifiedWorkflowSession is active
                        if (workflowSession != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                workflowSession.steps.forEach { st ->
                                    val c = when (st.status) {
                                        UnifiedStepStatus.COMPLETED -> MaterialTheme.colorScheme.primary
                                        UnifiedStepStatus.RUNNING -> MaterialTheme.colorScheme.tertiary
                                        UnifiedStepStatus.AWAITING_APPROVAL -> MaterialTheme.colorScheme.secondary
                                        UnifiedStepStatus.FAILED -> MaterialTheme.colorScheme.error
                                        UnifiedStepStatus.SKIPPED -> MaterialTheme.colorScheme.outline
                                        UnifiedStepStatus.PENDING -> MaterialTheme.colorScheme.surfaceVariant
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(c)
                                    )
                                }
                            }
                            Text(
                                text = "Workflow ${workflowSession.mode.label} · ${workflowSession.completedCount}/9 étapes · parallélisme x${workflowSession.recommendedParallelism}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Quick action buttons (always >= 48.dp touch target)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (targetModule != null) {
                                OutlinedButton(
                                    onClick = { onOpenModule(targetModule) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("open_job_module_button"),
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Module", maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenReports,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("open_job_report_button"),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Description,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Rapport", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = onCancel,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Stop,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Annuler", maxLines = 1)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun TelemetryPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    alert: Boolean = false
) {
    val bg = if (alert) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer
    val fg = if (alert) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = bg
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(icon, contentDescription = null, tint = fg.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = fg.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
