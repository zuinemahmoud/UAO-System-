# DIN_SPEC_V5.md — Dossier Intelligent de Production (UAO V5.0)

The **Dossier Intelligent de Production (DIN)** is the unified, proof-grade audit artifact emitted after every `AutopilotOrchestrator` run (`AUTO_ANALYSE`, `AUTO_EXECUTE`, `AUTO_INTELLIGENT`).

---

## 1. Core Guarantees

1. **Zero Invented Values**: Every metric, checksum, peak, LUFS, clipping sample count, and step status comes from actual DSP/QA measurements on disk.
2. **Mandatory `skipped_steps` Recording**: Whenever a step is avoided (e.g., `CLEAN` skipped on a clean track, `MASTER` skipped on an already-mastered or `CONVERT_WAV_BIT_PERFECT` run, `COVER` preserved), the exact step name and reason are recorded in `skippedSteps`.
3. **Confirmed vs. Proposed Metadata Separation**: Existing file tags (`confirmedTags`) are kept strictly separate from inferred/blank-filled suggestions (`proposedTags`).
4. **Guardian Rollback Traceability**: Any step rolled back or retried with conservative parameters is captured in `executedSteps` (`ROLLED_BACK` / fallback verdict note) and `validations`.
5. **Source Integrity**: `sourceSha256Before`, `sourceSha256After`, and `sourceIntegrityOk` prove the original master was untouched.

---

## 2. Schema (`DinReport` in `DinReportModels.kt`)

- `dinId`, `createdAt`, `automationLevel`, `goal`, `finalStatus` (`COMPLETED`, `COMPLETED_NO_OP`, `CANCELED`, `FAILED`, `NEEDS_VALIDATION`)
- Source integrity: `sourceFileName`, `sourceFilePath`, `sourceSha256Before`, `sourceSha256After`, `sourceIntegrityOk`
- Diagnosis & defects: `initialDiagnosis` (`SignalDiagnosis`), `detectedDefects`
- Steps: `executedSteps` (`List<DinStepRecord>`), `skippedSteps` (`List<DinSkippedStepRecord>`), `validations`
- Signal comparison: `beforeMetrics` (`AnalysisResult`), `afterMetrics` (`AnalysisResult?`)
- Ancillary reports: `metadataReport` (`DinMetadataReport`), `coverStatus` (`DinCoverStatus`), `coverPath`, `fingerprintReport` (`DinFingerprintReport`), `watermarkReport` (`DinWatermarkReport`), `exportSummary` (`DinExportSummary`)
- Deliverables & disclosures: `outputSha256`, `destinationPath`, `warnings`, `errors`, `totalDurationMs`, `realLimitations`

---

## 3. Four Output Representations (`DinReportGenerator.kt`)

| Format | Target Audience / Use | Storage Location (`UAO-DATA/REPORTS/`) |
|--------|-----------------------|----------------------------------------|
| **Simple User Summary** (`buildUserSummary`) | Musicians / creators — plain-language explanation of what ran, what was intentionally skipped, and final status | Embedded in UI & TXT header |
| **Technical Dossier** (`buildTechnicalDossierText`) | Mastering / QA engineers — full BS.1770-4 metrics delta, SHA-256 checksums, Guardian audit, skipped reasons | `<base>_DIN_<ts>.txt` (`0600`) |
| **Structured JSON** (`DinReport.toJsonObject()`) | Machine-readable archival, batch aggregation, and external inspection | `<base>_DIN_<ts>.json` (`0600`) |
| **Multi-Page PDF** (`writePdfReport`) | Client / label delivery via Android `android.graphics.pdf.PdfDocument` + `FileProvider` | `<base>_DIN_<ts>.pdf` (`0600`) |
