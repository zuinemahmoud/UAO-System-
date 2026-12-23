# UAO SYSTEM — ÉTAT RÉEL & PROGRESSION FORENSIQUE (V6.1)

- **Branche de référence (`main`)** : non modifiée (`f0d1669` / base V6 `343482bc2e3bc8a8c123734e83010365eab609b5`)
- **Branche V7 de départ** : `uao-v7-evolution` (`c892ec6`)
- **Branche corrective V6.1** : `uao-v6.1-forensic-fixes`
- **Cible matérielle** : Samsung Galaxy A05s · Android 15 · Snapdragon 680 · 4 Go RAM
- **Environnement de vérification** : Conteneur cloud Linux hors-ligne (AGP 9.1.1 / Gradle 9.3.1 / JVM Robolectric SDK 36 — **aucun appareil physique ni émulateur ADB connecté**)

---

## Légende des statuts
- **`[IMPLÉMENTÉ]`** : code présent et connecté dans le module applicatif.
- **`[TESTÉ (JVM/Robolectric)]`** : vérifié par test unitaire/Robolectric exécuté dans ce dépôt (mocks HTTP `MockWebServer` pour les connecteurs réseau).
- **`[PARTIEL]`** : implémenté avec limites connues, dépendance matérielle Android non testable sur JVM, ou écriture/prise en charge partielle.
- **`[NON IMPLÉMENTÉ]`** : absent du dépôt ou dépendant d'un binaire/accès externe non embarqué.

---

## 1. Correctifs Forensiques V6.1 (P0 / P1 / P2)

### P0 — Sécurité des fichiers (`PathSecurity.kt`) — `[IMPLÉMENTÉ]` `[TESTÉ (JVM/Robolectric)]`
- Suppression définitive du `finalTarget.delete()` préalable au déplacement dans `atomicCommit`.
- Séparation explicite des opérations : `atomicCreateNew`, `atomicReplaceControlled`, `commitCheckpoint`, `atomicCommit` (délégué à `atomicReplaceControlled`).
- Rejet des liens symboliques (`Files.isSymbolicLink`, y compris liens cassés et répertoires parents), rejet de l'auto-commit (`temp == target`), vérification non-vide, hook de validation préalable.
- Voie rapide `ATOMIC_MOVE`, repli contrôlé par fichier voisin `.uao_staging.*` + `fd.sync()` + vérification SHA-256 + sauvegarde/restauration `.uao_bak.*` en cas d'échec.
- Tests dédiés : `UaoPathSecurityP0Test.kt`, `UaoCheckpointSecurityTest.kt`.

### P1 — Provenance honnête des métadonnées conteneur (`MediaDecoder.kt`, `WavCodec.kt`, `OggOpusEncoder.kt`) — `[IMPLÉMENTÉ]` `[TESTÉ (JVM/Robolectric)]`
- Ajout de `MetadataProvenance` (`CONTAINER_HEADER`, `MEASURED_STREAM`, `ANDROID_EXTRACTOR`, `ESTIMATED`, `UNKNOWN`) et de `extensionMismatch`.
- Suppression des valeurs inventées (`bitDepth = 16` sur MP3/AAC/Opus, `channels = 2` par défaut, `.coerceIn(1, 2)` silencieux).
- Affichage `"Non disponible"` dans les écrans (`AnalyzeScreen`, `LibraryScreen`, `StudioComponents`) et rapports (`UaoTxtReportBuilder`, `AudioAuditReportGenerator`, `DinReportGenerator`, `AudioQualityVerifier`) lorsque la donnée est absente.
- Détection par signature magique (magic bytes) et rejet explicite des en-têtes tronqués/incohérents (`UaoMediaDecoderProbeTest.kt`).

### P1 — Décodage FLAC borné & strict RFC 9639 (`FlacDecoder.kt`) — `[IMPLÉMENTÉ]` `[TESTÉ (JVM/Robolectric)]`
- **Correction de l'ancienne documentation V6** : le tampon de trame doublait auparavant sans limite (et non `< 64 Ko`).
- Désormais plafonné explicitement à **`MAX_FRAME_BUFFER_BYTES = 1024 * 1024` (1 MiB)** (`MAX_SUPPORTED_BLOCK_SIZE = 65536`, `MAX_METADATA_SKIP_BYTES = 64 MiB`).
- Validation stricte RFC 9639 : `STREAMINFO` unique, premier bloc, longueur exacte `34` octets, plages `sampleRate` (`8000..655350`), `channels` (`1..2`), `bps` (`4..32`), bits réservés, UTF-8, `partOrder` et longueur de partition résiduelle, garde anti-quotient unaire infini.
- Tests ajoutés dans `UaoFlacIntegrityTest.kt` (STREAMINFO invalide, fréquence hors plage, trame surdimensionnée > 1 MiB sans OOM, `partOrder` invalide).

