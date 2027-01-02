package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.models.*
import com.example.ui.components.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import com.example.ui.theme.LocalExperienceMode
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import com.example.ui.theme.isExpertExperience

@Composable
fun CleanScreen(
    track: AudioTrackItem?,
    params: CleanParams,
    outcome: ProcessOutcome?,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onParamsChange: (CleanParams) -> Unit,
    onPreviewAndRun: (AudioTrackItem) -> Unit,
    onPlayOutput: (String, String) -> Unit,
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    onUpdateActionParam: (String, String, Float?, Boolean?) -> Unit = { _, _, _, _ -> },
    onPreviewAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAllActions: (List<com.example.core.ai.AiRecommendedAction>) -> Unit = {},
    canUndoAiAction: Boolean = false,
    onUndoAiAction: () -> Unit = {},
    analysis: AnalysisResult? = null,
    onRunAnalyze: () -> Unit = {},
    onSuggestCleanSetup: (String) -> Unit = {},
    onApplyCleanSuggestion: () -> Unit = {},
    onApplyCleanProfile: (String) -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {},
    writeMode: com.example.core.storage.ProcessingWriteMode = com.example.core.storage.ProcessingWriteMode.NON_DESTRUCTIVE,
    keepBackup: Boolean = true,
    onWriteModeChange: (com.example.core.storage.ProcessingWriteMode) -> Unit = {},
    onKeepBackupChange: (Boolean) -> Unit = {},
    onSeekToMs: (Int) -> Unit = {},
    onPlaySlotWithGain: (String, String, String, Float) -> Unit = { path, label, _, _ -> onPlayOutput(path, label) }
) {
    val isExpert = isExpertExperience()
    val tokens = LocalUaoTokens.current
    val sendBg = tokens.success
    val sendFg = if (sendBg.luminance() > 0.5f) MaterialTheme.colorScheme.onPrimary else Color.White
    var selectedTab by remember { mutableIntStateOf(0) } // 0=Réglages, 1=Diagnostic, 2=IA & Actions, 3=Problèmes, 4=Spectre, 5=Calculs & Envoi
    val listState = rememberLazyListState()
    var hasInitializedTab by remember { mutableStateOf(false) }
    LaunchedEffect(selectedTab) {
        if (hasInitializedTab) {
            listState.scrollToItem(0)
        } else {
            hasInitializedTab = true
        }
    }

    val activeStages = remember(params) {
        buildList {
            if (params.removeDcOffset) add("DC")
            if (params.highPassEnabled) add("HPF ${params.highPassHz.toInt()} Hz")
            if (params.deHumEnabled) add("De-Hum ${params.deHumHz} Hz")
            if (params.deClipEnabled) add("De-Clip")
            if (params.clickRepairEnabled) add("Click ${(params.clickSensitivity * 100).toInt()}%")
            if (params.noiseGateEnabled) add("Gate ${params.noiseGateThresholdDb.toInt()} dB")
            if (params.trimEdges) add("Trim Silences")
            if (params.spectralProminenceEnabled) add("Prominence ${(params.spectralProminenceStrength * 100).toInt()}%")
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "02 · Cleaning", subtitle = "RESTAURATION NON DESTRUCTIVE & IA DSP", onBack = onBack)
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyRow(
                modifier = Modifier
                    .widthIn(max = 860.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("clean_tabs_row"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabs = listOf(
                    Triple(0, "Réglages", Icons.Default.Tune),
                    Triple(3, "Problèmes", Icons.Default.ReportProblem),
                    Triple(1, "Diagnostic", Icons.Default.Analytics),
                    Triple(4, "Spectre", Icons.Default.Equalizer),
                    Triple(2, "IA & Actions", Icons.Default.AutoAwesome),
                    Triple(5, "Calculs & Envoi", Icons.AutoMirrored.Filled.Send)
                )
                items(tabs, key = { it.first }) { (tabId, label, icon) ->
                    FilterChip(
                        selected = selectedTab == tabId,
                        onClick = { selectedTab = tabId },
                        label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = {
                            if (tabId == 5) {
                                AnimatedSendJobIcon(
                                    tint = if (selectedTab == tabId) MaterialTheme.colorScheme.onSecondaryContainer else sendBg,
                                    stripeColor = MaterialTheme.colorScheme.surface,
                                    size = 16.dp,
                                    active = activeStages.isNotEmpty()
                                )
                            } else {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { stateDescription = if (selectedTab == tabId) "Sélectionné" else "Non sélectionné" }
                            .testTag(
                                when (tabId) {
                                    0 -> "clean_tab_controls"
                                    1 -> "clean_tab_diagnostic"
                                    2 -> "clean_tab_ai"
                                    3 -> "clean_tab_issues"
                                    4 -> "clean_tab_spectrum"
                                    else -> "clean_tab_send"
                                }
                            )
                    )
                }
            }
        }
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 860.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("clean_screen_list"),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                com.example.ui.components.WriteModeSelectorCard(
                    mode = writeMode,
                    keepBackup = keepBackup,
                    trackFormat = track?.format.orEmpty(),
                    onModeChange = onWriteModeChange,
                    onKeepBackupChange = onKeepBackupChange,
                    isBatch = false
                )
            }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Cleaning",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.CLEANING },
                    onRunAuto = onContextualAuto
                )
            }

            when (selectedTab) {
                0 -> {
                    // 4 One-Tap AI Cleaning Profiles + Active stage counter
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        stringResource(R.string.clean_profiles_heading),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    Text(
                                        stringResource(R.string.clean_stages_active_fmt, activeStages.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NominalGreen
                                    )
                                }
                                val profiles = listOf(
                                    "light" to stringResource(R.string.clean_profile_light),
                                    "balanced" to stringResource(R.string.clean_profile_balanced),
                                    "deep" to stringResource(R.string.clean_profile_deep),
                                    "custom" to stringResource(R.string.clean_profile_custom),
                                    "gentle" to stringResource(R.string.clean_profile_gentle),
                                    "voice" to stringResource(R.string.clean_profile_voice),
                                    "repair" to stringResource(R.string.clean_profile_repair),
                                    "prominence" to stringResource(R.string.clean_profile_prominence),
                                    "studio" to stringResource(R.string.clean_profile_studio)
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(profiles) { (id, label) ->
                                        AssistChip(
                                            onClick = { onApplyCleanProfile(id) },
                                            label = { Text(label, maxLines = 1) },
                                            leadingIcon = { Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("clean_profile_$id")
                                        )
                                    }
                                }
                                Text(
                                    "Présets de restauration",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val repairPresets = listOf(
                                    com.example.core.dsp.RepairPreset.VINYL to "Vinyle",
                                    com.example.core.dsp.RepairPreset.CASSETTE to "Cassette",
                                    com.example.core.dsp.RepairPreset.VOICE to "Voix",
                                    com.example.core.dsp.RepairPreset.LIVE to "Live",
                                    com.example.core.dsp.RepairPreset.DIGITAL_MIX to "Mix numérique"
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(repairPresets) { (preset, label) ->
                                        FilterChip(
                                            selected = false,
                                            onClick = {
                                                val cfg = com.example.core.dsp.AudioRepairSuite.presetConfig(preset)
                                                onParamsChange(
                                                    params.copy(
                                                        deClipEnabled = cfg.deClip,
                                                        clickRepairEnabled = cfg.deClick,
                                                        clickSensitivity = cfg.clickSensitivity,
                                                        deHumEnabled = cfg.deHum,
                                                        deHumHz = cfg.deHumHz,
                                                        spectralProminenceEnabled = cfg.spectralProminence,
                                                        spectralProminenceStrength = cfg.prominenceStrength
                                                    )
                                                )
                                            },
                                            label = { Text(label, maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("clean_repair_preset_${preset.name.lowercase()}")
                                        )
                                    }
                                }
                                if (canUndoAiAction) {
                                    TextButton(
                                        onClick = onUndoAiAction,
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("clean_undo_profile")
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Annuler le dernier réglage IA/profil")
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ToggleRow("Remove DC Offset", "Subtract measured mean offset", params.removeDcOffset) {
                                    onParamsChange(params.copy(removeDcOffset = it))
                                }
                                ToggleRow("Sub-Rumble High-Pass", "Butterworth filter below cutoff", params.highPassEnabled) {
                                    onParamsChange(params.copy(highPassEnabled = it))
                                }
                                if (params.highPassEnabled) {
                                    LabeledSlider("HPF Cutoff", "${params.highPassHz.toInt()} Hz", params.highPassHz, 20f..120f) {
                                        onParamsChange(params.copy(highPassHz = it))
                                    }
                                }
                                if (isExpert) {
                                    ToggleRow("De-Hum Notch Filter", "Remove 50/60 Hz mains hum + 2nd harmonic", params.deHumEnabled) {
                                        onParamsChange(params.copy(deHumEnabled = it))
                                    }
                                    if (params.deHumEnabled) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilterChip(
                                                selected = params.deHumHz == 50,
                                                onClick = { onParamsChange(params.copy(deHumHz = 50)) },
                                                label = { Text("50 Hz (EU)") },
                                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                            )
                                            FilterChip(
                                                selected = params.deHumHz == 60,
                                                onClick = { onParamsChange(params.copy(deHumHz = 60)) },
                                                label = { Text("60 Hz (US)") },
                                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                            )
                                        }
                                    }
                                }
                                ToggleRow("Soft De-Clip", "Headroom recovery on flat-topped peaks", params.deClipEnabled) {
                                    onParamsChange(params.copy(deClipEnabled = it))
                                }
                                if (isExpert) {
                                    ToggleRow("Impulse Click Repair", "Interpolate isolated pops & spikes", params.clickRepairEnabled) {
                                        onParamsChange(params.copy(clickRepairEnabled = it))
                                    }
                                    if (params.clickRepairEnabled) {
                                        LabeledSlider("Click Sensitivity", "${(params.clickSensitivity * 100).toInt()}%", params.clickSensitivity, 0.2f..0.95f) {
                                            onParamsChange(params.copy(clickSensitivity = it))
                                        }
                                    }
                                    ToggleRow("Soft Noise Gate", "Gentle -18 dB floor reduction", params.noiseGateEnabled) {
                                        onParamsChange(params.copy(noiseGateEnabled = it))
                                    }
                                    if (params.noiseGateEnabled) {
                                        LabeledSlider("Gate Threshold", "${params.noiseGateThresholdDb.toInt()} dB", params.noiseGateThresholdDb, -70f..-28f) {
                                            onParamsChange(params.copy(noiseGateThresholdDb = it))
                                        }
                                    }
                                }
                                ToggleRow("Trim Leading/Trailing Silence", "Uses silence threshold", params.trimEdges) {
                                    onParamsChange(params.copy(trimEdges = it))
                                }
                                ToggleRow(
                                    title = "Anti-Prominence Spectrale",
                                    subtitle = "Atténuateur STFT des pics/résonances étroits",
                                    checked = params.spectralProminenceEnabled,
                                    modifier = Modifier.testTag("clean_toggle_spectral_prominence")
                                ) {
                                    onParamsChange(params.copy(spectralProminenceEnabled = it))
                                }
                                if (params.spectralProminenceEnabled) {
                                    LabeledSlider(
                                        label = "Force Anti-Prominence",
                                        valueText = "${(params.spectralProminenceStrength * 100).toInt()}%",
                                        value = params.spectralProminenceStrength,
                                        valueRange = 0.15f..1.0f,
                                        modifier = Modifier.testTag("clean_slider_prominence_strength")
                                    ) {
                                        onParamsChange(params.copy(spectralProminenceStrength = it))
                                    }
                                    LabeledSlider(
                                        label = "Seuil de prominence",
                                        valueText = "+${"%.1f".format(params.spectralProminenceThresholdDb)} dB",
                                        value = params.spectralProminenceThresholdDb,
                                        valueRange = 2.5f..14.0f,
                                        modifier = Modifier.testTag("clean_slider_prominence_threshold")
                                    ) {
                                        onParamsChange(params.copy(spectralProminenceThresholdDb = it))
                                    }
                                }
                                if (isExpert) {
                                    LabeledSlider("Silence Detection Threshold", "${params.silenceDetectThresholdDb.toInt()} dB", params.silenceDetectThresholdDb, -66f..-30f) {
                                        onParamsChange(params.copy(silenceDetectThresholdDb = it))
                                    }
                                } else {
                                    Text(
                                        "Mode Normal : contrôles essentiels affichés. Passez en Expert dans Options pour De-Hum, Click Repair, Noise Gate et seuils fins (les valeurs réglées par l'IA restent actives).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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
                                onClick = { selectedTab = 5 },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.heightIn(min = 50.dp).testTag("clean_view_calcs_button")
                            ) {
                                Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Calculs", maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = { track?.let(onPreviewAndRun) },
                                enabled = track != null,
                                colors = ButtonDefaults.buttonColors(containerColor = sendBg, contentColor = sendFg),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("clean_preview_button")
                            ) {
                                AnimatedSendJobIcon(tint = sendFg, stripeColor = sendBg, size = 18.dp, active = activeStages.isNotEmpty())
                                Spacer(Modifier.width(6.dp))
                                Text("Envoyer Cleaning", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    if (outcome != null) {
                        item { OutcomeVerificationCard(outcome, onPlayOutput, onOpenNextModule) }
                    }
                    item {
                        ModuleInterconnectStrip(
                            targets = listOf(
                                ModuleType.MASTER to "Master V9",
                                ModuleType.ENHANCE to "Enhance",
                                ModuleType.COMPARE to "Compare",
                                ModuleType.VOCAL_STUDIO to "Vocal Studio",
                                ModuleType.EXPORT to "Export",
                                ModuleType.REPORTS to "Rapports"
                            ),
                            onOpenModule = onOpenNextModule
                        )
                    }
                }

                1 -> {
                    // Tab 1: Real Defect Diagnostic & Active DSP Chain
                    item {
                        if (analysis == null) {
                            EmptyStatePanel(
                                icon = Icons.Default.Analytics,
                                title = "Diagnostic non analysé",
                                subtitle = "Lancez une analyse locale pour détecter automatiquement l'offset DC, l'écrêtage, les silences, les infra-graves, le souffle et la phase stéréo.",
                                actionLabel = "Lancer l'analyse",
                                onAction = onRunAnalyze
                            )
                        } else {
                            val score = remember(analysis) {
                                com.example.core.intelligence.SmartIntelligenceOrchestrator.score(analysis)
                            }
                            val subBand = analysis.spectrumBandsDb.getOrNull(0) ?: -40.0
                            val hissBand = analysis.spectrumBandsDb.getOrNull(9) ?: -48.0
                            val totalSilenceMs = analysis.silenceRegions.sumOf { it.durationMs }
                            val bandCenters = listOf(32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 14000)
                            val activeBands = analysis.spectrumBandsDb.filter { it > -65.0 }
                            val promExcess = if (analysis.spectrumBandsDb.size == 10 && activeBands.size >= 4) {
                                ((analysis.spectrumBandsDb.maxOrNull() ?: -96.0) - activeBands.average()).coerceAtLeast(0.0)
                            } else 0.0
                            val peakBandIdx = analysis.spectrumBandsDb.indices.maxByOrNull { analysis.spectrumBandsDb[it] } ?: 5
                            val peakBandHz = bandCenters.getOrElse(peakBandIdx) { 1000 }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("DÉFAUTS MESURÉS (RÉEL)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("Score ${score.overallScore}/100", style = MaterialTheme.typography.labelMedium, color = if (score.overallScore >= 85) NominalGreen else PeakAmber)
                                    }
                                    DefectStatusRow(
                                        label = "Offset DC",
                                        value = "${"%.4f".format(analysis.dcOffsetLinear)} (${formatDb(analysis.dcOffsetDb, "dBFS")})",
                                        needsFix = kotlin.math.abs(analysis.dcOffsetLinear) > 0.004
                                    )
                                    DefectStatusRow(
                                        label = "Écrêtage / Clips",
                                        value = "${analysis.clippingSamples} éch. · ${analysis.clippingEvents} évén.",
                                        needsFix = analysis.clippingSamples > 0L,
                                        critical = analysis.clippingSamples > 0L
                                    )
                                    DefectStatusRow(
                                        label = "Silences détectés",
                                        value = if (analysis.silenceRegions.isEmpty()) "Aucun" else "${analysis.silenceRegions.size} (${totalSilenceMs} ms)",
                                        needsFix = analysis.silenceRegions.isNotEmpty()
                                    )
                                    DefectStatusRow(
                                        label = "Infra-graves (Bande 0)",
                                        value = "${"%.1f".format(subBand)} dB",
                                        needsFix = subBand > -22.0
                                    )
                                    DefectStatusRow(
                                        label = "Aigus / Souffle (Bande 9)",
                                        value = "${"%.1f".format(hissBand)} dB",
                                        needsFix = hissBand > -26.0
                                    )
                                    DefectStatusRow(
                                        label = "Prominence spectrale",
                                        value = if (promExcess > 2.0) "+${"%.1f".format(promExcess)} dB @ ${peakBandHz} Hz" else "Équilibré",
                                        needsFix = promExcess > 8.5,
                                        critical = promExcess > 12.0
                                    )
                                    DefectStatusRow(
                                        label = "Corrélation stéréo",
                                        value = "%.2f".format(analysis.stereoCorrelation),
                                        needsFix = analysis.channels >= 2 && analysis.stereoCorrelation < 0.25,
                                        critical = analysis.channels >= 2 && analysis.stereoCorrelation < 0.0
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            selectedTab = 2
                                            onSuggestCleanSetup("Nettoyage intelligent selon les défauts mesurés")
                                        },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("clean_diag_auto_ai_button")
                                    ) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Corriger automatiquement via Cleaning IA")
                                    }
                                }
                            }
                        }
                    }

                    // Active DSP Chain Preview
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("CHAÎNE DSP ACTIVE (${activeStages.size} ÉTAPES)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                if (activeStages.isEmpty()) {
                                    Text("Aucune étape active — la piste serait copiée intacte.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(activeStages) { stage ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(
                                                    stage,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    "Garantie non destructive : écriture atomique dans UAO-DATA/OUTPUT/ sans modifier l'original.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NominalGreen
                                )
                            }
                        }
                    }

                    // Next-step shortcuts
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onOpenNextModule(ModuleType.ANALYZE) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Text("Analyse", maxLines = 1)
                            }
                            FilledTonalButton(onClick = { onOpenNextModule(ModuleType.MASTER) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Text("Master V9", maxLines = 1)
                            }
                            OutlinedButton(onClick = { onOpenNextModule(ModuleType.COMPARE) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Text("Comparer", maxLines = 1)
                            }
                        }
                    }
                }

                2 -> {
                    // Tab 2: IA & Actions
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("ACTIONS IA CLEANING EN 1 APPUI", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onSuggestCleanSetup("Nettoyage doux adapté aux défauts mesurés") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("clean_ai_auto_button")
                                    ) {
                                        Text("Auto-Clean", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                    }
                                    FilledTonalButton(
                                        onClick = { onSuggestCleanSetup("Auto-Clean voix & podcast anti-bruit") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("clean_ai_voice_button")
                                    ) {
                                        Text("Voix", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { onSuggestCleanSetup("Auto-Clean vinyle clics pops clips") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("clean_ai_vinyl_button")
                                    ) {
                                        Text("Clips / Vinyle", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                    }
                                    OutlinedButton(
                                        onClick = { onSuggestCleanSetup("Auto-Clean ronflement secteur hum 50 Hz") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("clean_ai_hum_button")
                                    ) {
                                        Text("Hum 50 Hz", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { onSuggestCleanSetup("Supprimer prominence spectrale et résonances agressives") },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("clean_ai_prominence_button")
                                    ) {
                                        Text("Anti-Prominence Spectrale", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "CHAÎNE ACTIVE : ${activeStages.size}/8 ÉTAPES",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        activeStages.joinToString(" · ").ifBlank { "Aucune étape activée (copie neutre)" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = { selectedTab = 5 },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Calculs", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    item {
                        UaoAiAssistantCard(
                            module = ModuleType.CLEANING,
                            aiState = aiState,
                            quickPrompts = listOf(
                                "Auto-Clean adapté",
                                "Nettoyage doux recommandé",
                                "Supprimer prominence spectrale",
                                "Réglage anti-bruit voix",
                                "Supprimer clics & écrêtage",
                                "Éliminer hum 50/60 Hz"
                            ),
                            onAsk = onAskAi,
                            onClear = onClearAi,
                            onSuggestCleanSetup = onSuggestCleanSetup,
                            onApplyCleanSuggestion = onApplyCleanSuggestion,
                            onUpdateActionParam = onUpdateActionParam,
                            onPreviewAction = onPreviewAction,
                            onApplyAction = onApplyAction,
                            onApplyAllActions = onApplyAllActions,
                            canUndoAiAction = canUndoAiAction,
                            onUndoAiAction = onUndoAiAction
                        )
                    }

                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { selectedTab = 0 },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.heightIn(min = 50.dp)
                            ) {
                                Text("Réglages", maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = { selectedTab = 5 },
                                colors = ButtonDefaults.buttonColors(containerColor = sendBg, contentColor = sendFg),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("clean_ai_to_send_button")
                            ) {
                                AnimatedSendJobIcon(tint = sendFg, stripeColor = sendBg, size = 18.dp, active = activeStages.isNotEmpty())
                                Spacer(Modifier.width(8.dp))
                                Text("Voir calculs & Envoyer", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                3 -> {
                    // Tab 3: Problèmes détectés (detailed issue cards with 1-tap targeted fix)
                    item {
                        if (analysis == null) {
                            EmptyStatePanel(
                                icon = Icons.Default.ReportProblem,
                                title = "Analyse requise pour lister les problèmes",
                                subtitle = "Lancez une analyse pour voir chaque défaut du titre (clipping, offset DC, infra-graves, souffle, silences, phase) et le corriger en un clic.",
                                actionLabel = "Analyser ce titre",
                                onAction = onRunAnalyze
                            )
                        } else {
                            val subBand = analysis.spectrumBandsDb.getOrNull(0) ?: -40.0
                            val hissBand = analysis.spectrumBandsDb.getOrNull(9) ?: -48.0
                            val activeBands = analysis.spectrumBandsDb.filter { it > -65.0 }
                            val promExcess = if (analysis.spectrumBandsDb.size == 10 && activeBands.size >= 4) {
                                ((analysis.spectrumBandsDb.maxOrNull() ?: -96.0) - activeBands.average()).coerceAtLeast(0.0)
                            } else 0.0
                            val bandCenters = listOf(32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 14000)
                            val peakBandIdx = analysis.spectrumBandsDb.indices.maxByOrNull { analysis.spectrumBandsDb[it] } ?: 5
                            val peakBandHz = bandCenters.getOrElse(peakBandIdx) { 1000 }
                            val hasDc = kotlin.math.abs(analysis.dcOffsetLinear) > 0.004
                            val hasClip = analysis.clippingSamples > 0L
                            val hasRumble = subBand > -22.0
                            val hasHiss = hissBand > -26.0
                            val hasProminence = promExcess > 8.5
                            val hasSilence = analysis.silenceRegions.isNotEmpty()
                            val hasPhase = analysis.channels >= 2 && analysis.stereoCorrelation < 0.25
                            val issueCount = listOf(hasDc, hasClip, hasRumble, hasHiss, hasProminence, hasSilence, hasPhase).count { it }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)).testTag("clean_issues_view")
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "PROBLÈMES DÉTECTÉS ($issueCount/7)",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (issueCount == 0) sendBg else PeakAmber
                                        )
                                        TextButton(
                                            onClick = {
                                                onParamsChange(
                                                    params.copy(
                                                        removeDcOffset = hasDc || params.removeDcOffset,
                                                        deClipEnabled = hasClip || params.deClipEnabled,
                                                        highPassEnabled = hasRumble || params.highPassEnabled,
                                                        highPassHz = if (hasRumble) 36f else params.highPassHz,
                                                        noiseGateEnabled = hasHiss || params.noiseGateEnabled,
                                                        trimEdges = hasSilence || params.trimEdges,
                                                        spectralProminenceEnabled = hasProminence || params.spectralProminenceEnabled,
                                                        spectralProminenceStrength = if (promExcess > 12.0) 0.78f else params.spectralProminenceStrength
                                                    )
                                                )
                                                selectedTab = 5
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("clean_fix_all_issues_button")
                                        ) {
                                            Text("Tout préparer")
                                        }
                                    }

                                    CleanIssueCard(
                                        title = "Écrêtage & Pics saturés",
                                        detail = "${analysis.clippingSamples} éch. / ${analysis.clippingEvents} événements",
                                        hasIssue = hasClip,
                                        critical = hasClip,
                                        fixActive = params.deClipEnabled,
                                        fixLabel = if (params.deClipEnabled) "De-Clip actif" else "Activer De-Clip",
                                        onFix = { onParamsChange(params.copy(deClipEnabled = !params.deClipEnabled)) }
                                    )
                                    CleanIssueCard(
                                        title = "Offset DC (décalage continu)",
                                        detail = "${"%.4f".format(analysis.dcOffsetLinear)} (${formatDb(analysis.dcOffsetDb, "dBFS")})",
                                        hasIssue = hasDc,
                                        fixActive = params.removeDcOffset,
                                        fixLabel = if (params.removeDcOffset) "Fix DC actif" else "Activer Fix DC",
                                        onFix = { onParamsChange(params.copy(removeDcOffset = !params.removeDcOffset)) }
                                    )
                                    CleanIssueCard(
                                        title = "Infra-graves & Rumble",
                                        detail = "Bande basse : ${"%.1f".format(subBand)} dB",
                                        hasIssue = hasRumble,
                                        fixActive = params.highPassEnabled,
                                        fixLabel = if (params.highPassEnabled) "HPF ${params.highPassHz.toInt()} Hz" else "Activer HPF",
                                        onFix = {
                                            val nextOn = !params.highPassEnabled
                                            val nextHz = if (nextOn && params.highPassHz < 28f) 36f else params.highPassHz
                                            onParamsChange(params.copy(highPassEnabled = nextOn, highPassHz = nextHz))
                                        }
                                    )
                                    CleanIssueCard(
                                        title = "Souffle & Bruit de fond",
                                        detail = "Bande aiguë : ${"%.1f".format(hissBand)} dB",
                                        hasIssue = hasHiss,
                                        fixActive = params.noiseGateEnabled,
                                        fixLabel = if (params.noiseGateEnabled) "Noise Gate actif" else "Activer Noise Gate",
                                        onFix = { onParamsChange(params.copy(noiseGateEnabled = !params.noiseGateEnabled)) }
                                    )
                                    CleanIssueCard(
                                        title = "Silences début/fin",
                                        detail = if (hasSilence) "${analysis.silenceRegions.size} zone(s)" else "Aucun silence gênant",
                                        hasIssue = hasSilence,
                                        fixActive = params.trimEdges,
                                        fixLabel = if (params.trimEdges) "Trim actif" else "Activer Trim",
                                        onFix = { onParamsChange(params.copy(trimEdges = !params.trimEdges)) }
                                    )
                                    CleanIssueCard(
                                        title = "Prominence & Résonances spectrales",
                                        detail = if (hasProminence) "Pic +${"%.1f".format(promExcess)} dB @ ${peakBandHz} Hz" else "Équilibre spectral nominal (+${"%.1f".format(promExcess)} dB)",
                                        hasIssue = hasProminence,
                                        critical = promExcess > 12.0,
                                        fixActive = params.spectralProminenceEnabled,
                                        fixLabel = if (params.spectralProminenceEnabled) "Anti-Prom. actif" else "Activer Anti-Prom.",
                                        buttonTestTag = "clean_fix_prominence_button",
                                        onFix = { onParamsChange(params.copy(spectralProminenceEnabled = !params.spectralProminenceEnabled)) }
                                    )
                                    CleanIssueCard(
                                        title = "Phase & Corrélation stéréo",
                                        detail = "Corrélation : ${"%.2f".format(analysis.stereoCorrelation)}",
                                        hasIssue = hasPhase,
                                        critical = analysis.channels >= 2 && analysis.stereoCorrelation < 0.0,
                                        fixActive = false,
                                        fixLabel = "Vérifier Master V9",
                                        onFix = { onOpenNextModule(ModuleType.MASTER) }
                                    )

                                    Button(
                                        onClick = { selectedTab = 5 },
                                        colors = ButtonDefaults.buttonColors(containerColor = sendBg, contentColor = sendFg),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("clean_issues_to_send_button")
                                    ) {
                                        AnimatedSendJobIcon(tint = sendFg, stripeColor = sendBg, size = 18.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Voir calculs & Envoyer les corrections", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                4 -> {
                    // Tab 4: Spectre & Dynamique (Canvas multi-band visualizer)
                    item {
                        if (analysis == null) {
                            EmptyStatePanel(
                                icon = Icons.Default.Equalizer,
                                title = "Spectre non mesuré",
                                subtitle = "Lancez une analyse pour afficher la courbe d'énergie multi-bandes et la dynamique du titre.",
                                actionLabel = "Mesurer maintenant",
                                onAction = onRunAnalyze
                            )
                        } else {
                            val bands = analysis.spectrumBandsDb.ifEmpty { List(10) { -30.0 } }
                            val primaryColor = MaterialTheme.colorScheme.primary
                            val warnColor = PeakAmber
                            val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)).testTag("clean_spectrum_view")
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        "VUE SPECTRALE & DYNAMIQUE",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryColor
                                    )
                                    Canvas(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(170.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(12.dp))
                                            .padding(10.dp)
                                    ) {
                                        val count = bands.size.coerceAtLeast(1)
                                        val gap = 8.dp.toPx()
                                        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(4f)
                                        bands.forEachIndexed { idx, db ->
                                            val norm = ((db + 60.0) / 60.0).coerceIn(0.06, 1.0).toFloat()
                                            val barH = size.height * norm
                                            val x = idx * (barW + gap)
                                            drawRoundRect(
                                                color = trackColor,
                                                topLeft = Offset(x, 0f),
                                                size = Size(barW, size.height),
                                                cornerRadius = CornerRadius(6f, 6f)
                                            )
                                            drawRoundRect(
                                                color = if (db > -18.0) warnColor else primaryColor,
                                                topLeft = Offset(x, size.height - barH),
                                                size = Size(barW, barH),
                                                cornerRadius = CornerRadius(6f, 6f)
                                            )
                                        }
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CleanMetricPill("LUFS Int.", "${"%.1f".format(analysis.lufsIntegrated)} dB", Modifier.weight(1f))
                                        CleanMetricPill("True Peak", "${"%.1f".format(analysis.truePeakDbtp)} dBTP", Modifier.weight(1f))
                                        CleanMetricPill("LRA", "${"%.1f".format(analysis.loudnessRangeLu)} LU", Modifier.weight(1f))
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CleanMetricPill("RMS", "${"%.1f".format(analysis.rmsDbfs)} dBFS", Modifier.weight(1f))
                                        CleanMetricPill("Crest", "${"%.1f".format(analysis.crestFactorDb)} dB", Modifier.weight(1f))
                                        CleanMetricPill("Phase", "%.2f".format(analysis.stereoCorrelation), Modifier.weight(1f))
                                    }
                                    Button(
                                        onClick = { selectedTab = 5 },
                                        colors = ButtonDefaults.buttonColors(containerColor = sendBg, contentColor = sendFg),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("clean_spectrum_to_send_button")
                                    ) {
                                        AnimatedSendJobIcon(tint = sendFg, stripeColor = sendBg, size = 18.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Workflow · Voir calculs & Envoyer", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        com.example.ui.components.CleanSpectrogramDiagnosticSection(
                            track = track,
                            analysis = analysis,
                            outcome = outcome,
                            params = params,
                            onParamsChange = onParamsChange,
                            onSeekToMs = onSeekToMs,
                            onPlaySlotWithGain = onPlaySlotWithGain
                        )
                    }
                }

                5 -> {
                    // Tab 5: Calculs & Envoi (real measured + target DSP math before launching the job)
                    item {
                        val subBandDb = analysis?.spectrumBandsDb?.getOrNull(0)
                        val silenceMs = analysis?.silenceRegions?.sumOf { it.durationMs } ?: 0L
                        val estPasses = 1 + (if (params.deClipEnabled) 1 else 0) + (if (params.clickRepairEnabled) 1 else 0) + (if (params.spectralProminenceEnabled) 1 else 0)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.5.dp, sendBg.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                .testTag("clean_calculations_send_view")
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    AnimatedCleaningIcon(tint = sendBg, size = 24.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "RÉCAPITULATIF DES CALCULS CLEANING",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = sendBg
                                        )
                                        Text(
                                            track?.displayName ?: "Aucun titre sélectionné",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = sendBg.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            "$estPasses passe(s)",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = sendBg,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                HorizontalDivider()
                                CleanCalcDetailRow(
                                    label = "1. Offset DC",
                                    active = params.removeDcOffset,
                                    value = if (params.removeDcOffset) {
                                        analysis?.let { "Bloqueur DC 6 Hz (pré-De-Clip) · ${"%.4f".format(it.dcOffsetLinear)} (${formatDb(it.dcOffsetDb, "dBFS")})" }
                                            ?: "Bloqueur DC 6 Hz avant De-Clip (silence 0.0 préservé)"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "2. Passe-haut Butterworth",
                                    active = params.highPassEnabled,
                                    value = if (params.highPassEnabled) {
                                        val measured = subBandDb?.let { " · infra mesuré ${"%.1f".format(it)} dB" }.orEmpty()
                                        "Coupure ${params.highPassHz.toInt()} Hz (12 dB/oct)$measured"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "3. De-Hum Notch (×5)",
                                    active = params.deHumEnabled,
                                    value = if (params.deHumEnabled) {
                                        "Notch ${params.deHumHz} Hz + harmoniques 2 à 5 (Q=14)"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "4. True De-Clip",
                                    active = params.deClipEnabled,
                                    value = if (params.deClipEnabled) {
                                        val clips = analysis?.let { " · ${it.clippingSamples} éch. mesurés" }.orEmpty()
                                        "Hermite (seuil 0.985, headroom adaptatif si >0.999)$clips"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "5. Impulse Click Repair (1–8 éch.)",
                                    active = params.clickRepairEnabled,
                                    value = if (params.clickRepairEnabled) {
                                        "Sensibilité ${(params.clickSensitivity * 100).toInt()} % · transitoires stéréo liés protégés"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "6. Soft Noise Gate (stéréo lié)",
                                    active = params.noiseGateEnabled,
                                    value = if (params.noiseGateEnabled) {
                                        "Seuil ${params.noiseGateThresholdDb.toInt()} dB · hold 40 ms · hystérésis 3 dB"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "7. Trim Silences (RMS 10 ms)",
                                    active = params.trimEdges,
                                    value = if (params.trimEdges) {
                                        val sil = if (analysis != null) " · ${silenceMs} ms détectés" else ""
                                        "Seuil ${params.silenceDetectThresholdDb.toInt()} dB sur signal nettoyé$sil"
                                    } else "Inactif"
                                )
                                CleanCalcDetailRow(
                                    label = "8. Anti-Prominence Spectrale",
                                    active = params.spectralProminenceEnabled,
                                    value = if (params.spectralProminenceEnabled) {
                                        "STFT 2048-pt sqrt-Hann 75% WOLA · Force ${(params.spectralProminenceStrength * 100).toInt()} % · Seuil +${"%.1f".format(params.spectralProminenceThresholdDb)} dB"
                                    } else "Inactif"
                                )
                                Text(
                                    "Étapes actives : ${activeStages.size}/8 · Traitement 100 % non destructif dans UAO-DATA/OUTPUT/.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sendBg
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { selectedTab = 0 },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier.heightIn(min = 52.dp).testTag("clean_back_to_controls_button")
                                    ) {
                                        Text("Réglages", maxLines = 1, softWrap = false)
                                    }
                                    Button(
                                        onClick = { track?.let(onPreviewAndRun) },
                                        enabled = track != null,
                                        colors = ButtonDefaults.buttonColors(containerColor = sendBg, contentColor = sendFg),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("clean_send_job_button")
                                    ) {
                                        AnimatedSendJobIcon(tint = sendFg, stripeColor = sendBg, size = 20.dp, active = activeStages.isNotEmpty())
                                        Spacer(Modifier.width(8.dp))
                                        Text("Envoyer le job Cleaning", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    if (outcome != null) {
                        item { OutcomeVerificationCard(outcome, onPlayOutput, onOpenNextModule) }
                    }
                    item {
                        ModuleInterconnectStrip(
                            targets = listOf(
                                ModuleType.MASTER to "Master V9",
                                ModuleType.ENHANCE to "Enhance",
                                ModuleType.COMPARE to "Compare",
                                ModuleType.EXPORT to "Export",
                                ModuleType.REPORTS to "Rapports"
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

@Composable
private fun CleanCalcDetailRow(
    label: String,
    active: Boolean,
    value: String
) {
    val color = if (active) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = color.copy(alpha = 0.14f)
        ) {
            Text(
                text = if (active) "ACTIF" else "OFF",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = color,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun CleanIssueCard(
    title: String,
    detail: String,
    hasIssue: Boolean,
    critical: Boolean = false,
    fixActive: Boolean,
    fixLabel: String,
    buttonTestTag: String? = null,
    onFix: () -> Unit
) {
    val tokens = LocalUaoTokens.current
    val accent = when {
        critical && hasIssue -> MaterialTheme.colorScheme.error
        hasIssue -> PeakAmber
        else -> tokens.success
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth().border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = when {
                    critical && hasIssue -> Icons.Default.ErrorOutline
                    hasIssue -> Icons.Default.WarningAmber
                    else -> Icons.Default.CheckCircle
                },
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onFix,
                modifier = Modifier.heightIn(min = 48.dp).let { m -> if (buttonTestTag != null) m.testTag(buttonTestTag) else m }
            ) {
                Text(if (fixActive) "✓ $fixLabel" else fixLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun CleanMetricPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun DefectStatusRow(
    label: String,
    value: String,
    needsFix: Boolean,
    critical: Boolean = false
) {
    val badgeColor = when {
        critical -> MaterialTheme.colorScheme.error
        needsFix -> PeakAmber
        else -> NominalGreen
    }
    val badgeText = when {
        critical -> "CRITIQUE"
        needsFix -> "À CORRIGER"
        else -> "OK"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            Text(value, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(
            color = badgeColor.copy(alpha = 0.14f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
        ) {
            Text(
                badgeText,
                style = MaterialTheme.typography.labelSmall,
                color = badgeColor,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}


@Composable
fun MasterScreen(
    track: AudioTrackItem?,
    allTracks: List<AudioTrackItem>,
    params: MasterParams,
    outcome: ProcessOutcome?,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onSuggestAiMaster: (String) -> Unit,
    onApplyAiMaster: () -> Unit,
    onClearAi: () -> Unit,
    onSelectPlatform: (MasteringPlatformTarget) -> Unit,
    onSelectMatchRef: (AudioTrackItem?) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onParamsChange: (MasterParams) -> Unit,
    onPreviewAndRun: (AudioTrackItem) -> Unit,
    onPlayOutput: (String, String) -> Unit,
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    onUpdateActionParam: (String, String, Float?, Boolean?) -> Unit = { _, _, _, _ -> },
    onPreviewAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAllActions: (List<com.example.core.ai.AiRecommendedAction>) -> Unit = {},
    canUndoAiAction: Boolean = false,
    onUndoAiAction: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {},
    sourceAnalysis: AnalysisResult? = outcome?.beforeAnalysis,
    writeMode: com.example.core.storage.ProcessingWriteMode = com.example.core.storage.ProcessingWriteMode.NON_DESTRUCTIVE,
    keepBackup: Boolean = true,
    onWriteModeChange: (com.example.core.storage.ProcessingWriteMode) -> Unit = {},
    onKeepBackupChange: (Boolean) -> Unit = {}
) {
    var refExpanded by remember { mutableStateOf(false) }
    val isExpert = isExpertExperience()

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "03 · Master V9 Pro", subtitle = "10-STAGE UAO-V9 DSP CHAIN · POST-RENDER VERIFY", onBack = onBack)
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxHeight().widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                com.example.ui.components.WriteModeSelectorCard(
                    mode = writeMode,
                    keepBackup = keepBackup,
                    trackFormat = track?.format.orEmpty(),
                    onModeChange = onWriteModeChange,
                    onKeepBackupChange = onKeepBackupChange,
                    isBatch = false
                )
            }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Master V9",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.MASTER },
                    onRunAuto = onContextualAuto
                )
            }
            // Mastering Engine Selector: Universal UAO-V9 Pro vs Optional Protected MFTH Studio Chain
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("MASTERING ENGINE MODE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !params.useMfthReferenceChain,
                            onClick = { onParamsChange(params.copy(useMfthReferenceChain = false)) },
                            label = { Text("UAO-V9 Pro (Universal)", maxLines = 1) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { stateDescription = if (!params.useMfthReferenceChain) "Sélectionné" else "Non sélectionné" }.testTag("master_mode_uaov9")
                        )
                        FilterChip(
                            selected = params.useMfthReferenceChain,
                            onClick = {
                                onParamsChange(
                                    params.copy(
                                        useMfthReferenceChain = true,
                                        presetName = com.example.core.dsp.MfthReferenceChain.PROFILE_NAME,
                                        targetLufs = com.example.core.dsp.MfthReferenceChain.TARGET_LUFS.toFloat(),
                                        ceilingDbtp = com.example.core.dsp.MfthReferenceChain.TRUE_PEAK_DBTP.toFloat(),
                                        highPassHz = com.example.core.dsp.MfthReferenceChain.HIGHPASS_HZ.toFloat()
                                    )
                                )
                            },
                            label = { Text("MFTH Studio Ref", maxLines = 1) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { stateDescription = if (params.useMfthReferenceChain) "Sélectionné" else "Non sélectionné" }.testTag("master_mode_mfth")
                        )
                    }
                }
            }
            if (params.useMfthReferenceChain) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().border(1.dp, PeakAmber, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("PROTECTED MFTH STUDIO REFERENCE CHAIN", style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                            Text(
                                com.example.core.dsp.MfthReferenceChain.FFMPEG_FILTER_STRING,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Locked 3-stage transparent streaming chain: HPF 24 Hz → Compressor (thr 0.85, ratio 1.15, atk 25 ms, rel 180 ms) → Two-pass BS.1770-4 (-13 LUFS / -1.15 dBTP). Zero extra EQ, saturation, exciter, widening, multiband, or soft-clipper.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Output Bit Depth:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                FilterChip(selected = params.outputBitDepth == 16, onClick = { onParamsChange(params.copy(outputBitDepth = 16)) }, label = { Text("16-bit") }, modifier = Modifier.heightIn(min = 48.dp))
                                FilterChip(selected = params.outputBitDepth == 24, onClick = { onParamsChange(params.copy(outputBitDepth = 24)) }, label = { Text("24-bit") }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                        }
                    }
                }
            } else {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                        Text(
                            "Clean-room UAO-V9 Pro chain: DC → HPF → 4-Band EQ + Match EQ → De-Esser → 3-Band Multiband → Glue → M/S Mono-Maker & Side Air → Tape Sat → 2-pass LUFS → Soft Clip + 4× True-Peak Limiter.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            // Platform targets
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("PLATFORM LOUDNESS TARGET", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(MasteringPlatformTarget.entries) { target ->
                            FilterChip(
                                selected = kotlin.math.abs(params.targetLufs - target.targetLufs) < 0.25f &&
                                    kotlin.math.abs(params.ceilingDbtp - target.ceilingDbtp) < 0.15f,
                                onClick = { onSelectPlatform(target) },
                                label = { Text("${target.label} (${target.targetLufs})") }
                            )
                        }
                    }
                }
            }
            // Quick Mastering References (10 adaptive, editable references alongside the 8 protected styles)
            item {
                val quickRefsHeading = stringResource(R.string.master_quick_refs_heading)
                val quickRefsHint = stringResource(R.string.master_quick_refs_hint)
                val quickRefs = remember { com.example.core.models.MasteringQuickReference.entries }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            quickRefsHeading,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(quickRefs) { ref ->
                                val isSelected = params.presetName == "Ref · ${ref.label}"
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        onParamsChange(
                                            ref.toAdaptiveMasterParams(
                                                analysis = sourceAnalysis,
                                                current = params,
                                                outputBitDepth = params.outputBitDepth
                                            )
                                        )
                                    },
                                    label = {
                                        Text(
                                            if (ref == com.example.core.models.MasteringQuickReference.CUSTOM_REFERENCE) {
                                                ref.label
                                            } else {
                                                "${ref.label} (${ref.targetLufs})"
                                            }
                                        )
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("master_quick_ref_${ref.id}")
                                )
                            }
                        }
                        Text(
                            quickRefsHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            // 8 Original UAO Mastering Styles + Intensity (All Free)
            item {
                val resolvedStyle = remember(params.presetName) {
                    com.example.core.models.UaoMasterStyle.entries.firstOrNull {
                        params.presetName.contains(it.label, ignoreCase = true)
                    } ?: com.example.core.models.UaoMasterStyle.UNIVERSAL
                }
                var selectedStyle by remember(resolvedStyle) { mutableStateOf(resolvedStyle) }
                var selectedIntensity by remember { mutableStateOf(com.example.core.models.MasterIntensity.NORMAL) }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("UAO MASTERING STYLES (FREE)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = {
                                selectedStyle = com.example.core.models.UaoMasterStyle.UNIVERSAL
                                selectedIntensity = com.example.core.models.MasterIntensity.NORMAL
                                onParamsChange(selectedStyle.toMasterParams(selectedIntensity.factor, params.outputBitDepth))
                            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Réinitialiser") }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(com.example.core.models.UaoMasterStyle.entries) { style ->
                                FilterChip(
                                    selected = selectedStyle == style,
                                    onClick = {
                                        selectedStyle = style
                                        onParamsChange(style.toMasterParams(selectedIntensity.factor, params.outputBitDepth))
                                    },
                                    label = { Text(style.label) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("master_style_${style.id}")
                                )
                            }
                        }
                        Text(selectedStyle.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.example.core.models.MasterIntensity.entries.forEach { level ->
                                FilterChip(
                                    selected = selectedIntensity == level,
                                    onClick = {
                                        selectedIntensity = level
                                        onParamsChange(selectedStyle.toMasterParams(level.factor, params.outputBitDepth))
                                    },
                                    label = { Text(level.label) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
            }
            // AI Mastering Card (placed high for fast workflow)
            item {
                UaoAiAssistantCard(
                    module = ModuleType.MASTER,
                    aiState = aiState,
                    quickPrompts = listOf("Auto-Master streaming", "Auto-Master chaleureux"),
                    onAsk = onAskAi,
                    onClear = onClearAi,
                    onSuggestMasterSetup = onSuggestAiMaster,
                    onApplyMasterSuggestion = onApplyAiMaster,
                    onUpdateActionParam = onUpdateActionParam,
                    onPreviewAction = onPreviewAction,
                    onApplyAction = onApplyAction,
                    onApplyAllActions = onApplyAllActions,
                    canUndoAiAction = canUndoAiAction,
                    onUndoAiAction = onUndoAiAction
                )
            }
            // Reference Match EQ selector
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("REFERENCE MATCH EQ (OPTIONAL)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { refExpanded = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    params.matchReferenceName ?: "None (no reference EQ tilt)",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(expanded = refExpanded, onDismissRequest = { refExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("None (disable Match EQ)") },
                                    onClick = { onSelectMatchRef(null); refExpanded = false }
                                )
                                allTracks.filter { it.id != track?.id }.forEach { ref ->
                                    DropdownMenuItem(
                                        text = { Text(ref.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        onClick = { onSelectMatchRef(ref); refExpanded = false }
                                    )
                                }
                            }
                        }
                        if (params.matchReferenceName != null) {
                            LabeledSlider("Match EQ Strength", "${(params.matchStrength * 100).toInt()}%", params.matchStrength, 0.1f..1.0f) {
                                onParamsChange(params.copy(matchStrength = it))
                            }
                        }
                    }
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("LOUDNESS & LIMITER", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        LabeledSlider("Target Integrated LUFS", "%.1f LUFS".format(params.targetLufs), params.targetLufs, -23f..-8f) {
                            onParamsChange(params.copy(targetLufs = it))
                        }
                        LabeledSlider("True-Peak Ceiling", "%.1f dBTP".format(params.ceilingDbtp), params.ceilingDbtp, -3.0f..-0.2f) {
                            onParamsChange(params.copy(ceilingDbtp = it))
                        }
                        LabeledSlider("Sub-Rumble HPF", "${params.highPassHz.toInt()} Hz", params.highPassHz, 20f..80f) {
                            onParamsChange(params.copy(highPassHz = it))
                        }
                        if (isExpert) {
                            ToggleRow("Soft Clipper Pre-Limiter", "Tame sharp peaks transparently before limiting", params.softClipEnabled) {
                                onParamsChange(params.copy(softClipEnabled = it))
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                            Text("4-BAND MASTERING EQ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            LabeledSlider("Low Shelf (90 Hz)", formatSignedDb(params.lowShelfDb.toDouble()), params.lowShelfDb, -4f..4f) {
                                onParamsChange(params.copy(lowShelfDb = it))
                            }
                            LabeledSlider("Low-Mid Bell (320 Hz)", formatSignedDb(params.lowMidDipDb.toDouble()), params.lowMidDipDb, -4f..4f) {
                                onParamsChange(params.copy(lowMidDipDb = it))
                            }
                            LabeledSlider("Presence (3.2 kHz)", formatSignedDb(params.presenceDb.toDouble()), params.presenceDb, -4f..4f) {
                                onParamsChange(params.copy(presenceDb = it))
                            }
                            LabeledSlider("Air Shelf (11 kHz)", formatSignedDb(params.airShelfDb.toDouble()), params.airShelfDb, -4f..4f) {
                                onParamsChange(params.copy(airShelfDb = it))
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                            Text("DYNAMICS, DE-ESSER & SATURATION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            ToggleRow("3-Band Multiband Compressor", "Independent Low / Mid / High density", params.multibandEnabled) {
                                onParamsChange(params.copy(multibandEnabled = it))
                            }
                            LabeledSlider("Dynamic De-Esser / Harshness", "${(params.deEsserAmount * 100).toInt()}%", params.deEsserAmount, 0f..0.7f) {
                                onParamsChange(params.copy(deEsserAmount = it))
                            }
                            LabeledSlider("Glue Comp Threshold", "${params.compThresholdDb.toInt()} dB", params.compThresholdDb, -30f..-4f) {
                                onParamsChange(params.copy(compThresholdDb = it))
                            }
                            LabeledSlider("Glue Ratio", "%.1f:1".format(params.compRatio), params.compRatio, 1.2f..6f) {
                                onParamsChange(params.copy(compRatio = it))
                            }
                            LabeledSlider("Tape Harmonic Saturation", "${(params.saturationDrive * 100).toInt()}%", params.saturationDrive, 0f..0.5f) {
                                onParamsChange(params.copy(saturationDrive = it))
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                            Text("MID/SIDE IMAGING & MONO-MAKER", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            LabeledSlider("M/S Stereo Width", "${(params.stereoWidth * 100).toInt()}%", params.stereoWidth, 0.7f..1.35f) {
                                onParamsChange(params.copy(stereoWidth = it))
                            }
                            LabeledSlider("Mono-Maker Sub Cutoff", "${params.monoMakerHz.toInt()} Hz", params.monoMakerHz, 0f..160f) {
                                onParamsChange(params.copy(monoMakerHz = it))
                            }
                            LabeledSlider("Side Air Shelf (9 kHz)", formatSignedDb(params.sideAirDb.toDouble()), params.sideAirDb, -2f..3f) {
                                onParamsChange(params.copy(sideAirDb = it))
                            }
                        } else {
                            Text(
                                "Normal mode simplifies to styles, target loudness & ceiling. Switch to Expert in Settings for 4-band EQ, Multiband, De-Esser, Saturation & M/S controls.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Output Bit Depth:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            FilterChip(selected = params.outputBitDepth == 16, onClick = { onParamsChange(params.copy(outputBitDepth = 16)) }, label = { Text("16-bit") }, modifier = Modifier.heightIn(min = 48.dp))
                            FilterChip(selected = params.outputBitDepth == 24, onClick = { onParamsChange(params.copy(outputBitDepth = 24)) }, label = { Text("24-bit") }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                }
            }
            }
            item {
                val mTokens = LocalUaoTokens.current
                val mSendBg = mTokens.success
                val mSendFg = if (mSendBg.luminance() > 0.5f) MaterialTheme.colorScheme.onPrimary else Color.White
                Button(
                    onClick = { track?.let(onPreviewAndRun) },
                    enabled = track != null,
                    colors = ButtonDefaults.buttonColors(containerColor = mSendBg, contentColor = mSendFg),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("master_preview_button")
                ) {
                    AnimatedSendJobIcon(tint = mSendFg, stripeColor = mSendBg, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (params.useMfthReferenceChain) "Calculs & Envoyer Master (MFTH Ref)" else "Calculs & Envoyer Master V9 Pro",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (outcome != null) {
                item { OutcomeVerificationCard(outcome, onPlayOutput, onOpenNextModule) }
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.COMPARE to "Compare A/B/C",
                        ModuleType.ENHANCE to "Enhance",
                        ModuleType.EXPORT to "Export",
                        ModuleType.WATERMARK to "Watermark",
                        ModuleType.METADATA to "Metadata",
                        ModuleType.REPORTS to "Rapports"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
        }
    }
}

@Composable
fun EnhanceScreen(
    track: AudioTrackItem?,
    params: EnhanceParams,
    outcome: ProcessOutcome?,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onApplyProfile: (EnhanceProfile) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onParamsChange: (EnhanceParams) -> Unit,
    onPreviewAndRun: (AudioTrackItem) -> Unit,
    onPlayOutput: (String, String) -> Unit,
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    onUpdateActionParam: (String, String, Float?, Boolean?) -> Unit = { _, _, _, _ -> },
    onPreviewAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAllActions: (List<com.example.core.ai.AiRecommendedAction>) -> Unit = {},
    canUndoAiAction: Boolean = false,
    onUndoAiAction: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val isExpert = isExpertExperience()
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "04 · Enhance", subtitle = "CLARITY, EXCITER, TRANSIENT PUNCH & PRESENCE", onBack = onBack)
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxHeight().widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Enhance",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.ENHANCE },
                    onRunAuto = onContextualAuto
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("GENRE / SOUND PROFILE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(EnhanceProfile.entries) { profile ->
                            FilterChip(
                                selected = params.profileName == profile.label,
                                onClick = { onApplyProfile(profile) },
                                label = { Text(profile.label) },
                                modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (params.profileName == profile.label) "Sélectionné" else "Non sélectionné" }
                            )
                        }
                    }
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LabeledSlider("Warmth (210 Hz)", formatSignedDb(params.warmthDb.toDouble()), params.warmthDb, -3f..4f) {
                            onParamsChange(params.copy(warmthDb = it))
                        }
                        LabeledSlider("Presence (3.4 kHz)", formatSignedDb(params.presenceDb.toDouble()), params.presenceDb, -3f..4f) {
                            onParamsChange(params.copy(presenceDb = it))
                        }
                        LabeledSlider("Clarity Shelf (8.5 kHz)", formatSignedDb(params.clarityDb.toDouble()), params.clarityDb, -3f..5f) {
                            onParamsChange(params.copy(clarityDb = it))
                        }
                        if (isExpert) {
                            LabeledSlider("Harmonic Exciter (Air)", "${(params.exciterAmount * 100).toInt()}%", params.exciterAmount, 0f..0.55f) {
                                onParamsChange(params.copy(exciterAmount = it))
                            }
                            LabeledSlider("Transient Punch", "${(params.transientPunch * 100).toInt()}%", params.transientPunch, 0f..0.55f) {
                                onParamsChange(params.copy(transientPunch = it))
                            }
                            LabeledSlider("Stereo Width", "${(params.stereoWidth * 100).toInt()}%", params.stereoWidth, 0.8f..1.3f) {
                                onParamsChange(params.copy(stereoWidth = it))
                            }
                            LabeledSlider("Target RMS Level", "%.1f dBFS".format(params.targetRmsDbfs), params.targetRmsDbfs, -24f..-11f) {
                                onParamsChange(params.copy(targetRmsDbfs = it))
                            }
                            LabeledSlider("Soft Ceiling", "%.1f dB".format(params.limiterCeilingDb), params.limiterCeilingDb, -3f..-0.2f) {
                                onParamsChange(params.copy(limiterCeilingDb = it))
                            }
                        } else {
                            Text(
                                "Normal mode shows Warmth, Presence & Clarity. Switch to Expert in Settings for Exciter, Transient Punch, Width & Ceiling controls.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item {
                val eTokens = LocalUaoTokens.current
                val eSendBg = eTokens.success
                val eSendFg = if (eSendBg.luminance() > 0.5f) MaterialTheme.colorScheme.onPrimary else Color.White
                Button(
                    onClick = { track?.let(onPreviewAndRun) },
                    enabled = track != null,
                    colors = ButtonDefaults.buttonColors(containerColor = eSendBg, contentColor = eSendFg),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("enhance_preview_button")
                ) {
                    AnimatedSendJobIcon(tint = eSendFg, stripeColor = eSendBg, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Calculs & Envoyer Enhance", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (outcome != null) {
                item { OutcomeVerificationCard(outcome, onPlayOutput, onOpenNextModule) }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.ENHANCE,
                    aiState = aiState,
                    quickPrompts = listOf("Conseils clarté & air", "Quel profil choisir ?"),
                    onAsk = onAskAi,
                    onClear = onClearAi,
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
                        ModuleType.MASTER to "Master V9",
                        ModuleType.COMPARE to "Compare A/B/C",
                        ModuleType.EXPORT to "Export",
                        ModuleType.METADATA to "Metadata",
                        ModuleType.REPORTS to "Rapports"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
        }
    }
}

@Composable
fun OutcomeVerificationCard(
    outcome: ProcessOutcome,
    onPlayOutput: (String, String) -> Unit,
    onOpenNextModule: ((ModuleType) -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().border(1.5.dp, NominalGreen, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Verified, contentDescription = null, tint = NominalGreen, modifier = Modifier.size(20.dp))
                Text("POST-RENDER VERIFICATION", style = MaterialTheme.typography.labelMedium, color = NominalGreen)
            }
            Text(outcome.outputName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(outcome.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile(
                    "LUFS Before→After",
                    "%.1f→%.1f".format(outcome.beforeAnalysis.lufsIntegrated, outcome.afterAnalysis.lufsIntegrated),
                    Modifier.weight(1f)
                )
                MetricTile(
                    "True Peak After",
                    "%.2f dBTP".format(outcome.afterAnalysis.truePeakDbtp),
                    Modifier.weight(1f),
                    "Was ${"%.2f".format(outcome.beforeAnalysis.truePeakDbtp)}",
                    accentColor = PeakAmber
                )
            }
            SpectrumCanvas(
                bandsDbA = outcome.beforeAnalysis.spectrumBandsDb,
                bandsDbB = outcome.afterAnalysis.spectrumBandsDb,
                labelA = "Before",
                labelB = "After"
            )
            OutlinedButton(
                onClick = { onPlayOutput(outcome.outputPath, outcome.outputName) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Audition Processed Output")
            }
            if (onOpenNextModule != null) {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.COMPARE to "Comparer A/B",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.ENHANCE to "Enhance",
                        ModuleType.EXPORT to "Export",
                        ModuleType.METADATA to "Metadata"
                    ),
                    onOpenModule = onOpenNextModule,
                    title = "ENCHAÎNER SUR LE RÉSULTAT"
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
