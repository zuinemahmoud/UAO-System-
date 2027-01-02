# Traitement Audio & DSP — UAO System Android

## 1. Zones protégées (invariantes sans validation utilisateur)
- **`UaoV9MasteringEngine.kt`** (`UAO-V9 Pro Clean-Room DSP Chain`) :
  1. Suppression DC offset (pré-mesuré)
  2. HPF sub-rumble Butterworth
  3. EQ mastering 4 bandes (90 Hz, 320 Hz, 3.2 kHz, 11 kHz)
  4. Match EQ optionnel (±3.5 dB max/bande vs piste de référence)
  5. De-esser dynamique (~5.2 kHz, sidechain HPF 4.2 kHz)
  6. Compresseur multibande 3 bandes optionnel (<180 Hz / 180–3500 Hz / >3500 Hz) + glue comp stéréo-lié soft-knee
  7. Mid/Side (mono-maker, side air 9 kHz, largeur stéréo)
  8. Saturation harmonique tape/tube
  9. Normalisation LUFS deux passes BS.1770-4
  10. Soft clipper optionnel + limiteur True Peak lookahead suréchantillonné 4×
- **`MfthReferenceChain.kt`** (`mfth_studio_reference`, chaîne FFmpeg canonique exacte) :
  - `highpass=f=24,acompressor=threshold=0.85:ratio=1.15:attack=25:release=180,loudnorm=I=-13:TP=-1.15:LRA=11:linear=true`
  - Sans EQ additionnelle, sans saturation, sans élargissement stéréo, sans multibande, sans soft-clipper.
- **8 styles protégés** (`MasteringStyles.kt`) : `UNIVERSAL`, `FIRE`, `CLARITY`, `TAPE`, `NATURAL`, `CINEMATIC`, `SPATIAL`, `PUNCH`.

## 2. Filtres & mesures (`BiquadFilter.kt`, `AudioAnalyzer.kt`)
- `BiquadFilter.kt` : Direct Form II Transposed en double précision (`Double`), coefficients BS.1770-4 exacts à 48 kHz + transformée bilinéaire pour les autres fréquences d'échantillonnage.
- `AudioAnalyzer.kt` — **LOT 2 `[TESTED]`** :
  - LUFS intégré (BS.1770-4, gating absolu `-70 LUFS` & relatif `-10 LU`), `lufsMomentaryMax` (fenêtre 400 ms), `lufsShortTermMax` (fenêtre 3 s).
  - LRA (EBU Tech 3342) sur fenêtres short-term 3 s : gating absolu `-70 LUFS`, **gating relatif `-20 LU`**, percentiles linéaires `P95 - P10`.
  - **True Peak 4×** : FIR polyphase windowed-sinc **Blackman-Harris 64 taps (16 taps/phase, `fc = 0.48`, fenêtre symétrique non clampée, gain DC normalisé par phase)** — remplace l'ancienne interpolation cubique Catmull-Rom qui sous-estimait `fs/4` phase 45° à `-7.07 dBTP` (`-6.00 dBTP` vérifié en test).
  - `stereoBalanceDb` (`10·log10(R²/L²)`, borné `[-60, +60] dB`), corrélation stéréo, Sample Peak, RMS, Crest Factor, DC offset, clipping, silences, spectre 10 bandes d'octave (31 Hz–16 kHz), 96 pics waveform, SHA-256.
- **Références rapides adaptatives (`MasteringQuickReference`)** : 10 références modifiables (`STREAMING_BALANCED`, `DYNAMIC_MASTER`, `HIGH_ENERGY`, `DEEP_HOUSE`, `ELECTRONIC`, `LOUNGE`, `CHILLOUT`, `UK_GARAGE`, `CLUB_MASTER`, `CUSTOM_REFERENCE`) qui s'adaptent aux mesures de la piste source (sub-rumble, boue 250 Hz, manque d'air, facteur de crête) sans altérer les 8 styles protégés.

## 3. Cleaning (`AudioCleaner.kt`, `AudioRestorationEngine.kt`) — LOT 1 `[TESTED]`
Ordre de la chaîne : 1) True De-Clip → 2) De-Click/De-Crackle (transitoires protégés) → 3) Anti-Prominence spectrale STFT → 4) Trim silences (25 ms pre / 50 ms post) → 5) DC Offset (auto-mesuré si `0.0`) → 6) HPF sub-rumble Butterworth → 7) De-Hum 50/60 Hz (+ 2e harmonique) → 8) Soft Noise Gate → 9) Clamp & dithering TPDF **strictement en fin de chaîne lors d'une réduction vers 16-bit**.
- Précision interne 64-bit IEEE float (`DoubleArray`), états de filtres/enveloppe conservés entre blocs (prouvé invariant 256 vs 65536 frames).
- Bypass bit-perfect (`WavCodec.copyWavBitPerfect`) lorsque toutes les étapes sont désactivées et la profondeur de bits inchangée.
- Profils distincts `Clean Light`, `Clean Balanced`, `Clean Deep`, `Clean Custom` (en plus des 5 profils rapides historiques).

## 4. Empreintes de référence des zones protégées (`UaoProtectedStylesRegressionTest`)
Entrée synthétique `DYNAMIC_CHORD` (48 kHz, 24-bit, 3.0 s) — SHA-256 : `17014b24fb80b15627b1ad0523891e8972c2167cbd94bb36331f9aadb5dcdadc`
- `UNIVERSAL` : `-14.58 LUFS`, `-0.99 dBTP`, SHA-256 `11a79c86…c365e`
- `FIRE` : `-11.55 LUFS`, `-0.80 dBTP`, SHA-256 `24f9cc46…39335`
- `CLARITY` : `-14.92 LUFS`, `-1.00 dBTP`, SHA-256 `aae31c05…c4c63`
- `TAPE` : `-13.66 LUFS`, `-1.00 dBTP`, SHA-256 `6a3e4383…8bb76`
- `NATURAL` : `-16.40 LUFS`, `-1.20 dBTP`, SHA-256 `f44c7cfb…1ba73`
- `CINEMATIC` : `-15.00 LUFS`, `-1.00 dBTP`, SHA-256 `90e4ce48…e1730`
- `SPATIAL` : `-14.55 LUFS`, `-1.00 dBTP`, SHA-256 `0cf5168b…c484f`
- `PUNCH` : `-12.85 LUFS`, `-0.90 dBTP`, SHA-256 `077e9f81…4d18`
- `MFTH_REF` : `-14.58 LUFS`, `-1.14 dBTP` (`gainDb = +9.64`), SHA-256 `fb3d19c0…a45c`

## 5. Formats d'export (`ExportFormat`)
- Actifs nativement : `WAV_16`, `WAV_24`, `FLAC` (Kotlin RFC 9639), `AAC_M4A` (MediaCodec), `MP3` (Jump3r), `OPUS` (Concentus, 48 kHz).
- Non bundlé : `OGG_VORBIS` (`supportedNatively = false`, nécessite `libvorbis`).
