# UAO System Android — Audit Complet (Phase 0) & Plan d’Évolution Global

> **Mode** : Audit lecture seule & planification — **aucun fichier source modifié, supprimé, commité ou poussé.**
> **Statut** : En attente de validation explicite avant le lancement de la Phase 1.

---

## 1. Commit Exact Audité & État du Dépôt

| Élément | Valeur vérifiée |
| :--- | :--- |
| Dépôt de référence | `https://github.com/zuinemahmoud/UAO-System` |
| Branche | `main` |
| **SHA exact sur `origin/main`** | `ac76f9631015ea13434d377c0e89c3178b7bddce` (vérifié via `git ls-remote`) |
| État `.git` dans le conteneur AI Studio | **Absent** — l’instantané local est audité directement |
| Divergence documentaire constatée | `AI_CONTEXT.md` cite encore l’ancien commit `68e262d19976d0841f53ad8f1ebc4511ea9b7740` |
| Configuration Gradle (`app/build.gradle.kts`) | `applicationId = "com.aistudio.uaosystem.kqzmbx"`, `minSdk = 24`, `targetSdk = 37`, `compileSdk = 37`, `versionCode = 1`, `versionName = "1.0"` |
| Module natif `llama-android` | `third_party/llama.android/lib/build.gradle.kts` — `minSdk = 24`, `compileSdk = 37`, **`abiFilters = ["arm64-v8a"]` uniquement** |
| Volumétrie du code | **163 fichiers Kotlin** sous `app/src/main/java/` · **47 fichiers** sous `app/src/test/` (46 suites / 245 tests réussis lors de la vérification précédente) |
| Persistance locale | Room **version 5** (`UaoDatabase.kt:341`, 9 entités) + DataStore Preferences (`SettingsStore.kt`) + SharedPreferences (vault & config IA) |
| Politique IA & Cloud | **0 % Gemini / 0 % Firebase** dans le code d’exécution (local GGUF `llama.cpp` + fournisseurs compatibles OpenAI/Ollama/PrivateLM fournis par l’utilisateur) |

> **Remarque critique sur la synchronisation Git** : l’environnement cloud ne contient pas de répertoire `.git`. Avant d’engager les phases de code, la réconciliation locale ↔ `ac76f9631015ea13434d377c0e89c3178b7bddce` devra être vérifiée sur la copie de travail Git locale si un historique de commits distinct existe.

---

## 2. Inventaire Complet du Projet Actuel

### 2.1 Packages principaux (`app/src/main/java/com/example/core/`)
`ai`, `analysis`, `architecture`, `audio`, `autopilot`, `batch`, `cover`, `dsp`, `external`, `fingerprint`, `intelligence`, `library`, `live`, `mastering`, `metadata`, `midi`, `models`, `playback`, `projects`, `qa`, `reports`, `runtime`, `security`, `service`, `storage`, `streaming`, `watermark` (27 packages métier).

### 2.2 Écrans & Dialogues UI (avec tailles exactes)

| Groupe | Fichiers (lignes) | État général |
| :--- | :--- | :--- |
| Point d’entrée & Shell | `MainActivity.kt` (999), `UaoApplication.kt` | Fonctionnel mais **barre double-niveau** (`Mode Simple/Expert` + `Mode A/B`) + 5 onglets bas |
| ViewModel & Repository | `UaoViewModel.kt` (**2 523**), `UaoRepository.kt` (**1 663**) | **Fichiers monolithiques** dépassant largement 500 lignes — refactorisation progressive recommandée |
| Accueil & Simple Mode | `DashboardScreen.kt` (569), `SimpleModeScreen.kt` (636), `QuickActionModuleScreen.kt` (606) | Fonctionnels, se chevauchent partiellement |
| Bibliothèque | `LibraryScreen.kt` (1 277), `LibrarySubViews.kt` (1 006), `LibraryPhase2Dialogs.kt` | Riche (3 styles : Détails/Cover/Liste, tags, playlists, dossiers surveillés, badges), mais `LibraryScreen.kt` lourd |
| Studio & Modules | `ModulesHubScreen.kt`, `AnalyzeScreen.kt` (502), `CleanMasterEnhanceScreens.kt` (704), `CompareMetaFpWmScreens.kt` (832), `AudioEditorScreen.kt` (452), `VocalSampleFxScreens.kt` (475), `MidiStudioScreen.kt` (550), `LiveConsoleScreen.kt` (492), `VisualizerStudioScreen.kt`, `CoverStudioScreen.kt` (796), `ProjectManagerScreen.kt`, `SoundCloudScreen.kt` | **26 modules déclarés** dans `ModuleType` et routés dans `MainActivity.kt` |
| Mastering / Restauration avancés | `V10MasteringStudioDialog.kt` (561), `V11RestorationStudioDialog.kt` (**1 212**) | Très riches, mais en **dialogues modaux isolés** plutôt qu’intégrés au flux Studio unifié |
| Autopilot & DIN | `AutopilotAndDinScreens.kt` (827), `HybridWorkflowDialog.kt` (**1 019**), `LeaWorkflowsCard.kt` | Fonctionnels mais **dispersés** entre plusieurs écrans et dialogues |
| IA, LLM & Modèles | `CreativeAiStudioScreen.kt` (446), `ModelManagerScreen.kt` (**1 158**), `AiCenterDialog.kt` (**1 120**), `AiCenterPanel.kt` (**1 109**), `ModelLibraryDialog.kt` (**1 091**), `AiStudioVaultDialog.kt` (616) | **Forte duplication UI** entre `AiCenterDialog`, `AiCenterPanel` et `AiStudioVaultDialog` |
| Export, Batch, Presets, Rapports, Options | `ExportBatchPresetsReportsSettingsScreens.kt` (793), `OptionsScreen.kt` (691), `ProfilesAndSetupScreens.kt` (559), `SystemSetupDialog.kt` (400), `ExtensionCenterDialog.kt` (356) | Complets, mais réglages répartis entre `OptionsScreen`, `Settings` tab, `AiStudioVaultDialog` et `ModelManagerScreen` |
| Lecteurs | `UaoUnifiedPlayer.kt`, `FloatingSmartPlayer.kt` (484), `V9SmartPlayerSheet.kt` (703), `VlcPlayerDialog.kt` (560) | **4 interfaces lecteur distinctes** (dont `VlcPlayerDialog` instanciant un second `AbAudioPlayer` isolé !) |
| Menu flottant | `FloatingSmartMenu.kt` (684) | Glissable (`detectDragGestures`), 3 onglets (`Actif & Léa`, `Modules 26`, `Thèmes 14`), **non fusionné** avec le centre IA complet |
| Aide, Wiki & À propos | `HelpWikiAboutScreen.kt` (137) | **Très court (13 entrées)** et **contient des infos obsolètes** (`Room v3`, `Firebase AI Logic`, `Moshi`) |
| Thèmes | `Theme.kt`, `Color.kt`, `Type.kt`, `LocalExperienceMode.kt` | **14 thèmes** (mix sombre/clair), **pas encore 20 thèmes sombres glacés** |

### 2.3 Moteurs Audio, DSP, Sécurité & IA Réellement Implémentés
- **Codecs purs Kotlin/JVM** (`EmbeddedComponentRegistry.kt`) :
  - `WavCodec` (streaming PCM 16/24/32-bit, copie bit-perfect, TPDF dither) — **TESTED**
  - `FlacEncoder` / `FlacDecoder` (RFC 9639, protection 1 MiB) — **TESTED**
  - `Jump3rMp3Encoder` / `Jump3rMp3Decoder` (1.0.5, LGPL-2.1, encodage + décodage hors ligne) — **TESTED**
  - `OggOpusEncoder` (Concentus 1.0.2, BSD-3, encodage + décodage hors ligne) — **TESTED**
  - `MediaDecoder` / `MediaCodec` (AAC/M4A/MP3 sur appareil Android réel) — **IMPLEMENTED**
- **DSP & Mastering** : `AudioAnalyzer`, `AudioProcessors`, `AudioQualityVerifier`, `V10AiMasteringEngine`, `V10ModularDspChain`, `StemSeparatorEngine` (4 stems HPSS + Mid/Side), `LiveDspChain`, `LiveFftAnalyzer`, `MidiEngine` (Basic Pitch LiteRT Apache-2.0 embarqué dans `assets/` + vérification SHA-256).
- **Chaînes protégées à préserver strictement** : `MfthReferenceChain.kt` et `UaoV9MasteringEngine.kt` (ne jamais altérer leurs paramètres de référence).
- **Métadonnées & Identifiants** : `AudioMetadataEngine` (FLAC Vorbis, MP3 ID3v2.4, WAV LIST/INFO+bext, OGG/Opus OpusTags, M4A lecture + sidecar), `ArtworkManager`, `MusicIdentifierManager` (MBID, AcoustID, ISRC/ISWC/UPC/EAN, MFTH ID).
- **Fingerprinting & Watermark** :
  - `ChromaprintPureEngine` (clean-room Kotlin FP1, **TESTED** en auto-test local, compatibilité live AcoustID **non vérifiée**).
  - `AudioFingerprinter` (constellation FFT locale — **doublon** legacy).
  - `WatermarkEngine` (BPSK 16,2 kHz + HMAC-SHA256 Keystore + suite 8 scénarios) et `AudioWatermarker` (wrapper legacy sans HMAC).
