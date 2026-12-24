# AUTOPILOT_V5_ARCHITECTURE.md — UAO V5.0 Intelligent Auto / AI Audio Autopilot

**Target Device Profile**: Samsung Galaxy A05s — Android 15 — 4 GB RAM  
**App Version**: `1.0` (`versionCode = 1`, `com.aistudio.uaosystem.kqzmbx`)  
**Principle**: Local-first, non-destructive, measurable closed-loop orchestration built **on top of** UAO System's existing DSP, QA, Storage, and Model Orchestration layers — never duplicating `SmartAutoEngine`, `UaoRepository.runPipeline`, or `BatchExecutionManager`.

---

## 1. Architecture Overview (`core/autopilot/`)

| Component | Responsibility |
|-----------|---------------|
| `AudioToolRegistry.kt` | Declares real available tools (Analyze, Clean, Enhance, Master V9 Pro, MFTH Reference, Compare, Metadata, Cover Studio, Fingerprint, Watermark, Export WAV/AAC, Album Batch) **and** explicitly flags absent optional tools (`codec_flac_optional`, `codec_mp3_optional`, `codec_ogg_opus_optional`, `external_ffmpeg`, `runtime_litert_lm`, `lookup_acoustid` with `available = false`). |
| `AutopilotDecisionEngine.kt` | Converts `AudioAnalysisReport` + `AutopilotPreferences` (`AutomationLevel`, `AutopilotGoal`, optional toggles) into a deterministic, conflict-free `AutopilotPlan`. Reuses `SmartAutoEngine.analyzeAndRecommend`, enforces clean-track **no-op**, **already-mastered** protection, **conversion-only** skip, **cover preservation**, and **zero saturation** on clipped inputs. |
| `QualityGuardian.kt` | Evaluates before/after metrics at every executed DSP step against explicit rollback triggers (clipping regression, True Peak > target + 0.15 dBTP, unwanted > +4.0 dB crest compression, abnormal noise floor spike, RMS collapse). Returns `ROLLBACK_REATTEMPT`, `ROLLBACK_ABORT`, or `PASS` plus conservative fallback parameters. |
| `AutopilotOrchestrator.kt` | Executes the closed-loop cycle: `MEASURE -> DECIDE -> ACT -> VERIFY -> ROLLBACK/ADAPT -> DELIVER`. Supports pause, cancel, checkpoint resume, Guardian rollback + single conservative fallback retry, real watermark detection (`AudioWatermarker.detectWav`), FFT fingerprint + SHA-256 duplicate check, confirmed-vs-proposed metadata separation, DIN bundle persistence, and Room `OperationReportEntity` logging. |
| `AutopilotJobStore.kt` | Crash-safe `autopilot_checkpoint.json` (temp->rename atomic write in `UAO-DATA/TEMP/`), `StatFs` storage floor guard (`checkAvailableStorageMb`, `>= 32 MB`), and delegates memory release to `ModelOrchestrator.unloadCurrent()`. |
| `ContextualAutoEngine.kt` | Independent **Contextual Auto** engine inside 12 modules (`Analyze`, `Cleaning`, `Enhance`, `Master`, `Compare`, `Metadata`, `Cover Studio`, `Fingerprint`, `Watermark`, `Convert`, `Export`, `Album-aware Batch`). |
| `UaoAiCompanionEngine.kt` | Deterministic offline FR/EN natural-language command parser & assistant covering 9 studio intents without hallucinating missing features or codecs. |
| `DinReportModels.kt` & `DinReportGenerator.kt` | Generates the **Dossier Intelligent de Production (DIN)** in 4 formats: Simple User Summary, Technical Dossier, JSON, and multi-page Android `PdfDocument`. |

---

## 2. Three Automation Levels & Seven Goals

- **Levels**:
  1. `AUTO_ANALYSE`: Measures signal, computes diagnosis & step plan (`executed = false`), builds preview DIN — zero audio writes.
  2. `AUTO_EXECUTE`: Runs the ordered plan step-by-step without stopping on minor choices, applying Quality Guardian checks and generating full DIN.
  3. `AUTO_INTELLIGENT`: Full closed-loop adaptation — skips unnecessary steps (clean-track no-op), protects already-mastered sources (`LUFS >= -15.5`, `TP <= -0.3`), uses conservative fallback on Guardian rollback, and resolves module conflicts (zero saturation on clipped sources, gentle leveling for `PRESERVE_DYNAMICS`).
- **Goals**: `CLEAN_ONLY`, `STREAMING_RELEASE` (`-14.0 LUFS / -1.0 dBTP`), `PREPARE_ALBUM` (batch median target), `MASTER_GENTLE`, `CONVERT_WAV_BIT_PERFECT`, `PUBLISH_READY`, `CUSTOM`.

---

## 3. Memory, Storage & Non-Destructive Guarantees (4 GB RAM Profile)

1. **Source SHA-256 invariance**: Verified before and after Autopilot; originals in `UAO-DATA/MUSIC/` are never overwritten.
2. **Pre-run Storage Guard**: Refuses execution cleanly via `AutopilotJobStore.checkAvailableStorageMb()` when free internal storage is below `32 MB`.
3. **RAM Hygiene**: Invokes `ModelOrchestrator.unloadCurrent()` before starting heavy DSP stages so any optional LiteRT model does not compete for heap.
4. **Crash-Safe Checkpoints**: Step progress is written atomically via temp-file rename (`UAO-DATA/TEMP/autopilot_checkpoint.json`), enabling user resumption (`resumeAutopilot()`) and cleared on clean completion or explicit cancellation.
5. **Streaming DSP**: Relies strictly on existing chunked/streaming engines (`WavCodec`, `AudioCleaner`, `AudioEnhancer`, `UaoV9MasteringEngine`, `AudioConverter`, `AudioWatermarker`).

---

## 4. Known Boundaries & Deferred Capabilities

- **Background OS Survival**: Foreground/ViewModel coroutine scope + atomic `autopilot_checkpoint.json` resume are implemented; `androidx.work.WorkManager` persistent background worker scheduling is **DEFERRED** (dependency not added to preserve lean APK size unless requested).
- **Local LLM (`LiteRT-LM`)**: `UaoAiCompanionEngine` works 100% offline via deterministic FR/EN intent rules; Firebase/Gemini SDKs have been removed; optional OpenAI-compatible external endpoints remain disabled by default and strictly metrics/text-only; `LiteRT-LM` local `.tflite/.litertlm` LLM inference remains **DEFERRED**.
- **Optional External Codecs / Tools**: `FLAC`, `MP3`, `OGG`, `Opus`, `FFmpeg`, and `AcoustID` native binaries are transparently marked unavailable in `AudioToolRegistry` (pure-Kotlin/JVM WAV, FLAC, Jump3r MP3, Concentus OGG/Opus engines run offline).
