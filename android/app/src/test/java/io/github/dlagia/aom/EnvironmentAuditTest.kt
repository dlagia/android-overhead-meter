package io.github.dlagia.aom

import io.github.dlagia.aom.collector.EnvironmentAudit
import io.github.dlagia.aom.model.PreCheckStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvironmentAuditTest {

    @Test
    fun parseRootPreCheckOutputSkipsNegativeAndZeroThermalZones() {
        val output = """
            UID=0
            LOAD=1.42 1.25 1.10 1/812 24311
            GOV=schedutil
            TEMP_CAND=-274000
            TEMP_CAND=0
            TEMP_CAND=37800
            TEMP_CAND=49000
        """.trimIndent()

        val parsed = EnvironmentAudit.parseRootPreCheckOutput(output)
        assertTrue(parsed.rootGranted)
        assertEquals(1.42, parsed.loadAvg1m!!, 1e-6)
        assertEquals(1, parsed.runnableTasks)
        assertEquals("schedutil", parsed.cpuGovernor)
        assertEquals(37.8, parsed.cpuTempC!!, 1e-6)
    }

    @Test
    fun parseRootPreCheckOutputRejectsNonZeroUid() {
        val output = """
            UID=2000
            LOAD=
            GOV=
            TEMP_CAND=invalid
        """.trimIndent()

        val parsed = EnvironmentAudit.parseRootPreCheckOutput(output)
        assertFalse(parsed.rootGranted)
        assertNull(parsed.loadAvg1m)
        assertNull(parsed.cpuGovernor)
        assertNull(parsed.cpuTempC)
    }

    @Test
    fun evaluatePreCheckReportsUnverifiedWhenSensorsBlockedBySelinux() {
        val res = EnvironmentAudit.evaluatePreCheck(
            rootHint = false,
            rootRequested = false,
            rootUsed = false,
            cpuTempC = null,
            loadAvg1m = null,
            batteryPct = 85,
            cpuGovernor = null
        )

        assertEquals(PreCheckStatus.UNVERIFIED, res.status)
        assertFalse(res.readyForBenchmark)
        assertTrue(res.advice.contains("SELinux", ignoreCase = true))
    }

    @Test
    fun evaluatePreCheckReportsRootDeniedWhenRootRequestedButFailed() {
        val res = EnvironmentAudit.evaluatePreCheck(
            rootHint = false,
            rootRequested = true,
            rootUsed = false,
            cpuTempC = null,
            loadAvg1m = null,
            batteryPct = 70,
            cpuGovernor = null
        )

        assertEquals(PreCheckStatus.UNVERIFIED, res.status)
        assertFalse(res.rootUsed)
        assertTrue(res.rootRequested)
        assertTrue(res.advice.contains("denied", ignoreCase = true))
    }

    @Test
    fun evaluatePreCheckReportsReadyWhenRootSensorsCoolAndIdle() {
        val res = EnvironmentAudit.evaluatePreCheck(
            rootHint = false,
            rootRequested = true,
            rootUsed = true,
            cpuTempC = 36.2,
            loadAvg1m = 1.15,
            batteryPct = 78,
            cpuGovernor = "schedutil"
        )

        assertEquals(PreCheckStatus.READY, res.status)
        assertTrue(res.readyForBenchmark)
        assertTrue(res.rootAvailable)
        assertTrue(res.rootUsed)
    }

    @Test
    fun evaluatePreCheckReportsCautionWhenHotOrBusyOrPowersave() {
        val res = EnvironmentAudit.evaluatePreCheck(
            rootHint = true,
            rootRequested = true,
            rootUsed = true,
            cpuTempC = 48.5,
            loadAvg1m = 5.4,
            batteryPct = 15,
            cpuGovernor = "powersave"
        )

        assertEquals(PreCheckStatus.CAUTION, res.status)
        assertFalse(res.readyForBenchmark)
        assertTrue(res.advice.contains("CPU hot"))
        assertTrue(res.advice.contains("High load"))
        assertTrue(res.advice.contains("Low battery"))
        assertTrue(res.advice.contains("Powersave"))
    }

    @Test
    fun classifyMountModeIdentifiesMetamodulesAndSeparatesStockRomOverlays() {
        assertEquals(
            "NoMount (0 mod overlay, 19 ROM stock)",
            EnvironmentAudit.classifyMountMode("nomount", "KernelSU", true, 0, 19)
        )
        assertEquals(
            "NoMount (Active)",
            EnvironmentAudit.classifyMountMode("nomount", "KernelSU", true, 0, 0)
        )
        assertEquals(
            "Meta-OverlayFS (4 mod overlay, 19 ROM stock)",
            EnvironmentAudit.classifyMountMode("meta-overlayfs", "KernelSU", false, 4, 19)
        )
        assertEquals(
            "Meta-Hybrid (2 mod overlay)",
            EnvironmentAudit.classifyMountMode("meta-hybrid", "KernelSU-Next", false, 2, 0)
        )
        assertEquals(
            "Magic Mount (magic_mount_rs) (0 mod overlay, 12 ROM stock)",
            EnvironmentAudit.classifyMountMode("magic_mount_rs", "KernelSU", false, 0, 12)
        )
        assertEquals(
            "Mountify (3 mod overlay)",
            EnvironmentAudit.classifyMountMode("mountify", "APatch", false, 3, 0)
        )
        assertEquals(
            "Metamodule (custom_vfs_meta) (1 mod overlay)",
            EnvironmentAudit.classifyMountMode("custom_vfs_meta", "KernelSU", false, 1, 0)
        )
        assertEquals(
            "Magisk Magic Mount (0 mod overlay, 19 ROM stock)",
            EnvironmentAudit.classifyMountMode(null, "Magisk", false, 0, 19)
        )
    }

    @Test
    fun evaluatePreCheckHandlesVendorDStateLoadAndCoreNormalizedRunQueue() {
        // MediaTek / Exynos / Unisoc idle device: high D-state loadavg, but only 1/8 core runnable
        val mtkIdle = EnvironmentAudit.evaluatePreCheck(
            rootHint = true,
            rootRequested = true,
            rootUsed = true,
            cpuTempC = 39.5,
            loadAvg1m = 27.42,
            batteryPct = 80,
            cpuGovernor = "schedutil",
            runnableTasks = 1,
            cpuCores = 8
        )
        assertEquals(PreCheckStatus.READY, mtkIdle.status)
        assertTrue(mtkIdle.readyForBenchmark)
        assertTrue(mtkIdle.advice.contains("D-state"))

        // 4-core SoC with 3/4 runnable threads -> CAUTION
        val quadBusy = EnvironmentAudit.evaluatePreCheck(
            rootHint = true,
            rootRequested = true,
            rootUsed = true,
            cpuTempC = 36.0,
            loadAvg1m = 3.2,
            batteryPct = 75,
            cpuGovernor = "schedutil",
            runnableTasks = 3,
            cpuCores = 4
        )
        assertEquals(PreCheckStatus.CAUTION, quadBusy.status)
        assertTrue(quadBusy.advice.contains("RunQ 3/4"))

        // 10-core SoC with 4/10 runnable threads (< ceil(10*0.5)=5) -> READY
        val decaIdle = EnvironmentAudit.evaluatePreCheck(
            rootHint = true,
            rootRequested = true,
            rootUsed = true,
            cpuTempC = 36.0,
            loadAvg1m = 2.1,
            batteryPct = 75,
            cpuGovernor = "schedutil",
            runnableTasks = 4,
            cpuCores = 10
        )
        assertEquals(PreCheckStatus.READY, decaIdle.status)
    }

    @Test
    fun parseRootPreCheckOutputComputesMedianRunQAcrossMultipleSamples() {
        val output = """
            LOAD=27.55 22.28 11.26 2/3653 9137
            LOAD=27.55 22.28 11.26 8/3654 9139
            LOAD=27.55 22.28 11.26 2/3653 9147
            LOAD=27.55 22.28 11.26 1/3653 9148
            LOAD=27.58 22.29 11.27 8/3653 9149
            UID=0
            GOV=schedutil
            TEMP_CAND=40829
        """.trimIndent()

        val parsed = EnvironmentAudit.parseRootPreCheckOutput(output)
        assertTrue(parsed.rootGranted)
        assertEquals(2, parsed.runnableTasks)
        assertEquals(27.58, parsed.loadAvg1m!!, 1e-6)
        assertEquals("schedutil", parsed.cpuGovernor)
        assertEquals(40.829, parsed.cpuTempC!!, 1e-6)
    }

    @Test
    fun isPermissionDeniedErrorDetectsSelinuxAndPosixDenialsOnly() {
        assertTrue(EnvironmentAudit.isPermissionDeniedError(SecurityException("denied")))
        assertTrue(
            EnvironmentAudit.isPermissionDeniedError(
                java.io.FileNotFoundException("/sys/class/thermal/thermal_zone0/type: open failed: EACCES (Permission denied)")
            )
        )
        assertTrue(
            EnvironmentAudit.isPermissionDeniedError(
                RuntimeException("wrapper", java.io.IOException("Operation not permitted (EPERM)"))
            )
        )
        assertFalse(
            EnvironmentAudit.isPermissionDeniedError(
                java.io.FileNotFoundException("/sys/class/thermal/thermal_zone0/type: open failed: ENOENT (No such file or directory)")
            )
        )
    }
}
