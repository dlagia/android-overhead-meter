package io.github.dlagia.aom.model

enum class RunMode(val label: String) {
    AUTO("Auto (Non-Root + Root jika tersedia)"),
    NON_ROOT_ONLY("Non-Root Only (App UID murni)"),
    ROOT_FULL("Root Full (+ Cold-Start & Kernel Audit)")
}

enum class MetricCategory(val title: String) {
    VFS("VFS & SuSFS Path/Mount"),
    PROCFS("Procfs Filtering"),
    HOOK("Hook / JNI / ART / PLT"),
    MEMORY("RAM, Zygote & Kernel Slab"),
    BOOT("Boot Phase & Module"),
    CPU("CPU Kernel Ratio & Cold-Start")
}

enum class Direction {
    LOWER_IS_BETTER,
    HIGHER_IS_BETTER,
    INFO_ONLY
}

enum class Significance {
    NOISE,
    MARGINAL,
    SIGNIFICANT
}

data class SampleStats(
    val count: Int = 0,
    val min: Double = 0.0,
    val p25: Double = 0.0,
    val median: Double = 0.0,
    val p75: Double = 0.0,
    val p95: Double = 0.0,
    val p99: Double = 0.0,
    val max: Double = 0.0,
    val mean: Double = 0.0,
    val iqr: Double = 0.0,
    val mad: Double = 0.0,
    val robustSigma: Double = 0.0,
    val robustCvPct: Double = 0.0
)

data class MetricSpec(
    val key: String,
    val title: String,
    val unit: String,
    val category: MetricCategory,
    val direction: Direction,
    val compositeWeight: Double,
    val requiresRoot: Boolean,
    val description: String,
    val formula: String,
    val source: String
)

data class EnvironmentInfo(
    val deviceModel: String,
    val manufacturer: String,
    val brand: String,
    val androidVersion: String,
    val apiLevel: Int,
    val abi: String,
    val kernelRelease: String,
    val buildFingerprint: String,
    val appUid: Int,
    val rootAvailable: Boolean,
    val rootUsed: Boolean,
    val rootManager: String,
    val susfsStatus: String,
    val susfsVersion: String,
    val zygiskEngine: String,
    val lsposedStatus: String,
    val moduleCount: Int,
    val enabledModuleCount: Int,
    val zygiskModuleCount: Int,
    val collectorModuleInstalled: Boolean,
    val cpuTempC: Double?,
    val loadAvg1m: Double?,
    val batteryPct: Int?,
    val hookMarkersInSelfMaps: List<String>
)

data class MetricMeasurement(
    val key: String,
    val value: Double,
    val stats: SampleStats? = null,
    val detail: String = ""
)

data class BenchmarkSnapshot(
    val id: String,
    val label: String,
    val timestampMs: Long,
    val mode: RunMode,
    val environment: EnvironmentInfo,
    val metrics: Map<String, MetricMeasurement>,
    val openFdsBefore: Int,
    val openFdsAfter: Int,
    val warnings: List<String>
)

data class MetricDelta(
    val spec: MetricSpec,
    val baselineValue: Double,
    val targetValue: Double,
    val deltaAbs: Double,
    val deltaPct: Double?,
    val snr: Double?,
    val significance: Significance
)

data class ComparisonReport(
    val baseline: BenchmarkSnapshot,
    val target: BenchmarkSnapshot,
    val deltas: List<MetricDelta>,
    val environmentWarnings: List<String>,
    val compositeOverheadPct: Double?,
    val compositeBreakdown: List<Pair<String, Double>>
)

data class InteractionRow(
    val spec: MetricSpec,
    val baselineValue: Double,
    val singleDeltas: List<Pair<String, Double>>,
    val sumOfSingles: Double,
    val combinedDelta: Double,
    val interactionDelta: Double,
    val classification: String
)

data class MultiModuleReport(
    val baseline: BenchmarkSnapshot,
    val singles: List<BenchmarkSnapshot>,
    val combined: BenchmarkSnapshot,
    val rows: List<InteractionRow>,
    val warnings: List<String>
)

