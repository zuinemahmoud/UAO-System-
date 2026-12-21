package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.ui.platform.LocalContext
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
import com.example.ui.theme.isExpertExperience
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isExpert = isExpertExperience()
    val status by LiveAudioPlayer.status.collectAsState()
    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = remember(telemetrySeq) { LiveAudioPlayer.dspChain.latestTelemetry }

    var params by remember { mutableStateOf(LiveAudioPlayer.dspChain.getParams()) }
    var presets by remember { mutableStateOf<List<LivePreset>>(LivePresetManager.BUILT_IN_PRESETS) }
    var presetCorrupt by remember { mutableStateOf<LivePresetLoadResult.Corrupted?>(null) }
    var confirmResetCorrupt by remember { mutableStateOf(false) }
    var activePresetId by remember { mutableStateOf("builtin_flat") }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var preparingWav by remember { mutableStateOf(false) }

    LaunchedEffect(storage.projectsDir) {
        when (val res = withContext(Dispatchers.IO) { LivePresetManager.loadAllDetailed(storage.projectsDir) }) {
            is LivePresetLoadResult.Loaded -> { presets = res.presets; presetCorrupt = null }
            is LivePresetLoadResult.Empty -> { presets = res.presets; presetCorrupt = null }
            is LivePresetLoadResult.Corrupted -> { presets = res.fallbackPresets; presetCorrupt = res }
        }
    }

    fun applyParams(next: LiveDspParams) {
        params = next
        LiveAudioPlayer.updateParams(next)
    }

    fun persistPresets(next: List<LivePreset>, allowOverwriteCorrupt: Boolean = false) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    LivePresetManager.saveCustom(storage.projectsDir, next, allowOverwriteCorrupt = allowOverwriteCorrupt)
                }
                presets = next
                if (allowOverwriteCorrupt) presetCorrupt = null
            } catch (e: Exception) {
                onMessage(e.message ?: "Could not save LIVE presets safely")
            }
        }
    }

    val builtInIds = remember { LivePresetManager.BUILT_IN_PRESETS.map { it.id }.toSet() }
    val activeCustom = presets.firstOrNull { it.id == activePresetId && it.id !in builtInIds }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "23 · LIVE Audio Console",
            subtitle = if (isExpert) "EXPERT · RBJ EQ → SOFT-KNEE COMP → SAT → OUT → LIMITER" else "NORMAL · ESSENTIAL LIVE CONTROLS & PRESETS",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            presetCorrupt?.let { err ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("CORRUPTED LIVE PRESETS FILE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text("${err.reason}\nBackup: ${err.backupFile?.name ?: "unavailable"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                err.backupFile?.let { bak ->
                                    OutlinedButton(onClick = {
                                        val intent = storage.buildShareIntent(bak, "application/json")
                                        context.startActivity(Intent.createChooser(intent, "Export Corrupt LIVE Presets"))
                                    }) { Text("Export Backup") }
                                }
                                Button(
                                    onClick = { confirmResetCorrupt = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                ) { Text("Reset Safely") }
                            }
                        }
                    }
                }
            }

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
                                when {
                                    status.isPlaying -> "ACTIVE · ${"%.1f".format(status.estimatedLatencyMs)} ms buf"
                                    status.isPaused -> "PAUSED"
                                    else -> "IDLE"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (status.isPlaying) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    if (status.isPlaying || status.isPaused) {
                                        LiveAudioPlayer.togglePause()
                                        return@Button
                                    }
                                    val t = track ?: return@Button
                                    preparingWav = true
                                    scope.launch {
                                        try {
                                            val (playFile, isTemp) = withContext(Dispatchers.IO) {
                                                val src = File(t.filePath)
                                                if (WavCodec.isWavFile(src)) src to false
                                                else {
                                                    val tmp = storage.createTempFile("live_pcm", "wav")
                                                    try {
                                                        MediaDecoder.decodeToTempWav(src, tmp) { !isActive }
                                                        tmp to true
                                                    } catch (e: Exception) {
                                                        runCatching { tmp.delete() }
                                                        throw e
                                                    }
                                                }
                                            }
                                            LiveAudioPlayer.playWav(playFile, t.displayName, deleteTempOnFinish = isTemp)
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
                                Icon(if (status.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (status.isPlaying) "Pause" else if (status.isPaused) "Resume" else "Play LIVE")
                            }
                            OutlinedButton(
                                onClick = { LiveAudioPlayer.stop() },
                                modifier = Modifier.testTag("live_stop_button")
                            ) { Text("Stop") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = params.bypass,
                                onClick = { applyParams(params.copy(bypass = !params.bypass)) },
                                label = { Text(if (params.bypass) "BYPASS (DRY)" else "WET ACTIVE") },
                                modifier = Modifier.weight(1f).testTag("live_bypass_chip")
                            )
                            FilterChip(
                                selected = params.monoFoldDown,
                                onClick = { applyParams(params.copy(monoFoldDown = !params.monoFoldDown)) },
                                label = { Text(if (params.monoFoldDown) "MONO CHECK" else "STEREO") },
                                modifier = Modifier.weight(1f).testTag("live_mono_chip")
                            )
                        }
                        if (status.durationMs > 0L) {
                            Slider(
                                value = (status.positionMs.toFloat() / status.durationMs.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { frac -> LiveAudioPlayer.seekToMs((frac * status.durationMs).toLong()) }
                            )
                        }
                        if (preparingWav) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Peak: ${"%.2f".format(telemetry.peakL)}/${"%.2f".format(telemetry.peakR)}", style = MaterialTheme.typography.labelSmall)
                            Text(
                                if (isExpert) "C/L GR: ${"%.1f".format(telemetry.compGrDb)}/${"%.1f".format(telemetry.limiterGrDb)} dB"
                                else "GR: ${"%.1f".format(telemetry.gainReductionDb)} dB",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (telemetry.gainReductionDb < -1f) PeakAmber else NominalGreen
                            )
                            Text("Corr: ${"%.2f".format(telemetry.correlation)}", style = MaterialTheme.typography.labelSmall)
                        }
                        if (isExpert) {
                            Text(
                                "Buffer: ${status.bufferSizeFrames} fr · Underruns: ${status.underrunCount} · Write errs: ${status.writeErrors}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (status.underrunCount > 0 || status.writeErrors > 0) PeakAmber else MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                            TextButton(
                                onClick = { saveDialogOpen = true },
                                enabled = presetCorrupt == null
                            ) { Text("+ Save") }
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
                        if (activeCustom != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = {
                                    val updated = presets.map { if (it.id == activeCustom.id) it.copy(isFavorite = !it.isFavorite) else it }
                                    persistPresets(updated)
                                }) { Text(if (activeCustom.isFavorite) "Unstar" else "Favorite") }
                                TextButton(onClick = {
                                    val dup = LivePresetManager.duplicate(activeCustom)
                                    persistPresets(presets + dup)
                                    activePresetId = dup.id
                                    onMessage("Duplicated → ${dup.name}")
                                }) { Text("Copy") }
                                TextButton(onClick = {
                                    persistPresets(presets.filterNot { it.id == activeCustom.id })
                                    activePresetId = "builtin_flat"
                                    onMessage("Deleted ${activeCustom.name}")
                                }) { Text("Delete") }
                            }
                        }
                    }
                }
            }

            // DSP Controls (progressive disclosure via NORMAL vs EXPERT)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (isExpert) "DSP CHAIN PARAMETERS (EXPERT)" else "ESSENTIAL TONE & LEVEL (NORMAL)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LiveSlider("Input Gain", params.inputGainDb, -18f..12f, "dB") { applyParams(params.copy(inputGainDb = it)) }
                        LiveSlider("Low Shelf (120 Hz)", params.lowEqDb, -12f..12f, "dB") { applyParams(params.copy(lowEqDb = it)) }
                        if (isExpert) {
                            LiveSlider("Mid Bell (1.2 kHz)", params.midEqDb, -12f..12f, "dB") { applyParams(params.copy(midEqDb = it)) }
                        }
                        LiveSlider("High Shelf (6.0 kHz)", params.highEqDb, -12f..12f, "dB") { applyParams(params.copy(highEqDb = it)) }
                        if (isExpert) {
                            LiveSlider("Comp Threshold", params.compThresholdDb, -36f..0f, "dB") { applyParams(params.copy(compThresholdDb = it)) }
                            LiveSlider("Comp Ratio", params.compRatio, 1f..10f, ":1") { applyParams(params.copy(compRatio = it)) }
                            LiveSlider("Tape Saturation", params.saturationDrive * 100f, 0f..100f, "%") { applyParams(params.copy(saturationDrive = it / 100f)) }
                            LiveSlider("Limiter Ceiling", params.limiterCeilingDb, -6f..0f, "dB") { applyParams(params.copy(limiterCeilingDb = it)) }
                        }
                        LiveSlider("Output Gain (pre-limiter)", params.outputGainDb, -24f..6f, "dB") { applyParams(params.copy(outputGainDb = it)) }
                    }
                }
            }
        }
    }

    if (confirmResetCorrupt) {
        AlertDialog(
            onDismissRequest = { confirmResetCorrupt = false },
            title = { Text("Reset corrupted LIVE presets?") },
            text = { Text("A backup (.corrupt.bak) is preserved. Confirming restores built-in presets safely.") },
            confirmButton = {
                Button(onClick = {
                    confirmResetCorrupt = false
                    persistPresets(LivePresetManager.BUILT_IN_PRESETS, allowOverwriteCorrupt = true)
                    onMessage("LIVE presets reset safely (backup preserved).")
                }) { Text("Confirm Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmResetCorrupt = false }) { Text("Cancel") } }
        )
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
                    activePresetId = np.id
                    persistPresets(presets + np)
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
