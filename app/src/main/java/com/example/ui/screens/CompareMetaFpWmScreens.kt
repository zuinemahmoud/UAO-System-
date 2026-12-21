package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.*
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.io.File

@Composable
fun CompareScreen(
    tracks: List<AudioTrackItem>,
    selectedAId: Long?,
    selectedBId: Long?,
    result: CompareResult?,
    activePlaybackSlot: String,
    onSelectA: (Long) -> Unit,
    onSelectB: (Long) -> Unit,
    onRunCompare: () -> Unit,
    onSwitchAb: (AudioTrackItem, AudioTrackItem) -> Unit,
    onBack: () -> Unit
) {
    val trackA = tracks.firstOrNull { it.id == selectedAId } ?: tracks.firstOrNull()
    val trackB = tracks.firstOrNull { it.id == selectedBId } ?: tracks.getOrNull(1)

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "05 · Compare A/B", subtitle = "NON-DESTRUCTIVE DELTA & SYNCHRONIZED A/B PLAYER", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                TrackDropdownSelector("File A (Reference / Original)", tracks, trackA, onSelectA)
            }
            item {
                TrackDropdownSelector("File B (Processed / Target)", tracks, trackB, onSelectB)
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onRunCompare,
                        enabled = trackA != null && trackB != null,
                        modifier = Modifier.weight(1f).testTag("run_compare_button")
                    ) {
                        Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Analyze & Compare")
                    }
                    FilledTonalButton(
                        onClick = { if (trackA != null && trackB != null) onSwitchAb(trackA, trackB) },
                        enabled = trackA != null && trackB != null,
                        modifier = Modifier.testTag("ab_switch_button")
                    ) {
                        Text(if (activePlaybackSlot == "A") "Switch → B" else "Switch → A")
                    }
                }
            }
            if (result == null) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.CompareArrows,
                        title = "Select two tracks to compare",
                        subtitle = "Displays real LUFS, True Peak, RMS, LRA, crest factor, clipping, and duration deltas plus dual FFT spectrum overlay and synchronized A/B playback."
                    )
                }
            } else {
                item {
                    SpectrumCanvas(
                        bandsDbA = result.trackA.spectrumBandsDb,
                        bandsDbB = result.trackB.spectrumBandsDb,
                        labelA = "A: ${result.trackA.fileName.take(10)}",
                        labelB = "B: ${result.trackB.fileName.take(10)}"
                    )
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("COMPARATIVE DELTA TABLE (B − A)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            DeltaRow("LUFS Integrated", "%.1f".format(result.trackA.lufsIntegrated), "%.1f".format(result.trackB.lufsIntegrated), formatSignedDb(result.lufsDelta, "LU"))
                            DeltaRow("True Peak 4×", "%.2f".format(result.trackA.truePeakDbtp), "%.2f".format(result.trackB.truePeakDbtp), formatSignedDb(result.truePeakDelta, "dB"))
                            DeltaRow("Sample Peak", "%.2f".format(result.trackA.samplePeakDbfs), "%.2f".format(result.trackB.samplePeakDbfs), formatSignedDb(result.peakDelta, "dB"))
                            DeltaRow("RMS Level", "%.1f".format(result.trackA.rmsDbfs), "%.1f".format(result.trackB.rmsDbfs), formatSignedDb(result.rmsDelta, "dB"))
                            DeltaRow("Loudness Range", "%.1f".format(result.trackA.loudnessRangeLu), "%.1f".format(result.trackB.loudnessRangeLu), formatSignedDb(result.lraDelta, "LU"))
                            DeltaRow("Crest Factor", "%.1f".format(result.trackA.crestFactorDb), "%.1f".format(result.trackB.crestFactorDb), formatSignedDb(result.crestDelta, "dB"))
                            DeltaRow("Clipping Samples", "${result.trackA.clippingSamples}", "${result.trackB.clippingSamples}", "${if (result.clippingDelta > 0) "+" else ""}${result.clippingDelta}")
                            DeltaRow("Duration", formatDuration(result.trackA.durationMs), formatDuration(result.trackB.durationMs), "${result.durationDeltaMs} ms")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeltaRow(label: String, a: String, b: String, delta: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.3f))
        Text(a, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(0.8f))
        Text(b, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(0.8f))
        Text(delta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(0.9f))
    }
}

