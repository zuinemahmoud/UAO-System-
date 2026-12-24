package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
 * Zero duplicate MediaPlayer instances. Respects navigationBarsPadding and 48.dp touch targets.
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
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val maxDragUpPx = with(density) { (maxHeight - 210.dp).toPx().coerceAtLeast(0f) }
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
                .widthIn(max = 360.dp)
                .shadow(10.dp, RoundedCornerShape(20.dp))
                .border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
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
                    // Compact floating pill
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expanded = true }
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (playback.isPlaying) Icons.Default.GraphicEq else Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatTimeMs(playback.positionMs)} / ${formatTimeMs(playback.durationMs)} · ${"%.2fx".format(Locale.US, playback.playbackSpeed)}",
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
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Album,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val fmtInfo = activeTrack?.let { "${it.format.uppercase(Locale.ROOT)} · ${it.sampleRate / 1000} kHz" } ?: "Slot ${playback.activeSlot}"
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

                        // Smart chips: Speed, Shuffle, Repeat, Module shortcuts
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                onClick = { onOpenModule(ModuleType.VISUALIZER_STUDIO) },
                                modifier = Modifier.size(48.dp).testTag("floating_player_visualizer")
                            ) {
                                Icon(Icons.Default.ShowChart, contentDescription = "Ouvrir le Visualiseur")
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

private fun formatTimeMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%d:%02d", min, sec)
}
