#!/bin/sh
# shellcheck shell=sh
# Packages module/ into a flashable Magisk/KernelSU/APatch ZIP + SHA256 checksum.
set -eu

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${1:-$ROOT_DIR/dist}"
VERSION="$(grep '^version=' "$ROOT_DIR/module/module.prop" | cut -d'=' -f2)"
ZIP_NAME="aom-collector-${VERSION}.zip"

mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"
rm -f "$OUT_DIR/$ZIP_NAME" "$OUT_DIR/$ZIP_NAME.sha256"

(
    cd "$ROOT_DIR/module"
    zip -r -9 "$OUT_DIR/$ZIP_NAME" \
        module.prop \
        customize.sh \
        post-fs-data.sh \
        service.sh \
        boot-completed.sh \
        uninstall.sh \
        common/
)

(
    cd "$OUT_DIR"
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$ZIP_NAME" > "$ZIP_NAME.sha256"
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$ZIP_NAME" > "$ZIP_NAME.sha256"
    fi
)

printf 'Packaged: %s/%s\n' "$OUT_DIR" "$ZIP_NAME"
