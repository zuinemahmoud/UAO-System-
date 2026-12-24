package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.library.QuickActionsCenter
import com.example.core.library.WorkspaceTarget
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.LibrarySort
import com.example.core.models.LibraryViewMode
import com.example.core.models.ModuleType
import com.example.core.models.QuickTagPreviewItem
import com.example.core.models.SyntheticSignalType
import com.example.data.UaoRepository
import com.example.data.prefs.UaoPreferences
import com.example.ui.UaoUiState
import com.example.ui.components.*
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
    onSaveSetupConfig: (String, String, String, String, String, String, String, Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onSetViewMode: (LibraryViewMode) -> Unit = {},
    onToggleFavorite: (AudioTrackItem) -> Unit = {},
    onRenamePlaylist: (Long, String, String) -> Unit = { _, _, _ -> },
    onDuplicatePlaylist: (Long) -> Unit = {},
    onUpdatePlaylistCover: (Long, String) -> Unit = { _, _ -> },
    onRemoveTrackFromPlaylist: (Long, Long) -> Unit = { _, _ -> },
    onMovePlaylistTrack: (Long, Int, Int) -> Unit = { _, _, _ -> },
    onCreatePlaylistFromAlbum: (String, List<AudioTrackItem>) -> Unit = { _, _ -> },
    onPreviewPlaylistAsAlbum: suspend (Long, String) -> UaoRepository.PlaylistAlbumExportPreview? = { _, _ -> null },
    onExportPlaylistAsAlbum: (Long, String, String, String) -> Unit = { _, _, _, _ -> },
    onOpenOptions: () -> Unit = {},
    integratedPlayerSlot: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    var showSyntheticDialog by remember { mutableStateOf(false) }
    var showPlaylistsDialog by remember { mutableStateOf(false) }
    var showFoldersDialog by remember { mutableStateOf(false) }
    var showProfilesDialog by remember { mutableStateOf(false) }
    var quickTagTargets by remember { mutableStateOf<List<AudioTrackItem>?>(null) }
    var detailTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var showV9PlayerDialog by remember { mutableStateOf(false) }
    var v9IntelTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var v9QuickActionsTarget by remember { mutableStateOf<Pair<Boolean, AudioTrackItem?>>(false to null) }
    var showVlcPlayer by remember { mutableStateOf(false) }

    val libraryQuickActions = remember(tracks.size, uiState.selectedTrackId) {
        QuickActionsCenter.loadWorkspaceActions(context, WorkspaceTarget.LIBRARY)
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) onAddWatchedFolder(treeUri)
    }

    val filtered = remember(
        tracks,
        uiState.searchQuery,
        uiState.formatFilter,
        uiState.folderFilter,
        uiState.sortMode,
        uiState.activePlaylistId,
        uiState.activePlaylistTrackIds,
        uiState.libraryViewMode
    ) {
        val base = tracks.filter { t ->
            val plOk = uiState.libraryViewMode == LibraryViewMode.PLAYLISTS ||
                uiState.activePlaylistId == null ||
                t.id in uiState.activePlaylistTrackIds
            val qOk = uiState.searchQuery.isBlank() ||
                t.displayName.contains(uiState.searchQuery, ignoreCase = true) ||
                t.format.contains(uiState.searchQuery, ignoreCase = true) ||
                t.artist.contains(uiState.searchQuery, ignoreCase = true) ||
                t.album.contains(uiState.searchQuery, ignoreCase = true)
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
            val modeOk = when (uiState.libraryViewMode) {
                LibraryViewMode.FAVORITES -> t.isFavorite
                LibraryViewMode.HISTORY -> t.lastPlayedAt > 0L
                LibraryViewMode.UNSORTED -> t.artist.isBlank() && t.album.isBlank() && t.genre.isBlank()
                else -> true
            }
            plOk && qOk && folderOk && fOk && modeOk
        }
        when (uiState.libraryViewMode) {
            LibraryViewMode.RECENTLY_ADDED -> base.sortedByDescending { it.importedAt }
            LibraryViewMode.HISTORY -> base.sortedByDescending { it.lastPlayedAt }
            else -> when (uiState.sortMode) {
                LibrarySort.DATE_DESC -> base.sortedByDescending { it.importedAt }
                LibrarySort.NAME_ASC -> base.sortedBy { it.displayName.lowercase() }
                LibrarySort.DURATION_DESC -> base.sortedByDescending { it.durationMs }
                LibrarySort.SIZE_DESC -> base.sortedByDescending { it.sizeBytes }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "UAO Bibliothèque",
            subtitle = "LOCAL OFFLINE LIBRARY · ${tracks.size} FILE(S) · ${uiState.libraryViewMode.label.uppercase()}",
            actions = {
                IconButton(
                    onClick = onOpenOptions,
                    modifier = Modifier.testTag("library_open_options_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Ouvrir Options unifiées"
                    )
                }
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

        if (integratedPlayerSlot != null) {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                integratedPlayerSlot()
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp)
        ) {
            // Primary library actions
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
                                onClick = { quickTagTargets = tracks.filter { it.id in uiState.selectedMultiIds } },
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
                    placeholder = { Text("Rechercher titre, artiste, album ou format…") },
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

            // 10 Library View Modes
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LibraryViewMode.entries, key = { it.name }) { mode ->
                        FilterChip(
                            selected = uiState.libraryViewMode == mode,
                            onClick = { onSetViewMode(mode) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("lib_view_${mode.name.lowercase()}")
                        )
                    }
                }
            }

            // Clean Library organization & listening shortcuts (no scattered settings dialogs)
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
                        onClick = { showV9PlayerDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("v9_player_button")
                    ) {
                        Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Now Playing", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showVlcPlayer = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.weight(1f).testTag("v12_vlc_player_button")
                    ) {
                        Icon(Icons.Default.QueuePlayNext, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Multi-Player", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Customizable Quick Actions Strip (Library Workspace)
            if (libraryQuickActions.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "ACTIONS RAPIDES BIBLIOTHÈQUE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(
                                onClick = onOpenOptions,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Personnaliser", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(libraryQuickActions.take(10), key = { it.spec.id }) { itemAction ->
                                val activeTrack = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
                                AssistChip(
                                    onClick = {
                                        QuickActionsCenter.recordUsage(context, itemAction.spec, activeTrack?.displayName ?: "Workspace")
                                        onOpenModule(itemAction.spec.targetModule, activeTrack)
                                    },
                                    enabled = itemAction.hardwareCompatible,
                                    leadingIcon = {
                                        Icon(
                                            if (itemAction.isFavorite) Icons.Default.Star else Icons.Default.Bolt,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = { Text(itemAction.spec.title, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("lib_quick_${itemAction.spec.id}")
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.activePlaylistId != null && uiState.libraryViewMode != LibraryViewMode.PLAYLISTS) {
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
                            "Originaux préservés · ${filtered.size} affiché(s)",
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

            // View Mode Content
            when (uiState.libraryViewMode) {
                LibraryViewMode.PLAYLISTS -> {
                    item {
                        PlaylistWorkspaceSection(
                            playlists = playlists,
                            activePlaylistId = uiState.activePlaylistId,
                            activeOrderedIds = uiState.activePlaylistOrderedIds,
                            allTracks = tracks,
                            onSelectPlaylist = onSelectPlaylist,
                            onCreatePlaylist = onCreatePlaylist,
                            onRenamePlaylist = onRenamePlaylist,
                            onDuplicatePlaylist = onDuplicatePlaylist,
                            onUpdatePlaylistCover = onUpdatePlaylistCover,
                            onDeletePlaylist = onDeletePlaylist,
                            onMoveTrack = onMovePlaylistTrack,
                            onRemoveTrack = onRemoveTrackFromPlaylist,
                            onPlayTrack = onPlayTrack,
                            onPreviewPlaylistAsAlbum = onPreviewPlaylistAsAlbum,
                            onExportPlaylistAsAlbum = onExportPlaylistAsAlbum
                        )
                    }
                }

                LibraryViewMode.GRID -> {
                    if (filtered.isEmpty()) {
                        item { LibraryEmptyPanel(tracks.isEmpty()) { showSyntheticDialog = true } }
                    } else {
                        val rows = filtered.chunked(2)
                        items(rows, key = { pair -> pair.joinToString("_") { it.id.toString() } }) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { track ->
                                    TrackGridTile(
                                        track = track,
                                        isSelected = uiState.selectedTrackId == track.id,
                                        onClick = { onSelectTrack(track); detailTrack = track },
                                        onToggleFavorite = { onToggleFavorite(track) },
                                        onPlay = { onPlayTrack(track) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                LibraryViewMode.ALBUMS -> {
                    val grouped = filtered.groupBy { it.album.ifBlank { "Sans album" } }.entries.toList()
                    if (grouped.isEmpty()) {
                        item { LibraryEmptyPanel(tracks.isEmpty()) { showSyntheticDialog = true } }
                    } else {
                        grouped.forEach { (albumName, groupTracks) ->
                            item(key = "album_hdr_$albumName") {
                                GroupHeaderCard(
                                    icon = Icons.Default.Album,
                                    title = albumName,
                                    subtitle = "${groupTracks.size} piste(s)",
                                    primaryActionLabel = "Créer Playlist",
                                    onPrimaryAction = { onCreatePlaylistFromAlbum(albumName, groupTracks) },
                                    secondaryActionLabel = "Lire",
                                    onSecondaryAction = { groupTracks.firstOrNull()?.let(onPlayTrack) }
                                )
                            }
                            items(groupTracks, key = { "alb_${albumName}_${it.id}" }) { track ->
                                TrackLibraryCard(
                                    track = track,
                                    isSelected = uiState.selectedTrackId == track.id,
                                    isMultiSelected = track.id in uiState.selectedMultiIds,
                                    onClick = { onSelectTrack(track); detailTrack = track },
                                    onToggleMulti = { onToggleMulti(track.id) },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                    onPlay = { onPlayTrack(track) },
                                    onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                    onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                    onDelete = { onDeleteTrack(track) }
                                )
                            }
                        }
                    }
                }

                LibraryViewMode.ARTISTS -> {
                    val grouped = filtered.groupBy { it.artist.ifBlank { "Artiste inconnu" } }.entries.toList()
                    if (grouped.isEmpty()) {
                        item { LibraryEmptyPanel(tracks.isEmpty()) { showSyntheticDialog = true } }
                    } else {
                        grouped.forEach { (artistName, groupTracks) ->
                            item(key = "artist_hdr_$artistName") {
                                GroupHeaderCard(
                                    icon = Icons.Default.Person,
                                    title = artistName,
                                    subtitle = "${groupTracks.size} piste(s)",
                                    primaryActionLabel = "Tout lire",
                                    onPrimaryAction = { groupTracks.firstOrNull()?.let(onPlayTrack) }
                                )
                            }
                            items(groupTracks, key = { "art_${artistName}_${it.id}" }) { track ->
                                TrackLibraryCard(
                                    track = track,
                                    isSelected = uiState.selectedTrackId == track.id,
                                    isMultiSelected = track.id in uiState.selectedMultiIds,
                                    onClick = { onSelectTrack(track); detailTrack = track },
                                    onToggleMulti = { onToggleMulti(track.id) },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                    onPlay = { onPlayTrack(track) },
                                    onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                    onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                    onDelete = { onDeleteTrack(track) }
                                )
                            }
                        }
                    }
                }

                LibraryViewMode.FOLDERS -> {
                    val grouped = filtered.groupBy { it.folderCategory.ifBlank { "MUSIC" } }.entries.toList()
                    if (grouped.isEmpty()) {
                        item { LibraryEmptyPanel(tracks.isEmpty()) { showSyntheticDialog = true } }
                    } else {
                        grouped.forEach { (folderCat, groupTracks) ->
                            item(key = "folder_hdr_$folderCat") {
                                GroupHeaderCard(
                                    icon = Icons.Default.Folder,
                                    title = "UAO-DATA/$folderCat/",
                                    subtitle = "${groupTracks.size} fichier(s) · ${watchedFolders.size} dossier(s) SAF surveillé(s)",
                                    primaryActionLabel = "Gérer SAF",
                                    onPrimaryAction = { showFoldersDialog = true }
                                )
                            }
                            items(groupTracks, key = { "fld_${folderCat}_${it.id}" }) { track ->
                                TrackLibraryCard(
                                    track = track,
                                    isSelected = uiState.selectedTrackId == track.id,
                                    isMultiSelected = track.id in uiState.selectedMultiIds,
                                    onClick = { onSelectTrack(track); detailTrack = track },
                                    onToggleMulti = { onToggleMulti(track.id) },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                    onPlay = { onPlayTrack(track) },
                                    onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                    onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                    onDelete = { onDeleteTrack(track) }
                                )
                            }
                        }
                    }
                }

                else -> {
                    if (filtered.isEmpty()) {
                        item { LibraryEmptyPanel(tracks.isEmpty()) { showSyntheticDialog = true } }
                    } else {
                        items(filtered, key = { it.id }) { track ->
                            TrackLibraryCard(
                                track = track,
                                isSelected = uiState.selectedTrackId == track.id,
                                isMultiSelected = track.id in uiState.selectedMultiIds,
                                onClick = { onSelectTrack(track); detailTrack = track },
                                onToggleMulti = { onToggleMulti(track.id) },
                                onToggleFavorite = { onToggleFavorite(track) },
                                onPlay = { onPlayTrack(track) },
                                onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                onDelete = { onDeleteTrack(track) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSyntheticDialog) {
        BackHandler { showSyntheticDialog = false }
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
        BackHandler { detailTrack = null }
        AlertDialog(
            onDismissRequest = { detailTrack = null },
            title = { Text(t.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Folder: UAO-DATA/${t.folderCategory}/", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    if (t.artist.isNotBlank() || t.album.isNotBlank() || t.genre.isNotBlank()) {
                        Text(
                            listOfNotNull(
                                t.artist.takeIf { it.isNotBlank() },
                                t.album.takeIf { it.isNotBlank() },
                                t.genre.takeIf { it.isNotBlank() }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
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
                    Text("Ouvrir dans Studio :", style = MaterialTheme.typography.titleSmall)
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
                        Text("Ajouter à une playlist :", style = MaterialTheme.typography.titleSmall)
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

    if (showVlcPlayer) {
        val current = tracks.firstOrNull { it.id == uiState.selectedTrackId } ?: tracks.firstOrNull()
        VlcPlayerDialog(
            tracks = tracks,
            initialTrack = current,
            onPlayTrack = onPlayTrack,
            onDismissRequest = { showVlcPlayer = false }
        )
    }
}

@Composable
private fun LibraryEmptyPanel(noTracksAtAll: Boolean, onGenerateSynthetic: () -> Unit) {
    EmptyStatePanel(
        icon = Icons.Default.LibraryMusic,
        title = if (noTracksAtAll) "Aucun fichier audio" else "Aucun résultat dans cette vue",
        subtitle = if (noTracksAtAll)
            "Importez WAV/MP3/M4A/FLAC via Android SAF ou générez un signal de test synthétique."
        else "Essayez de changer le mode de vue, la recherche ou le filtre.",
        actionLabel = if (noTracksAtAll) "Generate Studio Test Signal" else null,
        onAction = if (noTracksAtAll) onGenerateSynthetic else null
    )
}