### P1 — Multi-IA, Coffre-fort Keystore & Anti-double-facturation — `[IMPLÉMENTÉ]` `[TESTÉ (JVM/Robolectric)]`
- **Emplacements Keystore configurables** (non testés sur API live dans ce conteneur hors-ligne) : Gemini (Firebase AI Logic), OpenAI, DeepSeek, Anthropic, serveur local OpenAI-compatible, fournisseurs personnalisés, clé client AcoustID, secret maître Watermark.
- Routage `UaoAiService.streamAdviceRouted(...)` connecté depuis `UaoViewModel.askModuleAi` et `CreativeAiStudioScreen` vers `AIFallbackManager` lorsqu'un fournisseur par défaut non-Firebase est actif.
- Protection anti-double-facturation par cache d'idempotence borné (`idempotencyKey`, 64 entrées, TTL 5 min) + garde anti-cycle runtime et utilitaires `setFallbackProvider` / `detectFallbackCycle`.
- Sélecteur de fournisseur de repli (chip) exposé dans `AiStudioVaultDialog`.
- **Limite réelle** : tests exécutés via `MockWebServer` (aucun appel réel vers OpenAI/DeepSeek/Anthropic/Firebase dans ce conteneur).

### P1 — Watermark & Vérification post-conversion (`WatermarkEngine.kt`) — `[IMPLÉMENTÉ]` `[TESTÉ (JVM/Robolectric)]` `[PARTIEL]`
- Suite de robustesse étendue à 4 scénarios avec indicateur explicite `executed: Boolean` :
  1. `gain_attenuation_-3dB` (`[TESTÉ (JVM/Robolectric)]`)
  2. `flac_reencode_roundtrip` (`[TESTÉ (JVM/Robolectric)]`)
  3. `ogg_opus_roundtrip` via codec Kotlin pur (`[TESTÉ (JVM/Robolectric)]`)
  4. `mp3_reencode_192kbps` : encodage `Jump3rMp3Encoder` réel, mais décodage via Android `MediaCodec` **`[PARTIEL]`** — marqué `executed = false` avec diagnostic explicite sur JVM lorsque `MediaCodec` n'est pas disponible (jamais simulé).
- Binaire externe `audiowmark` : **`[NON IMPLÉMENTÉ]`** (non embarqué ; détection dynamique `isAudiowmarkBinaryAvailable()` retourne `false` si absent).

### P1 — Métadonnées multi-conteneurs, AcoustID & MusicBrainz — `[IMPLÉMENTÉ]` `[TESTÉ (JVM/Robolectric)]` `[PARTIEL]`
- **WAV (`AudioMetadataEngine`)** : lecture/écriture `LIST/INFO` + lecture et **préservation du chunk RIFF `bext` (Broadcast Wave Format)** sur copie.
- **FLAC / MP3 / OGG-Opus** : lecture/écriture complète avec préservation des tags inconnus et pochettes (FLAC `PICTURE`, MP3 `APIC`), historique persistant `MetadataHistoryEntry` (`recordModificationHistory` / `loadModificationHistory`).
- **M4A/AAC** : lecture directe des atomes ISO-BMFF `moov/udta/meta/ilst` implémentée et testée ; l'écriture reste **`[PARTIEL]`** (copie bit-identique du conteneur + sidecar JSON vérifié).
- **AcoustID (`AcoustIDClient`)** : gestion explicite HTTP 429, `JSONException`, encodage URL des paramètres, masquage de clé et blocage par consentement. **`[PARTIEL]`** : dépend du binaire externe `fpcalc` (Chromaprint) non embarqué pour générer une empreinte Chromaprint live.
- **MusicBrainz (`MusicBrainzClient`)** : ajout de `searchArtists`, `searchWorks`, `searchLabels`, gestion HTTP 429/503 et `JSONException`, limitation >= 1 req/s, User-Agent conforme, consentement requis. Testé via `MockWebServer` (pas d'appel réseau live).

---

## 2. Fonctionnalités NON testées sur matériel physique Android 15
Les composants suivants compilent et/ou sont couverts par tests JVM/statiques, mais **n'ont pas été testés sur un appareil Samsung Galaxy A05s / Android 15 réel** :
- Capture microphone & `UaoSystemCaptureService` (AudioPlaybackCapture / permissions runtime).
- Lecture audio en arrière-plan (`UaoPlaybackService` / Media3).
- Sélecteur de fichiers système Android SAF (`ActivityResultContracts`).
- Décodage/encodage matériel `MediaCodec` / `MediaMuxer` (AAC `.m4a`, décodage MP3 matériel).
- Comportement réel d'Android Keystore matériel (AES-256-GCM TEE/StrongBox) et thermiques Snapdragon 680.
- Inférence `basicpitch.tflite` sur LiteRT réel (vérification d'actif SHA-256 OK, conversion synthétique testée JVM).

## 3. Fonctionnalités `[NON IMPLÉMENTÉ]`
- Poussée distante GitHub et exécution d'un runner GitHub Actions live (aucun remote Git configuré dans ce workspace hors-ligne ; le workflow statique `.github/workflows/android-apk.yml` est présent).
- Binaires natifs externes `fpcalc` (Chromaprint) et `audiowmark`.
- Réécriture directe des atomes ISO-BMFF `ilst` dans un fichier `.m4a` existant (copie + sidecar JSON uniquement).
- Appels cloud IA / AcoustID / MusicBrainz en direct avec des clés de production.
