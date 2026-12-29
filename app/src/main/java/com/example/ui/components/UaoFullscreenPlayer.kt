package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.core.metadata.TrackArtworkCache
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AudioTrackItem
import com.example.core.models.FullscreenPlayerMode
import com.example.core.models.ModuleType
import com.example.core.playback.RepeatMode
import com.example.core.playback.SleepTimerOption
import com.example.core.playback.UnifiedPlayerState
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified Full-Screen Player (Phase 2):
 * Single UI backed directly by [UnifiedPlayerState] / [com.example.core.playback.AbAudioPlayer].
 * Replaces both VlcPlayerDialog and V9NowPlayingDialog with zero duplicated audio engine or queue state.
 *
 * 3 distinct modes with persistent selector at top (switching never interrupts playback):
 * - [FullscreenPlayerMode.COVER] : Large artwork, WCAG-safe tinted backdrop, real waveform/slider, full controls, swipe L/R.
 * - [FullscreenPlayerMode.LIST]  : Queue with thumbnails, durations, remaining time, reorder, remove + Undo, save playlist.
 * - [FullscreenPlayerMode.DETAIL]: Real metadata & analysis metrics ("Not analyzed" + Analyze button), studio shortcuts.
 */
@Composable
fun UaoFullscreenPlayer(
    state: UnifiedPlayerState,
    tracks: List<AudioTrackItem>,
    onChangeMode: (FullscreenPlayerMode) -> Unit,
    onTogglePause: () -> Unit,
    onSeek: (Int) -> Unit,
    onSkipDelta: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleFavorite: (AudioTrackItem) -> Unit,
    onSetSleepTimer: (SleepTimerOption) -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onUndoRemoveFromQueue: () -> Unit,
    onDismissQueueUndo: () -> Unit,
    onSaveQueueAsPlaylist: (String) -> Unit,
    onOpenModule: (ModuleType, AudioTrackItem?) -> Unit,
    onOpenLibrary: () -> Unit,
    onDismiss: () -> Unit
) {
    val reduceMotion = rememberReduceMotion()
    val baseSurface = MaterialTheme.colorScheme.surface
    var tintArgb by remember(state.artworkPath) { mutableStateOf<Int?>(null) }

    LaunchedEffect(state.artworkPath) {
        tintArgb = TrackArtworkCache.extractDominantTint(state.artworkPath)
    }

    val safeTopColor = remember(tintArgb, baseSurface) {
        TrackArtworkCache.safeBackdropColor(tintArgb, baseSurface, strength = 0.24f)
    }

    var showSleepMenu by remember { mutableStateOf(false) }
    var showSavePlaylistDialog by remember { mutableStateOf(false) }
    var verticalDragAccum by remember { mutableFloatStateOf(0f) }

    BackHandler(onBack = onDismiss)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (state.fullscreenMode == FullscreenPlayerMode.COVER) {
                        Brush.verticalGradient(listOf(safeTopColor, baseSurface))
                    } else {
                        Brush.verticalGradient(listOf(baseSurface, baseSurface))
                    }
                )
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("uao_fullscreen_player")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Header: Minimize + 3-Mode Selector + Sleep Timer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .pointerInput(onDismiss) {
                            detectVerticalDragGestures(
                                onDragStart = { verticalDragAccum = 0f },
                                onDragEnd = {
                                    if (verticalDragAccum > 110f) onDismiss()
                                    verticalDragAccum = 0f
                                },
                                onDragCancel = { verticalDragAccum = 0f },
                                onVerticalDrag = { _, dy -> if (dy > 0f) verticalDragAccum += dy }
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UaoIconButton(
                        icon = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.player_minimize),
                        onClick = onDismiss,
                        modifier = Modifier.testTag("fullscreen_minimize_btn")
                    )

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FullscreenModeChip(
                            label = stringResource(R.string.player_mode_cover),
                            selected = state.fullscreenMode == FullscreenPlayerMode.COVER,
                            onClick = { onChangeMode(FullscreenPlayerMode.COVER) },
                            modifier = Modifier.weight(1f).testTag("player_mode_cover")
                        )
                        FullscreenModeChip(
                            label = stringResource(R.string.player_mode_list),
                            selected = state.fullscreenMode == FullscreenPlayerMode.LIST,
                            onClick = { onChangeMode(FullscreenPlayerMode.LIST) },
                            modifier = Modifier.weight(1f).testTag("player_mode_list")
                        )
                        FullscreenModeChip(
                            label = stringResource(R.string.player_mode_detail),
                            selected = state.fullscreenMode == FullscreenPlayerMode.DETAIL,
                            onClick = { onChangeMode(FullscreenPlayerMode.DETAIL) },
                            modifier = Modifier.weight(1f).testTag("player_mode_detail")
                        )
                    }

                    Box {
                        UaoIconButton(
                            icon = if (state.sleepTimer.isActive) Icons.Default.Bedtime else Icons.Default.BedtimeOff,
                            contentDescription = stringResource(R.string.player_sleep_timer),
                            onClick = { showSleepMenu = true },
                            selected = state.sleepTimer.isActive,
                            stateDescriptionText = if (state.sleepTimer.isActive) {
                                if (state.sleepTimer.stopAtEndOfTrack) stringResource(R.string.player_sleep_end_track)
                                else formatDuration(state.sleepTimer.remainingMs)
                            } else stringResource(R.string.player_sleep_off),
                            modifier = Modifier.testTag("fullscreen_sleep_timer_btn")
                        )
                        DropdownMenu(
                            expanded = showSleepMenu,
                            onDismissRequest = { showSleepMenu = false }
                        ) {
                            SleepTimerOption.entries.forEach { opt ->
                                val label = when (opt) {
                                    SleepTimerOption.OFF -> stringResource(R.string.player_sleep_off)
                                    SleepTimerOption.END_OF_TRACK -> stringResource(R.string.player_sleep_end_track)
                                    else -> stringResource(R.string.player_sleep_minutes, ((opt.durationMs ?: 0L) / 60_000L).toInt())
                                }
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    leadingIcon = if (state.sleepTimer.option == opt) {
                                        { Icon(Icons.Default.Check, contentDescription = null) }
                                    } else null,
                                    onClick = {
                                        showSleepMenu = false
                                        onSetSleepTimer(opt)
                                    }
                                )
                            }
                        }
                    }
                }

                // Error banner (real errors only)
                state.playback.error?.let { err ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Main mode body — playback continues undisturbed when switching modes
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (reduceMotion) {
                        ModeContentBody(
                            mode = state.fullscreenMode,
                            state = state,
                            tracks = tracks,
                            onTogglePause = onTogglePause,
                            onSeek = onSeek,
                            onSkipDelta = onSkipDelta,
                            onPrev = onPrev,
                            onNext = onNext,
                            onToggleShuffle = onToggleShuffle,
                            onCycleRepeat = onCycleRepeat,
                            onSelectSpeed = onSelectSpeed,
                            onVolumeChange = onVolumeChange,
                            onToggleFavorite = onToggleFavorite,
                            onPlayQueueIndex = onPlayQueueIndex,
                            onMoveQueueItem = onMoveQueueItem,
                            onRemoveFromQueue = onRemoveFromQueue,
                            onUndoRemoveFromQueue = onUndoRemoveFromQueue,
                            onDismissQueueUndo = onDismissQueueUndo,
                            onRequestSavePlaylist = { showSavePlaylistDialog = true },
                            onOpenModule = { mod, tr ->
                                onDismiss()
                                onOpenModule(mod, tr)
                            },
                            onOpenLibrary = {
                                onDismiss()
                                onOpenLibrary()
                            }
                        )
                    } else {
                        AnimatedContent(
                            targetState = state.fullscreenMode,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "fullscreen_mode_switch"
                        ) { targetMode ->
                            ModeContentBody(
                                mode = targetMode,
                                state = state,
                                tracks = tracks,
                                onTogglePause = onTogglePause,
                                onSeek = onSeek,
                                onSkipDelta = onSkipDelta,
                                onPrev = onPrev,
                                onNext = onNext,
                                onToggleShuffle = onToggleShuffle,
                                onCycleRepeat = onCycleRepeat,
                                onSelectSpeed = onSelectSpeed,
                                onVolumeChange = onVolumeChange,
                                onToggleFavorite = onToggleFavorite,
                                onPlayQueueIndex = onPlayQueueIndex,
                                onMoveQueueItem = onMoveQueueItem,
                                onRemoveFromQueue = onRemoveFromQueue,
                                onUndoRemoveFromQueue = onUndoRemoveFromQueue,
                                onDismissQueueUndo = onDismissQueueUndo,
                                onRequestSavePlaylist = { showSavePlaylistDialog = true },
                                onOpenModule = { mod, tr ->
                                    onDismiss()
                                    onOpenModule(mod, tr)
                                },
                                onOpenLibrary = {
                                    onDismiss()
                                    onOpenLibrary()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSavePlaylistDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSavePlaylistDialog = false },
            title = { Text(stringResource(R.string.player_queue_save_playlist)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(stringResource(R.string.player_playlist_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("save_queue_playlist_input")
                )
            },
            confirmButton = {
                Button(onClick = {
                    onSaveQueueAsPlaylist(name)
                    showSavePlaylistDialog = false
                }) { Text(stringResource(R.string.player_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showSavePlaylistDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun FullscreenModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ModeContentBody(
    mode: FullscreenPlayerMode,
    state: UnifiedPlayerState,
    tracks: List<AudioTrackItem>,
    onTogglePause: () -> Unit,
    onSeek: (Int) -> Unit,
    onSkipDelta: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleFavorite: (AudioTrackItem) -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onUndoRemoveFromQueue: () -> Unit,
    onDismissQueueUndo: () -> Unit,
    onRequestSavePlaylist: () -> Unit,
    onOpenModule: (ModuleType, AudioTrackItem?) -> Unit,
    onOpenLibrary: () -> Unit
) {
    when (mode) {
        FullscreenPlayerMode.COVER -> CoverPlayerPane(
            state = state,
            onTogglePause = onTogglePause,
            onSeek = onSeek,
            onSkipDelta = onSkipDelta,
            onPrev = onPrev,
            onNext = onNext,
            onToggleShuffle = onToggleShuffle,
            onCycleRepeat = onCycleRepeat,
            onSelectSpeed = onSelectSpeed,
            onVolumeChange = onVolumeChange,
            onToggleFavorite = onToggleFavorite,
            onOpenLibrary = onOpenLibrary
        )
        FullscreenPlayerMode.LIST -> QueuePlayerPane(
            state = state,
            tracks = tracks,
            onPlayQueueIndex = onPlayQueueIndex,
            onMoveQueueItem = onMoveQueueItem,
            onRemoveFromQueue = onRemoveFromQueue,
            onUndoRemoveFromQueue = onUndoRemoveFromQueue,
            onDismissQueueUndo = onDismissQueueUndo,
            onRequestSavePlaylist = onRequestSavePlaylist,
            onOpenLibrary = onOpenLibrary
        )
        FullscreenPlayerMode.DETAIL -> DetailPlayerPane(
            state = state,
            onOpenModule = onOpenModule,
            onOpenLibrary = onOpenLibrary
        )
    }
}

@Composable
private fun CoverPlayerPane(
    state: UnifiedPlayerState,
    onTogglePause: () -> Unit,
    onSeek: (Int) -> Unit,
    onSkipDelta: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleFavorite: (AudioTrackItem) -> Unit,
    onOpenLibrary: () -> Unit
) {
    if (!state.hasActiveTrack) {
        UaoEmptyState(
            icon = Icons.Default.MusicNote,
            title = stringResource(R.string.player_no_track),
            subtitle = stringResource(R.string.player_no_track_hint),
            actionLabel = stringResource(R.string.player_open_library),
            onAction = onOpenLibrary
        )
        return
    }

    val scroll = rememberScrollState()
    val unknownArtist = stringResource(R.string.player_unknown_artist)
    val unknownAlbum = stringResource(R.string.player_unknown_album)
    val displayTitle = state.displayTitle.ifBlank { stringResource(R.string.player_no_track) }
    val displayArtist = state.displayArtist.ifBlank { unknownArtist }
    val displayAlbum = state.displayAlbum.ifBlank { unknownAlbum }

    var isSeeking by remember { mutableStateOf(false) }
    var dragPosMs by remember { mutableFloatStateOf(0f) }
    var hDragAccum by remember { mutableFloatStateOf(0f) }

    val durationMs = state.durationMs.coerceAtLeast(1)
    val shownPosMs = if (isSeeking) dragPosMs.toInt() else state.positionMs.coerceIn(0, durationMs)
    val progress = (shownPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag("player_pane_cover"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Large Artwork with optional horizontal swipe Left/Right = Next/Prev
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 320.dp)
                .aspectRatio(1f)
                .pointerInput(onNext, onPrev) {
                    detectHorizontalDragGestures(
                        onDragStart = { hDragAccum = 0f },
                        onDragEnd = {
                            if (hDragAccum < -100f) onNext()
                            else if (hDragAccum > 100f) onPrev()
                            hDragAccum = 0f
                        },
                        onDragCancel = { hDragAccum = 0f },
                        onHorizontalDrag = { _, dx -> hDragAccum += dx }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            TrackArtworkImage(
                audioPath = state.activeTrack?.filePath ?: state.playback.activePath,
                fallbackSeed = state.displayAlbum.ifBlank { displayTitle },
                contentDescription = displayTitle,
                artworkPathOverride = state.artworkPath,
                shape = RoundedCornerShape(24.dp),
                iconSize = 72.dp,
                targetSizePx = 768,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Title, Artist, Album + One-Tap Favorite
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$displayArtist · $displayAlbum",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            state.activeTrack?.let { tr ->
                UaoIconButton(
                    icon = if (tr.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = stringResource(
                        if (tr.isFavorite) R.string.player_favorite_remove else R.string.player_favorite_add
                    ),
                    onClick = { onToggleFavorite(tr) },
                    tint = if (tr.isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    stateDescriptionText = stringResource(
                        if (tr.isFavorite) R.string.player_favorite_remove else R.string.player_favorite_add
                    ),
                    modifier = Modifier.testTag("fullscreen_favorite_btn")
                )
            }
        }

        // Real extracted waveform (never fake/animated) shown ONLY when peaks actually exist
        state.waveformPeaks?.takeIf { it.isNotEmpty() }?.let { peaks ->
            val playedColor = MaterialTheme.colorScheme.primary
            val unplayedColor = MaterialTheme.colorScheme.outlineVariant
            val waveDesc = stringResource(R.string.player_waveform_label)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .semantics { contentDescription = waveDesc }
                    .testTag("player_real_waveform")
            ) {
                val count = peaks.size
                val slotW = size.width / count.toFloat()
                val barW = (slotW * 0.62f).coerceAtLeast(2f)
                val midY = size.height / 2f
                val activeCutoff = (progress * count).toInt()
                for (i in 0 until count) {
                    val h = (peaks[i].coerceIn(0.06f, 1f) * size.height * 0.88f).coerceAtLeast(4f)
                    drawRoundRect(
                        color = if (i <= activeCutoff) playedColor else unplayedColor,
                        topLeft = Offset(i * slotW + (slotW - barW) / 2f, midY - h / 2f),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                }
            }
        }

        // Seek Slider + Monospace timestamps
        Column(modifier = Modifier.fillMaxWidth()) {
            Slider(
                value = shownPosMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                onValueChange = {
                    isSeeking = true
                    dragPosMs = it
                },
                onValueChangeFinished = {
                    isSeeking = false
                    onSeek(dragPosMs.toInt())
                },
                valueRange = 0f..durationMs.toFloat(),
                modifier = Modifier.fillMaxWidth().testTag("fullscreen_seek_slider")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration(shownPosMs.toLong()),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.sleepTimer.isActive) {
                    Text(
                        text = if (state.sleepTimer.stopAtEndOfTrack) {
                            stringResource(R.string.player_sleep_end_track)
                        } else {
                            formatDuration(state.sleepTimer.remainingMs)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = formatDuration(state.durationMs.toLong()),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Primary Transport Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            UaoIconButton(
                icon = Icons.Default.Shuffle,
                contentDescription = stringResource(R.string.player_shuffle),
                onClick = onToggleShuffle,
                selected = state.shuffleEnabled,
                stateDescriptionText = stringResource(
                    if (state.shuffleEnabled) R.string.player_shuffle_on else R.string.player_shuffle_off
                ),
                modifier = Modifier.testTag("fullscreen_shuffle_btn")
            )
            UaoIconButton(
                icon = Icons.Default.SkipPrevious,
                contentDescription = stringResource(R.string.player_prev),
                onClick = onPrev,
                modifier = Modifier.testTag("fullscreen_prev_btn")
            )
            UaoIconButton(
                icon = Icons.Default.Replay10,
                contentDescription = stringResource(R.string.player_replay_10),
                onClick = { onSkipDelta(-10_000) },
                modifier = Modifier.testTag("fullscreen_back10_btn")
            )
            FilledIconButton(
                onClick = onTogglePause,
                modifier = Modifier
                    .size(64.dp)
                    .testTag("fullscreen_play_pause_btn"),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = stringResource(if (state.isPlaying) R.string.cd_pause else R.string.cd_play),
                    modifier = Modifier.size(34.dp)
                )
            }
            UaoIconButton(
                icon = Icons.Default.Forward10,
                contentDescription = stringResource(R.string.player_forward_10),
                onClick = { onSkipDelta(10_000) },
                modifier = Modifier.testTag("fullscreen_fwd10_btn")
            )
            UaoIconButton(
                icon = Icons.Default.SkipNext,
                contentDescription = stringResource(R.string.player_next),
                onClick = onNext,
                modifier = Modifier.testTag("fullscreen_next_btn")
            )
            val repeatDesc = when (state.repeatMode) {
                RepeatMode.OFF -> stringResource(R.string.player_repeat_off)
                RepeatMode.ALL -> stringResource(R.string.player_repeat_all)
                RepeatMode.ONE -> stringResource(R.string.player_repeat_one)
            }
            UaoIconButton(
                icon = if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                contentDescription = repeatDesc,
                onClick = onCycleRepeat,
                selected = state.repeatMode != RepeatMode.OFF,
                stateDescriptionText = repeatDesc,
                modifier = Modifier.testTag("fullscreen_repeat_btn")
            )
        }

        // Speed chips (real PlaybackParams)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.player_speed),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                val selected = kotlin.math.abs(state.speed - spd) < 0.02f
                UaoStatusChip(
                    label = String.format(Locale.US, "%.2gx", spd),
                    selected = selected,
                    onClick = { onSelectSpeed(spd) },
                    modifier = Modifier.testTag("fullscreen_speed_$spd")
                )
            }
        }

        // Volume slider + Mute
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            UaoIconButton(
                icon = when {
                    state.volume <= 0.01f -> Icons.AutoMirrored.Filled.VolumeOff
                    state.volume < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                    else -> Icons.AutoMirrored.Filled.VolumeUp
                },
                contentDescription = stringResource(
                    if (state.volume <= 0.01f) R.string.player_unmute else R.string.player_mute
                ),
                onClick = { onVolumeChange(if (state.volume > 0.01f) 0f else 1f) },
                modifier = Modifier.testTag("fullscreen_mute_btn")
            )
            Slider(
                value = state.volume.coerceIn(0f, 1f),
                onValueChange = onVolumeChange,
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f).testTag("fullscreen_volume_slider")
            )
            Text(
                text = "${(state.volume * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(min = 40.dp),
                textAlign = TextAlign.End
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QueuePlayerPane(
    state: UnifiedPlayerState,
    tracks: List<AudioTrackItem>,
    onPlayQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onUndoRemoveFromQueue: () -> Unit,
    onDismissQueueUndo: () -> Unit,
    onRequestSavePlaylist: () -> Unit,
    onOpenLibrary: () -> Unit
) {
    val tracksById = remember(tracks) { tracks.associateBy { it.id } }
    val remainingMs = remember(state.queueTrackIds, state.queueCurrentIndex, state.positionMs, tracksById) {
        state.remainingQueueDurationMs(tracksById)
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("player_pane_list")
    ) {
        // Queue summary header + Save as Playlist + Jump to Current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stringResource(R.string.player_queue_title)} (${state.queueTrackIds.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.player_queue_remaining, formatDuration(remainingMs)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.queueCurrentIndex in state.queueTrackIds.indices) {
                UaoIconButton(
                    icon = Icons.Default.MyLocation,
                    contentDescription = stringResource(R.string.player_queue_jump_current),
                    onClick = {
                        scope.launch {
                            listState.animateScrollToItem(state.queueCurrentIndex.coerceAtLeast(0))
                        }
                    },
                    modifier = Modifier.testTag("queue_jump_current_btn")
                )
            }
            if (state.queueTrackIds.isNotEmpty()) {
                UaoIconButton(
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    contentDescription = stringResource(R.string.player_queue_save_playlist),
                    onClick = onRequestSavePlaylist,
                    modifier = Modifier.testTag("queue_save_playlist_btn")
                )
            }
        }

        // Undo removal banner
        if (state.canUndoQueueRemoval && !state.lastRemovedTrackTitle.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .testTag("queue_undo_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.player_queue_removed, state.lastRemovedTrackTitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onUndoRemoveFromQueue,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("queue_undo_btn")
                    ) {
                        Text(stringResource(R.string.player_queue_undo))
                    }
                    UaoIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = stringResource(R.string.floating_close),
                        onClick = onDismissQueueUndo
                    )
                }
            }
        }

        if (state.queueTrackIds.isEmpty()) {
            UaoEmptyState(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                title = stringResource(R.string.player_queue_empty),
                subtitle = stringResource(R.string.player_queue_empty_hint),
                actionLabel = stringResource(R.string.player_open_library),
                onAction = onOpenLibrary
            )
        } else {
            val unknownArtist = stringResource(R.string.player_unknown_artist)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = state.queueTrackIds,
                    key = { index, trackId -> "${trackId}_$index" }
                ) { idx, trackId ->
                    val tr = tracksById[trackId]
                    val isCurrent = idx == state.queueCurrentIndex
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                        border = if (isCurrent) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onPlayQueueIndex(idx) }
                            .testTag("queue_item_$idx")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TrackArtworkImage(
                                track = tr,
                                contentDescription = null,
                                shape = RoundedCornerShape(8.dp),
                                iconSize = 18.dp,
                                targetSizePx = 96,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr?.displayName ?: "#$trackId",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${tr?.artist?.ifBlank { unknownArtist } ?: unknownArtist} · ${formatDuration(tr?.durationMs ?: 0L)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (idx > 0) {
                                UaoIconButton(
                                    icon = Icons.Default.ArrowUpward,
                                    contentDescription = stringResource(R.string.player_queue_move_up),
                                    onClick = { onMoveQueueItem(idx, idx - 1) }
                                )
                            }
                            if (idx < state.queueTrackIds.lastIndex) {
                                UaoIconButton(
                                    icon = Icons.Default.ArrowDownward,
                                    contentDescription = stringResource(R.string.player_queue_move_down),
                                    onClick = { onMoveQueueItem(idx, idx + 1) }
                                )
                            }
                            UaoIconButton(
                                icon = Icons.Default.RemoveCircleOutline,
                                contentDescription = stringResource(R.string.player_queue_remove),
                                onClick = { onRemoveFromQueue(idx) },
                                modifier = Modifier.testTag("queue_remove_$idx")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailPlayerPane(
    state: UnifiedPlayerState,
    onOpenModule: (ModuleType, AudioTrackItem?) -> Unit,
    onOpenLibrary: () -> Unit
) {
    val tr = state.activeTrack
    if (tr == null) {
        UaoEmptyState(
            icon = Icons.Default.Info,
            title = stringResource(R.string.player_no_track),
            subtitle = stringResource(R.string.player_no_track_hint),
            actionLabel = stringResource(R.string.player_open_library),
            onAction = onOpenLibrary
        )
        return
    }

    val notAnalyzed = stringResource(R.string.player_detail_not_analyzed)
    val unknownArtist = stringResource(R.string.player_unknown_artist)
    val unknownAlbum = stringResource(R.string.player_unknown_album)
    val importedFormatted = remember(tr.importedAt) {
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(tr.importedAt))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("player_pane_detail"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header card with artwork
        UaoStudioCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TrackArtworkImage(
                    track = tr,
                    contentDescription = tr.displayName,
                    artworkPathOverride = state.artworkPath,
                    shape = RoundedCornerShape(14.dp),
                    targetSizePx = 256,
                    modifier = Modifier.size(64.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tr.artist.ifBlank { unknownArtist },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Studio shortcuts
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UaoSecondaryButton(
                text = stringResource(R.string.player_shortcut_analyze),
                icon = Icons.Default.Analytics,
                onClick = { onOpenModule(ModuleType.ANALYZE, tr) },
                modifier = Modifier.testTag("detail_shortcut_analyze")
            )
            UaoSecondaryButton(
                text = stringResource(R.string.player_shortcut_master),
                icon = Icons.Default.Tune,
                onClick = { onOpenModule(ModuleType.MASTER, tr) },
                modifier = Modifier.testTag("detail_shortcut_master")
            )
            UaoSecondaryButton(
                text = stringResource(R.string.player_shortcut_metadata),
                icon = Icons.AutoMirrored.Filled.Label,
                onClick = { onOpenModule(ModuleType.METADATA, tr) },
                modifier = Modifier.testTag("detail_shortcut_metadata")
            )
            UaoSecondaryButton(
                text = stringResource(R.string.player_shortcut_cover),
                icon = Icons.Default.Palette,
                onClick = { onOpenModule(ModuleType.COVER_STUDIO, tr) },
                modifier = Modifier.testTag("detail_shortcut_cover")
            )
        }

        // Acoustic Measurements (shows "Not analyzed" + Analyze button if missing)
        UaoStudioCard {
            DetailMetricRow(
                label = stringResource(R.string.player_detail_lufs),
                value = tr.lastLufs?.let { String.format(Locale.US, "%.1f LUFS", it) } ?: notAnalyzed,
                missing = tr.lastLufs == null,
                onAnalyze = { onOpenModule(ModuleType.ANALYZE, tr) }
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            DetailMetricRow(
                label = stringResource(R.string.player_detail_true_peak),
                value = tr.lastTruePeakDb?.let { String.format(Locale.US, "%.1f dBTP", it) } ?: notAnalyzed,
                missing = tr.lastTruePeakDb == null,
                onAnalyze = { onOpenModule(ModuleType.ANALYZE, tr) }
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            DetailMetricRow(
                label = stringResource(R.string.player_detail_clipping),
                value = tr.lastClippingCount?.toString() ?: notAnalyzed,
                missing = tr.lastClippingCount == null,
                onAnalyze = { onOpenModule(ModuleType.ANALYZE, tr) }
            )
        }

        // File & Technical Metadata
        UaoStudioCard {
            DetailInfoRow(stringResource(R.string.player_detail_artist), tr.artist.ifBlank { unknownArtist })
            DetailInfoRow(stringResource(R.string.player_detail_album), tr.album.ifBlank { unknownAlbum })
            DetailInfoRow(stringResource(R.string.player_detail_genre), tr.genre.ifBlank { "—" })
            DetailInfoRow(stringResource(R.string.player_detail_duration), formatDuration(tr.durationMs))
            DetailInfoRow(stringResource(R.string.player_detail_format), tr.format.uppercase(Locale.ROOT))
            DetailInfoRow(stringResource(R.string.player_detail_codec), tr.codec.ifBlank { "—" })
            DetailInfoRow(stringResource(R.string.player_detail_sample_rate), "${tr.sampleRate} Hz")
            DetailInfoRow(stringResource(R.string.player_detail_bit_depth), if (tr.bitDepth > 0) "${tr.bitDepth}-bit" else "—")
            DetailInfoRow(stringResource(R.string.player_detail_channels), "${tr.channels} ch")
            DetailInfoRow(stringResource(R.string.player_detail_size), formatBytes(tr.sizeBytes))
            DetailInfoRow(stringResource(R.string.player_detail_imported), importedFormatted)
            DetailInfoRow(stringResource(R.string.player_detail_plays), tr.playCount.toString())
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DetailMetricRow(
    label: String,
    value: String,
    missing: Boolean,
    onAnalyze: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontFamily = if (missing) FontFamily.Default else FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = if (missing) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
            )
        }
        if (missing) {
            UaoSecondaryButton(
                text = stringResource(R.string.player_detail_analyze_now),
                onClick = onAnalyze
            )
        }
    }
}

@Composable
private fun DetailInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.55f)
        )
    }
}
