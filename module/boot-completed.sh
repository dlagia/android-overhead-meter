#!/system/bin/sh
# shellcheck shell=sh
# Native KernelSU / APatch boot-completed hook. Records exact monotonic boot_completed_ms
# and exits immediately (zero background processes).

MODDIR="${0%/*}"
# shellcheck source=common/aom_lib.sh
. "$MODDIR/common/aom_lib.sh"

mkdir -p "$AOM_DIR"
POST_FS_MS="null"
SERVICE_MS="null"
if [ -f "$AOM_STATE" ]; then
    # shellcheck disable=SC1090
    . "$AOM_STATE"
fi

BOOT_COMPLETED_MS=$(aom_uptime_ms)
cat > "$AOM_STATE.tmp.$$" <<EOF
POST_FS_MS=$POST_FS_MS
SERVICE_MS=$SERVICE_MS
BOOT_COMPLETED_MS=$BOOT_COMPLETED_MS
EOF
mv -f "$AOM_STATE.tmp.$$" "$AOM_STATE"
aom_write_snapshot_json
