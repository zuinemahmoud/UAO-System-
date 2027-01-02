package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.dsp.ArtifactFinding
import com.example.core.dsp.AudioRepairSuite
import com.example.core.dsp.AudioRestorationEngine
import com.example.core.dsp.LoudnessMatchStats
import com.example.core.dsp.RepairPlanStep
import com.example.core.dsp.SpectralProminenceConfig
import com.example.core.dsp.SpectralProminenceEngine
import com.example.core.dsp.SpectralResonance
import com.example.core.dsp.SpectrogramTile
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.CleanParams
import com.example.core.models.ProcessOutcome
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.log10

/**
 * MISSION 3 — LOT 5: Interactive Studio Cleaning UI Components
 * - Zoomable log-frequency spectrogram with defect & resonance overlays and tap-to-seek
 * - Detected spectral resonances list (sub-bin Hz, width, prominence dB, persistence, confidence, toggle)
 * - "Réparer cette piste" non-destructive plan assistant (never auto-applies without confirmation)
 * - Delta-listen (wet - dry) & equal-loudness A/B comparison panel
 */
@Composable
fun ZoomableSpectrogramCard(
    track: AudioTrackItem?,
    findings: List<ArtifactFinding>,
    resonances: List<SpectralResonance>,
    onSeekToMs: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalUaoTokens.current
    val baseBg = MaterialTheme.colorScheme.surfaceContainerLow
    val accent = MaterialTheme.colorScheme.primary
    val warnColor = PeakAmber
    val errorColor = MaterialTheme.colorScheme.error
    val okColor = NominalGreen

    val wavFile = remember(track?.filePath) {
        track?.filePath?.let { File(it) }?.takeIf { it.exists() && it.extension.equals("wav", ignoreCase = true) }
    }
    val totalDurMs = (track?.durationMs ?: 0L).coerceAtLeast(100L)

    var zoomFactor by remember(track?.filePath) { mutableIntStateOf(1) }
    var panOffsetMs by remember(track?.filePath) { mutableLongStateOf(0L) }
    var tile by remember(track?.filePath) { mutableStateOf<SpectrogramTile?>(null) }
    var loading by remember { mutableStateOf(false) }

    val windowDurMs = (totalDurMs / zoomFactor).coerceAtLeast(250L)
    val maxPanMs = (totalDurMs - windowDurMs).coerceAtLeast(0L)
    val startMs = panOffsetMs.coerceIn(0L, maxPanMs)
    val endMs = (startMs + windowDurMs).coerceAtMost(totalDurMs)

    LaunchedEffect(wavFile, startMs, endMs) {
        if (wavFile == null) {
            tile = null
            return@LaunchedEffect
        }
        loading = true
        tile = withContext(Dispatchers.IO) {
            runCatching {
                AudioRestorationEngine.loadSpectrogramTile(
                    wavFile = wavFile,
                    startMs = startMs,
                    endMs = endMs,
                    maxCols = 96,
                    freqRows = 48
                )
            }.getOrNull()
        }
        loading = false
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .testTag("clean_spectrogram_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.ZoomIn, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    Text(
                        "SPECTROGRAMME LOGARITHMIQUE",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.semantics { heading() }
                    )
                }
                Text(
                    "${startMs / 1000.0}s – ${"%.1f".format(endMs / 1000.0)}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (wavFile == null) {
                Text(
                    "Spectrogramme haute résolution disponible pour les fichiers WAV (décodez la piste ou sélectionnez un fichier WAV).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                // Zoom & Pan controls (48 dp min touch targets)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 4).forEach { z ->
                            FilterChip(
                                selected = zoomFactor == z,
                                onClick = {
                                    zoomFactor = z
                                    val newMax = (totalDurMs - (totalDurMs / z)).coerceAtLeast(0L)
                                    panOffsetMs = panOffsetMs.coerceIn(0L, newMax)
                                },
                                label = { Text("${z}×", maxLines = 1) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("spectrogram_zoom_${z}x")
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { panOffsetMs = (startMs - windowDurMs / 2).coerceAtLeast(0L) },
                            enabled = startMs > 0L,
                            modifier = Modifier.testTag("spectrogram_pan_left")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "Reculer dans le spectrogramme")
                        }
                        IconButton(
                            onClick = { panOffsetMs = (startMs + windowDurMs / 2).coerceAtMost(maxPanMs) },
                            enabled = startMs < maxPanMs,
                            modifier = Modifier.testTag("spectrogram_pan_right")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "Avancer dans le spectrogramme")
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(baseBg)
                ) {
                    val activeTile = tile
                    if (activeTile != null) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(startMs, endMs) {
                                    detectTapGestures { offset ->
                                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        val targetMs = (startMs + (frac * (endMs - startMs)).toLong()).toInt()
                                        onSeekToMs(targetMs)
                                    }
                                }
                                .semantics {
                                    contentDescription = "Spectrogramme logarithmique interactif ; appuyer pour déplacer la lecture"
                                }
                                .testTag("spectrogram_canvas")
                        ) {
                            val cols = activeTile.cols
                            val rows = activeTile.rows
                            val cellW = size.width / cols.toFloat()
                            val cellH = size.height / rows.toFloat()
                            for (c in 0 until cols) {
                                for (r in 0 until rows) {
                                    val v = activeTile.magnitudes[c * rows + r].coerceIn(0f, 1f)
                                    val color = when {
                                        v < 0.35f -> lerp(baseBg, accent.copy(alpha = 0.55f), v / 0.35f)
                                        v < 0.72f -> lerp(accent.copy(alpha = 0.75f), warnColor, (v - 0.35f) / 0.37f)
                                        else -> lerp(warnColor, Color.White, (v - 0.72f) / 0.28f)
                                    }
                                    drawRect(
                                        color = color,
                                        topLeft = Offset(c * cellW, size.height - (r + 1) * cellH),
                                        size = Size(cellW + 0.6f, cellH + 0.6f)
                                    )
                                }
                            }

                            val minHz = activeTile.minFreqHz.coerceAtLeast(20.0)
                            val maxHz = activeTile.maxFreqHz.coerceAtLeast(minHz + 10.0)
                            val logSpan = log10(maxHz / minHz).coerceAtLeast(0.1)
                            fun hzToY(hz: Double): Float {
                                val f = hz.coerceIn(minHz, maxHz)
                                val norm = (log10(f / minHz) / logSpan).toFloat()
                                return size.height * (1f - norm)
                            }
                            fun msToX(ms: Long): Float {
                                val frac = ((ms - startMs).toDouble() / (endMs - startMs).coerceAtLeast(1L)).toFloat()
                                return (frac * size.width).coerceIn(0f, size.width)
                            }

                            // Subtle log-frequency reference lines (100 Hz, 1 kHz, 10 kHz)
                            listOf(100.0, 1000.0, 10000.0).forEach { hz ->
                                if (hz < maxHz) {
                                    val y = hzToY(hz)
                                    drawLine(
                                        color = Color.White.copy(alpha = 0.16f),
                                        start = Offset(0f, y),
                                        end = Offset(size.width, y),
                                        strokeWidth = 1f
                                    )
                                }
                            }

                            // Overlay ArtifactFindings
                            findings.forEach { art ->
                                if (art.endMs >= startMs && art.startMs <= endMs) {
                                    val x0 = msToX(art.startMs)
                                    val x1 = msToX(art.endMs).coerceAtLeast(x0 + 4f)
                                    val yTop = hzToY(art.freqHighHz.toDouble())
                                    val yBot = hzToY(art.freqLowHz.toDouble()).coerceAtLeast(yTop + 4f)
                                    val c = if (art.severity == "HIGH") errorColor else warnColor
                                    drawRect(
                                        color = c.copy(alpha = 0.85f),
                                        topLeft = Offset(x0, yTop),
                                        size = Size(x1 - x0, yBot - yTop),
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }
                            }

                            // Overlay active SpectralResonances as horizontal target bands
                            resonances.filter { it.enabled }.forEach { res ->
                                val y = hzToY(res.frequencyHz)
                                drawLine(
                                    color = okColor.copy(alpha = 0.90f),
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 2.5f
                                )
                            }
                        }
                    } else if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center).size(28.dp),
                            color = tokens.accent
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("20 Hz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("100 Hz · 1 kHz · 10 kHz (appuyer = déplacer lecture)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${(track?.sampleRate ?: 48000) / 2000} kHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SpectralResonanceListCard(
    resonances: List<SpectralResonance>,
    ignoredIds: Set<String>,
    onToggleIgnore: (String) -> Unit,
    onJumpListen: (Int) -> Unit,
    onEnableProminence: () -> Unit,
    prominenceEnabled: Boolean,
    loading: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .testTag("resonance_list_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    Text(
                        "RÉSONANCES DÉTECTÉES (${resonances.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.semantics { heading() }
                    )
                }
                if (loading) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            }

            if (resonances.isEmpty() && !loading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = NominalGreen, modifier = Modifier.size(18.dp))
                    Text(
                        "Aucune résonance problématique détectée (STFT 75% WOLA).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                resonances.take(8).forEach { res ->
                    val isIgnored = res.id in ignoredIds
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${res.frequencyHz.toInt()} Hz  ·  +${"%.1f".format(res.prominenceDb)} dB",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isIgnored) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    "Larg. ${res.widthHz.toInt()} Hz · ${res.persistenceMs} ms · Conf. ${(res.confidence * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                LinearProgressIndicator(
                                    progress = { res.confidence.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(0.75f).height(4.dp).clip(RoundedCornerShape(2.dp)),
                                    color = if (isIgnored) MaterialTheme.colorScheme.outline else PeakAmber
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onJumpListen(0) },
                                    modifier = Modifier.testTag("resonance_listen_${res.frequencyHz.toInt()}")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Écouter cette zone")
                                }
                                FilterChip(
                                    selected = !isIgnored,
                                    onClick = { onToggleIgnore(res.id) },
                                    label = { Text(if (isIgnored) "Ignoré" else "Actif", maxLines = 1) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("resonance_toggle_${res.frequencyHz.toInt()}")
                                )
                            }
                        }
                    }
                }
                if (!prominenceEnabled) {
                    FilledTonalButton(
                        onClick = onEnableProminence,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("resonance_enable_fix_btn")
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Activer l'Anti-Prominence Spectrale")
                    }
                }
            }
        }
    }
}

