package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen

private data class WikiEntry(val topic: String, val beginner: String, val technical: String)

private val UAO_WIKI = listOf(
    WikiEntry("Library", "Import songs safely via Android SAF without modifying originals.", "Room v3 indexed under UAO-DATA/MUSIC/, SHA-256 verified, watched SAF trees."),
    WikiEntry("Audio Editor", "Trim, split, fade, silence, normalize, or reverse selections safely.", "Pure-Kotlin streaming PCM writes new WAV copies + Undo/Redo stack + JSON project save."),
    WikiEntry("Mastering", "Choose UNIVERSAL/FIRE/CLARITY/TAPE/NATURAL/CINEMATIC/SPATIAL/PUNCH.", "UAO-V9 10-stage clean-room DSP chain; protected MFTH Studio preset stays locked & optional."),
    WikiEntry("Vocal Studio", "Clean and enhance speech or singing with ready presets.", "HPF, 50 Hz notch, 220 Hz/3.6 kHz EQ, dynamic de-esser, gate, comp, slap echo, Haas spread."),
    WikiEntry("Effects", "Modular tools for EQ, dynamics, repair, and stereo imaging.", "Biquad RBJ filters, RMS/peak envelope followers, M/S processing, 4× oversampled limiter."),
    WikiEntry("Stem Separation", "Separate Vocals/Drums/Bass/Other offline on device.", "Adaptive 4-stem DSP chain scaled dynamically to available RAM and CPU cores."),
    WikiEntry("MIDI Studio", "Transcribe audio notes to MIDI (offline Basic Pitch bundled).", "Spotify Basic Pitch (Apache 2.0) bundled in APK assets with LiteRT CPU/NNAPI inference."),
    WikiEntry("Sample Studio", "Find BPM/transients and export pitch-shifted samples.", "Energy-delta onset detection + linear-interpolation resampling pitch-shift WAV export."),
    WikiEntry("Smart Intelligence", "100% offline native intelligence + optional external APIs.", "Rule/decision trees, ML scoring, contextual bandit, FunctionGemma router & swappable models."),
    WikiEntry("Model Manager", "Inspect size, Load/Peak RAM, license, ABIs, and SHA-256.", "Adaptive hardware sizing from 2 GB to 32+ GB RAM with no arbitrary file-size caps."),
    WikiEntry("Reference Analysis", "Compare loudness, True Peak, spectrum, and stereo balance.", "ITU-R BS.1770-4 K-weighted LUFS, 4× True Peak dBTP, FFT-1024 10-band overlay."),
    WikiEntry("Settings", "Control theme, low-RAM streaming, backups, and Keystore vault.", "DataStore prefs, owner-only 0700/0600 files, cloud backup exclusions for UAO-DATA/."),
    WikiEntry("Troubleshooting", "If an operation stops, originals stay untouched.", "Check TEMP storage, Low-RAM mode, SHA-256 logs, and JSON/TXT reports in History.")
)

@Composable
fun HelpWikiAboutScreen(onBack: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) } // 0 = Wiki, 1 = About
    var query by remember { mutableStateOf("") }
    var technicalMode by remember { mutableStateOf(false) }

    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) UAO_WIKI else UAO_WIKI.filter {
            it.topic.lowercase().contains(q) || it.beginner.lowercase().contains(q) || it.technical.lowercase().contains(q)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "20 · Help, Wiki & About",
            subtitle = "DOCUMENTATION, LICENSES & MFTH STUDIO IDENTITY",
            onBack = onBack
        )
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("UAO Wiki (${filtered.size})") }, modifier = Modifier.weight(1f).testTag("wiki_tab_button"))
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("About UAO") }, modifier = Modifier.weight(1f).testTag("about_tab_button"))
        }
        if (tab == 0) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Search Wiki…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("wiki_search_input")
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !technicalMode, onClick = { technicalMode = false }, label = { Text("Beginner") })
                        FilterChip(selected = technicalMode, onClick = { technicalMode = true }, label = { Text("Technical") })
                    }
                }
                items(filtered, key = { it.topic }) { e ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(e.topic, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Text(if (technicalMode) e.technical else e.beginner, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, NominalGreen, RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("UAO SYSTEM", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Created by Mahmoud Zuine.", style = MaterialTheme.typography.titleSmall)
                            Text("Developed by MFTH Studio.", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                            Text("MUSIC FROM THE HEART", style = MaterialTheme.typography.labelLarge, color = NominalGreen)
                            Text("Made in Morocco", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(6.dp))
                            Text("© 2010–2026 MFTH Studio. All rights reserved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            Text("Version: ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.labelMedium)
                            Text("Package: ${BuildConfig.APPLICATION_ID}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("OPEN-SOURCE ACKNOWLEDGMENTS & PRIVACY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Built with Kotlin, Jetpack Compose Material 3, AndroidX Room/DataStore/Navigation, Kotlin Coroutines, Coil, and Moshi. 100% local-first with zero cloud telemetry.", style = MaterialTheme.typography.bodySmall)
                            Text("MFTH Studio does not claim ownership of third-party open-source libraries, external models (Gemma, Llama, Qwen, Phi, Demucs, Basic Pitch, YourMT3), or online platforms (SoundCloud).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Originals are never overwritten. Local audio is never uploaded automatically.", style = MaterialTheme.typography.bodySmall, color = NominalGreen)
                        }
                    }
                }
            }
        }
    }
}
