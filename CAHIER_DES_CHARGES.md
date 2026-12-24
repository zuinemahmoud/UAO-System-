# CAHIER DES CHARGES — UAO System (Android Edition)

> **Dépôt Android officiel (référence)** : `https://github.com/zuinemahmoud/UAO-System-`  
> **Dépôt historique Python/Termux** : `https://github.com/zuinemahmoud/UAO-System`  
> **Version actuelle** : `1.0` (`versionCode = 1`, `app/build.gradle.kts`)  
> **Plateforme** : Android natif (Kotlin 2.4.21, Jetpack Compose Material 3, Gradle Kotlin DSL, `compileSdk/targetSdk = 37`, `minSdk = 24`)

---

## 1. Vision & Principes Absolus
Station audio numérique universelle, modulaire, locale et hors ligne, adaptée aux appareils modestes (cible **4 Go de RAM**).
- **Universalité** : aucun artiste, studio, label ou copyright n'est imposé par défaut. **MFTH Studio** est fourni uniquement comme profil de référence indépendant, préconfiguré et modifiable (`isDefault = false`).
- **Sécurité des masters** : les originaux ne sont jamais écrasés ; chaque sortie est écrite atomiquement via `UAO-DATA/TEMP/` vers un dossier séparé, puis vérifiée (taille, lisibilité, durée, canaux, **SHA-256 source inchangé**).
- **Confidentialité & IA opt-in** : aucun upload audio sans consentement explicite ; aucune clé API codée en dur ou publiée sur GitHub.
- **Permissions minimales** : zéro permission large de stockage (`READ_EXTERNAL_STORAGE`/`MANAGE_EXTERNAL_STORAGE`) ; accès via Android **SAF** (`OpenMultipleDocuments` / `CreateDocument`) et **Photo Picker**.

---

## 2. Audit Phase 1 du projet Android existant (état réel sur disque)

### 2.1 Déjà présent et opérationnel
- **Fondations Android** : Kotlin, Compose BOM `2026.06.01`, Material 3, Navigation, Room `2.7.0` (KSP), DataStore `1.1.7`, Coroutines `1.10.2`, Firebase AI Logic + App Check (`UaoAiService.kt`).
- **Sécurité & stockage** : `PathSecurity.kt` (anti-traversal, symlink guard, écriture atomique, SHA-256 streaming 32 Ko), `UaoStorageManager.kt` (`UAO-DATA/{MUSIC,OUTPUT,REFERENCES,REPORTS,TEMP}`, droits POSIX `0700`/`0600`), exclusions `backup_rules.xml` & `data_extraction_rules.xml`, `FileProvider` non exporté.
- **Moteurs DSP/métiers de base (12 modules)** : `AudioAnalyzer` (M1), `AudioCleaner` (M2), `UaoV9MasteringEngine` (M3 V9 Pro 10 étages), `AudioEnhancer` (M4), `AudioComparator` + `AbAudioPlayer` A/B/C loudness-matched (M5), `MetadataEditor` RIFF `INFO` + sidecar JSON (M6), `AudioFingerprinter` local FFT (M7), `AudioWatermarker` BPSK 16,2 kHz I/Q (M8), `AudioConverter` WAV 16/24-bit + AAC `.m4a` via `MediaCodec`/`MediaMuxer` (M9), `runPipeline` & batch séquentiel (M10), `PresetDao` + import/export JSON (M11), `OperationReportDao` + `UaoJsonReportBuilder` (M12).
- **Nouveaux socles Phase 1 ajoutés** :
  - `core/models/ReferenceProfiles.kt` (`ArtistProfile`, profil universel neutre + profil de référence optionnel `MFTH Studio`).
  - `core/dsp/MfthReferenceChain.kt` (chaîne validée protégée exacte : `highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true`, **zéro EQ/saturation/exciter/widening/multibande/soft-clip**).
  - `core/qa/AudioQualityVerifier.kt` (contrôle qualité post-traitement : existence, taille, lisibilité WAV, durée, canaux, hash source byte-identique).
