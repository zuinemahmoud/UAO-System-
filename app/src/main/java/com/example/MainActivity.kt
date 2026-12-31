package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    OUTPUT(R.string.nav_output, Icons.Default.AudioFile),
    WORKFLOW(R.string.nav_workflow, Icons.Default.AccountTree),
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
    var helpAboutInitialTab by remember { mutableIntStateOf(0) }
    var showAutopilot by remember { mutableStateOf(false) }
    var showFullscreenPlayer by remember { mutableStateOf(false) }
    var miniPlayerHidden by remember { mutableStateOf(false) }
    var showQuickAccessPopup by remember { mutableStateOf(false) }
    var showAiLauncherPopup by remember { mutableStateOf(false) }
    var showSmartPopup by remember { mutableStateOf(false) }
    var showSmartActionCenter by remember { mutableStateOf(false) }
    var showSmartProgressCenter by remember { mutableStateOf(false) }
    var splashDone by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var launchChooserReady by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var onboardingDismissed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var forceShowOnboarding by remember { mutableStateOf(false) }

    LaunchedEffect(prefsReady, splashDone, onboardingDismissed) {
        if (prefsReady && splashDone && !onboardingDismissed && !launchChooserReady) {
            kotlinx.coroutines.delay(com.example.ui.components.StartupTiming.LAUNCH_CHOOSER_DELAY_MS)
            launchChooserReady = true
        }
    }

    // Official PrivateLM auto-connect loopback monitor (respects Eco mode & pauses cleanly in background)
    val lifecycleOwnerForBridge = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val latestEcoMode by androidx.compose.runtime.rememberUpdatedState(prefs.ecoPowerMode)
    DisposableEffect(lifecycleOwnerForBridge, context, prefs.ecoPowerMode) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START,
                androidx.lifecycle.Lifecycle.Event.ON_RESUME ->
                    com.example.core.ai.PrivateLmAutoBridge.startAutoMonitor(context, ecoPowerMode = latestEcoMode)
                androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                    com.example.core.ai.PrivateLmAutoBridge.stopAutoMonitor()
                else -> Unit
            }
        }
        lifecycleOwnerForBridge.lifecycle.addObserver(observer)
        com.example.core.ai.PrivateLmAutoBridge.startAutoMonitor(context, ecoPowerMode = latestEcoMode)
        onDispose {
            lifecycleOwnerForBridge.lifecycle.removeObserver(observer)
            com.example.core.ai.PrivateLmAutoBridge.stopAutoMonitor()
        }
    }

    val smartActionEntries by com.example.core.jobs.SmartActionCenterStore.entries.collectAsStateWithLifecycle()
    val studioJobs by com.example.core.jobs.StudioJobManager.jobs.collectAsStateWithLifecycle()
    val pendingActionCount = remember(smartActionEntries) {
        smartActionEntries.values.count { it.hasPendingChanges }
    }
    val pendingSortedActions = remember(smartActionEntries) {
        smartActionEntries.values.sortedByDescending { it.updatedAtMs }
    }
    val activeStudioJobs = remember(studioJobs) {
        studioJobs.filter { it.isActive }
    }
    val hasActionError = remember(smartActionEntries) {
        smartActionEntries.values.any { it.visualState == com.example.core.jobs.SmartActionVisualState.ERROR }
    }

    val latestUiState by androidx.compose.runtime.rememberUpdatedState(uiState)
    val latestTracks by androidx.compose.runtime.rememberUpdatedState(tracks)
    val latestActiveModule by androidx.compose.runtime.rememberUpdatedState(activeModule)

    val voiceManager = remember(context) {
        com.example.core.voice.UaoVoiceAssistantManager(
            context = context,
            router = object : com.example.core.voice.VoiceCommandRouter {
                override fun route(command: com.example.core.voice.ParsedVoiceCommand): String {
                    val snapState = latestUiState
                    val snapTracks = latestTracks
                    return when (command.intent) {
                        com.example.core.voice.VoiceCommandIntent.OPEN_CLEANING -> {
                            activeModule = ModuleType.CLEANING
                            command.responseHint
                        }
                        com.example.core.voice.VoiceCommandIntent.OPEN_MASTERING -> {
                            activeModule = ModuleType.MASTER
                            command.responseHint
                        }
                        com.example.core.voice.VoiceCommandIntent.OPEN_LIBRARY -> {
                            showAutopilot = false
                            activeModule = null
                            currentTab = TopTab.LIBRARY
                            command.responseHint
                        }
                        com.example.core.voice.VoiceCommandIntent.OPEN_PROGRESS -> {
                            showSmartProgressCenter = true
                            command.responseHint
                        }
                        com.example.core.voice.VoiceCommandIntent.CHECK_PENDING_CHANGES -> {
                            val count = com.example.core.jobs.SmartActionCenterStore.pendingCount()
                            "Vous avez $count modification(s) en attente."
                        }
                        com.example.core.voice.VoiceCommandIntent.READ_BPM -> {
                            activeModule = ModuleType.SAMPLE_STUDIO
                            "Ouverture de Sample Studio pour mesurer le BPM et les transitoires."
                        }
                        com.example.core.voice.VoiceCommandIntent.READ_KEY -> {
                            activeModule = ModuleType.MIDI_STUDIO
                            "Ouverture de MIDI Studio pour détecter la tonalité (Audio → Tonalité)."
                        }
                        com.example.core.voice.VoiceCommandIntent.READ_ISSUES -> {
                            val issues = snapState.latestAnalysis?.issues.orEmpty()
                            if (issues.isEmpty()) "Aucun problème audio critique détecté sur la dernière analyse."
                            else "Problèmes détectés : ${issues.joinToString(", ")}."
                        }
                        com.example.core.voice.VoiceCommandIntent.EXPLAIN_REPORT -> {
                            val a = snapState.latestAnalysis
                            if (a == null) "Aucune analyse disponible pour l'instant."
                            else "LUFS intégré ${"%.1f".format(a.lufsIntegrated)}, crête vraie ${"%.1f".format(a.truePeakDbtp)} dBTP, ${a.clippingSamples} clip(s)."
                        }
                        com.example.core.voice.VoiceCommandIntent.ANALYZE_FILE -> {
                            val tr = snapTracks.firstOrNull { it.id == snapState.selectedTrackId } ?: snapTracks.firstOrNull()
                            if (tr != null) {
                                viewModel.analyzeSelected(tr)
                                "Analyse lancée pour ${tr.displayName}."
                            } else "Importez d'abord une piste audio."
                        }
                        com.example.core.voice.VoiceCommandIntent.APPLY_CHANGES_CONFIRMED -> {
                            showSmartActionCenter = true
                            command.responseHint
                        }
                        else -> command.responseHint
                    }
                }
            },
            privateLmContextProvider = {
                val snapState = latestUiState
                val tr = latestTracks.firstOrNull { it.id == snapState.selectedTrackId }
                val a = snapState.latestAnalysis
                buildString {
                    latestActiveModule?.let { appendLine("Module actif : ${it.title}") }
                    tr?.let { appendLine("Piste active : ${it.displayName} (${it.format}, ${it.sampleRate} Hz, ${it.bitDepth}-bit)") }
                    a?.let {
                        appendLine("Analyse : LUFS=${"%.1f".format(it.lufsIntegrated)}, TP=${"%.2f".format(it.truePeakDbtp)} dBTP, Clips=${it.clippingSamples}, Corr=${"%.2f".format(it.stereoCorrelation)}")
                        if (it.issues.isNotEmpty()) appendLine("Problèmes : ${it.issues.joinToString(" | ")}")
                    }
                }.trim().ifBlank { null }
            }
        )
    }
    DisposableEffect(voiceManager) {
        onDispose { voiceManager.release() }
    }
    val voiceState by voiceManager.state.collectAsStateWithLifecycle()
    val micPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceManager.startListening()
        } else {
            android.widget.Toast.makeText(
                context,
                "Permission microphone refusée — l'assistant vocal reste désactivé.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }
    var showVoiceDialog by remember { mutableStateOf(false) }
    val triggerVoiceAssistant: () -> Unit = {
        showVoiceDialog = true
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (voiceState.listening) voiceManager.stopListening()
        } else {
            micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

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

    val canReturnSimpleSubTab = experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE &&
        (currentTab == TopTab.OUTPUT || currentTab == TopTab.SETTINGS)
    // Back handling for fullscreen player, Autopilot, secondary module screens, or Output/Settings in Simple mode
    BackHandler(enabled = showFullscreenPlayer || showAutopilot || activeModule != null || canReturnSimpleSubTab) {
        when {
            showFullscreenPlayer -> showFullscreenPlayer = false
            showAutopilot -> showAutopilot = false
            activeModule != null -> activeModule = null
            else -> currentTab = TopTab.DASHBOARD
        }
    }

    val activeTrack = unifiedPlayerState.activeTrack
        ?: tracks.firstOrNull { it.id == uiState.selectedTrackId }
        ?: tracks.firstOrNull()
    val latestOutputTrack = remember(tracks, uiState.latestOutcome?.outputPath) {
        com.example.core.models.resolveLatestOutputTrack(tracks, uiState.latestOutcome?.outputPath)
    }
    val hasLatestOutput = latestOutputTrack != null ||
        (uiState.latestOutcome?.outputPath?.isNotBlank() == true)
    val openOutputTab: () -> Unit = {
        showAutopilot = false
        activeModule = null
        showFullscreenPlayer = false
        currentTab = TopTab.OUTPUT
    }
    val openLatestOutput: () -> Unit = {
        val tr = latestOutputTrack
        val outcome = uiState.latestOutcome
        when {
            tr != null -> {
                showAutopilot = false
                activeModule = null
                showFullscreenPlayer = false
                currentTab = TopTab.OUTPUT
                miniPlayerHidden = false
                viewModel.selectTrack(tr)
                viewModel.playFile(tr.filePath, tr.displayName, "A")
                android.widget.Toast.makeText(context, "Dernier Output : ${tr.displayName}", android.widget.Toast.LENGTH_SHORT).show()
            }
            outcome != null && outcome.outputPath.isNotBlank() && java.io.File(outcome.outputPath).exists() -> {
                showAutopilot = false
                activeModule = null
                showFullscreenPlayer = false
                currentTab = TopTab.OUTPUT
                miniPlayerHidden = false
                viewModel.playFile(outcome.outputPath, outcome.outputName, "B")
                android.widget.Toast.makeText(context, "Dernier Output : ${outcome.outputName}", android.widget.Toast.LENGTH_SHORT).show()
            }
            else -> {
                openOutputTab()
            }
        }
    }
    val showSmartFloatingButton = !showFullscreenPlayer &&
        !miniPlayerHidden &&
        unifiedPlayerState.hasActiveTrack

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                val showNavBar = experienceTier == com.example.data.prefs.AppExperienceTier.EXPERT ||
                    prefs.simpleShowBottomBar ||
                    activeModule != null ||
                    showAutopilot
                if (!useRail && showNavBar) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        TopTab.entries.forEach { tab ->
                            val isWorkflow = tab == TopTab.WORKFLOW
                            val isOutput = tab == TopTab.OUTPUT
                            val selected = if (isWorkflow) {
                                showSmartActionCenter
                            } else {
                                !showAutopilot && activeModule == null && currentTab == tab
                            }
                            val label = stringResource(tab.labelRes)
                            val tokens = com.example.ui.theme.LocalUaoTokens.current
                            val tabTint = when {
                                isOutput -> tokens.topBarAccents.output
                                isWorkflow -> tokens.topBarAccents.workflow
                                selected -> MaterialTheme.colorScheme.onSecondaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (isWorkflow) {
                                        showSmartActionCenter = true
                                    } else {
                                        showAutopilot = false
                                        activeModule = null
                                        if (experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE &&
                                            tab != TopTab.DASHBOARD &&
                                            tab != TopTab.OUTPUT &&
                                            tab != TopTab.SETTINGS
                                        ) {
                                            viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                        }
                                        currentTab = tab
                                        if (tab == TopTab.SETTINGS) viewModel.refreshStorageUsage()
                                    }
                                },
                                icon = {
                                    if (isWorkflow) {
                                        BadgedBox(
                                            badge = {
                                                if (hasActionError) {
                                                    Badge(containerColor = MaterialTheme.colorScheme.error)
                                                } else if (pendingActionCount > 0) {
                                                    Badge { Text(pendingActionCount.toString()) }
                                                }
                                            }
                                        ) {
                                            com.example.ui.components.AnimatedSendJobIcon(
                                                tint = tabTint,
                                                stripeColor = MaterialTheme.colorScheme.surface,
                                                size = 20.dp,
                                                active = pendingActionCount > 0 || uiState.activeJob.running || activeStudioJobs.isNotEmpty(),
                                                contentDescription = label
                                            )
                                        }
                                    } else if (isOutput) {
                                        BadgedBox(
                                            badge = {
                                                if (uiState.activeJob.running || activeStudioJobs.isNotEmpty()) {
                                                    Badge(containerColor = tokens.topBarAccents.workflow)
                                                } else if (hasLatestOutput) {
                                                    Badge(containerColor = tokens.topBarAccents.output)
                                                }
                                            }
                                        ) {
                                            Icon(tab.icon, contentDescription = label, tint = tabTint, modifier = Modifier.size(20.dp))
                                        }
                                    } else {
                                        Icon(tab.icon, contentDescription = label, modifier = Modifier.size(20.dp))
                                    }
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
                                    )
                                },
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
                val showNavRail = experienceTier == com.example.data.prefs.AppExperienceTier.EXPERT ||
                    prefs.simpleShowBottomBar ||
                    activeModule != null ||
                    showAutopilot
                if (useRail && showNavRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        TopTab.entries.forEach { tab ->
                            val isWorkflow = tab == TopTab.WORKFLOW
                            val isOutput = tab == TopTab.OUTPUT
                            val selected = if (isWorkflow) {
                                showSmartActionCenter
                            } else {
                                !showAutopilot && activeModule == null && currentTab == tab
                            }
                            val label = stringResource(tab.labelRes)
                            val tokens = com.example.ui.theme.LocalUaoTokens.current
                            val tabTint = when {
                                isOutput -> tokens.topBarAccents.output
                                isWorkflow -> tokens.topBarAccents.workflow
                                selected -> MaterialTheme.colorScheme.onSecondaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    if (isWorkflow) {
                                        showSmartActionCenter = true
                                    } else {
                                        showAutopilot = false
                                        activeModule = null
                                        if (experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE &&
                                            tab != TopTab.DASHBOARD &&
                                            tab != TopTab.OUTPUT &&
                                            tab != TopTab.SETTINGS
                                        ) {
                                            viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                        }
                                        currentTab = tab
                                        if (tab == TopTab.SETTINGS) viewModel.refreshStorageUsage()
                                    }
                                },
                                icon = {
                                    if (isWorkflow) {
                                        BadgedBox(
                                            badge = {
                                                if (hasActionError) {
                                                    Badge(containerColor = MaterialTheme.colorScheme.error)
                                                } else if (pendingActionCount > 0) {
                                                    Badge { Text(pendingActionCount.toString()) }
                                                }
                                            }
                                        ) {
                                            com.example.ui.components.AnimatedSendJobIcon(
                                                tint = tabTint,
                                                stripeColor = MaterialTheme.colorScheme.surface,
                                                size = 22.dp,
                                                active = pendingActionCount > 0 || uiState.activeJob.running || activeStudioJobs.isNotEmpty(),
                                                contentDescription = label
                                            )
                                        }
                                    } else if (isOutput) {
                                        BadgedBox(
                                            badge = {
                                                if (uiState.activeJob.running || activeStudioJobs.isNotEmpty()) {
                                                    Badge(containerColor = tokens.topBarAccents.workflow)
                                                } else if (hasLatestOutput) {
                                                    Badge(containerColor = tokens.topBarAccents.output)
                                                }
                                            }
                                        ) {
                                            Icon(tab.icon, contentDescription = label, tint = tabTint)
                                        }
                                    } else {
                                        Icon(tab.icon, contentDescription = label)
                                    }
                                },
                                label = { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}")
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
                                            currentTab = TopTab.DASHBOARD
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

                            val topAccents = com.example.ui.theme.LocalUaoTokens.current.topBarAccents
                            val useVariedColors = prefs.variedIconColors
                            val uniformAccent = MaterialTheme.colorScheme.primary
                            fun resolveBtnAccent(distinct: Color): Color = if (useVariedColors) distinct else uniformAccent

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                val outputActive = currentTab == TopTab.OUTPUT && activeModule == null && !showAutopilot
                                val outputWorking = uiState.activeJob.running || activeStudioJobs.isNotEmpty()
                                val outputColor = if (outputWorking) resolveBtnAccent(topAccents.workflow) else resolveBtnAccent(topAccents.output)
                                TopBarActionIconButton(
                                    onClick = openOutputTab,
                                    accentColor = outputColor,
                                    highlighted = outputActive || hasLatestOutput || outputWorking,
                                    testTag = "top_output_button"
                                ) {
                                    BadgedBox(
                                        badge = {
                                            if (outputWorking) {
                                                Badge(containerColor = resolveBtnAccent(topAccents.workflow))
                                            } else if (hasLatestOutput) {
                                                Badge(containerColor = resolveBtnAccent(topAccents.output))
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AudioFile,
                                            contentDescription = when {
                                                outputWorking -> "Output · Travail en cours"
                                                latestOutputTrack != null -> "Output · Dernier morceau : ${latestOutputTrack.displayName}"
                                                else -> "Ouvrir Output"
                                            },
                                            tint = outputColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                val workflowHighlighted = pendingActionCount > 0 || hasActionError || showSmartActionCenter
                                val workflowColor = if (hasActionError) MaterialTheme.colorScheme.error else resolveBtnAccent(topAccents.workflow)
                                TopBarActionIconButton(
                                    onClick = { showSmartActionCenter = true },
                                    accentColor = workflowColor,
                                    highlighted = workflowHighlighted,
                                    testTag = "top_smart_action_center_button"
                                ) {
                                    BadgedBox(
                                        badge = {
                                            if (hasActionError) {
                                                Badge(containerColor = MaterialTheme.colorScheme.error)
                                            } else if (pendingActionCount > 0) {
                                                Badge(containerColor = workflowColor) {
                                                    Text(pendingActionCount.toString())
                                                }
                                            }
                                        }
                                    ) {
                                        com.example.ui.components.AnimatedSendJobIcon(
                                            tint = workflowColor,
                                            stripeColor = workflowColor.copy(alpha = 0.16f),
                                            size = 20.dp,
                                            active = pendingActionCount > 0 || uiState.activeJob.running || activeStudioJobs.isNotEmpty(),
                                            contentDescription = if (pendingActionCount > 0) {
                                                "Workflow ($pendingActionCount en attente)"
                                            } else {
                                                "Ouvrir Workflow"
                                            }
                                        )
                                    }
                                }

                                val playerColor = resolveBtnAccent(topAccents.floatingPlayer)
                                TopBarActionIconButton(
                                    onClick = {
                                        if (unifiedPlayerState.hasActiveTrack) {
                                            miniPlayerHidden = !miniPlayerHidden
                                        } else {
                                            android.widget.Toast.makeText(context, "Aucun morceau actif à afficher.", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    accentColor = playerColor,
                                    highlighted = showSmartFloatingButton,
                                    testTag = "top_toggle_floating_player_button"
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PictureInPictureAlt,
                                        contentDescription = if (showSmartFloatingButton) "Masquer le lecteur flottant" else "Afficher le lecteur flottant",
                                        tint = playerColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                val voiceColor = if (voiceState.listening) MaterialTheme.colorScheme.error else resolveBtnAccent(topAccents.voiceMic)
                                TopBarActionIconButton(
                                    onClick = triggerVoiceAssistant,
                                    accentColor = voiceColor,
                                    highlighted = voiceState.listening,
                                    testTag = "top_voice_mic_button"
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = if (voiceState.listening) "Assistant vocal en écoute" else "Assistant vocal",
                                        tint = voiceColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                val popupColor = if (playback.error != null) MaterialTheme.colorScheme.error else resolveBtnAccent(topAccents.smartPopup)
                                TopBarActionIconButton(
                                    onClick = { showSmartPopup = true },
                                    accentColor = popupColor,
                                    highlighted = showSmartPopup || playback.error != null,
                                    testTag = "top_smart_popup_button"
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = "Popup intelligent et confort audio",
                                        tint = popupColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                val quickColor = resolveBtnAccent(topAccents.quickAccess)
                                TopBarActionIconButton(
                                    onClick = { showQuickAccessPopup = true },
                                    accentColor = quickColor,
                                    highlighted = showQuickAccessPopup,
                                    testTag = "top_quick_access_button"
                                ) {
                                    com.example.ui.components.AnimatedBoltIcon(
                                        tint = quickColor,
                                        size = 20.dp,
                                        contentDescription = "Accès rapide et thèmes"
                                    )
                                }

                                val aiColor = resolveBtnAccent(topAccents.aiLauncher)
                                TopBarActionIconButton(
                                    onClick = { showAiLauncherPopup = true },
                                    accentColor = aiColor,
                                    highlighted = showAiLauncherPopup,
                                    testTag = "top_ai_launcher_button"
                                ) {
                                    com.example.ui.components.AnimatedAiSparkleIcon(
                                        tint = aiColor,
                                        size = 20.dp,
                                        contentDescription = "Lanceur IA UAO"
                                    )
                                }

                                val settingsActive = currentTab == TopTab.SETTINGS && activeModule == null && !showAutopilot
                                val settingsColor = resolveBtnAccent(topAccents.settings)
                                TopBarActionIconButton(
                                    onClick = {
                                        showAutopilot = false
                                        activeModule = null
                                        currentTab = TopTab.SETTINGS
                                        viewModel.refreshStorageUsage()
                                    },
                                    accentColor = settingsColor,
                                    highlighted = settingsActive,
                                    testTag = "top_settings_button"
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = "Ouvrir les réglages",
                                        tint = settingsColor,
                                        modifier = Modifier.size(20.dp)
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

                    // Live job progress is rendered as a floating 3-mode pop-up overlay at the top of the root BoxWithConstraints.

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val openModule: (ModuleType) -> Unit = { mod ->
                            when (mod) {
                                ModuleType.REPORTS -> { activeModule = null; currentTab = TopTab.REPORTS }
                                ModuleType.AI_CREATIVE -> { creativeInitialTab = 3; activeModule = mod }
                                ModuleType.MODEL_MANAGER -> { modelManagerInitialTab = 0; activeModule = mod }
                                ModuleType.HELP_ABOUT -> { helpAboutInitialTab = 0; activeModule = mod }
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
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, false) },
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
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, false) },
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
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, false) },
                                    onApplyAllActions = viewModel::applyAllRecommendedActions,
                                    canUndoAiAction = uiState.canUndoAiAction,
                                    onUndoAiAction = viewModel::undoLastAiAction,
                                    onOpenNextModule = openModule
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
                                    onApplyAction = { act -> viewModel.applyRecommendedAction(act, false) },
                                    onApplyAllActions = viewModel::applyAllRecommendedActions,
                                    canUndoAiAction = uiState.canUndoAiAction,
                                    onUndoAiAction = viewModel::undoLastAiAction,
                                    onOpenNextModule = openModule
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
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.COMPARE, activeTrack) },
                                    latestOutputTrackId = latestOutputTrack?.id,
                                    onOpenNextModule = openModule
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
                                    onApplySafeMergedTagsV7 = viewModel::applySafeMergedTagsV7,
                                    onOpenNextModule = openModule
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
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.FINGERPRINT, activeTrack) },
                                    onOpenNextModule = openModule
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
                                    onEmbedVerifyWatermarkV7 = viewModel::embedAndVerifyWatermarkV7,
                                    onOpenNextModule = openModule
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
                                    onContextualAuto = { viewModel.runContextualAutoForModule(ModuleType.EXPORT, activeTrack) },
                                    onOpenNextModule = openModule,
                                    onRunExportToSaf = { tr, uri -> viewModel.runExport(tr, uri) }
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
                                    onDuplicatePreset = viewModel::duplicatePreset,
                                    onOpenNextModule = openModule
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
                                    onRunAlbumAuto = viewModel::runAlbumBatchAuto,
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onOpenNextModule = openModule,
                                    onRunBatchToSaf = { uri -> viewModel.runBatchQueue(uri) }
                                )
                                ModuleType.AUDIO_EDITOR -> AudioEditorScreen(
                                    track = activeTrack,
                                    allTracks = tracks,
                                    analysis = uiState.latestAnalysis,
                                    playback = playback,
                                    aiState = aiState,
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onChangeTrack = { activeModule = null; currentTab = TopTab.LIBRARY },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onIndexOutputFile = viewModel::indexOutputFile,
                                    onSeekPlayback = viewModel::seekPlayback,
                                    onTogglePause = viewModel::togglePause,
                                    onPlayRegion = { path, label, sMs, eMs, loop ->
                                        viewModel.playRegion(path, label, sMs, eMs, loop, trackId = activeTrack?.id)
                                    },
                                    onSetRegionLoop = viewModel::setRegionLoop,
                                    onAskAi = { q -> viewModel.askModuleAi(ModuleType.AUDIO_EDITOR, q) },
                                    onClearAi = viewModel::clearAiState,
                                    onOpenNextModule = openModule,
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
                                    onOpenNextModule = openModule,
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
                                    onOpenNextModule = openModule,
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
                                    onOpenLlmCenter = openLlmCenter,
                                    onOpenNextModule = openModule
                                )
                                ModuleType.MODEL_MANAGER -> ModelManagerScreen(
                                    storage = viewModel.repository.storage,
                                    onBack = { activeModule = null },
                                    onMessage = viewModel::showMessage,
                                    initialTab = modelManagerInitialTab,
                                    onOpenAiCenter = openAiCenter,
                                    onOpenNextModule = openModule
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
                                    onBack = { activeModule = null },
                                    initialTab = helpAboutInitialTab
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
                                    onOpenNextModule = openModule,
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
                                    onOpenNextModule = openModule,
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
                                    onClearAi = viewModel::clearAiState,
                                    onOpenNextModule = openModule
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
                                    defaultProfile = artistProfiles.firstOrNull { it.isDefault } ?: artistProfiles.firstOrNull(),
                                    onOpenNextModule = openModule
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
                                    onBack = { activeModule = null },
                                    onRunAutoHq = activeTrack?.let { tr ->
                                        {
                                            viewModel.runAutoInternationalQuality(tr)
                                        }
                                    }
                                )
                                else -> {}
                            }
                        } else if (experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE &&
                            currentTab != TopTab.OUTPUT &&
                            currentTab != TopTab.SETTINGS
                        ) {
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
                                onOpenLlmCenter = openLlmCenter,
                                onRunAutoHq = { track, goal, format, onDone ->
                                    viewModel.runAutoInternationalQuality(track, goal, format, onDone)
                                },
                                onQuickExport = { track, format ->
                                    viewModel.quickExportTrack(track, format)
                                },
                                enabledQuickOptions = com.example.data.prefs.SimpleAiQuickOption.parseSet(prefs.simpleAiOptionsCsv),
                                latestOutputTrack = latestOutputTrack,
                                onTriggerVoice = triggerVoiceAssistant,
                                onOpenLibrary = {
                                    viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                    currentTab = TopTab.LIBRARY
                                },
                                onOpenLatestOutput = openLatestOutput,
                                onOpenModules = {
                                    viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                    currentTab = TopTab.MODULES
                                },
                                onOpenSettings = {
                                    showAutopilot = false
                                    activeModule = null
                                    currentTab = TopTab.SETTINGS
                                    viewModel.refreshStorageUsage()
                                },
                                onOpenStartupChooser = { forceShowOnboarding = true }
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
                                    },
                                    pendingActionCount = pendingActionCount,
                                    onOpenSmartAction = { showSmartActionCenter = true },
                                    playback = playback,
                                    onAnalyzeActiveTrack = { tr -> viewModel.analyzeSelected(tr) }
                                )
                                TopTab.OUTPUT -> OutputScreen(
                                    activeJob = uiState.activeJob,
                                    studioJobs = studioJobs,
                                    pendingActions = pendingSortedActions,
                                    latestOutcome = uiState.latestOutcome,
                                    latestOutputTrack = latestOutputTrack,
                                    tracks = tracks,
                                    currentlyPlayingPath = playback.activePath,
                                    isPlaying = playback.isPlaying,
                                    onCancelActiveJob = viewModel::cancelActiveJob,
                                    onOpenWorkflowCenter = { showSmartActionCenter = true },
                                    onPlayOutput = { path, name ->
                                        miniPlayerHidden = false
                                        viewModel.playFile(path, name, "B")
                                    },
                                    onSelectTrack = viewModel::selectTrack,
                                    onOpenModule = openModule,
                                    onOpenLibrary = {
                                        if (experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE) {
                                            viewModel.setAppExperienceTier(com.example.data.prefs.AppExperienceTier.EXPERT)
                                        }
                                        currentTab = TopTab.LIBRARY
                                    },
                                    onBack = if (experienceTier == com.example.data.prefs.AppExperienceTier.SIMPLE) {
                                        { currentTab = TopTab.DASHBOARD }
                                    } else null
                                )
                                TopTab.WORKFLOW -> Unit
                                TopTab.LIBRARY -> {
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
                                        onConvertAndExportToSaf = viewModel::exportAndCopyToSaf,
                                        onShowMessage = viewModel::showMessage,
                                        integratedPlayerSlot = null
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
                                    onOpenAutopilot = { showAutopilot = true },
                                    onPlayOutput = { path, name -> viewModel.playFile(path, name, "B") },
                                    onOpenNextModule = openModule
                                )
                                TopTab.SETTINGS -> OptionsScreen(
                                    prefs = prefs,
                                    storage = viewModel.repository.storage,
                                    storageUsage = uiState.storageUsage,
                                    tracks = tracks,
                                    watchedFolders = watchedFolders,
                                    artistProfiles = artistProfiles,
                                    onSaveUnifiedOptions = viewModel::saveUnifiedOptions,
                                    onSelectThemeId = viewModel::setThemeId,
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
                                    onOpenReports = { currentTab = TopTab.REPORTS },
                                    onOpenHelpAbout = { openModule(ModuleType.HELP_ABOUT) },
                                    onOpenAboutMe = {
                                        helpAboutInitialTab = 1
                                        activeModule = ModuleType.HELP_ABOUT
                                    },
                                    onMessage = viewModel::showMessage
                                )
                            }
                        }
                    }

                }
            }
        }

        // Floating 3-mode Top Job Pop-up (Mode bouton / Mode petit / Mode grand)
        if (!showFullscreenPlayer) {
            com.example.ui.components.TopJobPopupOverlay(
                activeJob = uiState.activeJob,
                studioJobs = studioJobs,
                onCancelActiveJob = viewModel::cancelActiveJob,
                onCancelStudioJob = { id -> com.example.core.jobs.StudioJobManager.cancel(id) },
                onOpenProgressCenter = { showSmartProgressCenter = true },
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
                modifier = Modifier.align(Alignment.TopCenter)
            )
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
                floatingPlayerVisible = showSmartFloatingButton,
                onToggleFloatingPlayer = {
                    if (unifiedPlayerState.hasActiveTrack) {
                        miniPlayerHidden = !miniPlayerHidden
                    } else {
                        miniPlayerHidden = false
                        showFullscreenPlayer = true
                    }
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
                onOpenSmartPopup = { showSmartPopup = true },
                onQuickExport = { fmt ->
                    viewModel.quickExportTrack(activeTrack, fmt)
                },
                onRunAutoHq = {
                    val tr = activeTrack
                    if (tr != null) {
                        showAutopilot = false
                        viewModel.runAutoInternationalQuality(tr)
                    } else {
                        activeModule = ModuleType.MASTER
                    }
                },
                onOpenSmartAction = { showSmartActionCenter = true },
                onOpenSmartProgress = { showSmartProgressCenter = true },
                onTriggerVoice = triggerVoiceAssistant,
                latestOutputTrack = latestOutputTrack,
                onOpenLatestOutput = openLatestOutput,
                pendingActionCount = pendingActionCount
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

    if (showVoiceDialog) {
        com.example.ui.dialogs.VoiceAssistantDialog(
            voiceManager = voiceManager,
            voiceState = voiceState,
            onDismiss = { showVoiceDialog = false }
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

    if (prefsReady && !splashDone) {
        MfthSplashOverlay(
            visible = true,
            reducedMotion = !prefs.animatedIconsEnabled || prefs.ecoPowerMode,
            onFinished = { splashDone = true }
        )
    }

    if ((prefsReady && splashDone && launchChooserReady && !onboardingDismissed) || forceShowOnboarding) {
        FirstLaunchOnboardingDialog(
            initialPrefs = prefs,
            onComplete = { userName, studio, tier, ecoPower, simpleOptions, showBottomBarInSimple ->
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
                viewModel.setSimpleAiOptions(simpleOptions, showBottomBarInSimple)
                viewModel.setEcoPowerMode(ecoPower)
                if (tier == com.example.data.prefs.AppExperienceTier.SIMPLE) {
                    showAutopilot = false
                    activeModule = null
                    currentTab = TopTab.DASHBOARD
                }
                onboardingDismissed = true
                forceShowOnboarding = false
                splashDone = true
            },
            onSkipWithDefaults = {
                onboardingDismissed = true
                forceShowOnboarding = false
                splashDone = true
            }
        )
    }

    if (showSmartActionCenter) {
        com.example.ui.components.SmartActionCenterDialog(
            onDismiss = { showSmartActionCenter = false },
            onApplyEntry = { entry ->
                viewModel.executeWorkflowEntries(listOf(entry))
                showSmartActionCenter = false
            },
            onApplyAllPending = { pendingList ->
                viewModel.executeWorkflowEntries(pendingList)
                showSmartActionCenter = false
            },
            activeTrackName = activeTrack?.displayName,
            onQuickLaunchModule = { mod ->
                showAutopilot = false
                activeModule = mod
            },
            onRunAutoHq = activeTrack?.let { tr ->
                {
                    showAutopilot = false
                    viewModel.runAutoInternationalQuality(tr)
                }
            }
        )
    }

    if (showSmartProgressCenter) {
        com.example.ui.components.SmartProgressCenterDialog(
            onDismiss = { showSmartProgressCenter = false }
        )
    }
}

@Composable
private fun TopBarActionIconButton(
    onClick: () -> Unit,
    accentColor: Color,
    highlighted: Boolean,
    testTag: String,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = if (highlighted) 0.22f else 0.12f))
                .then(
                    if (highlighted) {
                        Modifier.border(1.dp, accentColor.copy(alpha = 0.7f), CircleShape)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}
