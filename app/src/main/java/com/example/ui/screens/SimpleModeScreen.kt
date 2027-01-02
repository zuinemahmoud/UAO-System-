package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.autopilot.*
import com.example.core.models.*
import com.example.data.prefs.SimpleAiQuickOption
import com.example.ui.components.SpectrumCanvas
import com.example.ui.components.StudioActionAnimatedKind
import com.example.ui.components.StudioModuleAction
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.formatBytes
import com.example.ui.components.formatDuration
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun SimpleModeScreen(
    tracks: List<AudioTrackItem>,
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    latestOutcome: ProcessOutcome?,
    isJobRunning: Boolean,
    onSelectTrack: (AudioTrackItem) -> Unit,
    onImportUris: (List<android.net.Uri>) -> Unit,
    onGenerateSynthetic: (SyntheticSignalType) -> Unit,
    onAnalyzeTrack: (AudioTrackItem) -> Unit,
    onExecuteProposal: (AudioTrackItem, SimpleModeProposal, (ProcessOutcome) -> Unit) -> Unit,
    onPlayFile: (String, String, String) -> Unit,
    onSwitchToExpert: () -> Unit,
    onOpenAiCenter: () -> Unit,
    onOpenLlmCenter: () -> Unit,
    onRunAutoHq: (AudioTrackItem, SimpleGoalTarget, ExportFormat, (ProcessOutcome) -> Unit) -> Unit = { _, _, _, _ -> },
    onQuickExport: (AudioTrackItem, ExportFormat) -> Unit = { _, _ -> },
    enabledQuickOptions: Set<SimpleAiQuickOption> = SimpleAiQuickOption.defaultSet(),
    latestOutputTrack: AudioTrackItem? = null,
    onTriggerVoice: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenLatestOutput: () -> Unit = {},
    onOpenModules: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenStartupChooser: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showTrackPicker by remember { mutableStateOf(false) }
    var autoGoal by remember { mutableStateOf(SimpleGoalTarget.STREAMING) }
    var autoFormat by remember { mutableStateOf(ExportFormat.WAV_24) }
    var selections by remember(activeTrack?.id) {
        mutableStateOf(SimpleModeEngine.defaultSelectionsFromAnalysis(latestAnalysis?.takeIf { it.filePath == activeTrack?.filePath }))
    }
    var proposal by remember(activeTrack?.id) { mutableStateOf<SimpleModeProposal?>(null) }
    var buildingProposal by remember { mutableStateOf(false) }
    var finishedOutcome by remember(activeTrack?.id) { mutableStateOf<ProcessOutcome?>(null) }

    val activeAnalysis = remember(latestAnalysis, activeTrack?.filePath) {
        latestAnalysis?.takeIf { activeTrack != null && it.filePath == activeTrack.filePath }
    }

    LaunchedEffect(activeAnalysis?.analyzedAt) {
        if (activeAnalysis != null) {
            selections = SimpleModeEngine.defaultSelectionsFromAnalysis(activeAnalysis)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris)
    }

    Column(modifier = Modifier.fillMaxSize().testTag("simple_mode_screen")) {
        StudioTopHeader(
            title = "Mode Simple · Assistant IA",
            subtitle = "ANALYSE → VOS CHOIX → PROPOSITION IA → FINITION NON DESTRUCTIVE",
            moduleActions = listOf(
                StudioModuleAction(
                    id = "simple_ai_center",
                    label = "Centre IA & APIs",
                    icon = Icons.Default.Hub,
                    onClick = onOpenAiCenter,
                    animatedKind = StudioActionAnimatedKind.SPARKLE,
                    testTag = "simple_mode_ai_center_button"
                ),
                StudioModuleAction(
                    id = "simple_llm_center",
                    label = "Centre Modèles LLM",
                    icon = Icons.Default.Memory,
                    onClick = onOpenLlmCenter,
                    testTag = "simple_mode_llm_center_button"
                )
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 0a. Interactive Simple IA Quick Options Hub (populated from startup chooser)
            if (enabledQuickOptions.isNotEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("simple_mode_quick_options_card"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Options Simple IA actives",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                TextButton(
                                    onClick = onOpenStartupChooser,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("simple_mode_customize_options_button")
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Personnaliser", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (SimpleAiQuickOption.AUTO_HQ in enabledQuickOptions) {
                                    item {
                                        AssistChip(
                                            onClick = {
                                                activeTrack?.let { tr ->
                                                    onRunAutoHq(tr, autoGoal, autoFormat) { out -> finishedOutcome = out }
                                                }
                                            },
                                            enabled = activeTrack != null && !isJobRunning,
                                            leadingIcon = { Icon(Icons.Default.HighQuality, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Auto HQ", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_auto_hq")
                                        )
                                    }
                                }
                                if (SimpleAiQuickOption.VOICE_AI in enabledQuickOptions) {
                                    item {
                                        AssistChip(
                                            onClick = onTriggerVoice,
                                            leadingIcon = { Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Voix IA", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_voice_ai")
                                        )
                                    }
                                }
                                if (SimpleAiQuickOption.LIBRARY_OUTPUT in enabledQuickOptions) {
                                    item {
                                        AssistChip(
                                            onClick = onOpenLatestOutput,
                                            leadingIcon = { Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = {
                                                Text(
                                                    if (latestOutputTrack != null) "Output · ${latestOutputTrack.displayName}" else "Output",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            modifier = Modifier.widthIn(max = 200.dp).heightIn(min = 48.dp).testTag("simple_opt_chip_output")
                                        )
                                    }
                                    item {
                                        AssistChip(
                                            onClick = onOpenLibrary,
                                            leadingIcon = { Icon(Icons.Default.LibraryMusic, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Bibliothèque", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_library")
                                        )
                                    }
                                }
                                if (SimpleAiQuickOption.AI_MODELS in enabledQuickOptions) {
                                    item {
                                        AssistChip(
                                            onClick = onOpenAiCenter,
                                            leadingIcon = { Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Centre IA", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_ai_center")
                                        )
                                    }
                                    item {
                                        AssistChip(
                                            onClick = onOpenLlmCenter,
                                            leadingIcon = { Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Modèles LLM", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_llm")
                                        )
                                    }
                                }
                                if (SimpleAiQuickOption.QUICK_EXPORT in enabledQuickOptions) {
                                    item {
                                        AssistChip(
                                            onClick = { activeTrack?.let { tr -> onQuickExport(tr, autoFormat) } },
                                            enabled = activeTrack != null && !isJobRunning,
                                            leadingIcon = { Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Export ${autoFormat.label}", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_export")
                                        )
                                    }
                                }
                                if (SimpleAiQuickOption.STUDIO_TOOLS in enabledQuickOptions) {
                                    item {
                                        AssistChip(
                                            onClick = onOpenModules,
                                            leadingIcon = { Icon(Icons.Default.Widgets, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Modules", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_modules")
                                        )
                                    }
                                    item {
                                        AssistChip(
                                            onClick = onOpenSettings,
                                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                            label = { Text("Réglages", maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("simple_opt_chip_settings")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 0. Track Selection & Quick Import
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("simple_mode_track_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("1 · Morceau à travailler", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                if (activeTrack != null) {
                                    Text(
                                        activeTrack.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        listOfNotNull(
                                            activeTrack.artist.takeIf { it.isNotBlank() },
                                            activeTrack.format.uppercase(Locale.ROOT),
                                            "${activeTrack.sampleRate / 1000} kHz",
                                            formatDuration(activeTrack.durationMs),
                                            formatBytes(activeTrack.sizeBytes)
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Text(
                                        "Importez un fichier audio ou générez un signal de test pour commencer.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (activeTrack != null) {
                                IconButton(
                                    onClick = { onPlayFile(activeTrack.filePath, activeTrack.displayName, "A") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.PlayCircleFilled, contentDescription = "Écouter original", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            FilledTonalButton(
                                onClick = { audioPicker.launch(arrayOf("audio/*")) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("simple_mode_import_button")
                            ) {
                                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Importer", maxLines = 1)
                            }
                            if (tracks.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { showTrackPicker = true },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("simple_mode_pick_track_button")
                                ) {
                                    Icon(Icons.Default.LibraryMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Choisir (${tracks.size})", maxLines = 1)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onGenerateSynthetic(SyntheticSignalType.CLIPPED_MASTER) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("simple_mode_test_signal_button")
                                ) {
                                    Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Signal Test", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // 0b. One-Tap Automatic High-Quality Transformation (International Standards)
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth().testTag("simple_mode_auto_hq_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.HighQuality,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Mode Automatique · Haute Qualité",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    "Analyse + Cleaning (DC / De-Clip / clics) + Sublimation + Master V9 Pro aux normes internationales + Export vérifié (original intact).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f)
                                )
                            }
                        }

                        Text(
                            "Norme internationale cible",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(SimpleGoalTarget.entries) { goal ->
                                FilterChip(
                                    selected = autoGoal == goal,
                                    onClick = { autoGoal = goal },
                                    label = { Text(goal.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("simple_auto_goal_${goal.name.lowercase(Locale.ROOT)}")
                                )
                            }
                        }

                        Text(
                            "Format d'export final",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf(ExportFormat.WAV_24, ExportFormat.FLAC, ExportFormat.MP3, ExportFormat.OPUS)) { fmt ->
                                FilterChip(
                                    selected = autoFormat == fmt,
                                    onClick = { autoFormat = fmt },
                                    label = { Text(fmt.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("simple_auto_fmt_${fmt.name.lowercase(Locale.ROOT)}")
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    activeTrack?.let { tr ->
                                        onRunAutoHq(tr, autoGoal, autoFormat) { out ->
                                            finishedOutcome = out
                                        }
                                    }
                                },
                                enabled = activeTrack != null && !isJobRunning,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp)
                                    .testTag("simple_mode_auto_hq_button")
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (isJobRunning) "Traitement Auto HQ…" else "Transformer en HQ (Auto)",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    activeTrack?.let { tr -> onQuickExport(tr, autoFormat) }
                                },
                                enabled = activeTrack != null && !isJobRunning,
                                modifier = Modifier
                                    .heightIn(min = 52.dp)
                                    .testTag("simple_mode_quick_export_button")
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = "Exporter rapidement", modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Exporter", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 1. Step 1 — Analyze & Feed Metrics to AI
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("simple_mode_analyze_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (activeAnalysis != null) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Analytics, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("2 · Analyse Audio pour l'IA", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    "L'analyse mesure les vraies métriques (LUFS, True Peak, dynamique, écrêtage) puis les transmet à l'IA.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Button(
                            onClick = { activeTrack?.let(onAnalyzeTrack) },
                            enabled = activeTrack != null && !isJobRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("simple_mode_analyze_button")
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (activeAnalysis == null) "Analyser maintenant" else "Ré-analyser la piste")
                        }

                        if (activeAnalysis != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                SimpleMetricBadge(
                                    label = "LUFS Intégré",
                                    value = "${"%.1f".format(Locale.US, activeAnalysis.lufsIntegrated)}",
                                    modifier = Modifier.weight(1f)
                                )
                                SimpleMetricBadge(
                                    label = "True Peak",
                                    value = "${"%.1f".format(Locale.US, activeAnalysis.truePeakDbtp)} dBTP",
                                    highlightWarn = activeAnalysis.truePeakDbtp > -0.3,
                                    modifier = Modifier.weight(1f)
                                )
                                SimpleMetricBadge(
                                    label = "Clips",
                                    value = "${activeAnalysis.clippingSamples}",
                                    highlightWarn = activeAnalysis.clippingSamples > 0L,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                SimpleMetricBadge(
                                    label = "Dynamique (Crête)",
                                    value = "${"%.1f".format(Locale.US, activeAnalysis.crestFactorDb)} dB",
                                    modifier = Modifier.weight(1f)
                                )
                                SimpleMetricBadge(
                                    label = "Corrélation Stéréo",
                                    value = "${"%.2f".format(Locale.US, activeAnalysis.stereoCorrelation)}",
                                    highlightWarn = activeAnalysis.stereoCorrelation < 0.2,
                                    modifier = Modifier.weight(1f)
                                )
                                SimpleMetricBadge(
                                    label = "DC Offset",
                                    value = "${"%.1f".format(Locale.US, activeAnalysis.dcOffsetDb)} dB",
                                    highlightWarn = activeAnalysis.dcOffsetDb > -48.0,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (activeAnalysis.issues.isNotEmpty()) {
                                Text(
                                    "Détections : ${activeAnalysis.issues.joinToString(" · ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PeakAmber
                                )
                            }
                            if (activeAnalysis.spectrumBandsDb.isNotEmpty()) {
                                SpectrumCanvas(
                                    bandsDbA = activeAnalysis.spectrumBandsDb,
                                    labelA = "Spectre FFT-1024",
                                    modifier = Modifier.testTag("simple_mode_spectrum_canvas")
                                )
                            }
                        }
                    }
                }
            }

            // 2. Step 2 — User Fills Preset & Intention Buttons
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("simple_mode_choices_card"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("3 · Remplissez ce que vous voulez faire", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    "Touchez vos options et presets ; l'IA va calculer la chaîne exacte correspondante.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text("Objectif / Plateforme", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(SimpleGoalTarget.entries) { goal ->
                                FilterChip(
                                    selected = selections.goalTarget == goal,
                                    onClick = { selections = selections.copy(goalTarget = goal); proposal = null },
                                    label = { Text(goal.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("simple_goal_${goal.name.lowercase()}")
                                )
                            }
                        }

                        Text("Preset Musical / Couleur", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(SimpleStylePreset.entries) { preset ->
                                FilterChip(
                                    selected = selections.stylePreset == preset,
                                    onClick = { selections = selections.copy(stylePreset = preset); proposal = null },
                                    label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("simple_style_${preset.name.lowercase()}")
                                )
                            }
                        }

                        Text("Actions souhaitées", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SimpleActionToggleButton(
                                label = "Nettoyer / De-Clip",
                                checked = selections.wantCleanRescue,
                                icon = Icons.Default.CleaningServices,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_clean")
                            ) { selections = selections.copy(wantCleanRescue = !selections.wantCleanRescue); proposal = null }

                            SimpleActionToggleButton(
                                label = "Sublimer (Enhance)",
                                checked = selections.wantEnhance,
                                icon = Icons.Default.AutoFixHigh,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_enhance")
                            ) { selections = selections.copy(wantEnhance = !selections.wantEnhance); proposal = null }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SimpleActionToggleButton(
                                label = "Master V9 Pro",
                                checked = selections.wantMaster,
                                icon = Icons.Default.Tune,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_master")
                            ) { selections = selections.copy(wantMaster = !selections.wantMaster); proposal = null }

                            SimpleActionToggleButton(
                                label = "De-Hum 50/60 Hz",
                                checked = selections.wantDeHum,
                                icon = Icons.Default.GraphicEq,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_dehum")
                            ) { selections = selections.copy(wantDeHum = !selections.wantDeHum); proposal = null }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SimpleActionToggleButton(
                                label = "Watermark",
                                checked = selections.wantWatermark,
                                icon = Icons.Default.VerifiedUser,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_watermark")
                            ) { selections = selections.copy(wantWatermark = !selections.wantWatermark); proposal = null }

                            SimpleActionToggleButton(
                                label = "Exporter Format",
                                checked = selections.wantExport,
                                icon = Icons.Default.FileDownload,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_export")
                            ) { selections = selections.copy(wantExport = !selections.wantExport); proposal = null }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SimpleActionToggleButton(
                                label = "Anti-Prominence Spectrale",
                                checked = selections.wantSpectralProminence,
                                icon = Icons.Default.Equalizer,
                                modifier = Modifier.weight(1f).testTag("simple_toggle_spectral_prominence")
                            ) { selections = selections.copy(wantSpectralProminence = !selections.wantSpectralProminence); proposal = null }
                        }

                        if (selections.wantExport) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(listOf(ExportFormat.WAV_24, ExportFormat.FLAC, ExportFormat.MP3, ExportFormat.OPUS)) { fmt ->
                                    FilterChip(
                                        selected = selections.exportFormat == fmt,
                                        onClick = { selections = selections.copy(exportFormat = fmt); proposal = null },
                                        label = { Text(fmt.label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = selections.customWish,
                            onValueChange = { selections = selections.copy(customWish = it); proposal = null },
                            label = { Text("Précision libre (optionnel, ex: garder de la chaleur)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("simple_mode_wish_input")
                        )

                        Button(
                            onClick = {
                                val analysis = activeAnalysis ?: return@Button
                                buildingProposal = true
                                scope.launch {
                                    proposal = SimpleModeEngine.buildProposal(
                                        context = context,
                                        track = activeTrack,
                                        analysis = analysis,
                                        selections = selections
                                    )
                                    buildingProposal = false
                                }
                            },
                            enabled = activeAnalysis != null && !buildingProposal && !isJobRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("simple_mode_propose_button")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                when {
                                    buildingProposal -> "L'IA calcule votre proposition…"
                                    activeAnalysis == null -> "Analysez d'abord le morceau (étape 2)"
                                    else -> "Générer la proposition IA"
                                }
                            )
                        }
                    }
                }
            }

            // 3. Step 3 — AI Proposal & One-Tap Execution
            proposal?.let { prop ->
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.4.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                            .testTag("simple_mode_proposal_card")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(prop.headline, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                                    Text(
                                        prop.aiEngineLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Text(prop.aiDiagnosticNote, style = MaterialTheme.typography.bodySmall)

                            HorizontalDivider()
                            Text("Calculs & valeurs proposées :", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            prop.calculationSummary.forEach { line ->
                                Text("• $line", style = MaterialTheme.typography.bodySmall)
                            }

                            Text("Chaîne préparée :", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            prop.orderedSteps.forEach { step ->
                                Text(step, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }

                            Button(
                                onClick = {
                                    activeTrack?.let { tr ->
                                        onExecuteProposal(tr, prop) { out ->
                                            finishedOutcome = out
                                        }
                                    }
                                },
                                enabled = activeTrack != null && !isJobRunning,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("simple_mode_execute_button")
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isJobRunning) "Traitement en cours…" else "Appliquer la proposition & Terminer")
                            }
                        }
                    }
                }
            }

            // 4. Step 4 — Completion Card + A/B Listening
            val done = finishedOutcome ?: latestOutcome?.takeIf { activeTrack != null && it.beforeAnalysis.filePath == activeTrack.filePath }
            if (done != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = NominalGreen.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.4.dp, NominalGreen.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                            .testTag("simple_mode_done_card")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = NominalGreen)
                                Text("Terminé ! Fichier enregistré dans UAO-DATA/OUTPUT/", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = NominalGreen)
                            }
                            Text(done.summary, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                SimpleMetricBadge(
                                    label = "LUFS Avant → Après",
                                    value = "${"%.1f".format(Locale.US, done.beforeAnalysis.lufsIntegrated)} → ${"%.1f".format(Locale.US, done.afterAnalysis.lufsIntegrated)}",
                                    modifier = Modifier.weight(1f)
                                )
                                SimpleMetricBadge(
                                    label = "Peak Avant → Après",
                                    value = "${"%.1f".format(Locale.US, done.beforeAnalysis.truePeakDbtp)} → ${"%.1f".format(Locale.US, done.afterAnalysis.truePeakDbtp)} dBTP",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { activeTrack?.let { onPlayFile(it.filePath, it.displayName, "A") } },
                                    enabled = activeTrack != null,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Original (A)", maxLines = 1)
                                }
                                Button(
                                    onClick = { onPlayFile(done.outputPath, done.outputName, "B") },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Résultat (B)", maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val target = tracks.firstOrNull { it.filePath == done.outputPath } ?: activeTrack
                                    if (target != null) onQuickExport(target, autoFormat)
                                },
                                enabled = !isJobRunning,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("simple_mode_done_export_button")
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Exporter ce résultat (${autoFormat.label})")
                            }
                            TextButton(
                                onClick = onSwitchToExpert,
                                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)
                            ) {
                                Text("Inspecter les détails dans la Bibliothèque (Mode Expert)")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTrackPicker) {
        AlertDialog(
            onDismissRequest = { showTrackPicker = false },
            title = { Text("Choisir une piste") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(tracks, key = { it.id }) { t ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (t.id == activeTrack?.id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth().clickable {
                                onSelectTrack(t)
                                showTrackPicker = false
                            }
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(t.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${if (t.isProcessed) "OUTPUT" else "ORIGINAL"} · ${t.format} · ${t.artist.ifBlank { "Artiste inconnu" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTrackPicker = false }) { Text("Fermer") }
            }
        )
    }
}

@Composable
private fun SimpleMetricBadge(
    label: String,
    value: String,
    highlightWarn: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlightWarn) PeakAmber.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = if (highlightWarn) PeakAmber else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SimpleActionToggleButton(
    label: String,
    checked: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(
            width = if (checked) 1.5.dp else 1.dp,
            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (checked) Icons.Default.CheckBox else icon,
                contentDescription = label,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
