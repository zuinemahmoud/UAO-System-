# AUDIO_ARBITRAGE_V44.md — Arbitrage Technique Audio V4.4

Ce document formalise les décisions d'architecture issues de l'**Addendum Technique — Arbitrage Audio V4.4** pour **UAO System** (cible de référence : **Samsung Galaxy A05s — Snapdragon 680 — Android 15 — 4 Go RAM**).

Principe directeur (**Règle J**) : choisir la solution la plus légère, stable et juridiquement claire qui couvre les besoins réels. Aucune bibliothèque lourde n'est ajoutée tant que le gain n'est pas prouvé par mesure sur appareil réel.

---

## A. Pipeline audio interne (implémenté en V4.4)
- **Streaming par blocs** (`WavCodec.streamFrames`, buffers préalloués 1024–4096 frames, RAM constante).
- **Traitement interne haute précision** (`Double` 64-bit / `Float32` selon le moteur DSP ; zéro conversion intermédiaire superflue).
- **Quantification finale unique & TPDF strict** :
  - `WavCodec.StreamingWavWriter` applique le dithering **TPDF uniquement en sortie PCM 16 bits**.
  - `AudioConverter.convertWav` n'active le dithering TPDF que lors d'une **réduction réelle de profondeur vers 16 bits** (`outBits == 16 && inBits > 16 && params.dither`).
  - Aucun dithering répété entre étapes intermédiaires ni sur la sortie 24 bits.
  - Export AAC (`MediaCodec`) : WAV temporaire **24 bits non-dithered** (ou 16 bits si source 16 bits) afin d'éviter toute double quantification avant encodage lossy.
- **Chemin bit-perfect** : lorsque `format` est WAV et que fréquence, canaux et profondeur sont identiques à la source sans transformation, `WavCodec.copyWavBitPerfect` copie les données PCM octet par octet sans rééchantillonnage ni dithering.
- **Conservation de la fréquence source** : `ExportParams.preserveSourceSampleRate = true` par défaut (aucun upsampling silencieux 44,1 kHz → 48/96/192 kHz).

---

## B. Convertisseur universel — Matrice de comparaison

