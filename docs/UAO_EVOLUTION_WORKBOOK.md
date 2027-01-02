# UAO Evolution Workbook (Source de vérité)

> Projet : **UAO System Android (MFTH Studio)** — `com.aistudio.uaosystem.kqzmbx`  
> Version actuelle : **`13.1.0` (`versionCode = 14`)**  
> Cible de référence : Samsung Galaxy A05s (Android 15, 4 Go RAM), cible 2–8 Go RAM  
> Langues : FR, EN, AR (RTL)  
> Dernière mise à jour : **Mission 3 · LOT 1 `[TESTED]` (diagnostic complet sur signaux synthétiques) & LOT 2 `[TESTED]` (`SpectralProminenceEngine` WOLA 75% sqrt-Hann, enveloppe médiane log, liaison stéréo, protection harmonique/transitoires)**

Légende des statuts : `[TODO]` · `[WORK]` · `[DONE]` · `[TESTED]` · `[FIX]` · `[BLOCKED]`

---

## 1. Capacités et limites de l'environnement d'exécution

| Capacité | État | Preuve / Détail |
|---|---|---|
| Lecture / écriture des fichiers du dépôt | ✅ Disponible | Accès complet à la racine `/` |
| Compilation Gradle & tests unitaires JVM | ✅ Disponible | `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` & `:app:assembleDebug` |
| Dépôt Git (branche, commit, push, PR) | ❌ `[BLOCKED]` | Aucun dossier `.git` dans le workspace |
| Émulateur Android / ADB / tests Galaxy A05s | ❌ `[BLOCKED]` | Aucun émulateur ni `adb` accessible |
| Keystore Release / secrets de signature | ❌ `[BLOCKED]` | `my-upload-key.jks` et variables `KEYSTORE_PATH`/`STORE_PASSWORD`/`KEY_PASSWORD` absents |
| Compilation native NDK/CMake (`llama-android`) | ❌ `[BLOCKED]` | Aucun `libllama*.so` dans `app-debug.apk` (build natif ignoré silencieusement si NDK/CMake absents) |

---

## 2. État initial (Référence LOT 0)

