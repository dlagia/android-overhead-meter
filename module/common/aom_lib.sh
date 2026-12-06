#!/system/bin/sh
# shellcheck shell=sh
# Shared POSIX-sh helper library for aom-collector (zero external dependencies).

umask 022

AOM_DIR="/data/adb/aom"
AOM_STATE="$AOM_DIR/state.env"
AOM_JSON="$AOM_DIR/boot_snapshot.json"

aom_sanitize_num_or_null() {
    case "$1" in
        null) printf '%s' "null" ;;
        *[!0-9]*|"") printf '%s' "null" ;;
        *) printf '%s' "$1" ;;
    esac
}

aom_read_state() {
    POST_FS_MS="null"
    SERVICE_MS="null"
    BOOT_COMPLETED_MS="null"
    if [ ! -f "$AOM_STATE" ]; then
        return
    fi
    while IFS='=' read -r k v; do
        case "$k" in
            POST_FS_MS) POST_FS_MS=$(aom_sanitize_num_or_null "$v") ;;
            SERVICE_MS) SERVICE_MS=$(aom_sanitize_num_or_null "$v") ;;
            BOOT_COMPLETED_MS) BOOT_COMPLETED_MS=$(aom_sanitize_num_or_null "$v") ;;
        esac
    done < "$AOM_STATE"
}

aom_write_state() {
    mkdir -p "$AOM_DIR"
    chmod 0755 "$AOM_DIR"
    p_ms=$(aom_sanitize_num_or_null "$1")
    s_ms=$(aom_sanitize_num_or_null "$2")
    b_ms=$(aom_sanitize_num_or_null "$3")
    tmp_state="$AOM_STATE.tmp.$$"
    cat > "$tmp_state" <<EOF
POST_FS_MS=$p_ms
SERVICE_MS=$s_ms
BOOT_COMPLETED_MS=$b_ms
EOF
    chmod 0644 "$tmp_state"
    mv -f "$tmp_state" "$AOM_STATE"
}

aom_uptime_ms() {
    # /proc/uptime format: "<seconds>.<centiseconds> <idle>"
    # Pure POSIX integer conversion without bc/awk/float dependencies.
    if [ ! -r /proc/uptime ]; then
        printf '%s' "0"
        return
    fi
    IFS=' ' read -r up_raw _ < /proc/uptime
    sec="${up_raw%%.*}"
    frac="${up_raw#*.}"
    [ -z "$sec" ] && sec=0
    case "$frac" in
        [0-9]) frac="${frac}00" ;;
        [0-9][0-9]) frac="${frac}0" ;;
        *) frac="0" ;;
    esac
    # Strip leading zeros safely before arithmetic expansion
    sec=$(printf '%s' "$sec" | sed 's/^0*\([0-9]\)/\1/')
    frac=$(printf '%s' "$frac" | sed 's/^0*\([0-9]\)/\1/')
    printf '%s' "$((sec * 1000 + frac))"
}

aom_json_escape() {
    printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' | tr -d '\r\n'
}

aom_detect_root_manager() {
    if [ -x /data/adb/ksud ] || [ -d /data/adb/ksu ]; then
        if /data/adb/ksud -V 2>/dev/null | grep -qi next; then
            printf '%s' "KernelSU-Next"
        else
            printf '%s' "KernelSU"
        fi
    elif [ -x /data/adb/apd ] || [ -d /data/adb/ap ]; then
        printf '%s' "APatch"
    elif command -v magisk >/dev/null 2>&1 || [ -d /data/adb/magisk ]; then
        printf '%s' "Magisk"
    else
        printf '%s' "Unknown"
    fi
}

aom_detect_susfs_version() {
    for bin in /data/adb/ksu/bin/ksu_susfs /data/adb/ap/bin/ksu_susfs /data/adb/magisk/ksu_susfs /system/bin/ksu_susfs; do
        if [ -x "$bin" ]; then
            ver=$("$bin" show version 2>/dev/null | head -n 1 | tr -d '\r\n')
            if [ -n "$ver" ]; then
                printf '%s' "$ver"
            else
                printf '%s' "binary-present"
            fi
            return
        fi
    done
    if [ -d /data/adb/modules/susfs4ksu ]; then
        printf '%s' "module-present"
    else
        printf '%s' "none"
    fi
}

