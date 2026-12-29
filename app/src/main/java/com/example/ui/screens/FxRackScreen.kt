package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard

private data class FxRackEntry(
    val title: String,
    val description: String,
    val category: String,
    val target: ModuleType
)

private val FX_RACK_CATALOG = listOf(
    FxRackEntry("Parametric EQ & HPF/LPF", "4-band EQ, 24–120 Hz HPF, Mono-Maker", "EQ & Ton", ModuleType.MASTER),
    FxRackEntry("Compressor, Multiband & Limiter", "Glue comp, 3-band dynamics & 4× True-Peak", "Dynamique", ModuleType.MASTER),
    FxRackEntry("De-Hum, De-Click & De-Clip", "50/60 Hz notch, impulse repair & gate", "Réparation", ModuleType.CLEANING),
    FxRackEntry("Warmth, Exciter & Stereo Width", "Mid/Side width, presence & transient punch", "EQ & Ton", ModuleType.ENHANCE),
    FxRackEntry("Vocal De-Ess, Echo & Double-Track", "Complete voice post-production rack", "Voix & Stems", ModuleType.VOCAL_STUDIO),
    FxRackEntry("4-Stem HPSS Separator", "Extract Vocals, Drums, Bass & Other WAV stems offline", "Voix & Stems", ModuleType.VOCAL_STUDIO),
    FxRackEntry("Pitch-Shift, Fade & Reverse", "Sample pitch resampling & waveform edits", "Espace & Pitch", ModuleType.SAMPLE_STUDIO),
    FxRackEntry("Real-Time LIVE DSP Chain", "Zero-alloc RBJ 3-band EQ, soft-knee comp & limiter", "Dynamique", ModuleType.LIVE_CONSOLE)
)

@Composable
fun FxRackScreen(
    track: AudioTrackItem? = null,
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    onOpenModule: (ModuleType) -> Unit,
    onChangeTrack: () -> Unit = {},
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onBack: () -> Unit
) {
    val categories = remember { listOf("Tous", "EQ & Ton", "Dynamique", "Réparation", "Voix & Stems", "Espace & Pitch") }
    var selectedCategory by remember { mutableStateOf("Tous") }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }

    val visibleEffects = remember(selectedCategory) {
        if (selectedCategory == "Tous") FX_RACK_CATALOG else FX_RACK_CATALOG.filter { it.category == selectedCategory }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "16 · FX & Processing Library",
            subtitle = "MODULAR AUDIO EFFECTS BACKED BY REAL KOTLIN DSP",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (track != null) {
                item { ActiveTrackBanner(track, onChangeTrack) }
            }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Chaîne FX IA",
                    suggestion = autoSuggestion,
                    onRunAuto = { autoSuggestion = ContextualAutoEngine.suggestFxChain(track, analysis) }
                )
            }
            val recModules = autoSuggestion?.recommendedFxModules.orEmpty()
            if (recModules.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(recModules, key = { it.id }) { mod ->
                            FilledTonalButton(
                                onClick = { onOpenModule(mod) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("fx_rec_${mod.id}")
                            ) {
                                Text("Ouvrir ${mod.shortTitle}")
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
            items(visibleEffects, key = { it.title }) { fx ->
                Surface(
                    onClick = { onOpenModule(fx.target) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(fx.title, style = MaterialTheme.typography.titleSmall)
                            Text(fx.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${fx.category} · Open ${fx.target.title} →", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Open ${fx.target.title}", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item {
                UaoAiAssistantCard(
                    module = ModuleType.FX_RACK,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Quelle chaîne FX pour ce morceau ?",
                        "Ordre idéal EQ vs Compresseur",
                        "Élargir la stéréo sans perte mono",
                        "Réduire les sifflantes & duretés"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.MASTER to "Master V9",
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.ENHANCE to "Enhance",
                        ModuleType.VOCAL_STUDIO to "Vocal Studio",
                        ModuleType.LIVE_CONSOLE to "Console LIVE",
                        ModuleType.EXPORT to "Export"
                    ),
                    onOpenModule = onOpenModule
                )
            }
        }
    }
}
