package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.core.ai.AiCapability
import com.example.core.ai.UaoAiService
import com.example.core.models.ModuleType
import com.example.core.runtime.UaoErrorLogStore
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ModuleInterconnectStrip
import com.example.ui.components.StudioTopHeader
import com.example.ui.theme.NominalGreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

object MfthCreatorIdentity {
    const val FOUNDER_NAME = "Mahmoud Zuine"
    const val ROLE_TITLE = "Fondateur, Architecte Audio & Développeur Mobile"
    const val STUDIO_NAME = "MFTH Studio — Music From The Heart"
    const val ORIGIN = "Made in Morocco"
    const val COPYRIGHT = "© 2010–2026 MFTH Studio. All rights reserved."
    const val REPOSITORY_URL = "https://github.com/zuinemahmoud/UAO-System-"
    const val MISSION_STATEMENT =
        "Concevoir au Maroc un studio audio et d'intelligence musicale professionnel sur Android, 100 % vérifiable, respectueux des créateurs et sans télémétrie cachée."
    val PHILOSOPHY_PILLARS = listOf(
        "DSP natif non destructif : les originaux dans UAO-DATA/MUSIC/ restent intacts et chaque sortie est vérifiée (LUFS, True Peak, SHA-256).",
        "Intelligence hybride transparente : inférence locale (OmniInfer / GGUF / LiteRT) prioritaire avec bascule ou API personnelle sous contrôle complet.",
        "Souveraineté des créateurs : empreinte acoustique locale, Watermark A/B/C et profils d'identité musicale embarqués.",
        "Accessibilité & sobriété : cibles >= 48 dp, TalkBack, 22 thèmes contrastés et adaptation automatique à la RAM de chaque appareil."
    )
}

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
        topic = "01 · Analyse Audio & Visualizer Studio (18 Plateformes)",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Cockpit unifié : compare en haut votre titre à 18 plateformes mondiales (panneau rétractable), affiche le Visualizer Studio temps réel (spectre FFT, oscilloscope, vectorscope) et toutes les mesures audio sur le même écran.",
        technical = "ITU-R BS.1770-4 LUFS, Short-Term/Momentary Max, LRA, 4× True Peak dBTP, Crest, DC, Correl., Balance L/R, 18 MasteringPlatformTarget specs + EmbeddedVisualizerStudioPanel (1024-pt Hann FFT) & direct Master jump.",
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
        beginner = "Nettoie la voix (9 presets vocaux prêts à l'emploi, Coach Voix IA 1 clic, anti-sifflements, compresseur, écho) ou sépare Voix / Batterie / Basse / Autres hors ligne.",
        technical = "9 VocalPreset chains (Podcast Warm, Broadcast Spoken, Trap Ad-Lib Bright, Ballad Air…) + HPF + 50 Hz notch + EQ + De-Esser + Gate + Comp + Slap Echo + Haas + 4-stem HPSS + AI Vocal Advisor.",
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
        topic = "23 · Console LIVE Temps Réel, IA Copilot & Bouton Carré",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Parle librement à l'IA LIVE (texte ou micro) pour diagnostiquer le direct, ajuster le DSP avec annulation 1 clic ou créer et lancer un Workflow multi-modules. Le bouton flottant carré LIVE réagit à l'IA partout dans l'app.",
        technical = "Zero-allocation RBJ biquads + M/S width + LiveAiCopilotSession (LLM/PrivateLM + French NL fallback, [UAO_LIVE_ACTION] JSON parser, STT/TTS voice) + LiveFloatingSquareButton synced via LiveAudioPlayer.liveParams.",
        module = ModuleType.LIVE_CONSOLE
    ),
    WikiEntry(
        topic = "Accueil · Visualiseur de Spectre Audio",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Observe le spectre 10 octaves animé directement sur l'écran d'accueil, bascule entre Barres et Courbe et touche ou glisse le doigt sur une bande pour lire son niveau exact en dB.",
        technical = "DashboardAudioSpectrumVisualizer + SpectrumCanvas: LIVE FFT telemetry (LiveAudioPlayer) ou FFT-1024 mesuré, ressorts Spring, peak-hold caps, marqueur de lecture & retour haptique.",
        module = ModuleType.VISUALIZER_STUDIO
    ),
    WikiEntry(
        topic = "24 · Visualizer Studio (Intégré à Analyze)",
        category = WikiCategory.DSP_AUDIO,
        beginner = "Observe le spectre FFT-1024, l'oscilloscope PCM, le vectorscope stéréo L/R et l'enveloppe WAV en temps réel — directement dans Analyze ou en plein écran.",
        technical = "EmbeddedVisualizerStudioPanel shared across AnalyzeScreen & VisualizerStudioScreen: 24-band Hann-1024 FFT, reused Path oscilloscope, L/R Lissajous vectorscope & Peak/RMS/Correlation telemetry.",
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
        topic = "Bibliothèque SAF, Barre Rétractable & Interconnexions",
        category = WikiCategory.STUDIO_CREATION,
        beginner = "Affiche vos pistes directement dès l'ouverture avec barre d'outils rétractable, sélection multiple avec bouton Inverser, réinitialisation 1 clic (RÀZ) et actions vers tous les modules sur chaque carte.",
        technical = "Room v6 indexed under UAO-DATA/MUSIC/, collapsible Library header bar, 1-tap filter reset, multi-select invert & per-card Analyze/Clean/Master/Live/Workflow shortcuts."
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
        topic = "Lecteur Interne Intégré & 3 Modes Plein Écran",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Intégré directement en bas avec les boutons principaux : rétrécissable avec jauge décibels style CPU/RAM, et dépliable en 1 appui pour voir toutes les infos, actions rapides et comparaison des 18 plateformes.",
        technical = "DockedBottomPlayer + computeMusicDecibelSnapshot driving compact dB gauge pill, expandable info/transport/quick-actions/PlatformComplianceEvaluator drawer, UaoFullscreenPlayer & MediaSession UaoPlaybackService."
    ),
    WikiEntry(
        topic = "22 Thèmes (dont 7 Monochromes) & Taille de texte",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Personnalise l'atelier avec 22 thèmes (Cobalt Mix, Terracotta Clay, Monochrome Carbon…), des icônes animées et 4 tailles de texte (85 % à 130 %).",
        technical = "22 Material 3 color schemes (incl. 7 Monochrome themes), adjustable uiFontScale (0.85–1.30× via LocalDensity), per-module icon tints & AnimatedIcon options."
    ),
    WikiEntry(
        topic = "Accessibilité TalkBack & Écrans Tablette / Paysage",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Grands boutons >= 48 dp, descriptions vocales TalkBack et mise en page adaptative sur tablette ou écran paysage.",
        technical = "48 dp minimum touch targets, TalkBack heading()/stateDescription semantics, BoxWithConstraints two-column visualizers & centered max-width rails."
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
        topic = "Profil Portable MFTH & Journal d'Erreurs",
        category = WikiCategory.SECURITY_TROUBLE,
        beginner = "Sauvegarde et restaure tes réglages, presets et profils d'artistes en 1 fichier JSON (sans clés API) et exporte le journal de diagnostic.",
        technical = "PortableProfileManager JSON v1 export/import (no secrets) + UaoErrorLogStore 80-entry bounded log with SecureKeyVault redaction & crash capture."
    ),
    WikiEntry(
        topic = "Sécurité SHA-256, Confidentialité & Dépannage",
        category = WikiCategory.SECURITY_TROUBLE,
        beginner = "Aucune donnée n'est envoyée sans votre accord. En cas d'arrêt, vos fichiers originaux restent intacts.",
        technical = "AES-256-GCM SecureKeyVault, 0700/0600 private dirs, cloud-backup exclusion, Temp/16-bit cache purge & Scan santé."
    ),
    WikiEntry(
        topic = "UAO V13 — OmniInfer, Boucles MFTH & Assistant vocal",
        category = WikiCategory.AI_AUTOPILOT,
        beginner = "Registre des moteurs vérifiés, score de boucle /100, suivi réel des tâches et commandes vocales hors ligne FR/EN/AR/ES.",
        technical = "EngineCapabilityRegistry, UaoAiRuntime (OmniInfer API 26+/ARM64 + loopback OpenAI-compatible fallback), LoopIntelligenceEngine, StudioJobManager, SmartActionCenterStore, UaoVoiceAssistantManager (AudioFocus, anti-boucle TTS/STT)."
    ),
    WikiEntry(
        topic = "Navigation Studio, Barre Unifiée & Jauge Traitement",
        category = WikiCategory.UI_SETTINGS,
        beginner = "Tous les boutons du haut et des modules sont regroupés dans une barre rétractable style RAM/CPU séparant Principaux, Outils & IA et Actions du module, avec jauge de traitement intégrée et icônes animées. Le bouton Workflow reste ancré en bas, l'icône affiche le pentagramme orange UAO et le splash propose des astuces liées au Wiki.",
        technical = "UnifiedTopCommandBar collapsible top strip + computeTopProcessingGauge (replacing floating TopJobPopupOverlay) + LocalStudioHeaderActionsRegistry grouping StudioModuleAction items + Bottom TopTab.WORKFLOW + orange pentagram icon + MfthSplashOverlay with Minecraft-style Wiki tips."
    )
)

