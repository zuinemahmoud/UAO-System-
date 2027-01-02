package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.live.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.voice.AndroidSttEngine
import com.example.core.voice.VoiceAssistantSettings
import com.example.core.voice.VoiceLanguage
import com.example.core.voice.VoiceSettingsStore
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Dedicated toggleable SQUARE floating button for UAO LIVE Mode.
 * - Collapsed: draggable 68×68 dp crisp square displaying real-time AI reaction badge,
 *   color-coded status dot, and live 6-band FFT energy bars driven by [LiveAudioPlayer] / [LiveDspChain].
 * - Expanded (tap): expands smoothly into a compact studio card showing real-time AI reactions,
 *   1-tap quick fix, conversational AI prompt + voice mic ("Parler à l'IA Live"),
 *   transport/bypass/mono/presets, and instant Workflow creation/launch across modules.
 */
@Composable
fun BoxWithConstraintsScope.LiveFloatingSquareButton(
    activeTrack: AudioTrackItem?,
    analysis: AnalysisResult? = null,
    projectsDir: File? = null,
    initialNormX: Float,
    initialNormY: Float,
    onPositionSaved: (Float, Float) -> Unit,
    onOpenLiveConsole: () -> Unit,
    onCreateWorkflowFromLive: (LiveDspParams, String) -> Unit,
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit = {},
    onOpenModule: (ModuleType) -> Unit = {},
    onDisable: () -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val status by LiveAudioPlayer.status.collectAsState()
    val systemCapStatus by UaoSystemCaptureService.status.collectAsState()
    val telemetrySeq by LiveAudioPlayer.telemetrySequence.collectAsState()
    val telemetry = remember(telemetrySeq) { LiveAudioPlayer.dspChain.latestTelemetry }
    val params by LiveAudioPlayer.liveParams.collectAsState()
    val copilotState by LiveAiCopilotSession.state.collectAsState()

    var expanded by remember { mutableStateOf(false) }
    var presetIndex by remember { mutableIntStateOf(0) }
    var aiInput by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    val builtInPresets = LivePresetManager.BUILT_IN_PRESETS

    val resolvedProjectsDir = remember(projectsDir, context) {
        projectsDir ?: File(context.filesDir, "UAO-DATA/PROJECTS")
    }
    val sttEngine = remember(context) { AndroidSttEngine(context) }
    val voiceSettings = remember(context) {
        runCatching { VoiceSettingsStore.load(context) }.getOrNull()
            ?: VoiceAssistantSettings(language = VoiceLanguage.FR)
    }
    DisposableEffect(sttEngine) {
        onDispose { sttEngine.stop() }
    }

    // Real FFT analyzer driven solely by the real LiveAudioPlayer ring buffer
    val fftAnalyzer = remember { LiveFftAnalyzer(fftSize = 1024, bandCount = 12) }
    val fftScratch = remember { FloatArray(1024) }
    val fftBands = remember(telemetrySeq, params.fftSmoothing, status.isPlaying, systemCapStatus.isCapturing) {
        if (status.isPlaying || systemCapStatus.isCapturing) {
            LiveAudioPlayer.dspChain.copyRecentFftWindowInto(fftScratch)
            fftAnalyzer.analyze(
                window = fftScratch,
                sampleRate = status.sampleRate.coerceAtLeast(8000),
                smoothing = params.fftSmoothing
            )
            fftAnalyzer.bandsNormalized.copyOf()
        } else {
            fftAnalyzer.reset()
            FloatArray(12)
        }
    }

    val reaction = remember(telemetrySeq, params, status.isPlaying, status.isPaused, systemCapStatus.isCapturing) {
        LiveAiReactionEngine.evaluate(
            status = status,
            telemetry = telemetry,
            params = params,
            fftBands = fftBands,
            systemCapturing = systemCapStatus.isCapturing
        )
    }

    val accentColor by animateColorAsState(
        targetValue = when {
            isListening -> PeakAmber
            reaction.level == LiveAiReactionLevel.CRITICAL -> MaterialTheme.colorScheme.error
            reaction.level == LiveAiReactionLevel.ATTENTION -> PeakAmber
            reaction.level == LiveAiReactionLevel.NOMINAL -> NominalGreen
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "live_square_accent"
    )

    val containerW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
    val containerH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
    val collapsedSizePx = with(density) { 68.dp.toPx() }
    val expandedW = with(density) { 296.dp.toPx() }.coerceAtMost(containerW - with(density) { 24.dp.toPx() })
    val expandedMaxH = with(density) { 430.dp.toPx() }.coerceAtMost(containerH - with(density) { 120.dp.toPx() })

    var posX by remember(containerW) {
        mutableFloatStateOf((initialNormX * containerW).coerceIn(12f, (containerW - collapsedSizePx - 12f).coerceAtLeast(12f)))
    }
    var posY by remember(containerH) {
        mutableFloatStateOf((initialNormY * containerH).coerceIn(80f, (containerH - collapsedSizePx - 110f).coerceAtLeast(80f)))
    }

    val renderW = if (expanded) expandedW else collapsedSizePx
    val renderH = if (expanded) expandedMaxH else collapsedSizePx
    val clampedX = posX.coerceIn(12f, (containerW - renderW - 12f).coerceAtLeast(12f))
    val clampedY = posY.coerceIn(64f, (containerH - renderH - 96f).coerceAtLeast(64f))

    fun applyParams(next: LiveDspParams) {
        LiveAudioPlayer.updateParams(LiveAiCopilotParser.clampParams(next))
    }

    fun handleTransport(cmd: LiveAiTransportCmd) {
        when (cmd) {
            LiveAiTransportCmd.PLAY -> {
                if (status.isPaused) LiveAudioPlayer.togglePause()
                else if (!status.isPlaying) {
                    val t = activeTrack
                    if (t != null) LiveAudioPlayer.playFile(File(t.filePath), t.displayName, context)
                    else onMessage("Sélectionnez une piste dans la Bibliothèque")
                }
            }
            LiveAiTransportCmd.PAUSE -> if (status.isPlaying) LiveAudioPlayer.togglePause()
            LiveAiTransportCmd.STOP -> LiveAudioPlayer.stop()
            LiveAiTransportCmd.BYPASS_ON -> applyParams(params.copy(bypass = true))
            LiveAiTransportCmd.BYPASS_OFF -> applyParams(params.copy(bypass = false, liveEnabled = true))
            LiveAiTransportCmd.MONO_ON -> applyParams(params.copy(monoFoldDown = true))
            LiveAiTransportCmd.MONO_OFF -> applyParams(params.copy(monoFoldDown = false))
            LiveAiTransportCmd.RESET_FLAT -> applyParams(LiveDspParams())
        }
    }

    fun sendMiniAi(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        aiInput = ""
        LiveAiCopilotSession.ask(
            context = context,
            query = clean,
            track = activeTrack,
            analysis = analysis,
            currentParams = params,
            status = status,
            telemetry = telemetry,
            reaction = reaction,
            systemCapturing = systemCapStatus.isCapturing,
            projectsDir = resolvedProjectsDir,
            onApplyLiveParams = ::applyParams,
            onTransportCommand = ::handleTransport,
            onWorkflowSaved = { wf -> onMessage("Workflow IA : ${wf.name}") },
            onMessage = onMessage
        )
    }

    fun startVoiceAsk() {
        if (!sttEngine.isAvailable()) {
            onMessage("Reconnaissance vocale indisponible.")
            return
        }
        isListening = true
        sttEngine.startSingleUtterance(
            settings = voiceSettings,
            onResult = { transcript ->
                isListening = false
                sendMiniAi(transcript)
            },
            onError = { err ->
                isListening = false
                onMessage(err)
            }
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceAsk()
        else onMessage("Permission micro refusée.")
    }

    Box(
        modifier = modifier
            .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
    ) {
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn() + scaleIn(initialScale = 0.78f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.85f))
            },
            label = "live_floating_square_content"
        ) { isExpanded ->
            if (!isExpanded) {
                // COLLAPSED: Crisp draggable 68×68 SQUARE with live AI reaction indicator & real FFT bars
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .size(68.dp)
                        .shadow(10.dp, RoundedCornerShape(16.dp))
                        .border(
                            width = if (reaction.level == LiveAiReactionLevel.CRITICAL) 2.2.dp else 1.6.dp,
                            color = accentColor,
                            shape = RoundedCornerShape(16.dp)
                        )
                        .pointerInput(containerW, containerH) {
                            detectDragGestures(
                                onDragEnd = {
                                    val nx = (posX / containerW).coerceIn(0f, 1f)
                                    val ny = (posY / containerH).coerceIn(0.08f, 0.90f)
                                    onPositionSaved(nx, ny)
                                }
                            ) { change, dragAmount ->
                                change.consume()
                                posX = (posX + dragAmount.x).coerceIn(12f, (containerW - collapsedSizePx - 12f).coerceAtLeast(12f))
                                posY = (posY + dragAmount.y).coerceIn(64f, (containerH - collapsedSizePx - 96f).coerceAtLeast(64f))
                            }
                        }
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { expanded = true }
                        .semantics {
                            contentDescription = "Bouton flottant carré Mode LIVE. Réaction IA : ${reaction.headline}"
                            stateDescription = "Réduit"
                        }
                        .testTag("live_floating_square_collapsed")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "LIVE",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                        }

                        // 6 real mini FFT bars
                        val barAccent = accentColor
                        val barMuted = MaterialTheme.colorScheme.surfaceVariant
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp)
                        ) {
                            val bars = 6
                            val gap = 2.dp.toPx()
                            val barW = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(2f)
                            for (i in 0 until bars) {
                                val raw = ((fftBands[i * 2] + fftBands[i * 2 + 1]) * 0.5f).coerceIn(0f, 1f)
                                val displayMag = raw.coerceAtLeast(if (status.isPlaying) 0.14f else 0.10f)
                                val h = size.height * displayMag
                                drawRoundRect(
                                    color = if (raw > 0.04f) barAccent else barMuted,
                                    topLeft = Offset(i * (barW + gap), size.height - h),
                                    size = Size(barW, h),
                                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                                )
                            }
                        }

                        Text(
                            text = reaction.badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            maxLines = 1
                        )
                    }
                }
            } else {
                // EXPANDED: Sleek square-proportioned LIVE & Conversational AI Copilot Card
                val latestAssistantTurn = copilotState.messages.lastOrNull { it.role == LiveAiChatRole.ASSISTANT }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                    shadowElevation = 14.dp,
                    modifier = Modifier
                        .width(296.dp)
                        .heightIn(max = 430.dp)
                        .shadow(14.dp, RoundedCornerShape(18.dp))
                        .border(1.5.dp, accentColor.copy(alpha = 0.85f), RoundedCornerShape(18.dp))
                        .testTag("live_floating_square_expanded")
                ) {
                    Column(
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Header row (draggable)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(containerW, containerH) {
                                    detectDragGestures(
                                        onDragEnd = {
                                            val nx = (posX / containerW).coerceIn(0f, 1f)
                                            val ny = (posY / containerH).coerceIn(0.08f, 0.90f)
                                            onPositionSaved(nx, ny)
                                        }
                                    ) { change, dragAmount ->
                                        change.consume()
                                        posX = (posX + dragAmount.x).coerceIn(12f, (containerW - expandedW - 12f).coerceAtLeast(12f))
                                        posY = (posY + dragAmount.y).coerceIn(64f, (containerH - expandedMaxH - 96f).coerceAtLeast(64f))
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(accentColor)
                                )
                                Text(
                                    "LIVE · IA",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = accentColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        reaction.badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = accentColor,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = onDisable,
                                    modifier = Modifier.size(48.dp).testTag("live_floating_disable_btn")
                                ) {
                                    Icon(
                                        Icons.Default.VisibilityOff,
                                        contentDescription = "Désactiver le bouton flottant Live",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { expanded = false },
                                    modifier = Modifier.size(48.dp).testTag("live_floating_collapse_btn")
                                ) {
                                    Icon(
                                        Icons.Default.CloseFullscreen,
                                        contentDescription = "Réduire le panneau Live",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        // Real AI Reaction Block + Live 12-band FFT canvas
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(9.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                val barColor = accentColor
                                val trackColor = MaterialTheme.colorScheme.surface
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(trackColor.copy(alpha = 0.55f))
                                ) {
                                    val count = fftBands.size
                                    val gap = 3.dp.toPx()
                                    val bw = ((size.width - gap * (count + 1)) / count).coerceAtLeast(2f)
                                    for (i in 0 until count) {
                                        val m = fftBands[i].coerceIn(0.06f, 1f)
                                        val h = size.height * m
                                        drawRoundRect(
                                            color = barColor.copy(alpha = 0.4f + 0.6f * m),
                                            topLeft = Offset(gap + i * (bw + gap), size.height - h),
                                            size = Size(bw, h),
                                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                                        )
                                    }
                                }
                                Text(
                                    reaction.headline,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    reaction.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                reaction.optionalQuickFix?.let { fixFn ->
                                    FilledTonalButton(
                                        onClick = {
                                            applyParams(fixFn(params))
                                            onMessage("Correction IA : ${reaction.optionalQuickFixLabel}")
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("live_floating_quick_fix")
                                    ) {
                                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(reaction.optionalQuickFixLabel ?: "Appliquer conseil IA", maxLines = 1)
                                    }
                                }
                            }
                        }

                        // Conversational AI Live Mini-Studio (Ask freely + Voice + 1-tap Execute)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "PARLER À L'IA LIVE",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (copilotState.isThinking) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    }
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    items(listOf("Optimise Live", "Workflow Spotify", "Coupe sub", "Club punch")) { q ->
                                        SuggestionChip(
                                            onClick = { sendMiniAi(q) },
                                            label = { Text(q, style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = aiInput,
                                        onValueChange = { aiInput = it },
                                        placeholder = {
                                            Text(
                                                if (isListening) "Écoute…" else "Demander / créer workflow…",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f).testTag("live_floating_ai_input")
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
                                                if (granted) startVoiceAsk()
                                                else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        modifier = Modifier.size(48.dp).testTag("live_floating_ai_mic")
                                    ) {
                                        Icon(
                                            if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
                                            contentDescription = "Dicter à l'IA Live",
                                            tint = if (isListening) PeakAmber else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    FilledTonalIconButton(
                                        onClick = { sendMiniAi(aiInput) },
                                        enabled = aiInput.isNotBlank(),
                                        modifier = Modifier.size(48.dp).testTag("live_floating_ai_send")
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer à l'IA Live")
                                    }
                                }
                                if (latestAssistantTurn != null) {
                                    Text(
                                        latestAssistantTurn.text.ifBlank { "Analyse en cours…" },
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val ab = latestAssistantTurn.actionBundle
                                    if (ab != null) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            if (ab.dspPatch != null && !latestAssistantTurn.applied) {
                                                Button(
                                                    onClick = {
                                                        LiveAiCopilotSession.markTurnApplied(latestAssistantTurn.id, params)
                                                        applyParams(ab.dspPatch)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                                ) { Text("Appliquer", maxLines = 1) }
                                            } else if (latestAssistantTurn.applied && latestAssistantTurn.previousParamsSnapshot != null) {
                                                OutlinedButton(
                                                    onClick = {
                                                        LiveAiCopilotSession.markTurnReverted(latestAssistantTurn.id)
                                                        applyParams(latestAssistantTurn.previousParamsSnapshot)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                                ) { Text("Annuler", maxLines = 1) }
                                            }
                                            ab.workflow?.let { wf ->
                                                Button(
                                                    onClick = {
                                                        scope.launch {
                                                            withContext(Dispatchers.IO) { LiveWorkflowStore.addOrUpdate(resolvedProjectsDir, wf) }
                                                            LiveAiCopilotSession.markTurnWorkflowSaved(latestAssistantTurn.id)
                                                            onApplyLeaWorkflow(wf.toLeaWorkflowPlan())
                                                            expanded = false
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                                ) { Text("Lancer WF", maxLines = 1) }
                                            }
                                            ab.targetModule?.takeIf { it != ModuleType.LIVE_CONSOLE && ab.workflow == null }?.let { mod ->
                                                OutlinedButton(
                                                    onClick = {
                                                        expanded = false
                                                        onOpenModule(mod)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                                ) { Text(mod.shortTitle, maxLines = 1) }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Quick Live Transport + Bypass / Mono / Preset cycle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilledTonalIconButton(
                                onClick = {
                                    if (status.isPlaying || status.isPaused) {
                                        LiveAudioPlayer.togglePause()
                                    } else {
                                        val t = activeTrack
                                        if (t != null) {
                                            LiveAudioPlayer.playFile(File(t.filePath), t.displayName, context)
                                        } else {
                                            onMessage("Sélectionnez une piste dans la Bibliothèque")
                                        }
                                    }
                                },
                                modifier = Modifier.size(48.dp).testTag("live_floating_play_btn")
                            ) {
                                Icon(
                                    if (status.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (status.isPlaying) "Pause Live" else "Lire en Live"
                                )
                            }
                            FilterChip(
                                selected = params.bypass,
                                onClick = { applyParams(params.copy(bypass = !params.bypass)) },
                                label = { Text(if (params.bypass) "DRY" else "WET", maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_floating_bypass_chip")
                            )
                            FilterChip(
                                selected = params.monoFoldDown,
                                onClick = { applyParams(params.copy(monoFoldDown = !params.monoFoldDown)) },
                                label = { Text("MONO", maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_floating_mono_chip")
                            )
                            FilledTonalIconButton(
                                onClick = {
                                    presetIndex = (presetIndex + 1) % builtInPresets.size
                                    val preset = builtInPresets[presetIndex]
                                    applyParams(preset.params)
                                    onMessage("Preset Live : ${preset.name}")
                                },
                                modifier = Modifier.size(48.dp).testTag("live_floating_preset_cycle")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = "Preset Live suivant")
                            }
                        }

                        // Workflow Creation & Full Live Console launch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = {
                                    val summary = "${reaction.headline} · ${reaction.detail}"
                                    onCreateWorkflowFromLive(params, summary)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_floating_create_wf")
                            ) {
                                Icon(Icons.Default.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Workflow", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    expanded = false
                                    onOpenLiveConsole()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("live_floating_open_console")
                            ) {
                                Text("Console", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
