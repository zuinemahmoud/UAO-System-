package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.jobs.StudioJob
import com.example.core.jobs.StudioJobStatus
import com.example.core.models.ModuleType
import com.example.ui.ActiveJobState
import kotlinx.coroutines.delay

enum class JobPopupMode {
    /** Discreet floating pill button at top-end so nothing is obstructed. */
    BUTTON,
    /** Sleek single-line top pop-up banner with progress bar & quick mode switches. */
    COMPACT,
    /** Full expanded card with all job details, live timers, target, engine & controls. */
    EXPANDED
}

enum class JobPopupPhase(val label: String) {
    RUNNING("En cours"),
    COMPLETED("Terminé"),
    FAILED("Échec"),
    CANCELLED("Annulé")
}

data class JobPopupSnapshot(
    val id: String,
    val title: String,
    val typeLabel: String,
    val stage: String,
    val progressFraction: Float?,
    val phase: JobPopupPhase,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val fileLabel: String = "",
    val engineName: String = "",
    val errorMessage: String? = null,
    val cancellable: Boolean = false,
    val studioJobId: String? = null,
    val targetModule: ModuleType? = null,
    val extraActiveCount: Int = 0
) {
    val isRunning: Boolean get() = phase == JobPopupPhase.RUNNING
    val identityKey: String get() = "$id|$title"
}

/** Formats milliseconds into MM:SS or H:MM:SS. */
fun formatElapsedDuration(elapsedMs: Long): String {
    val totalSec = (elapsedMs.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format("%d:%02d:%02d", h, m, s)
    } else {
        String.format("%02d:%02d", m, s)
    }
}

/**
 * Returns a truthful ETA in ms only once enough progress and time have elapsed.
 * Returns null when indeterminate or too early to estimate reliably.
 */
fun estimateRemainingMs(elapsedMs: Long, progressFraction: Float?): Long? {
    val p = progressFraction ?: return null
    if (p < 0.06f || p >= 0.99f || elapsedMs < 1500L) return null
    val totalEstimate = (elapsedMs / p).toLong()
    return (totalEstimate - elapsedMs).coerceAtLeast(0L)
}

/**
 * Merges ViewModel [ActiveJobState] and [StudioJobManager] active jobs into a single
 * truthful snapshot so the top pop-up covers every launched job across the app.
 */
fun mergeJobPopupSnapshot(
    activeJob: ActiveJobState,
    studioJobs: List<StudioJob>,
    nowMs: Long = System.currentTimeMillis()
): JobPopupSnapshot? {
    val activeStudio = studioJobs.filter { it.isActive }
    val primaryStudio = activeStudio.firstOrNull()

    return when {
        activeJob.running && primaryStudio != null -> {
            val mergedProgress = primaryStudio.progressFraction ?: activeJob.progress.takeIf { it > 0f }
            val mergedStage = primaryStudio.stepLabel.ifBlank { activeJob.stage }.ifBlank { "En cours…" }
            val started = when {
                primaryStudio.startedAtMs > 0L -> primaryStudio.startedAtMs
                activeJob.startedAtMs > 0L -> activeJob.startedAtMs
                else -> nowMs
            }
            JobPopupSnapshot(
                id = primaryStudio.id,
                title = activeJob.moduleTitle.ifBlank { primaryStudio.title },
                typeLabel = primaryStudio.type.label,
                stage = mergedStage,
                progressFraction = mergedProgress?.coerceIn(0f, 1f),
                phase = JobPopupPhase.RUNNING,
                startedAtMs = started,
                fileLabel = primaryStudio.fileLabel.ifBlank { activeJob.fileLabel },
                engineName = primaryStudio.engineName.ifBlank { activeJob.engineName },
                cancellable = true,
                studioJobId = primaryStudio.id,
                targetModule = activeJob.resolvedModule(),
                extraActiveCount = (activeStudio.size - 1).coerceAtLeast(0)
            )
        }
        activeJob.running -> {
            val started = if (activeJob.startedAtMs > 0L) activeJob.startedAtMs else nowMs
            JobPopupSnapshot(
                id = "vm_${activeJob.moduleTitle}_$started",
                title = activeJob.moduleTitle.ifBlank { "Traitement audio" },
                typeLabel = activeJob.resolvedModule()?.title ?: "Studio UAO",
                stage = activeJob.stage.ifBlank { "En cours…" },
                progressFraction = activeJob.progress.coerceIn(0f, 1f),
                phase = JobPopupPhase.RUNNING,
                startedAtMs = started,
                fileLabel = activeJob.fileLabel,
                engineName = activeJob.engineName,
                cancellable = true,
                targetModule = activeJob.resolvedModule(),
                extraActiveCount = 0
            )
        }
        primaryStudio != null -> {
            JobPopupSnapshot(
                id = primaryStudio.id,
                title = primaryStudio.title.ifBlank { primaryStudio.type.label },
                typeLabel = primaryStudio.type.label,
                stage = primaryStudio.stepLabel.ifBlank { "En cours…" },
                progressFraction = primaryStudio.progressFraction?.coerceIn(0f, 1f),
                phase = JobPopupPhase.RUNNING,
                startedAtMs = primaryStudio.startedAtMs.takeIf { it > 0L } ?: nowMs,
                fileLabel = primaryStudio.fileLabel,
                engineName = primaryStudio.engineName,
                cancellable = primaryStudio.cancellable,
                studioJobId = primaryStudio.id,
                targetModule = null,
                extraActiveCount = (activeStudio.size - 1).coerceAtLeast(0)
            )
        }
        else -> null
    }
}

