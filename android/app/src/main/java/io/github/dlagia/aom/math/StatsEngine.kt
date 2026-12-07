package io.github.dlagia.aom.math

import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.ComparisonReport
import io.github.dlagia.aom.model.DiagnosisFinding
import io.github.dlagia.aom.model.Direction
import io.github.dlagia.aom.model.InteractionRow
import io.github.dlagia.aom.model.MetricCatalog
import io.github.dlagia.aom.model.MetricDelta
import io.github.dlagia.aom.model.MetricSpec
import io.github.dlagia.aom.model.MultiModuleReport
import io.github.dlagia.aom.model.OverheadSeverity
import io.github.dlagia.aom.model.RunQuality
import io.github.dlagia.aom.model.RunQualityAssessment
import io.github.dlagia.aom.model.SampleStats
import io.github.dlagia.aom.model.Significance
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

object StatsEngine {
    private const val MAD_TO_GAUSSIAN_SIGMA = 1.4826
    private const val IQR_TO_GAUSSIAN_SIGMA = 1.3489795
    private const val P95_TO_GAUSSIAN_SIGMA = 1.6448536
    private const val MIN_REL_SIGMA_FLOOR = 0.005
    private const val EPS = 1e-9
    private val ENTRIES_COUNT_REGEX = Regex("entries=(\\d+)")
    private val CORE_JITTER_KEYS = listOf(
        "vfs_stat_existing_ns",
        "vfs_stat_sus_paths_ns",
        "vfs_open_close_ns",
        "vfs_getdents64_ns",
        "proc_maps_read_us",
        "proc_mountinfo_read_us"
    )

    fun normalizeCpuCores(cpuCores: Int): Int = if (cpuCores > 0) cpuCores else 8

    fun elevatedRunnableThreshold(cpuCores: Int): Int {
        val cores = normalizeCpuCores(cpuCores)
        return maxOf(3, ceil(cores * 0.5).toInt())
    }

    fun highPressureRunnableThreshold(cpuCores: Int): Int {
        val cores = normalizeCpuCores(cpuCores)
        return maxOf(3, ceil(cores * 0.75).toInt())
    }

    fun heavyRunnableThreshold(cpuCores: Int): Int = normalizeCpuCores(cpuCores) + 1

    fun isVendorDStateLoad(loadAvg1m: Double?, runnableTasks: Int?, cpuCores: Int): Boolean {
        if (loadAvg1m == null || runnableTasks == null) return false
        val cores = normalizeCpuCores(cpuCores)
        return runnableTasks < elevatedRunnableThreshold(cores) &&
            (loadAvg1m / cores.toDouble()) >= 1.0
    }

