package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.LibrarySort
import com.example.core.models.ModuleType
import com.example.core.models.QuickTagPreviewItem
import com.example.core.models.SyntheticSignalType
import com.example.data.prefs.UaoPreferences
import com.example.ui.UaoUiState
import com.example.ui.components.*
import com.example.ui.dialogs.AiCenterDialog
import com.example.ui.dialogs.ExtensionCenterDialog
import com.example.ui.dialogs.HybridWorkflowDialog
import com.example.ui.dialogs.ModelLibraryDialog
import com.example.ui.dialogs.SystemSetupDialog
import com.example.ui.dialogs.VlcPlayerDialog
import com.example.ui.theme.NominalGreen

@Composable
fun LibraryScreen(
    tracks: List<AudioTrackItem>,
    uiState: UaoUiState,
    onImportUris: (List<android.net.Uri>) -> Unit,
    onGenerateSynthetic: (SyntheticSignalType) -> Unit,
    onSelectTrack: (AudioTrackItem) -> Unit,
    onOpenModule: (ModuleType, AudioTrackItem?) -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (String) -> Unit,
    onFolderFilterChange: (String) -> Unit = {},
    onSortChange: (LibrarySort) -> Unit,
    onToggleMulti: (Long) -> Unit,
    onClearMulti: () -> Unit,
    onSendToBatch: () -> Unit,
    onPlayTrack: (AudioTrackItem) -> Unit,
    onDeleteTrack: (AudioTrackItem) -> Unit,
    onToggleTheme: () -> Unit,
    darkTheme: Boolean,
    playlists: List<com.example.data.db.PlaylistEntity> = emptyList(),
    watchedFolders: List<com.example.data.db.WatchedFolderEntity> = emptyList(),
    onAddWatchedFolder: (android.net.Uri) -> Unit = {},
    onRescanWatchedFolder: (com.example.data.db.WatchedFolderEntity) -> Unit = {},
    onRemoveWatchedFolder: (Long) -> Unit = {},
    onCreatePlaylist: (String) -> Unit = {},
    onDeletePlaylist: (Long) -> Unit = {},
    onSelectPlaylist: (Long?) -> Unit = {},
    onAddTrackToPlaylist: (Long, Long, String) -> Unit = { _, _, _ -> },
    onRunHealthScan: () -> Unit = {},
    onDismissHealthScan: () -> Unit = {},
    artistProfiles: List<ArtistProfile> = emptyList(),
    preferences: UaoPreferences = UaoPreferences(),
    onSaveArtistProfile: (ArtistProfile) -> Unit = {},
    onDuplicateArtistProfile: (ArtistProfile) -> Unit = {},
    onSetDefaultArtistProfile: (Long?) -> Unit = {},
    onDeleteArtistProfile: (Long) -> Unit = {},
    onLoadQuickTagPreview: suspend (List<AudioTrackItem>, ArtistProfile, Boolean) -> List<QuickTagPreviewItem> = { _, _, _ -> emptyList() },
    onApplyQuickTag: (List<AudioTrackItem>, ArtistProfile, Boolean) -> Unit = { _, _, _ -> },
    onSaveSetupConfig: (String, String, String, String, String, String, String, Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> }
) {
    var showSyntheticDialog by remember { mutableStateOf(false) }
    var showPlaylistsDialog by remember { mutableStateOf(false) }
    var showFoldersDialog by remember { mutableStateOf(false) }
    var showProfilesDialog by remember { mutableStateOf(false) }
    var showSetupDialog by remember { mutableStateOf(false) }
    var quickTagTargets by remember { mutableStateOf<List<AudioTrackItem>?>(null) }
    var detailTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var showV9PlayerDialog by remember { mutableStateOf(false) }
    var v9IntelTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var v9QuickActionsTarget by remember { mutableStateOf<Pair<Boolean, AudioTrackItem?>>(false to null) }
    var showV10Studio by remember { mutableStateOf(false) }
    var showV11Studio by remember { mutableStateOf(false) }
    var showAiCenter by remember { mutableStateOf(false) }
    var showModelLibrary by remember { mutableStateOf(false) }
    var showExtensionCenter by remember { mutableStateOf(false) }
    var showSystemSetup by remember { mutableStateOf(false) }
    var showVlcPlayer by remember { mutableStateOf(false) }
    var showHybridWorkflow by remember { mutableStateOf(false) }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            onAddWatchedFolder(treeUri)
        }
    }

    val filtered = remember(
        tracks,
        uiState.searchQuery,
        uiState.formatFilter,
        uiState.folderFilter,
        uiState.sortMode,
        uiState.activePlaylistId,
        uiState.activePlaylistTrackIds
    ) {
        val base = tracks.filter { t ->
            val plOk = uiState.activePlaylistId == null || t.id in uiState.activePlaylistTrackIds
            val qOk = uiState.searchQuery.isBlank() ||
                t.displayName.contains(uiState.searchQuery, ignoreCase = true) ||
                t.format.contains(uiState.searchQuery, ignoreCase = true)
            val folderOk = when (uiState.folderFilter) {
                "ALL" -> true
                else -> t.folderCategory.equals(uiState.folderFilter, ignoreCase = true)
            }
            val fOk = when (uiState.formatFilter) {
                "ALL" -> true
                "OUTPUT" -> t.isProcessed
                "MUSIC" -> !t.isProcessed
                else -> t.format.equals(uiState.formatFilter, ignoreCase = true)
            }
            plOk && qOk && folderOk && fOk
        }
        when (uiState.sortMode) {
            LibrarySort.DATE_DESC -> base.sortedByDescending { it.importedAt }
            LibrarySort.NAME_ASC -> base.sortedBy { it.displayName.lowercase() }
            LibrarySort.DURATION_DESC -> base.sortedByDescending { it.durationMs }
            LibrarySort.SIZE_DESC -> base.sortedByDescending { it.sizeBytes }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "UAO System",
            subtitle = "LOCAL OFFLINE AUDIO WORKSTATION · ${tracks.size} FILE(S)",
            actions = {
                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.testTag("theme_toggle_button")
                ) {
                    Icon(
                        imageVector = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "Toggle light or dark studio theme"
                    )
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
        ) {
            // Quick import & test signal bar
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { audioPicker.launch(arrayOf("audio/*")) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("import_audio_button")
                    ) {
                        Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Audio", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showSyntheticDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("generate_test_signal_button")
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test Signal", maxLines = 1)
                    }
                }
            }

            // Multi-select batch banner
            if (uiState.selectedMultiIds.isNotEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${uiState.selectedMultiIds.size} selected",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onClearMulti) { Text("Clear") }
                            FilledTonalButton(
                                onClick = {
                                    quickTagTargets = tracks.filter { it.id in uiState.selectedMultiIds }
                                },
                                modifier = Modifier.padding(end = 6.dp).testTag("quick_tag_banner_button")
                            ) {
                                Text("Tag")
                            }
                            Button(
                                onClick = onSendToBatch,
                                modifier = Modifier.testTag("send_to_batch_button")
                            ) {
                                Text("Batch")
                            }
                        }
                    }
                }
            }

            // Search bar
            item {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Search audio files by name or format…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_search_input")
                )
            }

            // Phase 2 quick actions: Watched SAF Folders, Playlists & Library Diagnostic
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { showFoldersDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("watch_folder_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Folders (${watchedFolders.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showPlaylistsDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("playlists_button")
                    ) {
                        Icon(Icons.Default.QueueMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Lists (${playlists.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onRunHealthScan,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("health_scan_button")
                    ) {
                        Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Scan QA", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Phase 3 quick actions: Artist Profiles & Setup Assistant
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { showProfilesDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("artist_profiles_button")
                    ) {
                        Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Profiles (${artistProfiles.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showSetupDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("setup_assistant_button")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (preferences.setupCompleted) "Setup ✓" else "Setup",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            // V9/V10/V11 Smart Player, Quick Actions, AI Mastering & Restoration Studio (2x2 row for 48dp targets)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showV9PlayerDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v9_player_button")
                        ) {
                            Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Player", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                val activeTrack = tracks.firstOrNull { it.id == uiState.selectedTrackId }
                                v9QuickActionsTarget = true to activeTrack
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v9_quick_actions_button")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Actions", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { showV10Studio = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v10_studio_button")
                        ) {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("V10 AI", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = { showV11Studio = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v11_studio_button")
                        ) {
                            Icon(Icons.Default.Healing, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("V11 Restore", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // V12 AI Center, Model Library, Extensions, System Telemetry, VLC Player & Hybrid Workflow
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "V12 AI & SYSTEM WORKSPACE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { showAiCenter = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v12_ai_center_button")
                        ) {
                            Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("AI Center", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        FilledTonalButton(
                            onClick = { showModelLibrary = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v12_model_library_button")
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("LLM", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        FilledTonalButton(
                            onClick = { showExtensionCenter = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v12_extension_center_button")
                        ) {
                            Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Options", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showSystemSetup = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v12_system_setup_button")
                        ) {
                            Icon(Icons.Default.SettingsSuggest, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Système", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { showVlcPlayer = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v12_vlc_player_button")
                        ) {
                            Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("VLC Player", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = { showHybridWorkflow = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v12_hybrid_workflow_button")
                        ) {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Workflow IA", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            if (uiState.activePlaylistId != null) {
                val activePlName = playlists.firstOrNull { it.id == uiState.activePlaylistId }?.name ?: "Playlist"
                item {
                    AssistChip(
                        onClick = { onSelectPlaylist(null) },
                        label = { Text("Playlist: $activePlName · Clear") },
                        leadingIcon = { Icon(Icons.Default.PlaylistPlay, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Clear playlist filter", modifier = Modifier.size(16.dp)) }
                    )
                }
            }

            // Visible folder tabs (UAO-DATA/MUSIC, OUTPUT, REFERENCES)
            item {
                val folders = listOf("ALL", "MUSIC", "OUTPUT", "REFERENCES")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    folders.forEach { folder ->
                        val count = if (folder == "ALL") tracks.size else tracks.count { it.folderCategory.equals(folder, true) }
                        FilterChip(
                            selected = uiState.folderFilter == folder,
                            onClick = { onFolderFilterChange(folder) },
                            label = {
                                Text(
                                    "${folder.take(3)} ($count)",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            modifier = Modifier.weight(1f).testTag("folder_tab_${folder.lowercase()}")
                        )
                    }
                }
            }

            // Filter & Sort chips
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val filters = listOf("ALL", "WAV", "MP3", "M4A", "FLAC")
                    items(filters) { fmt ->
                        FilterChip(
                            selected = uiState.formatFilter == fmt,
                            onClick = { onFilterChange(fmt) },
                            label = { Text(fmt) },
                            modifier = Modifier.testTag("filter_chip_${fmt.lowercase()}")
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = NominalGreen, modifier = Modifier.size(16.dp))
                        Text(
                            "Originals preserved · SAF sandboxed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    var sortExpanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { sortExpanded = true }) {
                            Icon(Icons.Default.Sort, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(uiState.sortMode.label)
                        }
                        DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                            LibrarySort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s.label) },
                                    onClick = { onSortChange(s); sortExpanded = false }
                                )
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.LibraryMusic,
                        title = if (tracks.isEmpty()) "No audio files yet" else "No matching files",
                        subtitle = if (tracks.isEmpty())
                            "Import WAV/MP3/M4A/FLAC via Android SAF or generate a calibrated synthetic WAV test signal to test all 12 DSP modules immediately."
                        else "Try clearing your search or format filter.",
                        actionLabel = if (tracks.isEmpty()) "Generate Studio Test Signal" else null,
                        onAction = if (tracks.isEmpty()) ({ showSyntheticDialog = true }) else null
                    )
                }
            } else {
                items(filtered, key = { it.id }) { track ->
                    val isSelected = uiState.selectedTrackId == track.id
                    val isMulti = track.id in uiState.selectedMultiIds
                    TrackLibraryCard(
                        track = track,
                        isSelected = isSelected,
                        isMultiSelected = isMulti,
                        onClick = { onSelectTrack(track); detailTrack = track },
                        onToggleMulti = { onToggleMulti(track.id) },
                        onPlay = { onPlayTrack(track) },
                        onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                        onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                        onDelete = { onDeleteTrack(track) }
                    )
                }
            }
        }
    }

    if (showSyntheticDialog) {
        AlertDialog(
            onDismissRequest = { showSyntheticDialog = false },
            icon = { Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Generate Synthetic Test WAV") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Create a reproducible 6-second 44.1 kHz stereo WAV in UAO-DATA/MUSIC/ for QA & DSP validation (no personal masters used).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SyntheticSignalType.entries.forEach { sig ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    showSyntheticDialog = false
                                    onGenerateSynthetic(sig)
                                }
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                .testTag("synth_${sig.name.lowercase()}"),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(sig.label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                Text(sig.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSyntheticDialog = false }) { Text("Close") } }
        )
    }

    detailTrack?.let { t ->
        AlertDialog(
            onDismissRequest = { detailTrack = null },
            title = { Text(t.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Folder: UAO-DATA/${t.folderCategory}/", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text("Format: ${t.format} · Codec: ${t.codec}", style = MaterialTheme.typography.bodySmall)
                    val bitsLabel = if (t.bitDepth > 0) "${t.bitDepth}-bit" else "Non disponible"
                    val chLabel = when { t.channels <= 0 -> "Non disponible"; t.channels == 1 -> "Mono"; else -> "${t.channels}ch" }
                    Text("Audio: ${t.sampleRate} Hz · $bitsLabel · $chLabel", style = MaterialTheme.typography.bodySmall)
                    Text("Duration: ${formatDuration(t.durationMs)} · Size: ${formatBytes(t.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                    if (t.lastLufs != null) {
                        Text("Last LUFS: ${"%.1f".format(t.lastLufs)} · True Peak: ${"%.1f".format(t.lastTruePeakDb ?: 0.0)} dBTP", style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                    }
                    Text("SHA-256: ${t.sha256.take(24)}…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("Open directly in module:", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { detailTrack = null; onOpenModule(ModuleType.ANALYZE, t) }, modifier = Modifier.weight(1f)) {
                            Text("Analyze", maxLines = 1)
                        }
                        FilledTonalButton(onClick = { detailTrack = null; onOpenModule(ModuleType.MASTER, t) }, modifier = Modifier.weight(1f)) {
                            Text("Master", maxLines = 1)
                        }
                        FilledTonalButton(onClick = { detailTrack = null; onOpenModule(ModuleType.CLEANING, t) }, modifier = Modifier.weight(1f)) {
                            Text("Clean", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            detailTrack = null
                            quickTagTargets = listOf(t)
                        },
                        modifier = Modifier.fillMaxWidth().testTag("detail_quick_tag_button")
                    ) {
                        Icon(Icons.Default.Label, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Quick Tag with Profile (Preview)")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { detailTrack = null; v9IntelTrack = t },
                            modifier = Modifier.weight(1f).testTag("detail_v9_intel_button")
                        ) {
                            Icon(Icons.Default.Insights, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Track Intel", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { detailTrack = null; v9QuickActionsTarget = true to t },
                            modifier = Modifier.weight(1f).testTag("detail_v9_actions_button")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Actions", maxLines = 1)
                        }
                    }
                    if (playlists.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("Add to playlist:", style = MaterialTheme.typography.titleSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(playlists, key = { it.id }) { pl ->
                                AssistChip(
                                    onClick = { onAddTrackToPlaylist(pl.id, t.id, pl.name) },
                                    label = { Text(pl.name, maxLines = 1) },
                                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { detailTrack = null }) { Text("Close") } }
        )
    }

    if (showPlaylistsDialog) {
        PlaylistsDialog(
            playlists = playlists,
            activePlaylistId = uiState.activePlaylistId,
            onSelectPlaylist = onSelectPlaylist,
            onCreatePlaylist = onCreatePlaylist,
            onDeletePlaylist = onDeletePlaylist,
            onDismiss = { showPlaylistsDialog = false }
        )
    }

    if (showFoldersDialog) {
        WatchedFoldersDialog(
            folders = watchedFolders,
            onPickNewFolder = { folderPicker.launch(null) },
            onRescanFolder = onRescanWatchedFolder,
            onRemoveFolder = onRemoveWatchedFolder,
            onDismiss = { showFoldersDialog = false }
        )
    }

    uiState.healthSummary?.let { summary ->
        LibraryHealthDialog(
            summary = summary,
            onRescan = onRunHealthScan,
            onDismiss = onDismissHealthScan
        )
    }

    if (showProfilesDialog) {
        ArtistProfilesDialog(
            profiles = artistProfiles,
            onSaveProfile = onSaveArtistProfile,
            onDuplicateProfile = onDuplicateArtistProfile,
            onSetDefaultProfile = onSetDefaultArtistProfile,
            onDeleteProfile = onDeleteArtistProfile,
            onDismiss = { showProfilesDialog = false }
        )
    }

    quickTagTargets?.let { targetTracks ->
        QuickTagDialog(
            tracks = targetTracks,
            profiles = artistProfiles,
            onLoadPreview = onLoadQuickTagPreview,
            onApplyQuickTag = onApplyQuickTag,
            onDismiss = { quickTagTargets = null }
        )
    }

    if (showSetupDialog) {
        SetupAssistantDialog(
            prefs = preferences,
            onSaveSetup = onSaveSetupConfig,
            onDismiss = { showSetupDialog = false }
        )
    }

    if (showV9PlayerDialog) {
        val current = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
        V9NowPlayingDialog(
            tracks = tracks,
            initialTrack = current,
            onPlayTrack = onPlayTrack,
            onOpenTrackIntel = { t ->
                showV9PlayerDialog = false
                v9IntelTrack = t
            },
            onOpenQuickActions = { t ->
                showV9PlayerDialog = false
                v9QuickActionsTarget = true to t
            },
            onDismiss = { showV9PlayerDialog = false }
        )
    }

    v9IntelTrack?.let { t ->
        V9TrackIntelligenceDialog(
            track = t,
            latestAnalysis = uiState.latestAnalysis,
            onOpenQuickActions = { target ->
                v9IntelTrack = null
                v9QuickActionsTarget = true to target
            },
            onDismiss = { v9IntelTrack = null }
        )
    }

    if (v9QuickActionsTarget.first) {
        V9QuickActionsDialog(
            track = v9QuickActionsTarget.second,
            latestAnalysis = uiState.latestAnalysis,
            onInvokeAction = { module, t ->
                if (t != null) onSelectTrack(t)
                onOpenModule(module, t)
            },
            onDismiss = { v9QuickActionsTarget = false to null }
        )
    }

    if (showV10Studio) {
        val activeTrack = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
        V10MasteringStudioDialog(
            track = activeTrack,
            onDismiss = { showV10Studio = false }
        )
    }

    if (showV11Studio) {
        val activeTrack = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
        V11RestorationStudioDialog(
            track = activeTrack,
            allTracks = tracks,
            onPlayFile = { file, label ->
                activeTrack?.let { onPlayTrack(it.copy(filePath = file.absolutePath, displayName = "${it.displayName} ($label)")) }
            },
            onDismiss = { showV11Studio = false }
        )
    }

    if (showAiCenter) {
        AiCenterDialog(onDismissRequest = { showAiCenter = false })
    }

    if (showModelLibrary) {
        ModelLibraryDialog(onDismissRequest = { showModelLibrary = false })
    }

    if (showExtensionCenter) {
        ExtensionCenterDialog(onDismissRequest = { showExtensionCenter = false })
    }

    if (showSystemSetup) {
        SystemSetupDialog(onDismissRequest = { showSystemSetup = false })
    }

    if (showVlcPlayer) {
        val current = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
        VlcPlayerDialog(
            tracks = tracks,
            initialTrack = current,
            onPlayTrack = onPlayTrack,
            onDismissRequest = { showVlcPlayer = false }
        )
    }

    if (showHybridWorkflow) {
        val activeTrack = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
        if (activeTrack != null) {
            HybridWorkflowDialog(
                track = activeTrack,
                onDismissRequest = { showHybridWorkflow = false }
            )
        }
    }
}

@Composable
private fun TrackLibraryCard(
    track: AudioTrackItem,
    isSelected: Boolean,
    isMultiSelected: Boolean,
    onClick: () -> Unit,
    onToggleMulti: () -> Unit,
    onPlay: () -> Unit,
    onAnalyze: () -> Unit,
    onMaster: () -> Unit,
    onDelete: () -> Unit
) {
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(if (isSelected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("track_card_${track.id}"),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = isMultiSelected,
                    onCheckedChange = { onToggleMulti() }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = track.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    if (track.isProcessed) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.primaryContainer
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (track.isProcessed) "OUTPUT" else track.format,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (track.isProcessed) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val cardBits = if (track.bitDepth > 0) "${track.bitDepth}-bit" else "Non disponible"
                    val cardCh = when { track.channels <= 0 -> "Non disponible"; track.channels == 1 -> "Mono"; else -> "${track.channels}ch" }
                    Text(
                        text = "${track.sampleRate / 1000.0} kHz · $cardBits · $cardCh · ${formatDuration(track.durationMs)} · ${formatBytes(track.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (track.lastLufs != null) {
                        Text(
                            text = "LUFS ${"%.1f".format(track.lastLufs)} · TP ${"%.1f".format(track.lastTruePeakDb ?: 0.0)} dBTP · Clips ${track.lastClippingCount ?: 0}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                IconButton(onClick = onPlay, modifier = Modifier.testTag("play_track_${track.id}")) {
                    Icon(Icons.Default.PlayCircle, contentDescription = "Play audio", tint = MaterialTheme.colorScheme.primary)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onAnalyze, modifier = Modifier.testTag("analyze_track_${track.id}")) {
                    Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Analyze")
                }
                TextButton(onClick = onMaster) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Master")
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_track_${track.id}")) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete track", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}
