package io.github.dlagia.aom.nativebridge

import android.app.ActivityManager
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.SampleStats
import org.json.JSONObject
import java.lang.reflect.Method

data class NativeProbeResult(
    val clockSource: String,
    val uid: Int,
    val pid: Int,
    val statExistingNs: SampleStats,
    val statSusPathsNs: SampleStats,
    val openCloseExistingNs: SampleStats,
    val getdents64DirNs: SampleStats,
    val scanDirUsed: String,
    val scanDirEntryCount: Long,
    val readProcMapsUs: SampleStats,
    val readProcMountinfoUs: SampleStats,
    val readProcStatusUs: SampleStats,
    val libcGetpidNs: SampleStats,
    val rawSysGetpidNs: SampleStats,
    val libcFaccessatNs: SampleStats,
    val rawSysFaccessatNs: SampleStats,
    val getpidWrapperRatio: Double,
    val faccessatWrapperRatio: Double,
    val rusageUserUs: Long,
    val rusageSysUs: Long,
    val rusageNvcsw: Long,
    val rusageNivcsw: Long,
    val kernelCpuRatio: Double,
    val totalVmas: Long,
    val sharedLibVmas: Long,
    val anonRwxVmas: Long,
    val detectedHookMarkers: List<String>,
    val totalVisibleMounts: Long,
    val overlayMounts: Long,
    val tmpfsMounts: Long,
    val selfRssKb: Long,
    val selfPssKb: Long,
    val selfPrivateDirtyKb: Long,
    val usedSmapsRollup: Boolean
)

object NativeProbe {
    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var blackhole: Long = 0L

    init {
        try {
            System.loadLibrary("aom_jni")
            loaded = true
        } catch (_: UnsatisfiedLinkError) {
            loaded = false
        }
    }

    fun isAvailable(): Boolean = loaded

    @JvmStatic
    external fun nativeNoopPing(seed: Long): Long

    @JvmStatic
    external fun nativeRunProbeSuite(
        vfsIterations: Int,
        procfsIterations: Int,
        syscallIterations: Int
    ): String

    @JvmStatic
    external fun nativeCountOpenFds(): Int

    @JvmStatic
    fun reflectTarget(x: Long): Long = (x * 31L) xor 0x12345678L

    fun runNativeSuite(
        vfsIterations: Int = 400,
        procfsIterations: Int = 60,
        syscallIterations: Int = 2000
    ): NativeProbeResult {
        check(loaded) { "Failed to load native library libaom_jni.so." }
        val jsonStr = nativeRunProbeSuite(vfsIterations, procfsIterations, syscallIterations)
        return parseNativeJson(jsonStr)
    }

    fun benchmarkJniBoundaryNs(batches: Int = 80, callsPerBatch: Int = 100): SampleStats {
        if (!loaded) return SampleStats()
        var acc = 1L
        // JIT warmup
        repeat(20) {
            for (i in 0 until callsPerBatch) {
                acc = nativeNoopPing(acc + i)
            }
        }
        val samples = ArrayList<Double>(batches)
        repeat(batches) {
            val t0 = System.nanoTime()
            for (i in 0 until callsPerBatch) {
                acc = nativeNoopPing(acc + i)
            }
            val t1 = System.nanoTime()
            if (t1 >= t0) {
                samples.add((t1 - t0).toDouble() / callsPerBatch.toDouble())
            }
        }
        blackhole = acc
        return StatsEngine.computeStats(samples)
    }

    fun benchmarkArtReflectionNs(batches: Int = 80, callsPerBatch: Int = 50): SampleStats {
        val method: Method = NativeProbe::class.java.getMethod(
            "reflectTarget",
            Long::class.javaPrimitiveType
        )
        var acc = 7L
        repeat(15) {
            for (i in 0 until callsPerBatch) {
                acc = (method.invoke(null, acc + i) as Long)
            }
        }
        val samples = ArrayList<Double>(batches)
        repeat(batches) {
            val t0 = System.nanoTime()
            for (i in 0 until callsPerBatch) {
                acc = (method.invoke(null, acc + i) as Long)
            }
            val t1 = System.nanoTime()
            if (t1 >= t0) {
                samples.add((t1 - t0).toDouble() / callsPerBatch.toDouble())
            }
        }
        blackhole = acc
        return StatsEngine.computeStats(samples)
    }

    /**
     * Measures uncached synchronous Binder IPC round-trip latency to system_server
     * (ActivityManagerService.getMyMemoryState). Unlike PackageManager.getPackageInfo,
     * this call is never served from Android 11+ PropertyInvalidatedCache and allocates
     * zero objects inside the timed loop.
     */
    fun benchmarkBinderIpcUs(iterations: Int = 60): SampleStats {
        val info = ActivityManager.RunningAppProcessInfo()
        var acc = 0L

        // Warmup Binder thread & JIT
        repeat(10) {
            ActivityManager.getMyMemoryState(info)
            acc += info.importance.toLong()
        }

        val samples = ArrayList<Double>(iterations)
        repeat(iterations) {
            val t0 = System.nanoTime()
            ActivityManager.getMyMemoryState(info)
            val t1 = System.nanoTime()
            acc += info.importance.toLong()
            if (t1 >= t0) {
                samples.add((t1 - t0).toDouble() / 1000.0)
            }
        }
        blackhole = acc
        return StatsEngine.computeStats(samples)
    }

