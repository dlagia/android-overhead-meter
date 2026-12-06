package io.github.dlagia.aom.collector

import android.content.Context
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.nativebridge.NativeProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

        onProgress(0.05f, "Memeriksa akses root & baseline FD...")
        currentCoroutineContext().ensureActive()

        val fdsBefore = if (NativeProbe.isAvailable()) NativeProbe.nativeCountOpenFds() else -1
        val rootAvailable = if (mode == RunMode.NON_ROOT_ONLY) false else SafeSuExecutor.isRootAvailable()
        val useRoot = when (mode) {
            RunMode.NON_ROOT_ONLY -> false
            RunMode.AUTO -> rootAvailable
            RunMode.ROOT_FULL -> rootAvailable
        }
        if (mode == RunMode.ROOT_FULL && !rootAvailable) {
            warnings += "Mode Root Full dipilih, tetapi akses su tidak tersedia. Beralih ke Non-Root."
        }

        // 1. Native C++17 VFS + Procfs + PLT/Syscall + Self-Process Audit (App UID!)
        onProgress(0.20f, "Menjalankan Native C++17 Probe (VFS, SuSFS paths, procfs, PLT/syscall)...")
        currentCoroutineContext().ensureActive()
        val nativeRes = NativeProbe.runNativeSuite()

        metrics["vfs_stat_existing_ns"] = MetricMeasurement(
            key = "vfs_stat_existing_ns",
            value = nativeRes.statExistingNs.median,
            stats = nativeRes.statExistingNs,
            detail = "clock=${nativeRes.clockSource}, p95=${"%.0f".format(nativeRes.statExistingNs.p95)} ns"
        )
        metrics["vfs_stat_sus_paths_ns"] = MetricMeasurement(
            key = "vfs_stat_sus_paths_ns",
            value = nativeRes.statSusPathsNs.median,
            stats = nativeRes.statSusPathsNs,
            detail = "UID=${nativeRes.uid}, p95=${"%.0f".format(nativeRes.statSusPathsNs.p95)} ns"
        )
        metrics["vfs_open_close_ns"] = MetricMeasurement(
            key = "vfs_open_close_ns",
            value = nativeRes.openCloseExistingNs.median,
            stats = nativeRes.openCloseExistingNs,
            detail = "RAII UniqueFd, p95=${"%.0f".format(nativeRes.openCloseExistingNs.p95)} ns"
        )
        metrics["vfs_getdents64_ns"] = MetricMeasurement(
            key = "vfs_getdents64_ns",
            value = nativeRes.getdents64DirNs.median,
            stats = nativeRes.getdents64DirNs,
            detail = "entries=${nativeRes.scanDirEntryCount}"
        )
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
            detail = "libc=${"%.0f".format(nativeRes.libcFaccessatNs.median)}ns / raw=${"%.0f".format(nativeRes.rawSysFaccessatNs.median)}ns"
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

        // 2. ART / JNI / Reflection / Binder microbenchmarks
        onProgress(0.50f, "Mengukur latensi ART, JNI boundary, Reflection & Binder IPC...")
        currentCoroutineContext().ensureActive()

        val jniStats = NativeProbe.benchmarkJniBoundaryNs()
        metrics["hook_jni_noop_ns"] = MetricMeasurement(
            key = "hook_jni_noop_ns",
            value = jniStats.median,
            stats = jniStats,
            detail = "p95=${"%.1f".format(jniStats.p95)} ns"
        )

        val reflectStats = NativeProbe.benchmarkArtReflectionNs()
        metrics["hook_art_reflect_ns"] = MetricMeasurement(
            key = "hook_art_reflect_ns",
            value = reflectStats.median,
            stats = reflectStats,
            detail = "p95=${"%.1f".format(reflectStats.p95)} ns"
        )

        val binderStats = NativeProbe.benchmarkBinderPackageManagerUs(context)
        metrics["hook_binder_ipc_us"] = MetricMeasurement(
            key = "hook_binder_ipc_us",
            value = binderStats.median,
            stats = binderStats,
            detail = "getPackageInfo(self), p95=${"%.1f".format(binderStats.p95)} us"
        )

        // 3. Environment & Root System/Kernel/Zygote/Boot Audit
        onProgress(0.70f, "Mengumpulkan audit lingkungan, Kernel Slab & Zygote...")
        currentCoroutineContext().ensureActive()
        val env = EnvironmentAudit.buildEnvironmentInfo(
            context = context,
            rootAvailable = rootAvailable,
            rootUsed = useRoot,
            hookMarkers = nativeRes.detectedHookMarkers
        )

        if (env.cpuTempC != null && env.cpuTempC >= 45.0) {
            warnings += "Suhu CPU tinggi (${"%.1f".format(env.cpuTempC)}C). Hasil dapat dipengaruhi thermal throttling."
        }
        if (env.loadAvg1m != null && env.loadAvg1m >= 4.0) {
            warnings += "Load average 1m tinggi (${"%.2f".format(env.loadAvg1m)}). Tunggu perangkat idle agar presisi."
        }

        if (useRoot) {
            collectRootSystemMetrics(metrics, warnings)
            currentCoroutineContext().ensureActive()

            if (mode == RunMode.ROOT_FULL) {
                onProgress(0.85f, "Menjalankan Cold-Start Benchmark (am start -W, 3 run)...")
                collectColdStartMetric(coldStartComponent, metrics, warnings)
            }
        }

        val fdsAfter = if (NativeProbe.isAvailable()) NativeProbe.nativeCountOpenFds() else -1
        if (fdsBefore >= 0 && fdsAfter >= 0 && fdsAfter > fdsBefore + 2) {
            warnings += "Audit internal FD: sebelum=$fdsBefore, sesudah=$fdsAfter."
        }

        onProgress(1.0f, "Selesai.")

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

    private fun collectRootSystemMetrics(
        metrics: MutableMap<String, MetricMeasurement>,
        warnings: MutableList<String>
    ) {
        // /proc/meminfo -> Kernel Slab
        val memRes = SafeSuExecutor.runSu("cat /proc/meminfo", 4000L)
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
            warnings += "Gagal membaca /proc/meminfo via root."
        }

        // Zygote64 + Zygote PSS (supports both smaps_rollup and Linux 4.14 smaps fallback)
        val zygoteScript = """
            for p in ${'$'}(pidof zygote64 zygote 2>/dev/null); do
                if [ -r "/proc/${'$'}p/smaps_rollup" ]; then
                    cat "/proc/${'$'}p/smaps_rollup"
                elif [ -r "/proc/${'$'}p/smaps" ]; then
                    grep -E '^(Rss|Pss|Private_Dirty|Private_Clean|SwapPss):' "/proc/${'$'}p/smaps"
                fi
            done
        """.trimIndent()
        val zygRes = SafeSuExecutor.runSu(zygoteScript, 6000L)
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

        // system_server PSS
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
        val sysRes = SafeSuExecutor.runSu(sysSrvScript, 6000L)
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

        // Boot phase timings from zero-daemon Root Module Collector (/data/adb/aom/boot_snapshot.json)
        val bootRes = SafeSuExecutor.runSu("cat /data/adb/aom/boot_snapshot.json 2>/dev/null", 3000L)
        var gotBootCompleted = false
        if (bootRes.ok && bootRes.stdout.trim().startsWith("{")) {
            val boot = ProcParsers.parseBootSnapshotJson(bootRes.stdout)
            if (boot != null) {
                if (boot.postFsDataMs != null) {
                    metrics["boot_post_fs_data_ms"] = MetricMeasurement(
                        key = "boot_post_fs_data_ms",
                        value = boot.postFsDataMs,
                        detail = "Sumber: aom-collector (post-fs-data.sh)"
                    )
                }
                if (boot.bootCompletedMs != null) {
                    metrics["boot_completed_ms"] = MetricMeasurement(
                        key = "boot_completed_ms",
                        value = boot.bootCompletedMs,
                        detail = "Sumber: aom-collector (boot-completed.sh), service=${boot.serviceMs?.let { "%.0f ms".format(it) } ?: "N/A"}"
                    )
                    gotBootCompleted = true
                }
            }
        }
        if (!gotBootCompleted) {
            val propRes = SafeSuExecutor.runSu("getprop | grep ro.boottime", 3000L)
            val fallbackMs = if (propRes.ok) ProcParsers.parseBootTimePropsMs(propRes.stdout) else null
            if (fallbackMs != null) {
                metrics["boot_completed_ms"] = MetricMeasurement(
                    key = "boot_completed_ms",
                    value = fallbackMs,
                    detail = "Fallback: ro.boottime.* (install modul aom-collector untuk fase post-fs-data/service presisi)"
                )
            }
        }
    }

    private fun collectColdStartMetric(
        component: String,
        metrics: MutableMap<String, MetricMeasurement>,
        warnings: MutableList<String>
    ) {
        if (!SafeSuExecutor.isValidComponent(component)) {
            warnings += "Format component cold-start tidak valid: $component"
            return
        }
        val pkg = component.substringBefore('/')
        if (!SafeSuExecutor.isValidPackage(pkg)) {
            warnings += "Nama package cold-start tidak valid: $pkg"
            return
        }
        val times = mutableListOf<Double>()
        repeat(3) {
            SafeSuExecutor.runSu("am force-stop $pkg", 4000L)
            Thread.sleep(600L)
            val startRes = SafeSuExecutor.runSu("am start -W -n $component", 10000L)
            if (startRes.ok) {
                val ms = ProcParsers.parseAmStartTotalTimeMs(startRes.stdout)
                if (ms != null) times += ms
            }
        }
        // Return target cleanly to background without leaving force-stopped app stuck in foreground
        if (times.isNotEmpty()) {
            val stats = StatsEngine.computeStats(times)
            metrics["cold_start_ms"] = MetricMeasurement(
                key = "cold_start_ms",
                value = stats.median,
                stats = stats,
                detail = "target=$component, runs=${times.size}, min=${"%.0f".format(stats.min)}ms, max=${"%.0f".format(stats.max)}ms"
            )
        } else {
            warnings += "Cold-start benchmark gagal pada $component."
        }
    }
}