private fun studioJobToSnapshot(job: StudioJob): JobPopupSnapshot {
    val phase = when (job.status) {
        StudioJobStatus.COMPLETED -> JobPopupPhase.COMPLETED
        StudioJobStatus.FAILED -> JobPopupPhase.FAILED
        StudioJobStatus.CANCELLED -> JobPopupPhase.CANCELLED
        else -> JobPopupPhase.RUNNING
    }
    return JobPopupSnapshot(
        id = job.id,
        title = job.title.ifBlank { job.type.label },
        typeLabel = job.type.label,
        stage = job.stepLabel.ifBlank { phase.label },
        progressFraction = job.progressFraction?.coerceIn(0f, 1f),
        phase = phase,
        startedAtMs = job.startedAtMs,
        finishedAtMs = job.finishedAtMs,
        fileLabel = job.fileLabel,
        engineName = job.engineName,
        errorMessage = job.errorMessage,
        cancellable = false,
        studioJobId = job.id,
        targetModule = null,
        extraActiveCount = 0
    )
}

/**
 * Classy floating top job pop-up with 3 user-selectable modes:
 * - [JobPopupMode.BUTTON] : tiny unobtrusive top-right floating pill button
 * - [JobPopupMode.COMPACT] : sleek single-line top banner with live progress
 * - [JobPopupMode.EXPANDED] : full detail card with timers, target, engine, queue & actions
 *
 * Automatically pops up in [JobPopupMode.COMPACT] whenever a new job is launched.
 */
