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
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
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
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.components.formatDuration
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun AudioEditorScreen(
    track: AudioTrackItem?,
    allTracks: List<AudioTrackItem> = emptyList(),
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onPlayOutput: (String, String) -> Unit,
    onIndexOutputFile: (File, Long?) -> Unit,
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onMessage: (String) -> Unit,
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var peaks by remember(track?.id) { mutableStateOf<List<Float>>(emptyList()) }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var startFrac by remember(track?.id) { mutableFloatStateOf(0f) }
    var endFrac by remember(track?.id) { mutableFloatStateOf(1f) }
    var gainDb by remember(track?.id) { mutableFloatStateOf(0f) }
    var fadeMs by remember(track?.id) { mutableIntStateOf(500) }
    var zoom by remember { mutableIntStateOf(1) }
    var markers by remember(track?.id) { mutableStateOf<List<Float>>(emptyList()) }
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
        val t = track ?: return@LaunchedEffect
        peaks = withContext(Dispatchers.IO) {
            val src = File(t.filePath)
            if (WavCodec.isWavFile(src)) {
                AudioEditorEngine.extractWaveformPeaks(src, 140)
            } else {
                val tmp = storage.createTempFile("ed_wf", "wav")
                try {
                    MediaDecoder.decodeToTempWav(src, tmp) { false }
                    AudioEditorEngine.extractWaveformPeaks(tmp, 140)
                } catch (_: Exception) {
                    emptyList()
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    fun executeOp(op: EditorOpType) {
        val t = track ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val src = File(t.filePath)
                    if (!src.exists()) throw IllegalStateException("Source file missing on disk")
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
                        if (!qa.sourceIntegrityOk) throw SecurityException("Source SHA-256 changed!")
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
                onMessage("${op.label} saved → ${file.name} (QA=${if (qaOk) "OK" else "WARN"})")
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "AUDIO_EDITOR", "Op ${op.name} failed: ${e.message}", e)
                onMessage("Editor error: ${e.message ?: "Failed"}")
            } finally {
                busy = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "13 · Audio Editor",
            subtitle = "NON-DESTRUCTIVE WAVEFORM · TRIM, SPLIT, FADE, REVERSE & UNDO",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            // Waveform & Selection Region Card
            item {
                val primary = MaterialTheme.colorScheme.primary
                val bg = MaterialTheme.colorScheme.surfaceVariant
                val selColor = NominalGreen.copy(alpha = 0.22f)
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("WAVEFORM TIMELINE (${zoom}×)", style = MaterialTheme.typography.labelSmall, color = primary)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(1, 2, 4).forEach { z ->
                                    FilterChip(
                                        selected = zoom == z,
                                        onClick = { zoom = z },
                                        label = { Text("${z}×") },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(110.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(bg)
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val w = size.width
                                val h = size.height
                                val mid = h / 2f
                                val sX = w * startFrac
                                val eX = w * endFrac
                                drawRect(selColor, topLeft = Offset(sX, 0f), size = Size((eX - sX).coerceAtLeast(2f), h))
                                if (peaks.isNotEmpty()) {
                                    val visibleCount = (peaks.size / zoom).coerceAtLeast(8)
                                    val startIdx = ((peaks.size - visibleCount) * startFrac).toInt().coerceIn(0, peaks.size - visibleCount)
                                    val barW = w / visibleCount
                                    for (i in 0 until visibleCount) {
                                        val amp = peaks[startIdx + i] * mid * 0.92f
                                        val x = i * barW + barW / 2f
                                        drawLine(primary, Offset(x, mid - amp), Offset(x, mid + amp), strokeWidth = (barW * 0.65f).coerceAtLeast(1.5f))
                                    }
                                }
                                markers.forEach { m ->
                                    drawLine(PeakAmber, Offset(w * m, 0f), Offset(w * m, h), strokeWidth = 2f)
                                }
                            }
                        }
                        val totalMs = track?.durationMs ?: 0L
                        val selStartMs = (startFrac * totalMs).toLong()
                        val selEndMs = (endFrac * totalMs).toLong()
                        Text(
                            if (totalMs > 0L) {
                                "Sélection : ${formatDuration(selStartMs)} → ${formatDuration(selEndMs)} (${(startFrac * 100).toInt()}%–${(endFrac * 100).toInt()}%) · Marqueurs : ${markers.size}"
                            } else {
                                "Start: ${(startFrac * 100).toInt()}%  ·  End: ${(endFrac * 100).toInt()}%  ·  Markers: ${markers.size}"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        RangeSlider(
                            value = startFrac..endFrac,
                            onValueChange = { r ->
                                startFrac = r.start.coerceIn(0f, 0.98f)
                                endFrac = r.endInclusive.coerceIn(startFrac + 0.02f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth().testTag("editor_region_slider")
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val quickRanges = listOf(
                                Triple("Tout 0–100%", 0f, 1f),
                                Triple("Intro 0–15%", 0f, 0.15f),
                                Triple("Corps 10–90%", 0.10f, 0.90f),
                                Triple("Outro 85–100%", 0.85f, 1f)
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { markers = (markers + startFrac).distinct().sorted() },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add Marker", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val snap = EditorProjectSnapshot(track?.displayName ?: "untitled", startFrac, endFrac, markers, undoStack)
                                    val json = AudioEditorEngine.exportProjectJson(snap)
                                    val f = storage.writeJsonReportFile("editor_project", json)
                                    onMessage("Project saved: ${f.name}")
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save Project", maxLines = 1)
                            }
                        }
                    }
                }
            }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Audio Editor",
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
                        Text("NON-DESTRUCTIVE OPERATIONS (NEW WAV COPY)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text("Region Gain: ${if (gainDb >= 0) "+" else ""}${"%.1f".format(gainDb)} dB", style = MaterialTheme.typography.bodySmall)
                        Slider(value = gainDb, onValueChange = { gainDb = it }, valueRange = -18f..12f)
                        Text("Fade In/Out: $fadeMs ms", style = MaterialTheme.typography.bodySmall)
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
                                onMessage("Undid selection & parameters for ${last.op.label}")
                            }
                        },
                        enabled = undoStack.isNotEmpty(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Undo (${undoStack.size})") }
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
                                onMessage("Restored ${next.op.label}")
                            }
                        },
                        enabled = redoStack.isNotEmpty(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Redo (${redoStack.size})") }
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
                            Text("Import or generate at least 2 tracks in Library to enable real stereo mixdown & crossfade join.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("Layer A: ${track.displayName}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = muteA, onClick = { muteA = !muteA }, label = { Text("Mute A") }, modifier = Modifier.heightIn(min = 48.dp))
                                FilterChip(selected = soloA, onClick = { soloA = !soloA }, label = { Text("Solo A") }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                            Text("Gain A: ${"%.1f".format(mixGainA)} dB · Pan A: ${"%.2f".format(mixPanA)}", style = MaterialTheme.typography.labelSmall)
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
                            Text("Layer B: ${trackB.displayName}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = muteB, onClick = { muteB = !muteB }, label = { Text("Mute B") }, modifier = Modifier.heightIn(min = 48.dp))
                                FilterChip(selected = soloB, onClick = { soloB = !soloB }, label = { Text("Solo B") }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                            Text("Gain B: ${"%.1f".format(mixGainB)} dB · Pan B: ${"%.2f".format(mixPanB)}", style = MaterialTheme.typography.labelSmall)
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
                                                        if (!qa.sourceIntegrityOk) throw SecurityException("Source SHA-256 changed!")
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
                                                onMessage("Mixdown saved → ${out.name}")
                                            } catch (e: Exception) {
                                                UaoErrorLogStore.log(context, "AUDIO_EDITOR", "Mixdown failed: ${e.message}", e)
                                                onMessage("Mixdown error: ${e.message ?: "Failed"}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor_mixdown_button")
                                ) { Text("Mix A + B", maxLines = 1) }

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
                                                onMessage("Crossfade join saved → ${out.name}")
                                            } catch (e: Exception) {
                                                UaoErrorLogStore.log(context, "AUDIO_EDITOR", "Crossfade failed: ${e.message}", e)
                                                onMessage("Crossfade error: ${e.message ?: "Failed"}")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("editor_crossfade_button")
                                ) { Text("Crossfade Join", maxLines = 1) }
                            }
                        }
                    }
                }
            }

            lastOutputPath?.let { outPath ->
                item {
                    Button(
                        onClick = { onPlayOutput(outPath, lastOutputName ?: "Edited Output") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Preview Latest Output")
                    }
                }
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.VOCAL_STUDIO to "Vocal Studio",
                        ModuleType.SAMPLE_STUDIO to "Sample Studio",
                        ModuleType.MIDI_STUDIO to "MIDI Studio",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
    }
}
