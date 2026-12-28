package com.example.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.example.core.models.AudioTrackItem

/**
 * Legacy entry point kept only for source compatibility.
 * All playback and queue UI have been merged into
 * [com.example.ui.components.UaoFullscreenPlayer], backed by the single
 * shared [com.example.core.playback.AbAudioPlayer] and [com.example.core.playback.UnifiedPlayerState].
 * No second audio engine or simulated waveform is created here.
 */
@Deprecated(
    message = "Merged into UaoFullscreenPlayer backed by UnifiedPlayerState.",
    replaceWith = ReplaceWith("UaoFullscreenPlayer", "com.example.ui.components.UaoFullscreenPlayer")
)
@Composable
fun VlcPlayerDialog(
    tracks: List<AudioTrackItem>,
    initialTrack: AudioTrackItem?,
    onPlayTrack: (AudioTrackItem) -> Unit,
    onDismissRequest: () -> Unit
) {
    LaunchedEffect(initialTrack?.id) {
        val target = initialTrack ?: tracks.firstOrNull()
        if (target != null) {
            onPlayTrack(target)
        }
        onDismissRequest()
    }
}
