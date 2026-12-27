package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiUiState
import com.example.core.autopilot.ContextualAutoEngine
import com.example.core.autopilot.ContextualAutoSuggestion
import com.example.core.dsp.AudioEditorEngine
import com.example.core.live.LiveAudioPlayer
import com.example.core.live.LiveFftAnalyzer
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Visualizer Studio (V4.3):
 * - Real Hann-windowed 1024-pt FFT logarithmic spectrum with EMA smoothing & Peak Hold
 * - Oscilloscope trace with reused Path (zero per-frame Path allocations)
 * - Vectorscope (stereo Lissajous L vs R) in full mode
 * - Waveform envelope (properly keyed by both track path and lightMode)
 * - Live Peak / RMS / Correlation / GR meters
 */
@Composable
fun VisualizerStudioScreen(
    track: AudioTrackItem?,
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {}
) {
    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = LiveAudioPlayer.dspChain.latestTelemetry
    var lightMode by remember { mutableStateOf(true) }
    var filePeaks by remember(track?.id) { mutableStateOf<List<Float>>(emptyList()) }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }

    val fftAnalyzer = remember { LiveFftAnalyzer(fftSize = 1024, bandCount = 24) }
    val fftWindow = remember { FloatArray(1024) }
    val scopePath = remember { Path() }

    // Decoupled FFT update triggered only on new telemetry sequence ticks
    remember(telemetrySeq) {
        val count = LiveAudioPlayer.dspChain.copyRecentFftWindowInto(fftWindow)
        if (count > 0) {
            fftAnalyzer.analyze(
                window = fftWindow,
                sampleRate = telemetry.sampleRate,
                smoothing = 0.62f,
                peakDecay = 0.018f
            )
        }
        telemetrySeq
    }

    LaunchedEffect(track?.filePath, lightMode) {
        val t = track ?: return@LaunchedEffect
        filePeaks = withContext(Dispatchers.IO) {
            val f = File(t.filePath)
            if (f.exists() && f.extension.equals("wav", ignoreCase = true)) {
                AudioEditorEngine.extractWaveformPeaks(f, if (lightMode) 64 else 120)
            } else emptyList()
        }
    }

    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.secondary
    val wellBg = MaterialTheme.colorScheme.surfaceVariant
    val errorColor = MaterialTheme.colorScheme.error

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "24 · Visualizer Studio",
            subtitle = "REAL 1024-PT HANN FFT · OSCILLOSCOPE · VECTORSCOPE · WAVEFORM",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            item {
                ContextualAutoModuleCard(
                    moduleTitle = "Interprétation Télémétrie",
                    suggestion = autoSuggestion,
                    onRunAuto = {
                        autoSuggestion = ContextualAutoEngine.suggestForVisualizer(
                            track = track,
                            peakL = telemetry.peakL,
                            peakR = telemetry.peakR,
                            correlation = telemetry.correlation,
                            analysis = analysis
                        )
                    }
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Rendu léger / économe (économie batterie & RAM)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(
                        checked = lightMode,
                        onCheckedChange = { lightMode = it },
                        modifier = Modifier.testTag("visualizer_light_mode_switch")
                    )
                }
            }

            // Live Meters
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Peak L: ${"%.2f".format(telemetry.peakL)}", style = MaterialTheme.typography.labelSmall, color = if (telemetry.peakL > 0.95f) errorColor else NominalGreen)
                        Text("Peak R: ${"%.2f".format(telemetry.peakR)}", style = MaterialTheme.typography.labelSmall, color = if (telemetry.peakR > 0.95f) errorColor else NominalGreen)
                        Text("RMS: ${"%.2f".format((telemetry.rmsL + telemetry.rmsR) * 0.5f)}", style = MaterialTheme.typography.labelSmall)
                        Text("Corr: ${"%.2f".format(telemetry.correlation)}", style = MaterialTheme.typography.labelSmall, color = if (telemetry.correlation < 0f) PeakAmber else primary)
                    }
                }
            }

            // Real Hann FFT Spectrum Analyzer with Peak Hold
            item {
                VisualizerCard("REAL FFT SPECTRUM (HANN 1024 · LOG BANDS · PEAK HOLD)") {
                    val bands = fftAnalyzer.bandsNormalized
                    val peaks = fftAnalyzer.peakHoldNormalized
                    Canvas(modifier = Modifier.fillMaxWidth().height(124.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                        val count = bands.size
                        val bw = size.width / count.toFloat()
                        val drawTick = telemetrySeq // subscribe canvas draw
                        if (drawTick >= 0L) {
                            for (b in 0 until count) {
                                val mag = bands[b].coerceIn(0.01f, 1f)
                                val h = mag * (size.height * 0.90f)
                                val x = b * bw + 2f
                                val w = (bw - 4f).coerceAtLeast(2f)
                                drawRect(
                                    color = if (mag > 0.85f) PeakAmber else primary,
                                    topLeft = Offset(x, size.height - h),
                                    size = Size(w, h)
                                )
                                // Peak Hold marker
                                val ph = peaks[b].coerceIn(0.02f, 1f) * (size.height * 0.90f)
                                val py = (size.height - ph).coerceIn(2f, size.height - 2f)
                                drawLine(
                                    color = accent,
                                    start = Offset(x, py),
                                    end = Offset(x + w, py),
                                    strokeWidth = 2.5f
                                )
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("30 Hz", style = MaterialTheme.typography.labelSmall)
                        Text("250 Hz", style = MaterialTheme.typography.labelSmall)
                        Text("1 kHz", style = MaterialTheme.typography.labelSmall)
                        Text("4 kHz", style = MaterialTheme.typography.labelSmall)
                        Text("18 kHz", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Oscilloscope (reused Path, zero allocation)
            item {
                VisualizerCard("OSCILLOSCOPE (LIVE PCM)") {
                    val samples = telemetry.waveformSamples
                    val n = telemetry.sampleCount.coerceAtMost(samples.size)
                    Canvas(modifier = Modifier.fillMaxWidth().height(116.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                        val midY = size.height / 2f
                        drawLine(color = primary.copy(alpha = 0.25f), start = Offset(0f, midY), end = Offset(size.width, midY), strokeWidth = 1f)
                        if (n > 1 && telemetrySeq >= 0L) {
                            scopePath.reset()
                            val step = size.width / (n - 1).toFloat()
                            for (i in 0 until n) {
                                val x = i * step
                                val y = midY - samples[i].coerceIn(-1f, 1f) * (midY * 0.85f)
                                if (i == 0) scopePath.moveTo(x, y) else scopePath.lineTo(x, y)
                            }
                            drawPath(scopePath, color = primary, style = Stroke(width = 2.5f))
                        }
                    }
                }
            }

            // Vectorscope (Lissajous L/R)
            if (!lightMode) {
                item {
                    VisualizerCard("VECTORSCOPE (STEREO L/R)") {
                        val lArr = telemetry.waveformSamples
                        val rArr = telemetry.rightSamples
                        val count = telemetry.sampleCount.coerceAtMost(minOf(lArr.size, rArr.size))
                        Canvas(modifier = Modifier.fillMaxWidth().height(140.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val rad = minOf(cx, cy) * 0.82f
                            drawLine(accent.copy(alpha = 0.25f), Offset(cx - rad, cy), Offset(cx + rad, cy), 1f)
                            drawLine(accent.copy(alpha = 0.25f), Offset(cx, cy - rad), Offset(cx, cy + rad), 1f)
                            if (telemetrySeq >= 0L) {
                                for (i in 0 until count) {
                                    val x = cx + (lArr[i] - rArr[i]) * 0.5f * rad
                                    val y = cy - (lArr[i] + rArr[i]) * 0.5f * rad
                                    drawCircle(color = primary.copy(alpha = 0.8f), radius = 2.5f, center = Offset(x, y))
                                }
                            }
                        }
                    }
                }
            }

            // Track Waveform Envelope
            item {
                VisualizerCard("WAVEFORM ENVELOPE (SELECTED TRACK)") {
                    Canvas(modifier = Modifier.fillMaxWidth().height(90.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                        val midY = size.height / 2f
                        if (filePeaks.isNotEmpty()) {
                            val step = size.width / filePeaks.size.toFloat()
                            filePeaks.forEachIndexed { idx, p ->
                                val h = p.coerceIn(0.02f, 1f) * (midY * 0.9f)
                                val x = idx * step + step * 0.5f
                                drawLine(color = accent, start = Offset(x, midY - h), end = Offset(x, midY + h), strokeWidth = maxOf(1.5f, step * 0.6f))
                            }
                        }
                    }
                }
            }

            item {
                UaoAiAssistantCard(
                    module = ModuleType.VISUALIZER_STUDIO,
                    aiState = aiState,
                    quickPrompts = listOf(
                        "Interpréter le spectre FFT et la phase",
                        "Pourquoi la corrélation stéréo baisse ?",
                        "Vérifier la compatibilité mono"
                    ),
                    onAsk = onAskAi,
                    onClear = onClearAi
                )
            }
        }
    }
}

@Composable
private fun VisualizerCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}
