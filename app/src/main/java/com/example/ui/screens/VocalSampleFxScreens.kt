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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.dsp.*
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
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun VocalStudioScreen(
    track: AudioTrackItem?,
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
    var params by remember { mutableStateOf(VocalParams()) }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lastOut by remember(track?.id) { mutableStateOf<File?>(null) }
    var stemBusy by remember { mutableStateOf(false) }
    var stemProgress by remember { mutableFloatStateOf(0f) }
    var stemResult by remember(track?.id) { mutableStateOf<StemSeparationResult?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "14 · Vocal Studio",
            subtitle = "VOICE CLEANUP, DE-ESS, COMP, ECHO & DOUBLE-TRACK",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Vocal Studio",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        val s = ContextualAutoEngine.suggestForVocal(track, analysis)
                        autoSuggestion = s
                        s.vocalParams?.let { params = it }
                        onMessage(s.title)
                    }
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(VocalPreset.entries, key = { it.name }) { preset ->
                        val selected = params.presetName == preset.label
                        FilterChip(
                            selected = selected,
                            onClick = { params = preset.toVocalParams(delayMs = params.delayMs, normalizeToMinus1Db = params.normalizeToMinus1Db) },
                            label = { Text(preset.label) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics {
                                    stateDescription = if (selected) "Preset ${preset.label} sélectionné" else "Preset ${preset.label}"
                                }
                                .testTag("vocal_preset_${preset.name.lowercase()}")
                        )
                    }
                }
            }
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("VOCAL CHAIN CONTROLS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text("High-Pass Rumble Cut: ${params.hpfHz.toInt()} Hz", style = MaterialTheme.typography.bodySmall)
                        Slider(value = params.hpfHz, onValueChange = { params = params.copy(hpfHz = it) }, valueRange = 40f..180f)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("50 Hz Mains De-Hum Notch", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = params.deHum50, onCheckedChange = { params = params.copy(deHum50 = it) })
                        }
                        Text("De-Esser (6.8 kHz band-pass): ${(params.deEssAmount * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        Slider(value = params.deEssAmount, onValueChange = { params = params.copy(deEssAmount = it) }, valueRange = 0f..0.9f)
                        Text("Warmth (220 Hz): ${"%.1f".format(params.warmthDb)} dB", style = MaterialTheme.typography.bodySmall)
                        Slider(value = params.warmthDb, onValueChange = { params = params.copy(warmthDb = it) }, valueRange = -3f..5f)
                        Text("Presence (3.6 kHz): ${"%.1f".format(params.presenceDb)} dB", style = MaterialTheme.typography.bodySmall)
                        Slider(value = params.presenceDb, onValueChange = { params = params.copy(presenceDb = it) }, valueRange = -3f..5f)
                        Text("Slap Delay Mix: ${(params.echoMix * 100).toInt()}% (${params.delayMs.toInt()} ms)", style = MaterialTheme.typography.bodySmall)
                        Slider(value = params.echoMix, onValueChange = { params = params.copy(echoMix = it) }, valueRange = 0f..0.4f)
                        Slider(value = params.delayMs, onValueChange = { params = params.copy(delayMs = it) }, valueRange = 50f..400f)
                        Text("Diffuse Reverb Mix: ${(params.reverbMix * 100).toInt()}% · Double-Track: ${(params.doubleTrackWidth * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        Slider(value = params.reverbMix, onValueChange = { params = params.copy(reverbMix = it) }, valueRange = 0f..0.45f)
                        Slider(value = params.doubleTrackWidth, onValueChange = { params = params.copy(doubleTrackWidth = it) }, valueRange = 0f..0.5f)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Normalize Output (-1 dBFS)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = params.normalizeToMinus1Db, onCheckedChange = { params = params.copy(normalizeToMinus1Db = it) })
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = {
                        val t = track ?: return@Button
                        busy = true
                        scope.launch {
                            try {
                                val out = withContext(Dispatchers.IO) {
                                    val src = File(t.filePath)
                                    val hashBefore = PathSecurity.sha256(src)
                                    val target = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(t.displayName)}_vocal.wav")
                                    val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("voc_in", "wav").also { MediaDecoder.decodeToTempWav(src, it) { false } }
                                    val tmpOut = storage.createTempFile("voc_out", "wav")
                                    try {
                                        VocalStudioEngine.processWav(inWav, tmpOut, params)
                                        PathSecurity.atomicCommit(tmpOut, target, storage.dataRoot)
                                        val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, target)
                                        if (!qa.sourceIntegrityOk) throw SecurityException("Source SHA-256 changed!")
                                        target
                                    } finally {
                                        if (inWav != src && inWav.exists()) inWav.delete()
                                        if (tmpOut.exists()) tmpOut.delete()
                                    }
                                }
                                lastOut = out
                                onIndexOutputFile(out, t.id)
                                onMessage("Vocal render saved: ${out.name}")
                            } catch (e: Exception) {
                                UaoErrorLogStore.log(context, "VOCAL_STUDIO", "Render vocal failed: ${e.message}", e)
                                onMessage("Vocal Studio error: ${e.message ?: "Failed"}")
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = track != null && !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vocal_render_button")
                ) {
                    Text(if (busy) "Processing…" else "Render Vocal Copy (${params.presetName})")
                }
            }
            item {
                FilledTonalButton(
                    onClick = {
                        val trackDesc = track?.displayName ?: "voix sans piste sélectionnée"
                        val metrics = analysis?.let {
                            "LUFS %.1f, True Peak %.1f dBTP, Crest %.1f dB".format(it.lufsIntegrated, it.truePeakDbtp, it.crestFactorDb)
                        } ?: "aucune mesure disponible"
                        onAskAi(
                            "Coach Voix IA pour '$trackDesc' ($metrics) — Preset actuel '${params.presetName}' " +
                                "(HPF ${params.hpfHz.toInt()} Hz, De-Ess ${(params.deEssAmount * 100).toInt()}%, " +
                                "Warmth ${"%.1f".format(params.warmthDb)} dB, Presence ${"%.1f".format(params.presenceDb)} dB, " +
                                "Comp ${"%.1f".format(params.compRatio)}:1). Quel réglage fin conseilles-tu ?"
                        )
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vocal_ai_coach_button")
                ) {
                    Text("Coach Voix IA · Diagnostiquer ma chaîne")
                }
            }
            lastOut?.let { f ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { track?.let { onPlayOutput(it.filePath, "A · ${it.displayName}") } },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("A · Original")
                        }
                        Button(
                            onClick = { onPlayOutput(f.absolutePath, "B · ${f.name}") },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("B · Vocal")
                        }
                    }
                }
            }
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("ON-DEVICE 4-STEM SEPARATOR (HPSS + MID/SIDE)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            "Separates Vocals, Drums, Bass, and Other instruments into 4 non-destructive WAV stems using streaming STFT HPSS + Mid/Side masking.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (stemBusy) {
                            LinearProgressIndicator(progress = { stemProgress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                        OutlinedButton(
                            onClick = {
                                val t = track ?: return@OutlinedButton
                                stemBusy = true
                                stemProgress = 0f
                                scope.launch {
                                    try {
                                        val res = withContext(Dispatchers.IO) {
                                            val src = File(t.filePath)
                                            val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("stem_in", "wav").also { MediaDecoder.decodeToTempWav(src, it) { false } }
                                            val tempDir = File(storage.tempDir, "stems_${System.currentTimeMillis()}").apply { mkdirs() }
                                            try {
                                                val raw = StemSeparatorEngine.separate4Stems(
                                                    inputWav = inWav,
                                                    outputDir = tempDir,
                                                    baseName = PathSecurity.sanitizeBaseName(t.displayName),
                                                    sourceFileForIntegrity = src,
                                                    onProgress = { p -> stemProgress = p }
                                                )
                                                val committedStems = raw.stems.map { item ->
                                                    val dest = storage.createUniqueOutputFile(item.file.name)
                                                    PathSecurity.atomicCommit(item.file, dest, storage.dataRoot)
                                                    item.copy(file = dest)
                                                }
                                                raw.copy(stems = committedStems)
                                            } finally {
                                                if (inWav != src && inWav.exists()) inWav.delete()
                                                tempDir.deleteRecursively()
                                            }
                                        }
                                        stemResult = res
                                        res.stems.forEach { onIndexOutputFile(it.file, t.id) }
                                        onMessage("Separated 4 stems (${res.processingTimeMs} ms)")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "VOCAL_STEMS", "4-Stem separation failed: ${e.message}", e)
                                        onMessage("4-Stem error: ${e.message ?: "Failed"}")
                                    } finally {
                                        stemBusy = false
                                    }
                                }
                            },
                            enabled = track != null && !busy && !stemBusy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("vocal_separate_stems_button")
                        ) {
                            Text(if (stemBusy) "Separating 4 Stems… ${(stemProgress * 100).toInt()}%" else "Separate 4 Stems (Vocals / Drums / Bass / Other)")
                        }
                        stemResult?.let { sr ->
                            sr.stems.forEach { item ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${item.stem.label} · ${item.file.name}", style = MaterialTheme.typography.labelMedium)
                                        Text("RMS ${"%.1f".format(item.rmsDbfs)} dBFS · Peak ${"%.1f".format(item.peakDbfs)} dBFS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    FilledTonalButton(
                                        onClick = { onPlayOutput(item.file.absolutePath, "${item.stem.label} · ${item.file.name}") },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("play_stem_${item.stem.id}")
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Play")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.VOCAL_STUDIO,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Réglage voix podcast clair et sec",
                        "Réduire les sifflantes (De-Esser 6.8 kHz)",
                        "Chaleur & présence pour chant lead",
                        "Stratégie séparation 4 stems HPSS"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.FX_RACK to "FX Rack",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.ENHANCE to "Enhance",
                        ModuleType.COMPARE to "Compare A/B",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
    }
}

@Composable
fun SampleStudioScreen(
    track: AudioTrackItem?,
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
    var sampleAnalysis by remember(track?.id) { mutableStateOf<SampleAnalysis?>(null) }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }
    var semitones by remember { mutableFloatStateOf(0f) }
    var loopCrossfadeMs by remember { mutableIntStateOf(80) }
    var busy by remember { mutableStateOf(false) }
    var lastOut by remember(track?.id) { mutableStateOf<File?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "15 · Sample Studio",
            subtitle = "TRANSIENTS, BPM ESTIMATE, PITCH-SHIFT & LOOP EXPORT",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Sample Studio",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        val s = ContextualAutoEngine.suggestForSample(track, sampleAnalysis, analysis)
                        autoSuggestion = s
                        s.sampleSuggestedCrossfadeMs?.let { loopCrossfadeMs = it }
                        onMessage(s.title)
                    }
                )
            }
            item {
                Button(
                    onClick = {
                        val t = track ?: return@Button
                        busy = true
                        scope.launch {
                            try {
                                val res = withContext(Dispatchers.IO) {
                                    val src = File(t.filePath)
                                    val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("smp_in", "wav").also { MediaDecoder.decodeToTempWav(src, it) { false } }
                                    try { SampleStudioEngine.analyzeSample(inWav) } finally {
                                        if (inWav != src && inWav.exists()) inWav.delete()
                                    }
                                }
                                sampleAnalysis = res
                            } catch (e: Exception) {
                                UaoErrorLogStore.log(context, "SAMPLE_STUDIO", "Sample analysis error: ${e.message}", e)
                                onMessage("Sample analysis error: ${e.message ?: "Failed"}")
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = track != null && !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sample_analyze_button")
                ) { Text(if (busy) "Traitement audio…" else "Detect BPM & Transients") }
            }
            if (busy) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }
            sampleAnalysis?.let { a ->
                item {
                    val primary = MaterialTheme.colorScheme.primary
                    val wellBg = MaterialTheme.colorScheme.surfaceVariant
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, NominalGreen, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Estimated BPM: ${if (a.estimatedBpm > 0) "%.1f".format(a.estimatedBpm) else "N/A (not rhythmic)"}", style = MaterialTheme.typography.titleSmall)
                            Text("Detected transients: ${a.transientPositionsFraction.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (a.transientPositionsFraction.isNotEmpty()) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(32.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(wellBg)
                                ) {
                                    a.transientPositionsFraction.forEach { frac ->
                                        val x = (frac.coerceIn(0f, 1f)) * size.width
                                        drawLine(primary, Offset(x, 2f), Offset(x, size.height - 2f), strokeWidth = 2.5f)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("SAMPLER PITCH-SHIFT: ${if (semitones >= 0) "+" else ""}${"%.1f".format(semitones)} semitones", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Slider(value = semitones, onValueChange = { semitones = it }, valueRange = -12f..12f)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf(-5f, -2f, 0f, 2f, 5f, 7f)) { st ->
                                FilterChip(
                                    selected = kotlin.math.abs(semitones - st) < 0.25f,
                                    onClick = { semitones = st },
                                    label = { Text("${if (st > 0) "+" else ""}${st.toInt()} st") },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        Button(
                            onClick = {
                                val t = track ?: return@Button
                                busy = true
                                scope.launch {
                                    try {
                                        val out = withContext(Dispatchers.IO) {
                                            val src = File(t.filePath)
                                            val hashBefore = PathSecurity.sha256(src)
                                            val target = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(t.displayName)}_sample_${semitones.toInt()}st.wav")
                                            val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("smp_pin", "wav").also { MediaDecoder.decodeToTempWav(src, it) { false } }
                                            val tmpOut = storage.createTempFile("smp_pout", "wav")
                                            try {
                                                SampleStudioEngine.pitchShiftWav(inWav, tmpOut, semitones)
                                                PathSecurity.atomicCommit(tmpOut, target, storage.dataRoot)
                                                val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, target)
                                                if (!qa.sourceIntegrityOk) throw SecurityException("Source changed!")
                                                target
                                            } finally {
                                                if (inWav != src && inWav.exists()) inWav.delete()
                                                if (tmpOut.exists()) tmpOut.delete()
                                            }
                                        }
                                        lastOut = out
                                        onIndexOutputFile(out, t.id)
                                        onMessage("Exported sample: ${out.name}")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "SAMPLE_STUDIO", "Pitch shift failed: ${e.message}", e)
                                        onMessage("Sample error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = track != null && !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("Export Pitch-Shifted Sample WAV") }
                        Spacer(Modifier.height(4.dp))
                        Text("Loop Crossfade : $loopCrossfadeMs ms", style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(45, 80, 120).forEach { ms ->
                                FilterChip(
                                    selected = loopCrossfadeMs == ms,
                                    onClick = { loopCrossfadeMs = ms },
                                    label = { Text("$ms ms") },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val t = track ?: return@OutlinedButton
                                busy = true
                                scope.launch {
                                    try {
                                        val out = withContext(Dispatchers.IO) {
                                            val src = File(t.filePath)
                                            val hashBefore = PathSecurity.sha256(src)
                                            val target = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(t.displayName)}_loop.wav")
                                            val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("smp_lin", "wav").also { MediaDecoder.decodeToTempWav(src, it) { false } }
                                            val tmpOut = storage.createTempFile("smp_lout", "wav")
                                            try {
                                                SampleStudioEngine.exportLoopWithCrossfade(inWav, tmpOut, crossfadeMs = loopCrossfadeMs)
                                                PathSecurity.atomicCommit(tmpOut, target, storage.dataRoot)
                                                val qa = AudioQualityVerifier.verifyWavOutput(src, hashBefore, target)
                                                if (!qa.sourceIntegrityOk) throw SecurityException("Source changed!")
                                                target
                                            } finally {
                                                if (inWav != src && inWav.exists()) inWav.delete()
                                                if (tmpOut.exists()) tmpOut.delete()
                                            }
                                        }
                                        lastOut = out
                                        onIndexOutputFile(out, t.id)
                                        onMessage("Seamless loop saved: ${out.name}")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "SAMPLE_STUDIO", "Loop export failed: ${e.message}", e)
                                        onMessage("Loop error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = track != null && !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sample_loop_export_button")
                        ) { Text("Export Seamless Crossfade Loop WAV") }
                    }
                }
            }
            lastOut?.let { f ->
                item {
                    OutlinedButton(onClick = { onPlayOutput(f.absolutePath, f.name) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("Preview Sample Output")
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.SAMPLE_STUDIO,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Régler crossfade boucle sans clic",
                        "Transposition musicale sûre (-5 à +5 st)",
                        "Exploiter détection BPM & transients"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.AUDIO_EDITOR to "Audio Editor",
                        ModuleType.MIDI_STUDIO to "MIDI Studio",
                        ModuleType.FX_RACK to "FX Rack",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
    }
}