    fun assessRunQuality(snapshot: BenchmarkSnapshot): RunQualityAssessment {
        var score = 100
        val reasons = mutableListOf<String>()
        val notes = mutableListOf<String>()
        val env = snapshot.environment
        val cores = normalizeCpuCores(env.cpuCores)

        val temp = env.cpuTempC
        if (temp != null) {
            when {
                temp >= 50.0 -> {
                    score -= 35
                    reasons += "High CPU temp (${"%.1fC".format(Locale.US, temp)}) — thermal throttling likely; cool below 44C (-35)."
                }
                temp >= 44.0 -> {
                    score -= 20
                    reasons += "Warm CPU temp (${"%.1fC".format(Locale.US, temp)}) — wait until < 44C for tight A/B tests (-20)."
                }
            }
        }

        val load = env.loadAvg1m
        val runnable = env.runnableTasks
        val elevatedRunQ = elevatedRunnableThreshold(cores)
        val highPressureRunQ = highPressureRunnableThreshold(cores)
        val heavyRunQ = heavyRunnableThreshold(cores)
        if (runnable != null) {
            val loadPerCore = if (load != null) load / cores.toDouble() else 0.0
            when {
                runnable >= heavyRunQ || (runnable >= highPressureRunQ && loadPerCore >= 1.0) -> {
                    score -= 35
                    val loadSuffix = load?.let { ", 1m load=${"%.2f".format(Locale.US, it)}" } ?: ""
                    reasons += "Heavy active CPU queue (RunQ=$runnable/$cores cores$loadSuffix) — wait until RunQ < $elevatedRunQ (-35)."
                }
                runnable >= elevatedRunQ -> {
                    score -= 20
                    val loadSuffix = load?.let { ", 1m load=${"%.2f".format(Locale.US, it)}" } ?: ""
                    reasons += "Elevated active CPU queue (RunQ=$runnable/$cores cores$loadSuffix) — let device settle (-20)."
                }
                load != null && isVendorDStateLoad(load, runnable, cores) -> {
                    notes += "1m load=${"%.2f".format(Locale.US, load)} reflects uninterruptible D-state vendor kernel threads; active RunQ is idle ($runnable/$cores cores) — no penalty."
                }
            }
        } else if (load != null) {
            // Backward-compatible fallback for legacy snapshots saved without runnableTasks.
            val loadPerCore = load / cores.toDouble()
            when {
                loadPerCore >= 1.0 -> {
                    score -= 35
                    reasons += "Heavy background load (1m load=${"%.2f".format(Locale.US, load)}, ${"%.2f".format(Locale.US, loadPerCore)}/core) — wait until idle (-35)."
                }
                loadPerCore >= 0.4375 -> {
                    score -= 20
                    reasons += "Elevated background load (1m load=${"%.2f".format(Locale.US, load)}, ${"%.2f".format(Locale.US, loadPerCore)}/core) — let device settle (-20)."
                }
            }
        }

        val csw = snapshot.metrics["cpu_involuntary_csw"]?.value
        if (csw != null && csw.isFinite()) {
            when {
                csw >= 200.0 -> {
                    score -= 30
                    reasons += "High CPU preemption (${"%.0f".format(Locale.US, csw)} involuntary csw) — background apps competed during probe (-30)."
                }
                csw >= 100.0 -> {
                    score -= 15
                    reasons += "Moderate CPU preemption (${"%.0f".format(Locale.US, csw)} involuntary csw) (-15)."
                }
            }
        }

        var maxCv = 0.0
        var maxCvTitle = ""
        for (k in CORE_JITTER_KEYS) {
            val cv = snapshot.metrics[k]?.stats?.robustCvPct ?: continue
            if (cv.isFinite() && cv > maxCv) {
                maxCv = cv
                maxCvTitle = MetricCatalog.byKey[k]?.title ?: k
            }
        }
        when {
            maxCv >= 25.0 -> {
                score -= 25
                reasons += "High timing jitter (CV=${"%.1f%%".format(Locale.US, maxCv)} on $maxCvTitle) — samples were disturbed (-25)."
            }
            maxCv >= 12.0 -> {
                score -= 12
                reasons += "Moderate timing jitter (CV=${"%.1f%%".format(Locale.US, maxCv)} on $maxCvTitle) (-12)."
            }
        }

        if (env.cpuGovernor.equals("powersave", ignoreCase = true)) {
            score -= 15
            reasons += "Powersave CPU governor active — frequencies capped at minimum; switch to normal governor for A/B tests (-15)."
        }

        if (!env.rootUsed) {
            score -= 10
            val missingSensors = env.cpuTempC == null || env.loadAvg1m == null
            reasons += if (missingSensors) {
                "Non-Root capture: CPU temp, active RunQ/load, root stack, and boot metrics were not audited (-10)."
            } else {
                "Non-Root capture: root stack, kernel slab, and boot metrics were not audited (-10)."
            }
        }

        if (snapshot.openFdsBefore >= 0 && snapshot.openFdsAfter > snapshot.openFdsBefore + 12) {
            score -= 10
            reasons += "Open FD count grew during capture (${snapshot.openFdsBefore} -> ${snapshot.openFdsAfter}) (-10)."
        }

        val clamped = score.coerceIn(0, 100)
        val quality = when {
            clamped >= 80 -> RunQuality.CLEAN
            clamped >= 55 -> RunQuality.FAIR
            else -> RunQuality.NOISY
        }
        val summary = when (quality) {
            RunQuality.CLEAN -> "Stable idle capture — safe for A/B comparison and sharing."
            RunQuality.FAIR -> "Usable capture with minor noise — note caveats before drawing strict conclusions."
            RunQuality.NOISY -> "Noisy capture — let device cool and idle before re-running for A/B comparison."
        }
        return RunQualityAssessment(
            quality = quality,
            score = clamped,
            summary = summary,
            reasons = reasons,
            notes = notes
        )
    }

