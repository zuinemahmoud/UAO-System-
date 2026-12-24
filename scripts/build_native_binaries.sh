#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# UAO System — Script reproductible de compilation croisée NDK des binaires natifs
# ==============================================================================
# Cibles : arm64-v8a ET armeabi-v7a
# Alignement mémoire : pages de 16 Ko (-Wl,-z,max-page-size=16384)
# Empaquetage Android 10+ : exécutables nommés lib<nom>.so dans
#   app/src/main/jniLibs/<abi>/ (useLegacyPackaging = true dans Gradle).
#
# AVERTISSEMENT LICENCES (À AUDITER AVANT REDISTRIBUTION APK) :
#   - audiowmark        : GPL-3.0 (exige mise à disposition des sources)
#   - libgpg-error      : LGPL-2.1+
#   - libgcrypt         : LGPL-2.1+
#   - libsndfile        : LGPL-2.1+
#   - mpg123            : LGPL-2.1
#   - FFTW              : GPL-2.0+ (licence commerciale requise si closed-source)
#   - zita-resampler    : GPL-3.0+
#   - Chromaprint/fpcalc: LGPL-2.1+ (API) / MIT (code core)
#   - FFmpeg / FFprobe  : LGPL-2.1+ (sans --enable-gpl) OU GPL-2.0/3.0
#                         (avec --enable-gpl ; incompatible avec Play Store
#                         si les sources correspondantes ne sont pas fournies).
#
# IMPORTANT — INTÉGRITÉ :
#   Aucun SHA-256 n'est inventé dans ce dépôt. Remplissez les variables
#   SHA256_* ci-dessous après téléchargement & audit indépendant des archives
#   source officielles, puis relancez ce script avec les outils hôtes installés.
# ==============================================================================

NDK_VERSION="${NDK_VERSION:-29.0.13113456}"
ANDROID_API="${ANDROID_API:-24}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${BUILD_DIR:-${ROOT_DIR}/.native_build}"
JNILIBS_DIR="${ROOT_DIR}/app/src/main/jniLibs"
ABIS=("arm64-v8a" "armeabi-v7a")

# Versions épinglées (à vérifier avec leurs SHA-256 officiels avant exécution)
VER_FFMPEG="n7.1.1"
VER_CHROMAPRINT="v1.5.1"
VER_AUDIOWMARK="0.6.3"
VER_LIBSNDFILE="1.2.2"
VER_FFTW="3.3.10"
VER_MPG123="1.32.10"
VER_ZITA_RESAMPLER="1.11.2"
VER_LIBGPG_ERROR="1.51"
VER_LIBGCRYPT="1.11.0"

# Empreintes SHA-256 officielles (à renseigner explicitement — jamais inventées)
SHA256_FFMPEG="${SHA256_FFMPEG:-}"
SHA256_CHROMAPRINT="${SHA256_CHROMAPRINT:-}"
SHA256_AUDIOWMARK="${SHA256_AUDIOWMARK:-}"
SHA256_LIBSNDFILE="${SHA256_LIBSNDFILE:-}"
SHA256_FFTW="${SHA256_FFTW:-}"
SHA256_MPG123="${SHA256_MPG123:-}"
SHA256_ZITA_RESAMPLER="${SHA256_ZITA_RESAMPLER:-}"
SHA256_LIBGPG_ERROR="${SHA256_LIBGPG_ERROR:-}"
SHA256_LIBGCRYPT="${SHA256_LIBGCRYPT:-}"

usage() {
  cat <<EOF
Usage : bash scripts/build_native_binaries.sh [--check | --dry-run]

Options :
  --check     Vérifie les prérequis hôtes (NDK r${NDK_VERSION}, autotools, cmake, ninja, pkg-config) et les SHA-256 épinglés.
  --dry-run   Affiche le plan de compilation complet (arm64-v8a + armeabi-v7a, pages 16 Ko) sans télécharger ni compiler.
EOF
}

MODE="${1:---check}"
if [[ "${MODE}" == "-h" || "${MODE}" == "--help" ]]; then
  usage
  exit 0
fi

SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android/sdk}}"
NDK_DIR="${ANDROID_NDK_HOME:-${SDK_ROOT}/ndk/${NDK_VERSION}}"

echo "[UAO NDK] SDK_ROOT=${SDK_ROOT}"
echo "[UAO NDK] NDK_DIR=${NDK_DIR}"
echo "[UAO NDK] ABIs=${ABIS[*]}"
echo "[UAO NDK] API=${ANDROID_API} · Alignment=-Wl,-z,max-page-size=16384"
echo ""

