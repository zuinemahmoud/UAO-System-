#!/usr/bin/env bash
set -euo pipefail

# UAO System — Script de compilation APK / AAB reproductible (debug ou release)
# Génère dist/UAO.apk (debug) ou dist/UAO-release.apk (+ dist/UAO-release.aab avec --aab) et leurs empreintes SHA-256.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_DIR="${ROOT_DIR}/dist"
DOCS_DEST="${HOME}/storage/shared/Documents/UAO.apk"
DOWNLOADS_DIR="${HOME}/storage/shared/Download/UAO"
DOWNLOADS_DEST="${DOWNLOADS_DIR}/UAO.apk"

RUN_TESTS=1
LOW_RAM=0
BUILD_RELEASE=0
BUILD_AAB=0
COPY_TO_DOCS=0
COPY_TO_DOWNLOADS=0

usage() {
  cat <<'EOF'
Usage : bash scripts/build_apk.sh [options]

Options :
  --release            Compile en mode Release signé (génère dist/UAO-release.apk).
  --aab                Génère aussi le bundle Play Store (dist/UAO-release.aab, implique --release).
  --skip-tests         Ignore les tests unitaires JVM/Robolectric avant la compilation.
  --low-ram            Limite la mémoire Gradle (-Xmx1536m, --no-daemon, 2 workers) pour appareils modestes / Termux.
  --copy-to-downloads  Copie l'APK généré vers ~/storage/shared/Download/UAO/ si accessible.
  --copy-to-documents  Copie l'APK généré vers ~/storage/shared/Documents/UAO.apk si accessible.
  -h, --help           Affiche cette aide.
EOF
}

for arg in "$@"; do
  case "$arg" in
    --release) BUILD_RELEASE=1 ;;
    --aab)
      BUILD_RELEASE=1
      BUILD_AAB=1
      ;;
    --skip-tests) RUN_TESTS=0 ;;
    --low-ram) LOW_RAM=1 ;;
    --copy-to-downloads) COPY_TO_DOWNLOADS=1 ;;
    --copy-to-documents) COPY_TO_DOCS=1 ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Option inconnue : $arg" >&2
      usage >&2
      exit 2
      ;;
  esac
done

# Détection automatique de Termux pour copier vers Download/UAO/UAO.apk si le stockage est monté.
if [[ -n "${TERMUX_VERSION:-}" && -d "${HOME}/storage/shared/Download" ]]; then
  COPY_TO_DOWNLOADS=1
fi

cd "${ROOT_DIR}"

APP_VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "${ROOT_DIR}/app/build.gradle.kts" | head -n 1)"
APP_VERSION_CODE="$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' "${ROOT_DIR}/app/build.gradle.kts" | head -n 1)"
APP_VERSION_NAME="${APP_VERSION_NAME:-13.1.0}"
APP_VERSION_CODE="${APP_VERSION_CODE:-14}"
echo "[UAO] Version détectée : v${APP_VERSION_NAME} (Build ${APP_VERSION_CODE})"

if [[ ! -f "${ROOT_DIR}/gradlew" ]]; then
  echo "Erreur : gradlew introuvable dans ${ROOT_DIR}." >&2
  exit 1
fi
chmod +x "${ROOT_DIR}/gradlew" 2>/dev/null || true

if [[ -z "${ANDROID_SDK_ROOT:-}" && -z "${ANDROID_HOME:-}" ]]; then
  echo "Attention : ANDROID_SDK_ROOT / ANDROID_HOME non défini." >&2
  echo "Configurez le SDK Android (voir BUILD_ANDROID_TERMUX.md) avant de lancer la compilation." >&2
fi

if ! command -v java >/dev/null 2>&1; then
  echo "Erreur : Java (JDK 17/21 recommandé) introuvable." >&2
  exit 1
fi

# Ne jamais modifier un debug.keystore existant.
# Sur un clone neuf (hors AI Studio), génère un keystore de débogage standard s'il est absent.
if [[ ! -f "${ROOT_DIR}/debug.keystore" ]]; then
  if [[ -f "${ROOT_DIR}/debug.keystore.base64" ]] && command -v base64 >/dev/null 2>&1; then
    echo "[UAO] Restauration de debug.keystore depuis debug.keystore.base64..."
    base64 -d "${ROOT_DIR}/debug.keystore.base64" > "${ROOT_DIR}/debug.keystore"
  elif command -v keytool >/dev/null 2>&1; then
    echo "[UAO] Génération d'un debug.keystore local pour la signature de débogage..."
    keytool -genkeypair -v \
      -keystore "${ROOT_DIR}/debug.keystore" \
      -storepass android \
      -alias androiddebugkey \
      -keypass android \
      -keyalg RSA \
      -keysize 2048 \
      -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US"
  else
    echo "Erreur : debug.keystore absent et keytool introuvable." >&2
    exit 1
  fi
