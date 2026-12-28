package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.models.MiniPlayerStyle
import com.example.core.models.ModuleType
import com.example.core.models.PlayerPresentationMode
import com.example.core.playback.FloatingOverlayService
import com.example.ui.UaoViewModel
import com.example.ui.components.ActiveJobOverlayBanner
import com.example.ui.components.FirstLaunchOnboardingDialog
import com.example.ui.components.FloatingSmartMenu
import com.example.ui.components.MfthSplashOverlay
import com.example.ui.components.ProcessingPlanDialog
import com.example.ui.components.SmartFloatingPlayerButton
import com.example.ui.components.UaoFullscreenPlayer
import com.example.ui.components.UaoUnifiedPlayer
import com.example.ui.screens.*
import com.example.ui.theme.UaoSystemTheme
import com.example.ui.theme.UaoThemeId
import kotlinx.coroutines.flow.first

private enum class TopTab(val labelRes: Int, val icon: ImageVector) {
    DASHBOARD(R.string.nav_dashboard, Icons.Default.Dashboard),
    LIBRARY(R.string.nav_library, Icons.Default.LibraryMusic),
    MODULES(R.string.nav_tools, Icons.Default.GridView),
    REPORTS(R.string.nav_reports, Icons.Default.History),
    SETTINGS(R.string.nav_settings, Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    private var launchTargetState = mutableStateOf<com.example.core.system.UaoLaunchTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        launchTargetState.value = com.example.core.system.UaoLaunchRouter.resolveTarget(intent)
        val app = application as UaoApplication
        setContent {
            val viewModel: UaoViewModel = viewModel(
                factory = UaoViewModel.Factory(app.repository, app.settingsStore, app.audioPlayer)
            )
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val prefsReady by produceState(initialValue = false, key1 = app) {
                app.settingsStore.preferencesFlow.first()
                value = true
            }
            val expMode = com.example.data.prefs.UiExperienceMode.fromId(prefs.uiExperienceMode)
            val activeTheme = com.example.ui.theme.UaoThemeId.fromId(prefs.themeId, prefs.darkTheme)
            val baseDensity = LocalDensity.current
            val scaledDensity = remember(baseDensity, prefs.uiFontScale) {
                Density(
                    density = baseDensity.density,
                    fontScale = baseDensity.fontScale * prefs.uiFontScale.coerceIn(0.85f, 1.35f)
                )
            }
            UaoSystemTheme(
                darkTheme = prefs.darkTheme,
                themeId = activeTheme
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalDensity provides scaledDensity,
                    com.example.ui.theme.LocalExperienceMode provides expMode,
                    com.example.ui.components.LocalAnimatedIconsEnabled provides (prefs.animatedIconsEnabled && !prefs.ecoPowerMode),
                    com.example.ui.components.LocalVariedIconColors provides prefs.variedIconColors,
                    com.example.ui.components.LocalActiveThemeId provides activeTheme
                ) {
                    UaoSystemApp(
                        viewModel = viewModel,
                        darkTheme = prefs.darkTheme,
                        prefsReady = prefsReady,
                        pendingLaunchTarget = launchTargetState.value,
                        onLaunchTargetConsumed = { launchTargetState.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        com.example.core.system.UaoLaunchRouter.resolveTarget(intent)?.let { target ->
            launchTargetState.value = target
        }
    }
}

@Composable
fun UaoSystemApp(
    viewModel: UaoViewModel,
    darkTheme: Boolean,
    prefsReady: Boolean = true,
    pendingLaunchTarget: com.example.core.system.UaoLaunchTarget? = null,
    onLaunchTargetConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val aiState by viewModel.aiState.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val reports by viewModel.reports.collectAsStateWithLifecycle()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val watchedFolders by viewModel.watchedFolders.collectAsStateWithLifecycle()
    val artistProfiles by viewModel.artistProfiles.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val unifiedPlayerState by viewModel.unifiedPlayerState.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(TopTab.DASHBOARD) }
    var activeModule by remember { mutableStateOf<ModuleType?>(null) }
    var creativeInitialTab by remember { mutableIntStateOf(3) }
    var modelManagerInitialTab by remember { mutableIntStateOf(0) }
    var showAutopilot by remember { mutableStateOf(false) }
    var showFullscreenPlayer by remember { mutableStateOf(false) }
    var miniPlayerHidden by remember { mutableStateOf(false) }
    var showQuickAccessPopup by remember { mutableStateOf(false) }
    var showAiLauncherPopup by remember { mutableStateOf(false) }
    var showSmartPopup by remember { mutableStateOf(false) }
    var splashDone by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var onboardingDismissed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var forceShowOnboarding by remember { mutableStateOf(false) }

    // Deep-link routing from App Shortcuts, Quick Settings Tile & Home Screen Widget
    LaunchedEffect(pendingLaunchTarget, tracks.size) {
        val target = pendingLaunchTarget ?: return@LaunchedEffect
        splashDone = true
        when (target) {
            com.example.core.system.UaoLaunchTarget.PLAYER -> {
                showAutopilot = false
                activeModule = null
                miniPlayerHidden = false
                if (unifiedPlayerState.activeTrack != null || tracks.isNotEmpty()) {
                    showFullscreenPlayer = true
                } else {
                    currentTab = TopTab.LIBRARY
                }
            }
            com.example.core.system.UaoLaunchTarget.AUTOPILOT -> {
                viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                activeModule = null
                showFullscreenPlayer = false
                showAutopilot = true
            }
            com.example.core.system.UaoLaunchTarget.LIVE_CONSOLE -> {
                viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                showAutopilot = false
                showFullscreenPlayer = false
                activeModule = ModuleType.LIVE_CONSOLE
            }
            com.example.core.system.UaoLaunchTarget.QUICK_ACTIONS -> {
                viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                showAutopilot = false
                showFullscreenPlayer = false
                activeModule = ModuleType.QUICK_ACTIONS
            }
            com.example.core.system.UaoLaunchTarget.LIBRARY -> {
                showAutopilot = false
                activeModule = null
                showFullscreenPlayer = false
                currentTab = TopTab.LIBRARY
            }
            com.example.core.system.UaoLaunchTarget.PRESETS -> {
                viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                showAutopilot = false
                showFullscreenPlayer = false
                activeModule = ModuleType.PRESETS
            }
        }
        onLaunchTargetConsumed()
    }

    // Keep optional system overlay service synced strictly with explicit opt-in preference and OS permission
    LaunchedEffect(prefs.floatingOverlayEnabled) {
        if (prefs.floatingOverlayEnabled && FloatingOverlayService.canDrawOverlays(context)) {
            FloatingOverlayService.start(context)
        } else {
            FloatingOverlayService.stop(context)
        }
    }
    // Automatically un-hide when user actively starts a new track
    LaunchedEffect(unifiedPlayerState.activeTrack?.id, unifiedPlayerState.isPlaying) {
        if (unifiedPlayerState.isPlaying && miniPlayerHidden) {
            miniPlayerHidden = false
        }
    }
    val activeThemeId = UaoThemeId.fromId(prefs.themeId, prefs.darkTheme)
    val experienceTier = com.example.data.prefs.AppExperienceTier.fromId(prefs.appExperienceTier)
    val workspaceMode = when {
        showAutopilot || activeModule != null -> com.example.core.models.AppWorkspaceMode.STUDIO_EDITING
        currentTab == TopTab.DASHBOARD || currentTab == TopTab.LIBRARY -> com.example.core.models.AppWorkspaceMode.LISTEN_LIBRARY
        else -> com.example.core.models.AppWorkspaceMode.STUDIO_EDITING
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage, uiState.errorMessage) {
        val msg = uiState.errorMessage ?: uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeMessage()
        }
    }

    // Back handling for fullscreen player, Autopilot & secondary module screens
    BackHandler(enabled = showFullscreenPlayer || showAutopilot || activeModule != null) {
        when {
            showFullscreenPlayer -> showFullscreenPlayer = false
            showAutopilot -> showAutopilot = false
            else -> activeModule = null
        }
    }

    val activeTrack = unifiedPlayerState.activeTrack
        ?: tracks.firstOrNull { it.id == uiState.selectedTrackId }
        ?: tracks.firstOrNull()
    val effectiveMiniStyle = MiniPlayerStyle.fromId(prefs.miniPlayerStyle)
    val inStudioScreen = showAutopilot || activeModule != null || currentTab == TopTab.MODULES
    val showSmartFloatingButton = !showFullscreenPlayer &&
        !miniPlayerHidden &&
        unifiedPlayerState.hasActiveTrack &&
        (effectiveMiniStyle == MiniPlayerStyle.BUTTON ||
            (effectiveMiniStyle == MiniPlayerStyle.AUTO && inStudioScreen))
    val showMiniBar = !showFullscreenPlayer &&
        !miniPlayerHidden &&
        !showSmartFloatingButton

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail && (experienceTier == com.example.data.prefs.AppExperienceTier.EXPERT || activeModule != null || showAutopilot)) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        TopTab.entries.forEach { tab ->
                            val selected = !showAutopilot && activeModule == null && currentTab == tab
                            val label = stringResource(tab.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    showAutopilot = false
                                    activeModule = null
                                    currentTab = tab
                                    if (tab == TopTab.SETTINGS) viewModel.refreshStorageUsage()
                                },
                                icon = { Icon(tab.icon, contentDescription = label) },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail && (experienceTier == com.example.data.prefs.AppExperienceTier.EXPERT || activeModule != null || showAutopilot)) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        TopTab.entries.forEach { tab ->
                            val selected = !showAutopilot && activeModule == null && currentTab == tab
                            val label = stringResource(tab.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    showAutopilot = false
                                    activeModule = null
                                    currentTab = tab
                                    if (tab == TopTab.SETTINGS) viewModel.refreshStorageUsage()
                                },
                                icon = { Icon(tab.icon, contentDescription = label) },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // Top Experience Tier Switcher (icon-only): Mode Simple (IA) vs Mode Expert (Studio)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val simpleSelected = experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE
                                    FilledIconToggleButton(
                                        checked = simpleSelected,
                                        onCheckedChange = {
                                            showAutopilot = false
                                            activeModule = null
                                            viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.SIMPLE)
                                        },
                                        colors = IconButtonDefaults.filledIconToggleButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier
                                            .size(48.dp)
                                            .semantics { stateDescription = if (simpleSelected) "Sélectionné" else "Non sélectionné" }
                                            .testTag("experience_tier_simple")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = "Mode Simple · IA",
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    val expertSelected = experienceTier == com.example.data.prefs.AppExperienceTier.EXPERT
                                    FilledIconToggleButton(
                                        checked = expertSelected,
                                        onCheckedChange = {
                                            viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                        },
                                        colors = IconButtonDefaults.filledIconToggleButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier
                                            .size(48.dp)
                                            .semantics { stateDescription = if (expertSelected) "Sélectionné" else "Non sélectionné" }
                                            .testTag("experience_tier_expert")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Tune,
                                            contentDescription = "Mode Expert · Studio",
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { showSmartPopup = true },
                                    modifier = Modifier.size(48.dp).testTag("top_smart_popup_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = "Popup intelligent et confort audio",
                                        tint = if (playback.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showQuickAccessPopup = true },
                                    modifier = Modifier.size(48.dp).testTag("top_quick_access_button")
                                ) {
                                    com.example.ui.components.AnimatedBoltIcon(
                                        tint = MaterialTheme.colorScheme.primary,
                                        size = 20.dp,
                                        contentDescription = "Accès rapide et thèmes"
                                    )
                                }
                                IconButton(
                                    onClick = { showAiLauncherPopup = true },
                                    modifier = Modifier.size(48.dp).testTag("top_ai_launcher_button")
                                ) {
                                    com.example.ui.components.AnimatedAiSparkleIcon(
                                        tint = MaterialTheme.colorScheme.primary,
                                        size = 20.dp,
                                        contentDescription = "Lanceur IA UAO"
                                    )
                                }
                            }
                        }
                    }

