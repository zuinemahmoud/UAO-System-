#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# UAO System — Script de vérification / téléchargement des modèles au build
# ==============================================================================
# Règles :
#   - Ne jamais committer les gros poids de modèles dans Git.
#   - Vérifier SHA-256 de chaque fichier avant toute intégration dans l'APK.
#   - Respecter les licences de redistribution (ne JAMAIS redistribuer sans
#     acceptation explicite des licences Gemma / Llama 3.2 Community).
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ASSETS_DIR="${ROOT_DIR}/app/src/main/assets"
MODELS_CACHE="${MODELS_CACHE:-${ROOT_DIR}/.models_cache}"

# 1. Basic Pitch LiteRT (Apache 2.0) — DÉJÀ VÉRIFIÉ & EMBARQUÉ DANS L'APK
BP_FILE="${ASSETS_DIR}/basicpitch.tflite"
BP_SHA256="90114a9cc7e934582d8137531317c5e7faa27aae9b2a6462e9d9422e58522b9a"
BP_URL="https://huggingface.co/litert-community/Basic-Pitch-LiteRT/resolve/9301df7cfd61fd8220f4ee2d2d9b74d3b7e14e06/basicpitch.tflite"

compute_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    echo "unavailable"
  fi
}

echo "[UAO MODELS] Vérification de Basic Pitch LiteRT (Apache 2.0)..."
mkdir -p "${ASSETS_DIR}" "${MODELS_CACHE}"
if [[ -f "${BP_FILE}" ]]; then
  ACTUAL="$(compute_sha256 "${BP_FILE}")"
  if [[ "${ACTUAL}" != "${BP_SHA256}" ]]; then
    echo "[ERREUR] SHA-256 invalide pour basicpitch.tflite : ${ACTUAL}" >&2
    exit 1
  fi
  echo "[OK] basicpitch.tflite vérifié (${ACTUAL}, $(wc -c < "${BP_FILE}" | tr -d ' ') octets)."
else
  echo "[UAO MODELS] Téléchargement de basicpitch.tflite (commit pinned)..."
  curl -fL --retry 3 --connect-timeout 15 -o "${BP_FILE}.tmp" "${BP_URL}"
  ACTUAL="$(compute_sha256 "${BP_FILE}.tmp")"
  if [[ "${ACTUAL}" != "${BP_SHA256}" ]]; then
    rm -f "${BP_FILE}.tmp"
    echo "[ERREUR] SHA-256 invalide après téléchargement : ${ACTUAL}" >&2
    exit 1
  fi
  mv -f "${BP_FILE}.tmp" "${BP_FILE}"
  echo "[OK] basicpitch.tflite téléchargé et vérifié (${ACTUAL})."
fi

cat <<'EOF'

[UAO MODELS] Statut des modèles LLM optionnels (NON embarqués par défaut) :
  - gemma3_1b_q4        : [BLOQUÉ] Licence Gemma Terms of Use (dépôt Hugging Face à accès restreint / acceptation utilisateur requise) + runtime LiteRT-LM non intégré + SHA-256 non épinglé.
  - llama32_1b_q4       : [BLOQUÉ] Llama 3.2 Community License (dépôt Hugging Face restreint / attribution & redistribution encadrées) + SHA-256 non épinglé.
  - functiongemma_270m  : [BLOQUÉ] Format compatible LiteRT/GGUF vérifié & licence de redistribution à confirmer.
  - Alternatives libres (Apache 2.0, sans accès restreint) recommandées pour intégration ultérieure via llama.cpp GGUF :
      * SmolLM2-135M-Instruct (Q4_K_M, ~95 Mo) — Apache 2.0
      * SmolLM2-360M-Instruct (Q4_K_M, ~230 Mo) — Apache 2.0
      * Qwen2.5-0.5B-Instruct (Q4_K_M, ~398 Mo) — Apache 2.0
    (Renseigner des URLs exactes + empreintes SHA-256 vérifiées avant tout embarquement dans l'APK.)
EOF
