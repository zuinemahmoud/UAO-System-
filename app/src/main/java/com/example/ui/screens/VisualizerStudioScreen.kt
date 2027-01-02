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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import com.example.core.runtime.UaoErrorLogStore
import com.example.ui.components.ActiveTrackBanner
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.components.UaoAiAssistantCard
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Visualizer Studio (V4.4):
 * - Real Hann-windowed 1024-pt FFT logarithmic spectrum with EMA smoothing & Peak Hold
 * - Oscilloscope trace with reused Path (zero per-frame Path allocations)
 * - Vectorscope (stereo Lissajous L vs R) in full mode
 * - Waveform envelope with clear fallback explanation & UaoErrorLogStore diagnostics
 * - Responsive two-column layout on wide/tablet/landscape screens (>= 700.dp)
 */
@Composable
fun VisualizerStudioScreen(
    track: AudioTrackItem?,
    analysis: AnalysisResult? = null,
    aiState: AiUiState = AiUiState.Idle,
    onBack: () -> Unit,
    onChangeTrack: () -> Unit,
    onAskAi: (String) -> Unit = {},
    onClearAi: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = LiveAudioPlayer.dspChain.latestTelemetry
    var lightMode by remember { mutableStateOf(true) }
    var autoSuggestion by remember(track?.id) { mutableStateOf<ContextualAutoSuggestion?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "24 · Visualizer Studio",
            subtitle = "REAL 1024-PT HANN FFT · OSCILLOSCOPE · VECTORSCOPE · WAVEFORM",
            onBack = onBack
        )
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val isWide = maxWidth >= 700.dp

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 920.dp)
                    .padding(horizontal = 16.dp),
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

                if (telemetrySeq <= 0L || telemetry.sampleCount == 0) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onOpenNextModule(ModuleType.LIVE_CONSOLE) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("visualizer_open_live_button")
                            ) {
                                Text("Ouvrir Console LIVE", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenNextModule(ModuleType.ANALYZE) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("visualizer_open_analyze_button")
                            ) {
                                Text("Analyse FFT (01)", maxLines = 1)
                            }
                        }
                    }
                }

                item {
                    EmbeddedVisualizerStudioPanel(
                        track = track,
                        lightMode = lightMode,
                        onToggleLightMode = { lightMode = it },
                        isWide = isWide,
                        onOpenLiveConsole = { onOpenNextModule(ModuleType.LIVE_CONSOLE) }
                    )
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
                item {
                    ModuleInterconnectStrip(
                        targets = listOf(
                            ModuleType.LIVE_CONSOLE to "Console LIVE (23)",
                            ModuleType.ANALYZE to "Diagnostic (01)",
                            ModuleType.MASTER to "Master (03)",
                            ModuleType.FX_RACK to "FX Rack (16)",
                            ModuleType.EXPORT to "Export (09)"
                        ),
                        onOpenModule = onOpenNextModule
                    )
                }
            }
        }
    }
}

/**
 * Reusable Visualizer Studio cockpit panel shared between [VisualizerStudioScreen]
 * and [AnalyzeScreen] so live FFT-1024, Oscilloscope, Vectorscope, Peak/RMS/Correlation
 * and WAV envelope are displayed together cleanly.
 */
