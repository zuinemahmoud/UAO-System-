#!/usr/bin/env bash
set -euo pipefail

# UAO System — Crée une archive ZIP propre du projet Android natif,
# structurée sous android/ pour s'intégrer dans zuinemahmoud/UAO-System
# sans modifier ni supprimer aucun fichier Python existant.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_DIR="${ROOT_DIR}/dist"
OUT_ZIP="${DIST_DIR}/UAO-System-Android.zip"
OUT_SHA="${DIST_DIR}/UAO-System-Android.zip.sha256"

if ! command -v python3 >/dev/null 2>&1; then
  echo "Erreur : python3 est requis pour générer l'archive ZIP." >&2
  exit 1
fi

mkdir -p "${DIST_DIR}"

python3 - "${ROOT_DIR}" "${OUT_ZIP}" "${OUT_SHA}" <<'PY'
import hashlib
import os
import sys
import zipfile
from pathlib import Path

root_dir = Path(sys.argv[1]).resolve()
out_zip = Path(sys.argv[2]).resolve()
out_sha = Path(sys.argv[3]).resolve()
tmp_zip = out_zip.with_suffix(".zip.tmp")

EXCLUDED_DIRS = {
    ".git",
    ".github",
    ".gradle",
    ".kotlin",
    ".idea",
    ".build-outputs",
    ".android-preview",
    "build",
    "dist",
    "captures",
    ".externalNativeBuild",
    ".cxx",
    "__pycache__",
}

EXCLUDED_FILES = {
    ".env",
    "local.properties",
    "debug.keystore",
    "debug.keystore.base64",
    "my-upload-key.jks",
    "metadata.json",
    ".DS_Store",
}

EXCLUDED_SUFFIXES = (".iml", ".jks", ".keystore", ".apk", ".aab")

count = 0
with zipfile.ZipFile(tmp_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
    for dirpath, dirnames, filenames in os.walk(root_dir):
        rel_dir = Path(dirpath).relative_to(root_dir)
        # Filtre les dossiers exclus en place pour éviter de les parcourir
        dirnames[:] = sorted(d for d in dirnames if d not in EXCLUDED_DIRS)

        for fname in sorted(filenames):
            if fname in EXCLUDED_FILES or fname.endswith(EXCLUDED_SUFFIXES):
                continue
            fpath = Path(dirpath) / fname
            if fpath.is_symlink():
                continue
            rel_path = fpath.relative_to(root_dir)
            arcname = f"android/{rel_path.as_posix()}"
            info = zipfile.ZipInfo.from_file(fpath, arcname)
            info.compress_type = zipfile.ZIP_DEFLATED
            # Préserve les bits d'exécution pour gradlew et les scripts shell
            if fname == "gradlew" or fname.endswith(".sh"):
                info.external_attr = 0o100755 << 16
            else:
                info.external_attr = 0o100644 << 16
            with fpath.open("rb") as fh:
                zf.writestr(info, fh.read())
            count += 1

os.replace(tmp_zip, out_zip)
os.chmod(out_zip, 0o644)

# Vérification d'intégrité de l'archive ZIP
with zipfile.ZipFile(out_zip, "r") as zf:
    bad = zf.testzip()
    if bad is not None:
        raise RuntimeError(f"Archive corrompue : entrée défectueuse {bad}")

sha = hashlib.sha256()
with out_zip.open("rb") as fh:
    for chunk in iter(lambda: fh.read(65536), b""):
        sha.update(chunk)
digest = sha.hexdigest()
out_sha.write_text(f"{digest}  {out_zip.name}\n", encoding="utf-8")

size = out_zip.stat().st_size
print(f"[UAO] Archive ZIP prête et vérifiée.")
print(f"  Chemin   : {out_zip}")
print(f"  Entrées  : {count} fichiers sous android/")
print(f"  Taille   : {size} octets")
print(f"  SHA-256  : {digest}")
PY