- **Binaires natifs externes (`EmbeddedComponentRegistry.kt:84-113`)** :
  - `native_fpcalc` : **UNAVAILABLE** (non embarqué, pas de NDK/CMake).
  - `native_audiowmark` : **UNAVAILABLE** (non embarqué, GPL-3.0 + pas de NDK).
  - `native_ffmpeg` : **UNAVAILABLE** (non embarqué).
- **Services Android** : `UaoPlaybackService`, `UaoSystemCaptureService`, `AutopilotWorker` (`WorkManager` `dataSync` foreground service).
- **IA & LLM** : `LocalLlmRuntimeEngine` (`llama.cpp` JNI `arm64-v8a` réel), `AIProviderManager`, `AIRouter`, `AIFallbackManager`, `MultiAiHttpClient`, `SecureKeyVault` (Android Keystore AES-256-GCM), `UaoAiService`.

### 2.4 Fonctions Visibles Non Connectées, Doublons & Anciennes Infos

| Catégorie | Constat précis | Emplacement |
| :--- | :--- | :--- |
| **Boutons sans action** | 3 `AssistChip` de la chaîne de routage ont `onClick = {}` | `AiCenterDialog.kt:405, 411, 416` |
| **IA non connectée aux paramètres DSP** | Le texte renvoyé par le LLM dans le workflow hybride n’est jamais parsé en paramètres DSP réels (retombe sur `SmartIntelligenceOrchestrator`) | `HybridAudioAiWorkflowEngine.kt:83-121` |
| **Lecteur dupliqué / isolé** | `VlcPlayerDialog` crée son propre `AbAudioPlayer(context)` au lieu de partager l’instance unique d’`UaoApplication` (risque de double lecture audio simultanée !) | `VlcPlayerDialog.kt:53` |
| **Doublon resampler Hann-sinc** | Code quasi-identique dupliqué entre `AudioConverter` et `OggOpusEncoder` | `AudioProcessors.kt:404`, `OggOpusEncoder.kt:149` |
| **Doublon fingerprinting** | `AudioFingerprinter` (constellation FFT) coexiste avec `ChromaprintPureEngine` (FP1 Kotlin) | `AudioProcessors.kt:74` vs `ChromaprintPureEngine.kt` |
| **Doublon watermarking** | `AudioWatermarker` (sans HMAC) coexiste avec `WatermarkEngine` (HMAC-SHA256) | `AudioProcessors.kt:159` vs `WatermarkEngine.kt` |
| **Doublon UI Centre IA** | `AiCenterDialog.kt` (1 120 l.), `AiCenterPanel.kt` (1 109 l.), `AiStudioVaultDialog.kt` (616 l.) se chevauchent | `ui/dialogs/` & `ui/screens/` |
| **Contradictions `AI_CONTEXT.md`** | Cite ancien commit `68e262d1`, `AppCheckHelper.kt` & Firebase AI Logic, Room v3 (ligne 38) ET v4 (ligne 10) alors que le code est en **Room v5** | `AI_CONTEXT.md:9,10,24,36,38,97` |
| **Contradictions `HelpWikiAboutScreen.kt`** | Affiche `"Room v3"` et `"Moshi, and Firebase AI Logic (opt-in)"` | `HelpWikiAboutScreen.kt:20,127` |
| **Dépendance inutilisée / vestige** | `libs.moshi.kotlin` est compilé alors que `converter.moshi` est commenté et que le projet utilise majoritairement `org.json` | `app/build.gradle.kts` |
| **Limitation matérielle codée en dur** | `AutopilotWorker` force `lowRamMode = true || thermal.shouldThrottle` sur **tous** les appareils (même 16–32 Go RAM !) | `UaoBackgroundWork.kt:79` |
| **Ancien mode double-header** | Deux rangées empilées de `FilterChip` (`Simple/Expert` + `Mode A/B`) consomment inutilement de la hauteur verticale sur petits écrans | `MainActivity.kt:174-257` |

### 2.5 Tests Existants & Manquants
- **Existants** : 47 fichiers dans `app/src/test` (46 suites Robolectric/JUnit, 245 tests verts sur la passe précédente).
- **Manquants critiques** :
  1. Tests de sécurité offline strict (`LOCAL_SERVER` à URL distante, redirections 301/302, bypass de cache idempotence, URLs `localhost.attacker.com` / `localhost@evil.com`, `testConnection`/`discoverModels`/`probePrivateLmPorts` hors ligne, `AcoustIDClient` hors ligne).
  2. Tests de propagation de `CancellationException` (zéro fallback cloud après annulation utilisateur).
  3. Tests audio haute fréquence (88,2/96 → 48 kHz, 176,4/192/384 kHz sans clamp 96 kHz), downmix 5.1/7.1 ITU, pondérations BS.1770-4 multicanal, LRA relative gating EBU Tech 3342, préservation 32-bit float.
  4. Tests d’interopérabilité réelle `ChromaprintPureEngine` contre vecteurs de référence `fpcalc`.
  5. Tests de synchronisation/concurrence `LocalLlmRuntimeEngine.unloadModel()` vs `generateText()`.
  6. Tests de bout en bout sur **appareil physique** (Galaxy A05s Android 15, Snapdragon 680, 4 Go RAM, ARM64) : `MediaCodec` AAC/MP3, `llama.cpp` GGUF réel, thermal throttling, reprise après kill process, `networkSecurityConfig` loopback HTTP.

---

## 3. Problèmes Techniques Confirmés (Audit P0 / P1 / P2)

### A. Confidentialité, Mode Hors Ligne & Sécurité

| ID | Problème & Statut | Fichiers concernés | Cause technique | Prio | Solution envisagée | Risques de régression | Tests nécessaires |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- | :--- |
| **SEC-01** | `LOCAL_SERVER` contourne le mode hors ligne strict et le consentement (**Présent**) | `AIRouter.kt:64,91,179`, `AIProviderManager.kt:471` | Utilise `provider.type == LOCAL_SERVER \|\| isLocalEndpoint(...)` — une URL distante taguée `LOCAL_SERVER` passe les garde-fous | **P0** | Vérifier **uniquement** l’hôte réel résolu (`isStrictlyLocalEndpoint`), jamais le type déclaratif | Un serveur LAN IP privée (`192.168.x.x`) devra être explicitement autorisé via option "Réseau local LAN" | Tests unitaires `AIRouter` : `LOCAL_SERVER` + `https://evil.com` → bloqué |
| **SEC-02** | `isLocalEndpoint()` naïf et contournable (**Présent**) | `AIRouter.kt:24-29` | `startsWith("http://localhost")` / `127.0.0.1` accepte `http://localhost.attacker.com`, `http://127.0.0.1.nip.io`, `http://localhost@evil.com` | **P0** | Parser via `HttpUrl`/`java.net.URI`, vérifier `userInfo == null`, schéma `http`/`https`, hôte exactement `127.0.0.1`, `::1`, ou `localhost` (ou option LAN explicite RFC1918) | Aucun pour URLs locales légitimes | Tests fuzz d’URLs malveillantes |
| **SEC-03** | Cache d’idempotence contourne les règles de confidentialité (**Présent**) | `AIFallbackManager.kt:135-139` | `lookupCachedResult(idempotencyKey)` exécuté **avant** `AIRouter.routeOperation(...)` | **P0** | Exécuter le contrôle de politique/consentement/offline **avant** la lecture cache, ou lier la clé cache au mode de confidentialité (`localOnly` vs `cloud`) | Légère baisse du hit-rate en transition online → offline (souhaitable) | Test : réponse mise en cache en online → passage offline strict → non renvoyée |
| **SEC-04** | Consentement métriques IA activé par défaut (**Présent**) | `AIProviderManager.kt:451` | `prefs.getBoolean(KEY_CONSENT_AI_METRICS, true)` | **P0** | Passer la valeur par défaut à **`false`** (opt-in explicite requis) | Les utilisateurs existants sans clé explicite verront un prompt d’opt-in | Test d’état initial vierge |
| **SEC-05** | HTTP localhost non autorisé explicitement sur Android 9–15 (**Présent**) | `AndroidManifest.xml:15-25` | Ni `networkSecurityConfig` ni règle cleartext loopback : Android bloque `http://127.0.0.1:8080` (PrivateLM / Ollama / LM Studio) | **P0** | Créer `res/xml/network_security_config.xml` autorisant `cleartextTrafficPermitted="true"` **uniquement** pour `127.0.0.1`, `localhost` (`base-config cleartextTrafficPermitted="false"`) | Aucun trafic HTTP distant autorisé | Vérification config XML + test appareil Android 15 (PrivateLM) |
| **SEC-06** | Redirections HTTP non bloquées (**Présent**) | `MultiAiHttpClient.kt:90-96` | `OkHttpClient` par défaut suit les redirections (`followRedirects = true`), exposant `Authorization`/`x-api-key` et contournant `strictOfflineMode` | **P1** | Configurer `followRedirects(false)` et `followSslRedirects(false)` ; si nécessaire, revalider toute cible avant suivi sans renvoyer les headers secrets | Rare endpoint cloud qui redirige 307/308 (gérer via message explicite ou revalidation hôte même origine) | MockWebServer 302 vers second serveur → bloqué, zéro fuite de header |
| **SEC-07** | Appels réseau directs hors `AIRouter` (**Présent**) | `MultiAiHttpClient.kt:190-242,434-541`, `AcoustIDClient.kt:195-212` | `testConnection`, `discoverModels`, `probePrivateLmPorts` et `AcoustIDClient` ignorent `strictOfflineMode` / consentement | **P1** | Centraliser **100 %** des appels HTTP derrière une passerelle `PrivacyNetworkGuard` vérifiant `strictOfflineMode`, consentement, hôte local strict et blocage de redirections | Un test de connexion distant échouera clairement si mode offline actif (attendu) | Tests MockWebServer en offline strict : 0 requête émise |
| **SEC-08** | Sauvegarde Android inclut prefs sensibles/IA (**Présent**) | `backup_rules.xml`, `data_extraction_rules.xml` | Exclut seulement `UAO-DATA/*` ; omet `uao_secure_vault_enc`, `uao_secure_vault_meta`, `uao_v7_ai_providers`, `uao_v7_cloud_consent`, `uao_v7_watermark_audit`, `uao_llm_center_config` | **P1** | Exclure explicitement ces fichiers `<exclude domain="sharedpref" .../>` dans les deux XML (cloud backup + device transfer) | Perte volontaire des configs API lors d’un transfert d’appareil (sécurité attendue, prévoir export chiffré manuel si souhaité) | Vérification XML + lint |
| **SEC-09** | `storeSecret` retour ignoré & endpoints HTTP distants sans alerte (**Présent**) | `AIProviderManager.kt:160` | La valeur booléenne de `SecureKeyVault.storeSecret()` n’est pas vérifiée ; sauvegarde d’URL `http://` distante avec clé API non bloquée/signalée | **P2** | Retourner l’erreur de stockage chiffré à l’UI ; exiger confirmation ou bloquer l’envoi d’une clé API en HTTP non chiffré vers un hôte non local | Aucun | Tests unitaires `saveProvider` |
| **SEC-10** | Clé API AcoustID en query string (`checkSubmissionStatus`) (**Présent / contrainte API**) | `AcoustIDClient.kt:48,195` | Requis par l’API AcoustID v2 ; risque de fuite dans des logs HTTP | **P2** | Désactiver/masquer `logging-interceptor` sur les requêtes contenant `client=` / headers `Authorization` | Aucun | Audit des logs OkHttp |

