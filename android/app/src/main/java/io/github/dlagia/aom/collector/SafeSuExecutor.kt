package io.github.dlagia.aom.collector

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

data class CommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false
) {
    val ok: Boolean get() = !timedOut && exitCode == 0
}

/**
 * Safe one-shot root command executor:
 * - No persistent background root daemon (zero observer effect when idle).
 * - Strict wall-clock timeout + forcible cleanup (zero zombie processes).
 * - Concurrent bounded stream draining with atomic visibility (zero pipe deadlock, zero OOM, zero FD leaks).
 */
object SafeSuExecutor {
    private const val MAX_OUTPUT_BYTES = 2 * 1024 * 1024
    private val COMPONENT_REGEX = Regex("^[a-zA-Z0-9._]+/[a-zA-Z0-9._$]+$")
    private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")
    private val SU_CANDIDATE_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/vendor/bin/su"
    )

    fun isValidComponent(component: String): Boolean = COMPONENT_REGEX.matches(component)

    fun isValidPackage(pkg: String): Boolean = PACKAGE_REGEX.matches(pkg)

    /**
     * Non-invasive check for su binary presence (never triggers a Superuser prompt).
     */
    fun hasSuBinaryHint(): Boolean {
        if (SU_CANDIDATE_PATHS.any { File(it).exists() }) return true
        val pathEnv = System.getenv("PATH") ?: return false
        return pathEnv.split(':').any { dir ->
            dir.isNotBlank() && File(dir, "su").exists()
        }
    }

    fun isRootAvailable(timeoutMs: Long = 3500L): Boolean {
        val res = runSu("id -u", timeoutMs)
        return res.ok && res.stdout.trim() == "0"
    }

    fun runSu(command: String, timeoutMs: Long = 6000L): CommandResult {
        return runProcess(listOf("su", "-c", command), timeoutMs)
    }

    fun runLocal(args: List<String>, timeoutMs: Long = 4000L): CommandResult {
        return runProcess(args, timeoutMs)
    }

    private fun runProcess(cmd: List<String>, timeoutMs: Long): CommandResult {
        var process: Process? = null
        var outThread: Thread? = null
        var errThread: Thread? = null
        var interrupted = false
        return try {
            val proc = ProcessBuilder(cmd).start()
            process = proc
            runCatching { proc.outputStream.close() }

            val stdoutRef = AtomicReference("")
            val stderrRef = AtomicReference("")

            val stdoutWorker = thread(start = true, isDaemon = true, name = "aom-stdout") {
                stdoutRef.set(readBounded(proc.inputStream, MAX_OUTPUT_BYTES))
            }
            val stderrWorker = thread(start = true, isDaemon = true, name = "aom-stderr") {
                stderrRef.set(readBounded(proc.errorStream, MAX_OUTPUT_BYTES / 4))
            }
            outThread = stdoutWorker
            errThread = stderrWorker

            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                // Close pipes before joining so blocked reader threads exit immediately.
                runCatching { proc.inputStream.close() }
                runCatching { proc.errorStream.close() }
            }

            stdoutWorker.join(1000L)
            stderrWorker.join(1000L)

            val code = if (finished) proc.exitValue() else -1
            CommandResult(
                exitCode = code,
                stdout = stdoutRef.get(),
                stderr = stderrRef.get(),
                timedOut = !finished
            )
        } catch (_: InterruptedException) {
            // Defer restoring the interrupt flag until finally finishes joining reader threads.
            interrupted = true
            CommandResult(
                exitCode = -1,
                stdout = "",
                stderr = "interrupted",
                timedOut = false
            )
        } catch (e: Exception) {
            CommandResult(
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: "exec error",
                timedOut = false
            )
        } finally {
            process?.let { proc ->
                if (proc.isAlive) {
                    proc.destroyForcibly()
                }
                runCatching { proc.inputStream.close() }
                runCatching { proc.errorStream.close() }
                runCatching { proc.outputStream.close() }
            }
            // Join reader threads while un-interrupted so cleanup actually completes without leaking threads.
            for (t in listOf(outThread, errThread)) {
                if (t != null && t.isAlive) {
                    try {
                        t.join(500L)
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): String {
        val hardDrainLimit = maxBytes * 2
        return try {
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var captured = 0
                var drained = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    drained += n
                    val remaining = maxBytes - captured
                    if (remaining > 0) {
                        val toWrite = minOf(n, remaining)
                        out.write(buf, 0, toWrite)
                        captured += toWrite
                    }
                    if (drained >= hardDrainLimit) {
                        break
                    }
                }
                String(out.toByteArray(), StandardCharsets.UTF_8)
            }
        } catch (_: Exception) {
            ""
        }
    }
}
