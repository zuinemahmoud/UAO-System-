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
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.ui.ActiveJobState
import com.example.ui.theme.UaoThemeId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Draggable global Floating Smart Menu for UAO System.
 * Features 3 tabs inside its expanded smart panel:
 * 1) Actif & Léa (running jobs + jump, track telemetry, Quick Actions, Centre IA/LLM, Options, Léa 1-click workflow)
 * 2) Modules (all 26 UAO modules with instant filter & 48.dp rows)
 * 3) Thèmes (14 WCAG AA studio themes instant switcher)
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
    activeModule: ModuleType? = null,
    onOpenReports: () -> Unit = { onOpenModule(ModuleType.REPORTS) }
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hw = remember { HardwareAdaptationEngine.detect(context) }

    var expanded by remember { mutableStateOf(false) }
    var menuTab by remember { mutableIntStateOf(3) } // 3 = IA (Command Center), 0 = Actif & Léa, 1 = Modules, 2 = Thèmes
    var moduleQuery by remember { mutableStateOf("") }

    // Drag offsets relative to bottom-end anchor (negative = up/left)
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val maxDragLeftPx = with(density) { (maxWidth - 88.dp).toPx().coerceAtLeast(0f) }
    val maxDragUpPx = with(density) { (maxHeight - 240.dp).toPx().coerceAtLeast(0f) }

    val topLeaPlan = remember(activeTrack?.id, latestAnalysis?.analyzedAt, hw.availableRamMb) {
        LeaWorkflowEngine.proposeWorkflows(
            track = activeTrack,
            analysis = latestAnalysis,
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb
        ).firstOrNull()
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
                    .widthIn(min = 300.dp, max = 368.dp)
                    .heightIn(max = 500.dp)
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column {
                                Text(
                                    "Centre IA & Menu UAO",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "RAM libre : ${hw.availableRamMb} Mo · ${ModuleType.entries.size} modules · ${UaoThemeId.entries.size} thèmes",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = { expanded = false },
                            modifier = Modifier.size(48.dp).testTag("floating_menu_close")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Fermer le menu flottant")
                        }
                    }

                    // 4-tab selector inside unified AI Command Center & Floating Menu
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = menuTab == 3,
                            onClick = { menuTab = 3 },
                            label = { Text("IA", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            modifier = Modifier.weight(0.75f).heightIn(min = 48.dp).testTag("floating_tab_ai")
                        )
                        FilterChip(
                            selected = menuTab == 0,
                            onClick = { menuTab = 0 },
                            label = { Text("Actif & Léa", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            modifier = Modifier.weight(1.1f).heightIn(min = 48.dp).testTag("floating_tab_active")
                        )
                        FilterChip(
                            selected = menuTab == 1,
                            onClick = { menuTab = 1 },
                            label = { Text("Modules", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            modifier = Modifier.weight(0.95f).heightIn(min = 48.dp).testTag("floating_tab_modules")
                        )
                        FilterChip(
                            selected = menuTab == 2,
                            onClick = { menuTab = 2 },
                            label = { Text("Thèmes", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            modifier = Modifier.weight(0.9f).heightIn(min = 48.dp).testTag("floating_menu_themes_toggle")
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (menuTab) {
                            3 -> {
                                UnifiedAiCommandCenterTab(
                                    activeModule = activeModule,
                                    activeTrack = activeTrack,
                                    latestAnalysis = latestAnalysis,
                                    activeJob = activeJob,
                                    onOpenModule = onOpenModule,
                                    onOpenAutopilot = onOpenAutopilot,
                                    onOpenReports = onOpenReports,
                                    onOpenAiCenter = onOpenAiCenter,
                                    onOpenLlmCenter = onOpenLlmCenter,
                                    onSwitchToJobsTab = { menuTab = 0 },
                                    onCollapseMenu = { expanded = false }
                                )
                            }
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
                                                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Ouvrir ${jobModule.title}")
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    // Track live info pill when idle
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.MusicNote,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    activeTrack?.displayName ?: "Aucune piste active",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                val lufs = latestAnalysis?.lufsIntegrated ?: activeTrack?.lastLufs
                                                val tp = latestAnalysis?.truePeakDbtp ?: activeTrack?.lastTruePeakDb
                                                Text(
                                                    if (lufs != null || tp != null) {
                                                        "LUFS: ${lufs?.let { "%.1f".format(Locale.US, it) } ?: "—"} · Peak: ${tp?.let { "%.1f".format(Locale.US, it) } ?: "—"} dB"
                                                    } else {
                                                        "Aucun travail en cours · Prêt"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }

                                // Direct Smart Shortcuts Grid (2x3)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Bolt,
                                        label = "Quick Actions",
                                        subtitle = "Module 26",
                                        onClick = {
                                            expanded = false
                                            onOpenModule(ModuleType.QUICK_ACTIONS)
                                        },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_quick_actions")
                                    )
                                    SmartMenuTile(
                                        icon = if (floatingPlayerVisible) Icons.Default.PictureInPictureAlt else Icons.Default.PlayCircle,
                                        label = if (floatingPlayerVisible) "Masquer lecteur" else "Lecteur flottant",
                                        subtitle = if (playback.isPlaying) "En lecture" else "Audio réel",
                                        highlighted = floatingPlayerVisible || playback.isPlaying,
                                        onClick = {
                                            onToggleFloatingPlayer()
                                            expanded = false
                                        },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_toggle_player")
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SmartMenuTile(
                                        icon = Icons.Default.Hub,
                                        label = "Centre IA",
                                        subtitle = "API / PrivateLM",
                                        onClick = {
                                            expanded = false
                                            onOpenAiCenter()
                                        },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_ai_center")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.Memory,
                                        label = "Centre LLM",
                                        subtitle = "GGUF / Config",
                                        onClick = {
                                            expanded = false
                                            onOpenLlmCenter()
                                        },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_llm_center")
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SmartMenuTile(
                                        icon = Icons.Default.AutoAwesome,
                                        label = "Léa Workflows",
                                        subtitle = "Calculs DSP",
                                        onClick = {
                                            expanded = false
                                            onOpenModule(ModuleType.AI_CREATIVE)
                                        },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_lea")
                                    )
                                    SmartMenuTile(
                                        icon = Icons.Default.RocketLaunch,
                                        label = "Autopilot",
                                        subtitle = "DIN / Auto",
                                        onClick = {
                                            expanded = false
                                            onOpenAutopilot()
                                        },
                                        modifier = Modifier.weight(1f).testTag("floating_menu_autopilot")
                                    )
                                }

                                // Léa Instant Workflow Suggestion
                                if (topLeaPlan != null) {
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
                                                "SUGGESTION LÉA · ${topLeaPlan.category.uppercase(Locale.ROOT)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                            Text(
                                                "${topLeaPlan.title} — ${topLeaPlan.summary}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Button(
                                                onClick = {
                                                    expanded = false
                                                    onApplyLeaWorkflow(topLeaPlan)
                                                },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("floating_menu_apply_lea")
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Appliquer ce workflow")
                                            }
                                        }
                                    }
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
                                    Text("Options complètes UAO")
                                }
                            }

                            1 -> {
                                // All 26 Modules searchable list directly inside Floating Menu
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
                                val q = moduleQuery.trim().lowercase(Locale.ROOT)
                                val modules = remember(q) {
                                    if (q.isBlank()) ModuleType.entries
                                    else ModuleType.entries.filter {
                                        it.title.lowercase(Locale.ROOT).contains(q) ||
                                            it.subtitle.lowercase(Locale.ROOT).contains(q) ||
                                            it.number.contains(q)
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
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer
                                            ) {
                                                Text(
                                                    text = mod.number,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                                )
                                            }
                                            Icon(
                                                imageVector = moduleMenuIcon(mod),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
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
                } else {
                    Icon(
                        imageVector = if (expanded) Icons.Default.Close else Icons.Default.AutoAwesome,
                        contentDescription = if (expanded) "Fermer le menu flottant" else "Ouvrir le menu flottant intelligent",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp)
                    )
                }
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
                maxLines = 1
            )
        }
    }
}

private fun moduleMenuIcon(module: ModuleType): ImageVector = when (module) {
    ModuleType.ANALYZE -> Icons.Default.Analytics
    ModuleType.CLEANING -> Icons.Default.CleaningServices
    ModuleType.MASTER -> Icons.Default.Tune
    ModuleType.ENHANCE -> Icons.Default.AutoFixHigh
    ModuleType.COMPARE -> Icons.Default.CompareArrows
    ModuleType.METADATA -> Icons.Default.Label
    ModuleType.FINGERPRINT -> Icons.Default.Fingerprint
    ModuleType.WATERMARK -> Icons.Default.VerifiedUser
    ModuleType.EXPORT -> Icons.Default.FileDownload
    ModuleType.BATCH -> Icons.Default.PlaylistPlay
    ModuleType.PRESETS -> Icons.Default.Bookmarks
    ModuleType.REPORTS -> Icons.Default.History
    ModuleType.AUDIO_EDITOR -> Icons.Default.ContentCut
    ModuleType.VOCAL_STUDIO -> Icons.Default.Mic
    ModuleType.SAMPLE_STUDIO -> Icons.Default.GraphicEq
    ModuleType.FX_RACK -> Icons.Default.Equalizer
    ModuleType.AI_CREATIVE -> Icons.Default.Hub
    ModuleType.MODEL_MANAGER -> Icons.Default.Memory
    ModuleType.SOUNDCLOUD -> Icons.Default.Cloud
    ModuleType.HELP_ABOUT -> Icons.Default.HelpOutline
    ModuleType.MIDI_STUDIO -> Icons.Default.Piano
    ModuleType.PROJECT_MANAGER -> Icons.Default.FolderSpecial
    ModuleType.LIVE_CONSOLE -> Icons.Default.SettingsInputComponent
    ModuleType.VISUALIZER_STUDIO -> Icons.Default.ShowChart
    ModuleType.COVER_STUDIO -> Icons.Default.Image
    ModuleType.QUICK_ACTIONS -> Icons.Default.Bolt
}
