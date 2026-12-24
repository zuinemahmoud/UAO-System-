package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.ai.SmartAutoEngine
import com.example.core.ai.SmartAutoPriority
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.MasteringPlatformTarget
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.core.reports.UaoTxtReportBuilder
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
    onUndoAiAction: () -> Unit = {}
) {
    val context = LocalContext.current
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

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "01 · Analyze",
            subtitle = "ITU-R BS.1770-4 LOUDNESS · 4× TRUE PEAK · FFT-1024",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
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
                            .testTag("run_analyze_button")
                    ) {
                        Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (analysis == null) "Run Technical Analysis" else "Re-Analyze")
                    }
                    OutlinedButton(
                        onClick = onPlay,
                        enabled = track != null,
                        modifier = Modifier.testTag("analyze_play_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Play audio", modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (analysis == null) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Default.Analytics,
                        title = "Ready for technical inspection",
                        subtitle = "Parses format, codec, sample rate, bit depth, channels, bitrate, duration, Sample Peak, 4× True Peak (dBTP), RMS, LUFS, LRA, clipping, silence regions, DC offset, stereo phase, and 10-band FFT spectrum — 100% locally."
                    )
                }
            } else {
                // Waveform preview with live playhead when playing analyzed track
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (playheadFraction != null) "WAVEFORM PEAK ENVELOPE · LIVE PLAYHEAD" else "WAVEFORM PEAK ENVELOPE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        WaveformCanvas(peaks = analysis.waveformPeaks, playheadFraction = playheadFraction)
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
                            LevelMeterBar("SAMPLE PEAK (dBFS)", analysis.samplePeakDbfs)
                            LevelMeterBar("TRUE PEAK 4× (dBTP)", analysis.truePeakDbtp)
                            LevelMeterBar("RMS LEVEL (dBFS)", analysis.rmsDbfs)
                            LevelMeterBar("INTEGRATED LOUDNESS (LUFS)", analysis.lufsIntegrated, minDb = -48.0, maxDb = 0.0)
                        }
                    }
                }

                // Primary KPI grid (2 columns)
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile("Integrated LUFS", "%.1f".format(analysis.lufsIntegrated), Modifier.weight(1f), "Short-term max ${"%.1f".format(analysis.lufsShortTermMax)}")
                        MetricTile(
                            "True Peak 4×",
                            "%.2f dBTP".format(analysis.truePeakDbtp),
                            Modifier.weight(1f),
                            "Sample ${"%.2f dBFS".format(analysis.samplePeakDbfs)}",
                            accentColor = if (analysis.truePeakDbtp > -0.3) MaterialTheme.colorScheme.error else PeakAmber
                        )
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile("RMS Level", "%.1f dBFS".format(analysis.rmsDbfs), Modifier.weight(1f), "Crest ${"%.1f dB".format(analysis.crestFactorDb)}")
                        MetricTile("Loudness Range", "%.1f LU".format(analysis.loudnessRangeLu), Modifier.weight(1f), "Dynamic spread")
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetricTile(
                            "Clipping",
                            "${analysis.clippingSamples}",
                            Modifier.weight(1f),
                            "${analysis.clippingEvents} event(s)",
                            accentColor = if (analysis.clippingSamples > 0) MaterialTheme.colorScheme.error else NominalGreen
                        )
                        MetricTile(
                            "Stereo Phase",
                            "%.2f".format(analysis.stereoCorrelation),
                            Modifier.weight(1f),
                            if (analysis.stereoCorrelation >= 0) "Mono compatible" else "Phase risk",
                            accentColor = if (analysis.stereoCorrelation < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                // 10-band FFT spectrum
                item {
                    SpectrumCanvas(bandsDbA = analysis.spectrumBandsDb, labelA = "Spectrum")
                }

                // Loudness Target Compliance card
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("PLATFORM LOUDNESS COMPLIANCE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            val targets = listOf(
                                MasteringPlatformTarget.SPOTIFY,
                                MasteringPlatformTarget.APPLE_MUSIC,
                                MasteringPlatformTarget.PODCAST,
                                MasteringPlatformTarget.CLUB_CD
                            )
                            targets.forEach { target ->
                                val delta = analysis.lufsIntegrated - target.targetLufs
                                val tpOk = analysis.truePeakDbtp <= target.ceilingDbtp + 0.05
                                val lufsOk = abs(delta) <= 1.5
                                val statusColor = when {
                                    !tpOk -> MaterialTheme.colorScheme.error
                                    lufsOk -> NominalGreen
                                    else -> PeakAmber
                                }
                                val statusLabel = when {
                                    !tpOk -> "TP HIGH"
                                    lufsOk -> "READY"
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
                                            "Target ${"%.1f".format(target.targetLufs)} LUFS · max ${"%.1f".format(target.ceilingDbtp)} dBTP",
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
                            Text("DIAGNOSTICS & ISSUES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            analysis.issues.forEach { issue ->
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

                // Offline conflict-resolving Smart Auto Recommendation (read-only / opt-in)
                item {
                    val rec = remember(analysis, track?.id) {
                        SmartAutoEngine.analyzeAndRecommend(analysis, track)
                    }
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
                                Text("SMART AUTO (OFFLINE · READ-ONLY)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text("${rec.confidencePercent}% · ${rec.signalProfile}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(rec.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "Safe preset: ${rec.suggestedPresetId} · Target: ${"%.0f".format(rec.suggestedTargetLufs)} LUFS",
                                style = MaterialTheme.typography.labelSmall,
                                color = NominalGreen
                            )
                            rec.rankedActions.forEach { action ->
                                val badgeColor = when (action.priority) {
                                    SmartAutoPriority.CRITICAL -> MaterialTheme.colorScheme.error
                                    SmartAutoPriority.HIGH -> PeakAmber
                                    SmartAutoPriority.NORMAL -> MaterialTheme.colorScheme.primary
                                    SmartAutoPriority.INFO -> NominalGreen
                                }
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
                                        Text(action.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                        Text("${action.moduleHint} — ${action.reason}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }

                // Silence regions
                if (analysis.silenceRegions.isNotEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("SILENCE REGIONS (${analysis.silenceRegions.size})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                analysis.silenceRegions.take(6).forEach { r ->
                                    Text(
                                        "${formatDuration(r.startMs)} → ${formatDuration(r.endMs)}  (${r.durationMs} ms)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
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
                            Text("TECHNICAL SPECIFICATIONS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TechRow("Format", analysis.format)
                            TechRow("Codec", analysis.codec)
                            TechRow("Source Mode", analysis.containerDetails)
                            TechRow("Duration", "${formatDuration(analysis.durationMs)} (${analysis.durationMs} ms)")
                            TechRow("Sample Rate", "${analysis.sampleRate} Hz")
                            TechRow("Bit Depth", if (analysis.bitDepth > 0) "${analysis.bitDepth}-bit" else "Non disponible")
                            TechRow("Channels", when {
                                analysis.channels <= 0 -> "Non disponible"
                                analysis.channels == 1 -> "1 (Mono)"
                                analysis.channels == 2 -> "2 (Stereo)"
                                else -> "${analysis.channels} ch"
                            })
                            TechRow("Bitrate", if (analysis.bitrateKbps > 0) "${analysis.bitrateKbps} kbps" else "Non disponible")
                            TechRow("File Size", formatBytes(analysis.sizeBytes))
                            TechRow("DC Offset", "${formatDb(analysis.dcOffsetDb, "dBFS")} (${"%.4f".format(analysis.dcOffsetLinear)})")
                            TechRow("SHA-256", analysis.sha256.take(28) + "…")
                        }
                    }
                }

                // Export & Share TXT report
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val base = PathSecurity.sanitizeBaseName(analysis.fileName)
                                txtExporter.launch("${base}_analysis.txt")
                            },
                            modifier = Modifier.weight(1f).testTag("export_analysis_txt_button")
                        ) {
                            Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export TXT", maxLines = 1)
                        }
                        if (storage != null) {
                            OutlinedButton(
                                onClick = {
                                    val txt = UaoTxtReportBuilder.formatAnalysisReport(analysis)
                                    val file = storage.writeTextReportFile("analysis_${PathSecurity.sanitizeBaseName(analysis.fileName)}", txt)
                                    val intent = storage.buildShareIntent(file, "text/plain")
                                    context.startActivity(Intent.createChooser(intent, "Share TXT Report"))
                                },
                                modifier = Modifier.weight(1f).testTag("share_analysis_txt_button")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share TXT", maxLines = 1)
                            }
                        }
                    }
                }

                // Quick next step actions
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { onOpenNextModule(ModuleType.CLEANING) }, modifier = Modifier.weight(1f)) {
                            Text("Clean")
                        }
                        Button(onClick = { onOpenNextModule(ModuleType.MASTER) }, modifier = Modifier.weight(1f)) {
                            Text("Master V9")
                        }
                    }
                }
            }

            item {
                UaoAiAssistantCard(
                    module = ModuleType.ANALYZE,
                    aiState = aiState,
                    quickPrompts = listOf("Diagnostiquer les mesures", "Que corriger avant master ?"),
                    onAsk = onAskAi,
                    onClear = onClearAi,
                    onUpdateActionParam = onUpdateActionParam,
                    onPreviewAction = onPreviewAction,
                    onApplyAction = onApplyAction,
                    onApplyAllActions = onApplyAllActions,
                    canUndoAiAction = canUndoAiAction,
                    onUndoAiAction = onUndoAiAction
                )
            }
        }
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