    fun summarizeComparisonPlain(report: ComparisonReport): String {
        val qA = assessRunQuality(report.baseline)
        val qB = assessRunQuality(report.target)
        val comp = report.compositeOverheadPct
        val core = when {
            comp == null || !comp.isFinite() -> "Not enough overlapping weighted metrics to compute an overall score."
            comp <= -5.0 -> "Target B is overall faster/lighter than Baseline A (${"%+.1f%%".format(Locale.US, comp)})."
            comp < 5.0 -> "Overall difference is minimal (${"%+.1f%%".format(Locale.US, comp)}) — within normal variance."
            comp < 12.0 -> "Target B adds mild, normal overhead (${"%+.1f%%".format(Locale.US, comp)}) typical for active root/SuSFS/Zygisk layers."
            comp < 25.0 -> "Target B adds noticeable elevated overhead (${"%+.1f%%".format(Locale.US, comp)}); inspect highlighted metrics below."
            else -> "Target B adds heavy overhead (${"%+.1f%%".format(Locale.US, comp)}) — likely a real bottleneck or thermal/load skew."
        }
        val qualityNote = if (qA.quality == RunQuality.NOISY || qB.quality == RunQuality.NOISY) {
            " Caution: at least one snapshot is NOISY (A=${qA.quality.name}, B=${qB.quality.name}); re-run idle to confirm."
        } else {
            ""
        }
        return core + qualityNote
    }

    private fun effectiveSigma(s: SampleStats): Double {
        val iqrSigma = s.iqr / IQR_TO_GAUSSIAN_SIGMA
        val relFloor = abs(s.median) * MIN_REL_SIGMA_FLOOR
        var sigma = maxOf(s.robustSigma, iqrSigma, relFloor)
        if (s.robustSigma <= EPS && s.iqr <= EPS && s.p95 > s.median) {
            val tailSigma = (s.p95 - s.median) / P95_TO_GAUSSIAN_SIGMA
            sigma = maxOf(sigma, tailSigma)
        }
        return sigma
    }

    fun computeStats(samples: List<Double>): SampleStats {
        val clean = samples.filter { it.isFinite() }.sorted()
        if (clean.isEmpty()) return SampleStats()

        val median = quantileSorted(clean, 0.50)
        val p25 = quantileSorted(clean, 0.25)
        val p75 = quantileSorted(clean, 0.75)
        val p95 = quantileSorted(clean, 0.95)
        val p99 = quantileSorted(clean, 0.99)
        val mean = clean.sum() / clean.size.toDouble()

        val absDev = clean.map { abs(it - median) }.sorted()
        val mad = quantileSorted(absDev, 0.50)
        val robustSigma = MAD_TO_GAUSSIAN_SIGMA * mad
        val cvPct = if (abs(median) > EPS) (robustSigma / abs(median)) * 100.0 else 0.0

        return SampleStats(
            count = clean.size,
            min = clean.first(),
            p25 = p25,
            median = median,
            p75 = p75,
            p95 = p95,
            p99 = p99,
            max = clean.last(),
            mean = mean,
            iqr = p75 - p25,
            mad = mad,
            robustSigma = robustSigma,
            robustCvPct = cvPct
        )
    }

    private fun quantileSorted(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val clamped = p.coerceIn(0.0, 1.0)
        val idx = clamped * (sorted.size - 1)
        val lo = floor(idx).toInt()
        val hi = ceil(idx).toInt()
        if (lo == hi) return sorted[lo]
        val frac = idx - lo
        return sorted[lo] + frac * (sorted[hi] - sorted[lo])
    }

