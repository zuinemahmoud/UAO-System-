package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.ui.ActiveJobState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

enum class AiCommandAction {
    OPEN_MODULE,
    OPEN_AUTOPILOT,
    OPEN_REPORTS,
    DIAGNOSE_TRACK,
    OPEN_AI_CENTER,
    OPEN_LLM_CENTER
}

data class AiQuickCommand(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val action: AiCommandAction,
    val targetModule: ModuleType? = null
)

data class AiCommandChatMessage(
    val isUser: Boolean,
    val text: String,
    val providerLabel: String = "",
    val actions: List<AiRecommendedAction> = emptyList()
)

object AiCommandCenterHelper {

    fun quickStudioCommands(): List<AiQuickCommand> = listOf(
        AiQuickCommand("cmd_analyze", "Analyse", Icons.Default.Analytics, AiCommandAction.OPEN_MODULE, ModuleType.ANALYZE),
        AiQuickCommand("cmd_diagnose", "Diagnostic", Icons.Default.HealthAndSafety, AiCommandAction.DIAGNOSE_TRACK),
        AiQuickCommand("cmd_workflow", "Workflow", Icons.Default.RocketLaunch, AiCommandAction.OPEN_AUTOPILOT),
        AiQuickCommand("cmd_presets", "Presets", Icons.Default.Bookmarks, AiCommandAction.OPEN_MODULE, ModuleType.PRESETS),
        AiQuickCommand("cmd_clean", "Nettoyer", Icons.Default.CleaningServices, AiCommandAction.OPEN_MODULE, ModuleType.CLEANING),
        AiQuickCommand("cmd_restore", "Restaurer", Icons.Default.AutoFixHigh, AiCommandAction.OPEN_MODULE, ModuleType.CLEANING),
        AiQuickCommand("cmd_master", "Master", Icons.Default.Tune, AiCommandAction.OPEN_MODULE, ModuleType.MASTER),
        AiQuickCommand("cmd_convert", "Convertir", Icons.Default.SwapHoriz, AiCommandAction.OPEN_MODULE, ModuleType.EXPORT),
        AiQuickCommand("cmd_tags", "Tags", Icons.Default.Label, AiCommandAction.OPEN_MODULE, ModuleType.METADATA),
        AiQuickCommand("cmd_cover", "Pochette", Icons.Default.Image, AiCommandAction.OPEN_MODULE, ModuleType.COVER_STUDIO),
        AiQuickCommand("cmd_fp", "Fingerprinting", Icons.Default.Fingerprint, AiCommandAction.OPEN_MODULE, ModuleType.FINGERPRINT),
        AiQuickCommand("cmd_wm", "Watermark", Icons.Default.VerifiedUser, AiCommandAction.OPEN_MODULE, ModuleType.WATERMARK),
        AiQuickCommand("cmd_export", "Export", Icons.Default.FileDownload, AiCommandAction.OPEN_MODULE, ModuleType.EXPORT),
        AiQuickCommand("cmd_compare", "Comparer", Icons.Default.CompareArrows, AiCommandAction.OPEN_MODULE, ModuleType.COMPARE),
        AiQuickCommand("cmd_lea", "Calculs Léa", Icons.Default.AutoAwesome, AiCommandAction.OPEN_MODULE, ModuleType.AI_CREATIVE),
        AiQuickCommand("cmd_reports", "Rapports", Icons.Default.History, AiCommandAction.OPEN_REPORTS),
        AiQuickCommand("cmd_ai_cfg", "API / Offline", Icons.Default.Hub, AiCommandAction.OPEN_AI_CENTER),
        AiQuickCommand("cmd_llm", "GGUF", Icons.Default.Memory, AiCommandAction.OPEN_LLM_CENTER)
    )

    fun capabilityForPrompt(prompt: String, activeModule: ModuleType?): AiCapability {
        val lower = prompt.lowercase(Locale.ROOT)
        return when {
            "master" in lower || "lufs" in lower || "limiter" in lower || activeModule == ModuleType.MASTER -> AiCapability.MASTERING_ADVICE
            "tag" in lower || "métadonn" in lower || "album" in lower || activeModule == ModuleType.METADATA -> AiCapability.METADATA_REVIEW
            "netto" in lower || "bruit" in lower || "restaur" in lower || activeModule == ModuleType.CLEANING -> AiCapability.DIAGNOSIS
            "plan" in lower || "workflow" in lower -> AiCapability.PLANNING
            else -> AiCapability.TEXT_CHAT
        }
    }

