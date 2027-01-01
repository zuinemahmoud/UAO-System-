package com.example.core.library

import android.content.Context
import androidx.core.content.edit
import com.example.core.intelligence.AudioIntelligenceReport
import com.example.core.models.AnalysisResult
import com.example.core.models.AudioTrackItem
import com.example.core.models.ModuleType
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class QuickActionSpec(
    val id: String,
    val title: String,
    val category: String,
    val targetModule: ModuleType,
    val compatibleFormats: String,
    val prerequisites: String,
    val supportsBatch: Boolean,
    val requiresConfirmation: Boolean,
    val description: String
)

data class AiQuickActionRecommendation(
    val actionId: String,
    val title: String,
    val reason: String,
    val requiresConfirmation: Boolean,
    val basedOnNumericMetricsOnly: Boolean = true
)

data class QuickActionHistoryEntry(
    val actionId: String,
    val title: String,
    val trackName: String,
    val timestampMs: Long
)

enum class WorkspaceTarget(val id: String, val label: String) {
    LIBRARY("library", "Bibliothèque"),
    STUDIO("studio", "Studio")
}

data class ManagedQuickAction(
    val spec: QuickActionSpec,
    val isFavorite: Boolean,
    val isVisible: Boolean,
    val capabilityLabel: String,
    val hardwareCompatible: Boolean
)

data class QuickWorkflowChain(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val steps: List<ModuleType>,
    val runsAutoHq: Boolean = false
)

/**
 * V9 Quick Actions Center Registry & Contextual AI Recommender.
 * Every action maps strictly to an existing real UAO module/engine — zero decorative placeholders.
 * Supports separate customizable action lists for Bibliothèque vs Studio.
 */
object QuickActionsCenter {

    private const val PREFS = "uao_v9_quick_actions"
    private const val KEY_FAVORITES = "favorite_actions_json"
    private const val KEY_HISTORY = "action_history_json"
    private const val KEY_ORDER_PREFIX = "workspace_order_"
    private const val KEY_HIDDEN_PREFIX = "workspace_hidden_"

    private val defaultLibraryOrder = listOf(
        "analyze", "fingerprint", "metadata", "cover_editor",
        "compare", "convert", "duplicate_scan", "track_identify",
        "generate_report", "mastering", "clean_restore", "enhance_clarity",
        "batch_queue", "presets_vault", "watermark", "chromaprint",
        "midi_extract", "vocal_stems", "audio_editor", "sample_studio",
        "fx_rack", "live_console", "visualizer_studio", "project_manager",
        "soundcloud_prep", "ai_assistant", "model_manager", "help_wiki_about",
        "quick_actions_hub"
    )

    private val defaultStudioOrder = listOf(
        "analyze", "clean_restore", "mastering", "enhance_clarity",
        "compare", "audio_editor", "vocal_stems", "fx_rack",
        "sample_studio", "midi_extract", "live_console", "convert",
        "batch_queue", "presets_vault", "project_manager", "ai_assistant",
        "model_manager", "cover_editor", "visualizer_studio", "fingerprint",
        "chromaprint", "watermark", "metadata", "track_identify",
        "duplicate_scan", "soundcloud_prep", "generate_report", "help_wiki_about",
        "quick_actions_hub"
    )