### B. Audio, Conversion & Métriques

| ID | Problème & Statut | Fichiers concernés | Cause technique | Prio | Solution envisagée | Risques de régression | Tests nécessaires |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- | :--- |
| **AUD-01** | Fréquence d’échantillonnage bridée à 16–96 kHz (**Présent**) | `AudioProcessors.kt:322`, `SettingsStore.kt:265` | `coerceIn(16000, 96000)` détruit les cibles 176,4 / 192 / 384 kHz quand `preserveSourceSampleRate=false` | **P0** | Étendre jusqu’à 384 kHz (avec alerte RAM/taille fichier selon l’appareil) et supporter le bit-depth 32-bit float dans `SettingsStore` | Fichiers temp plus volumineux → garder contrôle d’espace disque avant écriture | Tests conversion 192 kHz & 384 kHz + preservation SR |
| **AUD-02** | Downmix multicanal ignore les canaux ≥ 2 (**Présent**) | `AudioProcessors.kt:385-392,456-470`, `OggOpusEncoder.kt:132-138,192-194`, `MediaDecoder.kt:356,392` | Seuls L (ch 0) et R (ch 1) sont lus — Centre, LFE et Surrounds 5.1/7.1 sont jetés sans coefficients ITU | **P0** | Implémenter un helper unique `MultichannelDownmixer` conforme **ITU-R BS.775** (5.1/7.1 → stéréo/mono avec normalisation de gain anti-clipping) | Gain moyen légèrement différent sur sources 5.1 (conforme norme) | Test signal 6 ch : énergie Centre et Surrounds présente en stéréo, pas de clipping |
| **AUD-03** | Pondérations BS.1770-4 absentes en multicanal (**Présent**) | `AudioAnalyzer.kt:148-149` | Tous les canaux pondérés à `1.0` | **P1** | Appliquer les poids BS.1770-4 : `L/R/C = 1.0`, `Ls/Rs = 1.41`, `LFE = 0.0` (et mapper 7.1 proprement) | Écart de LUFS sur fichiers 5.1 (corrige un bug de mesure) | Vecteurs sinusoïdaux 5.1 BS.1770-4 |
| **AUD-04** | Resampler Hann-sinc court (`halfTaps` max 20) & dupliqué (**Présent**) | `AudioProcessors.kt:404`, `OggOpusEncoder.kt:149` | Atténuation stopband limitée sur 96→48 (`halfTaps=10`) et 192→48 (`halfTaps=20`) ; code copié-collé | **P1** | Unifier dans un seul `WindowedSincResampler` (Kaiser/Blackman-Harris configurable selon profil qualité / RAM, jusqu’à 64 half-taps en mode Haute Qualité, mode rapide sur 2 Go RAM) | Légère hausse CPU en mode Haute Qualité (mitigé par profil adaptatif) | Test aliasing sine sweep 88,2/96/192 → 48 kHz (SNR/THD) |
| **AUD-05** | Perte de précision 16-bit forcée au décodage & copie WAV (**Présent**) | `OggOpusEncoder.kt:601`, `MediaDecoder.kt:396`, `AudioProcessors.kt:596` | `decodeOggOpusToWav` & `MediaDecoder.decodeToTempWav` forcent PCM 16-bit ; `MetadataEditor.writeWavMetadataCopy` borne `bitsPerSample` à `16..24` | **P1** | Préserver 24-bit / 32-bit float dans les buffers temporaires quand la RAM/disque le permettent et autoriser 8/16/24/32f dans `MetadataEditor` | Temp files +50 % sur 24-bit (utiliser 16-bit en secours si disque critique) | Test round-trip WAV 24-bit et 32-bit float bit-depth conservé |
| **AUD-06** | Validation post-export hétérogène & métadonnées (**Présent**) | `AudioProcessors.kt:517`, `UaoRepository.kt:777-788`, `AudioQualityVerifier.kt:257-265` | `AudioConverter` appelle seulement `probe()` ; dans `UaoRepository`, une exception dans `verifyExportPostDecode` est **avalée** (`catch (_: Exception) { null }`) ; clipping/TP > -0.1 sont `warnings` sans politique configurable | **P1** | Ne jamais avaler silencieusement une erreur de vérification post-export (remonter `FAILED`/avertissement explicite), vérifier la correspondance exacte des métadonnées de sortie (SR/canaux/bit-depth/durée) avec le flux réel, ajouter option "Échouer si True Peak > plafond" | Exports déjà limites affichés en avertissement bloquant uniquement si l’utilisateur active le mode strict | Test export MP3/Opus/WAV corrompu → `FAILED` explicite |
| **AUD-07** | Précision FFT, corrélation multicanal & LRA (**Présent**) | `AudioAnalyzer.kt:229,361-368` | Corrélation sur ch 0/1 uniquement ; `FFT_SIZE=1024` échantillonne ~40 trames fixes (grossier sur titres longs) ; LRA par percentile simple sans gating relatif EBU Tech 3342 (-20 LU) | **P2** | Ajouter gating relatif BS.1770-4 / EBU Tech 3342 sur LRA, adapter le pas FFT selon durée/RAM, étendre corrélation multicanal | Légère variation de LRA (plus juste) | Test EBU Tech 3342 + fichier 10 min |

### C. IA, GGUF, Annulation & Performances

| ID | Problème & Statut | Fichiers concernés | Cause technique | Prio | Solution envisagée | Risques de régression | Tests nécessaires |
| :--- | :--- | :--- | :--- | :---: | :--- | :--- | :--- |
| **AI-01** | `CancellationException` avalée → fallback cloud ! (**Présent**) | `UaoAiService.kt:86-98`, `SimpleModeEngine.kt:232-249`, `HybridAudioAiWorkflowEngine.kt:87-96`, `LocalLlmRuntimeEngine.kt:325,456,508`, `UaoBackgroundWork.kt:98` | `runCatching { ... }` / `catch (Exception)` / `catch (Throwable)` interceptent `CancellationException`, déclenchant un **appel cloud non voulu** après annulation | **P0** | Remplacer par helper `runCatchingCancellable` qui **relance immédiatement `CancellationException`** avant tout fallback | Aucun — corrige un bug grave de confidentialité et d’UX | Tests coroutines : annulation pendant inférence locale → 0 appel distant |
| **AI-02** | `lowRamMode` forcé à `true` en arrière-plan (**Présent**) | `UaoBackgroundWork.kt:79` | `lowRamMode = true \|\| thermal.shouldThrottle` ignore totalement les appareils 6–32 Go RAM | **P1** | Utiliser `HardwareAdaptationEngine.detect(...)` + préférence utilisateur + `thermal.shouldThrottle` (pas de limite globale figée) | Aucun sur Galaxy A05s (qui bascule en économie si besoin) | Test unitaire 4 Go vs 16 Go |
| **AI-03** | Config d’inférence & concurrence GGUF incomplètes (**Présent**) | `LocalLlmRuntimeEngine.kt:174,347,371-382,473-495,556` | `generateText` ignore `temperature/topP/topK/repeatPenalty/batchSize/threads/useMmap` ; `unloadModel()` **non protégé par `runtimeMutex`** (race condition) ; `loadModel` ignore `contextLimit` ; quantification détectée par nom de fichier ; estimation RAM statique | **P1** | Protéger `unloadModel` par `runtimeMutex` ; lire `general.file_type` dans GGUF (sans cap arbitraire à 64 paires KV) ; transmettre tous les paramètres supportés par l’API `llama-android` ; déléguer l’évaluation compatibilité à `HardwareAdaptationEngine` ; vérifier la libération mémoire native et ARM64 | Dépend des API exposées par le wrapper `third_party/llama.android` | Tests concurrence `load`/`generate`/`unload` + test parser GGUF binaire |
| **AI-04** | Réponse LLM non exploitée en paramètres DSP (**Présent**) | `HybridAudioAiWorkflowEngine.kt:83-121` | La réponse texte de l’IA n’est jamais structurée/parsée vers `MasterParams` / `CleanParams` / `EnhanceParams` | **P1** | Définir un schéma JSON structuré validé et borné (garde-fous DSP anti-clipping) avec fallback déterministe transparent si JSON invalide | Aucun (bornes strictes + aperçu obligatoire avant application) | Tests parsing JSON valide/invalide/hors bornes |
| **AI-05** | `VlcPlayerDialog` instancie un second lecteur (**Présent**) | `VlcPlayerDialog.kt:53` | `remember(context) { AbAudioPlayer(context) }` au lieu de l’instance unique d’`UaoApplication` | **P1** | Injecter le lecteur partagé & unifier avec `UaoUnifiedPlayer` / `FloatingSmartPlayer` | Vérifier arrêt propre à la fermeture | Test : lecture bibliothèque + ouverture plein écran → 1 seule piste audio active |

