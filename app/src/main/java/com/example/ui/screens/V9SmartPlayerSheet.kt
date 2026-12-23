package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.intelligence.AudioIntelligenceEngine
import com.example.core.library.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.PlayerGestureConfig
import com.example.core.playback.RepeatMode
import com.example.core.playback.SmartPlaybackQueue
import com.example.core.playback.SmartQueueState
import com.example.ui.components.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V9 VLC-Class Now Playing Sheet with queue navigation, gesture shortcuts, speed/repeat/shuffle,
 * favorites, and direct transitions to Queue & 9-Tab Track Intelligence.
 */
@Composable
fun V9NowPlayingDialog(
    tracks: List<AudioTrackItem>,
    initialTrack: AudioTrackItem?,
    onPlayTrack: (AudioTrackItem) -> Unit,
    onOpenTrackIntel: (AudioTrackItem) -> Unit,
    onOpenQuickActions: (AudioTrackItem) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val queueIds = remember(tracks) { tracks.map { it.id } }
    var queueState by remember(initialTrack, queueIds) {
        val idx = initialTrack?.let { t -> queueIds.indexOf(t.id) } ?: if (queueIds.isNotEmpty()) 0 else -1
        mutableStateOf(SmartQueueState(queueTrackIds = queueIds, currentIndex = idx))
    }
    var favorites by remember { mutableStateOf(SmartPlaybackQueue.loadFavorites(context)) }
    var gestureConfig by remember { mutableStateOf(SmartPlaybackQueue.loadGestureConfig(context)) }
    var showQueuePane by remember { mutableStateOf(false) }
    var isPlayingUi by remember { mutableStateOf(initialTrack != null) }
    var showGesturePrefs by remember { mutableStateOf(false) }
    var lastHistory by remember { mutableStateOf(SmartPlaybackQueue.loadPlaybackHistory(context)) }

    val currentTrack = remember(queueState, tracks) {
        val id = queueState.currentTrackId ?: return@remember null
        tracks.firstOrNull { it.id == id }
    }
    val isFav = currentTrack?.id in favorites

    fun playIndex(idx: Int) {
        val trackId = queueState.queueTrackIds.getOrNull(idx) ?: return
        val target = tracks.firstOrNull { it.id == trackId } ?: return
        queueState = queueState.copy(currentIndex = idx)
        SmartPlaybackQueue.recordPlayback(context, target.id, target.displayName)
        lastHistory = SmartPlaybackQueue.loadPlaybackHistory(context)
        isPlayingUi = true
        onPlayTrack(target)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(gestureConfig, currentTrack) {
                detectHorizontalDragGestures { _, dragAmount ->
                    if (dragAmount > 60f && gestureConfig.swipeLeftToRightForQueue) {
                        showQueuePane = true
                    } else if (dragAmount < -60f && gestureConfig.swipeRightToLeftForIntel && currentTrack != null) {
                        onOpenTrackIntel(currentTrack)
                    }
                }
            }
            .pointerInput(gestureConfig) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount > 80f) {
                        onDismiss()
                    } else if (dragAmount < -80f && gestureConfig.swipeUpForNowPlaying) {
                        showQueuePane = false
                    }
                }
            }
            .testTag("v9_now_playing_dialog"),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        if (showQueuePane) Icons.Default.QueueMusic else Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        if (showQueuePane) "Queue & History" else "Now Playing",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { showGesturePrefs = !showGesturePrefs },
                    modifier = Modifier.testTag("v9_gesture_prefs_button")
                ) {
                    Icon(Icons.Default.Swipe, contentDescription = "Toggle gesture navigation settings")
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Pane switcher (accessible alternative to swipe gestures)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = !showQueuePane,
                        onClick = { showQueuePane = false },
                        label = { Text("Player") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = showQueuePane,
                        onClick = { showQueuePane = true },
                        label = { Text("Queue (${queueState.queueTrackIds.size})") },
                        modifier = Modifier.weight(1f)
                    )
                    currentTrack?.let { ct ->
                        AssistChip(
                            onClick = { onOpenTrackIntel(ct) },
                            label = { Text("Intel") },
                            leadingIcon = { Icon(Icons.Default.Insights, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("v9_open_intel_from_player")
                        )
                    }
                }

                if (showGesturePrefs) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Gesture Navigation", style = MaterialTheme.typography.labelLarge)
                            GestureSwitchRow("Swipe L→R: Queue", gestureConfig.swipeLeftToRightForQueue) {
                                gestureConfig = gestureConfig.copy(swipeLeftToRightForQueue = it)
                                SmartPlaybackQueue.saveGestureConfig(context, gestureConfig)
                            }
                            GestureSwitchRow("Swipe R→L: Track Intel", gestureConfig.swipeRightToLeftForIntel) {
                                gestureConfig = gestureConfig.copy(swipeRightToLeftForIntel = it)
                                SmartPlaybackQueue.saveGestureConfig(context, gestureConfig)
                            }
                            GestureSwitchRow("Swipe Up: Player focus", gestureConfig.swipeUpForNowPlaying) {
                                gestureConfig = gestureConfig.copy(swipeUpForNowPlaying = it)
                                SmartPlaybackQueue.saveGestureConfig(context, gestureConfig)
                            }
                        }
                    }
                }

                if (!showQueuePane) {
                    if (currentTrack == null) {
                        Text(
                            "No tracks in library queue yet. Import audio or generate a test WAV to play.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        currentTrack.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            favorites = SmartPlaybackQueue.toggleFavorite(context, currentTrack.id)
                                        },
                                        modifier = Modifier.testTag("v9_favorite_track_button")
                                    ) {
                                        Icon(
                                            if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            contentDescription = if (isFav) "Remove from favorites" else "Add to favorites",
                                            tint = if (isFav) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                val extOk = SmartPlaybackQueue.isExtensionSupported(currentTrack.format)
                                Text(
                                    "${currentTrack.format} · ${currentTrack.sampleRate} Hz · ${formatDuration(currentTrack.durationMs)}" +
                                        if (extOk) "" else " · Format check needed",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                currentTrack.lastLufs?.let { lufs ->
                                    Text(
                                        "Cached LUFS ${"%.1f".format(lufs)} · TP ${"%.1f".format(currentTrack.lastTruePeakDb ?: 0.0)} dBTP",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        // Transport controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    val prev = SmartPlaybackQueue.previousIndex(queueState)
                                    if (prev >= 0) playIndex(prev)
                                },
                                modifier = Modifier.testTag("v9_prev_button")
                            ) {
                                Icon(Icons.Default.SkipPrevious, contentDescription = "Previous track")
                            }
                            FilledIconButton(
                                onClick = {
                                    isPlayingUi = !isPlayingUi
                                    onPlayTrack(currentTrack)
                                    SmartPlaybackQueue.recordPlayback(context, currentTrack.id, currentTrack.displayName)
                                },
                                modifier = Modifier.size(56.dp).testTag("v9_play_pause_button")
                            ) {
                                Icon(
                                    if (isPlayingUi) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlayingUi) "Toggle playback" else "Play track",
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    val next = SmartPlaybackQueue.nextIndex(queueState)
                                    if (next >= 0) playIndex(next)
                                },
                                modifier = Modifier.testTag("v9_next_button")
                            ) {
                                Icon(Icons.Default.SkipNext, contentDescription = "Next track")
                            }
                        }

                        // Repeat / Shuffle / Speed row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = queueState.shuffleEnabled,
                                onClick = { queueState = queueState.copy(shuffleEnabled = !queueState.shuffleEnabled) },
                                label = { Text("Shuffle") },
                                leadingIcon = { Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                modifier = Modifier.weight(1f).testTag("v9_shuffle_chip")
                            )
                            FilterChip(
                                selected = queueState.repeatMode != RepeatMode.OFF,
                                onClick = { queueState = queueState.copy(repeatMode = SmartPlaybackQueue.cycleRepeatMode(queueState.repeatMode)) },
                                label = { Text(queueState.repeatMode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = {
                                    Icon(
                                        if (queueState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f).testTag("v9_repeat_chip")
                            )
                            AssistChip(
                                onClick = { queueState = queueState.copy(playbackSpeed = SmartPlaybackQueue.cyclePlaybackSpeed(queueState.playbackSpeed)) },
                                label = { Text("${queueState.playbackSpeed}x") },
                                modifier = Modifier.testTag("v9_speed_chip")
                            )
                        }

                        OutlinedButton(
                            onClick = { onOpenQuickActions(currentTrack) },
                            modifier = Modifier.fillMaxWidth().testTag("v9_open_quick_actions_from_player")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Quick Actions for this Track")
                        }
                        Text(
                            "Swipe L→R for Queue · Swipe R→L for Track Intel · Swipe down to close",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(queueState.queueTrackIds.withIndex().toList(), key = { "${it.index}_${it.value}" }) { (idx, trackId) ->
                            val t = tracks.firstOrNull { it.id == trackId } ?: return@items
                            val active = idx == queueState.currentIndex
                            Surface(
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { playIndex(idx) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("${idx + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t.displayName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${t.format} · ${formatDuration(t.durationMs)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (t.id in favorites) {
                                        Icon(Icons.Default.Favorite, contentDescription = "Favorite", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                    }
                                    if (active) {
                                        Icon(Icons.Default.Equalizer, contentDescription = "Current track", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        if (lastHistory.isNotEmpty()) {
                            item {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                Text("Recent History (${lastHistory.size})", style = MaterialTheme.typography.labelLarge)
                            }
                            items(lastHistory.take(5), key = { "hist_${it.trackId}_${it.playedAtMs}" }) { h ->
                                Text("• ${h.displayName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun GestureSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * V9 9-Tab Track Intelligence Sheet.
 * Loads real file probes, metadata, identifiers, fingerprints, watermark audit & AI diagnostics
 * strictly off the main thread without fabricating unknown/unmeasured fields.
 */
@Composable
fun V9TrackIntelligenceDialog(
    track: AudioTrackItem,
    latestAnalysis: AnalysisResult?,
    onOpenQuickActions: (AudioTrackItem) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(TrackIntelTab.IDENTIFIERS) }
    var sheetData by remember(track.id, latestAnalysis) { mutableStateOf<TrackIntelligenceSheetData?>(null) }

    LaunchedEffect(track.id, latestAnalysis) {
        sheetData = withContext(Dispatchers.IO) {
            val matchingAnalysis = latestAnalysis?.takeIf {
                it.filePath == track.filePath || it.sha256.equals(track.sha256, ignoreCase = true)
            }
            TrackIntelligenceBuilder.build(context, track, matchingAnalysis)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("v9_track_intelligence_dialog"),
        title = {
            Column {
                Text("Track Intelligence", style = MaterialTheme.typography.titleMedium)
                Text(
                    track.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(TrackIntelTab.entries) { tab ->
                        FilterChip(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            label = { Text(tab.label, maxLines = 1) },
                            modifier = Modifier.testTag("v9_intel_tab_${tab.name.lowercase()}")
                        )
                    }
                }
                val loaded = sheetData
                if (loaded == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Inspecting file telemetry…", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    val rows = loaded.tabs[selectedTab].orEmpty()
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 310.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(rows) { lv ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(lv.key, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(MaterialTheme.colorScheme.secondaryContainer)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                lv.provenance,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(lv.value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { onOpenQuickActions(track) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Quick Actions")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/**
 * V9 Quick Actions Center Dialog.
 * Lists all 17 real engine-backed studio actions with search, categories, favorites,
 * compatibility flags, confirmation notices, and numeric-only AI recommendations.
 */
@Composable
fun V9QuickActionsDialog(
    track: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    onInvokeAction: (ModuleType, AudioTrackItem?) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var favorites by remember { mutableStateOf(QuickActionsCenter.loadFavoriteIds(context)) }
    var pendingConfirm by remember { mutableStateOf<QuickActionSpec?>(null) }

    val categories = remember {
        listOf("All") + QuickActionsCenter.allActions.map { it.category }.distinct()
    }
    val aiRecs = remember(track, latestAnalysis) {
        if (track == null) emptyList() else {
            val matching = latestAnalysis?.takeIf {
                it.filePath == track.filePath || it.sha256.equals(track.sha256, ignoreCase = true)
            }
            val intel = matching?.let { AudioIntelligenceEngine.analyze(it) }
            QuickActionsCenter.recommendActionsForTrack(track, intel)
        }
    }
    val filtered = remember(query, selectedCategory, favoritesOnly, favorites) {
        QuickActionsCenter.allActions.filter { spec ->
            val qOk = query.isBlank() || spec.title.contains(query, true) || spec.description.contains(query, true)
            val cOk = selectedCategory == "All" || spec.category == selectedCategory
            val fOk = !favoritesOnly || spec.id in favorites
            qOk && cOk && fOk
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("v9_quick_actions_dialog"),
        title = {
            Column {
                Text("Quick Actions Center", style = MaterialTheme.typography.titleMedium)
                Text(
                    track?.displayName ?: "Global Studio Actions (17 real engines)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search actions…") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.fillMaxWidth().testTag("v9_qa_search_input")
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = favoritesOnly,
                            onClick = { favoritesOnly = !favoritesOnly },
                            label = { Text("★ Favs") }
                        )
                    }
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }
                if (aiRecs.isNotEmpty() && query.isBlank() && selectedCategory == "All" && !favoritesOnly) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Recommended (Numeric Metrics Only)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            aiRecs.take(2).forEach { rec ->
                                Text(
                                    "• ${rec.title}: ${rec.reason}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.id }) { spec ->
                        val compatible = QuickActionsCenter.isCompatible(spec, track)
                        val isFav = spec.id in favorites
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (compatible) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.error.copy(alpha = 0.4f),
                                    RoundedCornerShape(10.dp)
                                )
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = compatible) {
                                    if (spec.requiresConfirmation) {
                                        pendingConfirm = spec
                                    } else {
                                        QuickActionsCenter.recordUsage(context, spec, track?.displayName ?: "Global")
                                        onInvokeAction(spec.targetModule, track)
                                        onDismiss()
                                    }
                                }
                                .testTag("v9_qa_item_${spec.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(spec.title, style = MaterialTheme.typography.titleSmall)
                                        if (spec.supportsBatch) {
                                            Text("BATCH", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                        if (!compatible) {
                                            Text("FORMAT?", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    Text(spec.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("${spec.category} · ${spec.prerequisites}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(
                                    onClick = { favorites = QuickActionsCenter.toggleFavorite(context, spec.id) },
                                    modifier = Modifier.testTag("v9_qa_fav_${spec.id}")
                                ) {
                                    Icon(
                                        if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = if (isFav) "Remove favorite action" else "Favorite action",
                                        tint = if (isFav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    pendingConfirm?.let { spec ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text("Confirm ${spec.title}") },
            text = {
                Text(
                    "Open ${spec.title} for ${track?.displayName ?: "selected context"}?\n\n" +
                        "Originals are preserved (processing creates a new derived copy). Prerequisites: ${spec.prerequisites}."
                )
            },
            confirmButton = {
                Button(onClick = {
                    QuickActionsCenter.recordUsage(context, spec, track?.displayName ?: "Global")
                    pendingConfirm = null
                    onInvokeAction(spec.targetModule, track)
                    onDismiss()
                }) { Text("Open Module") }
            },
            dismissButton = { TextButton(onClick = { pendingConfirm = null }) { Text("Cancel") } }
        )
    }
}
