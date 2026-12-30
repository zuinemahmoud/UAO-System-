package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.audio.HighResWaveformData
import com.example.core.audio.WaveformRegion
import com.example.core.audio.WaveformViewport
import com.example.core.audio.computeRulerTickFractions
import com.example.core.audio.formatWaveformTimestamp
import com.example.core.dsp.LabeledWaveformMarker
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class WaveformToolMode {
    /** Glisser sur la forme d'onde pour tracer une sélection de région. */
    SELECT,
    /** Glisser pour déplacer la vue zoomée ; toucher pour positionner la lecture. */
    PAN
}

enum class WaveformCompareMode(val shortLabel: String) {
    A_ONLY("A"),
    B_ONLY("B"),
    OVERLAY("A/B")
}

private enum class ActiveDragTarget {
    NONE,
    START_HANDLE,
    END_HANDLE,
    NEW_REGION,
    PAN_VIEWPORT
}

/**
 * Visionneuse interactive de forme d'onde haute résolution (100 % français) :
 * - Enveloppe double couche Peak + RMS réelle (aucune donnée simulée)
 * - Superposition comparative Avant / Après (A, B, A/B) lorsque disponible
 * - Zoom pincer (jusqu'à 32×), boutons +/-, préréglages rapides, double-tap & ajuster à la sélection
 * - Déplacement fluide et miniature d'aperçu dès que le zoom dépasse 1×
 * - Poignées de région déplaçables + retour haptique + mode Sélection / Déplacer
 * - Lecture/pause de la sélection et boucle A–B intégrées
 * - Marqueurs nommés sur la règle temporelle & indicateurs d'écrêtage 0 dBFS
 */
