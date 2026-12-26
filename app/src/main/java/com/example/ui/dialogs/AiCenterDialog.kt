package com.example.ui.dialogs

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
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
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiCenterDialog(
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var providers by remember { mutableStateOf(AIProviderManager.listProviders(context)) }
    var routingChain by remember { mutableStateOf(AIProviderManager.getRoutingChain(context)) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0: Hub, 1: Editor/LAN, 2: Fallback, 3: Diagnostics

    // Active provider editing state
    var editingProviderId by remember { mutableStateOf<String?>(null) }
    var editDisplayName by remember { mutableStateOf("") }
    var editType by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI_COMPATIBLE) }
    var editLocation by remember { mutableStateOf(ProviderHostLocation.CLOUD_API) }
    var editEndpoint by remember { mutableStateOf("") }
    var editModel by remember { mutableStateOf("") }
    var editApiKey by remember { mutableStateOf("") }
    var editLanHost by remember { mutableStateOf("192.168.1.100") }
    var editLanPort by remember { mutableIntStateOf(11434) }
    var editLanPath by remember { mutableStateOf("/v1/chat/completions") }

    // Test & Diagnostic state
    var testingProviderId by remember { mutableStateOf<String?>(null) }
    var testResultMap by remember { mutableStateOf<Map<String, AiConnectionTestResult>>(emptyMap()) }
    var globalTestingInProgress by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun refreshState() {
        providers = AIProviderManager.listProviders(context)
        routingChain = AIProviderManager.getRoutingChain(context)
    }

    fun startEditing(p: AiProviderProfile) {
        editingProviderId = p.id
        editDisplayName = p.displayName
        editType = p.type
        editLocation = p.hostLocation
        editEndpoint = p.endpointUrl
        editModel = p.modelName
        editApiKey = ""
        selectedTab = 1
    }

    fun startNewCustom() {
        editingProviderId = "new"
        editDisplayName = "New AI Server"
        editType = AiProviderType.CUSTOM_OPENAI_COMPATIBLE
        editLocation = ProviderHostLocation.LAN_SERVER
        editEndpoint = "http://192.168.1.100:11434/v1/chat/completions"
        editModel = "llama3.2"
        editApiKey = ""
        editLanHost = "192.168.1.100"
        editLanPort = 11434
        editLanPath = "/v1/chat/completions"
        selectedTab = 1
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
                                    Icons.Default.Hub,
                                    contentDescription = "AI Center",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "UAO AI Center",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Multi-Providers · LAN Servers · Fallback Hub",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier.testTag("ai_center_close_btn")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Navigation Tabs
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Hub (${providers.size})") },
                        icon = { Icon(Icons.Default.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(if (editingProviderId != null) "Édition" else "Config / LAN") },
                        icon = { Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("Fallback") },
                        icon = { Icon(Icons.Default.AltRoute, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        text = { Text("Diagnostics") },
                        icon = { Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Status Banner if any
                statusMessage?.let { msg ->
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
                                onClick = { statusMessage = null },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Effacer le message", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                // Main Content Body
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (selectedTab) {
                        0 -> ProvidersHubTab(
                            providers = providers,
                            routingChain = routingChain,
                            testingProviderId = testingProviderId,
                            testResultMap = testResultMap,
                            onEdit = { startEditing(it) },
                            onNewCustom = { startNewCustom() },
                            onSetDefault = { p ->
                                AIProviderManager.setDefaultProvider(context, p.id)
                                refreshState()
                                statusMessage = "${p.displayName} défini comme fournisseur actif."
                            },
                            onToggleEnabled = { p, en ->
                                AIProviderManager.setProviderEnabled(context, p.id, en)
                                refreshState()
                            },
                            onTestConnection = { p ->
                                scope.launch {
                                    testingProviderId = p.id
                                    val res = MultiAiHttpClient.testConnection(context, p)
                                    testResultMap = testResultMap + (p.id to res)
                                    testingProviderId = null
                                    refreshState()
                                }
                            },
                            onSelectRoutingSlot = { slotIndex ->
                                selectedTab = 2
                                statusMessage = when (slotIndex) {
                                    1 -> "Sélectionnez le fournisseur principal (créneau 1)."
                                    2 -> "Sélectionnez le fournisseur de secours 1 (créneau 2)."
                                    else -> "Sélectionnez le fournisseur de secours 2 (créneau 3)."
                                }
                            }
                        )
                        1 -> ProviderConfigTab(
                            editingProviderId = editingProviderId,
                            displayName = editDisplayName,
                            onDisplayNameChange = { editDisplayName = it },
                            type = editType,
                            onTypeChange = { editType = it },
                            location = editLocation,
                            onLocationChange = { editLocation = it },
                            endpoint = editEndpoint,
                            onEndpointChange = { editEndpoint = it },
                            model = editModel,
                            onModelChange = { editModel = it },
                            apiKey = editApiKey,
                            onApiKeyChange = { editApiKey = it },
                            lanHost = editLanHost,
                            onLanHostChange = { editLanHost = it },
                            lanPort = editLanPort,
                            onLanPortChange = { editLanPort = it },
                            lanPath = editLanPath,
                            onLanPathChange = { editLanPath = it },
                            onApplyPreset = { preset ->
                                editLanPort = preset.defaultPort
                                editLanPath = preset.path
                                editModel = preset.defaultModel
                                editEndpoint = LanServerPreset.buildEndpoint(editLanHost, preset.defaultPort, preset.path)
                            },
                            onSave = {
                                val resolvedEndpoint = if (editLocation == ProviderHostLocation.LAN_SERVER && editEndpoint.isBlank()) {
                                    LanServerPreset.buildEndpoint(editLanHost, editLanPort, editLanPath)
                                } else editEndpoint

                                val existing = providers.firstOrNull { it.id == editingProviderId }
                                val toSave = existing?.copy(
                                    displayName = editDisplayName,
                                    type = editType,
                                    hostLocation = editLocation,
                                    endpointUrl = resolvedEndpoint,
                                    modelName = editModel,
                                    requiresApiKey = editApiKey.isNotBlank() || editType.defaultRequiresKey
                                ) ?: AiProviderProfile(
                                    id = if (editingProviderId == "new" || editingProviderId == null) "custom_${System.currentTimeMillis() % 100000}" else editingProviderId!!,
                                    displayName = editDisplayName,
                                    type = editType,
                                    endpointUrl = resolvedEndpoint,
                                    modelName = editModel,
                                    isCustom = true,
                                    enabled = true,
                                    hostLocation = editLocation,
                                    requiresApiKey = editApiKey.isNotBlank()
                                )

                                AIProviderManager.saveProvider(
                                    context = context,
                                    profile = toSave,
                                    newApiKey = editApiKey.ifBlank { null }
                                )
                                refreshState()
                                statusMessage = "Configuration de ${toSave.displayName} enregistrée."
                                selectedTab = 0
                            },
                            onCancel = {
                                editingProviderId = null
                                selectedTab = 0
                            },
                            onDelete = { id ->
                                AIProviderManager.deleteCustomProvider(context, id)
                                refreshState()
                                statusMessage = "Fournisseur supprimé."
                                selectedTab = 0
                            }
                        )
                        2 -> FallbackRoutingTab(
                            providers = providers,
                            chain = routingChain,
                            onSaveChain = { newChain ->
                                AIProviderManager.setRoutingChain(context, newChain)
                                refreshState()
                                statusMessage = "Chaîne de secours mise à jour."
                            }
                        )
                        3 -> DiagnosticsTab(
                            providers = providers,
                            globalTesting = globalTestingInProgress,
                            onTestAll = {
                                scope.launch {
                                    globalTestingInProgress = true
                                    val enabled = providers.filter { it.enabled }
                                    enabled.forEach { p ->
                                        testingProviderId = p.id
                                        val res = MultiAiHttpClient.testConnection(context, p)
                                        testResultMap = testResultMap + (p.id to res)
                                    }
                                    testingProviderId = null
                                    globalTestingInProgress = false
                                    refreshState()
                                }
                            },
                            onResetQuotas = {
                                AIProviderManager.resetQuotasAndDiagnostics(context)
                                refreshState()
                                statusMessage = "Quotas et diagnostics réinitialisés."
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProvidersHubTab(
    providers: List<AiProviderProfile>,
    routingChain: AiRoutingChainConfig,
    testingProviderId: String?,
    testResultMap: Map<String, AiConnectionTestResult>,
    onEdit: (AiProviderProfile) -> Unit,
    onNewCustom: () -> Unit,
    onSetDefault: (AiProviderProfile) -> Unit,
    onToggleEnabled: (AiProviderProfile, Boolean) -> Unit,
    onTestConnection: (AiProviderProfile) -> Unit,
    onSelectRoutingSlot: (Int) -> Unit = {}
) {
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Active Routing Summary Card
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "Chaîne de routage active",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val p1 = providers.firstOrNull { it.id == routingChain.primaryId }?.displayName ?: routingChain.primaryId
                    val b1 = providers.firstOrNull { it.id == routingChain.backup1Id }?.displayName ?: (routingChain.backup1Id ?: "Aucun")
                    val b2 = providers.firstOrNull { it.id == routingChain.backup2Id }?.displayName ?: (routingChain.backup2Id ?: "Aucun")

                    AssistChip(
                        onClick = { onSelectRoutingSlot(1) },
                        label = { Text("1. $p1", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("routing_slot_1_chip")
                    )
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                    AssistChip(
                        onClick = { onSelectRoutingSlot(2) },
                        label = { Text("2. $b1", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("routing_slot_2_chip")
                    )
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(14.dp))
                    AssistChip(
                        onClick = { onSelectRoutingSlot(3) },
                        label = { Text("3. $b2", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("routing_slot_3_chip")
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Fournisseurs configurés (${providers.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            FilledTonalButton(
                onClick = onNewCustom,
                modifier = Modifier.testTag("add_custom_provider_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Ajouter Serveur / LAN", style = MaterialTheme.typography.labelMedium)
            }
        }

        providers.forEach { provider ->
            ProviderCard(
                provider = provider,
                isTesting = testingProviderId == provider.id,
                testResult = testResultMap[provider.id],
                onEdit = { onEdit(provider) },
                onSetDefault = { onSetDefault(provider) },
                onToggleEnabled = { onToggleEnabled(provider, it) },
                onTest = { onTestConnection(provider) }
            )
        }
    }
}

@Composable
private fun ProviderCard(
    provider: AiProviderProfile,
    isTesting: Boolean,
    testResult: AiConnectionTestResult?,
    onEdit: () -> Unit,
    onSetDefault: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("provider_card_${provider.id}"),
        colors = CardDefaults.cardColors(
            containerColor = if (provider.isDefault)
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Row 1: Name, status chips, switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = provider.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (provider.isDefault) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ) {
                            Text(
                                text = "ACTIF",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Switch(
                    checked = provider.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("toggle_${provider.id}")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Badges: Location, Model, Verification Status
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Location badge
                val locColor = when (provider.hostLocation) {
                    ProviderHostLocation.CLOUD_API -> MaterialTheme.colorScheme.secondary
                    ProviderHostLocation.LAN_SERVER -> MaterialTheme.colorScheme.tertiary
                    ProviderHostLocation.LOCAL_DEVICE -> MaterialTheme.colorScheme.primary
                }
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = locColor.copy(alpha = 0.15f),
                    contentColor = locColor
                ) {
                    Text(
                        text = provider.hostLocation.label,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Model badge
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = provider.modelName,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Verified connection badge
                if (provider.verifiedConnected) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFF2E7D32).copy(alpha = 0.15f),
                        contentColor = Color(0xFF2E7D32)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(12.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "Vérifié ${provider.lastLatencyMs?.let { "${it}ms" } ?: ""}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f),
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        Text(
                            text = "Non vérifié",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Endpoint & error preview
            Text(
                text = provider.endpointUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Test diagnostic message if available
            testResult?.let { res ->
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (res.ok) Color(0xFFE8F5E9) else Color(0xFFFFEBEE),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = res.diagnosticMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (res.ok) Color(0xFF1B5E20) else Color(0xFFB71C1C),
                        modifier = Modifier.padding(8.dp)
                    )
                }
            } ?: provider.lastError?.let { err ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Dernière erreur : $err",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!provider.isDefault) {
                    TextButton(onClick = onSetDefault) {
                        Text("Définir Actif", style = MaterialTheme.typography.labelMedium)
                    }
                }

                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("edit_${provider.id}")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Configurer", style = MaterialTheme.typography.labelMedium)
                }

                Spacer(modifier = Modifier.width(8.dp))

                Button(
                    onClick = onTest,
                    enabled = !isTesting,
                    modifier = Modifier.testTag("test_btn_${provider.id}")
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test...", style = MaterialTheme.typography.labelMedium)
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Tester", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderConfigTab(
    editingProviderId: String?,
    displayName: String,
    onDisplayNameChange: (String) -> Unit,
    type: AiProviderType,
    onTypeChange: (AiProviderType) -> Unit,
    location: ProviderHostLocation,
    onLocationChange: (ProviderHostLocation) -> Unit,
    endpoint: String,
    onEndpointChange: (String) -> Unit,
    model: String,
    onModelChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    lanHost: String,
    onLanHostChange: (String) -> Unit,
    lanPort: Int,
    onLanPortChange: (Int) -> Unit,
    lanPath: String,
    onLanPathChange: (String) -> Unit,
    onApplyPreset: (LanServerPreset) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDelete: (String) -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = if (editingProviderId == "new") "Ajouter un Fournisseur / Serveur LAN" else "Configuration de $displayName",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        // Location Selector (Cloud vs LAN vs Localhost)
        Text(text = "Localisation du serveur", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ProviderHostLocation.entries.forEach { loc ->
                FilterChip(
                    selected = location == loc,
                    onClick = { onLocationChange(loc) },
                    label = { Text(loc.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // LAN Presets if LAN selected
        if (location == ProviderHostLocation.LAN_SERVER || location == ProviderHostLocation.LOCAL_DEVICE) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Presets Serveurs Locaux (Ollama, LM Studio, LocalAI)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SuggestionChip(
                            onClick = { onApplyPreset(LanServerPreset.OLLAMA) },
                            label = { Text("Ollama (:11434)") }
                        )
                        SuggestionChip(
                            onClick = { onApplyPreset(LanServerPreset.LM_STUDIO) },
                            label = { Text("LM Studio (:1234)") }
                        )
                        SuggestionChip(
                            onClick = { onApplyPreset(LanServerPreset.LOCAL_AI) },
                            label = { Text("LocalAI (:8080)") }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = lanHost,
                            onValueChange = onLanHostChange,
                            label = { Text("IP Hôte / Nom d'hôte") },
                            modifier = Modifier.weight(1.8f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = lanPort.toString(),
                            onValueChange = { str -> str.toIntOrNull()?.let { onLanPortChange(it) } },
                            label = { Text("Port") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                }
            }
        }

        // Display Name
        OutlinedTextField(
            value = displayName,
            onValueChange = onDisplayNameChange,
            label = { Text("Nom affiché") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        // Endpoint URL
        OutlinedTextField(
            value = endpoint,
            onValueChange = onEndpointChange,
            label = { Text("URL Endpoint complet") },
            placeholder = { Text("http://192.168.1.100:11434/v1/chat/completions") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        // Model ID
        OutlinedTextField(
            value = model,
            onValueChange = onModelChange,
            label = { Text("Identifiant du modèle (Model ID)") },
            placeholder = { Text("ex. llama3.2, gpt-4o-mini, qwen2.5:1.5b") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        // API Key (Keystore encrypted)
        OutlinedTextField(
            value = apiKey,
            onValueChange = onApiKeyChange,
            label = { Text("Clé API (Optionnelle si serveur local)") },
            placeholder = { Text("Laissez vide pour conserver la clé chiffrée actuelle") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            trailingIcon = {
                Icon(Icons.Default.Lock, contentDescription = "Keystore Encrypted", tint = MaterialTheme.colorScheme.primary)
            }
        )
        Text(
            text = "Les clés API sont chiffrées localement dans Android Keystore (AES-256-GCM) et ne quittent jamais votre appareil.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (editingProviderId != null && editingProviderId != "new") {
                TextButton(
                    onClick = { onDelete(editingProviderId) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Supprimer")
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCancel) {
                    Text("Annuler")
                }
                Button(
                    onClick = onSave,
                    modifier = Modifier.testTag("save_provider_btn")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Enregistrer")
                }
            }
        }
    }
}

@Composable
private fun FallbackRoutingTab(
    providers: List<AiProviderProfile>,
    chain: AiRoutingChainConfig,
    onSaveChain: (AiRoutingChainConfig) -> Unit
) {
    var primaryId by remember { mutableStateOf(chain.primaryId) }
    var backup1Id by remember { mutableStateOf(chain.backup1Id ?: "") }
    var backup2Id by remember { mutableStateOf(chain.backup2Id ?: "") }
    var allowPaidFallback by remember { mutableStateOf(chain.allowPaidFallback) }

    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Gestionnaire de Secours (Fallback Routing)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Configurez jusqu'à 3 niveaux de secours automatique en cas d'échec réseau, de quota dépassé ou de timeout sur le fournisseur principal.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Level 1: Primary
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("1. Fournisseur Principal", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                providers.forEach { p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { primaryId = p.id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = primaryId == p.id, onClick = { primaryId = p.id })
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(p.displayName, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Level 2: Backup 1
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("2. Premier Secours (Backup 1)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { backup1Id = "" }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = backup1Id.isEmpty(), onClick = { backup1Id = "" })
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Aucun", style = MaterialTheme.typography.bodyMedium)
                }
                providers.filter { it.id != primaryId }.forEach { p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { backup1Id = p.id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = backup1Id == p.id, onClick = { backup1Id = p.id })
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(p.displayName, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Level 3: Backup 2
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("3. Deuxième Secours (Backup 2)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { backup2Id = "" }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = backup2Id.isEmpty(), onClick = { backup2Id = "" })
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Aucun", style = MaterialTheme.typography.bodyMedium)
                }
                providers.filter { it.id != primaryId && it.id != backup1Id }.forEach { p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { backup2Id = p.id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = backup2Id == p.id, onClick = { backup2Id = p.id })
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(p.displayName, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Autoriser le repli payant", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text("Permet de basculer vers une API externe payante si les modèles gratuits/locaux échouent", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = allowPaidFallback, onCheckedChange = { allowPaidFallback = it })
        }

        Button(
            onClick = {
                onSaveChain(
                    AiRoutingChainConfig(
                        primaryId = primaryId,
                        backup1Id = backup1Id.ifBlank { null },
                        backup2Id = backup2Id.ifBlank { null },
                        allowPaidFallback = allowPaidFallback
                    )
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("save_fallback_chain_btn")
        ) {
            Icon(Icons.Default.Check, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text("Appliquer la chaîne de secours")
        }
    }
}

@Composable
private fun DiagnosticsTab(
    providers: List<AiProviderProfile>,
    globalTesting: Boolean,
    onTestAll: () -> Unit,
    onResetQuotas: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Surveillance & Diagnostics Globaux",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        Button(
            onClick = onTestAll,
            enabled = !globalTesting,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("test_all_providers_btn")
        ) {
            if (globalTesting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Test de connectivité en cours...")
            } else {
                Icon(Icons.Default.Speed, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Tester tous les fournisseurs activés")
            }
        }

        providers.forEach { p ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(p.displayName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = if (p.verifiedConnected) "CONNECTÉ" else if (p.enabled) "NON VÉRIFIÉ" else "DÉSACTIVÉ",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (p.verifiedConnected) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Requêtes : ${p.usageRequests} · Latence : ${p.lastLatencyMs?.let { "${it}ms" } ?: "N/A"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    p.lastError?.let { err ->
                        Text(
                            text = "Erreur : $err",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onResetQuotas,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text("Réinitialiser compteurs et erreurs")
        }
    }
}
