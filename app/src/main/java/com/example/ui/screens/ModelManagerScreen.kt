package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.*
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun ModelManagerScreen(
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf<ModelCategory?>(null) }
    val profile by ModelOrchestrator.profile.collectAsState()
    val modelStates by ModelOrchestrator.states.collectAsState()
    val activeEngineId by ModelOrchestrator.activeEngineId.collectAsState()
    var verifiedHashInfo by remember { mutableStateOf<String?>(null) }
    var cancelTokens by remember { mutableStateOf<Map<String, AtomicBoolean>>(emptyMap()) }

    val memSnapshot = remember { ModelOrchestrator.readDeviceMemory(context) }
    val diskFreeMb = remember { ModelOrchestrator.availableDiskMb(storage.modelsDir) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ModelOrchestrator.ensureBundledAssetsInstalled(context, storage.modelsDir, storage.tempDir)
        }
    }

    val hashPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val info = withContext(Dispatchers.IO) {
                    val tmp = storage.createTempFile("model_chk", "bin")
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            tmp.outputStream().use { input.copyTo(it) }
                        }
                        val sha = PathSecurity.sha256(tmp)
                        val mib = tmp.length() / (1024.0 * 1024.0)
                        val devProfile = com.example.core.runtime.HardwareAdaptationEngine.detect(context, storage.modelsDir)
                        buildString {
                            append("File size: ${"%.2f".format(mib)} MiB (no arbitrary size cap)\n")
                            append("Device Free RAM: ${devProfile.availableRamMb} MB / ${devProfile.totalRamMb} MB (${devProfile.ramTier.label})\n")
                            append("SHA-256: $sha")
                        }
                    } catch (e: Exception) {
                        "Verification failed: ${e.message ?: "Error"}"
                    } finally {
                        if (tmp.exists()) tmp.delete()
                    }
                }
                verifiedHashInfo = info
            }
        }
    }


    var activeTab by remember { mutableIntStateOf(0) } // 0 = Models, 1 = Embedded Components
    var componentReports by remember { mutableStateOf<List<com.example.core.runtime.EmbeddedComponentReport>>(emptyList()) }
    var diagRunning by remember { mutableStateOf(false) }
    var maxMemoryMb by remember { mutableIntStateOf(ModelOrchestrator.getMaxMemoryLimitMb(context)) }
    var pauseTokens by remember { mutableStateOf<Map<String, AtomicBoolean>>(emptyMap()) }
    var showAddCustomModel by remember { mutableStateOf(false) }
    var modelListTick by remember { mutableIntStateOf(0) }

    val allCustomAndOfficial = remember(modelListTick, selectedCategory) {
        val base = ModelCatalog.selectableEntries + ModelCatalog.loadCustomModels(context)
        base.filter { selectedCategory == null || it.category == selectedCategory }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = stringResource(R.string.model_manager_title),
            subtitle = "ADAPTIVE HARDWARE (2–32+ GB RAM) · ENGINE DIAGNOSTICS",
            onBack = onBack
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                label = { Text("Models (${allCustomAndOfficial.size})") },
                modifier = Modifier.weight(1f).testTag("model_tab_models")
            )
            FilterChip(
                selected = activeTab == 1,
                onClick = {
                    activeTab = 1
                    if (componentReports.isEmpty() && !diagRunning) {
                        diagRunning = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                com.example.core.runtime.EmbeddedComponentRegistry.runDiagnostics(context, storage.tempDir)
                            }
                            componentReports = res
                            diagRunning = false
                        }
                    }
                },
                label = { Text("Embedded Engines") },
                modifier = Modifier.weight(1f).testTag("model_tab_components")
            )
        }

        if (activeTab == 1) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Button(
                        onClick = {
                            diagRunning = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    com.example.core.runtime.EmbeddedComponentRegistry.runDiagnostics(context, storage.tempDir)
                                }
                                componentReports = res
                                diagRunning = false
                                onMessage("Diagnostic complete: ${res.count { it.selfTestPassed }}/${res.size} passed self-test")
                            }
                        },
                        enabled = !diagRunning,
                        modifier = Modifier.fillMaxWidth().testTag("run_component_diag_button")
                    ) {
                        Text(if (diagRunning) "Running real self-tests…" else "Run Real Runtime Diagnostics")
                    }
                }
                items(componentReports, key = { it.id }) { rep ->
                    val statusColor = when (rep.status) {
                        com.example.core.runtime.ComponentStatus.TESTED -> NominalGreen
                        com.example.core.runtime.ComponentStatus.IMPLEMENTED -> MaterialTheme.colorScheme.primary
                        com.example.core.runtime.ComponentStatus.PARTIAL -> PeakAmber
                        com.example.core.runtime.ComponentStatus.UNAVAILABLE -> PeakAmber
                        com.example.core.runtime.ComponentStatus.FAILED -> MaterialTheme.colorScheme.error
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(rep.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text(rep.status.label, style = MaterialTheme.typography.labelSmall, color = statusColor)
                            }
                            Text("v${rep.version} · ${rep.license} · ${rep.architectures}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "Bundled: ${if (rep.bundledInApk) "YES" else "NO"} · Installed: ${if (rep.installed) "YES" else "NO"} · Init: ${if (rep.initialized) "YES" else "NO"} · Self-test: ${if (rep.selfTestPassed) "PASS" else "NO"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (rep.selfTestPassed) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (rep.capabilities.isNotEmpty()) {
                                Text("Capabilities: ${rep.capabilities.joinToString(" · ")}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (rep.installNote.isNotBlank()) {
                                Text(rep.installNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            rep.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                                Text("Error: $err", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                val hwProfile = remember { com.example.core.runtime.HardwareAdaptationEngine.detect(context, storage.modelsDir) }
                val sliderMax = hwProfile.totalRamMb.coerceAtLeast(2048L).toFloat()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("ADAPTIVE HARDWARE POLICY (${hwProfile.ramTier.label})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(stringResource(R.string.model_limit_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "RAM: ${memSnapshot.availableRamMb} MB free / ${memSnapshot.totalRamMb} MB total · CPU: ${hwProfile.cpuCores} cores · ABI: ${hwProfile.primaryAbi} · Disk: $diskFreeMb MB" +
                                (activeEngineId?.let { " · Active: $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Dynamic Memory Budget: $maxMemoryMb MB (Recommended: ${hwProfile.recommendedMode.label})", style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = maxMemoryMb.toFloat().coerceIn(256f, sliderMax),
                            onValueChange = { maxMemoryMb = it.toInt() },
                            onValueChangeFinished = { ModelOrchestrator.setMaxMemoryLimitMb(context, maxMemoryMb) },
                            valueRange = 256f..sliderMax
                        )
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("OPERATING PROFILE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(OperatingProfile.entries) { p ->
                            FilterChip(
                                selected = profile == p,
                                onClick = { ModelOrchestrator.setProfile(p) },
                                label = { Text(p.label) }
                            )
                        }
                    }
                    Text(profile.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            label = { Text("All") }
                        )
                    }
                    items(ModelCategory.entries) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { hashPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f).testTag("verify_model_sha_button")
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Verify SHA-256")
                    }
                    OutlinedButton(
                        onClick = { showAddCustomModel = true },
                        modifier = Modifier.weight(1f).testTag("add_custom_model_button")
                    ) {
                        Text("+ Custom URL")
                    }
                    TextButton(
                        onClick = {
                            val removed = ModelOrchestrator.cleanupUnusedTempDownloads(storage.tempDir)
                            onMessage("Cleaned $removed temporary model download file(s)")
                        },
                        modifier = Modifier.testTag("cleanup_model_temp_button")
                    ) { Text("Clean") }
                }
            }
            verifiedHashInfo?.let { info ->
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().border(1.dp, NominalGreen, RoundedCornerShape(10.dp))
                    ) {
                        Text(info, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(12.dp))
                    }
                }
            }
            items(allCustomAndOfficial, key = { it.id }) { m ->
                val runtime = modelStates[m.id] ?: ModelRuntimeEntry(m.id)
                val isDownloading = runtime.state == ModelInstallState.DOWNLOADING
                val isPaused = runtime.state == ModelInstallState.PAUSED
                val isInstalled = runtime.state == ModelInstallState.INSTALLED || runtime.state == ModelInstallState.RUNNING
                val tint = when (m.compatibility) {
                    RamCompatibility.RECOMMENDED -> NominalGreen
                    RamCompatibility.CAUTION -> PeakAmber
                    RamCompatibility.DEFERRED -> MaterialTheme.colorScheme.error
                }
                val (ramOk, ramMsg) = remember(memSnapshot.availableRamMb, memSnapshot.totalRamMb, memSnapshot.lowMemory, m.id) {
                    ModelOrchestrator.canLoadModel(m, memSnapshot.availableRamMb, memSnapshot.lowMemory, memSnapshot.totalRamMb)
                }
                val hwProfile = remember(memSnapshot.availableRamMb, memSnapshot.totalRamMb, memSnapshot.lowMemory) {
                    com.example.core.runtime.HardwareAdaptationEngine.detect(context, storage.modelsDir)
                }
                val ramAssessment = remember(hwProfile, m.id, maxMemoryMb) {
                    com.example.core.runtime.HardwareAdaptationEngine.assessModel(m, hwProfile, allCustomAndOfficial, manualMaxRamMb = maxMemoryMb)
                }

                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(m.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(runtime.state.label, style = MaterialTheme.typography.labelSmall, color = if (isInstalled) NominalGreen else tint)
                        }
                        Text("${m.developer} · v${m.version} · ${m.runtimeName} · ${m.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "File: ~${m.sizeMb} MiB · Load RAM: ~${m.ramLoadEstimateMb} MB · Peak Inf. RAM: ~${m.ramInferenceEstimateMb} MB · ABIs: ${m.supportedAbis}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            buildString {
                                append(if (ramAssessment.canDownload) "Téléchargeable" else "Non téléchargeable")
                                append(" · ")
                                append(if (ramAssessment.isCompatible) "Compatible ABI" else "ABI incompatible")
                                append(" · ")
                                append(
                                    when {
                                        ramAssessment.isRecommended -> "Recommandé"
                                        ramAssessment.canLoadSafely -> "Exécutable (prudence)"
                                        else -> "Déconseillé maintenant"
                                    }
                                )
                                append(" · ")
                                append(if (m.expectedSha256.isNotBlank()) "SHA-256 officiel" else "SHA-256 non épinglé")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ramAssessment.isRecommended) NominalGreen else PeakAmber
                        )
                        if (m.ramInferenceEstimateMb > maxMemoryMb) {
                            Text("Warning: peak RAM exceeds configured budget ($maxMemoryMb MB).", style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                        }
                        if (!ramOk && ramMsg != null) {
                            Text(ramMsg, style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                        }
                        Text(m.tasks, style = MaterialTheme.typography.bodySmall)
                        runtime.message?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = if (runtime.state == ModelInstallState.FAILED) MaterialTheme.colorScheme.error else NominalGreen)
                        }
                        if (isDownloading || isPaused) {
                            LinearProgressIndicator(progress = { runtime.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            if (isDownloading) {
                                OutlinedButton(
                                    onClick = { pauseTokens[m.id]?.set(true) },
                                    modifier = Modifier.weight(1f).testTag("pause_${m.id}_button")
                                ) { Text("Pause") }
                                OutlinedButton(
                                    onClick = { cancelTokens[m.id]?.set(true) },
                                    modifier = Modifier.weight(1f).testTag("cancel_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_cancel))
                                }
                            } else if (m.bundledAssetName.isNotBlank() && !isInstalled) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val okFile = withContext(Dispatchers.IO) {
                                                ModelOrchestrator.ensureBundledModelInstalled(
                                                    context, m, storage.modelsDir, storage.tempDir
                                                ).also {
                                                    ModelOrchestrator.refreshInstalledStates(storage.modelsDir)
                                                }
                                            }
                                            onMessage(
                                                if (okFile != null) "${m.name} installed offline from APK & SHA-256 verified"
                                                else "Bundled asset extraction failed"
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("install_bundled_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Install Offline (APK)")
                                }
                            } else if (m.downloadUrl.isNotBlank() && !isInstalled) {
                                Button(
                                    onClick = {
                                        val token = AtomicBoolean(false)
                                        val pToken = AtomicBoolean(false)
                                        cancelTokens = cancelTokens + (m.id to token)
                                        pauseTokens = pauseTokens + (m.id to pToken)
                                        scope.launch {
                                            val outcome = ModelOrchestrator.downloadModel(
                                                spec = m,
                                                modelsDir = storage.modelsDir,
                                                tempDir = storage.tempDir,
                                                cancelFlag = token,
                                                pauseFlag = pToken
                                            )
                                            onMessage(
                                                if (outcome.success) {
                                                    if (m.expectedSha256.isNotBlank()) "${m.name} installed & official SHA-256 verified"
                                                    else "${m.name} installed (local SHA-256 computed; official hash not pinned)"
                                                } else outcome.error ?: "Download failed"
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("download_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isPaused) "Resume" else stringResource(R.string.model_download_button))
                                }
                                if (isPaused) {
                                    OutlinedButton(
                                        onClick = {
                                            cancelTokens[m.id]?.set(true)
                                            ModelOrchestrator.cleanupUnusedTempDownloads(storage.tempDir)
                                        },
                                        modifier = Modifier.testTag("cancel_paused_${m.id}_button")
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Cancel paused download", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (isInstalled) {
                                OutlinedButton(
                                    onClick = {
                                        val (_, msg) = ModelOrchestrator.testModelRuntime(m, storage.modelsDir)
                                        onMessage(msg)
                                    },
                                    modifier = Modifier.weight(1f).testTag("test_${m.id}_button")
                                ) { Text("Self-Test") }
                                OutlinedButton(
                                    onClick = {
                                        val deleted = ModelOrchestrator.deleteModel(m, storage.modelsDir)
                                        if (m.isCustom) {
                                            ModelCatalog.removeCustomModel(context, m.id)
                                            modelListTick++
                                        }
                                        onMessage(if (deleted) "${m.name} deleted" else "Could not delete ${m.name}")
                                    },
                                    modifier = Modifier.weight(1f).testTag("delete_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.model_delete_button))
                                }
                            }
                        }
                    }
                }
            }
            val deferredModels = ModelCatalog.entries.filter { !ModelCatalog.isSpecSelectable(it) }
            if (deferredModels.isNotEmpty()) {
                item {
                    Text(
                        "DEFERRED MODELS (NON-SELECTABLE · NO DOWNLOAD)",
                        style = MaterialTheme.typography.labelSmall,
                        color = PeakAmber
                    )
                }
                items(deferredModels, key = { "def_${it.id}" }) { dm ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(dm.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text("DEFERRED", style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                            }
                            Text(
                                "File: ~${dm.sizeMb} MiB · Load RAM: ~${dm.ramLoadEstimateMb} MB · Peak Inf. RAM: ~${dm.ramInferenceEstimateMb} MB · Rec. RAM: ${dm.recommendedRamMb} MB",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(dm.runtimeStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showAddCustomModel) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        var sha by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf(ModelCategory.AUDIO_ANALYSIS) }
        AlertDialog(
            onDismissRequest = { showAddCustomModel = false },
            title = { Text("Register Custom HTTPS Model") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Model Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("HTTPS Download URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sha, onValueChange = { sha = it }, label = { Text("Expected SHA-256 (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            dismissButton = { TextButton(onClick = { showAddCustomModel = false }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = {
                    val spec = LocalModelSpec(
                        id = "custom_${System.currentTimeMillis()}",
                        name = name.trim(),
                        developer = "Custom",
                        family = "User Model",
                        category = cat,
                        sizeMb = 16,
                        ramLoadEstimateMb = 64,
                        ramInferenceEstimateMb = 128,
                        tempStorageMb = 48,
                        quantization = "Custom",
                        license = "User",
                        sourceUrl = url.trim(),
                        downloadUrl = url.trim(),
                        expectedSha256 = sha.trim(),
                        fileName = "${PathSecurity.sanitizeBaseName(name)}.tflite",
                        compatibility = RamCompatibility.RECOMMENDED,
                        tasks = "User-registered model",
                        runtimeStatus = "Custom HTTPS model",
                        selectable = true,
                        isCustom = true
                    )
                    val (ok, err) = ModelCatalog.registerCustomModel(context, spec)
                    if (ok) {
                        modelListTick++
                        showAddCustomModel = false
                        onMessage("Registered custom model: ${spec.name}")
                    } else {
                        onMessage(err ?: "Invalid custom model")
                    }
                }) { Text("Save") }
            }
        )
    }
}