    fun contextualSuggestions(activeModule: ModuleType?, latestAnalysis: AnalysisResult?): List<String> {
        val suggestions = mutableListOf<String>()
        if (latestAnalysis != null) {
            suggestions += "Diagnostique ce titre (${"%.1f".format(Locale.US, latestAnalysis.lufsIntegrated)} LUFS)"
        } else {
            suggestions += "Que dois-je analyser en premier ?"
        }
        when (activeModule) {
            ModuleType.MASTER -> suggestions += "Propose un master streaming -14 LUFS / -1 dBTP"
            ModuleType.CLEANING -> suggestions += "Plan de nettoyage doux sans artefacts"
            ModuleType.EXPORT -> suggestions += "Quel format choisir pour archiver sans perte ?"
            ModuleType.METADATA -> suggestions += "Conseils pour des tags propres et complets"
            else -> suggestions += "Construis un plan complet (Clean + Master + Export)"
        }
        suggestions += "Explique les calculs Léa recommandés"
        return suggestions.distinct().take(3)
    }

    fun buildContextualAiPrompt(
        userPrompt: String,
        activeModule: ModuleType?,
        activeTrack: AudioTrackItem?,
        latestAnalysis: AnalysisResult?,
        activeJob: ActiveJobState
    ): String = buildString {
        appendLine("[Contexte UAO System]")
        appendLine("Module actif : ${activeModule?.title ?: "Bibliothèque / Accueil"}")
        if (activeTrack != null) {
            appendLine("Piste : ${activeTrack.displayName} (${activeTrack.sampleRate} Hz, ${activeTrack.channels} ch)")
            val lufs = latestAnalysis?.lufsIntegrated ?: activeTrack.lastLufs
            val tp = latestAnalysis?.truePeakDbtp ?: activeTrack.lastTruePeakDb
            if (lufs != null) appendLine("LUFS intégré : ${"%.2f".format(Locale.US, lufs)}")
            if (tp != null) appendLine("True Peak : ${"%.2f".format(Locale.US, tp)} dBTP")
        } else {
            appendLine("Piste : aucune sélectionnée")
        }
        if (latestAnalysis != null) {
            appendLine("LRA : ${"%.1f".format(Locale.US, latestAnalysis.loudnessRangeLu)} LU · Clipped : ${latestAnalysis.clippingSamples}")
        }
        if (activeJob.running) {
            appendLine("Traitement en cours : ${activeJob.moduleTitle} (${(activeJob.progress * 100).toInt()}%) — ${activeJob.stage}")
        }
        appendLine()
        append("Demande utilisateur : ").append(userPrompt.trim())
    }
}

