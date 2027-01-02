package com.example.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.*
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun ModelManagerScreen(
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    initialTab: Int = 0,
    onOpenAiCenter: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf<ModelCategory?>(null) }
    val profile by ModelOrchestrator.profile.collectAsState()
    val modelStates by ModelOrchestrator.states.collectAsState()
    val activeEngineId by ModelOrchestrator.activeEngineId.collectAsState()
    val activeLoadedModel by LocalLlmRuntimeEngine.activeModel.collectAsState()

    var verifiedHashInfo by remember { mutableStateOf<String?>(null) }
    var cancelTokens by remember { mutableStateOf<Map<String, AtomicBoolean>>(emptyMap()) }
    var pauseTokens by remember { mutableStateOf<Map<String, AtomicBoolean>>(emptyMap()) }
    var showAddCustomModel by remember { mutableStateOf(false) }
    var modelListTick by remember { mutableIntStateOf(0) }
    var importingLocalModel by remember { mutableStateOf(false) }
    var loadingModelId by remember { mutableStateOf<String?>(null) }
    var testingModelId by remember { mutableStateOf<String?>(null) }
    var lastSelfTestResult by remember { mutableStateOf<ModelSelfTestResult?>(null) }
    var compactOnlyFilter by remember { mutableStateOf(false) }
    var installedOnlyFilter by remember { mutableStateOf(false) }

    val memSnapshot = remember(modelListTick) { ModelOrchestrator.readDeviceMemory(context) }
    val diskFreeMb = remember(modelListTick) { ModelOrchestrator.availableDiskMb(storage.modelsDir) }
    val nativeProbe = remember { LocalLlmRuntimeEngine.probeNativeRuntime(context) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ModelOrchestrator.ensureBundledAssetsInstalled(context, storage.modelsDir, storage.tempDir)
            ModelCatalog.discoverOrphanedModelFiles(context, storage.modelsDir)
            val custom = ModelCatalog.loadCustomModels(context)
            ModelOrchestrator.refreshInstalledStates(storage.modelsDir, custom)
        }
        modelListTick++
    }

    // Real SAF Model Importer (.gguf, .litertlm, .tflite, .task, .onnx, .bin)
    val localModelImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importingLocalModel = true
            scope.launch {
                val displayName = withContext(Dispatchers.IO) {
                    var found: String? = null
                    runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (idx >= 0) found = c.getString(idx)
                            }
                        }
                    }
                    found ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported_model.gguf"
                }
                val res = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure<LocalModelSpec>(IllegalStateException("Impossible d'ouvrir le fichier sélectionné"))
                    stream.use { input ->
                        LocalLlmRuntimeEngine.importModelFromStream(
                            context = context,
                            inputStream = input,
                            originalFileName = displayName,
                            targetDir = storage.modelsDir
                        )
                    }
                }
                importingLocalModel = false
                res.onSuccess { spec ->
                    withContext(Dispatchers.IO) {
                        ModelCatalog.discoverOrphanedModelFiles(context, storage.modelsDir)
                        val custom = ModelCatalog.loadCustomModels(context)
                        ModelOrchestrator.refreshInstalledStates(storage.modelsDir, custom)
                    }
                    modelListTick++
                    onMessage("Modèle importé : ${spec.name} (${spec.sizeMb} MiB, SHA-256 vérifié)")
                }.onFailure { err ->
                    onMessage("Import modèle échoué : ${err.message ?: "Erreur"}")
                }
            }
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
                            append("Taille : ${"%.2f".format(mib)} MiB (aucun plafond arbitraire)\n")
                            append("RAM libre : ${devProfile.availableRamMb} Mo / ${devProfile.totalRamMb} Mo (${devProfile.ramTier.label})\n")
                            append("SHA-256 : $sha")
                        }
                    } catch (e: Exception) {
                        UaoErrorLogStore.log(context, "MODEL_MANAGER", "Vérification hash modèle échouée: ${e.message}", e)
                        "Vérification échouée : ${e.message ?: "Erreur"}"
                    } finally {
                        if (tmp.exists()) tmp.delete()
                    }
                }
                verifiedHashInfo = info
            }
        }
    }

    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab) } // 0 = Catalogue & Import, 1 = Centre LLM Config, 2 = Moteurs
    var componentReports by remember { mutableStateOf<List<com.example.core.runtime.EmbeddedComponentReport>>(emptyList()) }
    var diagRunning by remember { mutableStateOf(false) }
    var maxMemoryMb by remember { mutableIntStateOf(ModelOrchestrator.getMaxMemoryLimitMb(context)) }

    val allCustomAndOfficial = remember(modelListTick, selectedCategory, compactOnlyFilter, installedOnlyFilter, modelStates) {
        val base = ModelCatalog.selectableEntries + ModelCatalog.loadCustomModels(context)
        base.distinctBy { it.id }.filter { spec ->
            val catOk = selectedCategory == null || spec.category == selectedCategory
            val compactOk = !compactOnlyFilter || spec.sizeMb <= 300
            val st = modelStates[spec.id]?.state
            val instOk = !installedOnlyFilter || st == ModelInstallState.INSTALLED || st == ModelInstallState.RUNNING || spec.isCustom
            catOk && compactOk && instOk
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "18 · Centre LLM & Modèles",
            subtitle = "IMPORT LOCAL SAF · GGUF / PRIVATELM · CONFIG COMPLÈTE · 2–32+ GO RAM",
            onBack = onBack
        )
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(modifier = Modifier.fillMaxHeight().widthIn(max = 880.dp).fillMaxWidth()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                FilterChip(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    label = { Text("Modèles (${allCustomAndOfficial.size})") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (activeTab == 0) "Sélectionné" else "Non sélectionné" }.testTag("model_tab_models")
                )
            }
            item {
                FilterChip(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    label = { Text("Centre LLM · Config") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (activeTab == 1) "Sélectionné" else "Non sélectionné" }.testTag("model_tab_llm_center")
                )
            }
            item {
                FilterChip(
                    selected = activeTab == 2,
                    onClick = {
                        activeTab = 2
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
                    label = { Text("Moteurs embarqués") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (activeTab == 2) "Sélectionné" else "Non sélectionné" }.testTag("model_tab_components")
                )
            }
        }

        if (activeTab == 1) {
            LlmCenterConfigTab(
                storage = storage,
                activeLoadedModel = activeLoadedModel,
                onPickModelImport = { localModelImporter.launch(arrayOf("*/*")) },
                onOpenAiCenter = onOpenAiCenter,
                onUnloadModel = {
                    LocalLlmRuntimeEngine.unloadModel()
                    onMessage("Modèle GGUF déchargé de la RAM")
                },
                onOpenNextModule = onOpenNextModule,
                onMessage = onMessage
            )
            return@Column
        }

        if (activeTab == 2) {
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
                                onMessage("Diagnostics : ${res.count { it.selfTestPassed }}/${res.size} auto-tests réussis")
                            }
                        },
                        enabled = !diagRunning,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("run_component_diag_button")
                    ) {
                        Text(if (diagRunning) "Exécution des auto-tests…" else "Lancer diagnostics réels runtime")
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
                                "APK: ${if (rep.bundledInApk) "OUI" else "NON"} · Installé: ${if (rep.installed) "OUI" else "NON"} · Init: ${if (rep.initialized) "OUI" else "NON"} · Self-test: ${if (rep.selfTestPassed) "PASS" else "NON"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (rep.selfTestPassed) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (rep.capabilities.isNotEmpty()) {
                                Text("Capacités : ${rep.capabilities.joinToString(" · ")}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (rep.installNote.isNotBlank()) {
                                Text(rep.installNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            rep.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                                Text("Erreur : $err", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                item {
                    ModuleInterconnectStrip(
                        targets = listOf(
                            ModuleType.AI_CREATIVE to "Centre IA (17)",
                            ModuleType.MIDI_STUDIO to "BasicPitch (21)",
                            ModuleType.ANALYZE to "Diagnostic (01)",
                            ModuleType.MASTER to "Master (03)",
                            ModuleType.QUICK_ACTIONS to "Actions Rapides (26)"
                        ),
                        onOpenModule = onOpenNextModule
                    )
                }
            }
            return@Column
        }

        // Tab 0: Models Catalog + SAF Local Model Import
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Native llama.cpp Runtime Status Banner (honest build diagnostic)
            item {
                val bannerColor = if (nativeProbe.libraryAvailable) NominalGreen else PeakAmber
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = bannerColor.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.2.dp, bannerColor, RoundedCornerShape(12.dp))
                        .testTag("native_llm_status_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            if (nativeProbe.libraryAvailable) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = bannerColor
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (nativeProbe.libraryAvailable) {
                                    "Moteur natif llama.cpp présent (${nativeProbe.matchedAbi ?: "disque"})"
                                } else {
                                    "Moteur natif llama.cpp absent de cet APK"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = bannerColor
                            )
                            Text(
                                text = nativeProbe.diagnosticMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Active Loaded GGUF Banner
            activeLoadedModel?.let { active ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().border(1.2.dp, NominalGreen, RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, tint = NominalGreen)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "LLM ACTIF EN RAM : ${active.spec.name}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "${active.metadata.architecture} · ${active.metadata.quantization} · ctx ${active.contextLimit} · ~${active.ramAllocatedMb} Mo",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            TextButton(
                                onClick = {
                                    LocalLlmRuntimeEngine.unloadModel()
                                    onMessage("Modèle déchargé de la RAM")
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Décharger")
                            }
                        }
                    }
                }
            }

            // Prominent SAF Importer Card
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Importer vos propres modèles locaux (Hors ligne · SAF)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Importez un fichier .gguf (llama.cpp / PrivateLM), .litertlm, .tflite, .onnx ou .bin depuis votre téléphone. Copie atomique + calcul SHA-256 + estimation RAM.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { localModelImporter.launch(arrayOf("*/*")) },
                            enabled = !importingLocalModel,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("import_local_model_saf_button")
                        ) {
                            Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (importingLocalModel) "Import & calcul SHA-256…" else "Importer un modèle local (.gguf / .tflite / .bin)")
                        }
                    }
                }
            }

            item {
                val hwProfile = remember { com.example.core.runtime.HardwareAdaptationEngine.detect(context, storage.modelsDir) }
                val sliderMax = hwProfile.totalRamMb.coerceAtLeast(2048L).toFloat()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("POLITIQUE MATÉRIELLE ADAPTATIVE (${hwProfile.ramTier.label})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(stringResource(R.string.model_limit_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "RAM : ${memSnapshot.availableRamMb} Mo libres / ${memSnapshot.totalRamMb} Mo total · CPU : ${hwProfile.cpuCores} cœurs · ABI : ${hwProfile.primaryAbi} · Disque : $diskFreeMb Mo" +
                                (activeEngineId?.let { " · Actif : $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Budget RAM dynamique : $maxMemoryMb Mo (Recommandé : ${hwProfile.recommendedMode.label})", style = MaterialTheme.typography.labelSmall)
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
                    Text("PROFIL D'EXÉCUTION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(OperatingProfile.entries) { p ->
                            FilterChip(
                                selected = profile == p,
                                onClick = { ModelOrchestrator.setProfile(p) },
                                label = { Text(p.label) },
                                modifier = Modifier.heightIn(min = 48.dp)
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
                            selected = selectedCategory == null && !compactOnlyFilter && !installedOnlyFilter,
                            onClick = {
                                selectedCategory = null
                                compactOnlyFilter = false
                                installedOnlyFilter = false
                            },
                            label = { Text("Tous") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                    item {
                        FilterChip(
                            selected = compactOnlyFilter,
                            onClick = { compactOnlyFilter = !compactOnlyFilter },
                            label = { Text("Petits ≤300 Mo") },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_compact_models")
                        )
                    }
                    item {
                        FilterChip(
                            selected = installedOnlyFilter,
                            onClick = { installedOnlyFilter = !installedOnlyFilter },
                            label = { Text("Installés & Importés") },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_installed_models")
                        )
                    }
                    items(ModelCategory.entries) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { hashPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("verify_model_sha_button")
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Vérifier SHA-256")
                    }
                    OutlinedButton(
                        onClick = { showAddCustomModel = true },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("add_custom_model_button")
                    ) {
                        Text("+ URL HTTPS")
                    }
                    TextButton(
                        onClick = {
                            val removed = ModelOrchestrator.cleanupUnusedTempDownloads(storage.tempDir)
                            onMessage("$removed fichier(s) temporaire(s) nettoyé(s)")
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("cleanup_model_temp_button")
                    ) { Text("Nettoyer") }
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
            lastSelfTestResult?.let { testRes ->
                item {
                    val resColor = if (testRes.ok) NominalGreen else PeakAmber
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.2.dp, resColor, RoundedCornerShape(12.dp))
                            .testTag("model_selftest_result_card")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Test réel : ${testRes.modelName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (testRes.ok) "PASS" else "ÉCHEC",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = resColor
                                )
                            }
                            Text(
                                text = "Latence : ${testRes.latencyMs} ms · ${testRes.tokensGenerated} token(s) · ${"%.1f".format(Locale.US, testRes.tokensPerSec)} tok/s · Pic RAM : ${testRes.peakRamMb} Mo",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (testRes.responseText.isNotBlank()) {
                                Text(
                                    text = "Sortie : ${testRes.responseText}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            testRes.error?.takeIf { it.isNotBlank() }?.let { err ->
                                Text(
                                    text = "Détail : $err",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
            items(allCustomAndOfficial, key = { it.id }) { m ->
                val runtime = modelStates[m.id] ?: ModelRuntimeEntry(m.id)
                val isDownloading = runtime.state == ModelInstallState.DOWNLOADING
                val isPaused = runtime.state == ModelInstallState.PAUSED
                val isInstalled = runtime.state == ModelInstallState.INSTALLED || runtime.state == ModelInstallState.RUNNING
                val isGgufModel = m.fileName.endsWith(".gguf", ignoreCase = true) ||
                    m.compatibleFormats.contains("GGUF", ignoreCase = true) ||
                    m.category == ModelCategory.LLM
                val isLoadedNow = activeLoadedModel?.spec?.id == m.id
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
                    modifier = Modifier.fillMaxWidth().border(
                        width = if (isLoadedNow) 1.5.dp else 1.dp,
                        color = if (isLoadedNow) NominalGreen else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(12.dp)
                    ),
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
                            Text(
                                if (isLoadedNow) "CHARGÉ EN RAM" else runtime.state.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isInstalled || isLoadedNow) NominalGreen else tint
                            )
                        }
                        Text("${m.developer} · v${m.version} · ${m.runtimeName} · ${m.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "Fichier : ~${m.sizeMb} MiB · RAM charg. : ~${m.ramLoadEstimateMb} Mo · Pic Inf. : ~${m.ramInferenceEstimateMb} Mo · ABIs : ${m.supportedAbis}",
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
                                append(if (m.expectedSha256.isNotBlank()) "SHA-256 vérifié" else "SHA-256 local")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ramAssessment.isRecommended) NominalGreen else PeakAmber
                        )
                        if (m.ramInferenceEstimateMb > maxMemoryMb) {
                            Text("Alerte : le pic RAM dépasse le budget configuré ($maxMemoryMb Mo).", style = MaterialTheme.typography.labelSmall, color = PeakAmber)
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
                                                    ModelOrchestrator.refreshInstalledStates(
                                                        storage.modelsDir,
                                                        ModelCatalog.loadCustomModels(context)
                                                    )
                                                }
                                            }
                                            modelListTick++
                                            onMessage(
                                                if (okFile != null) "${m.name} installé hors ligne & SHA-256 vérifié"
                                                else "Échec d'extraction du modèle embarqué"
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("install_bundled_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Installer (APK)")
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
                                            if (outcome.success) {
                                                withContext(Dispatchers.IO) {
                                                    ModelOrchestrator.refreshInstalledStates(
                                                        storage.modelsDir,
                                                        ModelCatalog.loadCustomModels(context)
                                                    )
                                                }
                                                modelListTick++
                                            }
                                            onMessage(
                                                if (outcome.success) {
                                                    if (m.expectedSha256.isNotBlank()) "${m.name} installé & SHA-256 officiel vérifié"
                                                    else "${m.name} installé (SHA-256 local calculé)"
                                                } else outcome.error ?: "Échec du téléchargement"
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("download_${m.id}_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isPaused) "Reprendre" else stringResource(R.string.model_download_button))
                                }
                                if (isPaused) {
                                    OutlinedButton(
                                        onClick = {
                                            cancelTokens[m.id]?.set(true)
                                            ModelOrchestrator.cleanupUnusedTempDownloads(storage.tempDir)
                                        },
                                        modifier = Modifier.testTag("cancel_paused_${m.id}_button")
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Annuler le téléchargement", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (isInstalled) {
                                if (isGgufModel) {
                                    FilledTonalButton(
                                        onClick = {
                                            if (isLoadedNow) {
                                                LocalLlmRuntimeEngine.unloadModel()
                                                onMessage("${m.name} déchargé")
                                            } else {
                                                loadingModelId = m.id
                                                scope.launch {
                                                    val cfg = LocalLlmRuntimeEngine.getInferenceConfig(context)
                                                    val modelFile = ModelOrchestrator.resolveModelFile(storage.modelsDir, m)
                                                    val res = LocalLlmRuntimeEngine.loadModel(context, m, modelFile, cfg.contextLength)
                                                    loadingModelId = null
                                                    res.onSuccess {
                                                        onMessage("${m.name} chargé en RAM (ctx=${it.contextLimit})")
                                                    }.onFailure { err ->
                                                        onMessage("Chargement impossible : ${err.message}")
                                                    }
                                                }
                                            }
                                        },
                                        enabled = loadingModelId == null,
                                        modifier = Modifier.weight(1f).testTag("load_${m.id}_button")
                                    ) {
                                        Text(
                                            when {
                                                loadingModelId == m.id -> "Chargement…"
                                                isLoadedNow -> "Décharger"
                                                else -> "Charger"
                                            }
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val (rtOk, rtMsg) = ModelOrchestrator.testModelRuntime(m, storage.modelsDir)
                                        if (!isGgufModel) {
                                            lastSelfTestResult = ModelSelfTestResult(
                                                ok = rtOk,
                                                modelId = m.id,
                                                modelName = m.name,
                                                latencyMs = 1L,
                                                tokensGenerated = 0,
                                                tokensPerSec = 0f,
                                                peakRamMb = m.ramLoadEstimateMb.toLong(),
                                                responseText = if (rtOk) rtMsg else "",
                                                error = if (rtOk) null else rtMsg
                                            )
                                            onMessage(rtMsg)
                                        } else if (!rtOk) {
                                            lastSelfTestResult = ModelSelfTestResult(
                                                ok = false,
                                                modelId = m.id,
                                                modelName = m.name,
                                                latencyMs = 1L,
                                                tokensGenerated = 0,
                                                tokensPerSec = 0f,
                                                peakRamMb = 0L,
                                                responseText = "",
                                                error = rtMsg
                                            )
                                            onMessage(rtMsg)
                                        } else {
                                            testingModelId = m.id
                                            scope.launch {
                                                val modelFile = ModelOrchestrator.resolveModelFile(storage.modelsDir, m)
                                                val res = LocalLlmRuntimeEngine.runSelfTest(context, m, modelFile)
                                                testingModelId = null
                                                lastSelfTestResult = res
                                                onMessage(
                                                    if (res.ok) "${m.name} Self-Test PASS (${res.tokensGenerated} tok, ${"%.1f".format(Locale.US, res.tokensPerSec)} tok/s, ${res.latencyMs}ms)"
                                                    else "${m.name} Self-Test : ${res.error ?: rtMsg}"
                                                )
                                            }
                                        }
                                    },
                                    enabled = testingModelId == null,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_${m.id}_button")
                                ) { Text(if (testingModelId == m.id) "Test…" else "Self-Test") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val deleted = LocalLlmRuntimeEngine.deleteModelFile(context, m, storage.modelsDir)
                                            withContext(Dispatchers.IO) {
                                                ModelOrchestrator.refreshInstalledStates(
                                                    storage.modelsDir,
                                                    ModelCatalog.loadCustomModels(context)
                                                )
                                            }
                                            modelListTick++
                                            onMessage(if (deleted) "${m.name} supprimé" else "Impossible de supprimer ${m.name}")
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("delete_${m.id}_button")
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
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.AI_CREATIVE to "Centre IA (17)",
                        ModuleType.MIDI_STUDIO to "BasicPitch (21)",
                        ModuleType.ANALYZE to "Diagnostic (01)",
                        ModuleType.MASTER to "Master (03)",
                        ModuleType.QUICK_ACTIONS to "Actions Rapides (26)"
                    ),
                    onOpenModule = onOpenNextModule
                )
            }
        }
        }
        }
    }

    if (showAddCustomModel) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        var sha by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf(ModelCategory.LLM) }
        AlertDialog(
            onDismissRequest = { showAddCustomModel = false },
            title = { Text("Enregistrer un modèle HTTPS personnalisé") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(ModelCategory.LLM to "GGUF LLM", ModelCategory.AUDIO_ANALYSIS to "Audio / LiteRT").forEach { (c, lbl) ->
                            FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(lbl) })
                        }
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nom du modèle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL HTTPS (.gguf / .tflite)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sha, onValueChange = { sha = it }, label = { Text("SHA-256 attendu (optionnel)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            dismissButton = { TextButton(onClick = { showAddCustomModel = false }) { Text("Annuler") } },
            confirmButton = {
                Button(onClick = {
                    val ext = if (url.lowercase().contains(".gguf") || cat == ModelCategory.LLM) "gguf" else "tflite"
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
                        quantization = if (ext == "gguf") "GGUF Custom" else "LiteRT Custom",
                        license = "User",
                        sourceUrl = url.trim(),
                        downloadUrl = url.trim(),
                        expectedSha256 = sha.trim(),
                        fileName = "${PathSecurity.sanitizeBaseName(name)}.$ext",
                        compatibility = RamCompatibility.RECOMMENDED,
                        tasks = "Modèle enregistré par l'utilisateur",
                        runtimeStatus = "Modèle HTTPS personnalisé",
                        selectable = true,
                        isCustom = true
                    )
                    val (ok, err) = ModelCatalog.registerCustomModel(context, spec)
                    if (ok) {
                        ModelOrchestrator.refreshInstalledStates(
                            storage.modelsDir,
                            ModelCatalog.loadCustomModels(context)
                        )
                        modelListTick++
                        showAddCustomModel = false
                        onMessage("Modèle enregistré : ${spec.name}")
                    } else {
                        onMessage(err ?: "Modèle invalide")
                    }
                }) { Text("Enregistrer") }
            }
        )
    }
}

@Composable
private fun LlmCenterConfigTab(
    storage: UaoStorageManager,
    activeLoadedModel: ActiveLoadedModel?,
    onPickModelImport: () -> Unit,
    onOpenAiCenter: () -> Unit,
    onUnloadModel: () -> Unit,
    onOpenNextModule: (ModuleType) -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(LocalLlmRuntimeEngine.getInferenceConfig(context)) }
    var testPrompt by remember { mutableStateOf("Résume les réglages recommandés pour un master streaming à -14 LUFS et -1.0 dBTP.") }
    var testOutput by remember { mutableStateOf("") }
    val runtimeStatus by LocalLlmRuntimeEngine.runtimeStatus.collectAsState()
    val lastRuntimeError by LocalLlmRuntimeEngine.lastRuntimeError.collectAsState()
    val engineGenerating by LocalLlmRuntimeEngine.isGenerating.collectAsState()
    var localGenerating by remember { mutableStateOf(false) }
    val generating = localGenerating || engineGenerating

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Active LLM Banner + Status Badge + Presets
        item {
            val statusBadgeColor = when (runtimeStatus) {
                LlmRuntimeStatus.RUNNING -> NominalGreen
                LlmRuntimeStatus.LOADING -> PeakAmber
                LlmRuntimeStatus.ERROR -> MaterialTheme.colorScheme.error
                LlmRuntimeStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth().testTag("llm_center_header_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Centre LLM UAO · Inférence Locale & Hyperparamètres",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = statusBadgeColor.copy(alpha = 0.16f),
                            modifier = Modifier.border(1.dp, statusBadgeColor, RoundedCornerShape(99.dp))
                        ) {
                            Text(
                                text = if (engineGenerating) "Génération…" else runtimeStatus.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusBadgeColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        if (activeLoadedModel != null) {
                            "Actif : ${activeLoadedModel.spec.name} · Contexte max ${activeLoadedModel.contextLimit} tokens · ~${activeLoadedModel.ramAllocatedMb} Mo"
                        } else {
                            "Aucun GGUF chargé en RAM. Importez ou téléchargez un modèle GGUF dans l'onglet Modèles puis cliquez sur « Charger »."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    lastRuntimeError?.takeIf { it.isNotBlank() }?.let { err ->
                        Text(
                            "Erreur moteur : $err",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = onPickModelImport,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Importer GGUF")
                        }
                        if (activeLoadedModel != null) {
                            OutlinedButton(
                                onClick = onUnloadModel,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("Décharger RAM") }
                        }
                    }
                }
            }
        }

        // Quick LLM Center Presets
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("PRÉRÉGLAGES CENTRE LLM", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        AssistChip(
                            onClick = {
                                cfg = cfg.copy(contextLength = 1024, threads = 2, batchSize = 128, maxOutputTokens = 160, temperature = 0.25f, useMmap = true, autoUnloadOnLowRam = true)
                            },
                            label = { Text("Éco 2–3 Go RAM") }
                        )
                    }
                    item {
                        AssistChip(
                            onClick = {
                                cfg = cfg.copy(contextLength = 2048, threads = 4, batchSize = 256, maxOutputTokens = 256, temperature = 0.35f, topP = 0.90f, topK = 40, repeatPenalty = 1.12f)
                            },
                            label = { Text("Studio Équilibré") }
                        )
                    }
                    item {
                        AssistChip(
                            onClick = {
                                cfg = cfg.copy(contextLength = 4096, threads = 6, batchSize = 512, maxOutputTokens = 512, temperature = 0.12f, topP = 0.80f, topK = 20, repeatPenalty = 1.18f)
                            },
                            label = { Text("Précis / JSON DSP") }
                        )
                    }
                    item {
                        AssistChip(
                            onClick = {
                                cfg = cfg.copy(contextLength = 4096, threads = 6, batchSize = 512, maxOutputTokens = 512, temperature = 0.85f, topP = 0.95f, topK = 60, repeatPenalty = 1.08f)
                            },
                            label = { Text("Créatif / Paroles") }
                        )
                    }
                }
            }
        }

        // Extensive Hyperparameters Card
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paramètres Extensifs du Moteur LLM", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                    Text("Fenêtre de contexte : ${cfg.contextLength} tokens", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.contextLength.toFloat(),
                        onValueChange = { cfg = cfg.copy(contextLength = (it.toInt() / 256) * 256) },
                        valueRange = 512f..8192f
                    )

                    Text("Threads CPU : ${cfg.threads} thread(s)", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.threads.toFloat(),
                        onValueChange = { cfg = cfg.copy(threads = it.toInt().coerceIn(1, 16)) },
                        valueRange = 1f..16f
                    )

                    Text("Taille de batch (Batch Size) : ${cfg.batchSize}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.batchSize.toFloat(),
                        onValueChange = { cfg = cfg.copy(batchSize = (it.toInt() / 32) * 32) },
                        valueRange = 64f..1024f
                    )

                    Text("Tokens max par réponse : ${cfg.maxOutputTokens}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.maxOutputTokens.toFloat(),
                        onValueChange = { cfg = cfg.copy(maxOutputTokens = (it.toInt() / 32) * 32) },
                        valueRange = 32f..2048f
                    )

                    Text("Température (créativité) : ${"%.2f".format(Locale.US, cfg.temperature)}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.temperature,
                        onValueChange = { cfg = cfg.copy(temperature = it) },
                        valueRange = 0f..2.0f
                    )

                    Text("Top-P (nucleus sampling) : ${"%.2f".format(Locale.US, cfg.topP)}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.topP,
                        onValueChange = { cfg = cfg.copy(topP = it) },
                        valueRange = 0.05f..1.0f
                    )

                    Text("Top-K : ${cfg.topK}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.topK.toFloat(),
                        onValueChange = { cfg = cfg.copy(topK = it.toInt().coerceIn(1, 200)) },
                        valueRange = 1f..200f
                    )

                    Text("Repeat Penalty : ${"%.2f".format(Locale.US, cfg.repeatPenalty)}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = cfg.repeatPenalty,
                        onValueChange = { cfg = cfg.copy(repeatPenalty = it) },
                        valueRange = 1.0f..2.0f
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Memory-Map (mmap)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text("Réduit la consommation RAM lors du chargement GGUF.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = cfg.useMmap, onCheckedChange = { cfg = cfg.copy(useMmap = it) })
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Déchargement automatique si RAM faible", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text("Libère le LLM avant les exports ou traitements lourds.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = cfg.autoUnloadOnLowRam, onCheckedChange = { cfg = cfg.copy(autoUnloadOnLowRam = it) })
                    }

                    OutlinedTextField(
                        value = cfg.systemPrompt,
                        onValueChange = { cfg = cfg.copy(systemPrompt = it) },
                        label = { Text("System Prompt du moteur LLM local") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("llm_center_system_prompt")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                cfg = LocalLlmRuntimeEngine.resetInferenceConfig(context)
                                onMessage("Configuration LLM réinitialisée")
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Réinitialiser") }
                        Button(
                            onClick = {
                                cfg = LocalLlmRuntimeEngine.saveInferenceConfig(context, cfg)
                                onMessage("Configuration Centre LLM enregistrée")
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("llm_center_save_button")
                        ) { Text("Enregistrer") }
                    }
                }
            }
        }

        // PrivateLM Official Integrated Bridge Card
        item {
            val bridgeStatus by com.example.core.ai.PrivateLmAutoBridge.status.collectAsState()
            val bridgeTint = if (bridgeStatus.isConnected) NominalGreen else PeakAmber
            val bridgeScope = rememberCoroutineScope()
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth().border(1.dp, bridgeTint.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Passerelle Officielle PrivateLM",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = bridgeTint.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                com.example.ui.components.AnimatedPulseDot(color = bridgeTint, size = 7.dp)
                                Text(
                                    text = if (bridgeStatus.isConnected) "Connecté :${bridgeStatus.port}" else bridgeStatus.state.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = bridgeTint
                                )
                            }
                        }
                    }
                    Text(
                        bridgeStatus.diagnosticMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                bridgeScope.launch {
                                    com.example.core.ai.PrivateLmAutoBridge.probeAndConnectNow(context)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("llm_center_reconnect_privatelms")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reconnecter", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onOpenAiCenter,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("llm_center_open_privatelms_bridge")
                        ) {
                            Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Centre IA", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Live Local LLM Prompt Tester
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Test d'inférence en direct (llama.cpp local)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = testPrompt,
                        onValueChange = { testPrompt = it },
                        label = { Text("Prompt de test") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (activeLoadedModel == null) {
                                    onMessage("Chargez d'abord un modèle GGUF dans l'onglet Modèles.")
                                    return@Button
                                }
                                localGenerating = true
                                testOutput = ""
                                scope.launch {
                                    try {
                                        val saved = LocalLlmRuntimeEngine.saveInferenceConfig(context, cfg)
                                        val t0 = System.currentTimeMillis()
                                        val out = LocalLlmRuntimeEngine.generateText(
                                            prompt = testPrompt,
                                            maxTokens = saved.maxOutputTokens,
                                            systemPromptOverride = saved.systemPrompt
                                        ) { tok ->
                                            testOutput += tok
                                        }
                                        val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                                        testOutput = out
                                        onMessage("Inférence terminée en ${dt}ms")
                                    } catch (e: Exception) {
                                        UaoErrorLogStore.log(context, "MODEL_MANAGER", "Inférence LLM locale échouée: ${e.message}", e)
                                        onMessage("Erreur inférence : ${e.message}")
                                    } finally {
                                        localGenerating = false
                                    }
                                }
                            },
                            enabled = !generating && activeLoadedModel != null,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text(if (generating) "Génération en cours…" else "Exécuter sur le modèle chargé")
                        }
                        if (generating) {
                            OutlinedButton(
                                onClick = {
                                    LocalLlmRuntimeEngine.cancelActiveGeneration()
                                    localGenerating = false
                                    onMessage("Inférence annulée.")
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("llm_cancel_generation_button")
                            ) {
                                Text("Annuler")
                            }
                        }
                    }
                    if (testOutput.isNotBlank()) {
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                            Text(testOutput, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
                        }
                    }
                }
            }
        }
        item {
            ModuleInterconnectStrip(
                targets = listOf(
                    ModuleType.AI_CREATIVE to "Centre IA (17)",
                    ModuleType.MIDI_STUDIO to "BasicPitch (21)",
                    ModuleType.ANALYZE to "Diagnostic (01)",
                    ModuleType.MASTER to "Master (03)"
                ),
                onOpenModule = onOpenNextModule
            )
        }
    }
}