- **Build & tests de référence** :
  - `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain` → **BUILD SUCCESSFUL**
  - Résultat XML (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`75` suites, `393` tests, `0` échec, `0` erreur, `0` ignoré**
  - `./gradlew :app:assembleDebug --console=plain` → **BUILD SUCCESSFUL** (`app-debug.apk` = **49 Mo**)
  - Bibliothèques natives embarquées dans `app-debug.apk` : `libLiteRt.so`, `liblitert_jni.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so` (`arm64-v8a`, `armeabi-v7a`, `x86_64`, plus `x86` sans LiteRT). **Aucun `libllama*.so`**.
- **Stack technique** : Kotlin `2.4.21`, AGP `9.1.1`, KSP `2.3.14`, Jetpack Compose M3, `minSdk = 24`, `targetSdk = 37`, `compileSdk = 37`.
- **Dépendances clés** : Room `2.7.0`, WorkManager `2.10.1`, OkHttp `4.10.0`, Coil `2.7.0`, LiteRT `2.4.2`, Concentus `1.0.2`, Jump3r `1.0.5`.
- **Firebase / Gemini** : **0 dépendance SDK** Firebase ou Gemini dans Gradle et le code de production. (`metadata.json` conserve `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` imposé par la plateforme AI Studio — ne pas retirer.)
- **Base de données Room** : `UaoDatabase` v5, 9 entités (`AudioTrackEntity`, `OperationReportEntity`, `PresetEntity`, `PlaylistEntity`, `PlaylistTrackCrossRef`, `WatchedFolderEntity`, `ArtistProfileEntity`, `FingerprintHistoryEntity`, `V7AuditReportEntity`), 8 DAOs, migrations explicites `MIGRATION_1_2` → `MIGRATION_4_5`, **aucun `fallbackToDestructiveMigration`**.
- **CI GitHub Actions** : `.github/workflows/android-apk.yml`, `.github/workflows/uao-release.yml`, `.github/workflows/uao-native-build.yml`, plus scripts `scripts/build_apk.sh`, `scripts/build_native_binaries.sh`, `scripts/fetch_models.sh`, `scripts/package_android_zip.sh`.
- **Traductions `strings.xml`** : EN = `158` clés, FR = `158` clés, AR = `145` clés (**13 clés AR manquantes**).
- **Thèmes** : `34` thèmes dans `UaoThemeId` (`Theme.kt`).
- **Logo / Splash actuel** : pentagramme orange intégrant **« uao »** (`ic_uao_pentagram_logo.jpg` + `PentagramEmblem` / `MfthSplashOverlay`). *Bao entièrement retiré sur demande utilisateur.*

---

## 3. Zones protégées (ne pas modifier le son produit sans accord explicite)

| Zone | Fichier | Protection |
|---|---|---|
| Moteur UAO-V9 Pro | `core/dsp/UaoV9MasteringEngine.kt` | Audit autorisé ; aucune altération sonore sans validation utilisateur |
| Chaîne MFTH Studio Reference | `core/dsp/MfthReferenceChain.kt` | `highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true` |
| 8 styles protégés | `core/models/MasteringStyles.kt` | `UNIVERSAL`, `FIRE`, `CLARITY`, `TAPE`, `NATURAL`, `CINEMATIC`, `SPATIAL`, `PUNCH` |

> Filet de non-régression verrouillé dans `UaoProtectedStylesRegressionTest.kt` (empreintes SHA-256 exactes LOT 0 sur `DYNAMIC_CHORD` 48 kHz 24-bit 3 s) — vérifié intact après LOT 1.

---

## 4. Inventaire des 26 modules (`ModuleType`, base de non-régression)

> Le brief mentionne 20 modules ; l'état réel en contient **26** (`01` à `26`). Aucun ne doit disparaître.

| # | Enum / ID | Titre | Relations principales |
|---|---|---|---|
| 01 | `ANALYZE` | Analyze | `AudioAnalyzer` → alimente Cleaning, Master, Compare, Intelligence, Reports |
| 02 | `CLEANING` | Cleaning | `AudioCleaner`, `AudioRestorationEngine` (STFT prominence spectrale) → Reports, Compare, Export |
| 03 | `MASTER` | Master V9 | `UaoV9MasteringEngine` (protégé) & `MfthReferenceChain` (protégé), `MasteringStyles`, `ReferenceProfiles` |
| 04 | `ENHANCE` | Enhance | `EnhanceParams`, `EnhanceProfile` (10 profils) → Export, Compare |
| 05 | `COMPARE` | Compare A/B | `CompareResult` (delta métriques + spectre + lecteur A/B/C) |
| 06 | `METADATA` | Metadata | Tags RIFF INFO, pochette Photo Picker, JSON sidecar |
| 07 | `FINGERPRINT` | Fingerprint | Signature acoustique locale hors-ligne (`FingerprintHistoryEntity`) |
| 08 | `WATERMARK` | Watermark | Couches A (Meta), B (Audible), C (Digital BPSK 16.2 kHz + Keystore) |
| 09 | `EXPORT` | Export / Convert | WAV 16/24, FLAC, AAC M4A (MediaCodec), MP3 (Jump3r), Opus (Concentus), OGG Vorbis (optionnel non bundlé) |
| 10 | `BATCH` | Batch Queue | `BatchExecutionManager` (checkpoint JSON — **non Room**), `UaoBackgroundWork` |
| 11 | `PRESETS` | Presets | `PresetEntity` (Room), import/export JSON |
| 12 | `REPORTS` | Reports | `OperationReportEntity` (Room), `UAO-DATA/REPORTS/` JSON/TXT |
| 13 | `AUDIO_EDITOR` | Audio Editor | Forme d'onde non destructive, trim, split, fade, reverse, undo |
| 14 | `VOCAL_STUDIO` | Vocal Studio | Chaîne vocale (HPF, de-hum, de-ess, comp, echo, double-track) |
| 15 | `SAMPLE_STUDIO` | Sample Studio | Transitoires, BPM, slice, reverse, pitch, export boucle |
| 16 | `FX_RACK` | FX Library | EQ, filtres, comp, saturation, largeur, echo |
| 17 | `AI_CREATIVE` | Scripts & Lyrics | Moteur intelligent local / AI opt-in |
| 18 | `MODEL_MANAGER` | Model Manager | Catalogue LiteRT-LM / Demucs / MIDI, vérification RAM & SHA-256 |
| 19 | `SOUNDCLOUD` | SoundCloud | Liens officiels, playlists, références sauvegardées |
| 20 | `HELP_ABOUT` | Wiki & About | Guide utilisateur, Wiki recherchable, licences, identité MFTH |
| 21 | `MIDI_STUDIO` | MIDI Studio | Piano roll, `.mid` import/export, tonalité, synthé WAV |
| 22 | `PROJECT_MANAGER` | Projects | Snapshots de session, restauration, export JSON |
| 23 | `LIVE_CONSOLE` | LIVE Console | Chaîne DSP PCM temps réel & presets |
| 24 | `VISUALIZER_STUDIO` | Visualizer Studio | Spectre, oscilloscope, vectorscope, peak/RMS, corrélation |
| 25 | `COVER_STUDIO` | Cover Studio | Photo Picker, crop/zoom, typographie, export PNG |
| 26 | `QUICK_ACTIONS` | Quick Actions | Lanceur intelligent, favoris, workflows, presets rapides |

---

## 5. Registre des problèmes relevés (LOT 0)

### P0 — Critique (Release / Conformité / Architecture)
| ID | Emplacement | Problème | Statut |
|---|---|---|---|
| P0-1 | `AndroidManifest.xml`, `core/autopilot/UaoBackgroundWork.kt` | `SystemForegroundService` migré de `dataSync` vers `mediaProcessing` (API 35+ Android 15+ et conformité Play) | `[TESTED]` LOT 4 |
| P0-2 | `app/build.gradle.kts` | `release { isMinifyEnabled = false }` (R8/ProGuard désactivés) ; keystore release absent de l'environnement | `[TODO]` LOT 11 |
| P0-3 | `third_party/llama.android/lib/build.gradle.kts` | `abiFilters += listOf("arm64-v8a")` uniquement et build natif ignoré silencieusement sans NDK/CMake (absence de `libllama*.so`) | `[BLOCKED]` (NDK/CMake absents) |
| P0-4 | `data/db/UaoDatabase.kt`, `data/UaoRepository.kt`, `ui/UaoViewModel.kt` | File d'attente Batch persistée dans Room (`batch_queue_items`, v6, `MIGRATION_5_6` explicite, hydratation au démarrage) | `[TESTED]` LOT 4 |
| P0-5 | `core/storage/SafeWriteModeEngine.kt`, `UaoStorageManager.kt`, `UaoRepository.kt`, `WriteModeSelectorCard.kt` | Mode destructif opt-in sécurisé ajouté (validation intégrité/format/lecture, backup vérifié, rollback auto, journal, avertissement lossy, corbeille restaurable) | `[TESTED]` LOT 3 |

### P1 — Haute (DSP / Normes / i18n / Persistance / Politique Play)
| ID | Emplacement | Problème | Statut |
|---|---|---|---|
| P1-1 | `core/dsp/AudioCleaner.kt` | Dithering TPDF appliqué uniquement en fin de chaîne lors d'une réduction vers 16-bit (`24/32f → 16`) | `[TESTED]` LOT 1 |
| P1-2 | `core/dsp/AudioCleaner.kt` | Auto-mesure du DC offset quand `preMeasuredDc == 0.0` | `[TESTED]` LOT 1 |
| P1-3 | `core/dsp/AudioCleaner.kt` | Variable morte `unusedLegacy` supprimée | `[DONE]` LOT 1 |
| P1-4 | `UaoModels.kt`, `UaoAiService.kt`, `CleanMasterEnhanceScreens.kt` | Profils `Clean Light`, `Clean Balanced`, `Clean Deep`, `Clean Custom` ajoutés et localisés EN/FR/AR | `[TESTED]` LOT 1 |
| P1-5 | `core/dsp/AudioAnalyzer.kt` | Calcul LRA EBU Tech 3342 corrigé (fenêtres 3 s, gate absolu `-70 LUFS`, gate relatif `-20 LU`, percentiles P10/P95 linéaires) | `[TESTED]` LOT 2 |
| P1-6 | `core/dsp/AudioAnalyzer.kt`, `UaoModels.kt`, `AnalyzeScreen.kt` | `lufsMomentaryMax` (400 ms) et `stereoBalanceDb` (L/R dB) exposés dans `AnalysisResult` et affichés en FR/EN/AR | `[TESTED]` LOT 2 |
| P1-7 | `res/values-ar/strings.xml` | 13 clés AR manquantes (`qs_tile_*`, `shortcut_*`, `widget_*`) complétées + 6 clés LOT 5 → parité **202/202/202** EN/FR/AR vérifiée | `[TESTED]` LOT 5 |
| P1-8 | `ui/**` (≥ 30 fichiers) | Textes français codés en dur dans les Composables au lieu de `strings.xml` (FR/EN/AR) | `[TODO]` LOTS 1–9 |
| P1-9 | `data/db/UaoDatabase.kt`, `app/build.gradle.kts` | `exportSchema = true` + `room.schemaLocation` KSP → `app/schemas/com.example.data.db.UaoDatabase/6.json` généré et vérifié | `[TESTED]` LOT 4 |
| P1-10 | `res/values/themes.xml` | Pas de thème Android 12+ `Theme.SplashScreen` | `[TODO]` LOT 9 |
| P1-11 | `AndroidManifest.xml` | `SYSTEM_ALERT_WINDOW` déclarée (permission sensible à vérifier en opt-in strict pour Play Store) | `[TODO]` LOT 11 |

### P2 — Expansion / Écarts mission
| ID | Emplacement | Problème | Statut |
|---|---|---|---|
| P2-1 | `ui/theme/Theme.kt` | 34 thèmes existants ; rapprochement à faire avec les 11 thèmes demandés au LOT 9 | `[TODO]` LOT 9 |
| P2-2 | `ic_uao_pentagram_logo.jpg`, `StartupAndPortableOverlays.kt`, `Theme.kt` | Bao retiré : pentagramme orange intégrant **« uao »** (icône adaptative + PNG mdpi–xxxhdpi + splash + libellé thème « UAO Orange ») | `[DONE]` (hors test visuel appareil) |
| P2-3 | `UaoV16UiAndCleaningActionTest.kt:53`, `UaoV17SpectralProminenceTest.kt:70` | Avertissement de dépréciation `createComposeRule` | `[TODO]` LOT 11 |
| P2-4 | `ExportBatchPresetsReportsSettingsScreens.kt`, `core/models/UaoModels.kt` | `ExportFormat.entries.filter { it.supportedNatively }` filtre `OGG_VORBIS` (non bundlé) dans l'écran Export avec note localisée FR/EN/AR | `[TESTED]` LOT 4 |

### P3 — Optimisation / Documentation
| ID | Emplacement | Problème | Statut |
|---|---|---|---|
| P3-1 | `docs/` | 11 rapports historiques dispersés ; consolidés par ce workbook et les 6 documents canoniques | `[DONE]` LOT 0 |
| P3-2 | `UaoV14SimpleModeLibraryAiTest.kt:66` | Renommé en `freeQuotaSitesDirectoryContainsExtensiveNoGeminiEntries` (sans ambiguïté) | `[TESTED]` LOT 7 |

---

## 6. Plan des lots (0 → 11)

| Lot | Intitulé | Statut | Résumé / Critère de validation |
|---|---|---|---|
| LOT 0 | Audit de référence | `[DONE]` | Build/tests de référence (75 suites / 393 tests OK), inventaire 26 modules, registre P0–P3, 7 docs créés. Aucun code modifié. |
| LOT 1 | Cleaning (priorité absolue) | `[TESTED]` | Bypass bit-perfect, invariance par blocs (256 vs 65536), auto-mesure DC, dithering TPDF final uniquement en réduction vers 16-bit, profils `Light/Balanced/Deep/Custom` EN/FR/AR, 8 tests `UaoLot1CleaningTest` + verrou 8 styles protégés verts (`402/402` tests). |
| LOT 2 | Analyse et mastering | `[TESTED]` | FIR polyphase Blackman-Harris 64 taps 4× True Peak (`fc=0.48`), BS.1770-4 `-23.0 ± 0.1`, EBU Tech 3342 LRA `-20 LU`, `lufsMomentaryMax` & `stereoBalanceDb` dans l'UI (EN/FR/AR), 10 `MasteringQuickReference` adaptatives et modifiables (8 styles protégés intacts). **`78` suites / `409` tests / `0` échec**. |
| LOT 3 | Modes destructif & non destructif | `[TESTED]` | Sélecteur visible par piste (Clean/Master) et Batch (`WriteModeSelectorCard`, FR/EN/AR, dialogue de confirmation + avertissement lossy MP3/AAC/OGG/Opus). `SafeWriteModeEngine` : validation avant substitution, backup vérifié dans `BACKUPS/`, remplacement atomique, rollback garanti sur panne simulée (write/disk full/permission/promote), journal `destructive_replace_journal.log`, corbeille restaurable `TRASH/` + action Snackbar « Restaurer ». **`79` suites / `416` tests / `0` échec**. |
| LOT 4 | Batch Processing & multi-sélection | `[TESTED]` | Room v6 (`batch_queue_items`, `MIGRATION_5_6` explicite, `exportSchema = true` → `6.json`), FGS `mediaProcessing` (API 35+), sélection multiple (tout, album, artiste, dossier, playlist), pause/reprise/annulation/reprise des échecs, filtrage des formats natifs (`OGG_VORBIS` masqué), chaînes FR/EN/AR. **`80` suites / `420` tests / `0` échec**. |
| LOT 5 | Bibliothèque, actions rapides, menu flottant | `[TESTED]` | Audit complet action→code→test (29 actions + 6 chaînes mappées vers les 26 `ModuleType`, 0 bouton mort dans Bibliothèque/Actions rapides/Menu flottant, export rapide limité aux 4 formats natifs), parité EN/FR/AR **202/202/202** (+13 clés AR manquantes `qs_tile_*`/`shortcut_*`/`widget_*`), bouton « Tout » dans la barre multi-sélection de `LibraryScreen` (48 dp, compatible écrans étroits), tuile QS & widget vérifiés. **`81` suites / `424` tests / `0` échec**. |
| LOT 6 | Pop-up, rapports et Output | `[TESTED]` | Rapports JSON/TXT alignés sur `13.1.0-android-offline`, champs LOT 2 ajoutés (`lufs_momentary_max`, `stereo_balance_db`), `original_preserved` dynamique selon `write_mode`, champs explicites de provenance (`data_status`: `MEASURED`/`UNCONFIRMED`, `measurement_source`, `measured_at_utc`), et mentions explicites dans `OutputScreen` (Mesuré / Résumé en cache / À confirmer / Décodé avec perte MediaCodec, EN/FR/AR `206/206/206`). **`82` suites / `426` tests / `0` échec**. |
| LOT 7 | IA (UAO Smart Intelligence Engine) | `[TESTED]` | Audit confirmant **0 SDK Firebase / Gemini** dans Gradle & `app/src/main/java`, `SecureKeyVault` AES-256-GCM vérifié (chiffrement, rotation, suppression, masquage et redaction `Bearer`/`sk-`), plafonds modèles durcis anti-OOM dans `HardwareAdaptationEngine` (2 Go → `1024 Mo`, 4 Go Galaxy A05s → `2048 Mo`, `unloadIdleModels = true`), `P3-2` renommé. Note : `libllama*.so` reste `[BLOCKED]` sans NDK/CMake. **`83` suites / `429` tests / `0` échec**. |
| LOT 8 | Performance et stabilité | `[TESTED]` | Profils `DspPerformanceProfile` (`FAST`/`BALANCED`/`QUALITY`/`CUSTOM`) exposés dans `OptionsScreen` (48 dp, FR/EN/AR), câblage effectif de `chunkFramesOverride` dans `UaoRepository`/`UaoViewModel` → `AudioCleaner.cleanWavWithOptions` / `AudioAnalyzer` / `MfthReferenceChain`, purge des fichiers `TEMP/` périmés au démarrage (`purgeStaleTempFiles`) + nettoyage dans `onCleared()`. Verrou 8 styles protégés verts, **`84` suites / `433` tests / `0` échec**. |
| LOT 9 | Thèmes, logo, splash | `[TESTED]` | 34 `UaoThemeId` thèmes validés (contraste WCAG ≥ 4.5:1), pentagramme orange néon et logo « uao » vérifiés (zéro bao), SplashScreen Android 12+ natif (`Theme.App.Starting` via `androidx.core.splashscreen`). Suite `UaoLot9ThemesAndSplashTest` (3/3 OK) → **`85` suites / `436` tests / `0` échec**. |
| LOT 10 | Wiki et guide interactif | `[TESTED]` | 10 tutoriels débutants FR/EN/AR intégrés et vérifiés dans le module 20 (`HelpWikiAboutScreen.kt`), avec test dédié `UaoLot10WikiTutorialsTest` et navigation multi-onglets (Wiki, Tutoriels, À propos). **`85` suites / `436` tests / `0` échec**. |
| LOT 11 | Validation globale et Release | `[TODO]` | Tests bout en bout, lint, R8/ProGuard, alignement 16 Ko, libs natives, APK Debug + Release (si keystore fourni). |

---

## 7. Décisions et historique des corrections

- **LOT 10 (Wiki et guide interactif)** : intégration de **10 tutoriels débutants** structurés et multilingues (FR / EN / AR) dans l'onglet dédié du module 20 (`HelpWikiAboutScreen.kt`), couvrant l'import SAF, la bibliothèque, le nettoyage, le mastering -14 LUFS, la comparaison A/B/C, les files de lots Room v6, les modes d'écriture non destructif/destructif, le watermarking Keystore, les recommandations IA locales et l'export/partage. Création du test `UaoLot10WikiTutorialsTest.kt` (2/2 OK). Résultat : **`85` suites / `436` tests / `0` échec**.
- **LOT 9 (Thèmes, logo, splash)** : validation des 34 thèmes de `UaoThemeId` (contraste WCAG ≥ 4.5:1), vérification de l'identité du logo pentagramme orange « uao » (sans bao), intégration de la bibliothèque `androidx.core:core-splashscreen` et configuration de `Theme.App.Starting` dans `themes.xml` et `AndroidManifest.xml` (API 12+ natif). Suite `UaoLot9ThemesAndSplashTest` (3/3 OK) → **`85` suites / `436` tests / `0` échec**.
- **LOT 8 (Performance et stabilité)** : ajout de `DspPerformanceProfile` (`FAST`, `BALANCED`, `QUALITY`, `CUSTOM`) avec `resolveChunkFrames` et `resolveEffectiveConfig` dans `HardwareAdaptationEngine.kt` (borné pour Samsung Galaxy A05s 4 Go et pression `lowMemory`), persistance `dspPerformanceProfile` dans `SettingsStore.kt`, sélection UI (`FilterChip` 48 dp FR/EN/AR, parité `211/211/211`) dans `OptionsScreen.kt`, câblage effectif de `chunkFramesOverride` depuis `UaoViewModel` vers `UaoRepository` (`analyzeTrack`, `runCleaning` → `AudioCleaner.cleanWavWithOptions`, `runMastering`, `runEnhance`, `runPipeline`), ajout de `purgeStaleTempFiles()` dans `UaoStorageManager.kt` (appelé à l'init) et nettoyage complet des jobs/`TEMP/` dans `UaoViewModel.onCleared()`. Suite `UaoLot8PerformanceStabilityTest` (4/4 OK) + verrou 8 styles protégés verts → **`84` suites / `433` tests / `0` échec**.
- **LOT 7 (IA & Sécurité)** : audit statique confirmant zéro SDK `com.google.firebase` ou `com.google.ai.client.generativeai` dans Gradle et le code source. Durcissement anti-OOM de `HardwareAdaptationEngine.kt` (`ECO_2GB` : `1024 Mo`, `BALANCED_4GB` : `2048 Mo`, `PERFORMANCE_8GB` : `6000 Mo`, `AUTO` : `50% RAM` au lieu de `70%` / `4000 Mo` sur 4 Go). Renommage de `P3-2` en `freeQuotaSitesDirectoryContainsExtensiveNoGeminiEntries`. Création de `UaoLot7AiAndSecurityTest` (3/3 OK : Gradle, `SecureKeyVault`, profils 2 Go et Galaxy A05s 4 Go) → **`83` suites / `429` tests / `0` échec**.
- **LOT 6 (Pop-up, rapports et Output)** : correction de `UaoJsonReportBuilder` (`engine_version = "13.1.0-android-offline"`, `originalPreserved` dynamique depuis `write_mode`, ajout de `lufs_momentary_max`, `stereo_balance_db`, `data_status`, `measurement_source`, `measured_at_utc`), enrichissement symétrique de `UaoTxtReportBuilder`, et ajout des mentions de provenance dans `OutputScreen` (Mesuré + date / Résumé en cache / À confirmer / note MediaCodec lossy) avec 4 nouvelles chaînes EN/FR/AR (parité `206/206/206`). Suite `UaoLot6ReportsOutputTest` (2/2 OK) → **`82` suites / `426` tests / `0` échec**.
- **LOT 5 (Bibliothèque, actions rapides, menu flottant)** : ajout des 13 clés arabes manquantes (`qs_tile_*`, `shortcut_*`, `widget_*`) et de 6 clés Bibliothèque EN/FR/AR (parité exacte `202/202/202` + contrôle des placeholders `%1$d`/`%1$s`/`%1$.1f`). Barre multi-sélection de `LibraryScreen` passée en 2 rangées compactes avec bouton **Tout** relié à `viewModel.selectAllTracks()` (48 dp). Audit `QuickActionsCenter` (29 actions + 6 chaînes → 26 `ModuleType`), `FloatingSmartMenu` (export rapide limité à `WAV_24`/`FLAC`/`MP3`/`OPUS` natifs) et contrôle `onClick = {}` (aucun bouton mort, uniquement des chips de statut `enabled = false`). Suite `UaoLot5LibraryActionsTest` (4/4 OK) → **`81` suites / `424` tests / `0` échec**.
- **LOT 4 (Batch Processing & Room v6)** : ajout de `BatchQueueItemEntity` / `BatchQueueDao` et migration explicite `MIGRATION_5_6` (zéro `fallbackToDestructiveMigration`), `exportSchema = true` + `room.schemaLocation` (`app/schemas/com.example.data.db.UaoDatabase/6.json`), migration `SystemForegroundService` vers `mediaProcessing` (API 35+), méthodes de multi-sélection (`selectAllTracks`, `Album`, `Artist`, `Folder`, `Playlist`) + `toggleBatchPause()` + `retryFailedBatchItems()`, filtrage natif de `ExportFormat` (`OGG_VORBIS` exclu) et 5 chaînes FR/EN/AR. Mise à jour des 3 anciens tests de migration Room pour inclure `MIGRATION_5_6` + création de `UaoLot4BatchAndRoomTest` (4/4 OK). Résultat : **`80` suites / `420` tests / `0` échec**.
- **LOT 3 (Modes destructif & non destructif)** : création de `SafeWriteModeEngine.kt` (`ProcessingWriteMode.NON_DESTRUCTIVE` par défaut / `DESTRUCTIVE_REPLACE` opt-in), dossiers `BACKUPS/` et `TRASH/` + journal `REPORTS/destructive_replace_journal.log` dans `UaoStorageManager`, composant réutilisable `WriteModeSelectorCard.kt` (confirmation explicite + avertissement lossy + option de conservation backup, EN/FR/AR) intégré à `CleanScreen`, `MasterScreen` et `BatchScreen`, suppression passée en corbeille restaurable avec action Snackbar « Restaurer ». 7 tests `UaoLot3WriteModeTest` (toutes pannes simulées laissent l'original bit-à-bit intact) + verrou 8 styles protégés verts (`79` suites / `416` tests / `0` échec).
- **LOT 2 (Analyse et mastering)** : True Peak 4× remplacé (Catmull-Rom cubique qui sous-estimait à `-7.07 dBTP` → FIR polyphase Blackman-Harris **64 taps / 16 taps par phase, `fc=0.48`**, fenêtre symétrique non clampée → `-6.00 dBTP` à `fs/4` phase 45°), LRA EBU Tech 3342 corrigé avec gating relatif `-20 LU` et interpolation linéaire P10/P95, ajout de `lufsMomentaryMax` (400 ms) et `stereoBalanceDb` dans `AnalysisResult` + `AnalyzeScreen`, ajout des 10 `MasteringQuickReference` adaptatives et modifiables dans `MasterScreen` (liées à `uiState.latestAnalysis`, textes FR/EN/AR). 7 tests `UaoLot2AnalysisMasteringTest` + verrou des 8 styles protégés verts (`78` suites / `409` tests / `0` échec).
- **LOT 1 + Branding** : Suppression complète du bao sur demande utilisateur (remplacé par pentagramme orange néon + **« uao »** sur icône adaptative/legacy PNG et splash screen, libellé thème `ORANGE_BAO` → « UAO Orange »). Golden hashes LOT 0 enregistrés pour les 8 styles protégés et `MfthReferenceChain`. `AudioCleaner` fiabilisé (bypass bit-perfect, auto-DC, TPDF strictement sur réduction 16-bit en fin de chaîne, `cleanWavWithOptions`, suppression `unusedLegacy`, ordre de chaîne documenté), profils `Clean Light/Balanced/Deep/Custom` localisés EN/FR/AR. Vérifié : `77` suites, `402` tests, `0` échec.

---

## 8. État de compilation et Release

- **Debug** : `app/build/outputs/apk/debug/app-debug.apk` — `49 Mo` — `[TESTED]` (compilation + tests unitaires JVM).
- **Release APK / AAB** : `[BLOCKED]` localement (keystore release et secrets absents ; `isMinifyEnabled = false`). Pipeline CI prêt dans `.github/workflows/uao-release.yml` et `.github/workflows/android-apk.yml`.
- **Tests sur appareil réel (Samsung Galaxy A05s)** : `[BLOCKED]` (aucun émulateur/ADB disponible ici).

---

## 9. Mission 3 — Réparation du Cleaning & Prominence spectrale

### LOT 1 : Diagnostic du Cleaning `[TESTED]` (`UaoMission3Lot1CleaningDiagnosticTest.kt`, 12/12 exécutés)

| # | Symptôme (mesure synthétique avant fix) | Cause racine | Fichier / Ligne | Correctif |
|---|---|---|---|---|
| 1 | `pinkOnly` : faux positif **46 Hz (+12.91 dB)** ; `pink+3kHz (+12 dB)` : 3 kHz ignoré (**+0.08 dB**) | Biais Hann `-6.02 dB`, enveloppe moyenne non robuste (`±22` bins), comparaison density vs énergie octave, pente bruit rose au bord bas | `AudioRestorationEngine.kt:631–929` | **Corrigé LOT 2** (`SpectralProminenceEngine.kt`) |
| 2 | `harmonicMelody` détruite de **-4.33 dB** (`maxEx=15.89 dB`) | Aucune protection harmonique ni persistance fréquentielle | `AudioRestorationEngine.kt:736–780` | **Corrigé LOT 2** (`rmsDelta=0.000 dB`) |
| 3 | Résonance stéréo hors phase (+15 dB, 3 kHz) totalement ignorée (**0.00 dB**) | Pass 1 en downmix mono `(L+R)/2` | `AudioRestorationEngine.kt:667–669` | **Corrigé LOT 2** (`max(|L|, |R|)`, `-8.06/-8.07 dB`) |
| 4 | Résonance 120 Hz : erreur **+20 Hz** (`peakHz=140`) | `STFT_SIZE=1024` (`binHz=46.875 Hz` @ 48 kHz), pas d'interpolation parabolique | `AudioRestorationEngine.kt:178,649` | **Corrigé LOT 2** (`N=2048`, interpolation parabolique → **119 Hz, -1 Hz**) |
| 5 | `uncalMag=-12.05 dBFS` pour sinus `-6.02 dBFS`, queue **`-9.92 dBFS`** et troncature **`48000 → 47488`** (-512 éch.) | Omission du gain cohérent Hann (`0.5`), flush de queue non fenêtré `inBuffer * 0.5`, oubli de `olaOut` quand `hopFill > 0` | `FftProcessor.kt:84–101`, `AudioRestorationEngine.kt:691,907` | **Corrigé LOT 2** (sqrt-Hann WOLA 75% exacte, `-140.00 dBFS`, `96000/96000`) |
| 6 | `AudioCleaner` : DC soustrait *après* De-Clip (`dcRemoved=0.1474`, `deClipped=5021`) | Ordre de chaîne inversé + moyenne DC biaisée par les silences | `AudioCleaner.kt` | **Corrigé LOT 3** (bloqueur DC 6 Hz avant De-Clip, `dcRemoved=0.1500`, `meanOut=-0.00003`) |
| 7 | Un seul clic au début bloque `trimEdges` (**3600** au lieu de **22800** éch.) | Détection de silence sur crête échantillon unique du fichier brut | `AudioCleaner.kt` | **Corrigé LOT 3** (fenêtre RMS 10 ms sur signal nettoyé → `trimmedStart=22800`) |
| 8 | `AudioCleaner` De-Hum laisse 150 Hz intact (**-0.05 dB**) | Seulement 1re et 2e harmoniques (`50/100` ou `60/120 Hz`) | `AudioCleaner.kt` | **Corrigé LOT 3** (5 harmoniques `Q=14.0` → `-41.34/-79.97/-87.05 dB`, 440 Hz `-0.03 dB`) |
| 9 | `trueDeClipWav` : 1 seul clip atténue toute la piste de **-5.17 dB** (`headroomScale=0.551`) ; THD figé sur 2048 éch. ; dôme sinusoïdal synthétique (`1.0606×`) > 96 éch. | `headroomScale` forcé, fenêtre `diagBefore` non centrée, arche `sin(PI*t)*0.06` | `AudioRestorationEngine.kt` | **Corrigé LOT 3** (`mildScale=1.0000`, `heavyScale=0.5643`, THD `24.89%→17.51%`, `longDomeDiff=0.00000`) |
| 10 | `deClickAndDeCrackleWav` ignore les clics de 3 échantillons (`0.950` intact) | Détecteur mono-échantillon + fenêtre transitoire incluant le plateau du clic | `AudioRestorationEngine.kt` | **Corrigé LOT 3** (clics `1..8` éch. + Hermite + RMS post-`matchedEnd` → `err3=0.0000`, `err6=0.0000`, `burstDelta=-0.00 dB`) |
| 11 | `deHumAndDeHissWav` diaphonie stéréo (`L_stereo=-0.35 dB` vs `L_mono=-3.70 dB`) ; `vocalRestoreWav` compte **60** plosives sur 1 rafale | Scalaire `hfEnv`/`subEnv`/`sibEnv` partagé dans la boucle canal ; compteur `f % 64 == 0` | `AudioRestorationEngine.kt` | **Corrigé LOT 3** (enveloppe stéréo liée une fois par trame + hystérésis → `plosivesTamed=1`, `maxLRDiff=0.000000`) |
| 12 | `applySpectralRepairRegions` tronque **512 éch.** (`8192 → 7680`) | Flush `olaOut` manquant quand `hopFill == 0` + `centerMs` décalé d'un hop | `AudioRestorationEngine.kt` | **Corrigé LOT 3** (`8192→8192`, `48000→48000`, `d2k=-24.08 dB`, `d440=0.00 dB`) |

### LOT 2 : Prominence spectrale `[TESTED]` (`SpectralProminenceEngine.kt`)

- Implémentation : WOLA `sqrt-Hann` périodique, recouvrement **75%**, `N=2048` (≤48 kHz) / `4096` (>48 kHz), dBFS calibré (`2/sum(w)`), enveloppe locale **médiane** en fraction d'octave avec bande de garde, gating silence & flux spectral transitoire, liaison stéréo `max(|L|,|R|)`, protection harmonique/accords équilibrés, attaque/relâche séparées, lissage fréquentiel en dB, dry/wet aligné à 0 échantillon, liste `SpectralResonance` (fréquence sub-bin, largeur, prominence dB, persistance ms, confiance, override/solo).
- Résultats vérifiés (`UaoMission3Lot2SpectralProminenceTest`, `UaoV17SpectralProminenceTest`, `UaoProtectedStylesRegressionTest` — **`BUILD SUCCESSFUL`**) :
  - `pink+3kHz (+12 dB)` : `peakHz=3000 Hz`, `toneDelta=-7.07 dB`, `restDelta=0.000 dB`, `frames=96000/96000`
  - `pinkOnly` : `resonances=0`, `maxEx=0.00 dB`, `diffRms=-140.00 dBFS`
  - `harmonicMelody` : `resonances=[]`, `rmsDelta=0.000 dB`
  - `strength=0` / `dryWet=0` : `diffRms=-140.00 dBFS`
  - `outOfPhase 3kHz` : `peakHz=3000 Hz`, `L=-8.06 dB`, `R=-8.07 dB`
  - `lowFreq 120Hz` : `peakHz=119 Hz` (`err=-1 Hz`)
  - `stereoLink` : `L=-10.46 dB`, `R=-9.84 dB`
  - 8 styles protégés + `MfthReferenceChain` : empreintes SHA-256 LOT 0 **identiques**.

### LOT 3 : Réparation du reste du Cleaning `[TESTED]` (`AudioCleaner.kt`, `AudioRestorationEngine.kt`)

- Suite exécutée : `UaoMission3Lot3CleaningFixesTest`, `UaoLot1CleaningTest`, `UaoMission3Lot2SpectralProminenceTest`, `UaoV17SpectralProminenceTest`, `UaoV11RestorationAndStudioTest`, `UaoProtectedStylesRegressionTest` (**35/35 réussis, `BUILD SUCCESSFUL`**).
- Correctifs appliqués :
  - `AudioCleaner.kt` : garde anti-écrasement in-place, mesure DC sur échantillons actifs + bloqueur DC 6 Hz (0.0 exact sur silence numérique), ordre de chaîne de référence (`Pre-DC → True De-Clip → De-Click 1..8 → De-Hum 5 harmoniques → Spectral Prominence → Trim RMS 10 ms → HPF + Gate stéréo lié 40 ms hold / 3 dB hystérésis → Clamp & Dither TPDF 16-bit`).
  - `AudioRestorationEngine.kt` : `trueDeClipWav` (headroom adaptatif déclenché uniquement si crête reconstruite `> 0.999` → ramenée à `0.88`, fenêtre THD centrée sur `firstClipFrame`, suppression dôme sinusoïdal synthétique), `deClickAndDeCrackleWav` (clics 1..8 éch. par Hermite, RMS transitoire évalué après `matchedEnd` en stéréo lié), `deHumAndDeHissWav` (enveloppe HF stéréo liée mise à jour une fois par trame), `vocalRestoreWav` (3 passes par trame stéréo liée + drapeaux d'hystérésis `inPlosiveEvent`/`inBreathEvent`), `applySpectralRepairRegions` (suppression lambda mort `processHop`, alignement `centerMs`, flush OLA exact sans troncature).
- Mesures vérifiées (`UaoMission3Lot3CleaningFixesTest`) :
  - `LOT3_T1 chain` : `dcRemoved=0.1500`, `meanOut=-0.00003`, `trimmedStart=22800`, `clicks=1`, `d50=-41.34 dB`, `d150=-79.97 dB`, `d250=-87.05 dB`, `d440=-0.03 dB`.
  - `LOT3_T2 deClip` : `mildScale=1.0000`, `cleanDelta=0.0000 dB`, `heavyScale=0.5643`, `heavyThd=24.89%→17.51%`, `longDomeDiff=0.00000`.
  - `LOT3_T3 deClick` : `clicksRepaired=2`, `err3=0.0000`, `err6=0.0000`, `burstDelta=-0.00 dB`.
  - `LOT3_T4 deHiss` : `eqCut=(-2.44, -2.38) dB`, `asymCut=(-0.20, -0.22) dB`.
  - `LOT3_T5 vocalRestore` : `plosivesTamed=1`, `maxLRDiff=0.000000`.
  - `LOT3_T6 specRepair` : `len=8192→8192 (d2k=-23.77 dB, d440=0.00 dB)`, `len=48000→48000 (d2k=-24.08 dB, d440=-0.00 dB)`.
  - 8 styles protégés + `MfthReferenceChain` : **identiques**.

### LOT 4 : Nouveaux outils & mise à niveau du reste de la restauration `[TESTED]` (`AudioRepairSuite.kt`, `AudioRestorationEngine.kt`)

- Suite exécutée : `UaoMission3Lot4RepairSuiteTest` (**6/6 réussis, `BUILD SUCCESSFUL`**) + `UaoV11RestorationAndStudioTest` + `UaoProtectedStylesRegressionTest`.
- Améliorations :
  - `spectralDeNoiseWav` : migré vers **WOLA `sqrt-Hann` 75%** (`N=2048/4096`), dBFS calibré, gain **stéréo lié** (`max(|L|,|R|)`), lissage asymétrique anti musical-noise, longueur exacte sans troncature ; suppression de l'ancien helper mort `estimateNoiseProfile`.
  - `loadSpectrogramTile` : axe fréquentiel **logarithmique** (`20 Hz..Nyquist`) + `max(|L|,|R|)` stéréo.
  - `detectArtifacts` : câblé directement sur **`SpectralProminenceEngine.analyzeWav`**.
  - Nouveau module `AudioRepairSuite.kt` : `repairDropoutsWav` (micro-coupures `≤5 ms`, fenêtre voisinage 8 éch. robuste au passage à zéro), `fixPhaseAndBassMonoWav` (inversion de polarité + Bass Mono-Maker + mesure `lowBandSideReductionDb`), `shapeTransientsWav` (double enveloppe stéréo liée), `computeDeltaAndLoudnessMatch` (`wet - dry` + gain iso-niveau A/B), `presetConfig` (5 présets), `buildRepairPlan` (assistant « Réparer cette piste » non destructif).
- Mesures vérifiées (`UaoMission3Lot4RepairSuiteTest`) :
  - `LOT4_T1 deNoise` : `frames=50000/50000`, `noise=-29.22 → -48.26 dB`, `tone=-12.03 → -12.37 dB`, `snrGain=19.23 dB`.
  - `LOT4_T2 specTile` : `bestRow=20 expectedLogRow~20 bestVal=0.914`.
  - `LOT4_T3 dropout` : `detected=1 repaired=80 gapRms=-11.69 dB`.
  - `LOT4_T4 phase` : `wideLowCorr=0.182 → 1.000`, `lowSideRed=-22.08 dB`, `invCorr=-1.000 → 1.000`.
  - `LOT4_T5 trans+delta` : `atkBefore=-12.13 dB → atkAfter=-6.19 dB`, `peakAtkGain=6.00 dB`, `matchGain=-4.35 dB`, `deltaRms=-28.16 dB`.
  - `LOT4_T6 artifacts+plan` : `METALLIC_RINGING@2969-3029Hz`, `planSteps=[dropout, prominence, phase_mono]`.

### LOT 5 : Interface interactive & Validation RTF `[TESTED]` (`SpectrogramRepairPanel.kt`, `CleanMasterEnhanceScreens.kt`, `MainActivity.kt`)

- Composants ajoutés (`SpectrogramRepairPanel.kt`, 48 dp min, `testTag` `snake_case`, icônes `AutoMirrored` RTL-safe) et câblés dans `CleanScreen` onglet **Spectre** :
  - `ZoomableSpectrogramCard` : spectrogramme logarithmique (`20 Hz..Nyquist`), zoom `1×`/`2×`/`4×`, navigation gauche/droite, superposition des défauts (`ArtifactFinding`) et résonances (`SpectralResonance`), appui direct pour déplacer la lecture (`viewModel::seekPlayback`).
  - `SpectralResonanceListCard` : liste issue de `SpectralProminenceEngine.analyzeWav` (Hz sub-bin, largeur, prominence dB, persistance ms, confiance %), écoute directe, activation/ignoré par résonance.
  - `RepairAssistantCard` : plan non destructif généré par `AudioRepairSuite.buildRepairPlan` (zéro application sans validation utilisateur).
  - `DeltaAndLoudnessAbCard` : comparaison **A · Dry / B · Match iso-niveau (`viewModel.playFile(..., gainDb)`) / Delta (`wet − dry`)**.
  - 5 présets de restauration (`Vinyle`, `Cassette`, `Voix`, `Live`, `Mix numérique`) ajoutés dans `CleanScreen` onglet Réglages et fiches de calcul mises à jour.
- Mesures exécutées (`UaoMission3Lot5ValidationTest`, `UaoMission3Lot2..4`, `UaoV16UiAndCleaningActionTest`, `UaoProtectedStylesRegressionTest` — **`BUILD SUCCESSFUL`**) :
  - Facteurs temps réel JVM (4 s @ 48 kHz stéréo) : `prom=0.199x`, `deNoise=0.088x`, `fullClean=0.218x`, `phaseBassMono=0.006x` (toutes longueurs exactes).
  - 8 styles protégés + `MfthReferenceChain` : **empreintes SHA-256 identiques**.
  - Note honnête : la mesure RTF et l'écoute critique sur **Samsung Galaxy A05s physique** restent `[BLOCKED]` (aucun émulateur/ADB local).

### Constats ouverts Mission 2 LOT A (contre-audit)
- `.git` absent localement (pas de branche/commit/PR).
- `ic_uao_pentagram_logo.jpg` et `mipmap-xxxhdpi/ic_launcher*.png` apparaissent uniformément sombres à l'inspection visuelle.
- `HelpWikiAboutScreen.kt` affiche `"22 thèmes"` (34 réels) et `"Room v4"` (v6 réelle) ; tutoriels encore codés en dur en Kotlin.
- `AiCenterDialog.kt:409,415,420` : 3 `onClick = {}` sans `enabled = false`.
- `docs/TEST_REPORT.md` section 4 mentionne encore `158/158/145` (parité réelle `strings.xml` : **211/211/211**).
- `CHANGELOG.md` contenait des affirmations de refonte UI mobile non présentes dans le code réel (seul le retrait des onglets A/B en haut de `MainActivity.kt` était appliqué).

---

## 10. Point de reprise

**Mission 3 (LOT 1 à LOT 5) : `[TESTED]` en local JVM / APK Debug.**  
Prochaine action suggérée : traiter les constats ouverts Mission 2 LOT A (`AiCenterDialog` boutons morts, `HelpWikiAboutScreen` 34 thèmes / Room v6, `docs/TEST_REPORT.md` 211/211/211, icônes sombres) puis test/écoute finale sur Samsung Galaxy A05s physique et ouverture de PR depuis le dépôt Git.




