package com.example.ui.dialogs

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.ai.*
import com.example.core.security.PathSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelLibraryDialog(
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0: Catalog, 1: Installed, 2: Import/URL, 3: Local Chat
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("ALL") } // ALL, A05S_SAFE, GGUF

    val activeModel by LocalLlmRuntimeEngine.activeModel.collectAsState()
    val modelStates by ModelOrchestrator.states.collectAsState()
    var cancelTokens by remember { mutableStateOf<Map<String, java.util.concurrent.atomic.AtomicBoolean>>(emptyMap()) }
    var pauseTokens by remember { mutableStateOf<Map<String, java.util.concurrent.atomic.AtomicBoolean>>(emptyMap()) }

    // State for models on disk
    var installedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var customModels by remember { mutableStateOf(ModelCatalog.loadCustomModels(context)) }

    // State for self-test & prompt
    var runningTestForId by remember { mutableStateOf<String?>(null) }
    var lastSelfTestResult by remember { mutableStateOf<ModelSelfTestResult?>(null) }
    var promptInput by remember { mutableStateOf("Analyse de balance spectrale pour un mastering à -14 LUFS.") }
    var promptOutput by remember { mutableStateOf("") }
    var isGeneratingPrompt by remember { mutableStateOf(false) }
    var statusNotification by remember { mutableStateOf<String?>(null) }

    // Custom URL registration state
    var customUrlName by remember { mutableStateOf("") }
    var customUrlEndpoint by remember { mutableStateOf("https://") }
    var customUrlSha by remember { mutableStateOf("") }
    var customUrlSizeMb by remember { mutableIntStateOf(100) }

    val supportedExts = remember {
        setOf("gguf", "tflite", "litertlm", "task", "onnx", "bin", "model", "weights")
    }

    fun refreshInstalled() {
        val modelsDir = File(context.filesDir, "UAO-DATA/MODELS").apply { mkdirs() }
        ModelCatalog.discoverOrphanedModelFiles(context, modelsDir)
        val loadedCustom = ModelCatalog.loadCustomModels(context)
        customModels = loadedCustom
        installedFiles = (modelsDir.listFiles()?.filter {
            it.isFile && it.name.substringAfterLast('.', "").lowercase() in supportedExts
        } ?: emptyList()).sortedBy { it.name.lowercase() }
        ModelOrchestrator.refreshInstalledStates(modelsDir, loadedCustom)
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val modelsDir = File(context.filesDir, "UAO-DATA/MODELS").apply { mkdirs() }
            ModelCatalog.discoverOrphanedModelFiles(context, modelsDir)
        }
        refreshInstalled()
    }

    // SAF Document Picker launcher for personal models
    val safPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                statusNotification = "Importation du modèle en cours…"
                val fileName = withContext(Dispatchers.IO) {
                    var resolved: String? = null
                    runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (idx >= 0) resolved = c.getString(idx)
                            }
                        }
                    }
                    resolved ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported_model.gguf"
                }
                val modelsDir = File(context.filesDir, "UAO-DATA/MODELS").apply { mkdirs() }
                val res = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure<LocalModelSpec>(
                            IllegalStateException("Impossible d'accéder au flux SAF du fichier sélectionné.")
                        )
                    stream.use { input ->
                        LocalLlmRuntimeEngine.importModelFromStream(
                            context = context,
                            inputStream = input,
                            originalFileName = fileName,
                            targetDir = modelsDir
                        )
                    }
                }
                if (res.isSuccess) {
                    val spec = res.getOrThrow()
                    refreshInstalled()
                    selectedTab = 1
                    statusNotification = "Modèle ${spec.name} (${spec.sizeMb} Mo) importé avec succès."
                } else {
                    statusNotification = "Échec d'import : ${res.exceptionOrNull()?.message}"
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Memory,
                                    contentDescription = "Model Library",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        val hwSnap = remember { com.example.core.runtime.HardwareAdaptationEngine.detect(context) }
                        Column {
                            Text(
                                text = "Centre de Modèles LLM",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "GGUF & LiteRT · ${hwSnap.totalRamMb} Mo RAM (${hwSnap.primaryAbi})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (activeModel != null) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = Color(0xFF2E7D32).copy(alpha = 0.2f),
                                        contentColor = Color(0xFF2E7D32)
                                    ) {
                                        Text(
                                            text = "RAM: ${activeModel?.spec?.name} (${activeModel?.ramAllocatedMb} Mo)",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier.testTag("model_library_close_btn")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Navigation Tabs
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Catalogue") },
                        icon = { Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = {
                            refreshInstalled()
                            selectedTab = 1
                        },
                        text = { Text("Installés (${installedFiles.size})") },
                        icon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("Import / URL") },
                        icon = { Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        text = { Text("Test / Chat") },
                        icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Native llama.cpp Runtime Status Banner
                val dialogNativeProbe = remember { LocalLlmRuntimeEngine.probeNativeRuntime(context) }
                if (!dialogNativeProbe.libraryAvailable) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFFEF6C00).copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .testTag("dialog_native_llm_missing_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFEF6C00))
                            Text(
                                text = dialogNativeProbe.diagnosticMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Status Notification Banner
                statusNotification?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            IconButton(
                                onClick = { statusNotification = null }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                // Main Content View
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (selectedTab) {
                        0 -> CatalogTab(
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            selectedFilter = selectedFilter,
                            onFilterChange = { selectedFilter = it },
                            modelStates = modelStates,
                            onSelectForDownload = { spec ->
                                val cFlag = java.util.concurrent.atomic.AtomicBoolean(false)
                                val pFlag = java.util.concurrent.atomic.AtomicBoolean(false)
                                cancelTokens = cancelTokens + (spec.id to cFlag)
                                pauseTokens = pauseTokens + (spec.id to pFlag)
                                scope.launch {
                                    statusNotification = "Téléchargement de ${spec.name} (${spec.sizeMb} Mo) en cours…"
                                    val modelsDir = File(context.filesDir, "UAO-DATA/MODELS").apply { mkdirs() }
                                    val tempDir = File(context.filesDir, "UAO-DATA/TEMP").apply { mkdirs() }
                                    val outcome = ModelOrchestrator.downloadModel(
                                        spec = spec,
                                        modelsDir = modelsDir,
                                        tempDir = tempDir,
                                        cancelFlag = cFlag,
                                        pauseFlag = pFlag
                                    )
                                    if (outcome.success) {
                                        refreshInstalled()
                                        statusNotification = if (spec.expectedSha256.isNotBlank()) {
                                            "${spec.name} installé et SHA-256 officiel vérifié."
                                        } else {
                                            "${spec.name} installé (SHA-256 local calculé ; empreinte officielle non épinglée)."
                                        }
                                    } else {
                                        statusNotification = "Téléchargement interrompu : ${outcome.error ?: "Erreur réseau"}"
                                    }
                                }
                            },
                            onPauseDownload = { spec -> pauseTokens[spec.id]?.set(true) },
                            onCancelDownload = { spec -> cancelTokens[spec.id]?.set(true) }
                        )
                        1 -> InstalledModelsTab(
                            installedFiles = installedFiles,
                            customModels = customModels,
                            activeModel = activeModel,
                            runningTestForId = runningTestForId,
                            lastTestResult = lastSelfTestResult,
                            onLoad = { spec, file ->
                                scope.launch {
                                    val res = LocalLlmRuntimeEngine.loadModel(context, spec, file)
                                    if (res.isSuccess) {
                                        statusNotification = "Modèle ${spec.name} chargé en mémoire vive (${res.getOrThrow().ramAllocatedMb} Mo)."
                                    } else {
                                        statusNotification = "Échec de chargement : ${res.exceptionOrNull()?.message}"
                                    }
                                }
                            },
                            onUnload = {
                                LocalLlmRuntimeEngine.unloadModel()
                                statusNotification = "Modèle déchargé de la mémoire vive."
                            },
                            onSelfTest = { spec, file ->
                                scope.launch {
                                    runningTestForId = spec.id
                                    val res = LocalLlmRuntimeEngine.runSelfTest(context, spec, file)
                                    lastSelfTestResult = res
                                    runningTestForId = null
                                    if (res.ok) {
                                        statusNotification = "Auto-test réussi : ${res.tokensGenerated} tokens en ${res.latencyMs}ms (${String.format("%.1f", res.tokensPerSec)} tok/s)."
                                    } else {
                                        statusNotification = "Auto-test en échec : ${res.error}"
                                    }
                                }
                            },
                            onDelete = { file, specId ->
                                scope.launch {
                                    val ok = LocalLlmRuntimeEngine.deleteModelFile(file, specId)
                                    if (ok) {
                                        ModelCatalog.removeCustomModel(context, specId)
                                        refreshInstalled()
                                        statusNotification = "Fichier du modèle supprimé."
                                    } else {
                                        statusNotification = "Impossible de supprimer le modèle."
                                    }
                                }
                            }
                        )
                        2 -> ImportAndUrlTab(
                            onLaunchSafPicker = {
                                safPickerLauncher.launch(arrayOf("*/*"))
                            },
                            customName = customUrlName,
                            onCustomNameChange = { customUrlName = it },
                            customEndpoint = customUrlEndpoint,
                            onCustomEndpointChange = { customUrlEndpoint = it },
                            customSha = customUrlSha,
                            onCustomShaChange = { customUrlSha = it },
                            customSizeMb = customUrlSizeMb,
                            onCustomSizeMbChange = { customUrlSizeMb = it },
                            onRegisterCustomUrl = {
                                val resolvedName = customUrlName.trim().ifBlank { "Custom Model" }
                                val safeBase = PathSecurity.sanitizeBaseName(resolvedName)
                                val spec = LocalModelSpec(
                                    id = "custom_url_${System.currentTimeMillis() % 100000}",
                                    name = resolvedName,
                                    developer = "User Added",
                                    family = "Custom HTTPS",
                                    category = ModelCategory.LLM,
                                    sizeMb = customUrlSizeMb,
                                    ramLoadEstimateMb = maxOf(customUrlSizeMb + 80, 160),
                                    ramInferenceEstimateMb = maxOf((customUrlSizeMb * 115) / 100 + 140, 280),
                                    tempStorageMb = customUrlSizeMb + 40,
                                    quantization = "GGUF Q4",
                                    license = "User Verified",
                                    sourceUrl = customUrlEndpoint.trim(),
                                    downloadUrl = customUrlEndpoint.trim(),
                                    expectedSha256 = customUrlSha.trim(),
                                    fileName = "$safeBase.gguf",
                                    compatibility = if (customUrlSizeMb <= 1600) RamCompatibility.RECOMMENDED else RamCompatibility.CAUTION,
                                    tasks = "Local LLM custom inference",
                                    runtimeStatus = "Modèle URL enregistré (SHA-256 local calculé au téléchargement)",
                                    selectable = true,
                                    isCustom = true,
                                    sourceType = "CUSTOM_URL"
                                )
                                val (ok, err) = ModelCatalog.registerCustomModel(context, spec)
                                if (ok) {
                                    refreshInstalled()
                                    statusNotification = "Modèle URL enregistré avec succès."
                                    customUrlName = ""
                                    customUrlEndpoint = "https://"
                                    customUrlSha = ""
                                } else {
                                    statusNotification = "Erreur d'enregistrement : $err"
                                }
                            }
                        )
                        3 -> LocalChatTab(
                            activeModel = activeModel,
                            promptInput = promptInput,
                            onPromptInputChange = { promptInput = it },
                            promptOutput = promptOutput,
                            isGenerating = isGeneratingPrompt,
                            onCancelGeneration = {
                                LocalLlmRuntimeEngine.cancelActiveGeneration()
                                isGeneratingPrompt = false
                            },
                            onSendPrompt = {
                                scope.launch {
                                    isGeneratingPrompt = true
                                    promptOutput = ""
                                    try {
                                        val cfg = LocalLlmRuntimeEngine.getInferenceConfig(context)
                                        LocalLlmRuntimeEngine.generateText(
                                            prompt = promptInput,
                                            maxTokens = cfg.maxOutputTokens,
                                            systemPromptOverride = cfg.systemPrompt
                                        ) { token ->
                                            promptOutput += token
                                        }
                                    } catch (e: Exception) {
                                        promptOutput = "Erreur d'inférence : ${e.message}"
                                    } finally {
                                        isGeneratingPrompt = false
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogTab(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedFilter: String,
    onFilterChange: (String) -> Unit,
    modelStates: Map<String, ModelRuntimeEntry>,
    onSelectForDownload: (LocalModelSpec) -> Unit,
    onPauseDownload: (LocalModelSpec) -> Unit,
    onCancelDownload: (LocalModelSpec) -> Unit
) {
    val scrollState = rememberScrollState()

    val context = LocalContext.current
    val hwProfile = remember { com.example.core.runtime.HardwareAdaptationEngine.detect(context) }

    val filtered = ModelCatalog.v12Catalog.filter { spec ->
        val matchesQuery = spec.name.contains(searchQuery, ignoreCase = true) ||
            spec.developer.contains(searchQuery, ignoreCase = true) ||
            spec.tasks.contains(searchQuery, ignoreCase = true) ||
            spec.architecture.contains(searchQuery, ignoreCase = true)
        val assessment = com.example.core.runtime.HardwareAdaptationEngine.assessModel(
            spec, hwProfile, ModelCatalog.v12Catalog
        )
        val matchesFilter = when (selectedFilter) {
            "A05S_SAFE", "RAM_OK" -> assessment.canLoadSafely
            "GGUF" -> spec.compatibleFormats.contains("GGUF", ignoreCase = true)
            else -> true
        }
        matchesQuery && matchesFilter
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Search & Filters
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text("Rechercher un modèle (Qwen, SmolLM, Llama...)") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedFilter == "ALL",
                onClick = { onFilterChange("ALL") },
                label = { Text("Tous (${ModelCatalog.v12Catalog.size})") }
            )
            FilterChip(
                selected = selectedFilter == "A05S_SAFE" || selectedFilter == "RAM_OK",
                onClick = { onFilterChange("RAM_OK") },
                label = { Text("Compatible RAM") }
            )
            FilterChip(
                selected = selectedFilter == "GGUF",
                onClick = { onFilterChange("GGUF") },
                label = { Text("GGUF") }
            )
        }

        filtered.forEach { spec ->
            ModelCatalogCard(
                spec = spec,
                hwProfile = hwProfile,
                runtimeEntry = modelStates[spec.id],
                onDownload = { onSelectForDownload(spec) },
                onPause = { onPauseDownload(spec) },
                onCancel = { onCancelDownload(spec) }
            )
        }
    }
}

@Composable
private fun ModelCatalogCard(
    spec: LocalModelSpec,
    hwProfile: com.example.core.runtime.DynamicHardwareProfile,
    runtimeEntry: ModelRuntimeEntry?,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit
) {
    val verdict = ModelCatalog.assessHardwareSafety(spec, hwProfile)
    val isDownloading = runtimeEntry?.state == ModelInstallState.DOWNLOADING
    val isPaused = runtimeEntry?.state == ModelInstallState.PAUSED
    val alreadyBundled = spec.bundledAssetName.isNotBlank()
    val downloadAvailable = !alreadyBundled &&
        spec.downloadUrl.startsWith("https://") &&
        (verdict.assessment?.canDownload ?: spec.selectable)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("catalog_model_${spec.id}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${spec.developer} · ${spec.architecture} · ${spec.quantization}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Compatibility Badge
                val badgeColor = when (verdict.status) {
                    RamCompatibility.RECOMMENDED -> Color(0xFF2E7D32)
                    RamCompatibility.CAUTION -> Color(0xFFEF6C00)
                    RamCompatibility.DEFERRED -> Color(0xFFC62828)
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.15f),
                    contentColor = badgeColor
                ) {
                    Text(
                        text = verdict.tag,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Specs Row: Size, Load RAM, Peak RAM, Recommended RAM
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surface) {
                        Text(
                            text = "Fichier : ${spec.sizeMb} Mo",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surface) {
                        Text(
                            text = "Charge : ~${spec.ramLoadEstimateMb} Mo",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.surface) {
                        Text(
                            text = "Pic : ~${spec.ramInferenceEstimateMb} Mo",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "Format : ${spec.compatibleFormats} · ABIs : ${spec.supportedAbis} · RAM recommandée : ≥ ${spec.recommendedRamMb} Mo · Runtime : ${spec.runtimeName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Tâches : ${spec.tasks}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            verdict.assessment?.warningMessage?.let { warn ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = warn,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (verdict.status == RamCompatibility.DEFERRED) MaterialTheme.colorScheme.error else Color(0xFFEF6C00)
                )
            }

            if (isDownloading || isPaused) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { runtimeEntry.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                runtimeEntry.message?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Licence : ${spec.license} · ${if (spec.expectedSha256.isNotBlank()) "SHA-256 épinglé" else "SHA-256 non épinglé"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )

                if (isDownloading) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = onPause) { Text("Pause", style = MaterialTheme.typography.labelMedium) }
                        OutlinedButton(onClick = onCancel) { Text("Annuler", style = MaterialTheme.typography.labelMedium) }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isPaused) {
                            OutlinedButton(onClick = onCancel) { Text("Annuler", style = MaterialTheme.typography.labelMedium) }
                        }
                        FilledTonalButton(
                            onClick = onDownload,
                            enabled = downloadAvailable,
                            modifier = Modifier.testTag("download_model_${spec.id}")
                        ) {
                            Icon(
                                if (alreadyBundled) Icons.Default.Verified else if (downloadAvailable) Icons.Default.Download else Icons.Default.Block,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                when {
                                    alreadyBundled -> "Inclus APK"
                                    isPaused -> "Reprendre"
                                    downloadAvailable -> "Télécharger"
                                    else -> "Indisponible"
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledModelsTab(
    installedFiles: List<File>,
    customModels: List<LocalModelSpec>,
    activeModel: ActiveLoadedModel?,
    runningTestForId: String?,
    lastTestResult: ModelSelfTestResult?,
    onLoad: (LocalModelSpec, File) -> Unit,
    onUnload: () -> Unit,
    onSelfTest: (LocalModelSpec, File) -> Unit,
    onDelete: (File, String) -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (installedFiles.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Aucun modèle local installé.", style = MaterialTheme.typography.bodyMedium)
                    Text("Téléchargez un modèle depuis le catalogue ou importez vos fichiers GGUF/LiteRT personnels.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            installedFiles.forEach { file ->
                val matchedSpec = customModels.firstOrNull { it.fileName == file.name }
                    ?: ModelCatalog.v12Catalog.firstOrNull { it.fileName == file.name }
                    ?: LocalModelSpec(
                        id = "file_${file.name.take(16)}",
                        name = file.name,
                        developer = "Local Disk",
                        family = "GGUF/LiteRT",
                        category = ModelCategory.LLM,
                        sizeMb = (file.length() / (1024L * 1024L)).toInt().coerceAtLeast(1),
                        ramLoadEstimateMb = 250,
                        ramInferenceEstimateMb = 500,
                        tempStorageMb = 200,
                        quantization = "GGUF",
                        license = "Local",
                        sourceUrl = "",
                        fileName = file.name,
                        compatibility = RamCompatibility.RECOMMENDED,
                        tasks = "General text & audio reasoning",
                        runtimeStatus = "Installed on disk",
                        runtimeName = "GGUF Runtime"
                    )

                val isLoaded = activeModel?.modelFile?.absolutePath == file.absolutePath

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isLoaded)
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = matchedSpec.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${file.name} · ${file.length() / (1024 * 1024)} Mo",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            if (isLoaded) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ) {
                                    Text(
                                        text = "EN RAM",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        // Test Result if this card matches
                        if (lastTestResult != null && lastTestResult.modelId == matchedSpec.id) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (lastTestResult.ok) Color(0xFFE8F5E9) else Color(0xFFFFEBEE),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(
                                        text = if (lastTestResult.ok)
                                            "Auto-test OK : ${lastTestResult.tokensGenerated} tokens en ${lastTestResult.latencyMs}ms (${String.format("%.1f", lastTestResult.tokensPerSec)} tok/s) · RAM pic : ${lastTestResult.peakRamMb} Mo"
                                        else "Échec : ${lastTestResult.error}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (lastTestResult.ok) Color(0xFF1B5E20) else Color(0xFFB71C1C)
                                    )
                                    if (lastTestResult.responseText.isNotBlank()) {
                                        Text(
                                            text = "\"${lastTestResult.responseText}\"",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color(0xFF1B5E20)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Actions
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { onDelete(file, matchedSpec.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Supprimer", tint = MaterialTheme.colorScheme.error)
                            }

                            OutlinedButton(
                                onClick = { onSelfTest(matchedSpec, file) },
                                enabled = runningTestForId != matchedSpec.id
                            ) {
                                if (runningTestForId == matchedSpec.id) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Test...")
                                } else {
                                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Auto-test")
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            if (isLoaded) {
                                OutlinedButton(onClick = onUnload) {
                                    Icon(Icons.Default.Eject, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Décharger")
                                }
                            } else {
                                Button(onClick = { onLoad(matchedSpec, file) }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Charger")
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
private fun ImportAndUrlTab(
    onLaunchSafPicker: () -> Unit,
    customName: String,
    onCustomNameChange: (String) -> Unit,
    customEndpoint: String,
    onCustomEndpointChange: (String) -> Unit,
    customSha: String,
    onCustomShaChange: (String) -> Unit,
    customSizeMb: Int,
    onCustomSizeMbChange: (Int) -> Unit,
    onRegisterCustomUrl: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Section 1: SAF Import
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "Importer un modèle personnel (SAF)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Sélectionnez un fichier .gguf, .litertlm, .tflite, .task, .onnx ou .bin depuis le stockage de votre appareil. Le fichier est copié et indexé automatiquement dans l'espace isolé UAO.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onLaunchSafPicker,
                    modifier = Modifier.testTag("saf_import_btn")
                ) {
                    Icon(Icons.Default.FileOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Choisir un fichier (.gguf / .tflite / .bin)")
                }
            }
        }

        // Section 2: Custom HTTPS URL
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Ajouter depuis une URL personnalisée",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Enregistrez un modèle hébergé sur une source HTTPS (ou serveur local PrivateLM) avec empreinte SHA-256 optionnelle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = customName,
                    onValueChange = onCustomNameChange,
                    label = { Text("Nom du modèle") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = customEndpoint,
                    onValueChange = onCustomEndpointChange,
                    label = { Text("URL de téléchargement HTTPS") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = customSha,
                    onValueChange = onCustomShaChange,
                    label = { Text("Empreinte SHA-256 attendue (optionnel, 64 hex)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = customSizeMb.toString(),
                    onValueChange = { it.toIntOrNull()?.let { s -> onCustomSizeMbChange(s) } },
                    label = { Text("Taille approximative (Mo)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Button(
                    onClick = onRegisterCustomUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("register_custom_url_btn")
                ) {
                    Icon(Icons.Default.AddLink, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Enregistrer le modèle distant")
                }
            }
        }
    }
}

@Composable
private fun LocalChatTab(
    activeModel: ActiveLoadedModel?,
    promptInput: String,
    onPromptInputChange: (String) -> Unit,
    promptOutput: String,
    isGenerating: Boolean,
    onCancelGeneration: () -> Unit,
    onSendPrompt: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (activeModel == null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Aucun modèle n'est actuellement chargé en mémoire vive. Rendez-vous dans l'onglet 'Installés' pour charger un modèle en RAM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Modèle actif : ${activeModel.spec.name}",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Architecture : ${activeModel.metadata.architecture} · RAM : ${activeModel.ramAllocatedMb} Mo · Contexte : ${activeModel.contextLimit}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = promptInput,
            onValueChange = onPromptInputChange,
            label = { Text("Prompt audio ou instructions") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 4
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSendPrompt,
                enabled = activeModel != null && !isGenerating && promptInput.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("send_local_prompt_btn")
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Génération…")
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exécuter sur le modèle local")
                }
            }
            if (isGenerating) {
                OutlinedButton(
                    onClick = onCancelGeneration,
                    modifier = Modifier.testTag("cancel_local_prompt_btn")
                ) {
                    Text("Annuler")
                }
            }
        }

        if (promptOutput.isNotBlank()) {
            Text(text = "Réponse du modèle local :", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = promptOutput,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }
}
