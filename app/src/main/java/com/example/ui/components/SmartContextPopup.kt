package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.ai.AIProviderManager
import com.example.core.ai.LocalLlmRuntimeEngine
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import com.example.core.playback.PlaybackState
import com.example.ui.ActiveJobState
import com.example.ui.theme.NominalGreen
import com.example.ui.theme.PeakAmber
import com.example.ui.theme.UaoThemeId
import java.io.File
import java.util.Locale
import kotlin.math.abs

enum class SmartTone { NOMINAL, INFO, WARNING, ERROR }

enum class SmartContextActionId {
    RETRY_PLAYBACK,
    CANCEL_JOB,
    ANALYZE,
    AUTO_CLEAN,
    AUTO_MASTER,
    COMPARE_AB,
    AUTOPILOT_DIN,
    EXPORT,
    FULLSCREEN_PLAYER,
    AI_CENTER,
    LLM_CENTER,
    OPTIONS,
    TOGGLE_MONOCHROME,
    PRESETS,
    AUDIO_EDITOR,
    VOCAL_STUDIO,
    QUICK_ACTIONS
}

data class SmartReadinessCheck(
    val label: String,
    val ok: Boolean,
    val detail: String
)

data class SmartContextAction(
    val id: SmartContextActionId,
    val label: String,
    val subtitle: String,
    val primary: Boolean = false
)

data class SmartContextSnapshot(
    val contextLabel: String,
    val headline: String,
    val tone: SmartTone,
    val details: List<String>,
    val readiness: List<SmartReadinessCheck>,
    val actions: List<SmartContextAction>
)

/**
 * Pure Kotlin contextual advisor used by [SmartContextPopupDialog] and unit tests.
 * Zero mock data: grounded strictly in real active track, analysis metrics, playback state, and job state.
 */
object SmartContextAdvisor {

