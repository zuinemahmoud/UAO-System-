# UAO System — Android Audio Workstation

**UAO System** is a local-first, autonomous, offline Android audio workstation built with **Kotlin**, **Jetpack Compose (Material 3)**, **Room**, **DataStore**, a pure-Kotlin streaming DSP engine, Android **MediaCodec/MediaMuxer**, **LiteRT `2.4.2`** (Basic Pitch bundled), and optional user-configured OpenAI-compatible external AI providers (disabled by default; zero Firebase/Gemini SDKs).

## Features (12 Modular Audio Engines)
1. **01 · Analyze** — Sample Peak, 4× oversampled True Peak (dBTP), RMS, ITU-R BS.1770-4 Integrated LUFS, Short-Term Max, LRA, Crest Factor, DC Offset, Stereo Correlation, Clipping & Silence detection, 10-band FFT-1024 spectrum, SHA-256 hash, AI diagnostics.
2. **02 · Cleaning** — Non-destructive DC removal, HPF, 50/60 Hz mains De-Hum notch (+ 2nd harmonic), soft De-Clip headroom recovery, impulse click repair, soft noise gate, optional silence edge trim, AI advice.
3. **03 · Master V9 Pro** — 10-stage clean-room UAO-V9 Android DSP chain (DC → HPF → 4-band EQ + optional Reference Match EQ → Dynamic De-Esser → optional 3-band Multiband Compressor → Glue Compressor → M/S Mono-Maker & Side Air & Width → Tape Harmonic Saturation → 2-pass BS.1770-4 LUFS staging → optional Soft Clipper + 4× lookahead true-peak limiter) with platform targets (Spotify/Apple/YouTube/Podcast/Club/Broadcast), AI JSON auto-setup & post-render verification.
4. **04 · Enhance** — Genre/sound profiles (Balanced/Voice/Acoustic/Urban/Electronic), warmth, presence, clarity, harmonic exciter, transient punch, stereo width, and ±6 dB RMS leveling.
5. **05 · Compare A/B/C** — Optional 3rd track C, spectral similarity %, 3-curve FFT spectrum overlay, **loudness-matched A/B/C switching**, loop & playback speed control (0.75×/1.0×/1.25×).
6. **06 · Metadata** — Zero-permission Photo Picker artwork with live preview, auto-naming template, atomic RIFF `LIST`/`INFO` WAV copy writer (and JSON sidecar for compressed files).
7. **07 · Fingerprint** — Deterministic local FFT constellation signature, SHA-256 duplicate detection, JSON export (no auto-upload).
8. **08 · Watermark** — I/Q phase-invariant BPSK 16.2 kHz spread-spectrum watermark embed & detect with strength profiles (`Discret`/`Standard`/`Robuste`).
9. **09 · Export / Convert** — Real WAV (16/24-bit, mono/stereo, sample rate conversion) & AAC `.m4a` via `MediaCodec` + post-export container verification.
10. **10 · Batch & Pipeline** — Automated full pipeline (Clean → Enhance → Master V9 → Watermark → Export) plus sequential multi-track batch queue with isolated error handling and cancellation.
11. **11 · Presets** — Built-in & custom Room profiles serializing all V9 Pro & cleaning parameters, with SAF JSON import/export.
12. **12 · Reports / History** — Local JSON audit logs with viewer, AI summary, and `FileProvider` sharing.

## Project State & Verification
- **App Version**: `1.0` (`versionCode = 1`, see `app/build.gradle.kts`)
- **Branch State**: Local **V11 Final Audio Restoration & Production Studio** (no `.git`/`gh` CLI in this container). See `docs/V11_FINAL_REPORT.md` and `docs/V7_V8_V9_V10_FINAL_REPORT.md`.
- **UAO V11 Restoration & P0/P1 Hardening**:
  - `AudioRestorationEngine.kt` (True De-Clip cubic Hermite, true STFT 1024-pt Hann 50% OLA Spectral De-Noise, transient-safe cross-chunk De-Click/De-Crackle, 50/60 Hz × 5 harmonic De-Hum + adaptive De-Hiss, Vocal Restoration, AI Artifact Cleaner, bounded-RAM Spectrogram Tiles & surgical Spectral Repair, ±3.5 dB Reference Matching).
  - P0 safety & parity: `PathSecurity.atomicCreateNew`/`atomicReplaceControlled`, O(1) RAM `mixTwoWavs`, 4× oversampled True-Peak ceiling, `renderRepresentativePreviewWav` (same DSP engine), real BS.1770-4 `computeLoudnessMatchGainDb`, truncated-export detection in `AudioQualityVerifier`, calibrated `FftProcessor.calibratedMagnitudeSpectrum`/`computeThdPercent`/`computeSnrDb`.
  - Unified Obsidian Console UI (`V11RestorationStudioDialog.kt`) wired in `LibraryScreen.kt` (2×2 action row, classical non-neural `De-Reverb` STFT tail suppression and `Distortion Reduction` implemented, DIN V11 TXT+JSON export).
