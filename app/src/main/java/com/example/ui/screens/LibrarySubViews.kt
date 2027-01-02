package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.library.TrackEditBadge
import com.example.core.library.TrackEditionInfo
import com.example.core.metadata.TrackArtworkImage
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.data.db.PlaylistEntity
import com.example.ui.components.TrackHealthStrip
import com.example.ui.components.formatBytes
import com.example.ui.components.formatDuration
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import java.util.Locale
import kotlin.math.abs

private fun trackArtworkColors(track: AudioTrackItem): Pair<Color, Color> {
    val palettes = listOf(
        Color(0xFF1E3A8A) to Color(0xFF0EA5E9),
        Color(0xFF4C1D95) to Color(0xFFEC4899),
        Color(0xFF064E3B) to Color(0xFF10B981),
        Color(0xFF7C2D12) to Color(0xFFF59E0B),
        Color(0xFF831843) to Color(0xFFF43F5E),
        Color(0xFF0F172A) to Color(0xFF38BDF8),
        Color(0xFF312E81) to Color(0xFF8B5CF6),
        Color(0xFF134E4A) to Color(0xFF14B8A6)
    )
    val seed = (track.album.ifBlank { track.artist.ifBlank { track.displayName } }).hashCode()
    return palettes[abs(seed) % palettes.size]
}

private fun badgeIcon(badge: TrackEditBadge): ImageVector = when (badge) {
    TrackEditBadge.CLEANED -> Icons.Default.CleaningServices
    TrackEditBadge.MASTERED -> Icons.Default.Tune
    TrackEditBadge.MFTH -> Icons.Default.Verified
    TrackEditBadge.ENHANCED -> Icons.Default.AutoFixHigh
    TrackEditBadge.TAGGED -> Icons.AutoMirrored.Filled.Label
    TrackEditBadge.WATERMARKED -> Icons.Default.VerifiedUser
    TrackEditBadge.EXPORTED -> Icons.Default.FileDownload
}

@Composable
private fun badgeTint(badge: TrackEditBadge): Color = when (badge) {
    TrackEditBadge.MFTH, TrackEditBadge.WATERMARKED -> NominalGreen
    TrackEditBadge.MASTERED, TrackEditBadge.ENHANCED -> MaterialTheme.colorScheme.primary
    TrackEditBadge.CLEANED -> MaterialTheme.colorScheme.tertiary
    TrackEditBadge.TAGGED -> MaterialTheme.colorScheme.secondary
    TrackEditBadge.EXPORTED -> PeakAmber
}

@Composable
private fun OriginStatusBadgePill(isOutput: Boolean) {
    val bg = if (isOutput) MaterialTheme.colorScheme.primaryContainer else NominalGreen.copy(alpha = 0.16f)
    val fg = if (isOutput) MaterialTheme.colorScheme.onPrimaryContainer else NominalGreen
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = if (isOutput) Icons.Default.AutoAwesome else Icons.Default.Shield,
                contentDescription = if (isOutput) "Output édité" else "Fichier original",
                tint = fg,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = if (isOutput) "OUTPUT" else "ORIGINAL",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = fg
            )
        }
    }
}

@Composable
private fun ProcessingBadgePill(badge: TrackEditBadge) {
    val tint = badgeTint(badge)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.15f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = badgeIcon(badge),
                contentDescription = badge.fullLabel,
                tint = tint,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = badge.shortLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = tint
            )
        }
    }
}