### D. Fingerprinting & Watermark (Statut Honnête)

| ID | Composant | Statut réel (Disponible / Intégré / Testé) | Fichiers | Problème / Écart | Prio | Solution |
| :--- | :--- | :--- | :--- | :--- | :---: | :--- |
| **FP-01** | `ChromaprintPureEngine` (pure Kotlin FP1) | Disponible & Intégré & Auto-testé localement (**NON vérifié** face à `fpcalc` / AcoustID réel) | `ChromaprintPureEngine.kt` | 16 filtres simplifiés, rééchantillonnage linéaire, plafond `MAX_DURATION_SECONDS = 120.0` | **P1** | Documenter clairement comme *compatible algorithmiquement FP1*, ajouter vecteurs de test `fpcalc` de référence et mode streaming >120 s (préserver compatibilité AcoustID) |
| **FP-02** | `AudioFingerprinter` (constellation FFT) | Disponible & Intégré & Testé (doublon) | `AudioProcessors.kt:74` | Coexiste avec `ChromaprintPureEngine` sans unification claire | **P2** | Consolider sous une façade unique `UnifiedFingerprintService` proposant *Mode Rapide Local (FFT)* et *Mode Compatible AcoustID (FP1)* |
| **FP-03** | `native_fpcalc` / `libchromaprint.so` | **INDISPONIBLE** (non embarqué) | `EmbeddedComponentRegistry.kt:84` | Pas de NDK/CMake dans le conteneur | **Bloqueur externe** | Afficher clairement `Non embarqué` dans Diagnostic / Wiki ; documenter build NDK optionnel hors conteneur |
| **WM-01** | `WatermarkEngine` (BPSK 16,2 kHz + HMAC) | Disponible & Intégré & Testé (6/8 scénarios JVM ; MP3/AAC nécessitent Android `MediaCodec`) | `WatermarkEngine.kt` | Doublon partiel avec `AudioWatermarker` (sans HMAC) ; profondeur WAV temporaire bridée `16..24` (`:284,322,355`) | **P1** | Unifier vers `WatermarkEngine` (HMAC par défaut, option compatibilité legacy), supprimer le clamp bit-depth, exécuter scénarios 7–8 sur Android réel |
| **WM-02** | `native_audiowmark` | **INDISPONIBLE** (non embarqué) | `EmbeddedComponentRegistry.kt:94` | Licence GPL-3.0 + absence NDK | **Bloqueur externe** | Conserver le moteur BPSK+HMAC natif Kotlin comme moteur principal embarqué et distinguer explicitement son statut dans l’UI |

---

## 4. Fonctionnalités Existantes à Préserver Strictement

Aucune fonctionnalité existante ne sera supprimée :
- **Intégrité non destructive** : les originaux restent intactes (SHA-256 avant/après, écritures dans fichiers distincts, `atomicCommit`).
- **Chaînes audio protégées** : `MfthReferenceChain.kt` et `UaoV9MasteringEngine.kt` restent inchangées.
- **Les 26 modules existants** : Analyse, Nettoyage, Restauration (V11), Mastering (V9/V10), Enhancement, Éditeur Audio, Vocal Studio, Sample Studio, FX Rack, Stem Separation (4 stems DSP), MIDI Studio (Basic Pitch LiteRT embarqué), Live Console, Visualizer Studio, Cover Studio, Comparaison A/B/C, Métadonnées, Fingerprinting, Watermark, Export, Presets, Batch, Rapports (JSON/TXT/PDF), Projets, SoundCloud, AI Creative Studio, Model Manager, Quick Actions, Help/Wiki/About.
- **Codecs hors ligne embarqués** : WAV, FLAC, MP3 (Jump3r encode+decode), OGG/Opus (Concentus encode+decode).
- **Double expérience Simple / Expert** (améliorée en ergonomie, jamais retirée).
- **Support 2 Go → 32 Go+ RAM** (aucune limite globale figée type 900 Mo) et `targetSdk = 37`, `minSdk = 24`.
- **Signature / Keystore / `metadata.json`** : jamais altérer `debug.keystore`, `signingConfigs`, ni `majorCapabilities`.

---

## 5. Audit & Consolidation des Mécanismes de Workflow Existants

### 5.1 Ce qui existe déjà (fragmenté)

| Mécanisme | Fichiers | Rôle actuel | Chevauchement constaté |
| :--- | :--- | :--- | :--- |
| **Autopilot V5/V6** | `AutopilotOrchestrator.kt` (830), `AutopilotDecisionEngine.kt` (700) | Pipeline automatique par objectif + niveaux + `WorkManager` | Duplique la logique de planification de `DINWorkflowEngine` |
| **DIN Workflow V7/V8** | `DINWorkflowEngine.kt` (812), `DinV8Orchestrator.kt`, `ProcessingCheckpointStore.kt` | Commande texte, modes Auto/Assisté avec approbation, checkpoints atomiques | Se superpose à `AutopilotOrchestrator` et `SimpleModeEngine` |
| **Léa Workflow Engine** | `LeaWorkflowEngine.kt` (456) | Calculs DSP hors ligne transparents + plans cliquables en 1 clic | Isolé de `DINWorkflowEngine` et non centralisé dans le centre de commande IA |
| **Hybrid Audio AI** | `HybridAudioAiWorkflowEngine.kt`, `HybridWorkflowDialog.kt` (1 019) | Enchaîne analyse + IA locale/cloud + exécution | Ne parse pas la réponse LLM en paramètres DSP |
| **Simple Mode** | `SimpleModeEngine.kt` (345), `SimpleModeScreen.kt` (636) | Flux guidé IA simplifié avec presets & objectifs | Mêmes briques d’analyse/recommandation qu’Autopilot/Léa |
| **Contextual Auto** | `ContextualAutoEngine.kt` (351) | Bannières de suggestion par module | Non synchronisé avec le centre de commande IA |
| **Batch & Pipeline** | `BatchExecutionManager.kt`, `UaoBackgroundWork.kt` | File de lots & exécution arrière-plan | `UaoBackgroundWork` force `lowRamMode = true` |
| **Chat IA** | `UaoAiService.kt`, `AiCenterDialog.kt`, `AiCenterPanel.kt`, `StudioComponents.kt` | Conversation multi-fournisseurs + contexte DSP | 3 interfaces UI concurrentes |

### 5.2 Consolidation Proposée (Zéro Réinvention, Un Seul Cœur)

```text
ÉTAT ACTUEL (fragmenté)                       ÉTAT CIBLE (consolidé)
─────────────────────────                     ─────────────────────────────────────────
AutopilotOrchestrator ─┐
DINWorkflowEngine     ─┤                      ┌───────────────────────────────────────┐
LeaWorkflowEngine     ─┼─► 6 chemins divers ─►│   UNIFIED AUDIO WORKFLOW ENGINE       │
SimpleModeEngine      ─┤                      │  (Orchestrateur unique réutilisant    │
HybridAudioAiEngine   ─┤                      │   les moteurs existants sans doublon) │
ContextualAutoEngine  ─┘                      ├───────────────────────────────────────┤
                                              │ • Modes : AUTO | ASSISTÉ | HYBRID_IA  │
                                              │ • Cibles : 1 piste | LOT (Batch/Album)│
                                              │ • Checkpoints atomiques V7 conservés  │
                                              │ • Calculs transparents (Léa) intégrés │
                                              │ • WorkManager RAM-adaptatif (2-32 Go) │
                                              │ • Annulation stricte (0 fallback)     │
                                              └───────────────────────────────────────┘
```

---

## 6. Architecture Cible de l’Évolution

### 6.1 Vue Générale (2 Espaces Principaux + IA Transversale)

