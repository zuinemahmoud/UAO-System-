package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.jobs.StudioJob
import com.example.core.jobs.StudioJobStatus
import com.example.core.models.ModuleType
import com.example.data.prefs.AppExperienceTier
import com.example.ui.ActiveJobState
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.delay

enum class StudioActionAnimatedKind {
    NONE,
    SPARKLE,
    BOLT,
    GEAR,
    MIC,
    OUTPUT,
    AUDIO_BARS
}

@Immutable
data class StudioModuleAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val highlighted: Boolean = false,
    val enabled: Boolean = true,
    val animatedKind: StudioActionAnimatedKind = StudioActionAnimatedKind.NONE,
    val collapseOnClick: Boolean = true,
    val contentDescription: String = label,
    val testTag: String? = null
)

class StudioHeaderActionsRegistry {
    var activeModuleTitle by mutableStateOf("")
        private set
    val actions = mutableStateListOf<StudioModuleAction>()

    fun register(moduleTitle: String, items: List<StudioModuleAction>) {
        activeModuleTitle = moduleTitle
        actions.clear()
        actions.addAll(items)
    }

    fun clear() {
        activeModuleTitle = ""
        actions.clear()
    }
}

val LocalStudioHeaderActionsRegistry = compositionLocalOf<StudioHeaderActionsRegistry?> { null }

/**
 * Registers module-specific header actions into [UnifiedTopCommandBar] while the composable is active,
 * preventing scattered icon clutter across individual module headers.
 */
@Composable
fun RegisterStudioModuleActions(
    moduleTitle: String,
    actions: List<StudioModuleAction>
) {
    val registry = LocalStudioHeaderActionsRegistry.current ?: return
    val actionStateKeys = actions.map { Triple(it.id, it.highlighted, it.enabled) }
    LaunchedEffect(registry, moduleTitle, actionStateKeys) {
        if (actions.isEmpty()) {
            registry.clear()
        } else {
            registry.register(moduleTitle, actions)
        }
    }
    DisposableEffect(registry) {
        onDispose { registry.clear() }
    }
}

data class TopProcessingGaugeState(
    val label: String,
    val valueText: String,
    val fraction: Float,
    val indeterminate: Boolean,
    val isRunning: Boolean,
    val phase: JobPopupPhase?
)

/**
 * Computes concise, truthful processing gauge metrics for the collapsed RAM/CPU-style top bar.
 */
fun computeTopProcessingGauge(
    snapshot: JobPopupSnapshot?,
    pendingActionCount: Int,
    hasLatestOutput: Boolean
): TopProcessingGaugeState = when {
    snapshot != null && snapshot.isRunning -> {
        val pct = snapshot.progressFraction
        TopProcessingGaugeState(
            label = snapshot.title.ifBlank { "TRAITEMENT" },
            valueText = pct?.let { "${(it * 100).toInt()} %" } ?: "Actif",
            fraction = (pct ?: 0.35f).coerceIn(0f, 1f),
            indeterminate = pct == null,
            isRunning = true,
            phase = JobPopupPhase.RUNNING
        )
    }
    snapshot != null -> TopProcessingGaugeState(
        label = snapshot.title.ifBlank { "TRAITEMENT" },
        valueText = when (snapshot.phase) {
            JobPopupPhase.COMPLETED -> "100 %"
            JobPopupPhase.FAILED -> "Échec"
            JobPopupPhase.CANCELLED -> "Annulé"
            JobPopupPhase.RUNNING -> "Actif"
        },
        fraction = if (snapshot.phase == JobPopupPhase.COMPLETED) 1f else (snapshot.progressFraction ?: 0.5f),
        indeterminate = false,
        isRunning = false,
        phase = snapshot.phase
    )
    pendingActionCount > 0 -> TopProcessingGaugeState(
        label = "TRAITEMENT",
        valueText = "$pendingActionCount file",
        fraction = 0.28f,
        indeterminate = false,
        isRunning = false,
        phase = null
    )
    hasLatestOutput -> TopProcessingGaugeState(
        label = "TRAITEMENT",
        valueText = "Rendu prêt",
        fraction = 1f,
        indeterminate = false,
        isRunning = false,
        phase = null
    )
    else -> TopProcessingGaugeState(
        label = "TRAITEMENT",
        valueText = "Prêt",
        fraction = 0f,
        indeterminate = false,
        isRunning = false,
        phase = null
    )
}

