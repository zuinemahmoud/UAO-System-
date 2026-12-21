package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.audio.MediaDecoder
import com.example.core.audio.WavCodec
import com.example.core.midi.HarmonicAnalysis
import com.example.core.midi.MidiEngine
import com.example.core.midi.MidiFileSummary
import com.example.core.midi.MidiNoteEvent
import com.example.core.midi.MidiPattern
import com.example.core.models.AudioTrackItem
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun MidiStudioScreen(
    track: AudioTrackItem?,
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onPlayOutput: (String, String) -> Unit,
    onIndexOutputFile: (File, Long?) -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var bpm by remember { mutableIntStateOf(120) }
    var rootOctavePitch by remember { mutableIntStateOf(60) } // C4
    var minorMode by remember { mutableStateOf(true) }
    var pattern by remember { mutableStateOf(MidiEngine.buildDefaultPattern(60, true, 120)) }
    var analysis by remember(track?.id) { mutableStateOf<HarmonicAnalysis?>(null) }
    var importedSummary by remember { mutableStateOf<MidiFileSummary?>(null) }
    var lastMidFile by remember { mutableStateOf<File?>(null) }
    var lastPreviewWav by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }

    // 8 visible melodic rows spanning one pentatonic/diatonic octave above rootOctavePitch
    val scaleOffsets = if (minorMode) listOf(12, 10, 8, 7, 5, 3, 2, 0) else listOf(12, 11, 9, 7, 5, 4, 2, 0)
    val rowPitches = scaleOffsets.map { rootOctavePitch + it }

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
                onMessage("MIDI import error: ${e.message ?: "Invalid file"}")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = stringResource(R.string.midi_studio_title),
            subtitle = "PIANO ROLL · REAL .MID SMF · CHROMA KEY & WAV SYNTH",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            // Controls Card
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("PATTERN CONTROLS · $bpm BPM · ${MidiEngine.NOTE_NAMES[rootOctavePitch % 12]} ${if (minorMode) "Minor" else "Major"}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Slider(
                            value = bpm.toFloat(),
                            onValueChange = {
                                bpm = it.toInt()
                                pattern = pattern.copy(bpm = bpm)
                            },
                            valueRange = 60f..180f
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            FilterChip(
                                selected = minorMode,
                                onClick = { minorMode = true },
                                label = { Text("Minor") },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = !minorMode,
                                onClick = { minorMode = false },
                                label = { Text("Major") },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    pattern = MidiEngine.buildDefaultPattern(rootOctavePitch, minorMode, bpm)
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Arp", maxLines = 1) }
                            OutlinedButton(
                                onClick = { pattern = pattern.copy(notes = emptyList()) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Clear", maxLines = 1) }
                        }
                    }
                }
            }

            // Interactive Piano Roll Grid (8 notes x 16 steps)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("PIANO ROLL (${pattern.notes.size} notes · 16 steps)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                            for (step in 0 until 16) {
                                                val active = pattern.notes.any { it.pitch == pitch && it.startStep == step }
                                                val isBeat = step % 4 == 0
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
                        Text("Tip: scroll horizontally for steps 9–16. Tap any cell to toggle note.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Actions: Synth Preview WAV, Export .mid, Import .mid, Audio-to-MIDI
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (busy) return@Button
                                busy = true
                                scope.launch {
                                    try {
                                        val wavFile = withContext(Dispatchers.IO) {
                                            val out = storage.createUniqueOutputFile("${PathSecurity.sanitizeBaseName(pattern.name)}_midi.wav")
                                            val tmp = storage.createTempFile("midi_wav", "wav")
                                            try {
                                                MidiEngine.renderPatternToWav(pattern, tmp)
                                                PathSecurity.atomicCommit(tmp, out, storage.dataRoot)
                                                out
                                            } finally {
                                                tmp.delete()
                                            }
                                        }
                                        lastPreviewWav = wavFile
                                        onIndexOutputFile(wavFile, track?.id)
                                        onPlayOutput(wavFile.absolutePath, wavFile.name)
                                        onMessage("MIDI synth rendered → ${wavFile.name}")
                                    } catch (e: Exception) {
                                        onMessage("Synth error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = pattern.notes.isNotEmpty() && !busy,
                            modifier = Modifier.weight(1f).testTag("midi_preview_wav_button")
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
                                        onMessage("MIDI export error: ${e.message ?: "Failed"}")
                                    }
                                }
                            },
                            enabled = pattern.notes.isNotEmpty(),
                            modifier = Modifier.weight(1f).testTag("midi_export_mid_button")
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
                                            minorMode = res.mode == "Minor"
                                            rootOctavePitch = 60 + MidiEngine.NOTE_NAMES.indexOf(res.estimatedKey).coerceAtLeast(0)
                                        }
                                        onMessage("Key: ${res.estimatedKey} ${res.mode} (${(res.confidence * 100).toInt()}%) · ${res.suggestedNotes.size} notes")
                                    } catch (e: Exception) {
                                        onMessage("Audio-to-MIDI error: ${e.message ?: "Failed"}")
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = track != null && !busy,
                            modifier = Modifier.weight(1f).testTag("midi_transcribe_button")
                        ) { Text("Audio → Key/MIDI", maxLines = 1) }
                        OutlinedButton(
                            onClick = { midiImporter.launch(arrayOf("audio/midi", "audio/x-midi", "*/*")) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Inspect .mid", maxLines = 1) }
                    }
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                            Text("Pure-Kotlin Goertzel chroma sketch (${a.suggestedNotes.size} quantized notes). For polyphonic multi-instrument AI transcription, check Model Manager (Basic Pitch / YourMT3 candidates).",
                                style = MaterialTheme.typography.bodySmall)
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
                    OutlinedButton(onClick = { onPlayOutput(f.absolutePath, f.name) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Replay MIDI Synth WAV")
                    }
                }
            }
        }
    }
}
