#!/system/bin/sh
# shellcheck shell=sh
# Installer hook for Magisk / KernelSU / APatch.
# This module intentionally contains NO system/ overlay and NO zygisk/ libraries
# to maintain zero mount and zero Zygote observer effect.

# shellcheck disable=SC2034
SKIPUNZIP=0

umask 022
ui_print "- Installing Android Overhead Meter Collector (zero-daemon, zero-mount)"
mkdir -p /data/adb/aom
chmod 0755 /data/adb/aom
if [ -n "${MODPATH:-}" ]; then
    chmod 0755 "$MODPATH/post-fs-data.sh" "$MODPATH/service.sh" "$MODPATH/boot-completed.sh" "$MODPATH/uninstall.sh" 2>/dev/null || true
    chmod 0644 "$MODPATH/common/aom_lib.sh" 2>/dev/null || true
fi
ui_print "- Ready. Reboot once to capture boot-phase metrics into /data/adb/aom/boot_snapshot.json"
