package io.github.dlagia.aom.model

import java.util.Locale
import kotlin.math.abs

enum class RunMode(val label: String, val summary: String) {
    AUTO(
        label = "Auto (Non-Root + Root if available)",
        summary = "Recommended: measures all Non-Root + Root metrics (SuSFS, Mount Mode, Slab, Zygote, Boot) if su is granted. Stays inside this app."
    ),
    NON_ROOT_ONLY(
        label = "Non-Root Only (Unprivileged App UID)",
        summary = "Unprivileged App UID only (never calls su). Measures VFS, procfs, PLT, JNI, ART, Binder, and app RAM."
    ),
    ROOT_FULL(
        label = "Root Full (+ Cold-Start & Kernel Audit)",
        summary = "Includes all Root metrics plus a 3x Cold-Start test: opens the target app (default: Settings) 3 times on screen, then returns here automatically."
    )
}

enum class RunQuality(val label: String) {
    CLEAN("CLEAN - Valid for A/B"),
    FAIR("FAIR - Minor noise"),
    NOISY("NOISY - Re-run idle before A/B")
}

data class RunQualityAssessment(
    val quality: RunQuality,
    val score: Int,
    val summary: String,
    val reasons: List<String>,
    val notes: List<String> = emptyList()
)

data class QualityRuleItem(
    val criterion: String,
    val target: String,
    val penalty: String,
    val scope: String
)

data class UnitGuideItem(
    val symbol: String,
    val name: String,
    val scale: String,
    val meaning: String
)

enum class GlossaryCategory(val title: String) {
    STATS("Units & Statistics"),
    MEMORY_CPU("Memory, Process & Stability"),
    KERNEL_VFS("Kernel, VFS & Hooking"),
    ROOT_MOUNT("Root, Mount & SuSFS")
}

data class GlossaryItem(
    val id: String,
    val term: String,
    val aliases: String,
    val category: GlossaryCategory,
    val plainMeaning: String,
    val impact: String
)

enum class MetricCategory(val title: String) {
    VFS("VFS & SuSFS Path/Mount"),
    PROCFS("Procfs Filtering"),
    HOOK("Hook / JNI / ART / PLT"),
    MEMORY("RAM, Zygote & Kernel Slab"),
    BOOT("Boot Phase & Module"),
    CPU("CPU Kernel Ratio, Scheduler & Cold-Start")
}

enum class Direction(val goalLabel: String) {
    LOWER_IS_BETTER("Lower is better (faster / less RAM)"),
    HIGHER_IS_BETTER("Higher is better"),
    INFO_ONLY("Informational (context / stability indicator)")
}

enum class Significance {
    NOISE,
    MARGINAL,
    SIGNIFICANT
}

enum class OverheadSeverity {
    NORMAL,
    ELEVATED,
    HIGH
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
    val plainSummary: String,
    val description: String,
    val formula: String,
    val normalOverheadRange: String,
    val normalDeltaPctLimit: Double,
    val highDeltaPctLimit: Double,
    val sourceLabel: String,
    val sourceUrl: String
)

data class StackReferenceBand(
    val layer: String,
    val normalRange: String,
    val elevatedThreshold: String,
    val primaryMetrics: String,
    val notes: String
)

data class UsefulLink(
    val title: String,
    val category: String,
    val url: String,
    val summary: String
)

enum class PreCheckStatus {
    READY,
    CAUTION,
    UNVERIFIED
}

data class LivePreCheck(
    val rootAvailable: Boolean,
    val rootRequested: Boolean = false,
    val rootUsed: Boolean = false,
    val cpuTempC: Double?,
    val loadAvg1m: Double?,
    val runnableTasks: Int? = null,
    val cpuCores: Int = 0,
    val batteryPct: Int?,
    val cpuGovernor: String?,
    val status: PreCheckStatus = PreCheckStatus.READY,
    val readyForBenchmark: Boolean,
    val advice: String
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
    val mountMode: String = "Not checked (Non-Root)",
    val moduleCount: Int,
    val enabledModuleCount: Int,
    val zygiskModuleCount: Int,
    val collectorModuleInstalled: Boolean,
    val cpuTempC: Double?,
    val loadAvg1m: Double?,
    val runnableTasks: Int? = null,
    val cpuCores: Int = 0,
    val batteryPct: Int?,
    val cpuGovernor: String?,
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
    val significance: Significance,
    val severity: OverheadSeverity
)

data class DiagnosisFinding(
    val domain: String,
    val severity: OverheadSeverity,
    val summary: String
)

