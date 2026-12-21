# UAO System — Android Audio Workstation

**UAO System** is a local-first, privacy-respecting professional Android audio workstation built with **Kotlin**, **Jetpack Compose (Material 3)**, **Room**, **DataStore**, a pure-Kotlin streaming DSP engine, Android **MediaCodec/MediaMuxer**, and **opt-in Gemini AI via Firebase AI Logic** (App Check attested; metrics/metadata text only, never audio binaries).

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
- **Repository / Commit State**: Standalone AI Studio Android workspace (no local `.git` history; not pushed to GitHub `zuinemahmoud/UAO-System` `main`, where commit `ac76f96` tracks the separate Python/Termux codebase — `uao/*.py` files are not present here).
- **Audio Permissions**: Zero broad storage permissions — uses Android **Storage Access Framework (SAF)** and **Photo Picker**, keeping originals untouched.
- **Automated Tests**: `80` JVM & Robolectric tests (`1` `ExampleUnitTest`, `10` `UaoDspUnitTest`, `6` `UaoMasterEvolutionTest`, `6` `UaoDeepMissionTest`, `10` `UaoV2DirectiveTest`, `15` `BasicPitchEngineTest`, `9` `UaoV42DirectiveTest`, `4` `UaoPhase1FoundationTest`, `2` `UaoPhase2LibraryTest`, `4` `UaoPhase3ProfilesTest`, `4` `UaoPhase4DashboardAnalysisTest`, `5` `UaoPhases5To9Test`, `4` `ExampleRobolectricTest`).
- **CI Workflow**: `.github/workflows/android-apk.yml` (`actions/checkout@v5`, `actions/setup-java@v5`, `android-actions/setup-android@v3` with `platform-tools` only, explicit `platforms;android-37.0` + `android-37` symlink, `bash scripts/build_apk.sh`).
- **Master Product Evolution (25 Modules — Directive V4.2)**:
  - **IMPLEMENTED (local code + JVM/Robolectric tests)**: `01 Analyze` (per-channel stereo clipping fix + spectral prominence warning), `02 Cleaning`, `03 Master V9 Pro` (8 free styles + protected MFTH chain untouched), `04 Enhance`, `05 Compare A/B/C`, `06 Metadata` (RIFF INFO + Photo Picker), `07 Fingerprint` (local offline), `08 Watermark` (A/B/C layers), `09 Export / Convert` (WAV 16/24 + MediaCodec AAC), `10 Batch & Pipeline`, `11 Presets` (Room + JSON import/export), `12 Reports`, `13 Audio Editor` (constant-RAM streamed `REVERSE`, trim/split/silence/fade/gain/normalize, **streamed Multitrack Mixdown with zero-allocation band-limited Hann-sinc anti-aliasing SRC across mixed sample rates** + Equal-Power Crossfade Join), `14 Vocal Studio`, `15 Sample Studio`, `16 FX Library`, `17 AI Scripts & Lyrics` (safe allowlisted JSON + opt-in Gemini `gemini-4-hydrogen`/`gemini-3.5-flash-lite`), `20 Wiki & About` (MFTH Studio © 2010–2026), `21 MIDI Studio` (piano roll, **offline `MidiGenerator`**, **`SoftSynth`** offline WAV preview with 5 oscillators, ADSR, SVF filter & 7 presets, `.mid` SMF Format 0, Goertzel key estimator, **`BasicPitchEngine` LiteRT 2.4.2 adapter** with explicit tensor contract, anti-aliasing 22.05 kHz mono SRC & diagnostics), `22 Project Manager` (**transactional AndroidX `AtomicFile` persistence + corruption guard preserving `.corrupt.bak`**), **`23 LIVE Audio Console`** (`LiveDspChain` zero-allocation PCM chain + `LiveAudioPlayer` + `LivePresetManager` atomic CRUD), **`24 Visualizer Studio`** (Spectrum energy, Oscilloscope, Stereo Vectorscope, Waveform envelope, Peak/RMS/Corr meters + lightweight toggle), **`25 Cover Studio` Phase 1** (zero-permission Photo Picker, zoom/crop, typography overlay, 1080px PNG export).
  - **CROSS-CUTTING V4.2**: 4 WCAG-AA themes (`DARK_STUDIO`, `LIGHT_STUDIO`, `MIDNIGHT`, `PROFESSIONAL`), independent `UiExperienceMode` (`NORMAL` / `EXPERT`) persisted in DataStore, and deterministic offline `SmartAutoEngine`.
  - **PARTIAL / ON-DEMAND**: `18 Model Manager` (`ModelOrchestrator` single-engine mutex, `ActivityManager.MemoryInfo` RAM guard, strict `<= 0 MB` disk refusal, real `registerReleaser`/`unloadCurrent()`, strict `< 900 MiB` cap, pinned SHA-256 download manager for `basic_pitch_litert`; **LLMs `gemma3_1b_q4` & `llama32_1b_q4` marked `DEFERRED` & `selectable = false` until LiteRT-LM runtime is integrated**), `19 SoundCloud` (official links + separate `soundcloud_refs.json` + Keystore OAuth slot; live API streaming requires registered credentials).
  - **PLANNED / DEFERRED (roadmap)**: `System LIVE` (`AudioPlaybackCapture` global capture), `Demucs` heavy stem separation, and `LiteRT-LM` local LLM runtime.
  - **BLOCKED in this workspace**: Direct GitHub HEAD read / commit / push / PR (`zuinemahmoud/UAO-System-` — no `.git` or `gh` CLI in container), real `.tflite` inference test & live hardware testing on Samsung Galaxy A05s (Android 15, 4 GB RAM), and bundled native `ffmpeg`/`fpcalc`/`audiowmark`.
- **Integrity & Privacy**: Pre- and post-analysis SHA-256 verification on source audio; owner-only POSIX permissions (`0700` dirs / `0600` report JSONs); Android Auto Backup / cloud extraction exclusions for `UAO-DATA/`.
- **FFmpeg / FFprobe Status**: Linux host binaries exist inside the build container (`/usr/bin/ffmpeg`, `/usr/bin/ffprobe`), but **no Android FFmpeg/FFprobe NDK binaries are bundled in the APK**. Audio I/O uses pure-Kotlin streaming WAV + Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`.
- **APK Size Note**: Debug APK (`dist/UAO.apk`) includes `com.google.ai.edge.litert:litert:2.4.2` native libs (~47.8 MB total debug APK).

## Build APK & Test
```bash
# Tests + APK debug reproductible -> dist/UAO.apk (+ dist/UAO.apk.sha256)
bash scripts/build_apk.sh

# Mode téléphone / Termux (mémoire réduite + copie vers Download/UAO/UAO.apk)
bash scripts/build_apk.sh --low-ram --copy-to-downloads
# Générer l'archive d'intégration GitHub (sous android/, sans toucher aux fichiers Python) -> dist/UAO-System-Android.zip
bash scripts/package_android_zip.sh
```

See `INTEGRATION_GITHUB.md` for clean dual-tree integration into `zuinemahmoud/UAO-System`, `BUILD_ANDROID_TERMUX.md` for Termux compilation & install steps, and `AI_CONTEXT.md` / `CAHIER_DES_CHARGES.md` for architecture and audit disclosures.
