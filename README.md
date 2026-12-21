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

## Build & Test
```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

See `AI_CONTEXT.md` and `CAHIER_DES_CHARGES.md` for architecture, security rules, honest audit disclosures, and known limitations.
