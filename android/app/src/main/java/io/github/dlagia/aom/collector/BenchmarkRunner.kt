package io.github.dlagia.aom.collector

import android.content.Context
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.nativebridge.NativeProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

class BenchmarkRunner(private val context: Context) {

    suspend fun run(
        label: String,
        mode: RunMode,
        coldStartComponent: String = "com.android.settings/.Settings",
        onProgress: (Float, String) -> Unit
    ): BenchmarkSnapshot = withContext(Dispatchers.IO) {
        val warnings = mutableListOf<String>()
        val metrics = LinkedHashMap<String, MetricMeasurement>()

        onProgress(0.05f, "Checking root access, baseline sensors, and file descriptors...")
        currentCoroutineContext().ensureActive()

        val fdsBefore = if (NativeProbe.isAvailable()) NativeProbe.nativeCountOpenFds() else -1
        // Capture thermal/RunQ/governor before probes so benchmark load does not contaminate baseline sensors.
        // In root-capable modes, probe via root first to avoid unprivileged sysfs_therm SELinux AVC denials.
        val preRootSensors = if (mode == RunMode.NON_ROOT_ONLY) {
            null
        } else {
            runInterruptible { EnvironmentAudit.readPreCheckSensorsViaRoot() }
        }
        val trustedRootSensors = preRootSensors?.takeIf { it.rootGranted }
        val rootAvailable = trustedRootSensors != null
        val useRoot = when (mode) {
            RunMode.NON_ROOT_ONLY -> false
            RunMode.AUTO -> rootAvailable
            RunMode.ROOT_FULL -> rootAvailable
        }
        val baselineSensors = if (trustedRootSensors != null) {
            trustedRootSensors
        } else {
            val preUnprivTemp = EnvironmentAudit.readCpuTempC(useRoot = false)
            val preUnprivLoad = EnvironmentAudit.sampleLoadAvg()
            val preUnprivGov = EnvironmentAudit.readCpuGovernor(useRoot = false)
            RootPreCheckSensors(
                rootGranted = false,
                cpuTempC = preUnprivTemp,
                loadAvg1m = preUnprivLoad?.load1m,
                runnableTasks = preUnprivLoad?.runnableTasks,
                cpuGovernor = preUnprivGov
            )
        }
        if (mode == RunMode.ROOT_FULL && !rootAvailable) {
            warnings += "Root Full mode selected, but su access is unavailable. Falling back to Non-Root."
        }

        // 1. Native C++17 VFS + Procfs + PLT/Syscall + Self-Process Audit (App UID)
        onProgress(0.20f, "Running Native C++17 Probe (VFS, SuSFS paths, procfs, PLT/syscall)...")
        currentCoroutineContext().ensureActive()
        val nativeFdsBefore = if (NativeProbe.isAvailable()) NativeProbe.nativeCountOpenFds() else -1
        val nativeRes = NativeProbe.runNativeSuite()
        var nativeFdsAfter = if (NativeProbe.isAvailable()) NativeProbe.nativeCountOpenFds() else -1
        if (isFdGrowthSuspicious(nativeFdsBefore, nativeFdsAfter, NATIVE_PROBE_FD_TRANSIENT_TOLERANCE)) {
            // Allow transient UI/RenderThread GPU fence & Binder FDs to settle before warning.
            delay(60L)
            nativeFdsAfter = NativeProbe.nativeCountOpenFds()
        }
        if (isFdGrowthSuspicious(nativeFdsBefore, nativeFdsAfter, NATIVE_PROBE_FD_TRANSIENT_TOLERANCE)) {
            warnings += "Native probe FD delta detected: before=$nativeFdsBefore, after=$nativeFdsAfter."
        }

        metrics["vfs_stat_existing_ns"] = MetricMeasurement(
            key = "vfs_stat_existing_ns",
            value = nativeRes.statExistingNs.median,
            stats = nativeRes.statExistingNs,
            detail = "clock=${nativeRes.clockSource}, p95=${"%.0f".format(Locale.US, nativeRes.statExistingNs.p95)} ns"
        )
        metrics["vfs_stat_sus_paths_ns"] = MetricMeasurement(
            key = "vfs_stat_sus_paths_ns",
            value = nativeRes.statSusPathsNs.median,
            stats = nativeRes.statSusPathsNs,
            detail = "UID=${nativeRes.uid}, p95=${"%.0f".format(Locale.US, nativeRes.statSusPathsNs.p95)} ns"
        )
        metrics["vfs_open_close_ns"] = MetricMeasurement(
            key = "vfs_open_close_ns",
            value = nativeRes.openCloseExistingNs.median,
            stats = nativeRes.openCloseExistingNs,
            detail = "RAII UniqueFd, p95=${"%.0f".format(Locale.US, nativeRes.openCloseExistingNs.p95)} ns"
        )
        val scanDirLabel = nativeRes.scanDirUsed.ifBlank { "none" }
        metrics["vfs_getdents64_ns"] = MetricMeasurement(
            key = "vfs_getdents64_ns",
            value = nativeRes.getdents64DirNs.median,
            stats = nativeRes.getdents64DirNs,
            detail = "dir=$scanDirLabel, entries=${nativeRes.scanDirEntryCount}"
        )
        if (nativeRes.scanDirEntryCount == 0L) {
            warnings += "VFS getdents64 directory scan read 0 entries (dir=$scanDirLabel); directory permissions restricted."
        }
        metrics["proc_maps_read_us"] = MetricMeasurement(
            key = "proc_maps_read_us",
            value = nativeRes.readProcMapsUs.median,
            stats = nativeRes.readProcMapsUs,
            detail = "VMAs=${nativeRes.totalVmas}, anon_rwx=${nativeRes.anonRwxVmas}"
        )
        metrics["proc_mountinfo_read_us"] = MetricMeasurement(
            key = "proc_mountinfo_read_us",
            value = nativeRes.readProcMountinfoUs.median,
            stats = nativeRes.readProcMountinfoUs,
            detail = "mounts=${nativeRes.totalVisibleMounts}, overlay=${nativeRes.overlayMounts}"
        )
        metrics["hook_plt_faccessat_ratio"] = MetricMeasurement(
            key = "hook_plt_faccessat_ratio",
            value = nativeRes.faccessatWrapperRatio,
            detail = "libc=${"%.0f".format(Locale.US, nativeRes.libcFaccessatNs.median)}ns / raw=${"%.0f".format(Locale.US, nativeRes.rawSysFaccessatNs.median)}ns"
        )
        metrics["mem_self_pss_kb"] = MetricMeasurement(
            key = "mem_self_pss_kb",
            value = nativeRes.selfPssKb.toDouble(),
            detail = "RSS=${nativeRes.selfRssKb} KB, PrivDirty=${nativeRes.selfPrivateDirtyKb} KB, source=${if (nativeRes.usedSmapsRollup) "smaps_rollup" else "smaps"}"
        )
        metrics["mem_self_vmas"] = MetricMeasurement(
            key = "mem_self_vmas",
            value = nativeRes.totalVmas.toDouble(),
            detail = "shared_so=${nativeRes.sharedLibVmas}, anon_rwx=${nativeRes.anonRwxVmas}"
        )
        metrics["mem_visible_mounts"] = MetricMeasurement(
            key = "mem_visible_mounts",
            value = nativeRes.totalVisibleMounts.toDouble(),
            detail = "overlay=${nativeRes.overlayMounts}, tmpfs=${nativeRes.tmpfsMounts}"
        )
        metrics["cpu_kernel_ratio_pct"] = MetricMeasurement(
            key = "cpu_kernel_ratio_pct",
            value = nativeRes.kernelCpuRatio * 100.0,
            detail = "user=${nativeRes.rusageUserUs}us, sys=${nativeRes.rusageSysUs}us"
        )
        metrics["cpu_involuntary_csw"] = MetricMeasurement(
            key = "cpu_involuntary_csw",
            value = nativeRes.rusageNivcsw.toDouble(),
            detail = "voluntary=${nativeRes.rusageNvcsw}, involuntary=${nativeRes.rusageNivcsw}"
        )
        if (nativeRes.rusageNivcsw >= 200L) {
            warnings += "High involuntary context switches (${nativeRes.rusageNivcsw}): background CPU contention detected."
        }

        // 2. ART / JNI / Reflection / Binder microbenchmarks
        onProgress(0.50f, "Measuring ART, JNI boundary, Reflection, and Binder IPC latency...")
        currentCoroutineContext().ensureActive()

        val jniStats = NativeProbe.benchmarkJniBoundaryNs()
        metrics["hook_jni_noop_ns"] = MetricMeasurement(
            key = "hook_jni_noop_ns",
            value = jniStats.median,
            stats = jniStats,
            detail = "p95=${"%.1f".format(Locale.US, jniStats.p95)} ns"
        )

        val reflectStats = NativeProbe.benchmarkArtReflectionNs()
        metrics["hook_art_reflect_ns"] = MetricMeasurement(
            key = "hook_art_reflect_ns",
            value = reflectStats.median,
            stats = reflectStats,
            detail = "p95=${"%.1f".format(Locale.US, reflectStats.p95)} ns"
        )

        val binderStats = NativeProbe.benchmarkBinderIpcUs()
        metrics["hook_binder_ipc_us"] = MetricMeasurement(
            key = "hook_binder_ipc_us",
            value = binderStats.median,
            stats = binderStats,
            detail = "AMS getMyMemoryState (uncached), p95=${"%.1f".format(Locale.US, binderStats.p95)} us"
        )

        // 3. Environment & Root System/Kernel/Zygote/Boot Audit
        onProgress(0.70f, "Auditing environment, Kernel Slab, and Zygote memory...")
        currentCoroutineContext().ensureActive()
        val env = runInterruptible {
            EnvironmentAudit.buildEnvironmentInfo(
                context = context,
                rootAvailable = rootAvailable,
                rootUsed = useRoot,
                hookMarkers = nativeRes.detectedHookMarkers,
                baselineSensors = baselineSensors
            )
        }

        if (env.cpuTempC != null && env.cpuTempC >= 44.0) {
            warnings += "Elevated CPU temperature (${"%.1f".format(Locale.US, env.cpuTempC)}C). Results may reflect thermal throttling."
        }
        val cores = StatsEngine.normalizeCpuCores(env.cpuCores)
        val elevatedRunQ = StatsEngine.elevatedRunnableThreshold(cores)
        if (env.runnableTasks != null) {
            if (env.runnableTasks >= elevatedRunQ) {
                warnings += "Busy active CPU queue (RunQ=${env.runnableTasks}/$cores cores). Let the device idle before comparing."
            }
        } else if (env.loadAvg1m != null && (env.loadAvg1m / cores.toDouble()) >= 0.4375) {
            warnings += "Elevated 1m load average (${"%.2f".format(Locale.US, env.loadAvg1m)}). Let the device idle before comparing."
        }

        if (useRoot) {
            collectRootSystemMetrics(metrics, warnings)
            currentCoroutineContext().ensureActive()

            if (mode == RunMode.ROOT_FULL) {
                onProgress(0.85f, "Running Cold-Start Benchmark (target opens 3x on screen, then returns here)...")
                collectColdStartMetric(coldStartComponent, metrics, warnings, onProgress)
            }
        }

        var fdsAfter = if (NativeProbe.isAvailable()) NativeProbe.nativeCountOpenFds() else -1
        if (isFdGrowthSuspicious(fdsBefore, fdsAfter, PROCESS_RUN_FD_TRANSIENT_TOLERANCE)) {
            delay(60L)
            fdsAfter = NativeProbe.nativeCountOpenFds()
        }
        if (isFdGrowthSuspicious(fdsBefore, fdsAfter, PROCESS_RUN_FD_TRANSIENT_TOLERANCE)) {
            warnings += "Process FD growth during run: before=$fdsBefore, after=$fdsAfter."
        }

        onProgress(1.0f, "Completed.")

        BenchmarkSnapshot(
            id = UUID.randomUUID().toString(),
            label = label.trim().ifBlank { "Snapshot ${System.currentTimeMillis() % 10000}" },
            timestampMs = System.currentTimeMillis(),
            mode = mode,
            environment = env,
            metrics = metrics,
            openFdsBefore = fdsBefore,
            openFdsAfter = fdsAfter,
            warnings = warnings
        )
    }

