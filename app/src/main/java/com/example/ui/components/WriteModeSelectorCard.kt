package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.storage.ProcessingWriteMode
import com.example.core.storage.SafeWriteModeEngine
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber

/**
 * LOT 3 — Reusable explicit write-mode selector (Non-destructive default vs opt-in Destructive replace).
 * Shows lossy re-encoding warning when applicable and requires explicit user confirmation dialog
 * before activating destructive replacement.
 */
@Composable
fun WriteModeSelectorCard(
    mode: ProcessingWriteMode,
    keepBackup: Boolean,
    trackFormat: String = "",
    onModeChange: (ProcessingWriteMode) -> Unit,
    onKeepBackupChange: (Boolean) -> Unit,
    isBatch: Boolean = false,
    modifier: Modifier = Modifier
) {
    var showConfirmDialog by remember { mutableStateOf(false) }
    val isDestructive = mode == ProcessingWriteMode.DESTRUCTIVE_REPLACE
    val borderColor = if (isDestructive) PeakAmber else MaterialTheme.colorScheme.outlineVariant
    val isLossy = trackFormat.isNotBlank() && SafeWriteModeEngine.isLossyFormat(trackFormat)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .testTag(if (isBatch) "batch_write_mode_card" else "track_write_mode_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isDestructive) Icons.Default.WarningAmber else Icons.Default.Shield,
                    contentDescription = null,
                    tint = if (isDestructive) PeakAmber else NominalGreen,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(
                        if (isBatch) R.string.write_mode_batch_heading else R.string.write_mode_heading
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isDestructive) PeakAmber else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !isDestructive,
                    onClick = { onModeChange(ProcessingWriteMode.NON_DESTRUCTIVE) },
                    label = { Text(stringResource(R.string.write_mode_non_destructive), maxLines = 1) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(if (isBatch) "batch_mode_non_destructive" else "write_mode_non_destructive")
                )
                FilterChip(
                    selected = isDestructive,
                    onClick = {
                        if (!isDestructive) {
                            showConfirmDialog = true
                        }
                    },
                    label = { Text(stringResource(R.string.write_mode_destructive), maxLines = 1) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(if (isBatch) "batch_mode_destructive" else "write_mode_destructive")
                )
            }

            Text(
                text = stringResource(
                    if (isDestructive) R.string.write_mode_destructive_hint else R.string.write_mode_non_destructive_hint
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isDestructive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = keepBackup,
                        onCheckedChange = onKeepBackupChange,
                        modifier = Modifier.testTag(if (isBatch) "batch_keep_backup_checkbox" else "write_mode_keep_backup_checkbox")
                    )
                    Text(
                        text = stringResource(R.string.write_mode_keep_backup_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (isLossy && isDestructive) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = PeakAmber.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = PeakAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.write_mode_lossy_warning, trackFormat.uppercase()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            icon = {
                Icon(Icons.Default.WarningAmber, contentDescription = null, tint = PeakAmber)
            },
            title = {
                Text(stringResource(R.string.write_mode_confirm_title))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.write_mode_confirm_body))
                    if (isLossy) {
                        Text(
                            text = stringResource(R.string.write_mode_lossy_warning, trackFormat.uppercase()),
                            color = PeakAmber,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        onModeChange(ProcessingWriteMode.DESTRUCTIVE_REPLACE)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("write_mode_confirm_enable")
                ) {
                    Text(stringResource(R.string.write_mode_confirm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showConfirmDialog = false },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("write_mode_confirm_cancel")
                ) {
                    Text(stringResource(R.string.write_mode_cancel_action))
                }
            }
        )
    }
}
