package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AiUiState
import com.example.core.audio.HighResWaveformData
import com.example.core.audio.HighResWaveformExtractor
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.audio.WaveformRegion
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.dsp.AudioEditorEngine
import com.example.core.dsp.EditorOpType
import com.example.core.dsp.EditorProjectSnapshot
import com.example.core.dsp.EditorStepRecord
import com.example.core.dsp.MultitrackLayer
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.qa.AudioQualityVerifier
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.HighResWaveformView
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.components.WaveformToolMode
import com.example.ui.components.formatDuration
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.AlertDialog
import com.example.core.dsp.LabeledWaveformMarker
import com.example.core.playback.PlaybackState
import com.example.ui.components.SafExportDialog
import com.example.ui.components.SafExportMode
import com.example.ui.components.WaveformCompareMode

@Composable
fun AudioEditorScreen(
    track: AudioTrackItem?,
    allTracks: List<AudioTrackItem> = emptyList(),
    analysis: AnalysisResult? = null,
    playback: PlaybackState = PlaybackState(),
    aiState: AiUiState = AiUiState.Idle,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onPlayOutput: (String, String) -> Unit,
    onIndexOutputFile: (File, Long?) -> Unit,
    onSeekPlayback: (Int) -> Unit = {},
    onTogglePause: () -> Unit = {},
    onPlayRegion: (String, String, Int, Int, Boolean) -> Unit = { _, _, _, _, _ -> },
    onSetRegionLoop: (Int?, Int?, Boolean) -> Unit = { _, _, _ -> },
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onMessage: (String) -> Unit,
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waveformData by remember(track?.id) { mutableStateOf<HighResWaveformData?>(null) }
    var comparisonWaveform by remember(track?.id) { mutableStateOf<HighResWaveformData?>(null) }
    var compareMode by remember(track?.id) { mutableStateOf(WaveformCompareMode.A_ONLY) }
    var waveformLoading by remember(track?.id) { mutableStateOf(false) }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var startFrac by remember(track?.id) { mutableFloatStateOf(0f) }
    var endFrac by remember(track?.id) { mutableFloatStateOf(1f) }
    var gainDb by remember(track?.id) { mutableFloatStateOf(0f) }
    var fadeMs by remember(track?.id) { mutableIntStateOf(500) }
    var regionLoopEnabled by remember(track?.id) { mutableStateOf(false) }
    var showFineAdjust by remember { mutableStateOf(false) }
    var labeledMarkers by remember(track?.id) { mutableStateOf<List<LabeledWaveformMarker>>(emptyList()) }
    var focusMarkerFraction by remember { mutableStateOf<Float?>(null) }
    var showAddMarkerDialog by remember { mutableStateOf(false) }
    var editingMarker by remember { mutableStateOf<LabeledWaveformMarker?>(null) }
    var pendingSafTrimFile by remember { mutableStateOf<File?>(null) }
    var undoStack by remember(track?.id) { mutableStateOf<List<EditorStepRecord>>(emptyList()) }
    var redoStack by remember(track?.id) { mutableStateOf<List<EditorStepRecord>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var lastOutputPath by remember(track?.id) { mutableStateOf<String?>(null) }
    var lastOutputName by remember(track?.id) { mutableStateOf<String?>(null) }
    var mixTrackBId by remember { mutableStateOf<Long?>(null) }
    var mixGainA by remember { mutableFloatStateOf(0f) }
    var mixGainB by remember { mutableFloatStateOf(0f) }
    var mixPanA by remember { mutableFloatStateOf(-0.15f) }
    var mixPanB by remember { mutableFloatStateOf(0.15f) }
    var muteA by remember { mutableStateOf(false) }
    var muteB by remember { mutableStateOf(false) }
    var soloA by remember { mutableStateOf(false) }
    var soloB by remember { mutableStateOf(false) }

    LaunchedEffect(track?.filePath) {
        val t = track ?: run {
            waveformData = null
            waveformLoading = false
            return@LaunchedEffect
        }
        waveformLoading = true
        waveformData = try {
            withContext(Dispatchers.IO) {
                val src = File(t.filePath)
                if (!src.exists()) {
                    null
                } else if (WavCodec.isWavFile(src)) {
                    HighResWaveformExtractor.extractFromWav(src, bins = 1024)
                } else {
                    val tmp = storage.createTempFile("ed_wf", "wav")
                    try {
                        MediaDecoder.decodeToTempWav(src, tmp) { false }
                        HighResWaveformExtractor.extractFromWav(tmp, bins = 1024)
                    } catch (_: Exception) {
                        null
                    } finally {
                        tmp.delete()
                    }
                }
            }
        } finally {
            waveformLoading = false
        }
    }

    LaunchedEffect(lastOutputPath) {
        val outPath = lastOutputPath ?: run {
            comparisonWaveform = null
            compareMode = WaveformCompareMode.A_ONLY
            return@LaunchedEffect
        }
        val outData = withContext(Dispatchers.IO) {
            val f = File(outPath)
            if (f.exists() && WavCodec.isWavFile(f)) {
                HighResWaveformExtractor.extractFromWav(f, bins = 1024)
            } else {
                null
            }
        }
        comparisonWaveform = outData
        if (outData != null && compareMode == WaveformCompareMode.A_ONLY) {
            compareMode = WaveformCompareMode.OVERLAY
        }
    }

    val totalMsForPlayback = remember(waveformData?.durationMs, track?.durationMs, playback.durationMs) {
        waveformData?.durationMs?.takeIf { it > 0L }
            ?: track?.durationMs?.takeIf { it > 0L }
            ?: playback.durationMs.toLong().coerceAtLeast(0L)
    }

    val activePlayheadFraction = remember(playback.activePath, playback.positionMs, playback.durationMs, track?.filePath, lastOutputPath) {
        val matchesCurrent = track != null && (playback.activePath == track.filePath || (lastOutputPath != null && playback.activePath == lastOutputPath))
        if (matchesCurrent && playback.durationMs > 0) {
            (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
    }

    val isPlayingCurrent = track != null &&
        playback.isPlaying &&
        (playback.activePath == track.filePath || (lastOutputPath != null && playback.activePath == lastOutputPath))

    // Live-sync loop boundaries while the user adjusts region handles
    LaunchedEffect(startFrac, endFrac, regionLoopEnabled, totalMsForPlayback) {
        if (totalMsForPlayback > 0L && regionLoopEnabled) {
            onSetRegionLoop(
                (startFrac * totalMsForPlayback).toInt(),
                (endFrac * totalMsForPlayback).toInt(),
                true
            )
        }
    }

    fun executeOp(op: EditorOpType, exportToSafAfter: Boolean = false) {
        val t = track ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val src = File(t.filePath)
                    if (!src.exists()) throw IllegalStateException("Fichier source introuvable sur le disque")
                    val hashBefore = PathSecurity.sha256(src)
                    val base = PathSecurity.sanitizeBaseName(t.displayName)
                    val suffix = op.name.lowercase()
                    val target = storage.createUniqueOutputFile("${base}_ed_$suffix.wav")
                    val tempIn = if (WavCodec.isWavFile(src)) src else storage.createTempFile("ed_in", "wav").also {
                        MediaDecoder.decodeToTempWav(src, it) { false }
                    }
                    val tempOut = storage.createTempFile("ed_out", "wav")
                    try {
                        AudioEditorEngine.applyOperation(tempIn, tempOut, op, startFrac, endFrac, gainDb, fadeMs)
                        PathSecurity.atomicCommit(tempOut, target, storage.dataRoot)
                        val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, target)
                        if (!qa.sourceIntegrityOk) throw SecurityException("Intégrité SHA-256 source altérée !")
                        target to qa.passed
                    } finally {
                        if (tempIn != src && tempIn.exists()) tempIn.delete()
                        if (tempOut.exists()) tempOut.delete()
                    }
                }
                val (file, qaOk) = result
                val step = EditorStepRecord(op, startFrac, endFrac, gainDb, fadeMs)
                undoStack = undoStack + step
                redoStack = emptyList()
                lastOutputPath = file.absolutePath
                lastOutputName = file.name
                onIndexOutputFile(file, t.id)
                onMessage("${op.label} enregistré → ${file.name} (QA=${if (qaOk) "OK" else "WARN"})")
                if (exportToSafAfter) {
                    pendingSafTrimFile = file
                }
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "AUDIO_EDITOR", "Op ${op.name} failed: ${e.message}", e)
                onMessage("Erreur éditeur : ${e.message ?: "Échec"}")
            } finally {
                busy = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "13 · Éditeur Audio",
            subtitle = "FORME D'ONDE NON DESTRUCTIVE · DÉCOUPE, BOUCLE, FONDU, A/B & MARQUEURS",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            // Visionneuse haute résolution + transport boucle + superposition A/B
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HighResWaveformView(
                        waveform = waveformData,
                        comparisonWaveform = comparisonWaveform,
                        compareMode = compareMode,
                        onCompareModeChange = { compareMode = it },
                        region = WaveformRegion(startFrac, endFrac),
                        onRegionChange = { next ->
                            startFrac = next.startFrac.coerceIn(0f, 0.99f)
                            endFrac = next.endFrac.coerceIn((startFrac + 0.005f).coerceAtMost(1f), 1f)
                        },
                        playheadFraction = activePlayheadFraction,
                        onSeek = { frac ->
                            if (totalMsForPlayback > 0L) {
                                val targetMs = (frac * totalMsForPlayback).toInt()
                                if (track != null && playback.activePath != track.filePath && playback.activePath != lastOutputPath) {
                                    onPlayRegion(track.filePath, track.displayName, targetMs, (endFrac * totalMsForPlayback).toInt(), regionLoopEnabled)
                                } else {
                                    onSeekPlayback(targetMs)
                                }
                            }
                        },
                        isPlayingSelection = isPlayingCurrent,
                        isRegionLooping = regionLoopEnabled,
                        onPlaySelection = track?.let { tr ->
                            {
                                if (isPlayingCurrent) {
                                    onTogglePause()
                                } else {
                                    val sMs = (startFrac * totalMsForPlayback).toInt()
                                    val eMs = (endFrac * totalMsForPlayback).toInt()
                                    val outPath = lastOutputPath
                                    val activePath = if (compareMode == WaveformCompareMode.B_ONLY && outPath != null) {
                                        outPath
                                    } else {
                                        tr.filePath
                                    }
                                    val activeLabel = if (activePath == lastOutputPath) (lastOutputName ?: tr.displayName) else tr.displayName
                                    onPlayRegion(activePath, activeLabel, sMs, eMs, regionLoopEnabled)
                                }
                            }
                        },
                        onToggleRegionLoop = {
                            val next = !regionLoopEnabled
                            regionLoopEnabled = next
                            if (totalMsForPlayback > 0L) {
                                onSetRegionLoop(
                                    (startFrac * totalMsForPlayback).toInt(),
                                    (endFrac * totalMsForPlayback).toInt(),
                                    next
                                )
                            }
                        },
                        labeledMarkers = labeledMarkers,
                        focusMarkerFraction = focusMarkerFraction,
                        loading = waveformLoading,
                        canvasHeight = 164.dp,
                        initialToolMode = WaveformToolMode.SELECT,
                        emptyMessage = "Sélectionnez une piste audio pour inspecter la forme d'onde haute résolution."
                    )

                    // Barre d'actions directe : Couper & Exporter + Marqueur + Projet + Ajustement fin
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Action principale en un geste : Couper & Exporter vers un dossier
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { executeOp(EditorOpType.TRIM, exportToSafAfter = true) },
                                    enabled = track != null && !busy,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("editor_trim_and_export_button")
                                ) {
                                    Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Couper & Exporter…", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { showFineAdjust = !showFineAdjust },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("editor_fine_adjust_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (showFineAdjust) Icons.Default.ExpandLess else Icons.Default.Tune,
                                        contentDescription = "Ajustement fin de la sélection",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Fin", maxLines = 1)
                                }
                            }

                            // Panneau d'ajustement fin repliable (évite le double contrôle slider en permanence)
                            AnimatedVisibility(visible = showFineAdjust) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val selStartMs = (startFrac * totalMsForPlayback).toLong()
                                    val selEndMs = (endFrac * totalMsForPlayback).toLong()
                                    Text(
                                        if (totalMsForPlayback > 0L) {
                                            "Sélection précise : ${formatDuration(selStartMs)} → ${formatDuration(selEndMs)} (${(startFrac * 100).toInt()} %–${(endFrac * 100).toInt()} %)"
                                        } else {
                                            "Début : ${(startFrac * 100).toInt()} % · Fin : ${(endFrac * 100).toInt()} %"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    RangeSlider(
                                        value = startFrac..endFrac,
                                        onValueChange = { r ->
                                            startFrac = r.start.coerceIn(0f, 0.99f)
                                            endFrac = r.endInclusive.coerceIn((startFrac + 0.005f).coerceAtMost(1f), 1f)
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("editor_region_slider")
                                    )
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        val quickRanges = listOf(
                                            Triple("Tout 0–100 %", 0f, 1f),
                                            Triple("Intro 0–15 %", 0f, 0.15f),
                                            Triple("Corps 10–90 %", 0.10f, 0.90f),
                                            Triple("Outro 85–100 %", 0.85f, 1f)
                                        )
                                        items(quickRanges) { (lbl, s, e) ->
                                            FilterChip(
                                                selected = kotlin.math.abs(startFrac - s) < 0.01f && kotlin.math.abs(endFrac - e) < 0.01f,
                                                onClick = { startFrac = s; endFrac = e },
                                                label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Marqueurs nommés interactifs
                            if (labeledMarkers.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(labeledMarkers, key = { "${it.fraction}_${it.createdAtMs}" }) { marker ->
                                        val markerTime = if (totalMsForPlayback > 0L) {
                                            formatDuration((marker.fraction * totalMsForPlayback).toLong())
                                        } else {
                                            "${(marker.fraction * 100).toInt()} %"
                                        }
                                        InputChip(
                                            selected = false,
                                            onClick = {
                                                focusMarkerFraction = marker.fraction
                                                startFrac = marker.fraction.coerceIn(0f, 0.98f)
                                                if (totalMsForPlayback > 0L) {
                                                    onSeekPlayback((marker.fraction * totalMsForPlayback).toInt())
                                                }
                                            },
                                            label = {
                                                Text(
                                                    "${marker.label} · $markerTime",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Bookmark,
                                                    contentDescription = null,
                                                    tint = PeakAmber,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            },
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = { editingMarker = marker },
                                                    modifier = Modifier.size(48.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Edit,
                                                        contentDescription = "Modifier le marqueur ${marker.label}",
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }

                            // Boutons Marqueur / Sauvegarder / Charger
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { showAddMarkerDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor_add_marker_button")
                                ) {
                                    Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Marqueur", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val snap = EditorProjectSnapshot(
                                            trackName = track?.displayName ?: "sans_titre",
                                            startFraction = startFrac,
                                            endFraction = endFrac,
                                            markers = labeledMarkers.map { it.fraction },
                                            history = undoStack,
                                            labeledMarkers = labeledMarkers
                                        )
                                        val json = AudioEditorEngine.exportProjectJson(snap)
                                        val f = storage.writeJsonReportFile("editor_project", json)
                                        onMessage("Projet enregistré : ${f.name}")
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor_save_project_button")
                                ) {
                                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Sauvegarder", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val tName = track?.displayName ?: ""
                                        val loaded = storage.reportsDir
                                            .listFiles { f -> f.isFile && f.name.startsWith("editor_project") && f.name.endsWith(".json") }
                                            ?.sortedByDescending { it.lastModified() }
                                            ?.firstNotNullOfOrNull { f ->
                                                val snap = runCatching { AudioEditorEngine.importProjectJson(f.readText()) }.getOrNull()
                                                if (snap != null && (tName.isBlank() || snap.trackName == tName)) snap else null
                                            }
                                        if (loaded != null) {
                                            startFrac = loaded.startFraction
                                            endFrac = loaded.endFraction
                                            labeledMarkers = loaded.labeledMarkers
                                            undoStack = loaded.history
                                            onMessage("Projet rechargé (${loaded.labeledMarkers.size} marqueur(s))")
                                        } else {
                                            onMessage("Aucun projet enregistré trouvé pour cette piste.")
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("editor_load_project_button")
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = "Charger le dernier projet", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Éditeur Audio",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        val s = ContextualAutoEngine.suggestForAudioEditor(track, analysis)
                        autoSuggestion = s
                        s.editorSuggestedRange?.let { (sf, ef) ->
                            startFrac = sf
                            endFrac = ef
                        }
                        s.editorSuggestedGainDb?.let { g -> gainDb = g }
                        fadeMs = 350
                        onMessage(s.title)
                    }
                )
            }

            item {
                UaoAiAssistantCard(
                    module = ModuleType.AUDIO_EDITOR,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Nettoyer bords silencieux sans coupe sèche",
                        "Réglage fondu d'entrée/sortie optimal",
                        "Équilibrer gains avant Mixdown A+B",
                        "Quand utiliser Normalize vs Fade ?"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }

            // Parameters & Operations
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("OPÉRATIONS NON DESTRUCTIVES (NOUVELLE COPIE WAV)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text("Gain de sélection : ${if (gainDb >= 0) "+" else ""}${"%.1f".format(gainDb)} dB", style = MaterialTheme.typography.bodySmall)
                        Slider(value = gainDb, onValueChange = { gainDb = it }, valueRange = -18f..12f)
                        Text("Fondu entrée / sortie : $fadeMs ms", style = MaterialTheme.typography.bodySmall)
                        Slider(value = fadeMs.toFloat(), onValueChange = { fadeMs = it.toInt() }, valueRange = 50f..4000f)

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(EditorOpType.entries) { op ->
                                FilledTonalButton(
                                    onClick = { executeOp(op) },
                                    enabled = track != null && !busy,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("editor_op_${op.name.lowercase()}")
                                ) {
                                    Text(op.label, maxLines = 1)
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            // Undo / Redo & History
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (undoStack.isNotEmpty()) {
                                val last = undoStack.last()
                                undoStack = undoStack.dropLast(1)
                                redoStack = redoStack + last
                                startFrac = last.startFraction
                                endFrac = last.endFraction
                                gainDb = last.paramDb
                                fadeMs = last.fadeMs
                                onMessage("Action annulée : ${last.op.label}")
                            }
                        },
                        enabled = undoStack.isNotEmpty(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Annuler (${undoStack.size})") }
                    OutlinedButton(
                        onClick = {
                            if (redoStack.isNotEmpty()) {
                                val next = redoStack.last()
                                redoStack = redoStack.dropLast(1)
                                undoStack = undoStack + next
                                startFrac = next.startFraction
                                endFrac = next.endFraction
                                gainDb = next.paramDb
                                fadeMs = next.fadeMs
                                onMessage("Action rétablie : ${next.op.label}")
                            }
                        },
                        enabled = redoStack.isNotEmpty(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Rétablir (${redoStack.size})") }
                }
            }

            // Real Streamed 2-Track Multitrack Mixdown & Equal-Power Crossfade Join
            item {
                val otherTracks = allTracks.filter { it.id != track?.id }
                val trackB = otherTracks.firstOrNull { it.id == mixTrackBId } ?: otherTracks.firstOrNull()
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.multitrack_mixdown_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        if (track == null || trackB == null) {
                            Text("Importez ou générez au moins 2 pistes dans la Bibliothèque pour activer le mixage stéréo et le fondu croisé.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("Couche A : ${track.displayName}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = muteA, onClick = { muteA = !muteA }, label = { Text("Muet A") }, modifier = Modifier.heightIn(min = 48.dp))
                                FilterChip(selected = soloA, onClick = { soloA = !soloA }, label = { Text("Solo A") }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                            Text("Gain A : ${"%.1f".format(mixGainA)} dB · Pan A : ${"%.2f".format(mixPanA)}", style = MaterialTheme.typography.labelSmall)
                            Slider(value = mixGainA, onValueChange = { mixGainA = it }, valueRange = -18f..6f)
                            Slider(value = mixPanA, onValueChange = { mixPanA = it }, valueRange = -1f..1f)

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(otherTracks.take(6)) { cand ->
                                    FilterChip(
                                        selected = cand.id == trackB.id,
                                        onClick = { mixTrackBId = cand.id },
                                        label = { Text(cand.displayName.take(14)) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Text("Couche B : ${trackB.displayName}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = muteB, onClick = { muteB = !muteB }, label = { Text("Muet B") }, modifier = Modifier.heightIn(min = 48.dp))
                                FilterChip(selected = soloB, onClick = { soloB = !soloB }, label = { Text("Solo B") }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                            Text("Gain B : ${"%.1f".format(mixGainB)} dB · Pan B : ${"%.2f".format(mixPanB)}", style = MaterialTheme.typography.labelSmall)
                            Slider(value = mixGainB, onValueChange = { mixGainB = it }, valueRange = -18f..6f)
                            Slider(value = mixPanB, onValueChange = { mixPanB = it }, valueRange = -1f..1f)

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = {
                                        if (busy) return@Button
                                        busy = true
                                        scope.launch {
                                            try {
                                                val out = withContext(Dispatchers.IO) {
                                                    val srcA = File(track.filePath)
                                                    val srcB = File(trackB.filePath)
                                                    val hashA = PathSecurity.sha256(srcA)
                                                    val inA = if (WavCodec.isWavFile(srcA)) srcA else storage.createTempFile("mix_a", "wav").also { MediaDecoder.decodeToTempWav(srcA, it) { false } }
                                                    val inB = if (WavCodec.isWavFile(srcB)) srcB else storage.createTempFile("mix_b", "wav").also { MediaDecoder.decodeToTempWav(srcB, it) { false } }
                                                    val target = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(track.displayName)}_mixdown.wav")
                                                    val tmp = storage.createTempFile("mix_out", "wav")
                                                    try {
                                                        val sr = WavCodec.readHeader(inA).sampleRate
                                                        AudioEditorEngine.mixTracksWav(
                                                            listOf(
                                                                MultitrackLayer(inA, track.displayName, mixGainA, mixPanA, muteA, soloA),
                                                                MultitrackLayer(inB, trackB.displayName, mixGainB, mixPanB, muteB, soloB)
                                                            ),
                                                            tmp,
                                                            sampleRate = sr
                                                        )
                                                        PathSecurity.atomicCommit(tmp, target, storage.dataRoot)
                                                        val qa = AudioQualityVerifier.verifyWavOutput(srcA, hashA, target)
                                                        if (!qa.sourceIntegrityOk) throw SecurityException("Intégrité SHA-256 source altérée !")
                                                        target
                                                    } finally {
                                                        if (inA != srcA && inA.exists()) inA.delete()
                                                        if (inB != srcB && inB.exists()) inB.delete()
                                                        tmp.delete()
                                                    }
                                                }
                                                lastOutputPath = out.absolutePath
                                                lastOutputName = out.name
                                                onIndexOutputFile(out, track.id)
                                                onMessage("Mixage enregistré → ${out.name}")
                                            } catch (e: Exception) {
                                                UaoErrorLogStore.log(context, "AUDIO_EDITOR", "Mixdown failed: ${e.message}", e)
                                                onMessage("Erreur mixage : ${e.message ?: "Échec"}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor_mixdown_button")
                                ) { Text("Mixer A + B", maxLines = 1) }

                                OutlinedButton(
                                    onClick = {
                                        if (busy) return@OutlinedButton
                                        busy = true
                                        scope.launch {
                                            try {
                                                val out = withContext(Dispatchers.IO) {
                                                    val srcA = File(track.filePath)
                                                    val srcB = File(trackB.filePath)
                                                    val inA = if (WavCodec.isWavFile(srcA)) srcA else storage.createTempFile("xf_a", "wav").also { MediaDecoder.decodeToTempWav(srcA, it) { false } }
                                                    val inB = if (WavCodec.isWavFile(srcB)) srcB else storage.createTempFile("xf_b", "wav").also { MediaDecoder.decodeToTempWav(srcB, it) { false } }
                                                    val target = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(track.displayName)}_xfade.wav")
                                                    val tmp = storage.createTempFile("xf_out", "wav")
                                                    try {
                                                        AudioEditorEngine.crossfadeJoinWav(inA, inB, tmp, crossfadeMs = fadeMs.coerceIn(50, 3000))
                                                        PathSecurity.atomicCommit(tmp, target, storage.dataRoot)
                                                        target
                                                    } finally {
                                                        if (inA != srcA && inA.exists()) inA.delete()
                                                        if (inB != srcB && inB.exists()) inB.delete()
                                                        tmp.delete()
                                                    }
                                                }
                                                lastOutputPath = out.absolutePath
                                                lastOutputName = out.name
                                                onIndexOutputFile(out, track.id)
                                                onMessage("Fondu croisé enregistré → ${out.name}")
                                            } catch (e: Exception) {
                                                UaoErrorLogStore.log(context, "AUDIO_EDITOR", "Crossfade failed: ${e.message}", e)
                                                onMessage("Erreur fondu croisé : ${e.message ?: "Échec"}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor_crossfade_button")
                                ) { Text("Fondu croisé", maxLines = 1) }
                            }
                        }
                    }
                }
            }

            lastOutputPath?.let { outPath ->
                item {
                    Button(
                        onClick = { onPlayOutput(outPath, lastOutputName ?: "Résultat édité") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Écouter le dernier résultat")
                    }
                }
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.CLEANING to "Nettoyage",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.VOCAL_STUDIO to "Studio Vocal",
                        ModuleType.SAMPLE_STUDIO to "Sample Studio",
                        ModuleType.MIDI_STUDIO to "MIDI Studio",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
    }

    // Dialogue d'ajout d'un marqueur nommé
    if (showAddMarkerDialog) {
        val anchorFrac = activePlayheadFraction ?: startFrac
        var labelText by remember { mutableStateOf("Marqueur ${labeledMarkers.size + 1}") }
        val presets = listOf("Intro", "Couplet", "Refrain", "Drop", "Pont", "Coupe", "Outro")
        AlertDialog(
            onDismissRequest = { showAddMarkerDialog = false },
            title = { Text("Nouveau marqueur") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (totalMsForPlayback > 0L) {
                            "Position : ${formatDuration((anchorFrac * totalMsForPlayback).toLong())}"
                        } else {
                            "Position : ${(anchorFrac * 100).toInt()} %"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = labelText,
                        onValueChange = { labelText = it },
                        label = { Text("Nom du marqueur") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("marker_label_input")
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(presets) { p ->
                            FilterChip(
                                selected = labelText == p,
                                onClick = { labelText = p },
                                label = { Text(p, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = labelText.trim().ifBlank { "Marqueur ${labeledMarkers.size + 1}" }
                        labeledMarkers = (labeledMarkers + LabeledWaveformMarker(anchorFrac, cleaned))
                            .sortedBy { it.fraction }
                        focusMarkerFraction = anchorFrac
                        showAddMarkerDialog = false
                        onMessage("Marqueur « $cleaned » ajouté.")
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("marker_confirm_button")
                ) { Text("Ajouter") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddMarkerDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Annuler") }
            }
        )
    }

    // Dialogue d'édition / suppression d'un marqueur existant
    editingMarker?.let { target ->
        var editLabel by remember(target) { mutableStateOf(target.label) }
        AlertDialog(
            onDismissRequest = { editingMarker = null },
            title = { Text("Modifier le marqueur") },
            text = {
                OutlinedTextField(
                    value = editLabel,
                    onValueChange = { editLabel = it },
                    label = { Text("Nom du marqueur") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val updated = editLabel.trim().ifBlank { target.label }
                        labeledMarkers = labeledMarkers.map {
                            if (it.createdAtMs == target.createdAtMs && it.fraction == target.fraction) {
                                it.copy(label = updated)
                            } else it
                        }
                        editingMarker = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Enregistrer") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            labeledMarkers = labeledMarkers.filterNot {
                                it.createdAtMs == target.createdAtMs && it.fraction == target.fraction
                            }
                            editingMarker = null
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Supprimer", color = MaterialTheme.colorScheme.error) }
                    TextButton(
                        onClick = { editingMarker = null },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Annuler") }
                }
            }
        )
    }

    // Export direct SAF après découpe en 1 clic
    pendingSafTrimFile?.let { trimmed ->
        val tempItem = remember(trimmed.absolutePath) {
            AudioTrackItem(
                id = -1L,
                displayName = trimmed.name,
                filePath = trimmed.absolutePath,
                format = "WAV",
                codec = "PCM",
                sampleRate = waveformData?.sampleRate ?: track?.sampleRate ?: 44100,
                bitDepth = track?.bitDepth ?: 16,
                channels = waveformData?.channels ?: track?.channels ?: 2,
                durationMs = (waveformData?.durationMs ?: track?.durationMs ?: 0L).let {
                    ((endFrac - startFrac).coerceIn(0.01f, 1f) * it).toLong()
                },
                sizeBytes = trimmed.length(),
                sha256 = "",
                folderCategory = "OUTPUT",
                isProcessed = true,
                parentTrackId = track?.id
            )
        }
        SafExportDialog(
            track = tempItem,
            onDismiss = { pendingSafTrimFile = null },
            onExportCompleted = { res ->
                pendingSafTrimFile = null
                onMessage(
                    if (res.ok) {
                        "Exporté vers ${res.folderName.ifBlank { "le dossier choisi" }} : ${res.fileName}"
                    } else {
                        "Erreur export : ${res.message.ifBlank { "Échec" }}"
                    }
                )
            }
        )
    }
}
