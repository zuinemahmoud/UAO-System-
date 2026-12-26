package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.example.core.ai.AiUiState
import com.example.core.models.*
import com.example.core.storage.UaoStorageManager
import com.example.data.db.OperationReportEntity
import com.example.data.db.PresetEntity
import com.example.data.prefs.UaoPreferences
import com.example.ui.components.*
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun ExportScreen(
    track: AudioTrackItem?,
    params: ExportParams,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onParamsChange: (ExportParams) -> Unit,
    onRunExport: (AudioTrackItem) -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {}
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "09 · Export / Convert", subtitle = "WAV · FLAC · MP3 · OPUS · AAC + POST-EXPORT VERIFY", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Convert & Export",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.EXPORT },
                    onRunAuto = onContextualAuto
                )
            }
            item {
                Text("OUTPUT FORMAT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            items(ExportFormat.entries) { fmt ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (params.format == fmt) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (params.format == fmt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onParamsChange(params.copy(format = fmt)) }
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(fmt.label, style = MaterialTheme.typography.titleSmall)
                            Text(fmt.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            if (fmt.supportedNatively) "READY" else "OPTIONAL",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (fmt.supportedNatively) NominalGreen else PeakAmber
                        )
                    }
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("QUALITY LEVEL (REAL CODEC PARAMETERS)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ExportQualityLevel.entries.forEach { level ->
                                FilterChip(
                                    selected = params.qualityLevel == level,
                                    onClick = {
                                        val nextFormat = if ((params.format == ExportFormat.WAV_16 || params.format == ExportFormat.WAV_24) && params.format.supportedNatively) {
                                            if (level.wavBitDepthHint == 24) ExportFormat.WAV_24 else ExportFormat.WAV_16
                                        } else params.format
                                        onParamsChange(
                                            params.copy(
                                                qualityLevel = level,
                                                format = nextFormat,
                                                bitrateKbps = level.aacBitrateKbps
                                            )
                                        )
                                    },
                                    label = { Text(level.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.weight(1f).testTag("export_quality_${level.name.lowercase()}")
                                )
                            }
                        }
                        Text(params.qualityLevel.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (params.format.lossless && params.format.supportedNatively) {
                            Text(
                                "Lossless PCM: matching source parameters uses bit-perfect passthrough. Compression never increases audio resolution.",
                                style = MaterialTheme.typography.labelSmall,
                                color = NominalGreen
                            )
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Preserve source sample rate", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (track != null && track.sampleRate > 0) "Source: ${track.sampleRate} Hz (no unnecessary SRC)" else "Recommended (avoids artificial upsampling)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = params.preserveSourceSampleRate,
                                onCheckedChange = { onParamsChange(params.copy(preserveSourceSampleRate = it)) },
                                modifier = Modifier.testTag("export_preserve_sr_switch")
                            )
                        }

                        if (!params.preserveSourceSampleRate) {
                            Text("MANUAL SAMPLE RATE (HANN-SINC SRC)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(22050, 44100, 48000, 96000).forEach { sr ->
                                    FilterChip(
                                        selected = params.sampleRate == sr,
                                        onClick = { onParamsChange(params.copy(sampleRate = sr)) },
                                        label = { Text("${sr / 1000}k") },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            if (track != null && track.sampleRate > 0 && params.sampleRate > track.sampleRate) {
                                Text(
                                    "Warning: upsampling ${track.sampleRate} Hz → ${params.sampleRate} Hz does not add real audio detail.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PeakAmber
                                )
                            }
                        }

                        Text("CHANNELS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = params.channels == 1, onClick = { onParamsChange(params.copy(channels = 1)) }, label = { Text("Mono") }, modifier = Modifier.weight(1f))
                            FilterChip(selected = params.channels == 2, onClick = { onParamsChange(params.copy(channels = 2)) }, label = { Text("Stereo") }, modifier = Modifier.weight(1f))
                        }

                        if (params.format == ExportFormat.AAC_M4A || params.format == ExportFormat.MP3 || params.format == ExportFormat.OPUS) {
                            val minRate = if (params.format == ExportFormat.OPUS) 48f else 96f
                            val maxRate = if (params.format == ExportFormat.OPUS) 256f else 320f
                            val clampedBitrate = params.bitrateKbps.toFloat().coerceIn(minRate, maxRate)
                            LabeledSlider("${params.format.label} Bitrate", "${clampedBitrate.toInt()} kbps", clampedBitrate, minRate..maxRate) {
                                onParamsChange(params.copy(bitrateKbps = it.toInt()))
                            }
                        } else if (params.format == ExportFormat.WAV_16 || params.format == ExportFormat.FLAC) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("TPDF Dither (bit-depth reduction only)", style = MaterialTheme.typography.bodyMedium)
                                    Text("Applied only when reducing 24/32-bit to 16-bit PCM/FLAC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = params.dither, onCheckedChange = { onParamsChange(params.copy(dither = it)) })
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Post-decode QA verification", style = MaterialTheme.typography.bodyMedium)
                                Text("Checks real LUFS, True Peak, clipping & SHA-256", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = params.verifyAfterExport, onCheckedChange = { onParamsChange(params.copy(verifyAfterExport = it)) })
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = { track?.let(onRunExport) },
                    enabled = track != null && params.format.supportedNatively,
                    modifier = Modifier.fillMaxWidth().testTag("run_export_button")
                ) {
                    Icon(Icons.Default.Transform, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (params.format.supportedNatively) "Convert & Verify to UAO-DATA/OUTPUT/" else "Optional Encoder Not Bundled")
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.EXPORT,
                    aiState = aiState,
                    quickPrompts = listOf("Meilleur format d'export ?", "Bitrate AAC recommandé"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
        }
    }
}

@Composable
fun BatchScreen(
    activeTrack: AudioTrackItem?,
    pipelineConfig: PipelineConfig,
    queue: List<BatchQueueItem>,
    selectedModule: ModuleType,
    isRunning: Boolean,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onPipelineConfigChange: (PipelineConfig) -> Unit,
    onRunPipeline: (AudioTrackItem) -> Unit,
    onSelectModule: (ModuleType) -> Unit,
    onLoadSelection: () -> Unit,
    onRunBatch: () -> Unit,
    onCancel: () -> Unit,
    onBack: (() -> Unit)? = null,
    albumAutoPlan: com.example.core.autopilot.AlbumBatchAutoPlan? = null,
    onRunAlbumAuto: () -> Unit = {}
) {
    val batchModules = listOf(ModuleType.ANALYZE, ModuleType.CLEANING, ModuleType.MASTER, ModuleType.ENHANCE, ModuleType.EXPORT)
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "10 · Batch & Pipeline", subtitle = "CHAINED WORKFLOW · ISOLATED PER-TRACK ERRORS", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Album Batch Auto",
                    suggestion = albumAutoPlan?.let {
                        com.example.core.autopilot.ContextualAutoSuggestion(
                            module = ModuleType.BATCH,
                            title = "Album Coherence (${"%.1f".format(it.targetAlbumLufs)} LUFS · ${it.skippedCleanCount} skipped)",
                            rationale = it.summary,
                            shouldProcess = it.trackCount > it.skippedCleanCount
                        )
                    },
                    onRunAuto = onRunAlbumAuto
                )
            }
            // Automated Pipeline runner card
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("FULL AUTOMATED PIPELINE (ACTIVE TRACK)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            activeTrack?.displayName ?: "Select a track in Library",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = pipelineConfig.enableCleaning,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableCleaning = !pipelineConfig.enableCleaning)) },
                                label = { Text("Clean", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = pipelineConfig.enableEnhance,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableEnhance = !pipelineConfig.enableEnhance)) },
                                label = { Text("Enh", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = pipelineConfig.enableMaster,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableMaster = !pipelineConfig.enableMaster)) },
                                label = { Text("Master", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = pipelineConfig.enableWatermark,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableWatermark = !pipelineConfig.enableWatermark)) },
                                label = { Text("Watermark", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = pipelineConfig.enableExport,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableExport = !pipelineConfig.enableExport)) },
                                label = { Text("Export", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Button(
                            onClick = { activeTrack?.let(onRunPipeline) },
                            enabled = activeTrack != null && !isRunning,
                            modifier = Modifier.fillMaxWidth().testTag("run_pipeline_button")
                        ) {
                            Icon(Icons.Default.AutoMode, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Run Full Pipeline")
                        }
                    }
                }
            }
            item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
            item {
                Text("MULTI-TRACK BATCH QUEUE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    batchModules.forEach { m ->
                        FilterChip(
                            selected = selectedModule == m,
                            onClick = { onSelectModule(m) },
                            label = { Text(m.shortTitle, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onLoadSelection, modifier = Modifier.weight(1f).testTag("batch_load_button")) {
                        Text("Load Selected / All")
                    }
                    Button(
                        onClick = if (isRunning) onCancel else onRunBatch,
                        enabled = isRunning || queue.isNotEmpty(),
                        modifier = Modifier.weight(1f).testTag("batch_run_button")
                    ) {
                        Text(if (isRunning) "Cancel Queue" else "Run Batch (${queue.size})")
                    }
                }
            }
            if (queue.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.PlaylistPlay,
                        title = "Batch queue is empty",
                        subtitle = "Check multiple tracks in Library or tap 'Load Selected / All' above. Errors on a single track never stop the rest of the queue."
                    )
                }
            } else {
                items(queue, key = { it.trackId }) { item ->
                    val statusColor = when (item.status) {
                        BatchItemStatus.COMPLETED -> NominalGreen
                        BatchItemStatus.FAILED -> MaterialTheme.colorScheme.error
                        BatchItemStatus.RUNNING -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(item.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(item.status.name, style = MaterialTheme.typography.labelSmall, color = statusColor)
                            }
                            if (item.message.isNotBlank()) {
                                Text(item.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (item.status == BatchItemStatus.RUNNING) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.BATCH,
                    aiState = aiState,
                    quickPrompts = listOf("Ordre optimal du pipeline", "Optimiser un traitement lot"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
        }
    }
}

@Composable
fun PresetsScreen(
    presets: List<PresetEntity>,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onApplyPreset: (PresetEntity) -> Unit,
    onSaveCurrentMasterPreset: (String) -> Unit,
    onDeletePreset: (Long) -> Unit,
    onImportUri: (android.net.Uri) -> Unit,
    onExportUri: (android.net.Uri) -> Unit,
    onBack: () -> Unit,
    onDuplicatePreset: (PresetEntity) -> Unit = {},
    onApplyCurated: (CuratedPresetTemplate) -> Unit = {},
    onCloneCurated: (CuratedPresetTemplate) -> Unit = {}
) {
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("My Studio Master") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedModuleFilter by remember { mutableStateOf<ModuleType?>(null) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportUri(uri)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) onExportUri(uri)
    }

    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val filteredPresets = remember(presets, normalizedQuery, selectedModuleFilter) {
        presets.filter { p ->
            val modOk = selectedModuleFilter == null || p.moduleId.equals(selectedModuleFilter!!.id, ignoreCase = true)
            val txtOk = normalizedQuery.isEmpty() ||
                p.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                p.description.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                p.moduleId.lowercase(Locale.ROOT).contains(normalizedQuery)
            modOk && txtOk
        }
    }
    val filteredCatalog = remember(normalizedQuery, selectedModuleFilter) {
        UaoPresetCatalog.curatedTemplates.filter { t ->
            val modOk = selectedModuleFilter == null || t.module == selectedModuleFilter
            val txtOk = normalizedQuery.isEmpty() ||
                t.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                t.description.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                t.category.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                t.module.id.lowercase(Locale.ROOT).contains(normalizedQuery)
            modOk && txtOk
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "11 · Presets", subtitle = "${presets.size} SAVED · ${UaoPresetCatalog.curatedTemplates.size} STUDIO TEMPLATES · JSON I/O", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth().testTag("presets_search_input"),
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    placeholder = { Text("Filtrer les presets & modèles (LUFS, Voix, FLAC, 96 kHz…)…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
            }
            item {
                val filterItems = listOf(
                    null to "Tout",
                    ModuleType.MASTER to "Master",
                    ModuleType.CLEANING to "Clean",
                    ModuleType.ENHANCE to "Sublimer",
                    ModuleType.EXPORT to "Export"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filterItems, key = { it.second }) { (mod, label) ->
                        FilterChip(
                            selected = selectedModuleFilter == mod,
                            onClick = { selectedModuleFilter = mod },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("presets_filter_${label.lowercase(Locale.ROOT)}")
                        )
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { showCreate = true },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("preset_save_current_button")
                    ) {
                        Text("Save Master", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { importer.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("preset_import_button")
                    ) {
                        Text("Import")
                    }
                    OutlinedButton(
                        onClick = { exporter.launch("uao_presets.json") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("preset_export_button")
                    ) {
                        Text("Export")
                    }
                }
            }
            item {
                Text(
                    "PRESETS ENREGISTRÉS (${filteredPresets.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (filteredPresets.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Aucun preset enregistré ne correspond au filtre actif.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            } else {
                items(filteredPresets, key = { it.id }) { p ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${p.moduleId.uppercase(Locale.ROOT)} · ${if (p.isBuiltIn) "Built-in" else "Custom"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (p.description.isNotBlank()) {
                                    Text(p.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            TextButton(
                                onClick = { onApplyPreset(p) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Apply") }
                            IconButton(onClick = { onDuplicatePreset(p) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Dupliquer le preset")
                            }
                            if (!p.isBuiltIn) {
                                IconButton(onClick = { onDeletePreset(p.id) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Supprimer le preset")
                                }
                            }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    "CATALOGUE UAO STUDIO (${filteredCatalog.size} MODÈLES)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            items(filteredCatalog, key = { it.id }) { tpl ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .testTag("curated_preset_${tpl.id}")
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tpl.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${tpl.module.id.uppercase(Locale.ROOT)} · ${tpl.category}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(tpl.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onApplyCurated(tpl) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Text("Appliquer")
                            }
                            OutlinedButton(
                                onClick = { onCloneCurated(tpl) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Text("+ Sauver en Custom")
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.PRESETS,
                    aiState = aiState,
                    quickPrompts = listOf("Idées de presets utiles", "Structurer mes setups"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Save Current Master Preset") },
            text = {
                OutlinedTextField(newName, { newName = it }, label = { Text("Preset Name") }, singleLine = true)
            },
            confirmButton = {
                Button(onClick = { onSaveCurrentMasterPreset(newName); showCreate = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun ReportsScreen(
    reports: List<OperationReportEntity>,
    storage: UaoStorageManager,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onDeleteReport: (Long) -> Unit,
    latestDin: com.example.core.autopilot.DinReport? = null,
    onOpenAutopilot: () -> Unit = {}
) {
    val context = LocalContext.current
    var viewedReport by remember { mutableStateOf<OperationReportEntity?>(null) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "12 · Reports & History", subtitle = "${reports.size} LOCAL JSON RECORD(S) · UAO-DATA/REPORTS/")
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (latestDin != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                            .clickable { onOpenAutopilot() }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("LATEST DIN · ${latestDin.dinId} (${latestDin.finalStatus})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("${latestDin.sourceFileName} · ${latestDin.executedSteps.size} executed, ${latestDin.skippedSteps.size} skipped", style = MaterialTheme.typography.bodySmall)
                            Text("Tap to inspect DIN Summary, Technical Dossier & PDF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }
            if (reports.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.History,
                        title = "No operation reports yet",
                        subtitle = "Every analysis, clean, master, compare, fingerprint, watermark, export, and batch job writes an auditable local JSON report here."
                    )
                }
            } else {
                items(reports, key = { it.id }) { r ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .clickable { viewedReport = r }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(r.moduleTitle, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                Text(r.status, style = MaterialTheme.typography.labelSmall, color = if (r.status == "SUCCESS") NominalGreen else MaterialTheme.colorScheme.error)
                            }
                            Text("${r.inputName}${if (r.outputName.isNotBlank()) " → ${r.outputName}" else ""}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(fmt.format(Date(r.timestamp)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row {
                                    TextButton(onClick = { viewedReport = r }) { Text("JSON") }
                                    IconButton(onClick = { onDeleteReport(r.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete report", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.REPORTS,
                    aiState = aiState,
                    quickPrompts = listOf("Résumer la dernière session", "Points à vérifier avant livraison"),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
        }
    }

    viewedReport?.let { r ->
        AlertDialog(
            onDismissRequest = { viewedReport = null },
            title = { Text(r.moduleTitle) },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(r.fullReportJson, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val txt = com.example.core.reports.UaoTxtReportBuilder.formatOperationReport(r)
                        val file = storage.writeTextReportFile("uao_${r.moduleId}", txt)
                        val intent = storage.buildShareIntent(file, "text/plain")
                        context.startActivity(Intent.createChooser(intent, "Share TXT Report"))
                    }) { Text("TXT") }
                    Button(onClick = {
                        val f = File(r.reportFilePath)
                        if (f.exists()) {
                            val intent = storage.buildShareIntent(f, "application/json")
                            context.startActivity(Intent.createChooser(intent, "Share JSON Report"))
                        }
                    }) { Text("JSON") }
                }
            },
            dismissButton = { TextButton(onClick = { viewedReport = null }) { Text("Close") } }
        )
    }
}

@Composable
fun SettingsScreen(
    prefs: UaoPreferences,
    storageUsage: Map<String, Long>,
    availability: EngineAvailability,
    onToggleDarkTheme: () -> Unit,
    onToggleLowRam: (Boolean) -> Unit,
    onClearTemp: () -> Unit,
    onSelectThemeId: (com.example.ui.theme.UaoThemeId) -> Unit = { onToggleDarkTheme() },
    onSelectExperienceMode: (com.example.data.prefs.UiExperienceMode) -> Unit = {}
) {
    val activeTheme = com.example.ui.theme.UaoThemeId.fromId(prefs.themeId, prefs.darkTheme)
    val activeMode = com.example.data.prefs.UiExperienceMode.fromId(prefs.uiExperienceMode)

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "Settings & System", subtitle = "THEMES · MODES · STORAGE · PRIVACY")
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("THEME MANAGER (${com.example.ui.theme.UaoThemeId.entries.size} THÈMES WCAG AA)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        com.example.ui.components.ThemeSwatchPicker(
                            selectedTheme = activeTheme,
                            onSelectTheme = onSelectThemeId
                        )
                        Text("EXPERIENCE LEVEL (INDEPENDENT FROM WORKSPACE)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            com.example.data.prefs.UiExperienceMode.entries.forEach { m ->
                                FilterChip(
                                    selected = activeMode == m,
                                    onClick = { onSelectExperienceMode(m) },
                                    label = { Text(m.label) },
                                    modifier = Modifier.weight(1f).testTag("exp_mode_${m.name.lowercase()}")
                                )
                            }
                        }
                        Text(
                            if (activeMode == com.example.data.prefs.UiExperienceMode.NORMAL) {
                                "Normal: simplified essentials, presets, Library & Visualizer."
                            } else {
                                "Expert: full DSP sliders, EQ, comp, limiter, LIVE console & diagnostics."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Low-RAM / Économie (Streaming 512–1024 frames)", style = MaterialTheme.typography.titleSmall)
                                Text("Force le traitement séquentiel compact sur les appareils modestes ou en multi-tâches.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = prefs.lowRamMode, onCheckedChange = onToggleLowRam)
                        }
                    }
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("UAO-DATA LOCAL STORAGE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        storageUsage.forEach { (dir, bytes) ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("UAO-DATA/$dir/", style = MaterialTheme.typography.bodySmall)
                                Text(formatBytes(bytes), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(onClick = onClearTemp, modifier = Modifier.fillMaxWidth()) {
                            Text("Purge UAO-DATA/TEMP/")
                        }
                    }
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("AUDIO ENGINE AVAILABILITY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        EngineRow("Pure-Kotlin Streaming DSP", availability.pureKotlinDsp)
                        EngineRow("Android MediaCodec (Decode / AAC)", availability.androidMediaCodec)
                        EngineRow("RIFF LIST/INFO Metadata Writer", availability.riffMetadataWriter)
                        EngineRow("UAO Smart Intelligence (Hors ligne)", availability.smartIntelligenceNative)
                        EngineRow("FFmpeg / FFprobe Native Binary", availability.ffmpegBundled)
                        EngineRow("Chromaprint / fpcalc Binary", availability.fpcalcBundled)
                        EngineRow("audiowmark CLI Binary", availability.audiowmarkBundled)
                        EngineRow("Desktop Python Runtime", availability.pythonRuntimeBundled)
                    }
                }
            }
            item {
                var showVault by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = { showVault = true },
                    modifier = Modifier.fillMaxWidth().testTag("open_ai_vault_button")
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("AI Provider Manager & Keystore Vault")
                }
                if (showVault) {
                    AiStudioVaultDialog(onDismiss = { showVault = false })
                }
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("PRIVACY & AUDIT DISCLOSURE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "• Local-first DSP & Intelligence: all audio processing, analysis, Smart Intelligence decisions, fingerprinting, and watermarking run 100% on-device.\n" +
                                "• Network access is strictly optional for user-configured LAN/external AI endpoints, AcoustID/MusicBrainz lookups, and verified asset downloads.\n" +
                                "• Originals in UAO-DATA/MUSIC/ are never overwritten.\n" +
                                "• External endpoints (if enabled by the user) only receive text metrics or metadata required for the requested query, never raw audio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineRow(name: String, available: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        Text(
            if (available) "BUILT-IN" else "OPTIONAL / ABSENT",
            style = MaterialTheme.typography.labelSmall,
            color = if (available) NominalGreen else PeakAmber
        )
    }
}