    val allActions: List<QuickActionSpec> = listOf(
        QuickActionSpec("analyze", "Analyze", "Core", ModuleType.ANALYZE, "All supported", "None (offline)", true, false, "BS.1770-4 LUFS, True Peak, LRA, FFT spectrum & phase"),
        QuickActionSpec("compare", "Compare A/B", "Core", ModuleType.COMPARE, "All supported", "2+ tracks", false, false, "Loudness-matched A/B/C comparison & delta metrics"),
        QuickActionSpec("ai_assistant", "Smart Assistant", "AI", ModuleType.AI_CREATIVE, "Text / Metrics", "Offline Smart Intel / Optional LAN", false, false, "Offline Smart Intelligence & optional external AI studio"),
        QuickActionSpec("mastering", "Mastering V9", "DSP", ModuleType.MASTER, "WAV, FLAC, MP3, M4A, OGG", "None (creates copy)", true, true, "Adaptive LUFS/TP mastering preserving original"),
        QuickActionSpec("clean_restore", "Clean / Restore", "DSP", ModuleType.CLEANING, "WAV, FLAC, MP3, M4A, OGG", "None (creates copy)", true, true, "DC fix, HPF, de-hum, de-clip, click repair, anti-prominence STFT & gate"),
        QuickActionSpec("enhance_clarity", "Enhance & Clarté", "DSP", ModuleType.ENHANCE, "WAV, FLAC, MP3, M4A, OGG", "None (creates copy)", false, true, "Warmth, presence, clarity shelf, transient punch & exciter"),
        QuickActionSpec("fx_rack", "FX Rack Temps Réel", "DSP", ModuleType.FX_RACK, "WAV, FLAC, MP3, M4A, OGG", "Offline DSP", false, false, "Chaîne EQ, compresseur, reverb, delay & modulation temps réel"),
        QuickActionSpec("convert", "Convert / Export", "Export", ModuleType.EXPORT, "WAV/FLAC/MP3/Opus/AAC", "MediaCodec for AAC", true, true, "Verified transcode with bit-depth & TPDF dither"),
        QuickActionSpec("soundcloud_prep", "SoundCloud Ready", "Export", ModuleType.SOUNDCLOUD, "All supported", "Strict compliance check", false, false, "Contrôle conformité -14 LUFS / -1.0 dBTP & lien officiel"),
        QuickActionSpec("fingerprint", "Fingerprint", "Identity", ModuleType.FINGERPRINT, "All supported", "None (offline)", true, false, "SHA-256 + FFT constellation signature"),
        QuickActionSpec("chromaprint", "Chromaprint FP1", "Identity", ModuleType.FINGERPRINT, "All supported", "None (pure-Kotlin offline)", true, false, "FP1 chroma/Haar fingerprint & duplicate check"),
        QuickActionSpec("watermark", "Watermark", "Identity", ModuleType.WATERMARK, "WAV, FLAC (copy)", "Keystore HMAC secret", false, true, "16.2 kHz BPSK embed/detect & overwrite guard"),
        QuickActionSpec("metadata", "Metadata Editor", "Identity", ModuleType.METADATA, "FLAC, MP3, WAV, OGG, M4A*", "Sidecar for M4A/APE", true, true, "Multi-container tag edit with unknown-tag preservation"),
        QuickActionSpec("cover_editor", "Cover Editor", "Media", ModuleType.COVER_STUDIO, "Images + Audio", "Photo Picker / SAF", false, false, "Layers, procedural patterns, typography & PNG export"),
        QuickActionSpec("visualizer_studio", "Visualizer Studio", "Media", ModuleType.VISUALIZER_STUDIO, "All supported", "Offline DSP", false, false, "Spectre, phase stéréo, vecteurs & rendu visuel réactif"),
        QuickActionSpec("track_identify", "Track Identification", "Identity", ModuleType.METADATA, "All supported", "Consent + network", false, false, "MusicBrainz WS/2 & AcoustID v2 lookup"),
        QuickActionSpec("duplicate_scan", "Duplicate Detection", "Identity", ModuleType.FINGERPRINT, "Library tracks", "2+ tracks", true, false, "Exact SHA-256 & acoustic similarity scan"),
        QuickActionSpec("generate_report", "Generate Report", "Reports", ModuleType.REPORTS, "All analyzed", "Analysis run", false, false, "JSON, TXT & multi-page PDF dossier"),
        QuickActionSpec("batch_queue", "Batch Processing", "Workflow", ModuleType.BATCH, "All supported", "1+ tracks", true, true, "Sequential adaptive-RAM queue with isolated errors"),
        QuickActionSpec("presets_vault", "Presets Vault", "Presets", ModuleType.PRESETS, "JSON Presets", "None (offline)", false, false, "Préréglages Clean/Master/Export, diff A/B & import/export"),
        QuickActionSpec("project_manager", "Gestionnaire Projets", "Workflow", ModuleType.PROJECT_MANAGER, "Studio Projects", "Local DB", false, false, "Sessions, snapshots, notes de mixage & reprise rapide"),
        QuickActionSpec("quick_actions_hub", "Actions Rapides", "Workflow", ModuleType.QUICK_ACTIONS, "All modules", "None (offline)", false, false, "Hub intelligent favoris, chaînes 1-clic & workflows Léa"),
        QuickActionSpec("midi_extract", "Audio-to-MIDI", "Creative", ModuleType.MIDI_STUDIO, "WAV, FLAC, MP3, M4A", "Bundled Basic Pitch LiteRT", false, true, "Polyphonic transcription & piano roll"),
        QuickActionSpec("vocal_stems", "Vocal & 4-Stem DSP", "Creative", ModuleType.VOCAL_STUDIO, "WAV, FLAC, MP3, M4A", "Offline DSP", false, true, "HPSS/Mid-Side stem split & vocal chain"),
        QuickActionSpec("audio_editor", "Audio Editor", "Creative", ModuleType.AUDIO_EDITOR, "WAV, FLAC, MP3, M4A", "Non-destructive copy", false, true, "Trim, split, fades, gain & édition waveform précise"),
        QuickActionSpec("sample_studio", "Sample Studio", "Creative", ModuleType.SAMPLE_STUDIO, "WAV, FLAC, MP3, M4A", "Offline DSP", false, false, "Découpe transients, pitch/stretch & pads de slicing"),
        QuickActionSpec("live_console", "Console LIVE", "Creative", ModuleType.LIVE_CONSOLE, "WAV, FLAC, MP3, M4A", "Micro optionnel", false, false, "Monitoring temps réel, routage & performance studio"),
        QuickActionSpec("model_manager", "Modèles IA & LLM", "AI", ModuleType.MODEL_MANAGER, "GGUF / LiteRT", "RAM locale / LAN", false, false, "Inventaire GGUF/BasicPitch, profils RAM & LLM local"),
        QuickActionSpec("help_wiki_about", "Wiki & À propos", "Core", ModuleType.HELP_ABOUT, "Documentation", "Offline", false, false, "Guides modules, architecture UAO & À propos MFTH Studio")
    )

