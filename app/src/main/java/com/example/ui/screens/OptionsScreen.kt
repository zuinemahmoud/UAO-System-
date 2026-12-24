package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.example.core.models.AudioTrackItem
import com.example.core.models.PlayerPresentationMode
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.PerformanceMode
import com.example.core.storage.UaoStorageManager
import com.example.data.db.WatchedFolderEntity
import com.example.data.prefs.UaoPreferences
import com.example.data.prefs.UiExperienceMode
import com.example.ui.theme.UaoThemeId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionsScreen(
    prefs: UaoPreferences = UaoPreferences(),
    storage: UaoStorageManager? = null,
    storageUsage: Map<String, Long> = emptyMap(),
    tracks: List<AudioTrackItem> = emptyList(),
    watchedFolders: List<WatchedFolderEntity> = emptyList(),
    artistProfiles: List<ArtistProfile> = emptyList(),
    onSaveUnifiedOptions: (
        UaoThemeId,
        UiExperienceMode,
        PerformanceMode,
        Int,
        Int,
        Int,
        Boolean,
        Float,
        Float,
        Boolean,
        PlayerPresentationMode,
        Float
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onResetUnifiedDefaults: () -> Unit = {},
    onClearTemp: () -> Unit = {},
    onAddWatchedFolder: (Uri) -> Unit = {},
    onRescanWatchedFolder: (WatchedFolderEntity) -> Unit = {},
    onRemoveWatchedFolder: (Long) -> Unit = {},
    onRunHealthScan: () -> Unit = {},
    onSaveArtistProfile: (ArtistProfile) -> Unit = {},
    onDuplicateArtistProfile: (ArtistProfile) -> Unit = {},
    onSetDefaultArtistProfile: (Long?) -> Unit = {},
    onDeleteArtistProfile: (Long) -> Unit = {},
    onSaveSetupConfig: (String, String, String, String, String, String, String, Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onOpenModelManager: () -> Unit = {},
    onMessage: (String) -> Unit = {},
    onNavigateBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val hwProfile = remember { HardwareAdaptationEngine.detect(context) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedTheme by remember(prefs.themeId) {
        mutableStateOf(UaoThemeId.fromId(prefs.themeId, prefs.darkTheme))
    }
    var selectedExp by remember(prefs.uiExperienceMode) {
        mutableStateOf(UiExperienceMode.fromId(prefs.uiExperienceMode))
    }
    var selectedPerf by remember(prefs.performanceMode) {
        mutableStateOf(PerformanceMode.entries.firstOrNull { it.name == prefs.performanceMode } ?: PerformanceMode.AUTO)
    }
    var targetLufs by remember(prefs.defaultTargetLufs) { mutableFloatStateOf(prefs.defaultTargetLufs) }
    var ceilingDbtp by remember(prefs.defaultCeilingDbtp) { mutableFloatStateOf(prefs.defaultCeilingDbtp) }
    var autoCleanTemp by remember(prefs.autoCleanTempOnExit) { mutableStateOf(prefs.autoCleanTempOnExit) }
    var unloadIdleModels by remember(prefs.unloadIdleModels) { mutableStateOf(prefs.unloadIdleModels) }
    var playerMode by remember(prefs.playerMode) { mutableStateOf(PlayerPresentationMode.fromId(prefs.playerMode)) }
    var playerVolume by remember(prefs.playerVolume) { mutableFloatStateOf(prefs.playerVolume) }

    val q = searchQuery.trim().lowercase()
    fun matches(text: String): Boolean = q.isEmpty() || text.lowercase().contains(q)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Options UAO") },
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("options_search_input"),
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("Rechercher un réglage…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
            }

            if (matches("intelligence native hors ligne modeles llm hardware ram")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Intelligence Native & Matériel",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "UAO fonctionne hors ligne sans cloud obligatoire. Appareil détecté : ${hwProfile.totalRamMb} Mo RAM (${hwProfile.ramTier.label}), ${hwProfile.cpuCores} cœurs, ${hwProfile.primaryAbi}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Décharger les modèles inactifs", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = unloadIdleModels,
                                    onCheckedChange = { unloadIdleModels = it }
                                )
                            }
                            Text("Mode de performance : ${selectedPerf.label}", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    PerformanceMode.AUTO,
                                    PerformanceMode.ECO_2GB,
                                    PerformanceMode.BALANCED_4GB,
                                    PerformanceMode.PERFORMANCE_8GB
                                ).forEach { mode ->
                                    FilterChip(
                                        selected = selectedPerf == mode,
                                        onClick = { selectedPerf = mode },
                                        label = { Text(mode.label.substringBefore(" "), style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenModelManager,
                                modifier = Modifier.fillMaxWidth().testTag("options_open_model_manager")
                            ) {
                                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Gérer les modèles locaux")
                            }
                        }
                    }
                }
            }

            if (matches("audio lufs mastering ceiling true peak lecteur volume")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Audio & Mastering par défaut",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Cible Loudness : ${"%.1f".format(targetLufs)} LUFS", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = targetLufs,
                                onValueChange = { targetLufs = it },
                                valueRange = -24f..-6f
                            )
                            Text("Plafond True-Peak : ${"%.1f".format(ceilingDbtp)} dBTP", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = ceilingDbtp,
                                onValueChange = { ceilingDbtp = it },
                                valueRange = -3.0f..-0.1f
                            )
                            Text("Volume lecteur : ${(playerVolume * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = playerVolume,
                                onValueChange = { playerVolume = it },
                                valueRange = 0f..1f
                            )
                            Text("Présentation du lecteur : ${playerMode.label}", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    PlayerPresentationMode.MINI_BAR,
                                    PlayerPresentationMode.COMPACT_MINI,
                                    PlayerPresentationMode.LIBRARY_INTEGRATED
                                ).forEach { pm ->
                                    FilterChip(
                                        selected = playerMode == pm,
                                        onClick = { playerMode = pm },
                                        label = { Text(pm.label.substringBefore(" "), style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (matches("bibliotheque stockage cache temp dossiers saf sante profils")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Bibliothèque & Stockage",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            val usedMb = storageUsage.values.sum() / (1024L * 1024L)
                            Text(
                                "${tracks.size} piste(s) · ${watchedFolders.size} dossier(s) SAF · ${artistProfiles.size} profil(s) · $usedMb Mo utilisés",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Nettoyer le cache temp à la sortie", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = autoCleanTemp,
                                    onCheckedChange = { autoCleanTemp = it }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onClearTemp,
                                    modifier = Modifier.weight(1f).testTag("options_clear_temp")
                                ) {
                                    Text("Vider cache")
                                }
                                OutlinedButton(
                                    onClick = onRunHealthScan,
                                    modifier = Modifier.weight(1f).testTag("options_health_scan")
                                ) {
                                    Text("Scan santé")
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onResetUnifiedDefaults()
                        },
                        modifier = Modifier.weight(1f).testTag("options_reset_defaults")
                    ) {
                        Text("Réinitialiser")
                    }
                    Button(
                        onClick = {
                            onSaveUnifiedOptions(
                                selectedTheme,
                                selectedExp,
                                selectedPerf,
                                prefs.manualChunkFrames,
                                prefs.manualParallelWorkers,
                                prefs.manualMaxRamMb,
                                unloadIdleModels,
                                targetLufs,
                                ceilingDbtp,
                                autoCleanTemp,
                                playerMode,
                                playerVolume
                            )
                        },
                        modifier = Modifier.weight(1f).testTag("options_save_button")
                    ) {
                        Text("Enregistrer")
                    }
                }
            }
        }
    }
}
