# AI_CONTEXT.md — UAO System (Android)

Compact reference for developers and AI assistants working on **UAO System**.

## Identity & State
- **App Name**: `UAO System`
- **Version**: `1.0` (`versionCode = 1`, `app/build.gradle.kts`)
- **Package / Namespace**: `com.example` (`applicationId`: `com.aistudio.uaosystem.kqzmbx`)
- **Automated Tests**: `40` JVM & Robolectric tests (`1` `ExampleUnitTest`, `10` `UaoDspUnitTest`, `6` `UaoMasterEvolutionTest`, `4` `UaoPhase1FoundationTest`, `2` `UaoPhase2LibraryTest`, `4` `UaoPhase3ProfilesTest`, `4` `UaoPhase4DashboardAnalysisTest`, `5` `UaoPhases5To9Test`, `4` `ExampleRobolectricTest`) via `./gradlew :app:testDebugUnitTest`
- **Stack**: Kotlin, Jetpack Compose, Material 3, Room v3 (KSP, `MIGRATION_1_2` + `MIGRATION_2_3`), DataStore Preferences, Coroutines/Flow, pure-Kotlin streaming DSP (20 modules, Mode A `Listen & Library` / Mode B `Studio & Editing`), Android `MediaExtractor`/`MediaCodec`/`MediaMuxer` (little-endian PCM guarded), Firebase AI Logic + App Check (opt-in Gemini AI), EN/FR/AR localization (`values/`, `values-fr/`, `values-ar/`).
- **Network / Privacy**: Local-first DSP. `INTERNET` permission is declared solely for explicit, user-triggered Gemini AI queries via Firebase AI Logic (App Check attested). Only technical metrics and metadata text are sent — never audio binaries or automatic uploads.
- **Storage & Backup Privacy**: App sandbox `filesDir/UAO-DATA/{MUSIC,OUTPUT,REFERENCES,REPORTS,TEMP}` with owner-only POSIX permissions (`0700` dirs, `0600` written JSON/TXT reports), Android Auto Backup & `cloud-backup` exclusions for `UAO-DATA/*` (`device-transfer` also excludes `REPORTS/` and `TEMP/`), SAF (`OpenMultipleDocuments`, `OpenDocumentTree`, `CreateDocument`), zero-permission Photo Picker (`PickVisualMedia`), and non-exported `FileProvider`.

## GitHub Audit Transparency & Platform State
- This AI Studio workspace hosts the **standalone native Android (Kotlin/Compose) project** with no local `.git` repository. It is independent from GitHub `zuinemahmoud/UAO-System` `main` (commit `ac76f96`), which currently tracks the Python/Termux codebase (`uao/*.py` files are not present in this Android workspace).
- The requested repositories (`zuinemahmoud/UAO-System` and `zuinemahmoud/MFTH`) were not publicly accessible in this environment (private or unindexed).
- No commit or push was made to GitHub.
- Host container tooling has Linux `/usr/bin/ffmpeg` and `/usr/bin/ffprobe`, which are **NOT** Android NDK binaries and are **NOT** bundled in the APK. On-device FFmpeg/FFprobe execution has not been tested in this emulator-free cloud environment.
- **Module 3 (Master V9 Pro)** is implemented as a 10-stage **clean-room UAO-V9 Pro Android DSP chain** (DC removal → HPF → 4-band EQ + optional Reference Match EQ → Dynamic De-Esser → optional 3-band Multiband Compressor → Glue Compressor → M/S Mono-Maker & Side Air & Width → Tape Harmonic Saturation → 2-pass BS.1770-4 LUFS gain staging → optional Soft Clipper + 4× oversampled lookahead true-peak limiter). **MFTH Studio Protected Reference Chain** (`MfthReferenceChain.kt`) is preserved separately as an optional, non-default preset (`highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true`). It must NOT be represented as a line-by-line port of private `mfth-v9.py` / `MFTH_AUDIO_ENGINE.py` files until imported for audit.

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
10. `core/playback/AbAudioPlayer.kt` — non-destructive A/B/C playback with loudness-matched gain compensation, loop toggle, and playback speed control.
11. `data/db/UaoDatabase.kt` — Room v3 local persistence (`audio_tracks`, `operation_reports`, `presets`, `playlists`, `playlist_tracks`, `watched_folders`, `artist_profiles`).
12. `data/UaoRepository.kt` — coordinates Room, storage, DSP, Quick Tag planner, Watermark A/B/C, QA verification, and `runPipeline(...)`.
13. `ui/` — `UaoViewModel`, `StudioComponents`, `DashboardScreen`, `LibraryScreen` (+ Phase 2/3 dialogs), `ModulesHubScreen`, all 12 modules, `AiStudioVaultDialog`, and `SettingsScreen`.

## Mandatory Safety Rules
- Never overwrite original audio files; verify source SHA-256 before and after analysis (`UaoRepository.analyzeTrack`).
- Enforce owner-only POSIX permissions on `UAO-DATA/` directories (`0700`) and generated JSON reports (`0600`), and keep backup exclusions active in `backup_rules.xml` and `data_extraction_rules.xml`.
- Always commit outputs atomically from `UAO-DATA/TEMP/` to `UAO-DATA/OUTPUT/`.
- Never send audio binaries to AI; AI calls require explicit user interaction and send text/metrics only.
- Keep optional native binaries (`ffmpeg`, `fpcalc`, `audiowmark`) strictly optional — their absence must never block other modules.
- Build reproducible debug APK via `bash scripts/build_apk.sh` (outputs `dist/UAO.apk` + `dist/UAO.apk.sha256`; see `BUILD_ANDROID_TERMUX.md`).
- Update `README.md`, `AI_CONTEXT.md`, and `CAHIER_DES_CHARGES.md` together on major changes (version, commit state, test count).
