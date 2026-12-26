package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.analysis.ComplianceVerdict
import com.example.core.analysis.ForensicAudioReport
import com.example.core.analysis.PlatformCategory
import com.example.core.analysis.PlatformComplianceEngine
import com.example.core.analysis.PlatformComplianceEvaluation
import com.example.core.analysis.TargetProvenance
import com.example.core.models.AnalysisResult
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.Locale

/**
 * Interactive multi-platform loudness compliance & provenance matrix
 * distinguishing official standards from widely measured streaming targets.
 */
@Composable
fun PlatformComparisonPanel(
    analysis: AnalysisResult,
    onApplyPlatformTarget: (label: String, targetLufs: Float, ceilingDbtp: Float) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "CENTRE PLATEFORMES & NORMES",
    compareWith: AnalysisResult? = null
) {
    var selectedCategory by remember { mutableStateOf<PlatformCategory?>(null) }
    var expandedId by remember { mutableStateOf<String?>(null) }

    val evaluations = remember(analysis, selectedCategory) {
        PlatformComplianceEngine.evaluateTrack(analysis, selectedCategory)
    }
    val compareMap = remember(compareWith, selectedCategory) {
        compareWith?.let { b ->
            PlatformComplianceEngine.evaluateTrack(b, selectedCategory).associateBy { it.spec.id }
        } ?: emptyMap()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .testTag("platform_comparison_panel"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (compareWith != null) "Comparaison A vs B sur Streaming & Broadcast" else "Normes officielles vs cibles streaming mesurées",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Default.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("Toutes (${PlatformComplianceEngine.allSpecs.size})", maxLines = 1) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("platform_filter_all")
                )
                PlatformCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label, maxLines = 1) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("platform_filter_${cat.name.lowercase()}")
                    )
                }
            }

            evaluations.forEach { eval ->
                val compareB = compareMap[eval.spec.id]
                val isExpanded = expandedId == eval.spec.id
                PlatformComplianceRow(
                    eval = eval,
                    compareEvalB = compareB,
                    expanded = isExpanded,
                    onToggleExpand = {
                        expandedId = if (isExpanded) null else eval.spec.id
                    },
                    onApplyTarget = {
                        onApplyPlatformTarget(
                            eval.spec.name,
                            eval.spec.targetLufs.toFloat(),
                            eval.spec.ceilingDbtp.toFloat()
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun PlatformComplianceRow(
    eval: PlatformComplianceEvaluation,
    compareEvalB: PlatformComplianceEvaluation?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onApplyTarget: () -> Unit
) {
    val badgeColor = when (eval.verdict) {
        ComplianceVerdict.CONFORME -> NominalGreen
        ComplianceVerdict.ATTENUATION -> PeakAmber
        ComplianceVerdict.UNDER_TARGET -> MaterialTheme.colorScheme.primary
        ComplianceVerdict.PEAK_EXCEEDED -> MaterialTheme.colorScheme.error
    }

    Surface(
        onClick = onToggleExpand,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("platform_row_${eval.spec.id}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = eval.spec.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val provTag = if (eval.spec.provenance == TargetProvenance.OFFICIAL_STANDARD) {
                            "Officiel"
                        } else {
                            "Mesuré"
                        }
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = provTag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "Cible %.1f LUFS · max %.1f dBTP",
                            eval.spec.targetLufs,
                            eval.spec.ceilingDbtp
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeColor.copy(alpha = 0.14f))
                            .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        val txt = if (eval.verdict == ComplianceVerdict.PEAK_EXCEEDED) {
                            "TP HAUT"
                        } else {
                            String.format(Locale.US, "%+.1f LU", eval.deltaFromTargetLu)
                        }
                        Text(txt, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.SemiBold)
                    }
                    if (compareEvalB != null) {
                        Text(
                            text = String.format(Locale.US, "B: %+.1f LU", compareEvalB.deltaFromTargetLu),
                            style = MaterialTheme.typography.labelSmall,
                            color = NominalGreen
                        )
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = eval.explanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${eval.spec.provenance.label} · ${eval.spec.notes}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (compareEvalB != null) {
                        Text(
                            text = "Version B : ${compareEvalB.verdict.label} — ${compareEvalB.explanation}",
                            style = MaterialTheme.typography.bodySmall,
                            color = NominalGreen
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        FilledTonalButton(
                            onClick = onApplyTarget,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("apply_platform_${eval.spec.id}")
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Appliquer cible au Mastering", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Displays extended acoustic diagnostics (Crest, ISP, stereo health, LRA,
 * plus optional Forensic noise floor / 50-60 Hz hum / clicks) and Léa's explicit DSP math.
 */
@Composable
fun AdvancedAnalysisAndMathCard(
    analysis: AnalysisResult,
    forensic: ForensicAudioReport? = null,
    onRunForensic: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showMath by remember { mutableStateOf(true) }
    val diag = remember(analysis, forensic) {
        PlatformComplianceEngine.buildAdvancedDiagnostics(analysis, forensic)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .testTag("advanced_analysis_math_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ANALYSES AVANCÉES & FORMULES LÉA",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${diag.dynamicProfile} · ${diag.stereoHealth}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { showMath = !showMath },
                    modifier = Modifier.testTag("toggle_lea_math_button")
                ) {
                    Icon(
                        imageVector = if (showMath) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showMath) "Masquer les calculs" else "Afficher les calculs"
                    )
                }
            }

            diag.forensicHighlights.forEach { line ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (forensic == null && onRunForensic != null) {
                OutlinedButton(
                    onClick = onRunForensic,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("run_forensic_scan_button")
                ) {
                    Icon(Icons.Default.Biotech, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan Forensique (bruit, 50/60 Hz, clics)", maxLines = 1)
                }
            }

            AnimatedVisibility(visible = showMath) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Text(
                        text = "Calculs transparents (hors ligne) :",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    diag.mathBreakdown.forEach { metric ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = metric.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = metric.value,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (metric.isWarning) PeakAmber else NominalGreen
                                    )
                                }
                                Text(
                                    text = metric.formula,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = metric.impact,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