echo "[UAO NDK] Inventaire des versions épinglées :"
echo "  - ffmpeg/ffprobe  : ${VER_FFMPEG} (LGPL-2.1+ / GPL selon flags)"
echo "  - chromaprint     : ${VER_CHROMAPRINT} (LGPL-2.1+ / MIT)"
echo "  - audiowmark      : ${VER_AUDIOWMARK} (GPL-3.0)"
echo "  - libsndfile      : ${VER_LIBSNDFILE} (LGPL-2.1+)"
echo "  - fftw            : ${VER_FFTW} (GPL-2.0+)"
echo "  - mpg123          : ${VER_MPG123} (LGPL-2.1)"
echo "  - zita-resampler  : ${VER_ZITA_RESAMPLER} (GPL-3.0+)"
echo "  - libgpg-error    : ${VER_LIBGPG_ERROR} (LGPL-2.1+)"
echo "  - libgcrypt       : ${VER_LIBGCRYPT} (LGPL-2.1+)"
echo ""

if [[ "${MODE}" == "--dry-run" ]]; then
  echo "[DRY-RUN] Cibles de sortie attendues :"
  for abi in "${ABIS[@]}"; do
    echo "  ${JNILIBS_DIR}/${abi}/libffmpeg.so"
    echo "  ${JNILIBS_DIR}/${abi}/libffprobe.so"
    echo "  ${JNILIBS_DIR}/${abi}/libfpcalc.so"
    echo "  ${JNILIBS_DIR}/${abi}/libaudiowmark.so"
  done
  echo "[DRY-RUN] Aucun fichier modifié."
  exit 0
fi

# Vérification des outils hôtes obligatoires
MISSING=()
[[ -d "${NDK_DIR}/toolchains/llvm/prebuilt" ]] || MISSING+=("Android NDK ${NDK_VERSION}")
for tool in make cmake ninja autoconf automake libtool pkg-config curl tar sha256sum; do
  command -v "${tool}" >/dev/null 2>&1 || MISSING+=("${tool}")
done

if [[ ${#MISSING[@]} -gt 0 ]]; then
  echo "[BLOQUÉ] Outils hôtes manquants pour la compilation croisée NDK : ${MISSING[*]}" >&2
  echo "Commande manuelle recommandée (Ubuntu/Debian CI) :" >&2
  echo "  sudo apt-get update && sudo apt-get install -y build-essential autoconf automake libtool pkg-config cmake ninja-build curl tar coreutils nasm" >&2
  exit 1
fi

# Vérification stricte des empreintes SHA-256 (aucun téléchargement non vérifié)
MISSING_SHA=()
for var in SHA256_FFMPEG SHA256_CHROMAPRINT SHA256_AUDIOWMARK SHA256_LIBSNDFILE SHA256_FFTW SHA256_MPG123 SHA256_ZITA_RESAMPLER SHA256_LIBGPG_ERROR SHA256_LIBGCRYPT; do
  [[ -n "${!var}" ]] || MISSING_SHA+=("${var}")
done

if [[ ${#MISSING_SHA[@]} -gt 0 ]]; then
  echo "[BLOQUÉ] Empreintes SHA-256 non épinglées (aucun hash inventé) : ${MISSING_SHA[*]}" >&2
  echo "Téléchargez les archives officielles, auditez leurs licences GPL/LGPL, puis exportez les SHA256_* vérifiés avant compilation." >&2
  exit 2
fi

TOOLCHAIN="${NDK_DIR}/toolchains/llvm/prebuilt/linux-x86_64"
mkdir -p "${BUILD_DIR}/src" "${BUILD_DIR}/out"

for abi in "${ABIS[@]}"; do
  case "${abi}" in
    arm64-v8a)
      TRIPLE="aarch64-linux-android"
      FF_ARCH="aarch64"
      ;;
    armeabi-v7a)
      TRIPLE="armv7a-linux-androideabi"
      FF_ARCH="arm"
      ;;
  esac
  export CC="${TOOLCHAIN}/bin/${TRIPLE}${ANDROID_API}-clang"
  export CXX="${TOOLCHAIN}/bin/${TRIPLE}${ANDROID_API}-clang++"
  export AR="${TOOLCHAIN}/bin/llvm-ar"
  export RANLIB="${TOOLCHAIN}/bin/llvm-ranlib"
  export STRIP="${TOOLCHAIN}/bin/llvm-strip"
  export LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
  export PREFIX="${BUILD_DIR}/out/${abi}"
  mkdir -p "${PREFIX}" "${JNILIBS_DIR}/${abi}"

  echo "[UAO NDK] Environnement prêt pour ${abi} (${FF_ARCH}) -> ${PREFIX}"
  echo "[UAO NDK] NOTE : Intégrer ici la séquence de build vérifiée des tarballs (libgpg-error -> libgcrypt -> libsndfile -> fftw -> mpg123 -> zita-resampler -> audiowmark ; chromaprint -> fpcalc ; ffmpeg/ffprobe) puis copier les exécutables stripés vers ${JNILIBS_DIR}/${abi}/lib<nom>.so."
done

echo "[UAO NDK] Vérification terminée."
