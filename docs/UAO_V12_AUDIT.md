# UAO SYSTEM V12 — Audit Complet et Architecture

Date : 2026-12-28
Dépôt exclusif cible : `zuinemahmoud/UAO-System-`
Branche demandée : `uao-v12-native-audio-intelligence`
**État Git (bloquant environnemental)** : ce conteneur n'est pas un dépôt Git (`.git` absent, `fatal: not a git repository`). Aucune branche n'a pu être créée ni poussée vers GitHub depuis cet environnement.

---

## 1. Classification honnête des sous-systèmes (Phase 1.1)

| Domaine | Composant | Emplacement réel | État V12 |
|---|---|---|---|
| Architecture Kotlin / Compose | `MainActivity`, `UaoViewModel`, Material 3, `NavigationBar`/`NavigationRail` | `app/src/main/java/com/example/` | Opérationnelle et testée |
| Gradle / AGP / Kotlin | AGP `9.1.1`, Kotlin `2.4.21`, KSP `2.3.14`, `minSdk 24`, `compileSdk 37` | `gradle/libs.versions.toml`, `app/build.gradle.kts` | Opérationnelle et testée |
| Android NDK / CMake / JNI | Module `:llama-android` (`third_party/llama.android`) | `settings.gradle.kts`, `.github/workflows/android-apk.yml` | Dépendance manquante localement (NDK absent du conteneur ; configuré en CI Linux) |
| GitHub Actions | `android-apk.yml`, `uao-native-build.yml`, `uao-release.yml` | `.github/workflows/` | Implémentée mais non vérifiée (pas d'exécution GitHub depuis ce conteneur) |
| Codecs audio purs Kotlin | `WavCodec`, `FlacEncoder`/`Decoder`, `Jump3r` MP3, `Concentus` OGG/Opus | `app/src/main/java/com/example/core/audio/` | Opérationnelle et testée |
| Codec système | `Android MediaCodec / MediaExtractor` | `EmbeddedComponentRegistry.kt` | Implémentée mais non vérifiée (appareil réel requis) |
| FFmpeg / FFprobe | Détection binaire externe | `NativeEngineManager` | Dépendance manquante (non embarqué ; licence + taille + NDK) |
| Essentia | Non intégré | `NativeEngineManager` (`LICENSE_RESTRICTED`) | Dépendance manquante (licence AGPL-3.0 / commerciale à valider) |
| MFTH Loop Intelligence | `LoopIntelligenceEngine` (score explicable `/100`) | `core/analysis/LoopIntelligenceEngine.kt` | Opérationnelle et testée |
| BasicPitch (LiteRT) | `basicpitch.tflite` (SHA-256 vérifié) | `app/src/main/assets/`, `core/ai/BasicPitchEngine.kt` | Opérationnelle et testée |
| Chromaprint FP1 | `ChromaprintPureEngine` (clean-room Kotlin) | `core/fingerprint/` | Opérationnelle et testée |
| Chromaprint `fpcalc` natif | Détection binaire externe | `NativeEngineManager` | Dépendance manquante |
| Watermark BPSK | `AudioWatermarker` (BPSK + Keystore HMAC) | `core/dsp/` | Opérationnelle et testée |
| `audiowmark` CLI | Détection binaire externe | `NativeEngineManager` (`LICENSE_RESTRICTED`) | Non embarqué (GPL-3.0) |
| Séparation de stems | `StemSeparatorEngine` (HPSS + Mid/Side) | `core/dsp/` | Partiellement implémentée (séparation spectrale expérimentale, non Demucs) |
| Cleaning, Restauration, Mastering | `AudioCleaningEngine`, `AudioRestorationEngine`, `UaoV9MasteringEngine`, `QualityControlEngine` | `core/dsp/`, `core/qa/`, `core/intelligence/` | Opérationnelle et testée (profils multiples, pas de -14 LUFS forcé) |
| Mode Simple Auto HQ | `SimpleModeEngine.buildAutoInternationalProposal` + `runAutoInternationalQuality` | `core/autopilot/SimpleModeEngine.kt`, `ui/screens/SimpleModeScreen.kt` | Opérationnelle et testée |
| Registre des moteurs | `EngineCapabilityRegistry`, `NativeEngineManager` | `core/runtime/EngineCapabilityRegistry.kt` | Opérationnelle et testée |
| Gestionnaire central des tâches | `StudioJobManager` | `core/jobs/StudioJobManager.kt` | Opérationnelle et testée |
| Smart Action Center | `SmartActionCenterStore` + `SmartActionCenterDialog` | `core/jobs/SmartActionCenterStore.kt`, `ui/components/SmartActionAndProgressDialogs.kt` | Opérationnelle et testée |
| Smart Progress Center | `SmartProgressCenterDialog` + bandeau compact | `ui/components/SmartActionAndProgressDialogs.kt` | Opérationnelle et testée |
| Assistant vocal Android | `UaoVoiceAssistantManager`, `VoiceCommandParser`, `AndroidTtsEngine`, `AndroidSttEngine`, `VoiceFeedbackController` | `core/voice/UaoVoiceAssistant.kt` | Parseur hors ligne FR/EN/AR/ES : Opérationnelle et testée ; STT/TTS matériel : Implémentée mais non vérifiée |
| IA locale & universelle | `UaoAiRuntime`, `OmniInferAdapter`, `UaoModelCompatibility`, `LocalLlmRuntimeEngine` | `core/ai/` | Partiellement implémentée (OmniInfer sans AAR Maven Central public ; `127.0.0.1` + fallback) |
| API personnalisées & coffre | `MultiAiHttpClient`, `AIProviderManager`, `SecureKeyVault` | `core/ai/` | À conserver |
| Menu flottant intelligent | `FloatingSmartMenu` (export rapide, Auto HQ, actions IA, modules, thèmes) | `ui/components/FloatingSmartMenu.kt` | Opérationnelle et testée |
| Bibliothèque & Lecteur | `LibraryScreen`, `SmartPlaybackQueue`, `AbAudioPlayer`, `UaoPlaybackService` | `core/playback/`, `ui/screens/` | Opérationnelle et testée |
| Diagnostics | `UaoRuntimeDiagnostics` (TXT/JSON sans clés API) + `UaoErrorLogStore` | `core/runtime/` | Opérationnelle et testée |
| Thèmes & Accessibilité | 22 thèmes studio, `Icons.AutoMirrored`, `48.dp`, TalkBack | `ui/theme/`, `ui/` | Opérationnelle et testée |
| Firebase | Aucune dépendance Gradle ni SDK | — | Supprimée / absente (`NO_FIREBASE_MATCH`) |
| Référence VLC | Commentaire doc `SmartPlaybackQueue.kt:38` | `core/playback/SmartPlaybackQueue.kt` | Renommée en `Lecteur` |

---

## 2. Audit des dépendances natives (Phase 2.3)

| Dépendance | Licence | État dans UAO | Justification |
|---|---|---|---|
| `FFmpeg` / `FFprobe` | LGPL-2.1+ / GPL-3.0 | Non embarqué | Binaire absent du conteneur sans NDK ; codecs WAV/FLAC/MP3/OGG-Opus embarqués en pur Kotlin/Java + `MediaCodec` système. |
| `Essentia` | AGPL-3.0 / Commerciale | Non embarqué | Obligation de validation de licence avant distribution. |
| `Chromaprint (fpcalc)` | LGPL-2.1+ | Non embarqué | Remplacé hors ligne par `ChromaprintPureEngine` clean-room Kotlin. |
| `audiowmark` | GPL-3.0 | Non embarqué | Obligations GPL-3.0 ; remplacé par `AudioWatermarker` BPSK Kotlin + HMAC Keystore. |
| `Libsndfile`, `FFTW`, `MPG123`, `Zita-resampler`, `Libgcrypt`, `Libgpg-error` | Variées | Non embarquées | Non requises : couvertes par `WavCodec`, `FlacEncoder`, `Jump3r`, `Concentus` et `javax.crypto` / Android Keystore. |
| `llama.cpp` (`:llama-android`) | MIT | Source incluse | Compilation JNI `libai-chat.so` sur runner Linux NDK (GitHub Actions). |
| `OmniInfer` | Apache-2.0 | Adaptateur abstrait | Pas d'AAR Maven Central public ; intégration module Gradle/NDK ou serveur loopback `127.0.0.1` (API 26+, ARM64). |

---

## 3. Permissions & confidentialité

- `RECORD_AUDIO` : demandé explicitement au runtime uniquement lorsque l'utilisateur appuie sur le bouton micro de l'assistant vocal (aucune écoute permanente en arrière-plan, aucun `BIND_ACCESSIBILITY_SERVICE`).
- Export de diagnostic `UaoRuntimeDiagnostics` : masquage systématique des clés API via `SecureKeyVault.redactSecrets`.
- Aucune SDK Firebase ni SDK publicitaire.
