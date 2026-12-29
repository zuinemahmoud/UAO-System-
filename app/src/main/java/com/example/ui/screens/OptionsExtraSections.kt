package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.models.ArtistProfile
import com.example.core.runtime.UaoErrorLogStore
import com.example.data.db.WatchedFolderEntity
import com.example.data.prefs.UaoPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun OptionsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
internal fun OptionsWatchedFoldersAndStorageCard(
    storageUsage: Map<String, Long>,
    playbackCompatCacheBytes: Long,
    watchedFolders: List<WatchedFolderEntity>,
    onAddSafFolder: () -> Unit,
    onRescanWatchedFolder: (WatchedFolderEntity) -> Unit,
    onRemoveWatchedFolder: (Long) -> Unit,
    onClearTemp: () -> Unit,
    onClearPlaybackCompatCache: () -> Unit,
    onRunHealthScan: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("options_saf_storage_breakdown_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Dossiers SAF Surveillés & Détail Stockage",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (storageUsage.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val orderedKeys = listOf("MUSIC", "OUTPUT", "PROJECTS", "MODELS", "REFERENCES", "REPORTS", "TEMP")
                        orderedKeys.filter { storageUsage.containsKey(it) }.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                pair.forEach { key ->
                                    Text(
                                        text = "$key : ${formatBytesCompact(storageUsage[key] ?: 0L)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                        Text(
                            text = "Cache lecture 16-bit : ${formatBytesCompact(playbackCompatCacheBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onClearPlaybackCompatCache,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_clear_playback_cache")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Purger 16-bit", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onClearTemp,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_clear_temp_detail")
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Vider TEMP", maxLines = 1)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRunHealthScan,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_health_scan_detail")
                ) {
                    Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Scan santé", maxLines = 1)
                }
                Button(
                    onClick = onAddSafFolder,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_add_saf_folder_detail")
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("+ Dossier SAF", maxLines = 1)
                }
            }

            HorizontalDivider()

            Text(
                "Dossiers SAF surveillés (${watchedFolders.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )

            if (watchedFolders.isEmpty()) {
                Text(
                    "Aucun dossier SAF surveillé. Ajoutez un dossier audio externe sans permission globale.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                watchedFolders.forEach { folder ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("options_watched_folder_${folder.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    folder.displayName.ifBlank { "Dossier SAF" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                val scanLabel = if (folder.lastScannedAt > 0L) {
                                    "Dernier scan : ${dateFmt.format(Date(folder.lastScannedAt))}"
                                } else {
                                    "Jamais scanné"
                                }
                                Text(
                                    scanLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onRescanWatchedFolder(folder) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("options_rescan_folder_${folder.id}")
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Rescanner ${folder.displayName}"
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveWatchedFolder(folder.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("options_remove_folder_${folder.id}")
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Retirer ${folder.displayName}",
                                        tint = MaterialTheme.colorScheme.error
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

@Composable
internal fun OptionsStudioIdentityCard(
    prefs: UaoPreferences,
    onSaveSetupConfig: (String, String, String, String, String, String, String, Boolean) -> Unit
) {
    var userName by remember(prefs.setupUserName) { mutableStateOf(prefs.setupUserName) }
    var studio by remember(prefs.setupStudio) { mutableStateOf(prefs.setupStudio) }
    var rightsOwner by remember(prefs.setupRightsOwner) { mutableStateOf(prefs.setupRightsOwner) }
    var copyright by remember(prefs.setupCopyright) { mutableStateOf(prefs.setupCopyright) }
    var country by remember(prefs.setupCountry) { mutableStateOf(prefs.setupCountry) }
    var year by remember(prefs.setupYear) { mutableStateOf(prefs.setupYear) }
    var language by remember(prefs.setupLanguage) { mutableStateOf(prefs.setupLanguage.ifBlank { "fr" }) }
    var alsoCreateProfile by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("options_studio_identity_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Identité Studio & Crédits par Défaut",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                AssistChip(
                    onClick = {},
                    enabled = false,
                    label = {
                        Text(
                            if (prefs.setupCompleted) "Configuré" else "À compléter",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }

            OutlinedTextField(
                value = userName,
                onValueChange = { userName = it },
                label = { Text("Nom d'artiste / Ingénieur") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("options_setup_username")
            )
            OutlinedTextField(
                value = studio,
                onValueChange = { studio = it },
                label = { Text("Nom du Studio / Label") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("options_setup_studio")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = rightsOwner,
                    onValueChange = { rightsOwner = it },
                    label = { Text("Ayant droit") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = copyright,
                    onValueChange = { copyright = it },
                    label = { Text("Copyright") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = country,
                    onValueChange = { country = it },
                    label = { Text("Pays") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = year,
                    onValueChange = { year = it },
                    label = { Text("Année") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Text("Langue par défaut des métadonnées :", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("fr" to "Français", "en" to "English", "ar" to "العربية").forEach { (code, label) ->
                    FilterChip(
                        selected = language.equals(code, ignoreCase = true),
                        onClick = { language = code },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            OptionsSwitchRow(
                label = "Créer aussi un profil Quick Tag avec ces valeurs",
                checked = alsoCreateProfile,
                onCheckedChange = { alsoCreateProfile = it },
                testTag = "options_setup_create_profile"
            )

            Button(
                onClick = {
                    onSaveSetupConfig(
                        userName,
                        studio,
                        rightsOwner,
                        copyright,
                        country,
                        year,
                        language,
                        alsoCreateProfile
                    )
                    alsoCreateProfile = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("options_save_studio_identity")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Enregistrer identité Studio")
            }
        }
    }
}

@Composable
internal fun OptionsArtistProfilesCard(
    artistProfiles: List<ArtistProfile>,
    onSaveArtistProfile: (ArtistProfile) -> Unit,
    onDuplicateArtistProfile: (ArtistProfile) -> Unit,
    onSetDefaultArtistProfile: (Long?) -> Unit,
    onDeleteArtistProfile: (Long) -> Unit
) {
    var editingProfile by remember { mutableStateOf<ArtistProfile?>(null) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("options_artist_profiles_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Profils d'Artistes & Quick Tag (${artistProfiles.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = { editingProfile = ArtistProfile() },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("options_new_artist_profile")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Nouveau")
                }
            }

            if (artistProfiles.isEmpty()) {
                Text(
                    "Aucun profil enregistré. Créez un profil pour pré-remplir Tags, Pochettes et Exports.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                artistProfiles.forEach { profile ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("options_profile_row_${profile.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = profile.profileName.ifBlank { profile.artistName.ifBlank { "Profil sans nom" } },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val subtitle = listOf(
                                        profile.artistName.takeIf { it.isNotBlank() },
                                        profile.studio.takeIf { it.isNotBlank() },
                                        profile.primaryGenre.takeIf { it.isNotBlank() }
                                    ).filterNotNull().joinToString(" · ")
                                    if (subtitle.isNotBlank()) {
                                        Text(
                                            subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (profile.isDefault) {
                                    AssistChip(
                                        onClick = {},
                                        enabled = false,
                                        label = { Text("Défaut", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                IconButton(
                                    onClick = {
                                        onSetDefaultArtistProfile(if (profile.isDefault) null else profile.id)
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        if (profile.isDefault) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = "Définir profil par défaut",
                                        tint = if (profile.isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onDuplicateArtistProfile(profile) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Dupliquer le profil")
                                }
                                IconButton(
                                    onClick = { editingProfile = profile },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Modifier le profil")
                                }
                                if (!profile.isReferencePreset) {
                                    IconButton(
                                        onClick = { onDeleteArtistProfile(profile.id) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Supprimer le profil",
                                            tint = MaterialTheme.colorScheme.error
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

    editingProfile?.let { current ->
        var profileName by remember(current.id) { mutableStateOf(current.profileName) }
        var artistName by remember(current.id) { mutableStateOf(current.artistName) }
        var studio by remember(current.id) { mutableStateOf(current.studio) }
        var genre by remember(current.id) { mutableStateOf(current.primaryGenre) }
        var copyright by remember(current.id) { mutableStateOf(current.copyright) }

        AlertDialog(
            onDismissRequest = { editingProfile = null },
            title = { Text(if (current.id == 0L) "Nouveau profil artiste" else "Modifier le profil") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = profileName,
                        onValueChange = { profileName = it },
                        label = { Text("Nom du profil") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = artistName,
                        onValueChange = { artistName = it },
                        label = { Text("Artiste") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = studio,
                        onValueChange = { studio = it },
                        label = { Text("Studio / Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = genre,
                        onValueChange = { genre = it },
                        label = { Text("Genre principal") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = copyright,
                        onValueChange = { copyright = it },
                        label = { Text("Copyright") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveArtistProfile(
                            current.copy(
                                profileName = profileName.trim().ifBlank { artistName.trim().ifBlank { "Profil Studio" } },
                                artistName = artistName.trim(),
                                stageName = artistName.trim(),
                                studio = studio.trim(),
                                primaryGenre = genre.trim(),
                                copyright = copyright.trim()
                            )
                        )
                        editingProfile = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Enregistrer")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingProfile = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Annuler")
                }
            }
        )
    }
}

@Composable
internal fun OptionsMaintenanceAndPortableCard(
    onExportPortableProfile: () -> String,
    onImportPortableProfile: (String) -> Unit,
    onReplayOnboarding: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var logEntries by remember { mutableStateOf(UaoErrorLogStore.readEntries(context)) }
    var showLogPreview by remember { mutableStateOf(false) }

    val exportProfileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = onExportPortableProfile()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Flux de sortie indisponible")
            }.onSuccess {
                onMessage("Profil portable JSON exporté (sans aucune clé API).")
            }.onFailure { err ->
                UaoErrorLogStore.log(context, "PORTABLE_PROFILE", "Échec export JSON", err)
                logEntries = UaoErrorLogStore.readEntries(context)
                onMessage("Échec export profil : ${err.message}")
            }
        }
    }

    val importProfileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    input.bufferedReader(Charsets.UTF_8).readText()
                } ?: error("Fichier illisible")
            }.onSuccess { raw ->
                onImportPortableProfile(raw)
            }.onFailure { err ->
                UaoErrorLogStore.log(context, "PORTABLE_PROFILE", "Échec lecture JSON importé", err)
                logEntries = UaoErrorLogStore.readEntries(context)
                onMessage("Impossible de lire le fichier : ${err.message}")
            }
        }
    }

    val exportLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val report = UaoErrorLogStore.exportReport(context)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(report.toByteArray(Charsets.UTF_8))
                } ?: error("Flux de sortie indisponible")
            }.onSuccess {
                onMessage("Journal interne exporté.")
            }.onFailure { err ->
                onMessage("Échec export journal : ${err.message}")
            }
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("options_portable_and_diagnostics_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Profil Portable Multi-Apps & Journal Interne",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Exportez ou restaurez vos réglages, thèmes, profils artistes, presets et configs IA (strictement sans clés API).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        exportProfileLauncher.launch("uao_mfth_portable_profile.json")
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_export_portable_profile")
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Exporter JSON", maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        importProfileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_import_portable_profile")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Importer JSON", maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = onReplayOnboarding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("options_replay_onboarding_button")
            ) {
                Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Revoir l'assistant de démarrage (30 s)")
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Journal d'erreurs interne (${logEntries.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (logEntries.isEmpty()) "Aucune erreur récente enregistrée."
                        else "Dernière : [${logEntries.first().category}] ${logEntries.first().message}".take(72),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = {
                        logEntries = UaoErrorLogStore.readEntries(context)
                        showLogPreview = !showLogPreview
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("options_toggle_error_log")
                ) {
                    Text(if (showLogPreview) "Masquer" else "Voir")
                }
            }

            if (showLogPreview && logEntries.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        logEntries.take(8).forEach { entry ->
                            Text(
                                text = "[${entry.formattedTime}] [${entry.category}] ${entry.message}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        logEntries = UaoErrorLogStore.readEntries(context)
                        exportLogLauncher.launch("uao_error_log.txt")
                    },
                    enabled = logEntries.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_export_error_log")
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Exporter (.txt)", maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        UaoErrorLogStore.clear(context)
                        logEntries = emptyList()
                        showLogPreview = false
                        onMessage("Journal interne effacé.")
                    },
                    enabled = logEntries.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("options_clear_error_log")
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Effacer", maxLines = 1)
                }
            }
        }
    }
}

internal fun formatBytesCompact(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f Mo", safe / (1024.0 * 1024.0))
        safe >= 1024L -> "${safe / 1024L} Ko"
        else -> "$safe o"
    }
}
