package io.github.dlagia.aom.storage

import android.content.Context
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.ComparisonReport
import io.github.dlagia.aom.model.EnvironmentInfo
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.MultiModuleReport
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.model.SampleStats
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SnapshotStore(context: Context) {
    private val appContext = context.applicationContext
    private val snapshotsDir = File(appContext.filesDir, "snapshots").apply { mkdirs() }
    private val exportsDir = File(appContext.filesDir, "exports").apply { mkdirs() }

    fun save(snapshot: BenchmarkSnapshot) {
        val safeId = snapshot.id.replace(Regex("[^a-zA-Z0-9_-]"), "")
        val target = File(snapshotsDir, "$safeId.json")
        val tmp = File(snapshotsDir, "$safeId.json.tmp")
        tmp.writeText(toJson(snapshot).toString(2))
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    fun loadAll(): List<BenchmarkSnapshot> {
        val files = snapshotsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { fromJson(JSONObject(file.readText())) }.getOrNull()
        }.sortedByDescending { it.timestampMs }
    }

    fun delete(id: String) {
        val safeId = id.replace(Regex("[^a-zA-Z0-9_-]"), "")
        File(snapshotsDir, "$safeId.json").delete()
    }

    fun exportSnapshotJson(snapshot: BenchmarkSnapshot): File {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(exportsDir, "aom-snapshot-$ts.json")
        file.writeText(toJson(snapshot).toString(2))
        return file
    }

    fun exportComparisonMarkdown(report: ComparisonReport): File {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(exportsDir, "aom-compare-$ts.md")
        val sb = StringBuilder()
        sb.appendLine("# Android Overhead Meter — A/B Comparison Report")
        sb.appendLine()
        sb.appendLine("- **Baseline (A)**: ${report.baseline.label} (`${report.baseline.environment.rootManager}`, SuSFS: `${report.baseline.environment.susfsVersion}`, Zygisk: `${report.baseline.environment.zygiskEngine}`, Enabled modules: `${report.baseline.environment.enabledModuleCount}`)")
        sb.appendLine("- **Target (B)**: ${report.target.label} (`${report.target.environment.rootManager}`, SuSFS: `${report.target.environment.susfsVersion}`, Zygisk: `${report.target.environment.zygiskEngine}`, Enabled modules: `${report.target.environment.enabledModuleCount}`)")
        sb.appendLine("- **Device**: ${report.target.environment.manufacturer} ${report.target.environment.deviceModel} (Android ${report.target.environment.androidVersion}, API ${report.target.environment.apiLevel}, ABI ${report.target.environment.abi})")
        sb.appendLine("- **Kernel A / B**: `${report.baseline.environment.kernelRelease}` vs `${report.target.environment.kernelRelease}`")
        if (report.compositeOverheadPct != null) {
            sb.appendLine("- **Composite Overhead Index (Weighted)**: **${"%+.2f%%".format(report.compositeOverheadPct)}** (`${report.compositeSeverity}`)")
        }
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
            val pct = d.deltaPct?.let { "%+.2f%%".format(it) } ?: "N/A"
            val snr = d.snr?.let { "%.2f".format(it) } ?: "-"
            sb.appendLine(
                "| ${d.spec.title} (${d.spec.unit}) | ${"%.2f".format(d.baselineValue)} | " +
                    "${"%.2f".format(d.targetValue)} | ${"%+.2f".format(d.deltaAbs)} | $pct | $snr | ${d.significance} | ${d.severity} |"
            )
        }
        sb.appendLine()
        sb.appendLine("## Formulas")
        sb.appendLine("- `Delta = median(B) - median(A)`")
        sb.appendLine("- `Delta% = (Delta / |median(A)|) * 100%`")
        sb.appendLine("- `SNR = |Delta| / sqrt((1.4826 * MAD_A)^2 + (1.4826 * MAD_B)^2 + eps)`")
        sb.appendLine("- `SIGNIFICANT`: `SNR >= 2.0` and `|Delta%| >= 3.0%`")
        file.writeText(sb.toString())
        return file
    }

    fun exportMultiModuleMarkdown(report: MultiModuleReport): File {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(exportsDir, "aom-multimodule-$ts.md")
        val sb = StringBuilder()
        sb.appendLine("# Android Overhead Meter — Multi-Module Interaction Report")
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
                "| ${row.spec.title} (${row.spec.unit}) | ${"%+.2f".format(row.sumOfSingles)} | " +
                    "${"%+.2f".format(row.combinedDelta)} | ${"%+.2f".format(row.interactionDelta)} | ${row.classification} |"
            )
        }
        file.writeText(sb.toString())
        return file
    }

    companion object {
        fun toJson(s: BenchmarkSnapshot): JSONObject {
            val env = JSONObject().apply {
                put("deviceModel", s.environment.deviceModel)
                put("manufacturer", s.environment.manufacturer)
                put("brand", s.environment.brand)
                put("androidVersion", s.environment.androidVersion)
                put("apiLevel", s.environment.apiLevel)
                put("abi", s.environment.abi)
                put("kernelRelease", s.environment.kernelRelease)
                put("buildFingerprint", s.environment.buildFingerprint)
                put("appUid", s.environment.appUid)
                put("rootAvailable", s.environment.rootAvailable)
                put("rootUsed", s.environment.rootUsed)
                put("rootManager", s.environment.rootManager)
                put("susfsStatus", s.environment.susfsStatus)
                put("susfsVersion", s.environment.susfsVersion)
                put("zygiskEngine", s.environment.zygiskEngine)
                put("lsposedStatus", s.environment.lsposedStatus)
                put("moduleCount", s.environment.moduleCount)
                put("enabledModuleCount", s.environment.enabledModuleCount)
                put("zygiskModuleCount", s.environment.zygiskModuleCount)
                put("collectorModuleInstalled", s.environment.collectorModuleInstalled)
                put("cpuTempC", s.environment.cpuTempC ?: JSONObject.NULL)
                put("loadAvg1m", s.environment.loadAvg1m ?: JSONObject.NULL)
                put("batteryPct", s.environment.batteryPct ?: JSONObject.NULL)
                put("cpuGovernor", s.environment.cpuGovernor ?: JSONObject.NULL)
                put("hookMarkersInSelfMaps", JSONArray(s.environment.hookMarkersInSelfMaps))
            }

            val metricsObj = JSONObject()
            for ((k, m) in s.metrics) {
                val mObj = JSONObject().apply {
                    put("key", m.key)
                    put("value", m.value)
                    put("detail", m.detail)
                    if (m.stats != null) {
                        put("stats", JSONObject().apply {
                            put("count", m.stats.count)
                            put("min", m.stats.min)
                            put("p25", m.stats.p25)
                            put("median", m.stats.median)
                            put("p75", m.stats.p75)
                            put("p95", m.stats.p95)
                            put("p99", m.stats.p99)
                            put("max", m.stats.max)
                            put("mean", m.stats.mean)
                            put("iqr", m.stats.iqr)
                            put("mad", m.stats.mad)
                            put("robustSigma", m.stats.robustSigma)
                            put("robustCvPct", m.stats.robustCvPct)
                        })
                    }
                }
                metricsObj.put(k, mObj)
            }

            return JSONObject().apply {
                put("id", s.id)
                put("label", s.label)
                put("timestampMs", s.timestampMs)
                put("mode", s.mode.name)
                put("environment", env)
                put("metrics", metricsObj)
                put("openFdsBefore", s.openFdsBefore)
                put("openFdsAfter", s.openFdsAfter)
                put("warnings", JSONArray(s.warnings))
            }
        }

        fun fromJson(root: JSONObject): BenchmarkSnapshot {
            val envObj = root.getJSONObject("environment")
            val markersArr = envObj.optJSONArray("hookMarkersInSelfMaps")
            val markers = mutableListOf<String>()
            if (markersArr != null) {
                for (i in 0 until markersArr.length()) markers += markersArr.optString(i)
            }
            val env = EnvironmentInfo(
                deviceModel = envObj.optString("deviceModel", "unknown"),
                manufacturer = envObj.optString("manufacturer", "unknown"),
                brand = envObj.optString("brand", "unknown"),
                androidVersion = envObj.optString("androidVersion", "unknown"),
                apiLevel = envObj.optInt("apiLevel", 0),
                abi = envObj.optString("abi", "unknown"),
                kernelRelease = envObj.optString("kernelRelease", "unknown"),
                buildFingerprint = envObj.optString("buildFingerprint", "unknown"),
                appUid = envObj.optInt("appUid", -1),
                rootAvailable = envObj.optBoolean("rootAvailable", false),
                rootUsed = envObj.optBoolean("rootUsed", false),
                rootManager = envObj.optString("rootManager", "Unknown"),
                susfsStatus = envObj.optString("susfsStatus", "N/A"),
                susfsVersion = envObj.optString("susfsVersion", "N/A"),
                zygiskEngine = envObj.optString("zygiskEngine", "N/A"),
                lsposedStatus = envObj.optString("lsposedStatus", "N/A"),
                moduleCount = envObj.optInt("moduleCount", 0),
                enabledModuleCount = envObj.optInt("enabledModuleCount", 0),
                zygiskModuleCount = envObj.optInt("zygiskModuleCount", 0),
                collectorModuleInstalled = envObj.optBoolean("collectorModuleInstalled", false),
                cpuTempC = if (envObj.isNull("cpuTempC")) null else envObj.optDouble("cpuTempC"),
                loadAvg1m = if (envObj.isNull("loadAvg1m")) null else envObj.optDouble("loadAvg1m"),
                batteryPct = if (envObj.isNull("batteryPct")) null else envObj.optInt("batteryPct"),
                cpuGovernor = if (envObj.isNull("cpuGovernor")) null else envObj.optString("cpuGovernor"),
                hookMarkersInSelfMaps = markers
            )

            val metricsObj = root.getJSONObject("metrics")
            val metrics = LinkedHashMap<String, MetricMeasurement>()
            val keys = metricsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val mObj = metricsObj.getJSONObject(k)
                val sObj = mObj.optJSONObject("stats")
                val stats = sObj?.let {
                    SampleStats(
                        count = it.optInt("count", 0),
                        min = it.optDouble("min", 0.0),
                        p25 = it.optDouble("p25", 0.0),
                        median = it.optDouble("median", 0.0),
                        p75 = it.optDouble("p75", 0.0),
                        p95 = it.optDouble("p95", 0.0),
                        p99 = it.optDouble("p99", 0.0),
                        max = it.optDouble("max", 0.0),
                        mean = it.optDouble("mean", 0.0),
                        iqr = it.optDouble("iqr", 0.0),
                        mad = it.optDouble("mad", 0.0),
                        robustSigma = it.optDouble("robustSigma", 0.0),
                        robustCvPct = it.optDouble("robustCvPct", 0.0)
                    )
                }
                metrics[k] = MetricMeasurement(
                    key = mObj.optString("key", k),
                    value = mObj.optDouble("value", 0.0),
                    stats = stats,
                    detail = mObj.optString("detail", "")
                )
            }

            val warnArr = root.optJSONArray("warnings")
            val warnings = mutableListOf<String>()
            if (warnArr != null) {
                for (i in 0 until warnArr.length()) warnings += warnArr.optString(i)
            }

            val mode = runCatching { RunMode.valueOf(root.optString("mode", "AUTO")) }
                .getOrDefault(RunMode.AUTO)

            return BenchmarkSnapshot(
                id = root.getString("id"),
                label = root.getString("label"),
                timestampMs = root.getLong("timestampMs"),
                mode = mode,
                environment = env,
                metrics = metrics,
                openFdsBefore = root.optInt("openFdsBefore", -1),
                openFdsAfter = root.optInt("openFdsAfter", -1),
                warnings = warnings
            )
        }
    }
}
