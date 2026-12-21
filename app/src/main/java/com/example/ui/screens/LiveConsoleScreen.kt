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
import androidx.compose.ui.unit.dp
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.live.*
import com.example.core.models.AudioTrackItem
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun LiveConsoleScreen(
    track: AudioTrackItem?,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val status by LiveAudioPlayer.status.collectAsState()
    val telemetry by LiveAudioPlayer.telemetry.collectAsState()

    var params by remember { mutableStateOf(LiveAudioPlayer.dspChain.getParams()) }
    var presets by remember { mutableStateOf<List<LivePreset>>(LivePresetManager.BUILT_IN_PRESETS) }
    var activePresetId by remember { mutableStateOf("builtin_flat") }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var preparingWav by remember { mutableStateOf(false) }

    LaunchedEffect(storage.projectsDir) {
        presets = withContext(Dispatchers.IO) { LivePresetManager.loadAll(storage.projectsDir) }
    }

    fun applyParams(next: LiveDspParams) {
        params = next
        LiveAudioPlayer.updateParams(next)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "23 · LIVE Audio Console",
            subtitle = "REAL-TIME PCM DSP: GAIN → EQ → COMP → SAT → LIMITER",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            // Transport & Status
            item {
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
                            Text("UAO PLAYER LIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(
                                if (status.isPlaying) "ACTIVE · ${"%.1f".format(status.estimatedLatencyMs)} ms buf" else "IDLE",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (status.isPlaying) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    val t = track ?: return@Button
                                    preparingWav = true
                                    scope.launch {
                                        try {
                                            val playFile = withContext(Dispatchers.IO) {
                                                val src = File(t.filePath)
                                                if (WavCodec.isWavFile(src)) src
                                                else storage.createTempFile("live_pcm", "wav").also {
                                                    MediaDecoder.decodeToTempWav(src, it) { false }
                                                }
                                            }
                                            LiveAudioPlayer.playWav(playFile, t.displayName)
                                        } catch (e: Exception) {
                                            onMessage("LIVE prepare error: ${e.message ?: "Failed"}")
                                        } finally {
                                            preparingWav = false
                                        }
                                    }
                                },
                                enabled = track != null && !preparingWav,
                                modifier = Modifier.weight(1f).testTag("live_play_button")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Play LIVE")
                            }
                            OutlinedButton(
                                onClick = { LiveAudioPlayer.stop() },
                                modifier = Modifier.weight(0.7f).testTag("live_stop_button")
                            ) { Text("Stop") }
                            FilterChip(
                                selected = params.bypass,
                                onClick = { applyParams(params.copy(bypass = !params.bypass)) },
                                label = { Text(if (params.bypass) "DRY" else "WET") },
                                modifier = Modifier.testTag("live_bypass_chip")
                            )
                        }
                        if (preparingWav) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Peak L/R: ${"%.2f".format(telemetry.peakL)} / ${"%.2f".format(telemetry.peakR)}", style = MaterialTheme.typography.labelSmall)
                            Text("GR: ${"%.1f".format(telemetry.gainReductionDb)} dB", style = MaterialTheme.typography.labelSmall, color = if (telemetry.gainReductionDb < -1f) PeakAmber else NominalGreen)
                            Text("Corr: ${"%.2f".format(telemetry.correlation)}", style = MaterialTheme.typography.labelSmall)
                        }
                        status.error?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // Preset Manager
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("LIVE PRESET MANAGER", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = { saveDialogOpen = true }) { Text("+ Save Preset") }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(presets, key = { it.id }) { p ->
                                FilterChip(
                                    selected = activePresetId == p.id,
                                    onClick = {
                                        activePresetId = p.id
                                        applyParams(p.params)
                                        onMessage("Applied LIVE preset: ${p.name}")
                                    },
                                    label = { Text(if (p.isFavorite) "★ ${p.name}" else p.name) }
                                )
                            }
                        }
                    }
                }
            }

            // DSP Controls
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("DSP CHAIN PARAMETERS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        LiveSlider("Input Gain", params.inputGainDb, -18f..12f, "dB") { applyParams(params.copy(inputGainDb = it)) }
                        LiveSlider("Low EQ (140 Hz)", params.lowEqDb, -12f..12f, "dB") { applyParams(params.copy(lowEqDb = it)) }
                        LiveSlider("Mid EQ (1.1 kHz)", params.midEqDb, -12f..12f, "dB") { applyParams(params.copy(midEqDb = it)) }
                        LiveSlider("High EQ (5.2 kHz)", params.highEqDb, -12f..12f, "dB") { applyParams(params.copy(highEqDb = it)) }
                        LiveSlider("Comp Threshold", params.compThresholdDb, -36f..0f, "dB") { applyParams(params.copy(compThresholdDb = it)) }
                        LiveSlider("Comp Ratio", params.compRatio, 1f..10f, ":1") { applyParams(params.copy(compRatio = it)) }
                        LiveSlider("Tape Saturation", params.saturationDrive * 100f, 0f..100f, "%") { applyParams(params.copy(saturationDrive = it / 100f)) }
                        LiveSlider("Limiter Ceiling", params.limiterCeilingDb, -6f..0f, "dB") { applyParams(params.copy(limiterCeilingDb = it)) }
                        LiveSlider("Output Gain", params.outputGainDb, -24f..6f, "dB") { applyParams(params.copy(outputGainDb = it)) }
                    }
                }
            }
        }
    }

    if (saveDialogOpen) {
        AlertDialog(
            onDismissRequest = { saveDialogOpen = false },
            title = { Text("Save LIVE Preset") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Preset name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = newPresetName.trim().ifBlank { "Custom LIVE" }
                    val np = LivePreset(name = name, params = params)
                    val updated = presets + np
                    presets = updated
                    activePresetId = np.id
                    scope.launch(Dispatchers.IO) { LivePresetManager.saveCustom(storage.projectsDir, updated) }
                    newPresetName = ""
                    saveDialogOpen = false
                    onMessage("Saved LIVE preset: $name")
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { saveDialogOpen = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun LiveSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String,
    onChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text("${"%.1f".format(value)} $unit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
