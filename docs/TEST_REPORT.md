# Rapport de Tests — UAO System Android

## Baseline LOT 0 (État avant toute modification de code)

### 1. Compilation Kotlin + Suite de tests unitaires JVM
- **Commande** : `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain`
- **Résultat** : `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) :
  - **Suites** : `75`
  - **Tests exécutés** : `393`
  - **Échecs** : `0`
  - **Erreurs** : `0`
  - **Ignorés** : `0`
- **Avertissements relevés** : `createComposeRule` déprécié dans `UaoV16UiAndCleaningActionTest.kt:53` et `UaoV17SpectralProminenceTest.kt:70`.

## LOT 1 (Cleaning + Verrou Zones Protégées + Logo « uao »)
- **Commande** : `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain`
- **Résultat** : `BUILD SUCCESSFUL`
- **Synthèse XML** : **`77` suites, `402` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelles suites :
  - `UaoProtectedStylesRegressionTest` (1/1 OK) : verrou SHA-256 exact sur les 8 styles protégés + `MfthReferenceChain`.
  - `UaoLot1CleaningTest` (8/8 OK) : bypass bit-perfect, invariance par blocs 256 vs 65536, auto-mesure DC, défauts injectés (DC/clics/clipping/hum 50 Hz/bruit), transparence `Clean Light`, dithering TPDF strict sur réduction 16-bit, profils distincts, annulation sans fichiers temporaires orphelins.

## LOT 2 (Analyse et Mastering — Normes BS.1770-4 / EBU R128 / Tech 3342 / FIR 4× True Peak)
- **Commande** : `./gradlew :app:testDebugUnitTest --console=plain` (après `:app:compileDebugKotlin :app:testDebugUnitTest`)
- **Résultat** : `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`78` suites, `409` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot2AnalysisMasteringTest` (7/7 OK) :
  - BS.1770-4 : sinus 1 kHz stéréo en phase `-23 dBFS` crête → `-23.0 LUFS ±0.1`, balance `0.0 dB`, corrélation `1.0`.
  - True Peak 4× FIR polyphase 64 taps (`fc=0.48`) : sinus `fs/4` phase 45° à `-6 dBFS` → Sample Peak `≈ -9.01 dBFS`, True Peak `≈ -6.00 dBTP` (±0.15).
  - EBU Tech 3342 LRA : gating relatif `-20 LU` sur signal 12 s (`-14` / `-24` / `-42 dBFS`) → queue `-42` exclue, LRA ∈ `[8.0, 12.5] LU`.
  - Momentary max (400 ms) vs Short-term max (3 s) sur burst 600 ms : `lufsMomentaryMax > lufsShortTermMax + 4 dB`.
  - Balance stéréo G/D : `-6.0 dB` (gauche +6 dB) et `+6.0 dB` (droite +6 dB).
  - 10 `MasteringQuickReference` distinctes, adaptatives aux mesures source, `CUSTOM_REFERENCE` préserve les réglages utilisateur.
  - Pondération K à 30 Hz (atténuation RLB vérifiée).
- Verrou `UaoProtectedStylesRegressionTest` : **1/1 OK** (empreintes SHA-256 LOT 0 des 8 styles + `MfthReferenceChain` strictement inchangées).

## LOT 3 (Modes destructif / non destructif, rollback et corbeille restaurable)
- **Commande** : `./gradlew :app:testDebugUnitTest --console=plain`
- **Résultat** : `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`79` suites, `416` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot3WriteModeTest` (7/7 OK) :
  - Mode par défaut strictement `NON_DESTRUCTIVE`.
  - Avertissement explicite sur les formats avec perte (`mp3`, `aac`, `m4a`, `ogg`, `opus`) et absent pour `wav`/`flac`.
  - Pannes simulées (`WRITE_ERROR`, `DISK_FULL`, `PERMISSION_DENIED`, `PROMOTE_FAILED`) : abandon propre, original bit-à-bit identique (SHA-256), journalisation complète.
  - Candidat corrompu rejeté avant toute création de backup ou modification de l'original.
  - Remplacement valide avec `keepBackup = true` (backup SHA-256 original conservé, hook préservation métadonnées exécuté, journal `REPLACED_BACKUP_KEPT`).
  - Remplacement valide avec `keepBackup = false` (backup temporaire nettoyé après validation post-swap).
  - Suppression douce dans `TRASH/` et restauration bit-à-bit identique.

## LOT 4 (Batch Processing, Room v6, FGS `mediaProcessing` & formats natifs)
- **Commandes** :
  - `./gradlew :app:compileDebugKotlin --console=plain` → `BUILD SUCCESSFUL`
  - `./gradlew :app:testDebugUnitTest --console=plain` → `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`80` suites, `420` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- **Schéma Room exporté** : `app/schemas/com.example.data.db.UaoDatabase/6.json` (`27 292` octets, `version: 6`, table `batch_queue_items`).
