package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiUsageTracker
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.ai.SecureKeyVault
import com.example.core.models.ArtistProfile
import com.example.core.models.AudioTrackItem
import com.example.core.models.ExportFormat
import com.example.core.models.FullscreenPlayerMode
import com.example.core.models.LibraryDisplayStyle
import com.example.core.models.MiniPlayerStyle
import com.example.core.models.PlayerPresentationMode
import com.example.core.playback.FloatingOverlayService
import com.example.core.runtime.DspPerformanceProfile
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.core.runtime.PerformanceMode
import com.example.core.storage.UaoStorageManager
import com.example.data.db.WatchedFolderEntity
import com.example.data.prefs.AppExperienceTier
import com.example.data.prefs.UaoPreferences
import com.example.data.prefs.UiExperienceMode
import com.example.ui.components.formatDuration
import com.example.ui.theme.UaoThemeId
import java.io.File
import java.util.Locale

private enum class OptionsSection(val label: String) {
    ALL("Tout"),
    INTERFACE("Interface"),
    AI("IA & Modèles"),
    AUDIO("Audio & Export"),
    PLAYER("Lecteur"),
    STORAGE("Stockage & SAF"),
    PROFILES("Studio & Profils")
}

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
    onSetUiFontScale: (Float) -> Unit = {},
    onSetEcoPowerMode: (Boolean) -> Unit = {},
    onExportPortableProfile: () -> String = { "{}" },
    onImportPortableProfile: (String) -> Unit = {},
    onReplayOnboarding: () -> Unit = {},
    onResetFloatingButtonPosition: () -> Unit = {},
    onClearPlaybackCompatCache: () -> Unit = {},
    onOpenQuickAccess: () -> Unit = {},
    onOpenReports: () -> Unit = {},
    onOpenHelpAbout: () -> Unit = {},
    onOpenAboutMe: () -> Unit = onOpenHelpAbout,
    onSelectThemeId: (UaoThemeId) -> Unit = {},
    onSetDspPerformanceProfile: (DspPerformanceProfile) -> Unit = {},
    onMessage: (String) -> Unit = {},
    onNavigateBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hwProfile = remember { HardwareAdaptationEngine.detect(context) }
    val activeGgufModel by LocalLlmRuntimeEngine.activeModel.collectAsState()
    var aiGlobalCfg by remember { mutableStateOf(AIProviderManager.getGlobalConfig(context)) }
    var aiUsage by remember { mutableStateOf(AiUsageTracker.snapshot(context)) }
    var playbackCompatCacheBytes by remember {
        val dir = File(context.cacheDir, "uao_playback_cache")
        val size = if (dir.exists()) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
        mutableLongStateOf(size)
    }
    var selectedSection by remember { mutableStateOf(OptionsSection.ALL) }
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
    var selectedDspProfile by remember(prefs.dspPerformanceProfile) {
        mutableStateOf(DspPerformanceProfile.fromId(prefs.dspPerformanceProfile))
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
    fun matches(section: OptionsSection, text: String): Boolean {
        val secMatch = selectedSection == OptionsSection.ALL || selectedSection == section
        val textMatch = q.isEmpty() || text.lowercase(Locale.ROOT).contains(q)
        return secMatch && textMatch
    }
    val hasPendingChanges = remember(
        selectedTheme, selectedExp, selectedPerf, selectedDspProfile, manualChunkFrames, manualParallelWorkers, manualMaxRamMb,
        targetLufs, ceilingDbtp, monoMakerHz, loudnessMatchAb, autoCleanTemp, unloadIdleModels,
        playerMode, playerVolume, defaultPlaybackSpeed, playerAutoPlayNext, libraryDisplayStyle,
        floatingMenuEnabled, floatingPlayerDefaultVisible, compactUiDensity, showTelemetryBadges,
        defaultExportFormat, defaultExportBitDepth, defaultExportSampleRate, defaultDitherEnabled, prefs
    ) {
        selectedTheme != UaoThemeId.fromId(prefs.themeId, prefs.darkTheme) ||
            selectedExp != UiExperienceMode.fromId(prefs.uiExperienceMode) ||
            selectedPerf != (PerformanceMode.entries.firstOrNull { it.name == prefs.performanceMode } ?: PerformanceMode.AUTO) ||
            selectedDspProfile != DspPerformanceProfile.fromId(prefs.dspPerformanceProfile) ||
            manualChunkFrames != prefs.manualChunkFrames ||
            manualParallelWorkers != prefs.manualParallelWorkers ||
            manualMaxRamMb != prefs.manualMaxRamMb ||
            kotlin.math.abs(targetLufs - prefs.defaultTargetLufs) > 0.01f ||
            kotlin.math.abs(ceilingDbtp - prefs.defaultCeilingDbtp) > 0.01f ||
            kotlin.math.abs(monoMakerHz - prefs.defaultMonoMakerHz) > 0.5f ||
            loudnessMatchAb != prefs.defaultLoudnessMatchAb ||
            autoCleanTemp != prefs.autoCleanTempOnExit ||
            unloadIdleModels != prefs.unloadIdleModels ||
            playerMode != PlayerPresentationMode.fromId(prefs.playerMode) ||
            kotlin.math.abs(playerVolume - prefs.playerVolume) > 0.01f ||
            kotlin.math.abs(defaultPlaybackSpeed - prefs.defaultPlaybackSpeed) > 0.01f ||
            playerAutoPlayNext != prefs.playerAutoPlayNext ||
            libraryDisplayStyle != LibraryDisplayStyle.fromId(prefs.defaultLibraryDisplayStyle) ||
            floatingMenuEnabled != prefs.floatingMenuEnabled ||
            floatingPlayerDefaultVisible != prefs.floatingPlayerDefaultVisible ||
            compactUiDensity != prefs.compactUiDensity ||
            showTelemetryBadges != prefs.showTelemetryBadges ||
            defaultExportFormat.name != prefs.defaultExportFormat ||
            defaultExportBitDepth != prefs.defaultExportBitDepth ||
            defaultExportSampleRate != prefs.defaultExportSampleRate ||
            defaultDitherEnabled != prefs.defaultDitherEnabled
    }

    val toggleQuickMonochrome: () -> Unit = {
        val nextTheme = when {
            !selectedTheme.isMonochrome && selectedTheme.isDark -> UaoThemeId.MONOCHROME_OLED
            !selectedTheme.isMonochrome -> UaoThemeId.MONOCHROME_LIGHT
            selectedTheme.isDark -> UaoThemeId.DARK_STUDIO
            else -> UaoThemeId.LIGHT_STUDIO
        }
        selectedTheme = nextTheme
        onSelectThemeId(nextTheme)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Réglages UAO", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Thème actif : ${selectedTheme.label} · ${if (selectedTheme.isDark) "Sombre" else "Clair"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = toggleQuickMonochrome,
                        modifier = Modifier.size(48.dp).testTag("options_topbar_mono_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Contrast,
                            contentDescription = if (selectedTheme.isMonochrome) "Quitter le thème monochrome" else "Activer le thème monochrome",
                            tint = if (selectedTheme.isMonochrome) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onOpenQuickAccess,
                        modifier = Modifier.size(48.dp).testTag("options_topbar_quick_access")
                    ) {
                        com.example.ui.components.AnimatedBoltIcon(
                            tint = MaterialTheme.colorScheme.primary,
                            size = 22.dp,
                            contentDescription = "Accès rapide et thèmes"
                        )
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
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().testTag("options_summary_header")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Palette,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${selectedTheme.label} (${if (selectedTheme.isDark) "Sombre" else "Clair"})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${UaoThemeId.entries.size} thèmes · application instantanée · ${if (hasPendingChanges) "modifications non enregistrées" else "tout est à jour"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                val nextTheme = if (selectedTheme.isDark) UaoThemeId.LIGHT_STUDIO else UaoThemeId.DARK_STUDIO
                                selectedTheme = nextTheme
                                onSelectThemeId(nextTheme)
                            },
                            modifier = Modifier.size(48.dp).testTag("options_header_light_dark_toggle")
                        ) {
                            Icon(
                                imageVector = if (selectedTheme.isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = if (selectedTheme.isDark) "Passer en thème clair" else "Passer en thème sombre",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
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
                    placeholder = { Text("Rechercher un réglage (IA, LLM, SAF, Profils, Export, RAM…)…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(OptionsSection.entries, key = { it.name }) { section ->
                        FilterChip(
                            selected = selectedSection == section,
                            onClick = { selectedSection = section },
                            label = { Text(section.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("options_section_${section.name.lowercase()}")
                        )
                    }
                }
            }

            // 1. Themes, UI Experience & Floating Controls
            if (matches(OptionsSection.INTERFACE, "theme themes couleur apparence sombre clair palette monochrome flottant menu lecteur densite badges experience normal simple expert icones animees texte taille police accessibilite zoom")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_theme_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Thèmes, Interface & Contrôles Flottants",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            com.example.ui.components.ThemeSwatchPicker(
                                selectedTheme = selectedTheme,
                                onSelectTheme = { tid ->
                                    selectedTheme = tid
                                    onSelectThemeId(tid)
                                }
                            )
                            Text(
                                "Les thèmes s'appliquent et s'enregistrent immédiatement.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = selectedTheme.isMonochrome,
                                    onClick = toggleQuickMonochrome,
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
                            OptionsSwitchRow(
                                label = "Mode Éco Énergie & Basse RAM (réduit animations & charge IA)",
                                checked = prefs.ecoPowerMode,
                                onCheckedChange = onSetEcoPowerMode,
                                testTag = "options_switch_eco_power"
                            )
                            val fontScalePresets = remember {
                                listOf(
                                    0.85f to "Compact",
                                    1.00f to "Normal",
                                    1.15f to "Confort",
                                    1.30f to "Grand"
                                )
                            }
                            Text(
                                "Taille du texte & Accessibilité (${(prefs.uiFontScale * 100).toInt()} %)",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.semantics { heading() }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                fontScalePresets.forEach { (scale, label) ->
                                    val isSelected = kotlin.math.abs(prefs.uiFontScale - scale) < 0.04f
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { onSetUiFontScale(scale) },
                                        label = {
                                            Text(
                                                label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .semantics {
                                                stateDescription = if (isSelected) "Taille $label sélectionnée" else "Taille $label"
                                            }
                                            .testTag("options_font_scale_${label.lowercase(Locale.ROOT)}")
                                    )
                                }
                            }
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
            if (matches(OptionsSection.AI, "ia llm privatelms privatelm api endpoint auto discovery gguf tflite offline hors ligne modeles intelligence keystore vault stats")) {
                item {
                    val configuredKeysCount = remember(aiGlobalCfg) {
                        val providerKeys = AIProviderManager.listProviders(context).count { AIProviderManager.hasApiKey(context, it) }
                        val extraKeys = listOf(AIProviderManager.ACOUSTID_SECRET_SLOT, AIProviderManager.WATERMARK_SECRET_SLOT)
                            .count { SecureKeyVault.hasSecret(context, it) }
                        providerKeys + extraKeys
                    }
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_smart_intelligence_center")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Centre IA, API Perso, PrivateLM & Centre LLM",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                "Appareil : ${hwProfile.totalRamMb} Mo RAM (${hwProfile.ramTier.label}) · ${hwProfile.availableRamMb} Mo libres · ${hwProfile.cpuCores} cœurs · ${hwProfile.primaryAbi}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text("Profils rapides IA :", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = aiGlobalCfg.strictOfflineMode,
                                    onClick = {
                                        val updated = aiGlobalCfg.copy(strictOfflineMode = true, useLoadedLocalGgufFirst = true)
                                        AIProviderManager.setGlobalConfig(context, updated)
                                        aiGlobalCfg = updated
                                    },
                                    label = { Text("Hors-ligne", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_ai_preset_offline")
                                )
                                FilterChip(
                                    selected = !aiGlobalCfg.strictOfflineMode && aiGlobalCfg.useLoadedLocalGgufFirst,
                                    onClick = {
                                        val updated = aiGlobalCfg.copy(strictOfflineMode = false, useLoadedLocalGgufFirst = true)
                                        AIProviderManager.setGlobalConfig(context, updated)
                                        aiGlobalCfg = updated
                                    },
                                    label = { Text("GGUF d'abord", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_ai_preset_gguf")
                                )
                                FilterChip(
                                    selected = !aiGlobalCfg.strictOfflineMode && !aiGlobalCfg.useLoadedLocalGgufFirst,
                                    onClick = {
                                        val updated = aiGlobalCfg.copy(strictOfflineMode = false, useLoadedLocalGgufFirst = false)
                                        AIProviderManager.setGlobalConfig(context, updated)
                                        aiGlobalCfg = updated
                                    },
                                    label = { Text("API hybride", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_ai_preset_hybrid")
                                )
                            }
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
                                    Text(
                                        "Coffre Keystore AES-256-GCM : $configuredKeysCount clé(s) · Requêtes IA : ${aiUsage.requestCount} (${aiUsage.outputChars} car. générés)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onOpenModelManager,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_open_model_manager")
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Modèles GGUF", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        AiUsageTracker.reset(context)
                                        aiUsage = AiUsageTracker.snapshot(context)
                                        onMessage("Compteurs d'usage IA réinitialisés.")
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_reset_ai_stats")
                                ) {
                                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Reset stats IA", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Audio, Mastering & Default Export
            if (matches(OptionsSection.AUDIO, "audio lufs mastering ceiling true peak mono maker export wav flac mp3 aac opus dither sample rate bit depth")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_audio_mastering_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Audio, Mastering V9 & Export par défaut",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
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
            if (matches(OptionsSection.PLAYER, "bibliotheque lecteur player volume vitesse speed cover liste details auto play suivant bouton flottant overlay reprise")) {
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Volume lecteur : ${(playerVolume * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                                TextButton(
                                    onClick = { playerVolume = if (playerVolume > 0.05f) 0f else 1f },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("options_toggle_mute")
                                ) {
                                    Text(if (playerVolume > 0.05f) "Muet" else "Rétablir 100%")
                                }
                            }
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
                            val resumeInfo = if (prefs.lastTrackId > 0L) {
                                "Reprise mémorisée : piste #${prefs.lastTrackId} à ${formatDuration(prefs.lastPositionMs.toLong())}"
                            } else {
                                "Aucune lecture interrompue mémorisée"
                            }
                            Text(
                                "$resumeInfo · Bouton flottant (${(prefs.floatingButtonX * 100).toInt()} %, ${(prefs.floatingButtonY * 100).toInt()} %)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onResetFloatingButtonPosition,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("options_reset_floating_pos")
                            ) {
                                Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Réinitialiser la position du bouton flottant")
                            }
                        }
                    }
                }
            }

            // 5. Performance, DSP Chunks, RAM & Storage
            if (matches(OptionsSection.STORAGE, "performance dsp ram chunk worker threads cache temp dossiers saf sante stockage 16 bit")) {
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
                            val effectiveDsp = HardwareAdaptationEngine.resolveEffectiveConfig(
                                profile = hwProfile,
                                performanceMode = selectedPerf,
                                dspProfile = selectedDspProfile,
                                manualChunkFrames = manualChunkFrames,
                                manualParallelWorkers = manualParallelWorkers,
                                manualMaxRamMb = manualMaxRamMb,
                                unloadIdleModels = unloadIdleModels,
                                lowRamMode = prefs.lowRamMode
                            )
                            Text(
                                stringResource(R.string.perf_profile_heading),
                                style = MaterialTheme.typography.labelMedium
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(DspPerformanceProfile.entries, key = { it.id }) { dspProf ->
                                    val profLabel = when (dspProf) {
                                        DspPerformanceProfile.FAST -> stringResource(R.string.perf_profile_fast)
                                        DspPerformanceProfile.BALANCED -> stringResource(R.string.perf_profile_balanced)
                                        DspPerformanceProfile.QUALITY -> stringResource(R.string.perf_profile_quality)
                                        DspPerformanceProfile.CUSTOM -> stringResource(R.string.perf_profile_custom)
                                    }
                                    FilterChip(
                                        selected = selectedDspProfile == dspProf,
                                        onClick = { selectedDspProfile = dspProf },
                                        label = { Text(profLabel, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("options_dsp_profile_${dspProf.id.lowercase()}")
                                    )
                                }
                            }
                            Text(
                                "${effectiveDsp.chunkFrames} frames/bloc · ${effectiveDsp.parallelWorkers} worker(s) · RAM ${hwProfile.totalRamMb} Mo (${hwProfile.ramTier.label})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                            Text("Taille de blocs DSP manuelle : ${if (manualChunkFrames == 0) "Auto (${effectiveDsp.chunkFrames})" else "$manualChunkFrames frames"}", style = MaterialTheme.typography.bodySmall)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(listOf(0, 512, 1024, 2048, 4096), key = { it }) { sz ->
                                    FilterChip(
                                        selected = manualChunkFrames == sz,
                                        onClick = {
                                            manualChunkFrames = sz
                                            if (sz > 0) selectedDspProfile = DspPerformanceProfile.CUSTOM
                                        },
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
                        }
                    }
                }
                item {
                    OptionsWatchedFoldersAndStorageCard(
                        storageUsage = storageUsage,
                        playbackCompatCacheBytes = playbackCompatCacheBytes,
                        watchedFolders = watchedFolders,
                        onAddSafFolder = { folderPicker.launch(null) },
                        onRescanWatchedFolder = onRescanWatchedFolder,
                        onRemoveWatchedFolder = onRemoveWatchedFolder,
                        onClearTemp = onClearTemp,
                        onClearPlaybackCompatCache = {
                            onClearPlaybackCompatCache()
                            playbackCompatCacheBytes = 0L
                        },
                        onRunHealthScan = onRunHealthScan
                    )
                }
            }

            // 6. Studio Identity & Artist Profiles
            if (matches(OptionsSection.PROFILES, "studio identite droits copyright pays langue profil artiste quick tag")) {
                item {
                    OptionsStudioIdentityCard(
                        prefs = prefs,
                        onSaveSetupConfig = onSaveSetupConfig
                    )
                }
                item {
                    OptionsArtistProfilesCard(
                        artistProfiles = artistProfiles,
                        onSaveArtistProfile = onSaveArtistProfile,
                        onDuplicateArtistProfile = onDuplicateArtistProfile,
                        onSetDefaultArtistProfile = onSetDefaultArtistProfile,
                        onDeleteArtistProfile = onDeleteArtistProfile
                    )
                }
                item {
                    OptionsMaintenanceAndPortableCard(
                        onExportPortableProfile = onExportPortableProfile,
                        onImportPortableProfile = onImportPortableProfile,
                        onReplayOnboarding = onReplayOnboarding,
                        onMessage = onMessage
                    )
                }
            }

            if (matches(OptionsSection.PROFILES, "a propos wiki rapports actions rapides aide mfth mahmoud zuine")) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().testTag("options_studio_links_card")) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Aide, Rapports & À propos de moi",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                "Accédez au Wiki des 26 modules, au profil créateur MFTH Studio (Mahmoud Zuine) et à vos rapports d'opérations.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onOpenAboutMe,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_open_about_me")
                                ) {
                                    Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("À propos de moi", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onOpenHelpAbout,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("options_open_help_about")
                                ) {
                                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Wiki modules", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenReports,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("options_open_reports")
                            ) {
                                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Historique & Rapports", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            item {
                if (hasPendingChanges) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("options_unsaved_banner")
                    ) {
                        Text(
                            "Modifications locales en attente — appuyez sur Enregistrer pour appliquer.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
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
                            onSetDspPerformanceProfile(selectedDspProfile)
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
                            onMessage("Réglages UAO enregistrés.")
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

