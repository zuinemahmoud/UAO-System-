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
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
 * Legacy entry point kept only for source compatibility.
 * Merged into [com.example.ui.components.UaoFullscreenPlayer] backed by the single
 * shared [com.example.core.playback.UnifiedPlayerState].
 */
@Deprecated(
    message = "Merged into UaoFullscreenPlayer backed by UnifiedPlayerState.",
    replaceWith = ReplaceWith("UaoFullscreenPlayer", "com.example.ui.components.UaoFullscreenPlayer")
)
@Composable
fun V9NowPlayingDialog(
    tracks: List<AudioTrackItem>,
    initialTrack: AudioTrackItem?,
    onPlayTrack: (AudioTrackItem) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenTrackIntel: (AudioTrackItem) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenQuickActions: (AudioTrackItem) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(initialTrack?.id) {
        val target = initialTrack ?: tracks.firstOrNull()
        if (target != null) {
            onPlayTrack(target)
        }
        onDismiss()
    }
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
    onDismiss: () -> Unit,
    onOpenModule: (ModuleType, AudioTrackItem) -> Unit = { _, _ -> },
    onRunAnalyze: (AudioTrackItem) -> Unit = {}
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(TrackIntelTab.IDENTIFIERS) }
    var sheetData by remember(track.id, latestAnalysis) { mutableStateOf<TrackIntelligenceSheetData?>(null) }

    val matchingAnalysis = remember(track.id, latestAnalysis) {
        latestAnalysis?.takeIf {
            it.filePath == track.filePath || it.sha256.equals(track.sha256, ignoreCase = true)
        }
    }
    val intelScore = remember(matchingAnalysis) {
        matchingAnalysis?.let { com.example.core.intelligence.SmartIntelligenceOrchestrator.score(it) }
    }
    val intelReport = remember(matchingAnalysis) {
        matchingAnalysis?.let { AudioIntelligenceEngine.analyze(it) }
    }

    LaunchedEffect(track.id, latestAnalysis) {
        sheetData = withContext(Dispatchers.IO) {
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Real AI Health Score Summary Banner
                Surface(
                    color = if (intelScore != null) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("v9_intel_ai_banner")
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (intelScore != null && intelReport != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Score santé IA : ${intelScore.overallScore}/100",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    "${intelReport.anomalies.size} anomalie(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            matchingAnalysis?.let { a ->
                                Text(
                                    "LUFS ${"%.1f".format(a.lufsIntegrated)} · TP ${"%.2f".format(a.truePeakDbtp)} dBTP · Clips ${a.clippingSamples} · Stéréo ${"%.2f".format(a.stereoCorrelation)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        } else {
                            Text(
                                "Non analysé — lancez l'analyse DSP pour obtenir le score santé et les recommandations IA.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                AssistChip(
                                    onClick = {
                                        onRunAnalyze(track)
                                        onDismiss()
                                    },
                                    label = { Text(if (matchingAnalysis == null) "Analyser" else "Ré-analyser") },
                                    leadingIcon = { Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("v9_intel_action_analyze")
                                )
                            }
                            item {
                                AssistChip(
                                    onClick = {
                                        onOpenModule(ModuleType.CLEANING, track)
                                        onDismiss()
                                    },
                                    label = { Text("Clean") },
                                    leadingIcon = { Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("v9_intel_action_clean")
                                )
                            }
                            item {
                                AssistChip(
                                    onClick = {
                                        onOpenModule(ModuleType.MASTER, track)
                                        onDismiss()
                                    },
                                    label = { Text("Master V9") },
                                    leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("v9_intel_action_master")
                                )
                            }
                            item {
                                AssistChip(
                                    onClick = {
                                        onOpenModule(ModuleType.METADATA, track)
                                        onDismiss()
                                    },
                                    label = { Text("Tags") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("v9_intel_action_metadata")
                                )
                            }
                        }
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(TrackIntelTab.entries) { tab ->
                        FilterChip(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            label = { Text(tab.label, maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (selectedTab == tab) "Sélectionné" else "Non sélectionné" }
                                .testTag("v9_intel_tab_${tab.name.lowercase()}")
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
                        modifier = Modifier.heightIn(max = 250.dp),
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
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ouvrir Quick Actions")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Fermer")
            }
        }
    )
}

/**
 * V9 Quick Actions Center Dialog.
 * Lists all 17 real engine-backed studio actions with search, categories, favorites,
 * compatibility flags, confirmation notices, and directly clickable numeric-only AI recommendations.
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Centre d'actions rapides", style = MaterialTheme.typography.titleMedium)
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "${filtered.size}/${QuickActionsCenter.allActions.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    track?.displayName ?: "Actions studio globales (${QuickActionsCenter.allActions.size} moteurs réels)",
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
                    placeholder = { Text("Rechercher une action…") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("v9_qa_search_input")
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = favoritesOnly,
                            onClick = { favoritesOnly = !favoritesOnly },
                            label = { Text("★ Favs") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(if (cat == "All") "Tout" else cat) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                if (aiRecs.isNotEmpty() && query.isBlank() && selectedCategory == "All" && !favoritesOnly) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "RECOMMANDATIONS IA (1 APPUI)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        aiRecs.take(3).forEach { rec ->
                            val targetSpec = QuickActionsCenter.allActions.firstOrNull { it.id == rec.actionId }
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = targetSpec != null) {
                                        if (targetSpec != null) {
                                            if (targetSpec.requiresConfirmation) {
                                                pendingConfirm = targetSpec
                                            } else {
                                                QuickActionsCenter.recordUsage(context, targetSpec, track?.displayName ?: "Global")
                                                onInvokeAction(targetSpec.targetModule, track)
                                                onDismiss()
                                            }
                                        }
                                    }
                                    .testTag("v9_qa_rec_${rec.actionId}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            rec.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            rec.reason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (targetSpec != null) {
                                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                }
                            }
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Aucune action ne correspond à vos filtres.", style = MaterialTheme.typography.bodySmall)
                            TextButton(
                                onClick = {
                                    query = ""
                                    selectedCategory = "All"
                                    favoritesOnly = false
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("v9_qa_reset_filters")
                            ) {
                                Text("Réinitialiser les filtres")
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 260.dp),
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
                                            contentDescription = if (isFav) "Retirer des favoris" else "Ajouter aux favoris",
                                            tint = if (isFav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } }
    )

    pendingConfirm?.let { spec ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text("Confirmer · ${spec.title}") },
            text = {
                Text(
                    "Ouvrir « ${spec.title} » pour ${track?.displayName ?: "le contexte sélectionné"} ?\n\n" +
                        "Les originaux sont préservés (chaque traitement crée une copie dérivée). Prérequis : ${spec.prerequisites}."
                )
            },
            confirmButton = {
                Button(onClick = {
                    QuickActionsCenter.recordUsage(context, spec, track?.displayName ?: "Global")
                    pendingConfirm = null
                    onInvokeAction(spec.targetModule, track)
                    onDismiss()
                }) { Text("Ouvrir") }
            },
            dismissButton = { TextButton(onClick = { pendingConfirm = null }) { Text("Annuler") } }
        )
    }
}
