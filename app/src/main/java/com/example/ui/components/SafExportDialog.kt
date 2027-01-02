package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.models.AudioTrackItem
import com.example.core.models.ExportFormat
import com.example.core.models.ExportParams
import com.example.core.storage.SafExportDestination
import com.example.core.storage.SafExportManager
import com.example.core.storage.SafExportResult
import com.example.ui.theme.LocalUaoTokens
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

enum class SafExportMode(val label: String) {
    DIRECT_COPY("Copie directe"),
    CONVERT("Convertir")
}

/**
 * Reusable Export Destination & Options Dialog allowing the user to pick ANY phone folder
 * via Android SAF (zero broad storage permission) and either copy an Output/track directly
 * or convert it to WAV/FLAC/MP3/Opus/AAC into that folder.
 */
@Composable
fun SafExportDialog(
    track: AudioTrackItem,
    initialExportParams: ExportParams = ExportParams(),
    onDismiss: () -> Unit,
    onExportCompleted: (SafExportResult) -> Unit,
    onConvertAndExport: ((AudioTrackItem, ExportParams, Uri, String) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = LocalUaoTokens.current

    var destination by remember { mutableStateOf<SafExportDestination?>(SafExportManager.loadDefaultDestination(context)) }
    var mode by remember { mutableStateOf(SafExportMode.DIRECT_COPY) }
    var exportParams by remember { mutableStateOf(initialExportParams) }
    val sourceFile = remember(track.filePath) { File(track.filePath) }
    var fileName by remember(track.id) { mutableStateOf(track.displayName.ifBlank { sourceFile.name }) }
    var exporting by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            destination = SafExportManager.saveDefaultDestination(context, uri)
            statusError = null
        }
    }

    AlertDialog(
        onDismissRequest = { if (!exporting) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Default.FileDownload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Exporter la piste", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    track.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Destination folder selector card (SAF OpenDocumentTree)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        if (destination != null) tokens.success.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !exporting) { folderPicker.launch(destination?.treeUri) }
                        .testTag("saf_export_pick_folder_card")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (destination != null) tokens.success.copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.primaryContainer
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (destination != null) Icons.Default.CheckCircle else Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = if (destination != null) tokens.success else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DOSSIER DE DESTINATION",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = destination?.displayName ?: "Appuyez pour choisir un dossier…",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = { folderPicker.launch(destination?.treeUri) },
                            enabled = !exporting,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("saf_export_browse_btn")
                        ) {
                            Text(if (destination != null) "Changer" else "Choisir", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                // Mode switcher (Copie directe vs Convertir)
                if (onConvertAndExport != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SafExportMode.entries.forEach { m ->
                            FilterChip(
                                selected = mode == m,
                                onClick = { if (!exporting) mode = m },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (m == SafExportMode.DIRECT_COPY) Icons.Default.FileDownload else Icons.Default.Transform,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                label = { Text(m.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("saf_export_mode_${m.name.lowercase(Locale.ROOT)}")
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("Nom du fichier") },
                    singleLine = true,
                    enabled = !exporting,
                    modifier = Modifier.fillMaxWidth().testTag("saf_export_filename_input")
                )

                AnimatedVisibility(visible = mode == SafExportMode.CONVERT) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HorizontalDivider()
                        Text("FORMAT DE SORTIE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(ExportFormat.WAV_24, ExportFormat.WAV_16, ExportFormat.FLAC).forEach { fmt ->
                                FilterChip(
                                    selected = exportParams.format == fmt,
                                    onClick = { exportParams = exportParams.copy(format = fmt) },
                                    label = { Text(fmt.name.replace("_", " "), style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(ExportFormat.MP3, ExportFormat.AAC_M4A, ExportFormat.OPUS).forEach { fmt ->
                                FilterChip(
                                    selected = exportParams.format == fmt,
                                    onClick = { exportParams = exportParams.copy(format = fmt) },
                                    label = { Text(fmt.name.substringBefore("_"), style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                )
                            }
                        }
                        if (!exportParams.format.lossless) {
                            val minBr = if (exportParams.format == ExportFormat.OPUS) 48f else 96f
                            val maxBr = if (exportParams.format == ExportFormat.OPUS) 256f else 320f
                            val safeBr = exportParams.bitrateKbps.toFloat().coerceIn(minBr, maxBr)
                            LabeledSlider(
                                label = "Débit",
                                valueText = "${safeBr.toInt()} kbps",
                                value = safeBr,
                                valueRange = minBr..maxBr
                            ) { nv ->
                                exportParams = exportParams.copy(bitrateKbps = nv.toInt())
                            }
                        }
                    }
                }

                if (statusError != null) {
                    Text(
                        text = statusError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (exporting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Exportation vers le dossier choisi…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val dest = destination
                    if (dest == null) {
                        folderPicker.launch(null)
                        return@Button
                    }
                    if (mode == SafExportMode.CONVERT && onConvertAndExport != null) {
                        onConvertAndExport(track, exportParams, dest.treeUri, fileName)
                        onDismiss()
                    } else {
                        exporting = true
                        statusError = null
                        scope.launch {
                            val res = SafExportManager.copyFileToTree(
                                context = context,
                                sourceFile = sourceFile,
                                treeUri = dest.treeUri,
                                desiredFileName = fileName
                            )
                            exporting = false
                            if (res.ok) {
                                onExportCompleted(res)
                                onDismiss()
                            } else {
                                statusError = res.message
                            }
                        }
                    }
                },
                enabled = !exporting,
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("saf_export_confirm_btn")
            ) {
                Text(
                    if (destination == null) "Choisir dossier"
                    else if (mode == SafExportMode.CONVERT) "Convertir & Exporter"
                    else "Exporter ici"
                )
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !exporting,
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("saf_export_cancel_btn")
            ) {
                Text("Annuler")
            }
        }
    )
}
