# Journal de Session — UAO System (2026-12-27)

## Rôle & Règles suivies
- Travail incrémental sans casser les moteurs DSP / mastering existants ni les originaux audio.
- Aucun SDK cloud tiers imposé, zéro clé en clair dans le code ou les journaux (`SecureKeyVault` AES-256-GCM).
- Application compilée et testée après chaque lot de modifications.

---

## Phases traitées dans cette session
- **Phase 1 — Audit complet (Critique / Moyen / Mineur)** :
  - *Critique* : `LiveAudioPlayer` ne gérait pas `AudioFocus`, ni le débranchement casque (`ACTION_AUDIO_BECOMING_NOISY`), et chargeait tout le fichier Ogg/Opus en RAM (`file.readBytes()`). Le streaming SSE réel manquait dans `MultiAiHttpClient`, ainsi qu'un statut/annulation d'inférence sur `LocalLlmRuntimeEngine`. Absence de journal interne d'erreurs capturant les exceptions silencieuses et crashs. `.github/workflows/android-apk.yml` n'avait pas les correctifs de robustesse `sdkmanager` SIGPIPE/`--channel=3` présents dans `scripts/android-apk-ci.yml`.
  - *Moyen* : absence d'un mode unifié `AiPreferredMode` (Hors-ligne, Mode B GGUF d'abord, Mode A API d'abord, Auto Hybride) avec bascule bidirectionnelle, absence de profil portable multi-apps JSON, absence d'écran d'accueil / assistant de premier lancement 30 s, et Wiki statique sans assistant IA interactif.
  - *Mineur* : manque d'un interrupteur unique "Mode Éco Énergie & Basse RAM" coupant splash/animations coûteuses.

- **Phase 2 — Corrections & Consolidation** :
  - Création de `UaoErrorLogStore.kt` (journal borné à 80 entrées dans `filesDir`, `UncaughtExceptionHandler`, masquage automatique des secrets via `SecureKeyVault.redactSecrets`, export `.txt` et effacement).
  - Branchement dans `UaoApplication`, `UaoPlaybackService`, `AbAudioPlayer`, `LiveAudioPlayer`, `UaoAiService`, `LocalLlmRuntimeEngine`, `PortableProfileManager`, et UI dans `OptionsExtraSections.kt`.

