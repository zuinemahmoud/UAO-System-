package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.playback.RepeatMode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Draggable Floating Smart Audio Player overlay backed directly by the single
 * shared [PlaybackState] / [com.example.core.playback.AbAudioPlayer] instance.
 * Features live animated meter bars, Slot A/B/C badge, enriched audio telemetry,
 * direct volume slider & mute toggle, next-track queue preview, and module shortcuts.
 */
@Composable
fun BoxWithConstraintsScope.FloatingSmartPlayer(
    playback: PlaybackState,
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    repeatMode: RepeatMode,
    shuffleEnabled: Boolean,
    onTogglePause: () -> Unit,
    onSeek: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    volume: Float = playback.volume,
    onVolumeChange: (Float) -> Unit = {},
    nextTrackTitle: String? = null
) {
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val maxDragUpPx = with(density) { (maxHeight - 230.dp).toPx().coerceAtLeast(0f) }
    val maxDragSidePx = with(density) { (maxWidth - 280.dp).toPx().coerceAtLeast(0f) }

    val durationMs = playback.durationMs.coerceAtLeast(1)
    val progress = (playback.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    val title = playback.activeLabel.ifBlank { activeTrack?.displayName ?: "Aucune piste en lecture" }
    val lufs = latestAnalysis?.lufsIntegrated ?: activeTrack?.lastLufs
    val tp = latestAnalysis?.truePeakDbtp ?: activeTrack?.lastTruePeakDb

    Box(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 78.dp, bottom = 92.dp),
        contentAlignment = Alignment.BottomStart
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .fillMaxWidth()
                .widthIn(max = 368.dp)
                .shadow(10.dp, RoundedCornerShape(20.dp))
                .border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .pointerInput(maxDragUpPx, maxDragSidePx) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x).coerceIn(-12f, maxDragSidePx)
                        offsetY = (offsetY + dragAmount.y).coerceIn(-maxDragUpPx, 0f)
                    }
                }
                .testTag("floating_smart_player")
        ) {
            AnimatedContent(targetState = expanded, label = "floating_player_mode") { isExpanded ->
                if (!isExpanded) {
                    // Compact floating pill with animated live bars + slot badge
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expanded = true }
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                MiniEqualizerBars(isPlaying = playback.isPlaying)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = playback.activeSlot.ifBlank { "A" },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${formatTimeMs(playback.positionMs)} / ${formatTimeMs(playback.durationMs)} · ${"%.2fx".format(Locale.US, playback.playbackSpeed)} · ${(volume * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            IconButton(
                                onClick = onTogglePause,
                                modifier = Modifier.size(48.dp).testTag("floating_player_play_pause")
                            ) {
                                Icon(
                                    imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playback.isPlaying) "Pause" else "Lecture"
                                )
                            }
                            IconButton(
                                onClick = { expanded = true },
                                modifier = Modifier.size(48.dp).testTag("floating_player_expand")
                            ) {
                                Icon(Icons.Default.OpenInFull, contentDescription = "Agrandir le lecteur flottant")
                            }
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(3.dp)
                        )
                    }
                } else {
                    // Expanded smart player card
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                MiniEqualizerBars(isPlaying = playback.isPlaying)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(
                                            text = "Slot ${playback.activeSlot.ifBlank { "A" }}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val fmtInfo = activeTrack?.let {
                                    val sr = "%.1f".format(Locale.US, it.sampleRate / 1000.0)
                                    val bd = if (it.bitDepth > 0) "${it.bitDepth}b" else "Lossy"
                                    "${it.format.uppercase(Locale.ROOT)} · $sr kHz · $bd"
                                } ?: "Audio Studio"
                                val metricInfo = if (lufs != null || tp != null) {
                                    " · ${lufs?.let { "%.1f LUFS".format(Locale.US, it) } ?: ""} ${tp?.let { "/ %.1f dB".format(Locale.US, it) } ?: ""}"
                                } else ""
                                Text(
                                    text = "$fmtInfo$metricInfo",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { expanded = false },
                                modifier = Modifier.size(48.dp).testTag("floating_player_collapse")
                            ) {
                                Icon(Icons.Default.CloseFullscreen, contentDescription = "Réduire le lecteur")
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(48.dp).testTag("floating_player_dismiss")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Fermer le lecteur flottant")
                            }
                        }

                        // Next in queue pill if available
                        if (!nextTrackTitle.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.QueueMusic,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "À suivre : $nextTrackTitle",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // Seek slider
                        Column {
                            Slider(
                                value = progress,
                                onValueChange = { frac -> onSeek((frac * durationMs).toInt()) },
                                modifier = Modifier.fillMaxWidth().testTag("floating_player_seek")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    formatTimeMs(playback.positionMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    formatTimeMs(playback.durationMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Volume Slider + quick Mute
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(
                                onClick = { onVolumeChange(if (volume > 0.01f) 0f else 1.0f) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_mute")
                            ) {
                                Icon(
                                    imageVector = when {
                                        volume <= 0.01f -> Icons.AutoMirrored.Filled.VolumeOff
                                        volume < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                                        else -> Icons.AutoMirrored.Filled.VolumeUp
                                    },
                                    contentDescription = if (volume <= 0.01f) "Rétablir le son" else "Couper le son",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = volume.coerceIn(0f, 1f),
                                onValueChange = onVolumeChange,
                                valueRange = 0f..1f,
                                modifier = Modifier.weight(1f).testTag("floating_player_volume_slider")
                            )
                            Text(
                                text = "${(volume * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.widthIn(min = 34.dp)
                            )
                        }

                        // Transport controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onPrev, modifier = Modifier.size(48.dp).testTag("floating_player_prev")) {
                                Icon(Icons.Default.SkipPrevious, contentDescription = "Piste précédente")
                            }
                            IconButton(
                                onClick = { onSeek((playback.positionMs - 10_000).coerceAtLeast(0)) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_back10")
                            ) {
                                Icon(Icons.Default.Replay10, contentDescription = "Reculer de 10 secondes")
                            }
                            FilledIconButton(
                                onClick = onTogglePause,
                                modifier = Modifier.size(48.dp).testTag("floating_player_play_pause_exp")
                            ) {
                                Icon(
                                    imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (playback.isPlaying) "Pause" else "Lecture"
                                )
                            }
                            IconButton(
                                onClick = { onSeek((playback.positionMs + 10_000).coerceAtMost(durationMs)) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_fwd10")
                            ) {
                                Icon(Icons.Default.Forward10, contentDescription = "Avancer de 10 secondes")
                            }
                            IconButton(onClick = onNext, modifier = Modifier.size(48.dp).testTag("floating_player_next")) {
                                Icon(Icons.Default.SkipNext, contentDescription = "Piste suivante")
                            }
                        }

                        // Smart chips: Speed, Shuffle, Repeat, Module shortcuts (Analyze, LIVE EQ, Visualizer, Quick Actions)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AssistChip(
                                onClick = onCycleSpeed,
                                label = { Text("${"%.2gx".format(Locale.US, playback.playbackSpeed)}", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("floating_player_speed")
                            )
                            FilterChip(
                                selected = shuffleEnabled,
                                onClick = onToggleShuffle,
                                label = { Icon(Icons.Default.Shuffle, contentDescription = "Aléatoire", modifier = Modifier.size(16.dp)) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                            FilterChip(
                                selected = repeatMode != RepeatMode.OFF,
                                onClick = onCycleRepeat,
                                label = {
                                    Icon(
                                        if (repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                        contentDescription = "Répéter",
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                            Spacer(Modifier.weight(1f))
                            FilledTonalIconButton(
                                onClick = { onOpenModule(ModuleType.ANALYZE) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_analyze")
                            ) {
                                Icon(Icons.Default.Analytics, contentDescription = "Analyser cette piste")
                            }
                            FilledTonalIconButton(
                                onClick = { onOpenModule(ModuleType.LIVE_CONSOLE) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_live_console")
                            ) {
                                Icon(Icons.Default.Equalizer, contentDescription = "Ouvrir LIVE Console")
                            }
                            FilledTonalIconButton(
                                onClick = { onOpenModule(ModuleType.VISUALIZER_STUDIO) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_visualizer")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = "Ouvrir le Visualiseur")
                            }
                            FilledTonalIconButton(
                                onClick = { onOpenModule(ModuleType.QUICK_ACTIONS) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_quick_actions")
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = "Ouvrir Quick Actions")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniEqualizerBars(isPlaying: Boolean) {
    val transition = rememberInfiniteTransition(label = "mini_eq")
    val bar1 by transition.animateFloat(
        initialValue = 0.3f,
        targetValue = if (isPlaying) 1.0f else 0.35f,
        animationSpec = infiniteRepeatable(tween(420), AnimRepeatMode.Reverse),
        label = "b1"
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = if (isPlaying) 0.25f else 0.5f,
        animationSpec = infiniteRepeatable(tween(340), AnimRepeatMode.Reverse),
        label = "b2"
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = if (isPlaying) 0.95f else 0.4f,
        animationSpec = infiniteRepeatable(tween(510), AnimRepeatMode.Reverse),
        label = "b3"
    )
    Row(
        modifier = Modifier.height(18.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        listOf(bar1, bar2, bar3).forEach { frac ->
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight(frac.coerceIn(0.2f, 1f))
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onPrimaryContainer)
            )
        }
    }
}

private fun formatTimeMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%d:%02d", min, sec)
}