- **Packaging & scripts vérifiés** : `scripts/build_apk.sh` (`dist/UAO.apk` + `.sha256`), `scripts/package_android_zip.sh` (`dist/UAO-System-Android.zip` sous `android/`), `BUILD_ANDROID_TERMUX.md`, `INTEGRATION_GITHUB.md`.

### 2.2 Partiellement présent
- **Multilingue / Français** : `strings.xml` ne contient que 26 entrées (en anglais) ; libellés majoritairement codés en dur dans les Composables.
- **Navigation** : 5 onglets (`Library`, `Modules`, `Batch`, `History`, `Settings`) contre 11 destinations cibles (`Dashboard`, `Music Library`, `Audio Tools`, `Artists & Profiles`, `Albums & Covers`, `Fingerprinting`, `Watermark`, `AI Studio`, `Batch Processing`, `Reports`, `Settings`).
- **Music Library** : import SAF, recherche, filtres, tri, sélection multiple présents ; manquent scan de dossiers persistés, playlists/collections, regroupement Artistes/Albums, détection fichiers incomplets/corrompus, pagination.
- **Watermark** : marquage numérique I/Q BPSK présent ; séparation explicite A (métadonnées) / B (audible) / C (numérique) à exposer dans l'UI.
- **Metadata & Covers** : écriture RIFF `INFO` WAV + aperçu Photo Picker présents ; manquent gestion complète Front/Back/Spine/Carré/Promo, crop/resize, WebP, lecture artwork intégré et écriture binaire MP3/FLAC/M4A/OGG/OPUS.
- **AI Studio** : uniquement Firebase Gemini ; manquent `AI Provider Manager` multi-fournisseurs, Android Keystore pour clés utilisateur, compteur de coût et `Remote Compute Engine` optionnel.
- **Reports** : JSON persisté + partage `FileProvider` ; manque export TXT et branchement systématique d'`AudioQualityVerifier` sur chaque rendu.