@Composable
fun UnifiedAiCommandCenterTab(
    activeModule: ModuleType?,
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    activeJob: ActiveJobState,
    onOpenModule: (ModuleType) -> Unit,
    onOpenAutopilot: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenAiCenter: () -> Unit,
    onOpenLlmCenter: () -> Unit,
    onSwitchToJobsTab: () -> Unit,
    onCollapseMenu: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val globalCfg = remember { AIProviderManager.getGlobalConfig(context) }
    val loadedGguf by LocalLlmRuntimeEngine.activeModel.collectAsState()
    val backendLabel = remember(loadedGguf?.spec?.id, globalCfg.strictOfflineMode) {
        when {
            loadedGguf != null -> "GGUF : ${loadedGguf!!.spec.name}"
            globalCfg.strictOfflineMode -> "UAO Hors ligne strict"
            else -> "UAO Smart + API opt-in"
        }
    }

    var promptInput by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf<List<AiCommandChatMessage>>(emptyList()) }
    var streamingText by remember { mutableStateOf("") }
    var streamingJob by remember { mutableStateOf<Job?>(null) }
    val isStreaming = streamingJob?.isActive == true

    val quickCommands = remember { AiCommandCenterHelper.quickStudioCommands() }
    val suggestions = remember(activeModule, latestAnalysis?.analyzedAt) {
        AiCommandCenterHelper.contextualSuggestions(activeModule, latestAnalysis)
    }

    fun sendPrompt(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || isStreaming) return
        promptInput = ""
        messages = messages + AiCommandChatMessage(isUser = true, text = trimmed)
        streamingText = ""
        val contextual = AiCommandCenterHelper.buildContextualAiPrompt(
            userPrompt = trimmed,
            activeModule = activeModule,
            activeTrack = activeTrack,
            latestAnalysis = latestAnalysis,
            activeJob = activeJob
        )
        val capability = AiCommandCenterHelper.capabilityForPrompt(trimmed, activeModule)
        streamingJob = scope.launch {
            try {
                val (reply, providerId) = UaoAiService.streamAdviceRouted(
                    context = context,
                    prompt = contextual,
                    capability = capability
                ) { chunk ->
                    streamingText = chunk
                }
                val actions = UaoAiService.evaluateSmartActions(
                    context = context,
                    analysis = latestAnalysis,
                    goalPrompt = trimmed,
                    externalResponseText = reply,
                    providerLabel = providerId
                )
                messages = messages + AiCommandChatMessage(
                    isUser = false,
                    text = reply,
                    providerLabel = providerId,
                    actions = actions
                )
            } catch (e: CancellationException) {
                if (streamingText.isNotBlank()) {
                    messages = messages + AiCommandChatMessage(
                        isUser = false,
                        text = "$streamingText\n[Interrompu]",
                        providerLabel = "annulé"
                    )
                }
                throw e
            } catch (e: Exception) {
                messages = messages + AiCommandChatMessage(
                    isUser = false,
                    text = "Erreur : ${e.message ?: "échec du traitement IA"}",
                    providerLabel = "erreur"
                )
            } finally {
                streamingText = ""
                streamingJob = null
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("unified_ai_command_center"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Context Header Pill
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${activeModule?.title ?: "Bibliothèque"} · ${activeTrack?.displayName ?: "Aucune piste"}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = backendLabel + if (activeJob.running) " · Job ${(activeJob.progress * 100).toInt()}%" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (activeJob.running) {
                    TextButton(
                        onClick = onSwitchToJobsTab,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("ai_cmd_open_active_job")
                    ) {
                        Text("Job", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Quick Studio Action Strip (all 18 real wired commands)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().testTag("ai_cmd_quick_actions_row")
        ) {
            items(quickCommands, key = { it.id }) { cmd ->
                AssistChip(
                    onClick = {
                        when (cmd.action) {
                            AiCommandAction.OPEN_MODULE -> cmd.targetModule?.let {
                                onCollapseMenu()
                                onOpenModule(it)
                            }
                            AiCommandAction.OPEN_AUTOPILOT -> {
                                onCollapseMenu()
                                onOpenAutopilot()
                            }
                            AiCommandAction.OPEN_REPORTS -> {
                                onCollapseMenu()
                                onOpenReports()
                            }
                            AiCommandAction.DIAGNOSE_TRACK -> sendPrompt("Diagnostique la piste active et propose des actions précises.")
                            AiCommandAction.OPEN_AI_CENTER -> {
                                onCollapseMenu()
                                onOpenAiCenter()
                            }
                            AiCommandAction.OPEN_LLM_CENTER -> {
                                onCollapseMenu()
                                onOpenLlmCenter()
                            }
                        }
                    },
                    leadingIcon = { Icon(cmd.icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(cmd.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(cmd.id)
                )
            }
        }

        // Contextual Suggestions when empty
        if (messages.isEmpty() && !isStreaming) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "SUGGESTIONS CONTEXTUELLES",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                suggestions.forEachIndexed { idx, suggestion ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { sendPrompt(suggestion) }
                            .testTag("ai_cmd_suggestion_$idx")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        } else {
            // Conversation Messages & Structured Action Cards
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                messages.takeLast(6).forEach { msg ->
                    val bg = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    val fg = if (msg.isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = bg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!msg.isUser && msg.providerLabel.isNotBlank()) {
                                Text(
                                    text = msg.providerLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(text = msg.text, style = MaterialTheme.typography.bodySmall, color = fg)
                            if (msg.actions.isNotEmpty()) {
                                Spacer(Modifier.height(2.dp))
                                msg.actions.take(2).forEach { action ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = action.recommendedCorrection,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${action.targetEngine.label} · ${(action.confidence * 100).toInt()}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    onCollapseMenu()
                                                    onOpenModule(action.targetEngine.module)
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Text("Ouvrir", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (isStreaming) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = streamingText.ifBlank { "Analyse en cours…" },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = {
                            streamingJob?.cancel()
                            messages = emptyList()
                            streamingText = ""
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("ai_cmd_clear_chat")
                    ) {
                        Text("Effacer l'échange", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Composer Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = promptInput,
                onValueChange = { promptInput = it },
                placeholder = { Text("Demander à l'IA UAO…", style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).testTag("ai_cmd_input")
            )
            if (isStreaming) {
                IconButton(
                    onClick = { streamingJob?.cancel() },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .testTag("ai_cmd_cancel_btn")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Annuler la réponse IA", tint = MaterialTheme.colorScheme.onErrorContainer)
                }
            } else {
                IconButton(
                    onClick = { sendPrompt(promptInput) },
                    enabled = promptInput.isNotBlank(),
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (promptInput.isNotBlank()) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .testTag("ai_cmd_send_btn")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Envoyer la demande IA",
                        tint = if (promptInput.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
