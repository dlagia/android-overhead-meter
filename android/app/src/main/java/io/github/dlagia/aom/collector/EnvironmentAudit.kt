package io.github.dlagia.aom.collector

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.LivePreCheck
import java.io.File
import java.util.Locale

data class RootAuditExtras(
    val rootManager: String = "None / Non-Root",
    val susfsStatus: String = "Not checked (Non-Root)",
    val susfsVersion: String = "N/A",
    val zygiskEngine: String = "Not checked (Non-Root)",
    val lsposedStatus: String = "Not checked (Non-Root)",
    val mountMode: String = "Not checked (Non-Root)",
    val moduleCount: Int = 0,
    val enabledModuleCount: Int = 0,
    val zygiskModuleCount: Int = 0,
    val collectorInstalled: Boolean = false,
    val loadAvg1m: Double? = null,
    val cpuTempC: Double? = null,
    val cpuGovernor: String? = null
)

object EnvironmentAudit {
    fun readKernelRelease(): String {
        return runCatching {
            File("/proc/sys/kernel/osrelease").readText().trim()
        }.getOrElse {
            System.getProperty("os.version") ?: "unknown"
        }
    }

    fun readLoadAvg1m(): Double? {
        return runCatching {
            ProcParsers.parseLoadAvg1m(File("/proc/loadavg").readText())
        }.getOrNull()
    }