- Nouvelle suite `UaoLot4BatchAndRoomTest` (4/4 OK) :
  - Filtrage `ExportFormat.supportedNatively` : 6 formats natifs conservés (`WAV_16`, `WAV_24`, `FLAC`, `AAC_M4A`, `MP3`, `OPUS`), `OGG_VORBIS` exclu.
  - `BatchQueueDao` : insertion ordonnée, lecture fidèle, réinitialisation d'un item `FAILED` en `PENDING` sans altérer un item `COMPLETED`, puis `clearAll()`.
  - Migration explicite `MIGRATION_5_6` : préserve les lignes `audio_tracks` existantes et crée `batch_queue_items`.
  - Présence du schéma `6.json` exporté par KSP et alignement `AndroidManifest.xml` sur `FOREGROUND_SERVICE_MEDIA_PROCESSING` (sans `FOREGROUND_SERVICE_DATA_SYNC`).
- Anciens tests de migration Room (`UaoAndroid15AndRoomAuditTest`, `UaoPhase2LibraryTest`, `UaoPhase3ProfilesTest`) mis à jour pour inclure `MIGRATION_5_6`.
- Verrou `UaoProtectedStylesRegressionTest` : **vert** (empreintes SHA-256 des 8 styles + `MfthReferenceChain` intactes).

## LOT 5 (Bibliothèque, actions rapides, menu flottant & parité i18n EN/FR/AR)
- **Commandes** :
  - `./gradlew :app:compileDebugKotlin --console=plain` → `BUILD SUCCESSFUL`
  - `./gradlew :app:testDebugUnitTest --console=plain` → `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`81` suites, `424` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot5LibraryActionsTest` (4/4 OK) :
  - Parité exacte EN / FR / AR (**202 / 202 / 202** clés, incluant les 13 clés arabes précédemment manquantes `qs_tile_*`, `shortcut_*`, `widget_*`) et correspondance stricte des placeholders (`%1$d`, `%1$s`, `%1$.1f`).
  - Intégrité `QuickActionsCenter` : 29 actions (IDs uniques) et 6 chaînes de workflow mappées uniquement vers des `ModuleType` réels.
  - Persistance de la personnalisation par espace (`LIBRARY` / `STUDIO` : ordre et visibilité).
  - Snapshots `UaoQuickTileStateHelper` et `UaoStudioWidgetStateHelper` (états inactif et lecture active).

## LOT 6 (Pop-up, rapports et Output — provenance & vérité des mesures)
- **Commandes** :
  - `./gradlew :app:compileDebugKotlin --console=plain` → `BUILD SUCCESSFUL`
  - `./gradlew :app:testDebugUnitTest --console=plain` → `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`82` suites, `426` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot6ReportsOutputTest` (2/2 OK, Robolectric) :
  - `UaoJsonReportBuilder` : `engine_version = "13.1.0-android-offline"`, `original_preserved` dynamique (`true`/`false`), `lufs_momentary_max`, `stereo_balance_db`, `data_status` (`MEASURED`/`UNCONFIRMED`), `measurement_source` (`Direct PCM` vs `MediaCodec decoded`), `measured_at_utc`.
  - `UaoTxtReportBuilder` : `Data Status`, `Meas. Basis`, `Momentary Max`, `Stereo Balance`.
- Parité `strings.xml` maintenue à **206 / 206 / 206** clés (EN/FR/AR).

## LOT 7 (IA, coffre Keystore & compatibilité matérielle Galaxy A05s)
- **Commandes** :
  - `./gradlew :app:compileDebugKotlin --console=plain` → `BUILD SUCCESSFUL`
  - `./gradlew :app:testDebugUnitTest --console=plain` → `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`83` suites, `429` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot7AiAndSecurityTest` (3/3 OK, Robolectric) :
  - Zéro dépendance `com.google.firebase` ou `com.google.ai.client.generativeai` dans les fichiers Gradle.
  - `SecureKeyVault` AES-256-GCM : chiffrement non en clair dans SharedPreferences, lecture, rotation, masquage, suppression et redaction `Bearer`/`sk-`.
  - `HardwareAdaptationEngine` : profils sûrs 2 Go (`1024 Mo` max, `chunkFrames = 512`, `parallelWorkers = 1`, GPU off) et 4 Go Galaxy A05s (`2048 Mo` max, `chunkFrames = 1024`, `parallelWorkers = 2`, `unloadIdleModels = true`).