@Composable
fun UnifiedTopCommandBar(
    experienceTier: AppExperienceTier,
    onSelectExperienceTier: (AppExperienceTier) -> Unit,
    activeJob: ActiveJobState,
    studioJobs: List<StudioJob>,
    pendingActionCount: Int,
    hasLatestOutput: Boolean,
    latestOutputLabel: String?,
    dockedPlayerExpanded: Boolean,
    isPlaying: Boolean,
    voiceListening: Boolean,
    playbackHasError: Boolean,
    darkTheme: Boolean,
    variedIconColors: Boolean,
    moduleActions: List<StudioModuleAction>,
    activeModuleTitle: String,
    onOpenOutput: () -> Unit,
    onToggleDockedPlayer: () -> Unit,
    onTriggerVoice: () -> Unit,
    onToggleDarkTheme: () -> Unit,
    onOpenSmartPopup: () -> Unit,
    onOpenQuickAccess: () -> Unit,
    onOpenAiLauncher: () -> Unit,
    onOpenSettings: () -> Unit,
    onCancelActiveJob: () -> Unit,
    onCancelStudioJob: (String) -> Unit,
    onOpenProgressCenter: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var dismissedFinishedKey by remember { mutableStateOf<String?>(null) }
    var lastSeenRunningKey by remember { mutableStateOf<String?>(null) }
    var lastRunningSnapshot by remember { mutableStateOf<JobPopupSnapshot?>(null) }
    var finishedBanner by remember { mutableStateOf<JobPopupSnapshot?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val runningSnapshot = remember(activeJob, studioJobs) {
        mergeJobPopupSnapshot(activeJob, studioJobs, System.currentTimeMillis())
    }

    LaunchedEffect(
        runningSnapshot?.identityKey,
        runningSnapshot?.isRunning,
        studioJobs.firstOrNull()?.id,
        studioJobs.firstOrNull()?.status
    ) {
        if (runningSnapshot != null) {
            lastRunningSnapshot = runningSnapshot
            finishedBanner = null
            if (runningSnapshot.identityKey != lastSeenRunningKey) {
                lastSeenRunningKey = runningSnapshot.identityKey
            }
        } else {
            val prev = lastRunningSnapshot
            if (prev != null) {
                val matchingStudio = prev.studioJobId?.let { id -> studioJobs.firstOrNull { it.id == id } }
                    ?: studioJobs.firstOrNull { it.finishedAtMs != null && it.finishedAtMs >= prev.startedAtMs }
                val done = if (matchingStudio != null && !matchingStudio.isActive) {
                    val phase = when (matchingStudio.status) {
                        StudioJobStatus.COMPLETED -> JobPopupPhase.COMPLETED
                        StudioJobStatus.FAILED -> JobPopupPhase.FAILED
                        StudioJobStatus.CANCELLED -> JobPopupPhase.CANCELLED
                        else -> JobPopupPhase.RUNNING
                    }
                    JobPopupSnapshot(
                        id = matchingStudio.id,
                        title = matchingStudio.title.ifBlank { matchingStudio.type.label },
                        typeLabel = matchingStudio.type.label,
                        stage = matchingStudio.stepLabel.ifBlank { phase.label },
                        progressFraction = matchingStudio.progressFraction?.coerceIn(0f, 1f),
                        phase = phase,
                        startedAtMs = matchingStudio.startedAtMs,
                        finishedAtMs = matchingStudio.finishedAtMs,
                        fileLabel = matchingStudio.fileLabel,
                        engineName = matchingStudio.engineName,
                        errorMessage = matchingStudio.errorMessage,
                        cancellable = false,
                        studioJobId = matchingStudio.id
                    )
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
                }
                lastRunningSnapshot = null
            }
        }
    }

    LaunchedEffect(runningSnapshot != null) {
        while (runningSnapshot != null) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LaunchedEffect(finishedBanner?.identityKey, expanded) {
        val done = finishedBanner ?: return@LaunchedEffect
        if (expanded) return@LaunchedEffect
        delay(5000L)
        if (finishedBanner?.identityKey == done.identityKey && !expanded) {
            dismissedFinishedKey = done.identityKey
            finishedBanner = null
        }
    }

    val displayedJob = runningSnapshot ?: finishedBanner
    val gauge = remember(displayedJob, pendingActionCount, hasLatestOutput) {
        computeTopProcessingGauge(displayedJob, pendingActionCount, hasLatestOutput)
    }

    val tokens = LocalUaoTokens.current
    val accents = tokens.topBarAccents
    val primaryColor = MaterialTheme.colorScheme.primary
    fun resolveAccent(c: Color): Color = if (variedIconColors) c else primaryColor

    val gaugeColor by animateColorAsState(
        targetValue = when {
            gauge.phase == JobPopupPhase.FAILED || playbackHasError -> MaterialTheme.colorScheme.error
            gauge.phase == JobPopupPhase.CANCELLED -> PeakAmber
            gauge.phase == JobPopupPhase.COMPLETED -> NominalGreen
            gauge.isRunning -> resolveAccent(accents.workflow)
            pendingActionCount > 0 -> PeakAmber
            hasLatestOutput -> NominalGreen
            else -> primaryColor
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "unified_gauge_color"
    )

    val modeAccent = if (experienceTier == AppExperienceTier.SIMPLE) {
        resolveAccent(accents.aiLauncher)
    } else {
        primaryColor
    }
    val menuAccent = if (moduleActions.isNotEmpty() || voiceListening) {
        resolveAccent(accents.quickAccess)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val animatedGaugeFraction by animateFloatAsState(
        targetValue = gauge.fraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "unified_gauge_fraction"
    )
    val indeterminatePulse = if (gauge.indeterminate && animationsAllowed()) {
        val inf = rememberInfiniteTransition(label = "unified_indet_pulse")
        inf.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
            label = "unified_indet_frac"
        ).value
    } else {
        animatedGaugeFraction
    }

    val onCancelCurrent: () -> Unit = {
        val snap = displayedJob
        if (snap != null && snap.isRunning) {
            if (snap.studioJobId != null && !activeJob.running) {
                onCancelStudioJob(snap.studioJobId)
            } else {
                onCancelActiveJob()
            }
        }
    }
    val onDismissFinished: () -> Unit = {
        displayedJob?.let { dismissedFinishedKey = it.identityKey }
        finishedBanner = null
        lastRunningSnapshot = null
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("unified_top_command_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Slim RAM/CPU-matching collapsed header strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded }
                    .semantics {
                        contentDescription = "Barre de commandes et développement du traitement : " +
                            "${gauge.label} ${gauge.valueText}. Appuyez pour ${if (expanded) "réduire" else "ouvrir"} les outils."
                        stateDescription = if (expanded) "Développée" else "Réduite"
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("unified_top_command_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedPulseDot(
                    color = gaugeColor,
                    size = 7.dp,
                    active = gauge.isRunning || voiceListening || pendingActionCount > 0
                )

                // Pill 1: Active Experience Tier
                UnifiedMiniPill(
                    label = "MODE",
                    valueText = if (experienceTier == AppExperienceTier.SIMPLE) "Simple IA" else "Expert",
                    fraction = 1f,
                    accent = modeAccent,
                    leading = {
                        if (experienceTier == AppExperienceTier.SIMPLE) {
                            AnimatedAiSparkleIcon(tint = modeAccent, size = 13.dp, active = !expanded)
                        } else {
                            AnimatedStudioGearIcon(tint = modeAccent, size = 13.dp, active = !expanded)
                        }
                    },
                    modifier = Modifier.weight(0.92f)
                )

                // Pill 2: Live Processing Development + Gauge (Replaces TopJobPopupOverlay)
                UnifiedMiniPill(
                    label = gauge.label,
                    valueText = gauge.valueText,
                    fraction = if (gauge.indeterminate) indeterminatePulse else animatedGaugeFraction,
                    accent = gaugeColor,
                    showAlertDot = gauge.isRunning || gauge.phase == JobPopupPhase.FAILED || pendingActionCount > 0,
                    leading = {
                        when {
                            gauge.isRunning -> AnimatedProcessingIcon(
                                tint = gaugeColor,
                                size = 13.dp,
                                running = true
                            )
                            gauge.phase == JobPopupPhase.COMPLETED -> Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = NominalGreen,
                                modifier = Modifier.size(13.dp)
                            )
                            gauge.phase == JobPopupPhase.FAILED -> Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(13.dp)
                            )
                            hasLatestOutput -> AnimatedOutputBeaconIcon(
                                tint = gaugeColor,
                                size = 13.dp,
                                active = true
                            )
                        }
                    },
                    modifier = Modifier
                        .weight(1.55f)
                        .testTag("unified_top_progress_gauge")
                )

                // Pill 3: Unified Menu & Module Actions count
                val totalGroupedCount = 8 + moduleActions.size
                UnifiedMiniPill(
                    label = "OUTILS",
                    valueText = if (moduleActions.isNotEmpty()) "+${moduleActions.size} mod" else "$totalGroupedCount",
                    fraction = if (expanded) 1f else 0.35f,
                    accent = if (expanded) primaryColor else menuAccent,
                    showAlertDot = voiceListening || hasLatestOutput,
                    leading = {
                        if (voiceListening) {
                            AnimatedMicWaveIcon(tint = MaterialTheme.colorScheme.error, size = 13.dp, listening = true)
                        } else {
                            AnimatedBoltIcon(tint = if (expanded) primaryColor else menuAccent, size = 13.dp, active = expanded)
                        }
                    },
                    modifier = Modifier.weight(0.82f)
                )

                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Réduire la barre" else "Agrandir la barre",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Expandable Unified Studio Drawer
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("unified_top_command_drawer"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Live Traitement & Jauge complète
                    UnifiedJobDevelopmentCard(
                        snapshot = displayedJob,
                        nowMs = nowMs,
                        pendingActionCount = pendingActionCount,
                        accent = gaugeColor,
                        onCancel = onCancelCurrent,
                        onDismiss = onDismissFinished,
                        onOpenModule = { mod ->
                            expanded = false
                            onOpenModule(mod)
                        },
                        onOpenProgressCenter = {
                            expanded = false
                            onOpenProgressCenter()
                        }
                    )

                    // 2. BOUTONS PRINCIPAUX (clairement séparés des outils)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.32f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unified_top_primary_section")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "PRINCIPAUX · CONTRÔLE & MODE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.7.sp,
                                    color = primaryColor
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = primaryColor.copy(alpha = 0.12f)
                                ) {
                                    Text(
                                        text = if (experienceTier == AppExperienceTier.SIMPLE) "SIMPLE IA" else "EXPERT PRO",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        fontWeight = FontWeight.Bold,
                                        color = primaryColor,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            // Experience Tier Switcher (clear labeled pills)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val simpleSelected = experienceTier == AppExperienceTier.SIMPLE
                                UnifiedModeSelectChip(
                                    selected = simpleSelected,
                                    label = "Mode Simple · IA",
                                    accent = resolveAccent(accents.aiLauncher),
                                    onClick = {
                                        onSelectExperienceTier(AppExperienceTier.SIMPLE)
                                        expanded = false
                                    },
                                    icon = {
                                        AnimatedAiSparkleIcon(
                                            tint = if (simpleSelected) resolveAccent(accents.aiLauncher) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            size = 18.dp,
                                            active = simpleSelected
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("experience_tier_simple")
                                )
                                val expertSelected = experienceTier == AppExperienceTier.EXPERT
                                UnifiedModeSelectChip(
                                    selected = expertSelected,
                                    label = "Mode Expert · Studio",
                                    accent = primaryColor,
                                    onClick = {
                                        onSelectExperienceTier(AppExperienceTier.EXPERT)
                                        expanded = false
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Default.Tune,
                                            contentDescription = null,
                                            tint = if (expertSelected) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("experience_tier_expert")
                                )
                            }

                            // 4 Main Primary Actions
                            val outputColor = if (gauge.isRunning) resolveAccent(accents.workflow) else resolveAccent(accents.output)
                            val playerColor = resolveAccent(accents.floatingPlayer)
                            val voiceColor = if (voiceListening) MaterialTheme.colorScheme.error else resolveAccent(accents.voiceMic)
                            val themeColor = resolveAccent(accents.quickAccess)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UnifiedDrawerActionButton(
                                    label = if (hasLatestOutput && !latestOutputLabel.isNullOrBlank()) "Output · Prêt" else "Output · Rendus",
                                    accent = outputColor,
                                    highlighted = hasLatestOutput || gauge.isRunning,
                                    onClick = {
                                        expanded = false
                                        onOpenOutput()
                                    },
                                    icon = {
                                        AnimatedOutputBeaconIcon(
                                            tint = outputColor,
                                            size = 18.dp,
                                            active = hasLatestOutput || gauge.isRunning
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_output_button")
                                )
                                UnifiedDrawerActionButton(
                                    label = if (dockedPlayerExpanded) "Réduire lecteur" else "Déplier lecteur",
                                    accent = playerColor,
                                    highlighted = dockedPlayerExpanded || isPlaying,
                                    onClick = {
                                        expanded = false
                                        onToggleDockedPlayer()
                                    },
                                    icon = {
                                        if (isPlaying) {
                                            AnimatedAudioBarsIcon(isPlaying = true, tint = playerColor, barHeight = 14.dp)
                                        } else {
                                            Icon(Icons.Default.PictureInPictureAlt, contentDescription = null, tint = playerColor, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_toggle_floating_player_button")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UnifiedDrawerActionButton(
                                    label = if (voiceListening) "Écoute active…" else "Assistant Vocal",
                                    accent = voiceColor,
                                    highlighted = voiceListening,
                                    onClick = {
                                        expanded = false
                                        onTriggerVoice()
                                    },
                                    icon = {
                                        AnimatedMicWaveIcon(
                                            tint = voiceColor,
                                            size = 18.dp,
                                            listening = voiceListening
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_voice_mic_button")
                                )
                                UnifiedDrawerActionButton(
                                    label = if (darkTheme) "Passer en Clair" else "Passer en Sombre",
                                    accent = themeColor,
                                    highlighted = false,
                                    onClick = onToggleDarkTheme,
                                    icon = {
                                        Icon(
                                            imageVector = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                                            contentDescription = null,
                                            tint = themeColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_theme_toggle_button")
                                )
                            }
                        }
                    }

                    // 3. OUTILS & IA STUDIO (clairement regroupés à part)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unified_top_tools_section")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "OUTILS & IA STUDIO",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.7.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val popupColor = if (playbackHasError) MaterialTheme.colorScheme.error else resolveAccent(accents.smartPopup)
                            val quickColor = resolveAccent(accents.quickAccess)
                            val aiColor = resolveAccent(accents.aiLauncher)
                            val settingsColor = resolveAccent(accents.settings)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UnifiedDrawerActionButton(
                                    label = "Popup Confort",
                                    accent = popupColor,
                                    highlighted = playbackHasError,
                                    onClick = {
                                        expanded = false
                                        onOpenSmartPopup()
                                    },
                                    icon = {
                                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = popupColor, modifier = Modifier.size(18.dp))
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_smart_popup_button")
                                )
                                UnifiedDrawerActionButton(
                                    label = "Accès Rapide",
                                    accent = quickColor,
                                    highlighted = false,
                                    onClick = {
                                        expanded = false
                                        onOpenQuickAccess()
                                    },
                                    icon = {
                                        AnimatedBoltIcon(tint = quickColor, size = 18.dp)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_quick_access_button")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UnifiedDrawerActionButton(
                                    label = "Lanceur IA UAO",
                                    accent = aiColor,
                                    highlighted = false,
                                    onClick = {
                                        expanded = false
                                        onOpenAiLauncher()
                                    },
                                    icon = {
                                        AnimatedAiSparkleIcon(tint = aiColor, size = 18.dp)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_ai_launcher_button")
                                )
                                UnifiedDrawerActionButton(
                                    label = "Réglages",
                                    accent = settingsColor,
                                    highlighted = false,
                                    onClick = {
                                        expanded = false
                                        onOpenSettings()
                                    },
                                    icon = {
                                        AnimatedStudioGearIcon(tint = settingsColor, size = 18.dp, active = true)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("top_settings_button")
                                )
                            }
                        }
                    }

                    // 4. ACTIONS DU MODULE ACTIF (regroupées ici au lieu d'être éparpillées dans les en-têtes)
                    if (moduleActions.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.9.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("unified_top_module_actions_section")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (activeModuleTitle.isNotBlank()) {
                                        "ACTIONS · ${activeModuleTitle.uppercase()}"
                                    } else {
                                        "ACTIONS DU MODULE ACTIF"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.7.sp,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                moduleActions.chunked(2).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowItems.forEach { act ->
                                            val actAccent = if (act.highlighted) primaryColor else MaterialTheme.colorScheme.secondary
                                            UnifiedDrawerActionButton(
                                                label = act.label,
                                                accent = actAccent,
                                                highlighted = act.highlighted,
                                                enabled = act.enabled,
                                                onClick = {
                                                    if (act.collapseOnClick) expanded = false
                                                    act.onClick()
                                                },
                                                icon = {
                                                    ModuleActionAnimatedIcon(action = act, tint = actAccent)
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .let { m -> if (act.testTag != null) m.testTag(act.testTag) else m }
                                            )
                                        }
                                        if (rowItems.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                thickness = 0.75.dp
            )
        }
    }
}

@Composable
private fun ModuleActionAnimatedIcon(
    action: StudioModuleAction,
    tint: Color
) {
    val effectiveTint = if (action.enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    when (action.animatedKind) {
        StudioActionAnimatedKind.SPARKLE -> AnimatedAiSparkleIcon(tint = effectiveTint, size = 18.dp, active = action.enabled)
        StudioActionAnimatedKind.BOLT -> AnimatedBoltIcon(tint = effectiveTint, size = 18.dp, active = action.enabled)
        StudioActionAnimatedKind.GEAR -> AnimatedStudioGearIcon(tint = effectiveTint, size = 18.dp, active = action.enabled)
        StudioActionAnimatedKind.MIC -> AnimatedMicWaveIcon(tint = effectiveTint, size = 18.dp, listening = action.highlighted)
        StudioActionAnimatedKind.OUTPUT -> AnimatedOutputBeaconIcon(tint = effectiveTint, size = 18.dp, active = action.highlighted)
        StudioActionAnimatedKind.AUDIO_BARS -> AnimatedAudioBarsIcon(isPlaying = action.highlighted, tint = effectiveTint, barHeight = 14.dp)
        StudioActionAnimatedKind.NONE -> Icon(
            imageVector = action.icon,
            contentDescription = action.contentDescription,
            tint = effectiveTint,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun UnifiedMiniPill(
    label: String,
    valueText: String,
    fraction: Float,
    accent: Color,
    showAlertDot: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val barFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "mini_pill_$label"
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(0.75.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                if (leading != null) leading()
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (showAlertDot) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(barFraction)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
        }
    }
}

@Composable
private fun UnifiedJobDevelopmentCard(
    snapshot: JobPopupSnapshot?,
    nowMs: Long,
    pendingActionCount: Int,
    accent: Color,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenProgressCenter: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = if (snapshot != null) 0.48f else 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("unified_top_job_details_card")
    ) {
        if (snapshot == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AnimatedGraphicEqOrReadyIcon(accent = accent)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "DÉVELOPPEMENT DU TRAITEMENT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                    Text(
                        text = if (pendingActionCount > 0) {
                            "$pendingActionCount action(s) prête(s) dans Workflow"
                        } else {
                            "Aucun traitement actif — Studio prêt"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = onOpenProgressCenter,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Tâches", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
            }
            return@Surface
        }

        val elapsedMs = ((snapshot.finishedAtMs ?: nowMs) - snapshot.startedAtMs).coerceAtLeast(0L)
        val etaMs = if (snapshot.isRunning) estimateRemainingMs(elapsedMs, snapshot.progressFraction) else null
        val animatedProgress by animateFloatAsState(
            targetValue = (snapshot.progressFraction ?: 0f).coerceIn(0f, 1f),
            animationSpec = tween(260),
            label = "unified_expanded_progress"
        )
        val pctText = when {
            snapshot.phase == JobPopupPhase.COMPLETED -> "100 %"
            snapshot.progressFraction != null -> "${(snapshot.progressFraction * 100).toInt()} %"
            else -> "En cours…"
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (snapshot.isRunning) {
                    AnimatedProcessingIcon(tint = accent, size = 20.dp, running = true)
                } else {
                    Icon(
                        imageVector = when (snapshot.phase) {
                            JobPopupPhase.COMPLETED -> Icons.Default.CheckCircle
                            JobPopupPhase.FAILED -> Icons.Default.ErrorOutline
                            else -> Icons.Default.Cancel
                        },
                        contentDescription = snapshot.phase.label,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = snapshot.stage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = pctText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Écoulé : ${formatElapsedDuration(elapsedMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (etaMs != null) {
                    Text(
                        text = "· Restant : ~${formatElapsedDuration(etaMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (snapshot.fileLabel.isNotBlank()) {
                    Text(
                        text = "· ${snapshot.fileLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!snapshot.errorMessage.isNullOrBlank()) {
                Text(
                    text = snapshot.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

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
                        Text("Annuler", style = MaterialTheme.typography.labelMedium)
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
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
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
private fun AnimatedGraphicEqOrReadyIcon(accent: Color) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.14f),
        modifier = Modifier.size(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.GraphicEq,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun UnifiedModeSelectChip(
    selected: Boolean,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = if (selected) 1.25.dp else 0.75.dp,
            color = if (selected) accent.copy(alpha = 0.75f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics { stateDescription = if (selected) "Sélectionné" else "Non sélectionné" }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UnifiedDrawerActionButton(
    label: String,
    accent: Color,
    highlighted: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(
            width = if (highlighted) 1.15.dp else 0.8.dp,
            color = if (!enabled) {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            } else if (highlighted) {
                accent.copy(alpha = 0.72f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
            }
        ),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            accent.copy(alpha = if (highlighted) 0.18f else 0.08f),
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                    )
                )
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