@Composable
fun HighResWaveformView(
    waveform: HighResWaveformData?,
    region: WaveformRegion,
    onRegionChange: (WaveformRegion) -> Unit,
    modifier: Modifier = Modifier,
    comparisonWaveform: HighResWaveformData? = null,
    compareMode: WaveformCompareMode = WaveformCompareMode.A_ONLY,
    onCompareModeChange: ((WaveformCompareMode) -> Unit)? = null,
    playheadFraction: Float? = null,
    onSeek: ((Float) -> Unit)? = null,
    isPlayingSelection: Boolean = false,
    isRegionLooping: Boolean = false,
    onPlaySelection: (() -> Unit)? = null,
    onToggleRegionLoop: (() -> Unit)? = null,
    markers: List<Float> = emptyList(),
    labeledMarkers: List<LabeledWaveformMarker> = emptyList(),
    focusMarkerFraction: Float? = null,
    loading: Boolean = false,
    canvasHeight: Dp = 156.dp,
    initialToolMode: WaveformToolMode = WaveformToolMode.SELECT,
    showToolbar: Boolean = true,
    showRegionMetrics: Boolean = true,
    emptyMessage: String = "Sélectionnez une piste audio pour inspecter sa forme d'onde haute résolution.",
    onToggleFitLabel: String = "Ajuster"
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    var viewport by remember(waveform?.durationMs, waveform?.totalFrames) {
        mutableStateOf(WaveformViewport.FULL)
    }
    var toolMode by remember { mutableStateOf(initialToolMode) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var lastTapFrac by remember { mutableStateOf(0.5f) }

    // Pan smoothly to a marker when the user taps a marker chip
    androidx.compose.runtime.LaunchedEffect(focusMarkerFraction) {
        val target = focusMarkerFraction ?: return@LaunchedEffect
        val cur = viewport.normalized()
        if (target !in cur.startFrac..cur.endFrac) {
            val s = (target - cur.span * 0.5f).coerceIn(0f, 1f - cur.span)
            viewport = WaveformViewport(s, s + cur.span)
        }
    }

    val latestRegion by rememberUpdatedState(region)
    val latestViewport by rememberUpdatedState(viewport)
    val latestOnRegionChange by rememberUpdatedState(onRegionChange)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestToolMode by rememberUpdatedState(toolMode)

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val errorColor = MaterialTheme.colorScheme.error
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    val surfaceContainerLow = MaterialTheme.colorScheme.surfaceContainerLow
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
    val surfaceContainerHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val selectionAccent = NominalGreen

    val handleHitPx = with(density) { 26.dp.toPx() }
    val touchSlopPx = with(density) { 6.dp.toPx() }

    val effectiveCompareMode = if (comparisonWaveform != null && comparisonWaveform.peaks.isNotEmpty()) {
        compareMode
    } else {
        WaveformCompareMode.A_ONLY
    }
    val activeWaveformForMetrics = when (effectiveCompareMode) {
        WaveformCompareMode.B_ONLY -> comparisonWaveform ?: waveform
        else -> waveform
    }
    val totalMs = activeWaveformForMetrics?.durationMs?.takeIf { it > 0L } ?: (waveform?.durationMs ?: 0L)

    val regionPeakDb = remember(activeWaveformForMetrics, region.startFrac, region.endFrac) {
        activeWaveformForMetrics?.peakDbInRange(region.startFrac, region.endFrac)
    }
    val regionRmsDb = remember(activeWaveformForMetrics, region.startFrac, region.endFrac) {
        activeWaveformForMetrics?.rmsDbInRange(region.startFrac, region.endFrac)
    }
    val clipCount = remember(activeWaveformForMetrics, region.startFrac, region.endFrac) {
        activeWaveformForMetrics?.clipBinCountInRange(region.startFrac, region.endFrac) ?: 0
    }

    val resolvedMarkers = remember(markers, labeledMarkers) {
        if (labeledMarkers.isNotEmpty()) {
            labeledMarkers
        } else {
            markers.map { LabeledWaveformMarker(it, "") }
        }
    }

    val rulerTextStyle = TextStyle(
        color = onSurfaceVariant,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium
    )
    val markerTextStyle = TextStyle(
        color = PeakAmber,
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold
    )

    val zoomLabel = remember(viewport.zoomFactor) {
        if (viewport.zoomFactor < 9.95f) {
            String.format(Locale.US, "%.1f×", viewport.zoomFactor)
        } else {
            String.format(Locale.US, "%.0f×", viewport.zoomFactor)
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = surfaceContainerLow,
        border = BorderStroke(1.dp, outlineVariant.copy(alpha = 0.65f)),
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("high_res_waveform_view")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showToolbar) {
                // Barre d'outils : Mode Sélection/Déplacer + Zoom
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (toolMode == WaveformToolMode.SELECT) {
                                primary.copy(alpha = 0.16f)
                            } else {
                                surfaceContainer
                            },
                            border = BorderStroke(
                                width = 0.85.dp,
                                color = if (toolMode == WaveformToolMode.SELECT) primary else outlineVariant.copy(alpha = 0.5f)
                            ),
                            onClick = { toolMode = WaveformToolMode.SELECT },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("waveform_tool_select")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CropFree,
                                    contentDescription = "Outil de sélection de région",
                                    tint = if (toolMode == WaveformToolMode.SELECT) primary else onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Sélection",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (toolMode == WaveformToolMode.SELECT) primary else onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (toolMode == WaveformToolMode.PAN) {
                                primary.copy(alpha = 0.16f)
                            } else {
                                surfaceContainer
                            },
                            border = BorderStroke(
                                width = 0.85.dp,
                                color = if (toolMode == WaveformToolMode.PAN) primary else outlineVariant.copy(alpha = 0.5f)
                            ),
                            onClick = { toolMode = WaveformToolMode.PAN },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("waveform_tool_pan")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PanTool,
                                    contentDescription = "Outil déplacer et naviguer",
                                    tint = if (toolMode == WaveformToolMode.PAN) primary else onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Déplacer",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (toolMode == WaveformToolMode.PAN) primary else onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = surfaceContainerHigh,
                            modifier = Modifier.padding(end = 2.dp)
                        ) {
                            Text(
                                text = zoomLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = primary,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("waveform_zoom_readout")
                            )
                        }
                        IconButton(
                            onClick = {
                                val center = (viewport.startFrac + viewport.endFrac) * 0.5f
                                viewport = viewport.zoomAround(center, 0.5f)
                            },
                            enabled = viewport.zoomFactor > 1.02f,
                            modifier = Modifier.testTag("waveform_zoom_out")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ZoomOut,
                                contentDescription = "Dézoomer",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                val center = if (!region.isFullTrack) {
                                    (region.startFrac + region.endFrac) * 0.5f
                                } else {
                                    (viewport.startFrac + viewport.endFrac) * 0.5f
                                }
                                viewport = viewport.zoomAround(center, 2f)
                            },
                            enabled = viewport.zoomFactor < WaveformViewport.MAX_ZOOM - 0.1f,
                            modifier = Modifier.testTag("waveform_zoom_in")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ZoomIn,
                                contentDescription = "Zoomer",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                viewport = if (!region.isFullTrack) {
                                    viewport.fitToRange(region.startFrac, region.endFrac, paddingFraction = 0.10f)
                                } else {
                                    WaveformViewport.FULL
                                }
                            },
                            modifier = Modifier.testTag("waveform_fit_selection")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FitScreen,
                                contentDescription = "$onToggleFitLabel la sélection",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Préréglages rapides de zoom + sélecteur A/B + transport de sélection intégré
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onPlaySelection != null) {
                        FilterChip(
                            selected = isPlayingSelection,
                            onClick = onPlaySelection,
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isPlayingSelection) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = if (isPlayingSelection) "Pause" else "Lire",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("waveform_play_selection")
                        )
                    }
                    if (onToggleRegionLoop != null) {
                        FilterChip(
                            selected = isRegionLooping,
                            onClick = onToggleRegionLoop,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text("Boucle", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("waveform_loop_selection")
                        )
                    }
                    if (comparisonWaveform != null && comparisonWaveform.peaks.isNotEmpty() && onCompareModeChange != null) {
                        WaveformCompareMode.entries.forEach { modeOption ->
                            FilterChip(
                                selected = compareMode == modeOption,
                                onClick = { onCompareModeChange(modeOption) },
                                leadingIcon = if (modeOption == WaveformCompareMode.OVERLAY) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Compare,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                } else null,
                                label = {
                                    Text(
                                        text = modeOption.shortLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("waveform_compare_${modeOption.name.lowercase()}")
                            )
                        }
                    }

                    listOf(1f, 2f, 4f, 8f, 16f).forEach { z ->
                        val active = abs(viewport.zoomFactor - z) < 0.35f
                        FilterChip(
                            selected = active,
                            onClick = {
                                viewport = if (z <= 1.01f) {
                                    WaveformViewport.FULL
                                } else {
                                    val anchor = if (!region.isFullTrack) {
                                        (region.startFrac + region.endFrac) * 0.5f
                                    } else {
                                        (viewport.startFrac + viewport.endFrac) * 0.5f
                                    }
                                    val span = (1f / z).coerceIn(WaveformViewport.MIN_SPAN, 1f)
                                    val start = (anchor - span * 0.5f).coerceIn(0f, 1f - span)
                                    WaveformViewport(start, start + span)
                                }
                            },
                            label = {
                                Text(
                                    text = "${z.toInt()}×",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("waveform_zoom_preset_${z.toInt()}x")
                        )
                    }
                    if (viewport.zoomFactor > 1.05f) {
                        FilterChip(
                            selected = false,
                            onClick = { viewport = WaveformViewport.FULL },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text("Réinit.", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                    if (!region.isFullTrack) {
                        FilterChip(
                            selected = false,
                            onClick = { onRegionChange(WaveformRegion.FULL) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.SelectAll,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text("Tout", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }

            // Règle temporelle + Canvas interactif haute résolution
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(surfaceContainer)
                    .border(1.dp, outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .background(surfaceContainerHigh.copy(alpha = 0.55f))
                ) {
                    val vp = viewport.normalized()
                    val ticks = computeRulerTickFractions(vp, totalMs, targetTicks = 5)
                    val showTenths = (vp.span * totalMs) < 18_000f
                    ticks.forEach { frac ->
                        val x = vp.toScreenX(frac, size.width)
                        drawLine(
                            color = outlineVariant.copy(alpha = 0.85f),
                            start = Offset(x, size.height - 6.dp.toPx()),
                            end = Offset(x, size.height),
                            strokeWidth = 1.dp.toPx()
                        )
                        val label = if (totalMs > 0L) {
                            formatWaveformTimestamp((frac * totalMs).toLong(), showTenths = showTenths)
                        } else {
                            "${(frac * 100f).toInt()}%"
                        }
                        val measured = textMeasurer.measure(label, rulerTextStyle)
                        val textX = (x - measured.size.width / 2f).coerceIn(
                            4.dp.toPx(),
                            (size.width - measured.size.width - 4.dp.toPx()).coerceAtLeast(4.dp.toPx())
                        )
                        drawText(
                            textLayoutResult = measured,
                            topLeft = Offset(textX, 3.dp.toPx())
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(canvasHeight)
                        .semantics {
                            val startLbl = if (totalMs > 0L) formatWaveformTimestamp((region.startFrac * totalMs).toLong()) else "${(region.startFrac * 100).toInt()}%"
                            val endLbl = if (totalMs > 0L) formatWaveformTimestamp((region.endFrac * totalMs).toLong()) else "${(region.endFrac * 100).toInt()}%"
                            contentDescription = "Forme d'onde haute résolution, zoom $zoomLabel, région sélectionnée de $startLbl à $endLbl"
                        }
                        .testTag("high_res_waveform_canvas")
                ) {
                    val hasData = (waveform != null && waveform.peaks.isNotEmpty()) ||
                        (comparisonWaveform != null && comparisonWaveform.peaks.isNotEmpty())
                    when {
                        loading -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Extraction de l'enveloppe PCM haute résolution…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = onSurfaceVariant
                                )
                            }
                        }
                        !hasData -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 20.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = onSurfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = emptyMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = onSurfaceVariant
                                )
                            }
                        }
                        else -> {
                            val primaryData = when (effectiveCompareMode) {
                                WaveformCompareMode.B_ONLY -> comparisonWaveform ?: waveform
                                else -> waveform
                            }
                            val overlayData = if (effectiveCompareMode == WaveformCompareMode.OVERLAY) {
                                comparisonWaveform
                            } else {
                                null
                            }
                            val gestureKey = primaryData?.binCount ?: overlayData?.binCount ?: 0

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(gestureKey, totalMs) {
                                        awaitEachGesture {
                                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                                            val widthPx = size.width.toFloat().coerceAtLeast(1f)
                                            val vpAtDown = latestViewport.normalized()
                                            val regAtDown = latestRegion.clamped()

                                            val startHandleX = vpAtDown.toScreenX(regAtDown.startFrac, widthPx)
                                            val endHandleX = vpAtDown.toScreenX(regAtDown.endFrac, widthPx)
                                            val distStart = abs(firstDown.position.x - startHandleX)
                                            val distEnd = abs(firstDown.position.x - endHandleX)

                                            var dragTarget = when {
                                                distStart <= handleHitPx && distStart <= distEnd -> {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    ActiveDragTarget.START_HANDLE
                                                }
                                                distEnd <= handleHitPx -> {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    ActiveDragTarget.END_HANDLE
                                                }
                                                else -> ActiveDragTarget.NONE
                                            }

                                            var moved = false
                                            var multiTouchUsed = false
                                            val anchorSelectFrac = vpAtDown.fromScreenX(firstDown.position.x, widthPx)
                                            var lastSingleX = firstDown.position.x

                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val pressed = event.changes.filter { it.pressed }
                                                if (pressed.isEmpty()) break

                                                if (pressed.size >= 2) {
                                                    multiTouchUsed = true
                                                    dragTarget = ActiveDragTarget.NONE
                                                    val zoomChange = event.calculateZoom()
                                                    val pan = event.calculatePan()
                                                    val centroid = event.calculateCentroid(useCurrent = true)
                                                    val curVp = latestViewport.normalized()
                                                    val anchorFrac = curVp.fromScreenX(centroid.x, widthPx)
                                                    var nextVp = curVp.zoomAround(anchorFrac, zoomChange)
                                                    val deltaFrac = -(pan.x / widthPx) * nextVp.span
                                                    nextVp = nextVp.panByFraction(deltaFrac)
                                                    viewport = nextVp
                                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                                    continue
                                                }

                                                val change = pressed.first()
                                                val dx = change.position.x - lastSingleX
                                                val totalDx = change.position.x - firstDown.position.x
                                                val totalDy = change.position.y - firstDown.position.y

                                                if (!moved && (abs(totalDx) > touchSlopPx || abs(totalDy) > touchSlopPx)) {
                                                    if (dragTarget == ActiveDragTarget.NONE && abs(totalDx) >= abs(totalDy)) {
                                                        dragTarget = if (latestToolMode == WaveformToolMode.PAN && latestViewport.zoomFactor > 1.02f) {
                                                            ActiveDragTarget.PAN_VIEWPORT
                                                        } else {
                                                            ActiveDragTarget.NEW_REGION
                                                        }
                                                    } else if (dragTarget == ActiveDragTarget.NONE) {
                                                        break
                                                    }
                                                    moved = true
                                                }

                                                val curVp = latestViewport.normalized()
                                                when (dragTarget) {
                                                    ActiveDragTarget.START_HANDLE -> {
                                                        val f = curVp.fromScreenX(change.position.x, widthPx)
                                                        val curReg = latestRegion
                                                        val newStart = f.coerceIn(0f, (curReg.endFrac - 0.005f).coerceAtLeast(0f))
                                                        latestOnRegionChange(WaveformRegion(newStart, curReg.endFrac))
                                                        change.consume()
                                                    }
                                                    ActiveDragTarget.END_HANDLE -> {
                                                        val f = curVp.fromScreenX(change.position.x, widthPx)
                                                        val curReg = latestRegion
                                                        val newEnd = f.coerceIn((curReg.startFrac + 0.005f).coerceAtMost(1f), 1f)
                                                        latestOnRegionChange(WaveformRegion(curReg.startFrac, newEnd))
                                                        change.consume()
                                                    }
                                                    ActiveDragTarget.NEW_REGION -> {
                                                        val f = curVp.fromScreenX(change.position.x, widthPx)
                                                        val lo = min(anchorSelectFrac, f)
                                                        val hi = max(anchorSelectFrac, f)
                                                        if (hi - lo >= 0.004f) {
                                                            latestOnRegionChange(WaveformRegion(lo, hi).clamped())
                                                        }
                                                        change.consume()
                                                    }
                                                    ActiveDragTarget.PAN_VIEWPORT -> {
                                                        val deltaFrac = -(dx / widthPx) * curVp.span
                                                        viewport = curVp.panByFraction(deltaFrac)
                                                        change.consume()
                                                    }
                                                    ActiveDragTarget.NONE -> Unit
                                                }
                                                lastSingleX = change.position.x
                                            }

                                            if (!moved && !multiTouchUsed) {
                                                val tapFrac = latestViewport.fromScreenX(firstDown.position.x, widthPx)
                                                val now = System.currentTimeMillis()
                                                if (now - lastTapMs <= 290L && abs(tapFrac - lastTapFrac) < 0.08f) {
                                                    viewport = if (latestViewport.zoomFactor > 1.5f) {
                                                        WaveformViewport.FULL
                                                    } else {
                                                        latestViewport.zoomAround(tapFrac, 4f)
                                                    }
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    lastTapMs = 0L
                                                } else {
                                                    lastTapMs = now
                                                    lastTapFrac = tapFrac
                                                    latestOnSeek?.invoke(tapFrac)
                                                }
                                            }
                                        }
                                    }
                            ) {
                                val w = size.width
                                val h = size.height
                                val midY = h / 2f
                                val vp = viewport.normalized()
                                val reg = region.clamped()
                                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                                val maxAmpPx = midY * 0.88f

                                // Lignes de repère dB (-6 dB, -12 dB)
                                listOf(0.50f, 0.25f).forEach { level ->
                                    val dy = level * (midY * 0.90f)
                                    drawLine(
                                        color = outlineVariant.copy(alpha = 0.28f),
                                        start = Offset(0f, midY - dy),
                                        end = Offset(w, midY - dy),
                                        strokeWidth = 0.8.dp.toPx(),
                                        pathEffect = dash
                                    )
                                    drawLine(
                                        color = outlineVariant.copy(alpha = 0.28f),
                                        start = Offset(0f, midY + dy),
                                        end = Offset(w, midY + dy),
                                        strokeWidth = 0.8.dp.toPx(),
                                        pathEffect = dash
                                    )
                                }

                                // Axe central zéro
                                drawLine(
                                    color = outlineVariant.copy(alpha = 0.6f),
                                    start = Offset(0f, midY),
                                    end = Offset(w, midY),
                                    strokeWidth = 1.dp.toPx()
                                )

                                // Couche principale (A ou B)
                                primaryData?.takeIf { it.peaks.isNotEmpty() }?.let { data ->
                                    val peaks = data.peaks
                                    val rms = data.rms
                                    val totalBins = peaks.size
                                    val firstBin = (vp.startFrac * (totalBins - 1)).toInt().coerceIn(0, totalBins - 1)
                                    val lastBin = (vp.endFrac * (totalBins - 1)).toInt().coerceIn(firstBin, totalBins - 1)
                                    val visibleBins = (lastBin - firstBin + 1).coerceAtLeast(1)
                                    val targetBars = (w / 2.6.dp.toPx()).toInt().coerceIn(48, 360)
                                    val drawCount = min(targetBars, visibleBins)
                                    val barStep = w / drawCount.toFloat()
                                    val barWidth = (barStep * 0.68f).coerceIn(1.5f, 10f)
                                    val activeBaseColor = if (effectiveCompareMode == WaveformCompareMode.B_ONLY) secondary else primary

                                    for (i in 0 until drawCount) {
                                        val frac0 = vp.startFrac + (i.toFloat() / drawCount.toFloat()) * vp.span
                                        val frac1 = vp.startFrac + ((i + 1).toFloat() / drawCount.toFloat()) * vp.span
                                        val b0 = (frac0 * (totalBins - 1)).toInt().coerceIn(0, totalBins - 1)
                                        val b1 = (frac1 * (totalBins - 1)).toInt().coerceIn(b0, totalBins - 1)

                                        var maxPeak = 0f
                                        var maxRms = 0f
                                        for (b in b0..b1) {
                                            if (peaks[b] > maxPeak) maxPeak = peaks[b]
                                            if (rms != null && b < rms.size && rms[b] > maxRms) maxRms = rms[b]
                                        }

                                        val centerFrac = (frac0 + frac1) * 0.5f
                                        val inRegion = centerFrac in reg.startFrac..reg.endFrac
                                        val isClip = maxPeak >= HighResWaveformData.CLIP_THRESHOLD
                                        val peakColor = when {
                                            isClip -> errorColor
                                            inRegion -> if (overlayData != null) activeBaseColor.copy(alpha = 0.72f) else activeBaseColor
                                            else -> onSurfaceVariant.copy(alpha = 0.34f)
                                        }
                                        val rmsColor = if (inRegion) {
                                            selectionAccent.copy(alpha = if (overlayData != null) 0.42f else 0.85f)
                                        } else {
                                            onSurfaceVariant.copy(alpha = 0.16f)
                                        }

                                        val x = i * barStep + (barStep - barWidth) / 2f
                                        val pHalf = (maxPeak.coerceIn(0.015f, 1f) * maxAmpPx)
                                        drawRoundRect(
                                            color = peakColor,
                                            topLeft = Offset(x, midY - pHalf),
                                            size = Size(barWidth, pHalf * 2f),
                                            cornerRadius = CornerRadius(1.5f, 1.5f)
                                        )
                                        if (rms != null && maxRms > 0.01f && overlayData == null) {
                                            val rHalf = (maxRms.coerceIn(0.01f, maxPeak) * maxAmpPx)
                                            drawRoundRect(
                                                color = rmsColor,
                                                topLeft = Offset(x, midY - rHalf),
                                                size = Size(barWidth, rHalf * 2f),
                                                cornerRadius = CornerRadius(1.2f, 1.2f)
                                            )
                                        }
                                        if (isClip) {
                                            drawLine(
                                                color = errorColor,
                                                start = Offset(x, midY - maxAmpPx - 2.dp.toPx()),
                                                end = Offset(x + barWidth, midY - maxAmpPx - 2.dp.toPx()),
                                                strokeWidth = 2.dp.toPx()
                                            )
                                        }
                                    }
                                }

                                // Couche superposée B (comparaison Avant/Après)
                                overlayData?.takeIf { it.peaks.isNotEmpty() }?.let { dataB ->
                                    val peaksB = dataB.peaks
                                    val totalBins = peaksB.size
                                    val targetBars = (w / 3.0.dp.toPx()).toInt().coerceIn(48, 300)
                                    val barStep = w / targetBars.toFloat()
                                    val barWidth = (barStep * 0.44f).coerceIn(1.2f, 6f)
                                    for (i in 0 until targetBars) {
                                        val frac0 = vp.startFrac + (i.toFloat() / targetBars.toFloat()) * vp.span
                                        val frac1 = vp.startFrac + ((i + 1).toFloat() / targetBars.toFloat()) * vp.span
                                        val b0 = (frac0 * (totalBins - 1)).toInt().coerceIn(0, totalBins - 1)
                                        val b1 = (frac1 * (totalBins - 1)).toInt().coerceIn(b0, totalBins - 1)
                                        var maxPeak = 0f
                                        for (b in b0..b1) if (peaksB[b] > maxPeak) maxPeak = peaksB[b]
                                        val x = i * barStep + (barStep - barWidth) / 2f
                                        val pHalf = (maxPeak.coerceIn(0.01f, 1f) * maxAmpPx)
                                        drawRoundRect(
                                            color = secondary.copy(alpha = 0.78f),
                                            topLeft = Offset(x, midY - pHalf),
                                            size = Size(barWidth, pHalf * 2f),
                                            cornerRadius = CornerRadius(1.2f, 1.2f)
                                        )
                                    }
                                }

                                // Assombrissement hors sélection + voile actif
                                val sX = vp.toScreenX(reg.startFrac, w)
                                val eX = vp.toScreenX(reg.endFrac, w)
                                if (sX > 0f) {
                                    drawRect(
                                        color = Color.Black.copy(alpha = 0.14f),
                                        topLeft = Offset(0f, 0f),
                                        size = Size(sX.coerceIn(0f, w), h)
                                    )
                                }
                                if (eX < w) {
                                    drawRect(
                                        color = Color.Black.copy(alpha = 0.14f),
                                        topLeft = Offset(eX.coerceIn(0f, w), 0f),
                                        size = Size((w - eX).coerceAtLeast(0f), h)
                                    )
                                }
                                if (eX > 0f && sX < w) {
                                    val clampedS = sX.coerceIn(0f, w)
                                    val clampedE = eX.coerceIn(clampedS, w)
                                    drawRect(
                                        color = selectionAccent.copy(alpha = if (isRegionLooping) 0.16f else 0.10f),
                                        topLeft = Offset(clampedS, 0f),
                                        size = Size((clampedE - clampedS).coerceAtLeast(1f), h)
                                    )
                                }

                                // Rails et poignées de sélection
                                val handleW = 8.dp.toPx()
                                val handleH = 30.dp.toPx()
                                val railStroke = if (isRegionLooping) 2.6.dp.toPx() else 2.dp.toPx()
                                if (sX in -handleW..w + handleW) {
                                    drawLine(
                                        color = selectionAccent,
                                        start = Offset(sX, 0f),
                                        end = Offset(sX, h),
                                        strokeWidth = railStroke
                                    )
                                    drawRoundRect(
                                        color = selectionAccent,
                                        topLeft = Offset(sX - handleW / 2f, midY - handleH / 2f),
                                        size = Size(handleW, handleH),
                                        cornerRadius = CornerRadius(handleW / 2f, handleW / 2f)
                                    )
                                }
                                if (eX in -handleW..w + handleW) {
                                    drawLine(
                                        color = selectionAccent,
                                        start = Offset(eX, 0f),
                                        end = Offset(eX, h),
                                        strokeWidth = railStroke
                                    )
                                    drawRoundRect(
                                        color = selectionAccent,
                                        topLeft = Offset(eX - handleW / 2f, midY - handleH / 2f),
                                        size = Size(handleW, handleH),
                                        cornerRadius = CornerRadius(handleW / 2f, handleW / 2f)
                                    )
                                }

                                // Marqueurs nommés (ambre)
                                resolvedMarkers.forEach { m ->
                                    val mx = vp.toScreenX(m.fraction, w)
                                    if (mx in 0f..w) {
                                        drawLine(
                                            color = PeakAmber,
                                            start = Offset(mx, 0f),
                                            end = Offset(mx, h),
                                            strokeWidth = 1.6.dp.toPx()
                                        )
                                        val d = 4.dp.toPx()
                                        val diamond = Path().apply {
                                            moveTo(mx, 0f)
                                            lineTo(mx + d, d)
                                            lineTo(mx, d * 2f)
                                            lineTo(mx - d, d)
                                            close()
                                        }
                                        drawPath(diamond, color = PeakAmber)
                                        if (m.label.isNotBlank()) {
                                            val shortLbl = if (m.label.length > 14) m.label.take(13) + "…" else m.label
                                            val measured = textMeasurer.measure(shortLbl, markerTextStyle)
                                            val padX = 4.dp.toPx()
                                            val boxW = measured.size.width + padX * 2f
                                            val bx = (mx + 4.dp.toPx()).coerceIn(2.dp.toPx(), (w - boxW - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                                            drawRoundRect(
                                                color = surfaceContainerHigh.copy(alpha = 0.92f),
                                                topLeft = Offset(bx, 3.dp.toPx()),
                                                size = Size(boxW, measured.size.height + 2.dp.toPx()),
                                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                                            )
                                            drawText(
                                                textLayoutResult = measured,
                                                topLeft = Offset(bx + padX, 4.dp.toPx())
                                            )
                                        }
                                    }
                                }

                                // Tête de lecture
                                if (playheadFraction != null) {
                                    val px = vp.toScreenX(playheadFraction.coerceIn(0f, 1f), w)
                                    if (px in 0f..w) {
                                        drawLine(
                                            color = secondary,
                                            start = Offset(px, 0f),
                                            end = Offset(px, h),
                                            strokeWidth = 2.2.dp.toPx()
                                        )
                                        val d = 5.dp.toPx()
                                        val flag = Path().apply {
                                            moveTo(px - d, 0f)
                                            lineTo(px + d, 0f)
                                            lineTo(px, d * 1.4f)
                                            close()
                                        }
                                        drawPath(flag, color = secondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Légende compacte en mode comparaison superposée
            AnimatedVisibility(visible = effectiveCompareMode == WaveformCompareMode.OVERLAY) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(modifier = Modifier.size(10.dp).background(primary, RoundedCornerShape(3.dp)))
                        Text("A · Original", style = MaterialTheme.typography.labelSmall, color = onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(modifier = Modifier.size(10.dp).background(secondary, RoundedCornerShape(3.dp)))
                        Text("B · Résultat", style = MaterialTheme.typography.labelSmall, color = onSurfaceVariant)
                    }
                }
            }

            // Miniature d'aperçu (affichée automatiquement en mode zoom)
            AnimatedVisibility(
                visible = waveform != null && waveform.peaks.isNotEmpty() && viewport.zoomFactor > 1.05f,
                enter = fadeIn(tween(160)) + expandVertically(),
                exit = fadeOut(tween(140)) + shrinkVertically()
            ) {
                val data = waveform ?: return@AnimatedVisibility
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "VUE D'ENSEMBLE · GLISSER POUR NAVIGUER",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                        letterSpacing = 1.sp,
                        color = onSurfaceVariant.copy(alpha = 0.78f)
                    )
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(surfaceContainer)
                            .border(1.dp, outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .pointerInput(data.binCount) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val widthPx = size.width.toFloat().coerceAtLeast(1f)
                                    fun centerOn(x: Float) {
                                        val frac = (x / widthPx).coerceIn(0f, 1f)
                                        val curSpan = latestViewport.span
                                        val s = (frac - curSpan * 0.5f).coerceIn(0f, 1f - curSpan)
                                        viewport = WaveformViewport(s, s + curSpan)
                                    }
                                    centerOn(down.position.x)
                                    down.consume()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val p = ev.changes.firstOrNull { it.pressed } ?: break
                                        centerOn(p.position.x)
                                        p.consume()
                                    }
                                }
                            }
                            .testTag("waveform_overview_minimap")
                    ) {
                        val w = size.width
                        val h = size.height
                        val mid = h / 2f
                        val bars = (w / 3.dp.toPx()).toInt().coerceIn(32, 160)
                        val step = w / bars.toFloat()
                        val peaks = data.peaks
                        val last = peaks.lastIndex
                        for (i in 0 until bars) {
                            val b0 = (i.toFloat() / bars * last).toInt().coerceIn(0, last)
                            val b1 = ((i + 1).toFloat() / bars * last).toInt().coerceIn(b0, last)
                            var p = 0f
                            for (b in b0..b1) if (peaks[b] > p) p = peaks[b]
                            val hh = p * (mid * 0.85f)
                            val x = i * step + step / 2f
                            drawLine(
                                color = onSurfaceVariant.copy(alpha = 0.45f),
                                start = Offset(x, mid - hh),
                                end = Offset(x, mid + hh),
                                strokeWidth = (step * 0.6f).coerceAtLeast(1f)
                            )
                        }
                        val rs = region.startFrac * w
                        val re = region.endFrac * w
                        drawRect(
                            color = selectionAccent.copy(alpha = 0.16f),
                            topLeft = Offset(rs, 0f),
                            size = Size((re - rs).coerceAtLeast(2f), h)
                        )
                        val vs = viewport.startFrac * w
                        val ve = viewport.endFrac * w
                        drawRoundRect(
                            color = primary.copy(alpha = 0.18f),
                            topLeft = Offset(vs, 1f),
                            size = Size((ve - vs).coerceAtLeast(4f), h - 2f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        drawRoundRect(
                            color = primary,
                            topLeft = Offset(vs, 1f),
                            size = Size((ve - vs).coerceAtLeast(4f), h - 2f),
                            cornerRadius = CornerRadius(4f, 4f),
                            style = Stroke(width = 1.6.dp.toPx())
                        )
                    }
                }
            }

            // Indicateurs en direct de la région sélectionnée
            if (showRegionMetrics && activeWaveformForMetrics != null && activeWaveformForMetrics.peaks.isNotEmpty()) {
                val startText = if (totalMs > 0L) formatWaveformTimestamp((region.startFrac * totalMs).toLong()) else "${(region.startFrac * 100).toInt()}%"
                val endText = if (totalMs > 0L) formatWaveformTimestamp((region.endFrac * totalMs).toLong()) else "${(region.endFrac * 100).toInt()}%"
                val lenText = if (totalMs > 0L) formatWaveformTimestamp(region.durationMs(totalMs)) else "${(region.span * 100).toInt()}%"

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WaveformMetricPill("DÉB", startText, selectionAccent)
                    WaveformMetricPill("FIN", endText, selectionAccent)
                    WaveformMetricPill("DUR", lenText, primary)
                    if (regionPeakDb != null) {
                        WaveformMetricPill(
                            label = "CRÊTE",
                            value = String.format(Locale.US, "%.1f dB", regionPeakDb),
                            accent = if (clipCount > 0) errorColor else primary
                        )
                    }
                    if (regionRmsDb != null) {
                        WaveformMetricPill(
                            label = "RMS",
                            value = String.format(Locale.US, "%.1f dB", regionRmsDb),
                            accent = secondary
                        )
                    }
                    if (clipCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = errorColor.copy(alpha = 0.14f),
                            border = BorderStroke(0.8.dp, errorColor.copy(alpha = 0.45f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.WarningAmber,
                                    contentDescription = "Écrêtage détecté",
                                    tint = errorColor,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "$clipCount écrêt.",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = errorColor
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WaveformMetricPill(
    label: String,
    value: String,
    accent: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, accent.copy(alpha = 0.35f))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
