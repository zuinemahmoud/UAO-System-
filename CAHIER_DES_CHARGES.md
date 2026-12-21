# CAHIER DES CHARGES — UAO System (Android)

## 1. Vision & Principes
Application Android professionnelle de traitement audio numérique, modulaire, locale et hors ligne, compatible avec les appareils modestes grâce au traitement en flux (buffers 1024–4096 frames).

- **Confidentialité & IA opt-in** : tout le DSP audio, l'analyse, le fingerprint et le watermark restent 100 % locaux. La permission `INTERNET` est déclarée uniquement pour l'assistant Gemini IA optionnel (Firebase AI Logic + App Check) déclenché manuellement par l'utilisateur : seules les métriques techniques et métadonnées texte sont transmises, jamais les fichiers audio.
- **Intégrité des fichiers** : originaux conservés intacts dans `UAO-DATA/MUSIC/`, résultats écrits de manière atomique via `UAO-DATA/TEMP/` vers `UAO-DATA/OUTPUT/`, vérification SHA-256 en streaming, protection contre la traversée de répertoires et les liens symboliques.

## 2. État plateforme, version & audit GitHub
- **Version Android** : `1.0` (`versionCode = 1`, `app/build.gradle.kts`).
- **État du dépôt / commit** : cet espace de travail AI Studio contient le **projet Android natif autonome (Kotlin/Compose)** sans dossier `.git` local. Il n'est pas poussé sur GitHub `zuinemahmoud/UAO-System` branche `main` (commit `ac76f96`), qui référence actuellement le dépôt Python/Termux (`uao/app.py` et `uao/analyzer.py` sont absents d'ici).
- `https://github.com/zuinemahmoud/UAO-System` et `https://github.com/zuinemahmoud/MFTH` n'étaient pas accessibles publiquement lors de cette session.
- Aucun commit ni push n'a été effectué sur GitHub.
- Le moteur du **Module 3 (Master V9 Pro)** est donc une implémentation *clean-room* Android fidèle aux principes d'architecture UAO V9 et prête à être alignée dès que le propriétaire fournira les fichiers `mfth-v9.py` / `MFTH_AUDIO_ENGINE.py`.

## 3. Architecture Technique
- **UI** : Jetpack Compose, Material 3 (thèmes Dark Studio & Daylight Studio), typographies locales (`Space Grotesk`, `Inter`, `JetBrains Mono`), layouts adaptatifs (`NavigationBar` compact / `NavigationRail` tablette).
- **État & Persistance** : MVVM (`UaoViewModel` + `StateFlow`), Room (`audio_tracks`, `operation_reports`, `presets`), DataStore (`darkTheme`, `lowRamMode`, cibles LUFS/ceiling).
- **Moteur audio** :
  - Pure-Kotlin streaming DSP (double précision sur filtres biquad & K-weighting ITU-R BS.1770-4).
  - Android `MediaExtractor` / `MediaCodec` / `MediaMuxer` pour décodage des formats compressés (MP3/M4A/FLAC/OGG) et encodage réel AAC `.m4a`.
  - Aucune dépendance bloquante envers Python, FFmpeg, `fpcalc` ou `audiowmark`.

## 4. État des 12 Modules
| # | Module | État réel | Détails techniques |
|---|--------|-----------|--------------------|
| 01 | Analyze | Implémenté + IA | Format, codec, SR, bit depth, canaux, bitrate, durée, Sample Peak, True Peak 4× (Catmull-Rom), RMS, LUFS intégré BS.1770-4, short-term max, LRA, crest factor, DC offset, corrélation stéréo, clipping, silences, spectre FFT-1024 10 bandes, SHA-256, diagnostic IA opt-in |
| 02 | Cleaning | Implémenté + IA | Suppression DC, HPF, De-Hum 50/60 Hz (+ 2e harmonique), De-Clip doux, réparation de clics/impulsions, noise gate doux, trim silences optionnel, confirmation préalable, vérification post-rendu |
| 03 | Master V9 Pro | Implémenté (clean-room) + IA JSON | Chaîne 10 étages : DC → HPF → EQ 4 bandes + Match EQ référence → De-Esser dynamique → Multibande 3 bandes → Glue → M/S Mono-Maker & Side Air & largeur → Saturation bande → gain staging LUFS 2 passes → Soft Clipper + limiteur True Peak 4× lookahead + cibles plateformes + auto-setup IA JSON |
| 04 | Enhance | Implémenté + IA | Profils (Balanced, Voice, Acoustic, Urban, Electronic), Warmth, Presence, Clarity, exciter harmonique, transient punch, largeur stéréo, leveling RMS bridé ±6 dB, soft ceiling |
| 05 | Compare A/B/C | Implémenté + IA | Option piste C, similarité spectrale %, superposition FFT 3 courbes, écoute **loudness-matched A/B/C**, lecteur avec boucle et vitesse (0.75×/1.0×/1.25×) |
| 06 | Metadata | Implémenté + IA | Édition complète, aperçu pochette Photo Picker sans permission, modèle de nommage auto, écriture atomique RIFF `LIST`/`INFO` sur copie WAV, sidecar JSON pour formats compressés |
| 07 | Fingerprint | Implémenté (local) + IA | Constellation spectrale FFT-1024 déterministe + détection doublons SHA-256 + export JSON. Binaire externe `fpcalc` signalé absent/optionnel |
| 08 | Watermark | Implémenté (local) + IA | Tatouage BPSK 16.2 kHz spread-spectrum I/Q (profils Discret/Standard/Robuste). Binaire externe `audiowmark` signalé absent/optionnel |
| 09 | Export / Convert | Implémenté (WAV + AAC) + IA | WAV 16/24-bit (mono/stéréo, rééchantillonnage linéaire, dither TPDF) & AAC `.m4a` via `MediaCodec`/`MediaMuxer`, vérification post-export. FLAC/MP3 marqués optionnels (non embarqués) |
| 10 | Batch & Pipeline | Implémenté + IA | Pipeline complet automatisé (Clean → Enhance → Master → Watermark → Export) + file séquentielle multi-pistes, erreurs isolées, annulation propre |
| 11 | Presets | Implémenté + IA | Profils intégrés + personnalisés Room (incluant paramètres V9 Pro et Cleaning), import/export JSON via SAF |
| 12 | Reports / History | Implémenté + IA | Historique Room persistant, visionneuse JSON, synthèse IA opt-in, partage sécurisé `FileProvider` |