@Composable
fun MetadataScreen(
    track: AudioTrackItem?,
    draft: MetadataDraft,
    onDraftChange: (MetadataDraft) -> Unit,
    onSaveCopy: (AudioTrackItem) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit
) {
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onDraftChange(draft.copy(artworkUri = uri.toString()))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "06 · Metadata", subtitle = "RIFF INFO TAGS & ZERO-PERMISSION PHOTO PICKER", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            if (track != null && !track.format.equals("WAV", ignoreCase = true)) {
                item {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            "For ${track.format} files, metadata is saved as a verified JSON sidecar report without altering the original file. For WAV files, RIFF LIST/INFO chunks are written atomically to a new copy.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
            item { OutlinedTextField(draft.title, { onDraftChange(draft.copy(title = it)) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(draft.artist, { onDraftChange(draft.copy(artist = it)) }, label = { Text("Artist") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedTextField(draft.album, { onDraftChange(draft.copy(album = it)) }, label = { Text("Album") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(draft.genre, { onDraftChange(draft.copy(genre = it)) }, label = { Text("Genre") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(draft.year, { onDraftChange(draft.copy(year = it)) }, label = { Text("Year") }, singleLine = true, modifier = Modifier.weight(0.6f))
                    OutlinedTextField(draft.trackNumber, { onDraftChange(draft.copy(trackNumber = it)) }, label = { Text("Track #") }, singleLine = true, modifier = Modifier.weight(0.55f))
                }
            }
            item { OutlinedTextField(draft.comment, { onDraftChange(draft.copy(comment = it)) }, label = { Text("Comment") }, maxLines = 3, modifier = Modifier.fillMaxWidth()) }
            item {
                OutlinedButton(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth().testTag("pick_artwork_button")
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (draft.artworkUri.isBlank()) "Select Cover Artwork (Photo Picker)" else "Artwork Linked ✓")
                }
            }
            item {
                Button(
                    onClick = { track?.let(onSaveCopy) },
                    enabled = track != null,
                    modifier = Modifier.fillMaxWidth().testTag("save_metadata_button")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (track?.format.equals("WAV", true)) "Write Tagged WAV Copy" else "Save Metadata Sidecar JSON")
                }
            }
        }
    }
}

@Composable
fun FingerprintScreen(
    track: AudioTrackItem?,
    result: FingerprintResult?,
    reportFilePath: String?,
    storage: UaoStorageManager,
    onRunFingerprint: (AudioTrackItem) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "07 · Fingerprint", subtitle = "OFFLINE ACOUSTIC SIGNATURE · ZERO AUTO-UPLOAD", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        "Generates a deterministic local FFT peak-pair acoustic signature and saves JSON to UAO-DATA/REPORTS/. Optional Chromaprint/fpcalc binary is not bundled. Nothing is ever uploaded automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            item {
                Button(
                    onClick = { track?.let(onRunFingerprint) },
                    enabled = track != null,
                    modifier = Modifier.fillMaxWidth().testTag("run_fingerprint_button")
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate Local Fingerprint")
                }
            }
            if (result != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("COMPACT SIGNATURE ID", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(result.compactCode, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("Algorithm: ${result.algorithm}", style = MaterialTheme.typography.bodySmall)
                            Text("Spectral landmarks: ${result.peakCount} · ${result.sampleRate} Hz · ${formatDuration(result.durationMs)}", style = MaterialTheme.typography.bodySmall)
                            Text("Digest: ${result.signatureHex.take(48)}…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (reportFilePath != null) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = storage.buildShareIntent(File(reportFilePath), "application/json")
                                        context.startActivity(android.content.Intent.createChooser(intent, "Share Fingerprint JSON"))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Export Fingerprint JSON")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WatermarkScreen(
    track: AudioTrackItem?,
    result: WatermarkResult?,
    onEmbed: (AudioTrackItem, String, Double) -> Unit,
    onDetect: (AudioTrackItem, String) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit
) {
    var payload by remember { mutableStateOf("UAO-OWNER-2026") }
    var strengthDb by remember { mutableFloatStateOf(-26f) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "08 · Watermark", subtitle = "SPREAD-SPECTRUM ECHO MARK · LOCAL VERIFY", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        "Uses UAO's built-in spread-spectrum echo watermarker for PCM WAV. External audiowmark binary is optional/not bundled and does not affect any other module.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            item {
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { Text("Watermark Key / Payload") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("watermark_payload_input")
                )
            }
            item {
                LabeledSlider("Embed Gain (subtlety)", "%.1f dB".format(strengthDb), strengthDb, -36f..-16f) {
                    strengthDb = it
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { track?.let { onEmbed(it, payload, strengthDb.toDouble()) } },
                        enabled = track != null && payload.isNotBlank(),
                        modifier = Modifier.weight(1f).testTag("watermark_embed_button")
                    ) { Text("Embed Mark") }
                    OutlinedButton(
                        onClick = { track?.let { onDetect(it, payload) } },
                        enabled = track != null && payload.isNotBlank(),
                        modifier = Modifier.weight(1f).testTag("watermark_detect_button")
                    ) { Text("Detect / Verify") }
                }
            }
            if (result != null) {
                item {
                    val accent = if (result.detected) NominalGreen else PeakAmber
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.5.dp, accent, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${result.mode} · ${if (result.detected) "VERIFIED / MATCHED" else "NOT DETECTED"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = accent
                            )
                            Text("File: ${result.fileName}", style = MaterialTheme.typography.titleSmall)
                            Text("Confidence: ${(result.confidence * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                            Text(result.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackDropdownSelector(
    label: String,
    tracks: List<AudioTrackItem>,
    selected: AudioTrackItem?,
    onSelect: (Long) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedCard(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        selected?.displayName ?: "Select a file…",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            tracks.forEach { t ->
                DropdownMenuItem(
                    text = { Text("${t.displayName} (${t.format})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onSelect(t.id); expanded = false }
                )
            }
        }
    }
}
