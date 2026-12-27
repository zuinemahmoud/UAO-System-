package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.core.models.ModuleType
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen

internal enum class WikiCategory(val label: String) {
    ALL("Tout"),
    AI_AUTOPILOT("IA & Autopilot"),
    DSP_AUDIO("Audio & DSP"),
    STUDIO_CREATION("Création & Studio"),
    UI_SETTINGS("Lecteur & Réglages"),
    SECURITY_TROUBLE("Sécurité & Aide")
}

internal data class WikiEntry(
    val topic: String,
    val category: WikiCategory,
    val beginner: String,
    val technical: String,
    val module: ModuleType? = null
)

internal val UAO_WIKI_ENTRIES = listOf(
    WikiEntry(
        topic = "01 · Analyse Audio (SmartAuto)",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Mesure automatiquement le volume perçu (LUFS), les crêtes, la dynamique et suggère la prochaine action IA.",
        technical = "ITU-R BS.1770-4 K-weighted LUFS, Short-Term Max, LRA, 4× oversampled True Peak dBTP, Crest, DC, Correl., FFT-1024, SHA-256.",
        module = ModuleType.ANALYZE
    ),
    WikiEntry(
        topic = "02 · Cleaning & Restauration",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Supprime le souffle, le bourdonnement secteur, les clics et nettoie les bords sans toucher au fichier original.",
        technical = "Non-destructive DC fix, RBJ HPF, 50/60 Hz mains De-Hum + harmoniques, De-Clip headroom recovery, impulse De-Click, gate & Auto IA.",
        module = ModuleType.CLEANING
    ),
    WikiEntry(
        topic = "03 · Master V9 Pro & MFTH",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Finalise le morceau pour Spotify, Apple Music, YouTube ou Club avec 8 styles gratuits et assistant IA.",
        technical = "10-stage clean-room DSP chain (DC → HPF → 4-band EQ → De-Esser → Multiband → Glue → M/S Mono-Maker → Saturation → 2-pass LUFS → 4× Limiter).",
        module = ModuleType.MASTER
    ),
    WikiEntry(
        topic = "04 · Enhance & Clarté",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Ajoute chaleur, présence vocale, largeur stéréo et punch sur mesure selon le genre du titre.",
        technical = "Genre-adaptive harmonic exciter, transient punch shaper, presence shelf, Mid/Side width matrix & ±6 dB RMS leveling.",
        module = ModuleType.ENHANCE
    ),
    WikiEntry(
        topic = "05 · Compare A/B/C",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Compare jusqu'à 3 versions à volume perçu identique pour juger honnêtement l'effet d'un traitement.",
        technical = "Loudness-matched BS.1770-4 switching, 3-curve FFT-1024 spectral similarity %, boucle A/B et contrôle vitesse 0.75×–1.5×.",
        module = ModuleType.COMPARE
    ),
    WikiEntry(
        topic = "06 · Metadata & Quick Tag",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Ajoute pochette (Photo Picker sans permission), artiste, album et droits d'auteur sur une copie neuve.",
        technical = "Atomic RIFF LIST/INFO WAV writer + sidecar JSON multi-conteneurs + Quick Tag batch depuis les Profils d'Artistes.",
        module = ModuleType.METADATA
    ),
    WikiEntry(
        topic = "07 · Fingerprint Acoustique",
        category = WikiCategory.SECURITY_TROUBLE,
        beginner = "Calcule l'empreinte sonore locale du titre pour repérer les doublons sans rien envoyer en ligne.",
        technical = "Deterministic offline FFT constellation peaks + SHA-256 deduplication against library tracks + local JSON export.",
        module = ModuleType.FINGERPRINT
    ),
    WikiEntry(
        topic = "08 · Watermark A/B/C",
        category = WikiCategory.SECURITY_TROUBLE,
        beginner = "Intègre une signature discrète ou inaudible pour protéger vos maquettes et vérifier l'origine d'un fichier.",
        technical = "3 couches : Layer A RIFF INFO, Layer B audible tail cue -24 dB, Layer C BPSK 16.2 kHz spread-spectrum scellé Keystore HMAC.",
        module = ModuleType.WATERMARK
    ),
    WikiEntry(
        topic = "09 · Export & Conversion",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Convertit vers WAV 16/24-bit ou AAC M4A prêt à publier avec vérification automatique de qualité.",
        technical = "Bit-perfect WAV passthrough, strict 16-bit TPDF dither, Hann-sinc offline SRC, MediaCodec AAC M4A + post-decode verifier.",
        module = ModuleType.EXPORT
    ),
    WikiEntry(
        topic = "10 · Batch & Album Auto",
        category = WikiCategory.AI_AUTOPILOT,
        beginner = "Traite plusieurs pistes à la suite ou prépare un album complet avec un volume cohérent entre titres.",
        technical = "Sequential multi-track queue, isolated per-item error handling, atomic checkpoints & Album-aware Autopilot target LUFS.",
        module = ModuleType.BATCH
    ),
    WikiEntry(
        topic = "11 · Presets Studio",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Sauvegarde, applique, importe ou exporte vos réglages favoris de Mastering, Cleaning et Export.",
        technical = "Room-persisted JSON parameter profiles for UAO-V9, Cleaning & Export with SAF JSON import/export portability.",
        module = ModuleType.PRESETS
    ),
    WikiEntry(
        topic = "12 · Rapports, DIN & Historique",
        category = WikiCategory.SECURITY_TROUBLE,
        beginner = "Retrouve chaque opération avant/après avec ses mesures LUFS/Peak et partage le dossier technique complet.",
        technical = "20-section DIN audit dossiers, JSON/TXT/multi-page PDF (PdfDocument + pure Kotlin PDF 1.4 fallback) & FileProvider sharing.",
        module = ModuleType.REPORTS
    ),
    WikiEntry(
        topic = "13 · Audio Editor Multipiste",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Coupe, divise, applique des fondus, inverse ou mixe deux pistes avec historique Annuler/Rétablir et aide IA.",
        technical = "Pure-Kotlin streaming PCM edits on WAV copies, Undo/Redo stack, markers, time readout, Contextual Auto range & AI Assistant.",
        module = ModuleType.AUDIO_EDITOR
    ),
    WikiEntry(
        topic = "14 · Vocal Studio & Stems HPSS",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Nettoie la voix (anti-sifflements, compresseur, écho, doublage) ou sépare Voix / Batterie / Basse / Autres hors ligne.",
        technical = "HPF + 50 Hz notch + EQ + dynamic De-Esser + Gate + Comp + Slap Echo + Haas + 4-stem HPSS adaptive separator + AI Vocal Advisor.",
        module = ModuleType.VOCAL_STUDIO
    ),
    WikiEntry(
        topic = "15 · Sample Studio & Transitoires",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Détecte le BPM et les attaques, ajuste la tonalité en demi-tons et exporte des boucles fluides avec crossfade.",
        technical = "Energy-delta transient onset detector, visual tick canvas, resampling pitch-shift, selectable 45/80/120 ms loop crossfade & AI.",
        module = ModuleType.SAMPLE_STUDIO
    ),
    WikiEntry(
        topic = "16 · FX Library & Chaîne IA",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Explore tous les effets du studio classés par famille avec recommandation IA directe selon votre piste.",
        technical = "Filterable DSP catalog (EQ, Dynamique, Réparation, Voix & Stems, Espace & Pitch) with ContextualAutoEngine chain jumps.",
        module = ModuleType.FX_RACK
    ),
    WikiEntry(
        topic = "17 · IA Scripts, Paroles & Léa",
        category = WikiCategory.AI_AUTOPILOT,
        beginner = "Discute avec l'assistant studio IA, génère des paroles ou scripts, et applique des workflows Léa en 1 clic.",
        technical = "Local-first UaoAiService + ContextualAutoEngine + Léa deterministic multi-module workflow plans with reversible Undo.",
        module = ModuleType.AI_CREATIVE
    ),
    WikiEntry(
        topic = "18 · Catalogue Modèles (GGUF & LiteRT)",
        category = WikiCategory.AI_AUTOPILOT,
        beginner = "Gère les modèles IA locaux (taille, RAM requise, SHA-256) et importe vos modèles GGUF sans limite artificielle.",
        technical = "ModelOrchestrator single-engine mutex, MemoryInfo RAM guard, StatFs disk check, Basic Pitch LiteRT 2.4.2 & GGUF runtime.",
        module = ModuleType.MODEL_MANAGER
    ),
    WikiEntry(
        topic = "19 · SoundCloud & Références",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Vérifie la conformité loudness (-14 LUFS / -1 dBTP) avant publication et organise vos liens SoundCloud.",
        technical = "Official SoundCloud launch intents, local soundcloud_refs.json store, playlist filters & readiness check vs -14 LUFS / -1.0 dBTP.",
        module = ModuleType.SOUNDCLOUD
    ),
    WikiEntry(
        topic = "21 · MIDI Studio & Basic Pitch",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Transcrit l'audio en notes MIDI hors ligne, teste les gammes et synthétise des motifs vers WAV ou .mid.",
        technical = "Bundled Spotify Basic Pitch (Apache 2.0) via LiteRT CPU/NNAPI, harmonic key estimator, SoftSynth WAV render & SMF export.",
        module = ModuleType.MIDI_STUDIO
    ),
    WikiEntry(
        topic = "22 · Gestionnaire de Projets",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Crée des projets, sauvegarde des instantanés datés et reprends tes sessions de production à tout moment.",
        technical = "JSON project persistence under UAO-DATA/PROJECTS/, versioned snapshots, search filter, corruption recovery & direct jumps.",
        module = ModuleType.PROJECT_MANAGER
    ),
    WikiEntry(
        topic = "23 · Console LIVE Temps Réel",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Écoute en direct l'effet du gain, de l'EQ 3 bandes, du compresseur, de la saturation et du limiteur.",
        technical = "Zero-allocation RBJ biquad 3-band EQ, soft-knee compressor, tanh saturation, brickwall limiter & Contextual Auto Live DSP.",
        module = ModuleType.LIVE_CONSOLE
    ),
    WikiEntry(
        topic = "24 · Visualizer Studio",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Observe le spectre FFT, l'oscilloscope et la corrélation stéréo en temps réel avec diagnostic IA de phase.",
        technical = "Live AudioTrack PCM telemetry (Peak dBFS, RMS, Stereo Correlation, FFT bars) + offline track envelope fallback.",
        module = ModuleType.VISUALIZER_STUDIO
    ),
    WikiEntry(
        topic = "25 · Cover Studio & Pochettes",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Crée des pochettes HD depuis Photo Picker ou des palettes générées, avec typographie suggérée par l'IA.",
        technical = "Zero-permission Photo Picker crop/zoom, curated palettes, pattern renderer, PNG export & Contextual Auto typography/style.",
        module = ModuleType.COVER_STUDIO
    ),
    WikiEntry(
        topic = "26 · Actions Rapides & Raccourcis",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Accède en un geste aux favoris, au nettoyage express, au mastering et aux workflows IA sur la piste active.",
        technical = "QuickActionModuleScreen + SmartContextPopup exposing 1-tap workflows, Léa plans, Favorites & Diagnostics.",
        module = ModuleType.QUICK_ACTIONS
    ),
    WikiEntry(
        topic = "Bibliothèque SAF, Dossiers & Playlists",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Importe des fichiers ou dossiers sans jamais modifier vos originaux et organise vos playlists ou albums.",
        technical = "Room v4 indexed under UAO-DATA/MUSIC/, SHA-256 verified, watched SAF trees & non-destructive playlist-to-album export."
    ),
    WikiEntry(
        topic = "Autopilot V5 & Dossier DIN V7",
        category = WikiCategory.AI_AUTOPILOT,
        beginner = "Chaîne intelligente complète : analyse, décide, traite, vérifie le résultat ou annule si la qualité baisse.",
        technical = "Closed-loop MEASURE → DECIDE → ACT → VERIFY → ROLLBACK/ADAPT → DELIVER with checkpoints & QualityGuardian protection."
    ),
    WikiEntry(
        topic = "Mode Simple & Mode Expert",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Bascule en un appui depuis les deux icônes en haut : Assistant IA guidé (Simple) ou Atelier complet (Expert).",
        technical = "AppExperienceTier persisted in DataStore (SIMPLE / EXPERT) driving adaptive shell & progressive disclosure UI."
    ),
    WikiEntry(
        topic = "Popup Intelligent & Bouton Flottant",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Appuie sur l'icône flottante pour contrôler le lecteur, lancer une analyse IA ou accéder aux outils rapides.",
        technical = "Draggable edge-snapping SmartFloatingPlayerButton + SmartContextPopup + optional system overlay (SYSTEM_ALERT_WINDOW)."
    ),
    WikiEntry(
        topic = "Lecteur Unifié 3 Modes (Cover / Liste / Détail)",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Un seul lecteur synchronisé partout (mini-barre, plein écran, notification, bouton flottant) avec file réorganisable.",
        technical = "Single UnifiedPlayerState StateFlow driving UaoUnifiedPlayer, UaoFullscreenPlayer & MediaSession UaoPlaybackService."
    ),
    WikiEntry(
        topic = "19 Thèmes (dont 6 Monochromes) & Icônes Animées",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Personnalise l'atelier avec des thèmes sombres, clairs ou monochromes OLED et des icônes colorées animées.",
        technical = "19 Material 3 color schemes (incl. 6 Monochrome themes), per-module icon tints & AnimatedIcon options."
    ),
    WikiEntry(
        topic = "Réglages Complets, Identité & Profils",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Configure l'IA, le mastering par défaut, les dossiers SAF, votre identité studio et vos profils d'artistes au même endroit.",
        technical = "OptionsScreen + OptionsExtraSections: DataStore prefs, SAF WatchedFolders, ArtistProfiles, AiUsageTracker & Keystore stats."
    ),
    WikiEntry(
        topic = "Confort Audio & Cache 16-bit Compat",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Lecture fluide et confortable grâce au pré-décodage 16-bit compatible et au fondu anti-clic au démarrage/pause.",
        technical = "AbAudioPlayer & LiveAudioPlayer decode >16-bit PCM into uao_playback_cache WAV with audio-focus & anti-pop ramps."
    ),
    WikiEntry(
        topic = "Sécurité SHA-256, Confidentialité & Dépannage",
        category = WikiCategory.SECURITY_TROUBLE,
        beginner = "Aucune donnée n'est envoyée sans votre accord. En cas d'arrêt, vos fichiers originaux restent intacts.",
        technical = "AES-256-GCM SecureKeyVault, 0700/0600 private dirs, cloud-backup exclusion, Temp/16-bit cache purge & Scan santé."
    )
)

