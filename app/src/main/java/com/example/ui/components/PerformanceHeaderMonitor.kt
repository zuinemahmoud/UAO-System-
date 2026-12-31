package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.live.LiveAudioPlayer
import com.example.core.runtime.PerfHealthLevel
import com.example.core.runtime.PerformanceLoadMonitor
import com.example.core.runtime.PerformanceLoadSnapshot
import com.example.core.runtime.formatMbAsGb
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Compact, real-time CPU / Audio Buffer / 4 GB RAM load monitor embedded in the app header.
 * Zero permissions, zero simulated metrics, lifecycle-aware (pauses in background),
 * and expands in one tap to show full latency, underrun, and memory diagnostics.
 */
@Composable
fun PerformanceHeaderMonitor(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val animationsEnabled = LocalAnimatedIconsEnabled.current
    val snap by PerformanceLoadMonitor.snapshot.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    var isResumed by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isResumed = when (event) {
                Lifecycle.Event.ON_RESUME, Lifecycle.Event.ON_START -> true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> false
                else -> isResumed
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Immediate fresh sample when user expands details panel
    LaunchedEffect(expanded) {
        if (expanded) {
            withContext(Dispatchers.IO) {
                PerformanceLoadMonitor.sampleOnce(context, LiveAudioPlayer.status.value, forceRefresh = true)
            }
        }
    }

    // Throttled background sampler (1 s active, 2.5 s eco/reduced motion)
    LaunchedEffect(isResumed, animationsEnabled) {
        if (!isResumed) return@LaunchedEffect
        val intervalMs = if (animationsEnabled) 1_000L else 2_500L
        while (true) {
            withContext(Dispatchers.IO) {
                PerformanceLoadMonitor.sampleOnce(context, LiveAudioPlayer.status.value)
            }
            delay(intervalMs)
        }
    }

    val statusColor by animateColorAsState(
        targetValue = when (snap.healthLevel) {
            PerfHealthLevel.NOMINAL -> NominalGreen
            PerfHealthLevel.ELEVATED -> PeakAmber
            PerfHealthLevel.CRITICAL -> MaterialTheme.colorScheme.error
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "perf_status_color"
    )

    val cpuColor = loadColorForPct(snap.cpuLoadPct, warnAt = 60f, critAt = 85f)
    val bufColor = if (!snap.isAudioStreaming && snap.underrunCount == 0) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        loadColorForPct(snap.audioBufferLoadPct, warnAt = 60f, critAt = 85f).let {
            if (snap.underrunCount > 0 && it == NominalGreen) PeakAmber else it
        }
    }
    val ramColor = if (snap.isLowMemory) {
        MaterialTheme.colorScheme.error
    } else {
        loadColorForPct(snap.ramUsedPct, warnAt = 75f, critAt = 88f)
    }

    val summaryA11y = remember(snap) {
        val bufText = if (snap.isAudioStreaming) "${snap.audioBufferLoadPct.toInt()} pour cent" else "en veille"
        "Moniteur performances : processeur ${snap.cpuLoadPct.toInt()} pour cent, " +
            "tampon audio $bufText, mémoire ${formatMbAsGb(snap.ramUsedMb)} sur ${formatMbAsGb(snap.ramTotalMb)} gigaoctets, " +
            "état ${snap.healthLevel.label}"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("perf_header_monitor")
    ) {
        // Slim 48.dp touch-target live telemetry bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { expanded = !expanded }
                .semantics {
                    contentDescription = summaryA11y
                    stateDescription = if (expanded) "Détails ouverts" else "Détails réduits"
                }
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("perf_header_monitor_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (animationsEnabled) {
                AnimatedPulseDot(
                    color = statusColor,
                    size = 7.dp,
                    active = snap.isAudioStreaming || snap.healthLevel != PerfHealthLevel.NOMINAL
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
            }

            CompactLoadPill(
                label = "CPU",
                valueText = "${snap.cpuLoadPct.toInt()} %",
                fraction = (snap.cpuLoadPct / 100f).coerceIn(0f, 1f),
                accent = cpuColor,
                animate = animationsEnabled,
                modifier = Modifier.weight(1f)
            )

            CompactLoadPill(
                label = "BUF",
                valueText = if (snap.isAudioStreaming) {
                    "${snap.audioBufferLoadPct.coerceAtMost(150f).toInt()} %"
                } else {
                    "Veille"
                },
                fraction = if (snap.isAudioStreaming) {
                    (snap.audioBufferLoadPct / 100f).coerceIn(0f, 1f)
                } else {
                    0f
                },
                accent = bufColor,
                animate = animationsEnabled,
                showAlertDot = snap.underrunCount > 0 || snap.writeErrors > 0,
                modifier = Modifier.weight(1.05f)
            )

            CompactLoadPill(
                label = "RAM",
                valueText = "${formatMbAsGb(snap.ramUsedMb)}/${formatMbAsGb(snap.ramTotalMb)}",
                fraction = (snap.ramUsedPct / 100f).coerceIn(0f, 1f),
                accent = ramColor,
                animate = animationsEnabled,
                modifier = Modifier.weight(1.15f)
            )

            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Masquer les détails performances" else "Afficher les détails performances",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }

        // Expandable diagnostic drawer for 4 GB RAM tuning
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            PerformanceMonitorDetailsPanel(
                snap = snap,
                statusColor = statusColor,
                cpuColor = cpuColor,
                bufColor = bufColor,
                ramColor = ramColor
            )
        }
    }
}

@Composable
private fun CompactLoadPill(
    label: String,
    valueText: String,
    fraction: Float,
    accent: Color,
    animate: Boolean,
    showAlertDot: Boolean = false,
    modifier: Modifier = Modifier
) {
    val barFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = if (animate) Spring.StiffnessLow else Spring.StiffnessHigh),
        label = "bar_$label"
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(
                width = 0.75.dp,
                color = accent.copy(alpha = 0.28f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                if (showAlertDot) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(PeakAmber)
                    )
                }
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(barFraction)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
        }
    }
}

