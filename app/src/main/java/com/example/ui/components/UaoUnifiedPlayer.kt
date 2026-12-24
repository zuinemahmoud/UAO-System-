package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.AudioTrackItem
import com.example.core.models.PlayerPresentationMode
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.PlaybackState

@Composable
fun UaoUnifiedPlayer(
    player: AbAudioPlayer? = null,
    playback: PlaybackState? = null,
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
    modifier: Modifier = Modifier
) {
    val playerStateFlow = player?.state
    val collectedState = if (playerStateFlow != null) {
        playerStateFlow.collectAsState().value
    } else {
        null
    }
    val playbackState = playback ?: collectedState ?: PlaybackState()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Audiotrack,
                        contentDescription = "Lecteur UAO",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = playbackState.activeLabel.ifBlank { "Aucune piste en lecture" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Slot ${playbackState.activeSlot} · ${mode.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (queueTrackIds.size > 1) {
                        IconButton(onClick = onPrev, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Précédent")
                        }
                    }
                    IconButton(
                        onClick = { if (player != null) player.stop() else onStop() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "Arrêter")
                    }
                    IconButton(
                        onClick = { if (player != null) player.togglePause() else onTogglePause() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pause" else "Lecture",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (queueTrackIds.size > 1) {
                        IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Suivant")
                        }
                    }
                }
            }

            if (playbackState.durationMs > 0) {
                Spacer(modifier = Modifier.height(4.dp))
                Slider(
                    value = playbackState.positionMs.toFloat().coerceIn(0f, playbackState.durationMs.toFloat()),
                    onValueChange = { newVal ->
                        if (player != null) player.seekTo(newVal.toInt()) else onSeek(newVal.toInt())
                    },
                    valueRange = 0f..playbackState.durationMs.toFloat().coerceAtLeast(1f),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
