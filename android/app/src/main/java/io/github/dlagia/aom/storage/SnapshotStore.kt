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
        val safeId = sanitizeId(snapshot.id)
        val target = File(snapshotsDir, "$safeId.json")
        val tmp = File(snapshotsDir, "$safeId.json.tmp")
        try {
            tmp.writeText(toJson(snapshot).toString(2))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
            }
        } finally {
            if (tmp.exists()) {
                runCatching { tmp.delete() }
            }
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
        val safeId = sanitizeId(id)
        File(snapshotsDir, "$safeId.json").delete()
    }

    fun exportSnapshotJson(snapshot: BenchmarkSnapshot): File {
        return writeAtomicExport("aom-snapshot", "json", toJson(snapshot).toString(2))
    }

    fun exportComparisonMarkdown(report: ComparisonReport): File {
        return writeAtomicExport("aom-compare", "md", LogExporter.buildComparisonMarkdownText(report))
    }

    fun exportMultiModuleMarkdown(report: MultiModuleReport): File {
        return writeAtomicExport("aom-multimodule", "md", LogExporter.buildMultiModuleMarkdownText(report))
    }

    private fun writeAtomicExport(prefix: String, ext: String, content: String): File {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val nonce = System.nanoTime() and 0xFFFFL
        val target = File(exportsDir, "$prefix-$ts.$ext")
        val tmp = File(exportsDir, "$prefix-$ts-$nonce.$ext.tmp")
        try {
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
            }
        } finally {
            if (tmp.exists()) {
                runCatching { tmp.delete() }
            }
        }
        pruneOldExports(keepLatest = 5)
        return target
    }

    private fun sanitizeId(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9_-]"), "").ifBlank { "snap_${System.currentTimeMillis()}" }
    }

    private fun pruneOldExports(keepLatest: Int) {
        val files = exportsDir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return
        if (files.size <= keepLatest) return
        files.sortedByDescending { it.lastModified() }
            .drop(keepLatest)
            .forEach { runCatching { it.delete() } }
    }

    companion object {
        private fun finiteOrZero(v: Double): Double = if (v.isFinite()) v else 0.0

        private fun finiteOrNull(v: Double?): Any = if (v != null && v.isFinite()) v else JSONObject.NULL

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
                put("mountMode", s.environment.mountMode)
                put("moduleCount", s.environment.moduleCount)
                put("enabledModuleCount", s.environment.enabledModuleCount)
                put("zygiskModuleCount", s.environment.zygiskModuleCount)
                put("collectorModuleInstalled", s.environment.collectorModuleInstalled)
                put("cpuTempC", finiteOrNull(s.environment.cpuTempC))
                put("loadAvg1m", finiteOrNull(s.environment.loadAvg1m))
                put("runnableTasks", s.environment.runnableTasks ?: JSONObject.NULL)
                put("cpuCores", s.environment.cpuCores)
                put("batteryPct", s.environment.batteryPct ?: JSONObject.NULL)
                put("cpuGovernor", s.environment.cpuGovernor ?: JSONObject.NULL)
                put("hookMarkersInSelfMaps", JSONArray(s.environment.hookMarkersInSelfMaps))
            }

            val metricsObj = JSONObject()
            for ((k, m) in s.metrics) {
                val mObj = JSONObject().apply {
                    put("key", m.key)
                    put("value", finiteOrZero(m.value))
                    put("detail", m.detail)
                    if (m.stats != null) {
                        put("stats", JSONObject().apply {
                            put("count", m.stats.count)
                            put("min", finiteOrZero(m.stats.min))
                            put("p25", finiteOrZero(m.stats.p25))
                            put("median", finiteOrZero(m.stats.median))
                            put("p75", finiteOrZero(m.stats.p75))
                            put("p95", finiteOrZero(m.stats.p95))
                            put("p99", finiteOrZero(m.stats.p99))
                            put("max", finiteOrZero(m.stats.max))
                            put("mean", finiteOrZero(m.stats.mean))
                            put("iqr", finiteOrZero(m.stats.iqr))
                            put("mad", finiteOrZero(m.stats.mad))
                            put("robustSigma", finiteOrZero(m.stats.robustSigma))
                            put("robustCvPct", finiteOrZero(m.stats.robustCvPct))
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
            val rootUsedFlag = envObj.optBoolean("rootUsed", false)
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
                rootUsed = rootUsedFlag,
                rootManager = envObj.optString("rootManager", "Unknown"),
                susfsStatus = envObj.optString("susfsStatus", "N/A"),
                susfsVersion = envObj.optString("susfsVersion", "N/A"),
                zygiskEngine = envObj.optString("zygiskEngine", "N/A"),
                lsposedStatus = envObj.optString("lsposedStatus", "N/A"),
                mountMode = envObj.optString(
                    "mountMode",
                    if (rootUsedFlag) "Unknown" else "Not checked (Non-Root)"
                ),
                moduleCount = envObj.optInt("moduleCount", 0),
                enabledModuleCount = envObj.optInt("enabledModuleCount", 0),
                zygiskModuleCount = envObj.optInt("zygiskModuleCount", 0),
                collectorModuleInstalled = envObj.optBoolean("collectorModuleInstalled", false),
                cpuTempC = if (envObj.isNull("cpuTempC")) null else envObj.optDouble("cpuTempC").takeIf { it.isFinite() },
                loadAvg1m = if (envObj.isNull("loadAvg1m")) null else envObj.optDouble("loadAvg1m").takeIf { it.isFinite() },
                runnableTasks = if (!envObj.has("runnableTasks") || envObj.isNull("runnableTasks")) {
                    null
                } else {
                    envObj.optInt("runnableTasks", -1).takeIf { it >= 0 }
                },
                cpuCores = envObj.optInt("cpuCores", 0).coerceAtLeast(0),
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
                        min = finiteOrZero(it.optDouble("min", 0.0)),
                        p25 = finiteOrZero(it.optDouble("p25", 0.0)),
                        median = finiteOrZero(it.optDouble("median", 0.0)),
                        p75 = finiteOrZero(it.optDouble("p75", 0.0)),
                        p95 = finiteOrZero(it.optDouble("p95", 0.0)),
                        p99 = finiteOrZero(it.optDouble("p99", 0.0)),
                        max = finiteOrZero(it.optDouble("max", 0.0)),
                        mean = finiteOrZero(it.optDouble("mean", 0.0)),
                        iqr = finiteOrZero(it.optDouble("iqr", 0.0)),
                        mad = finiteOrZero(it.optDouble("mad", 0.0)),
                        robustSigma = finiteOrZero(it.optDouble("robustSigma", 0.0)),
                        robustCvPct = finiteOrZero(it.optDouble("robustCvPct", 0.0))
                    )
                }
                metrics[k] = MetricMeasurement(
                    key = mObj.optString("key", k),
                    value = finiteOrZero(mObj.optDouble("value", 0.0)),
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