    fun compareSnapshots(baseline: BenchmarkSnapshot, target: BenchmarkSnapshot): ComparisonReport {
        val envWarnings = buildEnvironmentWarnings(baseline, target)
        val deltas = mutableListOf<MetricDelta>()

        var weightedSum = 0.0
        var totalWeight = 0.0
        val breakdown = mutableListOf<Pair<String, Double>>()

        for (spec in MetricCatalog.all) {
            val baseM = baseline.metrics[spec.key] ?: continue
            val targetM = target.metrics[spec.key] ?: continue

            val deltaAbs = targetM.value - baseM.value
            val deltaPct = if (abs(baseM.value) > EPS) {
                (deltaAbs / abs(baseM.value)) * 100.0
            } else {
                null
            }

            val snr: Double? = if (baseM.stats != null && targetM.stats != null &&
                baseM.stats.count >= 5 && targetM.stats.count >= 5
            ) {
                val sigmaA = effectiveSigma(baseM.stats)
                val sigmaB = effectiveSigma(targetM.stats)
                val noise = sqrt(sigmaA * sigmaA + sigmaB * sigmaB + EPS)
                abs(deltaAbs) / noise
            } else {
                null
            }

            val significance = classifySignificance(deltaPct, snr)
            val severity = classifySeverity(spec, deltaPct, significance)

            deltas += MetricDelta(
                spec = spec,
                baselineValue = baseM.value,
                targetValue = targetM.value,
                deltaAbs = deltaAbs,
                deltaPct = deltaPct,
                snr = snr,
                significance = significance,
                severity = severity
            )

            if (spec.compositeWeight > 0.0 && deltaPct != null && spec.direction != Direction.INFO_ONLY) {
                val signedOverheadPct = if (spec.direction == Direction.LOWER_IS_BETTER) {
                    deltaPct
                } else {
                    -deltaPct
                }
                weightedSum += signedOverheadPct * spec.compositeWeight
                totalWeight += spec.compositeWeight
                breakdown += spec.title to signedOverheadPct
            }
        }

        val composite = if (totalWeight > EPS) weightedSum / totalWeight else null
        val compositeSeverity = when {
            composite == null -> OverheadSeverity.NORMAL
            composite >= 25.0 -> OverheadSeverity.HIGH
            composite >= 12.0 -> OverheadSeverity.ELEVATED
            else -> OverheadSeverity.NORMAL
        }
        val findings = diagnoseBottlenecks(deltas)

        return ComparisonReport(
            baseline = baseline,
            target = target,
            deltas = deltas,
            environmentWarnings = envWarnings,
            compositeOverheadPct = composite,
            compositeSeverity = compositeSeverity,
            compositeBreakdown = breakdown,
            findings = findings
        )
    }

    private fun classifySignificance(deltaPct: Double?, snr: Double?): Significance {
        val absPct = deltaPct?.let { abs(it) }
        if (snr != null) {
            return when {
                snr >= 2.0 && (absPct == null || absPct >= 3.0) -> Significance.SIGNIFICANT
                snr >= 1.0 && (absPct == null || absPct >= 1.5) -> Significance.MARGINAL
                else -> Significance.NOISE
            }
        }
        if (absPct == null) return Significance.NOISE
        return when {
            absPct >= 5.0 -> Significance.SIGNIFICANT
            absPct >= 2.0 -> Significance.MARGINAL
            else -> Significance.NOISE
        }
    }

    private fun classifySeverity(
        spec: MetricSpec,
        deltaPct: Double?,
        significance: Significance
    ): OverheadSeverity {
        if (spec.direction == Direction.INFO_ONLY || deltaPct == null || significance == Significance.NOISE) {
            return OverheadSeverity.NORMAL
        }
        val regressionPct = if (spec.direction == Direction.LOWER_IS_BETTER) deltaPct else -deltaPct
        return when {
            regressionPct >= spec.highDeltaPctLimit -> OverheadSeverity.HIGH
            regressionPct >= spec.normalDeltaPctLimit -> OverheadSeverity.ELEVATED
            else -> OverheadSeverity.NORMAL
        }
    }

