package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.ArtistProfile
import com.example.core.models.ArtistProfileTemplates
import com.example.core.models.AudioTrackItem
import com.example.core.models.QuickTagPreviewItem
import com.example.data.prefs.UaoPreferences
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

@Composable
fun ArtistProfilesDialog(
    profiles: List<ArtistProfile>,
    onSaveProfile: (ArtistProfile) -> Unit,
    onDuplicateProfile: (ArtistProfile) -> Unit,
    onSetDefaultProfile: (Long?) -> Unit,
    onDeleteProfile: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var editingProfile by remember { mutableStateOf<ArtistProfile?>(null) }
    var pendingDelete by remember { mutableStateOf<ArtistProfile?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Badge, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Artist & Studio Profiles") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "UAO stays universal: no artist or studio is imposed globally. MFTH Studio is provided as an optional, editable reference profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { editingProfile = ArtistProfileTemplates.universalBlank() },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("new_artist_profile_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New Profile", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { editingProfile = ArtistProfileTemplates.mfthStudioReference().copy(id = 0, profileName = "MFTH Studio (Copy)", isReferencePreset = false) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("clone_mfth_profile_button")
                    ) {
                        Text("MFTH Ref", maxLines = 1)
                    }
                }

                if (profiles.isEmpty()) {
                    Text(
                        "No profiles saved yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(profiles, key = { it.id }) { profile ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        1.dp,
                                        if (profile.isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { editingProfile = profile }
                                    .testTag("artist_profile_card_${profile.id}"),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            profile.profileName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (profile.isReferencePreset) {
                                            ProfileBadge("REFERENCE", PeakAmber)
                                        }
                                        if (profile.isDefault) {
                                            ProfileBadge("DEFAULT", NominalGreen)
                                        }
                                    }
                                    val sub = listOf(profile.artistName, profile.studio, profile.country)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · ")
                                    if (sub.isNotEmpty()) {
                                        Text(
                                            sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { onSetDefaultProfile(if (profile.isDefault) null else profile.id) },
                                            modifier = Modifier.testTag("default_profile_${profile.id}")
                                        ) {
                                            Icon(
                                                if (profile.isDefault) Icons.Default.Star else Icons.Default.StarBorder,
                                                contentDescription = if (profile.isDefault) "Clear default profile" else "Set as default profile",
                                                tint = if (profile.isDefault) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { editingProfile = profile },
                                            modifier = Modifier.testTag("edit_profile_${profile.id}")
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit profile", modifier = Modifier.size(20.dp))
                                        }
                                        IconButton(
                                            onClick = { onDuplicateProfile(profile) },
                                            modifier = Modifier.testTag("duplicate_profile_${profile.id}")
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate profile", modifier = Modifier.size(20.dp))
                                        }
                                        IconButton(
                                            onClick = { pendingDelete = profile },
                                            modifier = Modifier.testTag("delete_profile_${profile.id}")
                                        ) {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = "Delete profile",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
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

    editingProfile?.let { current ->
        ProfileEditorDialog(
            initial = current,
            onSave = { updated ->
                onSaveProfile(updated)
                editingProfile = null
            },
            onDismiss = { editingProfile = null }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Supprimer le profil ?") },
            text = { Text("Supprimer « ${target.profileName} » ? Vos fichiers audio et tags existants ne seront pas modifiés.") },
            dismissButton = { TextButton(onClick = { pendingDelete = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Annuler") } },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteProfile(target.id)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_delete_profile_button")
                ) {
                    Text("Supprimer")
                }
            }
        )
    }
}

@Composable
private fun ProfileBadge(label: String, tint: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(tint.copy(alpha = 0.16f))
            .border(1.dp, tint.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

@Composable
private fun ProfileEditorDialog(
    initial: ArtistProfile,
    onSave: (ArtistProfile) -> Unit,
    onDismiss: () -> Unit
) {
    var profileName by remember(initial) { mutableStateOf(initial.profileName) }
    var artistName by remember(initial) { mutableStateOf(initial.artistName) }
    var studio by remember(initial) { mutableStateOf(initial.studio) }
    var label by remember(initial) { mutableStateOf(initial.label) }
    var copyright by remember(initial) { mutableStateOf(initial.copyright) }
    var rightsOwner by remember(initial) { mutableStateOf(initial.rightsOwner) }
    var country by remember(initial) { mutableStateOf(initial.country) }
    var year by remember(initial) { mutableStateOf(initial.year) }
    var primaryGenre by remember(initial) { mutableStateOf(initial.primaryGenre) }
    var defaultAlbum by remember(initial) { mutableStateOf(initial.defaultAlbum) }
    var composer by remember(initial) { mutableStateOf(initial.composer) }
    var producer by remember(initial) { mutableStateOf(initial.producer) }
    var masteringEngineer by remember(initial) { mutableStateOf(initial.masteringEngineer) }
    var signature by remember(initial) { mutableStateOf(initial.signature) }
    var comment by remember(initial) { mutableStateOf(initial.comment) }
    var isDefault by remember(initial) { mutableStateOf(initial.isDefault) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "New Artist Profile" else "Edit Profile") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(profileName, { profileName = it }, label = { Text("Profile name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("profile_name_input"))
                OutlinedTextField(artistName, { artistName = it }, label = { Text("Artist name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(studio, { studio = it }, label = { Text("Studio") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(label, { label = it }, label = { Text("Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rightsOwner, { rightsOwner = it }, label = { Text("Rights owner") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(copyright, { copyright = it }, label = { Text("Copyright") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(country, { country = it }, label = { Text("Country") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(year, { year = it }, label = { Text("Year") }, singleLine = true, modifier = Modifier.weight(0.6f))
                }
                OutlinedTextField(primaryGenre, { primaryGenre = it }, label = { Text("Primary genre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(defaultAlbum, { defaultAlbum = it }, label = { Text("Default album") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(composer, { composer = it }, label = { Text("Composer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(producer, { producer = it }, label = { Text("Producer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(masteringEngineer, { masteringEngineer = it }, label = { Text("Mastering engineer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(signature, { signature = it }, label = { Text("Signature") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(comment, { comment = it }, label = { Text("Comment") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Use as default Quick Tag profile", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = isDefault, onCheckedChange = { isDefault = it })
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Annuler") } },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            profileName = profileName,
                            artistName = artistName,
                            stageName = artistName,
                            studio = studio,
                            label = label,
                            copyright = copyright,
                            rightsOwner = rightsOwner,
                            country = country,
                            year = year,
                            primaryGenre = primaryGenre,
                            defaultAlbum = defaultAlbum,
                            composer = composer,
                            producer = producer,
                            masteringEngineer = masteringEngineer,
                            signature = signature,
                            comment = comment,
                            isDefault = isDefault
                        )
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("save_artist_profile_button")
            ) {
                Text("Enregistrer")
            }
        }
    )
}

@Composable
fun QuickTagDialog(
    tracks: List<AudioTrackItem>,
    profiles: List<ArtistProfile>,
    onLoadPreview: suspend (List<AudioTrackItem>, ArtistProfile, Boolean) -> List<QuickTagPreviewItem>,
    onApplyQuickTag: (List<AudioTrackItem>, ArtistProfile, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val initialProfile = remember(profiles) {
        profiles.firstOrNull { it.isDefault } ?: profiles.firstOrNull()
    }
    var selectedProfileId by remember(initialProfile) { mutableStateOf(initialProfile?.id) }
    var overwriteExisting by remember { mutableStateOf(false) }
    var previewItems by remember { mutableStateOf<List<QuickTagPreviewItem>>(emptyList()) }
    var loadingPreview by remember { mutableStateOf(false) }

    val activeProfile = profiles.firstOrNull { it.id == selectedProfileId } ?: profiles.firstOrNull()

    LaunchedEffect(tracks, activeProfile, overwriteExisting) {
        if (activeProfile != null && tracks.isNotEmpty()) {
            loadingPreview = true
            previewItems = onLoadPreview(tracks, activeProfile, overwriteExisting)
            loadingPreview = false
        } else {
            previewItems = emptyList()
        }
    }

    val writableCount = previewItems.count { it.fieldsToApply.isNotEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Quick Tag (${tracks.size} file${if (tracks.size > 1) "s" else ""})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Originals stay untouched. Tags are written to new WAV copies or JSON sidecars after preview.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (profiles.isEmpty()) {
                    Text(
                        "Create an artist profile first to use Quick Tag.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PeakAmber
                    )
                } else {
                    Text("Select profile:", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(profiles, key = { it.id }) { profile ->
                            FilterChip(
                                selected = activeProfile?.id == profile.id,
                                onClick = { selectedProfileId = profile.id },
                                label = { Text(profile.profileName, maxLines = 1) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (activeProfile?.id == profile.id) "Sélectionné" else "Non sélectionné" }
                                    .testTag("quick_tag_profile_${profile.id}")
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Overwrite existing tags", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (overwriteExisting) "Existing values will be replaced on new copies."
                            else "Safe mode: only empty fields are filled.",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (overwriteExisting) PeakAmber else NominalGreen
                        )
                    }
                    Switch(
                        checked = overwriteExisting,
                        onCheckedChange = { overwriteExisting = it },
                        modifier = Modifier.testTag("quick_tag_overwrite_switch")
                    )
                }

                HorizontalDivider()
                Text("Preview before writing:", style = MaterialTheme.typography.titleSmall)

                if (loadingPreview) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (previewItems.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(previewItems, key = { it.trackId }) { item ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(item.trackName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (item.fieldsToApply.isNotEmpty()) {
                                        Text(
                                            "Apply: ${item.fieldsToApply.joinToString(" · ")}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = NominalGreen
                                        )
                                    } else {
                                        Text("No new tags to apply.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (item.fieldsPreserved.isNotEmpty()) {
                                        Text(
                                            "Preserved: ${item.fieldsPreserved.joinToString(" · ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = PeakAmber
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
        confirmButton = {
            Button(
                onClick = {
                    val p = activeProfile ?: return@Button
                    onApplyQuickTag(tracks, p, overwriteExisting)
                    onDismiss()
                },
                enabled = activeProfile != null && writableCount > 0 && !loadingPreview,
                modifier = Modifier.testTag("apply_quick_tag_button")
            ) {
                Text("Appliquer ($writableCount)")
            }
        }
    )
}

@Composable
fun SetupAssistantDialog(
    prefs: UaoPreferences,
    onSaveSetup: (
        userName: String,
        studio: String,
        rightsOwner: String,
        copyright: String,
        country: String,
        year: String,
        language: String,
        alsoCreateProfile: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var userName by remember(prefs) { mutableStateOf(prefs.setupUserName) }
    var studio by remember(prefs) { mutableStateOf(prefs.setupStudio) }
    var rightsOwner by remember(prefs) { mutableStateOf(prefs.setupRightsOwner) }
    var copyright by remember(prefs) { mutableStateOf(prefs.setupCopyright) }
    var country by remember(prefs) { mutableStateOf(prefs.setupCountry) }
    var year by remember(prefs) { mutableStateOf(prefs.setupYear.ifBlank { "2026" }) }
    var language by remember(prefs) { mutableStateOf(prefs.setupLanguage.ifBlank { "fr" }) }
    var alsoCreateProfile by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Setup Assistant (uao setup)") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Configure your local workspace identity once. Nothing is imposed globally and all fields remain editable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = {
                        val ref = ArtistProfileTemplates.mfthStudioReference()
                        userName = ref.artistName
                        studio = ref.studio
                        country = ref.country
                        copyright = "© ${year.ifBlank { "2026" }} ${ref.studio}"
                        rightsOwner = ref.artistName
                    },
                    modifier = Modifier.fillMaxWidth().testTag("setup_prefill_mfth_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pre-fill from MFTH Studio (optional)", maxLines = 1)
                }

                OutlinedTextField(userName, { userName = it }, label = { Text("Artist / User name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("setup_user_name_input"))
                OutlinedTextField(studio, { studio = it }, label = { Text("Studio / Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rightsOwner, { rightsOwner = it }, label = { Text("Rights owner") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(copyright, { copyright = it }, label = { Text("Copyright") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(country, { country = it }, label = { Text("Country") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(year, { year = it }, label = { Text("Year") }, singleLine = true, modifier = Modifier.weight(0.6f))
                }

                Text("Language:", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = language == "fr", onClick = { language = "fr" }, label = { Text("Français (fr)") })
                    FilterChip(selected = language == "en", onClick = { language = "en" }, label = { Text("English (en)") })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Also save as Artist Profile", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(checked = alsoCreateProfile, onCheckedChange = { alsoCreateProfile = it })
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        confirmButton = {
            Button(
                onClick = {
                    onSaveSetup(userName, studio, rightsOwner, copyright, country, year, language, alsoCreateProfile)
                    onDismiss()
                },
                modifier = Modifier.testTag("save_setup_button")
            ) {
                Text("Enregistrer")
            }
        }
    )
}
