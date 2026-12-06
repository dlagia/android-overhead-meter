#!/system/bin/sh
# shellcheck shell=sh
# Runs in late_start service stage. Records service_ms and (on managers without
# boot-completed.sh such as Magisk) performs a bounded wait for sys.boot_completed=1,
# then exits cleanly with zero resident daemon.

MODDIR="${0%/*}"
# shellcheck source=common/aom_lib.sh
. "$MODDIR/common/aom_lib.sh"

aom_read_state
SERVICE_MS=$(aom_uptime_ms)
aom_write_state "$POST_FS_MS" "$SERVICE_MS" "$BOOT_COMPLETED_MS"
aom_write_snapshot_json

# KernelSU and APatch invoke boot-completed.sh directly; Magisk needs a bounded fallback.
if [ ! -d /data/adb/ksu ] && [ ! -d /data/adb/ap ]; then
    i=0
    while [ "$i" -lt 90 ]; do
        bc=$(getprop sys.boot_completed 2>/dev/null)
        if [ "$bc" = "1" ]; then
            BOOT_COMPLETED_MS=$(aom_uptime_ms)
            aom_write_state "$POST_FS_MS" "$SERVICE_MS" "$BOOT_COMPLETED_MS"
            aom_write_snapshot_json
            break
        fi
        sleep 1
        i=$((i + 1))
    done
fi
