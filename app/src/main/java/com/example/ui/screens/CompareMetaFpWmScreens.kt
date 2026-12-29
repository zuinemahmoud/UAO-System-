package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.dsp.AudioComparator
import com.example.core.models.*
import com.example.core.playback.PlaybackState
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CompareScreen(
    tracks: List<AudioTrackItem>,
    selectedAId: Long?,
    selectedBId: Long?,
    selectedCId: Long?,
    loudnessMatch: Boolean,
    result: CompareResult?,
    activePlaybackSlot: String,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onSelectA: (Long) -> Unit,
    onSelectB: (Long) -> Unit,
    onSelectC: (Long?) -> Unit,
    onToggleLoudnessMatch: () -> Unit,
    onRunCompare: () -> Unit,
    onSwitchSlot: (String, AudioTrackItem) -> Unit,
    onBack: () -> Unit,
    playback: PlaybackState = PlaybackState(),
    onSeek: (Int) -> Unit = {},
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    latestOutputTrackId: Long? = null,
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val trackA = tracks.firstOrNull { it.id == selectedAId } ?: tracks.firstOrNull()
    val trackB = tracks.firstOrNull { it.id == selectedBId } ?: tracks.getOrNull(1)
    val trackC = selectedCId?.let { cid -> tracks.firstOrNull { it.id == cid } }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "05 · Compare A/B/C", subtitle = "LOUDNESS-MATCHED DELTA & 3-WAY PLAYER", onBack = onBack)
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val isWide = maxWidth >= 700.dp
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    ContextualAutoModuleCard(
                        moduleTitle = "Compare A/B/C",
                        suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.COMPARE },
                        onRunAuto = onContextualAuto
                    )
                }
                if (isWide) {
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                TrackDropdownSelector("File A (Reference / Original)", tracks, trackA, onSelectA)
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                TrackDropdownSelector("File B (Processed / Target)", tracks, trackB, onSelectB)
                            }
                        }
                    }
                } else {
                    item { TrackDropdownSelector("File A (Reference / Original)", tracks, trackA, onSelectA) }
                    item { TrackDropdownSelector("File B (Processed / Target)", tracks, trackB, onSelectB) }
                }
                item {
                    OptionalTrackDropdownSelector("File C (Optional 3rd Version)", tracks, trackC, onSelectC)
                }
                if (latestOutputTrackId != null && latestOutputTrackId != selectedBId && tracks.any { it.id == latestOutputTrackId }) {
                    item {
                        FilledTonalButton(
                            onClick = { onSelectB(latestOutputTrackId) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("compare_bind_latest_output")
                        ) {
                            Icon(Icons.Default.Output, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Dernier Output → Piste B")
                        }
                    }
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Loudness-Matched Listening", style = MaterialTheme.typography.titleSmall)
                                Text("Attenuates louder files to match quietest LUFS during A/B/C switch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = loudnessMatch,
                                onCheckedChange = { onToggleLoudnessMatch() },
                                modifier = Modifier.semantics {
                                    stateDescription = if (loudnessMatch) "Compensation LUFS activée" else "Écoute brute"
                                }
                            )
                        }
                    }
                }
                item {
                    Button(
                        onClick = onRunCompare,
                        enabled = trackA != null && trackB != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("run_compare_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (trackC != null) "Analyze & Compare A/B/C" else "Analyze & Compare A/B")
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = activePlaybackSlot == "A",
                            enabled = trackA != null,
                            onClick = { trackA?.let { onSwitchSlot("A", it) } },
                            label = { Text("Play A", maxLines = 1) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (activePlaybackSlot == "A") "Piste A active" else "Inactif" }
                                .testTag("slot_play_a")
                        )
                        FilterChip(
                            selected = activePlaybackSlot == "B",
                            enabled = trackB != null,
                            onClick = { trackB?.let { onSwitchSlot("B", it) } },
                            label = { Text("Play B", maxLines = 1) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (activePlaybackSlot == "B") "Piste B active" else "Inactif" }
                                .testTag("slot_play_b")
                        )
                        if (trackC != null) {
                            FilterChip(
                                selected = activePlaybackSlot == "C",
                                onClick = { onSwitchSlot("C", trackC) },
                                label = { Text("Play C", maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (activePlaybackSlot == "C") "Piste C active" else "Inactif" }
                                    .testTag("slot_play_c")
                            )
                        }
                    }
                }
            if (result != null) {
                val gains = AudioComparator.loudnessMatchGainsDb(
                    listOf(
                        result.trackA.lufsIntegrated,
                        result.trackB.lufsIntegrated,
                        result.trackC?.lufsIntegrated
                    )
                )
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val gainText = if (loudnessMatch) {
                                val cPart = if (result.trackC != null) " · C ${"%.1f".format(gains.getOrElse(2) { 0f })} dB" else ""
                                "Synced Gain Comp: A ${"%.1f".format(gains[0])} dB · B ${"%.1f".format(gains[1])} dB$cPart"
                            } else {
                                "Raw Level Listening (no gain compensation)"
                            }
                            Text(
                                gainText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (loudnessMatch) NominalGreen else PeakAmber,
                                modifier = Modifier.testTag("compare_gain_comp_label")
                            )
                            if (playback.durationMs > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "Sync @ ${formatDuration(playback.positionMs.toLong())}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Slider(
                                        value = playback.positionMs.toFloat().coerceIn(0f, playback.durationMs.toFloat()),
                                        onValueChange = { onSeek(it.toInt()) },
                                        valueRange = 0f..playback.durationMs.toFloat(),
                                        modifier = Modifier.weight(1f).testTag("compare_sync_seek_slider")
                                    )
                                    Text(
                                        formatDuration(playback.durationMs.toLong()),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (result == null) {
                item {
                    EmptyStatePanel(
                        icon = Icons.AutoMirrored.Filled.CompareArrows,
                        title = "Select two or three tracks",
                        subtitle = "Computes real LUFS, True Peak, RMS, LRA, crest factor, clipping, and spectral similarity with instant loudness-matched A/B/C switching."
                    )
                }
            } else {
                item {
                    val simPct = (AudioComparator.spectrumSimilarity(result.trackA.spectrumBandsDb, result.trackB.spectrumBandsDb) * 100).toInt()
                    SpectrumCanvas(
                        bandsDbA = result.trackA.spectrumBandsDb,
                        bandsDbB = result.trackB.spectrumBandsDb,
                        bandsDbC = result.trackC?.spectrumBandsDb,
                        labelA = "A",
                        labelB = "B ($simPct%)",
                        labelC = result.trackC?.let { "C" }
                    )
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "COMPARATIVE DELTA TABLE (B − A)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            DeltaRow("LUFS Integrated", "%.1f".format(result.trackA.lufsIntegrated), "%.1f".format(result.trackB.lufsIntegrated), formatSignedDb(result.lufsDelta, "LU"))
                            DeltaRow("True Peak 4×", "%.2f".format(result.trackA.truePeakDbtp), "%.2f".format(result.trackB.truePeakDbtp), formatSignedDb(result.truePeakDelta, "dB"))
                            DeltaRow("Sample Peak", "%.2f".format(result.trackA.samplePeakDbfs), "%.2f".format(result.trackB.samplePeakDbfs), formatSignedDb(result.peakDelta, "dB"))
                            DeltaRow("RMS Level", "%.1f".format(result.trackA.rmsDbfs), "%.1f".format(result.trackB.rmsDbfs), formatSignedDb(result.rmsDelta, "dB"))
                            DeltaRow("Loudness Range", "%.1f".format(result.trackA.loudnessRangeLu), "%.1f".format(result.trackB.loudnessRangeLu), formatSignedDb(result.lraDelta, "LU"))
                            DeltaRow("Crest Factor", "%.1f".format(result.trackA.crestFactorDb), "%.1f".format(result.trackB.crestFactorDb), formatSignedDb(result.crestDelta, "dB"))
                            DeltaRow("Clipping Samples", "${result.trackA.clippingSamples}", "${result.trackB.clippingSamples}", "${if (result.clippingDelta > 0) "+" else ""}${result.clippingDelta}")
                            DeltaRow("Duration", formatDuration(result.trackA.durationMs), formatDuration(result.trackB.durationMs), "${result.durationDeltaMs} ms")
                            result.trackC?.let { c ->
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                Text("TRACK C: ${c.fileName}", style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                                Text(
                                    "LUFS ${"%.1f".format(c.lufsIntegrated)} · TP ${"%.2f".format(c.truePeakDbtp)} dBTP · RMS ${"%.1f".format(c.rmsDbfs)} · LRA ${"%.1f".format(c.loudnessRangeLu)} LU",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.COMPARE,
                    aiState = aiState,
                    quickPrompts = listOf("Quelle version préférer ?", "Analyser les écarts LUFS"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.MASTER to "Master V9",
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.ENHANCE to "Enhance",
                        ModuleType.EXPORT to "Export",
                        ModuleType.REPORTS to "Rapports"
                    ),
                    onOpenModule = onOpenNextModule
                )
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
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onDraftChange: (MetadataDraft) -> Unit,
    onSaveCopy: (AudioTrackItem) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    externalMergePlan: com.example.core.external.SafeMergePlan? = null,
    externalLookupDiagnostic: String? = null,
    onLookupExternalMetadata: ((AudioTrackItem) -> Unit)? = null,
    onApplySafeMergedTagsV7: ((AudioTrackItem) -> Unit)? = null,
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onDraftChange(draft.copy(artworkUri = uri.toString()))
    }

    var artworkBitmap by remember(draft.artworkUri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(draft.artworkUri) {
        if (draft.artworkUri.isBlank()) {
            artworkBitmap = null
        } else {
            artworkBitmap = withContext(Dispatchers.IO) {
                try {
                    val uri = draft.artworkUri.toUri()
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                        BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
                    }
                } catch (e: Exception) {
                    UaoErrorLogStore.log(context, "METADATA", "Artwork preview decode error: ${e.message ?: "unknown"}", e)
                    null
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "06 · Metadata", subtitle = "RIFF INFO TAGS, COVER ART & JSON SIDECAR", onBack = onBack)
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Metadata",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.METADATA },
                    onRunAuto = onContextualAuto
                )
            }
            artworkBitmap?.let { bmp ->
                item {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Selected cover artwork preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(116.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    )
                }
            }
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
                    onClick = {
                        val artist = draft.artist.ifBlank { "Artist" }
                        val title = draft.title.ifBlank { track?.displayName ?: "Track" }
                        onDraftChange(draft.copy(title = "$artist - $title [Master]"))
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.AutoFixNormal, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Auto-Format Title ({Artist} - {Title} [Master])")
                }
            }
            item {
                OutlinedButton(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pick_artwork_button")
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (draft.artworkUri.isBlank()) "Select Cover Artwork (Photo Picker)" else "Change Cover Artwork ✓")
                }
            }
            item {
                Button(
                    onClick = { track?.let(onSaveCopy) },
                    enabled = track != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("save_metadata_button")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (track?.format.equals("WAV", true)) "Write Tagged WAV Copy" else "Save Metadata Sidecar JSON")
                }
            }
            if (onLookupExternalMetadata != null || onApplySafeMergedTagsV7 != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "V7 IDENTIFICATION & MULTI-CONTENEURS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            if (onLookupExternalMetadata != null) {
                                OutlinedButton(
                                    onClick = { track?.let(onLookupExternalMetadata) },
                                    enabled = track != null,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("lookup_external_metadata_button")
                                ) {
                                    Icon(Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Lookup MusicBrainz / AcoustID (Consent)")
                                }
                            }
                            externalLookupDiagnostic?.takeIf { it.isNotBlank() }?.let { diag ->
                                Text(diag, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            externalMergePlan?.let { plan ->
                                Text(
                                    "Safe Merge: ${plan.diffs.size} champ(s) proposé(s), ${plan.skippedConfirmedFields.size} protégé(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NominalGreen
                                )
                                plan.diffs.take(5).forEach { diff ->
                                    Text(
                                        "• ${diff.field}: \"${diff.beforeValue}\" -> \"${diff.afterValue}\"",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            if (onApplySafeMergedTagsV7 != null) {
                                Button(
                                    onClick = { track?.let(onApplySafeMergedTagsV7) },
                                    enabled = track != null,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("apply_v7_metadata_copy_button")
                                ) {
                                    Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Write Verified Multi-Container Copy (V7)")
                                }
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.METADATA,
                    aiState = aiState,
                    quickPrompts = listOf("Améliorer les tags / description", "Convention nommage pro"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.COVER_STUDIO to "Cover Studio",
                        ModuleType.WATERMARK to "Watermark",
                        ModuleType.FINGERPRINT to "Fingerprint",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }
}

@Composable
fun FingerprintScreen(
    track: AudioTrackItem?,
    allTracks: List<AudioTrackItem>,
    result: FingerprintResult?,
    reportFilePath: String?,
    storage: UaoStorageManager,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onRunFingerprint: (AudioTrackItem) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val exactDuplicates = remember(track, allTracks) {
        if (track == null) emptyList()
        else allTracks.filter { it.id != track.id && it.sha256 == track.sha256 }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "07 · Fingerprint", subtitle = "OFFLINE ACOUSTIC SIGNATURE & DUPLICATE CHECK", onBack = onBack)
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Fingerprint",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.FINGERPRINT },
                    onRunAuto = onContextualAuto
                )
            }
            if (exactDuplicates.isNotEmpty()) {
                item {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Exact SHA-256 duplicate(s) found in library: ${exactDuplicates.joinToString(", ") { it.displayName }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        "Computes SHA-256, local FFT peak-pair landmarks, and embedded pure-Kotlin Chromaprint-FP1 subfingerprints completely offline. Native fpcalc CLI binary is not bundled. Nothing is ever uploaded automatically.",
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
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_fingerprint_button")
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
                            Text(
                                "COMPACT SIGNATURE ID",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(result.compactCode, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("Algorithm: ${result.algorithm}", style = MaterialTheme.typography.bodySmall)
                            Text("Spectral landmarks: ${result.peakCount} · ${result.sampleRate} Hz · ${formatDuration(result.durationMs)}", style = MaterialTheme.typography.bodySmall)
                            Text("Digest: ${result.signatureHex.take(48)}…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (reportFilePath != null) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val file = File(reportFilePath)
                                            if (file.exists()) {
                                                val intent = storage.buildShareIntent(file, "application/json")
                                                context.startActivity(android.content.Intent.createChooser(intent, "Share Fingerprint JSON"))
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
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
            item {
                UaoAiAssistantCard(
                    module = ModuleType.FINGERPRINT,
                    aiState = aiState,
                    quickPrompts = listOf("Expliquer l'empreinte acoustique", "Vérifier l'unicité du master"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.METADATA to "Metadata",
                        ModuleType.WATERMARK to "Watermark",
                        ModuleType.COMPARE to "Compare A/B/C",
                        ModuleType.REPORTS to "Rapports"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }
}

@Composable
fun WatermarkScreen(
    track: AudioTrackItem?,
    strength: WatermarkStrength,
    result: WatermarkResult?,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onStrengthChange: (WatermarkStrength) -> Unit,
    onEmbed: (AudioTrackItem, String, Double) -> Unit,
    onDetect: (AudioTrackItem, String) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onEmbedLayer: (AudioTrackItem, WatermarkLayer, String, Double) -> Unit = { t, _, p, s -> onEmbed(t, p, s) },
    onDetectLayer: (AudioTrackItem, WatermarkLayer, String) -> Unit = { t, _, p -> onDetect(t, p) },
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    watermarkOutcomeV7: com.example.core.watermark.WatermarkProtectionOutcome? = null,
    onEmbedVerifyWatermarkV7: ((AudioTrackItem, String, Double, Boolean) -> Unit)? = null,
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    var payload by rememberSaveable { mutableStateOf("UAO-OWNER-2026") }
    var selectedLayerName by rememberSaveable { mutableStateOf(WatermarkLayer.C_DIGITAL.name) }
    val selectedLayer = remember(selectedLayerName) {
        WatermarkLayer.entries.firstOrNull { it.name == selectedLayerName } ?: WatermarkLayer.C_DIGITAL
    }
    var runRobustnessV7 by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "08 · Watermark A/B/C", subtitle = "META · AUDIBLE CUE · BPSK 16.2 kHz", onBack = onBack)
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Watermark",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.WATERMARK },
                    onRunAuto = onContextualAuto
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "WATERMARK LAYER",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { heading() }
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WatermarkLayer.entries.forEach { layer ->
                            FilterChip(
                                selected = selectedLayer == layer,
                                onClick = { selectedLayerName = layer.name },
                                label = { Text(layer.shortLabel, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { stateDescription = if (selectedLayer == layer) "Couche sélectionnée" else "Non sélectionnée" }
                                    .testTag("wm_layer_${layer.name.lowercase()}")
                            )
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            "${selectedLayer.label}: ${selectedLayer.description}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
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
            if (selectedLayer == WatermarkLayer.C_DIGITAL) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "STRENGTH PROFILE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            WatermarkStrength.entries.forEach { ws ->
                                FilterChip(
                                    selected = strength == ws,
                                    onClick = { onStrengthChange(ws) },
                                    label = { Text("${ws.label} (${ws.gainDb.toInt()} dB)", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .semantics { stateDescription = if (strength == ws) "Niveau sélectionné" else "Non sélectionné" }
                                )
                            }
                        }
                        Text(strength.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { track?.let { onEmbedLayer(it, selectedLayer, payload, strength.gainDb) } },
                        enabled = track != null && payload.isNotBlank(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("watermark_embed_button")
                    ) { Text("Embed ${selectedLayer.shortLabel}") }
                    OutlinedButton(
                        onClick = { track?.let { onDetectLayer(it, selectedLayer, payload) } },
                        enabled = track != null && payload.isNotBlank() && selectedLayer != WatermarkLayer.B_AUDIBLE,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("watermark_detect_button")
                    ) { Text("Detect / Verify") }
                }
            }
            if (onEmbedVerifyWatermarkV7 != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "V7 KEYSTORE HMAC & ROBUSTNESS SUITE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) {
                                Text("Tester robustesse (-3 dB / FLAC / Resample)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = runRobustnessV7,
                                    onCheckedChange = { runRobustnessV7 = it },
                                    modifier = Modifier.semantics {
                                        stateDescription = if (runRobustnessV7) "Tests de robustesse activés" else "Vérification standard"
                                    }
                                )
                            }
                            Button(
                                onClick = { track?.let { onEmbedVerifyWatermarkV7(it, payload, strength.gainDb, runRobustnessV7) } },
                                enabled = track != null && payload.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("watermark_v7_keystore_button")
                            ) {
                                Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Embed & Verify (Keystore HMAC)")
                            }
                            watermarkOutcomeV7?.let { wm ->
                                Text(
                                    "${wm.protectionId} · postVerify=${wm.postEmbedVerified} · ${(wm.verificationConfidence * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (wm.postEmbedVerified) NominalGreen else PeakAmber
                                )
                                wm.robustnessChecks.forEach { chk ->
                                    Text(
                                        "• ${chk.scenario}: detected=${chk.detected} (${(chk.confidence * 100).toInt()}%)",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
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
                                color = accent,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text("File: ${result.fileName}", style = MaterialTheme.typography.titleSmall)
                            Text("Confidence: ${(result.confidence * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                            Text(result.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.WATERMARK,
                    aiState = aiState,
                    quickPrompts = listOf("Quel niveau choisir ?", "Interpréter la détection"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.COMPARE to "Compare A/B/C",
                        ModuleType.FINGERPRINT to "Fingerprint",
                        ModuleType.EXPORT to "Export",
                        ModuleType.REPORTS to "Rapports"
                    ),
                    onOpenModule = onOpenNextModule
                )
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

@Composable
private fun OptionalTrackDropdownSelector(
    label: String,
    tracks: List<AudioTrackItem>,
    selected: AudioTrackItem?,
    onSelect: (Long?) -> Unit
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
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        selected?.displayName ?: "None (2-way A/B only)",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("None (disable C)") },
                onClick = { onSelect(null); expanded = false }
            )
            tracks.forEach { t ->
                DropdownMenuItem(
                    text = { Text("${t.displayName} (${t.format})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { onSelect(t.id); expanded = false }
                )
            }
        }
    }
}