```text
┌────────────────────────────────────────────────────────────────────────────┐
│ BARRE SUPÉRIEURE INTERACTIVE (gestes glisser/tap compacte — remplace la   │
│ double rangée de chips) : Mode Simple/Expert · Piste active · Statut IA    │
│ · Job actif (mini-badge) · Accès Centre IA / Paramètres / Recherche        │
├────────────────────────────────────────────────────────────────────────────┤
│                                                                            │
│   ┌─────────────────────────────┐    ┌─────────────────────────────────┐   │
│   │   ESPACE BIBLIOTHÈQUE       │◄──►│   ESPACE STUDIO                 │   │
│   │ • Morceaux (3 vues)         │    │ • Analyse avancée               │   │
│   │ • Albums / Artistes         │    │ • Nettoyage & Restauration V11  │   │
│   │ • Dossiers / Playlists      │    │ • Édition / Vocal / Sample / FX │   │
│   │ • Lecteur enrichi (unique)  │    │ • Mastering V9/V10 & Plateformes│   │
│   │ • Métadonnées / Pochettes   │    │ • Conversion / Export vérifié   │   │
│   │ • Historique & Comparaisons │    │ • Fingerprinting / Watermark    │   │
│   │ • Infos techniques & badges │    │ • MIDI Studio / Live / Cover    │   │
│   └─────────────────────────────┘    │ • Workflows (9 étapes) & Rapports│  │
│                                      └─────────────────────────────────┘   │
│                                                                            │
│  ┌──────────────────────────────────────────────────────────────────────┐  │
│  │  COUCHE TRANSVERSALE : CENTRE DE COMMANDE IA & MENU FLOTTANT FUSIONNÉ│  │
│  │  (accessible partout, contextuel au module & à la piste active)      │  │
│  │  Chat IA · Analyse · Diagnostic · Workflow · Presets · Clean/Restore │  │
│  │  Master · Convert · Tags · Covers · FP · WM · Export · Compare ·     │  │
│  │  Calculs Léa · Jobs en cours · Rapports · Paramètres · Thèmes (20)   │  │
│  └──────────────────────────────────────────────────────────────────────┘  │
│                                                                            │
│  ┌──────────────────────────────────────────────────────────────────────┐  │
│  │ POP-UP PROGRESSION COMPACT / DÉTAILLÉ (non bloquant, minimisable)    │  │
│  │ Étape N/9 · Barre animée · Temps estimé · RAM/Thermique · Pause /    │  │
│  │ Reprendre / Annuler / Ouvrir module / Voir rapport                   │  │
│  └──────────────────────────────────────────────────────────────────────┘  │
├────────────────────────────────────────────────────────────────────────────┤
│ BARRE INFÉRIEURE INTERACTIVE (gestuelle) : Mini-Lecteur unique + Accès     │
│ rapide Bibliothèque · Studio · IA/Flottant · Workflows · Rapports/Réglages │
└────────────────────────────────────────────────────────────────────────────┘
```

### 6.2 Workflow Audio Assisté Interactif en 9 Étapes (Auto + Assisté + Batch + IA Hybride)

```text
 [1. Sélection / Import] ──► [2. Analyse complète & métriques]
            │                             │
            │                [3. Diagnostic & Comparaison Plateformes]
            │                             │
            │                [4. Proposition IA / Léa + Calculs transparents]
            │                             │
            │                [5. Validation utilisateur (Mode Assisté)] ◄─(Auto: skip)
            │                             │
            │                [6. Nettoyage / Restauration / Édition (copie)]
            │                             │
            │                [7. Mastering / Conversion / Tags / Cover / FP / WM]
            │                             │
            │                [8. Contrôle Qualité réel post-décodage & SHA-256]
            │                             │
            └──────────────► [9. Comparaison A/B/C, Rapport JSON/TXT/PDF & Export]

 * Chaque étape sauvegarde un checkpoint atomique (ProcessingCheckpointStore).
 * En mode Batch (sélection / album), les étapes s’enchaînent séquentiellement sur 2–4 Go RAM
   et peuvent paralléliser de manière contrôlée sur 8–32 Go RAM.
 * L’IA hybride combine : règles DSP déterministes (hors ligne) + LLM local GGUF
   + API distante optionnelle (opt-in strict + zéro fallback sur annulation).
```

### 6.3 Centre de Comparaison Plateformes & Normes (Références Vérifiées)

Valeurs vérifiées lors de l’audit (avec distinction explicite **officiel** vs **mesuré par tiers**) :

| Plateforme / Norme | Loudness cible (LUFS) | True Peak max (dBTP) | Source / Comportement |
| :--- | :---: | :---: | :--- |
| **Spotify** | -14,0 LUFS (Loud -11 / Quiet -19) | -1,0 dBTP (-2,0 si master > -14) | Officiel Spotify Artists (atténuation + gain limité au plafond) |
| **Apple Music** | ~ -16,0 LUFS *(mesuré par tiers)* | **-1,0 dBTP** *(officiel Apple Digital Masters)* | Sound Check activé par défaut ; Apple ne publie pas de cible LUFS |
| **YouTube** | ~ -14,0 LUFS *(mesuré par tiers)* | -1,0 dBTP | Down-only (réduit si > -14, ne booste pas) |
| **Tidal** | ~ -14,0 LUFS *(mesuré par tiers)* | -1,0 dBTP | Down-only, préserve lossless |
| **Amazon Music** | ~ -14,0 LUFS *(mesuré par tiers)* | **-2,0 dBTP** | Down-only, marge stricte transcodage |
| **SoundCloud** | ~ -14,0 LUFS *(mesuré par tiers)* | -1,0 dBTP | Normalisation streaming |
| **Deezer** | ~ -15,0 LUFS *(mesuré par tiers)* | -1,0 dBTP | Normalisation FLAC / MP3 |
| **EBU R128** | **-23,0 LUFS** | **-1,0 dBTP** | Norme officielle broadcast Europe (gating relatif) |
| **ATSC A/85** | **-24,0 LKFS** | **-2,0 dBTP** | Norme officielle broadcast US (CALM Act) |

> **Intégration UI** : Chaque titre analysé affiche l’écart en LU, le risque de clipping inter-échantillon (True Peak), une simulation "avant/après normalisation plateforme" et des liens directs vers Mastering / Limiter / Export.

### 6.4 Autres Piliers d’Architecture
- **Bibliothèque & Lecteur unifié** : un seul `AbAudioPlayer` injecté partout (suppression du doublon dans `VlcPlayerDialog`), 3 vues enrichies (Détails, Cover, Liste), badges `ORIGINAL`/`OUTPUT`/`CLEAN`/`MASTER`/`ENHANCED`/`VERIFIED`/`FP`/`WM`, tags avant/après, métriques LUFS/TP/LRA/dB, liens inter-modules en 1 tap.
- **Presets enrichis** : préserver les 8 styles `UaoMasterStyle` et la chaîne protégée `MfthReferenceChain`, enrichir par genre/usage (Streaming, Podcast, Club, Vinyle, Broadcast, Voix, Cinéma, Acoustic) + import/export JSON + presets communautaires/personnalisés.
- **Paramètres universels** : unifier `OptionsScreen`, réglages IA/LLM, export, performance RAM/CPU/thermique, confidentialité/réseau local, thèmes et sauvegarde (exclusions backup corrigées) avec recherche instantanée.
- **20 thèmes sombres glacés (Icy Dark Themes)** : étendre `Theme.kt` de 14 → **20 thèmes sombres glacés distincts** respectant WCAG AA (contraste texte ≥ 4.5:1), sans hardcoding hex dans les Composables, tout en conservant une option claire accessible pour l’accessibilité si déjà utilisée.
- **Identité & À propos** : afficher `by MFTH Studio` (**orthographe exacte à confirmer avant Phase 11**), crédits existants (`Created by Mahmoud Zuine.`, `Developed by MFTH Studio.`, `MUSIC FROM THE HEART`, `Made in Morocco`, `© 2010–2026 MFTH Studio`), **versions/licences exactes** corrigées (Room v5, Jump3r, Concentus, Basic Pitch Apache-2.0, llama.cpp, 0 % Firebase/Gemini).
- **Icône d’application adaptative** : planifiée en Phase 11 via le skill `app-icon-generation` (aucune modification en Phase 0).
- **Wiki interne complet** : étendre `HelpWikiAboutScreen.kt` (13 → 30+ entrées couvrant chaque module, workflow 9 étapes, confidentialité/offline, GGUF/PrivateLM, plateformes LUFS, dépannage, glossaire Débutant/Technique, statuts honnêtes des moteurs natifs).

---

## 7. Matrice de Suivi Globale