    private fun diagnoseBottlenecks(deltas: List<MetricDelta>): List<DiagnosisFinding> {
        val byKey = deltas.associateBy { it.spec.key }
        val out = mutableListOf<DiagnosisFinding>()

        fun pct(key: String): Double = byKey[key]?.deltaPct ?: 0.0
        fun sig(key: String): Boolean = byKey[key]?.significance == Significance.SIGNIFICANT

        // 1. Kernel VFS / SuSFS path & directory filtering
        val susPct = pct("vfs_stat_sus_paths_ns")
        val dentsPct = pct("vfs_getdents64_ns")
        if ((sig("vfs_stat_sus_paths_ns") && susPct >= 10.0) || (sig("vfs_getdents64_ns") && dentsPct >= 10.0)) {
            val sev = if (susPct >= 40.0 || dentsPct >= 30.0) OverheadSeverity.HIGH else OverheadSeverity.ELEVATED
            out += DiagnosisFinding(
                domain = "Kernel VFS / SuSFS / OverlayFS",
                severity = sev,
                summary = "VFS stat(probe)=${"%+.1f%%".format(Locale.US, susPct)}, getdents64=${"%+.1f%%".format(Locale.US, dentsPct)}. " +
                    if (sev == OverheadSeverity.HIGH) {
                        "Above normal range; check excessive sus_path entries or stacked OverlayFS mounts."
                    } else {
                        "Within expected range for active SuSFS/OverlayFS hooks."
                    }
            )
        }

        // 2. Userspace PLT/GOT vs raw kernel hook separation
        val pltPct = pct("hook_plt_faccessat_ratio")
        if (sig("hook_plt_faccessat_ratio") && pltPct >= 15.0) {
            val sev = if (pltPct >= 30.0) OverheadSeverity.HIGH else OverheadSeverity.ELEVATED
            out += DiagnosisFinding(
                domain = "Userspace PLT / Libc Hook",
                severity = sev,
                summary = "libc/raw faccessat ratio increased ${"%+.1f%%".format(Locale.US, pltPct)}, indicating userspace PLT/inline hooking on Bionic symbols."
            )
        }

        // 3. ART / LSPosed / Binder framework hooks
        val binderPct = pct("hook_binder_ipc_us")
        val artPct = pct("hook_art_reflect_ns")
        val jniPct = pct("hook_jni_noop_ns")
        if ((sig("hook_binder_ipc_us") && binderPct >= 15.0) || (sig("hook_art_reflect_ns") && artPct >= 15.0)) {
            val sev = if (binderPct >= 50.0 || artPct >= 45.0) OverheadSeverity.HIGH else OverheadSeverity.ELEVATED
            out += DiagnosisFinding(
                domain = "ART / LSPosed / Binder Hooks",
                severity = sev,
                summary = "Binder=${"%+.1f%%".format(Locale.US, binderPct)}, ART Reflect=${"%+.1f%%".format(Locale.US, artPct)}, JNI=${"%+.1f%%".format(Locale.US, jniPct)}. " +
                    if (sev == OverheadSeverity.HIGH) {
                        "High hook latency; audit LSPosed modules scoped to system_server or target apps."
                    } else {
                        "Typical overhead when ART/framework hooks are active."
                    }
            )
        }

        // 4. Memory footprint (Zygote / Kernel Slab / system_server)
        val zygotePct = pct("mem_zygote_pss_kb")
        val slabPct = pct("mem_kernel_slab_kb")
        val zygoteAbsMb = (byKey["mem_zygote_pss_kb"]?.deltaAbs ?: 0.0) / 1024.0
        val slabAbsMb = (byKey["mem_kernel_slab_kb"]?.deltaAbs ?: 0.0) / 1024.0
        if (zygotePct >= 10.0 || slabPct >= 8.0) {
            val sev = if (zygotePct >= 20.0 || slabPct >= 18.0) OverheadSeverity.HIGH else OverheadSeverity.ELEVATED
            out += DiagnosisFinding(
                domain = "Memory Footprint (Zygote & Slab)",
                severity = sev,
                summary = "Zygote PSS ${"%+.1f MB".format(Locale.US, zygoteAbsMb)} (${"%+.1f%%".format(Locale.US, zygotePct)}), Kernel Slab ${"%+.1f MB".format(Locale.US, slabAbsMb)} (${"%+.1f%%".format(Locale.US, slabPct)})."
            )
        }

        // 5. Boot blocking stage
        val postFsPct = pct("boot_post_fs_data_ms")
        val postFsAbs = byKey["boot_post_fs_data_ms"]?.deltaAbs ?: 0.0
        if (postFsPct >= 12.0 && postFsAbs >= 200.0) {
            val sev = if (postFsPct >= 25.0 || postFsAbs >= 1000.0) OverheadSeverity.HIGH else OverheadSeverity.ELEVATED
            out += DiagnosisFinding(
                domain = "Boot Blocking Stage (post-fs-data)",
                severity = sev,
                summary = "post-fs-data delayed by ${"%+.0f ms".format(Locale.US, postFsAbs)} (${"%+.1f%%".format(Locale.US, postFsPct)}). Move non-critical module setup to service.sh."
            )
        }

        if (out.isEmpty()) {
            out += DiagnosisFinding(
                domain = "Overall Health",
                severity = OverheadSeverity.NORMAL,
                summary = "All measured subsystems are within normal overhead bounds or below the OS noise floor."
            )
        }
        return out
    }

