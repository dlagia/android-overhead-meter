#!/system/bin/sh
# shellcheck shell=sh
# Native KernelSU / APatch boot-completed hook. Records exact monotonic boot_completed_ms
# and exits immediately (zero background processes).

MODDIR="${0%/*}"
# shellcheck source=common/aom_lib.sh
. "$MODDIR/common/aom_lib.sh"

aom_read_state
BOOT_COMPLETED_MS=$(aom_uptime_ms)
aom_write_state "$POST_FS_MS" "$SERVICE_MS" "$BOOT_COMPLETED_MS"
aom_write_snapshot_json
