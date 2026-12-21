# UAO SYSTEM V6.0 — AUTONOMOUS PROGRESS LOG

- **Référence de départ**: V5.0 (`a65ffd524d1e2a22dea702dc3a96db0dae9f7d3f` / capacités embarquées hors LLM)
- **Environnement cible**: Samsung Galaxy A05s · Android 15 · Snapdragon 680 · 4 Go RAM
- **Environnement d'exécution agent**: Workspace autonome (`/app/applet`) — aucun dépôt `.git`, aucun `adb`/émulateur physique dans le conteneur (export ZIP + APK compilé + suite Robolectric JVM).

---

## PHASE 0 — Audit Complet & État V5.0 — [DONE]
- Audit complet du codebase (`app/src/main/java/com/example/...`), `.github/workflows/android-apk.yml`, tests existants (`119/119` passants avant V6.0), `UaoDatabase` (`version = 3`), `AudioQualityVerifier`, `AutopilotOrchestrator`, `AutopilotJobStore`, `DinReportModels`, et modules V5.0.
- Défauts critiques P0/P1 identifiés :
  1. Workflow CI (`android-apk.yml`) sans mise en cache `~/.m2/repository` et `~/.robolectric`, exposant les runs GitHub Actions aux échecs de téléchargement des artefacts Robolectric.
  2. `AutopilotOrchestrator` effectuait `atomicCommit` et `registerOutputFile` *avant* de valider `verifyExportPostDecode`, et acceptait `finalStatus = "COMPLETED"` même en cas d'échec QA.
  3. `AudioQualityVerifier.verifyExportPostDecode` utilisait `error(...)` au lieu de retourner un rapport QA `passed = false`, ne protégeait pas `probe/decode/analyze` par `try/catch`, et ne vérifiait pas un `sourceSha256Before` vide.
  4. `DinReportModels` ne séparait pas assez clairement les métriques conteneur source / avant DSP / après DSP / post-encodage-décodage, ni `sha256_file_digest` de l'empreinte acoustique.
  5. `AutopilotJobStore` n'avait pas de calcul dynamique de l'espace requis selon la durée/taux/canaux.

## PHASE 1 — Correctifs P0/P1 (QA, DIN, Annulation, CI) — [DONE]
- **`/.github/workflows/android-apk.yml`**: correction du libellé Java 21 et ajout de `actions/cache@v4` pour `~/.m2/repository` et `~/.robolectric` (clé basée sur `gradle/libs.versions.toml`).
- **`AudioQualityVerifier.kt`**: validation stricte non-vide de `sourceSha256Before`, capture propre des exceptions `probe`/`sha256`/`decodeToTempWav`/`AudioAnalyzer`, contrôle `sampleRate > 0` & `channels > 0`, ajout de `quarantineOrDeleteFailedExport`.
- **`AutopilotOrchestrator.kt`**: déplacement de `verifyExportPostDecode` sur `tempOut` *avant* `atomicCommit`; en cas d'échec QA, quarantaine de `tempOut`, blocage de l'enregistrement Room et passage explicite en `finalStatus = "FAILED"`; nettoyage systématique des temporaires en `finally` et gestion `InterruptedException` -> `CANCELED`.
- **`AutopilotJobStore.kt`**: ajout de `computeRequiredStorageMb` et `cleanupStaleTemps`.
- **`DinReportModels.kt` & `DinReportGenerator.kt`**: séparation JSON stricte des 4 niveaux de métriques (`metrics_source_container`, `metrics_before`, `metrics_after`, `metrics_after_export_decoded`) et séparation explicite `sha256_file_digest` vs `acoustic_compact_code`.
- **Tests ajoutés**: `UaoV6Phase1Test.kt` (vérification QA bloquante sur export corrompu, séparation des 4 niveaux DIN, annulation et nettoyage des temporaires, calcul dynamique de stockage).
