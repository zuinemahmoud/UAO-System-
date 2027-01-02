package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.PrivateLmAutoBridge
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.library.QuickActionsCenter
import com.example.core.library.WorkspaceTarget
import com.example.core.models.AnalysisResult
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.EngineAvailability
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.runtime.EngineAvailabilityStatus
import com.example.core.runtime.EngineCapabilityRegistry
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.UaoRuntimeDiagnostics
import com.example.data.db.OperationReportEntity
import com.example.data.prefs.UaoPreferences
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.AnimatedAiSparkleIcon
import com.example.ui.components.AnimatedDiagnosticIcon
import com.example.ui.components.AnimatedPulseDot
import com.example.ui.components.AnimatedSendJobIcon
import com.example.ui.components.DashboardAudioSpectrumVisualizer
import com.example.ui.components.LocalActiveThemeId
import com.example.ui.components.LocalVariedIconColors
import com.example.ui.components.MetricTile
import com.example.ui.components.StudioActionAnimatedKind
import com.example.ui.components.StudioModuleAction
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.formatBytes
import com.example.ui.components.moduleAccentColors
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DashboardMetrics(
    val totalTracks: Int,
    val processedTracks: Int,
    val totalLibraryBytes: Long,
    val tempBytes: Long,
    val reportCount: Int,
    val profileCount: Int,
    val playlistCount: Int,
    val latestStatus: String
)

object DashboardMetricsCalculator {
    fun compute(
        tracks: List<AudioTrackItem>,
        reports: List<OperationReportEntity>,
        storageUsage: Map<String, Long>,
        profileCount: Int,
        playlistCount: Int
    ): DashboardMetrics {
        val totalLibBytes = (storageUsage["MUSIC"] ?: 0L) +
            (storageUsage["OUTPUT"] ?: 0L) +
            (storageUsage["REFERENCES"] ?: 0L) +
            (storageUsage["REPORTS"] ?: 0L)
        return DashboardMetrics(
            totalTracks = tracks.size,
            processedTracks = tracks.count { it.isProcessed },
            totalLibraryBytes = totalLibBytes,
            tempBytes = storageUsage["TEMP"] ?: 0L,
            reportCount = reports.size,
            profileCount = profileCount,
            playlistCount = playlistCount,
            latestStatus = reports.firstOrNull()?.status ?: "IDLE"
        )
    }
}

