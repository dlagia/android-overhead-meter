package io.github.dlagia.aom.collector

import org.json.JSONObject
import java.util.Locale

data class MemInfoParsed(
    val memTotalKb: Long = 0L,
    val memAvailableKb: Long = 0L,
    val slabKb: Long = 0L,
    val sReclaimableKb: Long = 0L,
    val sUnreclaimKb: Long = 0L,
    val pageTablesKb: Long = 0L,
    val kernelStackKb: Long = 0L
)

data class ProcessMemParsed(
    val rssKb: Long = 0L,
    val pssKb: Long = 0L,
    val privateDirtyKb: Long = 0L,
    val privateCleanKb: Long = 0L,
    val swapPssKb: Long = 0L
)

data class BootSnapshotParsed(
    val postFsDataMs: Double? = null,
    val serviceMs: Double? = null,
    val bootCompletedMs: Double? = null,
    val rootManager: String? = null,
    val susfsVersion: String? = null,
    val zygiskEngine: String? = null,
    val metamodule: String? = null,
    val mountMode: String? = null,
    val moduleCount: Int? = null,
    val moduleOverlayMountsAtBoot: Int? = null,
    val romOverlayMountsAtBoot: Int? = null
)

data class OverlayMountBreakdown(
    val moduleOverlayCount: Int = 0,
    val stockRomOverlayCount: Int = 0
) {
    val totalOverlayCount: Int get() = moduleOverlayCount + stockRomOverlayCount
}

data class LoadAvgParsed(
    val load1m: Double,
    val runnableTasks: Int? = null,
    val totalTasks: Int? = null
)

object ProcParsers {
    private val KB_LINE_REGEX = Regex("^([A-Za-z0-9_()]+):\\s+(\\d+)")
    private val TOTAL_TIME_REGEX = Regex("TotalTime:\\s*(\\d+)")

    fun parseMemInfo(content: String): MemInfoParsed {
        val map = HashMap<String, Long>(16)
        for (line in content.lineSequence()) {
            val m = KB_LINE_REGEX.find(line.trim()) ?: continue
            val key = m.groupValues[1]
            val value = m.groupValues[2].toLongOrNull() ?: continue
            map[key] = value
        }
        return MemInfoParsed(
            memTotalKb = map["MemTotal"] ?: 0L,
            memAvailableKb = map["MemAvailable"] ?: 0L,
            slabKb = map["Slab"] ?: 0L,
            sReclaimableKb = map["SReclaimable"] ?: 0L,
            sUnreclaimKb = map["SUnreclaim"] ?: 0L,
            pageTablesKb = map["PageTables"] ?: 0L,
            kernelStackKb = map["KernelStack"] ?: 0L
        )
    }