                    // Two Main Modes switcher in Mode Expert (preserves active track, playback & project state)
                    if (experienceTier == com.example.data.prefs.AppExperienceTier.EXPERT) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = workspaceMode == com.example.core.models.AppWorkspaceMode.LISTEN_LIBRARY,
                                    onClick = {
                                        showAutopilot = false
                                        activeModule = null
                                        if (currentTab != TopTab.DASHBOARD && currentTab != TopTab.LIBRARY) {
                                            currentTab = TopTab.LIBRARY
                                        }
                                    },
                                    label = { Text(stringResource(R.string.mode_listen_library), maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("workspace_mode_a")
                                )
                                FilterChip(
                                    selected = workspaceMode == com.example.core.models.AppWorkspaceMode.STUDIO_EDITING,
                                    onClick = {
                                        showAutopilot = false
                                        activeModule = null
                                        if (currentTab == TopTab.DASHBOARD || currentTab == TopTab.LIBRARY) {
                                            currentTab = TopTab.MODULES
                                        }
                                    },
                                    label = { Text(stringResource(R.string.mode_studio_editing), maxLines = 1) },
                                    modifier = Modifier.weight(1f).testTag("workspace_mode_b")
                                )
                            }
                        }
                    }

                    ActiveJobOverlayBanner(
                        job = uiState.activeJob,
                        onCancel = viewModel::cancelActiveJob
                    )

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val openModule: (ModuleType) -> Unit = { mod ->
                            when (mod) {
                                ModuleType.REPORTS -> { activeModule = null; currentTab = TopTab.REPORTS }
                                ModuleType.AI_CREATIVE -> { creativeInitialTab = 3; activeModule = mod }
                                ModuleType.MODEL_MANAGER -> { modelManagerInitialTab = 0; activeModule = mod }
                                else -> activeModule = mod
                            }
                        }
                        val openAiCenter: () -> Unit = {
                            showAutopilot = false
                            creativeInitialTab = 4
                            activeModule = ModuleType.AI_CREATIVE
                        }
                        val openLlmCenter: () -> Unit = {
                            showAutopilot = false
                            modelManagerInitialTab = 1
                            activeModule = ModuleType.MODEL_MANAGER
                        }
                        val openOptionsScreen: () -> Unit = {
                            showAutopilot = false
                            activeModule = null
                            currentTab = TopTab.SETTINGS
                            viewModel.refreshStorageUsage()
                        }

                        val currentModule = activeModule
                        if (showAutopilot) {
                            AutopilotAndDinScreen(
                                activeTrack = activeTrack,
                                prefs = uiState.autopilotPrefs,
                                steps = uiState.autopilotSteps,
                                isRunning = uiState.activeJob.running,
                                resumableCheckpoint = uiState.resumableCheckpoint,
                                latestResult = uiState.latestDinResult,
                                companionHistory = uiState.companionHistory,
                                availability = uiState.engineAvailability,
                                storage = viewModel.repository.storage,
                                onUpdatePrefs = viewModel::updateAutopilotPrefs,
                                onRunAutopilot = { t -> viewModel.runAutopilot(t) },
                                onPauseAutopilot = viewModel::pauseAutopilot,
                                onCancelAutopilot = viewModel::cancelAutopilot,
                                onResumeAutopilot = viewModel::resumeAutopilot,
                                onAskCompanion = viewModel::askCompanion,
                                onApplyCompanionCommand = { cmd ->
                                    viewModel.applyCompanionCommand(cmd) {
                                        showAutopilot = false
                                        activeModule = ModuleType.COMPARE
                                    }
                                },
                                onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                onChangeTrack = { showAutopilot = false; currentTab = TopTab.LIBRARY },
                                onBack = { showAutopilot = false },
                                thermalSnapshot = uiState.thermalSnapshot,
                                backgroundWorkStatus = uiState.backgroundWorkStatus,
                                backgroundWorkRunning = uiState.backgroundWorkRunning,
                                onRunBackgroundAutopilot = { t -> viewModel.scheduleBackgroundAutopilot(context, t) },
                                onCancelBackgroundAutopilot = { viewModel.cancelBackgroundAutopilot(context) },
                                dinControlMode = uiState.dinControlMode,
                                dinCommandText = uiState.dinCommandText,
                                dinEnableMultiAi = uiState.dinEnableMultiAi,
                                dinEnableExternalLookup = uiState.dinEnableExternalLookup,
                                dinEnableWatermark = uiState.dinEnableWatermark,
                                dinEnableStemsAudit = uiState.dinEnableStemsAudit,
                                resumableV7Checkpoint = uiState.resumableV7Checkpoint,
                                dinV7Result = uiState.dinWorkflowResult,
                                comprehensiveAuditReport = uiState.comprehensiveAuditReport,
                                comprehensiveAuditBundle = uiState.comprehensiveAuditBundle,
                                onSelectDinV7Mode = viewModel::setDinV7Mode,
                                onUpdateDinV7Options = viewModel::updateDinV7Options,
                                onRunDinV7 = { t -> viewModel.runDinV7Command(t) },
                                onApproveDinV7Assisted = viewModel::approveAndResumeDinV7,
                                latestAnalysis = uiState.latestAnalysis,
                                onApplyLeaWorkflow = { plan ->
                                    viewModel.applyLeaWorkflow(plan) { target ->
                                        showAutopilot = false
                                        activeModule = target
                                    }
                                }
                            )
                        } else if (currentModule != null) {
                            when (currentModule) {
                                ModuleType.ANALYZE -> AnalyzeScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.ANALYZE, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onRunAnalyze = { viewModel.analyzeSelected(activeTrack) },
                                    onPlay = { activeTrack?.let { viewModel.playFile(it.filePath, it.displayName, "A") } },
                                    onOpenNextModule = openModule,
                                    playback = playback,
                                    storage = viewModel.repository.storage,
                                    onMessage = viewModel::showMessage,
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.ANALYZE, activeTrack) },
                                    onUpdateActionParam = viewModel::updateRecommendedActionParam,
                                    onPreviewAction = viewModel::previewRecommendedAction,
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, true) },
                                    onApplyAllActions = viewModel::applyAllRecommendedActions,
                                    canUndoAiAction = uiState.canUndoAiAction,
                                    onUndoAiAction = viewModel::undoLastAiAction,
                                    onSuggestCleanSetup = { goal -> viewModel.suggestAiCleanSetup(goal, ModuleType.ANALYZE.id) },
                                    onApplyCleanSuggestion = viewModel::applyAiSuggestedClean,
                                    onSuggestMasterSetup = viewModel::suggestAiMasterSetup,
                                    onApplyMasterSuggestion = viewModel::applyAiSuggestedMaster
                                )
                                ModuleType.CLEANING -> CleanScreen(
                                    track = activeTrack,
                                    params = uiState.cleanParams,
                                    outcome = uiState.latestOutcome,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.CLEANING, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onParamsChange = viewModel::updateCleanParams,
                                    onPreviewAndRun = { t ->
                                        viewModel.requestConfirmationPlan(viewModel.planCleaning(t)) {
                                            viewModel.runCleaning(t)
                                        }
                                    },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.CLEANING, activeTrack) },
                                    onUpdateActionParam = viewModel::updateRecommendedActionParam,
                                    onPreviewAction = viewModel::previewRecommendedAction,
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, true) },
                                    onApplyAllActions = viewModel::applyAllRecommendedActions,
                                    canUndoAiAction = uiState.canUndoAiAction,
                                    onUndoAiAction = viewModel::undoLastAiAction,
                                    analysis = uiState.latestAnalysis,
                                    onRunAnalyze = { viewModel.analyzeSelected(activeTrack) },
                                    onSuggestCleanSetup = { goal -> viewModel.suggestAiCleanSetup(goal, ModuleType.CLEANING.id) },
                                    onApplyCleanSuggestion = viewModel::applyAiSuggestedClean,
                                    onApplyCleanProfile = viewModel::applyCleaningProfilePreset,
                                    onOpenNextModule = openModule
                                )
                                ModuleType.MASTER -> MasterScreen(
                                    track = activeTrack,
                                    allTracks = tracks,
                                    params = uiState.masterParams,
                                    outcome = uiState.latestOutcome,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.MASTER, q) },
                                    onSuggestAiMaster = viewModel::suggestAiMasterSetup,
                                    onApplyAiMaster = viewModel::applyAiSuggestedMaster,
                                    onClearAi = viewModel::clearAiState,
                                    onSelectPlatform = viewModel::applyPlatformTarget,
                                    onSelectMatchRef = viewModel::loadMasterMatchReference,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onParamsChange = viewModel::updateMasterParams,
                                    onPreviewAndRun = { t ->
                                        viewModel.requestConfirmationPlan(viewModel.planMastering(t)) {
                                            viewModel.runMastering(t)
                                        }
                                    },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.MASTER, activeTrack) },
                                    onUpdateActionParam = viewModel::updateRecommendedActionParam,
                                    onPreviewAction = viewModel::previewRecommendedAction,
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, true) },
                                    onApplyAllActions = viewModel::applyAllRecommendedActions,
                                    canUndoAiAction = uiState.canUndoAiAction,
                                    onUndoAiAction = viewModel::undoLastAiAction
                                )
                                ModuleType.ENHANCE -> EnhanceScreen(
                                    track = activeTrack,
                                    params = uiState.enhanceParams,
                                    outcome = uiState.latestOutcome,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.ENHANCE, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onApplyProfile = viewModel::applyEnhanceProfile,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onParamsChange = viewModel::updateEnhanceParams,
                                    onPreviewAndRun = { t ->
                                        viewModel.requestConfirmationPlan(viewModel.planEnhance(t)) {
                                            viewModel.runEnhance(t)
                                        }
                                    },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.ENHANCE, activeTrack) },
                                    onUpdateActionParam = viewModel::updateRecommendedActionParam,
                                    onPreviewAction = viewModel::previewRecommendedAction,
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, true) },
                                    onApplyAllActions = viewModel::applyAllRecommendedActions,
                                    canUndoAiAction = uiState.canUndoAiAction,
                                    onUndoAiAction = viewModel::undoLastAiAction
                                )
                                ModuleType.COMPARE -> CompareScreen(
                                    tracks = tracks,
                                    selectedAId = uiState.compareTrackAId,
                                    selectedBId = uiState.compareTrackBId,
                                    selectedCId = uiState.compareTrackCId,
                                    loudnessMatch = uiState.loudnessMatchAb,
                                    result = uiState.compareResult,
                                    activePlaybackSlot = playback.activeSlot,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.COMPARE, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onSelectA = viewModel::setCompareA,
                                    onSelectB = viewModel::setCompareB,
                                    onSelectC = viewModel::setCompareC,
                                    onToggleLoudnessMatch = viewModel::toggleLoudnessMatchAb,
                                    onRunCompare = viewModel::runCompare,
                                    onSwitchSlot = viewModel::switchCompareSlot,
                                    onBack = { activeModule = null },
                                    playback = playback,
                                    onSeek = viewModel::seekPlayback,
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.COMPARE, activeTrack) }
                                )
                                ModuleType.METADATA -> MetadataScreen(
                                    track = activeTrack,
                                    draft = uiState.metadataDraft,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.METADATA, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onDraftChange = viewModel::updateMetadataDraft,
                                    onSaveCopy = viewModel::saveMetadataCopy,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.METADATA, activeTrack) },
                                    externalMergePlan = uiState.latestExternalMergePlan,
                                    externalLookupDiagnostic = uiState.externalLookupDiagnostic,
                                    onLookupExternalMetadata = viewModel::lookupExternalMetadataV7,
                                    onApplySafeMergedTagsV7 = viewModel::applySafeMergedTagsV7
                                )
                                ModuleType.FINGERPRINT -> FingerprintScreen(
                                    track = activeTrack,
                                    allTracks = tracks,
                                    result = uiState.latestFingerprint,
                                    reportFilePath = uiState.latestFingerprintFile,
                                    storage = viewModel.repository.storage,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.FINGERPRINT, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onRunFingerprint = viewModel::runFingerprint,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.FINGERPRINT, activeTrack) }
                                )
                                ModuleType.WATERMARK -> WatermarkScreen(
                                    track = activeTrack,
                                    strength = uiState.watermarkStrength,
                                    result = uiState.latestWatermark,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.WATERMARK, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onStrengthChange = viewModel::updateWatermarkStrength,
                                    onEmbed = viewModel::runWatermarkEmbed,
                                    onDetect = viewModel::runWatermarkDetect,
                                    onEmbedLayer = viewModel::runWatermarkEmbedLayer,
                                    onDetectLayer = viewModel::runWatermarkDetectLayer,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.WATERMARK, activeTrack) },
                                    watermarkOutcomeV7 = uiState.latestWatermarkOutcome,
                                    onEmbedVerifyWatermarkV7 = viewModel::embedAndVerifyWatermarkV7
                                )
                                ModuleType.EXPORT -> ExportScreen(
                                    track = activeTrack,
                                    params = uiState.exportParams,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.EXPORT, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onParamsChange = viewModel::updateExportParams,
                                    onRunExport = viewModel::runExport,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    contextualAutoSuggestion = uiState.contextualAutoBanner,
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.EXPORT, activeTrack) }
                                )
                                ModuleType.PRESETS -> PresetsScreen(
                                    presets = presets,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.PRESETS, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onApplyPreset = viewModel::applyPreset,
                                    onSaveCurrentMasterPreset = viewModel::saveCurrentMasterAsPreset,
                                    onDeletePreset = viewModel::deletePreset,
                                    onImportUri = { uri -> viewModel.importPresetsFromUri(context, uri) },
                                    onExportUri = { uri -> viewModel.exportPresetsToUri(context, uri) },
                                    onBack = { activeModule = null },
                                    currentMasterParams = uiState.masterParams,
                                    currentCleanParams = uiState.cleanParams,
                                    currentExportParams = uiState.exportParams,
                                    onDuplicatePreset = viewModel::duplicatePreset
                                )
                                ModuleType.BATCH -> BatchScreen(
                                    activeTrack = activeTrack,
                                    pipelineConfig = uiState.pipelineConfig,
                                    queue = uiState.batchQueue,
                                    selectedModule = uiState.batchModule,
                                    isRunning = uiState.activeJob.running,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.BATCH, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onPipelineConfigChange = viewModel::updatePipelineConfig,
                                    onRunPipeline = viewModel::runPipeline,
                                    onSelectModule = viewModel::setBatchModule,
                                    onLoadSelection = viewModel::buildBatchQueueFromSelection,
                                    onRunBatch = viewModel::runBatchQueue,
                                    onCancel = viewModel::cancelActiveJob,
                                    onBack = { activeModule = null },
                                    albumAutoPlan = uiState.albumAutoPlan,
                                    onRunAlbumAuto = viewModel::runAlbumBatchAuto
                                )
                                ModuleType.AUDIO_EDITOR -> AudioEditorScreen(
                                    track = activeTrack,
                                    allTracks = tracks,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onIndexOutputFile = viewModel::indexOutputFile,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.AUDIO_EDITOR, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onMessage = viewModel::showMessage
                                )
                                ModuleType.VOCAL_STUDIO -> VocalStudioScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onIndexOutputFile = viewModel::indexOutputFile,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.VOCAL_STUDIO, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onMessage = viewModel::showMessage
                                )
                                ModuleType.SAMPLE_STUDIO -> SampleStudioScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onIndexOutputFile = viewModel::indexOutputFile,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.SAMPLE_STUDIO, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onMessage = viewModel::showMessage
                                )
                                ModuleType.FX_RACK -> FxRackScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    onOpenModule = openModule,
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.FX_RACK, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onBack = { activeModule = null }
                                )
                                ModuleType.AI_CREATIVE -> CreativeAiStudioScreen(
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onMessage = viewModel::showMessage,
                                    activeTrack = activeTrack,
                                    latestAnalysis = uiState.latestAnalysis,
                                    onApplyLeaWorkflow = { plan ->
                                        viewModel.applyLeaWorkflow(plan) { target ->
                                            activeModule = target
                                        }
                                    },
                                    initialTab = creativeInitialTab,
                                    onOpenLlmCenter = openLlmCenter
                                )
                                ModuleType.MODEL_MANAGER -> ModelManagerScreen(
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onMessage = viewModel::showMessage,
                                    initialTab = modelManagerInitialTab,
                                    onOpenAiCenter = openAiCenter
                                )
                                ModuleType.SOUNDCLOUD -> SoundCloudScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onOpenModule = openModule,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.SOUNDCLOUD, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onBack = { activeModule = null },
                                    onMessage = viewModel::showMessage
                                )
                                ModuleType.HELP_ABOUT -> HelpWikiAboutScreen(
                                    onOpenModule = openModule,
                                    onBack = { activeModule = null }
                                )
                                ModuleType.MIDI_STUDIO -> MidiStudioScreen(
                                    track = activeTrack,
                                    audioAnalysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onIndexOutputFile = viewModel::indexOutputFile,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.MIDI_STUDIO, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onMessage = viewModel::showMessage
                                )
                                ModuleType.PROJECT_MANAGER -> ProjectManagerScreen(
                                    activeTrack = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onOpenModule = openModule,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.PROJECT_MANAGER, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onBack = { activeModule = null },
                                    onMessage = viewModel::showMessage
                                )
                                ModuleType.LIVE_CONSOLE -> LiveConsoleScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.LIVE_CONSOLE, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onMessage = viewModel::showMessage,
                                    onIndexOutputFile = viewModel::indexOutputFile
                                )
                                ModuleType.VISUALIZER_STUDIO -> VisualizerStudioScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.VISUALIZER_STUDIO, q) },
                                    onClearAi = viewModel::clearAiState
                                )
                                ModuleType.COVER_STUDIO -> CoverStudioScreen(
                                    track = activeTrack,
                                    analysis = uiState.latestAnalysis,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.COVER_STUDIO, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onMessage = viewModel::showMessage,
                                    defaultProfile = artistProfiles.firstOrNull { it.isDefault } ?: artistProfiles.firstOrNull()
                                )
                                ModuleType.QUICK_ACTIONS -> QuickActionModuleScreen(
                                    activeTrack = activeTrack,
                                    latestAnalysis = uiState.latestAnalysis,
                                    activeJob = uiState.activeJob,
                                    onOpenModule = openModule,
                                    onApplyLeaWorkflow = { plan ->
                                        viewModel.applyLeaWorkflow(plan) { target ->
                                            activeModule = target
                                        }
                                    },
                                    onOpenOptions = {
                                        activeModule = null
                                        currentTab = TopTab.SETTINGS
                                        viewModel.refreshStorageUsage()
                                    },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onBack = { activeModule = null }
                                )
                                else -> {}
                            }
                        } else if (experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE) {
                            SimpleModeScreen(
                                tracks = tracks,
                                activeTrack = activeTrack,
                                latestAnalysis = uiState.latestAnalysis,
                                latestOutcome = uiState.latestOutcome,
                                isJobRunning = uiState.activeJob.running,
                                onSelectTrack = viewModel::selectTrack,
                                onImportUris = viewModel::importUris,
                                onGenerateSynthetic = viewModel::generateSyntheticSignal,
                                onAnalyzeTrack = { t -> viewModel.analyzeSelected(t) },
                                onExecuteProposal = { track, proposal, onDone ->
                                    viewModel.executeSimpleModeWorkflow(track, proposal, onDone)
                                },
                                onPlayFile = viewModel::playFile,
                                onSwitchToExpert = {
                                    viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                    currentTab = TopTab.LIBRARY
                                },
                                onOpenAiCenter = openAiCenter,
                                onOpenLlmCenter = openLlmCenter
                            )
                        } else {
                            when (currentTab) {
                                TopTab.DASHBOARD -> DashboardScreen(
                                    tracks = tracks,
                                    activeTrack = activeTrack,
                                    reports = reports,
                                    storageUsage = uiState.storageUsage,
                                    profiles = artistProfiles,
                                    playlistCount = playlists.size,
                                    prefs = prefs,
                                    availability = uiState.engineAvailability,
                                    darkTheme = darkTheme,
                                    onToggleTheme = viewModel::toggleDarkTheme,
                                    onOpenLibrary = { currentTab = TopTab.LIBRARY },
                                    onOpenModule = openModule,
                                    onOpenReports = { currentTab = TopTab.REPORTS },
                                    onOpenAutopilot = { showAutopilot = true },
                                    latestAnalysis = uiState.latestAnalysis,
                                    onOpenAiCenter = openAiCenter,
                                    onOpenLlmCenter = openLlmCenter,
                                    onOpenOptions = openOptionsScreen,
                                    onApplyLeaWorkflow = { plan ->
                                        viewModel.applyLeaWorkflow(plan) { target ->
                                            activeModule = target
                                        }
                                    }
                                )
                                TopTab.LIBRARY -> {
                                    val playerMode = PlayerPresentationMode.fromId(prefs.playerMode)
                                    val integrated = playerMode == PlayerPresentationMode.LIBRARY_INTEGRATED
                                    LibraryScreen(
                                        tracks = tracks,
                                        reports = reports,
                                        uiState = uiState,
                                        onImportUris = viewModel::importUris,
                                        onGenerateSynthetic = viewModel::generateSyntheticSignal,
                                        onSelectTrack = viewModel::selectTrack,
                                        onOpenModule = { mod, tr ->
                                            if (tr != null) viewModel.selectTrack(tr)
                                            openModule(mod)
                                        },
                                        onSearchChange = viewModel::updateSearch,
                                        onFilterChange = viewModel::updateFormatFilter,
                                        onFolderFilterChange = viewModel::updateFolderFilter,
                                        onSortChange = viewModel::updateSort,
                                        onToggleMulti = viewModel::toggleMultiSelect,
                                        onClearMulti = viewModel::clearMultiSelect,
                                        onSendToBatch = {
                                            viewModel.buildBatchQueueFromSelection()
                                            activeModule = ModuleType.BATCH
                                        },
                                        onPlayTrack = { t -> viewModel.playTrackWithQueue(t) },
                                        onPlayNext = viewModel::playNextInQueue,
                                        onAddToQueue = viewModel::addToQueue,
                                        onOpenFullscreenPlayer = { showFullscreenPlayer = true },
                                        onResumeLastTrack = viewModel::resumeLastTrack,
                                        onDeleteTrack = viewModel::deleteTrack,
                                        onToggleTheme = viewModel::toggleDarkTheme,
                                        darkTheme = darkTheme,
                                        playlists = playlists,
                                        watchedFolders = watchedFolders,
                                        onAddWatchedFolder = { uri -> viewModel.addWatchedFolderAndScan(context, uri) },
                                        onRescanWatchedFolder = viewModel::rescanWatchedFolder,
                                        onRemoveWatchedFolder = viewModel::removeWatchedFolder,
                                        onCreatePlaylist = viewModel::createPlaylist,
                                        onDeletePlaylist = viewModel::deletePlaylist,
                                        onSelectPlaylist = viewModel::selectPlaylistFilter,
                                        onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                                        onRunHealthScan = viewModel::runLibraryHealthScan,
                                        onDismissHealthScan = viewModel::clearHealthSummary,
                                        artistProfiles = artistProfiles,
                                        preferences = prefs,
                                        onSaveArtistProfile = viewModel::saveArtistProfile,
                                        onDuplicateArtistProfile = viewModel::duplicateArtistProfile,
                                        onSetDefaultArtistProfile = viewModel::setDefaultArtistProfile,
                                        onDeleteArtistProfile = viewModel::deleteArtistProfile,
                                        onLoadQuickTagPreview = viewModel::previewQuickTag,
                                        onApplyQuickTag = viewModel::applyQuickTag,
                                        onSaveSetupConfig = viewModel::saveSetupConfig,
                                        onSetViewMode = viewModel::setLibraryViewMode,
                                        onSetDisplayStyle = viewModel::setLibraryDisplayStyle,
                                        onToggleFavorite = viewModel::toggleTrackFavorite,
                                        onRenamePlaylist = viewModel::renamePlaylist,
                                        onDuplicatePlaylist = viewModel::duplicatePlaylist,
                                        onUpdatePlaylistCover = viewModel::updatePlaylistCover,
                                        onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                                        onMovePlaylistTrack = viewModel::movePlaylistTrack,
                                        onCreatePlaylistFromAlbum = viewModel::createPlaylistFromAlbum,
                                        onPreviewPlaylistAsAlbum = viewModel::previewPlaylistAsAlbum,
                                        onExportPlaylistAsAlbum = viewModel::exportPlaylistAsAlbum,
                                        onOpenOptions = {
                                            showAutopilot = false
                                            activeModule = null
                                            currentTab = TopTab.SETTINGS
                                            viewModel.refreshStorageUsage()
                                        },
                                        integratedPlayerSlot = if (integrated) {
                                            {
                                                UaoUnifiedPlayer(
                                                    unifiedState = unifiedPlayerState,
                                                    onTogglePause = viewModel::togglePause,
                                                    onPrev = viewModel::skipPreviousInQueue,
                                                    onNext = viewModel::skipNextInQueue,
                                                    onOpenFullscreen = { showFullscreenPlayer = true },
                                                    onHideMiniPlayer = { miniPlayerHidden = true }
                                                )
                                            }
                                        } else null
                                    )
                                }
                                TopTab.MODULES -> ModulesHubScreen(
                                    activeTrack = activeTrack,
                                    onOpenModule = openModule,
                                    onChangeTrack = { currentTab = TopTab.LIBRARY },
                                    onOpenAutopilot = { showAutopilot = true },
                                    onOpenOptions = {
                                        showAutopilot = false
                                        activeModule = null
                                        currentTab = TopTab.SETTINGS
                                        viewModel.refreshStorageUsage()
                                    },
                                    onOpenQuickAccess = { showQuickAccessPopup = true },
                                    onOpenAiLauncher = { showAiLauncherPopup = true }
                                )
                                TopTab.REPORTS -> ReportsScreen(
                                    reports = reports,
                                    storage = viewModel.repository.storage,
                                    aiState = aiState,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.REPORTS, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onDeleteReport = viewModel::deleteReport,
                                    latestDin = uiState.latestDinResult?.din,
                                    onOpenAutopilot = { showAutopilot = true }
                                )
                                TopTab.SETTINGS -> OptionsScreen(
                                    prefs = prefs,
                                    storage = viewModel.repository.storage,
                                    storageUsage = uiState.storageUsage,
                                    tracks = tracks,
                                    watchedFolders = watchedFolders,
                                    artistProfiles = artistProfiles,
                                    onSaveUnifiedOptions = viewModel::saveUnifiedOptions,
                                    onSaveExtendedOptions = viewModel::saveExtendedOptions,
                                    onResetUnifiedDefaults = viewModel::resetUnifiedOptionsToDefaults,
                                    onClearTemp = viewModel::clearTempStorage,
                                    onAddWatchedFolder = { uri -> viewModel.addWatchedFolderAndScan(context, uri) },
                                    onRescanWatchedFolder = viewModel::rescanWatchedFolder,
                                    onRemoveWatchedFolder = viewModel::removeWatchedFolder,
                                    onRunHealthScan = viewModel::runLibraryHealthScan,
                                    onSaveArtistProfile = viewModel::saveArtistProfile,
                                    onDuplicateArtistProfile = viewModel::duplicateArtistProfile,
                                    onSetDefaultArtistProfile = viewModel::setDefaultArtistProfile,
                                    onDeleteArtistProfile = viewModel::deleteArtistProfile,
                                    onSaveSetupConfig = viewModel::saveSetupConfig,
                                    onOpenModelManager = { modelManagerInitialTab = 0; activeModule = ModuleType.MODEL_MANAGER },
                                    onOpenAiCenter = { creativeInitialTab = 4; activeModule = ModuleType.AI_CREATIVE },
                                    onOpenLlmCenter = { modelManagerInitialTab = 1; activeModule = ModuleType.MODEL_MANAGER },
                                    onSelectExperienceTier = viewModel::setAppExperienceTier,
                                    onSetFullscreenPlayerMode = viewModel::setFullscreenPlayerMode,
                                    onSetMiniPlayerStyle = viewModel::setMiniPlayerStyle,
                                    onSetFloatingOverlayEnabled = { enabled ->
                                        if (enabled && FloatingOverlayService.canDrawOverlays(context)) {
                                            viewModel.setFloatingOverlayEnabled(true)
                                            FloatingOverlayService.start(context)
                                        } else {
                                            viewModel.setFloatingOverlayEnabled(false)
                                            FloatingOverlayService.stop(context)
                                        }
                                    },
                                    onSetAnimatedIconsEnabled = viewModel::setAnimatedIconsEnabled,
                                    onSetVariedIconColors = viewModel::setVariedIconColors,
                                    onSetUiFontScale = viewModel::setUiFontScale,
                                    onSetEcoPowerMode = viewModel::setEcoPowerMode,
                                    onExportPortableProfile = { viewModel.exportPortableProfileJson(context) },
                                    onImportPortableProfile = { raw -> viewModel.importPortableProfileJson(context, raw) },
                                    onReplayOnboarding = { forceShowOnboarding = true },
                                    onResetFloatingButtonPosition = viewModel::resetFloatingButtonPosition,
                                    onClearPlaybackCompatCache = viewModel::clearPlaybackCompatCache,
                                    onOpenQuickAccess = { showQuickAccessPopup = true },
                                    onMessage = viewModel::showMessage
                                )
                            }
                        }
                    }

                    val currentPlayerMode = PlayerPresentationMode.fromId(prefs.playerMode)
                    val isIntegratedInLibrary = currentPlayerMode == PlayerPresentationMode.LIBRARY_INTEGRATED &&
                        currentTab == TopTab.LIBRARY &&
                        activeModule == null &&
                        !showAutopilot
                    if (showMiniBar && !isIntegratedInLibrary) {
                        UaoUnifiedPlayer(
                            unifiedState = unifiedPlayerState,
                            onTogglePause = viewModel::togglePause,
                            onPrev = viewModel::skipPreviousInQueue,
                            onNext = viewModel::skipNextInQueue,
                            onOpenFullscreen = { showFullscreenPlayer = true },
                            onHideMiniPlayer = { miniPlayerHidden = true },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    } else if (miniPlayerHidden && !showFullscreenPlayer && unifiedPlayerState.hasActiveTrack) {
                        // Accessible non-gesture restore button when user hid the mini-player or floating button
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(
                                onClick = { miniPlayerHidden = false },
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("restore_mini_player_button")
                            ) {
                                Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.player_show_player), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Smart In-App Floating Player Button (Phase 4 — single source of truth)
        if (showSmartFloatingButton) {
            SmartFloatingPlayerButton(
                state = unifiedPlayerState,
                initialNormX = prefs.floatingButtonX,
                initialNormY = prefs.floatingButtonY,
                onPositionSaved = viewModel::saveFloatingButtonPosition,
                onTogglePause = viewModel::togglePause,
                onPrev = viewModel::skipPreviousInQueue,
                onNext = viewModel::skipNextInQueue,
                onSkipDelta = viewModel::skipByDelta,
                onToggleFavorite = viewModel::toggleTrackFavorite,
                onOpenFullscreen = { showFullscreenPlayer = true },
                onOpenModule = { mod, tr ->
                    if (tr != null) viewModel.selectTrack(tr)
                    showAutopilot = false
                    if (mod == ModuleType.REPORTS) {
                        activeModule = null
                        currentTab = TopTab.REPORTS
                    } else {
                        if (mod == ModuleType.AI_CREATIVE) creativeInitialTab = 3
                        if (mod == ModuleType.MODEL_MANAGER) modelManagerInitialTab = 0
                        activeModule = mod
                    }
                },
                onHide = { miniPlayerHidden = true }
            )
        }

        // Global Draggable Floating Smart Menu (active job jump, all 26 modules, Léa, Quick Actions, Themes)
        if (prefs.floatingMenuEnabled && !showFullscreenPlayer) {
            FloatingSmartMenu(
                activeTrack = activeTrack,
                latestAnalysis = uiState.latestAnalysis,
                activeJob = uiState.activeJob,
                playback = playback,
                selectedTheme = activeThemeId,
                floatingPlayerVisible = showFullscreenPlayer,
                onToggleFloatingPlayer = {
                    miniPlayerHidden = false
                    showFullscreenPlayer = !showFullscreenPlayer
                },
                onOpenModule = { mod ->
                    showAutopilot = false
                    if (mod == ModuleType.REPORTS) {
                        activeModule = null
                        currentTab = TopTab.REPORTS
                    } else {
                        if (mod == ModuleType.AI_CREATIVE) creativeInitialTab = 3
                        if (mod == ModuleType.MODEL_MANAGER) modelManagerInitialTab = 0
                        activeModule = mod
                    }
                },
                onOpenAutopilot = { showAutopilot = true },
                onApplyLeaWorkflow = { plan ->
                    viewModel.applyLeaWorkflow(plan) { target ->
                        showAutopilot = false
                        activeModule = target
                    }
                },
                onSelectTheme = { tid -> viewModel.setThemeId(tid) },
                onCancelJob = viewModel::cancelActiveJob,
                onOpenAiCenter = {
                    showAutopilot = false
                    creativeInitialTab = 4
                    activeModule = ModuleType.AI_CREATIVE
                },
                onOpenLlmCenter = {
                    showAutopilot = false
                    modelManagerInitialTab = 1
                    activeModule = ModuleType.MODEL_MANAGER
                },
                onOpenOptions = {
                    showAutopilot = false
                    activeModule = null
                    currentTab = TopTab.SETTINGS
                    viewModel.refreshStorageUsage()
                },
                onTogglePause = viewModel::togglePause,
                onPrev = viewModel::skipPreviousInQueue,
                onNext = viewModel::skipNextInQueue,
                onRunAnalyze = {
                    showAutopilot = false
                    activeModule = ModuleType.ANALYZE
                    viewModel.analyzeSelected(activeTrack)
                },
                onRunAutoClean = {
                    showAutopilot = false
                    activeModule = ModuleType.CLEANING
                    viewModel.suggestAiCleanSetup("Nettoyage intelligent selon les défauts mesurés", ModuleType.CLEANING.id)
                },
                onRunAutoMaster = {
                    showAutopilot = false
                    activeModule = ModuleType.MASTER
                    viewModel.suggestAiMasterSetup("Équilibre streaming moderne, chaud et dynamique")
                },
                onOpenQuickAccess = { showQuickAccessPopup = true },
                onOpenAiLauncher = { showAiLauncherPopup = true },
                onOpenSmartPopup = { showSmartPopup = true }
            )
        }
    }

    // Unified 3-Mode Fullscreen Player (COVER / LIST / DETAIL)
    if (showFullscreenPlayer) {
        UaoFullscreenPlayer(
            state = unifiedPlayerState,
            tracks = tracks,
            onChangeMode = viewModel::setFullscreenPlayerMode,
            onTogglePause = viewModel::togglePause,
            onSeek = viewModel::seekPlayback,
            onSkipDelta = viewModel::skipByDelta,
            onPrev = viewModel::skipPreviousInQueue,
            onNext = viewModel::skipNextInQueue,
            onToggleShuffle = viewModel::toggleQueueShuffle,
            onCycleRepeat = viewModel::cycleQueueRepeatMode,
            onSelectSpeed = viewModel::setPlaybackSpeed,
            onVolumeChange = viewModel::setPlayerVolume,
            onToggleFavorite = viewModel::toggleTrackFavorite,
            onSetSleepTimer = viewModel::setSleepTimer,
            onPlayQueueIndex = viewModel::playQueueIndex,
            onMoveQueueItem = viewModel::moveQueueItem,
            onRemoveFromQueue = viewModel::removeFromQueue,
            onUndoRemoveFromQueue = viewModel::undoLastQueueRemove,
            onDismissQueueUndo = viewModel::dismissQueueUndoBanner,
            onSaveQueueAsPlaylist = viewModel::saveQueueAsPlaylist,
            onOpenModule = { mod, tr ->
                showFullscreenPlayer = false
                if (tr != null) viewModel.selectTrack(tr)
                showAutopilot = false
                if (mod == ModuleType.REPORTS) {
                    activeModule = null
                    currentTab = TopTab.REPORTS
                } else {
                    if (mod == ModuleType.AI_CREATIVE) creativeInitialTab = 3
                    if (mod == ModuleType.MODEL_MANAGER) modelManagerInitialTab = 0
                    activeModule = mod
                }
            },
            onOpenLibrary = {
                showFullscreenPlayer = false
                showAutopilot = false
                activeModule = null
                currentTab = TopTab.LIBRARY
            },
            onDismiss = { showFullscreenPlayer = false }
        )
    }

    uiState.pendingPlan?.let { plan ->
        ProcessingPlanDialog(
            plan = plan,
            onDismiss = viewModel::dismissPendingPlan,
            onConfirm = viewModel::confirmPendingPlan
        )
    }

    if (showQuickAccessPopup) {
        com.example.ui.components.QuickAccessHubDialog(
            activeTrack = activeTrack,
            latestAnalysis = uiState.latestAnalysis,
            playback = playback,
            selectedTheme = activeThemeId,
            animatedIconsEnabled = prefs.animatedIconsEnabled,
            variedIconColors = prefs.variedIconColors,
            onDismiss = { showQuickAccessPopup = false },
            onTogglePause = viewModel::togglePause,
            onOpenFullscreenPlayer = { showFullscreenPlayer = true },
            onOpenModule = { mod ->
                showAutopilot = false
                if (mod == ModuleType.REPORTS) {
                    activeModule = null
                    currentTab = TopTab.REPORTS
                } else {
                    if (mod == ModuleType.AI_CREATIVE) creativeInitialTab = 3
                    if (mod == ModuleType.MODEL_MANAGER) modelManagerInitialTab = 0
                    activeModule = mod
                }
            },
            onRunAnalyze = {
                showAutopilot = false
                activeModule = ModuleType.ANALYZE
                viewModel.analyzeSelected(activeTrack)
            },
            onRunAutoClean = {
                showAutopilot = false
                activeModule = ModuleType.CLEANING
                viewModel.suggestAiCleanSetup("Nettoyage intelligent selon les défauts mesurés", ModuleType.CLEANING.id)
            },
            onRunAutoMaster = {
                showAutopilot = false
                activeModule = ModuleType.MASTER
                viewModel.suggestAiMasterSetup("Équilibre streaming moderne, chaud et dynamique")
            },
            onOpenAutopilot = { showAutopilot = true },
            onOpenAiLauncher = { showAiLauncherPopup = true },
            onOpenOptions = {
                showAutopilot = false
                activeModule = null
                currentTab = TopTab.SETTINGS
                viewModel.refreshStorageUsage()
            },
            onSelectTheme = { tid -> viewModel.setThemeId(tid) },
            onSetAnimatedIcons = viewModel::setAnimatedIconsEnabled,
            onSetVariedIconColors = viewModel::setVariedIconColors,
            uiFontScale = prefs.uiFontScale,
            onSetUiFontScale = viewModel::setUiFontScale
        )
    }

    if (showAiLauncherPopup) {
        com.example.ui.components.AiQuickLauncherDialog(
            activeTrack = activeTrack,
            latestAnalysis = uiState.latestAnalysis,
            selectedTheme = activeThemeId,
            onDismiss = { showAiLauncherPopup = false },
            onRunAnalyze = {
                showAutopilot = false
                activeModule = ModuleType.ANALYZE
                viewModel.analyzeSelected(activeTrack)
            },
            onRunAutoClean = {
                showAutopilot = false
                activeModule = ModuleType.CLEANING
                viewModel.suggestAiCleanSetup("Nettoyage intelligent selon les défauts mesurés", ModuleType.CLEANING.id)
            },
            onRunAutoMaster = {
                showAutopilot = false
                activeModule = ModuleType.MASTER
                viewModel.suggestAiMasterSetup("Équilibre streaming moderne, chaud et dynamique")
            },
            onOpenAutopilot = { showAutopilot = true },
            onOpenAiCenter = {
                showAutopilot = false
                creativeInitialTab = 4
                activeModule = ModuleType.AI_CREATIVE
            },
            onOpenLlmCenter = {
                showAutopilot = false
                modelManagerInitialTab = 1
                activeModule = ModuleType.MODEL_MANAGER
            },
            onApplyLeaWorkflow = { plan ->
                viewModel.applyLeaWorkflow(plan) { target ->
                    showAutopilot = false
                    activeModule = target
                }
            }
        )
    }

    if (showSmartPopup) {
        com.example.ui.components.SmartContextPopupDialog(
            activeModule = activeModule,
            activeTrack = activeTrack,
            latestAnalysis = uiState.latestAnalysis,
            playback = playback,
            activeJob = uiState.activeJob,
            selectedTheme = activeThemeId,
            animatedIconsEnabled = prefs.animatedIconsEnabled,
            onDismiss = { showSmartPopup = false },
            onTogglePause = viewModel::togglePause,
            onSkipDelta = viewModel::skipByDelta,
            onVolumeChange = viewModel::setPlayerVolume,
            onSelectSpeed = viewModel::setPlaybackSpeed,
            onRetryPlayback = viewModel::retryPlayback,
            onCancelJob = viewModel::cancelActiveJob,
            onRunAnalyze = {
                showAutopilot = false
                activeModule = ModuleType.ANALYZE
                viewModel.analyzeSelected(activeTrack)
            },
            onRunAutoClean = {
                showAutopilot = false
                activeModule = ModuleType.CLEANING
                viewModel.suggestAiCleanSetup("Nettoyage intelligent selon les défauts mesurés", ModuleType.CLEANING.id)
            },
            onRunAutoMaster = {
                showAutopilot = false
                activeModule = ModuleType.MASTER
                viewModel.suggestAiMasterSetup("Équilibre streaming moderne, chaud et dynamique")
            },
            onOpenModule = { mod ->
                showAutopilot = false
                if (mod == ModuleType.REPORTS) {
                    activeModule = null
                    currentTab = TopTab.REPORTS
                } else {
                    if (mod == ModuleType.AI_CREATIVE) creativeInitialTab = 3
                    if (mod == ModuleType.MODEL_MANAGER) modelManagerInitialTab = 0
                    activeModule = mod
                }
            },
            onOpenAutopilot = { showAutopilot = true },
            onOpenAiCenter = {
                showAutopilot = false
                creativeInitialTab = 4
                activeModule = ModuleType.AI_CREATIVE
            },
            onOpenLlmCenter = {
                showAutopilot = false
                modelManagerInitialTab = 1
                activeModule = ModuleType.MODEL_MANAGER
            },
            onOpenFullscreenPlayer = { showFullscreenPlayer = true },
            onOpenOptions = {
                showAutopilot = false
                activeModule = null
                currentTab = TopTab.SETTINGS
                viewModel.refreshStorageUsage()
            },
            onSelectTheme = { tid -> viewModel.setThemeId(tid) },
            onSetAnimatedIcons = viewModel::setAnimatedIconsEnabled
        )
    }

    if (prefsReady && !splashDone && !prefs.ecoPowerMode) {
        MfthSplashOverlay(
            visible = true,
            reducedMotion = !prefs.animatedIconsEnabled,
            onFinished = { splashDone = true }
        )
    }

    if ((prefsReady && !prefs.setupCompleted && !onboardingDismissed) || forceShowOnboarding) {
        FirstLaunchOnboardingDialog(
            initialPrefs = prefs,
            onComplete = { userName, studio, tier, ecoPower ->
                viewModel.saveSetupConfig(
                    userName = userName,
                    studio = studio,
                    rightsOwner = prefs.setupRightsOwner,
                    copyright = prefs.setupCopyright,
                    country = prefs.setupCountry,
                    year = prefs.setupYear,
                    language = prefs.setupLanguage.ifBlank { "fr" },
                    alsoCreateProfile = false
                )
                viewModel.setAppExperienceTier(tier)
                viewModel.setEcoPowerMode(ecoPower)
                onboardingDismissed = true
                forceShowOnboarding = false
                splashDone = true
            },
            onSkipWithDefaults = {
                viewModel.saveSetupConfig(
                    userName = prefs.setupUserName,
                    studio = prefs.setupStudio,
                    rightsOwner = prefs.setupRightsOwner,
                    copyright = prefs.setupCopyright,
                    country = prefs.setupCountry,
                    year = prefs.setupYear,
                    language = prefs.setupLanguage.ifBlank { "fr" },
                    alsoCreateProfile = false
                )
                onboardingDismissed = true
                forceShowOnboarding = false
                splashDone = true
            }
        )
    }
}
