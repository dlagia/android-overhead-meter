package io.github.dlagia.aom

import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.MetricCatalog
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.OverheadSeverity
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.model.RunQuality
import io.github.dlagia.aom.model.Significance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsEngineTest {

    private fun dummyEnv(
        tempC: Double = 36.0,
        kernel: String = "4.14.186-perf",
        governor: String = "schedutil"
    ) = EnvironmentInfo(
        deviceModel = "rosemary",
        manufacturer = "Xiaomi",
        brand = "Redmi",
        androidVersion = "13",
        apiLevel = 33,
        abi = "arm64-v8a",
        kernelRelease = kernel,
        buildFingerprint = "Redmi/rosemary/rosemary:13/test",
        appUid = 10261,
        rootAvailable = true,
        rootUsed = true,
        rootManager = "KernelSU",
        susfsStatus = "Active / Detected",
        susfsVersion = "v1.5.5",
        zygiskEngine = "ReZygisk",
        lsposedStatus = "None",
        moduleCount = 2,
        enabledModuleCount = 2,
        zygiskModuleCount = 1,
        collectorModuleInstalled = true,
        cpuTempC = tempC,
        loadAvg1m = 0.8,
        batteryPct = 80,
        cpuGovernor = governor,
        hookMarkersInSelfMaps = emptyList()
    )

    private fun snapshot(
        id: String,
        label: String,
        statSus: Double,
        pssKb: Double,
        tempC: Double = 36.0,
        governor: String = "schedutil"
    ): BenchmarkSnapshot {
        val susStats = StatsEngine.computeStats(listOf(statSus - 10, statSus - 5, statSus, statSus + 5, statSus + 10))
        return BenchmarkSnapshot(
            id = id,
            label = label,
            timestampMs = 1000L,
            mode = RunMode.AUTO,
            environment = dummyEnv(tempC = tempC, governor = governor),
            metrics = mapOf(
                "vfs_stat_sus_paths_ns" to MetricMeasurement("vfs_stat_sus_paths_ns", statSus, susStats),
                "mem_self_pss_kb" to MetricMeasurement("mem_self_pss_kb", pssKb)
            ),
            openFdsBefore = 30,
            openFdsAfter = 30,
            warnings = emptyList()
        )
    }

    @Test
    fun computeStatsFiltersNonFiniteAndCalculatesMad() {
        val s = StatsEngine.computeStats(listOf(10.0, Double.NaN, 20.0, Double.POSITIVE_INFINITY, 30.0, 40.0, 50.0))
        assertEquals(5, s.count)
        assertEquals(30.0, s.median, 1e-6)
        assertEquals(10.0, s.mad, 1e-6)
        assertEquals(14.826, s.robustSigma, 1e-3)
    }

    @Test
    fun compareSnapshotsDetectsHighOverheadDiagnosisThermalAndGovernorMismatch() {
        val base = snapshot("a", "Baseline", statSus = 1000.0, pssKb = 40000.0, tempC = 35.0, governor = "schedutil")
        val target = snapshot("b", "SuSFS Heavy", statSus = 1500.0, pssKb = 42000.0, tempC = 43.0, governor = "powersave")

        val report = StatsEngine.compareSnapshots(base, target)
        val susDelta = report.deltas.first { it.spec.key == "vfs_stat_sus_paths_ns" }
        assertEquals(500.0, susDelta.deltaAbs, 1e-6)
        assertEquals(50.0, susDelta.deltaPct!!, 1e-6)
        assertEquals(Significance.SIGNIFICANT, susDelta.significance)
        assertEquals(OverheadSeverity.HIGH, susDelta.severity)
        assertNotNull(report.compositeOverheadPct)
        assertTrue(report.findings.any { it.domain.contains("SuSFS") && it.severity == OverheadSeverity.HIGH })
        assertTrue(report.environmentWarnings.any { it.contains("temperature gap") })
        assertTrue(report.environmentWarnings.any { it.contains("governor mismatch") })
    }

    @Test
    fun zeroBaselineGuardsPercentDivision() {
        val base = snapshot("a", "Zero", statSus = 0.0, pssKb = 0.0)
        val target = snapshot("b", "NonZero", statSus = 100.0, pssKb = 100.0)
        val report = StatsEngine.compareSnapshots(base, target)
        val d = report.deltas.first { it.spec.key == "vfs_stat_sus_paths_ns" }
        assertNull(d.deltaPct)
    }

    @Test
    fun multiModuleInteractionDetectsSuperLinearContention() {
        val base = snapshot("0", "Base", statSus = 1000.0, pssKb = 40000.0)
        val modA = snapshot("1", "ModA", statSus = 1100.0, pssKb = 41000.0)
        val modB = snapshot("2", "ModB", statSus = 1150.0, pssKb = 42000.0)
        val both = snapshot("3", "A+B", statSus = 1400.0, pssKb = 45000.0)

        val multi = StatsEngine.computeMultiModuleInteraction(base, listOf(modA, modB), both)
        val row = multi.rows.first { it.spec.key == "vfs_stat_sus_paths_ns" }
        assertEquals(250.0, row.sumOfSingles, 1e-6)
        assertEquals(400.0, row.combinedDelta, 1e-6)
        assertEquals(150.0, row.interactionDelta, 1e-6)
        assertTrue(row.classification.startsWith("SUPER-LINEAR"))
    }

    @Test
    fun quantizedTimerZeroMadDoesNotExplodeSnr() {
        val baseStats = StatsEngine.computeStats(listOf(2077.0, 2154.0, 2154.0, 2154.0, 2231.0))
        val tickStats = StatsEngine.computeStats(listOf(2154.0, 2231.0, 2231.0, 2231.0, 2308.0))
        val realStats = StatsEngine.computeStats(listOf(2500.0, 2577.0, 2577.0, 2577.0, 2654.0))
        assertEquals(0.0, baseStats.mad, 1e-9)

        val base = BenchmarkSnapshot(
            id = "qb", label = "QuantBase", timestampMs = 1000L, mode = RunMode.AUTO,
            environment = dummyEnv(),
            metrics = mapOf("vfs_stat_existing_ns" to MetricMeasurement("vfs_stat_existing_ns", baseStats.median, baseStats)),
            openFdsBefore = 154, openFdsAfter = 161, warnings = emptyList()
        )
        val tick = base.copy(
            id = "qt", label = "QuantTick",
            metrics = mapOf("vfs_stat_existing_ns" to MetricMeasurement("vfs_stat_existing_ns", tickStats.median, tickStats)),
            openFdsBefore = 157, openFdsAfter = 157
        )
        val real = base.copy(
            id = "qr", label = "QuantReal",
            metrics = mapOf("vfs_stat_existing_ns" to MetricMeasurement("vfs_stat_existing_ns", realStats.median, realStats)),
            openFdsBefore = 157, openFdsAfter = 180
        )

        val tickReport = StatsEngine.compareSnapshots(base, tick)
        val tickDelta = tickReport.deltas.first { it.spec.key == "vfs_stat_existing_ns" }
        assertTrue(tickDelta.snr!! < 2.0)
        assertTrue(tickDelta.significance != Significance.SIGNIFICANT)
        assertTrue(tickReport.environmentWarnings.none { it.contains("file descriptor") })

        val realReport = StatsEngine.compareSnapshots(base, real)
        val realDelta = realReport.deltas.first { it.spec.key == "vfs_stat_existing_ns" }
        assertEquals(Significance.SIGNIFICANT, realDelta.significance)
        assertTrue(realReport.environmentWarnings.any { it.contains("file descriptor") })
    }

    @Test
    fun assessRunQualityClassifiesCleanFairAndNoisyRuns() {
        val clean = snapshot("c", "Clean", statSus = 1200.0, pssKb = 40000.0, tempC = 36.0)
        val qClean = StatsEngine.assessRunQuality(clean)
        assertEquals(RunQuality.CLEAN, qClean.quality)
        assertEquals(100, qClean.score)
        assertTrue(qClean.reasons.isEmpty())

        val noisy = clean.copy(
            id = "n",
            label = "Noisy",
            environment = clean.environment.copy(cpuTempC = 53.0, loadAvg1m = 11.4, rootUsed = false),
            metrics = clean.metrics + ("cpu_involuntary_csw" to MetricMeasurement("cpu_involuntary_csw", 294.0))
        )
        val qNoisy = StatsEngine.assessRunQuality(noisy)
        assertEquals(RunQuality.NOISY, qNoisy.quality)
        assertTrue(qNoisy.score < 55)
        assertTrue(qNoisy.reasons.any { it.contains("53.0C") })
        assertTrue(qNoisy.reasons.any { it.contains("11.40") })
        assertTrue(qNoisy.reasons.any { it.contains("294") })
        assertTrue(qNoisy.reasons.any { it.contains("Non-Root") })
    }

    @Test
    fun compareSnapshotsWarnsOnCswGapEntryCountMismatchAndMountModeChange() {
        val base = snapshot("a", "NoMount", statSus = 1200.0, pssKb = 40000.0).let {
            it.copy(
                environment = it.environment.copy(mountMode = "NoMount (Active)"),
                metrics = it.metrics + mapOf(
                    "cpu_involuntary_csw" to MetricMeasurement("cpu_involuntary_csw", 23.0),
                    "vfs_getdents64_ns" to MetricMeasurement("vfs_getdents64_ns", 188520.0, detail = "dir=/system/fonts, entries=222")
                )
            )
        }
        val target = snapshot("b", "OverlayFS", statSus = 2400.0, pssKb = 41000.0).let {
            it.copy(
                environment = it.environment.copy(mountMode = "OverlayFS (19 mounts)"),
                metrics = it.metrics + mapOf(
                    "cpu_involuntary_csw" to MetricMeasurement("cpu_involuntary_csw", 294.0),
                    "vfs_getdents64_ns" to MetricMeasurement("vfs_getdents64_ns", 108788.0, detail = "dir=/system/fonts, entries=210")
                )
            )
        }
        val report = StatsEngine.compareSnapshots(base, target)
        assertTrue(report.environmentWarnings.any { it.contains("CPU preemption gap") })
        assertTrue(report.environmentWarnings.any { it.contains("222 vs 210") })
        assertTrue(report.environmentWarnings.any { it.contains("Mount mode changed") })
        val summary = StatsEngine.summarizeComparisonPlain(report)
        assertTrue(summary.isNotBlank())
    }

    @Test
    fun friendlyUnitFormattingScalesCorrectlyAndHandlesNonFinite() {
        assertEquals("188,520 ns (0.19 ms)", MetricCatalog.formatValueWithFriendlyUnit(188520.0, "ns"))
        assertEquals("2,903.6 ns (2.90 us)", MetricCatalog.formatValueWithFriendlyUnit(2903.62, "ns"))
        assertEquals("93.23 ns", MetricCatalog.formatValueWithFriendlyUnit(93.23, "ns"))
        assertEquals("6,999.2 us (7.00 ms)", MetricCatalog.formatValueWithFriendlyUnit(6999.19, "us"))
        assertEquals("67,680 ms (67.68 s)", MetricCatalog.formatValueWithFriendlyUnit(67680.0, "ms"))
        assertEquals("290,992 KB (284.2 MB)", MetricCatalog.formatValueWithFriendlyUnit(290992.0, "KB"))
        assertEquals("1.001x", MetricCatalog.formatValueWithFriendlyUnit(1.00081, "x"))
        assertEquals("N/A", MetricCatalog.formatValueWithFriendlyUnit(Double.NaN, "ns"))
        assertEquals("N/A", MetricCatalog.formatValueWithFriendlyUnit(Double.POSITIVE_INFINITY, "us"))
    }

    @Test
    fun assessRunQualityUniversalRubricHandlesDStateCoreCountsAndPowersave() {
        val base = snapshot("u", "MTK Idle", statSus = 1200.0, pssKb = 40000.0, tempC = 38.0)

        // MediaTek / Exynos / Unisoc idle: high D-state 1m load, but RunQ=1/8 and low csw -> 100/100 CLEAN + info note
        val mtkDState = base.copy(
            environment = base.environment.copy(loadAvg1m = 27.42, runnableTasks = 1, cpuCores = 8),
            metrics = base.metrics + ("cpu_involuntary_csw" to MetricMeasurement("cpu_involuntary_csw", 52.0))
        )
        val qMtk = StatsEngine.assessRunQuality(mtkDState)
        assertEquals(RunQuality.CLEAN, qMtk.quality)
        assertEquals(100, qMtk.score)
        assertTrue(qMtk.reasons.isEmpty())
        assertTrue(qMtk.notes.any { it.contains("D-state") })

        // SoC-agnostic parity: RunQ=6/8 gets identical -20 on both Snapdragon (low load1m) and MediaTek (high D-state load1m)
        val snapBusy6 = base.copy(
            environment = base.environment.copy(loadAvg1m = 2.5, runnableTasks = 6, cpuCores = 8)
        )
        val mtkBusy6 = base.copy(
            environment = base.environment.copy(loadAvg1m = 27.7, runnableTasks = 6, cpuCores = 8)
        )
        assertEquals(80, StatsEngine.assessRunQuality(snapBusy6).score)
        assertEquals(80, StatsEngine.assessRunQuality(mtkBusy6).score)

        // Saturated 8-core CPU (RunQ=8/8, >= 100% cores) -> -35 (65/100 FAIR) regardless of load1m
        val busy8 = base.copy(
            environment = base.environment.copy(loadAvg1m = 3.0, runnableTasks = 8, cpuCores = 8)
        )
        val qBusy8 = StatsEngine.assessRunQuality(busy8)
        assertEquals(65, qBusy8.score)
        assertEquals(RunQuality.FAIR, qBusy8.quality)
        assertTrue(qBusy8.reasons.any { it.contains("RunQ=8/8") })

        // 4-core SoC: RunQ=3/4 -> -20 even with D-state load1m, RunQ=4/4 -> -35
        val busy4 = base.copy(
            environment = base.environment.copy(loadAvg1m = 20.0, runnableTasks = 3, cpuCores = 4)
        )
        val qBusy4 = StatsEngine.assessRunQuality(busy4)
        assertEquals(80, qBusy4.score)
        assertTrue(qBusy4.reasons.any { it.contains("RunQ=3/4") })
        val sat4 = base.copy(
            environment = base.environment.copy(loadAvg1m = 2.0, runnableTasks = 4, cpuCores = 4)
        )
        assertEquals(65, StatsEngine.assessRunQuality(sat4).score)

        // Powersave governor deducts -15 (85/100)
        val powersave = base.copy(
            environment = base.environment.copy(cpuGovernor = "powersave", runnableTasks = 1, cpuCores = 8)
        )
        val qPs = StatsEngine.assessRunQuality(powersave)
        assertEquals(85, qPs.score)
        assertTrue(qPs.reasons.any { it.contains("Powersave") })
    }
}
