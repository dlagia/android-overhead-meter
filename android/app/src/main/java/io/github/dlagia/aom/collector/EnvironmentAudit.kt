package io.github.dlagia.aom.collector

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.LivePreCheck
import io.github.dlagia.aom.model.PreCheckStatus
import java.io.File
import java.util.Locale

data class RootPreCheckSensors(
    val rootGranted: Boolean = false,
    val cpuTempC: Double? = null,
    val loadAvg1m: Double? = null,
    val runnableTasks: Int? = null,
    val cpuGovernor: String? = null
)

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
    val runnableTasks: Int? = null,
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

    fun readCpuCores(): Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    fun readLoadAvg(): LoadAvgParsed? {
        return runCatching {
            ProcParsers.parseLoadAvg(File("/proc/loadavg").readText())
        }.getOrNull()
    }

    fun readLoadAvg1m(): Double? = readLoadAvg()?.load1m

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

    private const val THERMAL_ZONE_SCAN_LIMIT = 80

    private fun isCpuThermalType(typeLower: String): Boolean {
        return typeLower.contains("cpu") ||
            typeLower.contains("soc") ||
            typeLower.contains("tsens") ||
            typeLower.contains("mtktscpu") ||
            typeLower.contains("cluster") ||
            typeLower == "big" ||
            typeLower == "mid" ||
            typeLower == "little"
    }

    fun readCpuTempC(useRoot: Boolean): Double? {
        val thermalRoot = File("/sys/class/thermal")
        val zones = runCatching {
            thermalRoot.listFiles { f -> f.isDirectory && f.name.startsWith("thermal_zone") }
                ?.sortedBy { it.name.removePrefix("thermal_zone").toIntOrNull() ?: Int.MAX_VALUE }
                ?.take(THERMAL_ZONE_SCAN_LIMIT)
        }.getOrNull()

        if (!zones.isNullOrEmpty()) {
            for (zoneDir in zones) {
                val type = runCatching { File(zoneDir, "type").readText().trim().lowercase(Locale.US) }
                    .getOrNull() ?: continue
                if (isCpuThermalType(type)) {
                    val parsed = runCatching {
                        ProcParsers.parseThermalMilliC(File(zoneDir, "temp").readText())
                    }.getOrNull()
                    if (parsed != null) return parsed
                }
            }
        } else {
            for (idx in 0..24) {
                val typeFile = File("/sys/class/thermal/thermal_zone$idx/type")
                val tempFile = File("/sys/class/thermal/thermal_zone$idx/temp")
                val type = runCatching { typeFile.readText().trim().lowercase(Locale.US) }
                    .getOrNull() ?: continue
                if (isCpuThermalType(type)) {
                    val parsed = runCatching { ProcParsers.parseThermalMilliC(tempFile.readText()) }
                        .getOrNull()
                    if (parsed != null) return parsed
                }
            }
        }
        if (!useRoot) return null
        return readPreCheckSensorsViaRoot().cpuTempC
    }

    fun parseRootPreCheckOutput(stdout: String): RootPreCheckSensors {
        var uid: String? = null
        var loadParsed: LoadAvgParsed? = null
        var cpuGovernor: String? = null
        var cpuTempC: Double? = null

        for (line in stdout.lineSequence()) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            when (key) {
                "UID" -> uid = value
                "LOAD" -> if (loadParsed == null) loadParsed = ProcParsers.parseLoadAvg(value)
                "GOV" -> if (cpuGovernor == null && value.isNotBlank()) cpuGovernor = value
                "TEMP_CAND", "TEMP" -> if (cpuTempC == null) {
                    cpuTempC = ProcParsers.parseThermalMilliC(value)
                }
            }
        }

        return RootPreCheckSensors(
            rootGranted = uid == "0",
            cpuTempC = cpuTempC,
            loadAvg1m = loadParsed?.load1m,
            runnableTasks = loadParsed?.runnableTasks,
            cpuGovernor = cpuGovernor
        )
    }

    fun readPreCheckSensorsViaRoot(): RootPreCheckSensors {
        val script = """
            echo "UID=${'$'}(id -u 2>/dev/null)"
            echo "LOAD=${'$'}(cat /proc/loadavg 2>/dev/null | head -n 1 | tr -d '\r\n')"
            echo "GOV=${'$'}(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null | head -n 1 | tr -d '\r\n')"
            for z in /sys/class/thermal/thermal_zone*; do
                [ -d "${'$'}z" ] || continue
                t=${'$'}(cat "${'$'}z/type" 2>/dev/null)
                case "${'$'}t" in
                    *cpu*|*CPU*|*soc*|*SOC*|*tsens*|*TSENS*|*mtktscpu*|*cluster*|*CLUSTER*|BIG|MID|LITTLE|big|mid|little)
                        cand=${'$'}(cat "${'$'}z/temp" 2>/dev/null | head -n 1 | tr -d '\r\n')
                        [ -n "${'$'}cand" ] && echo "TEMP_CAND=${'$'}cand"
                        ;;
                esac
            done
        """.trimIndent()
        val res = SafeSuExecutor.runSu(script, 3500L)
        if (!res.ok) return RootPreCheckSensors()
        return parseRootPreCheckOutput(res.stdout)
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

    fun evaluatePreCheck(
        rootHint: Boolean,
        rootRequested: Boolean,
        rootUsed: Boolean,
        cpuTempC: Double?,
        loadAvg1m: Double?,
        batteryPct: Int?,
        cpuGovernor: String?,
        runnableTasks: Int? = null,
        cpuCores: Int = 8
    ): LivePreCheck {
        val cores = StatsEngine.normalizeCpuCores(cpuCores)
        val elevatedRunQ = StatsEngine.elevatedRunnableThreshold(cores)
        val issues = mutableListOf<String>()
        if (cpuTempC != null && cpuTempC >= 44.0) {
            issues += "CPU hot (${"%.1fC".format(Locale.US, cpuTempC)})"
        }
        if (runnableTasks != null) {
            if (runnableTasks >= elevatedRunQ) {
                issues += "Busy CPU queue (RunQ $runnableTasks/$cores cores)"
            }
        } else if (loadAvg1m != null && (loadAvg1m / cores.toDouble()) >= 0.4375) {
            issues += "High load (${"%.2f".format(Locale.US, loadAvg1m)})"
        }
        if (batteryPct != null && batteryPct < 20) {
            issues += "Low battery ($batteryPct%)"
        }
        if (cpuGovernor.equals("powersave", ignoreCase = true)) {
            issues += "Powersave governor active"
        }

        val allCoreSensorsMissing = cpuTempC == null && loadAvg1m == null && cpuGovernor == null
        val someCoreSensorsMissing = cpuTempC == null || loadAvg1m == null || cpuGovernor == null
        val dStateNote = if (loadAvg1m != null && StatsEngine.isVendorDStateLoad(loadAvg1m, runnableTasks, cores)) {
            " Note: Load1m (${"%.2f".format(Locale.US, loadAvg1m)}) includes vendor D-state kernel threads; active RunQ is idle ($runnableTasks/$cores)."
        } else {
            ""
        }

        val status = when {
            issues.isNotEmpty() -> PreCheckStatus.CAUTION
            allCoreSensorsMissing -> PreCheckStatus.UNVERIFIED
            else -> PreCheckStatus.READY
        }

        val targetHint = "Target: Temp < 44C, RunQ < $elevatedRunQ/$cores cores, Battery >= 20%."
        val advice = when (status) {
            PreCheckStatus.CAUTION ->
                "Wait before measuring: ${issues.joinToString(" | ")}. $targetHint"
            PreCheckStatus.UNVERIFIED -> when {
                rootRequested && !rootUsed ->
                    "Root access denied or unavailable. Grant su in Magisk/KernelSU/APatch, or switch Root toggle off for Non-Root mode."
                rootRequested && rootUsed ->
                    "Root active, but this kernel does not expose standard CPU thermal/load/governor paths. Let device stay cool and idle before measuring."
                else ->
                    "Sensors blocked by SELinux in Non-Root mode. Enable the Root toggle below (or Root Full mode) to read CPU Temp, RunQ/Load, and Governor."
            }
            PreCheckStatus.READY -> if (someCoreSensorsMissing) {
                "Readable sensors look cool and idle ($targetHint). Some fields are N/A on this kernel/mode.$dStateNote"
            } else {
                "Device is cool and idle — ready for clean A/B benchmarking ($targetHint).$dStateNote"
            }
        }

        return LivePreCheck(
            rootAvailable = rootHint || rootUsed,
            rootRequested = rootRequested,
            rootUsed = rootUsed,
            cpuTempC = cpuTempC,
            loadAvg1m = loadAvg1m,
            runnableTasks = runnableTasks,
            cpuCores = cores,
            batteryPct = batteryPct,
            cpuGovernor = cpuGovernor,
            status = status,
            readyForBenchmark = status == PreCheckStatus.READY,
            advice = advice
        )
    }

    fun runLivePreCheck(context: Context, useRoot: Boolean = false): LivePreCheck {
        var temp = readCpuTempC(useRoot = false)
        var loadParsed = readLoadAvg()
        val cores = readCpuCores()
        val battery = readBatteryPct(context)
        var gov = readCpuGovernor(useRoot = false)
        // Non-invasive hint: avoids unsolicited Superuser popups when Root toggle is off.
        val rootHint = SafeSuExecutor.hasSuBinaryHint()
        var rootUsed = false

        if (useRoot) {
            val rootSensors = readPreCheckSensorsViaRoot()
            rootUsed = rootSensors.rootGranted
            if (temp == null) temp = rootSensors.cpuTempC
            if (loadParsed == null && rootSensors.loadAvg1m != null) {
                loadParsed = LoadAvgParsed(
                    load1m = rootSensors.loadAvg1m,
                    runnableTasks = rootSensors.runnableTasks
                )
            }
            if (gov == null) gov = rootSensors.cpuGovernor
        }

        return evaluatePreCheck(
            rootHint = rootHint,
            rootRequested = useRoot,
            rootUsed = rootUsed,
            cpuTempC = temp,
            loadAvg1m = loadParsed?.load1m,
            batteryPct = battery,
            cpuGovernor = gov,
            runnableTasks = loadParsed?.runnableTasks,
            cpuCores = cores
        )
    }

    fun classifyMountMode(
        metamoduleId: String?,
        rootManager: String,
        nomountKernelActive: Boolean,
        moduleOverlayCount: Int,
        stockRomOverlayCount: Int
    ): String {
        val meta = metamoduleId?.trim()?.takeIf { it.isNotBlank() && it != "none" }
        val metaLower = meta?.lowercase(Locale.US)
        val engine = when {
            metaLower != null && metaLower.contains("nomount") -> "NoMount"
            metaLower != null && metaLower.contains("hybrid") ->
                if (metaLower == "meta-hybrid" || metaLower == "hybrid_mount") "Meta-Hybrid" else "Meta-Hybrid ($meta)"
            metaLower != null && metaLower.contains("magic") ->
                if (metaLower.contains("meta")) "Meta-Magic Mount" else "Magic Mount ($meta)"
            metaLower != null && metaLower.contains("mountify") -> "Mountify"
            metaLower != null && metaLower.contains("overlay") -> "Meta-OverlayFS"
            metaLower != null && metaLower.contains("bind") -> "Meta-Bind ($meta)"
            meta != null -> "Metamodule ($meta)"
            nomountKernelActive -> "NoMount"
            moduleOverlayCount > 0 -> "OverlayFS"
            rootManager == "Magisk" -> "Magisk Magic Mount"
            else -> "Standard / Bind Mount"
        }

        return when {
            moduleOverlayCount > 0 && stockRomOverlayCount > 0 ->
                "$engine ($moduleOverlayCount mod overlay, $stockRomOverlayCount ROM stock)"
            moduleOverlayCount > 0 ->
                "$engine ($moduleOverlayCount mod overlay)"
            stockRomOverlayCount > 0 ->
                "$engine (0 mod overlay, $stockRomOverlayCount ROM stock)"
            engine == "NoMount" -> "NoMount (Active)"
            else -> engine
        }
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
            META_ID=""
            if [ -e /sys/fs/nomount ] || [ -e /proc/nomount ] || [ -e /dev/nomount ] || grep -qi 'nomount' /proc/mounts 2>/dev/null; then
                NM_ACTIVE=1
            fi
            if [ -d /data/adb/metamodule ] && [ ! -f /data/adb/metamodule/disable ] && [ ! -f /data/adb/metamodule/remove ]; then
                if [ -f /data/adb/metamodule/module.prop ]; then
                    META_ID=${'$'}(grep '^id=' /data/adb/metamodule/module.prop 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d '\r\n')
                fi
                if [ -z "${'$'}META_ID" ]; then
                    RESOLVED_META=${'$'}(readlink -f /data/adb/metamodule 2>/dev/null || true)
                    [ -n "${'$'}RESOLVED_META" ] && META_ID="${'$'}{RESOLVED_META##*/}"
                fi
            fi
            FALLBACK_MOUNT_ID=""
            if [ -d /data/adb/modules ]; then
                for m in /data/adb/modules/*; do
                    [ -d "${'$'}m" ] || continue
                    MOD_TOTAL=${'$'}((MOD_TOTAL + 1))
                    if [ ! -f "${'$'}m/disable" ] && [ ! -f "${'$'}m/remove" ]; then
                        MOD_EN=${'$'}((MOD_EN + 1))
                        if [ -d "${'$'}m/zygisk" ]; then
                            MOD_ZYG=${'$'}((MOD_ZYG + 1))
                        fi
                        m_base="${'$'}{m##*/}"
                        if [ -z "${'$'}META_ID" ] && [ -f "${'$'}m/module.prop" ] && grep -qiE '^metamodule=(1|true|yes)${'$'}' "${'$'}m/module.prop" 2>/dev/null; then
                            META_ID=${'$'}(grep '^id=' "${'$'}m/module.prop" 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d '\r\n')
                            [ -z "${'$'}META_ID" ] && META_ID="${'$'}m_base"
                        fi
                        case "${'$'}m_base" in
                            *nomount*|*NoMount*|*NOMOUNT*)
                                NM_ACTIVE=1
                                [ -z "${'$'}FALLBACK_MOUNT_ID" ] && FALLBACK_MOUNT_ID="${'$'}m_base"
                                ;;
                            *mountify*|*Mountify*|*meta-overlay*|*meta_overlay*|*meta-hybrid*|*meta_hybrid*|*hybrid_mount*|*magic_mount*|*magic-mount*)
                                [ -z "${'$'}FALLBACK_MOUNT_ID" ] && FALLBACK_MOUNT_ID="${'$'}m_base"
                                ;;
                        esac
                    fi
                done
            fi
            [ -z "${'$'}META_ID" ] && META_ID="${'$'}FALLBACK_MOUNT_ID"

            COL=0
            [ -f /data/adb/aom/boot_snapshot.json ] && COL=1

            LOADAVG=${'$'}(cat /proc/loadavg 2>/dev/null | head -n 1 | tr -d '\r\n')
            GOV=${'$'}(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor 2>/dev/null | head -n 1 | tr -d '\r\n')

            echo "RM=${'$'}RM"
            echo "SUS=${'$'}SUS_VER"
            echo "ZYG=${'$'}ZYGISK"
            echo "LSP=${'$'}LSP"
            echo "META=${'$'}META_ID"
            echo "NM=${'$'}NM_ACTIVE"
            echo "MT=${'$'}MOD_TOTAL"
            echo "ME=${'$'}MOD_EN"
            echo "MZ=${'$'}MOD_ZYG"
            echo "COL=${'$'}COL"
            echo "LOAD=${'$'}LOADAVG"
            echo "GOV=${'$'}GOV"
            grep ' overlay ' /proc/mounts 2>/dev/null | head -n 80 | while IFS= read -r ovl; do
                echo "OV_LINE=${'$'}ovl"
            done
            for z in /sys/class/thermal/thermal_zone*; do
                [ -d "${'$'}z" ] || continue
                t=${'$'}(cat "${'$'}z/type" 2>/dev/null)
                case "${'$'}t" in
                    *cpu*|*CPU*|*soc*|*SOC*|*tsens*|*TSENS*|*mtktscpu*|*cluster*|*CLUSTER*|BIG|MID|LITTLE|big|mid|little)
                        cand=${'$'}(cat "${'$'}z/temp" 2>/dev/null | head -n 1 | tr -d '\r\n')
                        [ -n "${'$'}cand" ] && echo "TEMP_CAND=${'$'}cand"
                        ;;
                esac
            done
        """.trimIndent()

        val res = SafeSuExecutor.runSu(script, 5000L)
        if (!res.ok) return RootAuditExtras()

        val kv = HashMap<String, String>()
        val overlayLines = StringBuilder()
        var parsedTempC: Double? = null
        for (line in res.stdout.lineSequence()) {
            val eq = line.indexOf('=')
            if (eq > 0) {
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim()
                when (key) {
                    "TEMP_CAND" -> if (parsedTempC == null) {
                        parsedTempC = ProcParsers.parseThermalMilliC(value)
                    }
                    "OV_LINE" -> overlayLines.appendLine(value)
                    else -> kv[key] = value
                }
            }
        }
        val rmName = kv["RM"] ?: "Unknown"
        val susVer = kv["SUS"] ?: "none"
        val ovBreakdown = ProcParsers.classifyOverlayMounts(overlayLines.toString())
        val mountMode = classifyMountMode(
            metamoduleId = kv["META"],
            rootManager = rmName,
            nomountKernelActive = kv["NM"] == "1",
            moduleOverlayCount = ovBreakdown.moduleOverlayCount,
            stockRomOverlayCount = ovBreakdown.stockRomOverlayCount
        )
        val parsedLoad = kv["LOAD"]?.let { ProcParsers.parseLoadAvg(it) }
        return RootAuditExtras(
            rootManager = rmName,
            susfsStatus = if (susVer == "none") "Not detected" else "Active / Detected",
            susfsVersion = susVer,
            zygiskEngine = kv["ZYG"] ?: "None",
            lsposedStatus = kv["LSP"] ?: "None",
            mountMode = mountMode,
            moduleCount = kv["MT"]?.toIntOrNull() ?: 0,
            enabledModuleCount = kv["ME"]?.toIntOrNull() ?: 0,
            zygiskModuleCount = kv["MZ"]?.toIntOrNull() ?: 0,
            collectorInstalled = kv["COL"] == "1",
            loadAvg1m = parsedLoad?.load1m,
            runnableTasks = parsedLoad?.runnableTasks,
            cpuTempC = parsedTempC ?: kv["TEMP"]?.let { ProcParsers.parseThermalMilliC(it) },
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
        val unprivLoad = readLoadAvg()
        val load1m = unprivLoad?.load1m ?: rootAudit.loadAvg1m
        val runnable = unprivLoad?.runnableTasks ?: rootAudit.runnableTasks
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
            loadAvg1m = load1m,
            runnableTasks = runnable,
            cpuCores = readCpuCores(),
            batteryPct = readBatteryPct(context),
            cpuGovernor = readCpuGovernor(useRoot = false) ?: rootAudit.cpuGovernor,
            hookMarkersInSelfMaps = hookMarkers
        )
    }
}