@Composable
fun RepairAssistantCard(
    plan: List<RepairPlanStep>,
    onApplyRecommended: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    if (plan.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .testTag("repair_assistant_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "ASSISTANT « RÉPARER CETTE PISTE »",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = accent,
                modifier = Modifier.semantics { heading() }
            )
            plan.forEach { step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (step.recommended) Icons.Default.CheckCircle else Icons.Default.AutoFixHigh,
                        contentDescription = null,
                        tint = if (step.recommended) NominalGreen else PeakAmber,
                        modifier = Modifier.padding(top = 2.dp).size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(step.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(step.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                "Aucune correction n'est appliquée sans votre validation.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onApplyRecommended,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("repair_assistant_apply_btn")
            ) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Préparer les réglages recommandés")
            }
        }
    }
}

@Composable
fun DeltaAndLoudnessAbCard(
    dryTrack: AudioTrackItem?,
    outcome: ProcessOutcome?,
    onPlaySlotWithGain: (path: String, label: String, slot: String, gainDb: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val dryFile = remember(dryTrack?.filePath) {
        dryTrack?.filePath?.let { File(it) }?.takeIf { it.exists() && it.extension.equals("wav", ignoreCase = true) }
    }
    val wetFile = remember(outcome?.outputPath) {
        outcome?.outputPath?.let { File(it) }?.takeIf { it.exists() && it.extension.equals("wav", ignoreCase = true) }
    }
    if (dryFile == null || wetFile == null) return

    var matchStats by remember(dryFile.absolutePath, wetFile.absolutePath) { mutableStateOf<LoudnessMatchStats?>(null) }
    var deltaPath by remember(dryFile.absolutePath, wetFile.absolutePath) { mutableStateOf<String?>(null) }
    var computing by remember { mutableStateOf(false) }
    var activeSlot by remember { mutableStateOf("B") }

    LaunchedEffect(dryFile.absolutePath, wetFile.absolutePath) {
        computing = true
        val tmpDelta = File(context.cacheDir, "uao_delta_preview.wav")
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val stats = AudioRepairSuite.computeDeltaAndLoudnessMatch(dryFile, wetFile, tmpDelta)
                stats to tmpDelta.absolutePath
            }.getOrNull()
        }
        matchStats = res?.first
        deltaPath = res?.second
        computing = false
    }

    val accent = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .testTag("delta_ab_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Hearing, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Text(
                    "ÉCOUTE A/B ISO-NIVEAU & DELTA (WET − DRY)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier.semantics { heading() }
                )
            }
            val s = matchStats
            if (computing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (s != null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.weight(1f)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("Dry RMS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${"%.1f".format(s.dryRmsDbfs)} dB", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.weight(1f)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("Match B", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${if (s.matchGainDbForWet >= 0) "+" else ""}${"%.1f".format(s.matchGainDbForWet)} dB", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = NominalGreen)
                        }
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.weight(1f)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text("Delta", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${"%.1f".format(s.deltaRmsDbfs)} dB", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PeakAmber)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = activeSlot == "A",
                        onClick = {
                            activeSlot = "A"
                            onPlaySlotWithGain(dryFile.absolutePath, "Original (A)", "A", 0f)
                        },
                        label = { Text("A · Dry", maxLines = 1) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("delta_ab_play_a")
                    )
                    FilterChip(
                        selected = activeSlot == "B",
                        onClick = {
                            activeSlot = "B"
                            onPlaySlotWithGain(wetFile.absolutePath, "Nettoyé iso-niveau (B)", "B", s.matchGainDbForWet.toFloat())
                        },
                        label = { Text("B · Match", maxLines = 1) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("delta_ab_play_b")
                    )
                    FilterChip(
                        selected = activeSlot == "D",
                        enabled = deltaPath != null,
                        onClick = {
                            deltaPath?.let { dp ->
                                activeSlot = "D"
                                onPlaySlotWithGain(dp, "Delta (wet − dry)", "B", 0f)
                            }
                        },
                        label = { Text("Delta", maxLines = 1) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("delta_ab_play_delta")
                    )
                }
            }
        }
    }
}

/**
 * Helper composable coordinating real STFT prominence + artifact analysis for CleanScreen Tab 4.
 */
@Composable
fun CleanSpectrogramDiagnosticSection(
    track: AudioTrackItem?,
    analysis: AnalysisResult?,
    outcome: ProcessOutcome?,
    params: CleanParams,
    onParamsChange: (CleanParams) -> Unit,
    onSeekToMs: (Int) -> Unit,
    onPlaySlotWithGain: (String, String, String, Float) -> Unit
) {
    val wavFile = remember(track?.filePath) {
        track?.filePath?.let { File(it) }?.takeIf { it.exists() && it.extension.equals("wav", ignoreCase = true) }
    }
    var resonances by remember(track?.filePath) { mutableStateOf<List<SpectralResonance>>(emptyList()) }
    var findings by remember(track?.filePath) { mutableStateOf<List<ArtifactFinding>>(emptyList()) }
    var ignoredIds by remember(track?.filePath) { mutableStateOf<Set<String>>(emptySet()) }
    var scanning by remember { mutableStateOf(false) }

    LaunchedEffect(wavFile, analysis?.lufsIntegrated) {
        if (wavFile == null) {
            resonances = emptyList()
            findings = emptyList()
            return@LaunchedEffect
        }
        scanning = true
        val pair = withContext(Dispatchers.IO) {
            runCatching {
                val prom = SpectralProminenceEngine.analyzeWav(wavFile, SpectralProminenceConfig(thresholdDb = params.spectralProminenceThresholdDb.toDouble()))
                val arts = if (analysis != null) AudioRestorationEngine.detectArtifacts(wavFile, analysis) else emptyList()
                prom.resonances to arts
            }.getOrNull()
        }
        resonances = pair?.first ?: emptyList()
        findings = pair?.second ?: emptyList()
        scanning = false
    }

    val plan = remember(findings, analysis?.stereoCorrelation) {
        AudioRepairSuite.buildRepairPlan(findings, analysis?.stereoCorrelation ?: 1.0)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ZoomableSpectrogramCard(
            track = track,
            findings = findings,
            resonances = resonances.filter { it.id !in ignoredIds },
            onSeekToMs = onSeekToMs
        )
        SpectralResonanceListCard(
            resonances = resonances,
            ignoredIds = ignoredIds,
            onToggleIgnore = { id ->
                ignoredIds = if (id in ignoredIds) ignoredIds - id else ignoredIds + id
            },
            onJumpListen = onSeekToMs,
            onEnableProminence = { onParamsChange(params.copy(spectralProminenceEnabled = true)) },
            prominenceEnabled = params.spectralProminenceEnabled,
            loading = scanning
        )
        RepairAssistantCard(
            plan = plan,
            onApplyRecommended = {
                val ids = plan.filter { it.recommended }.map { it.id }.toSet()
                onParamsChange(
                    params.copy(
                        deClipEnabled = "declip" in ids || params.deClipEnabled,
                        clickRepairEnabled = "declick" in ids || params.clickRepairEnabled,
                        deHumEnabled = "dehum" in ids || params.deHumEnabled,
                        spectralProminenceEnabled = "prominence" in ids || params.spectralProminenceEnabled,
                        highPassEnabled = "hpf" in ids || params.highPassEnabled
                    )
                )
            }
        )
        DeltaAndLoudnessAbCard(
            dryTrack = track,
            outcome = outcome,
            onPlaySlotWithGain = onPlaySlotWithGain
        )
    }
}