- **UAO V7 Capabilities**:
  - **Multi-AI Router & Keystore Vault**: `SecureKeyVault` (AES-256-GCM + redaction), `AIProviderManager` (zero Firebase/Gemini; optional OpenAI, DeepSeek, Anthropic Claude, Local/Custom OpenAI-compatible endpoints disabled by default), `MultiAiHttpClient` (live HTTP + connection tests), `AIRouter` & `AIFallbackManager`, plus explicit `CloudConsentState` gating.
  - **Forensic & Metadata**: `AudioAnalysisEngine`, multi-container `AudioMetadataEngine` (WAV/FLAC/MP3/OGG-Opus/M4A+sidecar readback verification), `ArtworkManager`, `AudioFingerprintEngine` + history, consent-gated `AcoustIDClient` & `MusicBrainzClient` (≥ 1000 ms rate limit) + non-destructive `MetadataMergePlanner`.
  - **Protection, Canonical Mastering & DIN V7**: `WatermarkEngine` (Keystore HMAC + robustness checks), AI-independent `MasteringOrchestrator` producing a single canonical **FLAC 24-bit / 48 kHz** master, `StemInteropValidator`, `DINWorkflowEngine` (`Automatique` / `Assisté` / `Manuel` + `ProcessingCheckpointStore`), 20-section `AudioAuditReportGenerator` (JSON/TXT/PDF), and Room `v4` (`MIGRATION_3_4`).
- **Audio Permissions**: Zero broad storage permissions — uses Android **Storage Access Framework (SAF)** and **Photo Picker**, keeping originals untouched.
- **Automated Tests**: **`211`** JVM & Robolectric tests across **`42`** suites passing (`./gradlew :app:testDebugUnitTest --no-daemon`: `0` failures, `0` errors, `0` skipped — incl. V11 `UaoV11RestorationAndStudioTest` 10/10, V10 4/4, V9 3/3, V8 5/5, V7 31/31).
- **CI Workflow**: `.github/workflows/android-apk.yml` (`actions/checkout@v5`, `actions/setup-java@v5`, `android-actions/setup-android@v3` with `platform-tools` only, explicit `platforms;android-37.0` + `android-37` symlink, `bash scripts/build_apk.sh`).
- **Master Product Evolution (25 Modules + V5.0 Intelligent Auto / AI Audio Autopilot)**:
  - **IMPLEMENTED (local code + JVM/Robolectric tests)**:
    - **UAO V5.0 Autopilot (`core/autopilot/`, `AutopilotAndDinScreen`)**: closed-loop orchestrator (`MEASURE -> DECIDE -> ACT -> VERIFY -> ROLLBACK/ADAPT -> DELIVER`), 3 levels (`Auto Analyse` / `Auto Execute` / `Auto Intelligent`), 7 goals, valid **no-op** on clean balanced tracks, already-mastered protection, bit-perfect conversion-only skip, `QualityGuardian` rollback + conservative fallback, `AudioToolRegistry` declaring absent optional tools, `AutopilotJobStore` crash-safe checkpoints & `StatFs` >= 32 MB guard & `ModelOrchestrator.unloadCurrent()`, **DIN (Dossier Intelligent de Production)** in Simple Summary / Technical Dossier / JSON / multi-page PDF (`PdfDocument` + pure-Kotlin PDF 1.4 fallback), independent **Contextual Auto** inside 12 modules (`Analyze`, `Clean`, `Enhance`, `Master`, `Compare`, `Metadata`, `Cover Studio`, `Fingerprint`, `Watermark`, `Convert`, `Export`, `Album-aware Batch`), and offline FR/EN **UAO AI Companion** (`UaoAiCompanionEngine`).
    - All **25 Modules**: `01 Analyze` (`SmartAutoEngine`), `02 Cleaning`, `03 Master V9 Pro` (8 free styles + protected MFTH chain untouched), `04 Enhance`, `05 Compare A/B/C` (`AbAudioPlayer` non-blocking `prepareAsync()`, AudioFocus, `BECOMING_NOISY`, mutual exclusion with `LiveAudioPlayer`, mono preview), `06 Metadata` (RIFF INFO + Photo Picker), `07 Fingerprint` (local offline), `08 Watermark` (A/B/C layers), `09 Export / Convert` (WAV 16/24 + MediaCodec AAC), `10 Batch & Pipeline` (incl. Album-aware Batch), `11 Presets`, `12 Reports`, `13 Audio Editor`, `14 Vocal Studio`, `15 Sample Studio`, `16 FX Library`, `17 AI Scripts & Lyrics`, `20 Wiki & About`, `21 MIDI Studio` (`BasicPitchEngine`, `SoftSynth`, `MidiGenerator`), `22 Project Manager`, `23 LIVE Audio Console`, `24 Visualizer Studio`, `25 Cover Studio`.
  - **CROSS-CUTTING V4.3 / V4.4**: 4 WCAG-AA themes (`DARK_STUDIO`, `LIGHT_STUDIO`, `MIDNIGHT`, `PROFESSIONAL`), real `NORMAL`/`EXPERT` progressive disclosure via `LocalExperienceMode`, **V4.4 Audio Arbitration** (`AUDIO_ARBITRAGE_V44.md`), bit-perfect WAV passthrough, strict 16-bit-only TPDF dither, source SR preservation, Hann-sinc offline SRC, 4 `ExportQualityLevel` tiers, and `verifyExportPostDecode`.
  - **PARTIAL / ON-DEMAND**: `18 Model Manager` (`ModelOrchestrator` single-engine mutex, `MemoryInfo` RAM guard, strict `<= 0 MB` disk refusal, `unloadCurrent()`, no artificial `< 900 MiB` cap, verified SHA-256 bundled `basicpitch.tflite`; optional GGUF LLMs remain unbundled until licenses/SHA-256 pins/on-device arm64 tests are verified), `19 SoundCloud` (official links + `soundcloud_refs.json` + Keystore OAuth slot).
  - **PLANNED / DEFERRED (roadmap)**: `WorkManager` persistent OS background worker for Autopilot (atomic resume checkpoints implemented), `System LIVE` (`AudioPlaybackCapture`), `Demucs` stem separation, `LiteRT-LM` local LLM runtime, `MediaSession`/`ForegroundService`, and direct `MediaCodec` streaming into `LiveAudioPlayer`.
  - **BLOCKED in this workspace**: Direct GitHub HEAD read / commit / push / PR (`zuinemahmoud/UAO-System-` — no `.git` or `gh` CLI in container), real `.tflite` inference test & live hardware testing on Samsung Galaxy A05s (Android 15, 4 GB RAM), and bundled native `ffmpeg`/`fpcalc`/`audiowmark` (`FLAC`/`MP3`/`OGG`/`Opus` non-bundled).
