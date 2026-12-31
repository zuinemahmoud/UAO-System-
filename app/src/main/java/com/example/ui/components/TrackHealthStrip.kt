package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.intelligence.TrackHealthBadgeEngine
import com.example.core.intelligence.TrackHealthLevel
import com.example.core.models.AudioTrackItem
import com.example.ui.theme.LocalUaoTokens
import com.example.ui.theme.PeakAmber

@Composable
private fun healthColorFor(level: TrackHealthLevel): Color {
    val tokens = LocalUaoTokens.current
    return when (level) {
        TrackHealthLevel.OPTIMAL -> tokens.success
        TrackHealthLevel.CAUTION -> PeakAmber
        TrackHealthLevel.CRITICAL -> MaterialTheme.colorScheme.error
        TrackHealthLevel.UNANALYZED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

/**
 * Minimalist, color-coded Track Health & Global Platform Compatibility strip for Library cards.
 * Tap to smoothly expand the 6-platform checklist and actionable next step.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackHealthStrip(
    track: AudioTrackItem,
    onAnalyze: (() -> Unit)? = null,
    onMaster: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val summary = remember(
        track.id,
        track.lastLufs,
        track.lastTruePeakDb,
        track.lastClippingCount,
        track.sampleRate
    ) {
        TrackHealthBadgeEngine.evaluate(track)
    }
    var expanded by remember(track.id) { mutableStateOf(false) }
    val tint = healthColorFor(summary.level)
    val icon = when (summary.level) {
        TrackHealthLevel.OPTIMAL -> Icons.Default.CheckCircle
        TrackHealthLevel.CAUTION -> Icons.Default.WarningAmber
        TrackHealthLevel.CRITICAL -> Icons.Default.ErrorOutline
        TrackHealthLevel.UNANALYZED -> Icons.Default.HourglassEmpty
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = tint.copy(alpha = 0.08f),
        border = BorderStroke(0.75.dp, tint.copy(alpha = 0.30f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded }
            .testTag("track_health_strip_${track.id}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = summary.level.label,
                    tint = tint,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = summary.headline,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                // Compact colored platform readiness dots (Spotify, Apple, YT, SC, Club, Radio)
                if (summary.level != TrackHealthLevel.UNANALYZED) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        summary.platforms.forEach { p ->
                            val dotColor = healthColorFor(p.status)
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Réduire compatibilité" else "Voir compatibilité plateformes",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        summary.platforms.forEach { plat ->
                            val pTint = healthColorFor(plat.status)
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = pTint.copy(alpha = 0.14f),
                                border = BorderStroke(0.6.dp, pTint.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(pTint)
                                    )
                                    Text(
                                        text = plat.shortLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = pTint
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = summary.actionHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val quickActionLabel = when (summary.level) {
                        TrackHealthLevel.UNANALYZED -> if (onAnalyze != null) "Analyser maintenant" else null
                        TrackHealthLevel.CAUTION, TrackHealthLevel.CRITICAL -> if (onMaster != null) "Corriger via Master" else null
                        TrackHealthLevel.OPTIMAL -> null
                    }
                    if (quickActionLabel != null) {
                        Text(
                            text = "→ $quickActionLabel",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clickable {
                                    if (summary.level == TrackHealthLevel.UNANALYZED) onAnalyze?.invoke()
                                    else onMaster?.invoke()
                                }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
