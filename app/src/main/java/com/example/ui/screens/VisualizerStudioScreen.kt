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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.dsp.AudioEditorEngine
import com.example.core.live.LiveAudioPlayer
import com.example.core.models.AudioTrackItem
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * Visualizer Studio displaying real signal telemetry from [LiveAudioPlayer]
 * and real waveform peaks extracted from the selected WAV file:
 * - Spectrum bars (energy bands)
 * - Oscilloscope trace
 * - Vectorscope (stereo Lissajous L vs R)
 * - Waveform envelope
 * - Lightweight mode toggle for modest 4 GB RAM devices
 */
@Composable
fun VisualizerStudioScreen(
    track: AudioTrackItem?,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit
) {
    val telemetry by LiveAudioPlayer.telemetry.collectAsState()
    var lightMode by remember { mutableStateOf(true) }
    var filePeaks by remember(track?.id) { mutableStateOf<List<Float>>(emptyList()) }

    LaunchedEffect(track?.filePath) {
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

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "24 · Visualizer Studio",
            subtitle = "SPECTRUM · OSCILLOSCOPE · VECTORSCOPE · WAVEFORM",
            onBack = onBack
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ActiveTrackBanner(track, onChangeTrack) }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Lightweight rendering (Galaxy A05s)", style = MaterialTheme.typography.bodySmall)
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
                        Text("Peak L: ${"%.2f".format(telemetry.peakL)}", style = MaterialTheme.typography.labelSmall, color = if (telemetry.peakL > 0.95f) MaterialTheme.colorScheme.error else NominalGreen)
                        Text("Peak R: ${"%.2f".format(telemetry.peakR)}", style = MaterialTheme.typography.labelSmall, color = if (telemetry.peakR > 0.95f) MaterialTheme.colorScheme.error else NominalGreen)
                        Text("RMS: ${"%.2f".format((telemetry.rmsL + telemetry.rmsR) * 0.5f)}", style = MaterialTheme.typography.labelSmall)
                        Text("Corr: ${"%.2f".format(telemetry.correlation)}", style = MaterialTheme.typography.labelSmall, color = if (telemetry.correlation < 0f) PeakAmber else primary)
                    }
                }
            }

            // Oscilloscope
            item {
                VisualizerCard("OSCILLOSCOPE (LIVE PCM)") {
                    val samples = telemetry.waveformSamples
                    Canvas(modifier = Modifier.fillMaxWidth().height(120.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                        val midY = size.height / 2f
                        drawLine(color = primary.copy(alpha = 0.25f), start = Offset(0f, midY), end = Offset(size.width, midY), strokeWidth = 1f)
                        if (samples.size > 1) {
                            val path = Path()
                            val step = size.width / (samples.size - 1).toFloat()
                            samples.forEachIndexed { idx, s ->
                                val x = idx * step
                                val y = midY - s.coerceIn(-1f, 1f) * (midY * 0.85f)
                                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, color = primary, style = Stroke(width = 2.5f))
                        }
                    }
                }
            }

            // Spectrum Energy Bars (computed cleanly from live PCM blocks without heavy allocations)
            item {
                VisualizerCard("SPECTRUM ENERGY (LIVE)") {
                    val samples = telemetry.waveformSamples
                    val bars = if (lightMode) 16 else 32
                    Canvas(modifier = Modifier.fillMaxWidth().height(110.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                        val bw = size.width / bars.toFloat()
                        val chunk = (samples.size / bars).coerceAtLeast(1)
                        for (b in 0 until bars) {
                            var peak = 0f
                            val start = b * chunk
                            val end = minOf(samples.size, start + chunk)
                            for (i in start until end) {
                                val v = abs(samples[i])
                                if (v > peak) peak = v
                            }
                            val h = peak.coerceIn(0.02f, 1f) * (size.height * 0.88f)
                            drawRect(
                                color = if (peak > 0.85f) PeakAmber else primary,
                                topLeft = Offset(b * bw + 2f, size.height - h),
                                size = androidx.compose.ui.geometry.Size((bw - 4f).coerceAtLeast(2f), h)
                            )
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
                        Canvas(modifier = Modifier.fillMaxWidth().height(140.dp).background(wellBg, RoundedCornerShape(8.dp))) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val rad = minOf(cx, cy) * 0.82f
                            drawLine(accent.copy(alpha = 0.25f), Offset(cx - rad, cy), Offset(cx + rad, cy), 1f)
                            drawLine(accent.copy(alpha = 0.25f), Offset(cx, cy - rad), Offset(cx, cy + rad), 1f)
                            val count = minOf(lArr.size, rArr.size)
                            for (i in 0 until count) {
                                val x = cx + (lArr[i] - rArr[i]) * 0.5f * rad
                                val y = cy - (lArr[i] + rArr[i]) * 0.5f * rad
                                drawCircle(color = primary.copy(alpha = 0.8f), radius = 2.5f, center = Offset(x, y))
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
