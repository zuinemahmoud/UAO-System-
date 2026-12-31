package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.dsp.FftProcessor
import com.example.core.live.LiveAudioPlayer
import com.example.core.live.LiveFftAnalyzer
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.PeakAmber
import java.util.Locale
import kotlin.math.log10

enum class SpectrumDisplayMode(val label: String) {
    BARS("Barres"),
    CURVE("Courbe")
}

enum class SpectrumSignalSource(val badgeLabel: String) {
    LIVE_PCM("LIVE FFT"),
    TRACK_ANALYSIS("FFT-1024 MESURÉ"),
    STALE_ANALYSIS("DERNIÈRE MESURE"),
    IDLE("EN ATTENTE")
}

data class SpectrumBandInspection(
    val index: Int,
    val frequencyLabel: String,
    val centerHz: Double,
    val levelDb: Double,
    val normalized: Float,
    val verdict: String,
    val isHot: Boolean
)

fun normalizeSpectrumDb(db: Double): Float {
    if (!db.isFinite()) return 0.03f
    return ((db + 84.0) / 84.0).toFloat().coerceIn(0.03f, 1f)
}

fun liveLinearToDb(norm: Float): Double {
    val safe = norm.coerceIn(0.0001f, 1f)
    if (safe <= 0.00011f) return -84.0
    return (20.0 * log10(safe.toDouble())).coerceIn(-84.0, 0.0)
}

fun downsampleSpectrumToOctaves(bands: FloatArray, targetCount: Int = 10): List<Double> {
    if (bands.isEmpty() || targetCount <= 0) return emptyList()
    return List(targetCount) { outIdx ->
        val start = (outIdx * bands.size) / targetCount
        val end = (((outIdx + 1) * bands.size) / targetCount).coerceAtLeast(start + 1).coerceAtMost(bands.size)
        var peak = 0f
        for (i in start until end) {
            if (bands[i] > peak) peak = bands[i]
        }
        liveLinearToDb(peak)
    }
}

fun inspectSpectrumBand(index: Int, levelDb: Double): SpectrumBandInspection {
    val safeIdx = index.coerceIn(0, FftProcessor.OCTAVE_CENTERS_HZ.lastIndex)
    val freqLabel = FftProcessor.OCTAVE_LABELS.getOrElse(safeIdx) { "${safeIdx + 1}" }
    val centerHz = FftProcessor.OCTAVE_CENTERS_HZ[safeIdx]
    val norm = normalizeSpectrumDb(levelDb)
    val isHot = levelDb > -18.0
    val verdict = when {
        levelDb <= -64.0 -> "Énergie très faible dans cette bande."
        safeIdx <= 1 && levelDb > -16.0 -> "Sous-graves très denses — un passe-haut ou coupe-bas peut clarifier le mix."
        safeIdx in 2..3 && levelDb > -17.0 -> "Bas-médiums chargés — surveiller l'effet boueux (125–250 Hz)."
        safeIdx in 4..6 && levelDb > -16.0 -> "Présence médiums élevée — bonne intelligibilité, vérifier la fatigue."
        safeIdx >= 7 && levelDb > -18.0 -> "Aigus marqués — vérifier sibilance et brillance (8–16 kHz)."
        isHot -> "Crête spectrale soutenue — contrôle de limiteur recommandé."
        else -> "Équilibre spectral maîtrisé dans cette octave."
    }
    return SpectrumBandInspection(
        index = safeIdx,
        frequencyLabel = if (freqLabel.endsWith("k", ignoreCase = true)) "${freqLabel}Hz" else "$freqLabel Hz",
        centerHz = centerHz,
        levelDb = levelDb,
        normalized = norm,
        verdict = verdict,
        isHot = isHot
    )
}