@Composable
fun EmbeddedVisualizerStudioPanel(
    track: AudioTrackItem?,
    lightMode: Boolean,
    onToggleLightMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isWide: Boolean = false,
    showHeaderActions: Boolean = false,
    onOpenLiveConsole: (() -> Unit)? = null,
    onOpenFullVisualizer: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = LiveAudioPlayer.dspChain.latestTelemetry
    var filePeaks by remember(track?.id) { mutableStateOf<List<Float>>(emptyList()) }
    var waveformExtractError by remember(track?.id) { mutableStateOf<String?>(null) }

    val fftAnalyzer = remember { LiveFftAnalyzer(fftSize = 1024, bandCount = 24) }
    val fftWindow = remember { FloatArray(1024) }
    val scopePath = remember { Path() }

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
        val t = track
        if (t == null) {
            filePeaks = emptyList()
            waveformExtractError = null
            return@LaunchedEffect
        }
        val (peaks, errMsg) = withContext(Dispatchers.IO) {
            val f = File(t.filePath)
            if (f.exists() && f.extension.equals("wav", ignoreCase = true)) {
                runCatching {
                    AudioEditorEngine.extractWaveformPeaks(f, if (lightMode) 64 else 120)
                }.fold(
                    onSuccess = { it to null },
                    onFailure = { err ->
                        UaoErrorLogStore.log(context, "VISUALIZER", "Waveform extract failed (${t.displayName}): ${err.message}", err)
                        emptyList<Float>() to (err.message ?: "Lecture WAV impossible")
                    }
                )
            } else {
                emptyList<Float>() to null
            }
        }
        filePeaks = peaks
        waveformExtractError = errMsg
    }

    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.secondary
    val wellBg = MaterialTheme.colorScheme.surfaceVariant
    val errorColor = MaterialTheme.colorScheme.error

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("embedded_visualizer_studio_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header strip with live status + light/full toggle + optional quick open Live/Full
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "VISUALIZER STUDIO TEMPS RÉEL (24)",
                            style = MaterialTheme.typography.labelSmall,
                            color = primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            if (telemetrySeq > 0L && telemetry.sampleCount > 0) {
                                "Télémétrie LIVE active · ${telemetry.sampleRate} Hz"
                            } else {
                                "En attente du flux LIVE · FFT-1024 prêt"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (telemetrySeq > 0L && telemetry.sampleCount > 0) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (lightMode) "Éco" else "Complet",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(
                            checked = lightMode,
                            onCheckedChange = onToggleLightMode,
                            modifier = Modifier
                                .semantics {
                                    stateDescription = if (lightMode) "Mode économe activé" else "Mode complet activé"
                                }
                                .testTag("visualizer_light_mode_switch")
                        )
                    }
                }
                if (showHeaderActions && (onOpenLiveConsole != null || onOpenFullVisualizer != null)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onOpenLiveConsole != null) {
                            OutlinedButton(
                                onClick = onOpenLiveConsole,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analyze_vis_open_live")
                            ) {
                                Text("Console LIVE (23)", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (onOpenFullVisualizer != null) {
                            FilledTonalButton(
                                onClick = onOpenFullVisualizer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("analyze_vis_open_studio")
                            ) {
                                Text("Plein écran (24)", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        // Live Meters
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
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

        if (isWide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    FftSpectrumCard(
                        bands = fftAnalyzer.bandsNormalized,
                        peaks = fftAnalyzer.peakHoldNormalized,
                        telemetrySeq = telemetrySeq,
                        primary = primary,
                        accent = accent,
                        wellBg = wellBg
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    OscilloscopeCard(
                        samples = telemetry.waveformSamples,
                        sampleCount = telemetry.sampleCount,
                        telemetrySeq = telemetrySeq,
                        scopePath = scopePath,
                        primary = primary,
                        wellBg = wellBg
                    )
                }
            }
        } else {
            FftSpectrumCard(
                bands = fftAnalyzer.bandsNormalized,
                peaks = fftAnalyzer.peakHoldNormalized,
                telemetrySeq = telemetrySeq,
                primary = primary,
                accent = accent,
                wellBg = wellBg
            )
            OscilloscopeCard(
                samples = telemetry.waveformSamples,
                sampleCount = telemetry.sampleCount,
                telemetrySeq = telemetrySeq,
                scopePath = scopePath,
                primary = primary,
                wellBg = wellBg
            )
        }

        if (!lightMode) {
            VisualizerCard("VECTORSCOPE (STEREO L/R)") {
                val lArr = telemetry.waveformSamples
                val rArr = telemetry.rightSamples
                val count = telemetry.sampleCount.coerceAtMost(minOf(lArr.size, rArr.size))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(wellBg, RoundedCornerShape(8.dp))
                        .semantics { contentDescription = "Vectorscope stéréo gauche droite en temps réel" }
                ) {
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

        VisualizerCard("WAVEFORM ENVELOPE (SELECTED TRACK)") {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(90.dp)
                    .background(wellBg, RoundedCornerShape(8.dp))
                    .semantics {
                        contentDescription = if (filePeaks.isNotEmpty()) {
                            "Enveloppe de forme d'onde de la piste ${track?.displayName ?: ""}"
                        } else {
                            "Enveloppe de forme d'onde vide"
                        }
                    }
            ) {
                val midY = size.height / 2f
                if (filePeaks.isNotEmpty()) {
                    val step = size.width / filePeaks.size.toFloat()
                    val barStroke = maxOf(1.5f, step * 0.6f)
                    for (idx in filePeaks.indices) {
                        val h = filePeaks[idx].coerceIn(0.02f, 1f) * (midY * 0.9f)
                        val x = idx * step + step * 0.5f
                        drawLine(color = accent, start = Offset(x, midY - h), end = Offset(x, midY + h), strokeWidth = barStroke)
                    }
                }
            }
            if (filePeaks.isEmpty()) {
                val emptyHint = when {
                    track == null -> "Sélectionnez une piste pour afficher son enveloppe WAV."
                    waveformExtractError != null -> "Lecture enveloppe WAV impossible : $waveformExtractError"
                    !track.filePath.endsWith(".wav", ignoreCase = true) ->
                        "Enveloppe statique réservée aux fichiers WAV — lancez la lecture LIVE pour le spectre FFT & oscilloscope temps réel."
                    else -> "Aucune donnée d'enveloppe détectée pour ce fichier."
                }
                Text(
                    text = emptyHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("visualizer_waveform_hint")
                )
            }
        }
    }
}

@Composable
private fun FftSpectrumCard(
    bands: FloatArray,
    peaks: FloatArray,
    telemetrySeq: Long,
    primary: androidx.compose.ui.graphics.Color,
    accent: androidx.compose.ui.graphics.Color,
    wellBg: androidx.compose.ui.graphics.Color
) {
    VisualizerCard("REAL FFT SPECTRUM (HANN 1024 · LOG BANDS · PEAK HOLD)") {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp)
                .background(wellBg, RoundedCornerShape(8.dp))
                .semantics { contentDescription = "Analyseur de spectre FFT 24 bandes avec crête" }
        ) {
            val count = bands.size
            val bw = size.width / count.toFloat()
            if (telemetrySeq >= 0L) {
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

@Composable
private fun OscilloscopeCard(
    samples: FloatArray,
    sampleCount: Int,
    telemetrySeq: Long,
    scopePath: Path,
    primary: androidx.compose.ui.graphics.Color,
    wellBg: androidx.compose.ui.graphics.Color
) {
    VisualizerCard("OSCILLOSCOPE (LIVE PCM)") {
        val n = sampleCount.coerceAtMost(samples.size)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(116.dp)
                .background(wellBg, RoundedCornerShape(8.dp))
                .semantics { contentDescription = "Oscilloscope PCM en temps réel" }
        ) {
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

@Composable
private fun VisualizerCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() }
            )
            content()
        }
    }
}