data class ComparisonReport(
    val baseline: BenchmarkSnapshot,
    val target: BenchmarkSnapshot,
    val deltas: List<MetricDelta>,
    val environmentWarnings: List<String>,
    val compositeOverheadPct: Double?,
    val compositeSeverity: OverheadSeverity,
    val compositeBreakdown: List<Pair<String, Double>>,
    val findings: List<DiagnosisFinding>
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
            plainSummary = "Time to check metadata of 1 existing system file. Rises if OverlayFS layers or kernel stat hooks add extra lookup work.",
            description = "Latency of stat() on /system/build.prop. Captures VFS inode lookup, OverlayFS upper/lower traversal, and sus_kstat hook overhead.",
            formula = "median(batch_ns / 16) via CLOCK_MONOTONIC_RAW after warmup (cancels coarse ARM timer ticks)",
            normalOverheadRange = "Stock: ~800-3500 ns | Normal delta: < +10% | High: > +25%",
            normalDeltaPctLimit = 10.0,
            highDeltaPctLimit = 25.0,
            sourceLabel = "Linux stat(2) & OverlayFS Kernel Docs",
            sourceUrl = "https://docs.kernel.org/filesystems/overlayfs.html"
        ),
        MetricSpec(
            key = "vfs_stat_sus_paths_ns",
            title = "VFS stat() SuSFS/Hide Probe Paths",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.14,
            requiresRoot = false,
            plainSummary = "Time to check hidden root paths (like su/magisk/ksu) as a normal app. Directly shows SuSFS path-hiding filter cost.",
            description = "Latency of stat() on root-hiding probe paths (/system/xbin/su, /sbin/.magisk, /data/adb/ksu, /data/adb/ap, nonexistent probe) from an unprivileged app UID (uid >= 10000), directly exercising SuSFS sus_path filters.",
            formula = "median(batch_ns / 15) across 3 full rotations of 5 probe paths per batch via CLOCK_MONOTONIC_RAW",
            normalOverheadRange = "SuSFS normal delta: +3% to +25% | High: > +40%",
            normalDeltaPctLimit = 25.0,
            highDeltaPctLimit = 40.0,
            sourceLabel = "Linux stat(2) / SuSFS susfs4ksu",
            sourceUrl = "https://gitlab.com/simonpunk/susfs4ksu"
        ),
        MetricSpec(
            key = "vfs_open_close_ns",
            title = "VFS openat() + close()",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.08,
            requiresRoot = false,
            plainSummary = "Time to open and immediately close 1 system file. Shows SELinux, OverlayFS, or NoMount open-path cost.",
            description = "Read-only openat()+close() cycle on a system file. Measures LSM/SELinux permission checks, OverlayFS open path, and kernel open hooks.",
            formula = "median(batch_ns / 16) with RAII UniqueFd (0 FD leaks)",
            normalOverheadRange = "Stock: ~1500-6000 ns | Normal delta: < +12% | High: > +30%",
            normalDeltaPctLimit = 12.0,
            highDeltaPctLimit = 30.0,
            sourceLabel = "Linux openat(2) man-page",
            sourceUrl = "https://man7.org/linux/man-pages/man2/openat.2.html"
        ),
        MetricSpec(
            key = "vfs_getdents64_ns",
            title = "VFS getdents64() Directory Scan",
            unit = "ns",
            category = MetricCategory.VFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.10,
            requiresRoot = false,
            plainSummary = "Reads every file name in /system/fonts (~200+ files) in one pass, so values are naturally 50-100x larger than 1-file stat() (e.g. 150,000 ns = 0.15 ms). Rises with SuSFS hide lists, OverlayFS, or extra virtual entries.",
            description = "Full enumeration of /system/fonts (0755 readable on API 26-35; automatic fallback to /system/framework or /system/etc) using raw SYS_getdents64. Measures OverlayFS merged-directory cost and SuSFS filldir64 entry filtering.",
            formula = "median(full directory scan ns via syscall(SYS_getdents64))",
            normalOverheadRange = "Normal delta: +2% to +15% | High: > +30%",
            normalDeltaPctLimit = 15.0,
            highDeltaPctLimit = 30.0,
            sourceLabel = "Linux getdents64(2) man-page",
            sourceUrl = "https://man7.org/linux/man-pages/man2/getdents64.2.html"
        ),
        MetricSpec(
            key = "proc_maps_read_us",
            title = "Read /proc/self/maps",
            unit = "us",
            category = MetricCategory.PROCFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.08,
            requiresRoot = false,
            plainSummary = "Time to read this app's entire memory map. Gets slower when more libraries are injected or kernel map-hiding filters run.",
            description = "Full sequential read time of /proc/self/maps. Scales with total VMA count (Zygisk/LSPosed injections) and kernel sus_maps filtering.",
            formula = "median(full sequential read /proc/self/maps in microseconds)",
            normalOverheadRange = "Normal delta: < +15% | High: > +35%",
            normalDeltaPctLimit = 15.0,
            highDeltaPctLimit = 35.0,
            sourceLabel = "Linux Kernel /proc Documentation",
            sourceUrl = "https://docs.kernel.org/filesystems/proc.html"
        ),
        MetricSpec(
            key = "proc_mountinfo_read_us",
            title = "Read /proc/self/mountinfo",
            unit = "us",
            category = MetricCategory.PROCFS,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.08,
            requiresRoot = false,
            plainSummary = "Time to list all mounted filesystems visible to a normal app. More stacked mounts slow it down; umount/NoMount keeps it fast.",
            description = "Full read time of /proc/self/mountinfo from unprivileged UID. Reflects mount table depth, OverlayFS/bind layers, and sus_mount/try_umount filtering.",
            formula = "median(full sequential read /proc/self/mountinfo in microseconds)",
            normalOverheadRange = "Normal delta: -10% to +20% (umount can reduce time) | High: > +40%",
            normalDeltaPctLimit = 20.0,
            highDeltaPctLimit = 40.0,
            sourceLabel = "Linux proc(5) mountinfo Specification",
            sourceUrl = "https://man7.org/linux/man-pages/man5/proc.5.html"
        ),
        MetricSpec(
            key = "hook_jni_noop_ns",
            title = "ART <-> JNI Call Boundary",
            unit = "ns",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.06,
            requiresRoot = false,
            plainSummary = "Cost of a bare Java/Kotlin-to-C++ call. Very small (tens to low hundreds of ns); spikes if ART/JNI trampolines are hooked.",
            description = "Latency of an empty JNI native transition. Sensitive to ART/JNI trampoline instrumentation from Zygisk or LSPosed.",
            formula = "median(batch_ns / 100) via System.nanoTime() after JIT warmup",
            normalOverheadRange = "Stock: ~15-60 ns | Normal delta: < +15% | High: > +35%",
            normalDeltaPctLimit = 15.0,
            highDeltaPctLimit = 35.0,
            sourceLabel = "AOSP Android Runtime (ART) Docs",
            sourceUrl = "https://source.android.com/docs/core/runtime"
        ),
        MetricSpec(
            key = "hook_art_reflect_ns",
            title = "ART Reflection Dispatch",
            unit = "ns",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.05,
            requiresRoot = false,
            plainSummary = "Speed of dynamic Java reflection dispatch inside Android Runtime (ART). Rises when LSPosed/LSPlant hooks ART methods.",
            description = "Latency of Method.invoke() dispatch in ART. Sensitive to ART method-table hooking frameworks (LSPosed, LSPlant, Pine).",
            formula = "median(batch_ns / 50) for Method.invoke() after JIT warmup",
            normalOverheadRange = "Normal delta: +5% to +25% with LSPosed | High: > +45%",
            normalDeltaPctLimit = 25.0,
            highDeltaPctLimit = 45.0,
            sourceLabel = "LSPlant ART Hooking Framework",
            sourceUrl = "https://github.com/LSPosed/LSPlant"
        ),
        MetricSpec(
            key = "hook_binder_ipc_us",
            title = "Binder IPC (Uncached AMS)",
            unit = "us",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.07,
            requiresRoot = false,
            plainSummary = "Round-trip time for this app to talk to system_server over Binder IPC. Heavy system_server LSPosed hooks push this up.",
            description = "Uncached synchronous Binder IPC round-trip to system_server via ActivityManager.getMyMemoryState() (bypasses Android 11+ PropertyInvalidatedCache). Directly exposes system_server LSPosed hooks and Binder contention.",
            formula = "median(t1 - t0 in microseconds) across 60 zero-allocation calls after warmup",
            normalOverheadRange = "Normal delta: +5% to +25% | High: > +50%",
            normalDeltaPctLimit = 25.0,
            highDeltaPctLimit = 50.0,
            sourceLabel = "AOSP Binder IPC Architecture",
            sourceUrl = "https://source.android.com/docs/core/architecture/hidl/binder-ipc"
        ),
        MetricSpec(
            key = "hook_plt_faccessat_ratio",
            title = "PLT/libc vs Raw Syscall Ratio (faccessat)",
            unit = "x",
            category = MetricCategory.HOOK,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.04,
            requiresRoot = false,
            plainSummary = "Compares standard libc faccessat() vs direct kernel syscall. Around 1.00x means clean (no userspace hook); >1.25x signals PLT/inline hooking.",
            description = "Ratio of Bionic libc faccessat() latency to raw syscall(SYS_faccessat). Separates userspace PLT/inline hooks (ratio >> 1.2x) from kernel hooks (ratio ~1.0x).",
            formula = "interleaved median(libc_faccessat_ns) / median(raw_SYS_faccessat_ns) (cancels CPU frequency drift)",
            normalOverheadRange = "Normal: 0.95x-1.20x (delta < +15%) | High: > +30%",
            normalDeltaPctLimit = 15.0,
            highDeltaPctLimit = 30.0,
            sourceLabel = "Linux syscall(2) man-page",
            sourceUrl = "https://man7.org/linux/man-pages/man2/syscall.2.html"
        ),
        MetricSpec(
            key = "mem_self_pss_kb",
            title = "App Process PSS",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.05,
            requiresRoot = false,
            plainSummary = "Real RAM footprint (PSS) of this app process. Grows when Zygisk or LSPosed injects extra libraries into every app.",
            description = "Proportional Set Size (PSS) of this unprivileged app process. Growth reflects per-app injected libraries from Zygisk/LSPosed.",
            formula = "Pss from /proc/self/smaps_rollup (fallback sum of /proc/self/smaps for Linux 4.14)",
            normalOverheadRange = "Zygisk: +300-3000 KB (< +10%) | High: > +20%",
            normalDeltaPctLimit = 10.0,
            highDeltaPctLimit = 20.0,
            sourceLabel = "Android Memory Management Overview",
            sourceUrl = "https://developer.android.com/topic/performance/memory-overview"
        ),
        MetricSpec(
            key = "mem_self_vmas",
            title = "App Process VMA Count",
            unit = "VMAs",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = false,
            plainSummary = "Count of mapped memory regions in this app. Extra injected .so modules or hook trampolines increase this number.",
            description = "Total Virtual Memory Areas in /proc/self/maps. Increases when modules map shared libraries or RWX trampolines into every app.",
            formula = "count(non-empty lines in /proc/self/maps)",
            normalOverheadRange = "Zygisk normal: +5 to +40 VMAs (< +8%) | High: > +15%",
            normalDeltaPctLimit = 8.0,
            highDeltaPctLimit = 15.0,
            sourceLabel = "Linux proc(5) /proc/[pid]/maps",
            sourceUrl = "https://man7.org/linux/man-pages/man5/proc.5.html"
        ),
        MetricSpec(
            key = "mem_visible_mounts",
            title = "Visible Mount Entries (App UID)",
            unit = "mounts",
            category = MetricCategory.VFS,
            direction = Direction.INFO_ONLY,
            compositeWeight = 0.0,
            requiresRoot = false,
            plainSummary = "How many filesystem mounts a normal app can see. overlay=0 means root module mounts are cleanly hidden or unmounted.",
            description = "Mount entries visible to an unprivileged app UID. Verifies OverlayFS depth and whether umount/sus_mount properly hides root mounts.",
            formula = "count(non-empty lines in /proc/self/mountinfo)",
            normalOverheadRange = "Informational (fewer exposed root mounts is cleaner)",
            normalDeltaPctLimit = 25.0,
            highDeltaPctLimit = 50.0,
            sourceLabel = "Linux proc(5) mountinfo",
            sourceUrl = "https://docs.kernel.org/filesystems/proc.html"
        ),
        MetricSpec(
            key = "cpu_kernel_ratio_pct",
            title = "Kernel CPU Ratio (stime%)",
            unit = "%",
            category = MetricCategory.CPU,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.05,
            requiresRoot = false,
            plainSummary = "Percent of probe CPU time spent inside the kernel. Naturally high (~85-96%) because this benchmark is syscall-heavy; compare A/B changes.",
            description = "Share of CPU time spent in kernel mode (ru_stime) during the native probe. Kernel VFS/procfs hooks shift work from user to kernel mode.",
            formula = "(delta_ru_stime / (delta_ru_utime + delta_ru_stime)) * 100 via getrusage(RUSAGE_THREAD)",
            normalOverheadRange = "Normal delta: < +10% relative | High: > +25% relative",
            normalDeltaPctLimit = 10.0,
            highDeltaPctLimit = 25.0,
            sourceLabel = "POSIX / Linux getrusage(2)",
            sourceUrl = "https://man7.org/linux/man-pages/man2/getrusage.2.html"
        ),
        MetricSpec(
            key = "cpu_involuntary_csw",
            title = "Involuntary Context Switches",
            unit = "csw",
            category = MetricCategory.CPU,
            direction = Direction.INFO_ONLY,
            compositeWeight = 0.0,
            requiresRoot = false,
            plainSummary = "Times the OS paused this probe to run background tasks. Keep under 50 for clean results; >200 means the phone was too busy.",
            description = "Number of forced preemptions (ru_nivcsw) during the native probe. High values signal background scheduler contention.",
            formula = "ru_nivcsw_end - ru_nivcsw_start via getrusage(RUSAGE_THREAD)",
            normalOverheadRange = "Idle device: < 50 csw | High contention: > 200 csw",
            normalDeltaPctLimit = 50.0,
            highDeltaPctLimit = 100.0,
            sourceLabel = "Linux getrusage(2) ru_nivcsw",
            sourceUrl = "https://man7.org/linux/man-pages/man2/getrusage.2.html"
        ),
        MetricSpec(
            key = "mem_kernel_slab_kb",
            title = "Kernel Slab Memory",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.04,
            requiresRoot = true,
            plainSummary = "RAM used by the Linux kernel itself for cached paths, mounts, and root/SuSFS structures. Lower means lighter kernel memory overhead.",
            description = "Total kernel Slab allocation (dentry, inode, mount, KSU/SuSFS objects). Tracks kernel-space RAM overhead directly.",
            formula = "Slab field from /proc/meminfo (with SReclaimable & SUnreclaim breakdown)",
            normalOverheadRange = "SuSFS/KSU normal: +0.5-6 MB (< +8%) | High: > +18%",
            normalDeltaPctLimit = 8.0,
            highDeltaPctLimit = 18.0,
            sourceLabel = "Linux Kernel /proc/meminfo Docs",
            sourceUrl = "https://docs.kernel.org/filesystems/proc.html"
        ),
        MetricSpec(
            key = "mem_zygote_pss_kb",
            title = "Zygote Total PSS (zygote64 + zygote)",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.04,
            requiresRoot = true,
            plainSummary = "RAM used by Android's app-spawning template (Zygote). Zygisk & LSPosed load here first, affecting every app launched afterward.",
            description = "Combined PSS of zygote64/zygote. Overhead from ReZygisk, ZygiskNext, Magisk Zygisk, and LSPosed accumulates here and propagates to forked apps.",
            formula = "sum(Pss KB) from /proc/<zygote_pid>/smaps_rollup (or smaps fallback)",
            normalOverheadRange = "Zygisk: +1.5-12 MB (< +10%) | LSPosed: +4-20 MB | High: > +20%",
            normalDeltaPctLimit = 10.0,
            highDeltaPctLimit = 20.0,
            sourceLabel = "AOSP Zygote & Android Memory Docs",
            sourceUrl = "https://developer.android.com/topic/performance/memory-overview"
        ),
        MetricSpec(
            key = "mem_system_server_pss_kb",
            title = "system_server PSS",
            unit = "KB",
            category = MetricCategory.MEMORY,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            plainSummary = "RAM used by Android's core system service manager. Rises when LSPosed modules hook system framework services.",
            description = "PSS of system_server. Sensitive to LSPosed modules hooking Android system framework services.",
            formula = "Pss KB from /proc/<system_server_pid>/smaps_rollup (or smaps fallback)",
            normalOverheadRange = "LSPosed normal: +5-35 MB (< +12%) | High: > +25%",
            normalDeltaPctLimit = 12.0,
            highDeltaPctLimit = 25.0,
            sourceLabel = "Linux /proc/[pid]/smaps_rollup",
            sourceUrl = "https://docs.kernel.org/filesystems/proc.html"
        ),
        MetricSpec(
            key = "boot_completed_ms",
            title = "Boot to sys.boot_completed",
            unit = "ms",
            category = MetricCategory.BOOT,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            plainSummary = "Total time from kernel boot until Android finishes booting (1,000 ms = 1 s). Compare before/after adding modules.",
            description = "Monotonic boot duration from kernel start to sys.boot_completed=1 (captured by zero-daemon aom-collector or ro.boottime.* fallback).",
            formula = "uptime_ms at sys.boot_completed=1 via /proc/uptime",
            normalOverheadRange = "Single module: +20-250 ms | Multi-module: +0.3-3 s (< +10%) | High: > +20%",
            normalDeltaPctLimit = 10.0,
            highDeltaPctLimit = 20.0,
            sourceLabel = "Linux /proc/uptime & KernelSU/Magisk Boot Stages",
            sourceUrl = "https://kernelsu.org/guide/module.html"
        ),
        MetricSpec(
            key = "boot_post_fs_data_ms",
            title = "Blocking Stage: post-fs-data",
            unit = "ms",
            category = MetricCategory.BOOT,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            plainSummary = "Early boot checkpoint where slow module scripts directly stall phone startup. Lower is faster boot.",
            description = "Monotonic timestamp at post-fs-data.sh. Because this stage blocks Android init, slow module or SuSFS scripts here delay total boot linearly.",
            formula = "uptime_ms captured in post-fs-data.sh by aom-collector",
            normalOverheadRange = "SuSFS/module normal: +50-500 ms (< +12%) | High: > +25%",
            normalDeltaPctLimit = 12.0,
            highDeltaPctLimit = 25.0,
            sourceLabel = "Magisk Module Boot Lifecycle Guide",
            sourceUrl = "https://topjohnwu.github.io/Magisk/guides.html"
        ),
        MetricSpec(
            key = "cold_start_ms",
            title = "App Cold-Start (am start -W)",
            unit = "ms",
            category = MetricCategory.CPU,
            direction = Direction.LOWER_IS_BETTER,
            compositeWeight = 0.0,
            requiresRoot = true,
            plainSummary = "Real app launch time from completely closed state. Reflects actual slowdown users feel when opening apps.",
            description = "Median TotalTime for 3 forced cold starts (am force-stop + am start -W). Measures real user-perceived launch overhead.",
            formula = "median(TotalTime ms) across 3 runs of am start -W",
            normalOverheadRange = "Zygisk: +10-60 ms | LSPosed: +30-150 ms (< +12%) | High: > +25%",
            normalDeltaPctLimit = 12.0,
            highDeltaPctLimit = 25.0,
            sourceLabel = "Android App Startup Time Official Docs",
            sourceUrl = "https://developer.android.com/topic/performance/vitals/launch-time"
        )
    )

    val byKey: Map<String, MetricSpec> = all.associateBy { it.key }

    val unitGuide: List<UnitGuideItem> = listOf(
        UnitGuideItem(
            symbol = "ns",
            name = "Nanosecond",
            scale = "1,000 ns = 1 us | 1,000,000 ns = 1 ms",
            meaning = "Used for ultra-fast kernel/JNI calls. Lower is faster. Large ns numbers like 150,000 ns are still just 0.15 ms."
        ),
        UnitGuideItem(
            symbol = "us",
            name = "Microsecond",
            scale = "1,000 us = 1 ms",
            meaning = "Used for Binder IPC and full /proc file reads. Lower is faster (e.g. 500 us = 0.50 ms)."
        ),
        UnitGuideItem(
            symbol = "ms",
            name = "Millisecond",
            scale = "1,000 ms = 1 second",
            meaning = "Used for boot stages and app cold-start time. Lower means faster boot and snappier app launches."
        ),
        UnitGuideItem(
            symbol = "KB",
            name = "Kilobyte",
            scale = "1,024 KB = 1 MB",
            meaning = "Used for RAM footprint (PSS & kernel Slab). Lower means less memory consumed."
        ),
        UnitGuideItem(
            symbol = "x",
            name = "Latency Ratio",
            scale = "libc / raw syscall",
            meaning = "~1.00x means clean (no userspace PLT/inline hook). Above 1.25x signals userspace interception."
        ),
        UnitGuideItem(
            symbol = "Delta %",
            name = "A/B Change",
            scale = "(B - A) / A x 100%",
            meaning = "Positive (+) means Target B is slower/heavier (overhead). Negative (-) means Target B is faster/lighter."
        ),
        UnitGuideItem(
            symbol = "P25 / P75 / P99 / MAD",
            name = "Spread & Tail Latency",
            scale = "Median (P50) | P99 = worst 1% | MAD = typical spread",
            meaning = "P25–P75 is the middle 50% of samples; P99 catches rare spikes; MAD measures jitter without being skewed by outliers."
        ),
        UnitGuideItem(
            symbol = "CV% & SNR",
            name = "Stability & Confidence",
            scale = "CV < 5% stable | SNR >= 2.0 real",
            meaning = "CV% shows sample jitter (lower = cleaner). SIGNIFICANT means SNR >= 2.0 and |Delta%| >= 3%; NOISE means ignore."
        ),
        UnitGuideItem(
            symbol = "csw",
            name = "Involuntary Context Switches",
            scale = "Idle < 100 csw | Busy >= 200 csw",
            meaning = "Counts forced CPU interruptions during a run. High csw means background tasks competed with the probe — re-run idle."
        ),
        UnitGuideItem(
            symbol = "VMAs",
            name = "Virtual Memory Areas",
            scale = "Mapped memory regions in /proc/self/maps",
            meaning = "Count of libraries, heaps, and hook trampolines mapped into this app. Rises when Zygisk or LSPosed injects extra .so modules."
        ),
        UnitGuideItem(
            symbol = "RunQ",
            name = "Active CPU Runqueue",
            scale = "runnable / cpuCores (from /proc/loadavg)",
            meaning = "Counts only actively runnable threads across online cores, excluding vendor D-state kernel threads that inflate 1m loadavg on MediaTek/Exynos/Unisoc kernels."
        )
    )

    val quickReadSteps: List<Pair<String, String>> = listOf(
        "1. Check Run Quality first" to "Aim for CLEAN (80–100/100) on both Baseline A and Target B. If NOISY, let the phone cool/idle and re-run.",
        "2. Read A/B Delta % + SIGNIFICANT" to "Positive (+) means slower/heavier; negative (-) means faster/lighter. Trust SIGNIFICANT deltas and ignore NOISE.",
        "3. Follow Bottleneck Diagnosis" to "Check the Automated Bottleneck Diagnosis card and any HIGH metrics to pinpoint whether VFS/SuSFS, Zygisk, LSPosed, or mounts caused the slowdown."
    )

    val glossary: List<GlossaryItem> = listOf(
        // Units & Statistics
        GlossaryItem(
            id = "time_units",
            term = "ns / us / ms",
            aliases = "nanosecond microsecond millisecond time units",
            category = GlossaryCategory.STATS,
            plainMeaning = "Time units for latency: 1,000 ns = 1 us, 1,000 us = 1 ms, 1,000 ms = 1 second.",
            impact = "Lower is faster. Large ns values like 150,000 ns are still only 0.15 ms."
        ),
        GlossaryItem(
            id = "percentiles",
            term = "Median, P25, P75, P99",
            aliases = "p50 quantile percentile tail latency",
            category = GlossaryCategory.STATS,
            plainMeaning = "Percentiles of repeated probe samples. Median (P50) is the middle run; P25–P75 is the typical middle half; P99 is the slowest 1%.",
            impact = "AOM compares Medians so one random background hiccup does not corrupt A/B results. High P99 flags stutter/spikes."
        ),
        GlossaryItem(
            id = "iqr_mad",
            term = "IQR & MAD",
            aliases = "interquartile range median absolute deviation sigma",
            category = GlossaryCategory.STATS,
            plainMeaning = "Outlier-resistant measures of how scattered samples are. IQR = P75 - P25; MAD is the median distance from the median.",
            impact = "Lower means steadier timing. AOM uses 1.4826 x MAD to compute robust jitter (CV%) and SNR."
        ),
        GlossaryItem(
            id = "cv_pct",
            term = "CV%",
            aliases = "robust coefficient of variation jitter stability",
            category = GlossaryCategory.STATS,
            plainMeaning = "Percentage timing jitter relative to the median (1.4826 x MAD / median x 100%).",
            impact = "Below 5% is very steady; >= 12% triggers a Run Quality deduction; >= 25% means background noise or frequency swings."
        ),
        GlossaryItem(
            id = "snr",
            term = "SNR",
            aliases = "signal to noise ratio confidence",
            category = GlossaryCategory.STATS,
            plainMeaning = "Ratio of the A/B median gap to the combined measurement noise of Baseline A and Target B.",
            impact = "SNR >= 2.0 (with |Delta%| >= 3%) means the difference is real, not random variance."
        ),
        GlossaryItem(
            id = "significance",
            term = "SIGNIFICANT / MARGINAL / NOISE",
            aliases = "statistical significance verdict",
            category = GlossaryCategory.STATS,
            plainMeaning = "Tells whether an A/B change is statistically real (SIGNIFICANT), borderline (MARGINAL), or indistinguishable from jitter (NOISE).",
            impact = "Ignore NOISE deltas even if the raw percentage looks non-zero; only act on SIGNIFICANT shifts."
        ),
        GlossaryItem(
            id = "severity",
            term = "NORMAL / ELEVATED / HIGH",
            aliases = "overhead severity range check band",
            category = GlossaryCategory.STATS,
            plainMeaning = "Classifies how heavy an A/B overhead increase is compared to expected empirical bands for Android root stacks.",
            impact = "NORMAL (< +12% composite) is healthy; ELEVATED (+12–25%) is noticeable; HIGH (> +25%) warrants investigating specific modules."
        ),
        GlossaryItem(
            id = "composite_overhead",
            term = "Weighted Composite Overhead",
            aliases = "composite index overall score",
            category = GlossaryCategory.STATS,
            plainMeaning = "Single weighted average Delta % across core VFS, procfs, hook, memory, and CPU metrics (positive overhead weighted higher).",
            impact = "Summarizes total stack cost at a glance, but always check individual HIGH metrics so one bottleneck is not averaged away."
        ),
        GlossaryItem(
            id = "multi_module_interaction",
            term = "ADDITIVE / SUPER-LINEAR / SUB-LINEAR",
            aliases = "interaction overhead multi-mod contention amortized",
            category = GlossaryCategory.STATS,
            plainMeaning = "Compares Combined module cost against the sum of each module measured alone (Delta_combined - sum(Delta_single_i)).",
            impact = "SUPER-LINEAR means modules clash (chained hooks or stacked mounts); ADDITIVE means costs sum cleanly; SUB-LINEAR means shared base cost is paid once."
        ),
        // Memory, Process & Stability
        GlossaryItem(
            id = "pss",
            term = "PSS",
            aliases = "proportional set size ram memory rss smaps_rollup",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Proportional Set Size: a process's private RAM plus its fair share of shared libraries (divided by how many processes share them).",
            impact = "More accurate than RSS for measuring real RAM overhead added by Zygisk and LSPosed across apps."
        ),
        GlossaryItem(
            id = "vma",
            term = "VMA",
            aliases = "virtual memory area maps regions",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "A contiguous virtual memory region listed in /proc/self/maps (executable code, shared .so libraries, heap, or hook trampolines).",
            impact = "Extra injected libraries increase VMA count and slow down /proc/self/maps reads."
        ),
        GlossaryItem(
            id = "kernel_slab",
            term = "Kernel Slab",
            aliases = "slab sreclaimable sunreclaim dentry inode meminfo",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Kernel-internal RAM cache for objects like directory entries (dentry), inodes, mounts, and root/SuSFS rule tables.",
            impact = "SReclaimable can be freed under memory pressure; SUnreclaim stays pinned. Large jumps signal heavy mounts or kernel allocations."
        ),
        GlossaryItem(
            id = "fd",
            term = "FD",
            aliases = "file descriptor leak openFds",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "File Descriptor: an OS handle pointing to an open file, directory, or socket (shown as FD=before->after).",
            impact = "AOM uses RAII wrappers for 0 native FD leaks. FD growth > +12 triggers a Run Quality deduction to catch leaks."
        ),
        GlossaryItem(
            id = "zygote",
            term = "Zygote",
            aliases = "zygote64 zygote fork app template",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Android's parent template process that preloads core libraries and forks every app process on launch.",
            impact = "Zygisk and LSPosed load here first, so Zygote overhead propagates to every app started afterward."
        ),
        GlossaryItem(
            id = "system_server",
            term = "system_server",
            aliases = "framework ams package manager core services",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Core Android OS process hosting ActivityManager, PackageManager, WindowManager, and other system services.",
            impact = "Heavy LSPosed hooks inside system_server raise both system_server PSS and Binder IPC latency."
        ),
        GlossaryItem(
            id = "runq",
            term = "RunQ",
            aliases = "runqueue runnable cpuCores active threads",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Active runnable threads waiting for or running on CPU cores (taken from the R/T field in /proc/loadavg, normalized by cpuCores).",
            impact = "Measures real CPU contention fairly across 4–10+ core SoCs without false alarms from vendor D-state threads."
        ),
        GlossaryItem(
            id = "load1m_dstate",
            term = "Load1m & D-State",
            aliases = "loadavg uninterruptible sleep mediatek exynos unisoc",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Linux 1-minute load average counts both runnable (R) and uninterruptible sleep (D-state) kernel threads.",
            impact = "Many MediaTek, Exynos, and Unisoc kernels idle at Load1m 20–30 due to vendor D-state threads; AOM scores RunQ instead so these devices are not penalized."
        ),
        GlossaryItem(
            id = "csw",
            term = "csw",
            aliases = "involuntary context switches preemption ru_nivcsw",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Number of times the Linux scheduler forcibly paused AOM's probe thread to run another task.",
            impact = "Keep < 100 (ideally < 50). High csw (>= 200) means background apps competed with the run — re-run idle."
        ),
        GlossaryItem(
            id = "stime_pct",
            term = "stime%",
            aliases = "kernel cpu ratio getrusage ru_stime",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Percentage of probe CPU time spent inside Linux kernel space rather than app user space.",
            impact = "Naturally high (~85–96%) during syscall-heavy VFS probes; compare A/B shift to spot extra kernel-hook CPU work."
        ),
        GlossaryItem(
            id = "cpu_governor",
            term = "CPU Governor",
            aliases = "gov schedutil walt powersave scaling_governor dvfs",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Kernel policy controlling how quickly CPU frequency scales up or down (e.g., schedutil, walt, powersave).",
            impact = "Keep the same governor for A and B. Frequency-capped powersave mode inflates latency and deducts -15 Run Quality points."
        ),
        GlossaryItem(
            id = "cold_start",
            term = "Cold-Start",
            aliases = "cold_start_ms am start -W force-stop launch time",
            category = GlossaryCategory.MEMORY_CPU,
            plainMeaning = "Time to launch an app from a completely stopped state (am force-stop + am start -W, median of 3 launches in ROOT FULL mode).",
            impact = "Captures real user-felt launch delay across Zygote fork, Zygisk, LSPosed hooks, and VFS lookups."
        ),
        // Kernel, VFS & Hooking
        GlossaryItem(
            id = "vfs",
            term = "VFS (stat / openat / getdents64)",
            aliases = "virtual file system inode lookup directory scan",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "Linux Virtual File System layer handling file metadata checks (stat), opening files (openat), and scanning folders (getdents64).",
            impact = "Direct measure of OverlayFS mount depth and SuSFS path/directory hiding overhead."
        ),
        GlossaryItem(
            id = "procfs",
            term = "procfs",
            aliases = "/proc maps mountinfo meminfo uptime loadavg",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "Virtual /proc filesystem exposing live kernel and process metadata (memory maps, mount table, RAM, CPU load).",
            impact = "Reading /proc/self/maps and /proc/self/mountinfo slows down when VMA counts, mount tables, or hide filters grow."
        ),
        GlossaryItem(
            id = "syscall",
            term = "Raw Syscall",
            aliases = "system call libc bionic kernel boundary",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "Direct request from an app into the Linux kernel bypassing userspace C library (Bionic libc) wrappers.",
            impact = "Comparing libc vs raw syscall lets AOM isolate userspace hooks from kernel-level overhead."
        ),
        GlossaryItem(
            id = "plt_inline_hook",
            term = "PLT/GOT vs Inline Hook",
            aliases = "faccessat ratio trampoline hooking interception",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "Userspace hooking techniques: PLT/GOT redirects dynamic library calls; inline hooks patch function machine instructions directly.",
            impact = "PLT/libc ratio near 1.00x means clean userspace; > 1.25x signals active userspace interception."
        ),
        GlossaryItem(
            id = "art_jni",
            term = "ART & JNI",
            aliases = "android runtime java native interface reflection method.invoke",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "ART executes Java/Kotlin app code; JNI is the bridge between ART and native C/C++ code.",
            impact = "Spikes in JNI or ART reflection latency indicate active ART method-table or trampoline hooks (e.g., LSPosed/LSPlant)."
        ),
        GlossaryItem(
            id = "binder_ipc",
            term = "Binder IPC",
            aliases = "inter-process communication ams uncached",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "Android's core messaging channel used by apps to call services inside system_server.",
            impact = "Uncached Binder latency rises sharply when LSPosed modules hook busy system_server APIs."
        ),
        GlossaryItem(
            id = "app_uid_vs_root",
            term = "App UID (>= 10000) vs UID 0",
            aliases = "unprivileged uid root bypass selinux",
            category = GlossaryCategory.KERNEL_VFS,
            plainMeaning = "Normal Android apps run as unprivileged UID >= 10000; root shells run as UID 0.",
            impact = "SuSFS and root-hiding filters intentionally skip UID 0, so AOM runs VFS/procfs probes from its unprivileged App UID to measure real filter cost."
        ),
        // Root, Mount & SuSFS
        GlossaryItem(
            id = "overlayfs",
            term = "OverlayFS",
            aliases = "overlay upper lower merged directory mount",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Linux layered filesystem used by root managers to overlay module files onto read-only system partitions.",
            impact = "Simple overlays are fast, but deep stacked overlays on hot directories raise VFS lookup and getdents64 latency."
        ),
        GlossaryItem(
            id = "magic_mount",
            term = "Magic Mount",
            aliases = "bind mount tmpfs magisk metamodule",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Bind-mounting individual module files and directories over /system via tmpfs skeletons.",
            impact = "Creates many mount entries in mountinfo unless hidden/unmounted for target apps."
        ),
        GlossaryItem(
            id = "nomount",
            term = "NoMount",
            aliases = "zero mount kernel vfs redirection",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Kernel-level path redirection that replaces system files without adding visible OverlayFS or bind mounts.",
            impact = "Keeps visible mounts and /proc/self/mountinfo reads lean, shifting small cost into VFS path checks."
        ),
        GlossaryItem(
            id = "susfs",
            term = "SuSFS (sus_path / sus_mount / sus_kstat / sus_maps / try_umount)",
            aliases = "susfs4ksu ksu_susfs hide root kernel patch",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Kernel patchset for KernelSU that hides root paths (sus_path), mounts (sus_mount/try_umount), file metadata (sus_kstat), and memory maps (sus_maps).",
            impact = "Excessive sus_path or sus_maps rules increase VFS stat, getdents64, and procfs read latency for unprivileged apps."
        ),
        GlossaryItem(
            id = "zygisk",
            term = "Zygisk",
            aliases = "rezygisk zygisknext neozygisk magisk zygote injection",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Mechanism that loads native root module code inside Zygote so modules can run inside app processes.",
            impact = "Adds baseline Zygote/App PSS and VMAs. AOM never uses Zygisk itself so it can measure Zygisk objectively."
        ),
        GlossaryItem(
            id = "lsposed_lsplant",
            term = "LSPosed / LSPlant",
            aliases = "xposed art hook framework pine",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Modern Xposed framework (LSPosed) and its ART hooking engine (LSPlant) that intercept Java/Kotlin methods.",
            impact = "Overhead scales with how many modules hook hot framework paths in system_server and target apps."
        ),
        GlossaryItem(
            id = "boot_stages",
            term = "post-fs-data / service / boot_completed",
            aliases = "boot phase blocking script init aom_collector",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Root module boot checkpoints: post-fs-data blocks Android init, service runs asynchronously later, boot_completed fires when Android is ready.",
            impact = "Heavy loops or serial commands in post-fs-data.sh directly stall device boot time."
        ),
        GlossaryItem(
            id = "saf",
            term = "SAF",
            aliases = "storage access framework export permissions",
            category = GlossaryCategory.ROOT_MOUNT,
            plainMeaning = "Android Storage Access Framework: system file picker allowing AOM to save logs to Downloads/Documents without broad storage permissions.",
            impact = "Zero runtime storage permissions required while keeping exports clean and user-controlled."
        )
    )

    fun filterGlossary(query: String, category: GlossaryCategory? = null): List<GlossaryItem> {
        val tokens = query.trim().lowercase(Locale.ROOT)
            .split(' ', '\t', '\n', '\r')
            .filter { it.isNotEmpty() }
        return glossary.filter { item ->
            if (category != null && item.category != category) return@filter false
            if (tokens.isEmpty()) return@filter true
            val haystack = "${item.term} ${item.aliases} ${item.plainMeaning} ${item.impact}".lowercase(Locale.ROOT)
            tokens.all { token -> haystack.contains(token) }
        }
    }

    val qualityGradeGuide: List<Pair<String, String>> = listOf(
        "80–100 (CLEAN)" to "Cool, low-jitter, uncontended capture — valid for strict A/B comparisons and public reports.",
        "55–79 (FAIR)" to "Usable capture with minor caveats (e.g., warm SoC, moderate preemption, or powersave) — inspect deductions before strict A/B claims.",
        "0–54 (NOISY)" to "High thermal throttling, active CPU contention, or sample jitter — let device cool/idle and re-run."
    )

    val qualityRuleGuide: List<QualityRuleItem> = listOf(
        QualityRuleItem(
            criterion = "CPU Thermal State",
            target = "< 44.0C",
            penalty = "44.0–49.9C: -20 | >= 50.0C: -35",
            scope = "Universal ARM SoC die/TSENS guard against thermal throttling."
        ),
        QualityRuleItem(
            criterion = "Active CPU Queue (RunQ)",
            target = "runnable < max(3, ceil(cores / 2))",
            penalty = ">= 50% cores: -20 | >= 100% cores: -35",
            scope = "Median of 5 zero-fork /proc/loadavg RunQ samples normalized across 4–10+ core SoCs; excludes vendor D-state loadavg inflation (MediaTek/Exynos/Unisoc)."
        ),
        QualityRuleItem(
            criterion = "CPU Preemption (involuntary csw)",
            target = "< 100 csw",
            penalty = "100–199: -15 | >= 200: -30",
            scope = "Direct RUSAGE_THREAD preemption count during the probe — 100% SoC- & kernel-agnostic."
        ),
        QualityRuleItem(
            criterion = "Core Timing Jitter (max CV%)",
            target = "< 12.0%",
            penalty = "12.0–24.9%: -12 | >= 25.0%: -25",
            scope = "Worst robust CV (1.4826 x MAD / median) across 6 core VFS/procfs probes."
        ),
        QualityRuleItem(
            criterion = "CPU Scaling Governor",
            target = "Normal (e.g., schedutil / walt)",
            penalty = "powersave: -15",
            scope = "Detects frequency-capped powersave mode that skews latency independently of modules."
        ),
        QualityRuleItem(
            criterion = "Audit Scope & FD Hygiene",
            target = "Root active & FD growth <= +12",
            penalty = "Non-Root: -10 (max 90/100 CLEAN) | FD growth > +12: -10",
            scope = "Notes unprivileged scope (no kernel slab/root stack) and guards against FD leaks."
        )
    )

    fun formatValueWithFriendlyUnit(value: Double, unit: String): String {
        if (!value.isFinite()) return "N/A"
        val a = abs(value)
        return when (unit) {
            "ns" -> when {
                a >= 100_000.0 -> "%,.0f ns (%.2f ms)".format(Locale.US, value, value / 1_000_000.0)
                a >= 1_000.0 -> "%,.1f ns (%.2f us)".format(Locale.US, value, value / 1_000.0)
                else -> "%.2f ns".format(Locale.US, value)
            }
            "us" -> when {
                a >= 1_000.0 -> "%,.1f us (%.2f ms)".format(Locale.US, value, value / 1_000.0)
                else -> "%.2f us".format(Locale.US, value)
            }
            "ms" -> when {
                a >= 1_000.0 -> "%,.0f ms (%.2f s)".format(Locale.US, value, value / 1_000.0)
                else -> "%.1f ms".format(Locale.US, value)
            }
            "KB" -> when {
                a >= 1_024.0 -> "%,.0f KB (%.1f MB)".format(Locale.US, value, value / 1_024.0)
                else -> "%.0f KB".format(Locale.US, value)
            }
            "x" -> "%.3fx".format(Locale.US, value)
            "%" -> "%.1f%%".format(Locale.US, value)
            "VMAs", "mounts", "csw" -> "%,.0f %s".format(Locale.US, value, unit)
            else -> "%.2f %s".format(Locale.US, value, unit)
        }
    }

    val stackReferences: List<StackReferenceBand> = listOf(
        StackReferenceBand(
            layer = "Single Mount / Script Module",
            normalRange = "VFS < +5%, Slab < +2 MB, Boot +20-250 ms, Zygote ~0 KB",
            elevatedThreshold = "VFS > +12% or Boot > +800 ms",
            primaryMetrics = "vfs_stat_existing_ns, boot_post_fs_data_ms, mem_kernel_slab_kb",
            notes = "Simple OverlayFS / bind-mount modules add negligible runtime cost unless they stack deep directories."
        ),
        StackReferenceBand(
            layer = "SuSFS (sus_path / sus_mount / sus_kstat / sus_maps)",
            normalRange = "stat(probe) +3% to +25%, getdents64 +2% to +15%, mountinfo -10% to +20%, Slab +0.5-6 MB, post-fs-data +50-500 ms",
            elevatedThreshold = "stat(probe) > +40%, getdents64 > +30%, or stime% > +10 pp",
            primaryMetrics = "vfs_stat_sus_paths_ns, vfs_getdents64_ns, proc_mountinfo_read_us, cpu_kernel_ratio_pct, mem_kernel_slab_kb",
            notes = "Must be measured from unprivileged app UID (>= 10000). Excessive sus_path entries cause high VFS scan cost."
        ),
        StackReferenceBand(
            layer = "Zygisk (ReZygisk / ZygiskNext / Magisk Zygisk)",
            normalRange = "Zygote PSS +1.5-12 MB, App PSS +0.3-3 MB, VMAs +5-40, PLT ratio 1.00-1.25x, Cold-Start +10-60 ms",
            elevatedThreshold = "Zygote PSS > +20 MB or Cold-Start > +120 ms",
            primaryMetrics = "mem_zygote_pss_kb, mem_self_pss_kb, mem_self_vmas, hook_plt_faccessat_ratio, cold_start_ms",
            notes = "Zygote PSS overhead is amortized across forked apps via Copy-on-Write; Private_Dirty grows per app."
        ),
        StackReferenceBand(
            layer = "LSPosed + Active ART Hooks",
            normalRange = "Zygote PSS +4-20 MB, system_server PSS +5-35 MB, ART/JNI +5-35%, Binder IPC +5-30%, Cold-Start +30-150 ms",
            elevatedThreshold = "Binder IPC > +50%, system_server PSS > +60 MB, or Cold-Start > +250 ms",
            primaryMetrics = "hook_art_reflect_ns, hook_jni_noop_ns, hook_binder_ipc_us, mem_system_server_pss_kb, cold_start_ms",
            notes = "Heavy hot-path hooks inside system_server (e.g., PackageManager/AMS) dominate Binder latency."
        ),
        StackReferenceBand(
            layer = "Multi-Module Stack (5-15 Modules)",
            normalRange = "Composite < +15%, Boot +0.3-3.0 s, Interaction ADDITIVE or minor SUPER-LINEAR",
            elevatedThreshold = "Composite > +25% or strong SUPER-LINEAR interaction",
            primaryMetrics = "Composite Index + Multi-Module Interaction (Delta_combined - sum(Delta_i))",
            notes = "Super-linear spikes indicate chained hooks, mount depth contention, or cache/TLB thrashing."
        )
    )

    val usefulLinks: List<UsefulLink> = listOf(
        UsefulLink("Linux Kernel /proc Documentation", "Kernel", "https://docs.kernel.org/filesystems/proc.html", "Authoritative reference for /proc/meminfo, smaps_rollup, maps, and mountinfo."),
        UsefulLink("Linux OverlayFS Documentation", "Kernel", "https://docs.kernel.org/filesystems/overlayfs.html", "Explains merged-directory lookup and copy-up semantics used by root module mounts."),
        UsefulLink("Linux CPUFreq & Thermal Sysfs", "Kernel", "https://docs.kernel.org/admin-guide/pm/cpufreq.html", "Official documentation for CPU scaling governors and thermal zones."),
        UsefulLink("Linux Syscall Man Pages (man7.org)", "POSIX/Linux", "https://man7.org/linux/man-pages/man2/clock_gettime.2.html", "Specifications for clock_gettime(2), stat(2), openat(2), getdents64(2), and getrusage(2)."),
        UsefulLink("Android Runtime (ART) & Memory Docs", "AOSP", "https://source.android.com/docs/core/runtime", "Official AOSP runtime, JNI, and memory accounting references."),
        UsefulLink("Android App Startup Time Guide", "AOSP", "https://developer.android.com/topic/performance/vitals/launch-time", "Official guide to cold-start measurement (TotalTime / WaitTime via am start -W)."),
        UsefulLink("KernelSU Module Lifecycle", "Root", "https://kernelsu.org/guide/module.html", "Official KernelSU module boot stages (post-fs-data, service, boot-completed) and umount."),
        UsefulLink("Magisk Developer Guides", "Root", "https://topjohnwu.github.io/Magisk/guides.html", "Official Magisk boot process, magic mount, and module structure documentation."),
        UsefulLink("APatch Documentation", "Root", "https://github.com/bmax121/APatch", "KernelPatch-based root manager and module runtime reference."),
        UsefulLink("SuSFS for KernelSU (susfs4ksu)", "SuSFS", "https://gitlab.com/simonpunk/susfs4ksu", "Upstream SuSFS kernel patchset and ksu_susfs CLI documentation."),
        UsefulLink("ReZygisk & ZygiskNext", "Zygisk", "https://github.com/PerformanC/ReZygisk", "Open-source Zygisk implementation and architecture reference."),
        UsefulLink("LSPosed & LSPlant", "Hooks", "https://github.com/LSPosed/LSPlant", "ART hooking engine behind LSPosed and modern Xposed modules."),
        UsefulLink("Hyndman & Fan (1996) Quantiles", "Statistics", "https://doi.org/10.1080/00031305.1996.10473566", "Definition of Type-7 quantile interpolation used for median/P95/P99."),
        UsefulLink("Leys et al. (2013) Robust MAD Scale", "Statistics", "https://doi.org/10.1016/j.jesp.2013.03.013", "Justification for MAD and 1.4826 robust scale estimator over mean/SD.")
    )
}