### 2.3 Modules absents (à développer dans les phases suivantes)
- **Dashboard** (vue d'accueil métriques/tâches/stockage/état IA).
- **Artist Profiles + `QUICK TAG`** (persistance Room, CRUD, aperçu avant écriture en masse).
- **Setup Assistant (`uao setup`)** (configuration initiale persistée dans DataStore).
- **Albums & Covers Manager** (entités Room, versions, crop/resize).
- **WorkManager** (exécution fiable des tâches longues en arrière-plan).
- **Android Keystore secrets manager** (protection locale des clés API tierces).
- **Remote Compute Engine** (adaptateur local/distant/hybride).
- **Playlists & Collections** + **Dossiers surveillés persistés**.
- **Tests UI Compose (`createComposeRule`) et tests fichiers vides/corrompus/volumineux**.

### 2.4 Dépendances
- **Actives** : Compose BOM `2026.06.01`, Material 3 + Icons Extended, Navigation Compose `2.8.9`, Lifecycle `2.8.7`, Room `2.7.0` (KSP `2.3.14`), DataStore `1.1.7`, Coroutines `1.10.2`, Moshi `1.15.2`, LiteRT `2.4.2` (runtime local hors ligne Basic Pitch), JUnit `4.13.2`, Robolectric `4.16.1`. **Firebase / Gemini / App Check supprimés.**
- **Présentes mais commentées dans `app/build.gradle.kts`** : `coil-compose` (`2.7.0`), `okhttp` (`4.10.0`), `retrofit` (`2.12.0`).
- **À évaluer plus tard (non ajoutées en Phase 1)** : `work-runtime-ktx`, `paging-compose`, binaires natifs optionnels (`ffmpeg`, `fpcalc`, `audiowmark`).

### 2.5 Problèmes d'architecture & risques 4 Go RAM
1. **Fichiers trop volumineux** : `UaoViewModel.kt` (950 lignes), `UaoRepository.kt` (812), `CompareMetaFpWmScreens.kt` (623), `ExportBatchPresetsReportsSettingsScreens.kt` (613), `CleanMasterEnhanceScreens.kt` (501).
2. **Couplage Room / ViewModel** : `loadMetadataDraftFor` accède directement à `WavCodec`/`MediaDecoder` dans le ViewModel ; `UaoDatabase` est en `version = 1` avec `exportSchema = false` (migrations à préparer dès Phase 2).
3. **Tâches longues dans `viewModelScope`** : risque d'interruption si l'OS tue l'activité → migrer vers `WorkManager` en Phase 8.
4. **GC & mémoire dans `UaoV9MasteringEngine.kt`** : allocations `DoubleArray(ch)` par échantillon en mode multibande/lookahead et `chunkFrames = 2048` codé en dur (à optimiser pour `lowRamMode` en Phase 5/9). *(La nouvelle `MfthReferenceChain.kt` réutilise déjà son buffer `outBuf` et respecte `chunkFrames`.)*
5. **Bibliothèque non paginée** : `audio_tracks` observe la table complète en mémoire → prévoir pagination dès Phase 2.
6. **`AbAudioPlayer`** : `MediaPlayer.prepare()` synchrone à passer en `prepareAsync()` ou `Dispatchers.IO`.

---

## 3. Feuille de route par phases
| Phase | Contenu | État |
|-------|---------|------|
| **Phase 1** | Audit complet, cahier des charges aligné, `ArtistProfile` (universel + `MFTH Studio` optionnel), `MfthReferenceChain` protégée, `AudioQualityVerifier` + tests | **Validé** |
| **Phase 2** | Room v2 (`MIGRATION_1_2` sans perte), tables `playlists`, `playlist_tracks`, `watched_folders`, `LibraryDiagnostics`, scan SAF `OpenDocumentTree` persisté (`DocumentsContract`), UI modulaire `LibraryPhase2Dialogs.kt` + workflow `.github/workflows/android-apk.yml` | **Validé** |
| **Phase 3** | Room v3 (`MIGRATION_2_3` sans perte), `artist_profiles` + `MFTH Studio` optionnel (`isDefault = false`), `QUICK TAG` avec aperçu avant écriture (`overwriteExisting = false` par défaut, copies/sidecars), `Setup Assistant` (`uao setup` DataStore), UI modulaire `ProfilesAndSetupScreens.kt` *(Albums & Covers à suivre)* | **Validé** |
| **Phase 4** | `DashboardScreen` (KPIs, actions rapides, opérations récentes, état moteurs/confidentialité), `AnalyzeScreen` (playhead live, conformité plateformes, export/partage **TXT** via `UaoTxtReportBuilder`), `ReportsScreen` partage **TXT**, `CompareScreen` (curseur de synchro + compensation loudness affichée) | **Validé** |
| **Phase 5** | Intégration UI `MFTH Studio` protégée (`_master_mfth.wav`, `useMfthReferenceChain = false` par défaut), branchement `AudioQualityVerifier` dans Clean/Master/Enhance/Pipeline | **Validé** |
| **Phase 6** | Watermark séparé en 3 couches : **A · Métadonnées** (`RIFF INFO`), **B · Audible** (cue -24 dB en fin de copie), **C · Numérique** (BPSK I/Q 16,2 kHz) ; empreinte locale FFT *(AcoustID optionnel en slot Keystore)* | **Validé** |
| **Phase 7** | AI Studio (`AiProviderId` multi-fournisseurs, `SecureKeyVault` Android Keystore AES-256-GCM, `AiUsageTracker` requêtes/caractères réels branché sur Gemini, `AiStudioVaultDialog`) *(adaptateurs OpenAI/Anthropic/Remote/AcoustID en attente)* | **Validé** |
| **Phase 8** | Batch Processing résilient via `BatchExecutionManager` (checkpoint JSON atomique sans dépendance `WorkManager`, sauvegarde par piste, reprise au démarrage, purge sur succès complet) | **Validé** |
| **Phase 9** | Localisation FR (`res/values-fr/strings.xml` en parité avec `values/strings.xml`), suite `UaoPhases5To9Test`, build APK + ZIP d'intégration vérifiés *(tests UI Compose & essai appareil physique à effectuer par l'utilisateur)* | **Validé (local)** |
| **Évolution Master** | Mode A/B (`Listen & Library` ↔ `Studio & Editing`), **8 styles Mastering gratuits** (`UNIVERSAL` → `PUNCH` + `LIGHT/NORMAL/HEAVY`), **Audio Editor** non destructif, **Vocal Studio**, **Sample Studio**, **FX Library**, **Scripts JSON sécurisés & Lyrics IA**, **Model Manager** (catalogue LiteRT-LM/Demucs/Basic Pitch/YourMT3 + check SHA-256 SAF), **SoundCloud Hub** séparé (liens officiels + slot Keystore), **Wiki/About MFTH Studio © 2010–2026**, localisation **EN/FR/AR** (`values-ar/`) | **Validé (local)** |
| **Mission Globale (22 Modules)** | Fix clipping stéréo par canal + détection résonance spectrale (`AudioAnalyzer`), `REVERSE`/`pitchShiftWav` en streaming RAM constante (< 128 Ko), Mixage Multipiste 2 pistes & Crossfade Join (`AudioEditorEngine`), `VocalStudioEngine`, `SampleStudioEngine`, **21 · MIDI Studio**, **22 · Project Manager**, chaînes EN/FR/AR | **Validé (local)** |
| **Directive V2 (P0–P3)** | **P0-1** limite stricte LLM `< 900 Mio` (`gemma3n_e2b`, `qwen25_15b_q4`, `phi35_mini_q4` exclus ; séparation fichier/RAM load/RAM inférence/disque temp), **P0-2** SRC continu multi-taux dans `mixTracksWav`, **P0-3** `ProjectStore` transactionnel via AndroidX `AtomicFile`, **P1** `MidiGenerator` hors ligne + `SoftSynth` (5 oscillateurs, ADSR, SVF, 7 presets dont `Piano Synth` synthétique), **P2** `ModelOrchestrator` (verrou moteur unique, `MemoryInfo`, téléchargement SHA-256 à la demande) + `BasicPitchEngine` (`litert:2.4.2`, révision épinglée, stitching multi-fenêtres), **P3** audit `SecureKeyVault`, règles `proguard-rules.pro` conservatrices, `Demucs` reporté | **Validé (local)** |
| **Directive V4.2 (25 Modules)** | **P0** LLMs `gemma3_1b_q4`/`llama32_1b_q4` passés `DEFERRED` (`selectable = false`), `ModelOrchestrator` refuse disque `<= 0 Mo` + `registerReleaser`/`unloadCurrent()`, `BasicPitchEngine` contrat tenseur explicite + diagnostics + anti-aliasing 22,05 kHz, `mixTracksWav` zéro allocation `Pair` + noyau FIR Hann-sinc anti-aliasing, `ProjectStore` `ProjectLoadResult` (`.corrupt.bak` + refus écrasement aveugle) ; **Phase D** 4 thèmes WCAG AA + modes `NORMAL`/`EXPERT` DataStore ; **Phase E/F/G/H** **`23 · LIVE Audio Console`** (`LiveDspChain`, `LiveAudioPlayer`, `LivePresetManager`), **`24 · Visualizer Studio`**, **`25 · Cover Studio`** Phase 1 (Photo Picker), **`SmartAutoEngine`** hors ligne ; `System LIVE` (`AudioPlaybackCapture`) reporté | **Validé (local)** |
| **V4.3 (Stabilité & Qualité Audio)** | **P0** déduplication `.corrupt.bak` (`ProjectStore` + `LivePresetManager`) & écrans de récupération hors thread UI, `BasicPitchEngine` filtre passe-bas Butterworth 4e ordre plein taux avant décimation + `inferenceLock` anti-crash `unloadCurrent()`, `CoverStudioScreen` anti-OOM `inSampleSize` 2 passes (max 1600 px) + rotation EXIF API-24 + recyclage Bitmap + rendu hors UI ; **P1** `LiveDspChain` télémétrie double-buffer zéro alloc + biquads RBJ mis en cache + compresseur soft-knee 6 dB + limiteur **APRÈS** Output Gain + `monoFoldDown` + anneau FFT 1024, `LiveFftAnalyzer` vraie FFT Hann 1024 pts + Peak Hold, `LiveAudioPlayer` fix course `AtomicLong` + pause/reprise réelle + seek + diagnostics underrun/write + nettoyage WAV temp, `AbAudioPlayer` `prepareAsync()` + AudioFocus + `BECOMING_NOISY` + exclusion mutuelle LIVE ; **P2** divulgation progressive réelle `NORMAL`/`EXPERT` (`LocalExperienceMode`) + `SmartAutoEngine` résolution de conflits affiché dans `AnalyzeScreen` | **Validé (local)** |
| **V4.4 (Arbitrage Audio & Export HQ)** | Matrice d'arbitrage `AUDIO_ARBITRAGE_V44.md` (`MediaCodec` vs FFmpeg/libFLAC/LAME/libopus/libvorbis/FDK-AAC, `libebur128`, `libsoxr`, `Oboe/AAudio`, `RNNoise`), **WAV bit-perfect** (`WavCodec.copyWavBitPerfect`), **TPDF strict 16 bits** uniquement lors d'une réduction de profondeur, **conservation de la fréquence source par défaut** (`preserveSourceSampleRate = true`), **SRC offline Hann-sinc** anti-aliasing remplaçant l'interpolation linéaire dans `AudioConverter`, 4 niveaux `ExportQualityLevel` réels (`128/192/256/320 kbps` AAC), formats optionnels `FLAC/MP3/OGG/Opus` clairement marqués non embarqués, **vérification post-encodage/décodage** (`AudioQualityVerifier.verifyExportPostDecode`) détectant clipping & overshoot True Peak réel | **Validé (local)** |
| **V5.0 (Intelligent Auto / AI Audio Autopilot)** | Orchestrateur fermé `core/autopilot/` (`MEASURE -> DECIDE -> ACT -> VERIFY -> ROLLBACK/ADAPT -> DELIVER`), `AudioToolRegistry` déclarant les outils réels & absents, 3 niveaux (`Auto Analyse` / `Auto Execute` / `Auto Intelligent`), 7 objectifs, **no-op valide** sur piste propre, protection masters existants & conversion bit-perfect, `QualityGuardian` (rollback + repli conservateur), checkpoints `autopilot_checkpoint.json` + garde `StatFs >= 32 Mo` + `ModelOrchestrator.unloadCurrent()`, **DIN (Dossier Intelligent de Production)** en 4 formats (Résumé, Technique TXT, JSON, PDF multi-pages), **Contextual Auto** dans 12 modules (+ Album-aware Batch), **UAO AI Companion** FR/EN déterministe hors ligne (`AUTOPILOT_V5_ARCHITECTURE.md`, `DIN_SPEC_V5.md`) | **Validé (local)** |
| **V7 (Identité Embarquée, Model Manager & Multi-IA)** | `ChromaprintPureEngine` Kotlin pur + `AudioFingerprintEngine`, `MusicIdentifierManager` (14 types d'ID, check digits), `AudioMetadataEngine`, `WatermarkEngine` (BPSK + HMAC), `EmbeddedComponentRegistry` (18 composants ; `native_fpcalc`/`native_audiowmark` `UNAVAILABLE`, `native_ffmpeg` non embarqué), `ModelCatalog` (`< 900 Mio`), `ModelOrchestrator` (HTTP Range, garde disque fail-closed, SHA-256), Multi-IA (`AIProviderManager` sync `routingChain.primaryId` ↔ `isDefault`, `AIRouter`, `AIFallbackManager`, `AiConversationStore`) | **Validé (local)** |
| **V8 (Audio Intelligence & Comparaison)** | `core/intelligence/` : `AudioIntelligenceEngine` (mesures réelles séparées des estimations/IA), `AdvancedAudioComparisonEngine` (compensation loudness anti-biais), `AdaptiveProcessingPlanner`, `AlbumIntelligenceEngine`, `PersonalAudioProfile`, `QualityControlEngine`, `V8SessionReportGenerator`, `DinV8Orchestrator` | **Validé (local)** |
| **V9 (Smart Library, Lecteur VLC-Class & Quick Actions)** | `SmartPlaybackQueue`, `TrackIntelligenceModel` (9 onglets hors thread UI), `QuickActionsCenter` (17 actions), `UaoPlaybackService` (`PREV`/`NEXT`, `MediaSession`, notifications), `V9SmartPlayerSheet.kt` câblé dans `LibraryScreen.kt` | **Validé (local)** |
| **V10 (AI Mastering & Processing Studio)** | `V10ProcessingCatalog` (10 presets, bornes strictes), `V10ModularDspChain` (streaming 4096 frames non destructif), `V10AiMasteringEngine` (`NO_TREATMENT_NEEDED` en ignorant `CLEAN_SIGNAL` `INFO`, undo/redo, QC V8), `V10MasteringStudioDialog.kt` (3 modes, 4 onglets) | **Validé (local)** |
| **V11 (Final Audio Restoration & Production Studio)** | `AudioRestorationEngine.kt` (True De-Clip Hermite, Spectral De-Noise STFT OLA, De-Click/De-Crackle anti-transitoires, De-Hum 50/60 Hz × 5 / De-Hiss, Vocal Restoration, AI Artifact Cleaner, tuiles STFT bornées & Spectral Repair, Reference Match ±3,5 dB), correctifs P0/P1 (`atomicCreateNew`/`atomicReplaceControlled`, `mixTwoWavs` O(1) RAM, parité Preview/Render, QC troncature, calibration FFT/THD/SNR), `V11RestorationStudioDialog.kt` (`LibraryScreen` 2×2), `docs/V11_FINAL_REPORT.md` | **Validé (local — gel fonctionnel)** |

---

## Mission V12.1 — état de l’audit et du correctif local

État vérifié sur le dépôt distant au commit `68e262d19976d0841f53ad8f1ebc4511ea9b7740` et sur une branche locale dédiée non publiée :

- **IA locale — intégration native ajoutée, validation matérielle restant à faire** : le faux générateur GGUF a été retiré et remplacé par le module JNI Android officiel llama.cpp. Le chargement, la génération et l’auto-test passent désormais par llama.cpp. Aucun modèle réel n’est déclaré vérifié avant téléchargement officiel, somme SHA-256 épinglée et test ARM64 sur appareil. Le catalogue reste non sélectionnable tant que cette vérification n’est pas réalisée.
- **Téléchargements** : `ModelOrchestrator` contient un téléchargeur avec reprise et validation SHA-256, mais le bouton du catalogue V12 n’y était pas connecté. Le bouton affiche maintenant un état indisponible plutôt qu’un faux téléchargement. Les URL, tailles, licences, compatibilités et sommes du catalogue GGUF n’ont pas été vérifiées indépendamment.
- **Fournisseurs IA** : adaptateurs HTTP et coffre Android Keystore présents; tests locaux basés sur MockWebServer, sans validation contre des comptes/API de production. Le test Firebase Gemini emprunte maintenant le chemin de génération Firebase AI Logic au lieu de renvoyer un succès synthétique; un test avec compte et réseau réels reste à effectuer.
- **Audio/extensions** : traitements DSP Kotlin, MediaCodec/MediaMuxer, empreinte Kotlin et tatouage BPSK/HMAC sont présents. Ils ne sont pas équivalents à FFmpeg, Chromaprint/fpcalc ou audiowmark, non embarqués. Les clients AcoustID/MusicBrainz ne sont pas validés par requête live.
- **Lecture/workflow** : `VlcPlayerDialog` n’est pas branché à un moteur audio (les commandes observées changent l’état Compose); d’autres composants de lecture existent séparément. Le workflow hybride mesure et traite réellement le WAV, mais l’inférence locale est indisponible et son plan DSP reste déterministe.
- **Validation** : Actions `51233673882` a réussi sur le SHA de référence et produit l’artefact de base. La compilation des changements locaux n’a pas pu être exécutée : le conteneur ne résout pas `dl.google.com` et ne peut donc pas obtenir le plugin Android Gradle. Aucun appareil Galaxy A05s n’est disponible pour un test physique.

## 4. Transparence Dépôt & Tests
- **Push GitHub / PR** : aucune publication ou PR n’a été faite. Les changements V12.1 restent non commités sur `copilot/v12.1-llm-runtime-safety`.
- **APK debug de référence seulement** : artefact `UAO-Debug-APK` du workflow `51233673882`, associé au SHA `68e262d19976d0841f53ad8f1ebc4511ea9b7740`, taille APK `50 561 325` octets, SHA-256 `fceb86198a02a61306cec6f64e5cb18d1750e2ed4719c9a82cd0be012177f8ed3`. Ce n’est pas un APK des modifications locales.
- **Archive d'intégration GitHub** : `dist/UAO-System-Android.zip` générée via `bash scripts/package_android_zip.sh` (fichiers sous `android/`).
- **Tests** : le workflow de référence a réussi son étape combinée tests + APK. Les tests après modifications locales n’ont pas été exécutés faute d’accès DNS au dépôt Google/Maven pour résoudre le plugin Android Gradle; les anciens nombres de tests dans les rapports V11 ne valident pas ces changements.
- **Composants non embarqués / reportés** : `ffmpeg`/`ffprobe`/`fpcalc`/`audiowmark`/`libFLAC`/`LAME`/`libopus`/`libvorbis` natifs non embarqués (`bundledInApk = false` ; noter que le conteneur Linux hôte peut contenir `/usr/bin/ffmpeg` hors APK) ; `WorkManager` en arrière-plan OS reporté (reprise par checkpoint atomique implémentée) ; `Demucs` reporté ; `System LIVE` (`AudioPlaybackCapture`) reporté ; `assets/basicpitch.tflite` (`842 628` octets, SHA-256 `90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a`) et `libLiteRt.so`/`liblitert_jni.so` sont inclus dans l'APK (inférence `.tflite` réelle **NON EXÉCUTÉE** en JVM) ; runtime `LiteRT-LM` LLM **non intégré** (modèles LLM locaux `DEFERRED`, non sélectionnables).
- **Test matériel Samsung Galaxy A05s (Android 15, 4 Go RAM)** : **NON EFFECTUÉ** (pas d'émulateur ni d'appareil physique dans cet environnement cloud).

## Correctif V12.1 — Fiabilité des tests LLM (23/12/2026)

- [x] Supprimer l'hypothèse fragile selon laquelle tout message d'échec doit contenir le mot `runtime`.
- [x] Vérifier qu'un auto-test en échec fournit une explication non vide, ne génère aucun token et laisse le moteur déchargé.
- [x] Vérifier que `generateText()` refuse une génération lorsqu'aucun modèle local n'est actif.
- [ ] Valider les tests unitaires complets et la génération de l'APK par GitHub Actions.
- Règle : ne jamais contourner ou désactiver un test de sécurité pour obtenir artificiellement un build vert.

## Correctif de compatibilité Android — UAO Alpha
La bibliothèque native llama Android doit rester compatible avec le
`minSdk = 24`. Toute API Android introduite après ce niveau doit être
protégée à la compilation ou remplacée par un fallback compatible.
Le filtrage des logs utilise `__android_log_is_loggable()` uniquement
lorsque `__ANDROID_API__ >= 30`. Pour les API antérieures, le filtrage
repose sur `LOG_MIN_LEVEL`. La compilation NDK sur les ABI prises en
charge et la génération de l'APK doivent être validées par CI.

## Correction — transparence réseau et confidentialité
- L'interface doit décrire précisément les fonctions réseau optionnelles : assistance Gemini, identification externe, métadonnées et téléchargements de modèles.
- Ne pas exposer dans l'interface utilisateur des commentaires internes de développement ou des références à d'anciennes versions.
- Distinguer le traitement audio local des données transmises aux services externes lors d'une requête demandée.

## Exigence CI — Téléchargements Robolectric (23/12/2026)

Les tests Robolectric doivent pouvoir récupérer leurs SDK Android instrumentés
sans dépendre exclusivement de l'endpoint Maven Central par défaut.

- Utiliser le miroir européen Google de Maven Central pour les dépendances
  téléchargées à l'exécution par Robolectric.
- Conserver les tests de sécurité et les tests unitaires actifs.
- Garder les journaux Robolectric activés pour identifier les échecs réseau.
- Valider les 212 tests ou davantage, puis la génération et la vérification
  de l'APK par GitHub Actions.
- Ne jamais déclarer le correctif validé avant un workflow réussi.
