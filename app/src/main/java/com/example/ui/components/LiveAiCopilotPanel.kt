package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.live.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.voice.AndroidSttEngine
import com.example.core.voice.AndroidTtsEngine
import com.example.core.voice.VoiceLanguage
import com.example.core.voice.VoiceSettingsStore
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full conversational AI Copilot for UAO LIVE Mode.
 * Supports multi-turn natural-language chat, French/system voice dictation (STT), optional TTS reply,
 * real-time audio telemetry awareness, 1-tap DSP apply/undo, and direct workflow creation & launch.
 */
@Composable
fun LiveAiCopilotPanel(
    track: AudioTrackItem?,
    analysis: AnalysisResult?,
    params: LiveDspParams,
    status: LivePlaybackStatus,
    telemetry: LiveAudioTelemetry,
    reaction: LiveAiReactionSnapshot,
    systemCapturing: Boolean,
    projectsDir: File,
    onApplyLiveParams: (LiveDspParams) -> Unit,
    onTransportCommand: (LiveAiTransportCmd) -> Unit,
    onExecuteLeaWorkflow: (LeaWorkflowPlan) -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copilotState by LiveAiCopilotSession.state.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var partialVoice by remember { mutableStateOf("") }

    val sttEngine = remember(context) { AndroidSttEngine(context) }
    val ttsEngine = remember(context) { AndroidTtsEngine(context) }
    val voiceSettings = remember(context) {
        val loaded = runCatching { VoiceSettingsStore.load(context) }.getOrNull()
        if (loaded == null) com.example.core.voice.VoiceAssistantSettings(language = VoiceLanguage.FR)
        else loaded.copy(ttsEnabled = true)
    }

    LaunchedEffect(ttsEngine) {
        ttsEngine.init {}
    }
    DisposableEffect(sttEngine, ttsEngine) {
        onDispose {
            sttEngine.stop()
            ttsEngine.release()
        }
    }

    fun sendQuery(raw: String) {
        val q = raw.trim()
        if (q.isBlank()) return
        inputText = ""
        partialVoice = ""
        ttsEngine.stop()
        LiveAiCopilotSession.ask(
            context = context,
            query = q,
            track = track,
            analysis = analysis,
            currentParams = params,
            status = status,
            telemetry = telemetry,
            reaction = reaction,
            systemCapturing = systemCapturing,
            projectsDir = projectsDir,
            onApplyLiveParams = onApplyLiveParams,
            onTransportCommand = onTransportCommand,
            onWorkflowSaved = { wf -> onMessage("Workflow IA créé : ${wf.name}") },
            onAutoSpeakReply = { reply ->
                if (!isListening) {
                    ttsEngine.speak(reply.take(360), voiceSettings.copy(ttsEnabled = true))
                }
            },
            onMessage = onMessage
        )
    }

    fun startVoiceDictation() {
        ttsEngine.stop()
        if (!sttEngine.isAvailable()) {
            onMessage("Reconnaissance vocale indisponible sur cet appareil.")
            return
        }
        isListening = true
        partialVoice = ""
        sttEngine.startSingleUtterance(
            settings = voiceSettings,
            onPartialResult = { partial -> partialVoice = partial },
            onResult = { transcript ->
                isListening = false
                partialVoice = ""
                sendQuery(transcript)
            },
            onError = { err ->
                isListening = false
                partialVoice = ""
                onMessage(err)
            }
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceDictation()
        } else {
            onMessage("Permission microphone requise pour parler à l'IA Live.")
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "live_ai_copilot_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse_alpha"
    )
    val accentColor by animateColorAsState(
        targetValue = when {
            isListening -> PeakAmber
            copilotState.isThinking -> MaterialTheme.colorScheme.primary
            reaction.level == LiveAiReactionLevel.CRITICAL -> MaterialTheme.colorScheme.error
            else -> NominalGreen
        },
        label = "live_copilot_accent"
    )

    val starterPrompts = remember {
        listOf(
            "Optimise ce qui joue maintenant",
            "Enlève le sub et la boue",
            "Son club large & punchy",
            "Crée workflow Master Spotify",
            "Pourquoi ça clip / sature ?",
            "Réglage voix podcast clair"
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxWidth()
            .border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f), RoundedCornerShape(14.dp))
            .testTag("live_ai_copilot_panel")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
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
                            .size(10.dp)
                            .alpha(if (copilotState.isThinking || isListening) pulseAlpha else 1f)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Column {
                        Text(
                            "IA COPILOT LIVE (CONVERSATION & WORKFLOW)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            copilotState.lastProviderLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val next = !copilotState.ttsEnabled
                            LiveAiCopilotSession.setTtsEnabled(next)
                            if (!next) ttsEngine.stop()
                            onMessage(if (next) "Réponses vocales IA activées" else "Réponses vocales IA coupées")
                        },
                        modifier = Modifier.size(48.dp).testTag("live_ai_tts_toggle")
                    ) {
                        Icon(
                            if (copilotState.ttsEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = "Activer ou couper la voix de l'IA Live",
                            tint = if (copilotState.ttsEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (copilotState.messages.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                ttsEngine.stop()
                                LiveAiCopilotSession.clearHistory()
                            },
                            modifier = Modifier.size(48.dp).testTag("live_ai_clear_btn")
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = "Effacer la discussion IA Live"
                            )
                        }
                    }
                }
            }

            // Auto-apply toggle bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = copilotState.autoApplyChanges,
                    onClick = { LiveAiCopilotSession.setAutoApply(!copilotState.autoApplyChanges) },
                    label = {
                        Text(
                            if (copilotState.autoApplyChanges) "Auto-appliquer en LIVE" else "Proposer avant d'appliquer",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (copilotState.autoApplyChanges) Icons.Default.Bolt else Icons.Default.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_ai_auto_apply_chip")
                )
            }

            // Quick prompt chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(starterPrompts) { prompt ->
                    SuggestionChip(
                        onClick = { sendQuery(prompt) },
                        label = { Text(prompt, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            // Conversation messages or empty guide
            if (copilotState.messages.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Parlez librement à l'IA : demandez un diagnostic de ce qui joue, des réglages DSP (« coupe le sub », « plus de chaleur analogique ») ou un workflow complet vers Master / Cleaning / Export.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    copilotState.messages.takeLast(8).forEach { turn ->
                        LiveAiTurnBubble(
                            turn = turn,
                            currentParams = params,
                            projectsDir = projectsDir,
                            onApplyPatch = { patch ->
                                LiveAiCopilotSession.markTurnApplied(turn.id, params)
                                onApplyLiveParams(patch)
                                onMessage("Réglage IA appliqué en direct")
                            },
                            onUndoPatch = { prev ->
                                LiveAiCopilotSession.markTurnReverted(turn.id)
                                onApplyLiveParams(prev)
                                onMessage("Réglage IA annulé")
                            },
                            onTransport = onTransportCommand,
                            onSaveWorkflow = { wf ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { LiveWorkflowStore.addOrUpdate(projectsDir, wf) }
                                    LiveAiCopilotSession.markTurnWorkflowSaved(turn.id)
                                    onMessage("Workflow enregistré : ${wf.name}")
                                }
                            },
                            onExecuteWorkflow = { wf ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { LiveWorkflowStore.addOrUpdate(projectsDir, wf) }
                                    LiveAiCopilotSession.markTurnWorkflowSaved(turn.id)
                                    onExecuteLeaWorkflow(wf.toLeaWorkflowPlan())
                                }
                            },
                            onOpenModule = onOpenModule
                        )
                    }
                }
            }

            if (isListening) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = PeakAmber.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, tint = PeakAmber, modifier = Modifier.size(18.dp))
                        Text(
                            if (partialVoice.isNotBlank()) "« $partialVoice »" else "Écoute en cours… parlez naturellement",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                sttEngine.stop()
                                isListening = false
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("Stop") }
                    }
                }
            }

            // Free-form Chat Composer + Mic + Send
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            "Parler à l'IA Live ou créer un workflow…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("live_ai_chat_input")
                )
                FilledTonalIconButton(
                    onClick = {
                        if (isListening) {
                            sttEngine.stop()
                            isListening = false
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) startVoiceDictation()
                            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.size(48.dp).testTag("live_ai_mic_btn")
                ) {
                    Icon(
                        if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = "Dicter à l'IA Live",
                        tint = if (isListening) PeakAmber else MaterialTheme.colorScheme.primary
                    )
                }
                if (copilotState.isThinking) {
                    FilledTonalIconButton(
                        onClick = { LiveAiCopilotSession.cancelActiveRequest() },
                        modifier = Modifier.size(48.dp).testTag("live_ai_stop_gen_btn")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = "Arrêter la réponse IA")
                    }
                } else {
                    Button(
                        onClick = { sendQuery(inputText) },
                        enabled = inputText.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("live_ai_send_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer à l'IA Live", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveAiTurnBubble(
    turn: LiveAiCopilotTurn,
    currentParams: LiveDspParams,
    projectsDir: File,
    onApplyPatch: (LiveDspParams) -> Unit,
    onUndoPatch: (LiveDspParams) -> Unit,
    onTransport: (LiveAiTransportCmd) -> Unit,
    onSaveWorkflow: (LiveCustomWorkflow) -> Unit,
    onExecuteWorkflow: (LiveCustomWorkflow) -> Unit,
    onOpenModule: (ModuleType) -> Unit
) {
    val isUser = turn.role == LiveAiChatRole.USER
    val bgColor = if (isUser) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    }
    val fgColor = if (isUser) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 12.dp,
                topEnd = 12.dp,
                bottomStart = if (isUser) 12.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 12.dp
            ),
            color = bgColor,
            modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth(if (isUser) 0.88f else 0.96f)
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isUser) "Vous" else "IA LIVE · ${turn.providerLabel.ifBlank { "Studio" }}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isUser) MaterialTheme.colorScheme.primary else NominalGreen
                    )
                    if (turn.isStreaming) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }
                Text(
                    turn.text.ifBlank { "Analyse en cours…" },
                    style = MaterialTheme.typography.bodySmall,
                    color = fgColor
                )

                val bundle = turn.actionBundle
                if (!isUser && bundle != null && bundle.hasAnyAction) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            bundle.dspPatchSummary?.let { summary ->
                                Text(
                                    "DSP : $summary",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            bundle.workflow?.let { wf ->
                                Text(
                                    "Workflow : ${wf.name} → ${wf.targetModule.shortTitle} (${wf.category})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NominalGreen,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                bundle.dspPatch?.let { patch ->
                                    if (!turn.applied) {
                                        Button(
                                            onClick = { onApplyPatch(patch) },
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_ai_apply_patch_btn")
                                        ) {
                                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Appliquer Live", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    } else if (turn.previousParamsSnapshot != null) {
                                        OutlinedButton(
                                            onClick = { onUndoPatch(turn.previousParamsSnapshot) },
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_ai_undo_patch_btn")
                                        ) {
                                            Icon(Icons.Default.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Annuler modif", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                bundle.transportCmd?.let { cmd ->
                                    FilledTonalButton(
                                        onClick = { onTransport(cmd) },
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text(cmd.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            bundle.workflow?.let { wf ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (!turn.workflowSaved) {
                                        OutlinedButton(
                                            onClick = { onSaveWorkflow(wf) },
                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_ai_save_wf_btn")
                                        ) {
                                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Sauver", maxLines = 1)
                                        }
                                    }
                                    Button(
                                        onClick = { onExecuteWorkflow(wf) },
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_ai_run_wf_btn")
                                    ) {
                                        Icon(Icons.Default.AccountTree, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Lancer Workflow", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            bundle.targetModule?.takeIf { it != ModuleType.LIVE_CONSOLE && bundle.workflow == null }?.let { mod ->
                                OutlinedButton(
                                    onClick = { onOpenModule(mod) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text("Ouvrir ${mod.number} · ${mod.shortTitle}", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
