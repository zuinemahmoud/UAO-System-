package com.example.ui.dialogs

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.core.ai.PrivateLmAutoBridge
import com.example.core.ai.PrivateLmConnectionState
import com.example.core.voice.UaoVoiceAssistantManager
import com.example.core.voice.VoiceAssistantUiState
import com.example.core.voice.VoiceLanguage
import com.example.ui.components.AnimatedPulseDot
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Native Android TTS + STT studio dialog with full persistent options
 * and automatic loopback connection to PrivateLM.
 */
@Composable
fun VoiceAssistantDialog(
    voiceManager: UaoVoiceAssistantManager,
    voiceState: VoiceAssistantUiState,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val bridgeStatus by PrivateLmAutoBridge.status.collectAsStateWithLifecycle()
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Vocal & PrivateLM, 1 = Options TTS/STT
    var promptDraft by remember { mutableStateOf("") }
    var scanningBridge by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            voiceManager.startListening()
        }
    }

    LaunchedEffect(voiceState.lastResponse) {
        copiedFeedback = false
    }

    // Refresh native TTS/STT capabilities & auto-connect to PrivateLM on open
    LaunchedEffect(Unit) {
        voiceManager.refreshCapabilities()
        if (PrivateLmAutoBridge.isAutoConnectEnabled(context) && !PrivateLmAutoBridge.status.value.isConnected) {
            scanningBridge = true
            PrivateLmAutoBridge.probeAndConnectNow(context, autoActivateProvider = true)
            scanningBridge = false
        }
    }

    val bridgeTint = when {
        bridgeStatus.isConnected -> NominalGreen
        bridgeStatus.state == PrivateLmConnectionState.ERROR -> MaterialTheme.colorScheme.error
        else -> PeakAmber
    }
    val rmsNorm by animateFloatAsState(
        targetValue = if (voiceState.listening) ((voiceState.micRmsDb + 2f) / 12f).coerceIn(0.05f, 1f) else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "voice_rms_norm"
    )

    Dialog(
        onDismissRequest = {
            if (voiceState.listening) voiceManager.stopListening()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .testTag("voice_assistant_dialog"),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (voiceState.listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Studio Vocal · TTS / STT",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = "Natif Android + Passerelle PrivateLM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            if (voiceState.listening) voiceManager.stopListening()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("voice_dialog_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer")
                    }
                }

                // PrivateLM live auto-connect strip
                Surface(
                    color = bridgeTint.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .border(0.75.dp, bridgeTint.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimatedPulseDot(
                            color = bridgeTint,
                            size = 8.dp,
                            active = bridgeStatus.isConnected || scanningBridge
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    bridgeStatus.isConnected -> "PrivateLM connecté (:${bridgeStatus.port}) · ${bridgeStatus.activeModel.ifBlank { "auto" }}"
                                    scanningBridge || bridgeStatus.state == PrivateLmConnectionState.SCANNING -> "Connexion automatique à PrivateLM…"
                                    else -> "PrivateLM en attente (127.0.0.1)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = bridgeTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "TTS : ${if (voiceState.ttsReady) "OK" else "Init…"} · STT : ${if (voiceState.sttAvailable) "OK" else "Indisp."}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                if (!scanningBridge) {
                                    scanningBridge = true
                                    scope.launch {
                                        PrivateLmAutoBridge.probeAndConnectNow(context, autoActivateProvider = true)
                                        scanningBridge = false
                                    }
                                }
                            },
                            modifier = Modifier.testTag("voice_privatelm_reconnect_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reconnecter PrivateLM",
                                tint = bridgeTint,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Tabs
                PrimaryTabRow(selectedTabIndex = activeTab) {
                    Tab(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        text = { Text("Assistant") },
                        icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("voice_tab_assistant")
                    )
                    Tab(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        text = { Text("Options TTS/STT") },
                        icon = { Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("voice_tab_options")
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 430.dp),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (activeTab == 0) {
                        if (!hasMicPermission) {
                            item {
                                Surface(
                                    color = PeakAmber.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(0.75.dp, PeakAmber.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = PeakAmber, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = "Permission micro requise pour la dictée STT.",
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Autoriser")
                                        }
                                    }
                                }
                            }
                        }

                        // Push-to-talk + live RMS meter
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Button(
                                            onClick = {
                                                if (voiceState.listening) {
                                                    voiceManager.stopListening()
                                                } else if (hasMicPermission) {
                                                    voiceManager.startListening()
                                                } else {
                                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (voiceState.listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("voice_ptt_button")
                                        ) {
                                            Icon(
                                                imageVector = if (voiceState.listening) Icons.Default.MicOff else Icons.Default.Mic,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (voiceState.listening) "Arrêter l'écoute" else "Parler (STT)", maxLines = 1)
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                if (voiceState.speaking) {
                                                    voiceManager.stopSpeaking()
                                                } else {
                                                    val textToRead = voiceState.lastResponse.ifBlank { null }
                                                    voiceManager.testTts(textToRead)
                                                }
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("voice_tts_play_button")
                                        ) {
                                            Icon(
                                                imageVector = if (voiceState.speaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                                contentDescription = if (voiceState.speaking) "Arrêter la lecture TTS" else "Lire la réponse en TTS",
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (voiceState.speaking) "Stop" else "Lire", maxLines = 1)
                                        }
                                    }

                                    // Live microphone RMS indicator
                                    AnimatedVisibility(visible = voiceState.listening) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(5.dp)
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(MaterialTheme.colorScheme.outlineVariant)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .fillMaxWidth(rmsNorm)
                                                        .clip(RoundedCornerShape(3.dp))
                                                        .background(MaterialTheme.colorScheme.error)
                                                )
                                            }
                                            if (voiceState.partialTranscript.isNotBlank()) {
                                                Text(
                                                    text = "En direct : « ${voiceState.partialTranscript} »",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Text input to PrivateLM (also reads back with TTS)
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = promptDraft,
                                    onValueChange = { promptDraft = it },
                                    label = { Text("Parler ou écrire à PrivateLM") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("voice_privatelm_input")
                                )
                                Button(
                                    onClick = {
                                        val msg = promptDraft.trim()
                                        if (msg.isNotEmpty()) {
                                            promptDraft = ""
                                            voiceManager.handleTranscript(msg)
                                        }
                                    },
                                    enabled = promptDraft.isNotBlank() && !voiceState.privateLmThinking,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("voice_privatelm_send_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer", modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        // Quick 1-tap Studio & Voice shortcuts
                        item {
                            val quickActions = remember {
                                listOf(
                                    "Analyser" to "analyse",
                                    "Rapport" to "explique le rapport",
                                    "Problèmes" to "problèmes",
                                    "Mastering" to "mastering",
                                    "Cleaning" to "nettoyage"
                                )
                            }
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.testTag("voice_quick_chips_row")
                            ) {
                                items(quickActions, key = { it.first }) { (label, commandText) ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { voiceManager.handleTranscript(commandText) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }

                        // Thinking indicator
                        if (voiceState.privateLmThinking) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    LinearProgressIndicator(modifier = Modifier.weight(1f))
                                    TextButton(
                                        onClick = { voiceManager.cancelPrivateLm() },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Annuler") }
                                }
                            }
                        }

                        // Transcript & Response card
                        if (voiceState.lastTranscript.isNotBlank() || voiceState.lastResponse.isNotBlank()) {
                            item {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (voiceState.lastTranscript.isNotBlank()) {
                                            Text(
                                                text = "Vous : ${voiceState.lastTranscript}",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        if (voiceState.lastResponse.isNotBlank()) {
                                            Text(
                                                text = voiceState.lastResponse,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                        if (voiceState.lastReplySource.isNotBlank() || voiceState.lastResponse.isNotBlank() || voiceState.lastTranscript.isNotBlank()) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = if (voiceState.lastReplySource.isNotBlank()) "Source : ${voiceState.lastReplySource}" else "",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.weight(1f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (voiceState.lastTranscript.isNotBlank() && !voiceState.privateLmThinking) {
                                                        IconButton(
                                                            onClick = { voiceManager.retryLastPrivateLm() },
                                                            modifier = Modifier.testTag("voice_reply_retry_button")
                                                        ) {
                                                            Icon(
                                                                Icons.Default.Refresh,
                                                                contentDescription = "Réessayer avec PrivateLM",
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }
                                                    if (voiceState.lastResponse.isNotBlank()) {
                                                        IconButton(
                                                            onClick = {
                                                                clipboard.setText(AnnotatedString(voiceState.lastResponse))
                                                                copiedFeedback = true
                                                            },
                                                            modifier = Modifier.testTag("voice_reply_copy_button")
                                                        ) {
                                                            Icon(
                                                                Icons.Default.ContentCopy,
                                                                contentDescription = if (copiedFeedback) "Copié" else "Copier la réponse",
                                                                tint = if (copiedFeedback) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                modifier = Modifier.size(18.dp)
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

                        voiceState.lastError?.let { err ->
                            item {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        // TAB 1: Full Native Android TTS / STT + PrivateLM Options
                        val cfg = voiceState.settings

                        item {
                            Text("LANGUE TTS / STT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(VoiceLanguage.entries) { lang ->
                                    val selected = cfg.language == lang
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            voiceManager.updateSettings(cfg.copy(language = lang, selectedVoiceName = ""))
                                        },
                                        label = { Text(lang.label, maxLines = 1) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .semantics { stateDescription = if (selected) "Sélectionné" else "Non sélectionné" }
                                    )
                                }
                            }
                        }

                        item {
                            HorizontalDivider()
                            Spacer(Modifier.height(4.dp))
                            Text("SYNTHÈSE VOCALE (TTS NATIF)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            VoiceOptionSwitchRow(
                                title = "Activer la lecture vocale (TTS)",
                                subtitle = "Lit les réponses des commandes et de PrivateLM.",
                                checked = cfg.ttsEnabled,
                                testTag = "voice_opt_tts_enabled",
                                onCheckedChange = { voiceManager.updateSettings(cfg.copy(ttsEnabled = it)) }
                            )
                            Text(
                                text = String.format(Locale.FRANCE, "Vitesse : %.2f×", cfg.speechRate),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Slider(
                                value = cfg.speechRate,
                                onValueChange = { voiceManager.updateSettings(cfg.copy(speechRate = it), refreshVoices = false) },
                                valueRange = 0.6f..1.6f,
                                modifier = Modifier.testTag("voice_opt_rate_slider")
                            )
                            Text(
                                text = String.format(Locale.FRANCE, "Tonalité (Pitch) : %.2f×", cfg.pitch),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Slider(
                                value = cfg.pitch,
                                onValueChange = { voiceManager.updateSettings(cfg.copy(pitch = it), refreshVoices = false) },
                                valueRange = 0.6f..1.5f,
                                modifier = Modifier.testTag("voice_opt_pitch_slider")
                            )

                            if (voiceState.availableVoices.isNotEmpty()) {
                                Text("Voix Android installées :", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    item {
                                        FilterChip(
                                            selected = cfg.selectedVoiceName.isBlank(),
                                            onClick = { voiceManager.updateSettings(cfg.copy(selectedVoiceName = "")) },
                                            label = { Text("Par défaut", style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                    items(voiceState.availableVoices, key = { it.name }) { v ->
                                        FilterChip(
                                            selected = cfg.selectedVoiceName == v.name,
                                            onClick = { voiceManager.updateSettings(cfg.copy(selectedVoiceName = v.name)) },
                                            label = { Text(v.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = { voiceManager.testTts() },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("voice_opt_test_tts_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Tester la voix")
                            }
                        }

                        item {
                            HorizontalDivider()
                            Spacer(Modifier.height(4.dp))
                            Text("RECONNAISSANCE VOCALE (STT NATIF)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            VoiceOptionSwitchRow(
                                title = "STT hors-ligne prioritaire",
                                subtitle = "Utilise les packs vocaux locaux Android si installés.",
                                checked = cfg.preferOfflineStt,
                                testTag = "voice_opt_offline_stt",
                                onCheckedChange = { voiceManager.updateSettings(cfg.copy(preferOfflineStt = it)) }
                            )
                            VoiceOptionSwitchRow(
                                title = "Transcription en direct",
                                subtitle = "Affiche les mots reconnus pendant que vous parlez.",
                                checked = cfg.showPartialResults,
                                testTag = "voice_opt_partial_stt",
                                onCheckedChange = { voiceManager.updateSettings(cfg.copy(showPartialResults = it)) }
                            )
                            VoiceOptionSwitchRow(
                                title = "Baisser le son audio (Ducking)",
                                subtitle = "Atténue la lecture musicale pendant l'écoute et le TTS.",
                                checked = cfg.pauseOrDuckAudio,
                                testTag = "voice_opt_duck_audio",
                                onCheckedChange = { voiceManager.updateSettings(cfg.copy(pauseOrDuckAudio = it)) }
                            )
                        }

                        item {
                            HorizontalDivider()
                            Spacer(Modifier.height(4.dp))
                            Text("INTÉGRATION PRIVATELM", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            VoiceOptionSwitchRow(
                                title = "Auto-connexion PrivateLM",
                                subtitle = "Détecte et relie automatiquement 127.0.0.1 dès le lancement.",
                                checked = bridgeStatus.autoConnectEnabled,
                                testTag = "voice_opt_privatelm_autoconnect",
                                onCheckedChange = { PrivateLmAutoBridge.setAutoConnectEnabled(context, it) }
                            )
                            VoiceOptionSwitchRow(
                                title = "Envoyer la parole libre à PrivateLM",
                                subtitle = "Les phrases qui ne sont pas une commande studio vont à PrivateLM.",
                                checked = cfg.autoRouteUnknownToPrivateLm,
                                testTag = "voice_opt_route_lm",
                                onCheckedChange = { voiceManager.updateSettings(cfg.copy(autoRouteUnknownToPrivateLm = it)) }
                            )
                            VoiceOptionSwitchRow(
                                title = "Lire les réponses PrivateLM (TTS)",
                                subtitle = "Prononce automatiquement les réponses reçues.",
                                checked = cfg.autoSpeakPrivateLmReplies,
                                testTag = "voice_opt_speak_lm",
                                onCheckedChange = { voiceManager.updateSettings(cfg.copy(autoSpeakPrivateLmReplies = it)) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceOptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
