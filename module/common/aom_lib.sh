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
    while IFS='=' read -r k v || [ -n "$k" ]; do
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
    mv -f "$tmp_state" "$AOM_STATE" || rm -f "$tmp_state"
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

aom_detect_metamodule() {
    meta_id=""
    if [ -d /data/adb/metamodule ] && [ ! -f /data/adb/metamodule/disable ] && [ ! -f /data/adb/metamodule/remove ]; then
        if [ -f /data/adb/metamodule/module.prop ]; then
            meta_id=$(grep '^id=' /data/adb/metamodule/module.prop 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d '\r\n')
        fi
        if [ -z "$meta_id" ]; then
            resolved_meta=$(readlink -f /data/adb/metamodule 2>/dev/null || true)
            [ -n "$resolved_meta" ] && meta_id="${resolved_meta##*/}"
        fi
    fi
    fallback_id=""
    if [ -z "$meta_id" ] && [ -d /data/adb/modules ]; then
        for m in /data/adb/modules/*; do
            [ -d "$m" ] || continue
            if [ ! -f "$m/disable" ] && [ ! -f "$m/remove" ]; then
                m_base="${m##*/}"
                if [ -f "$m/module.prop" ] && tr -d '\r' < "$m/module.prop" 2>/dev/null | grep -qiE '^metamodule=(1|true|yes)$'; then
                    meta_id=$(grep '^id=' "$m/module.prop" 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d '\r\n')
                    [ -z "$meta_id" ] && meta_id="$m_base"
                    break
                fi
                case "$m_base" in
                    *nomount*|*NoMount*|*NOMOUNT*|*mountify*|*Mountify*|*meta-overlay*|*meta_overlay*|*meta-hybrid*|*meta_hybrid*|*hybrid_mount*|*magic_mount*|*magic-mount*)
                        [ -z "$fallback_id" ] && fallback_id="$m_base"
                        ;;
                esac
            fi
        done
    fi
    [ -z "$meta_id" ] && meta_id="$fallback_id"
    if [ -n "$meta_id" ]; then
        printf '%s' "$meta_id"
    else
        printf '%s' "none"
    fi
}

