# UAO System — Android Audio Workstation

**UAO System** is an offline-first, privacy-respecting professional Android audio workstation built with **Kotlin**, **Jetpack Compose (Material 3)**, **Room**, **DataStore**, a pure-Kotlin streaming DSP engine, and Android **MediaCodec/MediaMuxer**.

## Features (12 Modular Audio Engines)
1. **01 · Analyze** — Sample Peak, 4× oversampled True Peak (dBTP), RMS, ITU-R BS.1770-4 Integrated LUFS, Short-Term Max, LRA, Crest Factor, DC Offset, Stereo Correlation, Clipping & Silence detection, 10-band FFT-1024 spectrum, SHA-256 hash.
2. **02 · Cleaning** — Non-destructive DC removal, HPF, impulse click repair, soft noise gate, optional silence edge trim.
3. **03 · Master V9** — Clean-room UAO-V9 Android DSP chain (DC → HPF → 4-band EQ → soft-knee stereo-linked compressor → M/S width → 2-pass LUFS gain staging → 4× lookahead true-peak limiter) with real post-render verification.
4. **04 · Enhance** — Restrained warmth, presence, clarity, width, and ±6 dB RMS leveling.
5. **05 · Compare A/B** — Side-by-side delta table, dual FFT spectrum overlay, synchronized A/B audio player.
6. **06 · Metadata** — Zero-permission Photo Picker artwork + atomic RIFF `LIST`/`INFO` WAV copy writer (and JSON sidecar for compressed files).
7. **07 · Fingerprint** — Deterministic local FFT constellation signature & JSON export (no auto-upload).
8. **08 · Watermark** — Built-in PCM spread-spectrum echo watermark embed & detection.
9. **09 · Export / Convert** — Real WAV (16/24-bit, mono/stereo, sample rate conversion) & AAC `.m4a` via `MediaCodec` + post-export container verification.
10. **10 · Batch Queue** — Sequential multi-track queue with isolated error handling and cancellation.
11. **11 · Presets** — Built-in & custom Room profiles with SAF JSON import/export.
12. **12 · Reports / History** — Local JSON audit logs with viewer and `FileProvider` sharing.

## Build & Test
```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

See `AI_CONTEXT.md` and `CAHIER_DES_CHARGES.md` for architecture, security rules, honest audit disclosures, and known limitations.