@Composable
fun DashboardScreen(
    tracks: List<AudioTrackItem>,
    activeTrack: AudioTrackItem?,
    reports: List<OperationReportEntity>,
    storageUsage: Map<String, Long>,
    profiles: List<ArtistProfile>,
    playlistCount: Int,
    prefs: UaoPreferences,
    availability: EngineAvailability,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenReports: () -> Unit,
    onOpenAutopilot: () -> Unit = {},
    latestAnalysis: AnalysisResult? = null,
    onOpenAiCenter: () -> Unit = {},
    onOpenLlmCenter: () -> Unit = {},
    onOpenOptions: () -> Unit = {},
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit = {},
    pendingActionCount: Int = 0,
    onOpenSmartAction: () -> Unit = {},
    playback: PlaybackState = PlaybackState(),
    onAnalyzeActiveTrack: ((AudioTrackItem) -> Unit)? = null
) {
    val context = LocalContext.current
    val tokens = LocalUaoTokens.current
    val activeThemeId = LocalActiveThemeId.current
    val variedColors = LocalVariedIconColors.current
    val sendBg = tokens.success
    val sendFg = if (sendBg.luminance() > 0.5f) MaterialTheme.colorScheme.onPrimary else Color.White
    var moduleQuery by remember { mutableStateOf("") }
    var moduleCategory by remember { mutableStateOf("Tous") }
    var showAllEngines by remember { mutableStateOf(false) }
    val registryEntries = remember { EngineCapabilityRegistry.collectSnapshot(context = context, tempDir = context.cacheDir) }
    val availableEngineCount = remember(registryEntries) {
        registryEntries.count { it.status == EngineAvailabilityStatus.AVAILABLE }
    }
    val hw = remember { HardwareAdaptationEngine.detect(context) }
    val studioQuickActions = remember(tracks.size, activeTrack?.id) {
        QuickActionsCenter.loadWorkspaceActions(context, WorkspaceTarget.STUDIO)
    }
    val topLeaPlan = remember(activeTrack?.id, latestAnalysis?.analyzedAt, hw.availableRamMb) {
        LeaWorkflowEngine.proposeWorkflows(
            track = activeTrack,
            analysis = latestAnalysis,
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb
        ).firstOrNull()
    }
    val metrics = remember(tracks, reports, storageUsage, profiles.size, playlistCount) {
        DashboardMetricsCalculator.compute(tracks, reports, storageUsage, profiles.size, playlistCount)
    }
    val defaultProfile = remember(profiles) { profiles.firstOrNull { it.isDefault } }
    val activeIdentity = when {
        defaultProfile != null -> "Default: ${defaultProfile.profileName}"
        prefs.setupCompleted && prefs.setupStudio.isNotBlank() -> prefs.setupStudio
        prefs.setupCompleted && prefs.setupUserName.isNotBlank() -> prefs.setupUserName
        else -> "Universal Mode (no default profile)"
    }
    val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "UAO System",
            subtitle = "STUDIO DASHBOARD · $activeIdentity",
            moduleActions = listOf(
                StudioModuleAction(
                    id = "dashboard_options",
                    label = "Options UAO",
                    icon = Icons.Default.Tune,
                    onClick = onOpenOptions,
                    animatedKind = StudioActionAnimatedKind.GEAR,
                    testTag = "dashboard_options_button"
                ),
                StudioModuleAction(
                    id = "dashboard_theme",
                    label = if (darkTheme) "Thème Clair" else "Thème Sombre",
                    icon = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                    onClick = onToggleTheme,
                    collapseOnClick = false,
                    testTag = "dashboard_theme_toggle"
                )
            )
        )

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 880.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ActiveTrackBanner(track = activeTrack, onChangeTrack = onOpenLibrary)
            }

            // Compact live PrivateLM auto-connect & engine readiness strip (Workflow stays in bottom bar)
            item {
                val bridgeStatus by PrivateLmAutoBridge.status.collectAsState()
                val bridgeTint = when {
                    bridgeStatus.isConnected -> tokens.success
                    bridgeStatus.state == com.example.core.ai.PrivateLmConnectionState.ERROR -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.primary
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onOpenAiCenter,
                        shape = RoundedCornerShape(12.dp),
                        color = bridgeTint.copy(alpha = 0.11f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            bridgeTint.copy(alpha = if (bridgeStatus.isConnected) 0.55f else 0.28f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("dashboard_privatelm_status_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AnimatedPulseDot(
                                color = bridgeTint,
                                size = 8.dp
                            )
                            AnimatedAiSparkleIcon(
                                tint = bridgeTint,
                                size = 16.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (bridgeStatus.isConnected) {
                                        "PrivateLM connecté · Port ${bridgeStatus.port}"
                                    } else {
                                        "IA Locale & PrivateLM Auto"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        bridgeStatus.isConnected -> "Prêt pour diagnostic & mastering"
                                        bridgeStatus.state == com.example.core.ai.PrivateLmConnectionState.SCANNING -> "Détection locale en cours…"
                                        else -> "OmniInfer / GGUF hors ligne · $availableEngineCount moteurs actifs"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Ouvrir Centre IA",
                                tint = bridgeTint,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onOpenModule(ModuleType.ANALYZE) },
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dashboard_quick_analyze_pill")
                    ) {
                        Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Analyze", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Interactive Animated Audio Spectrum Visualizer (LIVE PCM / FFT-1024)
            item {
                DashboardAudioSpectrumVisualizer(
                    activeTrack = activeTrack,
                    latestAnalysis = latestAnalysis,
                    playback = playback,
                    onAnalyzeTrack = onAnalyzeActiveTrack,
                    onOpenLibrary = onOpenLibrary,
                    onOpenModule = onOpenModule
                )
            }

            // 2x2 Studio KPI Grid
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        label = "Library",
                        value = "${metrics.totalTracks}",
                        subtext = "${metrics.processedTracks} processed output(s)",
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f).clickable { onOpenLibrary() }
                    )
                    MetricTile(
                        label = "Storage",
                        value = formatBytes(metrics.totalLibraryBytes),
                        subtext = "TEMP ${formatBytes(metrics.tempBytes)}",
                        accentColor = if (metrics.tempBytes > 50L * 1024 * 1024) PeakAmber else NominalGreen,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(
                        label = "Reports",
                        value = "${metrics.reportCount}",
                        subtext = "Latest: ${metrics.latestStatus}",
                        accentColor = when (metrics.latestStatus) {
                            "SUCCESS" -> NominalGreen
                            "ERROR" -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.secondary
                        },
                        modifier = Modifier.weight(1f).clickable { onOpenReports() }
                    )
                    MetricTile(
                        label = "Workspace",
                        value = "${metrics.profileCount} prof.",
                        subtext = "${metrics.playlistCount} playlist(s)",
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f).clickable { onOpenLibrary() }
                    )
                }
            }

            // Quick Actions Studio Hub + Smart Launchers
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "QUICK ACTIONS STUDIO",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    "Lanceurs directs · favoris · accès IA & LLM",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = { onOpenModule(ModuleType.QUICK_ACTIONS) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("dash_open_quick_actions_26")
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Module 26")
                            }
                        }

                        // Primary 4 DSP actions (sleek studio capsules with refined borders & contrast)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onOpenModule(ModuleType.ANALYZE) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(12.dp),
                                elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_analyze_button")
                            ) {
                                Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Analyze", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = { onOpenModule(ModuleType.MASTER) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_master_button")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Master", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onOpenModule(ModuleType.COMPARE) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                ),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_compare_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Compare", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenModule(ModuleType.BATCH) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                ),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_batch_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Batch", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            }
                        }

                        // Customizable Quick Actions Strip synced with QuickActionsCenter
                        if (studioQuickActions.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(studioQuickActions.take(12), key = { it.spec.id }) { itemAction ->
                                    AssistChip(
                                        onClick = {
                                            QuickActionsCenter.recordUsage(
                                                context,
                                                itemAction.spec,
                                                activeTrack?.displayName ?: "Accueil"
                                            )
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
                                        label = {
                                            Text(itemAction.spec.title, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("dash_quick_${itemAction.spec.id}")
                                    )
                                }
                            }
                        }

                        // Direct Access Row: Centre IA (API/PrivateLM) + Centre LLM (GGUF/Models) + Options
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = onOpenAiCenter,
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_ai_center_button")
                            ) {
                                Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Centre IA", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = onOpenLlmCenter,
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.28f)
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_llm_center_button")
                            ) {
                                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Centre LLM", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = onOpenOptions,
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_options_button")
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Options", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            // V5.0 UAO Intelligent Auto Launch Card
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                        .clickable { onOpenAutopilot() }
                        .testTag("dashboard_autopilot_card")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "UAO Intelligent Auto",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "UAO Intelligent Auto (V5.0)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                "Autopilot · Quality Guardian · DIN Proof & PDF · AI Companion",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Léa Recommended Workflow Card (1-click apply directly from Home)
            if (topLeaPlan != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                            .testTag("dashboard_lea_workflow_card")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "LÉA · WORKFLOW RECOMMANDÉ (${topLeaPlan.category.uppercase(Locale.ROOT)})",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    "${hw.availableRamMb} Mo libres",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                                )
                            }
                            Text(
                                topLeaPlan.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                topLeaPlan.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onApplyLeaWorkflow(topLeaPlan) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_apply_lea_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Appliquer Workflow")
                                }
                                OutlinedButton(
                                    onClick = { onOpenModule(ModuleType.AI_CREATIVE) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Tous")
                                }
                            }
                        }
                    }
                }
            }

            // Recent operations
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("RECENT OPERATIONS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
                            TextButton(onClick = onOpenReports, modifier = Modifier.heightIn(min = 48.dp)) { Text("View all") }
                        }
                        if (reports.isEmpty()) {
                            Text(
                                "No operations logged yet. Run Analyze, Clean, Master V9, or Quick Tag to populate audit history.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            reports.take(4).forEach { r ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { onOpenReports() }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            r.moduleTitle,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            r.inputName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            r.status,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (r.status == "SUCCESS") NominalGreen else MaterialTheme.colorScheme.error
                                        )
                                        Text(
                                            dateFmt.format(Date(r.timestamp)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Complete Studio Diagnostic & Export Card
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .testTag("dashboard_diagnostic_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                AnimatedDiagnosticIcon(
                                    tint = MaterialTheme.colorScheme.primary,
                                    size = 20.dp
                                )
                                Column {
                                    Text(
                                        "DIAGNOSTIC COMPLET DU STUDIO",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    Text(
                                        "Android ${android.os.Build.VERSION.SDK_INT} · ${hw.availableRamMb}/${hw.totalRamMb} Mo RAM · $availableEngineCount/${registryEntries.size} moteurs prêts",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            TextButton(
                                onClick = { showAllEngines = !showAllEngines },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_diag_toggle_engines")
                            ) {
                                Text(if (showAllEngines) "Réduire" else "Détails", style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill("Kotlin DSP", availability.pureKotlinDsp, NominalGreen, Modifier.weight(1f))
                            StatusPill("SAF Only", true, NominalGreen, Modifier.weight(1f))
                            StatusPill("SHA-256", true, NominalGreen, Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill("MediaCodec", availability.androidMediaCodec, NominalGreen, Modifier.weight(1f))
                            StatusPill("Smart Intel", availability.smartIntelligenceNative, NominalGreen, Modifier.weight(1f))
                            StatusPill("FFmpeg Opt", availability.ffmpegBundled, PeakAmber, Modifier.weight(1f))
                        }

                        if (showAllEngines) {
                            HorizontalDivider()
                            registryEntries.forEach { engine ->
                                val isOk = engine.status == EngineAvailabilityStatus.AVAILABLE
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            "${engine.name} · v${engine.version}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            engine.capabilities.joinToString(" · ").ifBlank { engine.license },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (isOk) "PRÊT" else engine.status.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isOk) tokens.success else tokens.warning
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val txt = UaoRuntimeDiagnostics.exportText(
                                            context = context,
                                            tempDir = context.cacheDir,
                                            apiLevel = android.os.Build.VERSION.SDK_INT,
                                            supportedAbis = android.os.Build.SUPPORTED_ABIS.toList()
                                        )
                                        val outFile = java.io.File(context.cacheDir, "uao_diagnostic.txt")
                                        outFile.writeText(txt)
                                        android.widget.Toast.makeText(context, "Diagnostic TXT prêt (${txt.length} car.)", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_diag_export_txt")
                            ) {
                                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Export TXT", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val json = UaoRuntimeDiagnostics.exportJson(
                                            context = context,
                                            tempDir = context.cacheDir,
                                            apiLevel = android.os.Build.VERSION.SDK_INT,
                                            supportedAbis = android.os.Build.SUPPORTED_ABIS.toList()
                                        )
                                        val outFile = java.io.File(context.cacheDir, "uao_diagnostic.json")
                                        outFile.writeText(json)
                                        android.widget.Toast.makeText(context, "Diagnostic JSON prêt (${json.length} car.)", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_diag_export_json")
                            ) {
                                Icon(Icons.Default.DataObject, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Export JSON", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Full 26 Modules Explorer — Options, Infos & Direct Launch
            item {
                val categories = listOf("Tous", "Audio", "IA", "Studio", "Outils")
                val filteredModules = remember(moduleQuery, moduleCategory) {
                    val q = moduleQuery.trim().lowercase(Locale.ROOT)
                    ModuleType.entries.filter { mod ->
                        val cat = dashboardModuleCategory(mod)
                        val catOk = moduleCategory == "Tous" || cat == moduleCategory
                        val textOk = q.isEmpty() ||
                            mod.title.lowercase(Locale.ROOT).contains(q) ||
                            mod.subtitle.lowercase(Locale.ROOT).contains(q) ||
                            mod.number.contains(q)
                        catOk && textOk
                    }
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .testTag("dashboard_all_modules_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "TOUS LES ${ModuleType.entries.size} MODULES · OPTIONS & INFOS",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    "Accès direct, rôle exact, mode non destructif & outils optionnels",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        OutlinedTextField(
                            value = moduleQuery,
                            onValueChange = { moduleQuery = it },
                            placeholder = { Text("Filtrer un module (Cleaning, Master, MIDI, IA…)…") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (moduleQuery.isNotEmpty()) {
                                    IconButton(onClick = { moduleQuery = "" }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().testTag("dashboard_modules_search")
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(categories, key = { it }) { cat ->
                                FilterChip(
                                    selected = moduleCategory == cat,
                                    onClick = { moduleCategory = cat },
                                    label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_mod_cat_${cat.lowercase(Locale.ROOT)}")
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            filteredModules.forEach { mod ->
                                val iconColors = moduleAccentColors(mod, activeThemeId, variedColors)
                                Surface(
                                    onClick = { onOpenModule(mod) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, iconColors.border, RoundedCornerShape(12.dp))
                                        .testTag("dashboard_module_item_${mod.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(iconColors.container)
                                                .border(1.dp, iconColors.border, RoundedCornerShape(10.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = dashboardModuleIcon(mod),
                                                contentDescription = null,
                                                tint = iconColors.content,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    "${mod.number} · ${mod.title}",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (mod.isNonDestructive) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = tokens.success.copy(alpha = 0.14f)
                                                    ) {
                                                        Text(
                                                            "Sûr",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = tokens.success,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                mod.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            mod.optionalToolNote?.let { note ->
                                                Text(
                                                    "Optionnel : $note",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = tokens.warning,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = "Ouvrir ${mod.title}",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

private fun dashboardModuleCategory(mod: ModuleType): String = when (mod) {
    ModuleType.ANALYZE, ModuleType.CLEANING, ModuleType.MASTER, ModuleType.ENHANCE, ModuleType.COMPARE, ModuleType.EXPORT, ModuleType.AUDIO_EDITOR -> "Audio"
    ModuleType.AI_CREATIVE, ModuleType.MODEL_MANAGER, ModuleType.QUICK_ACTIONS -> "IA"
    ModuleType.VOCAL_STUDIO, ModuleType.SAMPLE_STUDIO, ModuleType.FX_RACK, ModuleType.MIDI_STUDIO, ModuleType.LIVE_CONSOLE, ModuleType.VISUALIZER_STUDIO, ModuleType.COVER_STUDIO -> "Studio"
    else -> "Outils"
}

private fun dashboardModuleIcon(mod: ModuleType) = when (mod) {
    ModuleType.ANALYZE -> Icons.Default.Analytics
    ModuleType.CLEANING -> Icons.Default.CleaningServices
    ModuleType.MASTER -> Icons.Default.Tune
    ModuleType.ENHANCE -> Icons.Default.AutoAwesome
    ModuleType.COMPARE -> Icons.AutoMirrored.Filled.CompareArrows
    ModuleType.METADATA -> Icons.Default.Style
    ModuleType.FINGERPRINT -> Icons.Default.Fingerprint
    ModuleType.WATERMARK -> Icons.Default.VerifiedUser
    ModuleType.EXPORT -> Icons.Default.FileDownload
    ModuleType.BATCH -> Icons.AutoMirrored.Filled.PlaylistPlay
    ModuleType.PRESETS -> Icons.Default.Bookmarks
    ModuleType.REPORTS -> Icons.Default.Assessment
    ModuleType.AUDIO_EDITOR -> Icons.Default.ContentCut
    ModuleType.VOCAL_STUDIO -> Icons.Default.Mic
    ModuleType.SAMPLE_STUDIO -> Icons.Default.GraphicEq
    ModuleType.FX_RACK -> Icons.Default.Equalizer
    ModuleType.AI_CREATIVE -> Icons.Default.EditNote
    ModuleType.MODEL_MANAGER -> Icons.Default.Memory
    ModuleType.SOUNDCLOUD -> Icons.Default.Cloud
    ModuleType.HELP_ABOUT -> Icons.Default.Info
    ModuleType.MIDI_STUDIO -> Icons.Default.Piano
    ModuleType.PROJECT_MANAGER -> Icons.Default.Folder
    ModuleType.LIVE_CONSOLE -> Icons.Default.Tune
    ModuleType.VISUALIZER_STUDIO -> Icons.AutoMirrored.Filled.ShowChart
    ModuleType.COVER_STUDIO -> Icons.Default.Image
    ModuleType.QUICK_ACTIONS -> Icons.Default.Bolt
}

@Composable
private fun StatusPill(label: String, active: Boolean, activeColor: Color, modifier: Modifier = Modifier) {
    val tint = if (active) activeColor else PeakAmber
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (active) "✓ $label" else "○ $label",
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
