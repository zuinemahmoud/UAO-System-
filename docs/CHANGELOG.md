# Changelog — UAO System Android (MFTH Studio)

## [Unreleased] — Refonte complète de l'interface mobile UAO
### Modifié / Ajouté
- **Navigation globale simplifiée (`MainActivity.kt`)** : suppression complète de la barre d'onglets supérieure « A · Écoute & Biblio » / « B · Studio », conservation exclusive de la barre supérieure d'outils et de la barre de navigation inférieure à 7 onglets.
- **Bibliothèque (`LibraryScreen.kt`)** : séparation claire entre le bloc « Modes d'affichage » (contrôle segmenté compact pour Liste, Grille, Albums, Artistes, Dossiers et niveau de détail) et le bloc « Outils & Gestion » (grille structurée sans troncature : Folders, Lists, Scan QA, Profiles, Ouvrir lecteur, Reprendre). Actions rapides aérées à contraste renforcé et filtres source/format bien séparés.
- **Mini-lecteur audio extensible & Panneau supérieur coulissant** : intégration d'un oscillateur audio temps réel avec alerte crête/clipping, et panneau supérieur rétractable affichant les jauges système CPU/BUF/RAM par défaut avec déploiement en deux clics (métriques LUFS, True Peak dBTP, comparaison A/B, Cleaning, Master V9).
- **Module d'exportation multi-formats / multi-résolutions** : support complet des formats MP3, AAC/M4A, OGG, Opus, WAV, FLAC, AIFF, ALAC avec sélecteur granulaire de résolution (du compressé léger 96 kbps au studio haute définition 32-bit float / 192 kHz), estimation de taille en temps réel, dithering TPDF et normalisation.

## [Unreleased] — LOT 10 (Wiki & 10 Tutoriels Interactifs)
### Modifié / Ajouté
- **Wiki & Tutoriels (`HelpWikiAboutScreen.kt`, `UaoLot10WikiTutorialsTest.kt`)** : intégration de **10 tutoriels débutants** multilingues (FR / EN / AR) couvrant l'importation SAF, la bibliothèque, le nettoyage, le mastering -14 LUFS, la comparaison A/B/C, les files de lots Room v6, les modes d'écriture non destructif/destructif, le watermarking Keystore, les recommandations IA locales et l'export/partage, avec navigation multi-onglets (Wiki, Tutoriels, À propos).
- **Tests** : `UaoLot10WikiTutorialsTest` (2/2 OK) → **`85` suites / `436` tests / `0` échec**.

## [Unreleased] — LOT 9 (Thèmes, Logo & Android 12+ SplashScreen)
### Modifié / Ajouté
- **Thèmes & Identité (`Theme.kt`, `colors.xml`, `themes.xml`)** : validation des 34 thèmes de `UaoThemeId` (WCAG ≥ 4.5:1), confirmation de l'identité du logo pentagramme orange « uao » (sans bao), intégration de la bibliothèque `androidx.core:core-splashscreen` et configuration native de `Theme.App.Starting` dans `AndroidManifest.xml`.
- **Tests** : `UaoLot9ThemesAndSplashTest` (3/3 OK) → **`85` suites / `436` tests / `0` échec**.

## [Unreleased] — LOT 8 (Performance & Stabilité)
### Modifié / Ajouté
- **Profils DSP bornés RAM (`HardwareAdaptationEngine.kt`, `SettingsStore.kt`)** : ajout de `DspPerformanceProfile` (`FAST`, `BALANCED`, `QUALITY`, `CUSTOM`) avec `resolveChunkFrames` et `resolveEffectiveConfig` adaptés à la RAM et à la pression `lowMemory` (cible Samsung Galaxy A05s 4 Go : `1024 frames` en `BALANCED`).
- **Câblage moteur & cycle de vie (`UaoRepository.kt`, `UaoViewModel.kt`, `UaoStorageManager.kt`)** : transmission effective de `chunkFramesOverride` vers `analyzeTrack`, `runCleaning` (`AudioCleaner.cleanWavWithOptions`), `runMastering`, `runEnhance` et `runPipeline` ; purge automatique des fichiers `TEMP/` périmés au démarrage (`purgeStaleTempFiles`) et nettoyage des jobs/`TEMP/` dans `onCleared()` ; fiabilisation de `clearTemp()` (comptabilisation conditionnelle au succès réel de suppression `file.delete()`) et support de `dataRoot` personnalisable pour isolation des tests.
- **Interface (`OptionsScreen.kt`, `MainActivity.kt`, `strings.xml`)** : sélecteur `FAST` / `BALANCED` / `QUALITY` / `CUSTOM` (48 dp) avec affichage du dimensionnement effectif en EN/FR/AR (parité **211/211/211**).
- **Tests** : `UaoLot8PerformanceStabilityTest` (4/4 OK avec isolation `tempFolder`) et verrou `UaoProtectedStylesRegressionTest` vert → **`86` suites / `438` tests / `0` échec**.

