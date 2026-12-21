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
                        val llmOk = ModelCatalog.isLlmSizeAllowed(tmp.length())
                        buildString {
                            append("File size: ${"%.2f".format(mib)} MiB\n")
                            append("LLM < ${ModelCatalog.MAX_LLM_MIB} MiB check: ${if (llmOk) "PASS" else "REJECTED (too large)"}\n")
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

    val models = remember(selectedCategory) { ModelCatalog.filterByCategory(selectedCategory) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = stringResource(R.string.model_manager_title),
            subtitle = "STRICT < 900 MiB LLM CAP · ON-DEMAND SHA-256 MODELS",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("4 GB RAM & STRICT SIZE POLICY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(stringResource(R.string.model_limit_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "Device RAM: ${memSnapshot.availableRamMb} MB free / ${memSnapshot.totalRamMb} MB total · Storage free: $diskFreeMb MB" +
                                (activeEngineId?.let { " · Active: $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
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
                            label = { Text("All (${ModelCatalog.selectableEntries.size})") }
                        )
                    }
                    items(ModelCategory.entries.filter { it != ModelCategory.STEM }) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
            }
            item {
                OutlinedButton(
                    onClick = { hashPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth().testTag("verify_model_sha_button")
                ) {
                    Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Verify Local Model File SHA-256 (SAF)")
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
            item {
                Text(
                    "Built-in DSP 4-Stem Separator (HPSS + Mid/Side + Band Masking) runs offline in Vocal & Sample Studio. Heavy neural Demucs & local LLMs stay deferred.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(models, key = { it.id }) { m ->
                val runtime = modelStates[m.id] ?: ModelRuntimeEntry(m.id)
                val isDownloading = runtime.state == ModelInstallState.DOWNLOADING
                val isInstalled = runtime.state == ModelInstallState.INSTALLED || runtime.state == ModelInstallState.RUNNING
                val tint = when (m.compatibility) {
                    RamCompatibility.RECOMMENDED -> NominalGreen
                    RamCompatibility.CAUTION -> PeakAmber
                    RamCompatibility.DEFERRED -> MaterialTheme.colorScheme.error
                }
                val (ramOk, ramMsg) = remember(memSnapshot.availableRamMb, memSnapshot.lowMemory, m.id) {
                    ModelOrchestrator.canLoadModel(m, memSnapshot.availableRamMb, memSnapshot.lowMemory)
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
                        Text("${m.developer} · ${m.quantization} · ${m.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "File: ~${m.sizeMb} MiB · Load RAM: ~${m.ramLoadEstimateMb} MB · Peak Inf. RAM: ~${m.ramInferenceEstimateMb} MB · Temp disk: ~${m.tempStorageMb} MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (!ramOk && ramMsg != null) {
                            Text(ramMsg, style = MaterialTheme.typography.labelSmall, color = PeakAmber)
                        }
                        Text(m.tasks, style = MaterialTheme.typography.bodySmall)
                        Text(m.runtimeStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (m.pinnedRevision.isNotBlank()) {
                            Text("Pinned rev: ${m.pinnedRevision.take(12)} · SHA-256: ${m.expectedSha256.take(12)}…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        runtime.message?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = if (runtime.state == ModelInstallState.FAILED) MaterialTheme.colorScheme.error else NominalGreen)
                        }
                        if (isDownloading) {
                            LinearProgressIndicator(progress = { runtime.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (isDownloading) {
                                OutlinedButton(
                                    onClick = { cancelTokens[m.id]?.set(true) },
                                    modifier = Modifier.weight(1f).testTag("cancel_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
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
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Install Offline (APK)")
                                }
                            } else if (m.downloadUrl.isNotBlank() && !isInstalled) {
                                Button(
                                    onClick = {
                                        val token = AtomicBoolean(false)
                                        cancelTokens = cancelTokens + (m.id to token)
                                        scope.launch {
                                            val outcome = ModelOrchestrator.downloadModel(
                                                spec = m,
                                                modelsDir = storage.modelsDir,
                                                tempDir = storage.tempDir,
                                                cancelFlag = token
                                            )
                                            onMessage(
                                                if (outcome.success) "${m.name} installed & SHA-256 verified"
                                                else outcome.error ?: "Download failed"
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("download_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.model_download_button))
                                }
                            }
                            if (isInstalled) {
                                OutlinedButton(
                                    onClick = {
                                        val deleted = ModelOrchestrator.deleteModel(m, storage.modelsDir)
                                        onMessage(if (deleted) "${m.name} deleted" else "Could not delete ${m.name}")
                                    },
                                    modifier = Modifier.weight(1f).testTag("delete_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.model_delete_button))
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "Note: Local LLMs (LiteRT-LM) and heavy neural Demucs remain excluded/deferred per device policy; Basic Pitch LiteRT is embedded offline.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                                "File: ~${dm.sizeMb} MiB (< 900 MiB) · Load RAM: ~${dm.ramLoadEstimateMb} MB · Peak Inf. RAM: ~${dm.ramInferenceEstimateMb} MB · Temp: ~${dm.tempStorageMb} MB",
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
}