    private fun finiteOrZero(v: Double): Double = if (v.isFinite()) v else 0.0

    private fun parseStats(obj: JSONObject?): SampleStats {
        if (obj == null) return SampleStats()
        return SampleStats(
            count = obj.optInt("count", 0).coerceAtLeast(0),
            min = finiteOrZero(obj.optDouble("min", 0.0)),
            p25 = finiteOrZero(obj.optDouble("p25", 0.0)),
            median = finiteOrZero(obj.optDouble("median", 0.0)),
            p75 = finiteOrZero(obj.optDouble("p75", 0.0)),
            p95 = finiteOrZero(obj.optDouble("p95", 0.0)),
            p99 = finiteOrZero(obj.optDouble("p99", 0.0)),
            max = finiteOrZero(obj.optDouble("max", 0.0)),
            mean = finiteOrZero(obj.optDouble("mean", 0.0)),
            iqr = finiteOrZero(obj.optDouble("iqr", 0.0)),
            mad = finiteOrZero(obj.optDouble("mad", 0.0)),
            robustSigma = finiteOrZero(obj.optDouble("robust_sigma", 0.0)),
            robustCvPct = finiteOrZero(obj.optDouble("robust_cv_pct", 0.0))
        )
    }

    internal fun parseNativeJson(raw: String): NativeProbeResult {
        val root = JSONObject(raw)
        val maps = root.optJSONObject("maps_audit")
        val markers = mutableListOf<String>()
        val markerArr = maps?.optJSONArray("detected_hook_markers")
        if (markerArr != null) {
            for (i in 0 until markerArr.length()) {
                markers += markerArr.optString(i)
            }
        }
        val mount = root.optJSONObject("mountinfo_audit")
        val mem = root.optJSONObject("self_memory")

        return NativeProbeResult(
            clockSource = root.optString("clock_source", "CLOCK_MONOTONIC"),
            uid = root.optInt("uid", -1),
            pid = root.optInt("pid", -1),
            statExistingNs = parseStats(root.optJSONObject("stat_existing_ns")),
            statSusPathsNs = parseStats(root.optJSONObject("stat_sus_paths_ns")),
            openCloseExistingNs = parseStats(root.optJSONObject("open_close_existing_ns")),
            getdents64DirNs = parseStats(root.optJSONObject("getdents64_dir_ns")),
            scanDirUsed = root.optString("scan_dir_used", ""),
            scanDirEntryCount = root.optLong("scan_dir_entry_count", 0L),
            readProcMapsUs = parseStats(root.optJSONObject("read_proc_maps_us")),
            readProcMountinfoUs = parseStats(root.optJSONObject("read_proc_mountinfo_us")),
            readProcStatusUs = parseStats(root.optJSONObject("read_proc_status_us")),
            libcGetpidNs = parseStats(root.optJSONObject("libc_getpid_ns")),
            rawSysGetpidNs = parseStats(root.optJSONObject("raw_sys_getpid_ns")),
            libcFaccessatNs = parseStats(root.optJSONObject("libc_faccessat_ns")),
            rawSysFaccessatNs = parseStats(root.optJSONObject("raw_sys_faccessat_ns")),
            getpidWrapperRatio = finiteOrZero(root.optDouble("getpid_wrapper_ratio", 0.0)),
            faccessatWrapperRatio = finiteOrZero(root.optDouble("faccessat_wrapper_ratio", 0.0)),
            rusageUserUs = root.optLong("rusage_user_us", 0L),
            rusageSysUs = root.optLong("rusage_sys_us", 0L),
            rusageNvcsw = root.optLong("rusage_nvcsw", 0L),
            rusageNivcsw = root.optLong("rusage_nivcsw", 0L),
            kernelCpuRatio = finiteOrZero(root.optDouble("kernel_cpu_ratio", 0.0)),
            totalVmas = maps?.optLong("total_vmas", 0L) ?: 0L,
            sharedLibVmas = maps?.optLong("shared_lib_vmas", 0L) ?: 0L,
            anonRwxVmas = maps?.optLong("anon_rwx_vmas", 0L) ?: 0L,
            detectedHookMarkers = markers,
            totalVisibleMounts = mount?.optLong("total_mounts", 0L) ?: 0L,
            overlayMounts = mount?.optLong("overlay_mounts", 0L) ?: 0L,
            tmpfsMounts = mount?.optLong("tmpfs_mounts", 0L) ?: 0L,
            selfRssKb = mem?.optLong("rss_kb", 0L) ?: 0L,
            selfPssKb = mem?.optLong("pss_kb", 0L) ?: 0L,
            selfPrivateDirtyKb = mem?.optLong("private_dirty_kb", 0L) ?: 0L,
            usedSmapsRollup = mem?.optBoolean("used_smaps_rollup", false) ?: false
        )
    }
}