@Composable
fun GroupHeaderCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (secondaryActionLabel != null && onSecondaryAction != null) {
                TextButton(onClick = onSecondaryAction) {
                    Text(secondaryActionLabel, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (primaryActionLabel != null && onPrimaryAction != null) {
                FilledTonalButton(
                    onClick = onPrimaryAction,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(primaryActionLabel, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/**
 * Rich Details View Card: cover badge, Original vs Output + Clean/Master/MFTH/Enhance/Tags/Watermark/Export icons,
 * full pre-existing/inherited tags, LUFS / True Peak / Clipping metrics, lineage & direct studio shortcuts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackDetailsStudioCard(
    track: AudioTrackItem,
    isSelected: Boolean,
    isMultiSelected: Boolean,
    showTelemetryBadges: Boolean,
    onClick: () -> Unit,
    onToggleMulti: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    onAnalyze: () -> Unit,
    onMaster: () -> Unit,
    onQuickActions: () -> Unit,
    onDelete: () -> Unit,
    editionInfo: TrackEditionInfo? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onOpenModule: ((ModuleType) -> Unit)? = null
) {
    var queueMenuExpanded by remember { mutableStateOf(false) }
    val isOutput = editionInfo?.isOutput ?: track.isProcessed
    val artistText = editionInfo?.effectiveArtist?.ifBlank { "Artiste inconnu" } ?: track.artist.ifBlank { "Artiste inconnu" }
    val albumText = editionInfo?.effectiveAlbum?.takeIf { it.isNotBlank() } ?: track.album.takeIf { it.isNotBlank() }
    val genreText = editionInfo?.effectiveGenre?.takeIf { it.isNotBlank() } ?: track.genre.takeIf { it.isNotBlank() }
    val badges = editionInfo?.badges ?: emptySet()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("track_details_card_${track.id}"),
        shape = RoundedCornerShape(16.dp),
        border = when {
            isSelected || isMultiSelected -> BorderStroke(1.6.dp, MaterialTheme.colorScheme.primary)
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TrackArtworkImage(
                    track = track,
                    contentDescription = if (isOutput) "Output édité" else "Audio original",
                    shape = RoundedCornerShape(12.dp),
                    iconSize = 26.dp,
                    targetSizePx = 128,
                    modifier = Modifier.size(54.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = track.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        OriginStatusBadgePill(isOutput = isOutput)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Label,
                            contentDescription = "Tags",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = buildString {
                                append(listOfNotNull(artistText, albumText, genreText).joinToString(" · "))
                                if (editionInfo?.inheritedTagsFromParent == true) append(" (tags source)")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val bits = if (track.bitDepth > 0) "${track.bitDepth}b" else "Lossy"
                    val sr = "%.1f".format(Locale.US, track.sampleRate / 1000.0)
                    val ch = if (track.channels == 1) "Mono" else "${track.channels.coerceAtLeast(2)}ch"
                    Text(
                        text = "${track.format.uppercase(Locale.ROOT)} · $sr kHz · $bits · $ch · ${formatDuration(track.durationMs)} · ${formatBytes(track.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onPlay, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.PlayCircleFilled,
                        contentDescription = "Lire ${track.displayName}",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }

            // Processing status icons & Telemetry metrics badges (LUFS, dBTP, Clipping, Clean/Master/MFTH/Enhance/Tags/Mark)
            if (showTelemetryBadges || badges.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    badges.forEach { badge ->
                        ProcessingBadgePill(badge = badge)
                    }
                    if (track.lastLufs != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
                        ) {
                            Text(
                                text = "${"%.1f".format(Locale.US, track.lastLufs)} LUFS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (track.lastTruePeakDb != null) {
                        val tpColor = if (track.lastTruePeakDb > -0.3) PeakAmber else NominalGreen
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = tpColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "${"%.1f".format(Locale.US, track.lastTruePeakDb)} dBTP",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = tpColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (track.lastClippingCount != null) {
                        val clipColor = if (track.lastClippingCount > 0L) PeakAmber else MaterialTheme.colorScheme.onSurfaceVariant
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (track.lastClippingCount > 0L) PeakAmber.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "${track.lastClippingCount} clip",
                                style = MaterialTheme.typography.labelSmall,
                                color = clipColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (track.playCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "▶ ${track.playCount}x",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = "#${track.sha256.take(8)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            // Lineage & latest edition info when available
            val parentName = editionInfo?.parentTrackName
            val lastEdit = editionInfo?.lastEditSummary
            if (!parentName.isNullOrBlank() || !lastEdit.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (!parentName.isNullOrBlank()) {
                            Text(
                                text = "Source originale : $parentName",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!lastEdit.isNullOrBlank()) {
                            Text(
                                text = "Édition : $lastEdit",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Minimalist Track Health & 6-Platform Compatibility Strip
            TrackHealthStrip(
                track = track,
                onAnalyze = onAnalyze,
                onMaster = onMaster
            )

            // Studio Quick Actions Row (compact visual density, >=48dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleMulti, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (isMultiSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                        contentDescription = "Sélectionner",
                        tint = if (isMultiSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                OutlinedButton(
                    onClick = onAnalyze,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)
                ) {
                    Text("Analyser", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onMaster,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)
                ) {
                    Text("Master", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                if (onExport != null) {
                    FilledTonalButton(
                        onClick = onExport,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("track_export_btn_${track.id}"),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text("Exporter", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
                IconButton(onClick = onQuickActions, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = "Quick Actions",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favori",
                        tint = if (track.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
                if (onPlayNext != null || onAddToQueue != null || onOpenModule != null) {
                    Box {
                        IconButton(
                            onClick = { queueMenuExpanded = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.floating_quick_actions),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = queueMenuExpanded,
                            onDismissRequest = { queueMenuExpanded = false }
                        ) {
                            if (onPlayNext != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_queue_play_next)) },
                                    leadingIcon = { Icon(Icons.Default.QueuePlayNext, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onPlayNext() }
                                )
                            }
                            if (onAddToQueue != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_queue_add)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onAddToQueue() }
                                )
                            }
                            if (onOpenModule != null) {
                                if (onPlayNext != null || onAddToQueue != null) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                }
                                DropdownMenuItem(
                                    text = { Text("Écouter en LIVE (Monitoring & FX)") },
                                    leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                                    onClick = { queueMenuExpanded = false; onOpenModule(ModuleType.LIVE_CONSOLE) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Nettoyer & Restaurer (Module 02)") },
                                    leadingIcon = { Icon(Icons.Default.CleaningServices, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onOpenModule(ModuleType.CLEANING) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Éditeur Audio (Module 13)") },
                                    leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onOpenModule(ModuleType.AUDIO_EDITOR) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Comparer A/B (Module 05)") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onOpenModule(ModuleType.COMPARE) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Visualiseur Studio (Module 24)") },
                                    leadingIcon = { Icon(Icons.Default.Insights, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onOpenModule(ModuleType.VISUALIZER_STUDIO) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Métadonnées & Tags (Module 06)") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null) },
                                    onClick = { queueMenuExpanded = false; onOpenModule(ModuleType.METADATA) }
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Supprimer",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

/**
 * Visual Cover Art Tile for Library Cover mode.
 */
@Composable
fun TrackCoverGridTile(
    track: AudioTrackItem,
    isSelected: Boolean,
    isMultiSelected: Boolean,
    onClick: () -> Unit,
    onToggleMulti: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    onAnalyze: () -> Unit,
    onMaster: () -> Unit,
    modifier: Modifier = Modifier,
    editionInfo: TrackEditionInfo? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onOpenModule: ((ModuleType) -> Unit)? = null
) {
    var tileMenuExpanded by remember { mutableStateOf(false) }
    val isOutput = editionInfo?.isOutput ?: track.isProcessed
    val badges = editionInfo?.badges ?: emptySet()
    val effectiveArtist = editionInfo?.effectiveArtist?.ifBlank { null } ?: track.artist.ifBlank { null }
    val effectiveAlbum = editionInfo?.effectiveAlbum?.ifBlank { null } ?: track.album.ifBlank { null }

    Card(
        modifier = modifier
            .clickable(onClick = onClick)
            .testTag("track_cover_tile_${track.id}"),
        shape = RoundedCornerShape(16.dp),
        border = when {
            isSelected || isMultiSelected -> BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surface
        )
    ) {
        Column {
            // Square cover artwork zone with real Coil-cached cover + scrim for WCAG-safe badges
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) {
                TrackArtworkImage(
                    track = track,
                    contentDescription = track.displayName,
                    shape = RoundedCornerShape(0.dp),
                    iconSize = 36.dp,
                    targetSizePx = 384,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
                ) {

                // Original/Output + format pill top-start
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isOutput) Icons.Default.AutoAwesome else Icons.Default.Shield,
                            contentDescription = if (isOutput) "Output" else "Original",
                            tint = if (isOutput) Color(0xFF7DD3FC) else Color(0xFF6EE7B7),
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "${if (isOutput) "OUT" else "ORIG"} · ${track.format.uppercase(Locale.ROOT)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Text(
                        text = formatDuration(track.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Compact processing icons strip bottom-center
                if (badges.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.Black.copy(alpha = 0.62f),
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            badges.take(4).forEach { badge ->
                                Icon(
                                    imageVector = badgeIcon(badge),
                                    contentDescription = badge.fullLabel,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                // Favorite button bottom-start & Play button bottom-end (both 48.dp touch targets)
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(48.dp).align(Alignment.BottomStart)
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favori",
                        tint = Color.White
                    )
                }
                FilledIconButton(
                    onClick = onPlay,
                    modifier = Modifier.size(48.dp).align(Alignment.BottomEnd)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Lire ${track.displayName}")
                }
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = track.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(effectiveArtist, effectiveAlbum).joinToString(" · ").ifBlank { "Artiste inconnu" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val metricLabel = buildString {
                        if (track.lastLufs != null) {
                            append("${"%.1f".format(Locale.US, track.lastLufs)} LUFS")
                            if (track.lastTruePeakDb != null) {
                                append(" / ${"%.1f".format(Locale.US, track.lastTruePeakDb)} dB")
                            }
                        } else {
                            append("${track.sampleRate / 1000} kHz")
                        }
                    }
                    Text(
                        text = metricLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row {
                        IconButton(onClick = onToggleMulti, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = if (isMultiSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = "Sélectionner",
                                tint = if (isMultiSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = onAnalyze, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Analytics, contentDescription = "Analyser", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onMaster, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Tune, contentDescription = "Master", modifier = Modifier.size(18.dp))
                        }
                        if (onPlayNext != null || onAddToQueue != null || onOpenModule != null) {
                            Box {
                                IconButton(
                                    onClick = { tileMenuExpanded = true },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = stringResource(R.string.floating_quick_actions),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = tileMenuExpanded,
                                    onDismissRequest = { tileMenuExpanded = false }
                                ) {
                                    if (onPlayNext != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.player_queue_play_next)) },
                                            leadingIcon = { Icon(Icons.Default.QueuePlayNext, contentDescription = null) },
                                            onClick = { tileMenuExpanded = false; onPlayNext() }
                                        )
                                    }
                                    if (onAddToQueue != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.player_queue_add)) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                                            onClick = { tileMenuExpanded = false; onAddToQueue() }
                                        )
                                    }
                                    if (onOpenModule != null) {
                                        if (onPlayNext != null || onAddToQueue != null) {
                                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Écouter en LIVE") },
                                            leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                                            onClick = { tileMenuExpanded = false; onOpenModule(ModuleType.LIVE_CONSOLE) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Nettoyer & Restaurer") },
                                            leadingIcon = { Icon(Icons.Default.CleaningServices, contentDescription = null) },
                                            onClick = { tileMenuExpanded = false; onOpenModule(ModuleType.CLEANING) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Éditeur Audio") },
                                            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                                            onClick = { tileMenuExpanded = false; onOpenModule(ModuleType.AUDIO_EDITOR) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Comparer A/B") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null) },
                                            onClick = { tileMenuExpanded = false; onOpenModule(ModuleType.COMPARE) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Visualiseur Studio") },
                                            leadingIcon = { Icon(Icons.Default.Insights, contentDescription = null) },
                                            onClick = { tileMenuExpanded = false; onOpenModule(ModuleType.VISUALIZER_STUDIO) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact high-density List Row for Library List mode with Original/Output icon, processing icons & key metrics.
 */
@Composable
fun TrackCompactListRow(
    index: Int,
    track: AudioTrackItem,
    isSelected: Boolean,
    isMultiSelected: Boolean,
    onClick: () -> Unit,
    onToggleMulti: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    onAnalyze: () -> Unit,
    onMaster: () -> Unit,
    onQuickActions: () -> Unit,
    onDelete: () -> Unit,
    editionInfo: TrackEditionInfo? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onOpenModule: ((ModuleType) -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isOutput = editionInfo?.isOutput ?: track.isProcessed
    val badges = editionInfo?.badges ?: emptySet()
    val artistLabel = editionInfo?.effectiveArtist?.ifBlank { null } ?: track.artist.ifBlank { "Inconnu" }
    val albumLabel = editionInfo?.effectiveAlbum?.takeIf { it.isNotBlank() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("track_list_row_${track.id}"),
        shape = RoundedCornerShape(12.dp),
        border = if (isSelected || isMultiSelected) BorderStroke(1.4.dp, MaterialTheme.colorScheme.primary)
        else BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onToggleMulti, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (isMultiSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = "Sélectionner",
                    tint = if (isMultiSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
            TrackArtworkImage(
                track = track,
                contentDescription = null,
                shape = RoundedCornerShape(8.dp),
                iconSize = 18.dp,
                targetSizePx = 128,
                modifier = Modifier.padding(end = 8.dp).size(40.dp)
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(24.dp)) {
                Text(
                    text = String.format(Locale.US, "%02d", index + 1),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = if (isOutput) Icons.Default.AutoAwesome else Icons.Default.Shield,
                    contentDescription = if (isOutput) "Output" else "Original",
                    tint = if (isOutput) MaterialTheme.colorScheme.primary else NominalGreen,
                    modifier = Modifier.size(13.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = track.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    badges.take(4).forEach { badge ->
                        Icon(
                            imageVector = badgeIcon(badge),
                            contentDescription = badge.fullLabel,
                            tint = badgeTint(badge),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                val lufsText = track.lastLufs?.let { " · ${"%.1f".format(Locale.US, it)} LUFS" } ?: ""
                val tpText = track.lastTruePeakDb?.let { " · ${"%.1f".format(Locale.US, it)} dBTP" } ?: ""
                val tagText = listOfNotNull(artistLabel, albumLabel).joinToString(" · ")
                Text(
                    text = "$tagText · ${track.format.uppercase(Locale.ROOT)} · ${formatDuration(track.durationMs)}$lufsText$tpText",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Favori",
                    tint = if (track.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(onClick = onPlay, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Lire",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Plus d'actions")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    if (onPlayNext != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.player_queue_play_next)) },
                            leadingIcon = { Icon(Icons.Default.QueuePlayNext, contentDescription = null) },
                            onClick = { menuExpanded = false; onPlayNext() }
                        )
                    }
                    if (onAddToQueue != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.player_queue_add)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                            onClick = { menuExpanded = false; onAddToQueue() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Analyser (Module 01)") },
                        leadingIcon = { Icon(Icons.Default.Analytics, contentDescription = null) },
                        onClick = { menuExpanded = false; onAnalyze() }
                    )
                    DropdownMenuItem(
                        text = { Text("Mastering V9 (Module 03)") },
                        leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                        onClick = { menuExpanded = false; onMaster() }
                    )
                    if (onOpenModule != null) {
                        DropdownMenuItem(
                            text = { Text("Écouter en LIVE (Monitoring & FX)") },
                            leadingIcon = { Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                            onClick = { menuExpanded = false; onOpenModule(ModuleType.LIVE_CONSOLE) }
                        )
                        DropdownMenuItem(
                            text = { Text("Nettoyer & Restaurer (Module 02)") },
                            leadingIcon = { Icon(Icons.Default.CleaningServices, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenModule(ModuleType.CLEANING) }
                        )
                        DropdownMenuItem(
                            text = { Text("Éditeur Audio (Module 13)") },
                            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenModule(ModuleType.AUDIO_EDITOR) }
                        )
                        DropdownMenuItem(
                            text = { Text("Comparer A/B (Module 05)") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenModule(ModuleType.COMPARE) }
                        )
                        DropdownMenuItem(
                            text = { Text("Visualiseur Studio (Module 24)") },
                            leadingIcon = { Icon(Icons.Default.Insights, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenModule(ModuleType.VISUALIZER_STUDIO) }
                        )
                    }
                    if (onExport != null) {
                        DropdownMenuItem(
                            text = { Text("Exporter vers un dossier…") },
                            leadingIcon = { Icon(Icons.Default.FileDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                            onClick = { menuExpanded = false; onExport() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Quick Actions") },
                        leadingIcon = { Icon(Icons.Default.Bolt, contentDescription = null) },
                        onClick = { menuExpanded = false; onQuickActions() }
                    )
                    DropdownMenuItem(
                        text = { Text("Détails complets") },
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                        onClick = { menuExpanded = false; onClick() }
                    )
                    DropdownMenuItem(
                        text = { Text("Supprimer") },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
fun TrackGridTile(
    track: AudioTrackItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    TrackCoverGridTile(
        track = track,
        isSelected = isSelected,
        isMultiSelected = false,
        onClick = onClick,
        onToggleMulti = {},
        onToggleFavorite = onToggleFavorite,
        onPlay = onPlay,
        onAnalyze = onClick,
        onMaster = onClick,
        modifier = modifier
    )
}

@Composable
fun TrackLibraryCard(
    track: AudioTrackItem,
    isSelected: Boolean,
    isMultiSelected: Boolean,
    onClick: () -> Unit,
    onToggleMulti: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    onAnalyze: () -> Unit,
    onMaster: () -> Unit,
    onDelete: () -> Unit
) {
    TrackDetailsStudioCard(
        track = track,
        isSelected = isSelected,
        isMultiSelected = isMultiSelected,
        showTelemetryBadges = true,
        onClick = onClick,
        onToggleMulti = onToggleMulti,
        onToggleFavorite = onToggleFavorite,
        onPlay = onPlay,
        onAnalyze = onAnalyze,
        onMaster = onMaster,
        onQuickActions = onClick,
        onDelete = onDelete
    )
}

@Composable
fun PlaylistWorkspaceSection(
    playlists: List<PlaylistEntity>,
    activePlaylistId: Long?,
    activeOrderedIds: List<Long>,
    allTracks: List<AudioTrackItem>,
    onSelectPlaylist: (Long?) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (Long, String, String) -> Unit,
    onDuplicatePlaylist: (Long) -> Unit,
    onUpdatePlaylistCover: (Long, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onMoveTrack: (Long, Int, Int) -> Unit,
    onRemoveTrack: (Long, Long) -> Unit,
    onPlayTrack: (AudioTrackItem) -> Unit,
    onPreviewPlaylistAsAlbum: suspend (Long, String) -> com.example.data.UaoRepository.PlaylistAlbumExportPreview?,
    onExportPlaylistAsAlbum: (Long, String, String, String) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Nouvelle playlist…") },
                singleLine = true
            )
            Button(
                onClick = {
                    val trimmed = newName.trim()
                    if (trimmed.isNotEmpty()) {
                        onCreatePlaylist(trimmed)
                        newName = ""
                    }
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Créer")
            }
        }

        if (playlists.isEmpty()) {
            Text(
                "Aucune playlist créée.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            playlists.forEach { pl ->
                val selected = pl.id == activePlaylistId
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectPlaylist(if (selected) null else pl.id) },
                    border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                if (selected) "${activeOrderedIds.size} piste(s)" else "Appuyer pour ouvrir",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row {
                            IconButton(onClick = { onDuplicatePlaylist(pl.id) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Dupliquer", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDeletePlaylist(pl.id) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Supprimer", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (selected) {
                    val orderedTracks = activeOrderedIds.mapNotNull { id -> allTracks.firstOrNull { it.id == id } }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 12.dp)) {
                        orderedTracks.forEachIndexed { idx, track ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${idx + 1}.", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(24.dp))
                                    Text(
                                        track.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { onPlayTrack(track) }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = "Lire", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { onRemoveTrack(pl.id, track.id) }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.Default.Close, contentDescription = "Retirer", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
