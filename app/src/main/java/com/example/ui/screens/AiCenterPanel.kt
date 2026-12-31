package com.example.ui.screens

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.*
import com.example.core.models.ModuleType
import com.example.ui.components.AnimatedAiSparkleIcon
import com.example.ui.components.AnimatedPulseDot
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Full-featured AI Center (Centre IA) exposing:
 * - Strict offline lock & Local GGUF priority
 * - Custom API Endpoint creator with live model auto-discovery (/v1/models, /api/tags)
 * - PrivateLM Android local runner compatibility & localhost multi-port scanner
 * - Routing chain (Primary -> Backup 1 -> Backup 2 + paid fallback guard)
 * - Global prompt / temperature / tokens / timeout + Keystore AES-256-GCM vault
 * - Cloud privacy consents & per-provider quotas/latency diagnostics
 */
@Composable
fun AiCenterPanel(
    onMessage: (String) -> Unit,
    onOpenLlmCenter: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var refreshTick by remember { mutableIntStateOf(0) }
    val providers = remember(refreshTick) { AIProviderManager.listProviders(context) }
    var globalCfg by remember(refreshTick) { mutableStateOf(AIProviderManager.getGlobalConfig(context)) }
    var routingChain by remember(refreshTick) { mutableStateOf(AIProviderManager.getRoutingChain(context)) }
    var consent by remember(refreshTick) { mutableStateOf(AIProviderManager.getConsentState(context)) }
    val usage = remember(refreshTick) { AiUsageTracker.snapshot(context) }
    val activeGguf by LocalLlmRuntimeEngine.activeModel.collectAsState()

    // PrivateLM scanner state
    var scanningPrivateLm by remember { mutableStateOf(false) }
    var privateLmReport by remember { mutableStateOf<PrivateLmProbeReport?>(null) }
    var privateLmPortDraft by remember(refreshTick) { mutableStateOf(globalCfg.privateLmPreferredPort.toString()) }
    var privateLmModelDraft by remember { mutableStateOf(LanServerPreset.PRIVATELM.defaultModel) }

    // Custom API creator + Auto-discovery state
    var customName by remember { mutableStateOf("") }
    var customType by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI_COMPATIBLE) }
    var customEndpoint by remember { mutableStateOf("https://api.openai.com/v1/chat/completions") }
    var customModel by remember { mutableStateOf("gpt-4o-mini") }
    var customApiKey by remember { mutableStateOf("") }
    var customPriority by remember { mutableStateOf("2") }
    var customQuota by remember { mutableStateOf("200") }
    var discoveringModels by remember { mutableStateOf(false) }
    var discoveredModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var discoveryStatus by remember { mutableStateOf<String?>(null) }

    // Free-quota directory filters
    var freeSiteCategory by remember { mutableStateOf(FreeQuotaCategory.ALL) }
    var freeSiteSearch by remember { mutableStateOf("") }

    // Provider actions
    var testingProviderId by remember { mutableStateOf<String?>(null) }
    var editingSecretSlot by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editingIsProvider by remember { mutableStateOf(true) }
    var keyDraft by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live AI Center Status & Mode Lock
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth().testTag("ai_center_header_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AnimatedAiSparkleIcon(
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    size = 18.dp
                                )
                                Text(
                                    "Centre IA · Routage, API Perso & PrivateLM",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AnimatedPulseDot(
                                    color = if (globalCfg.strictOfflineMode) MaterialTheme.colorScheme.primary else NominalGreen,
                                    size = 7.dp
                                )
                                Text(
                                    "Requêtes : ${usage.requestCount} · In ${usage.inputChars} / Out ${usage.outputChars} · GGUF : ${activeGguf?.spec?.name ?: "Aucun"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = onOpenLlmCenter,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ai_center_open_llm_button")
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Centre LLM")
                        }
                    }

                    // Quick 1-tap AI Routing Presets (Mode A ↔ Mode B ↔ Auto ↔ Hors-Ligne)
                    val resolvedMode = globalCfg.resolvedPreferredMode()
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = resolvedMode == AiPreferredMode.OFFLINE_ONLY,
                                onClick = {
                                    globalCfg = globalCfg.copy(
                                        strictOfflineMode = true,
                                        useLoadedLocalGgufFirst = true,
                                        preferredMode = AiPreferredMode.OFFLINE_ONLY.id
                                    )
                                    AIProviderManager.setGlobalConfig(context, globalCfg)
                                    refreshTick++
                                    statusBanner = "Mode Hors-Ligne Strict actif : 0 appel cloud."
                                },
                                leadingIcon = { Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text("Hors-Ligne Strict", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("ai_center_preset_offline")
                            )
                        }
                        item {
                            FilterChip(
                                selected = resolvedMode == AiPreferredMode.LOCAL_FIRST,
                                onClick = {
                                    globalCfg = globalCfg.copy(
                                        strictOfflineMode = false,
                                        useLoadedLocalGgufFirst = true,
                                        preferredMode = AiPreferredMode.LOCAL_FIRST.id
                                    )
                                    AIProviderManager.setGlobalConfig(context, globalCfg)
                                    refreshTick++
                                    statusBanner = "Mode B (Local GGUF) prioritaire actif."
                                },
                                leadingIcon = { Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text("Mode B · Local d'abord", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("ai_center_preset_gguf")
                            )
                        }
                        item {
                            FilterChip(
                                selected = resolvedMode == AiPreferredMode.API_FIRST,
                                onClick = {
                                    globalCfg = globalCfg.copy(
                                        strictOfflineMode = false,
                                        useLoadedLocalGgufFirst = false,
                                        preferredMode = AiPreferredMode.API_FIRST.id
                                    )
                                    AIProviderManager.setGlobalConfig(context, globalCfg)
                                    refreshTick++
                                    statusBanner = "Mode A (API SSE Streaming) prioritaire actif."
                                },
                                leadingIcon = { Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text("Mode A · API d'abord", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("ai_center_preset_hybrid")
                            )
                        }
                        item {
                            FilterChip(
                                selected = resolvedMode == AiPreferredMode.AUTO,
                                onClick = {
                                    globalCfg = globalCfg.copy(
                                        strictOfflineMode = false,
                                        useLoadedLocalGgufFirst = true,
                                        preferredMode = AiPreferredMode.AUTO.id
                                    )
                                    AIProviderManager.setGlobalConfig(context, globalCfg)
                                    refreshTick++
                                    statusBanner = "Mode Auto Hybride actif (GGUF puis API ou DSP)."
                                },
                                leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp)) },
                                label = { Text("Auto Hybride", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("ai_center_preset_auto")
                            )
                        }
                    }

                    AiCenterSwitchRow(
                        title = "Mode Hors-Ligne Strict (0 Cloud)",
                        subtitle = "Bloque tout appel cloud externe ; autorise uniquement GGUF local, PrivateLM (127.0.0.1) et DSP natif.",
                        checked = globalCfg.strictOfflineMode,
                        tag = "ai_center_strict_offline_switch"
                    ) { enabled ->
                        globalCfg = globalCfg.copy(
                            strictOfflineMode = enabled,
                            preferredMode = if (enabled) AiPreferredMode.OFFLINE_ONLY.id else AiPreferredMode.AUTO.id
                        )
                        AIProviderManager.setGlobalConfig(context, globalCfg)
                        refreshTick++
                        statusBanner = if (enabled) "Mode strict hors-ligne activé." else "Mode hybride autorisé (selon consentement)."
                    }

                    AiCenterSwitchRow(
                        title = "Priorité au modèle GGUF chargé localement",
                        subtitle = "Si un modèle GGUF est actif dans le Centre LLM, l'utiliser avant les APIs HTTP.",
                        checked = globalCfg.useLoadedLocalGgufFirst,
                        tag = "ai_center_gguf_first_switch"
                    ) { enabled ->
                        globalCfg = globalCfg.copy(useLoadedLocalGgufFirst = enabled)
                        AIProviderManager.setGlobalConfig(context, globalCfg)
                        refreshTick++
                    }

                    AiCenterSwitchRow(
                        title = "Bascule bidirectionnelle automatique (Mode A ↔ Mode B)",
                        subtitle = "Si le mode choisi échoue (réseau coupé ou RAM limitée), bascule vers l'autre mode puis DSP natif.",
                        checked = globalCfg.allowCrossModeFallback,
                        tag = "ai_center_cross_fallback_switch"
                    ) { enabled ->
                        globalCfg = globalCfg.copy(allowCrossModeFallback = enabled)
                        AIProviderManager.setGlobalConfig(context, globalCfg)
                        refreshTick++
                    }
                }
            }
        }

        statusBanner?.takeIf { it.isNotBlank() }?.let { msg ->
            item {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        // 2. Official Integrated PrivateLM Auto-Bridge & Android Network Authority Card
        item {
            val bridgeStatus by PrivateLmAutoBridge.status.collectAsState()
            val bridgeTint = when {
                bridgeStatus.isConnected -> NominalGreen
                bridgeStatus.state == PrivateLmConnectionState.ERROR -> MaterialTheme.colorScheme.error
                else -> PeakAmber
            }
            val hasInternet = remember(context) {
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.INTERNET
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            val hasNetState = remember(context) {
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.ACCESS_NETWORK_STATE
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            val authorityLine = remember(hasInternet, hasNetState) {
                PrivateLmAutoBridge.explainNetworkAuthority(hasInternet, hasNetState)
            }
            LaunchedEffect(bridgeStatus.isConnected, bridgeStatus.port, bridgeStatus.activeModel) {
                if (bridgeStatus.isConnected && bridgeStatus.port != null) {
                    privateLmPortDraft = bridgeStatus.port.toString()
                    if (bridgeStatus.activeModel.isNotBlank()) privateLmModelDraft = bridgeStatus.activeModel
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.2.dp, bridgeTint.copy(alpha = if (bridgeStatus.isConnected) 0.55f else 0.35f), RoundedCornerShape(14.dp))
                    .testTag("ai_center_privatelms_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "Passerelle Officielle PrivateLM",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Auto-connexion transparente dès le démarrage de PrivateLM sur cet appareil (127.0.0.1).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = bridgeTint.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                AnimatedPulseDot(color = bridgeTint, size = 7.dp)
                                Text(
                                    text = if (bridgeStatus.isConnected) "Connecté :${bridgeStatus.port}" else bridgeStatus.state.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = bridgeTint
                                )
                            }
                        }
                    }

                    // Live status & latency diagnostic
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = bridgeTint.copy(alpha = 0.08f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = bridgeStatus.diagnosticMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = bridgeTint,
                                fontWeight = FontWeight.Medium
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (hasInternet && hasNetState) Icons.Default.VerifiedUser else Icons.Default.WarningAmber,
                                    contentDescription = null,
                                    tint = if (hasInternet && hasNetState) NominalGreen else PeakAmber,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = authorityLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    AiCenterSwitchRow(
                        title = "Auto-connexion PrivateLM en arrière-plan",
                        subtitle = "Détecte et active automatiquement la passerelle locale dès qu'un serveur démarre.",
                        checked = bridgeStatus.autoConnectEnabled,
                        tag = "privatelms_auto_connect_switch"
                    ) { enabled ->
                        PrivateLmAutoBridge.setAutoConnectEnabled(context, enabled)
                        statusBanner = if (enabled) {
                            "Auto-connexion PrivateLM activée : UAO surveille 127.0.0.1 automatiquement."
                        } else {
                            "Auto-connexion PrivateLM en pause."
                        }
                    }

                    // Model chips discovered automatically
                    val allModels = remember(bridgeStatus.discoveredModels, privateLmReport?.discoveredModels) {
                        (bridgeStatus.discoveredModels + privateLmReport?.discoveredModels.orEmpty()).distinct()
                    }
                    if (allModels.isNotEmpty()) {
                        Text(
                            "Modèles PrivateLM détectés (${allModels.size}) :",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(allModels) { mName ->
                                val selected = bridgeStatus.activeModel == mName || privateLmModelDraft == mName
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        privateLmModelDraft = mName
                                        PrivateLmAutoBridge.selectActiveModel(context, mName)
                                        refreshTick++
                                        statusBanner = "Modèle PrivateLM actif : $mName"
                                    },
                                    label = { Text(mName, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = privateLmPortDraft,
                            onValueChange = { privateLmPortDraft = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("Port local") },
                            singleLine = true,
                            modifier = Modifier.weight(0.34f).testTag("privatelms_port_input")
                        )
                        OutlinedTextField(
                            value = privateLmModelDraft,
                            onValueChange = { privateLmModelDraft = it },
                            label = { Text("Modèle PrivateLM") },
                            singleLine = true,
                            modifier = Modifier.weight(0.66f).testTag("privatelms_model_input")
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                scanningPrivateLm = true
                                scope.launch {
                                    val live = PrivateLmAutoBridge.probeAndConnectNow(context, autoActivateProvider = true)
                                    val report = MultiAiHttpClient.probePrivateLmPorts()
                                    privateLmReport = report
                                    scanningPrivateLm = false
                                    if (live.port != null) {
                                        privateLmPortDraft = live.port.toString()
                                        if (live.activeModel.isNotBlank()) privateLmModelDraft = live.activeModel
                                    }
                                    refreshTick++
                                    statusBanner = live.diagnosticMessage
                                }
                            },
                            enabled = !scanningPrivateLm,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("privatelms_scan_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (scanningPrivateLm) "Scan…" else "Reconnecter", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = {
                                val port = privateLmPortDraft.toIntOrNull()?.coerceIn(1, 65535) ?: 8080
                                val saved = AIProviderManager.upsertPrivateLmProvider(
                                    context = context,
                                    port = port,
                                    modelName = privateLmModelDraft.ifBlank { LanServerPreset.PRIVATELM.defaultModel },
                                    setAsDefault = true
                                )
                                refreshTick++
                                val note = "PrivateLM configuré (${saved.endpointUrl}, modèle=${saved.modelName}) comme moteur principal."
                                statusBanner = note
                                onMessage(note)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("privatelms_activate_button")
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Forcer ce port", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // 2B. Extensive Free-Quota & Free-Local AI Sites Directory
        item {
            val filteredFreeSites = remember(freeSiteCategory, freeSiteSearch) {
                val q = freeSiteSearch.trim().lowercase(Locale.ROOT)
                FreeQuotaAiCatalog.entries.filter { entry ->
                    val catOk = freeSiteCategory == FreeQuotaCategory.ALL || entry.category == freeSiteCategory
                    val qOk = q.isEmpty() ||
                        entry.name.lowercase(Locale.ROOT).contains(q) ||
                        entry.quotaSummary.lowercase(Locale.ROOT).contains(q) ||
                        entry.suggestedModel.lowercase(Locale.ROOT).contains(q) ||
                        entry.signupHint.lowercase(Locale.ROOT).contains(q)
                    catOk && qOk
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .testTag("ai_center_free_quota_sites_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Sites & APIs IA à Quota Gratuit (${FreeQuotaAiCatalog.entries.size} sources)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Pré-remplissez n'importe quel fournisseur gratuit compatible OpenAI ou serveur local en 1 clic (0 % Gemini / 0 % Firebase).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = freeSiteSearch,
                        onValueChange = { freeSiteSearch = it },
                        placeholder = { Text("Filtrer (Groq, OpenRouter, Mistral, HuggingFace, Local…)…") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("free_quota_search_input")
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(FreeQuotaCategory.entries, key = { it.name }) { cat ->
                            FilterChip(
                                selected = freeSiteCategory == cat,
                                onClick = { freeSiteCategory = cat },
                                label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filteredFreeSites, key = { it.id }) { site ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .width(268.dp)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        site.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        site.quotaSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NominalGreen,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "Modèle : ${site.suggestedModel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${if (site.requiresApiKey) "Clé gratuite : " else "Local : "}${site.signupHint}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    FilledTonalButton(
                                        onClick = {
                                            customName = site.name
                                            customType = site.providerType
                                            customEndpoint = site.endpointUrl
                                            customModel = site.suggestedModel
                                            customQuota = site.suggestedQuotaLimit.toString()
                                            discoveredModels = emptyList()
                                            discoveryStatus = null
                                            statusBanner = "Preset « ${site.name} » chargé dans le formulaire ci-dessous.${if (site.requiresApiKey) " Ajoutez votre clé API (${site.signupHint}) puis enregistrez." else " Prêt à enregistrer sans clé !"}"
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("use_free_site_${site.id}")
                                    ) {
                                        Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Utiliser ce site")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Unlimited Custom API Endpoints + Auto Model Discovery
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .testTag("ai_center_custom_api_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "APIs Personnalisées Illimitées (∞) & Découverte Auto",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Ajoutez un nombre illimité d'endpoints OpenAI-compatibles, Ollama, LM Studio, PrivateLM ou Anthropic, puis cliquez sur « Découvrir ».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(
                            listOf(
                                Triple("Custom OpenAI", AiProviderType.CUSTOM_OPENAI_COMPATIBLE, "https://api.example.com/v1/chat/completions"),
                                Triple("PrivateLM", AiProviderType.LOCAL_SERVER, "http://127.0.0.1:8080/v1/chat/completions"),
                                Triple("Ollama", AiProviderType.LOCAL_SERVER, "http://127.0.0.1:11434/v1/chat/completions"),
                                Triple("LM Studio", AiProviderType.LOCAL_SERVER, "http://127.0.0.1:1234/v1/chat/completions"),
                                Triple("DeepSeek", AiProviderType.DEEPSEEK, AiProviderType.DEEPSEEK.defaultEndpoint),
                                Triple("Anthropic", AiProviderType.ANTHROPIC, AiProviderType.ANTHROPIC.defaultEndpoint)
                            )
                        ) { (label, t, ep) ->
                            FilterChip(
                                selected = customEndpoint.equals(ep, ignoreCase = true),
                                onClick = {
                                    customType = t
                                    customEndpoint = ep
                                    customModel = t.defaultModel
                                    if (customName.isBlank()) customName = label
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text("Nom du fournisseur (ex: Mon Serveur / Groq / OpenRouter)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("custom_api_name_input")
                    )

                    OutlinedTextField(
                        value = customEndpoint,
                        onValueChange = { customEndpoint = it },
                        label = { Text("URL Endpoint (base ou /v1/chat/completions)") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    customEndpoint = MultiAiHttpClient.normalizeChatCompletionsEndpoint(customEndpoint, customType)
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = "Normaliser l'URL")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("custom_api_endpoint_input")
                    )

                    OutlinedTextField(
                        value = customApiKey,
                        onValueChange = { customApiKey = it },
                        label = { Text("Clé API (chiffrée Keystore AES-256-GCM, optionnelle en local)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("custom_api_key_input")
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = customModel,
                            onValueChange = { customModel = it },
                            label = { Text("ID Modèle") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("custom_api_model_input")
                        )
                        FilledTonalButton(
                            onClick = {
                                discoveringModels = true
                                discoveryStatus = null
                                scope.launch {
                                    val res = MultiAiHttpClient.discoverModels(
                                        endpointUrl = customEndpoint,
                                        apiKey = customApiKey
                                    )
                                    discoveringModels = false
                                    discoveredModels = res.models
                                    discoveryStatus = res.diagnosticMessage
                                    if (res.ok && res.models.isNotEmpty()) {
                                        customModel = res.models.first()
                                    }
                                    statusBanner = res.diagnosticMessage
                                }
                            },
                            enabled = !discoveringModels && (customEndpoint.startsWith("http://") || customEndpoint.startsWith("https://")),
                            modifier = Modifier.heightIn(min = 52.dp).testTag("custom_api_discover_button")
                        ) {
                            Icon(Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (discoveringModels) "Scan…" else "Découvrir")
                        }
                    }

                    discoveryStatus?.let { msg ->
                        Text(
                            msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (discoveredModels.isNotEmpty()) NominalGreen else PeakAmber
                        )
                    }

                    if (discoveredModels.isNotEmpty()) {
                        Text(
                            "Modèles découverts (${discoveredModels.size}) — appuyer pour sélectionner :",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(discoveredModels) { discovered ->
                                FilterChip(
                                    selected = customModel == discovered,
                                    onClick = { customModel = discovered },
                                    label = { Text(discovered, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = customPriority,
                            onValueChange = { customPriority = it.filter { ch -> ch.isDigit() }.take(3) },
                            label = { Text("Priorité") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = customQuota,
                            onValueChange = { customQuota = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("Quota req (0=∞)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Button(
                        onClick = {
                            val normalizedUrl = MultiAiHttpClient.normalizeChatCompletionsEndpoint(customEndpoint, customType)
                            val saved = AIProviderManager.createCustomProvider(
                                context = context,
                                displayName = customName.ifBlank { customType.label },
                                endpointUrl = normalizedUrl,
                                modelName = customModel.ifBlank { customType.defaultModel },
                                apiKey = customApiKey.takeIf { it.isNotBlank() },
                                requiresApiKey = customApiKey.isNotBlank() || (customType.defaultRequiresKey && !AIRouter.isLocalEndpoint(normalizedUrl)),
                                type = customType,
                                priority = customPriority.toIntOrNull()?.coerceIn(1, 999) ?: 2,
                                timeoutMs = globalCfg.defaultTimeoutMs,
                                quotaLimitRequests = customQuota.toIntOrNull()?.coerceAtLeast(0) ?: 200,
                                temperature = globalCfg.defaultTemperature,
                                maxTokens = globalCfg.defaultMaxTokens,
                                setAsDefault = true
                            )
                            refreshTick++
                            customApiKey = ""
                            val note = "API « ${saved.displayName} » enregistrée (${saved.modelName}) et définie par défaut."
                            statusBanner = note
                            onMessage(note)
                        },
                        enabled = customEndpoint.startsWith("http://") || customEndpoint.startsWith("https://"),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("custom_api_save_button")
                    ) {
                        Icon(Icons.Default.AddCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Enregistrer & activer l'API personnalisée")
                    }
                }
            }
        }

        // 4. Global Inference Parameters & Prompt
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paramètres Globaux d'Inférence & Prompt Système",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(AiSystemPromptPresets.entries, key = { it.id }) { preset ->
                            AssistChip(
                                onClick = {
                                    globalCfg = globalCfg.copy(globalSystemPrompt = preset.prompt)
                                    statusBanner = "Prompt système « ${preset.label} » chargé."
                                },
                                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = globalCfg.globalSystemPrompt,
                        onValueChange = { globalCfg = globalCfg.copy(globalSystemPrompt = it) },
                        label = { Text("System Prompt Global IA") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("ai_center_global_prompt")
                    )
                    Text(
                        "Température par défaut : ${"%.2f".format(Locale.US, globalCfg.defaultTemperature)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = globalCfg.defaultTemperature,
                        onValueChange = { globalCfg = globalCfg.copy(defaultTemperature = it) },
                        valueRange = 0f..1.5f
                    )
                    Text(
                        "Max Tokens par réponse : ${globalCfg.defaultMaxTokens}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = globalCfg.defaultMaxTokens.toFloat(),
                        onValueChange = { globalCfg = globalCfg.copy(defaultMaxTokens = it.toInt()) },
                        valueRange = 128f..4096f
                    )
                    Text(
                        "Timeout HTTP : ${globalCfg.defaultTimeoutMs / 1000} s",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = (globalCfg.defaultTimeoutMs / 1000f),
                        onValueChange = { globalCfg = globalCfg.copy(defaultTimeoutMs = it.toLong() * 1000L) },
                        valueRange = 3f..60f
                    )
                    FilledTonalButton(
                        onClick = {
                            AIProviderManager.setGlobalConfig(context, globalCfg)
                            refreshTick++
                            statusBanner = "Paramètres globaux IA enregistrés."
                            onMessage("Paramètres globaux IA enregistrés")
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_center_save_global_button")
                    ) {
                        Text("Enregistrer les paramètres globaux IA")
                    }
                }
            }
        }

        // 5. Routing Chain & Quotas
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Chaîne de Routage (Primaire → Backup 1 → Backup 2)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    val primName = providers.firstOrNull { it.id == routingChain.primaryId }?.displayName ?: routingChain.primaryId
                    val b1Name = providers.firstOrNull { it.id == routingChain.backup1Id }?.displayName ?: (routingChain.backup1Id ?: "Aucun")
                    val b2Name = providers.firstOrNull { it.id == routingChain.backup2Id }?.displayName ?: (routingChain.backup2Id ?: "Aucun")
                    Text(
                        "Chaîne active : $primName → $b1Name → $b2Name (+ fallback multi-fournisseurs illimité)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text("1 · Primaire :", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(providers, key = { "prim_${it.id}" }) { p ->
                            FilterChip(
                                selected = routingChain.primaryId == p.id,
                                onClick = {
                                    val next = routingChain.copy(primaryId = p.id)
                                    AIProviderManager.setRoutingChain(context, next)
                                    routingChain = next
                                    refreshTick++
                                },
                                label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Text("2 · Fallback Backup 1 :", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = routingChain.backup1Id == null,
                                onClick = {
                                    val next = routingChain.copy(backup1Id = null)
                                    AIProviderManager.setRoutingChain(context, next)
                                    routingChain = next
                                    refreshTick++
                                },
                                label = { Text("Aucun", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        items(providers.filter { it.id != routingChain.primaryId }, key = { "b1_${it.id}" }) { p ->
                            FilterChip(
                                selected = routingChain.backup1Id == p.id,
                                onClick = {
                                    val next = routingChain.copy(backup1Id = p.id)
                                    AIProviderManager.setRoutingChain(context, next)
                                    routingChain = next
                                    refreshTick++
                                },
                                label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Text("3 · Fallback Backup 2 :", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = routingChain.backup2Id == null,
                                onClick = {
                                    val next = routingChain.copy(backup2Id = null)
                                    AIProviderManager.setRoutingChain(context, next)
                                    routingChain = next
                                    refreshTick++
                                },
                                label = { Text("Aucun", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        items(providers.filter { it.id != routingChain.primaryId && it.id != routingChain.backup1Id }, key = { "b2_${it.id}" }) { p ->
                            FilterChip(
                                selected = routingChain.backup2Id == p.id,
                                onClick = {
                                    val next = routingChain.copy(backup2Id = p.id)
                                    AIProviderManager.setRoutingChain(context, next)
                                    routingChain = next
                                    refreshTick++
                                },
                                label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    AiCenterSwitchRow(
                        title = "Autoriser fallback vers API payante",
                        subtitle = "Désactivé par défaut pour éviter toute consommation imprévue en cas d'erreur.",
                        checked = routingChain.allowPaidFallback,
                        tag = "ai_center_paid_fallback_switch"
                    ) { checked ->
                        val next = routingChain.copy(allowPaidFallback = checked)
                        AIProviderManager.setRoutingChain(context, next)
                        refreshTick++
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                AiUsageTracker.reset(context)
                                AIProviderManager.resetQuotasAndDiagnostics(context)
                                AIFallbackManager.resetCircuitBreaker(null)
                                refreshTick++
                                statusBanner = "Quotas, diagnostics et circuit breakers réinitialisés."
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Reset Quotas & CB") }
                        OutlinedButton(
                            onClick = {
                                val exported = AIProviderManager.exportProvidersConfigJsonWithoutSecrets(context)
                                val outFile = java.io.File(context.cacheDir, "uao_ai_providers_nosecrets.json")
                                outFile.writeText(exported)
                                statusBanner = "Exporté (${exported.length} octets, sans clés) dans ${outFile.name}."
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Export JSON") }
                    }
                }
            }
        }

        // 6. Registered Providers List
        item {
            Text(
                "FOURNISSEURS IA ENREGISTRÉS (${providers.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        items(providers, key = { it.id }) { provider ->
            val maskedKey = remember(refreshTick, provider.id) { AIProviderManager.maskedApiKey(context, provider) }
            val hasKey = remember(refreshTick, provider.id) { AIProviderManager.hasApiKey(context, provider) }
            val borderColor = when {
                provider.isDefault && provider.enabled -> NominalGreen
                provider.enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, borderColor, RoundedCornerShape(12.dp)),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (provider.isDefault) "${provider.displayName} ★ PRINCIPAL" else provider.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${provider.type.label} · Modèle : ${provider.modelName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = provider.enabled,
                            onCheckedChange = { on ->
                                AIProviderManager.setProviderEnabled(context, provider.id, on)
                                refreshTick++
                            }
                        )
                    }

                    Text(
                        text = "Endpoint : ${provider.endpointUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val fbName = providers.firstOrNull { it.id == provider.fallbackProviderId }?.displayName ?: "Auto (priorité)"
                    Text(
                        text = buildString {
                            append("Clé : $maskedKey · Priorité #${provider.priority} · Fallback → $fbName")
                            if (provider.quotaLimitRequests > 0) append(" · Quota ${provider.usageRequests}/${provider.quotaLimitRequests}")
                            provider.lastLatencyMs?.let { append(" · ${it}ms") }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasKey) NominalGreen else PeakAmber
                    )
                    provider.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                        Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }

                    var fallbackMenuOpen by remember(provider.id) { mutableStateOf(false) }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        item {
                            OutlinedButton(
                                onClick = {
                                    testingProviderId = provider.id
                                    scope.launch {
                                        val res = MultiAiHttpClient.testConnection(context, provider)
                                        testingProviderId = null
                                        refreshTick++
                                        statusBanner = "${provider.displayName} : ${if (res.ok) "OK (${res.latencyMs}ms)" else "ÉCHEC (${res.failureKind})"} — ${res.diagnosticMessage}"
                                    }
                                },
                                enabled = testingProviderId == null,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(if (testingProviderId == provider.id) "Test…" else "Tester")
                            }
                        }

                        item {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val apiKey = AIProviderManager.readApiKey(context, provider).orEmpty()
                                        val res = MultiAiHttpClient.discoverModels(provider.endpointUrl, apiKey)
                                        if (res.ok && res.models.isNotEmpty()) {
                                            val firstModel = res.models.first()
                                            AIProviderManager.saveProvider(context, provider.copy(modelName = firstModel))
                                            refreshTick++
                                            statusBanner = "${provider.displayName} : ${res.models.size} modèle(s) trouvé(s) (${res.models.take(5).joinToString(", ")})"
                                        } else {
                                            statusBanner = "${provider.displayName} discovery : ${res.diagnosticMessage}"
                                        }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Modèles") }
                        }

                        item {
                            Box {
                                TextButton(
                                    onClick = { fallbackMenuOpen = true },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Fallback") }
                                DropdownMenu(
                                    expanded = fallbackMenuOpen,
                                    onDismissRequest = { fallbackMenuOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Aucun (chaîne automatique)") },
                                        onClick = {
                                            fallbackMenuOpen = false
                                            AIProviderManager.setFallbackProvider(context, provider.id, null)
                                            refreshTick++
                                        }
                                    )
                                    providers.filter { it.id != provider.id }.forEach { target ->
                                        DropdownMenuItem(
                                            text = { Text("→ ${target.displayName}") },
                                            onClick = {
                                                fallbackMenuOpen = false
                                                AIProviderManager.setFallbackProvider(context, provider.id, target.id)
                                                refreshTick++
                                                statusBanner = "${provider.displayName} basculera vers ${target.displayName} en cas d'erreur."
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (!provider.isDefault) {
                            item {
                                TextButton(
                                    onClick = {
                                        AIProviderManager.setDefaultProvider(context, provider.id)
                                        refreshTick++
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Principal") }
                            }
                        }

                        if (provider.requiresApiKey) {
                            item {
                                TextButton(
                                    onClick = {
                                        editingIsProvider = true
                                        editingSecretSlot = provider.id to provider.displayName
                                        keyDraft = ""
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text(if (hasKey) "Clé" else "+Clé") }
                            }
                        }

                        if (provider.isCustom) {
                            item {
                                IconButton(
                                    onClick = {
                                        AIProviderManager.deleteCustomProvider(context, provider.id)
                                        refreshTick++
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Supprimer fournisseur personnalisé", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Cloud Privacy Consents & AcoustID Keystore Slot
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Confidentialité Cloud & Coffre Keystore",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    AiCenterSwitchRow(
                        title = "Requêtes IA sur métriques texte",
                        subtitle = "Envoie uniquement les métriques numériques/texte (jamais de fichiers audio bruts).",
                        checked = consent.allowExternalAiTextMetrics,
                        tag = "ai_center_consent_metrics"
                    ) { checked ->
                        consent = consent.copy(allowExternalAiTextMetrics = checked)
                        AIProviderManager.setConsentState(context, consent)
                    }
                    AiCenterSwitchRow(
                        title = "Recherche MusicBrainz WS/2",
                        subtitle = "Recherche métadonnées par titre et artiste.",
                        checked = consent.allowMusicBrainzLookup,
                        tag = "ai_center_consent_mb"
                    ) { checked ->
                        consent = consent.copy(allowMusicBrainzLookup = checked)
                        AIProviderManager.setConsentState(context, consent)
                    }
                    AiCenterSwitchRow(
                        title = "Recherche AcoustID externe",
                        subtitle = "Envoie l'empreinte acoustique vers api.acoustid.org/v2.",
                        checked = consent.allowAcoustIdLookup && consent.allowAudioOrFingerprintUpload,
                        tag = "ai_center_consent_acoustid"
                    ) { checked ->
                        consent = consent.copy(
                            allowAcoustIdLookup = checked,
                            allowAudioOrFingerprintUpload = checked
                        )
                        AIProviderManager.setConsentState(context, consent)
                    }
                    val hasAcoustId = remember(refreshTick) { SecureKeyVault.hasSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Clé AcoustID", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (hasAcoustId) SecureKeyVault.maskedPreview(context, AIProviderManager.ACOUSTID_SECRET_SLOT) else "Non configurée",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasAcoustId) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = {
                                editingIsProvider = false
                                editingSecretSlot = AIProviderManager.ACOUSTID_SECRET_SLOT to "AcoustID API Key"
                                keyDraft = ""
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text(if (hasAcoustId) "Modifier" else "Stocker") }
                    }
                }
            }
        }
        item {
            ModuleInterconnectStrip(
                targets = listOf(
                    ModuleType.MODEL_MANAGER to "Modèles LLM (18)",
                    ModuleType.ANALYZE to "Diagnostic (01)",
                    ModuleType.MASTER to "Master (03)",
                    ModuleType.MIDI_STUDIO to "MIDI (21)",
                    ModuleType.QUICK_ACTIONS to "Actions Rapides (26)"
                ),
                onOpenModule = onOpenNextModule
            )
        }
    }

    editingSecretSlot?.let { (slotId, title) ->
        AlertDialog(
            onDismissRequest = { editingSecretSlot = null },
            title = { Text("Clé chiffrée · $title") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Chiffrée localement via Android KeyStore (AES-256-GCM). Jamais exportée dans les rapports.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("Clé API / Token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            dismissButton = { TextButton(onClick = { editingSecretSlot = null }) { Text("Annuler") } },
            confirmButton = {
                Button(onClick = {
                    val ok = if (editingIsProvider) {
                        AIProviderManager.storeApiKey(context, slotId, keyDraft)
                    } else {
                        SecureKeyVault.storeSecret(context, slotId, keyDraft)
                    }
                    refreshTick++
                    statusBanner = if (ok) "Clé chiffrée enregistrée pour $title." else "Échec du chiffrement Keystore."
                    editingSecretSlot = null
                }) { Text("Chiffrer & Sauver") }
            }
        )
    }
}

@Composable
private fun AiCenterSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
