package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AiUiState
import com.example.core.ai.SmartAutoEngine
import com.example.core.ai.SmartAutoPriority
import com.example.core.intelligence.SmartIntelligenceOrchestrator
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.MasteringPlatformTarget
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.reports.UaoTxtReportBuilder
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.security.PathSecurity
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlin.math.abs

@Composable
fun AnalyzeScreen(
    track: AudioTrackItem?,
    analysis: AnalysisResult?,
    aiState: AiUiState,
    onAskAi: (String) -> Unit,
    onClearAi: () -> Unit,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onRunAnalyze: () -> Unit,
    onPlay: () -> Unit,
    onOpenNextModule: (ModuleType) -> Unit,
    playback: PlaybackState = PlaybackState(),
    storage: UaoStorageManager? = null,
    onMessage: (String) -> Unit = {},
    contextualAutoSuggestion: com.example.core.autopilot.ContextualAutoSuggestion? = null,
    onContextualAuto: () -> Unit = {},
    onUpdateActionParam: (String, String, Float?, Boolean?) -> Unit = { _, _, _, _ -> },
    onPreviewAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAllActions: (List<com.example.core.ai.AiRecommendedAction>) -> Unit = {},
    canUndoAiAction: Boolean = false,
    onUndoAiAction: () -> Unit = {},
    onSuggestCleanSetup: ((String) -> Unit)? = null,
    onApplyCleanSuggestion: (() -> Unit)? = null,
    onSuggestMasterSetup: ((String) -> Unit)? = null,
    onApplyMasterSuggestion: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Aperçu, 1 = Spectre & Normes, 2 = IA & Actions

    val txtExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val a = analysis ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            try {
                val txt = UaoTxtReportBuilder.formatAnalysisReport(a)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(txt.toByteArray(Charsets.UTF_8))
                }
                onMessage("TXT analysis report saved.")
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "ANALYZE", "Export rapport TXT échoué: ${e.message}", e)
                onMessage("TXT export failed: ${e.message}")
            }
        }
    }

    val playheadFraction = if (
        analysis != null &&
        playback.activePath == analysis.filePath &&
        playback.durationMs > 0
    ) {
        (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
    } else null

    val scoreSummary = remember(analysis) { analysis?.let { SmartIntelligenceOrchestrator.score(it) } }
    val smartRec = remember(analysis, track?.id) { analysis?.let { SmartAutoEngine.analyzeAndRecommend(it, track) } }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "01 · Analyze",
            subtitle = "ITU-R BS.1770-4 LOUDNESS · 4× TRUE PEAK · FFT-1024",
            onBack = onBack
        )

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 860.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ActiveTrackBanner(track = track, onChangeTrack = onChangeTrack)
            }
            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Analyze",
                    suggestion = contextualAutoSuggestion?.takeIf { it.module == ModuleType.ANALYZE },
                    onRunAuto = onContextualAuto
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRunAnalyze,
                        enabled = track != null,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("run_analyze_button")
                    ) {
                        Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (analysis == null) "Lancer l'analyse" else "Ré-analyser")
                    }
                    OutlinedButton(
                        onClick = onPlay,
                        enabled = track != null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("analyze_play_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Lire la piste", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // 3-View Segmented Selector
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        label = { Text("Aperçu", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = { Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { stateDescription = if (selectedTab == 0) "Sélectionné" else "Non sélectionné" }.testTag("analyze_tab_overview")
                    )
                    FilterChip(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        label = { Text("Spectre", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { stateDescription = if (selectedTab == 1) "Sélectionné" else "Non sélectionné" }.testTag("analyze_tab_spectrum")
                    )
                    FilterChip(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        label = { Text("IA & Actions", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1.1f).heightIn(min = 48.dp).semantics { stateDescription = if (selectedTab == 2) "Sélectionné" else "Non sélectionné" }.testTag("analyze_tab_ai")
                    )
                }
            }

            if (analysis == null && selectedTab != 2) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.Analytics,
                        title = "Prêt pour l'inspection technique",
                        subtitle = "Mesure localement : format, codec, fréquence, bits, canaux, débit, durée, Sample Peak, 4× True Peak (dBTP), RMS, LUFS, LRA, clipping, silences, offset DC, phase stéréo et spectre FFT 10 bandes."
                    )
                }
            } else when (selectedTab) {
                0 -> {
                    val a = analysis
                    if (a != null) {
                    val s = scoreSummary ?: SmartIntelligenceOrchestrator.score(a)
                    val rec = smartRec ?: SmartAutoEngine.analyzeAndRecommend(a, track)

                    // Real Audio Health Score Card
                    item {
                        val scoreColor = when {
                            s.overallScore >= 85 -> NominalGreen
                            s.overallScore >= 65 -> PeakAmber
                            else -> MaterialTheme.colorScheme.error
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, scoreColor.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                .testTag("analyze_health_score_card"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("SCORE SANTÉ AUDIO", style = MaterialTheme.typography.labelSmall, color = scoreColor, modifier = Modifier.semantics { heading() })
                                        Text(
                                            "${s.overallScore}/100 · ${rec.signalProfile}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            "${rec.warnings.size} alerte(s) · Confiance ${rec.confidencePercent}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(scoreColor.copy(alpha = 0.16f))
                                            .border(1.5.dp, scoreColor, RoundedCornerShape(14.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "${s.overallScore}",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = scoreColor
                                        )
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ScoreMiniPill("Loudness", s.loudnessScore, Modifier.weight(1f))
                                    ScoreMiniPill("Crêtes", s.peakSafetyScore, Modifier.weight(1f))
                                    ScoreMiniPill("Stéréo", s.stereoScore, Modifier.weight(1f))
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (onSuggestCleanSetup != null) {
                                        FilledTonalButton(
                                            onClick = {
                                                selectedTab = 2
                                                onSuggestCleanSetup("Nettoyage intelligent selon l'analyse")
                                            },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analyze_quick_ai_clean")
                                        ) {
                                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Auto-Clean IA", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    if (onSuggestMasterSetup != null) {
                                        Button(
                                            onClick = {
                                                selectedTab = 2
                                                onSuggestMasterSetup("Auto-Master streaming adapté aux mesures")
                                            },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analyze_quick_ai_master")
                                        ) {
                                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Auto-Master", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Interactive high-resolution waveform with zoom, region selection & live playhead
                    item {
                        val waveData = remember(a.waveformPeaks, track?.durationMs) {
                            com.example.core.audio.HighResWaveformData.fromPeaksOnly(
                                peaks = a.waveformPeaks,
                                durationMs = track?.durationMs ?: 0L
                            )
                        }
                        var inspectRegion by remember(track?.id) {
                            mutableStateOf(com.example.core.audio.WaveformRegion.FULL)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (playheadFraction != null) "FORME D'ONDE INTERACTIVE · TÊTE DE LECTURE EN DIRECT" else "FORME D'ONDE INTERACTIVE (ZOOM & SÉLECTION)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            com.example.ui.components.HighResWaveformView(
                                waveform = waveData,
                                region = inspectRegion,
                                onRegionChange = { inspectRegion = it },
                                playheadFraction = playheadFraction,
                                canvasHeight = 136.dp,
                                initialToolMode = com.example.ui.components.WaveformToolMode.PAN,
                                emptyMessage = "Aucune enveloppe audio disponible."
                            )
                        }
                    }

                    // Live meter bars
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                LevelMeterBar("SAMPLE PEAK (dBFS)", a.samplePeakDbfs)
                                LevelMeterBar("TRUE PEAK 4× (dBTP)", a.truePeakDbtp)
                                LevelMeterBar("RMS LEVEL (dBFS)", a.rmsDbfs)
                                LevelMeterBar("LOUDNESS INTÉGRÉ (LUFS)", a.lufsIntegrated, minDb = -48.0, maxDb = 0.0)
                            }
                        }
                    }

                    // Primary KPI grid (2 columns)
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricTile(
                                "LUFS intégré",
                                "%.1f".format(a.lufsIntegrated),
                                Modifier.weight(1f),
                                stringResource(R.string.analyze_lufs_sub_fmt, a.lufsShortTermMax, a.lufsMomentaryMax)
                            )
                            MetricTile(
                                "True Peak 4×",
                                "%.2f dBTP".format(a.truePeakDbtp),
                                Modifier.weight(1f),
                                "Sample ${"%.2f dBFS".format(a.samplePeakDbfs)}",
                                accentColor = if (a.truePeakDbtp > -0.3) MaterialTheme.colorScheme.error else PeakAmber
                            )
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricTile("Niveau RMS", "%.1f dBFS".format(a.rmsDbfs), Modifier.weight(1f), "Crest ${"%.1f dB".format(a.crestFactorDb)}")
                            MetricTile("Plage LRA", "%.1f LU".format(a.loudnessRangeLu), Modifier.weight(1f), "Dynamique")
                        }
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricTile(
                                "Écrêtage",
                                "${a.clippingSamples}",
                                Modifier.weight(1f),
                                "${a.clippingEvents} événement(s)",
                                accentColor = if (a.clippingSamples > 0) MaterialTheme.colorScheme.error else NominalGreen
                            )
                            MetricTile(
                                "Phase stéréo",
                                "%.2f".format(a.stereoCorrelation),
                                Modifier.weight(1f),
                                if (a.stereoCorrelation >= 0) "Compatible mono" else "Risque phase",
                                accentColor = if (a.stereoCorrelation < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                    item {
                        val balanceStatus = when {
                            abs(a.stereoBalanceDb) < 0.3 -> stringResource(R.string.analyze_balance_centered)
                            a.stereoBalanceDb < 0.0 -> stringResource(R.string.analyze_balance_left)
                            else -> stringResource(R.string.analyze_balance_right)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricTile(
                                stringResource(R.string.analyze_balance_lr),
                                "%+.1f dB".format(a.stereoBalanceDb),
                                Modifier.weight(1f).testTag("analyze_balance_tile"),
                                balanceStatus,
                                accentColor = if (abs(a.stereoBalanceDb) >= 1.5) PeakAmber else NominalGreen
                            )
                            Spacer(Modifier.weight(1f))
                        }
                    }

                    // Diagnostics / Issues
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("DIAGNOSTICS & ANOMALIES (${a.issues.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                a.issues.forEach { issue ->
                                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        val isNominal = issue.startsWith("Nominal")
                                        Icon(
                                            imageVector = if (isNominal) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                                            contentDescription = null,
                                            tint = if (isNominal) NominalGreen else PeakAmber,
                                            modifier = Modifier.size(16.dp).padding(top = 2.dp)
                                        )
                                        Text(issue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        }
                    }

                    // Cross-module interconnectivity
                    item {
                        ModuleInterconnectStrip(
                            targets = listOf(
                                ModuleType.CLEANING to "Cleaning",
                                ModuleType.MASTER to "Master V9",
                                ModuleType.ENHANCE to "Enhance",
                                ModuleType.COMPARE to "Compare",
                                ModuleType.VOCAL_STUDIO to "Vocal Studio",
                                ModuleType.FINGERPRINT to "Fingerprint",
                                ModuleType.WATERMARK to "Watermark",
                                ModuleType.METADATA to "Metadata",
                                ModuleType.EXPORT to "Export"
                            ),
                            onOpenModule = onOpenNextModule
                        )
                    }
                    }
                }

                1 -> {
                    val a = analysis
                    if (a != null) {
                    // 10-band FFT spectrum
                    item {
                        SpectrumCanvas(bandsDbA = a.spectrumBandsDb, labelA = "Spectre FFT 10 bandes")
                    }

                    // Extended 6-Platform Loudness Target Compliance card
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("CONFORMITÉ PLATEFORMES (6 CIBLES)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                val targets = listOf(
                                    MasteringPlatformTarget.SPOTIFY,
                                    MasteringPlatformTarget.APPLE_MUSIC,
                                    MasteringPlatformTarget.YOUTUBE,
                                    MasteringPlatformTarget.PODCAST,
                                    MasteringPlatformTarget.CLUB_CD,
                                    MasteringPlatformTarget.EBU_BROADCAST
                                )
                                targets.forEach { target ->
                                    val delta = a.lufsIntegrated - target.targetLufs
                                    val tpOk = a.truePeakDbtp <= target.ceilingDbtp + 0.05
                                    val lufsOk = abs(delta) <= 1.5
                                    val statusColor = when {
                                        !tpOk -> MaterialTheme.colorScheme.error
                                        lufsOk -> NominalGreen
                                        else -> PeakAmber
                                    }
                                    val statusLabel = when {
                                        !tpOk -> "TP HAUT"
                                        lufsOk -> "CONFORME"
                                        else -> formatSignedDb(delta, "LU")
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(target.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                            Text(
                                                "Cible ${"%.1f".format(target.targetLufs)} LUFS · max ${"%.1f".format(target.ceilingDbtp)} dBTP",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(statusColor.copy(alpha = 0.14f))
                                                .border(1.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        ) {
                                            Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = statusColor)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Silence regions
                    if (a.silenceRegions.isNotEmpty()) {
                        val totalSilenceMs = a.silenceRegions.sumOf { it.durationMs }
                        item {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("ZONES DE SILENCE (${a.silenceRegions.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("Total : ${totalSilenceMs} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    a.silenceRegions.take(8).forEach { r ->
                                        Text(
                                            "${formatDuration(r.startMs)} → ${formatDuration(r.endMs)}  (${r.durationMs} ms)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onOpenNextModule(ModuleType.CLEANING) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Aller au Cleaning (Trim Silences)")
                                    }
                                }
                            }
                        }
                    }

                    // Technical metadata table
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("SPÉCIFICATIONS TECHNIQUES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TechRow("Format", a.format)
                                TechRow("Codec", a.codec)
                                TechRow("Mode source", a.containerDetails)
                                TechRow("Durée", "${formatDuration(a.durationMs)} (${a.durationMs} ms)")
                                TechRow("Fréquence", "${a.sampleRate} Hz")
                                TechRow("Profondeur", if (a.bitDepth > 0) "${a.bitDepth}-bit" else "Non disponible")
                                TechRow("Canaux", when {
                                    a.channels <= 0 -> "Non disponible"
                                    a.channels == 1 -> "1 (Mono)"
                                    a.channels == 2 -> "2 (Stéréo)"
                                    else -> "${a.channels} ch"
                                })
                                TechRow("Débit", if (a.bitrateKbps > 0) "${a.bitrateKbps} kbps" else "Non disponible")
                                TechRow("Taille", formatBytes(a.sizeBytes))
                                TechRow("Offset DC", "${formatDb(a.dcOffsetDb, "dBFS")} (${"%.4f".format(a.dcOffsetLinear)})")
                                TechRow("Clips / Évén.", "${a.clippingSamples} / ${a.clippingEvents}")
                                TechRow("SHA-256", a.sha256.take(28) + "…")
                            }
                        }
                    }

                    // Export & Share TXT report
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val base = PathSecurity.sanitizeBaseName(a.fileName)
                                    txtExporter.launch("${base}_analysis.txt")
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("export_analysis_txt_button")
                            ) {
                                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export TXT", maxLines = 1)
                            }
                            if (storage != null) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val txt = UaoTxtReportBuilder.formatAnalysisReport(a)
                                            val file = storage.writeTextReportFile("analysis_${PathSecurity.sanitizeBaseName(a.fileName)}", txt)
                                            val intent = storage.buildShareIntent(file, "text/plain")
                                            context.startActivity(Intent.createChooser(intent, "Partager le rapport TXT"))
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("share_analysis_txt_button")
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Partager TXT", maxLines = 1)
                                }
                            }
                        }
                    }
                    }
                }

                else -> {
                    // Tab 2: IA & Actions
                    if (smartRec != null) {
                        item {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                    .testTag("smart_auto_recommendation_card"),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("SMART AUTO · PRIORITÉS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("${smartRec.confidencePercent}% · ${smartRec.signalProfile}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(smartRec.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                    Text(
                                        "Preset sûr : ${smartRec.suggestedPresetId} · Cible : ${"%.0f".format(smartRec.suggestedTargetLufs)} LUFS",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NominalGreen
                                    )
                                    smartRec.rankedActions.forEach { action ->
                                        val badgeColor = when (action.priority) {
                                            SmartAutoPriority.CRITICAL -> MaterialTheme.colorScheme.error
                                            SmartAutoPriority.HIGH -> PeakAmber
                                            SmartAutoPriority.NORMAL -> MaterialTheme.colorScheme.primary
                                            SmartAutoPriority.INFO -> NominalGreen
                                        }
                                        val jumpModule = resolveModuleFromHint(action.moduleHint)
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.Top
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(badgeColor.copy(alpha = 0.14f))
                                                            .border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(action.priority.name, style = MaterialTheme.typography.labelSmall, color = badgeColor)
                                                    }
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(action.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                                        Text("${action.moduleHint} — ${action.reason}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                                if (jumpModule != null) {
                                                    OutlinedButton(
                                                        onClick = { onOpenNextModule(jumpModule) },
                                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                                    ) {
                                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(6.dp))
                                                        Text("Ouvrir ${jumpModule.title}")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        UaoAiAssistantCard(
                            module = ModuleType.ANALYZE,
                            aiState = aiState,
                            quickPrompts = listOf(
                                "Diagnostiquer les mesures",
                                "Auto-Clean adapté aux défauts",
                                "Auto-Master streaming",
                                "Que corriger avant master ?",
                                "Optimiser pour voix / podcast"
                            ),
                            onAsk = onAskAi,
                            onClear = onClearAi,
                            onSuggestCleanSetup = onSuggestCleanSetup,
                            onApplyCleanSuggestion = onApplyCleanSuggestion,
                            onSuggestMasterSetup = onSuggestMasterSetup,
                            onApplyMasterSuggestion = onApplyMasterSuggestion,
                            onUpdateActionParam = onUpdateActionParam,
                            onPreviewAction = onPreviewAction,
                            onApplyAction = onApplyAction,
                            onApplyAllActions = onApplyAllActions,
                            canUndoAiAction = canUndoAiAction,
                            onUndoAiAction = onUndoAiAction
                        )
                    }
                    item {
                        ModuleInterconnectStrip(
                            targets = listOf(
                                ModuleType.CLEANING to "Cleaning",
                                ModuleType.MASTER to "Master V9",
                                ModuleType.ENHANCE to "Enhance",
                                ModuleType.COMPARE to "Compare",
                                ModuleType.EXPORT to "Export"
                            ),
                            onOpenModule = onOpenNextModule
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ScoreMiniPill(label: String, score: Int, modifier: Modifier = Modifier) {
    val tint = when {
        score >= 85 -> NominalGreen
        score >= 65 -> PeakAmber
        else -> MaterialTheme.colorScheme.error
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.12f),
        modifier = modifier.border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text("$score/100", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = tint)
        }
    }
}

private fun resolveModuleFromHint(hint: String): ModuleType? {
    val u = hint.uppercase()
    return when {
        "CLEAN" in u -> ModuleType.CLEANING
        "MASTER" in u -> ModuleType.MASTER
        "ENHANCE" in u -> ModuleType.ENHANCE
        "COVER" in u -> ModuleType.COVER_STUDIO
        "METADATA" in u -> ModuleType.METADATA
        "CONSOLE" in u -> ModuleType.LIVE_CONSOLE
        "EXPORT" in u -> ModuleType.EXPORT
        else -> null
    }
}

@Composable
private fun TechRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