internal data class UaoBeginnerTutorial(
    val id: Int,
    val titleEn: String,
    val titleFr: String,
    val titleAr: String,
    val bodyEn: String,
    val bodyFr: String,
    val bodyAr: String,
    val module: ModuleType?
)

internal val UAO_BEGINNER_TUTORIALS = listOf(
    UaoBeginnerTutorial(
        id = 1,
        titleEn = "1. Importing Audio Safely",
        titleFr = "1. Importer l'audio en toute sécurité",
        titleAr = "1. استيراد الصوت بأمان",
        bodyEn = "Use the Storage Access Framework (SAF) to import files or folders. Your original files remain 100% untouched in UAO-DATA/MUSIC/.",
        bodyFr = "Utilisez le sélecteur SAF pour importer des fichiers ou dossiers. Vos fichiers originaux restent 100 % intacts dans UAO-DATA/MUSIC/.",
        bodyAr = "استخدم إطار عمل الوصول إلى التخزين (SAF) لاستيراد الملفات أو المجلدات. تبقى ملفاتك الأصلية دون مساس بنسبة 100%.",
        module = ModuleType.PROJECT_MANAGER
    ),
    UaoBeginnerTutorial(
        id = 2,
        titleEn = "2. Library & Quick Actions",
        titleFr = "2. Bibliothèque et Actions rapides",
        titleAr = "2. المكتبة والإجراءات السريعة",
        bodyEn = "Access 29 quick actions and 1-tap workflows from the floating button or Quick Actions module to process tracks instantly.",
        bodyFr = "Accédez aux 29 actions rapides et workflows en 1 appui depuis le bouton flottant ou le module Actions rapides pour traiter instantanément vos pistes.",
        bodyAr = "الوصول إلى 29 إجراءً سريعاً وسير عمل بضغطة زر واحدة من الزر العائم أو وحدات الإجراءات لمعالجة المقاطع فوراً.",
        module = ModuleType.QUICK_ACTIONS
    ),
    UaoBeginnerTutorial(
        id = 3,
        titleEn = "3. Cleaning Clicks & DC Offset",
        titleFr = "3. Nettoyage des clics et décalage DC",
        titleAr = "3. تنظيف النقرات و DC offset",
        bodyEn = "Remove hum, clicks, DC offset and background noise safely without altering the spectral balance of your track.",
        bodyFr = "Supprimez le bourdonnement, les clics, le DC offset et le bruit de fond sans altérer l'équilibre spectral de votre piste.",
        bodyAr = "إزالة الطنين والنقرات وDC offset وضوضاء الخلفية بأمان دون تغيير التوازن الطيفي لمقطعك.",
        module = ModuleType.CLEANING
    ),
    UaoBeginnerTutorial(
        id = 4,
        titleEn = "4. Mastering to Streaming Standards (-14 LUFS)",
        titleFr = "4. Mastering pour les normes de streaming (-14 LUFS)",
        titleAr = "4. الماسترينغ لمعايير البث (-14 LUFS)",
        bodyEn = "Use Master V9 Pro with 8 free styles and 10-stage clean-room DSP chain to hit streaming loudness targets (-14 LUFS / -1 dBTP).",
        bodyFr = "Utilisez Master V9 Pro avec 8 styles gratuits et la chaîne DSP 10 étapes pour atteindre les cibles de loudness (-14 LUFS / -1 dBTP).",
        bodyAr = "استخدم Master V9 Pro مع 8 أنماط مجانية وسلسلة DSP للوصول إلى المستويات المستهدفة (-14 LUFS / -1 dBTP).",
        module = ModuleType.MASTER
    ),
    UaoBeginnerTutorial(
        id = 5,
        titleEn = "5. Comparison A/B/C",
        titleFr = "5. Comparaison A/B/C",
        titleAr = "5. المقارنة A/B/C",
        bodyEn = "Compare up to 3 versions at identical perceived loudness (BS.1770-4) with spectral similarity percentages to judge treatment quality honestly.",
        bodyFr = "Comparez jusqu'à 3 versions à volume perçu identique (BS.1770-4) avec pourcentages de similarité spectrale pour juger honnêtement du traitement.",
        bodyAr = "قارن حتى 3 إصدارات بنفس مستوى الصوت المدرك (BS.1770-4) مع نسب التشابه الطيفي للحكم بصدق على جودة المعالجة.",
        module = ModuleType.COMPARE
    ),
    UaoBeginnerTutorial(
        id = 6,
        titleEn = "6. Batch Queue & Room Persistence",
        titleFr = "6. File de lots & persistance Room",
        titleAr = "6. قائمة الدفعات واستمرارية Room",
        bodyEn = "Process multiple tracks in sequence or prepare whole albums with isolated error handling and Room v6 database persistence.",
        bodyFr = "Traitez plusieurs pistes à la suite ou préparez un album entier avec gestion d'erreur isolée et persistance Room v6.",
        bodyAr = "معالجة عدة مقاطع توالياً أو إعداد ألبومات كاملة مع معالجة أخطاء معزولة واستمرارية قاعدة بيانات Room v6.",
        module = ModuleType.BATCH
    ),
    UaoBeginnerTutorial(
        id = 7,
        titleEn = "7. Non-Destructive vs Destructive Write Modes",
        titleFr = "7. Modes d'écriture non destructif vs destructif",
        titleAr = "7. أوضاع الكتابة غير المدمرة مقابل المدمرة",
        bodyEn = "Choose between saving processed output as a new independent file or overwriting original tracks (with Trash backup support).",
        bodyFr = "Choisissez entre enregistrer la sortie traitée comme un nouveau fichier indépendant ou écraser l'original (avec Corbeille de sécurité).",
        bodyAr = "الاختيار بين حفظ الناتج المعالج كملف مستقل جديد أو الكتابة فوق الملف الأصلي (مع دعم سلة المهملات).",
        module = ModuleType.EXPORT
    ),
    UaoBeginnerTutorial(
        id = 8,
        titleEn = "8. Watermarking & Keystore Protection",
        titleFr = "8. Watermarking & Protection Keystore",
        titleAr = "8. العلامة المائية وحماية Keystore",
        bodyEn = "Embed multi-layer signatures (RIFF INFO, audible tail, BPSK spread-spectrum) secured by Android Keystore and AES-256-GCM.",
        bodyFr = "Intégrez des signatures multi-couches (RIFF INFO, queue audible, BPSK spread-spectrum) sécurisées par Keystore et AES-256-GCM.",
        bodyAr = "دمج تواقيع متعددة الطبقات مؤمنة بواسطة Android Keystore وAES-256-GCM.",
        module = ModuleType.WATERMARK
    ),
    UaoBeginnerTutorial(
        id = 9,
        titleEn = "9. Smart AI Intelligence Recommendations",
        titleFr = "9. Recommandations d'IA intelligente",
        titleAr = "9. توصيات الذكاء الاصطناعي الذكي",
        bodyEn = "Leverage contextual AI guidance, offline GGUF/LiteRT models and Léa workflows to receive actionable studio advice.",
        bodyFr = "Profitez des conseils IA contextuels, des modèles locaux GGUF/LiteRT et des workflows Léa pour recevoir des suggestions studio actionnables.",
        bodyAr = "الاستفادة من توجيهات الذكاء الاصطناعي السياقية، والنماذج المحلية GGUF/LiteRT وسير عمل Léa لتلقي إرشادات الاستوديو.",
        module = ModuleType.AI_CREATIVE
    ),
    UaoBeginnerTutorial(
        id = 10,
        titleEn = "10. Exporting & Sharing Outputs",
        titleFr = "10. Export & partage des sorties",
        titleAr = "10. التصدير ومشاركة المخرجات",
        bodyEn = "Export bit-perfect WAV 16/24-bit or AAC M4A files, generate DIN audit reports (JSON/TXT/PDF) and share via FileProvider.",
        bodyFr = "Exportez en WAV 16/24-bit bit-perfect ou AAC M4A, générez des rapports d'audit DIN (JSON/TXT/PDF) et partagez via FileProvider.",
        bodyAr = "تصدير ملفات WAV بدقة بت مثالية أو AAC M4A، وإنشاء تقارير تدقيق DIN والمشاركة عبر FileProvider.",
        module = ModuleType.EXPORT
    ),
    UaoBeginnerTutorial(
        id = 11,
        titleEn = "11. Unified Analyze + Visualizer & 18 Global Platforms",
        titleFr = "11. Analyze + Visualizer & 18 Plateformes Mondiales",
        titleAr = "11. التحليل الموحّد + المرئيات و18 منصة عالمية",
        bodyEn = "Expand the World Platforms panel at the top of Analyze to compare Spotify, Apple Music, Beatport, EBU R128, ATSC A/85 & Netflix, while watching real-time FFT-1024, Oscilloscope & Vectorscope right inside Analyze.",
        bodyFr = "Dépliez le panneau Plateformes Mondiales en haut d'Analyze pour comparer Spotify, Apple Music, Beatport, EBU R128 ou Netflix, tout en observant FFT-1024, Oscilloscope et Vectorscope en direct.",
        bodyAr = "وسّع لوحة المنصات العالمية أعلى شاشة التحليل لمقارنة Spotify وApple Music وBeatport وEBU R128 مع متابعة طيف FFT والأوسيلوسكوب مباشرة.",
        module = ModuleType.ANALYZE
    ),
    UaoBeginnerTutorial(
        id = 12,
        titleEn = "12. LIVE Square Floating Button & Direct Workflows",
        titleFr = "12. Mode LIVE, Bouton Carré IA & Workflows Directs",
        titleAr = "12. الوضع المباشر والزر المربع الذكي وسير العمل",
        bodyEn = "Activate the square LIVE floating button to view live AI reactions, sculpt HPF/EQ/Width/LUFS in real time, and launch or save custom Live workflows without leaving playback.",
        bodyFr = "Activez le bouton flottant carré LIVE pour voir les réactions IA en direct, sculpter HPF/EQ/Largeur/LUFS en temps réel et créer des workflows directs sans quitter l'écoute.",
        bodyAr = "فعّل الزر العائم المربع للوضع المباشر لمتابعة تفاعلات الذكاء الاصطناعي وضبط الترددات والعرض وإنشاء مسارات عمل مباشرة.",
        module = ModuleType.LIVE_CONSOLE
    )
)

