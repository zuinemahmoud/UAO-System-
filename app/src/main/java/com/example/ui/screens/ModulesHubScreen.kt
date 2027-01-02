package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.library.QuickActionsCenter
import com.example.core.library.WorkspaceTarget
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.AnimatedAiSparkleIcon
import com.example.ui.components.AnimatedBoltIcon
import com.example.ui.components.LocalActiveThemeId
import com.example.ui.components.LocalVariedIconColors
import com.example.ui.components.StudioActionAnimatedKind
import com.example.ui.components.StudioModuleAction
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.moduleAccentColors

@Composable
fun ModulesHubScreen(
    activeTrack: AudioTrackItem?,
    onOpenModule: (ModuleType) -> Unit,
    onChangeTrack: () -> Unit,
    onOpenAutopilot: () -> Unit = {},
    onOpenOptions: () -> Unit = {},
    onOpenQuickAccess: () -> Unit = {},
    onOpenAiLauncher: () -> Unit = {}
) {
    val context = LocalContext.current
    val activeTheme = LocalActiveThemeId.current
    val variedColors = LocalVariedIconColors.current
    val studioQuickActions = remember(activeTrack?.id) {
        QuickActionsCenter.loadWorkspaceActions(context, WorkspaceTarget.STUDIO)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "Studio & DSP Tools",
            subtitle = "26 MODULAR ENGINES · OFFLINE-FIRST & NON-DESTRUCTIVE",
            moduleActions = listOf(
                StudioModuleAction(
                    id = "studio_quick_access",
                    label = "Accès rapide",
                    icon = Icons.Default.Bolt,
                    onClick = onOpenQuickAccess,
                    animatedKind = StudioActionAnimatedKind.BOLT,
                    testTag = "studio_open_quick_access_button"
                ),
                StudioModuleAction(
                    id = "studio_ai_launcher",
                    label = "Lanceur IA",
                    icon = Icons.Default.AutoAwesome,
                    onClick = onOpenAiLauncher,
                    animatedKind = StudioActionAnimatedKind.SPARKLE,
                    testTag = "studio_open_ai_launcher_button"
                ),
                StudioModuleAction(
                    id = "studio_options",
                    label = "Options unifiées",
                    icon = Icons.Default.Tune,
                    onClick = onOpenOptions,
                    animatedKind = StudioActionAnimatedKind.GEAR,
                    testTag = "studio_open_options_button"
                )
            )
        )

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxHeight().widthIn(max = 920.dp).fillMaxWidth()
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ActiveTrackBanner(
                    track = activeTrack,
                    onChangeTrack = onChangeTrack,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                        .clickable { onOpenAutopilot() }
                        .semantics { contentDescription = "Ouvrir UAO Intelligent Auto" }
                        .testTag("hub_autopilot_card")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AnimatedAiSparkleIcon(
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            size = 22.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("UAO Intelligent Auto · Smart Companion", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Measure -> Decide -> Act -> Guardian Verify -> DIN Report", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f))
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            if (studioQuickActions.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "ACTIONS RAPIDES STUDIO (PERSONNALISÉES)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            TextButton(
                                onClick = onOpenOptions,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Configurer", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(studioQuickActions.take(10), key = { it.spec.id }) { itemAction ->
                                AssistChip(
                                    onClick = {
                                        QuickActionsCenter.recordUsage(context, itemAction.spec, activeTrack?.displayName ?: "Studio")
                                        onOpenModule(itemAction.spec.targetModule)
                                    },
                                    enabled = itemAction.hardwareCompatible,
                                    leadingIcon = {
                                        Icon(
                                            if (itemAction.isFavorite) Icons.Default.Star else Icons.Default.Bolt,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = { Text("${itemAction.spec.title} · ${itemAction.capabilityLabel}", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("studio_quick_${itemAction.spec.id}")
                                )
                            }
                        }
                    }
                }
            }
            items(ModuleType.entries, key = { it.id }) { module ->
                val iconColors = moduleAccentColors(module, activeTheme, variedColors)
                ModuleRackCard(
                    module = module,
                    iconColors = iconColors,
                    onClick = { onOpenModule(module) }
                )
            }
        }
        }
    }
}

@Composable
private fun ModuleRackCard(
    module: ModuleType,
    iconColors: com.example.ui.components.ModuleIconColors,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 132.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("module_card_${module.id}"),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iconColors.container)
                        .border(1.dp, iconColors.border, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = moduleIcon(module),
                        contentDescription = null,
                        tint = iconColors.content,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Text(
                    text = module.number,
                    style = MaterialTheme.typography.labelMedium,
                    color = iconColors.content,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(10.dp))
            Column {
                Text(
                    text = module.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = module.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (module.optionalToolNote != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = module.optionalToolNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun moduleIcon(module: ModuleType): ImageVector = when (module) {
    ModuleType.ANALYZE -> Icons.Default.Analytics
    ModuleType.CLEANING -> Icons.Default.CleaningServices
    ModuleType.MASTER -> Icons.Default.Tune
    ModuleType.ENHANCE -> Icons.Default.AutoFixHigh
    ModuleType.COMPARE -> Icons.AutoMirrored.Filled.CompareArrows
    ModuleType.METADATA -> Icons.AutoMirrored.Filled.Label
    ModuleType.FINGERPRINT -> Icons.Default.Fingerprint
    ModuleType.WATERMARK -> Icons.Default.VerifiedUser
    ModuleType.EXPORT -> Icons.Default.Transform
    ModuleType.BATCH -> Icons.AutoMirrored.Filled.PlaylistPlay
    ModuleType.PRESETS -> Icons.Default.Bookmarks
    ModuleType.REPORTS -> Icons.Default.History
    ModuleType.AUDIO_EDITOR -> Icons.Default.ContentCut
    ModuleType.VOCAL_STUDIO -> Icons.Default.Mic
    ModuleType.SAMPLE_STUDIO -> Icons.Default.GraphicEq
    ModuleType.FX_RACK -> Icons.Default.Equalizer
    ModuleType.AI_CREATIVE -> Icons.Default.AutoAwesome
    ModuleType.MODEL_MANAGER -> Icons.Default.Memory
    ModuleType.SOUNDCLOUD -> Icons.Default.CloudQueue
    ModuleType.HELP_ABOUT -> Icons.AutoMirrored.Filled.MenuBook
    ModuleType.MIDI_STUDIO -> Icons.Default.Piano
    ModuleType.PROJECT_MANAGER -> Icons.Default.FolderOpen
    ModuleType.LIVE_CONSOLE -> Icons.Default.SettingsInputComponent
    ModuleType.VISUALIZER_STUDIO -> Icons.AutoMirrored.Filled.ShowChart
    ModuleType.COVER_STUDIO -> Icons.Default.Image
    ModuleType.QUICK_ACTIONS -> Icons.Default.Bolt
}
