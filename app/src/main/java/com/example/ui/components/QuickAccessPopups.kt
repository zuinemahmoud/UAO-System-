package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.ai.AIProviderManager
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.intelligence.SmartIntelligenceOrchestrator
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import com.example.ui.theme.UaoThemeId
import java.util.Locale

/**
 * Global Quick Access & Quick Actions pop-up dialog.
 * Gives 1-tap access to core studio actions, transport, instant monochrome/theme switch,
 * icon style toggles, and contextual tips grounded in real track/analysis state.
 */
@Composable
fun QuickAccessHubDialog(
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    playback: PlaybackState,
    selectedTheme: UaoThemeId,
    animatedIconsEnabled: Boolean,
    variedIconColors: Boolean,
    onDismiss: () -> Unit,
    onTogglePause: () -> Unit,
    onOpenFullscreenPlayer: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onRunAnalyze: () -> Unit,
    onRunAutoClean: () -> Unit,
    onRunAutoMaster: () -> Unit,
    onOpenAutopilot: () -> Unit,
    onOpenAiLauncher: () -> Unit,
    onOpenOptions: () -> Unit,
    onSelectTheme: (UaoThemeId) -> Unit,
    onSetAnimatedIcons: (Boolean) -> Unit,
    onSetVariedIconColors: (Boolean) -> Unit,
    uiFontScale: Float = 1.0f,
    onSetUiFontScale: (Float) -> Unit = {}
) {
    val context = LocalContext.current
    var aiGlobalCfg by remember { mutableStateOf(AIProviderManager.getGlobalConfig(context)) }
    val matchingAnalysis = remember(activeTrack?.id, latestAnalysis?.filePath, latestAnalysis?.sha256) {
        if (activeTrack == null) latestAnalysis
        else latestAnalysis?.takeIf {
            it.filePath == activeTrack.filePath || it.sha256.equals(activeTrack.sha256, ignoreCase = true)
        }
    }
    val tipText = remember(activeTrack?.id, matchingAnalysis) {
        when {
            activeTrack == null -> "Importez un fichier audio dans la Bibliothèque pour activer l'analyse BS.1770, le nettoyage et le mastering."
            matchingAnalysis == null -> "Lancez « Analyser » pour obtenir un diagnostic réel (LUFS, True Peak, clipping, silences) et débloquer les presets IA."
            matchingAnalysis.clippingSamples > 0 -> "Clipping détecté (${matchingAnalysis.clippingSamples} échantillons) : utilisez Auto-Clean IA avant le mastering."
            matchingAnalysis.truePeakDbtp > -0.8 -> "True Peak élevé (${"%.1f".format(Locale.US, matchingAnalysis.truePeakDbtp)} dBTP) : un mastering à -1.0 dBTP évite la distorsion streaming."
            matchingAnalysis.lufsIntegrated < -20.0 -> "Niveau faible (${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS) : Auto-Master IA peut remonter la loudness proprement."
            else -> "Signal sain (${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS, TP ${"%.1f".format(Locale.US, matchingAnalysis.truePeakDbtp)} dBTP) : comparez A/B ou exportez."
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .heightIn(max = 680.dp)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(24.dp))
                .testTag("quick_access_hub_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedBoltIcon(
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                size = 20.dp
                            )
                        }
                        Column {
                            Text(
                                "Accès rapide & Quick Actions",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Raccourcis studio, thèmes & contrôles en 1 geste",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp).testTag("quick_access_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer l'accès rapide")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Active Track Mini Banner
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (playback.isPlaying) {
                                        AnimatedAudioBarsIcon(
                                            isPlaying = true,
                                            tint = MaterialTheme.colorScheme.primary,
                                            barHeight = 12.dp
                                        )
                                    }
                                    Text(
                                        activeTrack?.displayName ?: "Aucune piste active",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    if (activeTrack != null) {
                                        "${activeTrack.format} · ${activeTrack.sampleRate / 1000} kHz · ${activeTrack.bitDepth}b"
                                    } else "Ouvrez la Bibliothèque pour importer",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (activeTrack != null) {
                                IconButton(
                                    onClick = onTogglePause,
                                    modifier = Modifier.size(48.dp).testTag("quick_access_play_pause")
                                ) {
                                    Icon(
                                        if (playback.isPlaying) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled,
                                        contentDescription = if (playback.isPlaying) "Pause" else "Lire",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        onDismiss()
                                        onOpenFullscreenPlayer()
                                    },
                                    modifier = Modifier.size(48.dp).testTag("quick_access_open_player")
                                ) {
                                    Icon(
                                        Icons.Default.OpenInFull,
                                        contentDescription = "Lecteur plein écran",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Contextual Studio Tip
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                Icons.Default.Lightbulb,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp).padding(top = 1.dp)
                            )
                            Text(
                                tipText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }

                    // 2x3 Quick Actions grid with varied semantic colors
                    Text(
                        "ACTIONS RAPIDES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val rows = listOf(
                        listOf(
                            Triple(ModuleType.ANALYZE, "Analyser", Icons.Default.Analytics),
                            Triple(ModuleType.CLEANING, "Auto-Clean IA", Icons.Default.CleaningServices)
                        ),
                        listOf(
                            Triple(ModuleType.MASTER, "Auto-Master IA", Icons.Default.Tune),
                            Triple(ModuleType.COMPARE, "Comparer A/B", Icons.AutoMirrored.Filled.CompareArrows)
                        ),
                        listOf(
                            Triple(ModuleType.EXPORT, "Exporter", Icons.Default.FileDownload),
                            Triple(ModuleType.METADATA, "Métadonnées", Icons.AutoMirrored.Filled.Label)
                        )
                    )
                    rows.forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (mod, label, icon) ->
                                val colors = moduleAccentColors(mod, selectedTheme, variedIconColors)
                                QuickPopupActionTile(
                                    icon = icon,
                                    label = label,
                                    containerColor = colors.container,
                                    contentColor = colors.content,
                                    borderColor = colors.border,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("quick_action_popup_${mod.id}"),
                                    onClick = {
                                        onDismiss()
                                        when (mod) {
                                            ModuleType.ANALYZE -> onRunAnalyze()
                                            ModuleType.CLEANING -> onRunAutoClean()
                                            ModuleType.MASTER -> onRunAutoMaster()
                                            else -> onOpenModule(mod)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // AI & Autopilot shortcut row
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenAiLauncher()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("quick_access_open_ai_launcher")
                        ) {
                            AnimatedAiSparkleIcon(
                                tint = MaterialTheme.colorScheme.onPrimary,
                                size = 18.dp
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Lanceur IA", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = {
                                onDismiss()
                                onOpenAutopilot()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("quick_access_open_autopilot")
                        ) {
                            Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Autopilot", maxLines = 1)
                        }
                    }

                    HorizontalDivider()

                    // Quick theme + 1-tap Monochrome toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "THÈMES & MONOCHROME",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        FilterChip(
                            selected = selectedTheme.isMonochrome,
                            onClick = {
                                val next = when {
                                    !selectedTheme.isMonochrome && selectedTheme.isDark -> UaoThemeId.MONOCHROME_OLED
                                    !selectedTheme.isMonochrome -> UaoThemeId.MONOCHROME_LIGHT
                                    selectedTheme.isDark -> UaoThemeId.DARK_STUDIO
                                    else -> UaoThemeId.LIGHT_STUDIO
                                }
                                onSelectTheme(next)
                            },
                            leadingIcon = { Icon(Icons.Default.Contrast, contentDescription = null, modifier = Modifier.size(14.dp)) },
                            label = { Text(if (selectedTheme.isMonochrome) "Mono actif" else "Passer en Mono", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("quick_access_mono_toggle")
                        )
                    }
                    ThemeSwatchPicker(
                        selectedTheme = selectedTheme,
                        onSelectTheme = onSelectTheme,
                        compact = true
                    )

                    HorizontalDivider()

                    // Instant studio toggles
                    QuickPopupSwitchRow(
                        label = "Icônes animées (fluides & économes)",
                        checked = animatedIconsEnabled,
                        onCheckedChange = onSetAnimatedIcons,
                        tag = "quick_access_switch_animated_icons"
                    )
                    QuickPopupSwitchRow(
                        label = "Couleurs d'icônes variées par module",
                        checked = variedIconColors,
                        onCheckedChange = onSetVariedIconColors,
                        tag = "quick_access_switch_varied_colors"
                    )
                    QuickPopupSwitchRow(
                        label = "IA Hors-Ligne Strict (0 Cloud)",
                        checked = aiGlobalCfg.strictOfflineMode,
                        onCheckedChange = { checked ->
                            val updated = aiGlobalCfg.copy(strictOfflineMode = checked)
                            AIProviderManager.setGlobalConfig(context, updated)
                            aiGlobalCfg = updated
                        },
                        tag = "quick_access_switch_offline_strict"
                    )

                    Text(
                        "TAILLE DU TEXTE (${(uiFontScale * 100).toInt()} %)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0.85f to "85%", 1.0f to "100%", 1.15f to "115%", 1.30f to "130%").forEach { (scale, lbl) ->
                            val sel = kotlin.math.abs(uiFontScale - scale) < 0.04f
                            FilterChip(
                                selected = sel,
                                onClick = { onSetUiFontScale(scale) },
                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics {
                                        stateDescription = if (sel) "Taille de texte $lbl active" else "Taille de texte $lbl"
                                    }
                                    .testTag("quick_access_font_${lbl.replace("%", "")}")
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenOptions()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_access_open_options")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Ouvrir toutes les Options")
                    }
                }
            }
        }
    }
}

/**
 * Dedicated AI Quick Launcher pop-up.
 * Surfaces active AI engine status, health score, offline strict toggle,
 * 1-tap AI Cleaning/Mastering/Analyze/Autopilot actions, and top Léa workflow.
 */
@Composable
fun AiQuickLauncherDialog(
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    selectedTheme: UaoThemeId,
    onDismiss: () -> Unit,
    onRunAnalyze: () -> Unit,
    onRunAutoClean: () -> Unit,
    onRunAutoMaster: () -> Unit,
    onOpenAutopilot: () -> Unit,
    onOpenAiCenter: () -> Unit,
    onOpenLlmCenter: () -> Unit,
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit
) {
    val context = LocalContext.current
    val hw = remember { HardwareAdaptationEngine.detect(context) }
    var aiGlobalCfg by remember { mutableStateOf(AIProviderManager.getGlobalConfig(context)) }
    val activeGguf by LocalLlmRuntimeEngine.activeModel.collectAsState()
    val matchingAnalysis = remember(activeTrack?.id, latestAnalysis?.filePath, latestAnalysis?.sha256) {
        if (activeTrack == null) latestAnalysis
        else latestAnalysis?.takeIf {
            it.filePath == activeTrack.filePath || it.sha256.equals(activeTrack.sha256, ignoreCase = true)
        }
    }
    val healthScore = remember(matchingAnalysis) {
        matchingAnalysis?.let { SmartIntelligenceOrchestrator.score(it) }
    }
    val leaPlans = remember(activeTrack?.id, matchingAnalysis?.analyzedAt, hw.availableRamMb) {
        LeaWorkflowEngine.proposeWorkflows(
            track = activeTrack,
            analysis = matchingAnalysis,
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb
        )
    }
    val activeProviderLabel = remember(aiGlobalCfg, activeGguf) {
        when {
            aiGlobalCfg.strictOfflineMode && activeGguf != null -> "GGUF local (${activeGguf?.spec?.name})"
            aiGlobalCfg.strictOfflineMode -> "UAO Smart Intelligence (100 % Hors-Ligne)"
            activeGguf != null && aiGlobalCfg.useLoadedLocalGgufFirst -> "GGUF prioritaire (${activeGguf?.spec?.name})"
            else -> runCatching {
                val enabled = AIProviderManager.listProviders(context).firstOrNull { it.enabled && it.isDefault }
                enabled?.displayName ?: "Moteur natif + Routage hybride"
            }.getOrDefault("UAO Smart Intelligence (Hors-Ligne)")
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .heightIn(max = 660.dp)
                .border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                .testTag("ai_quick_launcher_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        val aiColors = moduleAccentColors(ModuleType.AI_CREATIVE, selectedTheme, variedColors = true)
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(aiColors.container),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedAiSparkleIcon(tint = aiColors.content, size = 20.dp)
                        }
                        Column {
                            Text(
                                "Lanceur IA UAO",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AnimatedPulseDot(
                                    color = if (selectedTheme.isMonochrome) MaterialTheme.colorScheme.primary else NominalGreen,
                                    size = 7.dp
                                )
                                Text(
                                    activeProviderLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp).testTag("ai_launcher_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer le lanceur IA")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Track Health Score card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    activeTrack?.displayName ?: "Aucune piste sélectionnée",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    if (healthScore != null) {
                                        "Score ${healthScore.overallScore}/100 · L ${healthScore.loudnessScore} · P ${healthScore.peakSafetyScore} · S ${healthScore.stereoScore}"
                                    } else "Non analysé — lancez l'analyse pour un plan IA précis",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (healthScore != null) {
                                val sc = healthScore.overallScore
                                val badgeColor = when {
                                    selectedTheme.isMonochrome -> MaterialTheme.colorScheme.primary
                                    sc >= 85 -> NominalGreen
                                    sc >= 65 -> PeakAmber
                                    else -> MaterialTheme.colorScheme.error
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = badgeColor.copy(alpha = 0.16f),
                                    modifier = Modifier.border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                ) {
                                    Text(
                                        "$sc",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeColor,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    QuickPopupSwitchRow(
                        label = "Verrouillage Hors-Ligne Strict (0 Cloud)",
                        checked = aiGlobalCfg.strictOfflineMode,
                        onCheckedChange = { checked ->
                            val updated = aiGlobalCfg.copy(strictOfflineMode = checked)
                            AIProviderManager.setGlobalConfig(context, updated)
                            aiGlobalCfg = updated
                        },
                        tag = "ai_launcher_strict_offline_switch"
                    )

                    // 1-Tap AI Actions
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val anCol = moduleAccentColors(ModuleType.ANALYZE, selectedTheme, true)
                        QuickPopupActionTile(
                            icon = Icons.Default.Analytics,
                            label = "Diagnostic IA",
                            containerColor = anCol.container,
                            contentColor = anCol.content,
                            borderColor = anCol.border,
                            modifier = Modifier.weight(1f).testTag("ai_launcher_analyze"),
                            onClick = { onDismiss(); onRunAnalyze() }
                        )
                        val clCol = moduleAccentColors(ModuleType.CLEANING, selectedTheme, true)
                        QuickPopupActionTile(
                            icon = Icons.Default.CleaningServices,
                            label = "Auto-Clean IA",
                            containerColor = clCol.container,
                            contentColor = clCol.content,
                            borderColor = clCol.border,
                            modifier = Modifier.weight(1f).testTag("ai_launcher_clean"),
                            onClick = { onDismiss(); onRunAutoClean() }
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val mCol = moduleAccentColors(ModuleType.MASTER, selectedTheme, true)
                        QuickPopupActionTile(
                            icon = Icons.Default.Tune,
                            label = "Auto-Master V9",
                            containerColor = mCol.container,
                            contentColor = mCol.content,
                            borderColor = mCol.border,
                            modifier = Modifier.weight(1f).testTag("ai_launcher_master"),
                            onClick = { onDismiss(); onRunAutoMaster() }
                        )
                        val apCol = moduleAccentColors(ModuleType.ENHANCE, selectedTheme, true)
                        QuickPopupActionTile(
                            icon = Icons.Default.RocketLaunch,
                            label = "Autopilot DIN",
                            containerColor = apCol.container,
                            contentColor = apCol.content,
                            borderColor = apCol.border,
                            modifier = Modifier.weight(1f).testTag("ai_launcher_autopilot"),
                            onClick = { onDismiss(); onOpenAutopilot() }
                        )
                    }

                    // Top Léa Recommendation
                    leaPlans.firstOrNull()?.let { plan ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "RECOMMANDATION LÉA · ${plan.category.uppercase(Locale.ROOT)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    plan.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    plan.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                )
                                Button(
                                    onClick = {
                                        onDismiss()
                                        onApplyLeaWorkflow(plan)
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_launcher_apply_lea")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Appliquer (Annuler disponible)")
                                }
                            }
                        }
                    }

                    // Deep links to AI Center & LLM Center
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onDismiss(); onOpenAiCenter() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_launcher_open_ai_center")
                        ) {
                            Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Centre IA", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onDismiss(); onOpenLlmCenter() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_launcher_open_llm_center")
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Centre LLM", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPopupActionTile(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuickPopupSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