| Fonctionnalité / Domaine | Statut actuel | Notes & Phases |
| :--- | :---: | :--- |
| Confidentialité offline strict & `LOCAL_SERVER` | **À corriger** | P0 : `SEC-01` à `SEC-05` (Phase 1) |
| Redirections HTTP, `testConnection`, backup rules | **À corriger** | P1 : `SEC-06` à `SEC-09` (Phase 1) |
| Conversion >96 kHz, 32f & downmix 5.1/7.1 ITU | **À corriger** | P0 : `AUD-01`, `AUD-02` (Phase 2) |
| Pondérations BS.1770-4, resampler unifié, LRA gating | **À corriger** | P1/P2 : `AUD-03` à `AUD-07` (Phase 2) |
| Propagation `CancellationException` (0 fallback cloud) | **À corriger** | P0 : `AI-01` (Phase 1) |
| `lowRamMode` adaptatif dans `AutopilotWorker` | **À corriger** | P1 : `AI-02` (Phase 2/3) |
| Config & mutex `LocalLlmRuntimeEngine` (GGUF) | **À enrichir** | P1 : `AI-03` (Phase 3) |
| Parsing structuré LLM → paramètres DSP | **À connecter** | P1 : `AI-04` (Phase 5) |
| Moteur de workflow unifié (Auto + Assisté + Batch + Hybride) | **Partiellement implémentée** | 6 moteurs existants à consolider (Phase 5) |
| Workflow interactif 9 étapes + pop-ups compact/détaillé | **À créer** | Basé sur `ProcessingCheckpointStore` & `ActiveJobOverlayBanner` (Phase 5/6) |
| Fusion Centre IA + Menu flottant contextuel | **Partiellement implémentée** | `FloatingSmartMenu` existe → fusionner & connecter (Phase 4) |
| Suppression boutons morts `AiCenterDialog:405,411,416` | **À corriger** | Connecter à la sélection de chaîne de routage (Phase 4) |
| Lecteur unique partagé (fixer `VlcPlayerDialog`) | **À corriger** | P1 : `AI-05` (Phase 7) |
| 2 espaces Bibliothèque / Studio + barres gestuelles | **À enrichir** | Simplifier le double header `MainActivity` (Phase 6) |
| Bibliothèque 3 vues (Détails/Cover/Liste) + badges | **Existe déjà** | À enrichir avec liens inter-modules & comparaisons (Phase 7) |
| Centre de comparaison Plateformes & Normes | **Partiellement implémentée** | `ReferenceProfiles.kt` existe → UI & simulation dédiées (Phase 8) |
| Analyse avancée & calculs transparents Léa | **Partiellement implémentée** | `LeaWorkflowEngine` & `AudioAnalyzer` → exposer partout (Phase 8) |
| Presets enrichis + import/export JSON | **Existe déjà** | 8 `UaoMasterStyle` → étendre catalogue & tags (Phase 9) |
| Paramètres universels unifiés & recherchables | **Partiellement implémentée** | `OptionsScreen` existe → regrouper réglages dispersés (Phase 9) |
| Fingerprinting FP1 Kotlin + façade unifiée | **Partiellement implémentée** | À tester vs `fpcalc` (Phase 10) |
| Watermark BPSK+HMAC unifié | **Existe déjà** | Unifier doublon `AudioWatermarker` & tests Android (Phase 10) |
| 20 thèmes sombres glacés + `by MFTH Studio` + icône | **À enrichir** | 14 thèmes actuels → 20 sombres glacés (Phase 11) |
| Wiki interne complet (30+ articles, infos à jour) | **À enrichir** | 13 entrées obsolètes → refonte complète (Phase 11) |
| Correction docs `AI_CONTEXT.md` & `HelpWikiAboutScreen` | **À corriger** | Aligner sur Room v5 & 0 % Firebase (Phase 11) |
| Validation réelle Galaxy A05s (2–32 Go RAM) | **À tester** | Hors conteneur sans émulateur (Phase 12) |

---

## 8. Plan d’Exécution Détaillé en 12 Phases

> Les corrections critiques **P0/P1** sont placées dès les **Phases 1 et 2** avant toute nouvelle fonctionnalité UI/IA.
> Un fichier de suivi d’avancement **`UAO_PHASE_STATUS.md`** sera créé dès la validation de la Phase 1 pour tracer l’état exact de chaque phase (`PENDING` / `IN_PROGRESS` / `VERIFIED` / `BLOCKED`), les tests exécutés et les écarts éventuels.

### Phase 1 — Sécurité, Confidentialité, Mode Hors Ligne & Annulation (P0/P1)
- **Objectif** : Rendre le mode hors ligne strict hermétique et éliminer tout fallback cloud après annulation.
- **Fonctionnalités / Correctifs** : `SEC-01` à `SEC-09`, `AI-01` (`runCatchingCancellable`), `network_security_config.xml` loopback-only, exclusions backup XML, opt-in consentement `false` par défaut, garde réseau unique `PrivacyNetworkGuard`.
- **Fichiers probables** : `AIRouter.kt`, `AIProviderManager.kt`, `AIFallbackManager.kt`, `MultiAiHttpClient.kt`, `AcoustIDClient.kt`, `UaoAiService.kt`, `SimpleModeEngine.kt`, `HybridAudioAiWorkflowEngine.kt`, `LocalLlmRuntimeEngine.kt`, `UaoBackgroundWork.kt`, `AndroidManifest.xml`, `res/xml/network_security_config.xml` (nouveau), `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`.
- **Dépendances** : Aucune (prérequis de toutes les phases suivantes).
- **Risques** : Blocage d’endpoints LAN/HTTP non prévus → mitigé par option explicite "Autoriser LAN RFC1918" + message clair.
- **Tests** : Suites offline strictes (MockWebServer), URL spoofing, cache après bascule offline, redirection 302, annulation coroutine.
- **Critères de succès / non-régression** : 0 requête externe en mode offline strict ; 0 appel distant après `cancel()` ; tests existants verts.
- **Estimation** : 1,5 à 2 jours · **Livrable** : `PrivacyNetworkGuard` + 100 % des correctifs P0 sécurité/annulation + `UAO_PHASE_STATUS.md`.

### Phase 2 — Moteur Audio, Conversion Haute Résolution & Adaptation Matérielle (P0/P1)
- **Objectif** : Garantir la fidélité audio professionnelle (≤384 kHz, 5.1/7.1, 24/32f, BS.1770-4) et supprimer toute limite RAM arbitraire.
- **Fonctionnalités / Correctifs** : `AUD-01` à `AUD-07`, `AI-02` (`AutopilotWorker` RAM-adaptatif), unifier `WindowedSincResampler` et `MultichannelDownmixer`, préserver erreurs de vérification post-export dans `UaoRepository`.
- **Fichiers probables** : `AudioProcessors.kt`, `OggOpusEncoder.kt`, `MediaDecoder.kt`, `AudioAnalyzer.kt`, `AudioQualityVerifier.kt`, `SettingsStore.kt`, `UaoRepository.kt`, `UaoBackgroundWork.kt`, `core/audio/WindowedSincResampler.kt` & `MultichannelDownmixer.kt` (nouveaux).
- **Dépendances** : Phase 1.
- **Risques** : Hausse temporaire de mémoire sur 24/32f / 192 kHz → contrôle disque/RAM avant traitement via `HardwareAdaptationEngine`.
- **Tests** : Sweeps aliasing 88,2/96/192 → 48 kHz, downmix 5.1/7.1, vecteurs BS.1770-4, EBU Tech 3342 LRA, export corrompu → `FAILED`, profils 4 Go vs 16 Go.
- **Critères de succès** : 0 clamp 96 kHz, 0 canal perdu au downmix, 0 erreur post-export avalée, intégrité SHA-256 intacte.
- **Estimation** : 2 à 2,5 jours · **Livrable** : Chaîne conversion/analyse consolidée et vérifiée.

### Phase 3 — Fiabilisation IA Locale (GGUF / PrivateLM) & Libération Mémoire
- **Objectif** : Connecter proprement tous les paramètres LLM, sécuriser le cycle de vie natif ARM64 et la détection GGUF.
- **Fonctionnalités / Correctifs** : `AI-03` (`runtimeMutex` sur `unloadModel`, lecture `general.file_type`, config sampling/threads/ctx, compatibilité via `HardwareAdaptationEngine`), test d’inférence locale enrichi, nettoyage auto des fichiers temporaires IA/audio.
- **Fichiers probables** : `LocalLlmRuntimeEngine.kt`, `ModelManagerScreen.kt`, `ModelLibraryDialog.kt`, `HardwareAdaptationEngine.kt`, `UaoStorageManager.kt`.
- **Dépendances** : Phases 1 et 2.
- **Risques** : Limitation des paramètres exposés par `third_party/llama.android` (à inspecter avant implémentation).
- **Tests** : Concurrence `load`/`generate`/`unload`, parsing binaire GGUF, déchargement mémoire idle, reprise/nettoyage temp.
- **Critères de succès** : Zéro crash concurrent, zéro fuite de temp files, diagnostic honnête ABI `arm64-v8a`.
- **Estimation** : 1,5 jour · **Livrable** : Runtime local GGUF stable et transparent.

### Phase 4 — Fusion du Centre de Commande IA & du Menu Flottant
- **Objectif** : Transformer l’IA en couche transversale accessible depuis tous les modules via un centre de commande unifié.
- **Fonctionnalités** : Fusionner `FloatingSmartMenu` + fonctions IA (chat, analyse, diagnostic, workflow, presets, clean/restore/master/convert/tags/covers/FP/WM/export/compare, calculs Léa, jobs, rapports) ; dédupliquer `AiCenterDialog` / `AiCenterPanel` / `AiStudioVaultDialog` ; câbler les 3 `AssistChip` de routage (`AiCenterDialog:405,411,416`).
- **Fichiers probables** : `FloatingSmartMenu.kt`, `AiCenterDialog.kt`, `AiCenterPanel.kt`, `AiStudioVaultDialog.kt`, `MainActivity.kt`, nouveau `ui/components/UnifiedAiCommandCenter.kt`.
- **Dépendances** : Phases 1 et 3.
- **Risques** : Surcharge visuelle sur petits écrans → conception en onglets compacts + panneau glissable non bloquant + touch targets ≥ 48 dp.
- **Tests** : Tests Compose UI navigation/actions/testTags, accessibilité 48 dp, contexte module transmis au chat IA.
- **Critères de succès** : 100 % des actions du centre commandent de vrais moteurs, zéro bouton vide `onClick = {}`.
- **Estimation** : 2,5 à 3 jours · **Livrable** : Centre de Commande IA & Menu Flottant unifié.

