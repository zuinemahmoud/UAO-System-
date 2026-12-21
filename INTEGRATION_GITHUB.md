# INTEGRATION_GITHUB.md — Intégration Android + Python dans `zuinemahmoud/UAO-System`

Ce guide explique comment intégrer l'application **Android native (Kotlin / Jetpack Compose)** dans le dépôt GitHub `zuinemahmoud/UAO-System` **sans modifier ni supprimer aucun fichier Python/Termux existant**.

---

## 1. Architecture cible cohérente (cohabitation intacte)

```text
UAO-System/
├── uao/                        # Moteur Python / Termux existant (INTACT)
├── tests/                      # Tests Python existants (INTACTS)
├── README.md                   # Documentation racine existante (à compléter d'un lien vers android/)
├── CAHIER_DES_CHARGES.md       # Cahier des charges racine existant
├── AI_CONTEXT.md               # Contexte racine existant
└── android/                    # Projet Android natif autonome (extrait de UAO-System-Android.zip)
    ├── app/
    │   ├── build.gradle.kts
    │   ├── proguard-rules.pro
    │   └── src/
    │       ├── main/           # Kotlin, Jetpack Compose, DSP, Room, DataStore, Manifest, ressources
    │       └── test/           # 15 tests unitaires JVM & Robolectric
    ├── gradle/
    ├── gradlew
    ├── build.gradle.kts
    ├── settings.gradle.kts
    ├── gradle.properties
    ├── .gitignore
    ├── .env.example
    ├── scripts/
    │   └── build_apk.sh        # Script reproductible -> dist/UAO.apk (+ copie Documents sous Termux)
    ├── BUILD_ANDROID_TERMUX.md
    ├── INTEGRATION_GITHUB.md
    ├── README.md
    ├── AI_CONTEXT.md
    └── CAHIER_DES_CHARGES.md
```

### Pourquoi un sous-dossier `android/` ?
- **Zéro écrasement** : les fichiers `uao/`, `README.md`, `.gitignore`, `CAHIER_DES_CHARGES.md` et `AI_CONTEXT.md` de la racine Python restent totalement intacts.
- **Compilation autonome** : `android/scripts/build_apk.sh` résout ses chemins depuis `SCRIPT_DIR` et fonctionne à l'identique dans `UAO-System/android/`.
- **Moteur Python préservé** : aucun fichier `uao/*.py` n'est déplacé, modifié ni remplacé. Les 12 modules audio natifs Kotlin fonctionnent en local dès l'installation de l'APK.

---

## 2. Intégration de l'archive ZIP dans `zuinemahmoud/UAO-System`

1. Récupérez `dist/UAO-System-Android.zip` depuis cet espace de travail AI Studio (téléchargement depuis l'explorateur de fichiers ou export du projet).
2. À la racine de votre clone local de `zuinemahmoud/UAO-System` :
   ```bash
   git checkout main
   unzip -q UAO-System-Android.zip -d .
   git status
   ```
   Vérifiez que **seul le nouveau dossier `android/`** est ajouté et qu'aucun fichier Python existant n'est modifié ou supprimé.
3. *(Hygiène sécurité avant push public)* :
   - L'archive exclut déjà `debug.keystore`, `debug.keystore.base64`, `.env`, `local.properties`, `build/`, `.gradle/` et `dist/`.
   - Si votre dépôt est **public**, vérifiez `android/app/google-services.json` et `android/app/src/main/res/values/firebase_applet_config.xml` (configuration client Firebase AI Logic) et remplacez-les par votre propre projet Firebase si souhaité. Notez que `MissingGoogleServicesStrategy.WARN` permet à Gradle de compiler même si `google-services.json` est retiré.
4. Validez et publiez manuellement depuis votre machine ou Termux :
   ```bash
   git add android/
   git commit -m "feat(android): add native Kotlin/Compose UAO System project in android/"
   git push origin main
   ```

---

## 3. Commande Termux unique (clone + compilation + copie dans `Documents`)

Une fois `android/` publié sur `main` et les prérequis SDK/JDK installés (voir `android/BUILD_ANDROID_TERMUX.md`) :

```bash
git clone https://github.com/zuinemahmoud/UAO-System.git ~/UAO-System && cd ~/UAO-System/android && bash scripts/build_apk.sh --low-ram --copy-to-documents
```

L'APK final sera placé dans :
- `~/UAO-System/android/dist/UAO.apk` (+ `.sha256`)
- `~/storage/shared/Documents/UAO.apk` (prêt à installer depuis l'application **Fichiers**)

*(Si le projet Android est poussé à la racine d'un dépôt séparé via le bouton GitHub d'AI Studio, utilisez `cd ~/UAO-System && bash scripts/build_apk.sh --low-ram --copy-to-documents`.)*

---

## 4. Transparence sur la publication GitHub
Cet espace AI Studio n'a pas de dépôt `.git` local ni d'identifiants d'écriture vers `zuinemahmoud/UAO-System`. Aucun commit ni push n'a été exécuté automatiquement ; le propriétaire conserve le contrôle complet de la publication.
