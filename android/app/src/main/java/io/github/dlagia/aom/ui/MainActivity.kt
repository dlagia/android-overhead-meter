package io.github.dlagia.aom.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dlagia.aom.BuildConfig
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.GlossaryCategory
import io.github.dlagia.aom.model.MetricCatalog
import io.github.dlagia.aom.model.MetricCategory
import io.github.dlagia.aom.model.MetricMeasurement
import io.github.dlagia.aom.model.MetricSpec
import io.github.dlagia.aom.model.OverheadSeverity
import io.github.dlagia.aom.model.PreCheckStatus
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.model.RunQuality
import io.github.dlagia.aom.model.Significance
import io.github.dlagia.aom.storage.ExportFormat
import io.github.dlagia.aom.storage.LogExporter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class CreateTypedDocumentContract : ActivityResultContract<ExportFormat, Uri?>() {
    override fun createIntent(context: Context, input: ExportFormat): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = input.mimeType
            putExtra(Intent.EXTRA_TITLE, LogExporter.suggestedFileName(input))
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AomTheme {
                AomApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AomApp(vm: MainViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var pendingFormat by rememberSaveable { mutableStateOf(ExportFormat.FULL_ZIP) }
    val context = LocalContext.current

    // Storage Access Framework with exact MIME type per format (API 26-35, zero storage permissions)
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = CreateTypedDocumentContract()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.writeExportToUri(uri, pendingFormat)
        }
    }

    fun requestSaveToStorage(format: ExportFormat) {
        if (state.isExporting) return
        pendingFormat = format
        runCatching {
            saveDocumentLauncher.launch(format)
        }.onFailure { e ->
            vm.reportUiError("Unable to open file picker: ${e.message ?: "no document provider"}")
        }
    }

    fun shareFile(file: File, mime: String) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share Overhead Report"))
        }.onFailure { e ->
            vm.reportUiError("Unable to share file: ${e.message ?: "no share handler"}")
        }
    }

    fun openUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        }.onFailure { e ->
            vm.reportUiError("Unable to open link: ${e.message ?: "no browser installed"}")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Android Overhead Meter") },
                actions = {
                    if (tab == 0) {
                        IconButton(
                            onClick = { vm.refreshPreCheck() },
                            enabled = !state.isCheckingPreCheck
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh device stability check")
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = "Measure") },
                    label = { Text("Measure") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = "A/B Delta") },
                    label = { Text("A/B Delta") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.Build, contentDescription = "Multi-Module") },
                    label = { Text("Multi-Mod") }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(Icons.Default.Info, contentDescription = "Reference") },
                    label = { Text("Reference") }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp)
        ) {
            when (tab) {
                0 -> MeasureTab(
                    state = state,
                    vm = vm,
                    onOpenUrl = ::openUrl,
                    onExportJson = { snap -> vm.exportSnapshotJson(snap) { shareFile(it, "application/json") } },
                    onSaveToStorage = ::requestSaveToStorage
                )
                1 -> CompareTab(
                    state = state,
                    vm = vm,
                    onShareMd = { vm.exportComparisonReport { shareFile(it, "text/markdown") } },
                    onSaveToStorage = ::requestSaveToStorage
                )
                2 -> MultiModuleTab(
                    state = state,
                    vm = vm,
                    onShareMd = { vm.exportMultiModuleReport { shareFile(it, "text/markdown") } },
                    onSaveToStorage = ::requestSaveToStorage
                )
                3 -> ReferenceTab(onOpenUrl = ::openUrl)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeasureTab(
    state: UiState,
    vm: MainViewModel,
    onOpenUrl: (String) -> Unit,
    onExportJson: (BenchmarkSnapshot) -> Unit,
    onSaveToStorage: (ExportFormat) -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        val pre = state.preCheck
        if (pre != null) {
            item {
                val preContainerColor = when (pre.status) {
                    PreCheckStatus.READY -> MaterialTheme.colorScheme.secondaryContainer
                    PreCheckStatus.UNVERIFIED -> MaterialTheme.colorScheme.surfaceVariant
                    PreCheckStatus.CAUTION -> MaterialTheme.colorScheme.errorContainer
                }
                val preIcon = when (pre.status) {
                    PreCheckStatus.READY -> Icons.Default.CheckCircle
                    PreCheckStatus.UNVERIFIED -> Icons.Default.Info
                    PreCheckStatus.CAUTION -> Icons.Default.Warning
                }
                val rootLabel = when {
                    pre.rootUsed -> "Active"
                    pre.rootRequested -> "Denied"
                    pre.rootAvailable -> "Off (su found)"
                    else -> "Off"
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = preContainerColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(imageVector = preIcon, contentDescription = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Stability Pre-Check: ${pre.status.name}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                val runQStr = pre.runnableTasks?.let {
                                    "RunQ: $it/${StatsEngine.normalizeCpuCores(pre.cpuCores)} | "
                                } ?: ""
                                Text(
                                    if (state.isCheckingPreCheck) {
                                        "Reading stability sensors..."
                                    } else {
                                        "Root: $rootLabel | Temp: ${pre.cpuTempC?.let { "%.1fC".format(Locale.US, it) } ?: "N/A"} | ${runQStr}Load1m: ${pre.loadAvg1m?.let { "%.2f".format(Locale.US, it) } ?: "N/A"} | Gov: ${pre.cpuGovernor ?: "N/A"} | Bat: ${pre.batteryPct?.let { "$it%" } ?: "N/A"}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(pre.advice, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Read Temp / Load / Gov with Root (su)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = state.preCheckUseRoot,
                                onCheckedChange = vm::setPreCheckUseRoot,
                                enabled = !state.isRunning && !state.isCheckingPreCheck
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Capture Snapshot", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = state.labelInput,
                        onValueChange = vm::setLabel,
                        label = { Text("Snapshot Label (e.g., Stock Baseline, KSU+SuSFS, ReZygisk+LSPosed)") },
                        supportingText = { Text("Optional: set a distinct name per test condition to identify runs in A/B Delta.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RunMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.selectedMode == mode,
                                onClick = { vm.setMode(mode) },
                                label = { Text(mode.name.replace('_', ' ')) }
                            )
                        }
                    }
                    Text(
                        state.selectedMode.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.selectedMode == RunMode.ROOT_FULL) {
                        OutlinedTextField(
                            value = state.coldStartComponent,
                            onValueChange = vm::setColdStartComponent,
                            label = { Text("Cold-Start Target (package/.Activity)") },
                            supportingText = {
                                Text("Normal behavior: target app (e.g. Settings) will open 3 times on screen to time cold launch, then return here. Use AUTO to skip Cold-Start.")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = vm::runBenchmark,
                            enabled = !state.isRunning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (state.isRunning) "Measuring..." else "Run Benchmark")
                        }
                        if (state.isRunning) {
                            OutlinedButton(onClick = vm::cancelRun) {
                                Text("Cancel")
                            }
                        }
                    }
                    if (state.isRunning) {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    Text(state.statusText, style = MaterialTheme.typography.bodySmall)
                    if (state.exportMessage != null) {
                        Text(
                            state.exportMessage,
                            color = MaterialTheme.colorScheme.secondary,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (state.lastError != null) {
                        Text(
                            "Error: ${state.lastError}",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        if (state.snapshots.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Export Logs to Device Storage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Saves directly to any folder (Downloads/Documents) via Android Storage Access Framework - zero storage permissions required.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { onSaveToStorage(ExportFormat.FULL_ZIP) }, enabled = !state.isExporting) {
                                Text("Full Bundle (.zip)")
                            }
                            OutlinedButton(onClick = { onSaveToStorage(ExportFormat.DIAGNOSTIC_LOG) }, enabled = !state.isExporting) {
                                Text("Diagnostic (.log)")
                            }
                            OutlinedButton(onClick = { onSaveToStorage(ExportFormat.CSV_METRICS) }, enabled = !state.isExporting) {
                                Text("Table (.csv)")
                            }
                            OutlinedButton(onClick = { onSaveToStorage(ExportFormat.JSON_ALL) }, enabled = !state.isExporting) {
                                Text("Raw (.json)")
                            }
                        }
                    }
                }
            }
        }

        val latest = state.latestSnapshot
        if (latest != null) {
            item { SnapshotEnvironmentCard(latest, onExportJson = { onExportJson(latest) }) }
            item { RunQualityCard(latest) }
            if (latest.warnings.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Validity Warnings", fontWeight = FontWeight.Bold)
                            latest.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            item { QuickUnitGuideCard() }
            item {
                Text(
                    "Latest Metrics (tap any row for plain guide, goal, formula & source)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            items(MetricCatalog.all.filter { latest.metrics.containsKey(it.key) }, key = { it.key }) { spec ->
                val m = latest.metrics[spec.key] ?: return@items
                ExpandableMetricCard(spec = spec, m = m, onOpenUrl = onOpenUrl)
            }
        } else {
            item { QuickUnitGuideCard() }
        }

        item {
            Text(
                "Saved Snapshots (${state.snapshots.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        items(state.snapshots, key = { it.id }) { snap ->
            val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.US).format(Date(snap.timestampMs))
            val q = StatsEngine.assessRunQuality(snap)
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(10.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${snap.label} [${q.quality.name} ${q.score}]", fontWeight = FontWeight.Bold)
                        Text(
                            "$fmt • ${snap.mode.name} • ${snap.environment.rootManager} • SuSFS: ${snap.environment.susfsVersion} • Mount: ${snap.environment.mountMode} • Modules: ${snap.environment.enabledModuleCount}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    IconButton(onClick = { onExportJson(snap) }) {
                        Icon(Icons.Default.Share, contentDescription = "Export JSON")
                    }
                    IconButton(onClick = { vm.deleteSnapshot(snap.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun RunQualityCard(snap: BenchmarkSnapshot) {
    val assessment = StatsEngine.assessRunQuality(snap)
    var showStandard by rememberSaveable(snap.id) { mutableStateOf(false) }
    val container = when (assessment.quality) {
        RunQuality.CLEAN -> MaterialTheme.colorScheme.secondaryContainer
        RunQuality.FAIR -> MaterialTheme.colorScheme.tertiaryContainer
        RunQuality.NOISY -> MaterialTheme.colorScheme.errorContainer
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showStandard = !showStandard }
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Run Quality: ${assessment.quality.label}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${assessment.score}/100",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Icon(
                    imageVector = if (showStandard) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null
                )
            }
            Text(assessment.summary, style = MaterialTheme.typography.bodySmall)
            assessment.reasons.forEach { reason ->
                Text("• $reason", style = MaterialTheme.typography.labelSmall)
            }
            assessment.notes.forEach { note ->
                Text("Info: $note", style = MaterialTheme.typography.labelSmall)
            }
            Text(
                "Tap to ${if (showStandard) "hide" else "view"} universal scoring standard (all kernels & SoCs).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (showStandard) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    "Universal Score Rubric (Starts at 100, Clamped 0–100)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                MetricCatalog.qualityGradeGuide.forEach { (band, desc) ->
                    Text("$band — $desc", style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
                MetricCatalog.qualityRuleGuide.forEach { rule ->
                    Text(
                        "${rule.criterion}: Target ${rule.target} | ${rule.penalty}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(rule.scope, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun QuickUnitGuideCard() {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Quick Guide: Units & How to Read Results",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null
                )
            }
            Text(
                "Lower = faster/lighter for latency, RAM, and boot. 1 ms = 1,000 us = 1,000,000 ns | 1 MB = 1,024 KB. Tap to ${if (expanded) "hide" else "expand"} full unit legend.",
                style = MaterialTheme.typography.bodySmall
            )
            if (expanded) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                MetricCatalog.unitGuide.forEach { item ->
                    Text(
                        "${item.symbol} (${item.name}) • ${item.scale}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(item.meaning, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ExpandableMetricCard(
    spec: MetricSpec,
    m: MetricMeasurement,
    onOpenUrl: (String) -> Unit
) {
    var expanded by rememberSaveable(spec.key) { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(spec.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    MetricCatalog.formatValueWithFriendlyUnit(m.value, spec.unit),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null
                )
            }
            if (m.detail.isNotBlank()) {
                Text(m.detail, style = MaterialTheme.typography.bodySmall)
            }
            if (m.stats != null && m.stats.count > 0) {
                Text(
                    "n=${m.stats.count} | P25=${"%.1f".format(Locale.US, m.stats.p25)} | P75=${"%.1f".format(Locale.US, m.stats.p75)} | P99=${"%.1f".format(Locale.US, m.stats.p99)} | MAD=${"%.1f".format(Locale.US, m.stats.mad)} | CV=${"%.1f".format(Locale.US, m.stats.robustCvPct)}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (expanded) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    "Goal: ${spec.direction.goalLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text("In plain words: ${spec.plainSummary}", style = MaterialTheme.typography.bodySmall)
                Text("Technical detail: ${spec.description}", style = MaterialTheme.typography.labelSmall)
                Text("Formula: ${spec.formula}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                Text("Normal range: ${spec.normalOverheadRange}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
                TextButton(onClick = { onOpenUrl(spec.sourceUrl) }) {
                    Text("Source: ${spec.sourceLabel}")
                }
            }
        }
    }
}

@Composable
private fun SnapshotEnvironmentCard(snap: BenchmarkSnapshot, onExportJson: () -> Unit) {
    val e = snap.environment
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Environment Audit - ${snap.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onExportJson) { Text("JSON") }
            }
            Text("Device: ${e.manufacturer} ${e.deviceModel} | Android ${e.androidVersion} (API ${e.apiLevel}) | ${e.abi}", style = MaterialTheme.typography.bodySmall)
            Text("Kernel: ${e.kernelRelease}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text("App UID: ${e.appUid} | Root: ${if (e.rootUsed) "Active (${e.rootManager})" else "Non-Root"}", style = MaterialTheme.typography.bodySmall)
            Text("SuSFS: ${e.susfsStatus} (${e.susfsVersion}) | Mount: ${e.mountMode}", style = MaterialTheme.typography.bodySmall)
            Text("Zygisk: ${e.zygiskEngine} | LSPosed: ${e.lsposedStatus}", style = MaterialTheme.typography.bodySmall)
            Text("Modules: ${e.enabledModuleCount}/${e.moduleCount} active (Zygisk: ${e.zygiskModuleCount}) | Collector: ${if (e.collectorModuleInstalled) "Installed" else "Not installed"}", style = MaterialTheme.typography.bodySmall)
            val runQPart = e.runnableTasks?.let {
                "RunQ=$it/${StatsEngine.normalizeCpuCores(e.cpuCores)} | "
            } ?: ""
            Text(
                "Stability: Temp=${e.cpuTempC?.let { "%.1fC".format(Locale.US, it) } ?: "N/A"} | ${runQPart}Load1m=${e.loadAvg1m?.let { "%.2f".format(Locale.US, it) } ?: "N/A"} | Gov=${e.cpuGovernor ?: "N/A"} | FD=${snap.openFdsBefore}->${snap.openFdsAfter}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            if (e.hookMarkersInSelfMaps.isNotEmpty()) {
                Text(
                    "Hook markers in /proc/self/maps: ${e.hookMarkersInSelfMaps.joinToString()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

private fun formatSnapshotChipLabel(snap: BenchmarkSnapshot, hasDuplicateLabel: Boolean): String {
    if (!hasDuplicateLabel) return snap.label
    val hm = SimpleDateFormat("HH:mm", Locale.US).format(Date(snap.timestampMs))
    return "${snap.label} ($hm)"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompareTab(
    state: UiState,
    vm: MainViewModel,
    onShareMd: () -> Unit,
    onSaveToStorage: (ExportFormat) -> Unit
) {
    val labelCounts = state.snapshots.groupingBy { it.label }.eachCount()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A/B Comparison (Baseline vs Target)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Both rows list every saved snapshot so you can pick any pair (Delta = Target B - Baseline A). Duplicate names show capture time (HH:mm); set custom labels in Measure for clearer A/B tests.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (state.snapshots.size < 2) {
                        Text("Capture at least 2 snapshots (e.g., Baseline A without modules/SuSFS and Target B with modules/SuSFS enabled).", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Baseline (A - Reference / Before):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                val dup = (labelCounts[s.label] ?: 0) > 1
                                FilterChip(
                                    selected = state.compareBaselineId == s.id,
                                    onClick = { vm.selectCompareBaseline(s.id) },
                                    label = { Text(formatSnapshotChipLabel(s, dup)) }
                                )
                            }
                        }
                        Text("Target (B - Modified / After):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                val dup = (labelCounts[s.label] ?: 0) > 1
                                FilterChip(
                                    selected = state.compareTargetId == s.id,
                                    onClick = { vm.selectCompareTarget(s.id) },
                                    label = { Text(formatSnapshotChipLabel(s, dup)) }
                                )
                            }
                        }
                        if (state.compareBaselineId != null && state.compareBaselineId == state.compareTargetId) {
                            Text(
                                "Baseline (A) and Target (B) currently point to the same snapshot. Pick two different snapshots to compute A/B Delta.",
                                color = MaterialTheme.colorScheme.tertiary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        val report = state.comparisonReport
        if (report != null) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Weighted Composite Overhead (${report.compositeSeverity})", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    report.compositeOverheadPct?.let { "%+.2f%%".format(Locale.US, it) } ?: "N/A",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { onSaveToStorage(ExportFormat.COMPARE_MD) }, enabled = !state.isExporting) {
                                    Text("Save MD")
                                }
                                OutlinedButton(onClick = onShareMd) {
                                    Icon(Icons.Default.Share, contentDescription = "Share")
                                }
                            }
                        }
                        val qA = StatsEngine.assessRunQuality(report.baseline)
                        val qB = StatsEngine.assessRunQuality(report.target)
                        Text(
                            StatsEngine.summarizeComparisonPlain(report),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Run Quality: A=${qA.quality.name} (${qA.score}/100) vs B=${qB.quality.name} (${qB.score}/100) | Mount: ${report.baseline.environment.mountMode} -> ${report.target.environment.mountMode}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            "Normal: < +12% | Elevated: +12% to +25% | High: > +25%. Positive (+) means Target B is slower/heavier than Baseline A.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        HorizontalDivider()
                        Text("Automated Bottleneck Diagnosis", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        report.findings.forEach { f ->
                            val col = when (f.severity) {
                                OverheadSeverity.HIGH -> MaterialTheme.colorScheme.error
                                OverheadSeverity.ELEVATED -> MaterialTheme.colorScheme.tertiary
                                OverheadSeverity.NORMAL -> MaterialTheme.colorScheme.secondary
                            }
                            Text(
                                "[${f.severity}] ${f.domain}: ${f.summary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = col
                            )
                        }
                        if (report.environmentWarnings.isNotEmpty()) {
                            HorizontalDivider()
                            report.environmentWarnings.forEach {
                                Text("Warning: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            items(report.deltas, key = { it.spec.key }) { d ->
                var expanded by rememberSaveable("cmp_${d.spec.key}") { mutableStateOf(false) }
                val pctStr = d.deltaPct?.let { "%+.2f%%".format(Locale.US, it) } ?: "N/A"
                val snrStr = d.snr?.let { "SNR=%.2f".format(Locale.US, it) } ?: "single-point"
                val badgeColor = when (d.severity) {
                    OverheadSeverity.HIGH -> MaterialTheme.colorScheme.error
                    OverheadSeverity.ELEVATED -> MaterialTheme.colorScheme.tertiary
                    OverheadSeverity.NORMAL -> when (d.significance) {
                        Significance.SIGNIFICANT -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.secondary
                    }
                }
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(d.spec.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(pctStr, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = badgeColor)
                        }
                        Text(
                            "A=${MetricCatalog.formatValueWithFriendlyUnit(d.baselineValue, d.spec.unit)} -> B=${MetricCatalog.formatValueWithFriendlyUnit(d.targetValue, d.spec.unit)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            "Delta=${"%+.2f".format(Locale.US, d.deltaAbs)} ${d.spec.unit} • ${d.significance} ($snrStr) • Range check: ${d.severity}",
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColor
                        )
                        Text(
                            "Expected: ${d.spec.normalOverheadRange}",
                            style = MaterialTheme.typography.labelSmall
                        )
                        if (expanded) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
                            Text("Goal: ${d.spec.direction.goalLabel}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            Text("In plain words: ${d.spec.plainSummary}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiModuleTab(
    state: UiState,
    vm: MainViewModel,
    onShareMd: () -> Unit,
    onSaveToStorage: (ExportFormat) -> Unit
) {
    val labelCounts = state.snapshots.groupingBy { it.label }.eachCount()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Multi-Module Interaction Analysis", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Formula: Delta_interaction = Delta_combined - sum(Delta_single_i). Separates linear/additive overhead from super-linear contention (chained hooks, OverlayFS depth, cache/TLB thrashing).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (state.snapshots.size < 4) {
                        Text("Requires at least 4 snapshots: 1 Baseline, >=2 Single-Module snapshots, and 1 Combined snapshot.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("1. Baseline (No target modules):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                val dup = (labelCounts[s.label] ?: 0) > 1
                                FilterChip(
                                    selected = state.multiBaselineId == s.id,
                                    onClick = { vm.selectMultiBaseline(s.id) },
                                    label = { Text(formatSnapshotChipLabel(s, dup)) }
                                )
                            }
                        }
                        Text("2. Single Modules (pick >=2 individual runs):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                val dup = (labelCounts[s.label] ?: 0) > 1
                                FilterChip(
                                    selected = s.id in state.multiSingleIds,
                                    onClick = { vm.toggleMultiSingle(s.id) },
                                    label = { Text(formatSnapshotChipLabel(s, dup)) }
                                )
                            }
                        }
                        Text("3. Combined (All modules active together):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                val dup = (labelCounts[s.label] ?: 0) > 1
                                FilterChip(
                                    selected = state.multiCombinedId == s.id,
                                    onClick = { vm.selectMultiCombined(s.id) },
                                    label = { Text(formatSnapshotChipLabel(s, dup)) }
                                )
                            }
                        }
                        if (state.multiModuleReport == null) {
                            Text(
                                "Pick distinct snapshots for Baseline, at least 2 Single Modules, and Combined to compute interaction overhead.",
                                color = MaterialTheme.colorScheme.tertiary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        val report = state.multiModuleReport
        if (report != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    OutlinedButton(onClick = { onSaveToStorage(ExportFormat.MULTI_MD) }, enabled = !state.isExporting) {
                        Text("Save MD to Storage")
                    }
                    OutlinedButton(onClick = onShareMd) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Text(" Share")
                    }
                }
            }
            items(report.rows) { row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.spec.title, fontWeight = FontWeight.SemiBold)
                        Text(
                            "SumSingles=${"%+.2f".format(Locale.US, row.sumOfSingles)} | Combined=${"%+.2f".format(Locale.US, row.combinedDelta)} | Interaction=${"%+.2f".format(Locale.US, row.interactionDelta)} ${row.spec.unit}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(row.classification, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReferenceTab(onOpenUrl: (String) -> Unit) {
    var glossaryQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    var glossaryExpanded by rememberSaveable { mutableStateOf(false) }

    val selectedCategory = GlossaryCategory.entries.find { it.name == selectedCategoryName }
    val filteredGlossary = remember(glossaryQuery, selectedCategory) {
        MetricCatalog.filterGlossary(glossaryQuery, selectedCategory)
    }
    val showGlossaryItems = glossaryExpanded || glossaryQuery.isNotBlank() || selectedCategory != null

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "30-Second Reading Guide (TL;DR)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    MetricCatalog.quickReadSteps.forEach { (stepTitle, stepBody) ->
                        Text(stepTitle, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(stepBody, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (showGlossaryItems) {
                                    glossaryExpanded = false
                                    glossaryQuery = ""
                                    selectedCategoryName = null
                                } else {
                                    glossaryExpanded = true
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Technical Glossary (${MetricCatalog.glossary.size} terms)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                if (showGlossaryItems) {
                                    "Showing ${filteredGlossary.size} of ${MetricCatalog.glossary.size} terms. Tap header to collapse."
                                } else {
                                    "Plain-English meanings for PSS, VMA, MAD, SNR, RunQ, D-state, SuSFS, OverlayFS, NoMount, PLT, SAF, and more. Search or pick a topic."
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Icon(
                            imageVector = if (showGlossaryItems) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (showGlossaryItems) "Collapse glossary" else "Expand glossary"
                        )
                    }
                    OutlinedTextField(
                        value = glossaryQuery,
                        onValueChange = { if (it.length <= 64) glossaryQuery = it },
                        label = { Text("Search term (e.g., PSS, MAD, SuSFS, RunQ, FD)") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (glossaryQuery.isNotEmpty()) {
                                IconButton(onClick = { glossaryQuery = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedCategory == null && showGlossaryItems,
                            onClick = {
                                selectedCategoryName = null
                                glossaryExpanded = true
                            },
                            label = { Text("All (${MetricCatalog.glossary.size})") }
                        )
                        GlossaryCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = {
                                    if (selectedCategory == cat) {
                                        selectedCategoryName = null
                                    } else {
                                        selectedCategoryName = cat.name
                                        glossaryExpanded = true
                                    }
                                },
                                label = { Text(cat.title) }
                            )
                        }
                    }
                }
            }
        }
        if (showGlossaryItems) {
            if (filteredGlossary.isEmpty()) {
                item(key = "glossary_empty") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val scopeSuffix = selectedCategory?.let { " in ${it.title}" } ?: ""
                            Text(
                                "No glossary terms match \"${glossaryQuery.trim()}\"$scopeSuffix.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                glossaryQuery = ""
                                selectedCategoryName = null
                            }) {
                                Text("Reset")
                            }
                        }
                    }
                }
            } else {
                items(filteredGlossary, key = { "glossary_${it.id}" }) { entry ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    entry.term,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    entry.category.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(entry.plainMeaning, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Why it matters: ${entry.impact}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Units, Symbols & How to Read Results", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Quick rule: Lower values mean faster/lighter for latency, RAM, and boot metrics. In A/B Delta, positive (+) means overhead (slower/heavier) and negative (-) means improvement (faster/lighter).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    MetricCatalog.unitGuide.forEach { u ->
                        Text(
                            "${u.symbol} (${u.name}) — ${u.scale}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(u.meaning, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        "Run Quality Score Standard (0–100, All Kernels & SoCs)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Every capture starts at 100 points and deducts only for universal, hardware-normalized instability signals across all ARM SoCs (Snapdragon, MediaTek, Exynos, Tensor, Kirin, Unisoc) and kernels (Linux 4.14–6.x). Core-normalized RunQ (runnable / cpuCores), thread preemption (involuntary csw), and robust jitter (CV%) prevent false penalties from vendor D-state kernel threads.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    MetricCatalog.qualityGradeGuide.forEach { (band, desc) ->
                        Text(
                            band,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(desc, style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    MetricCatalog.qualityRuleGuide.forEach { rule ->
                        Text(
                            "${rule.criterion} • Target: ${rule.target}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Deduction: ${rule.penalty}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(rule.scope, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Installation & Clean Uninstall", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Install (Non-Root): Download AndroidOverheadMeter-release.apk -> verify SHA-256 -> install -> run NON ROOT ONLY.", style = MaterialTheme.typography.bodySmall)
                    Text("Install (Root + Boot Collector): Grant su to io.github.dlagia.aom in Magisk/KSU/APatch -> optionally flash aom-collector-v${BuildConfig.VERSION_NAME}.zip -> reboot once.", style = MaterialTheme.typography.bodySmall)
                    Text("Clean Uninstall: 1) Uninstall APK (Android wipes /data/user/0/io.github.dlagia.aom automatically). 2) Remove aom_collector in root manager & reboot (uninstall.sh removes /data/adb/aom). 3) Delete any exported logs you saved in Downloads/Documents.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Statistical Basis & Methodology", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("• Robust Statistics: Hyndman-Fan Type-7 Median, P95, P99, IQR, MAD, sigma_MAD = 1.4826 x MAD.", style = MaterialTheme.typography.bodySmall)
                    Text("• Noise-Floor Significance: SNR = |median(B) - median(A)| / sqrt(sigma_A^2 + sigma_B^2 + eps). SIGNIFICANT when SNR >= 2.0 and |Delta%| >= 3.0%.", style = MaterialTheme.typography.bodySmall)
                    Text("• Multi-Module Interaction: Delta_interaction = Delta_combined - sum(Delta_single_i).", style = MaterialTheme.typography.bodySmall)
                    Text("• Zero Zygisk Injection: Never injects into Zygote, eliminating observer effect and allowing objective Zygisk/LSPosed measurement.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Text("Expected Normal Overhead by Layer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        items(MetricCatalog.stackReferences) { band ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(band.layer, fontWeight = FontWeight.Bold)
                    Text("Normal: ${band.normalRange}", style = MaterialTheme.typography.bodySmall)
                    Text("Elevated/High: ${band.elevatedThreshold}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    Text("Key metrics: ${band.primaryMetrics}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    Text(band.notes, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            Text("Primary Documentation & Useful Links", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        items(MetricCatalog.usefulLinks) { link ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenUrl(link.url) }
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("[${link.category}] ${link.title}", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    Text(link.summary, style = MaterialTheme.typography.bodySmall)
                    Text(link.url, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
        item {
            Text("Metric Catalog (Formulas & Sources)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        MetricCategory.entries.forEach { cat ->
            val specs = MetricCatalog.all.filter { it.category == cat }
            item {
                Text(cat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(specs) { spec ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenUrl(spec.sourceUrl) }
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "${spec.title} [${spec.unit}]${if (spec.requiresRoot) " • Root" else " • Non-Root & Root"}",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(spec.description, style = MaterialTheme.typography.bodySmall)
                        Text("Formula: ${spec.formula}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        Text("Normal: ${spec.normalOverheadRange}", style = MaterialTheme.typography.labelSmall)
                        Text("Source: ${spec.sourceLabel} (${spec.sourceUrl})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