aom_count_modules() {
    total=0
    enabled=0
    if [ -d /data/adb/modules ]; then
        for m in /data/adb/modules/*; do
            [ -d "$m" ] || continue
            total=$((total + 1))
            if [ ! -f "$m/disable" ] && [ ! -f "$m/remove" ]; then
                enabled=$((enabled + 1))
            fi
        done
    fi
    printf '%s %s' "$total" "$enabled"
}

aom_detect_zygisk_engine() {
    if [ -d /data/adb/modules/rezygisk ] && [ ! -f /data/adb/modules/rezygisk/disable ]; then
        printf '%s' "ReZygisk"
    elif [ -d /data/adb/modules/zygisksu ] && [ ! -f /data/adb/modules/zygisksu/disable ]; then
        printf '%s' "ZygiskNext"
    elif [ -d /data/adb/modules/neozygisk ] && [ ! -f /data/adb/modules/neozygisk/disable ]; then
        printf '%s' "NeoZygisk"
    elif command -v magisk >/dev/null 2>&1 && [ -f /data/adb/magisk.db ]; then
        printf '%s' "Magisk"
    else
        printf '%s' "None"
    fi
}

aom_detect_mount_mode() {
    nm_active=0
    if [ -e /sys/fs/nomount ] || [ -e /proc/nomount ] || [ -e /dev/nomount ] || grep -qi 'nomount' /proc/mounts 2>/dev/null; then
        nm_active=1
    fi
    if [ -d /data/adb/modules ]; then
        for m in /data/adb/modules/*; do
            [ -d "$m" ] || continue
            if [ ! -f "$m/disable" ] && [ ! -f "$m/remove" ]; then
                case "${m##*/}" in
                    *nomount*|*NoMount*|*NOMOUNT*) nm_active=1 ;;
                esac
            fi
        done
    fi
    ov_cnt="$1"
    [ -z "$ov_cnt" ] && ov_cnt=0
    if [ "$nm_active" = "1" ] && [ "$ov_cnt" -gt 0 ] 2>/dev/null; then
        printf '%s' "NoMount + OverlayFS (${ov_cnt} mounts)"
    elif [ "$nm_active" = "1" ]; then
        printf '%s' "NoMount (Active)"
    elif [ "$ov_cnt" -gt 0 ] 2>/dev/null; then
        printf '%s' "OverlayFS (${ov_cnt} mounts)"
    else
        printf '%s' "Standard / Bind Mount"
    fi
}

aom_write_snapshot_json() {
    mkdir -p "$AOM_DIR"
    chmod 0755 "$AOM_DIR"

    aom_read_state

    rm_name=$(aom_json_escape "$(aom_detect_root_manager)")
    sus_ver=$(aom_json_escape "$(aom_detect_susfs_version)")
    zyg_name=$(aom_json_escape "$(aom_detect_zygisk_engine)")
    mod_counts=$(aom_count_modules)
    mod_total="${mod_counts%% *}"
    mod_enabled="${mod_counts##* }"

    overlay_cnt=0
    if [ -r /proc/mounts ]; then
        overlay_cnt=$(grep -c ' overlay ' /proc/mounts 2>/dev/null || true)
        [ -z "$overlay_cnt" ] && overlay_cnt=0
    fi
    mnt_mode=$(aom_json_escape "$(aom_detect_mount_mode "$overlay_cnt")")

    tmp_file="$AOM_JSON.tmp.$$"
    cat > "$tmp_file" <<EOF
{
  "post_fs_data_ms": $POST_FS_MS,
  "service_ms": $SERVICE_MS,
  "boot_completed_ms": $BOOT_COMPLETED_MS,
  "root_manager": "$rm_name",
  "susfs_version": "$sus_ver",
  "zygisk_engine": "$zyg_name",
  "mount_mode": "$mnt_mode",
  "module_count": $mod_total,
  "enabled_module_count": $mod_enabled,
  "overlay_mounts_at_boot": $overlay_cnt
}
EOF
    chmod 0644 "$tmp_file"
    mv -f "$tmp_file" "$AOM_JSON"
}
