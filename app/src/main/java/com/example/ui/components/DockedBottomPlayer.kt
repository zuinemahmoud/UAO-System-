package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.intelligence.PlatformComplianceEvaluator
import com.example.core.intelligence.PlatformFitStatus
import com.example.core.live.LiveAudioPlayer
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.MasteringPlatformTarget
import com.example.core.models.ModuleType
import com.example.core.playback.RepeatMode
import com.example.core.playback.UnifiedPlayerState
import com.example.core.playback.computeMusicDecibelSnapshot
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.Locale

/**
 * Integrated Bottom-Docked Internal Player:
 * - Lives directly inside the app's bottom dock together with the main navigation buttons.
 * - Collapsed state mirrors [PerformanceHeaderMonitor] (CPU/BUF/RAM aesthetic): a slim
 *   >=48.dp bar with track title, Play/Pause, expand chevron, and a real-time Music dB gauge pill.
 * - Expanded state reveals full track metadata & telemetry, full transport + seek bar,
 *   1-tap Quick Actions, and World Platform Compliance comparison (6 key or all 18 targets).
 */
@Composable
fun DockedBottomPlayer(
    state: UnifiedPlayerState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    latestAnalysis: AnalysisResult?,
    onTogglePause: () -> Unit,
    onSeek: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleFavorite: (AudioTrackItem) -> Unit,
    onOpenFullscreen: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenExpertMode: () -> Unit = {},
    onOpenAssistedMode: () -> Unit = {},
    isExpertActive: Boolean = false,
    isAssistedActive: Boolean = false,
    isLibraryActive: Boolean = false,
    onRunAnalyze: (AudioTrackItem?) -> Unit,
    onRunAutoClean: () -> Unit,
    onRunAutoMaster: () -> Unit,
    onOpenAutopilot: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onSelectPlatformForMaster: (MasteringPlatformTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val animationsEnabled = LocalAnimatedIconsEnabled.current
    val liveStatus by LiveAudioPlayer.status.collectAsState()
    val liveSeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val liveTelemetry = remember(liveSeq) { LiveAudioPlayer.dspChain.latestTelemetry }

    val activeTrack = state.activeTrack
    val pb = state.playback
    val hasTrack = state.hasActiveTrack
    val noTrackLabel = stringResource(R.string.player_no_track)
    val unknownArtist = stringResource(R.string.player_unknown_artist)

    val title = state.displayTitle.ifBlank { noTrackLabel }
    val artist = state.displayArtist.ifBlank { unknownArtist }
    val durationMs = state.durationMs.coerceAtLeast(0)
    val positionMs = state.positionMs.coerceIn(0, durationMs.coerceAtLeast(0))
    val progress = state.progress

    val matchingAnalysis = remember(latestAnalysis, activeTrack?.filePath, pb.activePath) {
        val trackPath = activeTrack?.filePath ?: pb.activePath
        when {
            latestAnalysis != null && trackPath != null && latestAnalysis.filePath == trackPath -> latestAnalysis
            latestAnalysis != null && trackPath == null -> latestAnalysis
            else -> null
        }
    }
    val knownLufs = matchingAnalysis?.lufsIntegrated ?: activeTrack?.lastLufs

    val dbSnap = remember(
        hasTrack,
        pb.isPlaying,
        progress,
        pb.volume,
        pb.gainCompensationDb,
        state.waveformPeaks,
        knownLufs,
        liveStatus.isPlaying,
        liveStatus.isPaused,
        liveSeq
    ) {
        computeMusicDecibelSnapshot(
            hasTrack = hasTrack,
            isPlaying = pb.isPlaying,
            progress = progress,
            volume = pb.volume,
            gainCompensationDb = pb.gainCompensationDb,
            waveformPeaks = state.waveformPeaks,
            knownLufs = knownLufs,
            livePlaying = liveStatus.isPlaying && !liveStatus.isPaused,
            liveTelemetry = liveTelemetry
        )
    }

    val dbAccent by animateColorAsState(
        targetValue = when {
            pb.error != null -> MaterialTheme.colorScheme.error
            dbSnap.peakDbfs == null -> MaterialTheme.colorScheme.onSurfaceVariant
            dbSnap.peakDbfs >= -1.5f -> MaterialTheme.colorScheme.error
            dbSnap.peakDbfs >= -6.0f -> PeakAmber
            else -> NominalGreen
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "docked_db_color"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("docked_bottom_player"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 5.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Subtle top playback progress hairline
            if (pb.isPreparing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .testTag("docked_player_preparing"),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else {
                LinearProgressIndicator(
                    progress = { if (hasTrack) progress else 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .testTag("docked_player_progress"),
                    color = if (pb.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
            }

            // Expandable detail drawer (Full info + Quick Actions + Platform Comparison)
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                exit = shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
            ) {
                DockedPlayerExpandedContent(
                    state = state,
                    activeTrack = activeTrack,
                    matchingAnalysis = matchingAnalysis,
                    dbSnapPeak = dbSnap.peakDbfs,
                    dbSnapRms = dbSnap.rmsDbfs,
                    dbGaugeFraction = dbSnap.gaugeFraction,
                    dbAccent = dbAccent,
                    dbSourceLabel = dbSnap.sourceLabel,
                    title = title,
                    artist = artist,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    hasTrack = hasTrack,
                    onTogglePause = onTogglePause,
                    onSeek = onSeek,
                    onPrev = onPrev,
                    onNext = onNext,
                    onStop = onStop,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onCycleSpeed = onCycleSpeed,
                    onToggleFavorite = onToggleFavorite,
                    onOpenFullscreen = onOpenFullscreen,
                    onOpenLibrary = onOpenLibrary,
                    onCollapse = onToggleExpanded,
                    onRunAnalyze = onRunAnalyze,
                    onRunAutoClean = onRunAutoClean,
                    onRunAutoMaster = onRunAutoMaster,
                    onOpenAutopilot = onOpenAutopilot,
                    onOpenModule = onOpenModule,
                    onSelectPlatformForMaster = onSelectPlatformForMaster
                )
            }

            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            }

            // Slim quick mode switcher row (Mode Expert | Mode Assisté | Bibliothèque)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = isExpertActive,
                    onClick = onOpenExpertMode,
                    label = { Text("Mode Expert", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    modifier = Modifier.weight(1f).heightIn(min = 36.dp).testTag("switcher_expert_mode")
                )
                FilterChip(
                    selected = isAssistedActive,
                    onClick = onOpenAssistedMode,
                    label = { Text("Mode Assisté", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    modifier = Modifier.weight(1f).heightIn(min = 36.dp).testTag("switcher_assisted_mode")
                )
                FilterChip(
                    selected = isLibraryActive,
                    onClick = onOpenLibrary,
                    label = { Text("Bibliothèque", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { Icon(Icons.Default.LibraryMusic, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    modifier = Modifier.weight(1f).heightIn(min = 36.dp).testTag("switcher_library")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            // Collapsed/Summary Slim Bar — RAM/CPU style dB gauge + track + Play/Pause (slimmer height)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Clickable Track + dB Gauge area (expands/collapses drawer)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onToggleExpanded() }
                        .semantics {
                            role = Role.Button
                            contentDescription = "Lecteur interne $title, niveau ${dbSnap.compactLabel}"
                            stateDescription = if (expanded) "Développé" else "Réduit"
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("docked_player_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (animationsEnabled) {
                        AnimatedPulseDot(
                            color = if (pb.isPlaying || dbSnap.isLiveActive) dbAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            size = 7.dp,
                            active = pb.isPlaying || dbSnap.isLiveActive
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (pb.isPlaying) dbAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                        )
                    }

                    TrackArtworkImage(
                        audioPath = activeTrack?.filePath ?: pb.activePath,
                        fallbackSeed = activeTrack?.album?.ifBlank { title } ?: title,
                        contentDescription = null,
                        artworkPathOverride = pb.artworkPath,
                        shape = RoundedCornerShape(7.dp),
                        iconSize = 16.dp,
                        targetSizePx = 96,
                        modifier = Modifier.size(30.dp)
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                pb.error != null -> pb.error
                                hasTrack && durationMs > 0 ->
                                    "${formatDuration(positionMs.toLong())} / ${formatDuration(durationMs.toLong())} · ${if (pb.isPlaying) "Lecture" else "Pause"}"
                                hasTrack -> artist
                                else -> "Toucher pour ouvrir"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = if (pb.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // RAM / CPU-styled Live Music Decibel Gauge Pill
                    CompactDecibelGaugePill(
                        label = if (dbSnap.isLiveActive) "LIVE" else "dB",
                        valueText = dbSnap.compactLabel,
                        fraction = dbSnap.gaugeFraction,
                        accent = dbAccent,
                        animate = animationsEnabled,
                        modifier = Modifier
                            .widthIn(min = 84.dp, max = 108.dp)
                            .testTag("docked_player_db_gauge")
                    )

                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = if (expanded) "Réduire le lecteur" else "Agrandir le lecteur",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Compact 48.dp Play/Pause or Library trigger
                FilledTonalIconButton(
                    onClick = {
                        if (hasTrack) onTogglePause() else onOpenLibrary()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("docked_player_mini_play_pause"),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (pb.isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (pb.isPlaying) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Icon(
                        imageVector = when {
                            !hasTrack -> Icons.Default.LibraryMusic
                            pb.isPlaying -> Icons.Default.Pause
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = when {
                            !hasTrack -> "Choisir une piste"
                            pb.isPlaying -> stringResource(R.string.cd_pause)
                            else -> stringResource(R.string.cd_play)
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactDecibelGaugePill(
    label: String,
    valueText: String,
    fraction: Float,
    accent: Color,
    animate: Boolean,
    modifier: Modifier = Modifier
) {
    val barFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = if (animate) Spring.StiffnessMediumLow else Spring.StiffnessHigh),
        label = "db_gauge_bar"
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f))
            .border(
                width = 0.75.dp,
                color = accent.copy(alpha = 0.34f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontFamily = FontFamily.Monospace,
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
private fun DockedPlayerExpandedContent(
    state: UnifiedPlayerState,
    activeTrack: AudioTrackItem?,
    matchingAnalysis: AnalysisResult?,
    dbSnapPeak: Float?,
    dbSnapRms: Float?,
    dbGaugeFraction: Float,
    dbAccent: Color,
    dbSourceLabel: String,
    title: String,
    artist: String,
    positionMs: Int,
    durationMs: Int,
    hasTrack: Boolean,
    onTogglePause: () -> Unit,
    onSeek: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleFavorite: (AudioTrackItem) -> Unit,
    onOpenFullscreen: () -> Unit,
    onOpenLibrary: () -> Unit,
    onCollapse: () -> Unit,
    onRunAnalyze: (AudioTrackItem?) -> Unit,
    onRunAutoClean: () -> Unit,
    onRunAutoMaster: () -> Unit,
    onOpenAutopilot: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onSelectPlatformForMaster: (MasteringPlatformTarget) -> Unit
) {
    var showAll18Platforms by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val pb = state.playback

    val animatedGauge by animateFloatAsState(
        targetValue = dbGaugeFraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "expanded_db_bar"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 430.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .verticalScroll(scrollState)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("docked_player_expanded_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Track Full Info Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TrackArtworkImage(
                audioPath = activeTrack?.filePath ?: pb.activePath,
                fallbackSeed = activeTrack?.album?.ifBlank { title } ?: title,
                contentDescription = null,
                artworkPathOverride = pb.artworkPath,
                shape = RoundedCornerShape(12.dp),
                iconSize = 24.dp,
                targetSizePx = 160,
                modifier = Modifier.size(52.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(artist)
                        if (state.displayAlbum.isNotBlank()) {
                            append(" · ").append(state.displayAlbum)
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (activeTrack != null) {
                    Text(
                        text = "${activeTrack.format} ${activeTrack.bitDepth}-bit · ${activeTrack.sampleRate / 1000.0} kHz · ${activeTrack.channels} ch",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (activeTrack != null) {
                IconButton(
                    onClick = { onToggleFavorite(activeTrack) },
                    modifier = Modifier.testTag("docked_player_favorite")
                ) {
                    Icon(
                        imageVector = if (activeTrack.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (activeTrack.isFavorite) "Retirer des favoris" else "Ajouter aux favoris",
                        tint = if (activeTrack.isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onOpenFullscreen,
                modifier = Modifier.testTag("docked_player_fullscreen")
            ) {
                Icon(
                    imageVector = Icons.Default.OpenInFull,
                    contentDescription = "Lecteur plein écran",
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onCollapse,
                modifier = Modifier.testTag("docked_player_collapse")
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Réduire le lecteur",
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // 2. Live Decibel & Audio Telemetry Strip
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.75.dp, dbAccent.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "NIVEAU MUSIQUE ($dbSourceLabel)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = dbAccent
                    )
                    Text(
                        text = buildString {
                            append(
                                if (dbSnapPeak != null) String.format(Locale.US, "Crête %+.1f dBFS", dbSnapPeak)
                                else "Crête — dBFS"
                            )
                            if (dbSnapRms != null) {
                                append(String.format(Locale.US, " · RMS %+.1f dB", dbSnapRms))
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedGauge)
                            .clip(RoundedCornerShape(3.dp))
                            .background(dbAccent)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val lufsVal = matchingAnalysis?.lufsIntegrated ?: activeTrack?.lastLufs
                    val tpVal = matchingAnalysis?.truePeakDbtp ?: activeTrack?.lastTruePeakDb
                    val lraVal = matchingAnalysis?.loudnessRangeLu
                    val clipsVal = matchingAnalysis?.clippingSamples ?: activeTrack?.lastClippingCount
                    MetricBadge("LUFS", lufsVal?.let { String.format(Locale.US, "%.1f", it) } ?: "—", Modifier.weight(1f))
                    MetricBadge("True Peak", tpVal?.let { String.format(Locale.US, "%+.2f", it) } ?: "—", Modifier.weight(1f))
                    MetricBadge("LRA", lraVal?.let { String.format(Locale.US, "%.1f LU", it) } ?: "—", Modifier.weight(1f))
                    MetricBadge("Clips", clipsVal?.toString() ?: "—", Modifier.weight(0.8f))
                }
            }
        }

        // 3. Seek Bar & Full Transport Controls
        Column(modifier = Modifier.fillMaxWidth()) {
            var sliderPos by remember(positionMs, durationMs) {
                mutableFloatStateOf(if (durationMs > 0) positionMs.toFloat() / durationMs else 0f)
            }
            var dragging by remember { mutableStateOf(false) }
            Slider(
                value = if (dragging) sliderPos else state.progress,
                onValueChange = {
                    dragging = true
                    sliderPos = it
                },
                onValueChangeFinished = {
                    dragging = false
                    if (durationMs > 0) onSeek((sliderPos * durationMs).toInt())
                },
                enabled = hasTrack && durationMs > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .testTag("docked_player_seek_slider")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration((if (dragging && durationMs > 0) (sliderPos * durationMs).toLong() else positionMs.toLong())),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${state.queueCurrentIndex.coerceAtLeast(0) + 1}/${state.queueTrackIds.size.coerceAtLeast(if (hasTrack) 1 else 0)} · ${String.format(Locale.US, "%.2gx", state.speed)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = formatDuration(durationMs.toLong()),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleShuffle, modifier = Modifier.testTag("docked_player_shuffle")) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = "Aléatoire",
                        tint = if (state.shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onPrev, enabled = hasTrack, modifier = Modifier.testTag("docked_player_prev")) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = stringResource(R.string.player_prev))
                }
                FilledIconButton(
                    onClick = { if (hasTrack) onTogglePause() else onOpenLibrary() },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("docked_player_play_pause")
                ) {
                    Icon(
                        imageVector = when {
                            !hasTrack -> Icons.Default.LibraryMusic
                            pb.isPlaying -> Icons.Default.Pause
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = if (pb.isPlaying) stringResource(R.string.cd_pause) else stringResource(R.string.cd_play),
                        modifier = Modifier.size(26.dp)
                    )
                }
                IconButton(onClick = onNext, enabled = hasTrack, modifier = Modifier.testTag("docked_player_next")) {
                    Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.player_next))
                }
                IconButton(onClick = onCycleRepeat, modifier = Modifier.testTag("docked_player_repeat")) {
                    Icon(
                        imageVector = if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        contentDescription = "Répéter",
                        tint = if (state.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                TextButton(
                    onClick = onCycleSpeed,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("docked_player_speed")
                ) {
                    Text(
                        text = "${String.format(Locale.US, "%.2g", state.speed)}x",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (pb.isPlaying) {
                    IconButton(onClick = onStop, modifier = Modifier.testTag("docked_player_stop")) {
                        Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // 4. Petites Actions Rapides (Quick Actions Strip)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "ACTIONS RAPIDES",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DockedQuickActionPill("Analyser", Icons.Default.Analytics, { onRunAnalyze(activeTrack) }, "docked_qa_analyze")
                DockedQuickActionPill("Clean Auto", Icons.Default.CleaningServices, onRunAutoClean, "docked_qa_clean")
                DockedQuickActionPill("Master V9", Icons.Default.GraphicEq, onRunAutoMaster, "docked_qa_master")
                DockedQuickActionPill("Compare", Icons.AutoMirrored.Filled.CompareArrows, { onOpenModule(ModuleType.COMPARE) }, "docked_qa_compare")
                DockedQuickActionPill("LIVE", Icons.Default.Tune, { onOpenModule(ModuleType.LIVE_CONSOLE) }, "docked_qa_live")
                DockedQuickActionPill("Visualizer", Icons.Default.Insights, { onOpenModule(ModuleType.VISUALIZER_STUDIO) }, "docked_qa_visualizer")
                DockedQuickActionPill("Export", Icons.Default.FileUpload, { onOpenModule(ModuleType.EXPORT) }, "docked_qa_export")
                DockedQuickActionPill("Autopilot", Icons.Default.AutoAwesome, onOpenAutopilot, "docked_qa_autopilot")
            }
        }

        // 5. Comparaison des Plateformes Mondiales (directly inside expanded player)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("docked_player_platforms_card")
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (showAll18Platforms) "PLATEFORMES MONDIALES (18)" else "COMPARAISON PLATEFORMES (6 CLÉS)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (matchingAnalysis != null) {
                                "Mesuré : ${String.format(Locale.US, "%.1f", matchingAnalysis.lufsIntegrated)} LUFS · ${String.format(Locale.US, "%+.2f", matchingAnalysis.truePeakDbtp)} dBTP"
                            } else {
                                "Touchez Analyser pour comparer la piste aux normes"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (matchingAnalysis == null) {
                            FilledTonalButton(
                                onClick = { onRunAnalyze(activeTrack) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Analyser", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        OutlinedButton(
                            onClick = { showAll18Platforms = !showAll18Platforms },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("docked_platforms_toggle_all")
                        ) {
                            Text(
                                text = if (showAll18Platforms) "6 clés" else "Voir 18",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }

                val displayTargets = if (showAll18Platforms) {
                    MasteringPlatformTarget.entries
                } else {
                    PlatformComplianceEvaluator.defaultSelectedTargets.toList()
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    displayTargets.forEach { target ->
                        val eval = PlatformComplianceEvaluator.evaluate(target, matchingAnalysis)
                        val badgeColor = when (eval.status) {
                            PlatformFitStatus.COMPLIANT -> NominalGreen
                            PlatformFitStatus.TRUE_PEAK_HIGH -> MaterialTheme.colorScheme.error
                            PlatformFitStatus.LOUDNESS_DELTA, PlatformFitStatus.LRA_OUT_OF_RANGE -> PeakAmber
                            PlatformFitStatus.UNANALYZED -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Surface(
                            onClick = { onSelectPlatformForMaster(target) },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .widthIn(min = 132.dp, max = 152.dp)
                                .heightIn(min = 48.dp)
                                .testTag("docked_platform_${target.name.lowercase()}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = target.shortCode,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${target.targetLufs.toInt()} LU",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = eval.statusBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = badgeColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = eval.estimatedNormalizationGainDb?.let {
                                        if (it == 0.0) "0.0 dB · TP ${target.ceilingDbtp}"
                                        else String.format(Locale.US, "Norm %+.1f dB", it)
                                    } ?: "Plafond ${target.ceilingDbtp} dBTP",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBadge(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun DockedQuickActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    tag: String
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
