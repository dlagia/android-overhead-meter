package io.github.dlagia.aom.math

import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.ComparisonReport
import io.github.dlagia.aom.model.Direction
import io.github.dlagia.aom.model.InteractionRow
import io.github.dlagia.aom.model.MetricCatalog
import io.github.dlagia.aom.model.MetricDelta
import io.github.dlagia.aom.model.MultiModuleReport
import io.github.dlagia.aom.model.SampleStats
import io.github.dlagia.aom.model.Significance
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

object StatsEngine {
    private const val MAD_TO_GAUSSIAN_SIGMA = 1.4826
    private const val EPS = 1e-9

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
                val sigmaA = baseM.stats.robustSigma
                val sigmaB = targetM.stats.robustSigma
                val noise = sqrt(sigmaA * sigmaA + sigmaB * sigmaB + EPS)
                abs(deltaAbs) / noise
            } else {
                null
            }

            val significance = classifySignificance(deltaPct, snr)

            deltas += MetricDelta(
                spec = spec,
                baselineValue = baseM.value,
                targetValue = targetM.value,
                deltaAbs = deltaAbs,
                deltaPct = deltaPct,
                snr = snr,
                significance = significance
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

        return ComparisonReport(
            baseline = baseline,
            target = target,
            deltas = deltas,
            environmentWarnings = envWarnings,
            compositeOverheadPct = composite,
            compositeBreakdown = breakdown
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

    fun computeMultiModuleInteraction(
        baseline: BenchmarkSnapshot,
        singles: List<BenchmarkSnapshot>,
        combined: BenchmarkSnapshot
    ): MultiModuleReport {
        val warnings = mutableListOf<String>()
        if (singles.size < 2) {
            warnings += "Pilih minimal 2 snapshot modul tunggal untuk menghitung interaksi multi-modul."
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
            w += "Perangkat berbeda (${a.environment.deviceModel} vs ${b.environment.deviceModel}): angka absolut tidak valid lintas device."
        }
        if (a.environment.buildFingerprint != b.environment.buildFingerprint) {
            w += "ROM/Build fingerprint berubah antara Baseline dan Target."
        }
        if (a.environment.kernelRelease != b.environment.kernelRelease) {
            w += "Kernel berbeda (${a.environment.kernelRelease} vs ${b.environment.kernelRelease}): valid untuk A/B kernel (mis. KSU vs KSU+SuSFS), pastikan ROM & modul identik."
        }
        val tA = a.environment.cpuTempC
        val tB = b.environment.cpuTempC
        if (tA != null && tB != null && abs(tA - tB) >= 6.0) {
            w += "Selisih suhu CPU besar (${"%.1f".format(tA)}C vs ${"%.1f".format(tB)}C): risiko thermal throttling memengaruhi hasil."
        }
        val lA = a.environment.loadAvg1m
        val lB = b.environment.loadAvg1m
        if (lA != null && lB != null && abs(lA - lB) >= 2.0) {
            w += "Beban background CPU (loadavg 1m) berbeda signifikan (${"%.2f".format(lA)} vs ${"%.2f".format(lB)})."
        }
        if (a.openFdsBefore != a.openFdsAfter || b.openFdsBefore != b.openFdsAfter) {
            w += "Peringatan internal: terdeteksi perubahan open FD saat benchmark."
        }
        return w
    }
}
