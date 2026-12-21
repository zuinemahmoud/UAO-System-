package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.ui.components.*
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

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
    onOpenNextModule: (ModuleType) -> Unit
) {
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
                // Waveform preview
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("WAVEFORM PEAK ENVELOPE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        WaveformCanvas(peaks = analysis.waveformPeaks)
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
                            TechRow("Bit Depth", "${analysis.bitDepth}-bit")
                            TechRow("Channels", if (analysis.channels == 1) "1 (Mono)" else "${analysis.channels} (Stereo)")
                            TechRow("Bitrate", "${analysis.bitrateKbps} kbps")
                            TechRow("File Size", formatBytes(analysis.sizeBytes))
                            TechRow("DC Offset", "${formatDb(analysis.dcOffsetDb, "dBFS")} (${"%.4f".format(analysis.dcOffsetLinear)})")
                            TechRow("SHA-256", analysis.sha256.take(28) + "…")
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
                    onClear = onClearAi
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
