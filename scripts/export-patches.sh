#!/usr/bin/env bash
# RetroDrome - Export Feature Commits to patches/
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
PATCH_DIR="${ROOT_DIR}/patches"

cd "${ROOT_DIR}"

BASE_REF="${1:-upstream/dev}"

echo "==> Exporting app patches from ${BASE_REF}..HEAD into ${PATCH_DIR}..."
mkdir -p "${PATCH_DIR}"
rm -f "${PATCH_DIR}"/*.patch

# Exclude fork-only meta files so patches apply cleanly onto upstream updates
git format-patch -o "${PATCH_DIR}" "${BASE_REF}..HEAD" -- . \
  ':!patches' \
  ':!README.md' \
  ':!AGENTS.md' \
  ':!INSTRUCTIONS.md' \
  ':!CONTRIBUTING.md' \
  ':!FAQ.md' \
  ':!scripts' \
  ':!.github' \
  ':!ci_signing_setup.sh' \
  ':!.gitignore'

for p in "${PATCH_DIR}"/*.patch; do
  [ -e "$p" ] || continue
  if ! grep -q '^diff --git' "$p"; then
    rm -f "$p"
  fi
done

idx=1
for p in "${PATCH_DIR}"/*.patch; do
  [ -e "$p" ] || continue
  base="$(basename "$p")"
  suffix="${base#*-}"
  new_name="$(printf '%04d-%s' "$idx" "$suffix")"
  if [ "$base" != "$new_name" ]; then
    mv -f "$p" "${PATCH_DIR}/${new_name}"
  fi
  idx=$((idx + 1))
done

echo "==> Successfully exported $(ls -1 "${PATCH_DIR}"/*.patch 2>/dev/null | wc -l) patch(es):"
ls -1 "${PATCH_DIR}"/*.patch || true
