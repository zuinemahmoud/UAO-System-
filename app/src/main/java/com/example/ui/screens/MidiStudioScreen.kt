package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AiUiState
import com.example.core.ai.BasicPitchEngine
import com.example.core.ai.ModelCatalog
import com.example.core.ai.ModelOrchestrator
import com.example.core.audio.MediaDecoder
import com.example.core.audio.SoftSynth
import com.example.core.audio.WavCodec
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.midi.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.isExpertExperience
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun MidiStudioScreen(
    track: AudioTrackItem?,
    audioAnalysis: AnalysisResult? = null,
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
    val isExpert = isExpertExperience()
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }

    var bpm by remember { mutableIntStateOf(120) }
    var rootPitchClass by remember { mutableIntStateOf(0) } // 0 = C
    var selectedScale by remember { mutableStateOf(MidiScaleType.MINOR) }
    var selectedRole by remember { mutableStateOf(MidiGenRole.MELODY) }
    var bars by remember { mutableIntStateOf(1) }
    var genSeed by remember { mutableLongStateOf(2026L) }
    var selectedPreset by remember { mutableStateOf(SoftSynth.BUILT_IN_PRESETS.first()) }
    var pattern by remember { mutableStateOf(MidiEngine.buildDefaultPattern(60, true, 120)) }
    var analysis by remember(track?.id) { mutableStateOf<HarmonicAnalysis?>(null) }
    var importedSummary by remember { mutableStateOf<MidiFileSummary?>(null) }
    var lastMidFile by remember { mutableStateOf<File?>(null) }
    var lastPreviewWav by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    val cancelFlag = remember { AtomicBoolean(false) }

    var basicPitchInstalled by remember(storage.modelsDir) {
        val spec = ModelCatalog.findById("basic_pitch_litert")
        mutableStateOf(
            if (spec != null) {
                val f = ModelOrchestrator.resolveModelFile(storage.modelsDir, spec)
                f.exists() && f.length() > 0L
            } else false
        )
    }

    LaunchedEffect(storage.modelsDir) {
        val installed = withContext(Dispatchers.IO) {
            ModelOrchestrator.ensureBundledBasicPitchInstalled(context, storage.modelsDir, storage.tempDir) != null
        }
        if (installed) basicPitchInstalled = true
    }

    // 8 visible rows spanning one octave in the active scale above C4+root
    val rootMidiBase = 60 + rootPitchClass
    val rowPitches = remember(rootMidiBase, selectedScale) {
        val pool = selectedScale.intervals.take(7) + listOf(12)
        pool.reversed().map { rootMidiBase + it }
    }
    val visibleSteps = pattern.totalSteps.coerceIn(16, 32)

    val midiImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    val tmp = storage.createTempFile("midi_in", "mid")
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            tmp.outputStream().use { out -> input.copyTo(out) }
                        } ?: throw IllegalStateException("Cannot read selected MIDI file")
                        MidiEngine.readSmfSummary(tmp)
                    } finally {
                        tmp.delete()
                    }
                }
                importedSummary = summary
                onMessage("MIDI parsed: ${summary.noteCount} notes · ${summary.estimatedBpm} BPM")
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "MIDI_STUDIO", "MIDI import error: ${e.message ?: "Invalid file"}", e)
                onMessage("MIDI import error: ${e.message ?: "Invalid file"}")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = stringResource(R.string.midi_studio_title),
            subtitle = "OFFLINE GENERATOR · SOFTSYNTH · BASIC PITCH & SMF .MID",
            onBack = onBack
        )
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "MIDI Studio",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        val s = ContextualAutoEngine.suggestForMidi(track, analysis, audioAnalysis)
                        autoSuggestion = s
                        s.midiSuggestedBpm?.let { bpm = it }
                        s.midiSuggestedRoot?.let { rootPitchClass = it }
                        s.midiSuggestedScale?.let { selectedScale = it }
                        s.midiSuggestedRole?.let { selectedRole = it }
                        genSeed += 13L
                        pattern = MidiGenerator.generate(
                            MidiGenParams(
                                role = selectedRole,
                                rootPitchClass = rootPitchClass,
                                scale = selectedScale,
                                bpm = bpm,
                                bars = bars,
                                seed = genSeed
                            )
                        )
                        statusBanner = s.title
                        onMessage(s.title)
                    }
                )
            }

            // Offline Generator Card
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${stringResource(R.string.midi_generator_title)} · $bpm BPM · ${MidiEngine.NOTE_NAMES[rootPitchClass]} ${selectedScale.label} · $bars bar(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        Slider(
                            value = bpm.toFloat(),
                            onValueChange = {
                                bpm = it.toInt()
                                pattern = pattern.copy(bpm = bpm)
                            },
                            valueRange = 60f..180f
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(MidiEngine.NOTE_NAMES.indices.toList()) { pc ->
                                FilterChip(
                                    selected = rootPitchClass == pc,
                                    onClick = { rootPitchClass = pc },
                                    label = { Text(MidiEngine.NOTE_NAMES[pc]) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(MidiGenRole.entries) { role ->
                                FilterChip(
                                    selected = selectedRole == role,
                                    onClick = { selectedRole = role },
                                    label = { Text(role.label) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        if (isExpert) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(MidiScaleType.entries) { sc ->
                                    FilterChip(
                                        selected = selectedScale == sc,
                                        onClick = { selectedScale = sc },
                                        label = { Text(sc.label) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    genSeed += 17L
                                    pattern = MidiGenerator.generate(
                                        MidiGenParams(
                                            role = selectedRole,
                                            rootPitchClass = rootPitchClass,
                                            scale = selectedScale,
                                            bpm = bpm,
                                            bars = bars,
                                            seed = genSeed
                                        )
                                    )
                                    statusBanner = "Generated ${pattern.notes.size} notes (${selectedRole.label})"
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("midi_generate_button")
                            ) { Text(stringResource(R.string.midi_generate_button), maxLines = 1) }
                            if (isExpert) {
                                OutlinedButton(
                                    onClick = {
                                        genSeed += 31L
                                        pattern = MidiGenerator.generateVariation(
                                            base = pattern,
                                            scale = selectedScale,
                                            rootPitchClass = rootPitchClass,
                                            intensity = 0.45f,
                                            seed = genSeed
                                        )
                                        statusBanner = "Applied variation (${pattern.notes.size} notes)"
                                    },
                                    enabled = pattern.notes.isNotEmpty(),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("midi_variation_button")
                                ) { Text(stringResource(R.string.midi_variation_button), maxLines = 1) }
                                OutlinedButton(
                                    onClick = { bars = if (bars == 1) 2 else 1 },
                                    modifier = Modifier.widthIn(min = 68.dp).heightIn(min = 48.dp)
                                ) { Text("${bars}B", maxLines = 1) }
                            }
                            OutlinedButton(
                                onClick = { pattern = pattern.copy(notes = emptyList()) },
                                modifier = Modifier.widthIn(min = 72.dp).heightIn(min = 48.dp)
                            ) { Text("Clear", maxLines = 1) }
                        }
                        if (!isExpert) {
                            Text(
                                "Normal mode simplifies MIDI generation. Switch to Expert in Settings for Scales, Variations & Bar length.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // SoftSynth Preset Selector
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (isExpert) {
                                "${stringResource(R.string.midi_synth_title)} · ${selectedPreset.oscillator.label} · Cutoff ${selectedPreset.filterCutoffHz.toInt()} Hz"
                            } else {
                                stringResource(R.string.midi_synth_title)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(SoftSynth.BUILT_IN_PRESETS, key = { it.id }) { preset ->
                                FilterChip(
                                    selected = selectedPreset.id == preset.id,
                                    onClick = { selectedPreset = preset },
                                    label = { Text(preset.name) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .semantics { stateDescription = if (selectedPreset.id == preset.id) "Preset sélectionné" else "Inactif" }
                                )
                            }
                        }
                        if (isExpert && selectedPreset.note.isNotBlank()) {
                            Text(selectedPreset.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // Interactive Piano Roll Grid
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "PIANO ROLL (${pattern.notes.size} notes · ${pattern.totalSteps} steps)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.width(42.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                rowPitches.forEach { pitch ->
                                    Box(
                                        modifier = Modifier.height(32.dp).fillMaxWidth(),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(MidiEngine.noteName(pitch), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    rowPitches.forEach { pitch ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            for (step in 0 until visibleSteps) {
                                                val active = pattern.notes.any { it.pitch == pitch && it.startStep == step }
                                                val isBeat = step % 4 == 0
                                                val cellNote = MidiEngine.noteName(pitch)
                                                Box(
                                                    modifier = Modifier
                                                        .size(30.dp)
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(
                                                            when {
                                                                active -> NominalGreen
                                                                isBeat -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                                            }
                                                        )
                                                        .semantics {
                                                            contentDescription = "Note $cellNote, pas ${step + 1}"
                                                            stateDescription = if (active) "Active" else "Vide"
                                                        }
                                                        .clickable {
                                                            val nextNotes = if (active) {
                                                                pattern.notes.filterNot { it.pitch == pitch && it.startStep == step }
                                                            } else {
                                                                pattern.notes + MidiNoteEvent(pitch = pitch, startStep = step, durationSteps = 1, velocity = 100)
                                                            }
                                                            pattern = pattern.copy(notes = nextNotes)
                                                        }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Text("Tip: scroll horizontally for more steps. Tap any cell to toggle note.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Actions: Synth Render WAV, Export .mid, Goertzel Key/MIDI, Basic Pitch AI, Inspect .mid
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (busy) return@Button
                                busy = true
                                cancelFlag.set(false)
                                scope.launch {
                                    try {
                                        val wavFile = withContext(Dispatchers.IO) {
                                            val out = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(pattern.name)}_${selectedPreset.id}.wav")
                                            val tmp = storage.createTempFile("midi_wav", "wav")
                                            try {
                                                SoftSynth.renderPatternToWav(pattern, selectedPreset, tmp, isCancelled = { cancelFlag.get() })
                                                PathSecurity.atomicCommit(tmp, out, storage.dataRoot)
                                                out
                                            } finally {
                                                tmp.delete()
                                            }
                                        }
                                        lastPreviewWav = wavFile
                                        onIndexOutputFile(wavFile, track?.id)
                                        onPlayOutput(wavFile.absolutePath, wavFile.name)
                                        onMessage("SoftSynth (${selectedPreset.name}) → ${wavFile.name}")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "MIDI_STUDIO", "SoftSynth WAV render error: ${e.message ?: "Failed"}", e)
                                        onMessage("Synth error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = pattern.notes.isNotEmpty() && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("midi_preview_wav_button")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Render WAV", maxLines = 1)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    try {
                                        val midFile = withContext(Dispatchers.IO) {
                                            val out = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(pattern.name)}.mid")
                                            val tmp = storage.createTempFile("midi_out", "mid")
                                            try {
                                                MidiEngine.writeSmf(pattern, tmp)
                                                PathSecurity.atomicCommit(tmp, out, storage.dataRoot)
                                                out
                                            } finally {
                                                tmp.delete()
                                            }
                                        }
                                        lastMidFile = midFile
                                        onMessage("Saved real SMF MIDI → ${midFile.name}")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "MIDI_STUDIO", "SMF MIDI export error: ${e.message ?: "Failed"}", e)
                                        onMessage("MIDI export error: ${e.message ?: "Failed"}")
                                    }
                                }
                            },
                            enabled = pattern.notes.isNotEmpty(),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("midi_export_mid_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Export .mid", maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                val t = track ?: return@OutlinedButton
                                busy = true
                                scope.launch {
                                    try {
                                        val res = withContext(Dispatchers.IO) {
                                            val src = File(t.filePath)
                                            val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("a2m_in", "wav").also {
                                                MediaDecoder.decodeToTempWav(src, it) { false }
                                            }
                                            try {
                                                MidiEngine.analyzeAudioToMidi(inWav, steps = 16)
                                            } finally {
                                                if (inWav != src && inWav.exists()) inWav.delete()
                                            }
                                        }
                                        analysis = res
                                        if (res.suggestedNotes.isNotEmpty()) {
                                            pattern = MidiPattern(
                                                name = "${PathSecurity.sanitizeBaseName(t.displayName)}_${res.estimatedKey}${res.mode.take(1)}",
                                                bpm = bpm,
                                                totalSteps = 16,
                                                notes = res.suggestedNotes
                                            )
                                            rootPitchClass = MidiEngine.NOTE_NAMES.indexOf(res.estimatedKey).coerceAtLeast(0)
                                            selectedScale = if (res.mode == "Minor") MidiScaleType.MINOR else MidiScaleType.MAJOR
                                        }
                                        onMessage("Key: ${res.estimatedKey} ${res.mode} (${(res.confidence * 100).toInt()}%) · ${res.suggestedNotes.size} notes")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "MIDI_STUDIO", "Audio-to-MIDI error: ${e.message ?: "Failed"}", e)
                                        onMessage("Audio-to-MIDI error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = track != null && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("midi_transcribe_button")
                        ) { Text("Audio → Key", maxLines = 1) }

                        OutlinedButton(
                            onClick = {
                                val t = track ?: return@OutlinedButton
                                val spec = ModelCatalog.findById("basic_pitch_litert")
                                if (spec == null) {
                                    onMessage("Basic Pitch model spec unavailable")
                                    return@OutlinedButton
                                }
                                busy = true
                                cancelFlag.set(false)
                                scope.launch {
                                    try {
                                        val tx = ModelOrchestrator.withSingleEngine(spec.id) {
                                            withContext(Dispatchers.IO) {
                                                val modelFile = ModelOrchestrator.ensureBundledBasicPitchInstalled(
                                                    context, storage.modelsDir, storage.tempDir
                                                ) ?: ModelOrchestrator.resolveModelFile(storage.modelsDir, spec)
                                                basicPitchInstalled = modelFile.exists() && modelFile.length() > 0L
                                                val src = File(t.filePath)
                                                val inWav = if (WavCodec.isWavFile(src)) src else storage.createTempFile("bp_in", "wav").also {
                                                    MediaDecoder.decodeToTempWav(src, it) { cancelFlag.get() }
                                                }
                                                try {
                                                    BasicPitchEngine.transcribeWav(
                                                        wavFile = inWav,
                                                        modelFile = modelFile,
                                                        bpm = bpm,
                                                        isCancelled = { cancelFlag.get() }
                                                    )
                                                } finally {
                                                    if (inWav != src && inWav.exists()) inWav.delete()
                                                }
                                            }
                                        }
                                        pattern = tx.pattern
                                        statusBanner = "Basic Pitch (${tx.backendUsed}): ${tx.noteCount} notes across ${tx.windowsProcessed} windows"
                                        onMessage(statusBanner ?: "Done")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "MIDI_STUDIO", "Basic Pitch error: ${e.message ?: "Failed"}", e)
                                        onMessage("Basic Pitch error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = track != null && !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("midi_basic_pitch_button")
                        ) { Text(stringResource(R.string.midi_basic_pitch_button), maxLines = 1) }

                        OutlinedButton(
                            onClick = { midiImporter.launch(arrayOf("audio/midi", "audio/x-midi", "*/*")) },
                            modifier = Modifier.weight(0.9f).heightIn(min = 48.dp)
                        ) { Text("Inspect", maxLines = 1) }
                    }
                    if (busy) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            LinearProgressIndicator(modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = { cancelFlag.set(true) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text(stringResource(R.string.action_cancel)) }
                        }
                    }
                    statusBanner?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                    }
                }
            }

            analysis?.let { a ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("HARMONIC ESTIMATE: ${a.estimatedKey} ${a.mode} (${(a.confidence * 100).toInt()}% confidence)", style = MaterialTheme.typography.titleSmall)
                            Text("Pure-Kotlin Goertzel chroma sketch (${a.suggestedNotes.size} quantized notes). Download Basic Pitch (LiteRT) in Model Manager for polyphonic transcription.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            importedSummary?.let { s ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, NominalGreen, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("IMPORTED SMF SUMMARY", style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                            Text("Format ${s.format} · ${s.trackCount} track(s) · ${s.ticksPerQuarter} TPQ · ${s.estimatedBpm} BPM", style = MaterialTheme.typography.bodySmall)
                            Text("Notes: ${s.noteCount} (${MidiEngine.noteName(s.minPitch)}–${MidiEngine.noteName(s.maxPitch)}) · ${"%.1f".format(s.durationBeats)} beats", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            lastMidFile?.let { f ->
                item {
                    Text("Latest .mid file: UAO-DATA/OUTPUT/${f.name}", style = MaterialTheme.typography.bodySmall, color = NominalGreen)
                }
            }
            lastPreviewWav?.let { f ->
                item {
                    OutlinedButton(onClick = { onPlayOutput(f.absolutePath, f.name) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("Replay SoftSynth WAV")
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.MIDI_STUDIO,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Proposer progression d'accords adaptée",
                        "Quel synthé SoftSynth choisir ?",
                        "Quantification & Basic Pitch LiteRT",
                        "Tonalité idéale selon l'analyse audio"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.AUDIO_EDITOR to "Audio Editor",
                        ModuleType.SAMPLE_STUDIO to "Sample Studio",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.AI_CREATIVE to "Centre IA",
                        ModuleType.PROJECT_MANAGER to "Projets",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }
}