### Phase 5 — Consolidation des Workflows & Workflow Interactif en 9 Étapes
- **Objectif** : Unifier `Autopilot`, `DIN`, `Léa`, `Simple Mode`, `Hybrid IA` et `Batch` en un seul moteur orchestrant les 9 étapes interactives.
- **Fonctionnalités** : Modes Auto / Assisté / Hybride IA / Batch Album, parsing JSON borné (`AI-04`) de la réponse LLM vers DSP params, checkpoints atomiques conservés, reprise d’un job interrompu depuis n’importe quelle étape.
- **Fichiers probables** : `core/autopilot/UnifiedWorkflowEngine.kt` (nouveau), `AutopilotOrchestrator.kt`, `DINWorkflowEngine.kt`, `LeaWorkflowEngine.kt`, `HybridAudioAiWorkflowEngine.kt`, `SimpleModeEngine.kt`, `ProcessingCheckpointStore.kt`, `AutopilotAndDinScreens.kt`, `HybridWorkflowDialog.kt`.
- **Dépendances** : Phases 1, 2, 3 et 4.
- **Risques** : Régression sur les flux `DINWorkflowEngine` / `SimpleModeEngine` existants → conserver les adaptateurs de façade et tester les contrats actuels.
- **Tests** : Workflow 9 étapes complet en Auto & Assisté, reprise après interruption, JSON LLM invalide/hors bornes, Batch séquentiel Low-RAM.
- **Critères de succès** : Un seul cœur de workflow, zéro doublon métier, rapports complets générés.
- **Estimation** : 3 jours · **Livrable** : Moteur unifié 9 étapes + UI Assisté/Auto/Batch.

### Phase 6 — Refonte Ergonomique : Barres Gestuelles & Pop-ups de Progression
- **Objectif** : Rendre la navigation fluide entre Bibliothèque, Studio et IA tout en gagnant de l’espace vertical.
- **Fonctionnalités** : Remplacer la double barre empilée (`MainActivity:174-257`) par une **barre supérieure interactive compacte** (gestes tap/swipe) et une **barre inférieure interactive** (mini-lecteur + navigation adaptative Rail ≥600 dp) ; remplacer `ActiveJobOverlayBanner` par un **pop-up de progression compact / détaillé** (étape N/9, temps restant, RAM/thermique, pause/reprendre/annuler/ouvrir module).
- **Fichiers probables** : `MainActivity.kt`, `ui/components/InteractiveBars.kt` (nouveau), `ui/components/ProgressPopup.kt` (nouveau), `StudioComponents.kt`.
- **Dépendances** : Phases 4 et 5.
- **Risques** : Conflits de gestes avec le système Android (edge-to-edge / geste retour) → zones de swipe internes dédiées, `BackHandler` propres.
- **Tests** : Tests Compose `Compact` / `Medium` / `Expanded` (NavigationRail), rotation/fenêtre redimensionnée, interactions pop-up.
- **Critères de succès** : Gain d’espace écran net, 0 conflit gestuel, transition instantanée Bibliothèque ↔ Studio en gardant piste/position.
- **Estimation** : 2 jours · **Livrable** : Navigation gestuelle + pop-ups de progression.

### Phase 7 — Bibliothèque Enrichie, Lecteur Unifié & Liens Inter-Modules
- **Objectif** : Unifier la lecture audio et enrichir la navigation croisée entre Bibliothèque et Studio.
- **Fonctionnalités** : Injecter le seul `AbAudioPlayer` dans `VlcPlayerDialog` (`AI-05`), harmoniser les 4 surfaces lecteur, enrichir les 3 vues (Détails/Cover/Liste) avec historique éditions, comparaisons rapides et actions inter-modules (1 tap vers Analyser, Nettoyer, Master, Tags, Cover, FP, WM, Export). Début du découpage de `UaoViewModel.kt` / `LibraryScreen.kt` (extraire sous-contrôleurs).
- **Fichiers probables** : `VlcPlayerDialog.kt`, `LibraryScreen.kt`, `LibrarySubViews.kt`, `UaoUnifiedPlayer.kt`, `FloatingSmartPlayer.kt`, `V9SmartPlayerSheet.kt`, `UaoViewModel.kt`.
- **Dépendances** : Phase 6.
- **Risques** : Rupture d’état de file d’attente persistée → tests round-trip DataStore.
- **Tests** : 1 seule instance `AbAudioPlayer`, bascule entre vues, navigation croisée, tags & badges.
- **Critères de succès** : Zéro double lecture audio, file d’attente synchronisée sur tous les lecteurs.
- **Estimation** : 2 jours · **Livrable** : Lecteur unifié & Bibliothèque interconnectée.

### Phase 8 — Analyse Avancée, Comparaison Plateformes & Explications IA
- **Objectif** : Offrir un centre de diagnostic audio transparent et pédagogique.
- **Fonctionnalités** : Écran/onglet dédié **Comparaison Plateformes & Normes** (Spotify, Apple Music, YouTube, Tidal, Amazon Music, SoundCloud, Deezer, EBU R128, ATSC A/85) avec simulation de normalisation & alerte inter-sample clipping ; exposition visuelle des calculs Léa et explications contextuelles IA (Débutant / Technique) ; spectrogramme / dynamique enrichis.
- **Fichiers probables** : `ReferenceProfiles.kt`, `AnalyzeScreen.kt`, `CompareMetaFpWmScreens.kt`, `ui/screens/PlatformComparisonPanel.kt` (nouveau), `LeaWorkflowEngine.kt`.
- **Dépendances** : Phases 2 et 4.
- **Risques** : Confusion entre cibles officielles et mesurées par tiers → libellés explicites obligatoires.
- **Tests** : Calculs d’écarts LU/dBTP, rendu graphiques sans débordement, mode hors ligne.
- **Critères de succès** : Valeurs vérifiées et sourcées, explications compréhensibles, lien direct vers Mastering/Export.
- **Estimation** : 1,5 à 2 jours · **Livrable** : Centre Plateformes & Analyse enrichie.

### Phase 9 — Presets Enrichis & Paramètres Universels Unifiés
- **Objectif** : Centraliser l’intégralité des options de l’app et enrichir la bibliothèque de presets.
- **Fonctionnalités** : Étendre `UaoMasterStyle` / presets intégrés (genres, broadcast, podcast, club, voix, vinyle) + import/export JSON validé ; regrouper dans `OptionsScreen` (avec recherche) : Audio/Export (≤384 kHz, 32f), Performance RAM/CPU/Thermique, Confidentialité/Offline/LAN, IA/LLM/GGUF, Bibliothèque/Lecteur/Flottant, Thèmes, Sauvegarde.
- **Fichiers probables** : `MasteringStyles.kt`, `OptionsScreen.kt`, `ExportBatchPresetsReportsSettingsScreens.kt`, `SettingsStore.kt`.
- **Dépendances** : Phases 1, 2 et 3.
- **Risques** : Migration de clés DataStore → valeurs par défaut rétrocompatibles + test de reset.
- **Tests** : Import/export presets JSON, persistance de chaque réglage, recherche instantanée.
- **Critères de succès** : 100 % des réglages accessibles depuis un seul centre cohérent.
- **Estimation** : 1,5 jour · **Livrable** : Catalogue Presets étendu & Paramètres universels.

### Phase 10 — Consolidation Fingerprinting & Watermark
- **Objectif** : Supprimer les doublons et garantir une transparence totale sur les moteurs réels vs externes.
- **Fonctionnalités** : Façade `UnifiedFingerprintService` (`FP-02`), tests de référence FP1 & support streaming >120 s (`FP-01`), unification vers `WatermarkEngine` HMAC (`WM-01`) sans clamp 16..24, diagnostic clair des binaires non embarqués (`native_fpcalc`, `native_audiowmark`, `native_ffmpeg`).
- **Fichiers probables** : `ChromaprintPureEngine.kt`, `AudioProcessors.kt`, `WatermarkEngine.kt`, `EmbeddedComponentRegistry.kt`, `CompareMetaFpWmScreens.kt`.
- **Dépendances** : Phases 1 et 2.
- **Risques** : Changement de signature legacy FFT → conserver compatibilité de lecture d’historique Room (`fingerprint_history`).
- **Tests** : Vecteurs FP1, round-trip HMAC watermark (16/24/32f), détection de surcharge/overwrite.
- **Critères de succès** : Zéro doublon de code, statuts *Disponible / Intégré / Testé / Externe indisponible* exacts.
- **Estimation** : 1,5 jour · **Livrable** : Sous-systèmes FP & WM consolidés.