- `UaoV14SimpleModeLibraryAiTest` : méthode renommée en `freeQuotaSitesDirectoryContainsExtensiveNoGeminiEntries` (`P3-2`).
- Note : compilation native `libllama*.so` (`:llama-android`) **`[BLOCKED]`** sans NDK/CMake dans cet environnement.

## LOT 8 (Performance, stabilité & isolation du stockage TEMP)
- **Commandes** :
  - `./gradlew :app:testDebugUnitTest --tests '*UaoLot8PerformanceStabilityTest*' --no-daemon --console=plain` → `BUILD SUCCESSFUL`
  - `./gradlew :app:testDebugUnitTest --no-daemon --console=plain` → `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`86` suites, `438` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Suite `UaoLot8PerformanceStabilityTest` (4/4 OK, Robolectric) :
  - `dspPerformanceProfiles_boundChunkSizeAndWorkersByDeviceRamAndPressure` : profils FAST (512 frames, 1 worker), BALANCED (Galaxy A05s 1024 frames), QUALITY (borné 2048/4096), CUSTOM.
  - `storageManager_purgeStaleTempFiles_preservesFreshTempMusicAndOutput` : isolation du stockage via `UaoStorageManager(context, isolatedRoot)` et vérification de la suppression effective dans `clearTemp()`.
  - `audioCleaner_producesBitIdenticalOutputAcrossFastBalancedQualityChunkSizes` : invariance bit-à-bit du traitement par blocs.
  - `lot8Strings_existInEnFrAndAr` : présence des libellés dans les 3 langues.

## LOT 9 (Thèmes, logo, splash Android 12+)
- **Commande** : `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain` → `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`85` suites, `436` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot9ThemesAndSplashTest` (3/3 OK, Robolectric) :
  - Validation des 34 thèmes de `UaoThemeId` (contraste WCAG ≥ 4.5:1).
  - Vérification de l'identité du logo pentagramme orange « uao » (zéro bao).
  - Présence de la configuration `Theme.App.Starting` via `androidx.core:core-splashscreen` dans `themes.xml` et `AndroidManifest.xml`.

## LOT 10 (Wiki et 10 tutoriels interactifs FR/EN/AR)
- **Commande** : `./gradlew :app:testDebugUnitTest --console=plain`
- **Résultat** : `BUILD SUCCESSFUL`
- **Synthèse XML** (`app/build/test-results/testDebugUnitTest/TEST-*.xml`) : **`85` suites, `436` tests exécutés, `0` échec, `0` erreur, `0` ignoré**
- Nouvelle suite `UaoLot10WikiTutorialsTest` (2/2 OK, Robolectric) :
  - Vérification de l'existence des **10 tutoriels débutants** couvrant SAF, Library, Cleaning, Mastering -14 LUFS, A/B/C, Batch Room v6, Write modes, Watermarking, AI recommendations et Export/Share.
  - Parité multilingue validée pour chaque tutoriel (`titleEn`, `titleFr`, `titleAr`, `bodyEn`, `bodyFr`, `bodyAr` non vides).
  - Correspondance exacte des modules associés avec `ModuleType.entries`.
  - Intégration dans l'onglet multi-onglets de `HelpWikiAboutScreen.kt` (Wiki, Tutoriels, À propos).

### 2. Assemblage APK Debug
- **Commande** : `./gradlew :app:assembleDebug --console=plain`
- **Résultat** : `BUILD SUCCESSFUL`
- **Artefact** : `app/build/outputs/apk/debug/app-debug.apk` (**49 Mo**)
- **Bibliothèques `.so` détectées** : `libLiteRt.so`, `liblitert_jni.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so` (absent : `libllama*.so`).

### 3. Tests non exécutables dans cet environnement
- Tests instrumentés / émulateur Android / ADB / tests physiques Samsung Galaxy A05s : **`[BLOCKED]`** (aucun émulateur ni ADB accessible).
- Signature et vérification APK/AAB Release : **`[BLOCKED]`** (keystore release et secrets absents).
- Vérification Git / PR : **`[BLOCKED]`** (aucun dépôt `.git` présent).

### 4. Contrôles statiques LOT 0
- `fallbackToDestructiveMigration` dans `app/src/main/` : **aucune occurrence**.
- Dépendances Firebase / Gemini : **0** dans Gradle et le code de production.
- Parité `strings.xml` : EN = `158`, FR = `158`, AR = `145` (`13` clés AR manquantes : `qs_tile_*`, `shortcut_*`, `widget_*`).
- Textes français codés en dur dans `ui/` : présents dans au moins `30` fichiers.
