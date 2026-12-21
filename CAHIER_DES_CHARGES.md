# CAHIER DES CHARGES — UAO System (Android)

## 1. Vision & Principes
Application Android professionnelle de traitement audio numérique, modulaire, locale et hors ligne, compatible avec les appareils modestes grâce au traitement en flux (buffers 1024–4096 frames).

- **Confidentialité absolue** : aucune permission `INTERNET`, aucune télémétrie, aucun envoi automatique de fichiers audio ou d'empreintes acoustiques.
- **Intégrité des fichiers** : originaux conservés intacts dans `UAO-DATA/MUSIC/`, résultats écrits de manière atomique via `UAO-DATA/TEMP/` vers `UAO-DATA/OUTPUT/`, vérification SHA-256 en streaming, protection contre la traversée de répertoires et les liens symboliques.

## 2. Audit des dépôts GitHub
- `https://github.com/zuinemahmoud/UAO-System` et `https://github.com/zuinemahmoud/MFTH` n'étaient pas accessibles publiquement lors de cette session.
- Aucun commit ni push n'a été effectué sur GitHub.
- Le moteur du **Module 3 (Master V9)** est donc une implémentation *clean-room* Android fidèle aux principes d'architecture UAO V9 et prête à être alignée dès que le propriétaire fournira les fichiers `mfth-v9.py` / `MFTH_AUDIO_ENGINE.py`.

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
| 01 | Analyze | Implémenté | Format, codec, SR, bit depth, canaux, bitrate, durée, Sample Peak, True Peak 4× (Catmull-Rom), RMS, LUFS intégré BS.1770-4, short-term max, LRA, crest factor, DC offset, corrélation stéréo, clipping, silences, spectre FFT-1024 10 bandes, SHA-256 |
| 02 | Cleaning | Implémenté | Suppression DC, HPF, réparation de clics/impulsions, noise gate doux, trim silences optionnel, confirmation préalable, vérification post-rendu |
| 03 | Master V9 | Implémenté (clean-room) | DC → HPF → EQ 4 bandes → compresseur bus soft-knee lié stéréo → largeur M/S → gain staging LUFS 2 passes → limiteur True Peak 4× lookahead + ré-analyse réelle |
| 04 | Enhance | Implémenté | Warmth (210 Hz), Presence (3.4 kHz), Clarity (8.5 kHz), largeur stéréo, leveling RMS bridé ±6 dB, soft ceiling |
| 05 | Compare A/B | Implémenté | Table de deltas B−A, superposition spectrale FFT 10 bandes, lecteur A/B synchronisé préservant la position |
| 06 | Metadata | Implémenté | Édition complète, Photo Picker sans permission, écriture atomique RIFF `LIST`/`INFO` sur copie WAV, sidecar JSON vérifié pour formats compressés |
| 07 | Fingerprint | Implémenté (local) | Constellation spectrale FFT-1024 déterministe + export JSON. Binaire externe `fpcalc` signalé absent/optionnel |
| 08 | Watermark | Implémenté (local) | Tatouage echo spread-spectrum PCM WAV (embed & détection par corrélation). Binaire externe `audiowmark` signalé absent/optionnel |
| 09 | Export / Convert | Implémenté (WAV + AAC) | WAV 16/24-bit (mono/stéréo, rééchantillonnage linéaire, dither TPDF) & AAC `.m4a` via `MediaCodec`/`MediaMuxer`, vérification post-export. FLAC/MP3 marqués optionnels (non embarqués) |
| 10 | Batch Queue | Implémenté | File séquentielle, erreurs isolées par piste, progression, annulation propre, rapport global JSON |
| 11 | Presets | Implémenté | Profils intégrés + personnalisés Room, import/export JSON via SAF |
| 12 | Reports / History | Implémenté | Historique Room persistant, visionneuse JSON, partage sécurisé `FileProvider` |

## 5. Organisation des données Android
`context.filesDir/UAO-DATA/` :
- `MUSIC/` : fichiers importés ou signaux de test synthétiques.
- `OUTPUT/` : résultats traités (noms uniques, jamais d'écrasement).
- `REFERENCES/` : emplacement réservé aux références.
- `REPORTS/` : rapports JSON locaux.
- `TEMP/` : tampons temporaires (nettoyables depuis Réglages).

## 6. Sécurité & Tests
Tests unitaires JVM & Robolectric (`./gradlew :app:testDebugUnitTest`) couvrant :
- Génération WAV synthétique reproductible.
- Précision de l'analyseur DSP (Sample Peak, True Peak, RMS, LUFS, clipping, silences, DC offset).
- Prévention traversée de répertoires, noms sûrs, écriture atomique non destructive, SHA-256.
- Chaîne Cleaning (réduction DC/clics) et Mastering UAO-V9 (convergence LUFS & respect du ceiling True Peak).
- Déterminisme du Fingerprint local.
- Round-trip Watermark embed → detect (positif sur bonne clé, négatif sur mauvaise clé).
- Écriture/relecture métadonnées RIFF `LIST`/`INFO`.
- Génération des rapports JSON.

## 7. Limitations connues & Restant à faire
1. Audit exact ligne par ligne de `mfth-v9.py` et `MFTH_AUDIO_ENGINE.py` (en attente d'accès au dépôt privé MFTH).
2. Encodeurs natifs optionnels non embarqués : FFmpeg/libFLAC/LAME (FLAC/MP3), Chromaprint/`fpcalc`, `audiowmark`.
3. Réécriture binaire directe des tags ID3v2/MP4 (actuellement export sidecar JSON pour MP3/M4A/FLAC).
4. Exécution et validation sur matériel Android physique modeste (non disponible dans cet environnement cloud).
