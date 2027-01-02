package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.ai.AiUiState
import com.example.core.dsp.FftProcessor
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.models.ProcessingPlan
import com.example.core.playback.PlaybackState
import com.example.ui.ActiveJobState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.Locale

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(Locale.US, "%.2f MB", bytes / 1_048_576.0)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

fun formatDb(db: Double, unit: String = "dB"): String =
    if (db <= -95.0) "-∞ $unit" else String.format(Locale.US, "%.1f %s", db, unit)

fun formatSignedDb(db: Double, unit: String = "dB"): String {
    val sign = if (db > 0.0) "+" else ""
    return String.format(Locale.US, "%s%.1f %s", sign, db, unit)
}

@Composable
fun StudioTopHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    showPerfMonitor: Boolean = true,
    moduleActions: List<StudioModuleAction> = emptyList(),
    actions: @Composable RowScope.() -> Unit = {}
) {
    val headerRegistry = LocalStudioHeaderActionsRegistry.current
    if (headerRegistry != null && moduleActions.isNotEmpty()) {
        RegisterStudioModuleActions(moduleTitle = title, actions = moduleActions)
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("header_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour"
                        )
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (headerRegistry == null && moduleActions.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        moduleActions.forEach { act ->
                            IconButton(
                                onClick = act.onClick,
                                enabled = act.enabled,
                                modifier = Modifier
                                    .size(48.dp)
                                    .let { m -> if (act.testTag != null) m.testTag(act.testTag) else m }
                            ) {
                                Icon(
                                    imageVector = act.icon,
                                    contentDescription = act.contentDescription
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            }
            if (showPerfMonitor) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), thickness = 0.75.dp)
                PerformanceHeaderMonitor()
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
        }
    }
}

@Composable
fun ActiveTrackBanner(
    track: AudioTrackItem?,
    onChangeTrack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AudioFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.displayName ?: "No track selected",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (track != null) {
                    val bitsLabel = if (track.bitDepth > 0) "${track.bitDepth}-bit" else "Non disponible"
                    val chLabel = when {
                        track.channels <= 0 -> "Non disponible"
                        track.channels == 1 -> "Mono"
                        track.channels == 2 -> "Stereo"
                        else -> "${track.channels}ch"
                    }
                    Text(
                        text = "${track.format} · ${track.sampleRate / 1000.0} kHz · $bitsLabel · $chLabel · ${formatDuration(track.durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "Import audio or generate a test signal in Library",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (onChangeTrack != null) {
                TextButton(
                    onClick = onChangeTrack,
                    modifier = Modifier.testTag("change_track_button")
                ) {
                    Text("Change")
                }
            }
        }
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subtext: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    Surface(
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(accentColor)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label.uppercase(Locale.US),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (!subtext.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtext,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun WaveformCanvas(
    peaks: List<Float>,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    playheadFraction: Float? = null
) {
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val centerLine = MaterialTheme.colorScheme.outlineVariant
    val secondary = MaterialTheme.colorScheme.secondary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val midY = size.height / 2f
            drawLine(centerLine, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1f)
            if (peaks.isNotEmpty()) {
                val step = size.width / peaks.size.toFloat()
                val barW = (step * 0.65f).coerceAtLeast(2f)
                peaks.forEachIndexed { idx, p ->
                    val h = (p.coerceIn(0.03f, 1f) * (size.height * 0.88f))
                    val x = idx * step + (step - barW) / 2f
                    val color = if (p > 0.96f) secondary else barColor
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, midY - h / 2f),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                }
            }
            if (playheadFraction != null) {
                val px = size.width * playheadFraction.coerceIn(0f, 1f)
                drawLine(secondary, Offset(px, 0f), Offset(px, size.height), strokeWidth = 3f)
            }
        }
    }
}