| Technologie | Version / Source | Licence | ABI | Taille APK estimée | Codecs / Rôle | Redistribution / Brevets | Statut V4.4 |
|-------------|------------------|---------|-----|-------------------|---------------|--------------------------|-------------|
| **Android `MediaCodec` / `MediaMuxer`** | SDK Android (API 24+) | Apache-2.0 (OS) | Toutes | **0 Mo** | Décodage MP3/AAC/FLAC/OGG/Opus/WAV ; encodage **AAC-LC (.m4a)** | Intégré à l'OS | **ACTIF (défaut)** |
| **Pure-Kotlin `WavCodec`** | Interne UAO | Propriétaire MFTH / Projet | Toutes | **0 Mo** | Lecture WAV 8/16/24/32 PCM & Float32 ; écriture 16/24 PCM + `LIST/INFO` | Aucune dépendance | **ACTIF (défaut)** |
| **FFmpeg / FFmpegKit Full** | Multi-forks post-archivage | LGPL v2.1+ ou **GPL v2/v3** selon flags | arm64-v8a / armeabi-v7a | **+15 à +60 Mo** par ABI | Presque tous formats | Attention GPL/brevet (`libx264`, `libfdk-aac`, etc.) & maintenance des forks | **NON INTÉGRÉ** (trop lourd, maintenance/licence à auditer) |
| **libFLAC** | Xiph.Org | **BSD-3-Clause** | arm64-v8a / armeabi-v7a | **~0,3 à 0,8 Mo** | Encodage/décodage FLAC sans perte | Clair, très permissif | **CANDIDAT N°1** si export FLAC natif requis |
| **libopus** | Xiph.Org | **BSD-3-Clause** | arm64-v8a / armeabi-v7a | **~0,5 à 1,0 Mo** | Encodage/décodage Opus (voix & musique) | Libre de redevances | **CANDIDAT** (voix/streaming) |
| **libvorbis** | Xiph.Org | **BSD-3-Clause** | arm64-v8a / armeabi-v7a | **~0,4 à 0,8 Mo** | Encodage/décodage OGG Vorbis | Clair, permissif | **OPTIONNEL** (priorité moindre qu'Opus) |
| **LAME (MP3)** | SourceForge | **LGPL v2+** (dynamique) | arm64-v8a / armeabi-v7a | **~0,4 à 0,9 Mo** | Encodage MP3 CBR/VBR | Exige liaison dynamique LGPL ; brevets MP3 expirés dans la plupart des pays | **OPTIONNEL** (uniquement si besoin explicite MP3 export) |
| **FDK AAC** | Fraunhofer | Licence spécifique non-libre / incompatible GPL | arm64-v8a | **~1,0 Mo** | AAC-LC/HE-AAC | **Risques licence & brevets** pour redistribution Play Store | **EXCLU** (utiliser `MediaCodec` OS) |

*Note : les tailles APK ci-dessus sont des ordres de grandeur usuels avant compilation NDK ; aucune de ces bibliothèques natives tierces n'est intégrée aujourd'hui dans l'APK.*

---

## C. Niveaux de qualité réels (`ExportQualityLevel`)

| Niveau | AAC (.m4a) via `MediaCodec` | WAV PCM | FLAC / MP3 / OGG / Opus |
|--------|-----------------------------|---------|--------------------------|
| **Normal** | **128 kbps** | 16-bit PCM (fréquence source conservée) | Optionnel (non embarqué) |
| **Élevé** | **192 kbps** | 16-bit PCM (fréquence source conservée) | Optionnel (non embarqué) |
| **Très élevé** | **256 kbps** | 24-bit PCM (fréquence source conservée) | Optionnel (non embarqué) |
| **Maximum** | **320 kbps** | 24-bit PCM (fréquence source conservée) | Optionnel (non embarqué) |

- Un format lossless (WAV / futur FLAC) **ne promet jamais** une qualité audio supérieure uniquement parce que la compression change.
- Aucun upsampling automatique (ex. 44,1 kHz → 96/192 kHz) n'est appliqué sans choix explicite de l'utilisateur.

---

## D. Mesures & contrôle qualité (`libebur128` vs Kotlin BS.1770-4)

- **Actuellement actif** : `AudioAnalyzer.analyzeWav` (Kotlin pur, ITU-R BS.1770-4 LUFS intégré, short-term max, LRA, Sample Peak, True Peak 4× oversampled, RMS, clipping par canal, corrélation stéréo/phase, DC offset, spectre FFT-1024).
- **Vérification post-export réelle (`AudioQualityVerifier.verifyExportPostDecode`)** :
  - Mesure le fichier **après** encodage (et après **redécodage** pour AAC `.m4a` via `MediaDecoder.decodeToTempWav`) afin de détecter les dépassements inter-échantillons (dBTP > -0,1) et le clipping réel introduit par le codec lossy.
  - Rapport généré : format, codec, fréquence, profondeur de bits, bitrate, durée, LUFS, True Peak, Sample Peak, RMS, clipping, corrélation stéréo, taille fichier, SHA-256 sortie & intégrité source.
- **Arbitrage `libebur128`** (licence **MIT**, ~0,05 Mo NDK) : maintenu en **veille/candidat futur** si le profilage Galaxy A05s démontre un goulot CPU dans `AudioAnalyzer` ; inutile tant que l'analyse Kotlin reste fluide et vérifiée.

---

## E. Resampling (`libsoxr` vs Hann-sinc Kotlin)

- **Offline (implémenté V4.4)** :
  - Si `inSr == outSr` : **zéro resampling** (chemin exact / bit-perfect WAV).
  - Si `inSr != outSr` : noyau **Hann-sinc passe-bande anti-aliasing** en streaming dans `AudioConverter.convertWav` (et `AudioEditorEngine.mixTracksWav`).
  - L'interpolation linéaire a été **retirée** du chemin d'export offline.
- **Temps réel (`LiveAudioPlayer`)** : aucun resampling dynamique nécessaire lorsque le `AudioTrack` est ouvert à la fréquence du fichier (`header.sampleRate`).
- **Arbitrage `libsoxr`** (licence **LGPL v2.1+**, ~0,2–0,4 Mo par ABI) : pertinent uniquement si des benchmarks sur fichiers longs (ex. 10+ min 96 → 44,1 kHz sur Snapdragon 680) montrent un gain CPU/spectral significatif face au noyau Hann-sinc Kotlin et sous respect strict LGPL (liaison dynamique).

---

## F. Optimisation DSP & Oboe / AAudio
- **Décision** : **NE PAS** réécrire les moteurs Kotlin en C++ NDK à l'aveugle.
- **Étape 1 (préalable obligatoire sur appareil réel)** : profilage CPU/mémoire, allocations GC, underruns (`AudioTrack.underrunCount` déjà exposé dans `LiveAudioPlayer`), latence et test prolongé sur **Galaxy A05s**.
- **Étape 2 (si prouvé nécessaire)** : portage ciblé uniquement des boucles chaudes mesurées ; `Oboe`/`AAudio` (Apache-2.0) uniquement si les underruns `AudioTrack` persistent malgré buffers optimisés.
- **Règle temps réel respectée dès V4.3** : `LiveDspChain.processInterleaved` est zéro allocation (télémétrie double-buffer préallouée, biquads RBJ mis en cache, aucune opération disque/réseau/mutex dans la boucle audio).

---

## G. Nettoyage & restauration (`RNNoise` vs DSP classique)
- **Priorité actuelle** : algorithmes classiques non neuronaux (`AudioCleaner` : DC removal, Butterworth HPF, De-Hum notch 50/60 Hz, soft De-Clip, click repair, soft noise gate, silence trim).
- **Arbitrage `RNNoise`** (licence **BSD-3-Clause**, modèle poids très léger ~100–200 Ko) : candidat optionnel téléchargeable à la demande (géré par `ModelOrchestrator`, jamais chargé simultanément avec un autre moteur IA). **Non intégré** dans cette passe.

---

## H. Mémoire & performances — Samsung Galaxy A05s (Snapdragon 680, 4 Go RAM)
- Streaming par blocs (`1024`–`4096` frames) et tampon de copie constant.
- Un seul moteur IA/lourd actif (`ModelOrchestrator` mutex).
- File d'attente séquentielle pour Batch (`BatchExecutionManager` avec checkpoint JSON atomique).
- Chaîne stéréo préservée (le `monoFoldDown` de la console LIVE est strictement optionnel pour contrôle de phase).
- Annulation propre (`AtomicBoolean` / `isCancelled`) et sauvegarde atomique (`AtomicFile`) avec `.corrupt.bak` dédupliqué.
- **Non implémenté à ce jour** : surveillance thermique Android (`PowerManager.ThermalStatusListener` — API 29+) et tests prolongés sur appareil physique.

---

## I. Validation & transparence tests
- **Tests automatisés JVM / Robolectric** : exécutés via `./gradlew :app:testDebugUnitTest` (couvrant bit-perfect WAV, TPDF strict 16-bit, conservation fréquence source, Hann-sinc anti-aliasing, métadonnées `LIST/INFO`, vérification post-export clipping/True Peak, annulation propre, 4 niveaux de qualité).
- **Non exécutés dans cet environnement** :
  - Tests physiques **Samsung Galaxy A05s (Snapdragon 680, Android 15, 4 Go RAM)**.
  - Tests `MediaCodec` AAC réels sur matériel Android (non simulables fidèlement en Robolectric JVM).
  - Benchmarks CPU/mémoire/thermiques prolongés.
