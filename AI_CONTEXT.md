# AI_CONTEXT.md — UAO System (Android)

Compact reference for developers and AI assistants working on **UAO System**.

## Identity & State
- **App Name**: `UAO System`
- **Version**: `1.0` (`versionCode = 1`, `app/build.gradle.kts`)
- **Package / Namespace**: `com.example` (`applicationId`: `com.aistudio.uaosystem.kqzmbx`)
- **Verification baseline (2026-12-23)**: GitHub Actions run `51233673882` succeeded on `main` at `68e262d19976d0841f53ad8f1ebc4511ea9b7740` (unit tests + debug APK build). Its `UAO-Debug-APK` artifact was downloaded and verified: `UAO.apk`, `50,561,325` bytes, SHA-256 `fceb86198a02a61306cec6f64e5cb18d1750e2ed4719c9a82cd0be012177f8ed3`. This is the remote baseline APK, not a build of local V12.1 changes. Local post-change tests could not resolve the Android Gradle Plugin because DNS/network access to `dl.google.com` is unavailable.
- **Stack**: Kotlin, Jetpack Compose, Material 3, Room v4, DataStore, Coroutines/Flow, pure-Kotlin DSP (incl. classical non-neural De-Reverb STFT & mild Distortion Reduction), Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`, LiteRT `2.4.2` (bundled `assets/basicpitch.tflite`, Apache-2.0), and EN/FR/AR resources. **Zero Firebase / Gemini / App Check dependencies** (removed from Gradle, Manifest, and resources; orphaned `res/values/firebase_applet_config.xml` deleted). `LocalLlmRuntimeEngine` uses the vendored llama.cpp Android JNI wrapper. LiteRT, LiteRT-LM, llama.cpp, and Basic Pitch are distinct components.
- **Network / Privacy**: All audio DSP & UAO Smart Intelligence run 100% offline. Optional external OpenAI-compatible HTTP provider adapters and Keystore-backed API-key storage exist, all disabled by default and gated by explicit user consent (`CloudConsentState`). Legacy `gemini_firebase`/`gemini_direct` stored preferences are filtered out automatically on load (`AIProviderManager.kt`).
- **Storage & Backup Privacy**: App sandbox `filesDir/UAO-DATA/{MUSIC,OUTPUT,REFERENCES,REPORTS,PROJECTS,MODELS,TEMP}` with owner-only POSIX permissions (`0700` dirs, `0600` written JSON/TXT reports), AndroidX `AtomicFile` transactional JSON persistence in `ProjectStore`, Android Auto Backup & `cloud-backup` exclusions for `UAO-DATA/*`, SAF, zero-permission Photo Picker, and non-exported `FileProvider`.

## GitHub Audit Transparency & Platform State
- Audited remote `main` is at `68e262d19976d0841f53ad8f1ebc4511ea9b7740`; the audit clone was clean before work. V12.1 edits are local and uncommitted on `copilot/v12.1-llm-runtime-safety`; no push or PR was made.
- The debug APK linked to Actions run `51233673882` is the remote baseline artifact only. Do not present it as containing local, uncommitted changes.
- **Module 3 (Master V9 Pro)** is implemented as a 10-stage **clean-room UAO-V9 Pro Android DSP chain**. **MFTH Studio Protected Reference Chain** (`MfthReferenceChain.kt`) is preserved separately as an optional, non-default preset (`highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true`).
- **Galaxy A05s (Android 15, 4 GB RAM)**: Real hardware device testing has **NOT** been performed in this emulator-free cloud environment. Critical memory paths (`REVERSE`, `pitchShiftWav`, `crossfadeJoinWav`, `mixTracksWav`, `exportLoopWithCrossfade`) now use constant-RAM `RandomAccessFile` streaming (< 128 KB buffers).

## V12.1 Audit Findings
- The latest commit added a GGUF header parser, model-file import, catalog metadata, provider settings, and UI. Its former local text generator emitted hard-coded text rather than running model inference; that implementation was removed and replaced by llama.cpp native loading/token generation. Real model files and a successful Android native build are still required before the local runtime can be considered verified.
- The V12 catalog's declared GGUF sizes, URLs, hashes, licenses, and RAM estimates have not been independently verified. LLM entries are non-selectable and compatibility is reported as unverified. Importing a GGUF file does not make it executable.
- The extension center performs diagnostics only. Native FFmpeg, `fpcalc`, and `audiowmark` are not bundled. The pure-Kotlin fingerprint and BPSK/HMAC watermark implementations are separate from those native tools.
- `VlcPlayerDialog` maintains UI state; it is not connected to a playback engine. Other playback components exist elsewhere in the app.
- The hybrid workflow performs real WAV analysis and DSP processing, but local inference is unavailable and DSP plan parameters are deterministic rather than generated from LLM output.

## Key Modules
1. `core/security/PathSecurity.kt` — path traversal block, symlink guard, non-overwriting filenames, atomic temp-to-final commit, streaming SHA-256.
2. `core/storage/UaoStorageManager.kt` — `UAO-DATA/` layout, SAF import/export/tree scan, JSON & TXT report writing, temp purge, `FileProvider` share intents.
3. `core/audio/WavCodec.kt` — streaming RIFF/WAV 8/16/24/32-bit PCM & 32-bit float reader/writer, RIFF `LIST`/`INFO` tags, calibrated synthetic test-signal generator.
4. `core/audio/MediaDecoder.kt` — `MediaExtractor`/`MediaCodec` decode to temp PCM WAV + real AAC `.m4a` encoder (`MediaCodec` + `MediaMuxer`, null-buffer guarded, little-endian PCM) + container verification.
5. `core/dsp/` — `BiquadFilter` (incl. `lowPass`, `notch`), `FftProcessor`, `AudioAnalyzer` (M1), `AudioCleaner` (M2 w/ De-Hum & De-Clip), `UaoV9MasteringEngine` (M3 10-stage Pro), `MfthReferenceChain` (optional protected 3-stage preset), `AudioEnhancer` (M4 w/ exciter & transient punch), `AudioComparator` (M5 A/B/C + spectrumSimilarity + gain compensation), `AudioFingerprinter` (M7), `AudioWatermarker` (M8 BPSK 16.2 kHz I/Q + A/B layers in repository), `AudioConverter` (M9), `MetadataEditor` (M6).
6. `core/qa/AudioQualityVerifier.kt` — post-render verification (exists, readable WAV, duration/channel checks, source SHA-256 unchanged).
7. `core/batch/BatchExecutionManager.kt` — crash-safe atomic JSON checkpointing for sequential batch queues.
8. `core/library/LibraryDiagnostics.kt` — duplicate SHA-256, corrupt/missing file & metadata completeness checks.
9. `core/ai/` — `AppCheckHelper.kt` (called in `MainActivity.onCreate()`), `UaoAiService.kt` (Firebase AI Logic streaming advice + structured JSON Mastering suggestions), `SecureKeyVault.kt` (Android KeyStore AES-256-GCM vault for optional BYO keys), `AiProviderConfig.kt` (provider registry + real local request/char usage tracker).
10. `core/playback/AbAudioPlayer.kt` — non-destructive A/B/C playback with `prepareAsync()`, `AudioManager` AudioFocus, `ACTION_AUDIO_BECOMING_NOISY` auto-pause, mutual exclusion with `LiveAudioPlayer`, loudness-matched gain compensation, loop toggle, mono preview, and playback speed control.
11. `data/db/UaoDatabase.kt` — Room v3 local persistence (`audio_tracks`, `operation_reports`, `presets`, `playlists`, `playlist_tracks`, `watched_folders`, `artist_profiles`).
12. `data/UaoRepository.kt` — coordinates Room, storage, DSP, Quick Tag planner, Watermark A/B/C, QA verification, and `runPipeline(...)`.
13. `ui/` — `UaoViewModel`, `StudioComponents`, `DashboardScreen`, `LibraryScreen` (+ Phase 2/3 dialogs), `ModulesHubScreen`, all 25 modules, `AutopilotAndDinScreens.kt` (+ `ContextualAutoModuleCard` inside 12 core modules), `AiStudioVaultDialog`, and `SettingsScreen`.
14. `core/autopilot/` — V5.0 Intelligent Auto: `AudioToolRegistry`, `AutopilotDecisionEngine`, `QualityGuardian`, `AutopilotJobStore`, `AutopilotOrchestrator`, `ContextualAutoEngine`, `UaoAiCompanionEngine`, `DinReportModels`, `DinReportGenerator` (`AUTOPILOT_V5_ARCHITECTURE.md`, `DIN_SPEC_V5.md`).
15. **V7–V10 Extensions** (`docs/V7_V8_V9_V10_FINAL_REPORT.md`):
    - **V7**: `ChromaprintPureEngine` (pure Kotlin FP1), `AudioFingerprintEngine`, `MusicIdentifierManager` (14 ID types w/ check digits), `AudioMetadataEngine`, `WatermarkEngine` (BPSK + HMAC), `EmbeddedComponentRegistry` (18-component self-test; `native_fpcalc`/`native_audiowmark` `UNAVAILABLE`, `native_ffmpeg` `bundledInApk = false`), `ModelCatalog` (no artificial `< 900 MiB` cap; dynamic RAM assessment 2–32+ GB), `ModelOrchestrator` (HTTP Range resume, fail-closed disk check, SHA-256 commit), Multi-IA (`AIProviderManager` zero Firebase/Gemini, `AIRouter`, `AIFallbackManager`, `AiConversationStore`).
    - **V8** (`core/intelligence/`): `AudioIntelligenceEngine`, `AdvancedAudioComparisonEngine`, `AdaptiveProcessingPlanner`, `AlbumIntelligenceEngine`, `PersonalAudioProfile`, `QualityControlEngine`, `V8SessionReportGenerator`, `DinV8Orchestrator`.
    - **V9**: `SmartPlaybackQueue`, `TrackIntelligenceModel`, `QuickActionsCenter`, `UaoPlaybackService` (`PREV`/`NEXT`, `MediaSession`, notification actions), `ui/screens/V9SmartPlayerSheet.kt`.
    - **V10** (`core/mastering/` & `ui/screens/V10MasteringStudioDialog.kt`): `V10ProcessingCatalog` (10 presets, bounded param validation), `V10ModularDspChain` (4096-frame streaming), `V10AiMasteringEngine` (`NO_TREATMENT_NEEDED` ignoring `INFO`-only `CLEAN_SIGNAL`, undo/redo, V8 QC).

## Mandatory Safety Rules
- Never overwrite original audio files; verify source SHA-256 before and after analysis (`UaoRepository.analyzeTrack`).
- Enforce owner-only POSIX permissions on `UAO-DATA/` directories (`0700`) and generated JSON reports (`0600`), and keep backup exclusions active in `backup_rules.xml` and `data_extraction_rules.xml`.
- Always commit outputs atomically from `UAO-DATA/TEMP/` to `UAO-DATA/OUTPUT/`.
- Never send audio binaries to AI; AI calls require explicit user interaction and send text/metrics only.
- Keep optional native binaries (`ffmpeg`, `fpcalc`, `audiowmark`) strictly optional — their absence must never block other modules.
- Build reproducible debug APK via `bash scripts/build_apk.sh` (outputs `dist/UAO.apk` + `dist/UAO.apk.sha256`; see `BUILD_ANDROID_TERMUX.md`).
- Update `README.md`, `AI_CONTEXT.md`, and `CAHIER_DES_CHARGES.md` together on major changes (version, commit state, test count).

## V12.1 — Correction du test de sécurité LLM (23/12/2026)

- Le test `testLocalModelSelfTestReportsModelLoadFailureSafely` vérifie désormais le comportement réel en cas d'échec de chargement d'un modèle GGUF de test.
- L'auto-test doit rester en échec, ne produire aucun token, fournir une raison d'échec non vide et décharger le modèle.
- La génération sans modèle actif doit être rejetée avec le message `No local llama.cpp model loaded`.
- Aucun succès d'inférence n'est simulé et aucune protection du runtime n'est désactivée.

## UAO Alpha — Correctif natif Android
- Branche de travail : `uao-alpha`, issue de `copilot/v12.1-llm-runtime-safety`.
- Compatibilité native : `ai_should_log()` protège l'appel à
  `__android_log_is_loggable()` avec un contrôle de `__ANDROID_API__ >= 30`.
- Pour les API antérieures à 30, utilisation d'un fallback basé sur
  `prio >= LOG_MIN_LEVEL`, compatible avec le `minSdk = 24`.
- Vérification finale attendue : compilation native NDK, tests JVM et
  génération de `dist/UAO.apk` par GitHub Actions.

## UAO Alpha — correction confidentialité
- Clarification des usages réseau optionnels : assistance Gemini, recherches externes d'empreintes/métadonnées et téléchargements de modèles.
- Suppression du commentaire interne relatif aux dépôts GitHub et à l'ancienne chaîne de mastering.
- La présentation distingue le traitement audio local des requêtes externes nécessaires aux fonctions explicitement demandées.

## CI — Résolution des dépendances Android Robolectric (23/12/2026)

- Le Build 31 a échoué pendant l'initialisation de `UaoV12AiCenterAndLlmTest`,
  dans `MavenArtifactFetcher`, avec une IOException réseau.
- La compilation Kotlin avait réussi ; 212 tests ont été exécutés et un seul
  a échoué pendant le chargement du SDK Android instrumenté.
- Le test concerné utilise Robolectric 4.16.1 et Android API 34.
- Le résolveur Robolectric utilise désormais le miroir européen de Maven Central.
- Les journaux Robolectric sont activés pour faciliter le diagnostic en CI.
- Ce réglage concerne uniquement la JVM de tests, pas le réseau de l'application.
- État : correctif proposé, validation GitHub Actions encore obligatoire.

## Mission autonome hors ligne (Audit P0/P1 — 24/12/2026)
- **Firebase / Gemini / App Check supprimés** : zéro dépendance Firebase/Gemini dans `debugRuntimeClasspath` (`play-services-basement`/`tasks` proviennent uniquement de `com.google.ai.edge.litert:litert:2.4.2`, runtime local hors ligne). Fichier résiduel `app/src/main/res/values/firebase_applet_config.xml` supprimé.
- **Restauration audio complétée (DSP classique non neuronal)** : `AudioRestorationEngine.deReverbWav` (STFT tail suppression) et `AudioRestorationEngine.reduceDistortionWav` (knee expansion, kink softening, HF fizz damping) implémentés, câblés dans `V10ProcessingCatalog`, `V10ModularDspChain` et `V11RestorationStudioDialog`.
- **Scripts reproductibles ajoutés** : `scripts/build_native_binaries.sh` (NDK r29, `arm64-v8a` + `armeabi-v7a`, pages 16 Ko, inventaire GPL/LGPL, aucun SHA-256 inventé) et `scripts/fetch_models.sh` (vérification `basicpitch.tflite` SHA-256 réel `90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a`).
- **BLOQUÉ dans cet environnement** : cross-compilation effective `ffmpeg`/`ffprobe`/`fpcalc`/`audiowmark` (outils `autotools`/`make`/`pkg-config`/`ninja`/`nasm` absents + SHA-256 sources à vérifier), embarquement des poids LLM restreints (licences Gemma/Llama 3.2 + taille APK), push/PR GitHub (`.git` et `gh` absents), tests physiques sur appareils 2–32 Go RAM.
- **Correctifs de validation finale (24/12/2026)** :
  - **2 tests RAM réparés** : `HardwareAdaptationEngine.assessModel` exige désormais une marge réelle sur `availableRamMb` (réserve `max(128 Mo, totalRamMb / 20)`) et `peakMb <= 75 %` de `totalRamMb` avant tout verdict `TIGHT_WARNING`/`RECOMMENDED` ; `profileForSimulatedRam` et `ModelOrchestrator.canLoadModel` ne masquent plus la RAM basse (`coerceAtLeast(256L)` et `coerceIn(128L, ...)` retirés). Régressions ajoutées pour les profils 2–32 Go RAM et la libération du verrou `withSingleEngine` sur exception.
  - **Lecteur `VlcPlayerDialog.kt` câblé sur `AbAudioPlayer`** : lecture native réelle (`prepareAsync`), pause/reprise, seek, vitesse `0.5x–2.0x` (`PlaybackParams`), répétition `OFF/ALL/ONE`, aléatoire, file cliquable, callbacks `MediaSession`, exclusion mutuelle globale entre instances `AbAudioPlayer` et libération propre.
  - **Model Center** : distinction explicite téléchargeable / installable / compatible / exécutable maintenant / recommandé / déconseillé ; statut SHA-256 honnête (local calculé vs officiel épinglé, aucun SHA-256 inventé) ; barre de progression + Pause/Reprendre/Annuler dans `ModelLibraryDialog` et annulation en pause dans `ModelManagerScreen` (avec `totalRamMb` réel) ; URLs GGUF corrigées vers les dépôts réels (`TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF`, `hugging-quants/Llama-3.2-1B-Instruct-Q4_K_M-GGUF`, `bartowski/gemma-2-2b-it-GGUF`).
  - **Vérification locale** : 41/41 tests exécutés (`UaoV10MasteringStudioTest` 4, `UaoV11RestorationAndStudioTest` 10, `UaoV12AiCenterAndLlmTest` 17, `UaoV2DirectiveTest` 10 — 0 échec, 0 erreur). APK debug : `app/build/outputs/apk/debug/app-debug.apk` (**279 074 984 octets**, SHA-256 `6caf609e073ed0cd8e8c174f563a04b8d8416b87cc10952753de7ab3caa31b19`), contenant `assets/basicpitch.tflite` (842 628 octets), `lib/arm64-v8a/libai-chat.so` (665 112 octets), `lib/arm64-v8a/libllama.so` (56 589 984 octets), zéro artefact Firebase/Gemini.

