# AI_CONTEXT.md — UAO System (Android)

Compact reference for developers and AI assistants working on **UAO System**.

## Identity & State
- **App Name**: `UAO System`
- **Version**: `1.0` (`versionCode = 1`, `app/build.gradle.kts`)
- **Package / Namespace**: `com.example` (`applicationId`: `com.aistudio.uaosystem.kqzmbx`)
- **Automated Tests**: `111` JVM & Robolectric tests (`16` `UaoV50AutopilotTest`, `15` `BasicPitchEngineTest`, `10` `UaoDspUnitTest`, `10` `UaoV2DirectiveTest`, `9` `UaoV42DirectiveTest`, `9` `UaoV43StabilityTest`, `6` `UaoDeepMissionTest`, `6` `UaoMasterEvolutionTest`, `6` `UaoV44AudioPipelineTest`, `5` `UaoPhases5To9Test`, `4` `ExampleRobolectricTest`, `4` `UaoPhase1FoundationTest`, `4` `UaoPhase3ProfilesTest`, `4` `UaoPhase4DashboardAnalysisTest`, `2` `UaoPhase2LibraryTest`, `1` `ExampleUnitTest`) via `./gradlew :app:testDebugUnitTest`
- **Stack**: Kotlin, Jetpack Compose, Material 3 (4 WCAG-AA themes + real `NORMAL`/`EXPERT` progressive disclosure via `LocalExperienceMode`), Room v3 (KSP, `MIGRATION_1_2` + `MIGRATION_2_3`), DataStore Preferences, Coroutines/Flow, pure-Kotlin streaming DSP (**25 modules + V5.0 Autopilot Orchestrator**, Mode A `Listen & Library` / Mode B `Studio & Editing`, incl. `23 LIVE Audio Console` double-buffered zero-alloc DSP + `LiveAudioPlayer`, `24 Visualizer Studio` real 1024-pt Hann FFT `LiveFftAnalyzer` + Peak Hold, `25 Cover Studio` 2-pass `inSampleSize` + API-24 `ExifInterface`, conflict-resolving offline `SmartAutoEngine` + **`core/autopilot/` V5.0** closed-loop Orchestrator, `QualityGuardian`, DIN JSON/TXT/PDF, 12-module Contextual Auto & offline FR/EN `UaoAiCompanionEngine`, **V4.4 Audio Arbitration** in `AUDIO_ARBITRAGE_V44.md`), Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`, LiteRT `2.4.2` (`BasicPitchEngine` explicit-contract adapter w/ full-rate 4th-order Butterworth LPF anti-aliasing & `inferenceLock` safe unload; **LiteRT-LM NOT integrated — local LLMs marked `DEFERRED` & `selectable = false`**), Firebase AI Logic + App Check (opt-in Gemini AI: `gemini-4-hydrogen` / `gemini-3.5-flash-lite`), EN/FR/AR localization (`values/`, `values-fr/`, `values-ar/`).
- **Network / Privacy**: Local-first DSP. `INTERNET` permission is used for explicit, user-triggered Gemini AI queries via Firebase AI Logic (App Check attested; metrics/metadata text only) and explicit on-demand SHA-256-verified model downloads (`basic_pitch_litert`).
- **Storage & Backup Privacy**: App sandbox `filesDir/UAO-DATA/{MUSIC,OUTPUT,REFERENCES,REPORTS,PROJECTS,MODELS,TEMP}` with owner-only POSIX permissions (`0700` dirs, `0600` written JSON/TXT reports), AndroidX `AtomicFile` transactional JSON persistence in `ProjectStore`, Android Auto Backup & `cloud-backup` exclusions for `UAO-DATA/*`, SAF, zero-permission Photo Picker, and non-exported `FileProvider`.

## GitHub Audit Transparency & Platform State
- This AI Studio workspace hosts the **standalone native Android (Kotlin/Compose) project** with no local `.git` repository and no `gh` CLI. Direct branch creation, push, and Pull Request opening on `zuinemahmoud/UAO-System-` are **BLOCKED** inside this container; changes remain local until pushed via the AI Studio GitHub panel or integrated from `dist/UAO-System-Android.zip`.
- `.github/workflows/android-apk.yml` preserves the modified external workflow (`java-version: "21"`, `platforms;android-37.0` with `android-37` symlink). Note: the step label still reads `Set up Java 17` while installing JDK 21 (compatible with Gradle 9.3.1 / AGP 9.1.1).
- **Module 3 (Master V9 Pro)** is implemented as a 10-stage **clean-room UAO-V9 Pro Android DSP chain**. **MFTH Studio Protected Reference Chain** (`MfthReferenceChain.kt`) is preserved separately as an optional, non-default preset (`highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true`).
- **Galaxy A05s (Android 15, 4 GB RAM)**: Real hardware device testing has **NOT** been performed in this emulator-free cloud environment. Critical memory paths (`REVERSE`, `pitchShiftWav`, `crossfadeJoinWav`, `mixTracksWav`, `exportLoopWithCrossfade`) now use constant-RAM `RandomAccessFile` streaming (< 128 KB buffers).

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

## Mandatory Safety Rules
- Never overwrite original audio files; verify source SHA-256 before and after analysis (`UaoRepository.analyzeTrack`).
- Enforce owner-only POSIX permissions on `UAO-DATA/` directories (`0700`) and generated JSON reports (`0600`), and keep backup exclusions active in `backup_rules.xml` and `data_extraction_rules.xml`.
- Always commit outputs atomically from `UAO-DATA/TEMP/` to `UAO-DATA/OUTPUT/`.
- Never send audio binaries to AI; AI calls require explicit user interaction and send text/metrics only.
- Keep optional native binaries (`ffmpeg`, `fpcalc`, `audiowmark`) strictly optional — their absence must never block other modules.
- Build reproducible debug APK via `bash scripts/build_apk.sh` (outputs `dist/UAO.apk` + `dist/UAO.apk.sha256`; see `BUILD_ANDROID_TERMUX.md`).
- Update `README.md`, `AI_CONTEXT.md`, and `CAHIER_DES_CHARGES.md` together on major changes (version, commit state, test count).
