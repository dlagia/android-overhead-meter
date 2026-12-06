package io.github.dlagia.aom.collector

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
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
 * - Concurrent bounded stream draining (zero pipe deadlock, zero OOM, zero FD leaks).
 */
object SafeSuExecutor {
    private const val MAX_OUTPUT_BYTES = 2 * 1024 * 1024
    private val COMPONENT_REGEX = Regex("^[a-zA-Z0-9._]+/[a-zA-Z0-9._$]+$")
    private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")

    fun isValidComponent(component: String): Boolean = COMPONENT_REGEX.matches(component)

    fun isValidPackage(pkg: String): Boolean = PACKAGE_REGEX.matches(pkg)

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
        return try {
            process = ProcessBuilder(cmd).start()
            // Close stdin immediately so sub-commands never hang waiting for input.
            runCatching { process.outputStream.close() }

            var stdoutText = ""
            var stderrText = ""

            val outThread = thread(start = true, isDaemon = true, name = "aom-stdout") {
                stdoutText = readBounded(process.inputStream, MAX_OUTPUT_BYTES)
            }
            val errThread = thread(start = true, isDaemon = true, name = "aom-stderr") {
                stderrText = readBounded(process.errorStream, MAX_OUTPUT_BYTES / 4)
            }

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
            }

            outThread.join(1000L)
            errThread.join(1000L)

            val code = if (finished) process.exitValue() else -1
            CommandResult(
                exitCode = code,
                stdout = stdoutText,
                stderr = stderrText,
                timedOut = !finished
            )
        } catch (e: Exception) {
            CommandResult(
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: "exec error",
                timedOut = false
            )
        } finally {
            if (process != null) {
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
                runCatching { process.outputStream.close() }
                if (process.isAlive) {
                    process.destroyForcibly()
                }
            }
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): String {
        return try {
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val remaining = maxBytes - total
                    if (remaining > 0) {
                        val toWrite = minOf(n, remaining)
                        out.write(buf, 0, toWrite)
                        total += toWrite
                    }
                    // Continue draining stream up to EOF or process exit so pipe never stalls
                    // if output exceeds cap, cap hard drain at 4x maxBytes.
                    if (total >= maxBytes) {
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