internal data class UaoSplashTip(
    val id: Int,
    val quote: String,
    val subHint: String,
    val wikiQuery: String
)

internal val UAO_SPLASH_TIPS = listOf(
    UaoSplashTip(1, "−14 LUFS ou rien !", "Cible streaming universelle & −1.0 dBTP", "01 · Analyse"),
    UaoSplashTip(2, "L'original est sacré.", "Copie neuve dans UAO-DATA, zéro perte", "02 · Cleaning"),
    UaoSplashTip(3, "18 plateformes en 1 clic !", "Spotify, Apple Music, Beatport, Netflix…", "Plateformes"),
    UaoSplashTip(4, "Volume égal, oreille lucide !", "Compare A/B/C calibré BS.1770-4", "Compare"),
    UaoSplashTip(5, "Chasse au bourdonnement 50 Hz !", "De-Hum, De-Click & De-Clip sans artefacts", "Cleaning"),
    UaoSplashTip(6, "Le lecteur bas cache un studio !", "Jauge dB en direct + actions rapides", "Lecteur Interne"),
    UaoSplashTip(7, "Un carré LIVE plein de réflexes IA.", "Sculpte EQ/Width/LUFS & crée un workflow", "Console LIVE"),
    UaoSplashTip(8, "FFT-1024 + Vectorscope en direct !", "Visualizer fusionné directement dans Analyze", "Visualizer"),
    UaoSplashTip(9, "8 styles Master V9 gratuits !", "Chaîne studio 10 étapes & limiteur 4×", "Master V9"),
    UaoSplashTip(10, "Tes modèles IA restent chez toi.", "GGUF & LiteRT locaux sans cloud imposé", "Catalogue Modèles"),
    UaoSplashTip(11, "4 Go de RAM ? Toujours fluide.", "Mode Éco & moniteur CPU/BUF/RAM", "Confort Audio"),
    UaoSplashTip(12, "Sépare Voix & Batterie hors ligne !", "4-stem HPSS & 9 chaînes Vocal Studio", "Vocal Studio"),
    UaoSplashTip(13, "22 thèmes, dont 7 monochromes !", "Couleurs, icônes animées & texte 85–130 %", "22 Thèmes"),
    UaoSplashTip(14, "Protège tes démos hors ligne.", "Watermark BPSK & Fingerprint acoustique", "Watermark"),
    UaoSplashTip(15, "Transforme tes boucles en MIDI !", "Basic Pitch hors ligne & SoftSynth WAV", "MIDI Studio"),
    UaoSplashTip(16, "Zéro télémétrie, 100 % souverain.", "Coffre Keystore AES-256-GCM & dossiers privés", "Sécurité")
)

