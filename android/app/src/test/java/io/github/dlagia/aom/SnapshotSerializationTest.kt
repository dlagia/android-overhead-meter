package io.github.dlagia.aom

import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.model.SampleStats
import io.github.dlagia.aom.storage.SnapshotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SnapshotSerializationTest {

    @Test
    fun roundTripPreservesAllFieldsAndNullables() {
        val snap = BenchmarkSnapshot(
            id = "snap-001",
            label = "KSU + SuSFS v1.5.5",
            timestampMs = 1765000000000L,
            mode = RunMode.ROOT_FULL,
            environment = EnvironmentInfo(
                deviceModel = "rosemary",
                manufacturer = "Xiaomi",
                brand = "Redmi",
                androidVersion = "13",
                apiLevel = 33,
                abi = "arm64-v8a",
                kernelRelease = "4.14.186-perf",
                buildFingerprint = "fp/test",
                appUid = 10261,
                rootAvailable = true,
                rootUsed = true,
                rootManager = "KernelSU",
                susfsStatus = "Active",
                susfsVersion = "v1.5.5",
                zygiskEngine = "ReZygisk",
                lsposedStatus = "LSPosed",
                mountMode = "NoMount (Active)",
                moduleCount = 5,
                enabledModuleCount = 4,
                zygiskModuleCount = 2,
                collectorModuleInstalled = true,
                cpuTempC = 37.5,
                loadAvg1m = null,
                runnableTasks = 1,
                cpuCores = 8,
                batteryPct = 78,
                cpuGovernor = "schedutil",
                hookMarkersInSelfMaps = listOf("rezygisk")
            ),
            metrics = mapOf(
                "vfs_stat_sus_paths_ns" to MetricMeasurement(
                    key = "vfs_stat_sus_paths_ns",
                    value = 1420.5,
                    stats = SampleStats(count = 400, median = 1420.5, p95 = 1600.0, mad = 40.0, robustSigma = 59.304),
                    detail = "UID=10261"
                )
            ),
            openFdsBefore = 32,
            openFdsAfter = 32,
            warnings = listOf("test warning")
        )

        val json = SnapshotStore.toJson(snap)
        val restored = SnapshotStore.fromJson(json)

        assertEquals(snap.id, restored.id)
        assertEquals(snap.label, restored.label)
        assertEquals(snap.mode, restored.mode)
        assertEquals(snap.environment.susfsVersion, restored.environment.susfsVersion)
        assertEquals("NoMount (Active)", restored.environment.mountMode)
        assertEquals(37.5, restored.environment.cpuTempC!!, 1e-6)
        assertNull(restored.environment.loadAvg1m)
        assertEquals(1, restored.environment.runnableTasks)
        assertEquals(8, restored.environment.cpuCores)
        assertEquals("schedutil", restored.environment.cpuGovernor)
        assertEquals(listOf("rezygisk"), restored.environment.hookMarkersInSelfMaps)
        assertEquals(1420.5, restored.metrics["vfs_stat_sus_paths_ns"]!!.value, 1e-6)
        assertEquals(400, restored.metrics["vfs_stat_sus_paths_ns"]!!.stats!!.count)
        assertEquals(snap.warnings, restored.warnings)
    }

    @Test
    fun serializationGuardsNonFiniteNumbersAndLegacyJsonMissingMountMode() {
        val snap = BenchmarkSnapshot(
            id = "snap-nan",
            label = "NaN Guard",
            timestampMs = 1765000000000L,
            mode = RunMode.NON_ROOT_ONLY,
            environment = EnvironmentInfo(
                deviceModel = "test",
                manufacturer = "test",
                brand = "test",
                androidVersion = "14",
                apiLevel = 34,
                abi = "arm64-v8a",
                kernelRelease = "5.10",
                buildFingerprint = "fp",
                appUid = 10100,
                rootAvailable = false,
                rootUsed = false,
                rootManager = "None / Non-Root",
                susfsStatus = "Not checked (Non-Root)",
                susfsVersion = "N/A",
                zygiskEngine = "Not checked (Non-Root)",
                lsposedStatus = "Not checked (Non-Root)",
                moduleCount = 0,
                enabledModuleCount = 0,
                zygiskModuleCount = 0,
                collectorModuleInstalled = false,
                cpuTempC = Double.NaN,
                loadAvg1m = Double.POSITIVE_INFINITY,
                batteryPct = 50,
                cpuGovernor = "schedutil",
                hookMarkersInSelfMaps = emptyList()
            ),
            metrics = mapOf(
                "vfs_stat_existing_ns" to MetricMeasurement(
                    key = "vfs_stat_existing_ns",
                    value = Double.NaN,
                    stats = SampleStats(count = 1, median = Double.NaN, p95 = Double.POSITIVE_INFINITY)
                )
            ),
            openFdsBefore = 10,
            openFdsAfter = 10,
            warnings = emptyList()
        )
        val json = SnapshotStore.toJson(snap)
        json.getJSONObject("environment").remove("mountMode")
        json.getJSONObject("environment").remove("runnableTasks")
        json.getJSONObject("environment").remove("cpuCores")
        val restored = SnapshotStore.fromJson(json)
        assertNull(restored.environment.cpuTempC)
        assertNull(restored.environment.loadAvg1m)
        assertNull(restored.environment.runnableTasks)
        assertEquals(0, restored.environment.cpuCores)
        assertEquals("Not checked (Non-Root)", restored.environment.mountMode)
        assertEquals(0.0, restored.metrics["vfs_stat_existing_ns"]!!.value, 1e-6)
    }
}