    fun readCpuGovernor(useRoot: Boolean): String? {
        val unpriv = runCatching {
            File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor").readText().trim()
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (unpriv != null) return unpriv
        if (!useRoot) return null
        val res = SafeSuExecutor.runSu(
            "cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null",
            2500L
        )
        return if (res.ok) res.stdout.trim().takeIf { it.isNotBlank() } else null
    }

    fun readCpuTempC(useRoot: Boolean): Double? {
        for (idx in 0..12) {
            val typeFile = File("/sys/class/thermal/thermal_zone$idx/type")
            val tempFile = File("/sys/class/thermal/thermal_zone$idx/temp")
            val type = runCatching { typeFile.readText().trim().lowercase() }.getOrNull() ?: continue
            if (type.contains("cpu") || type.contains("soc") || type.contains("tsens") || type.contains("mtktscpu")) {
                val parsed = runCatching { ProcParsers.parseThermalMilliC(tempFile.readText()) }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        if (!useRoot) return null
        val cmd = """
            for z in /sys/class/thermal/thermal_zone*; do
                t=${'$'}(cat "${'$'}z/type" 2>/dev/null)
                case "${'$'}t" in
                    *cpu*|*CPU*|*soc*|*tsens*|*mtktscpu*)
                        cat "${'$'}z/temp" 2>/dev/null && exit 0
                        ;;
                esac
            done
        """.trimIndent()
        val res = SafeSuExecutor.runSu(cmd, 3000L)
        return if (res.ok) ProcParsers.parseThermalMilliC(res.stdout) else null
    }

    fun readBatteryPct(context: Context): Int? {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return null
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) (level * 100) / scale else null
        }.getOrNull()
    }

    fun runLivePreCheck(context: Context): LivePreCheck {
        val temp = readCpuTempC(useRoot = false)
        val load = readLoadAvg1m()
        val battery = readBatteryPct(context)
        val gov = readCpuGovernor(useRoot = false)
        // Non-invasive hint: avoids unsolicited Superuser popups when running Non-Root mode.
        val rootHint = SafeSuExecutor.hasSuBinaryHint()

        val issues = mutableListOf<String>()
        if (temp != null && temp >= 44.0) issues += "CPU hot (${"%.1fC".format(Locale.US, temp)})"
        if (load != null && load >= 3.5) issues += "High load (${"%.2f".format(Locale.US, load)})"
        if (battery != null && battery < 20) issues += "Low battery ($battery%)"
        if (gov == "powersave") issues += "Powersave governor active"

        return LivePreCheck(
            rootAvailable = rootHint,
            cpuTempC = temp,
            loadAvg1m = load,
            batteryPct = battery,
            cpuGovernor = gov,
            readyForBenchmark = issues.isEmpty(),
            advice = if (issues.isEmpty()) {
                "Device is cool and idle — ready for clean A/B benchmarking (target: Temp < 44C, Load < 3.5)."
            } else {
                "Wait before measuring: ${issues.joinToString(" | ")}. Target: Temp < 44C, Load < 3.5, Battery >= 20%."
            }
        )
    }

    fun collectRootAudit(): RootAuditExtras {
        val script = """
            RM="Unknown"
            if [ -x /data/adb/ksud ] || [ -d /data/adb/ksu ]; then
                RM="KernelSU"
                if /data/adb/ksud -V 2>/dev/null | grep -qi next; then RM="KernelSU-Next"; fi
            elif [ -x /data/adb/apd ] || [ -d /data/adb/ap ]; then
                RM="APatch"
            elif command -v magisk >/dev/null 2>&1 || [ -d /data/adb/magisk ]; then
                RM="Magisk"
            fi

            SUS_VER="none"
            SUS_BIN=""
            for b in /data/adb/ksu/bin/ksu_susfs /data/adb/ap/bin/ksu_susfs /data/adb/magisk/ksu_susfs /system/bin/ksu_susfs; do
                if [ -x "${'$'}b" ]; then SUS_BIN="${'$'}b"; break; fi
            done
            if [ -n "${'$'}SUS_BIN" ]; then
                SUS_VER=${'$'}("${'$'}SUS_BIN" show version 2>/dev/null | head -n 1 | tr -d '\r\n')
                [ -z "${'$'}SUS_VER" ] && SUS_VER="binary-present"
            elif [ -d /data/adb/modules/susfs4ksu ]; then
                SUS_VER="module-present"
            fi

            ZYGISK="None"
            if [ -d /data/adb/modules/rezygisk ] && [ ! -f /data/adb/modules/rezygisk/disable ]; then
                ZYGISK="ReZygisk"
            elif [ -d /data/adb/modules/zygisksu ] && [ ! -f /data/adb/modules/zygisksu/disable ]; then
                ZYGISK="ZygiskNext"
            elif [ -d /data/adb/modules/neozygisk ] && [ ! -f /data/adb/modules/neozygisk/disable ]; then
                ZYGISK="NeoZygisk"
            elif command -v magisk >/dev/null 2>&1 && [ -f /data/adb/magisk.db ]; then
                ZYGISK="Magisk (check Zygisk toggle)"
            fi

            LSP="None"
            for d in /data/adb/modules/zygisk_lsposed /data/adb/modules/riru_lsposed /data/adb/modules/lsposed; do
                if [ -d "${'$'}d" ] && [ ! -f "${'$'}d/disable" ]; then
                    LSP="LSPosed (${'$'}{d##*/})"
                    break
                fi
            done

            MOD_TOTAL=0
            MOD_EN=0
            MOD_ZYG=0
            NM_ACTIVE=0
            if [ -e /sys/fs/nomount ] || [ -e /proc/nomount ] || [ -e /dev/nomount ] || grep -qi 'nomount' /proc/mounts 2>/dev/null; then
                NM_ACTIVE=1
            fi
            if [ -d /data/adb/modules ]; then
                for m in /data/adb/modules/*; do
                    [ -d "${'$'}m" ] || continue
                    MOD_TOTAL=${'$'}((MOD_TOTAL + 1))
                    if [ ! -f "${'$'}m/disable" ] && [ ! -f "${'$'}m/remove" ]; then
                        MOD_EN=${'$'}((MOD_EN + 1))
                        if [ -d "${'$'}m/zygisk" ]; then
                            MOD_ZYG=${'$'}((MOD_ZYG + 1))
                        fi
                        case "${'$'}{m##*/}" in
                            *nomount*|*NoMount*|*NOMOUNT*) NM_ACTIVE=1 ;;
                        esac
                    fi
                done
            fi

            OV_CNT=${'$'}(grep -c ' overlay ' /proc/mounts 2>/dev/null || true)
            [ -z "${'$'}OV_CNT" ] && OV_CNT=0
            if [ "${'$'}NM_ACTIVE" = "1" ] && [ "${'$'}OV_CNT" -gt 0 ] 2>/dev/null; then
                MNT_MODE="NoMount + OverlayFS (${'$'}OV_CNT mounts)"
            elif [ "${'$'}NM_ACTIVE" = "1" ]; then
                MNT_MODE="NoMount (Active)"
            elif [ "${'$'}OV_CNT" -gt 0 ] 2>/dev/null; then
                MNT_MODE="OverlayFS (${'$'}OV_CNT mounts)"
            else
                MNT_MODE="Standard / Bind Mount"
            fi

            COL=0
            [ -f /data/adb/aom/boot_snapshot.json ] && COL=1

            LOADAVG=${'$'}(cat /proc/loadavg 2>/dev/null | head -n 1 | tr -d '\r\n')
            GOV=${'$'}(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null | head -n 1 | tr -d '\r\n')
            TEMP=""
            for z in /sys/class/thermal/thermal_zone*; do
                t=${'$'}(cat "${'$'}z/type" 2>/dev/null)
                case "${'$'}t" in
                    *cpu*|*CPU*|*soc*|*tsens*|*mtktscpu*)
                        TEMP=${'$'}(cat "${'$'}z/temp" 2>/dev/null | head -n 1 | tr -d '\r\n')
                        [ -n "${'$'}TEMP" ] && break
                        ;;
                esac
            done

            echo "RM=${'$'}RM"
            echo "SUS=${'$'}SUS_VER"
            echo "ZYG=${'$'}ZYGISK"
            echo "LSP=${'$'}LSP"
            echo "MNT=${'$'}MNT_MODE"
            echo "MT=${'$'}MOD_TOTAL"
            echo "ME=${'$'}MOD_EN"
            echo "MZ=${'$'}MOD_ZYG"
            echo "COL=${'$'}COL"
            echo "LOAD=${'$'}LOADAVG"
            echo "GOV=${'$'}GOV"
            echo "TEMP=${'$'}TEMP"
        """.trimIndent()

        val res = SafeSuExecutor.runSu(script, 5000L)
        if (!res.ok) return RootAuditExtras()

        val kv = HashMap<String, String>()
        for (line in res.stdout.lineSequence()) {
            val eq = line.indexOf('=')
            if (eq > 0) {
                kv[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
        }
        val susVer = kv["SUS"] ?: "none"
        return RootAuditExtras(
            rootManager = kv["RM"] ?: "Unknown",
            susfsStatus = if (susVer == "none") "Not detected" else "Active / Detected",
            susfsVersion = susVer,
            zygiskEngine = kv["ZYG"] ?: "None",
            lsposedStatus = kv["LSP"] ?: "None",
            mountMode = kv["MNT"] ?: "Unknown",
            moduleCount = kv["MT"]?.toIntOrNull() ?: 0,
            enabledModuleCount = kv["ME"]?.toIntOrNull() ?: 0,
            zygiskModuleCount = kv["MZ"]?.toIntOrNull() ?: 0,
            collectorInstalled = kv["COL"] == "1",
            loadAvg1m = kv["LOAD"]?.let { ProcParsers.parseLoadAvg1m(it) },
            cpuTempC = kv["TEMP"]?.let { ProcParsers.parseThermalMilliC(it) },
            cpuGovernor = kv["GOV"]?.takeIf { it.isNotBlank() }
        )
    }

    fun buildEnvironmentInfo(
        context: Context,
        rootAvailable: Boolean,
        rootUsed: Boolean,
        hookMarkers: List<String>
    ): EnvironmentInfo {
        val rootAudit = if (rootUsed) collectRootAudit() else RootAuditExtras()
        return EnvironmentInfo(
            deviceModel = Build.MODEL ?: "unknown",
            manufacturer = Build.MANUFACTURER ?: "unknown",
            brand = Build.BRAND ?: "unknown",
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            apiLevel = Build.VERSION.SDK_INT,
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            kernelRelease = readKernelRelease(),
            buildFingerprint = Build.FINGERPRINT ?: "unknown",
            appUid = Process.myUid(),
            rootAvailable = rootAvailable,
            rootUsed = rootUsed,
            rootManager = rootAudit.rootManager,
            susfsStatus = rootAudit.susfsStatus,
            susfsVersion = rootAudit.susfsVersion,
            zygiskEngine = rootAudit.zygiskEngine,
            lsposedStatus = rootAudit.lsposedStatus,
            mountMode = rootAudit.mountMode,
            moduleCount = rootAudit.moduleCount,
            enabledModuleCount = rootAudit.enabledModuleCount,
            zygiskModuleCount = rootAudit.zygiskModuleCount,
            collectorModuleInstalled = rootAudit.collectorInstalled,
            cpuTempC = readCpuTempC(useRoot = false) ?: rootAudit.cpuTempC,
            loadAvg1m = readLoadAvg1m() ?: rootAudit.loadAvg1m,
            batteryPct = readBatteryPct(context),
            cpuGovernor = readCpuGovernor(useRoot = false) ?: rootAudit.cpuGovernor,
            hookMarkersInSelfMaps = hookMarkers
        )
    }
}