internal fun findMatchingWikiEntries(question: String, maxResults: Int = 4): List<WikiEntry> {
    val tokens = question.lowercase()
        .split(Regex("[^a-z0-9àâäéèêëïîôöùûüç-]+"))
        .filter { it.length >= 3 }
        .distinct()
    if (tokens.isEmpty()) return UAO_WIKI_ENTRIES.take(maxResults)
    return UAO_WIKI_ENTRIES.map { entry ->
        val haystack = "${entry.topic} ${entry.beginner} ${entry.technical}".lowercase()
        val score = tokens.sumOf { tok ->
            when {
                entry.topic.lowercase().contains(tok) -> 3
                haystack.contains(tok) -> 1
                else -> 0
            }
        }
        entry to score
    }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
        .take(maxResults)
        .map { it.first }
}

internal fun buildWikiAssistantPrompt(question: String, matches: List<WikiEntry>): String {
    val contextBlock = if (matches.isEmpty()) {
        "Aucun module spécifique trouvé dans l'index ; répondre de manière générale sur UAO System (atelier audio 100 % local)."
    } else {
        matches.joinToString("\n") { m ->
            "- ${m.topic} : ${m.beginner} | Détails : ${m.technical}"
        }
    }
    return """
        Tu es l'assistant Wiki intégré d'UAO System (MFTH Studio).
        Réponds en français de manière concise, exacte et actionnable en t'appuyant sur la documentation vérifiée ci-dessous :
        $contextBlock

        Question de l'utilisateur : $question
    """.trimIndent()
}

