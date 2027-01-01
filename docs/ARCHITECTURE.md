# Architecture — UAO System Android (MFTH Studio)

## 1. Vue d'ensemble
- **Module principal** : `:app` (`com.aistudio.uaosystem.kqzmbx`, Kotlin `2.4.21`, Jetpack Compose M3, AGP `9.1.1`, `minSdk = 24`, `targetSdk = 37`, `compileSdk = 37`).
- **Module natif optionnel** : `:llama-android` (`third_party/llama.android/lib`) — `abiFilters = ["arm64-v8a"]`, compilation ignorée si NDK/CMake absents.
- **Couches** (`app/src/main/java/com/example/`) :
  - `core/` : moteurs DSP (`core/dsp`), modèles (`core/models`), stockage (`core/storage`), batch (`core/batch`), autopilot/services (`core/autopilot`), intelligence locale (`core/intelligence`), IA & coffre chiffré (`core/ai`), streaming (`core/streaming`), cover (`core/cover`), sécurité (`core/security`), runtime (`core/runtime`), audio/codecs (`core/audio`).
  - `data/` : persistance Room (`data/db/UaoDatabase.kt`), préférences (`data/prefs/SettingsStore.kt`).
  - `ui/` : écrans (`ui/screens`), composants (`ui/components`), dialogues (`ui/dialogs`), thèmes (`ui/theme`).

## 2. Persistance & stockage
- **Room (`UaoDatabase`, v6, `exportSchema = true` → `app/schemas/com.example.data.db.UaoDatabase/6.json`)** :
  - 10 entités : `AudioTrackEntity`, `OperationReportEntity`, `PresetEntity`, `PlaylistEntity`, `PlaylistTrackCrossRef`, `WatchedFolderEntity`, `ArtistProfileEntity`, `FingerprintHistoryEntity`, `V7AuditReportEntity`, `BatchQueueItemEntity`.
  - Migrations explicites : `MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`, `MIGRATION_5_6`. Aucun `fallbackToDestructiveMigration`.
  - **File Batch persistée (LOT 4)** : hydratée et synchronisée en temps réel dans Room (`batch_queue_items`) en complément du checkpoint JSON.
- **Stockage fichiers (`UaoStorageManager`, sandbox privé + SAF)** :
  - `filesDir/UAO-DATA/{MUSIC, OUTPUT, REFERENCES, REPORTS, PROJECTS, MODELS, TEMP, BACKUPS, TRASH}`.
  - Écritures atomiques via `TEMP/` et `PathSecurity.atomicCreateNew` / `uniqueNonOverwritingFile` (non destructif par défaut) + `SafeWriteModeEngine` (mode destructif opt-in avec rollback & journal).
  - `SafExportManager` : export SAF zéro permission (`OpenDocumentTree`), sans `MANAGE_EXTERNAL_STORAGE`.
  - `data_extraction_rules.xml` & `backup_rules.xml` excluent `uao_secure_vault_enc.xml`, `uao_secure_vault_meta.xml` et les médias lourds `UAO-DATA/*`.
- **Sécurité des secrets (`SecureKeyVault`)** : chiffrement AES-256-GCM via AndroidKeyStore + masquage regex des secrets dans les logs.

## 3. Exécution en arrière-plan & CI
- `UaoBackgroundWork.kt` / `AndroidManifest.xml` : `SystemForegroundService` migré vers `mediaProcessing` (`FOREGROUND_SERVICE_MEDIA_PROCESSING`, API 35+ Android 15+).
- Permissions manifest notables : `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `SYSTEM_ALERT_WINDOW` (à auditer en opt-in strict au LOT 11).
- Pipelines CI (`.github/workflows/`) : `android-apk.yml`, `uao-release.yml`, `uao-native-build.yml`, scripts `scripts/build_apk.sh` et `scripts/build_native_binaries.sh`.

## 4. Bibliothèques embarquées & binaires natifs
- Room `2.7.0`, WorkManager `2.10.1`, OkHttp `4.10.0`, Coil `2.7.0`, LiteRT `2.4.2`, Concentus `1.0.2` (Opus), Jump3r `1.0.5` (MP3), encodeur FLAC Kotlin RFC 9639.
- `.so` présents dans `app-debug.apk` (`49 Mo`) : `libLiteRt.so`, `liblitert_jni.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so`. **Aucun `libllama*.so` embarqué** dans ce build.
- **Zéro dépendance Firebase / Gemini.**