aom_count_overlay_mounts() {
    mod_ov=0
    rom_ov=0
    if [ -r /proc/mounts ]; then
        while IFS=' ' read -r m_src _m_dst m_type m_opts _m_rest; do
            [ "$m_type" = "overlay" ] || continue
            is_mod=0
            case "$m_src" in
                KSU|ksu|KSU_*|ksu_*|APatch|apatch|APatch_*|apatch_*|magisk|Magisk|magisk_*|*mountify*|*Mountify*|*meta-overlay*|*meta-hybrid*|*hybrid*)
                    is_mod=1
                    ;;
            esac
            if [ "$is_mod" = "0" ]; then
                case "$m_opts" in
                    */data/adb/*|*/debug_ramdisk/*|*/sbin/.magisk/*|*/dev/mountify*|*/mnt/vendor/ksu*|*/data/local/tmp/*|*modules/*)
                        is_mod=1
                        ;;
                esac
            fi
            if [ "$is_mod" = "1" ]; then
                mod_ov=$((mod_ov + 1))
            else
                rom_ov=$((rom_ov + 1))
            fi
        done < /proc/mounts
    fi
    printf '%s %s' "$mod_ov" "$rom_ov"
}

aom_detect_mount_mode() {
    meta_id="$1"
    rm_name="$2"
    mod_ov="$3"
    rom_ov="$4"
    [ -z "$mod_ov" ] && mod_ov=0
    [ -z "$rom_ov" ] && rom_ov=0

    nm_kernel=0
    if [ -e /sys/fs/nomount ] || [ -e /proc/nomount ] || [ -e /dev/nomount ] || grep -qi 'nomount' /proc/mounts 2>/dev/null; then
        nm_kernel=1
    fi

    engine=""
    if [ -n "$meta_id" ] && [ "$meta_id" != "none" ]; then
        case "$meta_id" in
            *nomount*|*NoMount*|*NOMOUNT*) engine="NoMount" ;;
            meta-hybrid|hybrid_mount) engine="Meta-Hybrid" ;;
            *hybrid*|*Hybrid*) engine="Meta-Hybrid ($meta_id)" ;;
            *meta*magic*|*meta*Magic*) engine="Meta-Magic Mount" ;;
            *magic*|*Magic*) engine="Magic Mount ($meta_id)" ;;
            *mountify*|*Mountify*) engine="Mountify" ;;
            *overlay*|*Overlay*) engine="Meta-OverlayFS" ;;
            *bind*|*Bind*) engine="Meta-Bind ($meta_id)" ;;
            *) engine="Metamodule ($meta_id)" ;;
        esac
    elif [ "$nm_kernel" = "1" ]; then
        engine="NoMount"
    elif [ "$mod_ov" -gt 0 ] 2>/dev/null; then
        engine="OverlayFS"
    elif [ "$rm_name" = "Magisk" ]; then
        engine="Magisk Magic Mount"
    else
        engine="Standard / Bind Mount"
    fi

    if [ "$mod_ov" -gt 0 ] 2>/dev/null && [ "$rom_ov" -gt 0 ] 2>/dev/null; then
        printf '%s' "${engine} (${mod_ov} mod overlay, ${rom_ov} ROM stock)"
    elif [ "$mod_ov" -gt 0 ] 2>/dev/null; then
        printf '%s' "${engine} (${mod_ov} mod overlay)"
    elif [ "$rom_ov" -gt 0 ] 2>/dev/null; then
        printf '%s' "${engine} (0 mod overlay, ${rom_ov} ROM stock)"
    elif [ "$engine" = "NoMount" ]; then
        printf '%s' "NoMount (Active)"
    else
        printf '%s' "$engine"
    fi
}

aom_write_snapshot_json() {
    mkdir -p "$AOM_DIR"
    chmod 0755 "$AOM_DIR"

    aom_read_state

    rm_raw=$(aom_detect_root_manager)
    rm_name=$(aom_json_escape "$rm_raw")
    sus_ver=$(aom_json_escape "$(aom_detect_susfs_version)")
    zyg_name=$(aom_json_escape "$(aom_detect_zygisk_engine)")
    meta_raw=$(aom_detect_metamodule)
    meta_name=$(aom_json_escape "$meta_raw")
    mod_counts=$(aom_count_modules)
    mod_total="${mod_counts%% *}"
    mod_enabled="${mod_counts##* }"

    ov_counts=$(aom_count_overlay_mounts)
    mod_ov="${ov_counts%% *}"
    rom_ov="${ov_counts##* }"
    [ -z "$mod_ov" ] && mod_ov=0
    [ -z "$rom_ov" ] && rom_ov=0
    overlay_cnt=$((mod_ov + rom_ov))
    mnt_mode=$(aom_json_escape "$(aom_detect_mount_mode "$meta_raw" "$rm_raw" "$mod_ov" "$rom_ov")")

    tmp_file="$AOM_JSON.tmp.$$"
    cat > "$tmp_file" <<EOF
{
  "post_fs_data_ms": $POST_FS_MS,
  "service_ms": $SERVICE_MS,
  "boot_completed_ms": $BOOT_COMPLETED_MS,
  "root_manager": "$rm_name",
  "susfs_version": "$sus_ver",
  "zygisk_engine": "$zyg_name",
  "metamodule": "$meta_name",
  "mount_mode": "$mnt_mode",
  "module_count": $mod_total,
  "enabled_module_count": $mod_enabled,
  "overlay_mounts_at_boot": $overlay_cnt,
  "module_overlay_mounts_at_boot": $mod_ov,
  "rom_overlay_mounts_at_boot": $rom_ov
}
EOF
    chmod 0644 "$tmp_file"
    mv -f "$tmp_file" "$AOM_JSON" || rm -f "$tmp_file"
}
