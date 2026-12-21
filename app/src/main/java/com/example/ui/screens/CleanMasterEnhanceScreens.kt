package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.models.*
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

@Composable
fun CleanScreen(
    track: AudioTrackItem?,
    params: CleanParams,
    outcome: ProcessOutcome?,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onParamsChange: (CleanParams) -> Unit,
    onPreviewAndRun: (AudioTrackItem) -> Unit,
    onPlayOutput: (String, String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "02 · Cleaning", subtitle = "NON-DESTRUCTIVE RESTORATION & DEFECT REPAIR", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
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
                        ToggleRow("Trim Leading/Trailing Silence", "Uses threshold below", params.trimEdges) {
                            onParamsChange(params.copy(trimEdges = it))
                        }
                        LabeledSlider("Silence Detection Threshold", "${params.silenceDetectThresholdDb.toInt()} dB", params.silenceDetectThresholdDb, -66f..-30f) {
                            onParamsChange(params.copy(silenceDetectThresholdDb = it))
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
        }
    }
}

@Composable
fun MasterScreen(
    track: AudioTrackItem?,
    params: MasterParams,
    outcome: ProcessOutcome?,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onParamsChange: (MasterParams) -> Unit,
    onPreviewAndRun: (AudioTrackItem) -> Unit,
    onPlayOutput: (String, String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "03 · Master V9", subtitle = "CLEAN-ROOM UAO-V9 DSP CHAIN · POST-RENDER VERIFY", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                        Text(
                            "Clean-room UAO-V9 Android DSP chain (private MFTH V9 scripts were inaccessible in this environment). All before/after metrics are measured from real rendered audio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            // Target loudness quick profiles
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Streaming" to -14f, "Broadcast" to -16f, "Club" to -10.5f).forEach { (label, lufs) ->
                        FilterChip(
                            selected = kotlin.math.abs(params.targetLufs - lufs) < 0.2f,
                            onClick = { onParamsChange(params.copy(presetName = "UAO-V9 $label", targetLufs = lufs)) },
                            label = { Text("$label $lufs") },
                            modifier = Modifier.weight(1f)
                        )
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
                        LabeledSlider("Target Integrated LUFS", "%.1f LUFS".format(params.targetLufs), params.targetLufs, -20f..-8f) {
                            onParamsChange(params.copy(targetLufs = it))
                        }
                        LabeledSlider("True-Peak Ceiling", "%.1f dBTP".format(params.ceilingDbtp), params.ceilingDbtp, -3.0f..-0.2f) {
                            onParamsChange(params.copy(ceilingDbtp = it))
                        }
                        LabeledSlider("Sub-Rumble HPF", "${params.highPassHz.toInt()} Hz", params.highPassHz, 20f..80f) {
                            onParamsChange(params.copy(highPassHz = it))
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
                        Text("BUS DYNAMICS & STEREO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        LabeledSlider("Compressor Threshold", "${params.compThresholdDb.toInt()} dB", params.compThresholdDb, -30f..-4f) {
                            onParamsChange(params.copy(compThresholdDb = it))
                        }
                        LabeledSlider("Ratio", "%.1f:1".format(params.compRatio), params.compRatio, 1.2f..6f) {
                            onParamsChange(params.copy(compRatio = it))
                        }
                        LabeledSlider("M/S Stereo Width", "${(params.stereoWidth * 100).toInt()}%", params.stereoWidth, 0.7f..1.35f) {
                            onParamsChange(params.copy(stereoWidth = it))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Output Bit Depth:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            FilterChip(selected = params.outputBitDepth == 16, onClick = { onParamsChange(params.copy(outputBitDepth = 16)) }, label = { Text("16-bit") })
                            FilterChip(selected = params.outputBitDepth == 24, onClick = { onParamsChange(params.copy(outputBitDepth = 24)) }, label = { Text("24-bit") })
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
                    Text("Preview Plan & Master V9")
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
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onParamsChange: (EnhanceParams) -> Unit,
    onPreviewAndRun: (AudioTrackItem) -> Unit,
    onPlayOutput: (String, String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "04 · Enhance", subtitle = "RESTRAINED CLARITY, PRESENCE & LEVEL CONTROL", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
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
                        LabeledSlider("Stereo Width", "${(params.stereoWidth * 100).toInt()}%", params.stereoWidth, 0.8f..1.3f) {
                            onParamsChange(params.copy(stereoWidth = it))
                        }
                        LabeledSlider("Target RMS Level", "%.1f dBFS".format(params.targetRmsDbfs), params.targetRmsDbfs, -24f..-11f) {
                            onParamsChange(params.copy(targetRmsDbfs = it))
                        }
                        LabeledSlider("Soft Ceiling", "%.1f dB".format(params.limiterCeilingDb), params.limiterCeilingDb, -3f..-0.2f) {
                            onParamsChange(params.copy(limiterCeilingDb = it))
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