@Composable
fun SpectrumCanvas(
    bandsDbA: List<Double>,
    modifier: Modifier = Modifier,
    bandsDbB: List<Double>? = null,
    bandsDbC: List<Double>? = null,
    labelA: String = "Signal",
    labelB: String? = null,
    labelC: String? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val amber = PeakAmber
    val green = NominalGreen
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val bgColor = MaterialTheme.colorScheme.surfaceVariant
    val haptic = LocalHapticFeedback.current
    val animateUi = animationsAllowed()

    val bandCount = bandsDbA.size.coerceAtLeast(10)
    var selectedBandIndex by remember { mutableIntStateOf(-1) }
    val peakHold = remember { mutableStateListOf<Float>().apply { repeat(10) { add(0.03f) } } }

    LaunchedEffect(bandsDbA) {
        if (bandsDbA.isEmpty()) {
            for (i in 0 until 10) peakHold[i] = 0.03f
        } else {
            for (i in 0 until 10) {
                val target = normalizeSpectrumDb(bandsDbA.getOrElse(i) { -80.0 })
                val prev = peakHold.getOrElse(i) { 0.03f }
                peakHold[i] = if (target >= prev) target else (prev * 0.88f + target * 0.12f).coerceAtLeast(target)
            }
        }
    }

    val animatedA = List(10) { i ->
        val raw = normalizeSpectrumDb(bandsDbA.getOrElse(i) { -80.0 })
        if (animateUi) {
            animateFloatAsState(
                targetValue = raw,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "spec_canvas_a_$i"
            ).value
        } else raw
    }

    val animatedPeaks = List(10) { i ->
        val raw = peakHold.getOrElse(i) { 0.03f }
        if (animateUi) {
            animateFloatAsState(
                targetValue = raw,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                label = "spec_canvas_peak_$i"
            ).value
        } else raw
    }

    val animatedB = List(10) { i ->
        val raw = normalizeSpectrumDb(bandsDbB?.getOrElse(i) { -80.0 } ?: -80.0)
        if (animateUi && bandsDbB != null) {
            animateFloatAsState(
                targetValue = raw,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                label = "spec_canvas_b_$i"
            ).value
        } else raw
    }

    val animatedC = List(10) { i ->
        val raw = normalizeSpectrumDb(bandsDbC?.getOrElse(i) { -80.0 } ?: -80.0)
        if (animateUi && bandsDbC != null) {
            animateFloatAsState(
                targetValue = raw,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                label = "spec_canvas_c_$i"
            ).value
        } else raw
    }

    val inspectedBand = remember(selectedBandIndex, bandsDbA) {
        if (selectedBandIndex in bandsDbA.indices) {
            inspectSpectrumBand(selectedBandIndex, bandsDbA[selectedBandIndex])
        } else null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, gridColor, RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "10-BAND OCTAVE SPECTRUM (FFT-1024)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LegendDot(color = primary, text = labelA)
                if (bandsDbB != null && labelB != null) {
                    LegendDot(color = amber, text = labelB)
                }
                if (bandsDbC != null && labelC != null) {
                    LegendDot(color = green, text = labelC)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .semantics {
                    contentDescription = if (inspectedBand != null) {
                        "Spectre 10 octaves, bande ${inspectedBand.frequencyLabel} à ${formatDb(inspectedBand.levelDb)}"
                    } else {
                        "Spectre 10 octaves FFT-1024, touchez une bande pour inspecter"
                    }
                }
                .pointerInput(bandsDbA.size) {
                    val count = bandsDbA.size.coerceAtLeast(1).coerceAtMost(10)
                    detectTapGestures { offset ->
                        val stepW = size.width / count.toFloat()
                        val idx = (offset.x / stepW).toInt().coerceIn(0, count - 1)
                        val nextIdx = if (selectedBandIndex == idx) -1 else idx
                        if (nextIdx != selectedBandIndex) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        selectedBandIndex = nextIdx
                    }
                }
                .pointerInput(bandsDbA.size) {
                    val count = bandsDbA.size.coerceAtLeast(1).coerceAtMost(10)
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val stepW = size.width / count.toFloat()
                        val idx = (change.position.x / stepW).toInt().coerceIn(0, count - 1)
                        if (idx != selectedBandIndex) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedBandIndex = idx
                        }
                    }
                }
        ) {
            // Horizontal dB grid lines (-12, -30, -48, -66 dB)
            for (step in 0..4) {
                val y = size.height * (step / 4f)
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }

            if (bandsDbA.isNotEmpty()) {
                val count = bandsDbA.size.coerceAtMost(10)
                val stepW = size.width / count.toFloat()

                if (selectedBandIndex in 0 until count) {
                    drawRoundRect(
                        color = primary.copy(alpha = 0.14f),
                        topLeft = Offset(selectedBandIndex * stepW + 2f, 0f),
                        size = Size((stepW - 4f).coerceAtLeast(4f), size.height),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                }

                if (bandsDbB == null) {
                    val barW = (stepW * 0.58f).coerceAtLeast(5f)
                    for (i in 0 until count) {
                        val frac = animatedA[i].coerceIn(0.03f, 1f)
                        val peak = animatedPeaks[i].coerceIn(frac, 1f)
                        val db = bandsDbA[i]
                        val isHot = db > -18.0
                        val isSelected = selectedBandIndex == i
                        val barH = frac * (size.height * 0.92f)
                        val x = i * stepW + (stepW - barW) / 2f
                        val barTop = size.height - barH

                        drawRoundRect(
                            color = gridColor.copy(alpha = 0.22f),
                            topLeft = Offset(x, size.height * 0.08f),
                            size = Size(barW, size.height * 0.92f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )

                        val topCol = when {
                            isSelected -> secondary
                            isHot -> amber
                            else -> primary
                        }
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(topCol, primary.copy(alpha = 0.25f)),
                                startY = barTop,
                                endY = size.height
                            ),
                            topLeft = Offset(x, barTop),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        val peakY = (size.height - peak * (size.height * 0.92f)).coerceIn(3f, size.height - 3f)
                        drawLine(
                            color = if (isHot) amber else tertiary,
                            start = Offset(x, peakY),
                            end = Offset(x + barW, peakY),
                            strokeWidth = 2.5f,
                            cap = StrokeCap.Round
                        )
                    }
                } else {
                    val pathA = Path()
                    val pathB = Path()
                    for (i in 0 until count) {
                        val x = i * stepW + stepW / 2f
                        val y = size.height * (1f - animatedA[i])
                        if (i == 0) pathA.moveTo(x, y) else pathA.lineTo(x, y)
                    }
                    val countB = bandsDbB.size.coerceAtMost(10)
                    for (i in 0 until countB) {
                        val x = i * stepW + stepW / 2f
                        val y = size.height * (1f - animatedB[i])
                        if (i == 0) pathB.moveTo(x, y) else pathB.lineTo(x, y)
                    }
                    drawPath(pathA, color = primary, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(pathB, color = amber, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    if (bandsDbC != null && bandsDbC.isNotEmpty()) {
                        val pathC = Path()
                        val countC = bandsDbC.size.coerceAtMost(10)
                        for (i in 0 until countC) {
                            val x = i * stepW + stepW / 2f
                            val y = size.height * (1f - animatedC[i])
                            if (i == 0) pathC.moveTo(x, y) else pathC.lineTo(x, y)
                        }
                        drawPath(pathC, color = green, style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FftProcessor.OCTAVE_LABELS.forEachIndexed { idx, freq ->
                Text(
                    text = freq,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selectedBandIndex == idx) FontWeight.Bold else FontWeight.Normal,
                    color = if (selectedBandIndex == idx) secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp
                )
            }
        }
        AnimatedVisibility(visible = inspectedBand != null) {
            if (inspectedBand != null) {
                Text(
                    text = "${inspectedBand.frequencyLabel} : ${formatDb(inspectedBand.levelDb)} — ${inspectedBand.verdict}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (inspectedBand.isHot) amber else primary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun LevelMeterBar(
    label: String,
    valueDb: Double,
    minDb: Double = -60.0,
    maxDb: Double = 0.0,
    modifier: Modifier = Modifier
) {
    val frac = ((valueDb - minDb) / (maxDb - minDb)).toFloat().coerceIn(0f, 1f)
    val barColor = when {
        valueDb > -0.3 -> MaterialTheme.colorScheme.error
        valueDb > -3.0 -> PeakAmber
        else -> NominalGreen
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                formatDb(valueDb),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(frac)
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor)
            )
        }
    }
}

@Composable
fun ActiveJobOverlayBanner(
    job: ActiveJobState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!job.running) return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.moduleTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = job.stage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("cancel_job_button")
                ) {
                    Text("Annuler", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { job.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}

@Composable
fun AudioTransportBar(
    playback: PlaybackState,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onToggleLoop: () -> Unit = {},
    onCycleSpeed: () -> Unit = {}
) {
    if (playback.activePath == null) return
    val slotBg = when (playback.activeSlot) {
        "B" -> MaterialTheme.colorScheme.secondaryContainer
        "C" -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val slotFg = when (playback.activeSlot) {
        "B" -> MaterialTheme.colorScheme.onSecondaryContainer
        "C" -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(slotBg)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = playback.activeSlot,
                        style = MaterialTheme.typography.labelMedium,
                        color = slotFg
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playback.activeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (playback.gainCompensationDb < -0.15f) {
                        Text(
                            text = "Gain match ${"%.1f".format(playback.gainCompensationDb)} dB",
                            style = MaterialTheme.typography.labelSmall,
                            color = NominalGreen,
                            maxLines = 1
                        )
                    }
                }
                TextButton(
                    onClick = onCycleSpeed,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("transport_speed")
                ) {
                    Text("${playback.playbackSpeed}×", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(
                    onClick = onToggleLoop,
                    modifier = Modifier.testTag("transport_loop")
                ) {
                    Icon(
                        imageVector = Icons.Default.Repeat,
                        contentDescription = if (playback.isLooping) "Disable loop" else "Enable loop",
                        tint = if (playback.isLooping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onTogglePause, modifier = Modifier.testTag("transport_play_pause")) {
                    Icon(
                        imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playback.isPlaying) "Pause audio" else "Play audio"
                    )
                }
                IconButton(onClick = onStop, modifier = Modifier.testTag("transport_stop")) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop audio")
                }
            }
            if (playback.durationMs > 0) {
                Slider(
                    value = playback.positionMs.toFloat().coerceIn(0f, playback.durationMs.toFloat()),
                    onValueChange = { onSeek(it.toInt()) },
                    valueRange = 0f..playback.durationMs.toFloat().coerceAtLeast(1f),
                    modifier = Modifier.height(22.dp)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatDuration(playback.positionMs.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatDuration(playback.durationMs.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun ProcessingPlanDialog(
    plan: ProcessingPlan,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("processing_plan_dialog"),
        icon = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(plan.title, style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "${plan.steps.size} étape(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        color = NominalGreen.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = NominalGreen, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Non destructif", style = MaterialTheme.typography.labelSmall, color = NominalGreen)
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Entrée : ${plan.inputName}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "Sortie : ${plan.outputDirectory}${plan.outputFileName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (plan.inputSha256.isNotBlank()) {
                            Text(
                                "SHA-256 : ${plan.inputSha256.take(20)}…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                plan.steps.forEachIndexed { idx, step ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            step,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                plan.warnings.forEach { warn ->
                    Surface(
                        color = PeakAmber.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, PeakAmber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Default.WarningAmber, contentDescription = null, tint = PeakAmber, modifier = Modifier.size(16.dp))
                            Text(
                                warn,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Text(
                    "Le fichier source original reste strictement intact (écriture atomique dans une copie dérivée).",
                    style = MaterialTheme.typography.labelSmall,
                    color = NominalGreen
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp).testTag("plan_confirm_button")
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Confirmer & Lancer")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("plan_cancel_button")
            ) {
                Text("Annuler")
            }
        }
    )
}

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange
        )
    }
}

@Composable
fun EmptyStatePanel(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(32.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction, modifier = Modifier.padding(top = 6.dp)) {
                Text(actionLabel)
            }
        }
    }
}

/**
 * UAO Smart Intelligence & optional external AI assistant card integrated across UAO System modules.
 * Executes offline natively via UAO Smart Intelligence; external endpoints are strictly opt-in (metrics text only).
 */
@Composable
fun UaoAiAssistantCard(
    module: ModuleType,
    aiState: AiUiState,
    quickPrompts: List<String>,
    onAsk: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    onSuggestMasterSetup: ((String) -> Unit)? = null,
    onApplyMasterSuggestion: (() -> Unit)? = null,
    onSuggestCleanSetup: ((String) -> Unit)? = null,
    onApplyCleanSuggestion: (() -> Unit)? = null,
    onUpdateActionParam: (String, String, Float?, Boolean?) -> Unit = { _, _, _, _ -> },
    onPreviewAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAction: (com.example.core.ai.AiRecommendedAction) -> Unit = {},
    onApplyAllActions: (List<com.example.core.ai.AiRecommendedAction>) -> Unit = {},
    canUndoAiAction: Boolean = false,
    onUndoAiAction: () -> Unit = {}
) {
    var question by remember(module.id) { mutableStateOf("") }
    val activeForModule = when (aiState) {
        is AiUiState.Streaming -> aiState.moduleId == module.id
        is AiUiState.Success -> aiState.moduleId == module.id
        is AiUiState.Error -> aiState.moduleId == module.id
        AiUiState.Loading -> true
        AiUiState.Idle -> false
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    AnimatedAiSparkleIcon(
                        tint = MaterialTheme.colorScheme.primary,
                        size = 20.dp
                    )
                    Column {
                        Text(
                            text = "UAO Smart Assistant · ${module.shortTitle}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            AnimatedPulseDot(color = NominalGreen, size = 6.dp)
                            Text(
                                text = "Hors ligne natif · PrivateLM / API optionnels",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canUndoAiAction) {
                        TextButton(
                            onClick = onUndoAiAction,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ai_undo_${module.id}")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Annuler", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (activeForModule && aiState !is AiUiState.Idle && aiState !is AiUiState.Loading) {
                        IconButton(onClick = onClear, modifier = Modifier.testTag("ai_clear_${module.id}")) {
                            Icon(Icons.Default.Close, contentDescription = "Effacer la réponse IA", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (quickPrompts.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(quickPrompts.take(6)) { chipPrompt ->
                        SuggestionChip(
                            onClick = {
                                when {
                                    onSuggestMasterSetup != null && chipPrompt.startsWith("Auto-Master") -> onSuggestMasterSetup(chipPrompt)
                                    onSuggestCleanSetup != null && chipPrompt.startsWith("Auto-Clean") -> onSuggestCleanSetup(chipPrompt)
                                    else -> onAsk(chipPrompt)
                                }
                            },
                            label = {
                                Text(
                                    chipPrompt,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ai_chip_${module.id}")
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    placeholder = { Text("Poser une question DSP…", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("ai_input_${module.id}")
                )
                FilledIconButton(
                    onClick = {
                        if (question.isNotBlank()) {
                            onAsk(question)
                            question = ""
                        }
                    },
                    enabled = question.isNotBlank() && aiState !is AiUiState.Loading,
                    modifier = Modifier.testTag("ai_send_${module.id}")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer à l'IA")
                }
            }

            if (onSuggestCleanSetup != null) {
                OutlinedButton(
                    onClick = {
                        val goal = question.ifBlank { "Nettoyage intelligent adapté aux défauts mesurés" }
                        onSuggestCleanSetup(goal)
                    },
                    enabled = aiState !is AiUiState.Loading,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_suggest_clean_button")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Générer un réglage Cleaning IA", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }

            if (onSuggestMasterSetup != null) {
                OutlinedButton(
                    onClick = {
                        val goal = question.ifBlank { "Équilibre streaming moderne, chaud et dynamique" }
                        onSuggestMasterSetup(goal)
                    },
                    enabled = aiState !is AiUiState.Loading,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_suggest_master_button")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Générer un réglage Mastering V9 IA", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }

            if (activeForModule) {
                when (aiState) {
                    AiUiState.Loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Analyse IA en cours…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    is AiUiState.Streaming -> {
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
                            Text(
                                aiState.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth().padding(10.dp)
                            )
                        }
                    }
                    is AiUiState.Success -> {
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = aiState.providerLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (aiState.recommendedActions.isNotEmpty()) {
                                        Text(
                                            "${aiState.recommendedActions.size} action(s)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NominalGreen
                                        )
                                    }
                                }
                                Text(
                                    aiState.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (aiState.suggestedClean != null) {
                                    val sc = aiState.suggestedClean
                                    val stages = buildList {
                                        if (sc.removeDcOffset) add("DC")
                                        if (sc.highPassEnabled) add("HPF ${sc.highPassHz.toInt()} Hz")
                                        if (sc.deHumEnabled) add("De-Hum ${sc.deHumHz} Hz")
                                        if (sc.deClipEnabled) add("De-Clip")
                                        if (sc.clickRepairEnabled) add("Click ${(sc.clickSensitivity * 100).toInt()}%")
                                        if (sc.noiseGateEnabled) add("Gate ${sc.noiseGateThresholdDb.toInt()} dB")
                                        if (sc.trimEdges) add("Trim Silences")
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                "PROPOSITION CLEANING IA : ${stages.joinToString(" · ").ifBlank { "Aucune étape active" }}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                            if (onApplyCleanSuggestion != null) {
                                                Button(
                                                    onClick = onApplyCleanSuggestion,
                                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_apply_clean_button")
                                                ) {
                                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Appliquer ces réglages Cleaning IA")
                                                }
                                            }
                                        }
                                    }
                                }
                                if (aiState.suggestedMaster != null && onApplyMasterSuggestion != null) {
                                    val sm = aiState.suggestedMaster
                                    Text(
                                        "LUFS ${"%.1f".format(sm.targetLufs)} · TP ${"%.1f".format(sm.ceilingDbtp)} dBTP · HPF ${sm.highPassHz.toInt()}Hz · Sat ${(sm.saturationDrive * 100).toInt()}% · De-Ess ${(sm.deEsserAmount * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Button(
                                        onClick = onApplyMasterSuggestion,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai_apply_master_button")
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Appliquer ce réglage IA")
                                    }
                                }
                                if (aiState.suggestedEnhance != null) {
                                    val se = aiState.suggestedEnhance
                                    Text(
                                        "Enhance suggéré : Clarté ${"%.1f".format(se.clarityDb)} dB · Chaleur ${"%.1f".format(se.warmthDb)} dB · Présence ${"%.1f".format(se.presenceDb)} dB · Largeur ${"%.2f".format(se.stereoWidth)}x",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                                if (aiState.recommendedActions.isNotEmpty()) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "ACTIONS AUDIO EXÉCUTABLES (${aiState.recommendedActions.size})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        TextButton(
                                            onClick = { onApplyAllActions(aiState.recommendedActions) },
                                            modifier = Modifier.testTag("ai_apply_all_${module.id}")
                                        ) {
                                            Text("Tout appliquer")
                                        }
                                    }
                                    aiState.recommendedActions.forEach { act ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                                    ) {
                                                        Text(
                                                            act.targetEngine.label,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = NominalGreen.copy(alpha = 0.14f)
                                                    ) {
                                                        Text(
                                                            "${act.category.label} · ${(act.confidence * 100).toInt()}%",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = NominalGreen,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.Top,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.WarningAmber,
                                                        contentDescription = null,
                                                        tint = PeakAmber,
                                                        modifier = Modifier.padding(top = 2.dp).size(15.dp)
                                                    )
                                                    Text(
                                                        act.problemIdentified,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                                if (act.explanation.isNotBlank()) {
                                                    Row(
                                                        verticalAlignment = Alignment.Top,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Info,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.padding(top = 2.dp).size(14.dp)
                                                        )
                                                        Text(
                                                            act.explanation,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(7.dp),
                                                    color = NominalGreen.copy(alpha = 0.10f),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = null,
                                                            tint = NominalGreen,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Text(
                                                            "Résultat attendu : ${act.expectedResult}",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = NominalGreen
                                                        )
                                                    }
                                                }

                                                act.parameters.forEach { param ->
                                                    if (param.isBoolean) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(param.label, style = MaterialTheme.typography.bodySmall)
                                                            Switch(
                                                                checked = param.boolValue || param.value >= 0.5f,
                                                                onCheckedChange = { checked ->
                                                                    onUpdateActionParam(act.id, param.key, null, checked)
                                                                }
                                                            )
                                                        }
                                                    } else {
                                                        LabeledSlider(
                                                            label = param.label,
                                                            valueText = "${"%.2f".format(param.value)} ${param.unit}".trim(),
                                                            value = param.value,
                                                            valueRange = param.minValue..param.maxValue
                                                        ) { nv ->
                                                            onUpdateActionParam(act.id, param.key, nv, null)
                                                        }
                                                    }
                                                }

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    OutlinedButton(
                                                        onClick = { onPreviewAction(act) },
                                                        shape = RoundedCornerShape(10.dp),
                                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_preview_action_${act.id}")
                                                    ) {
                                                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(15.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("Aperçu", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                    Button(
                                                        onClick = { onApplyAction(act) },
                                                        shape = RoundedCornerShape(10.dp),
                                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ai_apply_action_${act.id}")
                                                    ) {
                                                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(15.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("Appliquer", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is AiUiState.Error -> {
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
                            Text(
                                aiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.fillMaxWidth().padding(10.dp)
                            )
                        }
                    }
                    AiUiState.Idle -> {}
                }
            }
        }
    }
}

/**
 * Reusable cross-module interconnectivity strip ("Continuer avec…") linking any module screen
 * directly to companion modules without returning to the home screen.
 */
@Composable
fun ModuleInterconnectStrip(
    targets: List<Pair<ModuleType, String>>,
    onOpenModule: (ModuleType) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "CONTINUER AVEC… · INTERCONNECTIVITÉ"
) {
    if (targets.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .testTag("module_interconnect_strip")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(targets) { (mod, label) ->
                    FilledTonalButton(
                        onClick = { onOpenModule(mod) },
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("interconnect_${mod.id}")
                    ) {
                        Icon(
                            imageVector = interconnectModuleIcon(mod),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(label, maxLines = 1, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

private fun interconnectModuleIcon(module: ModuleType): androidx.compose.ui.graphics.vector.ImageVector = when (module) {
    ModuleType.ANALYZE -> Icons.Default.Analytics
    ModuleType.CLEANING -> Icons.Default.CleaningServices
    ModuleType.MASTER -> Icons.Default.Tune
    ModuleType.ENHANCE -> Icons.Default.AutoFixHigh
    ModuleType.COMPARE -> Icons.AutoMirrored.Filled.CompareArrows
    ModuleType.METADATA -> Icons.AutoMirrored.Filled.Label
    ModuleType.FINGERPRINT -> Icons.Default.Fingerprint
    ModuleType.WATERMARK -> Icons.Default.VerifiedUser
    ModuleType.EXPORT -> Icons.Default.FileDownload
    ModuleType.BATCH -> Icons.AutoMirrored.Filled.PlaylistPlay
    ModuleType.PRESETS -> Icons.Default.Bookmarks
    ModuleType.REPORTS -> Icons.Default.Assessment
    ModuleType.AUDIO_EDITOR -> Icons.Default.ContentCut
    ModuleType.VOCAL_STUDIO -> Icons.Default.Mic
    ModuleType.SAMPLE_STUDIO -> Icons.Default.GraphicEq
    ModuleType.FX_RACK -> Icons.Default.Equalizer
    ModuleType.AI_CREATIVE -> Icons.Default.AutoAwesome
    ModuleType.MODEL_MANAGER -> Icons.Default.Memory
    ModuleType.SOUNDCLOUD -> Icons.Default.Cloud
    ModuleType.HELP_ABOUT -> Icons.Default.Info
    ModuleType.MIDI_STUDIO -> Icons.Default.Piano
    ModuleType.PROJECT_MANAGER -> Icons.Default.Folder
    ModuleType.LIVE_CONSOLE -> Icons.Default.Tune
    ModuleType.VISUALIZER_STUDIO -> Icons.AutoMirrored.Filled.ShowChart
    ModuleType.COVER_STUDIO -> Icons.Default.Image
    ModuleType.QUICK_ACTIONS -> Icons.Default.Bolt
}