@Composable
fun TopJobPopupOverlay(
    activeJob: ActiveJobState,
    studioJobs: List<StudioJob>,
    onCancelActiveJob: () -> Unit,
    onCancelStudioJob: (String) -> Unit,
    onOpenProgressCenter: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    modifier: Modifier = Modifier
) {
    var mode by remember { mutableStateOf(JobPopupMode.COMPACT) }
    var dismissedFinishedKey by remember { mutableStateOf<String?>(null) }
    var lastSeenRunningKey by remember { mutableStateOf<String?>(null) }
    var lastRunningSnapshot by remember { mutableStateOf<JobPopupSnapshot?>(null) }
    var finishedBanner by remember { mutableStateOf<JobPopupSnapshot?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val runningSnapshot = remember(activeJob, studioJobs) {
        mergeJobPopupSnapshot(activeJob, studioJobs, System.currentTimeMillis())
    }

    // Track transitions: auto pop-up in COMPACT whenever a new job starts,
    // and retain a concise completion summary briefly when a job finishes.
    LaunchedEffect(runningSnapshot?.identityKey, runningSnapshot?.isRunning, studioJobs.firstOrNull()?.id, studioJobs.firstOrNull()?.status) {
        if (runningSnapshot != null) {
            lastRunningSnapshot = runningSnapshot
            finishedBanner = null
            if (runningSnapshot.identityKey != lastSeenRunningKey) {
                lastSeenRunningKey = runningSnapshot.identityKey
                mode = JobPopupMode.COMPACT
            }
        } else {
            val prev = lastRunningSnapshot
            if (prev != null) {
                val matchingStudio = prev.studioJobId?.let { id -> studioJobs.firstOrNull { it.id == id } }
                    ?: studioJobs.firstOrNull { it.finishedAtMs != null && it.finishedAtMs >= prev.startedAtMs }
                val done = if (matchingStudio != null && !matchingStudio.isActive) {
                    studioJobToSnapshot(matchingStudio)
                } else {
                    prev.copy(
                        phase = JobPopupPhase.COMPLETED,
                        stage = "Opération terminée",
                        progressFraction = 1f,
                        finishedAtMs = System.currentTimeMillis(),
                        cancellable = false
                    )
                }
                if (dismissedFinishedKey != done.identityKey) {
                    finishedBanner = done
                    if (mode == JobPopupMode.BUTTON) {
                        mode = JobPopupMode.COMPACT
                    }
                }
                lastRunningSnapshot = null
            }
        }
    }

    // Live 1-second timer tick while a job is running
    LaunchedEffect(runningSnapshot != null) {
        while (runningSnapshot != null) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    // Auto-dismiss finished banner after 5 seconds unless user expanded it to inspect details
    LaunchedEffect(finishedBanner?.identityKey, mode) {
        val done = finishedBanner ?: return@LaunchedEffect
        if (mode == JobPopupMode.EXPANDED) return@LaunchedEffect
        delay(5000L)
        if (finishedBanner?.identityKey == done.identityKey && mode != JobPopupMode.EXPANDED) {
            dismissedFinishedKey = done.identityKey
            finishedBanner = null
        }
    }

    val displayed = runningSnapshot ?: finishedBanner
    val visible = displayed != null

    val onCancelCurrent: () -> Unit = {
        val snap = displayed
        if (snap != null && snap.isRunning) {
            if (snap.studioJobId != null && !activeJob.running) {
                onCancelStudioJob(snap.studioJobId)
            } else {
                onCancelActiveJob()
            }
        }
    }
    val onDismissFinished: () -> Unit = {
        displayed?.let { dismissedFinishedKey = it.identityKey }
        finishedBanner = null
        lastRunningSnapshot = null
        mode = JobPopupMode.COMPACT
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 6.dp, start = 12.dp, end = 12.dp)
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                initialOffsetY = { -it - 24 },
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
            ) + fadeIn(tween(180)),
            exit = slideOutVertically(
                targetOffsetY = { -it - 24 },
                animationSpec = tween(220)
            ) + fadeOut(tween(160)),
            modifier = Modifier.align(
                if (mode == JobPopupMode.BUTTON) Alignment.TopEnd else Alignment.TopCenter
            )
        ) {
            val snap = displayed ?: return@AnimatedVisibility
            val elapsedMs = ((snap.finishedAtMs ?: nowMs) - snap.startedAtMs).coerceAtLeast(0L)
            val etaMs = if (snap.isRunning) estimateRemainingMs(elapsedMs, snap.progressFraction) else null

            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(200))) togetherWith
                        (fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(160)))
                },
                label = "top_job_popup_mode"
            ) { activeMode ->
                when (activeMode) {
                    JobPopupMode.BUTTON -> TopJobButtonPill(
                        snapshot = snap,
                        onExpandToCompact = { mode = JobPopupMode.COMPACT }
                    )
                    JobPopupMode.COMPACT -> TopJobCompactBanner(
                        snapshot = snap,
                        elapsedMs = elapsedMs,
                        onShrinkToButton = { mode = JobPopupMode.BUTTON },
                        onExpandToFull = { mode = JobPopupMode.EXPANDED },
                        onDismiss = onDismissFinished
                    )
                    JobPopupMode.EXPANDED -> TopJobExpandedCard(
                        snapshot = snap,
                        elapsedMs = elapsedMs,
                        etaMs = etaMs,
                        onShrinkToCompact = { mode = JobPopupMode.COMPACT },
                        onShrinkToButton = { mode = JobPopupMode.BUTTON },
                        onCancel = onCancelCurrent,
                        onOpenModule = { mod ->
                            onOpenModule(mod)
                            mode = JobPopupMode.COMPACT
                        },
                        onOpenProgressCenter = {
                            onOpenProgressCenter()
                            mode = JobPopupMode.BUTTON
                        },
                        onDismiss = onDismissFinished
                    )
                }
            }
        }
    }
}

@Composable
private fun jobPhaseAccent(phase: JobPopupPhase): Color = when (phase) {
    JobPopupPhase.RUNNING -> MaterialTheme.colorScheme.primary
    JobPopupPhase.COMPLETED -> Color(0xFF22A06B)
    JobPopupPhase.FAILED -> MaterialTheme.colorScheme.error
    JobPopupPhase.CANCELLED -> Color(0xFFD9822B)
}

