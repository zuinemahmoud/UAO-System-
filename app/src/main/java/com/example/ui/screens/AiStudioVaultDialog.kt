package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AIProviderManager
import com.example.core.ai.AiProviderProfile
import com.example.core.ai.AiProviderType
import com.example.core.ai.AiUsageTracker
import com.example.core.ai.CloudConsentState
import com.example.core.ai.MultiAiHttpClient
import com.example.core.ai.SecureKeyVault
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.launch

@Composable
fun AiStudioVaultDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var refreshTick by remember { mutableIntStateOf(0) }
    val providers = remember(refreshTick) { AIProviderManager.listProviders(context) }
    var consent by remember(refreshTick) { mutableStateOf(AIProviderManager.getConsentState(context)) }
    var usage by remember(refreshTick) { mutableStateOf(AiUsageTracker.snapshot(context)) }

    var editingSecretSlot by remember { mutableStateOf<Pair<String, String>?>(null) } // (slotOrProviderId, displayTitle)
    var editingIsProvider by remember { mutableStateOf(true) }
    var keyDraft by remember { mutableStateOf("") }
    var showAddCustom by remember { mutableStateOf(false) }
    var testingProviderId by remember { mutableStateOf<String?>(null) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Security, contentDescription = "Multi-AI & Vault Security", tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Multi-AI Router & Keystore Vault") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("SESSION AI USAGE & QUOTAS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Total Requests: ${usage.requestCount} · In: ${usage.inputChars} chars · Out: ${usage.outputChars} chars", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { showAddCustom = true },
                                    modifier = Modifier.weight(1f).testTag("add_custom_provider_button")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add Provider")
                                }
                                TextButton(
                                    onClick = {
                                        AiUsageTracker.reset(context)
                                        AIProviderManager.resetQuotasAndDiagnostics(context)
                                        refreshTick++
                                        statusNote = "Session counters and provider quotas reset."
                                    },
                                    modifier = Modifier.testTag("reset_ai_quotas_button")
                                ) {
                                    Text("Reset Quotas")
                                }
                            }
                        }
                    }
                }

                statusNote?.takeIf { it.isNotBlank() }?.let { note ->
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                // Routing Chain Governance (Primary -> Backup 1 -> Backup 2 + Paid Guard)
                item {
                    val chain = remember(refreshTick) { AIProviderManager.getRoutingChain(context) }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("ROUTING CHAIN & COST GUARD", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(
                                "Primary: ${chain.primaryId} → B1: ${chain.backup1Id ?: "None"} → B2: ${chain.backup2Id ?: "None"}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            ConsentToggleRow(
                                label = "Allow Paid API Fallback",
                                subtitle = "Disabled by default to prevent silent paid calls during fallback.",
                                checked = chain.allowPaidFallback,
                                tag = "allow_paid_fallback_toggle"
                            ) { checked ->
                                AIProviderManager.setRoutingChain(context, chain.copy(allowPaidFallback = checked))
                                refreshTick++
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val exported = AIProviderManager.exportProvidersConfigJsonWithoutSecrets(context)
                                        val outFile = java.io.File(context.cacheDir, "uao_ai_providers_nosecrets.json")
                                        outFile.writeText(exported)
                                        statusNote = "Exported secret-free config (${exported.length} bytes) to ${outFile.name}"
                                    },
                                    modifier = Modifier.weight(1f).testTag("export_ai_config_button")
                                ) { Text("Export JSON (No Keys)") }
                                TextButton(
                                    onClick = {
                                        com.example.core.ai.AIFallbackManager.resetCircuitBreaker(null)
                                        refreshTick++
                                        statusNote = "Circuit breakers reset."
                                    }
                                ) { Text("Reset CB") }
                            }
                        }
                    }
                }

                // Cloud Consent Governance
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("CLOUD PRIVACY & EXPLICIT CONSENT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            ConsentToggleRow(
                                label = "AI Metrics/Metadata Text Queries",
                                subtitle = "Send technical LUFS/spectrum text only (never audio files).",
                                checked = consent.allowExternalAiTextMetrics,
                                tag = "consent_ai_metrics"
                            ) { checked ->
                                val next = consent.copy(allowExternalAiTextMetrics = checked)
                                AIProviderManager.setConsentState(context, next)
                                consent = next
                            }
                            ConsentToggleRow(
                                label = "MusicBrainz WS/2 Lookup",
                                subtitle = "Allow searching MusicBrainz by track title/artist metadata.",
                                checked = consent.allowMusicBrainzLookup,
                                tag = "consent_musicbrainz"
                            ) { checked ->
                                val next = consent.copy(allowMusicBrainzLookup = checked)
                                AIProviderManager.setConsentState(context, next)
                                consent = next
                            }
                            ConsentToggleRow(
                                label = "AcoustID External Lookup",
                                subtitle = "Allow sending acoustic fingerprint to api.acoustid.org/v2.",
                                checked = consent.allowAcoustIdLookup && consent.allowAudioOrFingerprintUpload,
                                tag = "consent_acoustid"
                            ) { checked ->
                                val next = consent.copy(
                                    allowAcoustIdLookup = checked,
                                    allowAudioOrFingerprintUpload = checked
                                )
                                AIProviderManager.setConsentState(context, next)
                                consent = next
                            }
                        }
                    }
                }

                // Multi-IA Providers List
                items(providers, key = { it.id }) { provider ->
                    val maskedKey = remember(refreshTick, provider.id) {
                        AIProviderManager.maskedApiKey(context, provider)
                    }
                    val hasKey = remember(refreshTick, provider.id) {
                        AIProviderManager.hasApiKey(context, provider)
                    }
                    val borderColor = when {
                        provider.isDefault && provider.enabled -> NominalGreen
                        provider.enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, borderColor, RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (provider.isDefault) "${provider.displayName} ★ DEFAULT" else provider.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${provider.type.label} · Model: ${provider.modelName}",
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
                                    },
                                    modifier = Modifier.testTag("provider_enable_${provider.id}")
                                )
                            }

                            Text(
                                text = "Endpoint: ${provider.endpointUrl}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append("Key: $maskedKey · Priority #${provider.priority}")
                                    if (provider.quotaLimitRequests > 0) {
                                        append(" · Quota ${provider.usageRequests}/${provider.quotaLimitRequests}")
                                    }
                                    provider.lastLatencyMs?.let { append(" · ${it}ms") }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasKey) NominalGreen else PeakAmber
                            )
                            provider.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val fbLabel = provider.fallbackProviderId?.let { id ->
                                    providers.firstOrNull { it.id == id }?.displayName ?: id
                                } ?: "None"
                                AssistChip(
                                    onClick = {
                                        val options = listOf<String?>(null) + providers.filter { it.id != provider.id }.map { it.id }
                                        val curIdx = options.indexOf(provider.fallbackProviderId)
                                        val nextFb = options[(curIdx + 1) % options.size]
                                        AIProviderManager.setFallbackProvider(context, provider.id, nextFb)
                                        refreshTick++
                                        val nextName = nextFb?.let { id -> providers.firstOrNull { it.id == id }?.displayName ?: id } ?: "None"
                                        statusNote = "${provider.displayName} fallback -> $nextName"
                                    },
                                    label = { Text("Fallback: $fbLabel", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.testTag("fallback_provider_${provider.id}")
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        testingProviderId = provider.id
                                        scope.launch {
                                            val res = MultiAiHttpClient.testConnection(context, provider)
                                            testingProviderId = null
                                            refreshTick++
                                            statusNote = "${provider.displayName}: ${if (res.ok) "OK (${res.latencyMs}ms)" else "FAILED (${res.failureKind})"} — ${res.diagnosticMessage}"
                                        }
                                    },
                                    enabled = testingProviderId == null,
                                    modifier = Modifier.testTag("test_provider_${provider.id}")
                                ) {
                                    Text(if (testingProviderId == provider.id) "Testing…" else "Test")
                                }

                                if (!provider.isDefault) {
                                    TextButton(
                                        onClick = {
                                            AIProviderManager.setDefaultProvider(context, provider.id)
                                            refreshTick++
                                            statusNote = "${provider.displayName} set as default primary AI."
                                        }
                                    ) { Text("Default") }
                                }

                                if (provider.requiresApiKey) {
                                    TextButton(
                                        onClick = {
                                            editingIsProvider = true
                                            editingSecretSlot = provider.id to provider.displayName
                                            keyDraft = ""
                                        }
                                    ) { Text(if (hasKey) "Key" else "+Key") }
                                }

                                if (provider.isCustom) {
                                    IconButton(
                                        onClick = {
                                            AIProviderManager.deleteCustomProvider(context, provider.id)
                                            refreshTick++
                                            statusNote = "Deleted custom provider ${provider.displayName}."
                                        }
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete custom provider", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }

                // AcoustID Vault Slot
                item {
                    val hasAcoustIdKey = remember(refreshTick) {
                        SecureKeyVault.hasSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT)
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("AcoustID Client Key", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (hasAcoustIdKey) SecureKeyVault.maskedPreview(context, AIProviderManager.ACOUSTID_SECRET_SLOT)
                                    else "Not configured (optional)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (hasAcoustIdKey) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = {
                                    editingIsProvider = false
                                    editingSecretSlot = AIProviderManager.ACOUSTID_SECRET_SLOT to "AcoustID API Key"
                                    keyDraft = ""
                                }
                            ) { Text(if (hasAcoustIdKey) "Update" else "Store Key") }
                            if (hasAcoustIdKey) {
                                TextButton(
                                    onClick = {
                                        SecureKeyVault.clearSecret(context, AIProviderManager.ACOUSTID_SECRET_SLOT)
                                        refreshTick++
                                    }
                                ) { Text("Clear", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    editingSecretSlot?.let { (slotId, title) ->
        AlertDialog(
            onDismissRequest = { editingSecretSlot = null },
            title = { Text("Store Key · $title") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Encrypted locally with Android KeyStore (AES-256-GCM). Never exported in audit reports or logs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("API Key / Token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().testTag("vault_secret_input")
                    )
                }
            },
            dismissButton = { TextButton(onClick = { editingSecretSlot = null }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        val ok = if (editingIsProvider) {
                            AIProviderManager.storeApiKey(context, slotId, keyDraft)
                        } else {
                            SecureKeyVault.storeSecret(context, slotId, keyDraft)
                        }
                        refreshTick++
                        statusNote = if (ok) "Encrypted key saved for $title." else "Failed to store key securely."
                        editingSecretSlot = null
                    },
                    modifier = Modifier.testTag("save_vault_secret_button")
                ) {
                    Text("Encrypt & Save")
                }
            }
        )
    }

    if (showAddCustom) {
        AddCustomProviderDialog(
            onDismiss = { showAddCustom = false },
            onSave = { name, type, url, model, apiKey ->
                AIProviderManager.createCustomProvider(
                    context = context,
                    displayName = name,
                    endpointUrl = url,
                    modelName = model,
                    apiKey = apiKey.takeIf { it.isNotBlank() },
                    requiresApiKey = apiKey.isNotBlank() || type.defaultRequiresKey,
                    type = type
                )
                refreshTick++
                statusNote = "Custom AI provider \"$name\" saved."
                showAddCustom = false
            }
        )
    }
}

@Composable
private fun ConsentToggleRow(
    label: String,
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
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun AddCustomProviderDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, type: AiProviderType, url: String, model: String, apiKey: String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI_COMPATIBLE) }
    var endpointUrl by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI_COMPATIBLE.defaultEndpoint) }
    var modelName by remember { mutableStateOf(AiProviderType.CUSTOM_OPENAI_COMPATIBLE.defaultModel) }
    var apiKey by remember { mutableStateOf("") }
    var discovering by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<String>>(emptyList()) }
    var discoveryNote by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API Personnalisée / PrivateLM") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        Triple("OpenAI API", AiProviderType.CUSTOM_OPENAI_COMPATIBLE, AiProviderType.CUSTOM_OPENAI_COMPATIBLE.defaultEndpoint),
                        Triple("PrivateLM", AiProviderType.LOCAL_SERVER, "http://127.0.0.1:8080/v1/chat/completions"),
                        Triple("Ollama", AiProviderType.LOCAL_SERVER, "http://127.0.0.1:11434/v1/chat/completions"),
                        Triple("Claude", AiProviderType.ANTHROPIC, AiProviderType.ANTHROPIC.defaultEndpoint)
                    ).forEach { (shortLabel, type, ep) ->
                        FilterChip(
                            selected = endpointUrl.equals(ep, ignoreCase = true),
                            onClick = {
                                selectedType = type
                                endpointUrl = ep
                                modelName = if (shortLabel == "PrivateLM") com.example.core.ai.LanServerPreset.PRIVATELM.defaultModel else type.defaultModel
                                if (name.isBlank()) name = shortLabel
                            },
                            label = { Text(shortLabel, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nom du fournisseur") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = endpointUrl,
                    onValueChange = { endpointUrl = it },
                    label = { Text("URL Endpoint HTTP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = { Text("Modèle") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = {
                            discovering = true
                            scope.launch {
                                val res = MultiAiHttpClient.discoverModels(
                                    endpointUrl = endpointUrl,
                                    apiKey = apiKey,
                                    context = context
                                )
                                discovering = false
                                discovered = res.models
                                discoveryNote = res.diagnosticMessage
                                if (res.ok && res.models.isNotEmpty()) modelName = res.models.first()
                            }
                        },
                        enabled = !discovering && (endpointUrl.startsWith("http://") || endpointUrl.startsWith("https://"))
                    ) {
                        Text(if (discovering) "…" else "Découvrir")
                    }
                }
                discoveryNote?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = if (discovered.isNotEmpty()) NominalGreen else PeakAmber)
                }
                if (discovered.isNotEmpty()) {
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(discovered) { m ->
                            AssistChip(onClick = { modelName = m }, label = { Text(m, style = MaterialTheme.typography.labelSmall) })
                        }
                    }
                }
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Clé API (Keystore, optionnelle)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
        confirmButton = {
            Button(
                onClick = {
                    val normalized = MultiAiHttpClient.normalizeChatCompletionsEndpoint(endpointUrl, selectedType)
                    onSave(
                        name.ifBlank { selectedType.label },
                        selectedType,
                        normalized,
                        modelName,
                        apiKey
                    )
                },
                enabled = endpointUrl.startsWith("http://") || endpointUrl.startsWith("https://")
            ) {
                Text("Enregistrer")
            }
        }
    )
}
