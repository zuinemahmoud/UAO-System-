package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.UnifiedPlayerState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Smart In-App Floating Player Button (Phase 4):
 * - Circular button with real album artwork thumbnail and circular progress ring.
 * - Subtle breathing pulse ONLY while playing (disabled when system reduced-motion is enabled).
 * - Tap: opens compact floating panel (title, artist, controls, favorite, open fullscreen player).
 * - Double tap: toggles Play/Pause immediately.
 * - Long press: opens quick actions menu (±10s, Analyze, Hide button).
 * - Draggable, snaps to nearest left/right edge, remembers normalized position across rotation/restart,
 *   and tucks halfway to the edge after 4s of inactivity.
 * - Avoids IME keyboard and bottom navigation insets; hidden when no active track.
 */
@Composable
fun BoxWithConstraintsScope.SmartFloatingPlayerButton(
    state: UnifiedPlayerState,
    initialNormX: Float,
    initialNormY: Float,
    onPositionSaved: (Float, Float) -> Unit,
    onTogglePause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSkipDelta: (Int) -> Unit,
    onToggleFavorite: (AudioTrackItem) -> Unit,
    onOpenFullscreen: () -> Unit,
    onOpenModule: (ModuleType, AudioTrackItem?) -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!state.hasActiveTrack) return

    val density = LocalDensity.current
    val reduceMotion = rememberReduceMotion()
    val buttonSizeDp = 60.dp
    val buttonSizePx = with(density) { buttonSizeDp.toPx() }
    val horizontalMarginPx = with(density) { 12.dp.toPx() }
    val bottomReservedPx = with(density) { 96.dp.toPx() }
    val topReservedPx = with(density) { 72.dp.toPx() }
    val widthPx = with(density) { maxWidth.toPx() }
    val heightPx = with(density) { maxHeight.toPx() }
    val maxX = (widthPx - buttonSizePx - horizontalMarginPx).coerceAtLeast(horizontalMarginPx)
    val maxY = (heightPx - buttonSizePx - bottomReservedPx).coerceAtLeast(topReservedPx)

    var normX by remember(initialNormX) { mutableFloatStateOf(initialNormX.coerceIn(0f, 1f)) }
    var normY by remember(initialNormY) { mutableFloatStateOf(initialNormY.coerceIn(0.08f, 0.92f)) }
    var posX by remember(widthPx, heightPx) {
        mutableFloatStateOf((horizontalMarginPx + normX * (maxX - horizontalMarginPx)).coerceIn(horizontalMarginPx, maxX))
    }
    var posY by remember(widthPx, heightPx) {
        mutableFloatStateOf((topReservedPx + normY * (maxY - topReservedPx)).coerceIn(topReservedPx, maxY))
    }

    var isDragging by remember { mutableStateOf(false) }
    var isPanelOpen by remember { mutableStateOf(false) }
    var showQuickMenu by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var isIdleTucked by remember { mutableStateOf(false) }

    // Tuck halfway to edge after 4 seconds of inactivity
    LaunchedEffect(interactionTick, isDragging, isPanelOpen, showQuickMenu) {
        if (isDragging || isPanelOpen || showQuickMenu) {
            isIdleTucked = false
        } else {
            isIdleTucked = false
            delay(4000L)
            isIdleTucked = true
        }
    }

    val isOnRightEdge = posX >= (maxX + horizontalMarginPx) / 2f
    val tuckOffsetPx = if (isIdleTucked) {
        if (isOnRightEdge) buttonSizePx * 0.42f else -buttonSizePx * 0.42f
    } else 0f
    val animatedTuck by animateFloatAsState(
        targetValue = tuckOffsetPx,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 260),
        label = "floating_btn_tuck"
    )

    val pulseScale = if (state.isPlaying && !reduceMotion && !isPanelOpen) {
        val inf = rememberInfiniteTransition(label = "floating_btn_pulse")
        inf.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.055f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = FastOutSlowInEasing),
                repeatMode = AnimRepeatMode.Reverse
            ),
            label = "scale"
        ).value
    } else 1.0f

    val ringColor = MaterialTheme.colorScheme.primary
    val ringTrack = MaterialTheme.colorScheme.outlineVariant
    val unknownArtist = stringResource(R.string.player_unknown_artist)
    val title = state.displayTitle.ifBlank { stringResource(R.string.player_no_track) }
    val artist = state.displayArtist.ifBlank { unknownArtist }
    val playingDesc = stringResource(R.string.player_state_playing)
    val pausedDesc = stringResource(R.string.player_state_paused)

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Compact expanded control panel near edge
        AnimatedVisibility(
            visible = isPanelOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (isOnRightEdge) Alignment.BottomEnd else Alignment.BottomStart)
                .padding(horizontal = 14.dp, vertical = 104.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp,
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                modifier = Modifier
                    .widthIn(min = 250.dp, max = 320.dp)
                    .testTag("floating_btn_panel")
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TrackArtworkImage(
                            audioPath = state.activeTrack?.filePath ?: state.playback.activePath,
                            fallbackSeed = title,
                            contentDescription = null,
                            artworkPathOverride = state.artworkPath,
                            shape = RoundedCornerShape(10.dp),
                            targetSizePx = 128,
                            modifier = Modifier.size(44.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        UaoIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = stringResource(R.string.floating_close),
                            onClick = { isPanelOpen = false; interactionTick++ }
                        )
                    }
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth().height(3.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UaoIconButton(
                            icon = Icons.Default.SkipPrevious,
                            contentDescription = stringResource(R.string.player_prev),
                            onClick = { onPrev(); interactionTick++ }
                        )
                        FilledIconButton(
                            onClick = { onTogglePause(); interactionTick++ },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = stringResource(if (state.isPlaying) R.string.cd_pause else R.string.cd_play)
                            )
                        }
                        UaoIconButton(
                            icon = Icons.Default.SkipNext,
                            contentDescription = stringResource(R.string.player_next),
                            onClick = { onNext(); interactionTick++ }
                        )
                        state.activeTrack?.let { tr ->
                            UaoIconButton(
                                icon = if (tr.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = stringResource(
                                    if (tr.isFavorite) R.string.player_favorite_remove else R.string.player_favorite_add
                                ),
                                onClick = { onToggleFavorite(tr); interactionTick++ },
                                tint = if (tr.isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    UaoPrimaryButton(
                        text = stringResource(R.string.floating_open_player),
                        icon = Icons.Default.OpenInFull,
                        onClick = {
                            isPanelOpen = false
                            onOpenFullscreen()
                        },
                        modifier = Modifier.fillMaxWidth().testTag("floating_panel_open_player")
                    )
                }
            }
        }

        // The Draggable Circular Floating Bubble
        Box(
            modifier = Modifier
                .offset { IntOffset((posX + animatedTuck).roundToInt(), posY.roundToInt()) }
                .size(buttonSizeDp)
                .scale(pulseScale)
                .alpha(if (isIdleTucked && !isDragging) 0.72f else 1f)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            interactionTick++
                            isPanelOpen = !isPanelOpen
                        },
                        onDoubleTap = {
                            interactionTick++
                            onTogglePause()
                        },
                        onLongPress = {
                            interactionTick++
                            showQuickMenu = true
                        }
                    )
                }
                .pointerInput(maxX, maxY) {
                    detectDragGestures(
                        onDragStart = {
                            isDragging = true
                            isIdleTucked = false
                            interactionTick++
                        },
                        onDragEnd = {
                            isDragging = false
                            // Snap to nearest horizontal edge
                            val mid = (horizontalMarginPx + maxX) / 2f
                            posX = if (posX < mid) horizontalMarginPx else maxX
                            val nextNormX = if (posX < mid) 0f else 1f
                            val nextNormY = ((posY - topReservedPx) / (maxY - topReservedPx).coerceAtLeast(1f))
                                .coerceIn(0.08f, 0.92f)
                            normX = nextNormX
                            normY = nextNormY
                            onPositionSaved(nextNormX, nextNormY)
                            interactionTick++
                        },
                        onDragCancel = { isDragging = false },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            posX = (posX + dragAmount.x).coerceIn(horizontalMarginPx, maxX)
                            posY = (posY + dragAmount.y).coerceIn(topReservedPx, maxY)
                        }
                    )
                }
                .semantics {
                    role = Role.Button
                    contentDescription = "$title — $artist"
                    stateDescription = if (state.isPlaying) playingDesc else pausedDesc
                }
                .testTag("smart_floating_player_button"),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxSize()
            ) {
                Box(contentAlignment = Alignment.Center) {
                    TrackArtworkImage(
                        audioPath = state.activeTrack?.filePath ?: state.playback.activePath,
                        fallbackSeed = title,
                        contentDescription = null,
                        artworkPathOverride = state.artworkPath,
                        shape = CircleShape,
                        iconSize = 22.dp,
                        targetSizePx = 144,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(5.dp)
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(
                            color = ringTrack,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = stroke
                        )
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = (state.progress * 360f).coerceIn(0f, 360f),
                            useCenter = false,
                            style = stroke
                        )
                    }
                }
            }

            // Quick Actions Dropdown on Long Press
            DropdownMenu(
                expanded = showQuickMenu,
                onDismissRequest = { showQuickMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (state.isPlaying) R.string.cd_pause else R.string.cd_play)) },
                    leadingIcon = { Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null) },
                    onClick = { showQuickMenu = false; onTogglePause() }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_replay_10)) },
                    leadingIcon = { Icon(Icons.Default.Replay10, null) },
                    onClick = { showQuickMenu = false; onSkipDelta(-10_000) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_forward_10)) },
                    leadingIcon = { Icon(Icons.Default.Forward10, null) },
                    onClick = { showQuickMenu = false; onSkipDelta(10_000) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_shortcut_analyze)) },
                    leadingIcon = { Icon(Icons.Default.Analytics, null) },
                    onClick = { showQuickMenu = false; onOpenModule(ModuleType.ANALYZE, state.activeTrack) }
                )
                DropdownMenuItem(
                    text = { Text("Exporter (WAV 24 / Rapide)") },
                    leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                    onClick = { showQuickMenu = false; onOpenModule(ModuleType.EXPORT, state.activeTrack) }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.floating_open_player)) },
                    leadingIcon = { Icon(Icons.Default.OpenInFull, null) },
                    onClick = { showQuickMenu = false; onOpenFullscreen() }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_hide_mini)) },
                    leadingIcon = { Icon(Icons.Default.VisibilityOff, null) },
                    onClick = { showQuickMenu = false; onHide() }
                )
            }
        }
    }
}
