package io.github.dlagia.aom

import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.storage.ExportFormat
import io.github.dlagia.aom.storage.LogExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.util.TimeZone
import java.util.zip.ZipInputStream

class LogExporterTest {

    private fun sampleSnapshot(id: String, label: String, susNs: Double): BenchmarkSnapshot {
        val stats = StatsEngine.computeStats(listOf(susNs - 5, susNs, susNs + 5))
        return BenchmarkSnapshot(
            id = id,
            label = label,
            timestampMs = 1765000000000L,
            mode = RunMode.AUTO,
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
                susfsStatus = "Active / Detected",
                susfsVersion = "v1.5.5",
                zygiskEngine = "ReZygisk",
                lsposedStatus = "None",
                moduleCount = 3,
                enabledModuleCount = 2,
                zygiskModuleCount = 1,
                collectorModuleInstalled = true,
                cpuTempC = 36.2,
                loadAvg1m = 0.75,
                batteryPct = 82,
                cpuGovernor = "schedutil",
                hookMarkersInSelfMaps = emptyList()
            ),
            metrics = mapOf(
                "vfs_stat_sus_paths_ns" to MetricMeasurement(
                    key = "vfs_stat_sus_paths_ns",
                    value = susNs,
                    stats = stats,
                    detail = "UID=10261, note=\"quoted\""
                )
            ),
            openFdsBefore = 30,
            openFdsAfter = 30,
            warnings = emptyList()
        )
    }

    @Test
    fun csvEscapesQuotesCommasAndNewlinesPerRfc4180() {
        assertEquals("plain", LogExporter.escapeCsv("plain"))
        assertEquals("\"a,b\"", LogExporter.escapeCsv("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", LogExporter.escapeCsv("say \"hi\""))
        assertEquals("\"line1\nline2\"", LogExporter.escapeCsv("line1\nline2"))

        val csv = LogExporter.buildMetricsCsv(listOf(sampleSnapshot("1", "Base, A", 1200.0)))
        assertTrue(csv.contains("\"Base, A\""))
        assertTrue(csv.contains("\"UID=10261, note=\"\"quoted\"\"\""))
    }

    @Test
    fun zipBundleContainsAllExpectedLogFiles() {
        val a = sampleSnapshot("1", "Baseline", 1000.0)
        val b = sampleSnapshot("2", "SuSFS", 1200.0)
        val cmp = StatsEngine.compareSnapshots(a, b)

        val baos = ByteArrayOutputStream()
        LogExporter.writeFullZipBundle(
            output = baos,
            snapshots = listOf(a, b),
            comparison = cmp,
            multiModule = null,
            rootAuditLog = "--- test root audit ---"
        )

        val names = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                names += entry.name
                zis.closeEntry()
            }
        }
        assertTrue("all_snapshots.json" in names)
        assertTrue("metrics_summary.csv" in names)
        assertTrue("diagnostic_report.log" in names)
        assertTrue("ab_comparison_report.md" in names)
        assertTrue("system_audit.txt" in names)
    }

    @Test
    fun zipExportDoesNotDoubleCloseCallerStreamAndCsvUsesUtc() {
        val a = sampleSnapshot("1", "Baseline", 1000.0)
        val raw = ByteArrayOutputStream()
        var closed = false
        val strictStream = object : FilterOutputStream(raw) {
            override fun flush() {
                if (closed) throw IOException("Stream closed")
                super.flush()
            }

            override fun close() {
                super.close()
                closed = true
            }
        }

        strictStream.use { s ->
            LogExporter.writeFullZipBundle(
                output = s,
                snapshots = listOf(a),
                comparison = null,
                multiModule = null,
                rootAuditLog = null
            )
            // Must NOT throw IOException("Stream closed")
            s.flush()
        }
        assertTrue(raw.size() > 0)

        // Verify CSV timestamp uses UTC regardless of default JVM timezone
        val origTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+7"))
            val csv = LogExporter.buildMetricsCsv(listOf(sampleSnapshot("1", "UTC Check", 1000.0)))
            // 1765000000000L == 2025-12-06T05:46:40Z
            assertTrue(csv.contains("2025-12-06T05:46:40Z"))
        } finally {
            TimeZone.setDefault(origTz)
        }
    }

    @Test
    fun suggestedFileNameUsesCorrectExtensions() {
        assertTrue(LogExporter.suggestedFileName(ExportFormat.CSV_METRICS).endsWith(".csv"))
        assertTrue(LogExporter.suggestedFileName(ExportFormat.DIAGNOSTIC_LOG).endsWith(".log"))
        assertTrue(LogExporter.suggestedFileName(ExportFormat.FULL_ZIP).endsWith(".zip"))
        assertTrue(LogExporter.suggestedFileName(ExportFormat.JSON_ALL).endsWith(".json"))
    }

    @Test
    fun exportedReportsIncludePlainSummaryQualityAndUnitGuide() {
        val a = sampleSnapshot("1", "Baseline", 1000.0)
        val b = sampleSnapshot("2", "Target", 1200.0)
        val cmp = StatsEngine.compareSnapshots(a, b)

        val md = LogExporter.buildComparisonMarkdownText(cmp)
        assertTrue(md.contains("## Plain-English Summary"))
        assertTrue(md.contains("## Quick Unit & Reading Guide"))
        assertTrue(md.contains("Quality:"))
        assertTrue(md.contains("Mount:"))

        val log = LogExporter.buildDiagnosticLog(listOf(a), cmp, null)
        assertTrue(log.contains("Run Quality :"))
        assertTrue(log.contains("MountMode="))
        assertTrue(log.contains("=== UNIT & INTERPRETATION GUIDE ==="))
        assertTrue(log.contains("=== RUN QUALITY SCORE STANDARD (0-100, ALL KERNELS & SOCS) ==="))
    }
}
