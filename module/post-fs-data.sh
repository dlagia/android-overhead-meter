#!/system/bin/sh
# shellcheck shell=sh
# Runs in post-fs-data (blocking stage). Kept ultra-fast (~2-5 ms) and exits immediately.

MODDIR="${0%/*}"
# shellcheck source=common/aom_lib.sh
. "$MODDIR/common/aom_lib.sh"

mkdir -p "$AOM_DIR"
chmod 0755 "$AOM_DIR"

now_ms=$(aom_uptime_ms)
cat > "$AOM_STATE.tmp.$$" <<EOF
POST_FS_MS=$now_ms
SERVICE_MS=null
BOOT_COMPLETED_MS=null
EOF
mv -f "$AOM_STATE.tmp.$$" "$AOM_STATE"
aom_write_snapshot_json