- **Phase 3 — Couche Intelligence Artificielle (Mode A SSE + Mode B GGUF)** :
  - **Mode A** : `MultiAiHttpClient.completeTextStreaming` (SSE OpenAI/DeepSeek/Local + Anthropic `content_block_delta`, repli JSON non-SSE, délais d'attente/retries via `AIFallbackManager`, erreurs françaises claires 401/429/timeout/réseau/réponse vide).
  - **Mode B** : `LocalLlmRuntimeEngine` enrichi avec `LlmRuntimeStatus` (`STOPPED`/`LOADING`/`RUNNING`/`ERROR`), `lastRuntimeError`, `isGenerating`, et `cancelActiveGeneration()`.
  - **Routage unifié** : `AiPreferredMode` + `AiSystemPromptPresets` persistés dans `AIProviderManager`, `UaoAiService.streamAdviceRouted`, `AiCenterPanel.kt`, et `ModelManagerScreen.kt`.

- **Phase 6 — Identité, Démarrage, Crash Log, Éco Énergie & Profil Portable** :
  - `MfthSplashOverlay` (~1,15 s, ignorable d'un appui ou en Mode Éco) + `FirstLaunchOnboardingDialog` (30 s, protégé par `prefsReady` après lecture DataStore).
  - `ecoPowerMode` dans `SettingsStore` / `UaoViewModel` / `MainActivity` / `OptionsScreen`.
  - `PortableProfileManager.kt` : export/import JSON validé (`schemaVersion = 1`) des préférences, profils artistes, presets studio et configs IA **strictement sans clés API**.

- **Phase 7 — Wiki IA Interactif & Journal des changements** :
  - `HelpWikiAboutScreen.kt` : carte **Assistant Wiki IA** (`findMatchingWikiEntries` + `buildWikiAssistantPrompt` + `UaoAiService.streamAdviceRouted` avec raccourcis directs vers les modules) et section **Journal des changements** dans l'onglet À propos.

- **Phase 9 — CI, Gradle, Manifest & SDK** :
  - Synchronisation de `.github/workflows/android-apk.yml` avec `scripts/android-apk-ci.yml` (`Java 17` + `Java 21`, `{ yes || true; } | sdkmanager --licenses`, `platforms;android-37.0` / `android-37`, `build-tools;37.0.0`, `ndk;29.0.13113456`, `cmake;3.31.6`, rapport de test en cas d'échec).
  - Permissions et Play Creator Track Policy respectées (Photo Picker / SAF sans permissions de stockage larges, zéro pub).

- **Phase 10 — Audio & Performance** :
  - `LiveAudioPlayer.kt` : gestion complète d'`AudioManager` focus (gain, ducking 30 %, perte transitoire pause/reprise, perte définitive stop), réception `ACTION_AUDIO_BECOMING_NOISY`, rampe anti-clic 192 frames sur PCM, lecture Ogg/Opus par blocs via `RandomAccessFile` (suppression de `file.readBytes()`), prise en charge de `seekRequestMs`.

- **Phase 11 — Vérification & Non-régression** :
  - Session 1 : 52 suites / 278 tests unitaires + Robolectric (`UaoSessionConsolidationTest` inclus) : 0 échec, 0 erreur, 0 ignoré.
  - Session 2 : 53 suites / 282 tests unitaires + Robolectric (`UaoSystemIntegrationPresetsQuickActionsTest` inclus) : 0 échec, 0 erreur, 0 ignoré.
  - `bash scripts/build_apk.sh` : `dist/UAO.apk` généré et vérifié (`51 036 915` octets, SHA-256 `bb51eef72df63969520f0460959996c2301a57dba8859b064ca2b4238203880c`, `assets/basicpitch.tflite` présent). Note environnement : `libai-chat.so` n'est compilé que lorsque `ndk/29.0.13113456` + `cmake/3.31.6` sont présents (présents dans le workflow GitHub Actions, absents du conteneur AI Studio).

---

## Phases traitées dans la Session 2 (Rotation complète)
- **Phase 1 & 2 — Audit & Consolidation ciblée** :
  - Correction d'un bug dans `QuickActionModuleScreen.kt` qui passait `null` au lieu de `latestAnalysis` au moteur de recommandation.
  - Conservation du registre de 17 actions dans `QuickActionsCenter.allActions` et ajout de `UaoLaunchRouter` + `onNewIntent` dans `MainActivity.kt` pour éviter toute perte de contexte sur lancement depuis un raccourci/widget/tuile.
- **Phase 4 — Intégration système Android** :
  - **Raccourcis d'application** (`res/xml/shortcuts.xml` + `MainActivity` `singleTop` + `UaoLaunchRouter`) : Lecteur, Autopilot DIN, Console LIVE et Centre Actions Rapides par appui long sur l'icône.
  - **Tuile Paramètres Rapides** (`UaoQuickTileService.kt` + `UaoQuickTileStateHelper`) : contrôle Lecture/Pause direct ou ouverture studio (compatible API 24–37+, sans permission dangereuse).
  - **Widget écran d'accueil** (`UaoStudioWidgetProvider.kt` + `widget_uao_studio.xml` + `uao_studio_widget_info.xml`) : piste en cours, Précédent / Lecture-Pause / Suivant / Actions Rapides synchronisés en direct depuis `UaoPlaybackService`.
- **Phase 5 — Nouveaux presets & banques studio + Aperçu A/B** :
  - Ajout de 7 nouveaux presets curatés (`Vocals Crisp Modern (-14 LUFS)`, `Podcast / Voix Broadcast (-16 LUFS)`, `Afro / Synth Pop Wide (-12 LUFS)`, `EDM Festival Punch (-9.5 LUFS)`, `De-Sibilance + Warm Clean`, `Studio Archival WAV 24-bit / 96 kHz`, `Streaming & Réseaux AAC 256k`) via `UaoRepository.ensureCuratedPresetsSeeded()` sans dupliquer les profils existants ni écraser les presets perso.
  - Ajout de `duplicatePreset`, garde anti-doublon à l'import JSON, barre de recherche + puces de catégories (`Tout`, `Master`, `Cleaning`, `Export`, `Perso`) et panneau **Aperçu A/B** (`computePresetParamDiffs`) dans `PresetsScreen`.
- **Phase 8 — Actions rapides contextuelles étendues** :
  - `QuickActionsCenter.recommendActionsFromAnalysis` enrichi par télémétrie réelle (`LUFS`, `True Peak`, `clippingSamples`, `dcOffsetLinear`, tags manquants) et contexte de module.
  - `SmartContextAdvisor` enrichi avec actions contextuelles par module (`PRESETS`, `AUDIO_EDITOR`, `VOCAL_STUDIO`, `QUICK_ACTIONS`).
- **Phases 9, 10 & 11 — CI, Play Policy, Audio & Vérification** :
  - Aucune permission sensible ajoutée, cibles tactiles ≥ `48.dp`, `53` suites / `282` tests passés (`0` échec), APK & ZIP regénérés.

---

## Phases traitées dans la Session 3 (Rotation complète)
- **Phase 1 & 2 — Audit ciblé & Consolidation** :
  - Détection par scan statique de deux `IconButton` inférieurs à `48.dp` (`ExtensionCenterDialog.kt` `20.dp` avec `contentDescription = null`, `AiCenterDialog.kt` `24.dp`), correction immédiate vers cibles `>= 48.dp` avec libellés français complets.
  - Ajout de `UaoErrorLogStore.log(...)` sur les blocs d'erreur des écrans `VocalStudioScreen`, `SampleStudioScreen` et `AudioEditorScreen`.
- **Phase 6 — Accessibilité TalkBack, Taille de texte & Nouveaux Thèmes** :
  - **Taille de texte réglable (`uiFontScale`)** : sélecteur `Compact 85 %` / `Normal 100 %` / `Confort 115 %` / `Grand 130 %` persisté dans `SettingsStore`, synchronisé dans `PortableProfileManager`, appliqué globalement via `LocalDensity` dans `MainActivity.kt`, et exposé dans `OptionsScreen` et `QuickAccessHubDialog`.
  - **Sémantique TalkBack** : ajout de `heading()` sur les titres de sections d'`OptionsScreen` et `stateDescription` sur les puces de sélection, ainsi que cibles minimales `48.dp` généralisées sur `VocalSampleFxScreens.kt` et `AudioEditorScreen.kt`.
  - **3 nouveaux thèmes studio WCAG AA/AAA** (`22` thèmes au total dont `7` monochromes) : `Cobalt Mix`, `Terracotta Clay` et `Monochrome Carbon`, avec mise à jour de l'onglet À propos & Changelog (`HelpWikiAboutScreen.kt`).
- **Phase 5 & 3 — Enrichissement Presets Vocaux & Coach Voix IA** :
  - Extension de `VocalPreset` à `9` chaînes curatées (`Podcast Warm`, `Broadcast Spoken`, `Trap Ad-Lib Bright`, `Ballad Air`) via `VocalPreset.toVocalParams()` + bouton **Coach Voix IA · Diagnostiquer ma chaîne** en 1 clic dans `VocalStudioScreen`.
- **Phase 10 — Durcissement Audio & Focus** :
  - `AbAudioPlayer` : préservation des métadonnées actives et journalisation lors d'un refus d'`AudioFocus` pour permettre `retryLastPlay()`, et synchronisation immédiate de la vitesse vers `UaoPlaybackService` (`MediaSession`).
  - `LiveAudioPlayer` : vérification stricte de `requestFocusAndNoisy()` avant reprise dans `togglePause()` pour éviter toute lecture sans focus système.
- **Phases 9 & 11 — CI, Play Policy & Vérification** :
  - Zéro permission ajoutée, zéro SDK publicitaire/cloud tiers, `54` suites / `286` tests unitaires + Robolectric (`UaoSession3AccessibilityAndPresetsTest` inclus) : `0` échec, `0` erreur, `0` ignoré.

---

## Phases traitées dans la Session 4 (Rotation complète)
- **Phase 1 & 2 — Audit ciblé & Consolidation** :
  - Audit complet des écrans visuels (`HelpWikiAboutScreen`, `VisualizerStudioScreen`, `CompareMetaFpWmScreens`, `LiveConsoleScreen`, `CoverStudioScreen`) : repérage des blocs `catch` silencieux, des boutons/puces sans `heightIn(min = 48.dp)`, des libellés Wiki obsolètes et du manque de mise en page adaptative sur tablette/paysage.
  - Ajout de `UaoErrorLogStore.log(...)` sur les erreurs de Wiki IA (`WIKI_AI`), décodage waveform (`VISUALIZER`), aperçu pochette (`METADATA`), sauvegarde presets (`LIVE_CONSOLE`) et décodage EXIF/OOM/export PNG (`COVER_STUDIO`).
- **Phase 7 — Enrichissement du Wiki & À propos** :
  - Mise à jour des fiches `14 · Vocal Studio & Stems HPSS` (9 presets vocaux + Coach Voix IA 1 clic) et `22 Thèmes (dont 7 Monochromes) & Taille de texte` (remplaçant l'ancienne fiche `19 Thèmes`).
  - Ajout de deux nouvelles fiches recherchables : `Accessibilité TalkBack & Écrans Tablette / Paysage` et `Profil Portable MFTH & Journal d'Erreurs`, ainsi que l'entrée Session 4 dans le journal de l'onglet À propos.
- **Phases 6 & 8 — Accessibilité TalkBack, Cibles ≥ 48 dp & Adaptativité Tablette** :
  - Ajout de conteneurs centrés (`widthIn(max = 820–920 dp)`) sur `HelpWikiAboutScreen`, `VisualizerStudioScreen`, `CompareMetaFpWmScreens`, `LiveConsoleScreen` et `CoverStudioScreen`, avec disposition 2 colonnes adaptative via `BoxWithConstraints` (`>= 700 dp`) pour Spectre FFT + Oscilloscope (`VisualizerStudio`) et sélecteurs Piste A / Piste B (`CompareScreen`).
  - Généralisation des hauteurs minimales `48.dp` sur les boutons et `FilterChip`s, ajout de `heading()` sur les titres de cartes et `stateDescription` / `contentDescription` sur les interrupteurs et graphiques `Canvas`.
- **Phase 10 — Clarté & Performance Audio Visuelle** :
  - `VisualizerStudioScreen` : protection `runCatching` sur `extractWaveformPeaks`, boucle indexée sans allocation dans le dessin `WAVEFORM ENVELOPE`, et message explicatif clair lorsque la piste n'est pas WAV ou sans enveloppe.
- **Phases 9 & 11 — CI, Play Policy & Vérification** :
  - Renforcement de `SecureKeyVault.redactSecrets` (masquage automatique des motifs `Bearer`, `sk-` et `AIza` en plus des clés enregistrées).
  - Zéro permission ajoutée, zéro mention `"firebase"`, zéro SDK tiers supplémentaire, `55` suites / `290` tests unitaires + Robolectric (`UaoSession4WikiAndResponsiveTest` inclus) : `0` échec, `0` erreur, `0` ignoré.
  - `dist/UAO.apk` généré et vérifié (`53 508 199` octets, SHA-256 `b18b2717a42daf30c029b5f8f47f6dd9a15a5eeb7c851a102d141e445966d5cc`) et `dist/UAO-System-Android.zip` (`9 309 757` octets, `2 415` entrées).

---

## Phases traitées dans la Session 5 (Rotation complète)
- **Phase 1 & 2 — Audit ciblé & Consolidation** :
  - Audit complet de `ProjectManagerScreen.kt`, `MidiStudioScreen.kt`, `SoundCloudScreen.kt`, `ExportBatchPresetsReportsSettingsScreens.kt`, ainsi que des catalogues `CoverProjectStore`, `SoftSynth` et `UaoRepository`.
  - Ajout de `UaoErrorLogStore.log(...)` sur les blocs `catch` de sauvegarde/export JSON (`PROJECTS`), import MIDI / rendu SoftSynth / export SMF / Audio-to-Key / Basic Pitch (`MIDI_STUDIO`) et ouverture de liens externes (`SOUNDCLOUD`).
- **Phase 5 — Enrichissement : presets & palettes multi-modules** :
  - `CoverProjectStore.curatedPalettes` : passé de `5` à **`10`** palettes studio uniques (`cobalt`, `terracotta`, `neon_dusk`, `mono_carbon`, `gold_noir`).
  - `SoftSynth.BUILT_IN_PRESETS` : passé de `15` à **`18`** presets uniques (`organ_tone`, `fm_glass`, `warm_analog_bass`).
  - `UaoRepository.ensureCuratedPresetsSeeded()` : ajout idempotent de **`3`** nouveaux presets curatés (`Vinyl Warm Analog (-13 LUFS)`, `Lo-Fi Chill Tape (-15 LUFS)`, `De-Hum US 60 Hz + Clarity`).
- **Phases 6 & 8 — Accessibilité TalkBack, Cibles ≥ 48 dp & Adaptativité Tablette** :
  - Ajout de conteneurs centrés (`Box` + `widthIn(max = 820–860 dp)`) sur `ProjectManagerScreen`, `MidiStudioScreen`, `SoundCloudScreen` et les 5 écrans d'`ExportBatchPresetsReportsSettingsScreens` (`Export`, `Batch`, `Presets`, `Reports`, `Settings`).
  - Généralisation de `.heightIn(min = 48.dp)` sur les boutons et puces (y compris les puces de presets SoftSynth), ajout de sémantiques TalkBack (`heading()`, `stateDescription`, `contentDescription`) dont les cellules du Piano Roll (`MidiStudioScreen`).
  - Mise à jour du journal des changements Session 5 dans `HelpWikiAboutScreen.kt`.
- **Phases 9, 10 & 11 — CI, Play Policy & Vérification** :
  - Zéro permission ajoutée, zéro mention `"firebase"`, `SMALL_ICON_BUTTONS: []`, `56` suites / `294` tests unitaires + Robolectric (`UaoSession5PresetsAndScreensTest` inclus) : `0` échec, `0` erreur, `0` ignoré.
  - `dist/UAO.apk` généré et vérifié (`53 523 069` octets, SHA-256 `d5d67ec53753af8d0fb3433aa47b67b51abd74c40a4f38c7883c6f0bf608ddff`) et `dist/UAO-System-Android.zip` (`9 313 299` octets, `2 416` entrées, SHA-256 `810ae454f0a1da268194ee8a2f5b302da947cc495c3cdd87e61b18dd633e810c`).

---

## Phases traitées dans la Session 6 (Rotation complète)
- **Phase 1 & 2 — Audit ciblé & Consolidation des 7 écrans restants** :
  - Audit de `DashboardScreen.kt`, `ModulesHubScreen.kt`, `LibraryScreen.kt`, `AnalyzeScreen.kt`, `CleanMasterEnhanceScreens.kt`, `CreativeAiStudioScreen.kt` et `ModelManagerScreen.kt`.
  - Ajout de `UaoErrorLogStore.log(...)` sur les 5 blocs `catch` auparavant silencieux : export TXT (`ANALYZE`), assistant IA & génération paroles (`CREATIVE_AI`), vérification hash & inférence LLM locale (`MODEL_MANAGER`).
- **Phases 6 & 8 — Accessibilité TalkBack, Cibles ≥ 48 dp & Adaptativité Tablette** :
  - Ajout de conteneurs centrés (`Box` + `widthIn(max = 860–920 dp)`) sur les 7 écrans principaux (y compris le lecteur intégré de `LibraryScreen`, la grille adaptative de `ModulesHubScreen` et les 3 onglets de `ModelManagerScreen`).
  - Généralisation de `.heightIn(min = 48.dp)` sur les puces et boutons principaux (`FilterChip`, `AssistChip`, `Button`, `OutlinedButton`, `TextButton`) et ajout de sémantiques TalkBack (`heading()`, `stateDescription`, `contentDescription`).
  - Mise à jour du journal des changements Session 6 dans `HelpWikiAboutScreen.kt`.
- **Phases 9, 10 & 11 — CI, Play Policy & Vérification** :
  - Zéro permission ajoutée, zéro mention `"firebase"`, `SMALL_ICON_BUTTONS: []`, `57` suites / `298` tests unitaires + Robolectric (`UaoSession6ScreensAndDiagnosticsTest` inclus) : `0` échec, `0` erreur, `0` ignoré.
  - `dist/UAO.apk` généré et vérifié (`53 547 365` octets, SHA-256 `2335946ca82cbb8f81224c8ce4b79402db4e086155cf543c66922e5f68c6b398`) et `dist/UAO-System-Android.zip` (`9 317 473` octets, `2 417` entrées, SHA-256 `6666e99019522ecde9d754f0e5a2bea5d335aa40632d1f46d373d11734a4e440`).

---

## Phases traitées dans la Session 7 (Rotation complète)
- **Phase 1 & 2 — Migration complète `Icons.AutoMirrored` (RTL prêt)** :
  - Audit statique de tout `app/src/main/java/com/example/ui/` et migration propre de **23 fichiers** (`17` types d'icônes directionnelles : `CompareArrows`, `ArrowForward`, `PlaylistPlay`, `PlaylistAdd`, `QueueMusic`, `Undo`, `Redo`, `Label`, `MenuBook`, `ShowChart`, `Sort`, `ViewList`, `VolumeUp`, `VolumeOff`, `Send`, `OpenInNew`, `HelpOutline`) vers `Icons.AutoMirrored.Filled.*`.
  - Résultat vérifié : **`REMAINING_DEPRECATED_ICONS: []`**.
- **Phase 6 — Accessibilité & Harmonisation des Dialogues restants** :
  - `LibraryPhase2Dialogs.kt`, `V10MasteringStudioDialog.kt`, `V9SmartPlayerSheet.kt` et `ProfilesAndSetupScreens.kt` : généralisation de `.heightIn(min = 48.dp)` sur les boutons/puces (`Close`, `Cancel`, `Save`, `Delete`, `Rescan`, `JSON`, `Add Folder`, `New Profile`, `MFTH Ref`) et ajout de sémantiques TalkBack (`heading()`, `stateDescription`).
  - Mise à jour du journal des changements Session 7 dans `HelpWikiAboutScreen.kt`.
- **Phases 9, 10 & 11 — CI, Play Policy & Vérification** :
  - Zéro permission ajoutée, zéro mention `"firebase"`, `SMALL_ICON_BUTTONS: []`, `REMAINING_DEPRECATED_ICONS: []`.
  - `57` suites / `298` tests unitaires + Robolectric : `0` échec, `0` erreur, `0` ignoré.
  - `dist/UAO.apk` généré et vérifié (`54 625 824` octets, SHA-256 `465986bc32c384747ddc21d3e402a8dbb62ce21c4b8b27259d3f76f5e1fa2a2c`) et `dist/UAO-System-Android.zip` (`9 319 260` octets, `2 417` entrées, SHA-256 `76a9009191cb0072ebcdee7a01fcea97f45ca975c612e76eb223de990534d9e8`).

---

## Zones encore fragiles à surveiller
- La compilation native C++ de `libai-chat.so` (`llama-android`) dépend du NDK `29.0.13113456` + CMake `3.31.6` sur le runner GitHub Actions (non exécutable localement dans ce conteneur sans NDK).
- Vérifier sur téléphone/tablette réel après installation : rendu tablette/paysage de tous les écrans principaux et dialogues consolidés, support RTL (ex. arabe) avec les nouvelles icônes `AutoMirrored`, échelle de texte `115 %` / `130 %` sur petits écrans (`360 dp`), appui long icône (4 raccourcis), tuile Paramètres Rapides, widget *UAO Studio*, et écoute Bluetooth/filaire sous `LiveAudioPlayer`.

## Top 3 des priorités pour la prochaine session
1. Vérifier la réussite du run GitHub Actions sur le prochain push (y compris `lib/arm64-v8a/libai-chat.so`).
2. Effectuer une session d'écoute et de navigation réelle sur smartphone/tablette (Ogg Opus long, casque filaire/Bluetooth, widget + tuile, Piano Roll, mode arabe RTL).
3. Poursuivre l'enrichissement fonctionnel à la demande (nouvelles recettes IA/DSP, nouveaux presets ou exports).