- **Integrity & Privacy**: Pre- and post-analysis SHA-256 verification on source audio; owner-only POSIX permissions (`0700` dirs / `0600` report JSONs); Android Auto Backup / cloud extraction exclusions for `UAO-DATA/`.
- **FFmpeg / FFprobe Status**: Linux host binaries exist inside the build container (`/usr/bin/ffmpeg`, `/usr/bin/ffprobe`), but **no Android FFmpeg/FFprobe NDK binaries are bundled in the APK**. Audio I/O uses pure-Kotlin streaming WAV + Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`.
- **APK Size Note**: **Debug** APK (`dist/UAO.apk`) includes `com.google.ai.edge.litert:litert:2.4.2` native libs (`51,070,277` bytes, SHA-256 `8db8aa4a3d6a16c444824933f91198dd46c73db79dae99e8a10f038ac49f2401`, `assets/basicpitch.tflite` verified).

## Build APK & Test
```bash
# Tests + APK debug reproductible -> dist/UAO.apk (+ dist/UAO.apk.sha256)
bash scripts/build_apk.sh

# Mode téléphone / Termux (mémoire réduite + copie vers Download/UAO/UAO.apk)
bash scripts/build_apk.sh --low-ram --copy-to-downloads

# Générer l'archive d'intégration GitHub (sous android/, sans toucher aux fichiers Python) -> dist/UAO-System-Android.zip
bash scripts/package_android_zip.sh
```

See `AUTOPILOT_V5_ARCHITECTURE.md` & `DIN_SPEC_V5.md` for V5.0 Autopilot & DIN specifications, `INTEGRATION_GITHUB.md` for clean dual-tree integration into `zuinemahmoud/UAO-System`, `BUILD_ANDROID_TERMUX.md` for Termux compilation & install steps, `AUDIO_ARBITRAGE_V44.md` for codec/resampling/NDK trade-offs, and `AI_CONTEXT.md` / `CAHIER_DES_CHARGES.md` for architecture and audit disclosures.
