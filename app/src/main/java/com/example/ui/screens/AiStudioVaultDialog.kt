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
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiProviderId
import com.example.core.ai.AiUsageTracker
import com.example.core.ai.SecureKeyVault
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

@Composable
fun AiStudioVaultDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var usage by remember { mutableStateOf(AiUsageTracker.snapshot(context)) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var editingProvider by remember { mutableStateOf<AiProviderId?>(null) }
    var keyDraft by remember { mutableStateOf("") }
    var statusNote by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("AI Studio & Keystore Vault") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("LOCAL SESSION AI USAGE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Requests: ${usage.requestCount}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Input: ${usage.inputChars} chars · Output: ${usage.outputChars} chars",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = {
                                    AiUsageTracker.reset(context)
                                    usage = AiUsageTracker.snapshot(context)
                                }
                            ) {
                                Text("Reset Counters")
                            }
                        }
                    }
                }
                statusNote?.takeIf { it.isNotBlank() }?.let { note ->
                    item {
                        Text(note, style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                    }
                }
                items(AiProviderId.entries, key = { it.id }) { provider ->
                    val hasStoredKey = remember(refreshKey, provider) {
                        if (provider.requiresUserKey) SecureKeyVault.hasSecret(context, provider.id) else false
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (provider.isLiveAdapter) NominalGreen else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(10.dp)
                            ),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(provider.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text(
                                    when {
                                        provider.isLiveAdapter -> "ACTIVE"
                                        hasStoredKey -> "SAVED"
                                        else -> "STANDBY"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (provider.isLiveAdapter || hasStoredKey) NominalGreen else PeakAmber
                                )
                            }
                            Text(provider.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (provider.requiresUserKey) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(
                                        onClick = {
                                            editingProvider = provider
                                            keyDraft = ""
                                        }
                                    ) {
                                        Text(if (hasStoredKey) "Update Key" else "Store Key")
                                    }
                                    if (hasStoredKey) {
                                        TextButton(
                                            onClick = {
                                                SecureKeyVault.clearSecret(context, provider.id)
                                                refreshKey++
                                                statusNote = "Cleared key for ${provider.label}"
                                            }
                                        ) {
                                            Text("Clear", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    editingProvider?.let { prov ->
        AlertDialog(
            onDismissRequest = { editingProvider = null },
            title = { Text("Store Key · ${prov.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Encrypted locally with Android KeyStore (AES-256-GCM). Never uploaded, never logged, excluded from cloud backup.",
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
            dismissButton = { TextButton(onClick = { editingProvider = null }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        val ok = SecureKeyVault.storeSecret(context, prov.id, keyDraft)
                        refreshKey++
                        statusNote = if (ok) "Encrypted key saved for ${prov.label}." else "Failed to store key securely."
                        editingProvider = null
                    },
                    modifier = Modifier.testTag("save_vault_secret_button")
                ) {
                    Text("Encrypt & Save")
                }
            }
        )
    }
}