@Composable
fun HelpWikiAboutScreen(
    onOpenModule: ((ModuleType) -> Unit)? = null,
    onBack: () -> Unit,
    initialTab: Int = 0,
    initialQuery: String = ""
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember(initialTab, initialQuery) {
        mutableIntStateOf(if (initialQuery.isNotBlank()) 0 else initialTab.coerceIn(0, 2))
    } // 0 = Wiki, 1 = Guide, 2 = À propos
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var selectedCategory by remember { mutableStateOf(WikiCategory.ALL) }
    var technicalMode by remember { mutableStateOf(false) }

    var aiQuestion by remember { mutableStateOf("") }
    var aiAnswer by remember { mutableStateOf("") }
    var aiProviderLabel by remember { mutableStateOf("") }
    var aiMatchedModules by remember { mutableStateOf<List<WikiEntry>>(emptyList()) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    var aiJob by remember { mutableStateOf<Job?>(null) }

    fun launchWikiAi(promptQuestion: String) {
        val clean = promptQuestion.trim()
        if (clean.isEmpty()) return
        aiJob?.cancel()
        val matched = findMatchingWikiEntries(clean)
        aiMatchedModules = matched
        aiLoading = true
        aiError = null
        aiAnswer = ""
        aiProviderLabel = ""
        aiJob = scope.launch {
            try {
                val prompt = buildWikiAssistantPrompt(clean, matched)
                val (finalText, provider) = UaoAiService.streamAdviceRouted(
                    context = context,
                    prompt = prompt,
                    capability = AiCapability.TEXT_CHAT
                ) { partial ->
                    aiAnswer = partial
                }
                if (aiAnswer.isBlank()) aiAnswer = finalText
                aiProviderLabel = provider
            } catch (_: CancellationException) {
                if (aiAnswer.isBlank()) aiAnswer = "Requête annulée."
            } catch (e: Exception) {
                UaoErrorLogStore.log(context, "WIKI_AI", "Erreur Assistant Wiki IA : ${e.message ?: "inconnue"}", e)
                aiError = e.message ?: "Impossible d'obtenir une réponse IA."
            } finally {
                aiLoading = false
            }
        }
    }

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
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        label = { Text("Wiki (${filtered.size})") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics { stateDescription = if (tab == 0) "Sélectionné" else "Non sélectionné" }
                            .testTag("wiki_tab_button")
                    )
                    FilterChip(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        label = { Text("Guide (${UAO_BEGINNER_TUTORIALS.size})") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics { stateDescription = if (tab == 1) "Sélectionné" else "Non sélectionné" }
                            .testTag("tutorials_tab_button")
                    )
                    FilterChip(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        label = { Text("À propos") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics { stateDescription = if (tab == 2) "Sélectionné" else "Non sélectionné" }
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
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wiki_ai_assistant_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        "Assistant Wiki IA",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                }
                                if (aiProviderLabel.isNotBlank()) {
                                    AssistChip(
                                        onClick = {},
                                        enabled = false,
                                        label = { Text(aiProviderLabel, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = aiQuestion,
                                onValueChange = { aiQuestion = it },
                                label = { Text("Posez une question sur un module, l'IA ou l'audio…") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("wiki_ai_question_input")
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(
                                    listOf(
                                        "Mastering -14 LUFS ?",
                                        "Mode A API vs Mode B GGUF ?",
                                        "Optimiser RAM / Éco ?"
                                    ),
                                    key = { it }
                                ) { quick ->
                                    AssistChip(
                                        onClick = {
                                            aiQuestion = quick
                                            launchWikiAi(quick)
                                        },
                                        label = { Text(quick, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { launchWikiAi(aiQuestion) },
                                    enabled = aiQuestion.isNotBlank() && !aiLoading,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("wiki_ai_ask_button")
                                ) {
                                    Text(if (aiLoading) "Génération…" else "Interroger l'IA")
                                }
                                if (aiLoading) {
                                    OutlinedButton(
                                        onClick = {
                                            aiJob?.cancel()
                                            aiLoading = false
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("wiki_ai_cancel_button")
                                    ) {
                                        Text("Annuler")
                                    }
                                } else if (aiAnswer.isNotBlank() || aiError != null) {
                                    TextButton(
                                        onClick = {
                                            aiAnswer = ""
                                            aiError = null
                                            aiMatchedModules = emptyList()
                                            aiProviderLabel = ""
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Effacer")
                                    }
                                }
                            }
                            aiError?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            if (aiAnswer.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("wiki_ai_answer_box")
                                ) {
                                    Text(
                                        text = aiAnswer,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                            if (aiMatchedModules.isNotEmpty() && onOpenModule != null) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(
                                        aiMatchedModules.mapNotNull { entry -> entry.module?.let { entry.topic to it } },
                                        key = { it.first }
                                    ) { (_, mod) ->
                                        FilledTonalButton(
                                            onClick = { onOpenModule(mod) },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Ouvrir ${mod.shortTitle}", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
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
                                    .semantics { stateDescription = if (selectedCategory == cat) "Sélectionné" else "Non sélectionné" }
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
                                .semantics { stateDescription = if (!technicalMode) "Sélectionné" else "Non sélectionné" }
                                .testTag("wiki_mode_beginner")
                        )
                        FilterChip(
                            selected = technicalMode,
                            onClick = { technicalMode = true },
                            label = { Text("Détails Techniques") },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics { stateDescription = if (technicalMode) "Sélectionné" else "Non sélectionné" }
                                .testTag("wiki_mode_technical")
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item {
                        Box(modifier = Modifier.testTag("wiki_empty_panel")) {
                            EmptyStatePanel(
                                icon = Icons.AutoMirrored.Filled.MenuBook,
                                title = "Aucune fiche Wiki trouvée",
                                subtitle = "Essayez un autre mot-clé ou sélectionnez la catégorie Tout pour afficher les 26 modules."
                            )
                        }
                    }
                } else {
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
                                        modifier = Modifier
                                            .weight(1f)
                                            .semantics { heading() }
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
                if (onOpenModule != null) {
                    item {
                        ModuleInterconnectStrip(
                            targets = listOf(
                                ModuleType.ANALYZE to "Analyze",
                                ModuleType.MASTER to "Master V9",
                                ModuleType.AI_CREATIVE to "IA & Léa",
                                ModuleType.QUICK_ACTIONS to "Actions rapides",
                                ModuleType.REPORTS to "Rapports"
                            ),
                            onOpenModule = onOpenModule
                        )
                    }
                }
            }
        } else if (tab == 1) {
            var guideLang by remember { mutableStateOf("FR") }
            var completedTutIds by remember { mutableStateOf(emptySet<Int>()) }
            val progressFrac = completedTutIds.size.toFloat() / UAO_BEGINNER_TUTORIALS.size.coerceAtLeast(1)

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tutorials_intro_card")
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "GUIDE INTERACTIF (${completedTutIds.size}/${UAO_BEGINNER_TUTORIALS.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.semantics { heading() }
                                )
                                Text(
                                    "${(progressFrac * 100).toInt()} %",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = NominalGreen
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progressFrac },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                                color = NominalGreen,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Text(
                                "Maîtrisez pas à pas UAO System (FR / EN / AR) : cochez chaque étape terminée et ouvrez directement le module correspondant.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("FR" to "Français", "EN" to "English", "AR" to "العربية").forEach { (code, label) ->
                                    FilterChip(
                                        selected = guideLang == code,
                                        onClick = { guideLang = code },
                                        shape = RoundedCornerShape(10.dp),
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("guide_lang_${code.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
                items(UAO_BEGINNER_TUTORIALS, key = { it.id }) { tut ->
                    val isDone = tut.id in completedTutIds
                    val activeTitle = when (guideLang) {
                        "EN" -> tut.titleEn
                        "AR" -> tut.titleAr
                        else -> tut.titleFr
                    }
                    val activeBody = when (guideLang) {
                        "EN" -> tut.bodyEn
                        "AR" -> tut.bodyAr
                        else -> tut.bodyFr
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (isDone) 1.4.dp else 1.dp,
                                color = if (isDone) NominalGreen.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .testTag("tutorial_item_${tut.id}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isDone) NominalGreen.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = activeTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDone) NominalGreen else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics { heading() }
                                )
                                if (isDone) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Étape terminée",
                                        tint = NominalGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = activeBody,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        completedTutIds = if (isDone) completedTutIds - tut.id else completedTutIds + tut.id
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("tutorial_toggle_done_${tut.id}")
                                ) {
                                    Icon(
                                        imageVector = if (isDone) Icons.Default.CheckCircle else Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(if (isDone) "Validé" else "Marquer lu", style = MaterialTheme.typography.labelSmall)
                                }
                                if (tut.module != null && onOpenModule != null) {
                                    FilledTonalButton(
                                        onClick = {
                                            completedTutIds = completedTutIds + tut.id
                                            onOpenModule(tut.module)
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("tutorial_open_${tut.module.id}")
                                    ) {
                                        Text("Ouvrir ${tut.module.shortTitle}", style = MaterialTheme.typography.labelSmall)
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = "Ouvrir module",
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            var repoError by remember { mutableStateOf<String?>(null) }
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
                            .border(1.5.dp, NominalGreen, RoundedCornerShape(16.dp))
                            .testTag("about_creator_card"),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .border(2.dp, NominalGreen, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "MZ",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = MfthCreatorIdentity.FOUNDER_NAME,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    Text(
                                        text = MfthCreatorIdentity.ROLE_TITLE,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = MfthCreatorIdentity.STUDIO_NAME,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = NominalGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Favorite, contentDescription = null, tint = NominalGreen, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "${MfthCreatorIdentity.ORIGIN} · ${MfthCreatorIdentity.COPYRIGHT}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            Text(
                                text = "UAO System · Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                text = "Application ID : ${BuildConfig.APPLICATION_ID}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = {
                                    repoError = null
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(MfthCreatorIdentity.REPOSITORY_URL))
                                        context.startActivity(intent)
                                    }.onFailure {
                                        repoError = "Aucun navigateur détecté. Dépôt : ${MfthCreatorIdentity.REPOSITORY_URL}"
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("about_open_github_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Dépôt officiel UAO-System (GitHub)")
                            }
                            repoError?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                            .testTag("about_philosophy_card"),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "À PROPOS DE MOI · VISION & ENGAGEMENT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                text = MfthCreatorIdentity.MISSION_STATEMENT,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            MfthCreatorIdentity.PHILOSOPHY_PILLARS.forEach { pillar ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        Icons.Default.Verified,
                                        contentDescription = null,
                                        tint = NominalGreen,
                                        modifier = Modifier.size(16.dp).padding(top = 2.dp)
                                    )
                                    Text(
                                        text = pillar,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                if (onOpenModule != null) {
                    item {
                        ModuleInterconnectStrip(
                            title = "EXPLORER LE STUDIO MFTH",
                            targets = listOf(
                                ModuleType.QUICK_ACTIONS to "Actions rapides",
                                ModuleType.PROJECT_MANAGER to "Projets",
                                ModuleType.AI_CREATIVE to "IA & Léa",
                                ModuleType.MASTER to "Master V9",
                                ModuleType.REPORTS to "Rapports"
                            ),
                            onOpenModule = onOpenModule
                        )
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
                            Text("ARCHITECTURE, MODULES & CONFIDENTIALITÉ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
                            Text("26 modules audio & IA · 22 thèmes (dont 7 monochromes) · Taille de texte réglable · Mode Simple & Expert · Lecteur unifié 3 modes · Autopilot V5 & Dossier DIN V7.", style = MaterialTheme.typography.bodySmall)
                            Text("Built with Kotlin, Jetpack Compose Material 3, AndroidX Room/DataStore/Navigation, Kotlin Coroutines, Coil, and Moshi. 100% local-first with zero cloud telemetry.", style = MaterialTheme.typography.bodySmall)
                            Text("MFTH Studio does not claim ownership of third-party open-source libraries, external models (Gemma, Llama, Qwen, Phi, Demucs, Basic Pitch, YourMT3), or online platforms (SoundCloud).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Originals are never overwritten. Local audio is never uploaded automatically.", style = MaterialTheme.typography.bodySmall, color = NominalGreen)
                        }
                    }
                }
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .testTag("about_changelog_card"),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("JOURNAL DES CHANGEMENTS — CONSOLIDATION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
                            Text("• Consolidation 6 phases (26 modules) : interconnectivité directe (« Continuer avec… ») sur tous les modules, Actions rapides élargies (29 raccourcis + chaînes multi-modules), Aperçu A/B des Presets et deltas LUFS/True Peak + filtre/lecture dans Rapports.", style = MaterialTheme.typography.bodySmall)
                            Text("• Confort audio renforcé : gestion complète d'AudioFocus (y compris reprise LIVE), arrêt automatique sur débranchement casque, synchro vitesse MediaSession et lecture Ogg/Opus par blocs sans pic RAM.", style = MaterialTheme.typography.bodySmall)
                            Text("• IA hybride Mode A & Mode B : streaming temps réel (SSE) sur profils API perso + statut/annulation sur LLM GGUF local et Coach Voix IA en 1 clic.", style = MaterialTheme.typography.bodySmall)
                            Text("• Accessibilité & Personnalisation : cibles tactiles >= 48 dp, sémantique TalkBack, taille de texte réglable (85–130 %), 22 thèmes (Cobalt Mix, Terracotta Clay, Monochrome Carbon) et 9 presets vocaux.", style = MaterialTheme.typography.bodySmall)
                            Text("• Profil portable multi-apps MFTH : export/import JSON validé de vos réglages, profils et presets sans jamais exposer vos clés API.", style = MaterialTheme.typography.bodySmall)
                            Text("• Identité & diagnostic : écran de bienvenue, assistant de démarrage 30 s, mode Éco Énergie, journal interne d'erreurs exportable, section « À propos de moi » et Wiki IA interactif.", style = MaterialTheme.typography.bodySmall)
                            Text("• Session 8 — Visualiseur de spectre principal & durcissement : spectre 10 octaves animé sur l'écran d'accueil et en mode Simple (barres/courbe, crêtes peak-hold, inspection tactile/glissée en dB avec retour haptique, curseur de lecture), zéro assertion non-nulle non sécurisée, FileProvider/Auto-Backup durcis et zéro avertissement de compilation.", style = MaterialTheme.typography.bodySmall)
                            Text("• Session 9 — Services système, Actions rapides, IA & Presets : progression m:ss/m:ss en direct sur le widget et la tuile Paramètres Rapides, chaîne rapide « Podcast & Voix Express », 2 prompts système IA spécialisés (Analyse Spectrale & EQ, Cohérence Album), 3 nouveaux presets curatés (Jazz, R&B/Soul, MP3 192k), correction du débit bitrateKbps/dither lors de l'application d'un preset Export et zéro avertissement de dépréciation dans les services de notification.", style = MaterialTheme.typography.bodySmall)
                            Text("• Session 10 — PrivateLM auto-connecté, Export SAF, Santé des pistes & Splash interactif : passerelle officielle PrivateLM avec auto-détection loopback (network_security_config + ACCESS_NETWORK_STATE), export direct vers n'importe quel dossier choisi (Bibliothèque, Export & Batch via SAF OpenDocumentTree), bandeaux minimalistes santé & compatibilité plateformes sur chaque piste, splash MFTH Studio conservé jusqu'au tap utilisateur et cartes IA structurées.", style = MaterialTheme.typography.bodySmall)
                            Text("• Session 11 — Cockpit Analyze + Visualizer Studio, 18 Plateformes Mondiales, Navigation & Splash MFTH Vert : panneau Plateformes Mondiales rétractable/extensible en haut d'Analyze avec sélection multiple et spécifications complètes (Streaming, Club/DJ, TV/Ciné, Podcast), intégration directe du Visualizer Studio dans Analyze, barre d'outils Bibliothèque rétractable, bouton carré LIVE avec réactions IA & workflows directs, Workflow ancré en bas, icône Pentagramme orange UAO et splash MFTH Studio & Mahmoud Zuine animé en vert.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
            }
        }
    }
}
