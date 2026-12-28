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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.library.QuickActionsCenter
import com.example.core.library.WorkspaceTarget
import com.example.core.models.AnalysisResult
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.EngineAvailability
import com.example.core.models.ModuleType
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.data.db.OperationReportEntity
import com.example.data.prefs.UaoPreferences
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.MetricTile
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.formatBytes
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
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit = {}
) {
    val context = LocalContext.current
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
            actions = {
                IconButton(
                    onClick = onOpenOptions,
                    modifier = Modifier.size(48.dp).testTag("dashboard_options_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Ouvrir Options UAO"
                    )
                }
                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.size(48.dp).testTag("dashboard_theme_toggle")
                ) {
                    Icon(
                        imageVector = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "Toggle light or dark studio theme"
                    )
                }
            }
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

                        // Primary 4 DSP actions (preserving testTags)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onOpenModule(ModuleType.ANALYZE) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_analyze_button")
                            ) {
                                Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Analyze", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = { onOpenModule(ModuleType.MASTER) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_master_button")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Master", maxLines = 1)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onOpenModule(ModuleType.COMPARE) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_compare_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Compare", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenModule(ModuleType.BATCH) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_batch_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Batch", maxLines = 1)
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
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilledTonalButton(
                                onClick = onOpenAiCenter,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_ai_center_button")
                            ) {
                                Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Centre IA", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            }
                            FilledTonalButton(
                                onClick = onOpenLlmCenter,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_llm_center_button")
                            ) {
                                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Centre LLM", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = onOpenOptions,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dash_options_button")
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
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

            // Engine & privacy readiness strip
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("ENGINE & PRIVACY STATUS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { heading() })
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
                    }
                }
            }
        }
        }
    }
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
