package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AiUiState
import com.example.core.ai.SmartAutoEngine
import com.example.core.ai.SmartAutoPriority
import com.example.core.intelligence.PlatformComplianceEvaluator
import com.example.core.intelligence.PlatformFitStatus
import com.example.core.intelligence.SmartIntelligenceOrchestrator
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.MasteringPlatformTarget
import com.example.core.models.ModuleType
import com.example.core.models.PlatformCategory
import com.example.core.playback.PlaybackState
import com.example.core.reports.UaoTxtReportBuilder
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyzeScreen(
    track: AudioTrackItem?,
    analysis: AnalysisResult?,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onRunAnalyze: () -> Unit,
    onPlay: () -> Unit,
    onOpenNextModule: (ModuleType) -> Unit,
    playback: PlaybackState = PlaybackState(),
    storage: UaoStorageManager? = null,
    onMessage: (String) -> Unit = {},
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    onUpdateActionParam: (String, String, Float?, Boolean?) -> Unit = { _, _, _, _ -> },
    onPreviewAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAllActions: (List<com.example.core.ai.AiRecommendedAction>) -> Unit = {},
    canUndoAiAction: Boolean = false,
    onUndoAiAction: () -> Unit = {},
    onSuggestCleanSetup: ((String) -> Unit)? = null,
    onApplyCleanSuggestion: (() -> Unit)? = null,
    onSuggestMasterSetup: ((String) -> Unit)? = null,
    onApplyMasterSuggestion: (() -> Unit)? = null,
    onSelectPlatformForMaster: ((MasteringPlatformTarget) -> Unit)? = null
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Cockpit Complet (Analyze + Visualizer), 1 = Visualiseur & Spectre, 2 = IA & Actions
    var visualizerLightMode by remember { mutableStateOf(true) }

    // Global Platforms Comparison state (placed AT THE TOP with expand/collapse + rich multi-selection)
    var platformsExpanded by remember { mutableStateOf(true) }
    var selectedPlatformCategory by remember { mutableStateOf(PlatformCategory.ALL) }
    var selectedPlatforms by remember {
        mutableStateOf(PlatformComplianceEvaluator.defaultSelectedTargets)
    }

    val txtExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val a = analysis ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            try {
                val txt = UaoTxtReportBuilder.formatAnalysisReport(a)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(txt.toByteArray(Charsets.UTF_8))
                }
                onMessage("TXT analysis report saved.")
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "ANALYZE", "Export rapport TXT échoué: ${e.message}", e)
                onMessage("TXT export failed: ${e.message}")
            }
        }
    }

    val playheadFraction = if (
        analysis != null &&
        playback.activePath == analysis.filePath &&
        playback.durationMs > 0
    ) {
        (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
    } else null

    val scoreSummary = remember(analysis) { analysis?.let { SmartIntelligenceOrchestrator.score(it) } }
    val smartRec = remember(analysis, track?.id) { analysis?.let { SmartAutoEngine.analyzeAndRecommend(it, track) } }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "01 · Analyze & Visualizer",
            subtitle = "LOUDNESS BS.1770-4 · TRUE PEAK 4× · VISUALIZER STUDIO FFT-1024",
            onBack = onBack
        )

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val isWide = maxWidth >= 700.dp

            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 940.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. GLOBAL PLATFORMS COMPARISON PANEL AT THE TOP (Expandable / Collapsible + Multi-Selection)
                item {
                    GlobalPlatformsTopComparisonPanel(
                        analysis = analysis,
                        expanded = platformsExpanded,
                        onToggleExpanded = { platformsExpanded = !platformsExpanded },
                        selectedCategory = selectedPlatformCategory,
                        onSelectCategory = { selectedPlatformCategory = it },
                        selectedPlatforms = selectedPlatforms,
                        onUpdateSelectedPlatforms = { selectedPlatforms = it },
                        onSelectPlatformForMaster = onSelectPlatformForMaster
                    )
                }

                // 2. Active Track & Quick Run Actions
                item {
                    ActiveTrackBanner(track = track, onChangeTrack = onChangeTrack)
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onRunAnalyze,
                            enabled = track != null,
                            shape = RoundedCornerShape(12.dp),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("run_analyze_button")
                        ) {
                            Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (analysis == null) "Lancer l'analyse" else "Ré-analyser",
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        FilledTonalButton(
                            onClick = onPlay,
                            enabled = track != null,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("analyze_play_button")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Lire la piste", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Écouter", maxLines = 1)
                        }
                    }
                }

                // 3. Contextual Auto Banner
                item {
                    ContextualAutoModuleCard(
                        moduleTitle = "Analyze",
                        suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.ANALYZE },
                        onRunAuto = onContextualAuto
                    )
                }

                // 4. Unified Cockpit Selector Tabs
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            shape = RoundedCornerShape(12.dp),
                            label = { Text("Cockpit", maxLines = 1, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.Dashboard, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (selectedTab == 0) "Sélectionné" else "Non sélectionné" }
                                .testTag("analyze_tab_overview")
                        )
                        FilterChip(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            shape = RoundedCornerShape(12.dp),
                            label = { Text("Spectre & Live", maxLines = 1, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier
                                .weight(1.1f)
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (selectedTab == 1) "Sélectionné" else "Non sélectionné" }
                                .testTag("analyze_tab_spectrum")
                        )
                        FilterChip(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            shape = RoundedCornerShape(12.dp),
                            label = { Text("IA & Actions", maxLines = 1, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (selectedTab == 2) "Sélectionné" else "Non sélectionné" }
                                .testTag("analyze_tab_ai")
                        )
                    }
                }

                when (selectedTab) {
                    // TAB 0: UNIFIED COCKPIT (ALL INFORMATION TOGETHER: HEALTH + VISUALIZER STUDIO + WAVEFORM + SPECTRUM + METRICS + DIAGNOSTICS + SPECS)
                    0 -> {
                        if (analysis == null) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Default.Analytics,
                                    title = "Prêt pour l'inspection technique complète",
                                    subtitle = "Lancez « Analyser » pour obtenir LUFS, True Peak 4×, LRA, phase stéréo, clipping, silences, spectre FFT 10 bandes et conformité aux 18 plateformes mondiales."
                                )
                            }
                        } else {
                            val s = scoreSummary ?: SmartIntelligenceOrchestrator.score(analysis)
                            val rec = smartRec ?: SmartAutoEngine.analyzeAndRecommend(analysis, track)

                            // Audio Health Score & 1-Tap AI Actions
                            item {
                                HealthScoreCockpitCard(
                                    overallScore = s.overallScore,
                                    loudnessScore = s.loudnessScore,
                                    peakSafetyScore = s.peakSafetyScore,
                                    stereoScore = s.stereoScore,
                                    signalProfile = rec.signalProfile,
                                    warningsCount = rec.warnings.size,
                                    confidencePercent = rec.confidencePercent,
                                    onAutoClean = onSuggestCleanSetup?.let { fn ->
                                        {
                                            selectedTab = 2
                                            fn("Nettoyage intelligent selon l'analyse")
                                        }
                                    },
                                    onAutoMaster = onSuggestMasterSetup?.let { fn ->
                                        {
                                            selectedTab = 2
                                            fn("Auto-Master streaming adapté aux mesures")
                                        }
                                    }
                                )
                            }

                            // 4 Live Level Meter Bars + Complete 8-KPI Studio Grid
                            item {
                                LevelMetersCockpitCard(analysis)
                            }
                            item {
                                CompleteKpiGrid(analysis)
                            }
                        }

                        // Integrated Visualizer Studio (LIVE FFT-1024, Oscilloscope, Vectorscope, Peak/RMS/Corr, Track Envelope)
                        item {
                            EmbeddedVisualizerStudioPanel(
                                track = track,
                                lightMode = visualizerLightMode,
                                onToggleLightMode = { visualizerLightMode = it },
                                isWide = isWide,
                                showHeaderActions = true,
                                onOpenLiveConsole = { onOpenNextModule(ModuleType.LIVE_CONSOLE) },
                                onOpenFullVisualizer = { onOpenNextModule(ModuleType.VISUALIZER_STUDIO) }
                            )
                        }

                        if (analysis != null) {
                            // Measured 10-band FFT Spectrum
                            item {
                                SpectrumCanvas(bandsDbA = analysis.spectrumBandsDb, labelA = "Spectre FFT 10 bandes (mesuré)")
                            }

                            // Interactive High-Res Waveform
                            item {
                                InteractiveMeasuredWaveformSection(
                                    analysis = analysis,
                                    durationMs = track?.durationMs ?: analysis.durationMs,
                                    trackId = track?.id,
                                    playheadFraction = playheadFraction
                                )
                            }

                            // Diagnostics / Issues
                            item {
                                DiagnosticsIssuesCard(analysis)
                            }

                            // Silence regions
                            if (analysis.silenceRegions.isNotEmpty()) {
                                item {
                                    SilenceRegionsCard(
                                        analysis = analysis,
                                        onTrimSilences = { onOpenNextModule(ModuleType.CLEANING) }
                                    )
                                }
                            }

                            // Full Technical Metadata Specs + Export/Share TXT
                            item {
                                TechnicalSpecsCard(analysis)
                            }
                            item {
                                ExportAnalyzeTxtRow(
                                    analysis = analysis,
                                    storage = storage,
                                    onLaunchExport = { base -> txtExporter.launch("${base}_analysis.txt") }
                                )
                            }
                        }

                        item {
                            ModuleInterconnectStrip(
                                targets = listOf(
                                    ModuleType.CLEANING to "Cleaning",
                                    ModuleType.MASTER to "Master V9",
                                    ModuleType.ENHANCE to "Enhance",
                                    ModuleType.COMPARE to "Compare",
                                    ModuleType.VISUALIZER_STUDIO to "Visualizer (24)",
                                    ModuleType.LIVE_CONSOLE to "Console LIVE",
                                    ModuleType.VOCAL_STUDIO to "Vocal Studio",
                                    ModuleType.FINGERPRINT to "Fingerprint",
                                    ModuleType.WATERMARK to "Watermark",
                                    ModuleType.METADATA to "Metadata",
                                    ModuleType.EXPORT to "Export"
                                ),
                                onOpenModule = onOpenNextModule
                            )
                        }
                    }

                    // TAB 1: FOCUSED VISUALIZER STUDIO & SPECTRUM
                    1 -> {
                        item {
                            EmbeddedVisualizerStudioPanel(
                                track = track,
                                lightMode = visualizerLightMode,
                                onToggleLightMode = { visualizerLightMode = it },
                                isWide = isWide,
                                showHeaderActions = true,
                                onOpenLiveConsole = { onOpenNextModule(ModuleType.LIVE_CONSOLE) },
                                onOpenFullVisualizer = { onOpenNextModule(ModuleType.VISUALIZER_STUDIO) }
                            )
                        }

                        if (analysis == null) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Default.GraphicEq,
                                    title = "Spectre & Spécifications hors ligne en attente",
                                    subtitle = "Le Visualiseur temps réel est actif ci-dessus. Appuyez sur « Lancer l'analyse » pour afficher le spectre FFT 10 bandes mesuré, la forme d'onde HD et les métadonnées."
                                )
                            }
                        } else {
                            item {
                                SpectrumCanvas(bandsDbA = analysis.spectrumBandsDb, labelA = "Spectre FFT 10 bandes")
                            }
                            item {
                                InteractiveMeasuredWaveformSection(
                                    analysis = analysis,
                                    durationMs = track?.durationMs ?: analysis.durationMs,
                                    trackId = track?.id,
                                    playheadFraction = playheadFraction
                                )
                            }
                            item {
                                LevelMetersCockpitCard(analysis)
                            }
                            if (analysis.silenceRegions.isNotEmpty()) {
                                item {
                                    SilenceRegionsCard(
                                        analysis = analysis,
                                        onTrimSilences = { onOpenNextModule(ModuleType.CLEANING) }
                                    )
                                }
                            }
                            item {
                                TechnicalSpecsCard(analysis)
                            }
                            item {
                                ExportAnalyzeTxtRow(
                                    analysis = analysis,
                                    storage = storage,
                                    onLaunchExport = { base -> txtExporter.launch("${base}_analysis.txt") }
                                )
                            }
                        }
                    }

                    // TAB 2: IA & ACTIONS
                    else -> {
                        if (smartRec != null) {
                            item {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                        .testTag("smart_auto_recommendation_card"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("SMART AUTO · PRIORITÉS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            Text("${smartRec.confidencePercent}% · ${smartRec.signalProfile}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(smartRec.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                        Text(
                                            "Preset sûr : ${smartRec.suggestedPresetId} · Cible : ${"%.0f".format(smartRec.suggestedTargetLufs)} LUFS",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NominalGreen
                                        )
                                        smartRec.rankedActions.forEach { action ->
                                            val badgeColor = when (action.priority) {
                                                SmartAutoPriority.CRITICAL -> MaterialTheme.colorScheme.error
                                                SmartAutoPriority.HIGH -> PeakAmber
                                                SmartAutoPriority.NORMAL -> MaterialTheme.colorScheme.primary
                                                SmartAutoPriority.INFO -> NominalGreen
                                            }
                                            val jumpModule = resolveModuleFromHint(action.moduleHint)
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalAlignment = Alignment.Top
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(4.dp))
                                                                .background(badgeColor.copy(alpha = 0.14f))
                                                                .border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                                        ) {
                                                            Text(action.priority.name, style = MaterialTheme.typography.labelSmall, color = badgeColor)
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(action.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                                            Text("${action.moduleHint} — ${action.reason}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        }
                                                    }
                                                    if (jumpModule != null) {
                                                        OutlinedButton(
                                                            onClick = { onOpenNextModule(jumpModule) },
                                                            shape = RoundedCornerShape(10.dp),
                                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                                        ) {
                                                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                            Spacer(Modifier.width(6.dp))
                                                            Text("Ouvrir ${jumpModule.title}")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            UaoAiAssistantCard(
                                module = ModuleType.ANALYZE,
                                aiState = aiState,
                                quickPrompts = listOf(
                                    "Diagnostiquer les mesures",
                                    "Auto-Clean adapté aux défauts",
                                    "Auto-Master streaming",
                                    "Que corriger avant master ?",
                                    "Optimiser pour voix / podcast"
                                ),
                                onAsk = onAskAi,
                                onClear = onClearAi,
                                onSuggestCleanSetup = onSuggestCleanSetup,
                                onApplyCleanSuggestion = onApplyCleanSuggestion,
                                onSuggestMasterSetup = onSuggestMasterSetup,
                                onApplyMasterSuggestion = onApplyMasterSuggestion,
                                onUpdateActionParam = onUpdateActionParam,
                                onPreviewAction = onPreviewAction,
                                onApplyAction = onApplyAction,
                                onApplyAllActions = onApplyAllActions,
                                canUndoAiAction = canUndoAiAction,
                                onUndoAiAction = onUndoAiAction
                            )
                        }
                        item {
                            ModuleInterconnectStrip(
                                targets = listOf(
                                    ModuleType.CLEANING to "Cleaning",
                                    ModuleType.MASTER to "Master V9",
                                    ModuleType.ENHANCE to "Enhance",
                                    ModuleType.COMPARE to "Compare",
                                    ModuleType.VISUALIZER_STUDIO to "Visualizer",
                                    ModuleType.EXPORT to "Export"
                                ),
                                onOpenModule = onOpenNextModule
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlobalPlatformsTopComparisonPanel(
    analysis: AnalysisResult?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    selectedCategory: PlatformCategory,
    onSelectCategory: (PlatformCategory) -> Unit,
    selectedPlatforms: Set<MasteringPlatformTarget>,
    onUpdateSelectedPlatforms: (Set<MasteringPlatformTarget>) -> Unit,
    onSelectPlatformForMaster: ((MasteringPlatformTarget) -> Unit)?
) {
    val visibleCategoryTargets = remember(selectedCategory) {
        PlatformComplianceEvaluator.targetsForCategory(selectedCategory)
    }
    val evaluatedTargets = remember(selectedPlatforms, selectedCategory, analysis) {
        val base = if (selectedCategory == PlatformCategory.ALL) {
            MasteringPlatformTarget.entries.filter { it in selectedPlatforms }
        } else {
            MasteringPlatformTarget.entries.filter { it.category == selectedCategory && it in selectedPlatforms }
        }
        base.map { PlatformComplianceEvaluator.evaluate(it, analysis) }
    }
    val compliantCount = remember(evaluatedTargets, analysis) {
        if (analysis == null) 0 else evaluatedTargets.count { it.status == PlatformFitStatus.COMPLIANT }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("analyze_world_platforms_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Clickable Top Header with Expand/Collapse ("Rétrécir" / "Agrandir")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .testTag("analyze_platforms_toggle_button"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PLATEFORMES MONDIALES (${selectedPlatforms.size}/${MasteringPlatformTarget.entries.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = if (analysis != null) {
                                "$compliantCount/${evaluatedTargets.size} conformes · LUFS ${"%.1f".format(analysis.lufsIntegrated)} · TP ${"%.2f".format(analysis.truePeakDbtp)} dBTP"
                            } else {
                                "Streaming, Club/DJ, Broadcast TV/Ciné & Podcast — touchez pour ${if (expanded) "rétrécir" else "agrandir"}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (expanded) "Rétrécir" else "Agrandir",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Icon(
                            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (expanded) "Rétrécir le panneau plateformes" else "Agrandir le panneau plateformes",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Collapsed Compact Strip ("rétréci")
            if (!expanded) {
                if (evaluatedTargets.isEmpty()) {
                    Text(
                        text = "Aucune plateforme sélectionnée. Appuyez sur Agrandir pour choisir vos cibles.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(evaluatedTargets, key = { it.target.name }) { ev ->
                            val badgeColor = platformStatusColor(ev.status)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = badgeColor.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.40f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = ev.target.shortCode,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = ev.statusBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeColor
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Expanded Full Interactive Comparison ("agrandi")
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Category Tabs
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(PlatformCategory.entries, key = { it.name }) { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { onSelectCategory(cat) },
                                shape = RoundedCornerShape(10.dp),
                                label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("platform_cat_${cat.name.lowercase()}")
                            )
                        }
                    }

                    // Multi-selection Bulk Controls
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            OutlinedButton(
                                onClick = {
                                    onUpdateSelectedPlatforms(
                                        selectedPlatforms + visibleCategoryTargets
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("platforms_select_all_button")
                            ) {
                                Text("Tout sélect. (${visibleCategoryTargets.size})", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        item {
                            OutlinedButton(
                                onClick = {
                                    onUpdateSelectedPlatforms(PlatformComplianceEvaluator.defaultSelectedTargets)
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("platforms_select_essentials_button")
                            ) {
                                Text("Essentiels (6)", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        item {
                            OutlinedButton(
                                onClick = {
                                    onUpdateSelectedPlatforms(selectedPlatforms - visibleCategoryTargets.toSet())
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("platforms_clear_button")
                            ) {
                                Text("Tout désélect.", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // Platform Multi-Selection Chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        visibleCategoryTargets.forEach { target ->
                            val isChecked = target in selectedPlatforms
                            FilterChip(
                                selected = isChecked,
                                onClick = {
                                    onUpdateSelectedPlatforms(
                                        if (isChecked) selectedPlatforms - target else selectedPlatforms + target
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                leadingIcon = if (isChecked) {
                                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                } else null,
                                label = {
                                    Text(
                                        "${target.shortCode} (${"%.0f".format(target.targetLufs)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("platform_pick_${target.name.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    if (evaluatedTargets.isEmpty()) {
                        Text(
                            text = "Sélectionnez au moins une plateforme ci-dessus pour afficher sa fiche technique complète.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            evaluatedTargets.forEach { ev ->
                                val target = ev.target
                                val statusColor = platformStatusColor(ev.status)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.38f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("platform_detail_${target.name.lowercase()}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = target.label,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = MaterialTheme.colorScheme.surfaceVariant
                                                    ) {
                                                        Text(
                                                            text = target.region,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "Cible ${"%.1f".format(target.targetLufs)} LUFS · Plafond ${"%.1f".format(target.ceilingDbtp)} dBTP · ${ev.lraFitLabel}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(statusColor.copy(alpha = 0.14f))
                                                    .border(1.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = ev.statusBadge,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = statusColor
                                                )
                                            }
                                        }

                                        if (analysis != null) {
                                            val gainTxt = ev.estimatedNormalizationGainDb?.let { g ->
                                                when {
                                                    abs(g) < 0.2 -> "Gain plateforme : ~0 dB (aucune réduction majeure)"
                                                    g < 0.0 -> "Normalisation plateforme : ${"%.1f".format(g)} dB appliqués à la lecture"
                                                    else -> "Marge disponible : +${"%.1f".format(g)} dB vers cible"
                                                }
                                            } ?: ""
                                            val tpTxt = ev.truePeakMarginDb?.let { m ->
                                                if (m >= 0.0) "Marge True Peak : +${"%.2f".format(m)} dB" else "Dépassement True Peak : ${"%.2f".format(-m)} dB"
                                            } ?: ""
                                            Text(
                                                text = "$gainTxt · $tpTxt",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }

                                        if (target.codecNote.isNotBlank()) {
                                            Text(
                                                text = "Codec / Format : ${target.codecNote}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (target.normalizationRule.isNotBlank()) {
                                            Text(
                                                text = "Comportement : ${target.normalizationRule}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        if (onSelectPlatformForMaster != null) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End
                                            ) {
                                                FilledTonalButton(
                                                    onClick = { onSelectPlatformForMaster(target) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("platform_master_${target.name.lowercase()}")
                                                ) {
                                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                                    Spacer(Modifier.width(5.dp))
                                                    Text("Cibler dans Master V9", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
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
private fun platformStatusColor(status: PlatformFitStatus) = when (status) {
    PlatformFitStatus.COMPLIANT -> NominalGreen
    PlatformFitStatus.TRUE_PEAK_HIGH -> MaterialTheme.colorScheme.error
    PlatformFitStatus.LOUDNESS_DELTA, PlatformFitStatus.LRA_OUT_OF_RANGE -> PeakAmber
    PlatformFitStatus.UNANALYZED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun HealthScoreCockpitCard(
    overallScore: Int,
    loudnessScore: Int,
    peakSafetyScore: Int,
    stereoScore: Int,
    signalProfile: String,
    warningsCount: Int,
    confidencePercent: Int,
    onAutoClean: (() -> Unit)?,
    onAutoMaster: (() -> Unit)?
) {
    val scoreColor = when {
        overallScore >= 85 -> NominalGreen
        overallScore >= 65 -> PeakAmber
        else -> MaterialTheme.colorScheme.error
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, scoreColor.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .testTag("analyze_health_score_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SCORE SANTÉ AUDIO", style = MaterialTheme.typography.labelSmall, color = scoreColor, modifier = Modifier.semantics { heading() })
                    Text(
                        "$overallScore/100 · $signalProfile",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "$warningsCount alerte(s) · Confiance $confidencePercent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(scoreColor.copy(alpha = 0.16f))
                        .border(1.5.dp, scoreColor, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "$overallScore",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = scoreColor
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScoreMiniPill("Loudness", loudnessScore, Modifier.weight(1f))
                ScoreMiniPill("Crêtes", peakSafetyScore, Modifier.weight(1f))
                ScoreMiniPill("Stéréo", stereoScore, Modifier.weight(1f))
            }
            if (onAutoClean != null || onAutoMaster != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onAutoClean != null) {
                        FilledTonalButton(
                            onClick = onAutoClean,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.30f)),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analyze_quick_ai_clean")
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Auto-Clean IA", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (onAutoMaster != null) {
                        Button(
                            onClick = onAutoMaster,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analyze_quick_ai_master")
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Auto-Master", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LevelMetersCockpitCard(a: AnalysisResult) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("BARRES DE NIVEAU MESURÉES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            LevelMeterBar("SAMPLE PEAK (dBFS)", a.samplePeakDbfs)
            LevelMeterBar("TRUE PEAK 4× (dBTP)", a.truePeakDbtp)
            LevelMeterBar("RMS LEVEL (dBFS)", a.rmsDbfs)
            LevelMeterBar("LOUDNESS INTÉGRÉ (LUFS)", a.lufsIntegrated, minDb = -48.0, maxDb = 0.0)
        }
    }
}

@Composable
private fun CompleteKpiGrid(a: AnalysisResult) {
    val balanceStatus = when {
        abs(a.stereoBalanceDb) < 0.3 -> stringResource(R.string.analyze_balance_centered)
        a.stereoBalanceDb < 0.0 -> stringResource(R.string.analyze_balance_left)
        else -> stringResource(R.string.analyze_balance_right)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile(
                "LUFS intégré",
                "%.1f".format(a.lufsIntegrated),
                Modifier.weight(1f),
                stringResource(R.string.analyze_lufs_sub_fmt, a.lufsShortTermMax, a.lufsMomentaryMax)
            )
            MetricTile(
                "True Peak 4×",
                "%.2f dBTP".format(a.truePeakDbtp),
                Modifier.weight(1f),
                "Sample ${"%.2f dBFS".format(a.samplePeakDbfs)}",
                accentColor = if (a.truePeakDbtp > -0.3) MaterialTheme.colorScheme.error else PeakAmber
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile("Niveau RMS", "%.1f dBFS".format(a.rmsDbfs), Modifier.weight(1f), "Crest ${"%.1f dB".format(a.crestFactorDb)}")
            MetricTile("Plage LRA", "%.1f LU".format(a.loudnessRangeLu), Modifier.weight(1f), "Dynamique")
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile(
                "Écrêtage",
                "${a.clippingSamples}",
                Modifier.weight(1f),
                "${a.clippingEvents} événement(s)",
                accentColor = if (a.clippingSamples > 0) MaterialTheme.colorScheme.error else NominalGreen
            )
            MetricTile(
                "Phase stéréo",
                "%.2f".format(a.stereoCorrelation),
                Modifier.weight(1f),
                if (a.stereoCorrelation >= 0) "Compatible mono" else "Risque phase",
                accentColor = if (a.stereoCorrelation < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile(
                stringResource(R.string.analyze_balance_lr),
                "%+.1f dB".format(a.stereoBalanceDb),
                Modifier.weight(1f).testTag("analyze_balance_tile"),
                balanceStatus,
                accentColor = if (abs(a.stereoBalanceDb) >= 1.5) PeakAmber else NominalGreen
            )
            MetricTile(
                "Offset DC",
                formatDb(a.dcOffsetDb, "dBFS"),
                Modifier.weight(1f),
                "Linéaire ${"%.4f".format(a.dcOffsetLinear)}",
                accentColor = if (a.dcOffsetDb > -45.0) PeakAmber else NominalGreen
            )
        }
    }
}

@Composable
private fun InteractiveMeasuredWaveformSection(
    analysis: AnalysisResult,
    durationMs: Long,
    trackId: Long?,
    playheadFraction: Float?
) {
    val waveData = remember(analysis.waveformPeaks, durationMs) {
        com.example.core.audio.HighResWaveformData.fromPeaksOnly(
            peaks = analysis.waveformPeaks,
            durationMs = durationMs
        )
    }
    var inspectRegion by remember(trackId) {
        mutableStateOf(com.example.core.audio.WaveformRegion.FULL)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (playheadFraction != null) "FORME D'ONDE INTERACTIVE · TÊTE DE LECTURE EN DIRECT" else "FORME D'ONDE INTERACTIVE (ZOOM & SÉLECTION)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        com.example.ui.components.HighResWaveformView(
            waveform = waveData,
            region = inspectRegion,
            onRegionChange = { inspectRegion = it },
            playheadFraction = playheadFraction,
            canvasHeight = 136.dp,
            initialToolMode = com.example.ui.components.WaveformToolMode.PAN,
            emptyMessage = "Aucune enveloppe audio disponible."
        )
    }
}

@Composable
private fun DiagnosticsIssuesCard(a: AnalysisResult) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("DIAGNOSTICS & ANOMALIES (${a.issues.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            a.issues.forEach { issue ->
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val isNominal = issue.startsWith("Nominal")
                    Icon(
                        imageVector = if (isNominal) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = if (isNominal) NominalGreen else PeakAmber,
                        modifier = Modifier.size(16.dp).padding(top = 2.dp)
                    )
                    Text(issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun SilenceRegionsCard(
    analysis: AnalysisResult,
    onTrimSilences: () -> Unit
) {
    val totalSilenceMs = analysis.silenceRegions.sumOf { it.durationMs }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("ZONES DE SILENCE (${analysis.silenceRegions.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text("Total : $totalSilenceMs ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            analysis.silenceRegions.take(8).forEach { r ->
                Text(
                    "${formatDuration(r.startMs)} → ${formatDuration(r.endMs)}  (${r.durationMs} ms)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            OutlinedButton(
                onClick = onTrimSilences,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Aller au Cleaning (Trim Silences)")
            }
        }
    }
}

@Composable
private fun TechnicalSpecsCard(a: AnalysisResult) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("SPÉCIFICATIONS TECHNIQUES COMPLÈTES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TechRow("Format", a.format)
            TechRow("Codec", a.codec)
            TechRow("Mode source", a.containerDetails)
            TechRow("Durée", "${formatDuration(a.durationMs)} (${a.durationMs} ms)")
            TechRow("Fréquence", "${a.sampleRate} Hz")
            TechRow("Profondeur", if (a.bitDepth > 0) "${a.bitDepth}-bit" else "Non disponible")
            TechRow("Canaux", when {
                a.channels <= 0 -> "Non disponible"
                a.channels == 1 -> "1 (Mono)"
                a.channels == 2 -> "2 (Stéréo)"
                else -> "${a.channels} ch"
            })
            TechRow("Débit", if (a.bitrateKbps > 0) "${a.bitrateKbps} kbps" else "Non disponible")
            TechRow("Taille", formatBytes(a.sizeBytes))
            TechRow("Offset DC", "${formatDb(a.dcOffsetDb, "dBFS")} (${"%.4f".format(a.dcOffsetLinear)})")
            TechRow("Clips / Évén.", "${a.clippingSamples} / ${a.clippingEvents}")
            TechRow("SHA-256", a.sha256.take(28) + "…")
        }
    }
}

@Composable
private fun ExportAnalyzeTxtRow(
    analysis: AnalysisResult,
    storage: UaoStorageManager?,
    onLaunchExport: (String) -> Unit
) {
    val context = LocalContext.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                val base = PathSecurity.sanitizeBaseName(analysis.fileName)
                onLaunchExport(base)
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_analysis_txt_button")
        ) {
            Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Export TXT", maxLines = 1)
        }
        if (storage != null) {
            OutlinedButton(
                onClick = {
                    runCatching {
                        val txt = UaoTxtReportBuilder.formatAnalysisReport(analysis)
                        val file = storage.writeTextReportFile("analysis_${PathSecurity.sanitizeBaseName(analysis.fileName)}", txt)
                        val intent = storage.buildShareIntent(file, "text/plain")
                        context.startActivity(Intent.createChooser(intent, "Partager le rapport TXT"))
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("share_analysis_txt_button")
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Partager TXT", maxLines = 1)
            }
        }
    }
}

@Composable
private fun ScoreMiniPill(label: String, score: Int, modifier: Modifier = Modifier) {
    val tint = when {
        score >= 85 -> NominalGreen
        score >= 65 -> PeakAmber
        else -> MaterialTheme.colorScheme.error
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.12f),
        modifier = modifier.border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text("$score/100", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = tint)
        }
    }
}

private fun resolveModuleFromHint(hint: String): ModuleType? {
    val u = hint.uppercase()
    return when {
        "CLEAN" in u -> ModuleType.CLEANING
        "MASTER" in u -> ModuleType.MASTER
        "ENHANCE" in u -> ModuleType.ENHANCE
        "COVER" in u -> ModuleType.COVER_STUDIO
        "METADATA" in u -> ModuleType.METADATA
        "CONSOLE" in u -> ModuleType.LIVE_CONSOLE
        "EXPORT" in u -> ModuleType.EXPORT
        else -> null
    }
}

@Composable
private fun TechRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