    fun computeMultiModuleInteraction(
        baseline: BenchmarkSnapshot,
        singles: List<BenchmarkSnapshot>,
        combined: BenchmarkSnapshot
    ): MultiModuleReport {
        val warnings = mutableListOf<String>()
        if (singles.size < 2) {
            warnings += "Select at least 2 single-module snapshots to compute multi-module interaction."
        }
        warnings += buildEnvironmentWarnings(baseline, combined)

        val rows = mutableListOf<InteractionRow>()
        for (spec in MetricCatalog.all) {
            val baseVal = baseline.metrics[spec.key]?.value ?: continue
            val combinedVal = combined.metrics[spec.key]?.value ?: continue

            val singleDeltas = mutableListOf<Pair<String, Double>>()
            var allSinglesPresent = true
            for (s in singles) {
                val v = s.metrics[spec.key]?.value
                if (v == null) {
                    allSinglesPresent = false
                    break
                }
                singleDeltas += s.label to (v - baseVal)
            }
            if (!allSinglesPresent) continue

            val sumSingles = singleDeltas.sumOf { it.second }
            val combinedDelta = combinedVal - baseVal
            val interaction = combinedDelta - sumSingles
            val scaleRef = maxOf(abs(baseVal) * 0.03, abs(sumSingles) * 0.10, EPS)

            val classification = when {
                interaction > scaleRef -> "SUPER-LINEAR (Contention)"
                interaction < -scaleRef -> "SUB-LINEAR (Amortized)"
                else -> "ADDITIVE (~Linear)"
            }

            rows += InteractionRow(
                spec = spec,
                baselineValue = baseVal,
                singleDeltas = singleDeltas,
                sumOfSingles = sumSingles,
                combinedDelta = combinedDelta,
                interactionDelta = interaction,
                classification = classification
            )
        }

        return MultiModuleReport(
            baseline = baseline,
            singles = singles,
            combined = combined,
            rows = rows,
            warnings = warnings.distinct()
        )
    }