    fun buildSnapshot(
        activeModule: ModuleType?,
        activeTrack: AudioTrackItem?,
        analysis: AnalysisResult?,
        playback: PlaybackState,
        activeJob: ActiveJobState,
        selectedTheme: UaoThemeId,
        fileExistsOverride: Boolean? = null,
        aiModeLabel: String = "IA hors ligne"
    ): SmartContextSnapshot {
        val contextLabel = activeModule?.title ?: "Vue Studio"
        val matchingAnalysis = if (activeTrack == null) {
            analysis
        } else {
            analysis?.takeIf {
                it.filePath == activeTrack.filePath ||
                    it.sha256.equals(activeTrack.sha256, ignoreCase = true)
            }
        }
        val fileExists = fileExistsOverride ?: (activeTrack != null && runCatching { File(activeTrack.filePath).exists() }.getOrDefault(false))

        val readiness = buildList {
            add(
                SmartReadinessCheck(
                    label = "Fichier",
                    ok = fileExists,
                    detail = if (fileExists) "Accessible" else if (activeTrack == null) "Aucune piste" else "Introuvable"
                )
            )
            add(
                SmartReadinessCheck(
                    label = "Analyse",
                    ok = matchingAnalysis != null,
                    detail = if (matchingAnalysis != null) "BS.1770 prête" else "À lancer"
                )
            )
            add(
                SmartReadinessCheck(
                    label = "Audio",
                    ok = playback.error == null,
                    detail = when {
                        playback.error != null -> "Erreur"
                        playback.isPreparing -> "Préparation…"
                        playback.usingCompatibilityDecode -> "Compat 16-bit"
                        playback.isPlaying -> "Lecture active"
                        else -> "Prêt"
                    }
                )
            )
            add(
                SmartReadinessCheck(
                    label = "IA",
                    ok = true,
                    detail = aiModeLabel
                )
            )
        }

        val details = mutableListOf<String>()
        val actions = mutableListOf<SmartContextAction>()
        var tone = SmartTone.NOMINAL
        val headline: String

        when {
            playback.error != null -> {
                tone = SmartTone.ERROR
                headline = "Problème de lecture détecté"
                details.add(playback.error)
                details.add("Appuyez sur Réessayer pour relancer avec le décodeur de compatibilité 16-bit.")
                actions.add(SmartContextAction(SmartContextActionId.RETRY_PLAYBACK, "Réessayer lecture", "Mode compatible", primary = true))
            }
            activeJob.running -> {
                tone = SmartTone.INFO
                val pct = (activeJob.progress * 100).toInt().coerceIn(0, 100)
                headline = "Traitement en cours ($pct %)"
                details.add("${activeJob.moduleTitle.ifBlank { "Workflow UAO" }} — ${activeJob.stage.ifBlank { "Exécution…" }}")
                details.add("Vous pouvez continuer à ajuster le volume ou annuler proprement le job.")
                actions.add(SmartContextAction(SmartContextActionId.CANCEL_JOB, "Arrêter le job", "Annulation sûre", primary = true))
            }
            activeTrack == null -> {
                tone = SmartTone.INFO
                headline = "Aucune piste active"
                details.add("Importez ou sélectionnez un fichier audio pour activer le diagnostic et les actions IA.")
                actions.add(SmartContextAction(SmartContextActionId.AUTOPILOT_DIN, "Autopilot DIN", "Assistant guidé", primary = true))
            }
            !fileExists -> {
                tone = SmartTone.ERROR
                headline = "Fichier source inaccessible"
                details.add("Le chemin de « ${activeTrack.displayName} » n'est plus présent sur le stockage.")
            }
            matchingAnalysis == null -> {
                tone = SmartTone.WARNING
                headline = "Analyse recommandée"
                details.add("Mesurez LUFS, True Peak, clipping et silences réels avant d'appliquer un traitement.")
                actions.add(SmartContextAction(SmartContextActionId.ANALYZE, "Analyser maintenant", "Diagnostic BS.1770", primary = true))
            }
            matchingAnalysis.clippingSamples > 0 -> {
                tone = SmartTone.WARNING
                headline = "Clipping détecté (${matchingAnalysis.clippingSamples} éch.)"
                details.add("Réparez les crêtes saturées avec Auto-Clean IA avant de normaliser ou masteriser.")
                details.add("Actuel : ${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS · TP ${"%.1f".format(Locale.US, matchingAnalysis.truePeakDbtp)} dBTP.")
                actions.add(SmartContextAction(SmartContextActionId.AUTO_CLEAN, "Auto-Clean IA", "Réparer le clipping", primary = true))
                actions.add(SmartContextAction(SmartContextActionId.AUTO_MASTER, "Auto-Master V9", "Cible streaming"))
            }
            matchingAnalysis.truePeakDbtp > -0.8 -> {
                tone = SmartTone.WARNING
                headline = "True Peak proche de 0 dB (${"%.1f".format(Locale.US, matchingAnalysis.truePeakDbtp)} dBTP)"
                details.add("Un plafond à -1.0 dBTP évite la distorsion après compression MP3/AAC/Opus.")
                actions.add(SmartContextAction(SmartContextActionId.AUTO_MASTER, "Auto-Master -1 dBTP", "Sécuriser les crêtes", primary = true))
            }
            matchingAnalysis.lufsIntegrated < -20.0 -> {
                tone = SmartTone.INFO
                headline = "Niveau sonore faible (${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS)"
                details.add("Auto-Master V9 peut remonter la loudness vers -14 LUFS sans écraser la dynamique.")
                actions.add(SmartContextAction(SmartContextActionId.AUTO_MASTER, "Normaliser IA", "Vers -14 LUFS", primary = true))
            }
            else -> {
                tone = SmartTone.NOMINAL
                headline = "Signal équilibré et prêt"
                details.add("${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS · TP ${"%.1f".format(Locale.US, matchingAnalysis.truePeakDbtp)} dBTP · 0 clipping.")
                actions.add(SmartContextAction(SmartContextActionId.EXPORT, "Exporter Master", "FLAC / WAV / AAC", primary = true))
                actions.add(SmartContextAction(SmartContextActionId.COMPARE_AB, "Comparer A/B", "Écoute compensée"))
            }
        }

        if (playback.usingCompatibilityDecode) {
            details.add("Lecture active en mode décodage compatibilité 16-bit PCM pour un son stable.")
        }

        // Fill remaining contextual actions without duplicates
        fun addIfMissing(id: SmartContextActionId, label: String, subtitle: String) {
            if (actions.none { it.id == id } && actions.size < 6) {
                actions.add(SmartContextAction(id, label, subtitle))
            }
        }

        // Module-aware contextual actions injected after primary telemetry recommendation
        when (activeModule) {
            ModuleType.MASTER, ModuleType.ENHANCE -> {
                addIfMissing(SmartContextActionId.PRESETS, "Presets · Aperçu A/B", "Comparer avant d'appliquer")
                addIfMissing(SmartContextActionId.COMPARE_AB, "Comparer A/B", "Écoute compensée")
            }
            ModuleType.CLEANING -> {
                addIfMissing(SmartContextActionId.AUTO_MASTER, "Master V9 IA", "Enchaîner après clean")
                addIfMissing(SmartContextActionId.PRESETS, "Presets Cleaning", "De-Hum / Podcast")
            }
            ModuleType.VOCAL_STUDIO, ModuleType.MIDI_STUDIO -> {
                addIfMissing(SmartContextActionId.AUDIO_EDITOR, "Éditeur Audio", "Découpe & fades")
                addIfMissing(SmartContextActionId.AUTO_CLEAN, "Cleaning IA", "Préparer la prise")
            }
            ModuleType.AUDIO_EDITOR, ModuleType.SAMPLE_STUDIO -> {
                addIfMissing(SmartContextActionId.VOCAL_STUDIO, "Studio Vocal", "Stems HPSS / Voix")
                addIfMissing(SmartContextActionId.EXPORT, "Exporter", "WAV / FLAC / AAC")
            }
            ModuleType.EXPORT, ModuleType.BATCH -> {
                addIfMissing(SmartContextActionId.PRESETS, "Presets Export", "WAV / FLAC / MP3")
                addIfMissing(SmartContextActionId.COMPARE_AB, "Comparer A/B", "Contrôle final")
            }
            else -> {}
        }

        if (activeTrack != null) {
            addIfMissing(SmartContextActionId.ANALYZE, "Analyser", "BS.1770 / FFT")
            addIfMissing(SmartContextActionId.AUTO_CLEAN, "Cleaning IA", "Réglages auto")
            addIfMissing(SmartContextActionId.AUTO_MASTER, "Master V9 IA", "Plan streaming")
            addIfMissing(SmartContextActionId.FULLSCREEN_PLAYER, "Lecteur complet", "Cover / Liste / Détail")
        }
        addIfMissing(SmartContextActionId.QUICK_ACTIONS, "Actions Rapides", "Centre contextuel")
        addIfMissing(SmartContextActionId.AUTOPILOT_DIN, "Autopilot DIN", "Chaîne complète")
        addIfMissing(SmartContextActionId.AI_CENTER, "Centre IA", "Fournisseurs & règles")
        addIfMissing(SmartContextActionId.LLM_CENTER, "Centre LLM", "GGUF local")
        addIfMissing(
            SmartContextActionId.TOGGLE_MONOCHROME,
            if (selectedTheme.isMonochrome) "Thème Couleur" else "Thème Monochrome",
            "Confort visuel"
        )
        addIfMissing(SmartContextActionId.OPTIONS, "Options UAO", "Audio & thèmes")

        return SmartContextSnapshot(
            contextLabel = contextLabel,
            headline = headline,
            tone = tone,
            details = details,
            readiness = readiness,
            actions = actions.take(6)
        )
    }
}