    private suspend fun collectRootSystemMetrics(
        metrics: MutableMap<String, MetricMeasurement>,
        warnings: MutableList<String>
    ) {
        currentCoroutineContext().ensureActive()
        val memRes = runInterruptible { SafeSuExecutor.runSu("cat /proc/meminfo", 4000L) }
        if (memRes.ok) {
            val parsed = ProcParsers.parseMemInfo(memRes.stdout)
            if (parsed.slabKb > 0L) {
                metrics["mem_kernel_slab_kb"] = MetricMeasurement(
                    key = "mem_kernel_slab_kb",
                    value = parsed.slabKb.toDouble(),
                    detail = "SReclaimable=${parsed.sReclaimableKb} KB, SUnreclaim=${parsed.sUnreclaimKb} KB, PageTables=${parsed.pageTablesKb} KB"
                )
            }
        } else {
            warnings += "Failed to read /proc/meminfo via root."
        }

        currentCoroutineContext().ensureActive()
        val zygoteScript = """
            for p in ${'$'}(pidof zygote64 zygote 2>/dev/null); do
                if [ -r "/proc/${'$'}p/smaps_rollup" ]; then
                    cat "/proc/${'$'}p/smaps_rollup"
                elif [ -r "/proc/${'$'}p/smaps" ]; then
                    grep -E '^(Rss|Pss|Private_Dirty|Private_Clean|SwapPss):' "/proc/${'$'}p/smaps"
                fi
            done
        """.trimIndent()
        val zygRes = runInterruptible { SafeSuExecutor.runSu(zygoteScript, 6000L) }
        if (zygRes.ok && zygRes.stdout.isNotBlank()) {
            val parsed = ProcParsers.parseSmapsOrRollup(zygRes.stdout)
            if (parsed.pssKb > 0L) {
                metrics["mem_zygote_pss_kb"] = MetricMeasurement(
                    key = "mem_zygote_pss_kb",
                    value = parsed.pssKb.toDouble(),
                    detail = "RSS=${parsed.rssKb} KB, PrivDirty=${parsed.privateDirtyKb} KB"
                )
            }
        }

        currentCoroutineContext().ensureActive()
        val sysSrvScript = """
            p=${'$'}(pidof system_server 2>/dev/null | awk '{print ${'$'}1}')
            if [ -n "${'$'}p" ]; then
                if [ -r "/proc/${'$'}p/smaps_rollup" ]; then
                    cat "/proc/${'$'}p/smaps_rollup"
                elif [ -r "/proc/${'$'}p/smaps" ]; then
                    grep -E '^(Rss|Pss|Private_Dirty|Private_Clean|SwapPss):' "/proc/${'$'}p/smaps"
                fi
            fi
        """.trimIndent()
        val sysRes = runInterruptible { SafeSuExecutor.runSu(sysSrvScript, 6000L) }
        if (sysRes.ok && sysRes.stdout.isNotBlank()) {
            val parsed = ProcParsers.parseSmapsOrRollup(sysRes.stdout)
            if (parsed.pssKb > 0L) {
                metrics["mem_system_server_pss_kb"] = MetricMeasurement(
                    key = "mem_system_server_pss_kb",
                    value = parsed.pssKb.toDouble(),
                    detail = "RSS=${parsed.rssKb} KB, PrivDirty=${parsed.privateDirtyKb} KB"
                )
            }
        }

        currentCoroutineContext().ensureActive()
        val bootRes = runInterruptible { SafeSuExecutor.runSu("cat /data/adb/aom/boot_snapshot.json 2>/dev/null", 3000L) }
        var gotBootCompleted = false
        if (bootRes.ok && bootRes.stdout.trim().startsWith("{")) {
            val boot = ProcParsers.parseBootSnapshotJson(bootRes.stdout)
            if (boot != null) {
                if (boot.postFsDataMs != null) {
                    metrics["boot_post_fs_data_ms"] = MetricMeasurement(
                        key = "boot_post_fs_data_ms",
                        value = boot.postFsDataMs,
                        detail = "Source: aom-collector (post-fs-data.sh)"
                    )
                }
                if (boot.bootCompletedMs != null) {
                    metrics["boot_completed_ms"] = MetricMeasurement(
                        key = "boot_completed_ms",
                        value = boot.bootCompletedMs,
                        detail = "Source: aom-collector (boot-completed.sh), service=${boot.serviceMs?.let { "%.0f ms".format(Locale.US, it) } ?: "N/A"}"
                    )
                    gotBootCompleted = true
                }
            }
        }
        if (!gotBootCompleted) {
            currentCoroutineContext().ensureActive()
            val propRes = runInterruptible { SafeSuExecutor.runSu("getprop | grep ro.boottime", 3000L) }
            val fallbackMs = if (propRes.ok) ProcParsers.parseBootTimePropsMs(propRes.stdout) else null
            if (fallbackMs != null) {
                metrics["boot_completed_ms"] = MetricMeasurement(
                    key = "boot_completed_ms",
                    value = fallbackMs,
                    detail = "Fallback: ro.boottime.* (install aom-collector module for exact post-fs-data/service phases)"
                )
            }
        }
    }