@Composable
private fun PerformanceMonitorDetailsPanel(
    snap: PerformanceLoadSnapshot,
    statusColor: Color,
    cpuColor: Color,
    bufColor: Color,
    ramColor: Color
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("perf_header_monitor_details"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "MONITEUR TEMPS RÉEL · ${if (snap.is4GbClassDevice) "PROFIL 4 GO RAM" else "APPAREIL ${formatMbAsGb(snap.ramTotalMb)} GO"}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Surface(
                color = statusColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.border(0.75.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            ) {
                Text(
                    text = snap.healthLevel.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PerfDetailCard(
                icon = Icons.Default.Speed,
                title = "Processeur",
                primary = "${snap.cpuLoadPct.toInt()} %",
                detail = "${snap.cpuCores} cœurs · processus",
                accent = cpuColor,
                modifier = Modifier.weight(1f)
            )
            PerfDetailCard(
                icon = Icons.Default.GraphicEq,
                title = "Tampon audio",
                primary = if (snap.isAudioStreaming) {
                    "${snap.audioBufferLoadPct.toInt()} %"
                } else {
                    "En veille"
                },
                detail = if (snap.isAudioStreaming) {
                    String.format(
                        Locale.FRANCE,
                        "%d fr · %.1f ms · %d u.",
                        snap.audioBufferFrames,
                        snap.estimatedLatencyMs,
                        snap.underrunCount
                    )
                } else {
                    "${snap.sampleRate / 1000} kHz · ${snap.underrunCount} coup."
                },
                accent = bufColor,
                modifier = Modifier.weight(1.25f)
            )
            PerfDetailCard(
                icon = Icons.Default.Memory,
                title = "Mémoire",
                primary = "${formatMbAsGb(snap.ramUsedMb)}/${formatMbAsGb(snap.ramTotalMb)} Go",
                detail = "Libre ${snap.ramAvailMb} Mo · Heap ${snap.heapUsedMb}/${snap.heapMaxMb} Mo",
                accent = ramColor,
                modifier = Modifier.weight(1.25f)
            )
        }

        if (snap.isAudioStreaming) {
            Text(
                text = String.format(
                    Locale.FRANCE,
                    "Moteur : %s · Temps DSP/bloc : %.2f ms · Erreurs d'écriture : %d",
                    snap.streamingMode,
                    snap.dspBlockTimeMs,
                    snap.writeErrors
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (snap.healthLevel != PerfHealthLevel.NOMINAL) {
            Surface(
                color = statusColor.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.75.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            snap.isLowMemory -> "Mémoire OS très faible : libérez des apps ou activez le Mode Éco dans Options."
                            snap.underrunCount > 0 -> "Micro-coupures tampon détectées (${snap.underrunCount}) : réduisez la charge DSP."
                            snap.cpuLoadPct >= 85f || snap.audioBufferLoadPct >= 85f -> "Charge CPU/DSP élevée : fermez les traitements parallèles pour éviter tout craquement."
                            else -> "Pression modérée sur appareil 4 Go — surveillez la marge RAM pendant l'export ou le mastering."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun PerfDetailCard(
    icon: ImageVector,
    title: String,
    primary: String,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(10.dp)),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = primary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun loadColorForPct(pct: Float, warnAt: Float, critAt: Float): Color = when {
    pct >= critAt -> MaterialTheme.colorScheme.error
    pct >= warnAt -> PeakAmber
    else -> NominalGreen
}
