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
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.ai.*
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ModelManagerScreen(
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf<ModelCategory?>(null) }
    var profile by remember { mutableStateOf(OperatingProfile.BALANCED) }
    var verifiedHashInfo by remember { mutableStateOf<String?>(null) }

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
                        val mb = tmp.length() / (1024 * 1024)
                        "File size: ${mb} MB\nSHA-256: $sha"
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
            title = "18 · Model Manager",
            subtitle = "LITERT-LM, DEMUCS & MIDI CATALOG · GALAXY A05S (4 GB RAM)",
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
                        Text("4 GB RAM SAFETY POLICY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "Never load a local LLM simultaneously with stem separation (Demucs) or multi-instrument MIDI transcription. Heavy binaries are NOT bundled inside this APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("OPERATING PROFILE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(OperatingProfile.entries) { p ->
                            FilterChip(selected = profile == p, onClick = { profile = p }, label = { Text(p.label) })
                        }
                    }
                    Text(profile.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(selected = selectedCategory == null, onClick = { selectedCategory = null }, label = { Text("All (${ModelCatalog.entries.size})") })
                    }
                    items(ModelCategory.entries) { cat ->
                        FilterChip(selected = selectedCategory == cat, onClick = { selectedCategory = cat }, label = { Text(cat.label) })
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
            items(models, key = { it.id }) { m ->
                val tint = when (m.compatibility) {
                    RamCompatibility.RECOMMENDED -> NominalGreen
                    RamCompatibility.CAUTION -> PeakAmber
                    RamCompatibility.HIGH_RAM -> MaterialTheme.colorScheme.error
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(m.compatibility.label, style = MaterialTheme.typography.labelSmall, color = tint)
                        }
                        Text("${m.developer} · ${m.family} · ${m.quantization} · ${m.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Download: ~${m.sizeMb} MB · Est. RAM: ~${m.ramEstimateMb} MB", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(m.tasks, style = MaterialTheme.typography.bodySmall)
                        Text("${m.runtimeStatus} · ${m.sourceUrl}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
