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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AiUiState
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.models.UaoMasterStyle
import com.example.core.projects.ProjectLoadResult
import com.example.core.projects.ProjectStore
import com.example.core.projects.UaoProject
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProjectManagerScreen(
    activeTrack: AudioTrackItem?,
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
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf<List<UaoProject>>(emptyList()) }
    var corruptState by remember { mutableStateOf<ProjectLoadResult.Corrupted?>(null) }
    var loading by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var autoSuggestion by remember(activeTrack?.id, analysis?.analyzedAt) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var confirmResetCorrupt by remember { mutableStateOf(false) }
    var editingProject by remember { mutableStateOf<UaoProject?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var newArtist by remember { mutableStateOf("") }
    var newNotes by remember { mutableStateOf("") }
    var newStyle by remember { mutableStateOf("UNIVERSAL") }
    var newBpm by remember { mutableStateOf("120") }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    val visibleProjects = remember(projects, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) projects else projects.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.notes.lowercase().contains(q) ||
                it.masteringStyle.lowercase().contains(q)
        }
    }

    LaunchedEffect(storage.projectsDir) {
        loading = true
        when (val res = withContext(Dispatchers.IO) { ProjectStore.loadAllDetailed(storage.projectsDir) }) {
            is ProjectLoadResult.Loaded -> {
                projects = res.projects
                corruptState = null
            }
            is ProjectLoadResult.Empty -> {
                projects = emptyList()
                corruptState = null
            }
            is ProjectLoadResult.Corrupted -> {
                projects = emptyList()
                corruptState = res
            }
        }
        loading = false
    }

    fun persist(next: List<UaoProject>, allowOverwriteCorrupt: Boolean = false) {
        val sorted = next.sortedByDescending { it.updatedAt }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ProjectStore.saveAll(storage.projectsDir, sorted, allowOverwriteCorrupt = allowOverwriteCorrupt)
                }
                projects = sorted
                if (allowOverwriteCorrupt) corruptState = null
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "PROJECTS", "Failed to save projects: ${e.message ?: "unknown"}", e)
                onMessage(e.message ?: "Could not save projects safely")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = stringResource(R.string.projects_title),
            subtitle = "NON-DESTRUCTIVE SESSIONS · VERSION SNAPSHOTS & JSON EXPORT",
            onBack = onBack
        )
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            corruptState?.let { err ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "CORRUPTED PROJECTS FILE DETECTED",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                "${err.reason}\nRecovery backup: ${err.backupFile?.name ?: "unavailable"}\nAutomatic writes are blocked to prevent data loss.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                err.backupFile?.let { bak ->
                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                val intent = storage.buildShareIntent(bak, "application/json")
                                                context.startActivity(Intent.createChooser(intent, "Export Corrupt Backup"))
                                            }.onFailure { e ->
                                                onMessage("Export impossible : ${e.message ?: "Erreur"}")
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Export Backup") }
                                }
                                Button(
                                    onClick = { confirmResetCorrupt = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("project_recovery_reset_button")
                                ) { Text("Reset Safely") }
                            }
                        }
                    }
                }
            }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Checklist Projet IA",
                    suggestion = autoSuggestion,
                    onRunAuto = { autoSuggestion = ContextualAutoEngine.suggestForProjectRelease(activeTrack, analysis) }
                )
            }
            if (autoSuggestion != null) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { onOpenModule(ModuleType.METADATA) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Tags (06)") }
                        OutlinedButton(onClick = { onOpenModule(ModuleType.COVER_STUDIO) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cover (25)") }
                        OutlinedButton(onClick = { onOpenModule(ModuleType.EXPORT) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Export (09)") }
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Rechercher un projet…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("project_search_input")
                    )
                    Button(
                        onClick = {
                            editingProject = null
                            newTitle = activeTrack?.displayName?.substringBeforeLast('.') ?: "New Studio Session"
                            newArtist = activeTrack?.artist.orEmpty()
                            newNotes = ""
                            newStyle = "UNIVERSAL"
                            newBpm = "120"
                            showCreate = true
                        },
                        enabled = !loading && corruptState == null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("project_create_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Nouveau")
                    }
                }
            }

            if (loading) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            } else if (visibleProjects.isEmpty() && corruptState == null) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.FolderOpen,
                        title = if (projects.isEmpty()) "No saved projects yet" else "Aucun projet ne correspond",
                        subtitle = "Create a session linked to your active track to keep notes, BPM, mastering target, and immutable version snapshots (v1, v2, …)."
                    )
                }
            } else {
                items(visibleProjects, key = { it.id }) { p ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        p.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    Text(
                                        "${if (p.artist.isNotBlank()) "${p.artist} · " else ""}${p.masteringStyle} · ${p.bpm} BPM · ${"%.1f".format(p.targetLufs)} LUFS",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text("v${p.snapshots.size}", style = MaterialTheme.typography.labelMedium, color = NominalGreen)
                            }
                            if (p.linkedTrackName.isNotBlank()) {
                                Text("Linked track: ${p.linkedTrackName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (p.notes.isNotBlank()) {
                                Text(p.notes, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text("Updated ${fmt.format(Date(p.updatedAt))} · ${p.snapshots.size} snapshot(s)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                TextButton(
                                    onClick = {
                                        val snapped = ProjectStore.createSnapshot(p)
                                        persist(projects.map { if (it.id == p.id) snapped else it })
                                        onMessage("Saved snapshot v${snapped.snapshots.last().version} for ${p.title}")
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Snapshot") }
                                TextButton(
                                    onClick = {
                                        editingProject = p
                                        newTitle = p.title
                                        newArtist = p.artist
                                        newNotes = p.notes
                                        newStyle = p.masteringStyle
                                        newBpm = p.bpm.toString()
                                        showCreate = true
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Edit") }
                                TextButton(
                                    onClick = {
                                        val dup = ProjectStore.duplicate(p)
                                        persist(listOf(dup) + projects)
                                        onMessage("Duplicated → ${dup.title}")
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Copy") }
                                IconButton(onClick = {
                                    scope.launch {
                                        try {
                                            val file = withContext(Dispatchers.IO) {
                                                ProjectStore.exportSingleProjectJson(storage.projectsDir, p)
                                            }
                                            val intent = storage.buildShareIntent(file, "application/json")
                                            context.startActivity(Intent.createChooser(intent, "Share Project JSON"))
                                        } catch (e: Exception) {
                                            UaoErrorLogStore.log(context, "PROJECTS", "Project JSON export failed (${p.title}): ${e.message ?: "Error"}", e)
                                            onMessage("Export failed: ${e.message ?: "Error"}")
                                        }
                                    }
                                }) {
                                    Icon(Icons.Default.Share, contentDescription = "Share project JSON", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = {
                                    persist(projects.filterNot { it.id == p.id })
                                    onMessage("Deleted project ${p.title}")
                                }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete project", modifier = Modifier.size(18.dp))
                                }
                            }
                            if (p.snapshots.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    p.snapshots.takeLast(4).forEach { s ->
                                        AssistChip(
                                            onClick = {
                                                val restored = ProjectStore.restoreSnapshot(p, s.version)
                                                persist(projects.map { if (it.id == p.id) restored else it })
                                                onMessage("Restored ${s.label} (${s.masteringStyle}, ${s.bpm} BPM)")
                                            },
                                            label = { Text("Restore ${s.label}") },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
                item {
                    UaoAiAssistantCard(
                        module = ModuleType.PROJECT_MANAGER,
                        aiState = aiState,
                        quickPrompts = listOf(
                            "Checklist avant sortie finale",
                            "Quand créer un snapshot v1/v2 ?",
                            "Générer notes de mix & mastering"
                        ),
                        onAsk = onAskAi,
                        onClear = onClearAi
                    )
                }
                item {
                    ModuleInterconnectStrip(
                        targets = listOf(
                            ModuleType.ANALYZE to "Diagnostic (01)",
                            ModuleType.MASTER to "Master (03)",
                            ModuleType.METADATA to "Tags (06)",
                            ModuleType.COVER_STUDIO to "Cover (25)",
                            ModuleType.EXPORT to "Export (09)",
                            ModuleType.REPORTS to "Rapports (12)"
                        ),
                        onOpenModule = onOpenModule
                    )
                }
            }
        }
    }

    if (confirmResetCorrupt) {
        AlertDialog(
            onDismissRequest = { confirmResetCorrupt = false },
            title = { Text("Réinitialiser les projets corrompus ?") },
            text = { Text("Une copie de sauvegarde (.corrupt.bak) est conservée dans UAO-DATA/PROJECTS/. Confirmer repart sur un registre propre sans toucher aux fichiers audio.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmResetCorrupt = false
                        persist(emptyList(), allowOverwriteCorrupt = true)
                        onMessage("Registre des projets réinitialisé (sauvegarde conservée).")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PeakAmber)
                ) { Text("Confirmer") }
            },
            dismissButton = { TextButton(onClick = { confirmResetCorrupt = false }) { Text("Annuler") } }
        )
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text(if (editingProject == null) "Nouveau projet" else "Modifier le projet") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newTitle, { newTitle = it }, label = { Text("Titre du projet") }, singleLine = true)
                    OutlinedTextField(newArtist, { newArtist = it }, label = { Text("Artiste / Studio") }, singleLine = true)
                    OutlinedTextField(newStyle, { newStyle = it }, label = { Text("Style mastering (ex. UNIVERSAL)") }, singleLine = true)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(UaoMasterStyle.entries) { style ->
                            FilterChip(
                                selected = newStyle.equals(style.label, ignoreCase = true),
                                onClick = { newStyle = style.label },
                                label = { Text(style.label) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    OutlinedTextField(newBpm, { newBpm = it.filter(Char::isDigit) }, label = { Text("BPM") }, singleLine = true)
                    OutlinedTextField(newNotes, { newNotes = it }, label = { Text("Notes de session") }, maxLines = 3)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val bpmVal = newBpm.toIntOrNull()?.coerceIn(40, 240) ?: 120
                        val existing = editingProject
                        if (existing == null) {
                            val created = UaoProject(
                                title = newTitle.trim().ifBlank { "Projet sans titre" },
                                artist = newArtist.trim(),
                                linkedTrackPath = activeTrack?.filePath ?: "",
                                linkedTrackName = activeTrack?.displayName ?: "",
                                notes = newNotes.trim(),
                                masteringStyle = newStyle.trim().ifBlank { "UNIVERSAL" },
                                bpm = bpmVal
                            )
                            persist(listOf(ProjectStore.createSnapshot(created, "v1")) + projects)
                            onMessage("Projet créé : ${created.title}")
                        } else {
                            val updated = existing.copy(
                                title = newTitle.trim().ifBlank { existing.title },
                                artist = newArtist.trim(),
                                notes = newNotes.trim(),
                                masteringStyle = newStyle.trim().ifBlank { existing.masteringStyle },
                                bpm = bpmVal,
                                updatedAt = System.currentTimeMillis()
                            )
                            persist(projects.map { if (it.id == existing.id) updated else it })
                            onMessage("Projet mis à jour : ${updated.title}")
                        }
                        showCreate = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Enregistrer") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreate = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Annuler") }
            }
        )
    }
}