fun buildTonalBalanceSummary(bandsDb: List<Double>): String {
    if (bandsDb.size < 6) return "Touchez une barre du spectre pour inspecter son énergie exacte en dB."
    val lowAvg = bandsDb.take(3).average()
    val midAvg = bandsDb.drop(3).take(4).average()
    val highAvg = bandsDb.drop(7).ifEmpty { bandsDb.takeLast(2) }.average()
    return when {
        lowAvg > midAvg + 5.5 -> "Dominante grave (${"%.1f".format(Locale.US, lowAvg)} dB) · passe-haut / nettoyage conseillé."
        highAvg > midAvg + 4.5 -> "Spectre très brillant (${"%.1f".format(Locale.US, highAvg)} dB en hautes fréquences)."
        midAvg > lowAvg + 6.0 && midAvg > highAvg + 6.0 -> "Focus médiums (${"%.1f".format(Locale.US, midAvg)} dB) · voix/guitares en avant."
        else -> "Équilibre grave / médium / aigu homogène · touchez une bande pour inspecter."
    }
}

/**
 * Interactive animated audio spectrum visualizer card for the main Dashboard screen:
 * - Uses genuine LIVE FFT telemetry when [LiveAudioPlayer] is running, or real FFT-1024 octave
 *   energies from [latestAnalysis] when available (zero fabricated audio bands).
 * - Smooth spring bar animations, decaying peak-hold caps, glowing hot-band feedback, live playback
 *   sweep indicator, Bar/Curve display switcher, and tap/drag band inspection with haptic feedback.
 */
