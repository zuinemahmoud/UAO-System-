package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.core.ai.SecureKeyVault
import com.example.core.storage.UaoStorageManager
import com.example.core.streaming.SoundCloudAdapter
import com.example.core.streaming.SoundCloudReferenceStore
import com.example.core.streaming.StreamContentOrigin
import com.example.core.streaming.StreamingReferenceItem
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.UUID

@Composable
fun SoundCloudScreen(
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var refs by remember { mutableStateOf(SoundCloudReferenceStore.load(storage.referencesDir)) }
    var searchQuery by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }
    var showTokenDialog by remember { mutableStateOf(false) }
    val hasOAuthToken = remember(showTokenDialog) { SecureKeyVault.hasSecret(context, "soundcloud_oauth") }

    fun openExternal(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            context.startActivity(intent)
        } catch (e: Exception) {
            onMessage("Cannot open URL: ${e.message ?: "No browser"}")
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "19 · SoundCloud Hub",
            subtitle = "SEPARATE ONLINE REFERENCES · OFFICIAL LINKS & API COMPLIANCE",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("SEPARATION & PLATFORM COMPLIANCE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "SoundCloud playlists and references are stored separately from UAO-DATA/MUSIC/. No stream extraction or download restriction bypass is performed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search tracks / artists") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("soundcloud_search_input")
                    )
                    Button(
                        onClick = {
                            if (searchQuery.isNotBlank()) openExternal(SoundCloudAdapter.buildSearchUrl(searchQuery))
                        },
                        enabled = searchQuery.isNotBlank()
                    ) { Text("Open") }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { showAddDialog = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save Ref URL", maxLines = 1)
                    }
                    OutlinedButton(onClick = { showTokenDialog = true }, modifier = Modifier.weight(1f)) {
                        Text(if (hasOAuthToken) "API Token ✓" else "OAuth Key Slot", maxLines = 1)
                    }
                }
            }
            item {
                Text("SAVED ONLINE REFERENCES (${refs.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (refs.isEmpty()) {
                item {
                    Text(
                        "No SoundCloud references saved yet. Save public track or playlist links here to keep them separate from your local library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(refs, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(item.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text(
                                    item.origin.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.origin == StreamContentOrigin.STREAMED) PeakAmber else NominalGreen
                                )
                            }
                            Text("${item.artist.ifBlank { "Unknown" }} · Playlist: ${item.playlistName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { openExternal(item.url) }) { Text("Open in SoundCloud") }
                                TextButton(onClick = {
                                    val next = refs.filterNot { it.id == item.id }
                                    SoundCloudReferenceStore.save(storage.referencesDir, next)
                                    refs = next
                                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var title by remember { mutableStateOf("") }
        var artist by remember { mutableStateOf("") }
        var playlist by remember { mutableStateOf("Reference Playlist") }
        var url by remember { mutableStateOf("https://soundcloud.com/") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Save SoundCloud Reference") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Track / Playlist Title") }, singleLine = true)
                    OutlinedTextField(value = artist, onValueChange = { artist = it }, label = { Text("Artist") }, singleLine = true)
                    OutlinedTextField(value = playlist, onValueChange = { playlist = it }, label = { Text("UAO Collection / Playlist") }, singleLine = true)
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Official SoundCloud URL") }, singleLine = true)
                }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = {
                    if (!SoundCloudAdapter.isValidPlatformUrl(url)) {
                        onMessage("Please enter a valid https://soundcloud.com/... URL.")
                        return@Button
                    }
                    val item = StreamingReferenceItem(
                        id = UUID.randomUUID().toString(),
                        platform = "soundcloud",
                        title = title.trim().ifBlank { "SoundCloud Reference" },
                        artist = artist.trim(),
                        playlistName = playlist.trim().ifBlank { "Saved References" },
                        url = url.trim(),
                        origin = StreamContentOrigin.STREAMED
                    )
                    val next = listOf(item) + refs
                    SoundCloudReferenceStore.save(storage.referencesDir, next)
                    refs = next
                    showAddDialog = false
                }) { Text("Save") }
            }
        )
    }

    if (showTokenDialog) {
        var tokenDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTokenDialog = false },
            title = { Text("SoundCloud OAuth Key (Keystore)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Stored encrypted with Android KeyStore (AES-256-GCM). Official live API streaming/OAuth sync activates once registered credentials are configured.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(value = tokenDraft, onValueChange = { tokenDraft = it }, label = { Text("OAuth Client ID / Token") }, singleLine = true)
                }
            },
            dismissButton = { TextButton(onClick = { showTokenDialog = false }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = {
                    SecureKeyVault.storeSecret(context, "soundcloud_oauth", tokenDraft)
                    showTokenDialog = false
                    onMessage("SoundCloud token slot updated securely.")
                }) { Text("Encrypt & Save") }
            }
        )
    }
}
