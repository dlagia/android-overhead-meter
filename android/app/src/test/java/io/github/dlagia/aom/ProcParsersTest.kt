package io.github.dlagia.aom

import io.github.dlagia.aom.collector.ProcParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProcParsersTest {

    @Test
    fun parseMemInfoExtractsKernelSlabFields() {
        val sample = """
            MemTotal:        5842100 kB
            MemFree:          312000 kB
            MemAvailable:    2450120 kB
            Slab:             318420 kB
            SReclaimable:     142100 kB
            SUnreclaim:       176320 kB
            KernelStack:       48120 kB
            PageTables:        62400 kB
        """.trimIndent()

        val parsed = ProcParsers.parseMemInfo(sample)
        assertEquals(5842100L, parsed.memTotalKb)
        assertEquals(2450120L, parsed.memAvailableKb)
        assertEquals(318420L, parsed.slabKb)
        assertEquals(142100L, parsed.sReclaimableKb)
        assertEquals(176320L, parsed.sUnreclaimKb)
        assertEquals(62400L, parsed.pageTablesKb)
    }

    @Test
    fun parseSmapsSumsMultipleVmaBlocksForLinux414() {
        val smaps = """
            7f0000-7f1000 r-xp 00000000 00:00 0 /system/lib64/libc.so
            Size:                128 kB
            Rss:                  64 kB
            Pss:                  12 kB
            Private_Clean:         4 kB
            Private_Dirty:         8 kB
            SwapPss:               0 kB
            7f2000-7f4000 rw-p 00000000 00:00 0 [anon:zygisk]
            Rss:                 100 kB
            Pss:                 100 kB
            Private_Clean:         0 kB
            Private_Dirty:       100 kB
            SwapPss:              16 kB
        """.trimIndent()

        val parsed = ProcParsers.parseSmapsOrRollup(smaps)
        assertEquals(164L, parsed.rssKb)
        assertEquals(112L, parsed.pssKb)
        assertEquals(108L, parsed.privateDirtyKb)
        assertEquals(4L, parsed.privateCleanKb)
        assertEquals(16L, parsed.swapPssKb)
    }

    @Test
    fun parseAmStartAndBootSnapshotAndThermal() {
        val amOut = """
            Starting: Intent { cmp=com.android.settings/.Settings }
            Status: ok
            LaunchState: COLD
            Activity: com.android.settings/.Settings
            TotalTime: 482
            WaitTime: 495
            Complete
        """.trimIndent()
        assertEquals(482.0, ProcParsers.parseAmStartTotalTimeMs(amOut)!!, 1e-6)

        assertEquals(38.5, ProcParsers.parseThermalMilliC("38500")!!, 1e-6)
        assertEquals(41.2, ProcParsers.parseThermalMilliC("41.2")!!, 1e-6)
        assertNull(ProcParsers.parseThermalMilliC("-5000"))

        val bootJson = """
            {"post_fs_data_ms": 6210, "service_ms": 12450, "boot_completed_ms": 23890, "root_manager": "KernelSU", "susfs_version": "v1.5.5", "zygisk_engine": "ReZygisk", "mount_mode": "NoMount (Active)", "module_count": 4}
        """.trimIndent()
        val boot = ProcParsers.parseBootSnapshotJson(bootJson)
        assertNotNull(boot)
        assertEquals(6210.0, boot!!.postFsDataMs!!, 1e-6)
        assertEquals(23890.0, boot.bootCompletedMs!!, 1e-6)
        assertEquals("KernelSU", boot.rootManager)
        assertEquals("ReZygisk", boot.zygiskEngine)
        assertEquals("NoMount (Active)", boot.mountMode)
        assertEquals(4, boot.moduleCount)

        val propOut = "[ro.boottime.init]: [1200000000]\n[ro.boottime.zygote]: [8500000000]"
        assertEquals(8500.0, ProcParsers.parseBootTimePropsMs(propOut)!!, 1e-6)
    }

    @Test
    fun classifyOverlayMountsSeparatesModuleFromStockRomOverlays() {
        val mounts = """
            overlay /product/app overlay ro,seclabel,relatime,lowerdir=/mnt/vendor/mi_ext/product/app/:/product/app 0 0
            overlay /system/framework overlay ro,seclabel,relatime,lowerdir=/product/pangu/system/framework/:/system/framework 0 0
            overlay /my_product/app overlay ro,relatime,lowerdir=/my_product/app:/system/app 0 0
            KSU /system/bin overlay ro,relatime,lowerdir=/data/adb/modules/foo/system/bin:/system/bin 0 0
            mountify /system/etc overlay ro,relatime,lowerdir=/dev/mountify/etc:/system/etc 0 0
            overlay /vendor/etc overlay ro,relatime,lowerdir=/data/adb/modules/bar/vendor/etc:/vendor/etc 0 0
            /dev/block/dm-0 /system ext4 ro,seclabel,relatime 0 0
        """.trimIndent()

        val breakdown = ProcParsers.classifyOverlayMounts(mounts)
        assertEquals(3, breakdown.moduleOverlayCount)
        assertEquals(3, breakdown.stockRomOverlayCount)
        assertEquals(6, breakdown.totalOverlayCount)
    }

    @Test
    fun parseLoadAvgExtractsLoad1mAndRunnableTasks() {
        val mtk = ProcParsers.parseLoadAvg("27.42 27.08 27.27 1/3507 13282")
        assertNotNull(mtk)
        assertEquals(27.42, mtk!!.load1m, 1e-6)
        assertEquals(1, mtk.runnableTasks)
        assertEquals(3507, mtk.totalTasks)

        val partial = ProcParsers.parseLoadAvg("1.25")
        assertNotNull(partial)
        assertEquals(1.25, partial!!.load1m, 1e-6)
        assertNull(partial.runnableTasks)

        assertNull(ProcParsers.parseLoadAvg("-1.0 0.0 0.0 1/100 1"))
        assertNull(ProcParsers.parseLoadAvg("invalid"))
    }
}