    private suspend fun collectColdStartMetric(
        component: String,
        metrics: MutableMap<String, MetricMeasurement>,
        warnings: MutableList<String>,
        onProgress: (Float, String) -> Unit
    ) {
        val validationError = validateColdStartTarget(component, context.packageName)
        if (validationError != null) {
            warnings += validationError
            return
        }
        val pkg = component.substringBefore('/')
        val times = mutableListOf<Double>()
        var launchedTarget = false
        try {
            repeat(3) { idx ->
                currentCoroutineContext().ensureActive()
                onProgress(
                    0.85f + (idx * 0.04f),
                    "Cold-Start run ${idx + 1}/3: launching $pkg (will return here automatically)..."
                )
                runInterruptible { SafeSuExecutor.runSu("am force-stop '$pkg'", 4000L) }
                currentCoroutineContext().ensureActive()
                delay(600L)
                currentCoroutineContext().ensureActive()
                launchedTarget = true
                val startRes = runInterruptible { SafeSuExecutor.runSu("am start -W -n '$component'", 10000L) }
                currentCoroutineContext().ensureActive()
                if (startRes.ok) {
                    val ms = ProcParsers.parseAmStartTotalTimeMs(startRes.stdout)
                    if (ms != null) times += ms
                }
            }
        } finally {
            if (launchedTarget) {
                val selfPkg = context.packageName
                if (SafeSuExecutor.isValidPackage(selfPkg)) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        // Clear any stale thread interrupt from cancellation so returning AOM
                        // to foreground is not immediately aborted inside SafeSuExecutor.
                        val hadInterrupt = Thread.interrupted()
                        try {
                            // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_SINGLE_TOP | FLAG_ACTIVITY_REORDER_TO_FRONT (0x30020000)
                            SafeSuExecutor.runSu(
                                "am start -n '$selfPkg/.ui.MainActivity' -f 0x30020000",
                                4000L
                            )
                        } finally {
                            if (hadInterrupt) Thread.currentThread().interrupt()
                        }
                    }
                }
            }
        }
        if (times.isNotEmpty()) {
            val stats = StatsEngine.computeStats(times)
            metrics["cold_start_ms"] = MetricMeasurement(
                key = "cold_start_ms",
                value = stats.median,
                stats = stats,
                detail = "target=$component, runs=${times.size}, min=${"%.0f".format(Locale.US, stats.min)}ms, max=${"%.0f".format(Locale.US, stats.max)}ms"
            )
        } else {
            warnings += "Cold-start benchmark failed for $component."
        }
    }

    companion object {
        // /proc/self/fd is process-wide; Compose/RenderThread GPU fences and Binder calls
        // routinely churn 2-6 transient FDs while native probes execute on another thread.
        internal const val NATIVE_PROBE_FD_TRANSIENT_TOLERANCE = 8
        internal const val PROCESS_RUN_FD_TRANSIENT_TOLERANCE = 12

        internal fun isFdGrowthSuspicious(before: Int, after: Int, tolerance: Int): Boolean {
            return before >= 0 && after >= 0 &&
                after.toLong() > before.toLong() + tolerance.coerceAtLeast(0).toLong()
        }

        internal fun validateColdStartTarget(component: String, selfPackageName: String): String? {
            if (!SafeSuExecutor.isValidComponent(component)) {
                return "Invalid cold-start component format: $component"
            }
            val pkg = component.substringBefore('/')
            if (!SafeSuExecutor.isValidPackage(pkg)) {
                return "Invalid cold-start package name: $pkg"
            }
            if (pkg == selfPackageName) {
                return "Cold-start target cannot be Android Overhead Meter itself ($pkg)."
            }
            return null
        }
    }
}