## [Unreleased] — LOT 7 (IA, Sécurité Keystore & Compatibilité RAM)
### Modifié / Ajouté
- **Adaptation matérielle (`HardwareAdaptationEngine.kt`)** : plafonds modèles durcis anti-OOM pour appareils 2–8 Go (`ECO_2GB` : `1024 Mo`, `BALANCED_4GB` / Galaxy A05s : `2048 Mo`, `PERFORMANCE_8GB` : `6000 Mo`, `AUTO` : `50% RAM`).
- **Audit IA & Sécurité** : confirmation **0 dépendance Firebase / Gemini**, vérification `SecureKeyVault` AES-256-GCM et renommage du test `P3-2` (`freeQuotaSitesDirectoryContainsExtensiveNoGeminiEntries`). Note transparente : `libllama*.so` non compilé sans NDK/CMake.
- **Tests** : `UaoLot7AiAndSecurityTest` (3/3 OK) → **`83` suites / `429` tests / `0` échec**.

## [Unreleased] — LOT 6 (Pop-up, Rapports & Output — Provenance des mesures)
### Modifié / Ajouté
- **Rapports JSON/TXT (`UaoJsonReportBuilder.kt`, `UaoTxtReportBuilder.kt`, `UaoRepository.kt`)** : mise à jour de `engine_version` vers `13.1.0-android-offline`, `original_preserved` reflétant réellement le mode d'écriture (`write_mode`), ajout de `lufs_momentary_max`, `stereo_balance_db`, `data_status` (`MEASURED`/`UNCONFIRMED`), `measurement_source` (PCM direct vs MediaCodec) et `measured_at_utc`.
- **Output (`OutputScreen.kt`) & i18n** : ajout de bandeaux de provenance explicites (Mesuré + date / Résumé en cache / À confirmer / note MediaCodec lossy) avec 4 nouvelles chaînes EN/FR/AR (`206/206/206`).
- **Tests** : `UaoLot6ReportsOutputTest` (2/2 OK) → **`82` suites / `426` tests / `0` échec**.

## [Unreleased] — LOT 5 (Bibliothèque, Actions rapides, Menu flottant & i18n)
### Modifié / Ajouté
- **Localisation AR complète (`res/values{,-fr,-ar}/strings.xml`)** : ajout des 13 clés arabes manquantes (`qs_tile_*`, `shortcut_*`, `widget_*`) et de 6 clés Bibliothèque → parité stricte **202/202/202**.
- **Bibliothèque (`LibraryScreen.kt`, `MainActivity.kt`)** : ajout du bouton **Tout** (`selectAllTracks`) dans la barre multi-sélection (2 rangées compactes compatibles écrans étroits, cibles 48 dp) et localisation de l'en-tête actions rapides et du champ de recherche.
- **Audit action→code→test** : vérification des 29 actions et 6 chaînes de `QuickActionsCenter`, des raccourcis d'export natifs de `FloatingSmartMenu`, et confirmation d'absence de boutons morts.
- **Tests** : `UaoLot5LibraryActionsTest` (4/4 OK) → **`81` suites / `424` tests / `0` échec**.

## [Unreleased] — LOT 4 (Batch Processing, Room v6 & Android 15+)
### Modifié / Ajouté
- **Room v6 (`UaoDatabase.kt`, `app/build.gradle.kts`)** : ajout de `BatchQueueItemEntity` / `BatchQueueDao`, migration explicite `MIGRATION_5_6` (zéro `fallbackToDestructiveMigration`), `exportSchema = true` et export KSP `app/schemas/com.example.data.db.UaoDatabase/6.json`.
- **Foreground Service (`AndroidManifest.xml`, `UaoBackgroundWork.kt`)** : remplacement de `FOREGROUND_SERVICE_DATA_SYNC` par `FOREGROUND_SERVICE_MEDIA_PROCESSING` (API 35+ Android 15+).
- **Batch & Export (`UaoRepository.kt`, `UaoViewModel.kt`, `ExportBatchPresetsReportsSettingsScreens.kt`, `MainActivity.kt`)** : hydratation et persistance Room de la file d'attente Batch, sélection multiple (tout, album, artiste, dossier, playlist), actions **Pause / Reprendre** et **Relancer les échecs** (48 dp), filtrage de `ExportFormat.OGG_VORBIS` non bundlé et 5 nouvelles clés `strings.xml` FR/EN/AR.
- **Tests** : `UaoLot4BatchAndRoomTest` (4/4 OK) et mise à jour des 3 anciens tests de migration Room → **`80` suites / `420` tests / `0` échec**.

