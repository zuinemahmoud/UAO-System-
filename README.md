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
- **Automated Tests**: `40` JVM & Robolectric tests (`1` `ExampleUnitTest`, `10` `UaoDspUnitTest`, `6` `UaoMasterEvolutionTest`, `4` `UaoPhase1FoundationTest`, `2` `UaoPhase2LibraryTest`, `4` `UaoPhase3ProfilesTest`, `4` `UaoPhase4DashboardAnalysisTest`, `5` `UaoPhases5To9Test`, `4` `ExampleRobolectricTest`).
- **CI Workflow**: `.github/workflows/android-apk.yml` (`actions/checkout@v5`, `actions/setup-java@v5`, `android-actions/setup-android@v3` with `platform-tools` only, explicit `platforms;android-37.0` + `android-37` symlink, `bash scripts/build_apk.sh`).
- **Master Product Evolution (20 Modules)**: Mode A (`Listen & Library`) / Mode B (`Studio & Editing`) switcher preserving active track & playback; **8 Free UAO Mastering Styles** (`UNIVERSAL / FIRE / CLARITY / TAPE / NATURAL / CINEMATIC / SPATIAL / PUNCH`) + `LIGHT/NORMAL/HEAVY` (protected **MFTH Studio** chain untouched); **Audio Editor** (waveform, trim/split/silence/fade/gain/normalize/reverse, undo/redo, JSON project); **Vocal Studio** (5 presets, HPF/de-hum/de-ess/gate/comp/echo/double-track); **Sample Studio** (BPM/transients, pitch-shift WAV); **FX Library**; **AI Script Generator** (allowlisted safe JSON) & **Lyrics Generator** (opt-in Gemini); **Model Manager** (`LiteRT-LM` / `Demucs` / `Basic Pitch` / `YourMT3` catalog, 4 GB RAM guard, SAF SHA-256 check); **SoundCloud Hub** (separate refs store, official URLs, Keystore OAuth slot, zero bypass); **Wiki & About** (MFTH Studio © 2010–2026); EN/FR/AR strings (`values/`, `values-fr/`, `values-ar/`).
- **Integrity & Privacy**: Pre- and post-analysis SHA-256 verification on source audio; owner-only POSIX permissions (`0700` dirs / `0600` report JSONs) and Android Auto Backup / cloud extraction exclusions for `UAO-DATA/`.
- **FFmpeg / FFprobe Status**: Linux host binaries exist inside the build container (`/usr/bin/ffmpeg`, `/usr/bin/ffprobe`), but **no Android FFmpeg/FFprobe NDK binaries are bundled in the APK**. Audio I/O uses pure-Kotlin streaming WAV + Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`.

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
