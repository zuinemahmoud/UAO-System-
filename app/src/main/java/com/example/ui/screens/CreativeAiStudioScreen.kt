package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.core.ai.*
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.core.storage.UaoStorageManager
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.launch

@Composable
fun CreativeAiStudioScreen(
    storage: UaoStorageManager,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    activeTrack: AudioTrackItem? = null,
    latestAnalysis: AnalysisResult? = null,
    onApplyLeaWorkflow: (com.example.core.autopilot.LeaWorkflowPlan) -> Unit = {},
    initialTab: Int = 3,
    onOpenLlmCenter: () -> Unit = {},
    onOpenNextModule: (ModuleType) -> Unit = {}
) {
    var tab by remember(initialTab) { mutableIntStateOf(initialTab) } // 3 = Léa, 4 = Centre IA, 0 = Scripts, 1 = Lyrics, 2 = Assistant
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "17 · Centre IA, Studio & Léa",
            subtitle = "LÉA WORKFLOWS · CENTRE IA (API PERSO / PRIVATELM) · SCRIPTS & LYRICS",
            onBack = onBack
        )
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(modifier = Modifier.fillMaxHeight().widthIn(max = 860.dp).fillMaxWidth()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                FilterChip(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    label = { Text("Léa Workflows") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (tab == 3) "Sélectionné" else "Non sélectionné" }.testTag("creative_tab_lea")
                )
            }
            item {
                FilterChip(
                    selected = tab == 4,
                    onClick = { tab = 4 },
                    label = { Text("Centre IA & API") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (tab == 4) "Sélectionné" else "Non sélectionné" }.testTag("creative_tab_ai_center")
                )
            }
            item {
                FilterChip(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    label = { Text("Scripts") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (tab == 0) "Sélectionné" else "Non sélectionné" }.testTag("creative_tab_scripts")
                )
            }
            item {
                FilterChip(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    label = { Text("Lyrics") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (tab == 1) "Sélectionné" else "Non sélectionné" }.testTag("creative_tab_lyrics")
                )
            }
            item {
                FilterChip(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    label = { Text("Assistant") },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (tab == 2) "Sélectionné" else "Non sélectionné" }.testTag("creative_tab_assistant")
                )
            }
        }
        when (tab) {
            3 -> LeaWorkflowsTab(
                storage = storage,
                activeTrack = activeTrack,
                latestAnalysis = latestAnalysis,
                onApplyWorkflow = onApplyLeaWorkflow,
                onOpenNextModule = onOpenNextModule
            )
            4 -> AiCenterPanel(
                onMessage = onMessage,
                onOpenLlmCenter = onOpenLlmCenter,
                onOpenNextModule = onOpenNextModule
            )
            0 -> ScriptGeneratorTab(storage, onMessage, onOpenNextModule)
            1 -> LyricsGeneratorTab(storage, activeTrack, latestAnalysis, onMessage, onOpenNextModule)
            else -> MultiTurnAssistantTab(storage, onMessage)
        }
        }
        }
    }
}