fi

# Configuration de la signature Release si demandée (--release / --aab)
if [[ "${BUILD_RELEASE}" -eq 1 ]]; then
  EFFECTIVE_KEYSTORE="${KEYSTORE_PATH:-${ROOT_DIR}/my-upload-key.jks}"
  if [[ -f "${EFFECTIVE_KEYSTORE}" && -n "${STORE_PASSWORD:-}" && -n "${KEY_PASSWORD:-}" ]]; then
    export KEYSTORE_PATH="${EFFECTIVE_KEYSTORE}"
    echo "[UAO] Signature Release avec le keystore configuré : ${KEYSTORE_PATH}"
  elif command -v keytool >/dev/null 2>&1; then
    CI_KEYSTORE_DIR="${ROOT_DIR}/.build-outputs"
    mkdir -p "${CI_KEYSTORE_DIR}"
    CI_KEYSTORE="${CI_KEYSTORE_DIR}/ci-upload-key.jks"
    CI_PASS="uaoCiRelease2026!"
    if [[ ! -f "${CI_KEYSTORE}" ]]; then
      echo "[UAO] Aucun secret RELEASE_KEYSTORE détecté — génération d'une clé upload CI dans ${CI_KEYSTORE}..."
      keytool -genkeypair -noprompt \
        -keystore "${CI_KEYSTORE}" \
        -storepass "${CI_PASS}" \
        -alias upload \
        -keypass "${CI_PASS}" \
        -keyalg RSA \
        -keysize 2048 \
        -validity 3650 \
        -dname "CN=UAO System Release,O=UAO Audio Studio,C=FR"
    fi
    export KEYSTORE_PATH="${CI_KEYSTORE}"
    export STORE_PASSWORD="${CI_PASS}"
    export KEY_PASSWORD="${CI_PASS}"
  else
    echo "Erreur : clé release introuvable et keytool indisponible." >&2
    exit 1
  fi
fi

# Vérification de l'actif offline obligatoire : Basic Pitch LiteRT (Apache 2.0)
BASIC_PITCH_ASSET="${ROOT_DIR}/app/src/main/assets/basicpitch.tflite"
BASIC_PITCH_EXPECTED_SHA256="90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a"
BASIC_PITCH_URL="https://huggingface.co/litert-community/Basic-Pitch-LiteRT/resolve/9301df7cfd61fd8220f4ee2d2d9b74d3b7e14e06/basicpitch.tflite"

compute_file_sha256() {
  local target="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$target" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$target" | awk '{print $1}'
  else
    echo "unknown"
  fi
}

echo "[UAO] Vérification de l'actif offline Basic Pitch (${BASIC_PITCH_ASSET})..."
if [[ ! -f "${BASIC_PITCH_ASSET}" || ! -s "${BASIC_PITCH_ASSET}" ]]; then
  echo "[UAO] Actif basicpitch.tflite absent ou vide. Téléchargement depuis Hugging Face (commit pinned)..."
  mkdir -p "$(dirname "${BASIC_PITCH_ASSET}")"
  TMP_BP="${BASIC_PITCH_ASSET}.tmp.$$"
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 3 --connect-timeout 15 -o "${TMP_BP}" "${BASIC_PITCH_URL}"
  elif command -v wget >/dev/null 2>&1; then
    wget -q -O "${TMP_BP}" "${BASIC_PITCH_URL}"
  else
    echo "Erreur : curl ou wget requis pour télécharger basicpitch.tflite." >&2
    exit 1
  fi
  BP_SHA="$(compute_file_sha256 "${TMP_BP}")"
  if [[ "${BP_SHA}" != "${BASIC_PITCH_EXPECTED_SHA256}" ]]; then
    echo "Erreur critique : SHA-256 invalide pour basicpitch.tflite téléchargé !" >&2
    echo "  Attendu : ${BASIC_PITCH_EXPECTED_SHA256}" >&2
    echo "  Obtenu  : ${BP_SHA}" >&2
    rm -f "${TMP_BP}"
    exit 1
  fi
  mv -f "${TMP_BP}" "${BASIC_PITCH_ASSET}"
  echo "[UAO] basicpitch.tflite téléchargé et vérifié avec succès (${BP_SHA})."