### Phase 11 — 20 Thèmes Sombres Glacés, Identité, Icône & Wiki Complet
- **Objectif** : Parfaire l’identité visuelle "by MFTH Studio" et mettre à jour toute la documentation interne.
- **Fonctionnalités** : 20 thèmes sombres glacés WCAG AA dans `Theme.kt` (`ThemeSwatchPicker` mis à jour) ; confirmation/application de `by MFTH Studio` dans À propos ; **nouvelle icône adaptative** via `app-icon-generation` ; refonte `HelpWikiAboutScreen.kt` (30+ articles, corrections `Room v5`, `0 % Firebase/Gemini`, guides workflow/offline/GGUF/plateformes/dépannage) ; sync `AI_CONTEXT.md` & retrait des vestiges (`libs.moshi.kotlin` après audit d’usage).
- **Fichiers probables** : `Theme.kt`, `Color.kt`, `ThemeSwatchPicker.kt`, `HelpWikiAboutScreen.kt`, `res/mipmap-*` / `res/drawable/ic_launcher_*`, `AI_CONTEXT.md`, `app/build.gradle.kts` (nettoyage vérifié).
- **Dépendances** : Phases 4 à 10 (le Wiki documente l’état final). Validation utilisateur sur l’orthographe `by MFTH Studio`.
- **Risques** : Contraste insuffisant sur nuances glacées → audit automatisé luminance/WCAG AA ≥ 4.5:1.
- **Tests** : Test contraste des 20 thèmes, compilation ressources icône, recherche Wiki.
- **Critères de succès** : 20 thèmes glacés lisibles, zéro doc obsolète, icône personnalisée prête.
- **Estimation** : 1,5 à 2 jours · **Livrable** : Design System glacé, Icône adaptative, Wiki v2.

### Phase 12 — Recette Finale, Performance & Matrice Appareils Réels
- **Objectif** : Valider l’ensemble sur build propre, tests complets et protocole de test physique multi-RAM.
- **Fonctionnalités** : Audit final `compile_applet`, exécution complète `./gradlew :app:testDebugUnitTest`, audit `backup_rules` / `network_security_config` / permissions Play, check-list manuelle sur **Samsung Galaxy A05s (Android 15, Snapdragon 680, 4 Go RAM, ARM64)** et profilage 2 Go → 32 Go.
- **Fichiers probables** : Tests additionnels `app/src/test/`, `UAO_PHASE_STATUS.md`, guide de recette.
- **Dépendances** : Phases 1 à 11.
- **Risques** : Absence d’émulateur/ADB dans le conteneur cloud → les validations `MediaCodec` AAC/MP3, `llama.cpp` GGUF réel et thermique doivent être **exécutées sur appareil physique par l’utilisateur** et tracées séparément.
- **Critères de succès** : 100 % des tests JVM verts, compilation APK propre, grille physique documentée.
- **Estimation** : 1 à 1,5 jour (hors temps de test physique) · **Livrable** : Version candidate prête à tester.

---

## 9. Dépendances, Priorités & Estimations Globales

| Priorité | Phases | Effort estimé | Chemin critique |
| :---: | :--- | :---: | :--- |
| **Critique (P0)** | Phase 1 (Sécurité/Offline/Annulation) + Phase 2 (Audio/SR/Downmix) | 3,5 – 4,5 jours | Bloquant avant toute autre évolution |
| **Haute (P1)** | Phase 3 (GGUF) → Phase 4 (Centre IA + Flottant) → Phase 5 (Workflow 9 étapes) → Phase 6 (Barres + Pop-ups) | 9 – 10 jours | Cœur de la valeur fonctionnelle & UX |
| **Moyenne (P1/P2)** | Phase 7 (Bibliothèque/Lecteur) + Phase 8 (Plateformes/Analyse) + Phase 9 (Presets/Options) + Phase 10 (FP/WM) | 6,5 – 7 jours | Parallélisables partiellement après Phase 6 |
| **Finition (P2)** | Phase 11 (20 thèmes, Icône, Wiki, Docs) + Phase 12 (Recette finale) | 2,5 – 3,5 jours | Après stabilisation fonctionnelle |
| **Total estimé** | **12 phases** | **~21,5 à 25 jours** de travail ingénieur | Incrémental, compilable & testable à chaque fin de phase |

---

## 10. Risques Majeurs & Mitigations

| Risque | Probabilité | Impact | Mitigation |
| :--- | :---: | :---: | :--- |
| Régression sur `UaoViewModel.kt` (2 523 l.) ou `UaoRepository.kt` (1 663 l.) | Haute | Élevé | Découpage incrémental + tests unitaires verrouillant les contrats existants avant chaque edit |
| OOM sur téléphones 2–4 Go RAM (Galaxy A05s) lors de 192 kHz / GGUF | Moyenne | Élevé | Streaming chunké adaptatif via `HardwareAdaptationEngine`, déchargement modèle idle, contrôle disque préalable |
| API `llama-android` limitant les paramètres de sampling (`temperature`, `topP`, etc.) | Moyenne | Moyen | Inspecter les signatures exactes avant Phase 3 ; n’exposer dans l’UI que les paramètres réellement branchés |
| Rupture de build GitHub / push (fichier APK volumineux ou `.git` absent) | Moyenne | Élevé | Garder `dist/` ignoré, ne pas commiter d’APK ; valider `compile_applet` après chaque phase |
| Divergence `ChromaprintPureEngine` vs `libchromaprint` sur AcoustID réel | Haute | Moyen | Tester avec échantillons de référence et indiquer honnêtement le statut tant que non validé live |
| Fatigue UI sur petits écrans (trop de contrôles) | Moyenne | Moyen | Respect strict des 48 dp, Mode Simple épuré, disclosure progressif en Mode Expert |

---

## 11. Stratégie de Tests Planifiée

1. **Tests unitaires & logique DSP (JVM)** : conversions 88,2/96/176,4/192/384 kHz, downmix 5.1/7.1 ITU, BS.1770-4, LRA gating relatif, resampler unifié, parsing JSON LLM, workflow 9 étapes, checksums SHA-256 non destructifs.
2. **Tests sécurité & offline (`MockWebServer`)** : `LOCAL_SERVER` à URL distante, spoofing `localhost`, cache après passage offline, redirections 302, `testConnection`/`discoverModels`/`probePrivateLmPorts`/`AcoustIDClient` hors ligne, `CancellationException` sans fallback cloud.
3. **Tests d’intégration & UI (Robolectric + Compose Test)** : `UaoDatabase` v5 migrations, `SettingsStore`, navigation Bibliothèque/Studio, barres gestuelles, pop-up de progression, `FloatingSmartMenu` fusionné, contraste des 20 thèmes, lecteur unique.
4. **Build & conformité Play** : `compile_applet`, zéro permission large de stockage (`PickVisualMedia`), vérification `backup_rules.xml` & `network_security_config.xml`.
5. **Matrice Appareils Réels (exécutée hors conteneur)** :
   - **Entrée de gamme (2–3 Go RAM)** : traitement séquentiel strict, chunks 512, avertissement GGUF lourd.
   - **Référence (Galaxy A05s · Android 15 · Snapdragon 680 · 4 Go RAM · ARM64)** : `MediaCodec` AAC/MP3, PrivateLM HTTP `127.0.0.1`, GGUF léger (Q4 ≤ 1B–1.5B), watermark scénarios 7–8, thermal throttling, kill/reprise `WorkManager`, fluidité Compose 60 Hz.
   - **Milieu / Haut de gamme (8–12 Go RAM)** : chunks 2048–4096, batch contrôlé, modèles GGUF plus grands.
   - **Flagship (16–32 Go RAM)** : pleine capacité sans bride artificielle (`lowRamMode` désactivé).

---

## 12. Critères de Succès Globaux

- **0 fuite réseau** en mode hors ligne strict et **0 fallback distant** après annulation utilisateur.
- **100 % des originaux préservés** (SHA-256 vérifié avant/après chaque traitement).
- **Fidélité audio complète** : 16–384 kHz, 16/24/32f, downmix 5.1/7.1 ITU, BS.1770-4, post-export honnête et vérifié.
- **1 seul moteur de workflow** (9 étapes, Auto/Assisté/Hybride/Batch) et **1 seul lecteur audio** partagé.
- **100 % des boutons visibles fonctionnels** (zéro dead-end UI).
- **20 thèmes sombres glacés WCAG AA**, icône adaptative personnalisée, Wiki complet à jour (`Room v5`, `0 % Firebase/Gemini`), mention `by MFTH Studio`.
- **100 % des tests JVM/Robolectric verts** + `compile_applet` réussi sans erreur.

---

## 13. Blocages Techniques & Limites Honnêtes

1. **Absence de `.git` dans le conteneur cloud** : impossible de faire `git fetch`/`git log` ou des commits directement ici ; la référence `ac76f9631015ea13434d377c0e89c3178b7bddce` est confirmée sur `origin/main` via `git ls-remote`.
2. **Absence d’émulateur Android et d’ADB** : les tests `MediaCodec` (AAC/M4A), `llama.cpp` GGUF réel sur Snapdragon 680, PrivateLM loopback Android 15 et profilage thermique/RAM ne peuvent pas être exécutés dans ce conteneur.
3. **Binaires natifs externes non embarqués** : `libchromaprint.so`/`fpcalc` (pas de toolchain NDK/CMake), `audiowmark` (GPL-3.0 + pas de NDK) et `ffmpeg` ne sont pas inclus dans l’APK.
4. **Architecture JNI `llama.cpp`** : compilée pour `arm64-v8a` uniquement (`third_party/llama.android/lib/build.gradle.kts`) — pas de LLM GGUF natif sur anciens appareils 32-bit `armeabi-v7a`.
5. **Compatibilité AcoustID réelle** : `ChromaprintPureEngine` est une ré-implémentation Kotlin FP1 non encore certifiée face au serveur live AcoustID avec `fpcalc`.
6. **Confirmations requises avant exécution** :
   - Validation globale de l’ordre des 12 phases (et des priorités P0/P1).
   - Confirmation de l’orthographe exacte **`by MFTH Studio`** pour la Phase 11.
   - Décision sur l’option **Réseau local LAN (RFC1918)** : désactivée par défaut en mode offline strict (recommandé) ou activable manuellement ?
