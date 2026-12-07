package io.github.dlagia.aom.storage

import io.github.dlagia.aom.collector.SafeSuExecutor
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.ComparisonReport
import io.github.dlagia.aom.model.MetricCatalog
import io.github.dlagia.aom.model.MultiModuleReport
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFormat(
    val label: String,
    val mimeType: String,
    val extension: String
) {
    JSON_ALL("All Snapshots (.json)", "application/json", "json"),
    CSV_METRICS("Metrics Table (.csv)", "text/csv", "csv"),
    DIAGNOSTIC_LOG("Diagnostic Log (.log)", "text/plain", "log"),
    COMPARE_MD("A/B Report (.md)", "text/markdown", "md"),
    MULTI_MD("Multi-Module Report (.md)", "text/markdown", "md"),
    FULL_ZIP("Full Logs Bundle (.zip)", "application/zip", "zip")
}

object LogExporter {

    fun suggestedFileName(format: ExportFormat, nowMs: Long = System.currentTimeMillis()): String {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs))
        val prefix = when (format) {
            ExportFormat.JSON_ALL -> "aom-snapshots"
            ExportFormat.CSV_METRICS -> "aom-metrics"
            ExportFormat.DIAGNOSTIC_LOG -> "aom-diagnostic"
            ExportFormat.COMPARE_MD -> "aom-ab-report"
            ExportFormat.MULTI_MD -> "aom-multimodule"
            ExportFormat.FULL_ZIP -> "aom-full-logs"
        }
        return "$prefix-$ts.${format.extension}"
    }

    fun buildAllSnapshotsJson(snapshots: List<BenchmarkSnapshot>): String {
        val arr = JSONArray()
        for (s in snapshots) {
            arr.put(SnapshotStore.toJson(s))
        }
        return JSONObject().apply {
            put("schema_version", 2)
            put("exported_at_ms", System.currentTimeMillis())
            put("snapshot_count", snapshots.size)
            put("snapshots", arr)
        }.toString(2)
    }

    fun buildMetricsCsv(snapshots: List<BenchmarkSnapshot>): String {
        val sb = StringBuilder()
        sb.appendLine(
            "snapshot_id,label,timestamp_iso,mode,device,android_api,kernel,root_manager,susfs_version,zygisk,mount_mode,enabled_modules,run_quality,cpu_temp_c,governor,metric_key,metric_title,value,unit,p25,median,p75,p95,p99,mad,cv_pct,detail"
        )
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        for (s in snapshots) {
            val e = s.environment
            val q = StatsEngine.assessRunQuality(s)
            val tsIso = isoFmt.format(Date(s.timestampMs))
            for (spec in MetricCatalog.all) {
                val m = s.metrics[spec.key] ?: continue
                val st = m.stats
                val row = listOf(
                    s.id,
                    s.label,
                    tsIso,
                    s.mode.name,
                    "${e.manufacturer} ${e.deviceModel}",
                    e.apiLevel.toString(),
                    e.kernelRelease,
                    e.rootManager,
                    e.susfsVersion,
                    e.zygiskEngine,
                    e.mountMode,
                    e.enabledModuleCount.toString(),
                    "${q.quality.name}(${q.score})",
                    e.cpuTempC?.let { "%.1f".format(Locale.US, it) } ?: "",
                    e.cpuGovernor ?: "",
                    spec.key,
                    spec.title,
                    "%.4f".format(Locale.US, m.value),
                    spec.unit,
                    st?.let { "%.4f".format(Locale.US, it.p25) } ?: "",
                    st?.let { "%.4f".format(Locale.US, it.median) } ?: "",
                    st?.let { "%.4f".format(Locale.US, it.p75) } ?: "",
                    st?.let { "%.4f".format(Locale.US, it.p95) } ?: "",
                    st?.let { "%.4f".format(Locale.US, it.p99) } ?: "",
                    st?.let { "%.4f".format(Locale.US, it.mad) } ?: "",
                    st?.let { "%.2f".format(Locale.US, it.robustCvPct) } ?: "",
                    m.detail
                )
                sb.appendLine(row.joinToString(",") { escapeCsv(it) })
            }
        }
        return sb.toString()
    }

    fun buildDiagnosticLog(
        snapshots: List<BenchmarkSnapshot>,
        comparison: ComparisonReport?,
        multiModule: MultiModuleReport?,
        rootAuditLog: String? = null
    ): String {
        val sb = StringBuilder()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        sb.appendLine("========================================================================")
        sb.appendLine("ANDROID OVERHEAD METER - DIAGNOSTIC LOG")
        sb.appendLine("Exported: ${fmt.format(Date())}")
        sb.appendLine("Snapshots included: ${snapshots.size}")
        sb.appendLine("========================================================================")
        sb.appendLine()

        for ((idx, s) in snapshots.withIndex()) {
            val e = s.environment
            val q = StatsEngine.assessRunQuality(s)
            sb.appendLine("--- SNAPSHOT #${idx + 1}: ${s.label} (${fmt.format(Date(s.timestampMs))}) ---")
            sb.appendLine("Mode        : ${s.mode.name}")
            sb.appendLine("Run Quality : ${q.quality.label} (score=${q.score}/100) - ${q.summary}")
            q.reasons.forEach { sb.appendLine("  ! $it") }
            q.notes.forEach { sb.appendLine("  i $it") }
            sb.appendLine("Device      : ${e.manufacturer} ${e.deviceModel} (Android ${e.androidVersion}, API ${e.apiLevel}, ${e.abi})")
            sb.appendLine("Fingerprint : ${e.buildFingerprint}")
            sb.appendLine("Kernel      : ${e.kernelRelease}")
            sb.appendLine("UID / Root  : uid=${e.appUid} | rootUsed=${e.rootUsed} | manager=${e.rootManager}")
            sb.appendLine("SuSFS       : ${e.susfsStatus} (${e.susfsVersion}) | MountMode=${e.mountMode}")
            sb.appendLine("Zygisk/Hook : zygisk=${e.zygiskEngine} | lsposed=${e.lsposedStatus} | selfMapsMarkers=${e.hookMarkersInSelfMaps}")
            sb.appendLine("Modules     : enabled=${e.enabledModuleCount}/${e.moduleCount} (zygisk=${e.zygiskModuleCount}) | collector=${e.collectorModuleInstalled}")
            val runQLog = e.runnableTasks?.let { "runq=$it/${StatsEngine.normalizeCpuCores(e.cpuCores)} | " } ?: ""
            sb.appendLine("Stability   : temp=${e.cpuTempC?.let { "%.1fC".format(Locale.US, it) } ?: "N/A"} | ${runQLog}load1m=${e.loadAvg1m?.let { "%.2f".format(Locale.US, it) } ?: "N/A"} | gov=${e.cpuGovernor ?: "N/A"} | bat=${e.batteryPct?.let { "$it%" } ?: "N/A"} | fd=${s.openFdsBefore}->${s.openFdsAfter}")
            if (s.warnings.isNotEmpty()) {
                sb.appendLine("Warnings    :")
                s.warnings.forEach { sb.appendLine("  * $it") }
            }
            sb.appendLine("Metrics     :")
            for (spec in MetricCatalog.all) {
                val m = s.metrics[spec.key] ?: continue
                val friendly = MetricCatalog.formatValueWithFriendlyUnit(m.value, spec.unit)
                val statStr = m.stats?.let {
                    " [n=${it.count} p25=${"%.1f".format(Locale.US, it.p25)} p75=${"%.1f".format(Locale.US, it.p75)} p95=${"%.1f".format(Locale.US, it.p95)} p99=${"%.1f".format(Locale.US, it.p99)} mad=${"%.1f".format(Locale.US, it.mad)} cv=${"%.1f".format(Locale.US, it.robustCvPct)}%]"
                } ?: ""
                sb.appendLine("  - ${spec.key}: $friendly$statStr | ${m.detail}")
            }
            sb.appendLine()
        }

        sb.appendLine("=== UNIT & INTERPRETATION GUIDE ===")
        for (u in MetricCatalog.unitGuide) {
            sb.appendLine("  * ${u.symbol} (${u.name}): ${u.scale} -- ${u.meaning}")
        }
        sb.appendLine()

        sb.appendLine("=== RUN QUALITY SCORE STANDARD (0-100, ALL KERNELS & SOCS) ===")
        for ((band, desc) in MetricCatalog.qualityGradeGuide) {
            sb.appendLine("  * $band: $desc")
        }
        for (rule in MetricCatalog.qualityRuleGuide) {
            sb.appendLine("  - ${rule.criterion} | Target: ${rule.target} | Penalty: ${rule.penalty} | ${rule.scope}")
        }
        sb.appendLine()

        if (comparison != null) {
            sb.appendLine("=== ACTIVE A/B COMPARISON ===")
            sb.appendLine(buildComparisonMarkdownText(comparison))
            sb.appendLine()
        }
        if (multiModule != null) {
            sb.appendLine("=== ACTIVE MULTI-MODULE INTERACTION ===")
            sb.appendLine(buildMultiModuleMarkdownText(multiModule))
            sb.appendLine()
        }
        if (!rootAuditLog.isNullOrBlank()) {
            sb.appendLine("=== READ-ONLY KERNEL & ROOT SYSTEM SNAPSHOT ===")
            sb.appendLine(rootAuditLog.trim())
            sb.appendLine()
        }
        return sb.toString()
    }

    fun buildComparisonMarkdownText(report: ComparisonReport): String {
        val sb = StringBuilder()
        val qA = StatsEngine.assessRunQuality(report.baseline)
        val qB = StatsEngine.assessRunQuality(report.target)
        sb.appendLine("# Android Overhead Meter - A/B Comparison Report")
        sb.appendLine()
        sb.appendLine("- **Baseline (A)**: ${report.baseline.label} (`${report.baseline.environment.rootManager}`, SuSFS: `${report.baseline.environment.susfsVersion}`, Mount: `${report.baseline.environment.mountMode}`, Zygisk: `${report.baseline.environment.zygiskEngine}`, Enabled modules: `${report.baseline.environment.enabledModuleCount}`, Quality: `${qA.quality.name} ${qA.score}/100`)")
        sb.appendLine("- **Target (B)**: ${report.target.label} (`${report.target.environment.rootManager}`, SuSFS: `${report.target.environment.susfsVersion}`, Mount: `${report.target.environment.mountMode}`, Zygisk: `${report.target.environment.zygiskEngine}`, Enabled modules: `${report.target.environment.enabledModuleCount}`, Quality: `${qB.quality.name} ${qB.score}/100`)")
        sb.appendLine("- **Device**: ${report.target.environment.manufacturer} ${report.target.environment.deviceModel} (Android ${report.target.environment.androidVersion}, API ${report.target.environment.apiLevel}, ABI ${report.target.environment.abi})")
        sb.appendLine("- **Kernel A / B**: `${report.baseline.environment.kernelRelease}` vs `${report.target.environment.kernelRelease}`")
        if (report.compositeOverheadPct != null) {
            sb.appendLine("- **Composite Overhead Index (Weighted)**: **${"%+.2f%%".format(Locale.US, report.compositeOverheadPct)}** (`${report.compositeSeverity}`)")
        }
        sb.appendLine()
        sb.appendLine("## Plain-English Summary")
        sb.appendLine(StatsEngine.summarizeComparisonPlain(report))
        sb.appendLine()
        sb.appendLine("## Automated Bottleneck Diagnosis")
        report.findings.forEach { sb.appendLine("- **[${it.severity}] ${it.domain}**: ${it.summary}") }
        sb.appendLine()
        if (report.environmentWarnings.isNotEmpty()) {
            sb.appendLine("## Environment Validity Warnings")
            report.environmentWarnings.forEach { sb.appendLine("- $it") }
            sb.appendLine()
        }
        sb.appendLine("## Metric Breakdown & Significance")
        sb.appendLine("| Metric | Baseline (A) | Target (B) | Delta | Delta % | SNR | Significance | Severity |")
        sb.appendLine("|---|---:|---:|---:|---:|---:|---|---|")
        for (d in report.deltas) {
            val pct = d.deltaPct?.let { "%+.2f%%".format(Locale.US, it) } ?: "N/A"
            val snr = d.snr?.let { "%.2f".format(Locale.US, it) } ?: "-"
            sb.appendLine(
                "| ${d.spec.title} (${d.spec.unit}) | ${"%.2f".format(Locale.US, d.baselineValue)} | " +
                    "${"%.2f".format(Locale.US, d.targetValue)} | ${"%+.2f".format(Locale.US, d.deltaAbs)} | $pct | $snr | ${d.significance} | ${d.severity} |"
            )
        }
        sb.appendLine()
        sb.appendLine("## Quick Unit & Reading Guide")
        sb.appendLine("- **Time**: `1,000 ns = 1 us` | `1,000 us = 1 ms` | `1,000 ms = 1 s` (lower is faster).")
        sb.appendLine("- **Memory**: `1,024 KB = 1 MB` (lower uses less RAM).")
        sb.appendLine("- **Delta %**: Positive (`+`) = Target B is slower/heavier (overhead); Negative (`-`) = Target B is faster/lighter.")
        sb.appendLine("- **Significance**: `SIGNIFICANT` (`SNR >= 2.0` and `|Delta%| >= 3%`) = real change; `NOISE` = within OS jitter, ignore.")
        sb.appendLine()
        sb.appendLine("## Formulas")
        sb.appendLine("- `Delta = median(B) - median(A)`")
        sb.appendLine("- `Delta% = (Delta / |median(A)|) * 100%`")
        sb.appendLine("- `SNR = |Delta| / sqrt(sigma_eff_A^2 + sigma_eff_B^2 + eps)`, where `sigma_eff = max(1.4826 * MAD, IQR / 1.3490, 0.005 * |median|)`")
        sb.appendLine("- `SIGNIFICANT`: `SNR >= 2.0` and `|Delta%| >= 3.0%`")
        return sb.toString()
    }

    fun buildMultiModuleMarkdownText(report: MultiModuleReport): String {
        val sb = StringBuilder()
        sb.appendLine("# Android Overhead Meter - Multi-Module Interaction Report")
        sb.appendLine()
        sb.appendLine("- **Baseline**: ${report.baseline.label}")
        sb.appendLine("- **Single Modules**: ${report.singles.joinToString { it.label }}")
        sb.appendLine("- **Combined**: ${report.combined.label}")
        sb.appendLine("- **Formula**: `Delta_interaction = Delta_combined - sum(Delta_single_i)`")
        sb.appendLine()
        sb.appendLine("| Metric | Sum Singles | Combined | Interaction | Classification |")
        sb.appendLine("|---|---:|---:|---:|---|")
        for (row in report.rows) {
            sb.appendLine(
                "| ${row.spec.title} (${row.spec.unit}) | ${"%+.2f".format(Locale.US, row.sumOfSingles)} | " +
                    "${"%+.2f".format(Locale.US, row.combinedDelta)} | ${"%+.2f".format(Locale.US, row.interactionDelta)} | ${row.classification} |"
            )
        }
        return sb.toString()
    }

    /**
     * Collects bounded, read-only system audit logs (no personal app data, no credentials).
     * Works safely in both Non-Root (proc/self + uptime/loadavg) and Root modes.
     */
    fun collectSystemAuditDump(includeRoot: Boolean): String {
        val sb = StringBuilder()
        sb.appendLine("--- /proc/uptime ---")
        sb.appendLine(runCatching { java.io.File("/proc/uptime").readText().trim() }.getOrDefault("unavailable"))
        sb.appendLine("--- /proc/loadavg ---")
        sb.appendLine(runCatching { java.io.File("/proc/loadavg").readText().trim() }.getOrDefault("unavailable"))
        sb.appendLine("--- /proc/self/mountinfo (first 60 lines) ---")
        sb.appendLine(
            runCatching {
                java.io.File("/proc/self/mountinfo").bufferedReader().use { reader ->
                    reader.lineSequence().take(60).joinToString("\n")
                }
            }.getOrDefault("unavailable")
        )

        if (includeRoot && SafeSuExecutor.isRootAvailable(2000L)) {
            val rootScript = """
                echo "--- /proc/loadavg (root) ---"
                cat /proc/loadavg 2>/dev/null || echo "unavailable"
                echo "--- /data/adb/aom/boot_snapshot.json ---"
                cat /data/adb/aom/boot_snapshot.json 2>/dev/null || echo "not installed"
                echo "--- /proc/meminfo (top 35 lines) ---"
                head -n 35 /proc/meminfo 2>/dev/null
                echo "--- ro.boottime.* ---"
                getprop 2>/dev/null | grep 'ro.boottime' | head -n 40
                echo "--- /data/adb/modules inventory ---"
                if [ -d /data/adb/modules ]; then
                    for m in /data/adb/modules/*; do
                        [ -d "${'$'}m" ] || continue
                        st="enabled"
                        [ -f "${'$'}m/disable" ] && st="disabled"
                        [ -f "${'$'}m/remove" ] && st="pending-remove"
                        has_sys="no"; [ -d "${'$'}m/system" ] && has_sys="yes"
                        has_zyg="no"; [ -d "${'$'}m/zygisk" ] && has_zyg="yes"
                        echo "${'$'}{m##*/} | state=${'$'}st | system=${'$'}has_sys | zygisk=${'$'}has_zyg"
                    done
                else
                    echo "no /data/adb/modules"
                fi
            """.trimIndent()
            val res = SafeSuExecutor.runSu(rootScript, 5000L)
            if (res.ok && res.stdout.isNotBlank()) {
                sb.appendLine(res.stdout.trim())
            }
        }
        return sb.toString()
    }

    /**
     * Streams a complete ZIP diagnostics bundle directly into the destination OutputStream
     * while deterministically closing ZipOutputStream (releasing its native zlib Deflater)
     * without closing the caller's underlying stream (caller owns stream lifecycle via `use {}`).
     */
    fun writeFullZipBundle(
        output: OutputStream,
        snapshots: List<BenchmarkSnapshot>,
        comparison: ComparisonReport?,
        multiModule: MultiModuleReport?,
        rootAuditLog: String?
    ) {
        val nonClosing = object : OutputStream() {
            override fun write(b: Int) = output.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = output.write(b, off, len)
            override fun flush() = output.flush()
            override fun close() = output.flush()
        }
        ZipOutputStream(nonClosing).use { zos ->
            fun addTextEntry(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }

            addTextEntry("all_snapshots.json", buildAllSnapshotsJson(snapshots))
            addTextEntry("metrics_summary.csv", buildMetricsCsv(snapshots))
            addTextEntry(
                "diagnostic_report.log",
                buildDiagnosticLog(snapshots, comparison, multiModule, rootAuditLog)
            )
            if (comparison != null) {
                addTextEntry("ab_comparison_report.md", buildComparisonMarkdownText(comparison))
            }
            if (multiModule != null) {
                addTextEntry("multimodule_interaction_report.md", buildMultiModuleMarkdownText(multiModule))
            }
            if (!rootAuditLog.isNullOrBlank()) {
                addTextEntry("system_audit.txt", rootAuditLog)
            }
            zos.finish()
            zos.flush()
        }
    }

    internal fun escapeCsv(raw: String): String {
        val needsQuotes = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
        if (!needsQuotes) return raw
        return "\"${raw.replace("\"", "\"\"")}\""
    }
}