else
  BP_SHA="$(compute_file_sha256 "${BASIC_PITCH_ASSET}")"
  if [[ "${BP_SHA}" != "${BASIC_PITCH_EXPECTED_SHA256}" ]]; then
    echo "Erreur critique : SHA-256 invalide pour ${BASIC_PITCH_ASSET} !" >&2
    echo "  Attendu : ${BASIC_PITCH_EXPECTED_SHA256}" >&2
    echo "  Obtenu  : ${BP_SHA}" >&2
    exit 1
  fi
  echo "[UAO] Actif basicpitch.tflite présent et intègre (${BP_SHA})."
fi

GRADLE_ARGS=("--console=plain")
if [[ "${LOW_RAM}" -eq 1 ]]; then
  echo "[UAO] Mode mémoire réduite activé (--low-ram)."
  GRADLE_ARGS+=("--no-daemon" "--max-workers=2" "-Dorg.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8")
fi

if [[ "${RUN_TESTS}" -eq 1 ]]; then
  echo "[UAO] Exécution des tests unitaires (:app:testDebugUnitTest)..."
  ./gradlew :app:testDebugUnitTest "${GRADLE_ARGS[@]}"
fi

mkdir -p "${DIST_DIR}"

if [[ "${BUILD_RELEASE}" -eq 1 ]]; then
  APK_SOURCE="${ROOT_DIR}/app/build/outputs/apk/release/app-release.apk"
  APK_DEST="${DIST_DIR}/UAO-release.apk"
  SHA_DEST="${DIST_DIR}/UAO-release.apk.sha256"
  APK_FILENAME="UAO-release.apk"

  echo "[UAO] Compilation de l'APK Release (:app:assembleRelease)..."
  ./gradlew :app:assembleRelease "${GRADLE_ARGS[@]}"
else
  APK_SOURCE="${ROOT_DIR}/app/build/outputs/apk/debug/app-debug.apk"
  APK_DEST="${DIST_DIR}/UAO.apk"
  SHA_DEST="${DIST_DIR}/UAO.apk.sha256"
  APK_FILENAME="UAO.apk"

  echo "[UAO] Compilation de l'APK Debug (:app:assembleDebug)..."
  ./gradlew :app:assembleDebug "${GRADLE_ARGS[@]}"
fi

if [[ ! -s "${APK_SOURCE}" ]]; then
  echo "Erreur : APK introuvable ou vide : ${APK_SOURCE}" >&2
  exit 1
fi

if command -v unzip >/dev/null 2>&1; then
  echo "[UAO] Vérification de l'inclusion de basicpitch.tflite dans l'APK généré..."
  set +o pipefail
  HAS_BP="$(unzip -l "${APK_SOURCE}" | grep "assets/basicpitch.tflite" || true)"
  set -o pipefail
  if [[ -z "${HAS_BP}" ]]; then
    echo "Erreur critique : assets/basicpitch.tflite est absent de l'APK généré !" >&2
    exit 1
  fi
  echo "[UAO] Inclusion vérifiée : assets/basicpitch.tflite est bien présent dans l'APK."

  echo "[UAO] Vérification de la bibliothèque native LLM (lib/arm64-v8a/libai-chat.so)..."
  set +o pipefail
  HAS_LLAMA="$(unzip -l "${APK_SOURCE}" | grep "lib/arm64-v8a/libai-chat.so" || true)"
  set -o pipefail
  if [[ -z "${HAS_LLAMA}" ]]; then
    if [[ "${REQUIRE_NATIVE_LLM:-0}" == "1" ]]; then
      echo "Erreur critique : lib/arm64-v8a/libai-chat.so est absent de l'APK (REQUIRE_NATIVE_LLM=1) !" >&2
      exit 1
    else
      echo "Attention : lib/arm64-v8a/libai-chat.so absent (NDK/CMake non détecté). Les LLM GGUF locaux ne tourneront pas dans cet APK." >&2
    fi
  else
    echo "[UAO] Inclusion vérifiée : lib/arm64-v8a/libai-chat.so est présent dans l'APK."
  fi
fi

TMP_APK="$(mktemp "${DIST_DIR}/.${APK_FILENAME}.tmp.XXXXXX")"
trap 'rm -f "${TMP_APK}"' EXIT
cp -f "${APK_SOURCE}" "${TMP_APK}"
mv -f "${TMP_APK}" "${APK_DEST}"
chmod 0644 "${APK_DEST}"
trap - EXIT

APK_SHA256="$(compute_file_sha256 "${APK_DEST}")"
printf "%s  %s\n" "${APK_SHA256}" "${APK_FILENAME}" > "${SHA_DEST}"

