# AI_CONTEXT.md — UAO System (Android)

Compact reference for developers and AI assistants working on **UAO System**.

## Identity & State
- **App Name**: `UAO System`
- **Package / Namespace**: `com.example` (`applicationId`: `com.aistudio.uaosystem.kqzmbx`)
- **Stack**: Kotlin, Jetpack Compose, Material 3, Room (KSP), DataStore Preferences, Coroutines/Flow, pure-Kotlin streaming DSP, Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`.
- **Network / Privacy**: Strictly local & offline. Zero `INTERNET` permission in `AndroidManifest.xml`. Zero automatic uploads.
- **Storage**: App sandbox `filesDir/UAO-DATA/{MUSIC,OUTPUT,REFERENCES,REPORTS,TEMP}` + Android SAF (`OpenMultipleDocuments`, `CreateDocument`) + zero-permission Photo Picker (`PickVisualMedia`) + `FileProvider`.

## GitHub Audit Transparency
- The requested repositories (`zuinemahmoud/UAO-System` and `zuinemahmoud/MFTH`) were not publicly accessible in this environment (private or unindexed).
- No commit or push was made to GitHub.
- **Module 3 (Master V9)** is therefore implemented as a **clean-room UAO-V9 Android DSP chain** (DC removal → HPF → 4-band EQ → soft-knee stereo-linked bus compressor → M/S width → 2-pass ITU-R BS.1770-4 LUFS gain staging → 4× oversampled lookahead true-peak limiter). It must NOT be represented as a line-by-line port of the private `mfth-v9.py` / `MFTH_AUDIO_ENGINE.py` files until the owner imports those scripts for side-by-side audit.

## Key Modules
1. `core/security/PathSecurity.kt` — path traversal block, symlink guard, non-overwriting filenames, atomic temp-to-final commit, streaming SHA-256.
2. `core/storage/UaoStorageManager.kt` — `UAO-DATA/` layout, SAF import/export, temp purge, `FileProvider` share intents.
3. `core/audio/WavCodec.kt` — streaming RIFF/WAV 8/16/24/32-bit PCM & 32-bit float reader/writer, RIFF `LIST`/`INFO` tags, calibrated synthetic test-signal generator.
4. `core/audio/MediaDecoder.kt` — `MediaExtractor`/`MediaCodec` decode to temp PCM WAV + real AAC `.m4a` encoder (`MediaCodec` + `MediaMuxer`) + container verification.
5. `core/dsp/` — `BiquadFilter`, `FftProcessor`, `AudioAnalyzer` (M1), `AudioCleaner` (M2), `UaoV9MasteringEngine` (M3), `AudioEnhancer` (M4), `AudioComparator` (M5), `AudioFingerprinter` (M7), `AudioWatermarker` (M8), `AudioConverter` (M9), `MetadataEditor` (M6).
6. `core/playback/AbAudioPlayer.kt` — non-destructive position-preserving A/B playback.
7. `data/db/UaoDatabase.kt` — Room local persistence (`audio_tracks`, `operation_reports`, `presets`).
8. `ui/` — `UaoViewModel`, `StudioComponents` (Canvas waveform, 10-band FFT spectrum, meters, plan confirmation dialog), and screens for Library, Modules Hub, all 12 modules, and Settings.

## Mandatory Safety Rules
- Never overwrite original audio files.
- Always commit outputs atomically from `UAO-DATA/TEMP/` to `UAO-DATA/OUTPUT/`.
- Keep optional native binaries (`ffmpeg`, `fpcalc`, `audiowmark`) strictly optional — their absence must never block other modules.
- Update both `AI_CONTEXT.md` and `CAHIER_DES_CHARGES.md` on major changes.
