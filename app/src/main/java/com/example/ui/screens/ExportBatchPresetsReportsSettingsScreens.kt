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
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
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
    onContextualAuto: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {},
    onRunExportToSaf: ((AudioTrackItem, android.net.Uri?) -> Unit)? = null
) {
    val context = LocalContext.current
    var safDestination by remember {
        mutableStateOf(com.example.core.storage.SafExportManager.loadDefaultDestination(context))
    }
    var copyToSaf by remember { mutableStateOf(safDestination != null) }
    val safFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            safDestination = com.example.core.storage.SafExportManager.saveDefaultDestination(context, uri)
            copyToSaf = true
        }
    }
    val effectiveSr = if (params.preserveSourceSampleRate && track != null && track.sampleRate > 0) {
        track.sampleRate
    } else {
        params.sampleRate
    }
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "09 · Export / Convert", subtitle = "WAV · FLAC · MP3 · OPUS · AAC + POST-EXPORT VERIFY", onBack = onBack)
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
                    moduleTitle = "Convert & Export",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.EXPORT },
                    onRunAuto = onContextualAuto
                )
            }
            item {
                Text(
                    "OUTPUT FORMAT",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() }
                )
            }
            item {
                Text(
                    stringResource(R.string.export_native_only_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(ExportFormat.entries.filter { it.supportedNatively }) { fmt ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (params.format == fmt) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .border(
                            1.dp,
                            if (params.format == fmt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onParamsChange(params.copy(format = fmt)) }
                        .testTag("export_format_${fmt.name.lowercase()}")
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
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .semantics { stateDescription = if (params.qualityLevel == level) "Sélectionné" else "Inactif" }
                                        .testTag("export_quality_${level.name.lowercase()}")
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
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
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
                            FilterChip(selected = params.channels == 1, onClick = { onParamsChange(params.copy(channels = 1)) }, label = { Text("Mono") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
                            FilterChip(selected = params.channels == 2, onClick = { onParamsChange(params.copy(channels = 2)) }, label = { Text("Stereo") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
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
                            Switch(
                                checked = params.verifyAfterExport,
                                onCheckedChange = { onParamsChange(params.copy(verifyAfterExport = it)) },
                                modifier = Modifier.testTag("export_verify_after_switch")
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth().testTag("export_delivery_summary")
                        ) {
                            Text(
                                text = "Livraison : ${params.format.label} · ${effectiveSr} Hz · ${if (params.channels == 1) "Mono" else "Stéréo"}" +
                                    if (!params.format.lossless) " · ${params.bitrateKbps} kbps" else if (params.dither && (params.format == ExportFormat.WAV_16 || params.format == ExportFormat.FLAC)) " · TPDF Dither" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
            // SAF Destination Folder Picker Card (choose any folder on phone)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (copyToSaf && safDestination != null) NominalGreen.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .testTag("export_saf_destination_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (safDestination != null) Icons.Default.Folder else Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = if (copyToSaf && safDestination != null) NominalGreen else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        "DOSSIER DE DESTINATION (EXPORT SAF)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = safDestination?.displayName ?: "UAO-DATA/OUTPUT/ uniquement",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Switch(
                                checked = copyToSaf && safDestination != null,
                                onCheckedChange = { enabled ->
                                    if (enabled && safDestination == null) {
                                        safFolderPicker.launch(null)
                                    } else {
                                        copyToSaf = enabled
                                    }
                                },
                                modifier = Modifier.testTag("export_saf_toggle_switch")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { safFolderPicker.launch(safDestination?.treeUri) },
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_pick_folder_button")
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (safDestination == null) "Choisir dossier" else "Changer dossier", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                            }
                            if (safDestination != null) {
                                TextButton(
                                    onClick = {
                                        com.example.core.storage.SafExportManager.clearDefaultDestination(context)
                                        safDestination = null
                                        copyToSaf = false
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Effacer", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = {
                        track?.let { t ->
                            val targetUri = if (copyToSaf) safDestination?.treeUri else null
                            if (onRunExportToSaf != null) onRunExportToSaf(t, targetUri)
                            else onRunExport(t)
                        }
                    },
                    enabled = track != null && params.format.supportedNatively,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_export_button")
                ) {
                    Icon(Icons.Default.Transform, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            !params.format.supportedNatively -> "Optional Encoder Not Bundled"
                            copyToSaf && safDestination != null -> "Convertir & Exporter → ${safDestination?.displayName}"
                            else -> "Convert & Verify to UAO-DATA/OUTPUT/"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.MASTER to "Master V9",
                        ModuleType.COMPARE to "Compare A/B",
                        ModuleType.METADATA to "Tags & Pochette",
                        ModuleType.REPORTS to "Rapports",
                        ModuleType.QUICK_ACTIONS to "Actions rapides"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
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
    onRunAlbumAuto: () -> Unit = {},
    onPlayOutput: (String, String) -> Unit = { _, _ -> },
    onOpenNextModule: (ModuleType) -> Unit = {},
    onRunBatchToSaf: ((android.net.Uri?) -> Unit)? = null,
    writeMode: com.example.core.storage.ProcessingWriteMode = com.example.core.storage.ProcessingWriteMode.NON_DESTRUCTIVE,
    keepBackup: Boolean = true,
    onWriteModeChange: (com.example.core.storage.ProcessingWriteMode) -> Unit = {},
    onKeepBackupChange: (Boolean) -> Unit = {},
    isPaused: Boolean = false,
    onTogglePause: () -> Unit = {},
    onRetryFailed: () -> Unit = {}
) {
    val context = LocalContext.current
    var batchSafDest by remember {
        mutableStateOf(com.example.core.storage.SafExportManager.loadDefaultDestination(context))
    }
    var batchCopyToSaf by remember { mutableStateOf(batchSafDest != null) }
    val batchSafPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            batchSafDest = com.example.core.storage.SafExportManager.saveDefaultDestination(context, uri)
            batchCopyToSaf = true
        }
    }
    val batchModules = listOf(ModuleType.ANALYZE, ModuleType.CLEANING, ModuleType.MASTER, ModuleType.ENHANCE, ModuleType.EXPORT)
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(title = "10 · Batch & Pipeline", subtitle = "CHAINED WORKFLOW · ISOLATED PER-TRACK ERRORS", onBack = onBack)
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .padding(horizontal = 16.dp),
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
                        Text(
                            "FULL AUTOMATED PIPELINE (ACTIVE TRACK)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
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
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                            FilterChip(
                                selected = pipelineConfig.enableEnhance,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableEnhance = !pipelineConfig.enableEnhance)) },
                                label = { Text("Enh", maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                            FilterChip(
                                selected = pipelineConfig.enableMaster,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableMaster = !pipelineConfig.enableMaster)) },
                                label = { Text("Master", maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = pipelineConfig.enableWatermark,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableWatermark = !pipelineConfig.enableWatermark)) },
                                label = { Text("Watermark", maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                            FilterChip(
                                selected = pipelineConfig.enableExport,
                                onClick = { onPipelineConfigChange(pipelineConfig.copy(enableExport = !pipelineConfig.enableExport)) },
                                label = { Text("Export", maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                        }
                        Button(
                            onClick = { activeTrack?.let(onRunPipeline) },
                            enabled = activeTrack != null && !isRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_pipeline_button")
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
                Text(
                    "MULTI-TRACK BATCH QUEUE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() }
                )
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    batchModules.forEach { m ->
                        FilterChip(
                            selected = selectedModule == m,
                            onClick = { onSelectModule(m) },
                            label = { Text(m.shortTitle, maxLines = 1) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        )
                    }
                }
            }
            item {
                com.example.ui.components.WriteModeSelectorCard(
                    mode = writeMode,
                    keepBackup = keepBackup,
                    trackFormat = activeTrack?.format.orEmpty(),
                    onModeChange = onWriteModeChange,
                    onKeepBackupChange = onKeepBackupChange,
                    isBatch = true
                )
            }
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (batchCopyToSaf && batchSafDest != null) NominalGreen.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .testTag("batch_saf_destination_card")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (batchSafDest != null) Icons.Default.Folder else Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = if (batchCopyToSaf && batchSafDest != null) NominalGreen else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Copie auto vers dossier choisi (SAF)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = batchSafDest?.displayName ?: "Appuyez sur « Dossier » pour choisir",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = { batchSafPicker.launch(batchSafDest?.treeUri) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("batch_pick_folder_button")
                        ) {
                            Text("Dossier", style = MaterialTheme.typography.labelSmall)
                        }
                        Switch(
                            checked = batchCopyToSaf && batchSafDest != null,
                            onCheckedChange = { enabled ->
                                if (enabled && batchSafDest == null) batchSafPicker.launch(null)
                                else batchCopyToSaf = enabled
                            }
                        )
                    }
                }
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onLoadSelection,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("batch_load_button")
                    ) {
                        Text("Load Selected / All")
                    }
                    Button(
                        onClick = {
                            if (isRunning) {
                                onCancel()
                            } else {
                                val targetUri = if (batchCopyToSaf) batchSafDest?.treeUri else null
                                if (onRunBatchToSaf != null) onRunBatchToSaf(targetUri)
                                else onRunBatch()
                            }
                        },
                        enabled = isRunning || queue.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("batch_run_button")
                    ) {
                        Text(if (isRunning) "Cancel Queue" else "Run Batch (${queue.size})")
                    }
                }
            }
            if (isRunning || queue.any { it.status == BatchItemStatus.FAILED || it.status == BatchItemStatus.CANCELED }) {
                val retryCount = queue.count { it.status == BatchItemStatus.FAILED || it.status == BatchItemStatus.CANCELED }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isRunning) {
                                FilledTonalButton(
                                    onClick = onTogglePause,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("batch_pause_resume_button")
                                ) {
                                    Text(
                                        stringResource(
                                            if (isPaused) R.string.batch_resume_action else R.string.batch_pause_action
                                        )
                                    )
                                }
                            }
                            if (!isRunning && retryCount > 0) {
                                OutlinedButton(
                                    onClick = onRetryFailed,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("batch_retry_failed_button")
                                ) {
                                    Text(stringResource(R.string.batch_retry_failed_action, retryCount))
                                }
                            }
                        }
                        if (isRunning && isPaused) {
                            Text(
                                text = stringResource(R.string.batch_paused_status),
                                style = MaterialTheme.typography.bodySmall,
                                color = PeakAmber
                            )
                        }
                    }
                }
            }
            if (queue.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        title = "Batch queue is empty",
                        subtitle = "Check multiple tracks in Library or tap 'Load Selected / All' above. Errors on a single track never stop the rest of the queue."
                    )
                }
            } else {
                item {
                    val doneCount = queue.count { it.status == BatchItemStatus.COMPLETED }
                    val failCount = queue.count { it.status == BatchItemStatus.FAILED }
                    val runCount = queue.count { it.status == BatchItemStatus.RUNNING }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().testTag("batch_queue_summary")
                    ) {
                        Text(
                            text = "File (${queue.size}) · OK : $doneCount · En cours : $runCount · Échecs : $failCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                items(queue, key = { it.trackId }) { item ->
                    val statusColor = when (item.status) {
                        BatchItemStatus.COMPLETED -> NominalGreen
                        BatchItemStatus.FAILED -> MaterialTheme.colorScheme.error
                        BatchItemStatus.RUNNING -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val outPath = item.outputPath
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(item.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (item.status == BatchItemStatus.COMPLETED && !outPath.isNullOrBlank() && File(outPath).exists()) {
                                    IconButton(
                                        onClick = { onPlayOutput(outPath, item.displayName) },
                                        modifier = Modifier.size(48.dp).testTag("batch_play_${item.trackId}")
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Écouter ${item.displayName}", tint = NominalGreen)
                                    }
                                }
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
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.ANALYZE to "Analyze",
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.EXPORT to "Export",
                        ModuleType.REPORTS to "Rapports",
                        ModuleType.QUICK_ACTIONS to "Actions rapides"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }
}

data class PresetParamDiff(
    val label: String,
    val currentValue: String,
    val presetValue: String,
    val changed: Boolean
)

fun computePresetParamDiffs(
    preset: PresetEntity,
    currentMaster: MasterParams = MasterParams(),
    currentClean: CleanParams = CleanParams(),
    currentExport: ExportParams = ExportParams()
): List<PresetParamDiff> {
    val j = runCatching { org.json.JSONObject(preset.parametersJson) }.getOrNull() ?: return emptyList()
    fun f1(v: Float) = "%.1f".format(Locale.US, v)
    fun f2(v: Float) = "%.2f".format(Locale.US, v)
    fun diffRow(label: String, cur: String, nxt: String) =
        PresetParamDiff(label, cur, nxt, changed = cur != nxt)

    return when (preset.moduleId) {
        ModuleType.MASTER.id -> {
            val tgtLufs = j.optDouble("targetLufs", currentMaster.targetLufs.toDouble()).toFloat()
            val ceiling = j.optDouble("ceilingDbtp", currentMaster.ceilingDbtp.toDouble()).toFloat()
            val hpf = j.optDouble("highPassHz", currentMaster.highPassHz.toDouble()).toFloat()
            val ratio = j.optDouble("compRatio", currentMaster.compRatio.toDouble()).toFloat()
            val width = j.optDouble("stereoWidth", currentMaster.stereoWidth.toDouble()).toFloat()
            val monoHz = j.optDouble("monoMakerHz", currentMaster.monoMakerHz.toDouble()).toFloat()
            val deEsser = j.optDouble("deEsserAmount", currentMaster.deEsserAmount.toDouble()).toFloat()
            val sat = j.optDouble("saturationDrive", currentMaster.saturationDrive.toDouble()).toFloat()
            listOf(
                diffRow("Cible LUFS", "${f1(currentMaster.targetLufs)} LUFS", "${f1(tgtLufs)} LUFS"),
                diffRow("Plafond TP", "${f1(currentMaster.ceilingDbtp)} dBTP", "${f1(ceiling)} dBTP"),
                diffRow("Coupe-bas", "${currentMaster.highPassHz.toInt()} Hz", "${hpf.toInt()} Hz"),
                diffRow("Comp Ratio", "${f1(currentMaster.compRatio)}:1", "${f1(ratio)}:1"),
                diffRow("Largeur", "${f2(currentMaster.stereoWidth)}x", "${f2(width)}x"),
                diffRow("Mono Bass", "${currentMaster.monoMakerHz.toInt()} Hz", "${monoHz.toInt()} Hz"),
                diffRow("De-Esser", "${(currentMaster.deEsserAmount * 100).toInt()}%", "${(deEsser * 100).toInt()}%"),
                diffRow("Saturation", "${(currentMaster.saturationDrive * 100).toInt()}%", "${(sat * 100).toInt()}%")
            )
        }
        ModuleType.CLEANING.id -> {
            val dc = j.optBoolean("removeDcOffset", currentClean.removeDcOffset)
            val hpfEn = j.optBoolean("highPassEnabled", currentClean.highPassEnabled)
            val hpfHz = j.optDouble("highPassHz", currentClean.highPassHz.toDouble()).toFloat()
            val deHum = j.optBoolean("deHumEnabled", currentClean.deHumEnabled)
            val deHumHz = j.optInt("deHumHz", currentClean.deHumHz)
            val deClip = j.optBoolean("deClipEnabled", currentClean.deClipEnabled)
            val clickEn = j.optBoolean("clickRepairEnabled", currentClean.clickRepairEnabled)
            val gateEn = j.optBoolean("noiseGateEnabled", currentClean.noiseGateEnabled)
            val promEn = j.optBoolean("spectralProminenceEnabled", currentClean.spectralProminenceEnabled)
            val promStr = j.optDouble("spectralProminenceStrength", currentClean.spectralProminenceStrength.toDouble()).toFloat()
            val promThr = j.optDouble("spectralProminenceThresholdDb", currentClean.spectralProminenceThresholdDb.toDouble()).toFloat()
            listOf(
                diffRow("Fix DC", if (currentClean.removeDcOffset) "ON" else "OFF", if (dc) "ON" else "OFF"),
                diffRow("HPF", if (currentClean.highPassEnabled) "${currentClean.highPassHz.toInt()} Hz" else "OFF", if (hpfEn) "${hpfHz.toInt()} Hz" else "OFF"),
                diffRow("De-Hum", if (currentClean.deHumEnabled) "${currentClean.deHumHz} Hz" else "OFF", if (deHum) "$deHumHz Hz" else "OFF"),
                diffRow("De-Clip", if (currentClean.deClipEnabled) "ON" else "OFF", if (deClip) "ON" else "OFF"),
                diffRow("De-Click", if (currentClean.clickRepairEnabled) "ON" else "OFF", if (clickEn) "ON" else "OFF"),
                diffRow("Noise Gate", if (currentClean.noiseGateEnabled) "ON" else "OFF", if (gateEn) "ON" else "OFF"),
                diffRow("Anti-Prominence", if (currentClean.spectralProminenceEnabled) "ON" else "OFF", if (promEn) "ON" else "OFF"),
                diffRow("Force Prom.", "${(currentClean.spectralProminenceStrength * 100).toInt()}%", "${(promStr * 100).toInt()}%"),
                diffRow("Seuil Prom.", "+${f1(currentClean.spectralProminenceThresholdDb)} dB", "+${f1(promThr)} dB")
            )
        }
        ModuleType.EXPORT.id -> {
            val fmtName = j.optString("format", currentExport.format.name)
            val fmt = ExportFormat.entries.firstOrNull { it.name == fmtName } ?: currentExport.format
            val sr = j.optInt("sampleRate", currentExport.sampleRate)
            val ch = j.optInt("channels", currentExport.channels)
            listOf(
                diffRow("Format", currentExport.format.label, fmt.label),
                diffRow("Fréquence", "${currentExport.sampleRate} Hz", "$sr Hz"),
                diffRow("Canaux", if (currentExport.channels == 1) "Mono" else "Stéréo", if (ch == 1) "Mono" else "Stéréo")
            )
        }
        else -> emptyList()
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
    currentMasterParams: MasterParams = MasterParams(),
    currentCleanParams: CleanParams = CleanParams(),
    currentExportParams: ExportParams = ExportParams(),
    onDuplicatePreset: (PresetEntity) -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("My Studio Master") }
    var search by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Tout") }
    var previewPresetId by remember { mutableStateOf<Long?>(null) }

    val filters = remember { listOf("Tout", "Master", "Cleaning", "Export", "Perso") }

    val filteredPresets = remember(presets, search, selectedFilter) {
        val q = search.trim().lowercase(Locale.ROOT)
        presets.filter { p ->
            val catOk = when (selectedFilter) {
                "Master" -> p.moduleId == ModuleType.MASTER.id
                "Cleaning" -> p.moduleId == ModuleType.CLEANING.id
                "Export" -> p.moduleId == ModuleType.EXPORT.id
                "Perso" -> !p.isBuiltIn
                else -> true
            }
            val qOk = q.isEmpty() ||
                p.name.lowercase(Locale.ROOT).contains(q) ||
                p.description.lowercase(Locale.ROOT).contains(q) ||
                p.moduleId.lowercase(Locale.ROOT).contains(q)
            catOk && qOk
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportUri(uri)
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) onExportUri(uri)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "11 · Presets",
            subtitle = "${presets.size} PROFILS STUDIO · APERÇU A/B & JSON",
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
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("Import")
                    }
                    OutlinedButton(
                        onClick = { exporter.launch("uao_presets.json") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("Export")
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (search.isNotEmpty()) {
                            IconButton(
                                onClick = { search = "" },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    label = { Text("Filtrer les presets (LUFS, voix, FLAC, 50 Hz…)") },
                    modifier = Modifier.fillMaxWidth().testTag("preset_search_field")
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filters) { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = { Text(filter, maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("preset_filter_${filter.lowercase(Locale.ROOT)}")
                        )
                    }
                }
            }
            if (filteredPresets.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.Tune,
                        title = "Aucun preset correspondant",
                        subtitle = "Modifiez votre recherche ou changez de catégorie pour afficher la banque studio."
                    )
                }
            } else {
                items(filteredPresets, key = { it.id }) { p ->
                    val isPreviewOpen = previewPresetId == p.id
                    val diffs = remember(p.id, p.parametersJson, currentMasterParams, currentCleanParams, currentExportParams, isPreviewOpen) {
                        if (isPreviewOpen) computePresetParamDiffs(p, currentMasterParams, currentCleanParams, currentExportParams) else emptyList()
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (isPreviewOpen) 1.5.dp else 1.dp,
                                color = if (isPreviewOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .testTag("preset_card_${p.id}")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(p.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${p.moduleId.uppercase()} · ${if (p.isBuiltIn) "Studio intégré" else "Perso"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (p.description.isNotBlank()) {
                                        Text(
                                            p.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { previewPresetId = if (isPreviewOpen) null else p.id },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("preset_ab_toggle_${p.id}")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isPreviewOpen) "Masquer A/B" else "Aperçu A/B", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onDuplicatePreset(p) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("preset_duplicate_${p.id}")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Dupliquer", maxLines = 1)
                                }
                                Spacer(Modifier.weight(1f))
                                if (!p.isBuiltIn) {
                                    IconButton(
                                        onClick = { onDeletePreset(p.id) },
                                        modifier = Modifier.size(48.dp).testTag("preset_delete_${p.id}")
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete preset")
                                    }
                                }
                                Button(
                                    onClick = { onApplyPreset(p) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("preset_apply_${p.id}")
                                ) {
                                    Text("Appliquer")
                                }
                            }

                            if (isPreviewOpen && diffs.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth().testTag("preset_ab_panel_${p.id}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            "Aperçu A/B · Actuel → Preset",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        diffs.forEach { d ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    d.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.weight(0.36f)
                                                )
                                                Text(
                                                    d.currentValue,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.weight(0.30f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    "→ ${d.presetValue}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontWeight = if (d.changed) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (d.changed) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.weight(0.34f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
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
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.MASTER to "Master V9",
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.EXPORT to "Export",
                        ModuleType.BATCH to "Batch",
                        ModuleType.QUICK_ACTIONS to "Actions rapides"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Enregistrer le preset master actuel") },
            text = {
                OutlinedTextField(newName, { newName = it }, label = { Text("Nom du preset") }, singleLine = true)
            },
            confirmButton = {
                Button(
                    onClick = { onSaveCurrentMasterPreset(newName.trim()); showCreate = false },
                    enabled = newName.trim().isNotEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Enregistrer") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreate = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Annuler") }
            }
        )
    }
}

enum class ReportFilterCategory(val label: String) {
    ALL("Tout"),
    SUCCESS("Succès"),
    ERROR("Erreurs"),
    DSP("Audio DSP"),
    DELIVERY("Export & Batch")
}

data class ReportMetricsDelta(
    val lufsBefore: Double?,
    val lufsAfter: Double?,
    val peakBefore: Double?,
    val peakAfter: Double?,
    val clipBefore: Long?,
    val clipAfter: Long?
)

fun extractReportMetricsDelta(report: OperationReportEntity): ReportMetricsDelta? {
    val b = report.metricsBeforeJson.takeIf { it.isNotBlank() }?.let {
        runCatching { org.json.JSONObject(it) }.getOrNull()
    }
    val a = report.metricsAfterJson.takeIf { it.isNotBlank() }?.let {
        runCatching { org.json.JSONObject(it) }.getOrNull()
    }
    if (b == null && a == null) return null
    fun optD(obj: org.json.JSONObject?, key: String): Double? =
        if (obj != null && obj.has(key) && !obj.isNull(key)) obj.optDouble(key) else null
    fun optL(obj: org.json.JSONObject?, key: String): Long? =
        if (obj != null && obj.has(key) && !obj.isNull(key)) obj.optLong(key) else null

    val lufsB = optD(b, "lufs_integrated")
    val lufsA = optD(a, "lufs_integrated")
    val peakB = optD(b, "true_peak_dbtp")
    val peakA = optD(a, "true_peak_dbtp")
    val clipB = optL(b, "clipping_samples")
    val clipA = optL(a, "clipping_samples")
    if (lufsB == null && lufsA == null && peakB == null && peakA == null && clipB == null && clipA == null) {
        return null
    }
    return ReportMetricsDelta(lufsB, lufsA, peakB, peakA, clipB, clipA)
}

fun filterOperationReports(
    reports: List<OperationReportEntity>,
    query: String,
    category: ReportFilterCategory
): List<OperationReportEntity> {
    val q = query.trim().lowercase(Locale.ROOT)
    return reports.filter { r ->
        val catOk = when (category) {
            ReportFilterCategory.ALL -> true
            ReportFilterCategory.SUCCESS -> r.status.equals("SUCCESS", ignoreCase = true)
            ReportFilterCategory.ERROR -> !r.status.equals("SUCCESS", ignoreCase = true)
            ReportFilterCategory.DSP -> r.moduleId.lowercase(Locale.ROOT) in setOf(
                ModuleType.ANALYZE.id,
                ModuleType.CLEANING.id,
                ModuleType.MASTER.id,
                ModuleType.ENHANCE.id,
                ModuleType.COMPARE.id,
                ModuleType.VOCAL_STUDIO.id
            )
            ReportFilterCategory.DELIVERY -> r.moduleId.lowercase(Locale.ROOT) in setOf(
                ModuleType.EXPORT.id,
                ModuleType.BATCH.id,
                ModuleType.METADATA.id,
                ModuleType.WATERMARK.id,
                ModuleType.FINGERPRINT.id
            )
        }
        val qOk = q.isEmpty() ||
            r.moduleTitle.lowercase(Locale.ROOT).contains(q) ||
            r.moduleId.lowercase(Locale.ROOT).contains(q) ||
            r.inputName.lowercase(Locale.ROOT).contains(q) ||
            r.outputName.lowercase(Locale.ROOT).contains(q) ||
            r.summary.lowercase(Locale.ROOT).contains(q) ||
            r.status.lowercase(Locale.ROOT).contains(q)
        catOk && qOk
    }
}

fun redactSensitiveTokens(text: String): String {
    if (text.isEmpty()) return text
    return text
        .replace(Regex("""Bearer\s+[A-Za-z0-9\-._~+/]+=*""", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
        .replace(Regex("""\b(sk|rk|pk)-[A-Za-z0-9_-]{12,}\b"""), "[REDACTED_KEY]")
        .replace(Regex("""\bAIza[0-9A-Za-z_-]{16,}\b"""), "[REDACTED_API_KEY]")
        .replace(
            Regex("""(?i)("(?:api[_-]?key|secret|token|password|authorization)"\s*:\s*)"[^"]{6,}""""),
            """$1"[REDACTED]""""
        )
        .replace(
            Regex("""(?i)(api[_-]?key|secret|token|password|authorization)\s*[:=]\s*["']?[A-Za-z0-9\-._~+/=]{8,}["']?"""),
            "$1=[REDACTED]"
        )
}

fun buildSessionReportsSummaryText(reports: List<OperationReportEntity>): String = buildString {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    appendLine("============================================================")
    appendLine("UAO SYSTEM — HISTORIQUE DE SESSION (${reports.size} OPÉRATIONS)")
    appendLine("MFTH Studio — Export local vérifié (zéro clé API incluse)")
    appendLine("============================================================")
    reports.forEach { r ->
        appendLine()
        appendLine("[${fmt.format(Date(r.timestamp))}] ${r.moduleTitle} (${r.status})")
        appendLine("Entrée : ${r.inputName}${if (r.outputName.isNotBlank()) " -> Sortie : ${r.outputName}" else ""}")
        appendLine("Résumé : ${redactSensitiveTokens(r.summary)}")
        extractReportMetricsDelta(r)?.let { d ->
            val lufsPart = if (d.lufsBefore != null || d.lufsAfter != null) {
                "LUFS ${d.lufsBefore?.let { "%.1f".format(Locale.US, it) } ?: "?"} -> ${d.lufsAfter?.let { "%.1f".format(Locale.US, it) } ?: "?"}"
            } else null
            val tpPart = if (d.peakBefore != null || d.peakAfter != null) {
                "TP ${d.peakBefore?.let { "%.1f".format(Locale.US, it) } ?: "?"} -> ${d.peakAfter?.let { "%.1f".format(Locale.US, it) } ?: "?"} dBTP"
            } else null
            listOfNotNull(lufsPart, tpPart).takeIf { it.isNotEmpty() }?.let {
                appendLine("Delta : ${it.joinToString(" · ")}")
            }
        }
        if (r.errorMessage.isNotBlank()) {
            appendLine("Erreur : ${redactSensitiveTokens(r.errorMessage)}")
        }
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
    onOpenAutopilot: () -> Unit = {},
    onPlayOutput: (String, String) -> Unit = { _, _ -> },
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    var viewedReport by remember { mutableStateOf<OperationReportEntity?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ReportFilterCategory.ALL) }
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
    val filteredReports = remember(reports, searchQuery, selectedFilter) {
        filterOperationReports(reports, searchQuery, selectedFilter)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "12 · Reports & History",
            subtitle = "${reports.size} ENREGISTREMENT(S) JSON LOCAUX · UAO-DATA/REPORTS/"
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
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    label = { Text("Filtrer l'historique (piste, module, statut, LUFS…)") },
                    modifier = Modifier.fillMaxWidth().testTag("reports_search_field")
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ReportFilterCategory.entries, key = { it.name }) { cat ->
                        FilterChip(
                            selected = selectedFilter == cat,
                            onClick = { selectedFilter = cat },
                            label = { Text(cat.label, maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("reports_filter_${cat.name.lowercase(Locale.ROOT)}")
                        )
                    }
                }
            }
            if (filteredReports.isNotEmpty()) {
                item {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val summaryTxt = buildSessionReportsSummaryText(filteredReports)
                                val file = storage.writeTextReportFile("uao_session_history", summaryTxt)
                                val intent = storage.buildShareIntent(file, "text/plain")
                                context.startActivity(Intent.createChooser(intent, "Exporter l'historique TXT"))
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("reports_export_session_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Exporter résumé session TXT (${filteredReports.size})")
                    }
                }
            }
            if (filteredReports.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.History,
                        title = if (reports.isEmpty()) "Aucun rapport d'opération" else "Aucun rapport correspondant",
                        subtitle = if (reports.isEmpty()) {
                            "Chaque analyse, nettoyage, mastering, comparaison, empreinte, watermark, export et lot écrit un rapport JSON local vérifiable ici."
                        } else {
                            "Modifiez la recherche ou le filtre pour afficher vos rapports enregistrés."
                        }
                    )
                }
            } else {
                items(filteredReports, key = { it.id }) { r ->
                    val delta = remember(r.id, r.metricsBeforeJson, r.metricsAfterJson) {
                        extractReportMetricsDelta(r)
                    }
                    val hasOutputFile = remember(r.outputPath) {
                        r.outputPath.isNotBlank() && File(r.outputPath).exists()
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .clickable { viewedReport = r }
                            .testTag("report_card_${r.id}")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(r.moduleTitle, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                Text(r.status, style = MaterialTheme.typography.labelSmall, color = if (r.status == "SUCCESS") NominalGreen else MaterialTheme.colorScheme.error)
                            }
                            Text("${r.inputName}${if (r.outputName.isNotBlank()) " → ${r.outputName}" else ""}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (delta != null) {
                                val parts = buildList {
                                    if (delta.lufsBefore != null || delta.lufsAfter != null) {
                                        add("LUFS ${delta.lufsBefore?.let { "%.1f".format(Locale.US, it) } ?: "—"} → ${delta.lufsAfter?.let { "%.1f".format(Locale.US, it) } ?: "—"}")
                                    }
                                    if (delta.peakBefore != null || delta.peakAfter != null) {
                                        add("TP ${delta.peakBefore?.let { "%.1f".format(Locale.US, it) } ?: "—"} → ${delta.peakAfter?.let { "%.1f".format(Locale.US, it) } ?: "—"} dBTP")
                                    }
                                    if (delta.clipBefore != null || delta.clipAfter != null) {
                                        add("Clip ${delta.clipBefore ?: "—"} → ${delta.clipAfter ?: "—"}")
                                    }
                                }
                                if (parts.isNotEmpty()) {
                                    Text(
                                        text = parts.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = NominalGreen
                                    )
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(fmt.format(Date(r.timestamp)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (hasOutputFile) {
                                        IconButton(
                                            onClick = { onPlayOutput(r.outputPath, r.outputName.ifBlank { r.inputName }) },
                                            modifier = Modifier.size(48.dp).testTag("report_play_${r.id}")
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Écouter la sortie ${r.outputName}", tint = NominalGreen)
                                        }
                                    }
                                    TextButton(
                                        onClick = { viewedReport = r },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("report_json_${r.id}")
                                    ) { Text("JSON") }
                                    IconButton(
                                        onClick = { onDeleteReport(r.id) },
                                        modifier = Modifier.size(48.dp).testTag("report_delete_${r.id}")
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Supprimer ce rapport", modifier = Modifier.size(18.dp))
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
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.ANALYZE to "Analyze",
                        ModuleType.COMPARE to "Compare A/B",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.EXPORT to "Export",
                        ModuleType.QUICK_ACTIONS to "Actions rapides"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
            }
        }
    }

    viewedReport?.let { r ->
        val safeJsonPreview = remember(r.id, r.fullReportJson) {
            redactSensitiveTokens(r.fullReportJson)
        }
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
                    Text(safeJsonPreview, fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val txt = redactSensitiveTokens(
                                    com.example.core.reports.UaoTxtReportBuilder.formatOperationReport(r)
                                )
                                val file = storage.writeTextReportFile("uao_${r.moduleId}", txt)
                                val intent = storage.buildShareIntent(file, "text/plain")
                                context.startActivity(Intent.createChooser(intent, "Share TXT Report"))
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("TXT") }
                    Button(
                        onClick = {
                            runCatching {
                                val rawJson = File(r.reportFilePath).takeIf { r.reportFilePath.isNotBlank() && it.exists() }
                                    ?.readText(Charsets.UTF_8)
                                    ?: r.fullReportJson
                                val safeJson = redactSensitiveTokens(rawJson)
                                val safeFile = storage.createTempFile("uao_${r.moduleId}_safe", "json").apply {
                                    writeText(safeJson, Charsets.UTF_8)
                                }
                                val intent = storage.buildShareIntent(safeFile, "application/json")
                                context.startActivity(Intent.createChooser(intent, "Share JSON Report"))
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("JSON") }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewedReport = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Fermer") }
            }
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
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .padding(horizontal = 16.dp),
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
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("exp_mode_${m.name.lowercase()}")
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
                        OutlinedButton(onClick = onClearTemp, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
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
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_ai_vault_button")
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