@Composable
fun DashboardAudioSpectrumVisualizer(
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    playback: PlaybackState,
    onAnalyzeTrack: ((AudioTrackItem) -> Unit)?,
    onOpenLibrary: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalUaoTokens.current
    val haptic = LocalHapticFeedback.current
    val animateUi = animationsAllowed()

    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = LiveAudioPlayer.dspChain.latestTelemetry
    val liveFft = remember { LiveFftAnalyzer(fftSize = 1024, bandCount = 20) }
    val fftWindow = remember { FloatArray(1024) }

    val liveActive = telemetrySeq > 0L && telemetry.sampleCount > 0
    remember(telemetrySeq) {
        if (liveActive) {
            val count = LiveAudioPlayer.dspChain.copyRecentFftWindowInto(fftWindow)
            if (count > 0) {
                liveFft.analyze(
                    window = fftWindow,
                    sampleRate = telemetry.sampleRate,
                    smoothing = 0.62f,
                    peakDecay = 0.018f
                )
            }
        }
        telemetrySeq
    }

    val analysisMatchesActive = latestAnalysis != null && activeTrack != null && latestAnalysis.filePath == activeTrack.filePath
    val signalSource = when {
        liveActive -> SpectrumSignalSource.LIVE_PCM
        analysisMatchesActive -> SpectrumSignalSource.TRACK_ANALYSIS
        latestAnalysis != null -> SpectrumSignalSource.STALE_ANALYSIS
        else -> SpectrumSignalSource.IDLE
    }

    val displayedBandsDb: List<Double> = remember(
        signalSource,
        telemetrySeq,
        latestAnalysis?.analyzedAt,
        latestAnalysis?.spectrumBandsDb
    ) {
        when (signalSource) {
            SpectrumSignalSource.LIVE_PCM -> downsampleSpectrumToOctaves(liveFft.bandsNormalized, 10)
            SpectrumSignalSource.TRACK_ANALYSIS, SpectrumSignalSource.STALE_ANALYSIS ->
                latestAnalysis?.spectrumBandsDb?.take(10).orEmpty().ifEmpty { List(10) { -78.0 } }
            SpectrumSignalSource.IDLE -> List(10) { -80.0 }
        }
    }

    val targetNormalized = remember(displayedBandsDb) {
        displayedBandsDb.map { normalizeSpectrumDb(it) }
    }

    // Track peak-hold cap per band with gentle decay when measured values drop
    val peakHoldLevels = remember {
        mutableStateListOf<Float>().apply { repeat(10) { add(0.03f) } }
    }
    LaunchedEffect(targetNormalized, signalSource) {
        for (i in 0 until 10) {
            val target = targetNormalized.getOrElse(i) { 0.03f }
            val currentPeak = peakHoldLevels.getOrElse(i) { 0.03f }
            peakHoldLevels[i] = when {
                signalSource == SpectrumSignalSource.IDLE -> 0.04f
                target >= currentPeak -> target
                else -> (currentPeak * 0.88f + target * 0.12f).coerceAtLeast(target)
            }
        }
    }

    var displayMode by remember { mutableStateOf(SpectrumDisplayMode.BARS) }
    var selectedBandIndex by remember(activeTrack?.id) { mutableIntStateOf(-1) }

    val pulseAlpha = if (animateUi && (liveActive || playback.isPlaying)) {
        val inf = rememberInfiniteTransition(label = "spectrum_live_pulse")
        val a by inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "spectrum_pulse_alpha"
        )
        a
    } else {
        1.0f
    }

    val animatedLevels = List(10) { idx ->
        val raw = targetNormalized.getOrElse(idx) { 0.03f }
        if (animateUi) {
            animateFloatAsState(
                targetValue = raw,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "spec_bar_$idx"
            ).value
        } else {
            raw
        }
    }

    val animatedPeaks = List(10) { idx ->
        val rawPeak = peakHoldLevels.getOrElse(idx) { 0.04f }
        if (animateUi) {
            animateFloatAsState(
                targetValue = rawPeak,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                label = "spec_peak_$idx"
            ).value
        } else {
            rawPeak
        }
    }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val wellBg = MaterialTheme.colorScheme.surfaceContainerLow
    val surfaceColor = MaterialTheme.colorScheme.surface
    val hotColor = PeakAmber
    val okColor = tokens.success

    val playheadFraction = remember(playback.isPlaying, playback.positionMs, playback.durationMs) {
        if (playback.isPlaying && playback.durationMs > 0) {
            (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
    }

    val statusBadgeColor = when {
        liveActive -> okColor
        playback.isPlaying -> secondary
        analysisMatchesActive -> primary
        latestAnalysis != null -> hotColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val statusBadgeText = when {
        liveActive -> "LIVE FFT · ${telemetry.sampleRate / 1000} kHz"
        playback.isPlaying -> "EN LECTURE · ${formatDuration(playback.positionMs.toLong())}"
        analysisMatchesActive -> "FFT-1024 MESURÉ"
        latestAnalysis != null -> "MESURE PRÉCÉDENTE"
        else -> "EN ATTENTE D'ANALYSE"
    }

    val inspectedBand = remember(selectedBandIndex, displayedBandsDb, signalSource) {
        if (selectedBandIndex in 0..9 && signalSource != SpectrumSignalSource.IDLE) {
            inspectSpectrumBand(selectedBandIndex, displayedBandsDb[selectedBandIndex])
        } else {
            null
        }
    }

    val feedbackMessage = when {
        inspectedBand != null ->
            "${inspectedBand.frequencyLabel} : ${formatDb(inspectedBand.levelDb)} — ${inspectedBand.verdict}"
        signalSource == SpectrumSignalSource.LIVE_PCM ->
            "Signal audio temps réel (Peak L ${"%.2f".format(Locale.US, telemetry.peakL)} · R ${"%.2f".format(Locale.US, telemetry.peakR)}) · touchez une bande."
        signalSource == SpectrumSignalSource.TRACK_ANALYSIS ->
            buildTonalBalanceSummary(displayedBandsDb)
        signalSource == SpectrumSignalSource.STALE_ANALYSIS ->
            "Affichage de l'analyse précédente (${latestAnalysis?.fileName ?: ""}). Lancez « Analyser » pour la piste active."
        activeTrack != null ->
            "Piste prête (${activeTrack.displayName}) — lancez l'analyse FFT pour révéler le spectre réel."
        else ->
            "Aucune piste active — importez ou sélectionnez un fichier audio pour visualiser son spectre."
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = surfaceColor,
        border = BorderStroke(
            width = if (liveActive || playback.isPlaying) 1.5.dp else 1.dp,
            color = if (liveActive || playback.isPlaying) statusBadgeColor.copy(alpha = 0.55f) else gridColor
        ),
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("dashboard_spectrum_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Card Header: Title + Animated Live/Playback Status Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(statusBadgeColor.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Equalizer,
                            contentDescription = null,
                            tint = statusBadgeColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VISUALISEUR DE SPECTRE AUDIO",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = activeTrack?.displayName ?: "Studio Audio · 31 Hz → 16 kHz",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusBadgeColor.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, statusBadgeColor.copy(alpha = 0.4f)),
                    modifier = Modifier.testTag("dashboard_spectrum_status_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(statusBadgeColor)
                        )
                        Text(
                            text = statusBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusBadgeColor,
                            maxLines = 1
                        )
                    }
                }
            }

            // View Mode Toggle Chips (Barres vs Courbe) + Quick Telemetry Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpectrumDisplayMode.entries.forEach { mode ->
                        val selected = displayMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { displayMode = mode },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (mode == SpectrumDisplayMode.BARS) {
                                        Icons.Default.GraphicEq
                                    } else {
                                        Icons.AutoMirrored.Filled.ShowChart
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics {
                                    stateDescription = if (selected) "Sélectionné" else "Non sélectionné"
                                }
                                .testTag("dashboard_spectrum_mode_${mode.name.lowercase(Locale.ROOT)}")
                        )
                    }
                }

                if (latestAnalysis != null) {
                    Text(
                        text = "LUFS ${"%.1f".format(Locale.US, latestAnalysis.lufsIntegrated)} · TP ${"%.1f".format(Locale.US, latestAnalysis.truePeakDbtp)}",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (latestAnalysis.truePeakDbtp > -0.3) hotColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            // Interactive Spectrum Canvas with Animated Bars / Filled Curve + Peak-Hold Caps + Touch Beam
            val spectrumSemanticDesc = remember(signalSource, inspectedBand) {
                buildString {
                    append("Visualiseur de spectre audio interactif sur 10 octaves, état : ${signalSource.badgeLabel}.")
                    if (inspectedBand != null) {
                        append(" Bande sélectionnée ${inspectedBand.frequencyLabel} à ${formatDb(inspectedBand.levelDb)}.")
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(wellBg)
                    .border(1.dp, gridColor.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Crossfade(
                        targetState = displayMode,
                        animationSpec = tween(durationMillis = if (animateUi) 220 else 0),
                        label = "spectrum_mode_crossfade"
                    ) { mode ->
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(142.dp)
                                .semantics { contentDescription = spectrumSemanticDesc }
                                .pointerInput(signalSource) {
                                    detectTapGestures { offset ->
                                        val count = 10
                                        val stepW = size.width / count.toFloat().coerceAtLeast(1f)
                                        val tappedIdx = (offset.x / stepW).toInt().coerceIn(0, count - 1)
                                        val newIdx = if (selectedBandIndex == tappedIdx) -1 else tappedIdx
                                        if (newIdx != selectedBandIndex) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        selectedBandIndex = newIdx
                                    }
                                }
                                .pointerInput(signalSource) {
                                    detectHorizontalDragGestures { change, _ ->
                                        change.consume()
                                        val count = 10
                                        val stepW = size.width / count.toFloat().coerceAtLeast(1f)
                                        val draggedIdx = (change.position.x / stepW).toInt().coerceIn(0, count - 1)
                                        if (draggedIdx != selectedBandIndex) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedBandIndex = draggedIdx
                                        }
                                    }
                                }
                                .testTag("dashboard_spectrum_canvas")
                        ) {
                            val bandCount = 10
                            val stepW = size.width / bandCount.toFloat()

                            // Horizontal dB reference lines (-12, -30, -48, -66 dB)
                            for (step in 0..4) {
                                val y = size.height * (step / 4f)
                                drawLine(
                                    color = gridColor.copy(alpha = if (step == 1) 0.7f else 0.4f),
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = if (step == 1) 1.5f else 1f
                                )
                            }

                            // Selected band vertical inspection beam
                            if (selectedBandIndex in 0 until bandCount) {
                                val beamX = selectedBandIndex * stepW
                                drawRoundRect(
                                    color = primary.copy(alpha = 0.14f),
                                    topLeft = Offset(beamX + 2f, 0f),
                                    size = Size((stepW - 4f).coerceAtLeast(4f), size.height),
                                    cornerRadius = CornerRadius(6f, 6f)
                                )
                            }

                            if (mode == SpectrumDisplayMode.BARS) {
                                val barW = (stepW * 0.62f).coerceAtLeast(6f)
                                for (i in 0 until bandCount) {
                                    val level = animatedLevels[i].coerceIn(0.03f, 1f)
                                    val peak = animatedPeaks[i].coerceIn(level, 1f)
                                    val db = displayedBandsDb.getOrElse(i) { -80.0 }
                                    val isHot = signalSource != SpectrumSignalSource.IDLE && db > -18.0
                                    val isSelected = selectedBandIndex == i
                                    val x = i * stepW + (stepW - barW) / 2f
                                    val barH = level * (size.height * 0.92f)
                                    val barTop = size.height - barH

                                    // Background rail for contrast clarity
                                    drawRoundRect(
                                        color = gridColor.copy(alpha = 0.22f),
                                        topLeft = Offset(x, size.height * 0.08f),
                                        size = Size(barW, size.height * 0.92f),
                                        cornerRadius = CornerRadius(5f, 5f)
                                    )

                                    val topColor = when {
                                        signalSource == SpectrumSignalSource.IDLE -> primary.copy(alpha = 0.28f)
                                        isSelected -> secondary
                                        isHot -> hotColor
                                        else -> primary
                                    }
                                    val bottomColor = when {
                                        signalSource == SpectrumSignalSource.IDLE -> primary.copy(alpha = 0.08f)
                                        isSelected -> secondary.copy(alpha = 0.35f)
                                        isHot -> primary.copy(alpha = 0.40f)
                                        else -> primary.copy(alpha = 0.22f)
                                    }

                                    drawRoundRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(topColor, bottomColor),
                                            startY = barTop,
                                            endY = size.height
                                        ),
                                        topLeft = Offset(x, barTop),
                                        size = Size(barW, barH),
                                        cornerRadius = CornerRadius(5f, 5f)
                                    )

                                    if (isSelected) {
                                        drawRoundRect(
                                            color = secondary,
                                            topLeft = Offset(x, barTop),
                                            size = Size(barW, barH),
                                            cornerRadius = CornerRadius(5f, 5f),
                                            style = Stroke(width = 2.5f)
                                        )
                                    }

                                    // Animated Peak-Hold cap marker
                                    if (signalSource != SpectrumSignalSource.IDLE) {
                                        val peakY = (size.height - peak * (size.height * 0.92f))
                                            .coerceIn(3f, size.height - 3f)
                                        drawLine(
                                            color = if (isHot) hotColor else tertiary,
                                            start = Offset(x, peakY),
                                            end = Offset(x + barW, peakY),
                                            strokeWidth = 3f,
                                            cap = StrokeCap.Round
                                        )
                                    }
                                }
                            } else {
                                // Smooth Filled Spectrum Curve + Peak Dots
                                val linePath = Path()
                                val fillPath = Path()
                                val points = ArrayList<Offset>(bandCount)
                                for (i in 0 until bandCount) {
                                    val level = animatedLevels[i].coerceIn(0.03f, 1f)
                                    val x = i * stepW + stepW / 2f
                                    val y = size.height - level * (size.height * 0.90f)
                                    points.add(Offset(x, y))
                                }
                                if (points.isNotEmpty()) {
                                    linePath.moveTo(points[0].x, points[0].y)
                                    fillPath.moveTo(points[0].x, size.height)
                                    fillPath.lineTo(points[0].x, points[0].y)
                                    for (i in 1 until points.size) {
                                        val prev = points[i - 1]
                                        val curr = points[i]
                                        val midX = (prev.x + curr.x) / 2f
                                        linePath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                                        fillPath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                                    }
                                    fillPath.lineTo(points.last().x, size.height)
                                    fillPath.close()

                                    drawPath(
                                        path = fillPath,
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                primary.copy(alpha = if (signalSource == SpectrumSignalSource.IDLE) 0.14f else 0.42f),
                                                primary.copy(alpha = 0.03f)
                                            ),
                                            startY = 0f,
                                            endY = size.height
                                        )
                                    )
                                    drawPath(
                                        path = linePath,
                                        color = if (signalSource == SpectrumSignalSource.IDLE) primary.copy(alpha = 0.45f) else primary,
                                        style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )

                                    points.forEachIndexed { idx, pt ->
                                        val isSelected = selectedBandIndex == idx
                                        val db = displayedBandsDb.getOrElse(idx) { -80.0 }
                                        val isHot = signalSource != SpectrumSignalSource.IDLE && db > -18.0
                                        val dotColor = when {
                                            isSelected -> secondary
                                            isHot -> hotColor
                                            else -> primary
                                        }
                                        if (isSelected) {
                                            drawCircle(
                                                color = secondary.copy(alpha = 0.25f),
                                                radius = 12f,
                                                center = pt
                                            )
                                        }
                                        drawCircle(
                                            color = dotColor,
                                            radius = if (isSelected) 6f else 4f,
                                            center = pt
                                        )
                                    }
                                }
                            }

                            // Playback progress sweep marker synced cleanly with AudioPlayer
                            if (playheadFraction != null) {
                                val px = size.width * playheadFraction
                                drawLine(
                                    color = secondary.copy(alpha = 0.85f),
                                    start = Offset(px, 0f),
                                    end = Offset(px, size.height),
                                    strokeWidth = 2.5f
                                )
                                drawCircle(
                                    color = secondary,
                                    radius = 5f,
                                    center = Offset(px, 6f)
                                )
                            }
                        }
                    }

                    // Octave Frequency Axis (31 Hz .. 16 kHz)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        FftProcessor.OCTAVE_LABELS.forEachIndexed { idx, freq ->
                            val isSelected = selectedBandIndex == idx
                            Text(
                                text = freq,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }

            // Visual & Diagnostic Feedback Strip
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (inspectedBand?.isHot == true) {
                    hotColor.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (inspectedBand != null) primary.copy(alpha = 0.35f) else Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dashboard_spectrum_feedback_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.TouchApp,
                        contentDescription = null,
                        tint = if (inspectedBand?.isHot == true) hotColor else primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = feedbackMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Context-Aware Primary Action Row (>= 48.dp targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (activeTrack != null && onAnalyzeTrack != null) {
                    Button(
                        onClick = { onAnalyzeTrack(activeTrack) },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("dashboard_spectrum_analyze_btn")
                    ) {
                        Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (analysisMatchesActive) "Ré-analyser" else "Analyser FFT",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Button(
                        onClick = onOpenLibrary,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("dashboard_spectrum_library_btn")
                    ) {
                        Icon(Icons.Default.LibraryMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Choisir piste", maxLines = 1)
                    }
                }

                FilledTonalButton(
                    onClick = { onOpenModule(ModuleType.VISUALIZER_STUDIO) },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("dashboard_spectrum_studio24_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Studio 24", maxLines = 1)
                }

                AnimatedVisibility(visible = signalSource != SpectrumSignalSource.IDLE) {
                    val quickTarget = if (inspectedBand?.isHot == true && inspectedBand.index <= 2) {
                        ModuleType.CLEANING
                    } else {
                        ModuleType.MASTER
                    }
                    OutlinedButton(
                        onClick = { onOpenModule(quickTarget) },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dashboard_spectrum_action_shortcut")
                    ) {
                        Text(
                            text = if (quickTarget == ModuleType.CLEANING) "Nettoyer" else "Master",
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
