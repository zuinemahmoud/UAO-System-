#!/usr/bin/env bash
set -euo pipefail

# UAO System — Script de compilation APK reproductible (debug)
# Génère dist/UAO.apk (+ empreinte SHA-256) et peut copier vers ~/storage/shared/Documents/UAO.apk sous Termux.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_DIR="${ROOT_DIR}/dist"
APK_SOURCE="${ROOT_DIR}/app/build/outputs/apk/debug/app-debug.apk"
APK_DEST="${DIST_DIR}/UAO.apk"
SHA_DEST="${DIST_DIR}/UAO.apk.sha256"
DOCS_DEST="${HOME}/storage/shared/Documents/UAO.apk"
DOWNLOADS_DIR="${HOME}/storage/shared/Download/UAO"
DOWNLOADS_DEST="${DOWNLOADS_DIR}/UAO.apk"

RUN_TESTS=1
LOW_RAM=0
COPY_TO_DOCS=0
COPY_TO_DOWNLOADS=0

usage() {
  cat <<'EOF'
Usage : bash scripts/build_apk.sh [options]

Options :
  --skip-tests         Ignore les tests unitaires JVM/Robolectric avant la compilation.
  --low-ram            Limite la mémoire Gradle (-Xmx1536m, --no-daemon, 2 workers) pour appareils modestes / Termux.
  --copy-to-downloads  Copie dist/UAO.apk vers ~/storage/shared/Download/UAO/UAO.apk si accessible.
  --copy-to-documents  Copie dist/UAO.apk vers ~/storage/shared/Documents/UAO.apk si accessible.
  -h, --help           Affiche cette aide.
EOF
}

for arg in "$@"; do
  case "$arg" in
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
  echo "Erreur : Java (JDK 17 recommandé) introuvable." >&2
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

GRADLE_ARGS=("--console=plain")
if [[ "${LOW_RAM}" -eq 1 ]]; then
  echo "[UAO] Mode mémoire réduite activé (--low-ram)."
  GRADLE_ARGS+=("--no-daemon" "--max-workers=2" "-Dorg.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8")
fi

if [[ "${RUN_TESTS}" -eq 1 ]]; then
  echo "[UAO] Exécution des tests unitaires (:app:testDebugUnitTest)..."
  ./gradlew :app:testDebugUnitTest "${GRADLE_ARGS[@]}"
fi

echo "[UAO] Compilation de l'APK debug (:app:assembleDebug)..."
./gradlew :app:assembleDebug "${GRADLE_ARGS[@]}"

if [[ ! -s "${APK_SOURCE}" ]]; then
  echo "Erreur : APK introuvable ou vide : ${APK_SOURCE}" >&2
  exit 1
fi

mkdir -p "${DIST_DIR}"
TMP_APK="$(mktemp "${DIST_DIR}/.UAO.apk.tmp.XXXXXX")"
trap 'rm -f "${TMP_APK}"' EXIT
cp -f "${APK_SOURCE}" "${TMP_APK}"
mv -f "${TMP_APK}" "${APK_DEST}"
chmod 0644 "${APK_DEST}"
trap - EXIT

if command -v sha256sum >/dev/null 2>&1; then
  APK_SHA256="$(sha256sum "${APK_DEST}" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
  APK_SHA256="$(shasum -a 256 "${APK_DEST}" | awk '{print $1}')"
else
  APK_SHA256="unavailable"
fi
printf "%s  %s\n" "${APK_SHA256}" "UAO.apk" > "${SHA_DEST}"

APK_BYTES="$(wc -c < "${APK_DEST}" | tr -d ' ')"

echo ""
echo "[UAO] APK généré avec succès."
echo "  Chemin  : ${APK_DEST}"
echo "  Taille  : ${APK_BYTES} octets"
echo "  SHA-256 : ${APK_SHA256}"

if [[ "${COPY_TO_DOWNLOADS}" -eq 1 ]]; then
  if [[ -d "${HOME}/storage/shared/Download" ]]; then
    mkdir -p "${DOWNLOADS_DIR}"
    cp -f "${APK_DEST}" "${DOWNLOADS_DEST}.tmp"
    mv -f "${DOWNLOADS_DEST}.tmp" "${DOWNLOADS_DEST}"
    chmod 0644 "${DOWNLOADS_DEST}"
    cp -f "${SHA_DEST}" "${DOWNLOADS_DEST}.sha256"
    echo "  Copie   : ${DOWNLOADS_DEST}"
  else
    echo "  Copie vers Download/UAO ignorée : ${HOME}/storage/shared/Download introuvable (exécutez termux-setup-storage)."
  fi
fi

if [[ "${COPY_TO_DOCS}" -eq 1 ]]; then
  if [[ -d "${HOME}/storage/shared/Documents" ]]; then
    cp -f "${APK_DEST}" "${DOCS_DEST}.tmp"
    mv -f "${DOCS_DEST}.tmp" "${DOCS_DEST}"
    chmod 0644 "${DOCS_DEST}"
    cp -f "${SHA_DEST}" "${DOCS_DEST}.sha256"
    echo "  Copie   : ${DOCS_DEST}"
  else
    echo "  Copie vers Documents ignorée : ${HOME}/storage/shared/Documents introuvable (exécutez termux-setup-storage)."
  fi
fi