@Composable
fun SmartContextPopupDialog(
    activeModule: ModuleType?,
    activeTrack: AudioTrackItem?,
    latestAnalysis: AnalysisResult?,
    playback: PlaybackState,
    activeJob: ActiveJobState,
    selectedTheme: UaoThemeId,
    animatedIconsEnabled: Boolean,
    onDismiss: () -> Unit,
    onTogglePause: () -> Unit,
    onSkipDelta: (Int) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onRetryPlayback: () -> Unit,
    onCancelJob: () -> Unit,
    onRunAnalyze: () -> Unit,
    onRunAutoClean: () -> Unit,
    onRunAutoMaster: () -> Unit,
    onOpenModule: (ModuleType) -> Unit,
    onOpenAutopilot: () -> Unit,
    onOpenAiCenter: () -> Unit,
    onOpenLlmCenter: () -> Unit,
    onOpenFullscreenPlayer: () -> Unit,
    onOpenOptions: () -> Unit,
    onSelectTheme: (UaoThemeId) -> Unit,
    onSetAnimatedIcons: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val aiModeLabel = remember {
        when {
            LocalLlmRuntimeEngine.isModelLoaded() -> "GGUF local"
            runCatching {
                AIProviderManager.listProviders(context).any { it.enabled && AIProviderManager.isProviderReady(context, it) }
            }.getOrDefault(false) -> "API hybride"
            else -> "100 % hors ligne"
        }
    }
    val snapshot = remember(activeModule, activeTrack?.id, latestAnalysis?.analyzedAt, playback.error, playback.isPreparing, playback.usingCompatibilityDecode, playback.isPlaying, activeJob.running, activeJob.progress, selectedTheme, aiModeLabel) {
        SmartContextAdvisor.buildSnapshot(
            activeModule = activeModule,
            activeTrack = activeTrack,
            analysis = latestAnalysis,
            playback = playback,
            activeJob = activeJob,
            selectedTheme = selectedTheme,
            aiModeLabel = aiModeLabel
        )
    }

    var preMuteVolume by remember { mutableFloatStateOf(if (playback.volume > 0.05f) playback.volume else 0.8f) }

    val toneColor = when (snapshot.tone) {
        SmartTone.NOMINAL -> NominalGreen
        SmartTone.INFO -> MaterialTheme.colorScheme.primary
        SmartTone.WARNING -> PeakAmber
        SmartTone.ERROR -> MaterialTheme.colorScheme.error
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .heightIn(max = 700.dp)
                .border(1.dp, toneColor.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                .testTag("smart_context_popup_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(toneColor.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedAiSparkleIcon(
                                tint = toneColor,
                                size = 20.dp,
                                contentDescription = null
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Popup intelligent",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${snapshot.contextLabel} · ${activeTrack?.displayName ?: "Aucune piste"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("smart_popup_close")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer le popup intelligent")
                    }
                }

                // Diagnosis Card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = toneColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, toneColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            snapshot.headline,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        snapshot.details.forEach { line ->
                            Text(
                                "• $line",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Workflow Readiness Pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    snapshot.readiness.forEach { chk ->
                        val c = if (chk.ok) NominalGreen else PeakAmber
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    chk.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                                Text(
                                    chk.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (chk.ok) c else MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Audio Comfort Controls (smooth, zero-pop volume slider)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().testTag("smart_popup_audio_comfort")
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Text(
                                    "Confort d'écoute",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (playback.isPreparing) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Text("Chargement…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            } else if (playback.usingCompatibilityDecode) {
                                Text("Mode 16-bit stable", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }

                        // Volume Slider + Mute
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val isMuted = playback.volume <= 0.01f
                            IconButton(
                                onClick = {
                                    if (isMuted) {
                                        onVolumeChange(preMuteVolume.coerceIn(0.2f, 1f))
                                    } else {
                                        preMuteVolume = playback.volume
                                        onVolumeChange(0f)
                                    }
                                },
                                modifier = Modifier.size(48.dp).testTag("smart_popup_mute_button")
                            ) {
                                Icon(
                                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = if (isMuted) "Rétablir le son" else "Couper le son"
                                )
                            }
                            Slider(
                                value = playback.volume.coerceIn(0f, 1f),
                                onValueChange = onVolumeChange,
                                modifier = Modifier.weight(1f).testTag("smart_popup_volume_slider")
                            )
                            Text(
                                "${(playback.volume * 100).toInt()} %",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.width(42.dp)
                            )
                        }

                        // Transport + Speed Chips
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onSkipDelta(-10_000) },
                                    enabled = activeTrack != null || playback.activePath != null,
                                    modifier = Modifier.size(48.dp).testTag("smart_popup_back_10")
                                ) {
                                    Icon(Icons.Default.Replay10, contentDescription = "Reculer de 10 secondes")
                                }
                                FilledIconButton(
                                    onClick = onTogglePause,
                                    enabled = activeTrack != null || playback.activePath != null,
                                    modifier = Modifier.size(48.dp).testTag("smart_popup_play_pause")
                                ) {
                                    Icon(
                                        imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (playback.isPlaying) "Pause" else "Lecture"
                                    )
                                }
                                IconButton(
                                    onClick = { onSkipDelta(10_000) },
                                    enabled = activeTrack != null || playback.activePath != null,
                                    modifier = Modifier.size(48.dp).testTag("smart_popup_fwd_10")
                                ) {
                                    Icon(Icons.Default.Forward10, contentDescription = "Avancer de 10 secondes")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(0.75f to "0.75×", 1.0f to "1×", 1.25f to "1.25×").forEach { (spd, lbl) ->
                                    val selected = abs(playback.playbackSpeed - spd) < 0.05f
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onSelectSpeed(spd) },
                                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 1-Tap Smart Actions Grid
                Text(
                    "Actions recommandées",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )

                val actionRows = snapshot.actions.chunked(2)
                actionRows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { action ->
                            val icon = smartActionIcon(action.id)
                            val onTap: () -> Unit = {
                                when (action.id) {
                                    SmartContextActionId.RETRY_PLAYBACK -> { onRetryPlayback(); onDismiss() }
                                    SmartContextActionId.CANCEL_JOB -> { onCancelJob(); onDismiss() }
                                    SmartContextActionId.ANALYZE -> { onDismiss(); onRunAnalyze() }
                                    SmartContextActionId.AUTO_CLEAN -> { onDismiss(); onRunAutoClean() }
                                    SmartContextActionId.AUTO_MASTER -> { onDismiss(); onRunAutoMaster() }
                                    SmartContextActionId.COMPARE_AB -> { onDismiss(); onOpenModule(ModuleType.COMPARE) }
                                    SmartContextActionId.AUTOPILOT_DIN -> { onDismiss(); onOpenAutopilot() }
                                    SmartContextActionId.EXPORT -> { onDismiss(); onOpenModule(ModuleType.EXPORT) }
                                    SmartContextActionId.FULLSCREEN_PLAYER -> { onDismiss(); onOpenFullscreenPlayer() }
                                    SmartContextActionId.AI_CENTER -> { onDismiss(); onOpenAiCenter() }
                                    SmartContextActionId.LLM_CENTER -> { onDismiss(); onOpenLlmCenter() }
                                    SmartContextActionId.OPTIONS -> { onDismiss(); onOpenOptions() }
                                    SmartContextActionId.TOGGLE_MONOCHROME -> {
                                        val next = if (selectedTheme.isMonochrome) UaoThemeId.DARK_STUDIO else UaoThemeId.MONOCHROME_OLED
                                        onSelectTheme(next)
                                    }
                                    SmartContextActionId.PRESETS -> { onDismiss(); onOpenModule(ModuleType.PRESETS) }
                                    SmartContextActionId.AUDIO_EDITOR -> { onDismiss(); onOpenModule(ModuleType.AUDIO_EDITOR) }
                                    SmartContextActionId.VOCAL_STUDIO -> { onDismiss(); onOpenModule(ModuleType.VOCAL_STUDIO) }
                                    SmartContextActionId.QUICK_ACTIONS -> { onDismiss(); onOpenModule(ModuleType.QUICK_ACTIONS) }
                                }
                            }
                            if (action.primary) {
                                Button(
                                    onClick = onTap,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp)
                                        .testTag("smart_popup_action_${action.id.name.lowercase()}"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Column {
                                            Text(action.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(action.subtitle, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onTap,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 56.dp)
                                        .testTag("smart_popup_action_${action.id.name.lowercase()}"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Column {
                                            Text(action.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(action.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                // Quick Visual Comfort Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Icônes animées",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(
                        checked = animatedIconsEnabled,
                        onCheckedChange = onSetAnimatedIcons,
                        modifier = Modifier.testTag("smart_popup_animated_icons_switch")
                    )
                }
            }
        }
    }
}

private fun smartActionIcon(id: SmartContextActionId): ImageVector = when (id) {
    SmartContextActionId.RETRY_PLAYBACK -> Icons.Default.Refresh
    SmartContextActionId.CANCEL_JOB -> Icons.Default.StopCircle
    SmartContextActionId.ANALYZE -> Icons.Default.Analytics
    SmartContextActionId.AUTO_CLEAN -> Icons.Default.CleaningServices
    SmartContextActionId.AUTO_MASTER -> Icons.Default.Tune
    SmartContextActionId.COMPARE_AB -> Icons.AutoMirrored.Filled.CompareArrows
    SmartContextActionId.AUTOPILOT_DIN -> Icons.Default.RocketLaunch
    SmartContextActionId.EXPORT -> Icons.Default.Upload
    SmartContextActionId.FULLSCREEN_PLAYER -> Icons.Default.PlayCircle
    SmartContextActionId.AI_CENTER -> Icons.Default.Hub
    SmartContextActionId.LLM_CENTER -> Icons.Default.Memory
    SmartContextActionId.OPTIONS -> Icons.Default.Settings
    SmartContextActionId.TOGGLE_MONOCHROME -> Icons.Default.Contrast
    SmartContextActionId.PRESETS -> Icons.Default.Bookmarks
    SmartContextActionId.AUDIO_EDITOR -> Icons.Default.ContentCut
    SmartContextActionId.VOCAL_STUDIO -> Icons.Default.Mic
    SmartContextActionId.QUICK_ACTIONS -> Icons.Default.Bolt
}