    private fun buildEnvironmentWarnings(
        a: BenchmarkSnapshot,
        b: BenchmarkSnapshot
    ): List<String> {
        val w = mutableListOf<String>()
        if (a.environment.deviceModel != b.environment.deviceModel) {
            w += "Device mismatch (${a.environment.deviceModel} vs ${b.environment.deviceModel}): absolute numbers are not comparable across devices."
        }
        if (a.environment.buildFingerprint != b.environment.buildFingerprint) {
            w += "ROM build fingerprint changed between Baseline and Target."
        }
        if (a.environment.kernelRelease != b.environment.kernelRelease) {
            w += "Kernel release changed (${a.environment.kernelRelease} vs ${b.environment.kernelRelease}): valid for kernel A/B (e.g., plain KSU vs KSU+SuSFS), keep ROM and modules identical."
        }
        val gA = a.environment.cpuGovernor
        val gB = b.environment.cpuGovernor
        if (gA != null && gB != null && gA != gB) {
            w += "CPU governor mismatch ($gA vs $gB): frequency scaling policy differs between runs."
        }
        val tA = a.environment.cpuTempC
        val tB = b.environment.cpuTempC
        if (tA != null && tB != null && abs(tA - tB) >= 6.0) {
            w += "Large CPU temperature gap (${"%.1f".format(Locale.US, tA)}C vs ${"%.1f".format(Locale.US, tB)}C): thermal throttling may skew latency."
        }
        val rA = a.environment.runnableTasks
        val rB = b.environment.runnableTasks
        val coresCmp = normalizeCpuCores(maxOf(a.environment.cpuCores, b.environment.cpuCores))
        val elevatedCmp = elevatedRunnableThreshold(coresCmp)
        if (rA != null && rB != null) {
            if (abs(rA - rB) >= maxOf(2, coresCmp / 2) || rA >= elevatedCmp || rB >= elevatedCmp) {
                w += "Active CPU runqueue differs or was busy (RunQ $rA/$coresCmp vs $rB/$coresCmp cores)."
            }
        } else {
            val lA = a.environment.loadAvg1m
            val lB = b.environment.loadAvg1m
            if (lA != null && lB != null && abs(lA - lB) >= maxOf(2.0, coresCmp * 0.4)) {
                w += "Background CPU load (1m loadavg) differs significantly (${"%.2f".format(Locale.US, lA)} vs ${"%.2f".format(Locale.US, lB)})."
            }
        }
        val fdLeakA = a.openFdsBefore >= 0 && a.openFdsAfter >= 0 && (a.openFdsAfter - a.openFdsBefore) > 12
        val fdLeakB = b.openFdsBefore >= 0 && b.openFdsAfter >= 0 && (b.openFdsAfter - b.openFdsBefore) > 12
        if (fdLeakA || fdLeakB) {
            w += "Internal audit alert: open file descriptor count grew significantly during a run."
        }
        val cswA = a.metrics["cpu_involuntary_csw"]?.value
        val cswB = b.metrics["cpu_involuntary_csw"]?.value
        if (cswA != null && cswB != null && abs(cswA - cswB) >= 120.0 && maxOf(cswA, cswB) >= 150.0) {
            w += "CPU preemption gap (${"%.0f".format(Locale.US, cswA)} vs ${"%.0f".format(Locale.US, cswB)} involuntary csw): one run faced much heavier background CPU load."
        }
        if (!a.environment.rootUsed || !b.environment.rootUsed) {
            val missingAnySensor = a.environment.cpuTempC == null || b.environment.cpuTempC == null ||
                a.environment.loadAvg1m == null || b.environment.loadAvg1m == null
            w += if (missingAnySensor) {
                "Non-Root capture in at least one snapshot: some thermal/load sensors and root/module audits were unavailable."
            } else {
                "Non-Root capture in at least one snapshot: root stack, kernel slab, and boot metrics were unavailable."
            }
        }
        val entriesA = a.metrics["vfs_getdents64_ns"]?.detail?.let { ENTRIES_COUNT_REGEX.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val entriesB = b.metrics["vfs_getdents64_ns"]?.detail?.let { ENTRIES_COUNT_REGEX.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (entriesA != null && entriesB != null && entriesA != entriesB) {
            w += "getdents64 directory entry count differs ($entriesA vs $entriesB files): different file counts affect scan time independently of hook cost."
        }
        val mntA = a.environment.mountMode
        val mntB = b.environment.mountMode
        if (!mntA.startsWith("Not checked") && !mntB.startsWith("Not checked") &&
            mntA != "Unknown" && mntB != "Unknown" && mntA != mntB
        ) {
            w += "Mount mode changed ($mntA vs $mntB): expected when comparing mount engines (e.g., NoMount vs Meta-OverlayFS / Magic Mount / Meta-Hybrid)."
        }
        return w
    }
}