@Composable
private fun LeaWorkflowsTab(
    storage: UaoStorageManager,
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    onApplyWorkflow: (com.example.core.autopilot.LeaWorkflowPlan) -> Unit,
    onOpenNextModule: (ModuleType) -> Unit
) {
    val hw = remember { com.example.core.runtime.HardwareAdaptationEngine.detect(storage.appContext) }
    var query by remember { mutableStateOf("") }
    val plans = remember(activeTrack?.id, latestAnalysis?.analyzedAt, query, hw.availableRamMb) {
        com.example.core.autopilot.LeaWorkflowEngine.proposeWorkflows(
            track = activeTrack,
            analysis = latestAnalysis,
            userQuery = query,
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Léa · Calculs DSP & Workflows (100 % hors ligne)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        if (activeTrack != null) {
                            "Piste active : ${activeTrack.displayName} · RAM libre : ${hw.availableRamMb} Mo / ${hw.totalRamMb} Mo"
                        } else {
                            "Aucune piste sélectionnée — calculs basés sur des cibles standard. RAM libre : ${hw.availableRamMb} Mo."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Demande à Léa (ex: Spotify, podcast, trap, réverb, flac…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("lea_query_input")
            )
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("Spotify -14", "Podcast voix", "Club / Trap", "Clipping & Réverb", "Export FLAC")) { chip ->
                    AssistChip(
                        onClick = { query = chip },
                        label = { Text(chip, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
        items(plans.size, key = { plans[it].id }) { idx ->
            com.example.ui.components.LeaWorkflowPlanCard(
                plan = plans[idx],
                onApplyWorkflow = onApplyWorkflow,
                initiallyExpanded = idx == 0
            )
        }
        item {
            ModuleInterconnectStrip(
                targets = listOf(
                    ModuleType.MODEL_MANAGER to "Modèles LLM (18)",
                    ModuleType.ANALYZE to "Diagnostic (01)",
                    ModuleType.MASTER to "Master (03)",
                    ModuleType.VOCAL_STUDIO to "Vocal (14)",
                    ModuleType.EXPORT to "Export (09)"
                ),
                onOpenModule = onOpenNextModule
            )
        }
    }
}

@Composable
private fun MultiTurnAssistantTab(storage: UaoStorageManager, onMessage: (String) -> Unit) {
    val context = storage.appContext
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf(AiConversationStore.loadMessages(context)) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            items(listOf("Analyze loudness & peaks", "Detect defects & phase", "Mastering plan", "Tag & ISRC check", "DIN report summary")) { prompt ->
                AssistChip(
                    onClick = { draft = prompt },
                    label = { Text(prompt) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(messages, key = { it.id }) { m ->
                val isUser = m.role == "user"
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (isUser) "You · ${m.intent.label}" else "Assistant · ${m.providerId.ifBlank { "AI" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(m.content, style = MaterialTheme.typography.bodySmall)
                        if (m.requiresConfirmation && !m.confirmedByUser && !isUser) {
                            OutlinedButton(
                                onClick = {
                                    messages = AiConversationStore.markConfirmed(context, m.id)
                                    onMessage("Approved suggestion for ${m.intent.targetModuleHint}")
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_ai_action_${m.id}")
                            ) {
                                Text("Approve for ${m.intent.targetModuleHint}")
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Ask studio assistant…") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("assistant_chat_input")
            )
            Button(
                onClick = {
                    val q = draft.trim()
                    if (q.isEmpty()) return@Button
                    val intent = AiConversationStore.classifyIntent(q)
                    val ctxPrompt = AiConversationStore.buildContextPrompt(messages, q)
                    messages = AiConversationStore.appendMessage(
                        context,
                        AiChatMessage(role = "user", content = q, intent = intent)
                    )
                    draft = ""
                    busy = true
                    scope.launch {
                        try {
                            val (reply, usedProvider) = UaoAiService.streamAdviceRouted(
                                context = context,
                                prompt = ctxPrompt,
                                capability = AiCapability.TEXT_CHAT
                            ) {}
                            messages = AiConversationStore.appendMessage(
                                context,
                                AiChatMessage(
                                    role = "assistant",
                                    content = reply,
                                    intent = intent,
                                    providerId = usedProvider,
                                    requiresConfirmation = intent.requiresUserConfirmation
                                )
                            )
                        } catch (e: Exception) {
                            UaoErrorLogStore.log(context, "CREATIVE_AI", "Assistant IA indisponible: ${e.message}", e)
                            messages = AiConversationStore.appendMessage(
                                context,
                                AiChatMessage(
                                    role = "assistant",
                                    content = "Offline fallback: AI unavailable (${e.message ?: "check network/key"}). Core DSP & local diagnostics remain operational in ${intent.targetModuleHint}.",
                                    intent = intent,
                                    providerId = "offline_guard"
                                )
                            )
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && draft.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp).testTag("assistant_send_button")
            ) { Text(if (busy) "…" else "Send") }
        }
        TextButton(
            onClick = {
                AiConversationStore.clear(context)
                messages = emptyList()
                onMessage("Conversation cleared")
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("assistant_clear_button")
        ) { Text("Clear Chat") }
    }
}

@Composable
private fun ScriptGeneratorTab(
    storage: UaoStorageManager,
    onMessage: (String) -> Unit,
    onOpenNextModule: (ModuleType) -> Unit
) {
    var jsonText by remember { mutableStateOf(ScriptValidator.TEMPLATES.first().second) }
    var validation by remember { mutableStateOf<ScriptValidationResult?>(ScriptValidator.validate(jsonText)) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                "Controlled JSON workflow recipes only — ZERO arbitrary code execution or unauthorized file access.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ScriptValidator.TEMPLATES) { (label, tmpl) ->
                    AssistChip(
                        onClick = { jsonText = tmpl; validation = ScriptValidator.validate(tmpl) },
                        label = { Text(label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = jsonText,
                onValueChange = { jsonText = it; validation = null },
                label = { Text("Editable UAO Script JSON") },
                minLines = 9,
                maxLines = 16,
                modifier = Modifier.fillMaxWidth().testTag("script_editor_input")
            )
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { validation = ScriptValidator.validate(jsonText) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Validate") }
                OutlinedButton(
                    onClick = {
                        val res = ScriptValidator.validate(jsonText)
                        validation = res
                        if (res.valid) {
                            val file = storage.writeJsonReportFile("uao_script", jsonText)
                            onMessage("Saved validated script: ${file.name}")
                        } else {
                            onMessage("Fix validation errors before saving.")
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text("Save JSON") }
            }
        }
        validation?.let { v ->
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().border(1.dp, if (v.valid) NominalGreen else MaterialTheme.colorScheme.error, RoundedCornerShape(10.dp)),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (v.valid) "✓ VALID (${v.recipe?.steps?.size ?: 0} safe step(s))" else "✗ INVALID SCRIPT",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (v.valid) NominalGreen else MaterialTheme.colorScheme.error
                        )
                        v.errors.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                        v.recipe?.steps?.forEachIndexed { idx, s ->
                            Text("${idx + 1}. ${s.action} — ${s.note}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item {
            ModuleInterconnectStrip(
                targets = listOf(
                    ModuleType.BATCH to "Batch (10)",
                    ModuleType.PRESETS to "Presets (11)",
                    ModuleType.PROJECT_MANAGER to "Projets (22)"
                ),
                onOpenModule = onOpenNextModule
            )
        }
    }
}

@Composable
private fun LyricsGeneratorTab(
    storage: UaoStorageManager,
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    onMessage: (String) -> Unit,
    onOpenNextModule: (ModuleType) -> Unit
) {
    val scope = rememberCoroutineScope()
    var language by remember { mutableStateOf("Français") }
    var genre by remember { mutableStateOf("Hip-Hop / Urban") }
    var mood by remember { mutableStateOf("Hopeful") }
    var theme by remember(activeTrack?.id) {
        mutableStateOf(
            activeTrack?.displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: "Perseverance and creativity"
        )
    }
    var structure by remember { mutableStateOf("Intro, Verse 1, Chorus, Verse 2, Bridge, Chorus, Outro") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (activeTrack != null) {
            item {
                AssistChip(
                    onClick = {
                        val lra = latestAnalysis?.loudnessRangeLu ?: 7.0
                        mood = if (lra > 8.5) "Introspective & Dynamique" else "Énergique & Percutant"
                        theme = "${activeTrack.displayName.substringBeforeLast('.')}${if (activeTrack.artist.isNotBlank()) " (${activeTrack.artist})" else ""}"
                        onMessage("Thème & ambiance calibrés depuis ${activeTrack.displayName}")
                    },
                    label = {
                        Text(
                            "Adapter à : ${activeTrack.displayName}${latestAnalysis?.let { " · ${"%.1f".format(it.lufsIntegrated)} LUFS" } ?: ""}",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Français", "English", "العربية").forEach { lang ->
                    FilterChip(
                        selected = language == lang,
                        onClick = { language = lang },
                        label = { Text(lang) },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (language == lang) "Sélectionné" else "Non sélectionné" }
                    )
                }
            }
        }
        item { OutlinedTextField(value = genre, onValueChange = { genre = it }, label = { Text("Genre / Style") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(value = mood, onValueChange = { mood = it }, label = { Text("Mood") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(value = theme, onValueChange = { theme = it }, label = { Text("Theme") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item { OutlinedTextField(value = structure, onValueChange = { structure = it }, label = { Text("Structure") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        item {
            Button(
                onClick = {
                    val prompt = LyricsPromptBuilder.buildPrompt(language, genre, mood, theme, structure, output)
                    busy = true
                    scope.launch {
                        try {
                            val (text, _) = UaoAiService.streamAdviceRouted(
                                context = storage.appContext,
                                prompt = prompt,
                                capability = AiCapability.TEXT_CHAT
                            ) { partial -> output = partial }
                            output = text
                        } catch (e: Exception) {
                            UaoErrorLogStore.log(storage.appContext, "CREATIVE_AI", "Génération paroles échouée: ${e.message}", e)
                            onMessage("Lyrics generation unavailable: ${e.message ?: "Error"}")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("generate_lyrics_button")
            ) { Text(if (busy) "Generating…" else "Generate / Rewrite Original Lyrics") }
        }
        item {
            OutlinedTextField(
                value = output,
                onValueChange = { output = it },
                label = { Text("Editable Lyrics Draft") },
                minLines = 8,
                maxLines = 18,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedButton(
                onClick = {
                    if (output.isNotBlank()) {
                        val file = storage.writeTextReportFile("uao_lyrics", output)
                        onMessage("Lyrics exported: ${file.name}")
                    }
                },
                enabled = output.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Export Lyrics (.txt)") }
        }
        item {
            ModuleInterconnectStrip(
                targets = listOf(
                    ModuleType.VOCAL_STUDIO to "Vocal Studio (14)",
                    ModuleType.MIDI_STUDIO to "MIDI Harmonie (21)",
                    ModuleType.COVER_STUDIO to "Cover Studio (25)",
                    ModuleType.PROJECT_MANAGER to "Projets (22)"
                ),
                onOpenModule = onOpenNextModule
            )
        }
    }
}
