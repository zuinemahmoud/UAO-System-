package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.ai.AIProviderManager
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.ExportFormat
import com.example.core.models.FullscreenPlayerMode
import com.example.core.models.LibraryDisplayStyle
import com.example.core.models.MiniPlayerStyle
import com.example.core.models.PlayerPresentationMode
import com.example.core.playback.FloatingOverlayService
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.PerformanceMode
import com.example.core.storage.UaoStorageManager
import com.example.data.db.WatchedFolderEntity
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.UaoPreferences
import com.example.data.prefs.UiExperienceMode
import com.example.ui.theme.UaoThemeId
import java.util.Locale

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
    onSaveExtendedOptions: (
        LibraryDisplayStyle,
        Boolean,
        Boolean,
        Boolean,
        Boolean,
        ExportFormat,
        Int,
        Int,
        Boolean,
        Float,
        Boolean,
        Float,
        Boolean
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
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
    onOpenAiCenter: () -> Unit = {},
    onOpenLlmCenter: () -> Unit = {},
    onSelectExperienceTier: (AppExperienceTier) -> Unit = {},
    onSetFullscreenPlayerMode: (FullscreenPlayerMode) -> Unit = {},
    onSetMiniPlayerStyle: (MiniPlayerStyle) -> Unit = {},
    onSetFloatingOverlayEnabled: (Boolean) -> Unit = {},
    onSetAnimatedIconsEnabled: (Boolean) -> Unit = {},
    onSetVariedIconColors: (Boolean) -> Unit = {},
    onOpenQuickAccess: () -> Unit = {},
    onMessage: (String) -> Unit = {},
    onNavigateBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hwProfile = remember { HardwareAdaptationEngine.detect(context) }
    val activeGgufModel by LocalLlmRuntimeEngine.activeModel.collectAsState()
    var aiGlobalCfg by remember { mutableStateOf(AIProviderManager.getGlobalConfig(context)) }
    var showOverlayPermissionDialog by remember { mutableStateOf(false) }
    var awaitingOverlayResult by remember { mutableStateOf(false) }
    val overlayDeniedMsg = stringResource(R.string.floating_overlay_denied)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingOverlayResult) {
                awaitingOverlayResult = false
                if (FloatingOverlayService.canDrawOverlays(context)) {
                    onSetFloatingOverlayEnabled(true)
                } else {
                    onSetFloatingOverlayEnabled(false)
                    onMessage(overlayDeniedMsg)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val activeProvider = remember(aiGlobalCfg) {
        val providers = AIProviderManager.listProviders(context)
        providers.firstOrNull { it.isDefault && it.enabled } ?: providers.firstOrNull { it.enabled }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onAddWatchedFolder(uri)
    }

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
    var manualChunkFrames by remember(prefs.manualChunkFrames) { mutableIntStateOf(prefs.manualChunkFrames) }
    var manualParallelWorkers by remember(prefs.manualParallelWorkers) { mutableIntStateOf(prefs.manualParallelWorkers) }
    var manualMaxRamMb by remember(prefs.manualMaxRamMb) { mutableIntStateOf(prefs.manualMaxRamMb) }
    var targetLufs by remember(prefs.defaultTargetLufs) { mutableFloatStateOf(prefs.defaultTargetLufs) }
    var ceilingDbtp by remember(prefs.defaultCeilingDbtp) { mutableFloatStateOf(prefs.defaultCeilingDbtp) }
    var monoMakerHz by remember(prefs.defaultMonoMakerHz) { mutableFloatStateOf(prefs.defaultMonoMakerHz) }
    var loudnessMatchAb by remember(prefs.defaultLoudnessMatchAb) { mutableStateOf(prefs.defaultLoudnessMatchAb) }
    var autoCleanTemp by remember(prefs.autoCleanTempOnExit) { mutableStateOf(prefs.autoCleanTempOnExit) }
    var unloadIdleModels by remember(prefs.unloadIdleModels) { mutableStateOf(prefs.unloadIdleModels) }
    var playerMode by remember(prefs.playerMode) { mutableStateOf(PlayerPresentationMode.fromId(prefs.playerMode)) }
    var fullscreenPlayerMode by remember(prefs.fullscreenPlayerMode, prefs.playerMode) {
        mutableStateOf(FullscreenPlayerMode.fromId(prefs.fullscreenPlayerMode.ifBlank { prefs.playerMode }))
    }
    var miniPlayerStyle by remember(prefs.miniPlayerStyle) {
        mutableStateOf(MiniPlayerStyle.fromId(prefs.miniPlayerStyle))
    }
    var floatingOverlayEnabled by remember(prefs.floatingOverlayEnabled) {
        mutableStateOf(prefs.floatingOverlayEnabled && FloatingOverlayService.canDrawOverlays(context))
    }
    var playerVolume by remember(prefs.playerVolume) { mutableFloatStateOf(prefs.playerVolume) }
    var defaultPlaybackSpeed by remember(prefs.defaultPlaybackSpeed) { mutableFloatStateOf(prefs.defaultPlaybackSpeed) }
    var playerAutoPlayNext by remember(prefs.playerAutoPlayNext) { mutableStateOf(prefs.playerAutoPlayNext) }
    var libraryDisplayStyle by remember(prefs.defaultLibraryDisplayStyle) {
        mutableStateOf(LibraryDisplayStyle.fromId(prefs.defaultLibraryDisplayStyle))
    }
    var floatingMenuEnabled by remember(prefs.floatingMenuEnabled) { mutableStateOf(prefs.floatingMenuEnabled) }
    var floatingPlayerDefaultVisible by remember(prefs.floatingPlayerDefaultVisible) { mutableStateOf(prefs.floatingPlayerDefaultVisible) }
    var compactUiDensity by remember(prefs.compactUiDensity) { mutableStateOf(prefs.compactUiDensity) }
    var showTelemetryBadges by remember(prefs.showTelemetryBadges) { mutableStateOf(prefs.showTelemetryBadges) }
    var defaultExportFormat by remember(prefs.defaultExportFormat) {
        mutableStateOf(ExportFormat.entries.firstOrNull { it.name == prefs.defaultExportFormat } ?: ExportFormat.WAV_24)
    }
    var defaultExportBitDepth by remember(prefs.defaultExportBitDepth) { mutableIntStateOf(prefs.defaultExportBitDepth) }
    var defaultExportSampleRate by remember(prefs.defaultExportSampleRate) { mutableIntStateOf(prefs.defaultExportSampleRate) }
    var defaultDitherEnabled by remember(prefs.defaultDitherEnabled) { mutableStateOf(prefs.defaultDitherEnabled) }

    val q = searchQuery.trim().lowercase(Locale.ROOT)
    fun matches(text: String): Boolean = q.isEmpty() || text.lowercase(Locale.ROOT).contains(q)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Options Complètes UAO") },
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
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    placeholder = { Text("Rechercher un réglage (IA, LLM, PrivateLM, Export, Bibliothèque, RAM…)…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
            }

            // 1. Themes, UI Experience & Floating Controls
            if (matches("theme themes couleur apparence sombre clair palette flottant menu lecteur densite badges experience normal expert")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_theme_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Thèmes, Interface & Contrôles Flottants",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            com.example.ui.components.ThemeSwatchPicker(
                                selectedTheme = selectedTheme,
                                onSelectTheme = { tid -> selectedTheme = tid }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = selectedTheme.isMonochrome,
                                    onClick = {
                                        selectedTheme = when {
                                            !selectedTheme.isMonochrome && selectedTheme.isDark -> UaoThemeId.MONOCHROME_OLED
                                            !selectedTheme.isMonochrome -> UaoThemeId.MONOCHROME_LIGHT
                                            selectedTheme.isDark -> UaoThemeId.DARK_STUDIO
                                            else -> UaoThemeId.LIGHT_STUDIO
                                        }
                                    },
                                    leadingIcon = { Icon(Icons.Default.Contrast, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    label = { Text(if (selectedTheme.isMonochrome) "Mono actif" else "Thème Monochrome", maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_quick_mono_chip")
                                )
                                FilledTonalButton(
                                    onClick = onOpenQuickAccess,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_open_quick_access")
                                ) {
                                    com.example.ui.components.AnimatedBoltIcon(
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        size = 16.dp
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Accès rapide", maxLines = 1)
                                }
                            }
                            OptionsSwitchRow(
                                label = "Icônes animées (respecte Réduire les animations)",
                                checked = prefs.animatedIconsEnabled,
                                onCheckedChange = onSetAnimatedIconsEnabled,
                                testTag = "options_switch_animated_icons"
                            )
                            OptionsSwitchRow(
                                label = "Couleurs d'icônes variées par module",
                                checked = prefs.variedIconColors,
                                onCheckedChange = onSetVariedIconColors,
                                testTag = "options_switch_varied_icon_colors"
                            )
                            val currentTier = remember(prefs.appExperienceTier) {
                                AppExperienceTier.fromId(prefs.appExperienceTier)
                            }
                            Text("Mode principal de l'application : ${currentTier.label}", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AppExperienceTier.entries.forEach { tier ->
                                    FilterChip(
                                        selected = currentTier == tier,
                                        onClick = { onSelectExperienceTier(tier) },
                                        label = { Text(tier.label, maxLines = 1) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("options_tier_${tier.name.lowercase()}")
                                    )
                                }
                            }
                            Text("Mode d'expérience UI : ${selectedExp.label}", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                UiExperienceMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = selectedExp == mode,
                                        onClick = { selectedExp = mode },
                                        label = { Text(mode.label) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            OptionsSwitchRow(
                                label = "Menu flottant intelligent actif",
                                checked = floatingMenuEnabled,
                                onCheckedChange = { floatingMenuEnabled = it },
                                testTag = "options_switch_floating_menu"
                            )
                            OptionsSwitchRow(
                                label = "Ouvrir le lecteur flottant au démarrage",
                                checked = floatingPlayerDefaultVisible,
                                onCheckedChange = { floatingPlayerDefaultVisible = it },
                                testTag = "options_switch_floating_player_default"
                            )
                            OptionsSwitchRow(
                                label = "Afficher les badges télémétrie (LUFS, Clip, SHA)",
                                checked = showTelemetryBadges,
                                onCheckedChange = { showTelemetryBadges = it },
                                testTag = "options_switch_telemetry_badges"
                            )
                            OptionsSwitchRow(
                                label = "Densité d'interface compacte",
                                checked = compactUiDensity,
                                onCheckedChange = { compactUiDensity = it },
                                testTag = "options_switch_compact_density"
                            )
                        }
                    }
                }
            }

            // 2. AI Center, PrivateLM, Custom Endpoints & LLM Center
            if (matches("ia llm privatelms privatelm api endpoint auto discovery gguf tflite offline hors ligne modeles intelligence")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_smart_intelligence_center")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Centre IA, API Perso, PrivateLM & Centre LLM",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Appareil : ${hwProfile.totalRamMb} Mo RAM (${hwProfile.ramTier.label}) · ${hwProfile.availableRamMb} Mo libres · ${hwProfile.cpuCores} cœurs · ${hwProfile.primaryAbi}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "Modèle GGUF chargé : ${activeGgufModel?.spec?.name ?: "Aucun (prêt au chargement)"}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "Fournisseur IA actif : ${activeProvider?.displayName ?: "Moteur natif hors ligne"} (${activeProvider?.modelName ?: "UAO DSP"})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            OptionsSwitchRow(
                                label = "Verrouillage Hors-Ligne Strict (aucun appel cloud)",
                                checked = aiGlobalCfg.strictOfflineMode,
                                onCheckedChange = { checked ->
                                    val updated = aiGlobalCfg.copy(strictOfflineMode = checked)
                                    AIProviderManager.setGlobalConfig(context, updated)
                                    aiGlobalCfg = updated
                                },
                                testTag = "options_switch_strict_offline"
                            )
                            OptionsSwitchRow(
                                label = "Prioriser le modèle GGUF local avant l'API",
                                checked = aiGlobalCfg.useLoadedLocalGgufFirst,
                                onCheckedChange = { checked ->
                                    val updated = aiGlobalCfg.copy(useLoadedLocalGgufFirst = checked)
                                    AIProviderManager.setGlobalConfig(context, updated)
                                    aiGlobalCfg = updated
                                },
                                testTag = "options_switch_gguf_first"
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onOpenAiCenter,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_open_ai_center")
                                ) {
                                    Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Centre IA & API")
                                }
                                FilledTonalButton(
                                    onClick = onOpenLlmCenter,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_open_llm_center")
                                ) {
                                    Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Centre LLM")
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenModelManager,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("options_open_model_manager")
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Catalogue & Import Modèles (GGUF / TFLite)")
                            }
                        }
                    }
                }
            }

            // 3. Audio, Mastering & Default Export
            if (matches("audio lufs mastering ceiling true peak mono maker export wav flac mp3 aac opus dither sample rate bit depth")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_audio_mastering_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Audio, Mastering V9 & Export par défaut",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Cible Loudness : ${"%.1f".format(Locale.US, targetLufs)} LUFS", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = targetLufs,
                                onValueChange = { targetLufs = it },
                                valueRange = -24f..-6f
                            )
                            Text("Plafond True-Peak : ${"%.1f".format(Locale.US, ceilingDbtp)} dBTP", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = ceilingDbtp,
                                onValueChange = { ceilingDbtp = it },
                                valueRange = -3.0f..-0.1f
                            )
                            Text("Mono-Maker Basse Fréquence : ${monoMakerHz.toInt()} Hz", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = monoMakerHz,
                                onValueChange = { monoMakerHz = it },
                                valueRange = 20f..200f
                            )
                            OptionsSwitchRow(
                                label = "Loudness Match A/B automatique",
                                checked = loudnessMatchAb,
                                onCheckedChange = { loudnessMatchAb = it },
                                testTag = "options_switch_loudness_match"
                            )
                            Text("Format d'export par défaut : ${defaultExportFormat.label}", style = MaterialTheme.typography.labelMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val exportChoices = ExportFormat.entries.filter { it.supportedNatively }
                                items(exportChoices, key = { it.name }) { fmt ->
                                    FilterChip(
                                        selected = defaultExportFormat == fmt,
                                        onClick = { defaultExportFormat = fmt },
                                        label = { Text(fmt.label.substringBefore(" ("), style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Text("Sample Rate & Bit Depth par défaut :", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(44100, 48000, 96000).forEach { sr ->
                                    FilterChip(
                                        selected = defaultExportSampleRate == sr,
                                        onClick = { defaultExportSampleRate = sr },
                                        label = { Text("${sr / 1000.0} kHz", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(16, 24).forEach { bits ->
                                    FilterChip(
                                        selected = defaultExportBitDepth == bits,
                                        onClick = { defaultExportBitDepth = bits },
                                        label = { Text("$bits-bit PCM", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            OptionsSwitchRow(
                                label = "Dither TPDF lors de la réduction vers 16-bit",
                                checked = defaultDitherEnabled,
                                onCheckedChange = { defaultDitherEnabled = it },
                                testTag = "options_switch_dither"
                            )
                        }
                    }
                }
            }

            // 4. Library & Player Preferences
            if (matches("bibliotheque lecteur player volume vitesse speed cover liste details auto play suivant")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_library_player_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Bibliothèque & Lecteur Audio",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Affichage par défaut de la Bibliothèque : ${libraryDisplayStyle.label}", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                LibraryDisplayStyle.entries.forEach { style ->
                                    FilterChip(
                                        selected = libraryDisplayStyle == style,
                                        onClick = { libraryDisplayStyle = style },
                                        label = { Text(style.label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_lib_style_${style.name.lowercase()}")
                                    )
                                }
                            }
                            Text("Volume lecteur : ${(playerVolume * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                            Slider(
                                value = playerVolume,
                                onValueChange = { playerVolume = it },
                                valueRange = 0f..1f
                            )
                            Text("Présentation du lecteur : ${playerMode.label}", style = MaterialTheme.typography.labelMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(PlayerPresentationMode.entries, key = { it.name }) { pm ->
                                    FilterChip(
                                        selected = playerMode == pm,
                                        onClick = { playerMode = pm },
                                        label = { Text(pm.label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Text("Vitesse de lecture par défaut : ${"%.2fx".format(Locale.US, defaultPlaybackSpeed)}", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0.75f, 1.0f, 1.25f, 1.5f).forEach { spd ->
                                    FilterChip(
                                        selected = kotlin.math.abs(defaultPlaybackSpeed - spd) < 0.01f,
                                        onClick = { defaultPlaybackSpeed = spd },
                                        label = { Text("${spd}x", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Text(stringResource(R.string.player_open_fullscreen), style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FullscreenPlayerMode.entries.forEach { fm ->
                                    val fmLabel = when (fm) {
                                        FullscreenPlayerMode.COVER -> stringResource(R.string.player_mode_cover)
                                        FullscreenPlayerMode.LIST -> stringResource(R.string.player_mode_list)
                                        FullscreenPlayerMode.DETAIL -> stringResource(R.string.player_mode_detail)
                                    }
                                    FilterChip(
                                        selected = fullscreenPlayerMode == fm,
                                        onClick = {
                                            fullscreenPlayerMode = fm
                                            onSetFullscreenPlayerMode(fm)
                                        },
                                        label = { Text(fmLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("options_fullscreen_mode_${fm.name.lowercase()}")
                                    )
                                }
                            }
                            Text(stringResource(R.string.player_mini_style_label), style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                MiniPlayerStyle.entries.forEach { style ->
                                    val styleLabel = when (style) {
                                        MiniPlayerStyle.BAR -> stringResource(R.string.player_mini_style_bar)
                                        MiniPlayerStyle.BUTTON -> stringResource(R.string.player_mini_style_button)
                                        MiniPlayerStyle.AUTO -> stringResource(R.string.player_mini_style_auto)
                                    }
                                    FilterChip(
                                        selected = miniPlayerStyle == style,
                                        onClick = {
                                            miniPlayerStyle = style
                                            onSetMiniPlayerStyle(style)
                                        },
                                        label = { Text(styleLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("options_mini_style_${style.name.lowercase()}")
                                    )
                                }
                            }
                            OptionsSwitchRow(
                                label = stringResource(R.string.floating_overlay_title),
                                checked = floatingOverlayEnabled,
                                onCheckedChange = { enable ->
                                    if (!enable) {
                                        floatingOverlayEnabled = false
                                        onSetFloatingOverlayEnabled(false)
                                    } else if (FloatingOverlayService.canDrawOverlays(context)) {
                                        floatingOverlayEnabled = true
                                        onSetFloatingOverlayEnabled(true)
                                    } else {
                                        showOverlayPermissionDialog = true
                                    }
                                },
                                testTag = "options_switch_floating_overlay"
                            )
                            Text(
                                text = stringResource(R.string.floating_overlay_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OptionsSwitchRow(
                                label = "Enchaîner automatiquement la file d'attente",
                                checked = playerAutoPlayNext,
                                onCheckedChange = { playerAutoPlayNext = it },
                                testTag = "options_switch_autoplay"
                            )
                        }
                    }
                }
            }

            // 5. Performance, DSP Chunks, RAM & Storage
            if (matches("performance dsp ram chunk worker threads cache temp dossiers saf sante profils stockage")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_perf_storage_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Performance DSP, RAM & Stockage SAF",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Mode de performance : ${selectedPerf.label}", style = MaterialTheme.typography.labelMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(
                                    listOf(
                                        PerformanceMode.AUTO,
                                        PerformanceMode.ECO_2GB,
                                        PerformanceMode.BALANCED_4GB,
                                        PerformanceMode.PERFORMANCE_8GB
                                    ),
                                    key = { it.name }
                                ) { mode ->
                                    FilterChip(
                                        selected = selectedPerf == mode,
                                        onClick = { selectedPerf = mode },
                                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Text("Taille de blocs DSP manuelle : ${if (manualChunkFrames == 0) "Auto" else "$manualChunkFrames frames"}", style = MaterialTheme.typography.bodySmall)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(listOf(0, 512, 1024, 2048, 4096), key = { it }) { sz ->
                                    FilterChip(
                                        selected = manualChunkFrames == sz,
                                        onClick = { manualChunkFrames = sz },
                                        label = { Text(if (sz == 0) "Auto" else "$sz", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Text(
                                "Workers parallèles manuels : ${if (manualParallelWorkers == 0) "Auto" else "$manualParallelWorkers"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Slider(
                                value = manualParallelWorkers.toFloat(),
                                onValueChange = { manualParallelWorkers = it.toInt().coerceIn(0, 8) },
                                valueRange = 0f..8f,
                                steps = 7
                            )
                            Text(
                                "Plafond RAM manuel (optionnel) : ${if (manualMaxRamMb == 0) "Illimité / Auto" else "$manualMaxRamMb Mo"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(listOf(0, 512, 1024, 2048, 4096), key = { it }) { ram ->
                                    FilterChip(
                                        selected = manualMaxRamMb == ram,
                                        onClick = { manualMaxRamMb = ram },
                                        label = { Text(if (ram == 0) "Auto" else "${ram}Mo", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            OptionsSwitchRow(
                                label = "Décharger les modèles inactifs automatiquement",
                                checked = unloadIdleModels,
                                onCheckedChange = { unloadIdleModels = it },
                                testTag = "options_switch_unload_idle"
                            )
                            OptionsSwitchRow(
                                label = "Nettoyer le cache temp à la sortie",
                                checked = autoCleanTemp,
                                onCheckedChange = { autoCleanTemp = it },
                                testTag = "options_switch_clean_temp"
                            )
                            val usedMb = storageUsage.values.sum() / (1024L * 1024L)
                            Text(
                                "${tracks.size} piste(s) · ${watchedFolders.size} dossier(s) SAF · ${artistProfiles.size} profil(s) · $usedMb Mo utilisés",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onClearTemp,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_clear_temp")
                                ) {
                                    Text("Vider cache")
                                }
                                OutlinedButton(
                                    onClick = onRunHealthScan,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_health_scan")
                                ) {
                                    Text("Scan santé")
                                }
                                OutlinedButton(
                                    onClick = { folderPicker.launch(null) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_add_saf_folder")
                                ) {
                                    Text("+ SAF")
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
                        onClick = { onResetUnifiedDefaults() },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_reset_defaults")
                    ) {
                        Text("Réinitialiser")
                    }
                    Button(
                        onClick = {
                            onSaveUnifiedOptions(
                                selectedTheme,
                                selectedExp,
                                selectedPerf,
                                manualChunkFrames,
                                manualParallelWorkers,
                                manualMaxRamMb,
                                unloadIdleModels,
                                targetLufs,
                                ceilingDbtp,
                                autoCleanTemp,
                                playerMode,
                                playerVolume
                            )
                            onSaveExtendedOptions(
                                libraryDisplayStyle,
                                floatingMenuEnabled,
                                floatingPlayerDefaultVisible,
                                compactUiDensity,
                                showTelemetryBadges,
                                defaultExportFormat,
                                defaultExportBitDepth,
                                defaultExportSampleRate,
                                defaultDitherEnabled,
                                monoMakerHz,
                                loudnessMatchAb,
                                defaultPlaybackSpeed,
                                playerAutoPlayNext
                            )
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_save_button")
                    ) {
                        Text("Enregistrer")
                    }
                }
            }
        }
    }

    if (showOverlayPermissionDialog) {
        AlertDialog(
            onDismissRequest = {
                showOverlayPermissionDialog = false
                floatingOverlayEnabled = false
            },
            title = { Text(stringResource(R.string.floating_overlay_dialog_title)) },
            text = { Text(stringResource(R.string.floating_overlay_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showOverlayPermissionDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !FloatingOverlayService.canDrawOverlays(context)) {
                            awaitingOverlayResult = true
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            runCatching { context.startActivity(intent) }.onFailure {
                                awaitingOverlayResult = false
                                floatingOverlayEnabled = false
                                onMessage(overlayDeniedMsg)
                            }
                        } else {
                            floatingOverlayEnabled = true
                            onSetFloatingOverlayEnabled(true)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("floating_overlay_confirm_button")
                ) {
                    Text(stringResource(R.string.floating_overlay_allow))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showOverlayPermissionDialog = false
                        floatingOverlayEnabled = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun OptionsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