APK_BYTES="$(wc -c < "${APK_DEST}" | tr -d ' ')"

echo ""
echo "[UAO] APK généré avec succès."
echo "  Chemin  : ${APK_DEST}"
echo "  Taille  : ${APK_BYTES} octets"
echo "  SHA-256 : ${APK_SHA256}"

if [[ "${BUILD_RELEASE}" -eq 1 ]]; then
  VER_APK_NAME="UAO-v${APP_VERSION_NAME}-release.apk"
  VER_APK_DEST="${DIST_DIR}/${VER_APK_NAME}"
  cp -f "${APK_DEST}" "${VER_APK_DEST}"
  printf "%s  %s\n" "${APK_SHA256}" "${VER_APK_NAME}" > "${VER_APK_DEST}.sha256"
  echo "  Version : ${VER_APK_DEST}"
fi

if [[ "${BUILD_AAB}" -eq 1 ]]; then
  AAB_SOURCE="${ROOT_DIR}/app/build/outputs/bundle/release/app-release.aab"
  AAB_DEST="${DIST_DIR}/UAO-release.aab"
  AAB_SHA_DEST="${DIST_DIR}/UAO-release.aab.sha256"

  echo "[UAO] Compilation du bundle Release (:app:bundleRelease)..."
  ./gradlew :app:bundleRelease "${GRADLE_ARGS[@]}"

  if [[ ! -s "${AAB_SOURCE}" ]]; then
    echo "Erreur : AAB introuvable ou vide : ${AAB_SOURCE}" >&2
    exit 1
  fi

  TMP_AAB="$(mktemp "${DIST_DIR}/.UAO-release.aab.tmp.XXXXXX")"
  trap 'rm -f "${TMP_AAB}"' EXIT
  cp -f "${AAB_SOURCE}" "${TMP_AAB}"
  mv -f "${TMP_AAB}" "${AAB_DEST}"
  chmod 0644 "${AAB_DEST}"
  trap - EXIT

  AAB_SHA256="$(compute_file_sha256 "${AAB_DEST}")"
  printf "%s  %s\n" "${AAB_SHA256}" "UAO-release.aab" > "${AAB_SHA_DEST}"
  AAB_BYTES="$(wc -c < "${AAB_DEST}" | tr -d ' ')"

  VER_AAB_NAME="UAO-v${APP_VERSION_NAME}-release.aab"
  VER_AAB_DEST="${DIST_DIR}/${VER_AAB_NAME}"
  cp -f "${AAB_DEST}" "${VER_AAB_DEST}"
  printf "%s  %s\n" "${AAB_SHA256}" "${VER_AAB_NAME}" > "${VER_AAB_DEST}.sha256"

  echo "[UAO] Bundle AAB généré avec succès."
  echo "  Chemin  : ${AAB_DEST}"
  echo "  Version : ${VER_AAB_DEST}"
  echo "  Taille  : ${AAB_BYTES} octets"
  echo "  SHA-256 : ${AAB_SHA256}"
fi

if [[ "${COPY_TO_DOWNLOADS}" -eq 1 ]]; then
  if [[ -d "${HOME}/storage/shared/Download" ]]; then
    mkdir -p "${DOWNLOADS_DIR}"
    TARGET_DL="${DOWNLOADS_DIR}/${APK_FILENAME}"
    cp -f "${APK_DEST}" "${TARGET_DL}.tmp"
    mv -f "${TARGET_DL}.tmp" "${TARGET_DL}"
    chmod 0644 "${TARGET_DL}"
    cp -f "${SHA_DEST}" "${TARGET_DL}.sha256"
    echo "  Copie   : ${TARGET_DL}"
  else
    echo "  Copie vers Download/UAO ignorée : ${HOME}/storage/shared/Download introuvable (exécutez termux-setup-storage)."
  fi
fi

if [[ "${COPY_TO_DOCS}" -eq 1 ]]; then
  if [[ -d "${HOME}/storage/shared/Documents" ]]; then
    TARGET_DOCS="${HOME}/storage/shared/Documents/${APK_FILENAME}"
    cp -f "${APK_DEST}" "${TARGET_DOCS}.tmp"
    mv -f "${TARGET_DOCS}.tmp" "${TARGET_DOCS}"
    chmod 0644 "${TARGET_DOCS}"
    cp -f "${SHA_DEST}" "${TARGET_DOCS}.sha256"
    echo "  Copie   : ${TARGET_DOCS}"
  else
    echo "  Copie vers Documents ignorée : ${HOME}/storage/shared/Documents introuvable (exécutez termux-setup-storage)."
  fi
fi
