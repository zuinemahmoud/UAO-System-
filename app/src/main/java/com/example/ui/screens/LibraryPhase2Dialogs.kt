package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.library.LibraryHealthSummary
import com.example.data.db.PlaylistEntity
import com.example.data.db.WatchedFolderEntity
import com.example.ui.components.formatBytes
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PlaylistsDialog(
    playlists: List<PlaylistEntity>,
    activePlaylistId: Long?,
    onSelectPlaylist: (Long?) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Playlists & Collections") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New playlist") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("new_playlist_input")
                    )
                    IconButton(
                        onClick = {
                            if (newName.isNotBlank()) {
                                onCreatePlaylist(newName.trim())
                                newName = ""
                            }
                        },
                        modifier = Modifier.testTag("create_playlist_button")
                    ) {
                        Icon(Icons.Default.AddCircle, contentDescription = "Create playlist", tint = MaterialTheme.colorScheme.primary)
                    }
                }

                if (activePlaylistId != null) {
                    TextButton(onClick = { onSelectPlaylist(null); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Default.FilterAltOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Show all library tracks")
                    }
                }

                if (playlists.isEmpty()) {
                    Text(
                        "No playlists yet. Create one above, then tap any track to add it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(playlists, key = { it.id }) { pl ->
                            val selected = pl.id == activePlaylistId
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { onSelectPlaylist(pl.id); onDismiss() }
                                    .semantics { stateDescription = if (selected) "Sélectionné" else "Non sélectionné" }
                                    .testTag("playlist_item_${pl.id}"),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        pl.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onDeletePlaylist(pl.id) },
                                        modifier = Modifier.testTag("delete_playlist_${pl.id}")
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete playlist", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fermer") } }
    )
}

@Composable
fun WatchedFoldersDialog(
    folders: List<WatchedFolderEntity>,
    onPickNewFolder: () -> Unit,
    onRescanFolder: (WatchedFolderEntity) -> Unit,
    onRemoveFolder: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Dossiers SAF surveillés") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Accordez un accès en lecture seule via Android SAF (aucune permission de stockage large, originaux intacts).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onPickNewFolder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("pick_watched_folder_button")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ajouter un dossier (SAF)")
                }

                if (folders.isEmpty()) {
                    Text(
                        "No watched folders registered yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(folders, key = { it.id }) { folder ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(folder.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (folder.lastScannedAt > 0L) "Last scan: ${dateFmt.format(Date(folder.lastScannedAt))}" else "Not scanned yet",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRescanFolder(folder) },
                                        modifier = Modifier.testTag("rescan_folder_${folder.id}")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Rescan folder")
                                    }
                                    IconButton(
                                        onClick = { onRemoveFolder(folder.id) },
                                        modifier = Modifier.testTag("remove_folder_${folder.id}")
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Remove folder")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fermer") } }
    )
}

@Composable
fun LibraryHealthDialog(
    summary: LibraryHealthSummary,
    onRescan: () -> Unit,
    onDismiss: () -> Unit
) {
    val healthy = summary.duplicateGroups.isEmpty() && summary.issueTracks.isEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                if (healthy) Icons.Default.Verified else Icons.Default.HealthAndSafety,
                contentDescription = null,
                tint = if (healthy) NominalGreen else PeakAmber
            )
        },
        title = { Text("Diagnostic de la bibliothèque") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Tracks scanned: ${summary.totalTracks}", style = MaterialTheme.typography.titleSmall)
                            Text("Total size: ${formatBytes(summary.totalSizeBytes)}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Duplicates (SHA-256): ${summary.duplicateGroups.size} group(s) · Issues: ${summary.issueTracks.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (healthy) NominalGreen else PeakAmber
                            )
                        }
                    }
                }
                if (healthy) {
                    item {
                        Text(
                            "No duplicate hashes, missing files, or truncated audio detected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NominalGreen
                        )
                    }
                }
                if (summary.duplicateGroups.isNotEmpty()) {
                    item { Text("Exact SHA-256 Duplicates", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() }) }
                    items(summary.duplicateGroups, key = { it.sha256 }) { grp ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, PeakAmber, RoundedCornerShape(8.dp)),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Hash: ${grp.sha256.take(16)}…", style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                                grp.tracks.forEach { t ->
                                    Text("• ${t.displayName}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (summary.issueTracks.isNotEmpty()) {
                    item { Text("Missing / Empty / Corrupt Files", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() }) }
                    items(summary.issueTracks, key = { it.trackId }) { issue ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(8.dp)),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(issue.displayName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                                issue.reasons.forEach { r ->
                                    Text("• $r", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onRescan, modifier = Modifier.heightIn(min = 48.dp)) { Text("Reanalyser") } },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fermer") } }
    )
}
