package com.example.ui.screens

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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.models.*
import com.example.ui.components.*
import com.example.ui.theme.LocalExperienceMode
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
    onUndoAiAction: () -> Unit = {}
) {
    val isExpert = isExpertExperience()
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "02 · Cleaning", subtitle = "NON-DESTRUCTIVE RESTORATION & DEFECT REPAIR", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Cleaning",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.CLEANING },
                    onRunAuto = onContextualAuto
                )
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
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilterChip(
                                        selected = params.deHumHz == 60,
                                        onClick = { onParamsChange(params.copy(deHumHz = 60)) },
                                        label = { Text("60 Hz (US)") },
                                        modifier = Modifier.weight(1f)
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
                        if (isExpert) {
                            LabeledSlider("Silence Detection Threshold", "${params.silenceDetectThresholdDb.toInt()} dB", params.silenceDetectThresholdDb, -66f..-30f) {
                                onParamsChange(params.copy(silenceDetectThresholdDb = it))
                            }
                        } else {
                            Text(
                                "Normal mode shows essential restoration toggles. Switch to Expert in Settings for De-Hum, Click Repair, Noise Gate & thresholds (saved values stay active).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = { track?.let(onPreviewAndRun) },
                    enabled = track != null,
                    modifier = Modifier.fillMaxWidth().testTag("clean_preview_button")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Preview Plan & Clean")
                }
            }
            if (outcome != null) {
                item { OutcomeVerificationCard(outcome, onPlayOutput) }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.CLEANING,
                    aiState = aiState,
                    quickPrompts = listOf("Nettoyage doux recommandé", "Réglage anti-bruit voix"),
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
    onUndoAiAction: () -> Unit = {}
) {
    var refExpanded by remember { mutableStateOf(false) }
    val isExpert = isExpertExperience()

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "03 · Master V9 Pro", subtitle = "10-STAGE UAO-V9 DSP CHAIN · POST-RENDER VERIFY", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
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
                    Text("MASTERING ENGINE MODE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !params.useMfthReferenceChain,
                            onClick = { onParamsChange(params.copy(useMfthReferenceChain = false)) },
                            label = { Text("UAO-V9 Pro (Universal)", maxLines = 1) },
                            modifier = Modifier.weight(1f).testTag("master_mode_uaov9")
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
                            modifier = Modifier.weight(1f).testTag("master_mode_mfth")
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
                                FilterChip(selected = params.outputBitDepth == 16, onClick = { onParamsChange(params.copy(outputBitDepth = 16)) }, label = { Text("16-bit") })
                                FilterChip(selected = params.outputBitDepth == 24, onClick = { onParamsChange(params.copy(outputBitDepth = 24)) }, label = { Text("24-bit") })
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
            // 8 Original UAO Mastering Styles + Intensity (All Free)
            item {
                var selectedStyle by remember { mutableStateOf(com.example.core.models.UaoMasterStyle.UNIVERSAL) }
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
                            }) { Text("Reset") }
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
                                    modifier = Modifier.testTag("master_style_${style.id}")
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
                                    modifier = Modifier.weight(1f)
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
                            FilterChip(selected = params.outputBitDepth == 16, onClick = { onParamsChange(params.copy(outputBitDepth = 16)) }, label = { Text("16-bit") })
                            FilterChip(selected = params.outputBitDepth == 24, onClick = { onParamsChange(params.copy(outputBitDepth = 24)) }, label = { Text("24-bit") })
                        }
                    }
                }
            }
            }
            item {
                Button(
                    onClick = { track?.let(onPreviewAndRun) },
                    enabled = track != null,
                    modifier = Modifier.fillMaxWidth().testTag("master_preview_button")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (params.useMfthReferenceChain) "Preview Plan & Master (MFTH Ref)" else "Preview Plan & Master V9 Pro")
                }
            }
            if (outcome != null) {
                item { OutcomeVerificationCard(outcome, onPlayOutput) }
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
    onUndoAiAction: () -> Unit = {}
) {
    val isExpert = isExpertExperience()
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "04 · Enhance", subtitle = "CLARITY, EXCITER, TRANSIENT PUNCH & PRESENCE", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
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
                    Text("GENRE / SOUND PROFILE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(EnhanceProfile.entries) { profile ->
                            FilterChip(
                                selected = params.profileName == profile.label,
                                onClick = { onApplyProfile(profile) },
                                label = { Text(profile.label) }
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
                Button(
                    onClick = { track?.let(onPreviewAndRun) },
                    enabled = track != null,
                    modifier = Modifier.fillMaxWidth().testTag("enhance_preview_button")
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Preview Plan & Enhance")
                }
            }
            if (outcome != null) {
                item { OutcomeVerificationCard(outcome, onPlayOutput) }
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
        }
    }
}

@Composable
fun OutcomeVerificationCard(
    outcome: ProcessOutcome,
    onPlayOutput: (String, String) -> Unit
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
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Audition Processed Output")
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