    fun quickWorkflowChains(): List<QuickWorkflowChain> = listOf(
        QuickWorkflowChain(
            id = "chain_auto_hq",
            title = "Auto-Norme Internationale HQ",
            subtitle = "Analyse + Clean + Master -14 LUFS + Export prêt diffusion en 1 clic",
            category = "Master",
            steps = listOf(ModuleType.ANALYZE, ModuleType.CLEANING, ModuleType.MASTER, ModuleType.EXPORT),
            runsAutoHq = true
        ),
        QuickWorkflowChain(
            id = "chain_clean_master",
            title = "Restauration + Master + Compare",
            subtitle = "Corrige les défauts puis lance Master V9 avec écoute A/B égalisée",
            category = "Studio",
            steps = listOf(ModuleType.CLEANING, ModuleType.MASTER, ModuleType.COMPARE)
        ),
        QuickWorkflowChain(
            id = "chain_vocal_pro",
            title = "Chaîne Voix & Mixage",
            subtitle = "Nettoyage, séparation stems vocaux, FX Rack et clarté finale",
            category = "Voix",
            steps = listOf(ModuleType.CLEANING, ModuleType.VOCAL_STUDIO, ModuleType.FX_RACK, ModuleType.ENHANCE)
        ),
        QuickWorkflowChain(
            id = "chain_release_audit",
            title = "Dossier Release & Protection",
            subtitle = "Empreinte acoustique, tags complets, tatouage Watermark et rapport PDF",
            category = "Release",
            steps = listOf(ModuleType.FINGERPRINT, ModuleType.METADATA, ModuleType.WATERMARK, ModuleType.REPORTS)
        ),
        QuickWorkflowChain(
            id = "chain_creative_beat",
            title = "Édition & Extraction Créative",
            subtitle = "Édition waveform, slicing Sample Studio et transcription MIDI",
            category = "Créatif",
            steps = listOf(ModuleType.AUDIO_EDITOR, ModuleType.SAMPLE_STUDIO, ModuleType.MIDI_STUDIO)
        ),
        QuickWorkflowChain(
            id = "chain_podcast_voice",
            title = "Podcast & Voix Express",
            subtitle = "Nettoyage bruit/clics, traitement vocal, mastering -16 LUFS et export",
            category = "Voix",
            steps = listOf(ModuleType.CLEANING, ModuleType.VOCAL_STUDIO, ModuleType.MASTER, ModuleType.EXPORT)
        )
    )