object MetricCatalog {
    val all: List<MetricSpec> = listOf(
        MetricSpec(
            key = "vfs_stat_existing_ns",
            title = "VFS stat() Existing File",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.12,
            requiresRoot = false,
            description = "Latensi stat() pada file sistem (/system/build.prop). Mengukur overhead inode lookup, OverlayFS/magic-mount layer, dan hook sus_kstat di VFS.",
            formula = "median(t1 - t0) [CLOCK_MONOTONIC_RAW], setelah warmup 10%",
            source = "Linux stat(2), clock_gettime(2) CLOCK_MONOTONIC_RAW, Linux VFS & OverlayFS docs (Documentation/filesystems/overlayfs.rst), SuSFS fs/stat.c"
        ),
        MetricSpec(
            key = "vfs_stat_sus_paths_ns",
            title = "VFS stat() SuSFS/Hide Probe Paths",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.14,
            requiresRoot = false,
            description = "Latensi stat() pada path target hiding (/system/xbin/su, /sbin/.magisk, /data/adb/ksu, /data/adb/ap, probe non-existent) sebagai App UID non-root. Memicu langsung filter sus_path di kernel.",
            formula = "median(t1 - t0) across probe paths [CLOCK_MONOTONIC_RAW]",
            source = "Linux stat(2) / filename_lookup (fs/namei.c), SuSFS sus_path kernel inline hooks (UID >= 10000 filtering)"
        ),
        MetricSpec(
            key = "vfs_open_close_ns",
            title = "VFS openat() + close()",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.08,
            requiresRoot = false,
            description = "Latensi buka-tutup file sistem read-only. Menangkap overhead LSM/SELinux hook, OverlayFS copy-up check, dan SuSFS open hook.",
            formula = "median(t_close - t_open) dengan RAII UniqueFd (0 FD leak)",
            source = "Linux openat(2), close(2), Linux Security Modules (LSM/SELinux)"
        ),
        MetricSpec(
            key = "vfs_getdents64_ns",
            title = "VFS getdents64() Directory Scan",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.10,
            requiresRoot = false,
            description = "Latensi enumerasi direktori /system/bin lewat raw syscall SYS_getdents64. Mengukur overhead merged directory OverlayFS dan filter filldir64 SuSFS.",
            formula = "median(full directory scan ns via SYS_getdents64)",
            source = "Linux getdents64(2), fs/readdir.c (filldir64), OverlayFS merged dir, SuSFS sus_path readdir filter"
        ),
        MetricSpec(
            key = "proc_maps_read_us",
            title = "Read /proc/self/maps",
            unit = "us",
            category = MetricCategory.PROCFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.08,
            requiresRoot = false,
            description = "Waktu baca penuh /proc/self/maps. Meningkat bila VMA bertambah (Zygisk/LSPosed) atau ada filter sus_maps di kernel.",
            formula = "median(full sequential read /proc/self/maps) dalam mikrodetik",
            source = "Linux proc(5) /proc/[pid]/maps (Documentation/filesystems/proc.rst), SuSFS sus_maps"
        ),
        MetricSpec(
            key = "proc_mountinfo_read_us",
            title = "Read /proc/self/mountinfo",
            unit = "us",
            category = MetricCategory.PROCFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.08,
            requiresRoot = false,
            description = "Waktu baca penuh /proc/self/mountinfo sebagai non-root UID. Mengukur overhead jumlah mount point, bind/overlayfs, dan filter sus_mount / try_umount.",
            formula = "median(full sequential read /proc/self/mountinfo) dalam mikrodetik",
            source = "Linux proc(5) /proc/[pid]/mountinfo, fs/proc_namespace.c, SuSFS sus_mount & try_umount"
        ),
        MetricSpec(
            key = "hook_jni_noop_ns",
            title = "ART <-> JNI Call Boundary",
            unit = "ns",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.06,
            requiresRoot = false,
            description = "Latensi pemanggilan native JNI noop. Mendeteksi overhead trampoline ART/JNI atau instrumentasi Zygisk/LSPosed.",
            formula = "median(batch_ns / 100) [System.nanoTime()] setelah JIT warmup",
            source = "AOSP ART Runtime & JNI Invocation Specification"
        ),
        MetricSpec(
            key = "hook_art_reflect_ns",
            title = "ART Reflection Dispatch",
            unit = "ns",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.05,
            requiresRoot = false,
            description = "Latensi Method.invoke() di ART dibandingkan direct call. Sensitif terhadap hook ART method table (LSPosed / LSPlant / Pine).",
            formula = "median(batch_ns / 50) untuk Method.invoke() setelah warmup",
            source = "AOSP ART java.lang.reflect.Method, LSPlant / Xposed ART hooking model"
        ),
        MetricSpec(
            key = "hook_binder_ipc_us",
            title = "Binder IPC (PackageManager)",
            unit = "us",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.07,
            requiresRoot = false,
            description = "Latensi transaksi Binder ke system_server (getPackageInfo self). Menangkap overhead modul LSPosed/system_server hook atau HMA/hide-applist.",
            formula = "median(t1 - t0) dalam mikrodetik untuk 40 panggilan getPackageInfo()",
            source = "AOSP Binder IPC & PackageManagerService (system_server)"
        ),
        MetricSpec(
            key = "hook_plt_faccessat_ratio",
            title = "PLT/libc vs Raw Syscall Ratio (faccessat)",
            unit = "x",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.04,
            requiresRoot = false,
            description = "Rasio latensi libc faccessat() dibanding raw syscall(SYS_faccessat). Rasio >> 1.0 mengindikasikan userspace PLT/GOT atau inline hook pada libc.",
            formula = "median(libc_faccessat_ns) / median(raw_SYS_faccessat_ns)",
            source = "Linux syscall(2), Bionic libc ELF PLT/GOT ABI, Dobby/ShadowHook/Zygisk PLT hooks"
        ),
        MetricSpec(
            key = "mem_self_pss_kb",
            title = "App Process PSS",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.05,
            requiresRoot = false,
            description = "Proportional Set Size (PSS) proses aplikasi ini sendiri. Kenaikan PSS mencerminkan library tambahan yang terinjeksi ke tiap proses app (Zygisk/LSPosed).",
            formula = "Pss dari /proc/self/smaps_rollup (fallback sum Pss dari /proc/self/smaps di kernel 4.14)",
            source = "Linux proc(5) /proc/[pid]/smaps_rollup & /proc/[pid]/smaps"
        ),
        MetricSpec(
            key = "mem_self_vmas",
            title = "App Process VMA Count",
            unit = "VMAs",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = false,
            description = "Jumlah Virtual Memory Areas di /proc/self/maps. Bertambah saat modul Zygisk/LSPosed memetakan library/trampoline ke setiap app.",
            formula = "count(lines in /proc/self/maps)",
            source = "Linux proc(5) /proc/[pid]/maps"
        ),
        MetricSpec(
            key = "mem_visible_mounts",
            title = "Visible Mount Entries (App UID)",
            unit = "mounts",
            category = MetricCategory.VFS,
            direction = Direction.INFO_ONLY,
            compositeWeight = 0.0,
            requiresRoot = false,
            description = "Jumlah mount yang terlihat proses non-root. Berguna mengecek efektivitas umount/sus_mount serta jumlah overlayfs aktif.",
            formula = "count(lines in /proc/self/mountinfo)",
            source = "Linux proc(5) /proc/[pid]/mountinfo"
        ),
        MetricSpec(
            key = "cpu_kernel_ratio_pct",
            title = "Kernel CPU Ratio (stime%)",
            unit = "%",
            category = MetricCategory.CPU,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.05,
            requiresRoot = false,
            description = "Persentase waktu CPU di kernel mode (ru_stime) selama probe. Hook kernel (SuSFS/KSU/OverlayFS) meningkatkan proporsi stime.",
            formula = "(ru_stime_us / (ru_utime_us + ru_stime_us)) * 100",
            source = "POSIX getrusage(2) RUSAGE_SELF"
        ),
        MetricSpec(
            key = "mem_kernel_slab_kb",
            title = "Kernel Slab Memory",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.04,
            requiresRoot = true,
            description = "Total RAM kernel Slab (dentry, inode, mount, KSU/SuSFS structures). Memperlihatkan overhead memori di level kernel.",
            formula = "Field Slab: pada /proc/meminfo (beserta breakdown SReclaimable & SUnreclaim)",
            source = "Linux Documentation/filesystems/proc.rst (/proc/meminfo)"
        ),
        MetricSpec(
            key = "mem_zygote_pss_kb",
            title = "Zygote Total PSS (zygote64 + zygote)",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.04,
            requiresRoot = true,
            description = "Total PSS proses zygote64/zygote. Overhead Zygisk, ReZygisk, ZygiskNext, dan LSPosed terlihat langsung di sini dan berlipat pada semua app hasil fork.",
            formula = "sum(Pss KB) dari /proc/<zygote_pid>/smaps_rollup (fallback /proc/<pid>/smaps)",
            source = "AOSP Zygote process model, Linux /proc/[pid]/smaps_rollup"
        ),
        MetricSpec(
            key = "mem_system_server_pss_kb",
            title = "system_server PSS",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            description = "PSS proses system_server. Sensitif terhadap modul LSPosed yang meng-hook framework/system_server.",
            formula = "Pss KB dari /proc/<system_server_pid>/smaps_rollup (fallback smaps)",
            source = "AOSP system_server, Linux /proc/[pid]/smaps_rollup"
        ),
        MetricSpec(
            key = "boot_completed_ms",
            title = "Boot to boot_completed",
            unit = "ms",
            category = MetricCategory.BOOT,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            description = "Total waktu boot dari kernel start hingga sys.boot_completed=1 (dari Root Module Collector atau properti ro.boottime.*).",
            formula = "uptime_ms saat sys.boot_completed=1 (CLOCK_BOOTTIME / /proc/uptime)",
            source = "Linux /proc/uptime, AOSP init ro.boottime.*, Magisk/KSU/APatch boot lifecycle"
        ),
        MetricSpec(
            key = "boot_post_fs_data_ms",
            title = "Module Phase: post-fs-data",
            unit = "ms",
            category = MetricCategory.BOOT,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            description = "Timestamp fase post-fs-data. Fase blocking; skrip modul & SuSFS yang berat di sini memperlambat seluruh proses boot.",
            formula = "uptime_ms pada hook post-fs-data.sh (Root Module Collector)",
            source = "Magisk / KernelSU / APatch post-fs-data blocking boot stage"
        ),
        MetricSpec(
            key = "cold_start_ms",
            title = "App Cold-Start (am start -W)",
            unit = "ms",
            category = MetricCategory.CPU,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            description = "Median TotalTime cold-start aplikasi target (am force-stop + am start -W, 3 run). Mengukur dampak nyata end-to-end ke pengguna.",
            formula = "median(TotalTime ms) dari 3 run am start -W",
            source = "AOSP ActivityManagerShellCommand (am start -W TotalTime)"
        )
    )

    val byKey: Map<String, MetricSpec> = all.associateBy { it.key }
}
