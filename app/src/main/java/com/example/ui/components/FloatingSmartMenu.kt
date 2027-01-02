package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.core.ai.AIProviderManager
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.intelligence.SmartIntelligenceOrchestrator
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ExportFormat
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.ui.ActiveJobState
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import com.example.ui.theme.UaoThemeId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Draggable global Floating Smart Menu for UAO System.
 * Features 4 tabs inside its expanded smart panel:
 * 1) Actif (live track artwork + transport controls + health score + 2x4 shortcuts + top Léa plan)
 * 2) IA (active AI provider status, 1-click AI Cleaning/Mastering/Analyze actions, all Léa workflows)
 * 3) Modules (all 26 UAO modules with search & category filter chips)
 * 4) Thèmes (14 WCAG AA studio themes instant switcher)
 */
@Composable
fun BoxWithConstraintsScope.FloatingSmartMenu(
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    activeJob: ActiveJobState,
    playback: PlaybackState,
    selectedTheme: UaoThemeId,
    floatingPlayerVisible: Boolean,
    onToggleFloatingPlayer: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenAutopilot: () -> Unit,
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit,
    onSelectTheme: (UaoThemeId) -> Unit,
    onCancelJob: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAiCenter: () -> Unit = {},
    onOpenLlmCenter: () -> Unit = {},
    onOpenOptions: () -> Unit = {},
    onTogglePause: () -> Unit = {},
    onPrev: () -> Unit = {},
    onNext: () -> Unit = {},
    onRunAnalyze: () -> Unit = {},
    onRunAutoClean: () -> Unit = {},
    onRunAutoMaster: () -> Unit = {},
    onOpenQuickAccess: () -> Unit = {},
    onOpenAiLauncher: () -> Unit = {},
    onOpenSmartPopup: () -> Unit = {},
    onQuickExport: (ExportFormat) -> Unit = {},
    onRunAutoHq: () -> Unit = {},
    onOpenSmartAction: () -> Unit = {},
    onOpenSmartProgress: () -> Unit = {},
    onTriggerVoice: () -> Unit = {},
    latestOutputTrack: AudioTrackItem? = null,
    onOpenLatestOutput: () -> Unit = {},
    pendingActionCount: Int = 0,
    liveFloatingButtonEnabled: Boolean = false,
    onToggleLiveFloatingButton: () -> Unit = {},
    onCreateWorkflowFromLive: () -> Unit = {}
) {
    val variedColors = LocalVariedIconColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val hw = remember { HardwareAdaptationEngine.detect(context) }

    var expanded by remember { mutableStateOf(false) }
    var menuTab by remember { mutableIntStateOf(0) } // 0 = Actif, 1 = IA, 2 = Modules, 3 = Thèmes
    var showQuickExportBar by remember { mutableStateOf(false) }
    var moduleQuery by remember { mutableStateOf("") }
    var moduleCategory by remember { mutableStateOf("Tous") }

    // Drag offsets relative to bottom-end anchor (negative = up/left)
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val maxDragLeftPx = with(density) { (maxWidth - 88.dp).toPx().coerceAtLeast(0f) }
    val maxDragUpPx = with(density) { (maxHeight - 240.dp).toPx().coerceAtLeast(0f) }

    val leaPlans = remember(activeTrack?.id, latestAnalysis?.analyzedAt, hw.availableRamMb) {
        LeaWorkflowEngine.proposeWorkflows(
            track = activeTrack,
            analysis = latestAnalysis,
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb
        )
    }
    val topLeaPlan = leaPlans.firstOrNull()
    val matchingAnalysis = remember(activeTrack?.id, latestAnalysis?.filePath, latestAnalysis?.sha256) {
        if (activeTrack == null) latestAnalysis
        else latestAnalysis?.takeIf {
            it.filePath == activeTrack.filePath || it.sha256.equals(activeTrack.sha256, ignoreCase = true)
        }
    }
    val healthScore = remember(matchingAnalysis) {
        matchingAnalysis?.let { SmartIntelligenceOrchestrator.score(it) }
    }
    val aiProviderStatus = remember(expanded, menuTab) {
        when {
            LocalLlmRuntimeEngine.isModelLoaded() -> {
                "GGUF chargé (${LocalLlmRuntimeEngine.getLoadedModelId() ?: "local"})"
            }
            runCatching {
                AIProviderManager.listProviders(context).any { it.enabled && AIProviderManager.isProviderReady(context, it) }
            }.getOrDefault(false) -> {
                "API externe active (texte métriques)"
            }
            else -> "UAO Smart Intelligence (100 % hors ligne)"
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(end = 14.dp, bottom = 92.dp),
        contentAlignment = Alignment.BottomEnd
    ) {
        // Expanded smart panel (dismissible scrimless floating card)
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + scaleIn(initialScale = 0.90f),
            exit = fadeOut() + scaleOut(targetScale = 0.90f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 66.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .widthIn(min = 304.dp, max = 376.dp)
                    .heightIn(max = 540.dp)
                    .border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                    .testTag("floating_smart_menu_panel")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                AnimatedAiSparkleIcon(
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    size = 18.dp
                                )
                            }
                            Column {
                                Text(
                                    "Menu intelligent UAO",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "RAM libre : ${hw.availableRamMb} Mo · ${ModuleType.entries.size} modules · ${UaoThemeId.entries.size} thèmes",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                expanded = false
                                onOpenQuickAccess()
                            },
                            modifier = Modifier.size(48.dp).testTag("floating_menu_open_quick_access")
                        ) {
                            AnimatedBoltIcon(
                                tint = MaterialTheme.colorScheme.primary,
                                size = 20.dp,
                                contentDescription = "Ouvrir Accès rapide"
                            )
                        }
                        IconButton(
                            onClick = { expanded = false },
                            modifier = Modifier.size(48.dp).testTag("floating_menu_close")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Fermer le menu flottant")
                        }
                    }

                    // 4-tab selector inside floating menu
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item {
                            FilterChip(
                                selected = menuTab == 0,
                                onClick = { menuTab = 0 },
                                label = { Text("Actif", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_tab_active")
                            )
                        }
                        item {
                            FilterChip(
                                selected = menuTab == 1,
                                onClick = { menuTab = 1 },
                                label = { Text("Actions IA", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_tab_ai")
                            )
                        }
                        item {
                            FilterChip(
                                selected = menuTab == 2,
                                onClick = { menuTab = 2 },
                                label = { Text("Modules (${ModuleType.entries.size})", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_tab_modules")
                            )
                        }
                        item {
                            FilterChip(
                                selected = menuTab == 3,
                                onClick = { menuTab = 3 },
                                label = { Text("Thèmes", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_menu_themes_toggle")
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (menuTab) {
                            0 -> {
                                // Active Job Status Card with direct jump to module
                                if (activeJob.running) {
                                    val jobModule = activeJob.resolvedModule()
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.fillMaxWidth().testTag("floating_menu_active_job_card")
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
                                                Text(
                                                    "TRAVAIL EN COURS · ${(activeJob.progress * 100).toInt()} %",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                                TextButton(
                                                    onClick = onCancelJob,
                                                    modifier = Modifier.heightIn(min = 48.dp)
                                                ) {
                                                    Text("Stop", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                            Text(
                                                activeJob.moduleTitle.ifBlank { "Traitement audio" },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                activeJob.stage.ifBlank { "Traitement en cours…" },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                            )
                                            LinearProgressIndicator(
                                                progress = { activeJob.progress.coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            if (jobModule != null) {
                                                Button(
                                                    onClick = {
                                                        expanded = false
                                                        onOpenModule(jobModule)
                                                    },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                        .testTag("floating_menu_open_job_module")
                                                ) {
                                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Ouvrir ${jobModule.title}")
                                                }
                                            }
                                        }
                                    }
                                }

                                // Live track card with artwork, telemetry & transport controls
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth().testTag("floating_menu_track_card")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            TrackArtworkImage(
                                                track = activeTrack,
                                                contentDescription = activeTrack?.displayName ?: "Pochette",
                                                modifier = Modifier.size(44.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                iconSize = 20.dp,
                                                targetSizePx = 128
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    activeTrack?.displayName ?: "Aucune piste active",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (activeTrack != null) {
                                                    Text(
                                                        buildString {
                                                            if (activeTrack.artist.isNotBlank()) append("${activeTrack.artist} · ")
                                                            append(activeTrack.format)
                                                            if (activeTrack.sampleRate > 0) append(" · ${activeTrack.sampleRate / 1000} kHz")
                                                            if (activeTrack.bitDepth > 0) append(" · ${activeTrack.bitDepth}b")
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                val lufs = matchingAnalysis?.lufsIntegrated ?: activeTrack?.lastLufs
                                                val tp = matchingAnalysis?.truePeakDbtp ?: activeTrack?.lastTruePeakDb
                                                val clips = matchingAnalysis?.clippingSamples
                                                Text(
                                                    if (lufs != null || tp != null) {
                                                        buildString {
                                                            append("LUFS ${lufs?.let { "%.1f".format(Locale.US, it) } ?: "—"}")
                                                            append(" · TP ${tp?.let { "%.1f".format(Locale.US, it) } ?: "—"} dB")
                                                            if (clips != null) append(" · Clip $clips")
                                                        }
                                                    } else "Non analysé — appuyez sur Analyse",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            if (healthScore != null) {
                                                val sc = healthScore.overallScore
                                                val scoreColor = when {
                                                    sc >= 85 -> NominalGreen
                                                    sc >= 65 -> PeakAmber
                                                    else -> MaterialTheme.colorScheme.error
                                                }
                                                Surface(
                                                    color = scoreColor.copy(alpha = 0.16f),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier.border(1.dp, scoreColor.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                                ) {
                                                    Text(
                                                        "$sc",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = scoreColor,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }

                                        if (playback.durationMs > 0) {
                                            val prog = (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
                                            LinearProgressIndicator(
                                                progress = { prog },
                                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                                            )
                                        }

                                        // Mini transport controls
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(
                                                onClick = onPrev,
                                                enabled = activeTrack != null,
                                                modifier = Modifier.size(48.dp).testTag("floating_menu_prev")
                                            ) {
                                                Icon(Icons.Default.SkipPrevious, contentDescription = "Piste précédente")
                                            }
                                            FilledIconButton(
                                                onClick = onTogglePause,
                                                enabled = activeTrack != null || playback.activePath != null,
                                                modifier = Modifier.size(48.dp).testTag("floating_menu_play_pause")
                                            ) {
                                                Icon(
                                                    imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                    contentDescription = if (playback.isPlaying) "Pause" else "Lecture"
                                                )
                                            }
                                            IconButton(
                                                onClick = onNext,
                                                enabled = activeTrack != null,
                                                modifier = Modifier.size(48.dp).testTag("floating_menu_next")
                                            ) {
                                                Icon(Icons.Default.SkipNext, contentDescription = "Piste suivante")
                                            }
                                            IconButton(
                                                onClick = { showQuickExportBar = !showQuickExportBar },
                                                enabled = activeTrack != null && !activeJob.running,
                                                modifier = Modifier.size(48.dp).testTag("floating_menu_bar_export")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.FileDownload,
                                                    contentDescription = "Export rapide",
                                                    tint = if (showQuickExportBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        AnimatedVisibility(visible = showQuickExportBar && activeTrack != null) {
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(
                                                    "EXPORT RAPIDE (${activeTrack?.displayName ?: ""})",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    items(listOf(ExportFormat.WAV_24, ExportFormat.FLAC, ExportFormat.MP3, ExportFormat.OPUS)) { fmt ->
                                                        AssistChip(
                                                            onClick = {
                                                                showQuickExportBar = false
                                                                expanded = false
                                                                onQuickExport(fmt)
                                                            },
                                                            enabled = !activeJob.running && fmt.supportedNatively,
                                                            label = { Text(fmt.label, style = MaterialTheme.typography.labelSmall) },
                                                            leadingIcon = { Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                                            modifier = Modifier.heightIn(min = 48.dp).testTag("floating_quick_export_${fmt.name.lowercase(Locale.ROOT)}")
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Distinct high-visibility Send Job (cone) button
                                val tokens = com.example.ui.theme.LocalUaoTokens.current
                                val sendBg = tokens.success
                                val sendFg = androidx.compose.ui.graphics.Color.White.let { white ->
                                    val lum = 0.2126f * sendBg.red + 0.7152f * sendBg.green + 0.0722f * sendBg.blue
                                    if (lum > 0.52f) MaterialTheme.colorScheme.onPrimary else white
                                }
                                Button(
                                    onClick = {
                                        expanded = false
                                        onOpenSmartAction()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = sendBg,
                                        contentColor = sendFg
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("floating_menu_send_job")
                                ) {
                                    AnimatedSendJobIcon(
                                        tint = sendFg,
                                        stripeColor = sendBg,
                                        size = 20.dp,
                                        active = pendingActionCount > 0 || activeJob.running
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (pendingActionCount > 0) {
                                            "Workflow ($pendingActionCount)"
                                        } else {
                                            "Workflow · Calculs & Envoi"
                                        },
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                // Direct Output shortcut (jump straight to the latest worked/exported track)
                                FilledTonalButton(
                                    onClick = {
                                        expanded = false
                                        onOpenLatestOutput()
                                    },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = if (latestOutputTrack != null) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        contentColor = if (latestOutputTrack != null) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("floating_menu_output")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AudioFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (latestOutputTrack != null) {
                                            "Output · ${latestOutputTrack.displayName}"
                                        } else {
                                            "Output (aucun morceau travaillé)"
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                // Direct Smart Shortcuts Grid (2x4)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Analytics,
                                        label = "Analyse",
                                        subtitle = "BS.1770 / FFT",
                                        onClick = { expanded = false; onOpenModule(ModuleType.ANALYZE) },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_analyze")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.CleaningServices,
                                        label = "Cleaning",
                                        subtitle = "Restauration IA",
                                        onClick = { expanded = false; onOpenModule(ModuleType.CLEANING) },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_clean")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Tune,
                                        label = "Master V9",
                                        subtitle = "EQ / Limiteur",
                                        onClick = { expanded = false; onOpenModule(ModuleType.MASTER) },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_master")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.Bolt,
                                        label = "Quick Actions",
                                        subtitle = "Module 26",
                                        onClick = { expanded = false; onOpenModule(ModuleType.QUICK_ACTIONS) },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_quick_actions")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = if (floatingPlayerVisible) Icons.Default.PictureInPictureAlt else Icons.Default.PlayCircle,
                                        label = if (floatingPlayerVisible) "Masquer lecteur" else "Lecteur flottant",
                                        subtitle = if (playback.isPlaying) "En lecture" else "Afficher / Masquer",
                                        highlighted = floatingPlayerVisible || playback.isPlaying,
                                        onClick = { onToggleFloatingPlayer(); expanded = false },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_toggle_player")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.RocketLaunch,
                                        label = "Autopilot",
                                        subtitle = "DIN / Auto",
                                        onClick = { expanded = false; onOpenAutopilot() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_autopilot")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.SettingsInputComponent,
                                        label = if (liveFloatingButtonEnabled) "Live carré ON" else "Live carré OFF",
                                        subtitle = if (liveFloatingButtonEnabled) "Affiché · IA active" else "Activer le carré",
                                        highlighted = liveFloatingButtonEnabled,
                                        onClick = { onToggleLiveFloatingButton(); expanded = false },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_toggle_live_square")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.AccountTree,
                                        label = "Workflow Live",
                                        subtitle = "Capturer réglages",
                                        onClick = { expanded = false; onCreateWorkflowFromLive() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_create_live_workflow")
                                    )
                                }
                                OutlinedButton(
                                    onClick = { expanded = false; onOpenModule(ModuleType.LIVE_CONSOLE) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("floating_menu_open_live_console")
                                ) {
                                    Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Ouvrir la Console LIVE & Réactions IA")
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Hub,
                                        label = "Centre IA",
                                        subtitle = "API / PrivateLM",
                                        onClick = { expanded = false; onOpenAiCenter() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_ai_center")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.Memory,
                                        label = "Centre LLM",
                                        subtitle = "GGUF / Config",
                                        onClick = { expanded = false; onOpenLlmCenter() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_llm_center")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.FileDownload,
                                        label = "Exporter",
                                        subtitle = "Module / Rapide",
                                        highlighted = showQuickExportBar,
                                        onClick = { expanded = false; onOpenModule(ModuleType.EXPORT) },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_export")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.HighQuality,
                                        label = "Auto HQ",
                                        subtitle = "Normes -14 LUFS",
                                        highlighted = activeTrack != null && !activeJob.running,
                                        onClick = { expanded = false; onRunAutoHq() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_auto_hq")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.PendingActions,
                                        label = "Actions",
                                        subtitle = "En attente",
                                        onClick = { expanded = false; onOpenSmartAction() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_smart_action")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.Mic,
                                        label = "Voix",
                                        subtitle = "STT / TTS",
                                        onClick = { expanded = false; onTriggerVoice() },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_voice")
                                    )
                                }
                                OutlinedButton(
                                    onClick = { expanded = false; onOpenSmartProgress() },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("floating_menu_smart_progress")
                                ) {
                                    Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Centre de progression des tâches")
                                }

                                // Léa Instant Workflow Suggestion
                                if (topLeaPlan != null) {
                                    LeaPlanCard(
                                        plan = topLeaPlan,
                                        tag = "floating_menu_apply_lea",
                                        onApply = {
                                            expanded = false
                                            onApplyLeaWorkflow(topLeaPlan)
                                        }
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        expanded = false
                                        onOpenSmartPopup()
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("floating_menu_smart_popup")
                                ) {
                                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Popup intelligent & confort audio")
                                }

                                OutlinedButton(
                                    onClick = {
                                        expanded = false
                                        onOpenOptions()
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("floating_menu_options")
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Réglages & Options UAO")
                                }
                            }

                            1 -> {
                                // Tab 1: Dedicated AI Hub
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "MOTEUR IA ACTIF",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                            Text(
                                                aiProviderStatus,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                                            )
                                        }
                                    }
                                }

                                Text(
                                    "ACTIONS IA EN 1 APPUI",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Analytics,
                                        label = "Analyser",
                                        subtitle = if (matchingAnalysis == null) "Non analysé" else "Score ${healthScore?.overallScore ?: "—"}",
                                        onClick = { expanded = false; onRunAnalyze() },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_run_analyze")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.CleaningServices,
                                        label = "Auto-Clean IA",
                                        subtitle = "Générer réglages",
                                        onClick = { expanded = false; onRunAutoClean() },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_auto_clean")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Tune,
                                        label = "Auto-Master",
                                        subtitle = "Plan V9 IA",
                                        onClick = { expanded = false; onRunAutoMaster() },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_auto_master")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.AutoMirrored.Filled.CompareArrows,
                                        label = "Comparer A/B",
                                        subtitle = "Contrôle qualité",
                                        onClick = { expanded = false; onOpenModule(ModuleType.COMPARE) },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_compare")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.AutoAwesome,
                                        label = "Léa Workflows",
                                        subtitle = "Studio IA",
                                        onClick = { expanded = false; onOpenModule(ModuleType.AI_CREATIVE) },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_lea")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.RocketLaunch,
                                        label = "Autopilot DIN",
                                        subtitle = "Chaîne complète",
                                        onClick = { expanded = false; onOpenAutopilot() },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_autopilot")
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartMenuTile(
                                        icon = Icons.Default.HighQuality,
                                        label = "Auto HQ",
                                        subtitle = "Clean + Master",
                                        highlighted = activeTrack != null && !activeJob.running,
                                        onClick = { expanded = false; onRunAutoHq() },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_auto_hq")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.FileDownload,
                                        label = "Export rapide",
                                        subtitle = "WAV 24-bit",
                                        onClick = { expanded = false; onQuickExport(ExportFormat.WAV_24) },
                                        modifier = Modifier.weight(1f).testTag("floating_ai_quick_export")
                                    )
                                }

                                if (leaPlans.isNotEmpty()) {
                                    Text(
                                        "WORKFLOWS LÉA PROPOSÉS (${leaPlans.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    leaPlans.take(4).forEachIndexed { idx, plan ->
                                        LeaPlanCard(
                                            plan = plan,
                                            tag = "floating_ai_lea_plan_$idx",
                                            onApply = {
                                                expanded = false
                                                onApplyLeaWorkflow(plan)
                                            }
                                        )
                                    }
                                }
                            }

                            2 -> {
                                // All 26 Modules searchable & categorized list
                                OutlinedTextField(
                                    value = moduleQuery,
                                    onValueChange = { moduleQuery = it },
                                    placeholder = { Text("Filtrer les 26 modules…") },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (moduleQuery.isNotEmpty()) {
                                            IconButton(
                                                onClick = { moduleQuery = "" },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("floating_menu_module_search")
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(listOf("Tous", "Audio", "IA", "Studio", "Outils")) { cat ->
                                        FilterChip(
                                            selected = moduleCategory == cat,
                                            onClick = { moduleCategory = cat },
                                            label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("floating_mod_cat_${cat.lowercase(Locale.ROOT)}")
                                        )
                                    }
                                }
                                val q = moduleQuery.trim().lowercase(Locale.ROOT)
                                val modules = remember(q, moduleCategory) {
                                    ModuleType.entries.filter { mod ->
                                        val catOk = moduleCategory == "Tous" || floatingModuleCategory(mod) == moduleCategory
                                        val qOk = q.isBlank() ||
                                            mod.title.lowercase(Locale.ROOT).contains(q) ||
                                            mod.subtitle.lowercase(Locale.ROOT).contains(q) ||
                                            mod.number.contains(q)
                                        catOk && qOk
                                    }
                                }
                                modules.forEach { mod ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                expanded = false
                                                onOpenModule(mod)
                                            }
                                            .testTag("floating_mod_${mod.id}")
                                    ) {
                                        val modColors = moduleAccentColors(mod, selectedTheme, variedColors)
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = modColors.container
                                            ) {
                                                Text(
                                                    text = mod.number,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = modColors.content,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                                )
                                            }
                                            Icon(
                                                imageVector = moduleMenuIcon(mod),
                                                contentDescription = null,
                                                tint = modColors.content,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = mod.title,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = mod.subtitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.Default.ChevronRight,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            else -> {
                                // Instant 14-Theme Switcher Tab
                                Text(
                                    "Thème actif : ${selectedTheme.label} (${UaoThemeId.entries.size} palettes)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                ThemeSwatchPicker(
                                    selectedTheme = selectedTheme,
                                    onSelectTheme = onSelectTheme,
                                    compact = true
                                )
                            }
                        }
                    }
                }
            }
        }

        // Draggable Floating Smart Bubble
        Surface(
            shape = CircleShape,
            color = if (activeJob.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 8.dp,
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(56.dp)
                .shadow(10.dp, CircleShape)
                .border(
                    width = if (activeJob.running) 2.dp else 1.dp,
                    color = if (activeJob.running) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                    shape = CircleShape
                )
                .pointerInput(maxDragLeftPx, maxDragUpPx) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x).coerceIn(-maxDragLeftPx, 0f)
                        offsetY = (offsetY + dragAmount.y).coerceIn(-maxDragUpPx, 0f)
                    }
                }
                .clickable { expanded = !expanded }
                .testTag("floating_smart_menu_bubble")
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (activeJob.running) {
                    CircularProgressIndicator(
                        progress = { activeJob.progress.coerceIn(0.05f, 1f) },
                        color = MaterialTheme.colorScheme.onPrimary,
                        trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f),
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(48.dp)
                    )
                    Text(
                        "${(activeJob.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else if (expanded) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Fermer le menu flottant",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp)
                    )
                } else {
                    AnimatedAiSparkleIcon(
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        size = 24.dp,
                        contentDescription = "Ouvrir le menu flottant intelligent"
                    )
                }
            }
        }
    }
}

@Composable
private fun LeaPlanCard(
    plan: LeaWorkflowPlan,
    tag: String,
    onApply: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "LÉA · ${plan.category.uppercase(Locale.ROOT)}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                "${plan.title} — ${plan.summary}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Button(
                onClick = onApply,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(tag)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Appliquer ce workflow")
            }
        }
    }
}

@Composable
private fun SmartMenuTile(
    icon: ImageVector,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun floatingModuleCategory(module: ModuleType): String = when (module) {
    ModuleType.ANALYZE, ModuleType.CLEANING, ModuleType.MASTER, ModuleType.ENHANCE, ModuleType.COMPARE -> "Audio"
    ModuleType.AI_CREATIVE, ModuleType.MODEL_MANAGER, ModuleType.QUICK_ACTIONS -> "IA"
    ModuleType.AUDIO_EDITOR, ModuleType.VOCAL_STUDIO, ModuleType.SAMPLE_STUDIO, ModuleType.FX_RACK, ModuleType.MIDI_STUDIO, ModuleType.LIVE_CONSOLE, ModuleType.VISUALIZER_STUDIO, ModuleType.COVER_STUDIO -> "Studio"
    else -> "Outils"
}

private fun moduleMenuIcon(module: ModuleType): ImageVector = when (module) {
    ModuleType.ANALYZE -> Icons.Default.Analytics
    ModuleType.CLEANING -> Icons.Default.CleaningServices
    ModuleType.MASTER -> Icons.Default.Tune
    ModuleType.ENHANCE -> Icons.Default.AutoFixHigh
    ModuleType.COMPARE -> Icons.AutoMirrored.Filled.CompareArrows
    ModuleType.METADATA -> Icons.AutoMirrored.Filled.Label
    ModuleType.FINGERPRINT -> Icons.Default.Fingerprint
    ModuleType.WATERMARK -> Icons.Default.VerifiedUser
    ModuleType.EXPORT -> Icons.Default.FileDownload
    ModuleType.BATCH -> Icons.AutoMirrored.Filled.PlaylistPlay
    ModuleType.PRESETS -> Icons.Default.Bookmarks
    ModuleType.REPORTS -> Icons.Default.History
    ModuleType.AUDIO_EDITOR -> Icons.Default.ContentCut
    ModuleType.VOCAL_STUDIO -> Icons.Default.Mic
    ModuleType.SAMPLE_STUDIO -> Icons.Default.GraphicEq
    ModuleType.FX_RACK -> Icons.Default.Equalizer
    ModuleType.AI_CREATIVE -> Icons.Default.Hub
    ModuleType.MODEL_MANAGER -> Icons.Default.Memory
    ModuleType.SOUNDCLOUD -> Icons.Default.Cloud
    ModuleType.HELP_ABOUT -> Icons.AutoMirrored.Filled.HelpOutline
    ModuleType.MIDI_STUDIO -> Icons.Default.Piano
    ModuleType.PROJECT_MANAGER -> Icons.Default.FolderSpecial
    ModuleType.LIVE_CONSOLE -> Icons.Default.SettingsInputComponent
    ModuleType.VISUALIZER_STUDIO -> Icons.AutoMirrored.Filled.ShowChart
    ModuleType.COVER_STUDIO -> Icons.Default.Image
    ModuleType.QUICK_ACTIONS -> Icons.Default.Bolt
}