    fun isCompatible(spec: QuickActionSpec, track: AudioTrackItem?): Boolean {
        if (track == null) return true
        return when (spec.id) {
            "watermark" -> track.format.lowercase() in setOf("wav", "flac") || track.filePath.endsWith(".wav", true)
            else -> true
        }
    }

    fun engineCapabilityBadge(context: Context, spec: QuickActionSpec): Pair<Boolean, String> {
        val hw = com.example.core.runtime.HardwareAdaptationEngine.detect(context)
        return when (spec.id) {
            "midi_extract" -> {
                val hasAsset = runCatching { context.assets.open("basicpitch.tflite").close(); true }.getOrDefault(false)
                if (hasAsset) true to "LiteRT prêt (${hw.ramTier.label})"
                else false to "Modèle LiteRT absent"
            }
            "vocal_stems", "batch_queue", "mastering", "enhance_clarity", "fx_rack", "model_manager" ->
                true to "${hw.ramTier.label} (${hw.recommendedMode.label})"
            "ai_assistant" -> true to "Smart Intel hors ligne"
            "soundcloud_prep" -> true to "Conformité -14 LUFS"
            "help_wiki_about" -> true to "Docs & MFTH Studio"
            else -> true to "Natif hors ligne"
        }
    }

    fun loadWorkspaceOrder(context: Context, workspace: WorkspaceTarget): List<String> {
        val fallback = if (workspace == WorkspaceTarget.LIBRARY) defaultLibraryOrder else defaultStudioOrder
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("$KEY_ORDER_PREFIX${workspace.id}", null) ?: return fallback
        val parsed = runCatching {
            val arr = JSONArray(raw)
            buildList { for (i in 0 until arr.length()) add(arr.getString(i)) }
        }.getOrDefault(emptyList())
        val validIds = allActions.map { it.id }.toSet()
        val kept = parsed.filter { it in validIds }.distinct().toMutableList()
        fallback.forEach { if (it !in kept) kept.add(it) }
        return kept
    }

