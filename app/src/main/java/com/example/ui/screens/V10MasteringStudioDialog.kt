package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.audio.MediaDecoder
import com.example.core.dsp.AudioAnalyzer
import com.example.core.live.LiveAudioPlayer
import com.example.core.mastering.*
import com.example.core.models.AudioTrackItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * V10 Dedicated Workspace: AI MASTERING & PROCESSING.
 * Three clear modes: AI Mastering, Assisted Processing, Manual Processing.
 * Zero fake controls — every slider maps directly to a validated DSP node parameter.
 */
@Composable
fun V10MasteringStudioDialog(
    track: AudioTrackItem?,
    onPlayFile: (File, String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(V10Mode.AI_MASTERING) }
    var activeTab by remember { mutableIntStateOf(0) } // 0=AI Diag, 1=Chain & Presets, 2=Library, 3=Compare & QC
    var presets by remember { mutableStateOf(V10ModularDspChain.loadAllPresets(context)) }
    var selectedPreset by remember { mutableStateOf(presets.first()) }
    var chainHistory by remember { mutableStateOf(V10ChainHistory(selectedPreset.nodes)) }
    var chainNodes by remember { mutableStateOf(chainHistory.current) }
    var editingNode by remember { mutableStateOf<V10ChainNode?>(null) }

    var running by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Ready (non-destructive WAV copy)") }
    var latestPlan by remember { mutableStateOf<V10TreatmentPlan?>(null) }
    var latestResult by remember { mutableStateOf<V10ExecutionResult?>(null) }
    var presetNameInput by remember { mutableStateOf("") }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var exportJsonPreview by remember { mutableStateOf<String?>(null) }

    val liveCompatible = remember(chainNodes) { V10ModularDspChain.isChainLiveCompatible(chainNodes) }

    fun updateChain(next: List<V10ChainNode>) {
        chainHistory.push(next)
        chainNodes = chainHistory.current
        if (liveCompatible) {
            LiveAudioPlayer.updateParams(V10ModularDspChain.toLiveDspParams(chainNodes))
        }
    }

    fun diagnoseTrack() {
        val t = track ?: run { statusText = "Select an audio track in Library first."; return }
        running = true
        statusText = "Analyzing real signal measurements…"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val srcFile = File(t.filePath)
                    val tempWav = if (srcFile.extension.equals("wav", true)) srcFile else {
                        val out = File.createTempFile("v10_dec_", ".wav", context.cacheDir)
                        MediaDecoder.decodeToTempWav(srcFile, out)
                        out
                    }
                    try {
                        val analysis = AudioAnalyzer.analyzeWav(tempWav)
                        V10AiMasteringEngine.buildPlan(analysis, selectedPreset, mode)
                    } finally {
                        if (tempWav != srcFile && tempWav.exists()) tempWav.delete()
                    }
                }
            }
            running = false
            outcome.onSuccess { plan ->
                latestPlan = plan
                if (mode == V10Mode.AI_MASTERING && !plan.noTreatmentNeeded) {
                    updateChain(plan.decisions.map { it.node })
                }
                statusText = if (plan.noTreatmentNeeded) {
                    "No treatment needed — audio already meets target."
                } else {
                    "Plan ready: ${plan.decisions.size} node(s) proposed."
                }
            }.onFailure { err ->
                statusText = "Analysis error: ${err.message}"
            }
        }
    }

    fun renderChain(previewSeconds: Int? = null) {
        val t = track ?: run { statusText = "Select an audio track in Library first."; return }
        running = true
        statusText = if (previewSeconds != null) "Rendering ${previewSeconds}s fast preview…" else "Rendering full non-destructive master…"
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val srcFile = File(t.filePath)
                    val wavInput = if (srcFile.extension.equals("wav", true)) srcFile else {
                        val out = File.createTempFile("v10_in_", ".wav", context.cacheDir)
                        MediaDecoder.decodeToTempWav(srcFile, out)
                        out
                    }
                    try {
                        val before = AudioAnalyzer.analyzeWav(wavInput)
                        val plan = latestPlan ?: V10AiMasteringEngine.buildPlan(before, selectedPreset, mode)
                        val outDir = File(context.filesDir, "UAO-DATA/OUTPUT")
                        V10AiMasteringEngine.executePlan(
                            inputWav = wavInput,
                            outputDir = outDir,
                            plan = plan,
                            tempDir = context.cacheDir,
                            overrideNodes = chainNodes,
                            maxSecondsPreview = previewSeconds
                        )
                    } finally {
                        if (wavInput != srcFile && wavInput.exists()) wavInput.delete()
                    }
                }
            }
            running = false
            outcome.onSuccess { res ->
                latestResult = res
                activeTab = 3
                statusText = res.qcVerdict?.let { "Done · QC ${it.overallStatus.label}" } ?: "Done (original preserved)"
            }.onFailure { err ->
                statusText = "Render failed: ${err.message}"
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth().testTag("v10_mastering_studio_dialog"),
        title = {
            Column {
                Text("AI Mastering & Processing", style = MaterialTheme.typography.titleMedium)
                Text(
                    (track?.displayName ?: "No track selected") + " · " +
                        if (liveCompatible) "LIVE DSP Ready" else "Offline Block Render",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (liveCompatible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 3 Operating Modes
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(V10Mode.entries) { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.label) },
                            modifier = Modifier.testTag("v10_mode_${m.name.lowercase()}")
                        )
                    }
                }
                // 4 Workspace Tabs
                val tabLabels = listOf("AI Diag", "Chain", "Library", "Compare/QC")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tabLabels.forEachIndexed { idx, label ->
                        FilterChip(
                            selected = activeTab == idx,
                            onClick = { activeTab = idx },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f).testTag("v10_tab_$idx")
                        )
                    }
                }

                if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(statusText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                when (activeTab) {
                    // TAB 0: AI DIAGNOSIS & PLAN
                    0 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { diagnoseTrack() },
                                enabled = !running && track != null,
                                modifier = Modifier.weight(1f).testTag("v10_diagnose_button")
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Diagnose", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = { renderChain(previewSeconds = 8) },
                                enabled = !running && track != null && chainNodes.isNotEmpty(),
                                modifier = Modifier.weight(1f).testTag("v10_preview_render_button")
                            ) {
                                Text("Preview 8s", maxLines = 1)
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val plan = latestPlan
                            if (plan == null) {
                                item {
                                    Text(
                                        mode.subtitle + "\nTarget Profile: ${selectedPreset.name} (${selectedPreset.targetLufs} LUFS / ${selectedPreset.targetTruePeakDbtp} dBTP).",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            } else if (plan.noTreatmentNeeded) {
                                item {
                                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("No Treatment Needed", style = MaterialTheme.typography.titleSmall)
                                            Text(plan.noTreatmentReason, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            } else {
                                itemsIndexed(plan.decisions) { idx, d ->
                                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (mode == V10Mode.ASSISTED) {
                                                Checkbox(
                                                    checked = d.acceptedByUser,
                                                    onCheckedChange = { chk ->
                                                        val updated = plan.decisions.toMutableList()
                                                        updated[idx] = d.copy(acceptedByUser = chk)
                                                        latestPlan = plan.copy(decisions = updated)
                                                        updateChain(updated.filter { it.acceptedByUser }.map { it.node })
                                                    }
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${d.issueCode} -> ${d.node.effectId}", style = MaterialTheme.typography.labelLarge)
                                                Text(d.evidence, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                Text(d.reason, style = MaterialTheme.typography.bodySmall)
                                                Text("Risk: ${d.risks} · Conf ${d.confidencePercent}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // TAB 1: CHAIN & PRESETS
                    1 -> {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(presets, key = { it.id }) { p ->
                                FilterChip(
                                    selected = selectedPreset.id == p.id,
                                    onClick = {
                                        selectedPreset = p
                                        updateChain(p.nodes)
                                    },
                                    label = { Text(p.name, maxLines = 1) },
                                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                                        stateDescription = if (selectedPreset.id == p.id) "Sélectionné" else "Non sélectionné"
                                    }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                            IconButton(
                                onClick = { chainNodes = chainHistory.undo() },
                                enabled = chainHistory.canUndo(),
                                modifier = Modifier.testTag("v10_undo_button")
                            ) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo chain edit") }
                            IconButton(
                                onClick = { chainNodes = chainHistory.redo() },
                                enabled = chainHistory.canRedo(),
                                modifier = Modifier.testTag("v10_redo_button")
                            ) { Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo chain edit") }
                            TextButton(onClick = { showSavePresetDialog = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save") }
                            TextButton(onClick = {
                                exportJsonPreview = V10ModularDspChain.exportPresetJson(
                                    selectedPreset.copy(nodes = chainNodes)
                                )
                            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("JSON") }
                        }
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 240.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(chainNodes, key = { _, n -> n.nodeId }) { idx, node ->
                                val spec = V10ProcessingCatalog.specById(node.effectId)
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { editingNode = node }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = node.enabled && !node.bypassed,
                                            onCheckedChange = { chk ->
                                                val m = chainNodes.toMutableList()
                                                m[idx] = node.copy(enabled = chk, bypassed = !chk)
                                                updateChain(m)
                                            }
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(spec?.name ?: node.effectId, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${if (spec?.supportsLivePreview == true) "LIVE" else "OFFLINE"} · Wet ${(node.dryWet * 100).toInt()}%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = {
                                            if (idx > 0) {
                                                val m = chainNodes.toMutableList()
                                                val tmp = m[idx - 1]; m[idx - 1] = m[idx]; m[idx] = tmp
                                                updateChain(m)
                                            }
                                        }) { Icon(Icons.Default.ArrowUpward, contentDescription = "Move node up", modifier = Modifier.size(18.dp)) }
                                        IconButton(onClick = {
                                            if (idx < chainNodes.lastIndex) {
                                                val m = chainNodes.toMutableList()
                                                val tmp = m[idx + 1]; m[idx + 1] = m[idx]; m[idx] = tmp
                                                updateChain(m)
                                            }
                                        }) { Icon(Icons.Default.ArrowDownward, contentDescription = "Move node down", modifier = Modifier.size(18.dp)) }
                                        IconButton(onClick = {
                                            val m = chainNodes.toMutableList(); m.removeAt(idx); updateChain(m)
                                        }) { Icon(Icons.Default.Close, contentDescription = "Remove node", modifier = Modifier.size(18.dp)) }
                                    }
                                }
                            }
                        }
                    }

                    // TAB 2: FULL PROCESSING LIBRARY
                    2 -> {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(V10ProcessingCatalog.allEffects, key = { it.id }) { spec ->
                                val canAdd = spec.status == EngineSupportStatus.IMPLEMENTED || spec.status == EngineSupportStatus.PARTIAL
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${spec.name} [${spec.status.label}]", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                            Text("${spec.category.label} · ${spec.backingEngine}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            Text(spec.description + if (spec.note.isNotBlank()) " (${spec.note})" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (canAdd) {
                                            IconButton(onClick = {
                                                V10ProcessingCatalog.createDefaultNode(spec.id)?.let { n ->
                                                    updateChain(chainNodes + n)
                                                    statusText = "Added ${spec.name} to chain."
                                                }
                                            }) {
                                                Icon(Icons.Default.AddCircleOutline, contentDescription = "Add effect to chain")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // TAB 3: COMPARE & OBJECTIVE QC
                    3 -> {
                        val res = latestResult
                        if (res == null) {
                            Text(
                                "Run Preview 8s or Render Master to generate before/after metrics and an independent QC verdict.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.heightIn(max = 260.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                res.qcVerdict?.let { qc ->
                                    item {
                                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Text("QC Verdict: ${qc.overallStatus.label}", style = MaterialTheme.typography.titleSmall)
                                                Text(qc.summary, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                                items(res.explanationLines) { line ->
                                    Text("• $line", style = MaterialTheme.typography.labelSmall)
                                }
                                res.outputFile?.let { out ->
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                            OutlinedButton(onClick = { onPlayFile(res.sourceFile, "Original") }, modifier = Modifier.weight(1f)) { Text("Play Orig") }
                                            Button(onClick = { onPlayFile(out, "Processed") }, modifier = Modifier.weight(1f)) { Text("Play Out") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { renderChain(previewSeconds = null) },
                enabled = !running && track != null && chainNodes.isNotEmpty(),
                modifier = Modifier.testTag("v10_render_master_button")
            ) {
                Text("Générer le master")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Fermer") }
        }
    )

    // Individual Effect Editor (ONLY exposes parameters backed by real DSP code!)
    editingNode?.let { node ->
        val spec = V10ProcessingCatalog.specById(node.effectId)
        if (spec != null) {
            var draft by remember(node.nodeId) { mutableStateOf(node) }
            AlertDialog(
                onDismissRequest = { editingNode = null },
                title = { Text(spec.name) },
                text = {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Text("Moteur : ${spec.backingEngine}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            if (spec.supportsMidSide) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ChannelProcessMode.entries.forEach { cm ->
                                        FilterChip(
                                            selected = draft.channelMode == cm,
                                            onClick = { draft = draft.copy(channelMode = cm) },
                                            label = { Text(cm.label) }
                                        )
                                    }
                                }
                            }
                            Text("Dry / Wet: ${(draft.dryWet * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = draft.dryWet.toFloat(),
                                onValueChange = { draft = draft.copy(dryWet = it.toDouble()) },
                                valueRange = 0f..1f
                            )
                        }
                        items(spec.params, key = { it.key }) { pSpec ->
                            val curVal = (draft.params[pSpec.key] ?: pSpec.defaultValue).coerceIn(pSpec.min, pSpec.max)
                            Column {
                                Text("${pSpec.label}: ${"%.2f".format(curVal)} ${pSpec.unit}", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = curVal.toFloat(),
                                    onValueChange = { v ->
                                        val m = draft.params.toMutableMap()
                                        m[pSpec.key] = v.toDouble()
                                        draft = draft.copy(params = m)
                                    },
                                    valueRange = pSpec.min.toFloat()..pSpec.max.toFloat()
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val safe = V10ProcessingCatalog.validateAndClampNode(draft) ?: draft
                        updateChain(chainNodes.map { if (it.nodeId == safe.nodeId) safe else it })
                        editingNode = null
                    }) { Text("Appliquer") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        val defaults = spec.params.associate { it.key to it.defaultValue }
                        draft = draft.copy(dryWet = 1.0, params = defaults)
                    }) { Text("Réinitialiser") }
                }
            )
        }
    }

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text("Enregistrer le preset de chaîne") },
            text = {
                OutlinedTextField(
                    value = presetNameInput,
                    onValueChange = { presetNameInput = it },
                    label = { Text("Nom du preset") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = presetNameInput.trim().ifBlank { "Chaîne perso" }
                    val np = V10ProcessingPreset(
                        id = "user_${System.currentTimeMillis()}",
                        name = name,
                        description = "Chaîne utilisateur (${chainNodes.size} modules)",
                        targetLufs = selectedPreset.targetLufs,
                        targetTruePeakDbtp = selectedPreset.targetTruePeakDbtp,
                        isBuiltIn = false,
                        origin = "user",
                        nodes = chainNodes
                    )
                    V10ModularDspChain.saveUserPreset(context, np)
                    presets = V10ModularDspChain.loadAllPresets(context)
                    selectedPreset = np
                    presetNameInput = ""
                    showSavePresetDialog = false
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { showSavePresetDialog = false }) { Text("Annuler") } }
        )
    }

    exportJsonPreview?.let { json ->
        AlertDialog(
            onDismissRequest = { exportJsonPreview = null },
            title = { Text("Preset JSON (sans secret)") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    item { Text(json, style = MaterialTheme.typography.labelSmall) }
                }
            },
            confirmButton = { TextButton(onClick = { exportJsonPreview = null }) { Text("Fermer") } }
        )
    }
}
