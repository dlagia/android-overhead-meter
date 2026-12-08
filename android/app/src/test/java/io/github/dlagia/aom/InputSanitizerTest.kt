package io.github.dlagia.aom

import io.github.dlagia.aom.collector.BenchmarkRunner
import io.github.dlagia.aom.collector.CommandResult
import io.github.dlagia.aom.collector.SafeSuExecutor
import io.github.dlagia.aom.model.RunMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class InputSanitizerTest {

    @Test
    fun acceptsValidAndroidComponentsAndRejectsShellInjection() {
        assertTrue(SafeSuExecutor.isValidComponent("com.android.settings/.Settings"))
        assertTrue(SafeSuExecutor.isValidComponent("io.github.dlagia.aom/io.github.dlagia.aom.ui.MainActivity"))
        assertTrue(SafeSuExecutor.isValidPackage("com.android.settings"))

        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/.Settings; rm -rf /"))
        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/.Settings && id"))
        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/\$(whoami)"))
        assertFalse(SafeSuExecutor.isValidComponent("no_slash_component"))
        assertFalse(SafeSuExecutor.isValidPackage("pkg;id"))
    }

    @Test
    fun coldStartValidationRejectsSelfPackageAndInvalidTargets() {
        assertNull(
            BenchmarkRunner.validateColdStartTarget(
                "com.android.settings/.Settings",
                "io.github.dlagia.aom"
            )
        )
        assertNull(
            BenchmarkRunner.validateColdStartTarget(
                "com.android.settings/.SubSettings\$Inner",
                "io.github.dlagia.aom"
            )
        )
        assertFalse(SafeSuExecutor.isValidComponent("com.android.settings/'bad'"))
        assertNotNull(
            BenchmarkRunner.validateColdStartTarget(
                "io.github.dlagia.aom/.ui.MainActivity",
                "io.github.dlagia.aom"
            )
        )
        assertNotNull(
            BenchmarkRunner.validateColdStartTarget(
                "bad;cmd/.Act",
                "io.github.dlagia.aom"
            )
        )
        for (mode in RunMode.entries) {
            assertTrue(mode.summary.isNotBlank())
        }
    }

    @Test
    fun safeSuExecutorInterruptPreservesFlagAndCleansUpReaderThreads() {
        val started = CountDownLatch(1)
        val resultRef = AtomicReference<CommandResult>()
        val flagPreserved = AtomicBoolean(false)
        val elapsedMs = AtomicReference<Long>(0L)

        val worker = thread(start = true, name = "test-su-interrupt") {
            val t0 = System.nanoTime()
            started.countDown()
            val res = SafeSuExecutor.runLocal(listOf("sleep", "5"), timeoutMs = 5000L)
            elapsedMs.set((System.nanoTime() - t0) / 1_000_000L)
            flagPreserved.set(Thread.currentThread().isInterrupted)
            // Clear before thread exits
            Thread.interrupted()
            resultRef.set(res)
        }

        assertTrue(started.await(2, TimeUnit.SECONDS))
        Thread.sleep(150L)
        worker.interrupt()
        worker.join(3000L)
        assertFalse("Worker thread should exit promptly after interrupt", worker.isAlive)

        val res = resultRef.get()
        assertNotNull(res)
        assertEquals("interrupted", res.stderr)
        assertFalse(res.ok)
        assertTrue("Interrupt flag must remain preserved after finally joins reader threads", flagPreserved.get())
        assertTrue("Expected prompt abort (<2500ms), got ${elapsedMs.get()}ms", elapsedMs.get() < 2500L)

        val lingeringReaders = Thread.getAllStackTraces().keys.filter {
            it.isAlive && (it.name == "aom-stdout" || it.name == "aom-stderr")
        }
        assertTrue("Reader threads leaked after interrupt: $lingeringReaders", lingeringReaders.isEmpty())
    }

    @Test
    fun fdGrowthCheckIgnoresTransientProcessChurnAndFlagsRealLeaks() {
        val tol = BenchmarkRunner.NATIVE_PROBE_FD_TRANSIENT_TOLERANCE
        // Invalid counts (-1) or shrinking counts must never warn
        assertFalse(BenchmarkRunner.isFdGrowthSuspicious(-1, 200, tol))
        assertFalse(BenchmarkRunner.isFdGrowthSuspicious(160, -1, tol))
        assertFalse(BenchmarkRunner.isFdGrowthSuspicious(165, 126, tol))
        // Transient UI/RenderThread churn (+3, +8) within tolerance must not false-positive
        assertFalse(BenchmarkRunner.isFdGrowthSuspicious(160, 163, tol))
        assertFalse(BenchmarkRunner.isFdGrowthSuspicious(160, 160 + tol, tol))
        // Real FD leak beyond tolerance must still be flagged
        assertTrue(BenchmarkRunner.isFdGrowthSuspicious(160, 160 + tol + 1, tol))
        assertTrue(BenchmarkRunner.isFdGrowthSuspicious(160, 250, tol))
        // Overflow safety
        assertFalse(BenchmarkRunner.isFdGrowthSuspicious(Int.MAX_VALUE, Int.MAX_VALUE, tol))
    }
}