@Composable
private fun jobPhaseIcon(phase: JobPopupPhase): ImageVector = when (phase) {
    JobPopupPhase.RUNNING -> Icons.Default.HourglassTop
    JobPopupPhase.COMPLETED -> Icons.Default.CheckCircle
    JobPopupPhase.FAILED -> Icons.Default.ErrorOutline
    JobPopupPhase.CANCELLED -> Icons.Default.Cancel
}

@Composable
private fun TopJobButtonPill(
    snapshot: JobPopupSnapshot,
    onExpandToCompact: () -> Unit
) {
    val accent = jobPhaseAccent(snapshot.phase)
    val animatedProgress by animateFloatAsState(
        targetValue = (snapshot.progressFraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(220),
        label = "btn_job_progress"
    )
    val pctLabel = snapshot.progressFraction?.let { "${(it * 100).toInt()}%" }

    Surface(
        onClick = onExpandToCompact,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.58f)),
        shadowElevation = 6.dp,
        tonalElevation = 6.dp,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics {
                contentDescription = "Travail ${snapshot.title} ${pctLabel ?: snapshot.phase.label}. Appuyez pour agrandir."
            }
            .testTag("top_job_popup_button")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(26.dp)
            ) {
                if (snapshot.isRunning) {
                    if (snapshot.progressFraction != null) {
                        CircularProgressIndicator(
                            progress = { animatedProgress },
                            strokeWidth = 2.2.dp,
                            color = accent,
                            trackColor = accent.copy(alpha = 0.18f),
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier.size(26.dp)
                        )
                    } else {
                        CircularProgressIndicator(
                            strokeWidth = 2.2.dp,
                            color = accent,
                            trackColor = accent.copy(alpha = 0.18f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    AnimatedPulseDot(color = accent, size = 6.dp)
                } else {
                    Icon(
                        imageVector = jobPhaseIcon(snapshot.phase),
                        contentDescription = snapshot.phase.label,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = pctLabel ?: if (snapshot.isRunning) "…" else snapshot.phase.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Icon(
                imageVector = Icons.Default.OpenInFull,
                contentDescription = "Afficher le bandeau",
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun TopJobCompactBanner(
    snapshot: JobPopupSnapshot,
    elapsedMs: Long,
    onShrinkToButton: () -> Unit,
    onExpandToFull: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = jobPhaseAccent(snapshot.phase)
    val animatedProgress by animateFloatAsState(
        targetValue = (snapshot.progressFraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(260),
        label = "compact_job_progress"
    )
    val pctText = snapshot.progressFraction?.let { "${(it * 100).toInt()} %" }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        shadowElevation = 8.dp,
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .animateContentSize(spring(dampingRatio = 0.85f))
            .testTag("compact_smart_progress_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpandToFull)
                    .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
                    .testTag("top_job_popup_compact")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(30.dp)
                ) {
                    if (snapshot.isRunning) {
                        if (snapshot.progressFraction != null) {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                strokeWidth = 2.5.dp,
                                color = accent,
                                trackColor = accent.copy(alpha = 0.18f),
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier.size(30.dp)
                            )
                        } else {
                            CircularProgressIndicator(
                                strokeWidth = 2.5.dp,
                                color = accent,
                                trackColor = accent.copy(alpha = 0.18f),
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        AnimatedPulseDot(color = accent, size = 6.dp)
                    } else {
                        Icon(
                            imageVector = jobPhaseIcon(snapshot.phase),
                            contentDescription = snapshot.phase.label,
                            tint = accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.size(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = snapshot.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (snapshot.extraActiveCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = accent.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "+${snapshot.extraActiveCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "${snapshot.stage} · ${formatElapsedDuration(elapsedMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (pctText != null) {
                    Text(
                        text = pctText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                IconButton(
                    onClick = onExpandToFull,
                    modifier = Modifier.testTag("top_job_to_expanded")
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInFull,
                        contentDescription = "Agrandir le suivi",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (snapshot.isRunning) {
                    IconButton(
                        onClick = onShrinkToButton,
                        modifier = Modifier.testTag("top_job_to_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Réduire en petit bouton",
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("top_job_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fermer la notification",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (snapshot.isRunning) {
                if (snapshot.progressFraction != null) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                    )
                } else {
                    LinearProgressIndicator(
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(accent.copy(alpha = 0.72f))
                )
            }
        }
    }
}

@Composable
private fun TopJobExpandedCard(
    snapshot: JobPopupSnapshot,
    elapsedMs: Long,
    etaMs: Long?,
    onShrinkToCompact: () -> Unit,
    onShrinkToButton: () -> Unit,
    onCancel: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenProgressCenter: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = jobPhaseAccent(snapshot.phase)
    val animatedProgress by animateFloatAsState(
        targetValue = (snapshot.progressFraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(260),
        label = "expanded_job_progress"
    )
    val pctText = snapshot.progressFraction?.let { "${(it * 100).toInt()} %" } ?: "Indéterminé"

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.98f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.52f)),
        shadowElevation = 12.dp,
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .animateContentSize(spring(dampingRatio = 0.85f))
            .testTag("top_job_popup_expanded")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row: status icon, title, status pill, and mode switches
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (snapshot.isRunning) {
                            CircularProgressIndicator(
                                progress = { if (snapshot.progressFraction != null) animatedProgress else 0.7f },
                                strokeWidth = 2.4.dp,
                                color = accent,
                                trackColor = Color.Transparent,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier.size(32.dp)
                            )
                            AnimatedPulseDot(color = accent, size = 7.dp)
                        } else {
                            Icon(
                                imageVector = jobPhaseIcon(snapshot.phase),
                                contentDescription = snapshot.phase.label,
                                tint = accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.size(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = accent.copy(alpha = 0.14f),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Text(
                            text = snapshot.phase.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onShrinkToCompact,
                    modifier = Modifier.testTag("top_job_to_compact")
                ) {
                    Icon(
                        imageVector = Icons.Default.CloseFullscreen,
                        contentDescription = "Mode petit",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (snapshot.isRunning) {
                    IconButton(
                        onClick = onShrinkToButton,
                        modifier = Modifier.testTag("top_job_to_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Mode bouton",
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("top_job_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fermer",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Progress bar + numeric readout
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Progression",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = pctText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                }
                if (snapshot.isRunning && snapshot.progressFraction == null) {
                    LinearProgressIndicator(
                        color = accent,
                        trackColor = accent.copy(alpha = 0.16f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { if (snapshot.phase == JobPopupPhase.COMPLETED) 1f else animatedProgress },
                        color = accent,
                        trackColor = accent.copy(alpha = 0.16f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }

            // Full stage / status message (never truncated)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Étape actuelle",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = snapshot.stage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!snapshot.errorMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = snapshot.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // Structured metadata grid (Type, Temps écoulé, ETA, Fichier, Moteur)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                JobMetaChip(
                    icon = Icons.Default.Tune,
                    label = "Module",
                    value = snapshot.typeLabel,
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
                JobMetaChip(
                    icon = Icons.Default.Schedule,
                    label = "Écoulé",
                    value = formatElapsedDuration(elapsedMs),
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
                if (snapshot.isRunning) {
                    JobMetaChip(
                        icon = Icons.Default.HourglassTop,
                        label = "Restant",
                        value = etaMs?.let { "~${formatElapsedDuration(it)}" } ?: "Calcul…",
                        accent = accent,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (snapshot.fileLabel.isNotBlank() || snapshot.engineName.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (snapshot.fileLabel.isNotBlank()) {
                        JobMetaChip(
                            icon = Icons.Default.AudioFile,
                            label = "Fichier",
                            value = snapshot.fileLabel,
                            accent = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (snapshot.engineName.isNotBlank()) {
                        JobMetaChip(
                            icon = Icons.Default.Memory,
                            label = "Moteur",
                            value = snapshot.engineName,
                            accent = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (snapshot.extraActiveCount > 0) {
                Surface(
                    onClick = onOpenProgressCenter,
                    shape = RoundedCornerShape(10.dp),
                    color = accent.copy(alpha = 0.08f),
                    border = BorderStroke(0.75.dp, accent.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "+${snapshot.extraActiveCount} autre(s) tâche(s) en file",
                                style = MaterialTheme.typography.labelMedium,
                                color = accent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Voir tout",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Footer action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (snapshot.isRunning && snapshot.cancellable) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("cancel_job_button")
                    ) {
                        Text("Annuler", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }

                FilledTonalButton(
                    onClick = {
                        val mod = snapshot.targetModule
                        if (mod != null) onOpenModule(mod) else onOpenProgressCenter()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = if (snapshot.targetModule != null) "Ouvrir le module" else "Centre des tâches",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!snapshot.isRunning) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Fermer", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun JobMetaChip(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
