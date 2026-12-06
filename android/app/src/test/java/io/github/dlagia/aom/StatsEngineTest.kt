package io.github.dlagia.aom

import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.OverheadSeverity
import io.github.dlagia.aom.model.RunMode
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
}
