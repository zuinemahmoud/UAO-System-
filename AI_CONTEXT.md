# AI_CONTEXT.md — UAO System (Android)

Compact reference for developers and AI assistants working on **UAO System**.

## Identity & State
- **App Name**: `UAO System`
- **Package / Namespace**: `com.example` (`applicationId`: `com.aistudio.uaosystem.kqzmbx`)
- **Stack**: Kotlin, Jetpack Compose, Material 3, Room (KSP), DataStore Preferences, Coroutines/Flow, pure-Kotlin streaming DSP, Android `MediaExtractor`/`MediaCodec`/`MediaMuxer`, Firebase AI Logic + App Check (opt-in Gemini AI).
- **Network / Privacy**: Local-first DSP. `INTERNET` permission is declared solely for explicit, user-triggered Gemini AI queries via Firebase AI Logic (App Check attested). Only technical metrics and metadata text are sent — never audio binaries or automatic uploads.
- **Storage**: App sandbox `filesDir/UAO-DATA/{MUSIC,OUTPUT,REFERENCES,REPORTS,TEMP}` + Android SAF (`OpenMultipleDocuments`, `CreateDocument`) + zero-permission Photo Picker (`PickVisualMedia`) + `FileProvider`.

## GitHub Audit Transparency
- The requested repositories (`zuinemahmoud/UAO-System` and `zuinemahmoud/MFTH`) were not publicly accessible in this environment (private or unindexed).
- No commit or push was made to GitHub.
- **Module 3 (Master V9 Pro)** is implemented as a 10-stage **clean-room UAO-V9 Pro Android DSP chain** (DC removal → HPF → 4-band EQ + optional Reference Match EQ → Dynamic De-Esser → optional 3-band Multiband Compressor → Glue Compressor → M/S Mono-Maker & Side Air & Width → Tape Saturation → 2-pass BS.1770-4 LUFS gain staging → optional Soft Clipper + 4× oversampled lookahead true-peak limiter). It must NOT be represented as a line-by-line port of private `mfth-v9.py` / `MFTH_AUDIO_ENGINE.py` files until imported for audit.

## Key Modules
1. `core/security/PathSecurity.kt` — path traversal block, symlink guard, non-overwriting filenames, atomic temp-to-final commit, streaming SHA-256.
2. `core/storage/UaoStorageManager.kt` — `UAO-DATA/` layout, SAF import/export, temp purge, `FileProvider` share intents.
3. `core/audio/WavCodec.kt` — streaming RIFF/WAV 8/16/24/32-bit PCM & 32-bit float reader/writer, RIFF `LIST`/`INFO` tags, calibrated synthetic test-signal generator.
4. `core/audio/MediaDecoder.kt` — `MediaExtractor`/`MediaCodec` decode to temp PCM WAV + real AAC `.m4a` encoder (`MediaCodec` + `MediaMuxer`) + container verification.
5. `core/dsp/` — `BiquadFilter` (incl. `lowPass`, `notch`), `FftProcessor`, `AudioAnalyzer` (M1), `AudioCleaner` (M2 w/ De-Hum & De-Clip), `UaoV9MasteringEngine` (M3 10-stage Pro), `AudioEnhancer` (M4 w/ exciter & transient punch), `AudioComparator` (M5 A/B/C + spectrumSimilarity), `AudioFingerprinter` (M7), `AudioWatermarker` (M8 BPSK 16.2 kHz I/Q), `AudioConverter` (M9), `MetadataEditor` (M6).
6. `core/ai/` — `AppCheckHelper.kt` (called in `MainActivity.onCreate()`), `UaoAiService.kt` (`gemini-4-hydrogen` LOW + `gemini-3.5-flash-lite` MINIMAL failover, streaming advice + structured JSON Mastering V9 suggestions).
7. `core/playback/AbAudioPlayer.kt` — non-destructive A/B/C playback with loudness-matched gain compensation, loop toggle, and playback speed control.
8. `data/db/UaoDatabase.kt` — Room local persistence (`audio_tracks`, `operation_reports`, `presets`).
9. `data/UaoRepository.kt` — coordinates Room, storage, DSP, and the chained `runPipeline(...)` workflow.
10. `ui/` — `UaoViewModel`, `StudioComponents` (`UaoAiAssistantCard`, upgraded `AudioTransportBar`, 3-curve `SpectrumCanvas`), and screens for Library (folder tabs), Modules Hub, all 12 modules, and Settings.

## Mandatory Safety Rules
- Never overwrite original audio files.
- Always commit outputs atomically from `UAO-DATA/TEMP/` to `UAO-DATA/OUTPUT/`.
- Never send audio binaries to AI; AI calls require explicit user interaction and send text/metrics only.
- Keep optional native binaries (`ffmpeg`, `fpcalc`, `audiowmark`) strictly optional — their absence must never block other modules.
- Update both `AI_CONTEXT.md` and `CAHIER_DES_CHARGES.md` on major changes.
