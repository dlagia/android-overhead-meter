#!/system/bin/sh
# shellcheck shell=sh
# Runs in post-fs-data (blocking stage). Kept ultra-fast (~2-5 ms) and exits immediately.

MODDIR="${0%/*}"
# shellcheck source=common/aom_lib.sh
. "$MODDIR/common/aom_lib.sh"

now_ms=$(aom_uptime_ms)
aom_write_state "$now_ms" "null" "null"
aom_write_snapshot_json
