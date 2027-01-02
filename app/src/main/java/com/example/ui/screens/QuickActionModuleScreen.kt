package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.autopilot.LeaWorkflowEngine
import com.example.core.autopilot.LeaWorkflowPlan
import com.example.core.library.QuickActionsCenter
import com.example.core.live.LiveWorkflowStore
import com.example.core.mastering.V10ProcessingCatalog
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.runtime.HardwareAdaptationEngine
import com.example.ui.ActiveJobState
import com.example.ui.components.LeaWorkflowPlanCard
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioActionAnimatedKind
import com.example.ui.components.StudioModuleAction
import com.example.ui.components.StudioTopHeader
import java.util.Locale

@Composable
fun QuickActionModuleScreen(
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    activeJob: ActiveJobState,
    onOpenModule: (ModuleType) -> Unit,
    onApplyLeaWorkflow: (LeaWorkflowPlan) -> Unit,
    onOpenOptions: () -> Unit,
    onChangeTrack: () -> Unit,
    onBack: () -> Unit,
    onRunAutoHq: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val hw = remember { HardwareAdaptationEngine.detect(context) }
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("Tout") }
    var favoriteIds by remember { mutableStateOf(QuickActionsCenter.loadFavoriteIds(context)) }
    var history by remember { mutableStateOf(QuickActionsCenter.loadHistory(context)) }
    val liveWorkflows by LiveWorkflowStore.workflows.collectAsState()

    val categories = remember {
        listOf("Tout", "Favoris", "Chaînes", "Léa", "Core", "DSP", "Identity", "Export", "Creative", "Media", "AI", "Reports", "Workflow", "Presets")
    }

    val recommendations = remember(activeTrack?.id, latestAnalysis?.analyzedAt) {
        if (activeTrack == null) emptyList()
        else QuickActionsCenter.recommendActionsFromAnalysis(activeTrack, latestAnalysis, ModuleType.QUICK_ACTIONS)
    }

    val leaPlans = remember(activeTrack?.id, latestAnalysis?.analyzedAt, search, hw.availableRamMb) {
        LeaWorkflowEngine.proposeWorkflows(
            track = activeTrack,
            analysis = latestAnalysis,
            userQuery = search,
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb
        )
    }

    val v10Presets = remember { V10ProcessingCatalog.builtInPresets() }

    val filteredActions = remember(search, selectedCategory, favoriteIds) {
        val q = search.trim().lowercase(Locale.ROOT)
        QuickActionsCenter.allActions.filter { spec ->
            val catOk = when (selectedCategory) {
                "Tout" -> true
                "Favoris" -> spec.id in favoriteIds
                "Léa", "Presets", "Chaînes" -> false
                else -> spec.category.equals(selectedCategory, ignoreCase = true)
            }
            val qOk = q.isEmpty() ||
                spec.title.lowercase(Locale.ROOT).contains(q) ||
                spec.description.lowercase(Locale.ROOT).contains(q) ||
                spec.category.lowercase(Locale.ROOT).contains(q)
            catOk && qOk
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "26 · Quick Actions",
            subtitle = "LANCEUR INTELLIGENT, FAVORIS, PRESETS & WORKFLOWS LÉA",
            onBack = onBack,
            moduleActions = listOf(
                StudioModuleAction(
                    id = "quick_actions_options",
                    label = "Options UAO",
                    icon = Icons.Default.Tune,
                    onClick = onOpenOptions,
                    animatedKind = StudioActionAnimatedKind.GEAR,
                    testTag = "quick_actions_options_button"
                )
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Live context card (track + metrics + RAM + active job jump)
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                        .testTag("quick_actions_context_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.GraphicEq,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeTrack?.displayName ?: "Aucune piste active",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (activeTrack != null) {
                                            "${activeTrack.format.uppercase(Locale.ROOT)} · ${activeTrack.sampleRate / 1000} kHz · ${activeTrack.channels}ch"
                                        } else {
                                            "Sélectionnez une piste dans la Bibliothèque"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            TextButton(
                                onClick = onChangeTrack,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(if (activeTrack == null) "Choisir" else "Changer")
                            }
                        }

                        // Compact telemetry pills
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val lufsVal = latestAnalysis?.lufsIntegrated ?: activeTrack?.lastLufs
                            val tpVal = latestAnalysis?.truePeakDbtp ?: activeTrack?.lastTruePeakDb
                            val drVal = latestAnalysis?.crestFactorDb
                            item {
                                ContextStatPill(
                                    label = "LUFS",
                                    value = lufsVal?.let { "%.1f".format(Locale.US, it) } ?: "—"
                                )
                            }
                            item {
                                ContextStatPill(
                                    label = "Peak",
                                    value = tpVal?.let { "%.1f dB".format(Locale.US, it) } ?: "—"
                                )
                            }
                            item {
                                ContextStatPill(
                                    label = "Crête/DR",
                                    value = drVal?.let { "%.1f dB".format(Locale.US, it) } ?: "—"
                                )
                            }
                            item {
                                ContextStatPill(
                                    label = "RAM libre",
                                    value = "${hw.availableRamMb} Mo"
                                )
                            }
                            item {
                                ContextStatPill(
                                    label = "Presets V10",
                                    value = "${v10Presets.size}"
                                )
                            }
                        }

                        // Active job jump-to-module banner
                        if (activeJob.running) {
                            val jobModule = activeJob.resolvedModule()
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Travail en cours : ${activeJob.moduleTitle.ifBlank { "Traitement DSP" }}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                            Text(
                                                "${activeJob.stage.ifBlank { "Exécution…" }} · ${(activeJob.progress * 100).toInt()} %",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                            )
                                        }
                                        if (jobModule != null) {
                                            Button(
                                                onClick = { onOpenModule(jobModule) },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("quick_actions_open_active_job")
                                            ) {
                                                Text("Ouvrir")
                                            }
                                        }
                                    }
                                    LinearProgressIndicator(
                                        progress = { activeJob.progress.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Search bar + category chips
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Rechercher une action, un preset ou un workflow Léa…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (search.isNotEmpty()) {
                            IconButton(
                                onClick = { search = "" },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = "Effacer la recherche")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_actions_search_input")
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("quick_actions_cat_${cat.lowercase(Locale.ROOT)}")
                        )
                    }
                }
            }

            // 3. Smart Recommendations
            if (selectedCategory == "Tout" && recommendations.isNotEmpty()) {
                item {
                    Text(
                        "RECOMMANDATIONS INTELLIGENTES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(recommendations, key = { it.actionId }) { rec ->
                            val spec = QuickActionsCenter.allActions.firstOrNull { it.id == rec.actionId }
                            if (spec != null) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier
                                        .width(240.dp)
                                        .clickable {
                                            QuickActionsCenter.recordUsage(
                                                context,
                                                spec,
                                                activeTrack?.displayName ?: "Studio"
                                            )
                                            history = QuickActionsCenter.loadHistory(context)
                                            onOpenModule(spec.targetModule)
                                        }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Lightbulb,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                rec.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            rec.reason,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3a. Saved workflows created from Live Mode
            if (liveWorkflows.isNotEmpty() && (selectedCategory == "Tout" || selectedCategory == "Chaînes" || selectedCategory == "Workflow")) {
                item {
                    Text(
                        "WORKFLOWS LIVE (${liveWorkflows.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(liveWorkflows, key = { it.id }) { wf ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .width(260.dp)
                                    .border(1.dp, com.example.ui.theme.NominalGreen.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                    .testTag("qa_live_wf_${wf.id}")
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(wf.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(wf.buildSummaryLine(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Button(
                                        onClick = { onApplyLeaWorkflow(wf.toLeaWorkflowPlan()) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) { Text("Exécuter Workflow") }
                                }
                            }
                        }
                    }
                }
            }

            // 3b. 1-Tap Multi-Module Chains
            if (selectedCategory == "Tout" || selectedCategory == "Chaînes") {
                val q = search.trim().lowercase(Locale.ROOT)
                val chains = QuickActionsCenter.quickWorkflowChains().filter { c ->
                    q.isEmpty() ||
                        c.title.lowercase(Locale.ROOT).contains(q) ||
                        c.subtitle.lowercase(Locale.ROOT).contains(q) ||
                        c.steps.any { it.title.lowercase(Locale.ROOT).contains(q) }
                }
                if (chains.isNotEmpty()) {
                    item {
                        Text(
                            "CHAÎNES MULTI-MODULES (1 CLIC)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(chains, key = { it.id }) { chain ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .width(270.dp)
                                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                        .testTag("qa_chain_${chain.id}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                chain.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer
                                            ) {
                                                Text(
                                                    chain.category,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            chain.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            chain.steps.joinToString(" → ") { it.shortTitle },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Button(
                                            onClick = {
                                                if (chain.runsAutoHq && onRunAutoHq != null) {
                                                    onRunAutoHq()
                                                } else {
                                                    chain.steps.firstOrNull()?.let(onOpenModule)
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp)
                                                .testTag("qa_chain_launch_${chain.id}")
                                        ) {
                                            Icon(
                                                if (chain.runsAutoHq) Icons.Default.AutoAwesome else Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (chain.runsAutoHq && onRunAutoHq != null) "Auto-HQ 1 clic" else "Démarrer")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Léa Calculated Workflows (visible in Tout & Léa)
            if (selectedCategory == "Tout" || selectedCategory == "Léa") {
                item {
                    Text(
                        "WORKFLOWS CALCULÉS PAR LÉA (1 CLIC)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                val visiblePlans = if (selectedCategory == "Léa") leaPlans else leaPlans.take(2)
                items(visiblePlans.size, key = { "qa_${visiblePlans[it].id}" }) { idx ->
                    LeaWorkflowPlanCard(
                        plan = visiblePlans[idx],
                        onApplyWorkflow = onApplyLeaWorkflow,
                        initiallyExpanded = selectedCategory == "Léa" && idx == 0
                    )
                }
            }

            // 5. V10 Preset Quick Launchers (visible in Tout & Presets)
            if (selectedCategory == "Tout" || selectedCategory == "Presets") {
                val q = search.trim().lowercase(Locale.ROOT)
                val shownPresets = v10Presets.filter {
                    q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) || it.description.lowercase(Locale.ROOT).contains(q)
                }
                item {
                    Text(
                        "PRÉRÉGLAGES RAPIDES MASTERING V10 (${shownPresets.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(shownPresets, key = { it.id }) { p ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .width(190.dp)
                                    .clickable { onOpenModule(ModuleType.MASTER) }
                                    .testTag("qa_preset_${p.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        p.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${p.targetLufs} LUFS · ${p.targetTruePeakDbtp} dBTP · ${p.nodes.size} modules",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        p.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 6. All Quick Actions Grid/List
            if (filteredActions.isNotEmpty()) {
                item {
                    Text(
                        "ACTIONS RAPIDES (${filteredActions.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(filteredActions, key = { it.id }) { spec ->
                    val isFav = spec.id in favoriteIds
                    val (hwOk, badge) = QuickActionsCenter.engineCapabilityBadge(context, spec)
                    val compatible = QuickActionsCenter.isCompatible(spec, activeTrack)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                            .clickable(enabled = hwOk) {
                                QuickActionsCenter.recordUsage(
                                    context,
                                    spec,
                                    activeTrack?.displayName ?: "Studio"
                                )
                                history = QuickActionsCenter.loadHistory(context)
                                onOpenModule(spec.targetModule)
                            }
                            .testTag("qa_action_${spec.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isFav) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isFav) Icons.Default.Star else Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = if (isFav) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        spec.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant
                                    ) {
                                        Text(
                                            spec.category,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    spec.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "$badge · ${if (compatible) "Compatible" else "WAV/FLAC requis"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (hwOk && compatible) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error
                                )
                            }
                            IconButton(
                                onClick = { favoriteIds = QuickActionsCenter.toggleFavorite(context, spec.id) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("qa_fav_${spec.id}")
                            ) {
                                Icon(
                                    imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = if (isFav) "Retirer des favoris" else "Ajouter aux favoris",
                                    tint = if (isFav) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 7. Recent Usage History
            if (selectedCategory == "Tout" && history.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "UTILISÉS RÉCEMMENT",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = {
                                QuickActionsCenter.clearHistory(context)
                                history = emptyList()
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("qa_clear_history_button")
                        ) {
                            Text("Effacer")
                        }
                    }
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(history.take(8)) { entry ->
                            val spec = QuickActionsCenter.allActions.firstOrNull { it.id == entry.actionId }
                            AssistChip(
                                onClick = { spec?.let { onOpenModule(it.targetModule) } },
                                leadingIcon = { Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("${entry.title} · ${entry.trackName.take(14)}", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            }

            item {
                ModuleInterconnectStrip(
                    targets = listOf(
                        ModuleType.ANALYZE to "Analyze",
                        ModuleType.CLEANING to "Cleaning",
                        ModuleType.MASTER to "Master V9",
                        ModuleType.ENHANCE to "Enhance",
                        ModuleType.AUDIO_EDITOR to "Editor",
                        ModuleType.FX_RACK to "FX Rack",
                        ModuleType.AI_CREATIVE to "Centre IA",
                        ModuleType.EXPORT to "Export",
                        ModuleType.REPORTS to "Rapports"
                    ),
                    onOpenModule = onOpenModule
                )
            }
        }
    }
}

@Composable
private fun ContextStatPill(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
