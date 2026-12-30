package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.ai.AiUiState
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.live.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import com.example.ui.theme.isExpertExperience
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun LiveConsoleScreen(
    track: AudioTrackItem?,
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {},
    onMessage: (String) -> Unit,
    onIndexOutputFile: (File, Long?) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isExpert = isExpertExperience()
    val status by LiveAudioPlayer.status.collectAsState()
    val systemCapStatus by UaoSystemCaptureService.status.collectAsState()
    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = remember(telemetrySeq) { LiveAudioPlayer.dspChain.latestTelemetry }

    var params by remember { mutableStateOf(LiveAudioPlayer.dspChain.getParams()) }
    var autoSuggestion by remember(track?.id, analysis?.analyzedAt) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var presets by remember { mutableStateOf<List<LivePreset>>(LivePresetManager.BUILT_IN_PRESETS) }
    var presetCorrupt by remember { mutableStateOf<LivePresetLoadResult.Corrupted?>(null) }
    var confirmResetCorrupt by remember { mutableStateOf(false) }
    var activePresetId by remember { mutableStateOf("builtin_flat") }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var captureRecordToWav by remember { mutableStateOf(true) }
    var captureMonitorSpeaker by remember { mutableStateOf(false) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            val outWav = if (captureRecordToWav) storage.createUniqueOutputFile("system_live_capture.wav") else null
            UaoSystemCaptureService.onCaptureFinishedCallback = { path ->
                path?.takeIf { it.isNotBlank() }?.let { p ->
                    val f = File(p)
                    if (f.exists() && f.length() > 44L) onIndexOutputFile(f, track?.id)
                }
            }
            UaoSystemCaptureService.start(
                context = context,
                resultCode = res.resultCode,
                resultData = data,
                outputWavFile = outWav,
                monitorOutput = captureMonitorSpeaker
            )
            onMessage("System LIVE AudioPlaybackCapture started.")
        } else {
            onMessage("MediaProjection consent canceled.")
        }
    }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }
        } else {
            onMessage("RECORD_AUDIO permission denied for System LIVE capture.")
        }
    }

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
                UaoErrorLogStore.log(context, "LIVE_CONSOLE", "Failed to save LIVE presets: ${e.message ?: "unknown"}", e)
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
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Console LIVE",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        val s = ContextualAutoEngine.suggestForLive(track, analysis)
                        autoSuggestion = s
                        s.liveParams?.let { applyParams(it) }
                        onMessage(s.title)
                    }
                )
            }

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
                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                val intent = storage.buildShareIntent(bak, "application/json")
                                                context.startActivity(Intent.createChooser(intent, "Export Corrupt LIVE Presets"))
                                            }.onFailure { e ->
                                                onMessage("Export impossible : ${e.message ?: "Erreur"}")
                                            }
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Export Backup") }
                                }
                                Button(
                                    onClick = { confirmResetCorrupt = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.heightIn(min = 48.dp)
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
                            Text(
                                "UAO PLAYER LIVE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                when {
                                    status.isPlaying -> "${status.streamingMode} · ${"%.1f".format(status.estimatedLatencyMs)} ms"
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
                                    LiveAudioPlayer.playFile(File(t.filePath), t.displayName, context)
                                },
                                enabled = track != null,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_play_button")
                            ) {
                                Icon(if (status.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (status.isPlaying) "Pause" else if (status.isPaused) "Resume" else "Play LIVE")
                            }
                            OutlinedButton(
                                onClick = { LiveAudioPlayer.stop() },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("live_stop_button")
                            ) { Text("Stop") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = params.bypass,
                                onClick = { applyParams(params.copy(bypass = !params.bypass)) },
                                label = { Text(if (params.bypass) "BYPASS (DRY)" else "WET ACTIVE") },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (params.bypass) "Bypass actif" else "Traitement actif" }
                                    .testTag("live_bypass_chip")
                            )
                            FilterChip(
                                selected = params.monoFoldDown,
                                onClick = { applyParams(params.copy(monoFoldDown = !params.monoFoldDown)) },
                                label = { Text(if (params.monoFoldDown) "MONO CHECK" else "STEREO") },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (params.monoFoldDown) "Écoute mono" else "Écoute stéréo" }
                                    .testTag("live_mono_chip")
                            )
                        }
                        if (status.durationMs > 0L) {
                            Slider(
                                value = (status.positionMs.toFloat() / status.durationMs.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { frac -> LiveAudioPlayer.seekToMs((frac * status.durationMs).toLong()) }
                            )
                        }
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

            // System LIVE (Android 10+ AudioPlaybackCapture)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "SYSTEM LIVE (AUDIO PLAYBACK CAPTURE)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                when {
                                    !systemCapStatus.apiSupported -> "API 29+ ONLY"
                                    systemCapStatus.isCapturing -> "CAPTURING · ${systemCapStatus.framesCaptured / 48000}s"
                                    else -> "READY"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (systemCapStatus.isCapturing) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "Routes playback audio from other Android apps through LIVE DSP FX and visualizers (no root, uses Android MediaProjection).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = captureRecordToWav,
                                onClick = { if (!systemCapStatus.isCapturing) captureRecordToWav = !captureRecordToWav },
                                label = { Text("Save WAV Copy") },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (captureRecordToWav) "Enregistrement WAV activé" else "Désactivé" }
                            )
                            FilterChip(
                                selected = captureMonitorSpeaker,
                                onClick = { if (!systemCapStatus.isCapturing) captureMonitorSpeaker = !captureMonitorSpeaker },
                                label = { Text("Live Monitor") },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (captureMonitorSpeaker) "Monitoring actif" else "Monitoring muet" }
                            )
                        }
                        if (!systemCapStatus.isCapturing) {
                            OutlinedButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                                        onMessage("AudioPlaybackCapture requires Android 10 (API 29+).")
                                        return@OutlinedButton
                                    }
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (!granted) {
                                        recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                        projectionLauncher.launch(mpm.createScreenCaptureIntent())
                                    }
                                },
                                enabled = systemCapStatus.apiSupported,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("system_live_start_button")
                            ) {
                                Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Start System LIVE Capture")
                            }
                        } else {
                            Button(
                                onClick = { UaoSystemCaptureService.stop(context) },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("system_live_stop_button")
                            ) {
                                Text("Stop System LIVE Capture")
                            }
                        }
                        systemCapStatus.error?.let {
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
                            Text(
                                "LIVE PRESET MANAGER",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            TextButton(
                                onClick = { saveDialogOpen = true },
                                enabled = presetCorrupt == null,
                                modifier = Modifier.heightIn(min = 48.dp)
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
                                    label = { Text(if (p.isFavorite) "★ ${p.name}" else p.name) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .semantics { stateDescription = if (activePresetId == p.id) "Preset actif" else "Inactif" }
                                )
                            }
                        }
                        if (activeCustom != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(
                                    onClick = {
                                        val updated = presets.map { if (it.id == activeCustom.id) it.copy(isFavorite = !it.isFavorite) else it }
                                        persistPresets(updated)
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text(if (activeCustom.isFavorite) "Unstar" else "Favorite") }
                                TextButton(
                                    onClick = {
                                        val dup = LivePresetManager.duplicate(activeCustom)
                                        persistPresets(presets + dup)
                                        activePresetId = dup.id
                                        onMessage("Duplicated → ${dup.name}")
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Copy") }
                                TextButton(
                                    onClick = {
                                        persistPresets(presets.filterNot { it.id == activeCustom.id })
                                        activePresetId = "builtin_flat"
                                        onMessage("Deleted ${activeCustom.name}")
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Delete") }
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
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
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

            item {
                UaoAiAssistantCard(
                    module = ModuleType.LIVE_CONSOLE,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Optimiser la chaîne LIVE pour cette piste",
                        "Éviter l'écrêtage en direct (-0.8 dBTP)",
                        "Réglage écoute casque vs enceinte"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.VISUALIZER_STUDIO to "Visualiseur (24)",
                        ModuleType.FX_RACK to "FX Rack (16)",
                        ModuleType.MASTER to "Master (03)",
                        ModuleType.AUDIO_EDITOR to "Éditeur (13)",
                        ModuleType.EXPORT to "Export (09)"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }

    if (confirmResetCorrupt) {
        AlertDialog(
            onDismissRequest = { confirmResetCorrupt = false },
            title = { Text("Réinitialiser les presets LIVE corrompus ?") },
            text = { Text("Une sauvegarde (.corrupt.bak) est conservée. La confirmation restaure les presets intégrés en toute sécurité.") },
            confirmButton = {
                Button(onClick = {
                    confirmResetCorrupt = false
                    persistPresets(LivePresetManager.BUILT_IN_PRESETS, allowOverwriteCorrupt = true)
                    onMessage("Presets LIVE réinitialisés (sauvegarde conservée).")
                }) { Text("Confirmer") }
            },
            dismissButton = { TextButton(onClick = { confirmResetCorrupt = false }) { Text("Annuler") } }
        )
    }

    if (saveDialogOpen) {
        AlertDialog(
            onDismissRequest = { saveDialogOpen = false },
            title = { Text("Enregistrer le preset LIVE") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Nom du preset") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = newPresetName.trim().ifBlank { "LIVE perso" }
                    val np = LivePreset(name = name, params = params)
                    activePresetId = np.id
                    persistPresets(presets + np)
                    newPresetName = ""
                    saveDialogOpen = false
                    onMessage("Preset LIVE enregistré : $name")
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { saveDialogOpen = false }) { Text("Annuler") } }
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