@Composable
fun HelpWikiAboutScreen(
    onOpenModule: ((ModuleType) -> Unit)? = null,
    onBack: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) } // 0 = Wiki, 1 = About
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(WikiCategory.ALL) }
    var technicalMode by remember { mutableStateOf(false) }

    val filtered = remember(query, selectedCategory) {
        val q = query.trim().lowercase()
        UAO_WIKI_ENTRIES.filter { entry ->
            val catMatch = selectedCategory == WikiCategory.ALL || entry.category == selectedCategory
            val qMatch = q.isEmpty() ||
                entry.topic.lowercase().contains(q) ||
                entry.beginner.lowercase().contains(q) ||
                entry.technical.lowercase().contains(q)
            catMatch && qMatch
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopHeader(
            title = "20 · Aide, Wiki & À propos",
            subtitle = "GUIDE DES 26 MODULES, IA & IDENTITÉ MFTH STUDIO",
            onBack = onBack
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = tab == 0,
                onClick = { tab = 0 },
                label = { Text("Wiki UAO (${filtered.size})") },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("wiki_tab_button")
            )
            FilterChip(
                selected = tab == 1,
                onClick = { tab = 1 },
                label = { Text("À propos d'UAO") },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("about_tab_button")
            )
        }
        if (tab == 0) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Rechercher dans le Wiki…") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wiki_search_input")
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(WikiCategory.entries, key = { it.name }) { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("wiki_category_${cat.name.lowercase()}")
                            )
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !technicalMode,
                            onClick = { technicalMode = false },
                            label = { Text("Guide Débutant") },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wiki_mode_beginner")
                        )
                        FilterChip(
                            selected = technicalMode,
                            onClick = { technicalMode = true },
                            label = { Text("Détails Techniques") },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("wiki_mode_technical")
                        )
                    }
                }
                items(filtered, key = { it.topic }) { e ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    e.topic,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                AssistChip(
                                    onClick = {},
                                    enabled = false,
                                    label = { Text(e.category.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                            Text(
                                if (technicalMode) e.technical else e.beginner,
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (e.module != null && onOpenModule != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = { onOpenModule(e.module) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("wiki_open_${e.module.id}")
                                    ) {
                                        Text("Ouvrir ${e.module.shortTitle}")
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = "Ouvrir ${e.module.title}",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, NominalGreen, RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("UAO SYSTEM", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Created by Mahmoud Zuine.", style = MaterialTheme.typography.titleSmall)
                            Text("Developed by MFTH Studio.", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                            Text("MUSIC FROM THE HEART", style = MaterialTheme.typography.labelLarge, color = NominalGreen)
                            Text("Made in Morocco", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(6.dp))
                            Text("© 2010–2026 MFTH Studio. All rights reserved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            Text("Version: ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.labelMedium)
                            Text("Package: ${BuildConfig.APPLICATION_ID}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("ARCHITECTURE, MODULES & CONFIDENTIALITÉ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("26 modules audio & IA · 19 thèmes (dont 6 monochromes) · Mode Simple & Expert · Lecteur unifié 3 modes · Autopilot V5 & Dossier DIN V7.", style = MaterialTheme.typography.bodySmall)
                            Text("Built with Kotlin, Jetpack Compose Material 3, AndroidX Room/DataStore/Navigation, Kotlin Coroutines, Coil, and Moshi. 100% local-first with zero cloud telemetry.", style = MaterialTheme.typography.bodySmall)
                            Text("MFTH Studio does not claim ownership of third-party open-source libraries, external models (Gemma, Llama, Qwen, Phi, Demucs, Basic Pitch, YourMT3), or online platforms (SoundCloud).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Originals are never overwritten. Local audio is never uploaded automatically.", style = MaterialTheme.typography.bodySmall, color = NominalGreen)
                        }
                    }
                }
            }
        }
    }
}
