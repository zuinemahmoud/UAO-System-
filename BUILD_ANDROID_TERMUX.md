# BUILD_ANDROID_TERMUX.md — Compiler et installer UAO.apk

Guide de compilation reproductible pour **UAO System** (`versionName = 1.0`, `versionCode = 1`, `applicationId = com.aistudio.uaosystem.kqzmbx`).

---

## 1. Architecture réellement présente dans ce dépôt

- **Application Android native** : Kotlin + Jetpack Compose (Material 3), Gradle Kotlin DSL, Room, DataStore, `MediaExtractor` / `MediaCodec` / `MediaMuxer`, DSP streaming Kotlin pur (12 modules audio réels, sans écrans fictifs).
- **Permissions audio (confidentialité & conformité)** : aucun accès large au stockage (`READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`). L'application utilise **Android Storage Access Framework (SAF)** (`OpenMultipleDocuments` / `CreateDocument`) et le **Photo Picker** sans permission. Les originaux ne sont jamais modifiés ni écrasés.
- **Signature de débogage** : `debugConfig` dans `app/build.gradle.kts` utilise `debug.keystore` à la racine du projet. Sur un clone vierge, `scripts/build_apk.sh` génère un `debug.keystore` standard avec `keytool` (ou le restaure depuis `debug.keystore.base64` si présent), sans jamais écraser un `debug.keystore` existant.
- **Moteur Python (`uao/*.py`)** : les scripts Python/Termux de l'ancien dépôt GitHub (`zuinemahmoud/UAO-System`, commit `ac76f96`) ne sont **pas présents** dans cet espace Android AI Studio. Ils ne sont donc pas embarqués via Chaquopy ici. Le moteur DSP Android natif couvre les 12 modules en Kotlin pur.

---

## 2. Prérequis sur Android (Termux)

> **Transparence technique importante** : ce projet cible `compileSdk = 37` et `targetSdk = 37` avec Jetpack Compose et AGP moderne. Sur certains téléphones ARM64 via Termux, l'exécutable `aapt2` fourni par Google pour x86_64 peut nécessiter une version ARM64 compatible, et Gradle consomme beaucoup de RAM (au moins 4–6 Go recommandés). La compilation sur un poste Linux/macOS/Windows ou via GitHub Actions reste la voie la plus fiable si Termux bloque sur `aapt2` ou la mémoire.

Dans Termux :
```bash
pkg update -y && pkg upgrade -y
pkg install -y git openjdk-17 wget unzip aapt2
termux-setup-storage
```

Installez ensuite les outils SDK Android (`cmdline-tools`, `platform-tools`, `platforms;android-37`, `build-tools`), exportez `ANDROID_SDK_ROOT` et `ANDROID_HOME` vers le répertoire SDK, et acceptez les licences (`sdkmanager --licenses`).

*(Sur PC / CI Linux, seuls JDK 17 et Android SDK avec `platforms;android-37` sont requis.)*

---

## 3. Commande Termux unique pour récupérer, compiler et copier dans `Documents`

**Si `android/` est intégré dans `zuinemahmoud/UAO-System` (architecture recommandée, voir `INTEGRATION_GITHUB.md`) :**
```bash
git clone https://github.com/zuinemahmoud/UAO-System.git ~/UAO-System && cd ~/UAO-System/android && bash scripts/build_apk.sh --low-ram --copy-to-documents
```

**Si le projet Android est à la racine du dépôt cloné :**
```bash
cd ~/UAO-System && bash scripts/build_apk.sh --low-ram --copy-to-documents
```

Options disponibles :
- `--low-ram` : force `--no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1536m` pour limiter la consommation RAM sur téléphone.
- `--skip-tests` : saute `./gradlew :app:testDebugUnitTest` (utile uniquement pour accélérer un rebuild sur appareil modeste).
- `--copy-to-documents` : copie l'APK vérifié vers `~/storage/shared/Documents/UAO.apk` (détection automatique également active sous Termux si `~/storage/shared/Documents` existe).

---

## 4. Emplacements produits

| Fichier | Emplacement |
|---------|-------------|
| APK Gradle brut | `app/build/outputs/apk/debug/app-debug.apk` |
| APK reproductible | `dist/UAO.apk` |
| Empreinte SHA-256 | `dist/UAO.apk.sha256` |
| Copie Termux (téléphone) | `~/storage/shared/Documents/UAO.apk` |

---

## 5. Installation sur Android depuis `Documents`

1. Ouvrez l'application **Fichiers** (ou **Mes fichiers**) sur votre téléphone.
2. Allez dans **Stockage interne → Documents**.
3. Appuyez sur **`UAO.apk`**.
4. Si Android le demande la première fois, autorisez **Installer des applications inconnues** pour le gestionnaire de fichiers.
5. Confirmez **Installer**, puis ouvrez **UAO System**.

---

## 6. Synchroniser ce projet vers GitHub (`zuinemahmoud/UAO-System`)

L'environnement AI Studio ne dispose pas d'un dépôt `.git` connecté ni des identifiants d'écriture vers GitHub. Utilisez le bouton **GitHub** d'AI Studio pour exporter/pousser cette version Android vers votre dépôt `zuinemahmoud/UAO-System`.
