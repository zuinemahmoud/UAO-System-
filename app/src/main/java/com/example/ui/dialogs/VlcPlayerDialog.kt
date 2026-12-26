package com.example.ui.dialogs

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.models.AudioTrackItem
import com.example.core.playback.AbAudioPlayer
import com.example.core.playback.RepeatMode
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import com.example.core.playback.UaoPlaybackService
import com.example.ui.components.formatDuration
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.random.Random

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VlcPlayerDialog(
    tracks: List<AudioTrackItem>,
    initialTrack: AudioTrackItem?,
    @Suppress("UNUSED_PARAMETER") onPlayTrack: (AudioTrackItem) -> Unit,
    onDismissRequest: () -> Unit,
    sharedPlayer: AbAudioPlayer? = null
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val speedScrollState = rememberScrollState()

    val appSharedPlayer = remember(context, sharedPlayer) {
        sharedPlayer ?: (context.applicationContext as? com.example.UaoApplication)?.audioPlayer
    }
    val ownsPlayer = appSharedPlayer == null
    val player = remember(context, appSharedPlayer) {
        appSharedPlayer ?: AbAudioPlayer(context)
    }
    val playbackState by player.state.collectAsState()

    var queueState by remember(tracks, initialTrack) {
        val ids = tracks.map { it.id }
        val idx = initialTrack?.let { ids.indexOf(it.id) } ?: if (ids.isNotEmpty()) 0 else -1
        mutableStateOf(SmartQueueState(queueTrackIds = ids, currentIndex = idx))
    }

    var repeatMode by remember { mutableStateOf(RepeatMode.OFF) }
    var isShuffle by remember { mutableStateOf(false) }
    var showQueueDrawer by remember { mutableStateOf(false) }
    var showMetaDrawer by remember { mutableStateOf(false) }
    var isSeeking by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableFloatStateOf(0f) }

    val currentTrack = remember(queueState, tracks) {
        val id = queueState.currentTrackId ?: return@remember null
        tracks.firstOrNull { it.id == id }
    }

    val isPlaying = playbackState.isPlaying
    val activePositionMs = if (isSeeking) dragPositionMs.toLong() else playbackState.positionMs.toLong().coerceAtLeast(0L)
    val totalDurationMs = playbackState.durationMs.toLong()
        .takeIf { it > 0L }
        ?: currentTrack?.durationMs?.coerceAtLeast(1000L)
        ?: 1000L

    fun playIndex(idx: Int) {
        val trackId = queueState.queueTrackIds.getOrNull(idx) ?: return
        val target = tracks.firstOrNull { it.id == trackId } ?: return
        queueState = queueState.copy(currentIndex = idx)
        player.play(target.filePath, target.displayName, slot = "A")
        SmartPlaybackQueue.recordPlayback(context, target.id, target.displayName)
    }

    fun playNext(fromCompletion: Boolean = false) {
        val size = queueState.queueTrackIds.size
        if (size == 0) return
        val nextIdx = when {
            isShuffle && size > 1 -> {
                var candidate: Int
                do {
                    candidate = Random.nextInt(size)
                } while (candidate == queueState.currentIndex)
                candidate
            }
            queueState.currentIndex + 1 < size -> queueState.currentIndex + 1
            repeatMode == RepeatMode.ALL || !fromCompletion -> 0
            else -> return
        }
        playIndex(nextIdx)
    }

    fun playPrevious() {
        val size = queueState.queueTrackIds.size
        if (size == 0) return
        val prevIdx = if (queueState.currentIndex > 0) queueState.currentIndex - 1 else size - 1
        playIndex(prevIdx)
    }

    fun skip(deltaMs: Long) {
        if (playbackState.activePath == null) return
        val target = (playbackState.positionMs.toLong() + deltaMs).coerceIn(0L, totalDurationMs)
        player.seekTo(target.toInt())
    }

    val latestPlayNext by rememberUpdatedState(newValue = { fromCompletion: Boolean -> playNext(fromCompletion) })
    val latestPlayPrev by rememberUpdatedState(newValue = { playPrevious() })

    // Initial playback load (single AbAudioPlayer instance with global mutual exclusion)
    LaunchedEffect(initialTrack?.id) {
        val start = initialTrack ?: return@LaunchedEffect
        player.play(start.filePath, start.displayName, slot = "A")
        SmartPlaybackQueue.recordPlayback(context, start.id, start.displayName)
    }

    // Keep RepeatMode.ONE wired to real MediaPlayer looping
    LaunchedEffect(repeatMode) {
        player.setLooping(repeatMode == RepeatMode.ONE)
    }

    // Real position polling while playing
    LaunchedEffect(isPlaying, isSeeking) {
        while (isPlaying && !isSeeking) {
            player.refreshPosition()
            delay(200L)
        }
    }

    // Bind completion & MediaSession callbacks cleanly and release player on dismiss
    DisposableEffect(player) {
        val prevToggle = UaoPlaybackService.onTogglePauseCallback
        val prevNext = UaoPlaybackService.onNextCallback
        val prevPrev = UaoPlaybackService.onPrevCallback
        val prevSeek = UaoPlaybackService.onSeekCallback
        val prevStop = UaoPlaybackService.onStopCallback

        player.onTrackCompleted = { latestPlayNext(true) }
        UaoPlaybackService.onTogglePauseCallback = { player.togglePause() }
        UaoPlaybackService.onNextCallback = { latestPlayNext(false) }
        UaoPlaybackService.onPrevCallback = { latestPlayPrev() }
        UaoPlaybackService.onSeekCallback = { ms -> player.seekTo(ms) }
        UaoPlaybackService.onStopCallback = { player.stop() }

        onDispose {
            player.onTrackCompleted = null
            if (ownsPlayer) {
                player.stop()
            }
            UaoPlaybackService.onTogglePauseCallback = prevToggle
            UaoPlaybackService.onNextCallback = prevNext
            UaoPlaybackService.onPrevCallback = prevPrev
            UaoPlaybackService.onSeekCallback = prevSeek
            UaoPlaybackService.onStopCallback = prevStop
        }
    }

    // Waveform visualizer pulse (driven only when real playback is active)
    val infiniteTransition = rememberInfiniteTransition(label = "vlc_vis")
    val pulsePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Restart
        ),
        label = "pulse_phase"
    )

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.PlayCircle,
                                    contentDescription = "Lecteur audio UAO",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Lecteur Audio UAO",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${queueState.queueTrackIds.size} morceaux · MediaPlayer natif",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row {
                        IconButton(onClick = { showQueueDrawer = !showQueueDrawer }) {
                            Icon(Icons.Default.QueueMusic, contentDescription = "File d'attente")
                        }
                        IconButton(onClick = { showMetaDrawer = !showMetaDrawer }) {
                            Icon(Icons.Default.Info, contentDescription = "Métadonnées")
                        }
                        IconButton(
                            onClick = onDismissRequest,
                            modifier = Modifier.testTag("vlc_close_btn")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Fermer")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                playbackState.error?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = "Erreur lecture : $err",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Main body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scrollState),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Visualizer Canvas
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            val primaryCol = MaterialTheme.colorScheme.primary
                            val secCol = MaterialTheme.colorScheme.tertiary
                            Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                                val barCount = 28
                                val barWidth = (size.width / barCount) * 0.65f
                                val spacing = (size.width / barCount) * 0.35f
                                val baseMidY = size.height * 0.5f

                                for (i in 0 until barCount) {
                                    val factor = sin(pulsePhase + i * 0.35f).toFloat() * 0.5f + 0.5f
                                    val barHeight = if (isPlaying) {
                                        (size.height * 0.72f * factor).coerceAtLeast(8f)
                                    } else 8f
                                    val x = i * (barWidth + spacing)
                                    val top = baseMidY - barHeight / 2f
                                    val color = if (i % 2 == 0) primaryCol else secCol

                                    drawRoundRect(
                                        color = color.copy(alpha = 0.85f),
                                        topLeft = Offset(x, top),
                                        size = Size(barWidth, barHeight),
                                        cornerRadius = CornerRadius(4f, 4f)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
                            ) {
                                Text(
                                    text = currentTrack?.displayName ?: "Aucun morceau sélectionné",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Track & Format Badges
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentTrack?.displayName ?: "Titre audio",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = currentTrack?.artist ?: "Artiste inconnu",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val format = currentTrack?.fileExtension?.uppercase() ?: "WAV"
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ) {
                            Text(
                                text = format,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    // Seek Progress Bar
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Slider(
                            value = activePositionMs.toFloat().coerceIn(0f, totalDurationMs.toFloat()),
                            onValueChange = {
                                isSeeking = true
                                dragPositionMs = it
                            },
                            onValueChangeFinished = {
                                val targetMs = dragPositionMs.toInt()
                                isSeeking = false
                                player.seekTo(targetMs)
                            },
                            valueRange = 0f..totalDurationMs.toFloat(),
                            modifier = Modifier.fillMaxWidth().testTag("vlc_seek_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatDuration(activePositionMs),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = formatDuration(totalDurationMs),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    // Main Controls: Shuffle, Prev, -10s, Play/Pause, +10s, Next, Repeat
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { isShuffle = !isShuffle }) {
                            Icon(
                                Icons.Default.Shuffle,
                                contentDescription = "Lecture aléatoire",
                                tint = if (isShuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(onClick = { playPrevious() }) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Précédent")
                        }

                        IconButton(
                            onClick = { skip(-10_000L) },
                            modifier = Modifier.testTag("vlc_skip_back_10")
                        ) {
                            Icon(Icons.Default.Replay10, contentDescription = "Reculer 10s")
                        }

                        FilledIconButton(
                            onClick = {
                                if (playbackState.activePath != null) {
                                    player.togglePause()
                                } else {
                                    currentTrack?.let {
                                        player.play(it.filePath, it.displayName, slot = "A")
                                        SmartPlaybackQueue.recordPlayback(context, it.id, it.displayName)
                                    }
                                }
                            },
                            modifier = Modifier.size(56.dp).testTag("vlc_play_pause_btn"),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Lecture",
                                modifier = Modifier.size(32.dp)
                            )
                        }

                        IconButton(
                            onClick = { skip(10_000L) },
                            modifier = Modifier.testTag("vlc_skip_forward_10")
                        ) {
                            Icon(Icons.Default.Forward10, contentDescription = "Avancer 10s")
                        }

                        IconButton(onClick = { playNext(false) }) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Suivant")
                        }

                        IconButton(onClick = {
                            repeatMode = when (repeatMode) {
                                RepeatMode.OFF -> RepeatMode.ALL
                                RepeatMode.ALL -> RepeatMode.ONE
                                RepeatMode.ONE -> RepeatMode.OFF
                            }
                        }) {
                            Icon(
                                when (repeatMode) {
                                    RepeatMode.OFF -> Icons.Default.Repeat
                                    RepeatMode.ALL -> Icons.Default.Repeat
                                    RepeatMode.ONE -> Icons.Default.RepeatOne
                                },
                                contentDescription = "Répéter",
                                tint = if (repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Playback Speed Selector (real PlaybackParams)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(speedScrollState),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Vitesse :", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                            FilterChip(
                                selected = playbackState.playbackSpeed == speed,
                                onClick = { player.setPlaybackSpeed(speed) },
                                label = { Text("${speed}x", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }

                    // Queue Drawer
                    if (showQueueDrawer) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("File d'attente (${queueState.queueTrackIds.size})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                queueState.queueTrackIds.take(12).forEachIndexed { idx, trackId ->
                                    val tr = tracks.firstOrNull { it.id == trackId }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clickable { playIndex(idx) }
                                            .padding(horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${idx + 1}. ${tr?.displayName ?: trackId}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (idx == queueState.currentIndex) FontWeight.Bold else FontWeight.Normal,
                                            color = if (idx == queueState.currentIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (idx == queueState.currentIndex) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.VolumeUp,
                                                contentDescription = "En cours",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Metadata Drawer
                    if (showMetaDrawer && currentTrack != null) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Métadonnées & Empreintes", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text("Fichier : ${currentTrack.file.name} (${currentTrack.file.length() / 1024} Ko)", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                Text("Durée : ${formatDuration(totalDurationMs)}", style = MaterialTheme.typography.bodySmall)
                                Text("Artiste : ${currentTrack.artist} | Album : ${currentTrack.album}", style = MaterialTheme.typography.bodySmall)
                                Text("SHA-256 : ${currentTrack.sha256?.take(16) ?: "N/A"}...", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                Text("Protection BPSK : ${if (currentTrack.watermarkVerified) "VÉRIFIÉ" else "NON PROTÉGÉ"}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

