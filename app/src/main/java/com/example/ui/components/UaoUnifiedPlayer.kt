package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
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
import com.example.R
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AudioTrackItem
import com.example.core.models.PlayerPresentationMode
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.PlaybackState
import com.example.core.playback.UnifiedPlayerState

/**
 * Unified Mini-Player Bar (Phase 3):
 * - Displays real artwork thumbnail, title, artist, elapsed/total time, Prev, Play/Pause, Next, thin progress bar.
 * - Zero technical jargon ("Slot A" removed).
 * - Tap info area to open Fullscreen Player; swipe down to hide without losing the queue.
 * - All controls honor >= 48.dp touch targets and TalkBack semantics.
 */
@Composable
fun UaoUnifiedPlayer(
    player: AbAudioPlayer? = null,
    playback: PlaybackState? = null,
    unifiedState: UnifiedPlayerState? = null,
    mode: PlayerPresentationMode = PlayerPresentationMode.MINI_BAR,
    tracks: List<AudioTrackItem> = emptyList(),
    queueTrackIds: List<Long> = emptyList(),
    queueCurrentIndex: Int = 0,
    repeatMode: Any? = null,
    shuffleEnabled: Boolean = false,
    volume: Float = 1f,
    onTogglePause: () -> Unit = {},
    onStop: () -> Unit = {},
    onSeek: (Int) -> Unit = {},
    onPrev: () -> Unit = {},
    onNext: () -> Unit = {},
    onToggleShuffle: () -> Unit = {},
    onCycleRepeat: () -> Unit = {},
    onCycleSpeed: () -> Unit = {},
    onVolumeChange: (Float) -> Unit = {},
    onChangeMode: (PlayerPresentationMode) -> Unit = {},
    onPlayQueueIndex: (Int) -> Unit = {},
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveFromQueue: (Int) -> Unit = {},
    onOpenFullscreen: () -> Unit = {},
    onHideMiniPlayer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val playerStateFlow = player?.state
    val collectedPlayback = playerStateFlow?.collectAsState()?.value
    val pb = unifiedState?.playback ?: playback ?: collectedPlayback ?: PlaybackState()
    val effectiveQueueIds = unifiedState?.queueTrackIds ?: queueTrackIds
    val effectiveQueueIdx = unifiedState?.queueCurrentIndex ?: queueCurrentIndex
    val activeTrack = unifiedState?.activeTrack
        ?: pb.activeTrackId?.let { id -> tracks.firstOrNull { it.id == id } }
        ?: effectiveQueueIds.getOrNull(effectiveQueueIdx)?.let { id -> tracks.firstOrNull { it.id == id } }
        ?: pb.activePath?.let { path -> tracks.firstOrNull { it.filePath == path } }

    val noTrackLabel = stringResource(R.string.player_no_track)
    val unknownArtist = stringResource(R.string.player_unknown_artist)
    val openFullscreenLabel = stringResource(R.string.player_open_fullscreen)
    val playingDesc = stringResource(R.string.player_state_playing)
    val pausedDesc = stringResource(R.string.player_state_paused)

    val title = pb.activeLabel.ifBlank { activeTrack?.displayName ?: noTrackLabel }
    val artist = activeTrack?.artist?.takeIf { it.isNotBlank() }
        ?: pb.activeArtist.takeIf { it.isNotBlank() }
        ?: unknownArtist
    val durationMs = pb.durationMs.takeIf { it > 0 }
        ?: activeTrack?.durationMs?.toInt()?.coerceAtLeast(0)
        ?: 0
    val positionMs = pb.positionMs.coerceIn(0, durationMs.coerceAtLeast(0))
    val progress = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val hasTrack = activeTrack != null || !pb.activePath.isNullOrBlank()

    var dragAccumY by remember { mutableFloatStateOf(0f) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(onHideMiniPlayer) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumY = 0f },
                    onDragEnd = {
                        if (dragAccumY > 96f) onHideMiniPlayer()
                        dragAccumY = 0f
                    },
                    onDragCancel = { dragAccumY = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        if (dragAmount > 0f) dragAccumY += dragAmount
                    }
                )
            }
            .testTag("uao_mini_player"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 4.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Isolated thin progress strip at the top edge
            if (pb.isPreparing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("mini_player_preparing"),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("mini_player_progress"),
                    color = if (pb.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 64.dp)
                    .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clickable { onOpenFullscreen() }
                        .semantics {
                            role = Role.Button
                            contentDescription = "$openFullscreenLabel: $title, $artist"
                            stateDescription = if (pb.isPlaying) playingDesc else pausedDesc
                        }
                        .padding(end = 4.dp)
                        .testTag("mini_player_open_fullscreen"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackArtworkImage(
                        audioPath = activeTrack?.filePath ?: pb.activePath,
                        fallbackSeed = activeTrack?.album?.ifBlank { title } ?: title,
                        contentDescription = null,
                        artworkPathOverride = pb.artworkPath,
                        shape = RoundedCornerShape(10.dp),
                        iconSize = 22.dp,
                        targetSizePx = 128,
                        modifier = Modifier.size(46.dp)
                    )

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val subText = when {
                                pb.error != null -> pb.error
                                pb.isPreparing && pb.usingCompatibilityDecode -> "Décodage compatibilité 16-bit…"
                                pb.isPreparing -> "Préparation audio…"
                                else -> artist
                            }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (pb.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (hasTrack && durationMs > 0 && pb.error == null) {
                                Text(
                                    text = "${formatDuration(positionMs.toLong())} / ${formatDuration(durationMs.toLong())}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Transport controls — strictly >= 48.dp touch targets
                UaoIconButton(
                    icon = Icons.Default.SkipPrevious,
                    contentDescription = stringResource(R.string.player_prev),
                    onClick = onPrev,
                    enabled = effectiveQueueIds.isNotEmpty() || hasTrack,
                    modifier = Modifier.testTag("mini_player_prev")
                )
                FilledIconButton(
                    onClick = { if (player != null) player.togglePause() else onTogglePause() },
                    enabled = hasTrack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("mini_player_play_pause")
                        .semantics {
                            stateDescription = if (pb.isPlaying) playingDesc else pausedDesc
                        },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (pb.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (pb.isPlaying) R.string.cd_pause else R.string.cd_play),
                        modifier = Modifier.size(26.dp)
                    )
                }
                UaoIconButton(
                    icon = Icons.Default.SkipNext,
                    contentDescription = stringResource(R.string.player_next),
                    onClick = onNext,
                    enabled = effectiveQueueIds.isNotEmpty() || hasTrack,
                    modifier = Modifier.testTag("mini_player_next")
                )
            }
        }
    }
}
