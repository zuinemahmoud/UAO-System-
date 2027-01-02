package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.library.QuickActionsCenter
import com.example.core.library.TrackEditionInspector
import com.example.core.library.WorkspaceTarget
import com.example.core.metadata.AudioMetadataEngine
import com.example.core.metadata.AudioMetadataRecord
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.LibraryDisplayStyle
import com.example.core.models.LibrarySort
import com.example.core.models.LibraryViewMode
import com.example.core.models.ModuleType
import com.example.core.models.QuickTagPreviewItem
import com.example.core.models.SyntheticSignalType
import com.example.data.UaoRepository
import com.example.data.db.OperationReportEntity
import com.example.data.prefs.UaoPreferences
import com.example.ui.UaoUiState
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(
    tracks: List<AudioTrackItem>,
    reports: List<OperationReportEntity> = emptyList(),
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
    onSelectAllMulti: () -> Unit = {},
    onInvertMulti: () -> Unit = {},
    onClearMulti: () -> Unit,
    onSendToBatch: () -> Unit,
    onPlayTrack: (AudioTrackItem) -> Unit,
    onPlayNext: (AudioTrackItem) -> Unit = {},
    onAddToQueue: (AudioTrackItem) -> Unit = {},
    onOpenFullscreenPlayer: () -> Unit = {},
    onResumeLastTrack: () -> Unit = {},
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
    onSetDisplayStyle: (LibraryDisplayStyle) -> Unit = {},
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
    onConvertAndExportToSaf: ((AudioTrackItem, com.example.core.models.ExportParams, android.net.Uri, String) -> Unit)? = null,
    onShowMessage: (String) -> Unit = {},
    integratedPlayerSlot: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showSyntheticDialog by remember { mutableStateOf(false) }
    var showPlaylistsDialog by remember { mutableStateOf(false) }
    var showFoldersDialog by remember { mutableStateOf(false) }
    var showProfilesDialog by remember { mutableStateOf(false) }
    var quickTagTargets by remember { mutableStateOf<List<AudioTrackItem>?>(null) }
    var detailTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var safExportTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var v9IntelTrack by remember { mutableStateOf<AudioTrackItem?>(null) }
    var v9QuickActionsTarget by remember { mutableStateOf<Pair<Boolean, AudioTrackItem?>>(false to null) }
    var controlsExpanded by rememberSaveable { mutableStateOf(false) }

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

    val editionByTrackId = remember(tracks, reports) {
        TrackEditionInspector.inspectAll(tracks, reports)
    }

    val filtered = remember(
        tracks,
        editionByTrackId,
        uiState.searchQuery,
        uiState.formatFilter,
        uiState.folderFilter,
        uiState.sortMode,
        uiState.activePlaylistId,
        uiState.activePlaylistTrackIds,
        uiState.libraryViewMode
    ) {
        val base = tracks.filter { t ->
            val ed = editionByTrackId[t.id]
            val plOk = uiState.libraryViewMode == LibraryViewMode.PLAYLISTS ||
                uiState.activePlaylistId == null ||
                t.id in uiState.activePlaylistTrackIds
            val qOk = uiState.searchQuery.isBlank() ||
                t.displayName.contains(uiState.searchQuery, ignoreCase = true) ||
                t.format.contains(uiState.searchQuery, ignoreCase = true) ||
                (ed?.effectiveArtist ?: t.artist).contains(uiState.searchQuery, ignoreCase = true) ||
                (ed?.effectiveAlbum ?: t.album).contains(uiState.searchQuery, ignoreCase = true) ||
                (ed?.effectiveGenre ?: t.genre).contains(uiState.searchQuery, ignoreCase = true) ||
                (ed?.badges?.any { it.shortLabel.contains(uiState.searchQuery, ignoreCase = true) } == true)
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
                LibraryViewMode.UNSORTED -> (ed?.effectiveArtist ?: t.artist).isBlank() &&
                    (ed?.effectiveAlbum ?: t.album).isBlank() &&
                    (ed?.effectiveGenre ?: t.genre).isBlank()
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

    val effectiveStyle = if (uiState.libraryViewMode == LibraryViewMode.GRID) {
        LibraryDisplayStyle.COVER
    } else {
        uiState.libraryDisplayStyle
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "UAO Bibliothèque",
            subtitle = "${tracks.size} PISTE(S) · AFFICHAGE ${effectiveStyle.label.uppercase()} · ${uiState.libraryViewMode.label.uppercase()}",
            moduleActions = listOf(
                StudioModuleAction(
                    id = "library_options",
                    label = "Options unifiées",
                    icon = Icons.Default.Tune,
                    onClick = onOpenOptions,
                    animatedKind = StudioActionAnimatedKind.GEAR,
                    testTag = "library_open_options_button"
                ),
                StudioModuleAction(
                    id = "library_theme",
                    label = if (darkTheme) "Thème Clair" else "Thème Sombre",
                    icon = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                    onClick = onToggleTheme,
                    collapseOnClick = false,
                    testTag = "theme_toggle_button"
                )
            )
        )

        if (integratedPlayerSlot != null) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    integratedPlayerSlot()
                }
            }
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 900.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp)
        ) {
            // Compact collapsible Library toolbar (matches PerformanceHeaderMonitor CPU/RAM bar)
            // Collapsed by default so tracks appear immediately when opening Bibliothèque.
            item {
                val activeFilterCount = remember(
                    uiState.searchQuery,
                    uiState.folderFilter,
                    uiState.formatFilter,
                    uiState.libraryViewMode
                ) {
                    var c = 0
                    if (uiState.searchQuery.isNotBlank()) c++
                    if (uiState.folderFilter != "ALL") c++
                    if (uiState.formatFilter != "ALL") c++
                    if (uiState.libraryViewMode != LibraryViewMode.LIST &&
                        uiState.libraryViewMode != LibraryViewMode.GRID
                    ) c++
                    c
                }
                val totalBytes = remember(filtered) { filtered.sumOf { it.sizeBytes } }
                val processedCount = remember(filtered) { filtered.count { it.isProcessed } }
                val activeBadgeColor = if (activeFilterCount > 0) {
                    com.example.ui.theme.PeakAmber
                } else {
                    NominalGreen
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = 1.dp,
                            color = if (controlsExpanded) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(12.dp)
                        )
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Ultra-compact toggle header bar (same aesthetic as CPU/BUF/RAM bar)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { controlsExpanded = !controlsExpanded }
                                .semantics {
                                    contentDescription = "Options, vues et filtres de la bibliothèque"
                                    stateDescription = if (controlsExpanded) "Déployé" else "Replié"
                                }
                                .testTag("library_controls_toggle")
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(activeBadgeColor)
                            )
                            LibraryCompactPill(
                                label = uiState.folderFilter.take(3),
                                value = "${filtered.size}",
                                accent = NominalGreen,
                                modifier = Modifier.weight(1f)
                            )
                            LibraryCompactPill(
                                label = "VUE",
                                value = effectiveStyle.label.take(6),
                                accent = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1.1f)
                            )
                            LibraryCompactPill(
                                label = if (activeFilterCount > 0) "FILT" else "OPT",
                                value = if (activeFilterCount > 0) "$activeFilterCount" else uiState.formatFilter,
                                accent = activeBadgeColor,
                                modifier = Modifier.weight(1f)
                            )
                            if (activeFilterCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                    modifier = Modifier
                                        .clickable {
                                            onSearchChange("")
                                            onFolderFilterChange("ALL")
                                            onFilterChange("ALL")
                                            onSetViewMode(LibraryViewMode.LIST)
                                        }
                                        .semantics { contentDescription = "Réinitialiser tous les filtres" }
                                        .testTag("library_clear_filters_quick_btn")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = "RÀZ",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                            Icon(
                                imageVector = if (controlsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (controlsExpanded) "Replier les options" else "Afficher les options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Collapsible body holding ALL view modes, tools, quick actions & filters
                        AnimatedVisibility(
                            visible = controlsExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                                // Primary library actions
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { audioPicker.launch(arrayOf("audio/*")) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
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
                                            .heightIn(min = 48.dp)
                                            .testTag("generate_test_signal_button")
                                    ) {
                                        Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Test Signal", maxLines = 1)
                                    }
                                }

                                // Search bar
                                OutlinedTextField(
                                    value = uiState.searchQuery,
                                    onValueChange = onSearchChange,
                                    placeholder = { Text(stringResource(R.string.library_search_placeholder)) },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (uiState.searchQuery.isNotEmpty()) {
                                            IconButton(
                                                onClick = { onSearchChange("") },
                                                modifier = Modifier.size(48.dp)
                                            ) {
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

                                // 3 Distinct Display Styles (Détails / Cover / Liste) + Stats Summary
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "MODE D'AFFICHAGE",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = "${filtered.size} piste(s) · $processedCount traité(s) · ${formatBytes(totalBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            LibraryDisplayStyle.entries.forEach { style ->
                                                val icon = when (style) {
                                                    LibraryDisplayStyle.DETAILS -> Icons.Default.ViewAgenda
                                                    LibraryDisplayStyle.COVER -> Icons.Default.GridView
                                                    LibraryDisplayStyle.LIST -> Icons.AutoMirrored.Filled.ViewList
                                                }
                                                val selected = effectiveStyle == style && uiState.libraryViewMode != LibraryViewMode.PLAYLISTS
                                                FilterChip(
                                                    selected = selected,
                                                    onClick = { onSetDisplayStyle(style) },
                                                    leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                    label = { Text(style.label, style = MaterialTheme.typography.labelMedium, maxLines = 1) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 48.dp)
                                                        .testTag("lib_style_${style.name.lowercase()}")
                                                )
                                            }
                                        }
                                    }
                                }

                                // Library Organization Modes (Albums, Artistes, Dossiers, Playlists, Récents, Favoris, Historique...)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(LibraryViewMode.entries, key = { it.name }) { mode ->
                                        FilterChip(
                                            selected = uiState.libraryViewMode == mode,
                                            onClick = { onSetViewMode(mode) },
                                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("lib_view_${mode.name.lowercase()}")
                                        )
                                    }
                                }

                                // Tools & Management grid
                                Text(
                                    text = "OUTILS & GESTION",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showFoldersDialog = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("watch_folder_button")
                                    ) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Folders (${watchedFolders.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                    }
                                    OutlinedButton(
                                        onClick = { showPlaylistsDialog = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("playlists_button")
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Lists (${playlists.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                    }
                                    OutlinedButton(
                                        onClick = onRunHealthScan,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("health_scan_button")
                                    ) {
                                        Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Scan QA", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showProfilesDialog = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("artist_profiles_button")
                                    ) {
                                        Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Profiles (${artistProfiles.size})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                    }
                                    OutlinedButton(
                                        onClick = onOpenFullscreenPlayer,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("v9_player_button")
                                    ) {
                                        Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.player_open_fullscreen), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                    }
                                    if (preferences.lastTrackId > 0L) {
                                        OutlinedButton(
                                            onClick = onResumeLastTrack,
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_resume_last_button")
                                        ) {
                                            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.player_resume_last), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                        }
                                    } else if (uiState.selectedTrackId != null && filtered.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = {
                                                val targetIdx = filtered.indexOfFirst { it.id == uiState.selectedTrackId }
                                                if (targetIdx >= 0) {
                                                    controlsExpanded = false
                                                    scope.launch {
                                                        listState.animateScrollToItem((targetIdx + 2).coerceAtMost(listState.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1))
                                                    }
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_jump_current_button")
                                        ) {
                                            Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.player_queue_jump_current), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }

                                // Customizable Quick Actions Strip (Library Workspace)
                                if (libraryQuickActions.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                stringResource(R.string.library_quick_actions_heading),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            TextButton(
                                                onClick = onOpenOptions,
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Text(stringResource(R.string.library_customize_action), style = MaterialTheme.typography.labelSmall)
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
                                                    modifier = Modifier.heightIn(min = 48.dp).testTag("lib_quick_${itemAction.spec.id}")
                                                )
                                            }
                                        }
                                    }
                                }

                                // Visible folder tabs (UAO-DATA/MUSIC, OUTPUT, REFERENCES)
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
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("folder_tab_${folder.lowercase()}")
                                        )
                                    }
                                }

                                // Format filter chips
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val filters = listOf("ALL", "WAV", "MP3", "M4A", "FLAC")
                                    items(filters) { fmt ->
                                        FilterChip(
                                            selected = uiState.formatFilter == fmt,
                                            onClick = { onFilterChange(fmt) },
                                            label = { Text(fmt) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_chip_${fmt.lowercase()}")
                                        )
                                    }
                                }

                                // Preserved originals + Sort dropdown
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
                                        TextButton(
                                            onClick = { sortExpanded = true },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(16.dp))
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
                        }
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
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(R.string.library_multi_selected_fmt, uiState.selectedMultiIds.size),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = onSelectAllMulti,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("library_select_all_button")
                                ) { Text(stringResource(R.string.library_select_all)) }
                                TextButton(
                                    onClick = onInvertMulti,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("library_invert_multi_button")
                                ) { Text("Inverser") }
                                TextButton(
                                    onClick = onClearMulti,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("library_clear_multi_button")
                                ) { Text(stringResource(R.string.library_clear_selection)) }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                            ) {
                                FilledTonalButton(
                                    onClick = { quickTagTargets = tracks.filter { it.id in uiState.selectedMultiIds } },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("quick_tag_banner_button")
                                ) {
                                    Text("Tag")
                                }
                                Button(
                                    onClick = onSendToBatch,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("send_to_batch_button")
                                ) {
                                    Text("Batch")
                                }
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
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Clear playlist filter", modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            // (Search, Display Style, Views, Tools, Quick Actions, Folder/Format filters & Sort live inside the collapsible header bar above)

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
                                    TrackCoverGridTile(
                                        track = track,
                                        isSelected = uiState.selectedTrackId == track.id,
                                        isMultiSelected = track.id in uiState.selectedMultiIds,
                                        onClick = { onSelectTrack(track); detailTrack = track },
                                        onToggleMulti = { onToggleMulti(track.id) },
                                        onToggleFavorite = { onToggleFavorite(track) },
                                        onPlay = { onPlayTrack(track) },
                                        onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                        onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                        modifier = Modifier.weight(1f),
                                        editionInfo = editionByTrackId[track.id],
                                        onPlayNext = { onPlayNext(track) },
                                        onAddToQueue = { onAddToQueue(track) },
                                        onOpenModule = { mod -> onOpenModule(mod, track) }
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
                            if (effectiveStyle == LibraryDisplayStyle.COVER) {
                                val rows = groupTracks.chunked(2)
                                items(rows, key = { pair -> "alb_cov_${albumName}_" + pair.joinToString("_") { it.id.toString() } }) { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        pair.forEach { track ->
                                            TrackCoverGridTile(
                                                track = track,
                                                isSelected = uiState.selectedTrackId == track.id,
                                                isMultiSelected = track.id in uiState.selectedMultiIds,
                                                onClick = { onSelectTrack(track); detailTrack = track },
                                                onToggleMulti = { onToggleMulti(track.id) },
                                                onToggleFavorite = { onToggleFavorite(track) },
                                                onPlay = { onPlayTrack(track) },
                                                onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                                onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                                modifier = Modifier.weight(1f),
                                                editionInfo = editionByTrackId[track.id],
                                                onPlayNext = { onPlayNext(track) },
                                                onAddToQueue = { onAddToQueue(track) },
                                                onOpenModule = { mod -> onOpenModule(mod, track) }
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                items(groupTracks, key = { "alb_${albumName}_${it.id}" }) { track ->
                                    if (effectiveStyle == LibraryDisplayStyle.LIST) {
                                        TrackCompactListRow(
                                            index = groupTracks.indexOf(track),
                                            track = track,
                                            isSelected = uiState.selectedTrackId == track.id,
                                            isMultiSelected = track.id in uiState.selectedMultiIds,
                                            onClick = { onSelectTrack(track); detailTrack = track },
                                            onToggleMulti = { onToggleMulti(track.id) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlay = { onPlayTrack(track) },
                                            onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                            onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                            onQuickActions = { v9QuickActionsTarget = true to track },
                                            onDelete = { onDeleteTrack(track) },
                                            editionInfo = editionByTrackId[track.id],
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onExport = { safExportTrack = track },
                                            onOpenModule = { mod -> onOpenModule(mod, track) }
                                        )
                                    } else {
                                        TrackDetailsStudioCard(
                                            track = track,
                                            isSelected = uiState.selectedTrackId == track.id,
                                            isMultiSelected = track.id in uiState.selectedMultiIds,
                                            showTelemetryBadges = preferences.showTelemetryBadges,
                                            onClick = { onSelectTrack(track); detailTrack = track },
                                            onToggleMulti = { onToggleMulti(track.id) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlay = { onPlayTrack(track) },
                                            onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                            onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                            onQuickActions = { v9QuickActionsTarget = true to track },
                                            onDelete = { onDeleteTrack(track) },
                                            editionInfo = editionByTrackId[track.id],
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onExport = { safExportTrack = track },
                                            onOpenModule = { mod -> onOpenModule(mod, track) }
                                        )
                                    }
                                }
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
                            if (effectiveStyle == LibraryDisplayStyle.COVER) {
                                val rows = groupTracks.chunked(2)
                                items(rows, key = { pair -> "art_cov_${artistName}_" + pair.joinToString("_") { it.id.toString() } }) { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        pair.forEach { track ->
                                            TrackCoverGridTile(
                                                track = track,
                                                isSelected = uiState.selectedTrackId == track.id,
                                                isMultiSelected = track.id in uiState.selectedMultiIds,
                                                onClick = { onSelectTrack(track); detailTrack = track },
                                                onToggleMulti = { onToggleMulti(track.id) },
                                                onToggleFavorite = { onToggleFavorite(track) },
                                                onPlay = { onPlayTrack(track) },
                                                onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                                onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                                modifier = Modifier.weight(1f),
                                                editionInfo = editionByTrackId[track.id],
                                                onPlayNext = { onPlayNext(track) },
                                                onAddToQueue = { onAddToQueue(track) },
                                                onOpenModule = { mod -> onOpenModule(mod, track) }
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                items(groupTracks, key = { "art_${artistName}_${it.id}" }) { track ->
                                    if (effectiveStyle == LibraryDisplayStyle.LIST) {
                                        TrackCompactListRow(
                                            index = groupTracks.indexOf(track),
                                            track = track,
                                            isSelected = uiState.selectedTrackId == track.id,
                                            isMultiSelected = track.id in uiState.selectedMultiIds,
                                            onClick = { onSelectTrack(track); detailTrack = track },
                                            onToggleMulti = { onToggleMulti(track.id) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlay = { onPlayTrack(track) },
                                            onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                            onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                            onQuickActions = { v9QuickActionsTarget = true to track },
                                            onDelete = { onDeleteTrack(track) },
                                            editionInfo = editionByTrackId[track.id],
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onExport = { safExportTrack = track },
                                            onOpenModule = { mod -> onOpenModule(mod, track) }
                                        )
                                    } else {
                                        TrackDetailsStudioCard(
                                            track = track,
                                            isSelected = uiState.selectedTrackId == track.id,
                                            isMultiSelected = track.id in uiState.selectedMultiIds,
                                            showTelemetryBadges = preferences.showTelemetryBadges,
                                            onClick = { onSelectTrack(track); detailTrack = track },
                                            onToggleMulti = { onToggleMulti(track.id) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlay = { onPlayTrack(track) },
                                            onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                            onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                            onQuickActions = { v9QuickActionsTarget = true to track },
                                            onDelete = { onDeleteTrack(track) },
                                            editionInfo = editionByTrackId[track.id],
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onExport = { safExportTrack = track },
                                            onOpenModule = { mod -> onOpenModule(mod, track) }
                                        )
                                    }
                                }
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
                            if (effectiveStyle == LibraryDisplayStyle.COVER) {
                                val rows = groupTracks.chunked(2)
                                items(rows, key = { pair -> "fld_cov_${folderCat}_" + pair.joinToString("_") { it.id.toString() } }) { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        pair.forEach { track ->
                                            TrackCoverGridTile(
                                                track = track,
                                                isSelected = uiState.selectedTrackId == track.id,
                                                isMultiSelected = track.id in uiState.selectedMultiIds,
                                                onClick = { onSelectTrack(track); detailTrack = track },
                                                onToggleMulti = { onToggleMulti(track.id) },
                                                onToggleFavorite = { onToggleFavorite(track) },
                                                onPlay = { onPlayTrack(track) },
                                                onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                                onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                                modifier = Modifier.weight(1f),
                                                editionInfo = editionByTrackId[track.id],
                                                onPlayNext = { onPlayNext(track) },
                                                onAddToQueue = { onAddToQueue(track) },
                                                onOpenModule = { mod -> onOpenModule(mod, track) }
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                items(groupTracks, key = { "fld_${folderCat}_${it.id}" }) { track ->
                                    if (effectiveStyle == LibraryDisplayStyle.LIST) {
                                        TrackCompactListRow(
                                            index = groupTracks.indexOf(track),
                                            track = track,
                                            isSelected = uiState.selectedTrackId == track.id,
                                            isMultiSelected = track.id in uiState.selectedMultiIds,
                                            onClick = { onSelectTrack(track); detailTrack = track },
                                            onToggleMulti = { onToggleMulti(track.id) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlay = { onPlayTrack(track) },
                                            onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                            onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                            onQuickActions = { v9QuickActionsTarget = true to track },
                                            onDelete = { onDeleteTrack(track) },
                                            editionInfo = editionByTrackId[track.id],
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onExport = { safExportTrack = track },
                                            onOpenModule = { mod -> onOpenModule(mod, track) }
                                        )
                                    } else {
                                        TrackDetailsStudioCard(
                                            track = track,
                                            isSelected = uiState.selectedTrackId == track.id,
                                            isMultiSelected = track.id in uiState.selectedMultiIds,
                                            showTelemetryBadges = preferences.showTelemetryBadges,
                                            onClick = { onSelectTrack(track); detailTrack = track },
                                            onToggleMulti = { onToggleMulti(track.id) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlay = { onPlayTrack(track) },
                                            onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                            onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                            onQuickActions = { v9QuickActionsTarget = true to track },
                                            onDelete = { onDeleteTrack(track) },
                                            editionInfo = editionByTrackId[track.id],
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onExport = { safExportTrack = track },
                                            onOpenModule = { mod -> onOpenModule(mod, track) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    if (filtered.isEmpty()) {
                        item { LibraryEmptyPanel(tracks.isEmpty()) { showSyntheticDialog = true } }
                    } else {
                        when (effectiveStyle) {
                            LibraryDisplayStyle.COVER -> {
                                val rows = filtered.chunked(2)
                                items(rows, key = { pair -> "cov_" + pair.joinToString("_") { it.id.toString() } }) { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        pair.forEach { track ->
                                            TrackCoverGridTile(
                                                track = track,
                                                isSelected = uiState.selectedTrackId == track.id,
                                                isMultiSelected = track.id in uiState.selectedMultiIds,
                                                onClick = { onSelectTrack(track); detailTrack = track },
                                                onToggleMulti = { onToggleMulti(track.id) },
                                                onToggleFavorite = { onToggleFavorite(track) },
                                                onPlay = { onPlayTrack(track) },
                                                onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                                onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                                modifier = Modifier.weight(1f),
                                                editionInfo = editionByTrackId[track.id],
                                                onPlayNext = { onPlayNext(track) },
                                                onAddToQueue = { onAddToQueue(track) },
                                                onOpenModule = { mod -> onOpenModule(mod, track) }
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }

                            LibraryDisplayStyle.LIST -> {
                                items(filtered, key = { "lst_${it.id}" }) { track ->
                                    TrackCompactListRow(
                                        index = filtered.indexOf(track),
                                        track = track,
                                        isSelected = uiState.selectedTrackId == track.id,
                                        isMultiSelected = track.id in uiState.selectedMultiIds,
                                        onClick = { onSelectTrack(track); detailTrack = track },
                                        onToggleMulti = { onToggleMulti(track.id) },
                                        onToggleFavorite = { onToggleFavorite(track) },
                                        onPlay = { onPlayTrack(track) },
                                        onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                        onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                        onQuickActions = { v9QuickActionsTarget = true to track },
                                        onDelete = { onDeleteTrack(track) },
                                        editionInfo = editionByTrackId[track.id],
                                        onPlayNext = { onPlayNext(track) },
                                        onAddToQueue = { onAddToQueue(track) },
                                        onExport = { safExportTrack = track },
                                        onOpenModule = { mod -> onOpenModule(mod, track) }
                                    )
                                }
                            }

                            LibraryDisplayStyle.DETAILS -> {
                                items(filtered, key = { "det_${it.id}" }) { track ->
                                    TrackDetailsStudioCard(
                                        track = track,
                                        isSelected = uiState.selectedTrackId == track.id,
                                        isMultiSelected = track.id in uiState.selectedMultiIds,
                                        showTelemetryBadges = preferences.showTelemetryBadges,
                                        onClick = { onSelectTrack(track); detailTrack = track },
                                        onToggleMulti = { onToggleMulti(track.id) },
                                        onToggleFavorite = { onToggleFavorite(track) },
                                        onPlay = { onPlayTrack(track) },
                                        onAnalyze = { onSelectTrack(track); onOpenModule(ModuleType.ANALYZE, track) },
                                        onMaster = { onSelectTrack(track); onOpenModule(ModuleType.MASTER, track) },
                                        onQuickActions = { v9QuickActionsTarget = true to track },
                                        onDelete = { onDeleteTrack(track) },
                                        editionInfo = editionByTrackId[track.id],
                                        onPlayNext = { onPlayNext(track) },
                                        onAddToQueue = { onAddToQueue(track) },
                                        onExport = { safExportTrack = track },
                                        onOpenModule = { mod -> onOpenModule(mod, track) }
                                    )
                                }
                            }
                        }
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
            confirmButton = { TextButton(onClick = { showSyntheticDialog = false }) { Text("Fermer") } }
        )
    }

    detailTrack?.let { t ->
        BackHandler { detailTrack = null }
        val edInfo = editionByTrackId[t.id]
        var embeddedRecord by remember(t.id) { mutableStateOf<AudioMetadataRecord?>(null) }
        LaunchedEffect(t.id) {
            embeddedRecord = withContext(Dispatchers.IO) {
                runCatching { AudioMetadataEngine.inspectFile(java.io.File(t.filePath)).normalized }.getOrNull()
            }
        }
        AlertDialog(
            onDismissRequest = { detailTrack = null },
            title = { Text(t.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (edInfo?.isOutput == true || t.isProcessed) Icons.Default.AutoAwesome else Icons.Default.Shield,
                            contentDescription = null,
                            tint = if (edInfo?.isOutput == true || t.isProcessed) MaterialTheme.colorScheme.primary else NominalGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (edInfo?.isOutput == true || t.isProcessed) "OUTPUT · UAO-DATA/${t.folderCategory}/" else "ORIGINAL · UAO-DATA/${t.folderCategory}/",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    val badges = edInfo?.badges.orEmpty()
                    if (badges.isNotEmpty()) {
                        Text(
                            text = "Traitements : ${badges.joinToString(" · ") { it.fullLabel }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NominalGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    edInfo?.parentTrackName?.let { pName ->
                        Text("Source d'origine : $pName", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    edInfo?.lastEditSummary?.let { editTxt ->
                        Text("Dernière édition : $editTxt", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val artistVal = embeddedRecord?.artist?.ifBlank { null } ?: edInfo?.effectiveArtist?.ifBlank { null } ?: t.artist
                    val albumVal = embeddedRecord?.album?.ifBlank { null } ?: edInfo?.effectiveAlbum?.ifBlank { null } ?: t.album
                    val genreVal = embeddedRecord?.genre?.ifBlank { null } ?: edInfo?.effectiveGenre?.ifBlank { null } ?: t.genre
                    val titleTag = embeddedRecord?.title?.ifBlank { null }
                    if (titleTag != null || artistVal.isNotBlank() || albumVal.isNotBlank() || genreVal.isNotBlank()) {
                        Text(
                            "Tags : " + listOfNotNull(
                                titleTag?.let { "Titre: $it" },
                                artistVal.takeIf { it.isNotBlank() },
                                albumVal.takeIf { it.isNotBlank() },
                                genreVal.takeIf { it.isNotBlank() },
                                embeddedRecord?.year?.takeIf { it.isNotBlank() },
                                embeddedRecord?.trackNumber?.takeIf { it.isNotBlank() }?.let { "#$it" },
                                embeddedRecord?.bpm?.takeIf { it.isNotBlank() }?.let { "$it BPM" }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    embeddedRecord?.copyright?.takeIf { it.isNotBlank() }?.let { cp ->
                        Text("Copyright : $cp", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    embeddedRecord?.comment?.takeIf { it.isNotBlank() }?.let { cmt ->
                        Text("Commentaire : $cmt", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("Format : ${t.format} · Codec : ${t.codec}", style = MaterialTheme.typography.bodySmall)
                    val bitsLabel = if (t.bitDepth > 0) "${t.bitDepth}-bit" else "Lossy"
                    val chLabel = when { t.channels <= 0 -> "N/A"; t.channels == 1 -> "Mono"; else -> "${t.channels}ch" }
                    Text("Audio : ${t.sampleRate} Hz · $bitsLabel · $chLabel", style = MaterialTheme.typography.bodySmall)
                    Text("Durée : ${formatDuration(t.durationMs)} · Taille : ${formatBytes(t.sizeBytes)} · Lectures : ${t.playCount}", style = MaterialTheme.typography.bodySmall)
                    if (t.lastLufs != null || t.lastTruePeakDb != null || t.lastClippingCount != null) {
                        Text(
                            buildString {
                                append("Métriques : ")
                                append(t.lastLufs?.let { "${"%.1f".format(it)} LUFS" } ?: "LUFS N/A")
                                append(" · ")
                                append(t.lastTruePeakDb?.let { "${"%.1f".format(it)} dBTP" } ?: "Peak N/A")
                                t.lastClippingCount?.let { append(" · $it clip(s)") }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = NominalGreen
                        )
                    }
                    Text("SHA-256 : ${t.sha256.take(24)}…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("Ouvrir dans Studio :", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { detailTrack = null; onOpenModule(ModuleType.ANALYZE, t) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text("Analyze", maxLines = 1)
                        }
                        FilledTonalButton(onClick = { detailTrack = null; onOpenModule(ModuleType.MASTER, t) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text("Master", maxLines = 1)
                        }
                        FilledTonalButton(onClick = { detailTrack = null; onOpenModule(ModuleType.CLEANING, t) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text("Clean", maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { detailTrack = null; onOpenModule(ModuleType.METADATA, t) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("detail_edit_tags_button")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Éditer Tags", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                detailTrack = null
                                quickTagTargets = listOf(t)
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("detail_quick_tag_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Quick Tag", maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { detailTrack = null; v9IntelTrack = t },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("detail_v9_intel_button")
                        ) {
                            Icon(Icons.Default.Insights, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Track Intel", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { detailTrack = null; v9QuickActionsTarget = true to t },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("detail_v9_actions_button")
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Actions", maxLines = 1)
                        }
                    }
                    TrackHealthStrip(
                        track = t,
                        onAnalyze = { detailTrack = null; onOpenModule(ModuleType.ANALYZE, t) },
                        onMaster = { detailTrack = null; onOpenModule(ModuleType.MASTER, t) }
                    )
                    Button(
                        onClick = {
                            detailTrack = null
                            safExportTrack = t
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("detail_export_saf_button")
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Exporter vers un dossier choisi…", maxLines = 1)
                    }
                    if (playlists.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("Ajouter à une playlist :", style = MaterialTheme.typography.titleSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(playlists, key = { it.id }) { pl ->
                                AssistChip(
                                    onClick = { onAddTrackToPlaylist(pl.id, t.id, pl.name) },
                                    label = { Text(pl.name, maxLines = 1) },
                                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { detailTrack = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Fermer") }
            }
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

    v9IntelTrack?.let { t ->
        V9TrackIntelligenceDialog(
            track = t,
            latestAnalysis = uiState.latestAnalysis,
            onOpenQuickActions = { target ->
                v9IntelTrack = null
                v9QuickActionsTarget = true to target
            },
            onOpenModule = { module, target ->
                v9IntelTrack = null
                onSelectTrack(target)
                onOpenModule(module, target)
            },
            onRunAnalyze = { target ->
                v9IntelTrack = null
                onSelectTrack(target)
                onOpenModule(ModuleType.ANALYZE, target)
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

    safExportTrack?.let { exportTarget ->
        SafExportDialog(
            track = exportTarget,
            initialExportParams = uiState.exportParams,
            onDismiss = { safExportTrack = null },
            onExportCompleted = { res ->
                onShowMessage(res.message)
                android.widget.Toast.makeText(context, res.message, android.widget.Toast.LENGTH_SHORT).show()
            },
            onConvertAndExport = onConvertAndExportToSaf
        )
    }
}

@Composable
private fun LibraryCompactPill(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .border(0.75.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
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
