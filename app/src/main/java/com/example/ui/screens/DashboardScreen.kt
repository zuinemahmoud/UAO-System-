package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.EngineAvailability
import com.example.core.models.ModuleType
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
    onOpenAutopilot: () -> Unit = {}
) {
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
                    onClick = onToggleTheme,
                    modifier = Modifier.testTag("dashboard_theme_toggle")
                ) {
                    Icon(
                        imageVector = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "Toggle light or dark studio theme"
                    )
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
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
                            imageVector = Icons.Default.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Quick studio actions
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("QUICK ACTIONS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onOpenModule(ModuleType.ANALYZE) },
                                modifier = Modifier.weight(1f).testTag("dash_analyze_button")
                            ) {
                                Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Analyze", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = { onOpenModule(ModuleType.MASTER) },
                                modifier = Modifier.weight(1f).testTag("dash_master_button")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Master", maxLines = 1)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onOpenModule(ModuleType.COMPARE) },
                                modifier = Modifier.weight(1f).testTag("dash_compare_button")
                            ) {
                                Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Compare", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenModule(ModuleType.BATCH) },
                                modifier = Modifier.weight(1f).testTag("dash_batch_button")
                            ) {
                                Icon(Icons.Default.PlaylistPlay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Batch", maxLines = 1)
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
                            Text("RECENT OPERATIONS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = onOpenReports) { Text("View all") }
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
                        Text("ENGINE & PRIVACY STATUS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
