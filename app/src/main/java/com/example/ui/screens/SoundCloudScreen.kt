package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.border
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.core.ai.AiUiState
import com.example.core.ai.SecureKeyVault
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.UaoStorageManager
import com.example.core.streaming.SoundCloudAdapter
import com.example.core.streaming.SoundCloudReferenceStore
import com.example.core.streaming.StreamContentOrigin
import com.example.core.streaming.StreamingReferenceItem
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.UUID

@Composable
fun SoundCloudScreen(
    track: AudioTrackItem? = null,
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    storage: UaoStorageManager,
    onOpenModule: (ModuleType) -> Unit = {},
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onBack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var refs by remember { mutableStateOf(SoundCloudReferenceStore.load(storage.referencesDir)) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPlaylist by remember { mutableStateOf("Toutes") }
    var autoSuggestion by remember(track?.id, analysis?.analyzedAt) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showTokenDialog by remember { mutableStateOf(false) }
    val hasOAuthToken = remember(showTokenDialog) { SecureKeyVault.hasSecret(context, "soundcloud_oauth") }

    val playlists = remember(refs) {
        listOf("Toutes") + refs.map { it.playlistName }.filter { it.isNotBlank() }.distinct()
    }
    val visibleRefs = remember(refs, selectedPlaylist, searchQuery) {
        val q = searchQuery.trim().lowercase()
        refs.filter { item ->
            (selectedPlaylist == "Toutes" || item.playlistName == selectedPlaylist) &&
                (q.isEmpty() || item.title.lowercase().contains(q) || item.artist.lowercase().contains(q))
        }
    }

    fun openExternal(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            context.startActivity(intent)
        } catch (e: Exception) {
            UaoErrorLogStore.log(context, "SOUNDCLOUD", "Cannot open external URL: ${e.message ?: "No browser"}", e)
            onMessage("Cannot open URL: ${e.message ?: "No browser"}")
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "19 · SoundCloud Hub",
            subtitle = "SEPARATE ONLINE REFERENCES · OFFICIAL LINKS & API COMPLIANCE",
            onBack = onBack
        )
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            if (track != null) {
                item { ActiveTrackBanner(track, null) }
            }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "SoundCloud (-14 LUFS)",
                    suggestion = autoSuggestion,
                    onRunAuto = { autoSuggestion = ContextualAutoEngine.suggestForSoundCloud(track, analysis) }
                )
            }
            if (analysis != null) {
                item {
                    val lufsOk = analysis.lufsIntegrated in -15.5..-12.5
                    val tpOk = analysis.truePeakDbtp <= -1.0
                    val compliant = lufsOk && tpOk
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (compliant) NominalGreen else PeakAmber, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "CONFORMITÉ STREAMING SOUNDCLOUD",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    if (compliant) "CONFORME ✓" else "À OPTIMISER",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (compliant) NominalGreen else PeakAmber
                                )
                            }
                            Text(
                                "Mesuré : ${"%.1f".format(analysis.lufsIntegrated)} LUFS (cible -14.0 LUFS) · True Peak : ${"%.2f".format(analysis.truePeakDbtp)} dBTP (limite ≤ -1.0 dBTP)",
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (!compliant) {
                                FilledTonalButton(
                                    onClick = { onOpenModule(ModuleType.MASTER) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) { Text("Calibrer dans Master V9 (-14 LUFS / -1.0 dBTP)") }
                            }
                        }
                    }
                }
            }
            if (autoSuggestion != null) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { onOpenModule(ModuleType.MASTER) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Master V9") }
                        OutlinedButton(
                            onClick = { onOpenModule(ModuleType.EXPORT) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Export WAV/AAC") }
                    }
                }
            }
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
                        enabled = searchQuery.isNotBlank(),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Open") }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { showAddDialog = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save Ref URL", maxLines = 1)
                    }
                    OutlinedButton(onClick = { showTokenDialog = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(if (hasOAuthToken) "API Token ✓" else "OAuth Key Slot", maxLines = 1)
                    }
                }
            }
            if (playlists.size > 1) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(playlists) { pl ->
                            FilterChip(
                                selected = selectedPlaylist == pl,
                                onClick = { selectedPlaylist = pl },
                                label = { Text(pl, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (selectedPlaylist == pl) "Filtre actif" else "Inactif" }
                            )
                        }
                    }
                }
            }
            item {
                Text(
                    "SAVED ONLINE REFERENCES (${visibleRefs.size}/${refs.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() }
                )
            }
            if (visibleRefs.isEmpty()) {
                item {
                    Text(
                        "No matching SoundCloud references yet. Save public track or playlist links here to keep them separate from your local library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(visibleRefs, key = { it.id }) { item ->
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
                                TextButton(onClick = { openExternal(item.url) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open in SoundCloud") }
                                TextButton(
                                    onClick = {
                                        val next = refs.filterNot { it.id == item.id }
                                        SoundCloudReferenceStore.save(storage.referencesDir, next)
                                        refs = next
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.SOUNDCLOUD,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Préparer mon titre pour SoundCloud (-14 LUFS)",
                        "Format d'export optimal pour streaming",
                        "Conseils tags & description sortie"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.MASTER to "Master (03)",
                        ModuleType.EXPORT to "Export (09)",
                        ModuleType.METADATA to "Tags (06)",
                        ModuleType.COVER_STUDIO to "Cover (25)",
                        ModuleType.COMPARE to "Compare (05)",
                        ModuleType.REPORTS to "Rapports (12)"
                    ),
                    onOpenModule = onOpenModule
                )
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
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Annuler") }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (!SoundCloudAdapter.isValidPlatformUrl(url)) {
                            onMessage("Veuillez saisir une URL https://soundcloud.com/... valide.")
                            return@Button
                        }
                        val item = StreamingReferenceItem(
                            id = UUID.randomUUID().toString(),
                            platform = "soundcloud",
                            title = title.trim().ifBlank { "Référence SoundCloud" },
                            artist = artist.trim(),
                            playlistName = playlist.trim().ifBlank { "Références enregistrées" },
                            url = url.trim(),
                            origin = StreamContentOrigin.STREAMED
                        )
                        val next = listOf(item) + refs
                        SoundCloudReferenceStore.save(storage.referencesDir, next)
                        refs = next
                        showAddDialog = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Enregistrer") }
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
            dismissButton = {
                TextButton(onClick = { showTokenDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Annuler") }
            },
            confirmButton = {
                Button(
                    onClick = {
                        SecureKeyVault.storeSecret(context, "soundcloud_oauth", tokenDraft)
                        showTokenDialog = false
                        onMessage("Jeton SoundCloud enregistré de manière chiffrée.")
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Chiffrer & enregistrer") }
            }
        )
    }
}