    /**
     * Parses both /proc/<pid>/smaps_rollup (single summary block) and /proc/<pid>/smaps
     * (multi-VMA blocks on Linux 4.14 non-GKI kernels) by summing matching fields cleanly.
     */
    fun parseSmapsOrRollup(content: String): ProcessMemParsed {
        var rss = 0L
        var pss = 0L
        var privDirty = 0L
        var privClean = 0L
        var swapPss = 0L

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trimStart()
            when {
                line.startsWith("Rss:") -> rss += extractFirstLong(line)
                line.startsWith("Pss:") -> pss += extractFirstLong(line)
                line.startsWith("Private_Dirty:") -> privDirty += extractFirstLong(line)
                line.startsWith("Private_Clean:") -> privClean += extractFirstLong(line)
                line.startsWith("SwapPss:") -> swapPss += extractFirstLong(line)
            }
        }
        return ProcessMemParsed(
            rssKb = rss,
            pssKb = pss,
            privateDirtyKb = privDirty,
            privateCleanKb = privClean,
            swapPssKb = swapPss
        )
    }

    fun parseLoadAvg(content: String): LoadAvgParsed? {
        val parts = content.trim().split(Regex("\\s+"))
        val load1m = parts.getOrNull(0)?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        val rt = parts.getOrNull(3)?.split('/')
        val runnable = rt?.getOrNull(0)?.toIntOrNull()?.takeIf { it >= 0 }
        val total = rt?.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }
        return LoadAvgParsed(
            load1m = load1m,
            runnableTasks = runnable,
            totalTasks = total
        )
    }

    fun parseLoadAvg1m(content: String): Double? = parseLoadAvg(content)?.load1m

    fun parseThermalMilliC(content: String): Double? {
        val raw = content.trim().toDoubleOrNull() ?: return null
        // Android thermal zones report either milli-Celsius (e.g. 38500) or Celsius (38.5).
        val tempC = if (raw > 200.0) raw / 1000.0 else raw
        return if (tempC in 5.0..120.0) tempC else null
    }

    fun parseAmStartTotalTimeMs(output: String): Double? {
        val match = TOTAL_TIME_REGEX.find(output) ?: return null
        return match.groupValues[1].toDoubleOrNull()
    }

    fun parseBootSnapshotJson(raw: String): BootSnapshotParsed? {
        return try {
            val obj = JSONObject(raw)
            fun optPosDouble(key: String): Double? {
                if (!obj.has(key) || obj.isNull(key)) return null
                val v = obj.optDouble(key, -1.0)
                return if (v >= 0.0 && v.isFinite()) v else null
            }
            BootSnapshotParsed(
                postFsDataMs = optPosDouble("post_fs_data_ms"),
                serviceMs = optPosDouble("service_ms"),
                bootCompletedMs = optPosDouble("boot_completed_ms"),
                rootManager = obj.optString("root_manager", "").ifBlank { null },
                susfsVersion = obj.optString("susfs_version", "").ifBlank { null },
                zygiskEngine = obj.optString("zygisk_engine", "").ifBlank { null },
                metamodule = obj.optString("metamodule", "").ifBlank { null },
                mountMode = obj.optString("mount_mode", "").ifBlank { null },
                moduleCount = if (obj.has("module_count")) obj.optInt("module_count", 0) else null,
                moduleOverlayMountsAtBoot = if (obj.has("module_overlay_mounts_at_boot")) {
                    obj.optInt("module_overlay_mounts_at_boot", 0)
                } else {
                    null
                },
                romOverlayMountsAtBoot = if (obj.has("rom_overlay_mounts_at_boot")) {
                    obj.optInt("rom_overlay_mounts_at_boot", 0)
                } else {
                    null
                }
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Parses `getprop` lines for `ro.boottime.init` / `ro.boottime.zygote` (nanoseconds since boot).
     */
    fun parseBootTimePropsMs(getpropOutput: String): Double? {
        val regex = Regex("\\[ro\\.boottime\\.[^]]+]:\\s*\\[(\\d+)]")
        var maxNs = 0L
        for (m in regex.findAll(getpropOutput)) {
            val ns = m.groupValues[1].toLongOrNull() ?: continue
            if (ns > maxNs) maxNs = ns
        }
        return if (maxNs > 0L) maxNs.toDouble() / 1_000_000.0 else null
    }

    /**
     * Separates root/module OverlayFS mounts (e.g., KSU/APatch/Magisk/Mountify/meta-overlayfs)
     * from stock OEM ROM OverlayFS mounts (e.g., Xiaomi mi_ext/pangu, OPLUS my_product).
     */
    fun classifyOverlayMounts(procMountsContent: String): OverlayMountBreakdown {
        var modCount = 0
        var romCount = 0
        for (rawLine in procMountsContent.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 4 || parts[2] != "overlay") continue
            val src = parts[0].lowercase(Locale.US)
            val opts = parts[3].lowercase(Locale.US)
            val isModuleSource = src == "ksu" ||
                src == "apatch" ||
                src == "magisk" ||
                src == "mountify" ||
                src == "meta-overlayfs" ||
                src == "meta-hybrid" ||
                src.startsWith("ksu_") ||
                src.startsWith("apatch_") ||
                src.startsWith("magisk_") ||
                src.contains("mountify") ||
                src.contains("meta-overlay") ||
                src.contains("hybrid")
            val isModuleOpts = opts.contains("/data/adb/") ||
                opts.contains("/debug_ramdisk/") ||
                opts.contains("/sbin/.magisk/") ||
                opts.contains("/dev/mountify") ||
                opts.contains("/mnt/vendor/ksu") ||
                opts.contains("/data/local/tmp/") ||
                opts.contains("modules/")
            if (isModuleSource || isModuleOpts) {
                modCount++
            } else {
                romCount++
            }
        }
        return OverlayMountBreakdown(
            moduleOverlayCount = modCount,
            stockRomOverlayCount = romCount
        )
    }

    private fun extractFirstLong(line: String): Long {
        val colon = line.indexOf(':')
        if (colon < 0) return 0L
        var i = colon + 1
        val len = line.length
        while (i < len && (line[i] == ' ' || line[i] == '\t')) i++
        var acc = 0L
        var found = false
        while (i < len && line[i] in '0'..'9') {
            acc = acc * 10L + (line[i] - '0')
            found = true
            i++
        }
        return if (found) acc else 0L
    }
}