    fun loadHiddenIds(context: Context, workspace: WorkspaceTarget): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("$KEY_HIDDEN_PREFIX${workspace.id}", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildSet { for (i in 0 until arr.length()) add(arr.getString(i)) }
        }.getOrDefault(emptySet())
    }

    fun loadWorkspaceActions(
        context: Context,
        workspace: WorkspaceTarget,
        includeHidden: Boolean = false
    ): List<ManagedQuickAction> {
        val order = loadWorkspaceOrder(context, workspace)
        val hidden = loadHiddenIds(context, workspace)
        val favs = loadFavoriteIds(context)
        val byId = allActions.associateBy { it.id }
        return order.mapNotNull { id ->
            val spec = byId[id] ?: return@mapNotNull null
            val visible = id !in hidden
            if (!includeHidden && !visible) return@mapNotNull null
            val (hwOk, badge) = engineCapabilityBadge(context, spec)
            ManagedQuickAction(
                spec = spec,
                isFavorite = id in favs,
                isVisible = visible,
                capabilityLabel = badge,
                hardwareCompatible = hwOk
            )
        }
    }

    fun moveAction(context: Context, workspace: WorkspaceTarget, actionId: String, delta: Int): List<String> {
        val current = loadWorkspaceOrder(context, workspace).toMutableList()
        val idx = current.indexOf(actionId)
        if (idx < 0) return current
        val target = (idx + delta).coerceIn(0, current.lastIndex)
        if (target == idx) return current
        val removed = current.removeAt(idx)
        current.add(target, removed)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("$KEY_ORDER_PREFIX${workspace.id}", JSONArray(current).toString())
        }
        return current
    }

    fun setActionVisible(context: Context, workspace: WorkspaceTarget, actionId: String, visible: Boolean): Set<String> {
        val current = loadHiddenIds(context, workspace).toMutableSet()
        if (visible) current.remove(actionId) else current.add(actionId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("$KEY_HIDDEN_PREFIX${workspace.id}", JSONArray(current.toList()).toString())
        }
        return current
    }

    fun resetWorkspaceCustomization(context: Context, workspace: WorkspaceTarget) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            remove("$KEY_ORDER_PREFIX${workspace.id}")
            remove("$KEY_HIDDEN_PREFIX${workspace.id}")
        }
    }

    fun recommendActionsForTrack(
        track: AudioTrackItem,
        intelligence: AudioIntelligenceReport?
    ): List<AiQuickActionRecommendation> {
        if (intelligence == null) {
            return listOf(
                AiQuickActionRecommendation(
                    actionId = "analyze",
                    title = "Analyze First",
                    reason = "No full DSP telemetry available yet for ${track.displayName}. Run Analyze to collect LUFS, True Peak, spectrum & phase.",
                    requiresConfirmation = false
                ),
                AiQuickActionRecommendation(
                    actionId = "fingerprint",
                    title = "Fingerprint & Duplicate Check",
                    reason = "Generate offline SHA-256 + Chromaprint-FP1 signature to protect track identity.",
                    requiresConfirmation = false
                )
            )
        }

        val recs = mutableListOf<AiQuickActionRecommendation>()
        val codes = intelligence.anomalies.map { it.code }.toSet()
        if ("CLIPPING_OR_TP_OVERSHOOT" in codes || "DC_OFFSET" in codes || "ELEVATED_NOISE_FLOOR" in codes || "SPECTRAL_PROMINENCE" in codes) {
            val promNote = if ("SPECTRAL_PROMINENCE" in codes) " & spectral prominence peaks" else ""
            recs.add(
                AiQuickActionRecommendation(
                    actionId = "clean_restore",
                    title = if ("SPECTRAL_PROMINENCE" in codes && "CLIPPING_OR_TP_OVERSHOOT" !in codes) "Clean · Anti-Prominence" else "Clean / Restore",
                    reason = "Numeric telemetry detected clipping/DC/noise$promNote anomalies. Create a restored non-destructive copy.",
                    requiresConfirmation = true
                )
            )
        }
        if ("LOW_LOUDNESS" in codes || "EXCESS_BASS" in codes || "HARSH_HIGHS" in codes || "PHASE_PROBLEM" in codes) {
            recs.add(
                AiQuickActionRecommendation(
                    actionId = "mastering",
                    title = "Mastering V9",
                    reason = "Measured loudness/tonal/phase targets can be improved safely (original preserved).",
                    requiresConfirmation = true
                )
            )
        }
        if (recs.isEmpty()) {
            recs.add(
                AiQuickActionRecommendation(
                    actionId = "generate_report",
                    title = "Export Audit Report",
                    reason = "Signal metrics appear balanced (score ${intelligence.overallHealthScore}/100); preserve audio and save report.",
                    requiresConfirmation = false
                )
            )
        }
        return recs
    }

    fun recommendActionsFromAnalysis(
        track: AudioTrackItem,
        analysis: AnalysisResult?,
        activeModule: ModuleType? = null
    ): List<AiQuickActionRecommendation> {
        val matchingAnalysis = analysis?.takeIf {
            it.filePath == track.filePath ||
                (track.sha256.isNotBlank() && it.sha256.equals(track.sha256, ignoreCase = true))
        }
        val recs = mutableListOf<AiQuickActionRecommendation>()

        fun addUnique(rec: AiQuickActionRecommendation) {
            if (recs.none { it.actionId == rec.actionId }) recs.add(rec)
        }

        if (matchingAnalysis == null) {
            addUnique(
                AiQuickActionRecommendation(
                    actionId = "analyze",
                    title = "Analyser (BS.1770)",
                    reason = "Aucune mesure LUFS/True Peak pour ${track.displayName}. Lancez l'audit avant traitement.",
                    requiresConfirmation = false
                )
            )
            addUnique(
                AiQuickActionRecommendation(
                    actionId = "fingerprint",
                    title = "Empreinte & Doublons",
                    reason = "Protégez la piste avec une signature SHA-256 + Chromaprint FP1 hors ligne.",
                    requiresConfirmation = false
                )
            )
        } else {
            val bands = matchingAnalysis.spectrumBandsDb
            val activeBands = bands.filter { it > -65.0 }
            val promExcess = if (bands.size == 10 && activeBands.size >= 4) {
                ((bands.maxOrNull() ?: -96.0) - activeBands.average()).coerceAtLeast(0.0)
            } else 0.0
            if (matchingAnalysis.clippingSamples > 0L || kotlin.math.abs(matchingAnalysis.dcOffsetLinear) > 0.008 || promExcess > 8.5) {
                addUnique(
                    AiQuickActionRecommendation(
                        actionId = "clean_restore",
                        title = if (promExcess > 8.5 && matchingAnalysis.clippingSamples == 0L) "Anti-Prominence Spectrale" else "Cleaning De-Clip & Prominence",
                        reason = if (promExcess > 8.5) {
                            "Prominence spectrale (+${"%.1f".format(Locale.US, promExcess)} dB) détectée : atténuez les pics via Cleaning STFT avant mastering."
                        } else {
                            "Clipping (${matchingAnalysis.clippingSamples} éch.) ou DC offset détecté : restaurez avant mastering."
                        },
                        requiresConfirmation = true
                    )
                )
            }
            if (matchingAnalysis.truePeakDbtp > -0.9 ||
                matchingAnalysis.lufsIntegrated < -19.0 ||
                matchingAnalysis.lufsIntegrated > -9.0
            ) {
                addUnique(
                    AiQuickActionRecommendation(
                        actionId = "mastering",
                        title = "Master -14 LUFS",
                        reason = "Actuel ${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS · TP ${"%.1f".format(Locale.US, matchingAnalysis.truePeakDbtp)} dBTP : équilibrez le rendu.",
                        requiresConfirmation = true
                    )
                )
            }
            if (matchingAnalysis.clippingSamples == 0L &&
                matchingAnalysis.truePeakDbtp <= -0.9 &&
                matchingAnalysis.lufsIntegrated in -19.0..-9.0
            ) {
                addUnique(
                    AiQuickActionRecommendation(
                        actionId = "convert",
                        title = "Exporter Master",
                        reason = "Signal sain (${"%.1f".format(Locale.US, matchingAnalysis.lufsIntegrated)} LUFS, 0 clipping) : prêt pour FLAC / WAV / AAC.",
                        requiresConfirmation = true
                    )
                )
                addUnique(
                    AiQuickActionRecommendation(
                        actionId = "compare",
                        title = "Comparer A/B",
                        reason = "Validez l'écoute à volume égalisé avant export final.",
                        requiresConfirmation = false
                    )
                )
            }
        }

        if (track.artist.isBlank() || track.album.isBlank()) {
            addUnique(
                AiQuickActionRecommendation(
                    actionId = "metadata",
                    title = "Compléter Tags",
                    reason = if (track.artist.isBlank()) {
                        "Artiste manquant : complétez les métadonnées sans ré-encoder."
                    } else {
                        "Album manquant : enrichissez les tags ID3/Vorbis hors ligne."
                    },
                    requiresConfirmation = false
                )
            )
        }

        when (activeModule) {
            ModuleType.VOCAL_STUDIO -> addUnique(
                AiQuickActionRecommendation(
                    actionId = "clean_restore",
                    title = "Nettoyer Voix",
                    reason = "Coupe-bas et de-click transparents avant traitement vocal.",
                    requiresConfirmation = true
                )
            )
            ModuleType.MASTER -> addUnique(
                AiQuickActionRecommendation(
                    actionId = "compare",
                    title = "Comparer A/B",
                    reason = "Évaluez le master à loudness compensée.",
                    requiresConfirmation = false
                )
            )
            ModuleType.AUDIO_EDITOR, ModuleType.SAMPLE_STUDIO -> addUnique(
                AiQuickActionRecommendation(
                    actionId = "vocal_stems",
                    title = "Stems & Voix",
                    reason = "Séparation HPSS/Mid-Side hors ligne pour isoler voix ou instrumentale.",
                    requiresConfirmation = true
                )
            )
            ModuleType.ENHANCE, ModuleType.FX_RACK -> addUnique(
                AiQuickActionRecommendation(
                    actionId = "mastering",
                    title = "Finaliser Master V9",
                    reason = "Stabilisez loudness et crêtes True Peak après traitement tonal.",
                    requiresConfirmation = true
                )
            )
            ModuleType.SOUNDCLOUD -> addUnique(
                AiQuickActionRecommendation(
                    actionId = "cover_editor",
                    title = "Pochette Release",
                    reason = "Préparez une pochette 3000 px pour accompagner la piste.",
                    requiresConfirmation = false
                )
            )
            else -> {}
        }

        if (recs.size < 3) {
            addUnique(
                AiQuickActionRecommendation(
                    actionId = "generate_report",
                    title = "Rapport Audit",
                    reason = "Générez un dossier JSON/TXT/PDF vérifiable pour ${track.displayName}.",
                    requiresConfirmation = false
                )
            )
        }

        return recs.take(4)
    }

    fun loadFavoriteIds(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FAVORITES, null)
            ?: return setOf("analyze", "mastering", "fingerprint", "metadata")
        return try {
            val arr = JSONArray(raw)
            buildSet { for (i in 0 until arr.length()) add(arr.getString(i)) }
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun toggleFavorite(context: Context, actionId: String): Set<String> {
        val cur = loadFavoriteIds(context).toMutableSet()
        if (!cur.add(actionId)) cur.remove(actionId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_FAVORITES, JSONArray(cur.toList()).toString())
        }
        return cur
    }

    fun recordUsage(context: Context, spec: QuickActionSpec, trackName: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = try { JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val next = JSONArray().put(
            JSONObject()
                .put("actionId", spec.id)
                .put("title", spec.title)
                .put("trackName", trackName)
                .put("timestampMs", System.currentTimeMillis())
        )
        for (i in 0 until minOf(arr.length(), 49)) next.put(arr.get(i))
        prefs.edit { putString(KEY_HISTORY, next.toString()) }
    }

    fun loadHistory(context: Context): List<QuickActionHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HISTORY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(QuickActionHistoryEntry(o.optString("actionId"), o.optString("title"), o.optString("trackName"), o.optLong("timestampMs")))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearHistory(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            remove(KEY_HISTORY)
        }
    }
}