## 5. Organisation des données Android
`context.filesDir/UAO-DATA/` :
- `MUSIC/` : fichiers importés ou signaux de test synthétiques.
- `OUTPUT/` : résultats traités (noms uniques, jamais d'écrasement).
- `REFERENCES/` : emplacement réservé aux références.
- `REPORTS/` : rapports JSON locaux.
- `TEMP/` : tampons temporaires (nettoyables depuis Réglages).

## 6. Sécurité & Tests
- **Confidentialité des dossiers & sauvegardes** : droits POSIX propriétaire uniquement (`0700` sur les dossiers `UAO-DATA/*`, dont `REPORTS/`, et `0600` sur chaque rapport JSON écrit) ; exclusions explicites dans `backup_rules.xml` et `data_extraction_rules.xml` (`cloud-backup` exclut tout `UAO-DATA/*` ; `device-transfer` exclut `REPORTS/` et `TEMP/`).
- **Intégrité SHA-256** : `UaoRepository.analyzeTrack` vérifie l'empreinte SHA-256 avant analyse (vs empreinte stockée à l'import) et après analyse (vs empreinte pré-analyse), et consigne `integrityVerified: true` dans le rapport JSON.
- **Suite de tests automatisés** (`./gradlew :app:testDebugUnitTest`) — **15 tests** (`1` `ExampleUnitTest`, `10` `UaoDspUnitTest`, `4` `ExampleRobolectricTest`) couvrant :
  - Génération WAV synthétique reproductible.
  - Précision de l'analyseur DSP (Sample Peak, True Peak, RMS, LUFS, clipping, silences, DC offset) et conservation SHA-256 avant/après analyse.
  - Prévention traversée de répertoires, noms sûrs, écriture atomique non destructive, droits POSIX `0700`/`0600` sur `REPORTS/` et les rapports JSON.
  - Chaîne Cleaning (DC, clics, De-Hum, De-Clip), Mastering UAO-V9 Pro (multibande, de-esser, saturation, match EQ, soft clip, ceiling True Peak) et Enhance (exciter, transient punch, similarité spectrale).
  - Déterminisme du Fingerprint local.
  - Round-trip Watermark embed → detect (positif sur bonne clé, négatif sur mauvaise clé).
  - Écriture/relecture métadonnées RIFF `LIST`/`INFO`.
  - Génération des rapports JSON.

## 7. Compilation APK & Limitations connues
- **Script de compilation reproductible** : `scripts/build_apk.sh` exécute les tests (désactivables via `--skip-tests`), compile l'APK debug signé avec `debugConfig`, écrit `dist/UAO.apk` + `dist/UAO.apk.sha256`, et copie vers `~/storage/shared/Documents/UAO.apk` sous Termux (`--copy-to-documents`).
- **Documentation Termux** : voir `BUILD_ANDROID_TERMUX.md` (prérequis SDK/JDK, mode `--low-ram`, limites `aapt2` ARM64 et installation depuis `Documents`).
- **Permissions audio** : accès sans permission de stockage large via Android SAF (`OpenMultipleDocuments` / `CreateDocument`) et Photo Picker (`PickVisualMedia`).

Limitations restantes :
1. Audit exact ligne par ligne de `mfth-v9.py` et `MFTH_AUDIO_ENGINE.py` (en attente d'accès au dépôt privé MFTH).
2. Intégration éventuelle du moteur Python `uao/*.py` (non présent dans cet espace AI Studio ; non embarqué sans accès aux sources).
3. Encodeurs/outils natifs optionnels non embarqués dans l'APK : FFmpeg/FFprobe Android NDK (`libFLAC`/`LAME`), Chromaprint/`fpcalc`, `audiowmark` (le conteneur de build dispose uniquement de `/usr/bin/ffmpeg` et `/usr/bin/ffprobe` pour l'hôte Linux, non embarqués dans l'APK).
4. Réécriture binaire directe des tags ID3v2/MP4 (actuellement export sidecar JSON pour MP3/M4A/FLAC).
5. Validation sur matériel Android physique modeste (ni émulateur ni ADB dans cet environnement cloud).
6. Push GitHub `zuinemahmoud/UAO-System` (`main`) non exécutable depuis l'agent (utiliser le panneau GitHub d'AI Studio).