## [Unreleased] — LOT 3 (Modes destructif & non destructif)
### Modifié / Ajouté
- **Moteur sécurisé (`SafeWriteModeEngine.kt`)** : mode `NON_DESTRUCTIVE` par défaut et mode `DESTRUCTIVE_REPLACE` opt-in avec validation préalable (taille, signature conteneur, lisibilité, SHA-256), sauvegarde vérifiée dans `UAO-DATA/BACKUPS/`, remplacement atomique, rollback automatique sur toute panne, journal d'audit `destructive_replace_journal.log` et avertissement de dégradation sur les formats avec perte (MP3/AAC/M4A/OGG/Opus).
- **UI & Corbeille restaurable** : composant `WriteModeSelectorCard.kt` (confirmation explicite + option de conservation backup, EN/FR/AR) intégré à `CleanScreen`, `MasterScreen` et `BatchScreen` ; suppression déplacée vers `UAO-DATA/TRASH/` avec action Snackbar « Restaurer ».
- **Tests** : `UaoLot3WriteModeTest` (7/7 OK) — suite complète à **79 suites / 416 tests / 0 échec**.

## [Unreleased] — LOT 2 (Analyse & Mastering)
### Modifié / Ajouté
- **Analyse DSP (`AudioAnalyzer.kt`)** : True Peak 4× remplacé par un FIR polyphase Blackman-Harris **64 taps (16 taps/phase, `fc=0.48`)** à fenêtre symétrique ; LRA EBU Tech 3342 corrigé (gate relatif `-20 LU`, percentiles linéaires P10/P95) ; exposition de `lufsMomentaryMax` (400 ms) et `stereoBalanceDb` (L/R dB) dans `AnalysisResult` et `AnalyzeScreen` (FR/EN/AR).
- **Références rapides (`UaoModels.kt`, `MasterScreen`)** : 10 `MasteringQuickReference` adaptatives et modifiables (`Streaming Balanced`, `Dynamic Master`, `High Energy`, `Deep House`, `Electronic`, `Lounge`, `Chillout`, `UK Garage`, `Club Master`, `Custom Reference`), reliées à `uiState.latestAnalysis` sans altérer les 8 styles protégés.
- **Tests** : `UaoLot2AnalysisMasteringTest` (7/7 OK) — suite complète à **78 suites / 409 tests / 0 échec**.

## [Unreleased] — LOT 1 (Cleaning) & Branding « uao »
### Modifié / Ajouté
- **Logo & Splash** : bao retiré intégralement ; nouveau pentagramme orange néon intégrant **« uao »** (`ic_uao_pentagram_logo.jpg`, icône adaptative `#0A1517`, PNG carrés et ronds `mdpi`–`xxxhdpi`, `PentagramEmblem` splash screen, libellé thème « UAO Orange »).
- **Zones protégées** : verrou SHA-256 de non-régression `UaoProtectedStylesRegressionTest` sur les 8 styles + `MfthReferenceChain`.
- **Cleaning (`AudioCleaner.kt`)** : bypass bit-perfect quand toutes étapes désactivées, auto-mesure du DC offset si `preMeasuredDc == 0.0`, dithering TPDF strictement en fin de chaîne lors d'une réduction vers 16-bit, `cleanWavWithOptions(outputBitDepth, chunkFrames)`, suppression de `unusedLegacy`, ordre de chaîne documenté.
- **Profils & i18n** : ajout de `CleanProfile` (`Clean Light`, `Clean Balanced`, `Clean Deep`, `Clean Custom`) dans `UaoModels.kt`, `UaoAiService.kt`, `CleanMasterEnhanceScreens.kt` et `strings.xml` (EN/FR/AR).
- **Tests** : `UaoLot1CleaningTest` (8 tests) — suite complète à **77 suites / 402 tests / 0 échec**.

## [Unreleased] — LOT 0 (Audit de référence)
### Documentation & Audit
- Création de `docs/UAO_EVOLUTION_WORKBOOK.md` (source de vérité unique).
- Création/structuration des documents canoniques : `CAHIER_DES_CHARGES.md`, `ARCHITECTURE.md`, `AUDIO_PROCESSING.md`, `TEST_REPORT.md`, `CHANGELOG.md`, `RELEASE_NOTES.md`.
- Audit complet du projet (`75` suites / `393` tests verts, APK Debug `49 Mo`, `26` modules inventoriés, registre `P0–P3`).
- Aucune modification de code source ni des zones protégées (`UaoV9MasteringEngine`, `MfthReferenceChain`, 8 styles).

## [13.1.0] (Build 14) — Travaux antérieurs validés dans le dépôt
- Nettoyeur de prominence spectrale STFT (`AudioRestorationEngine.cleanSpectralProminenceWav`) intégré au workflow, à l'intelligence et aux tests.
- Ajout de 6 thèmes (`ORANGE_BAO`, `CYBER_SYNTH`, `ROYAL_AMETHYST`, `VINTAGE_TUBE`, `MATCHA_ZEN`, `SAKURA_BLOSSOM`) → `34` thèmes au total.
- Enrichissement de `AudioIntelligenceEngine` et `AdaptiveProcessingPlanner` (sub-rumble, boxiness médiums, air rolloff).
- Mise à jour de l'icône d'application (pentagramme orange + bao) et du splash screen.
- Pipelines GitHub Actions de build et release (`android-apk.yml`, `uao-release.yml`, `uao-native-build.yml`).
