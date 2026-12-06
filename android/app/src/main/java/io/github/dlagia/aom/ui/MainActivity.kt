package io.github.dlagia.aom.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.MetricCatalog
import io.github.dlagia.aom.model.MetricCategory
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.model.Significance
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val context = LocalContext.current

    fun shareFile(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Bagikan Laporan Overhead"))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Android Overhead Meter") }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Speed, contentDescription = "Ukur") },
                    label = { Text("Ukur") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.CompareArrows, contentDescription = "A/B") },
                    label = { Text("A/B Delta") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.Hub, contentDescription = "Multi") },
                    label = { Text("Multi-Modul") }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(Icons.Default.MenuBook, contentDescription = "Sumber") },
                    label = { Text("Dasar & Sumber") }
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
                0 -> MeasureTab(state = state, vm = vm)
                1 -> CompareTab(state = state, vm = vm, onExport = { vm.exportComparisonReport(::shareFile) })
                2 -> MultiModuleTab(state = state, vm = vm, onExport = { vm.exportMultiModuleReport(::shareFile) })
                3 -> SourcesTab()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeasureTab(state: UiState, vm: MainViewModel) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pengambilan Snapshot", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = state.labelInput,
                        onValueChange = vm::setLabel,
                        label = { Text("Label Snapshot (cth: Baseline Stock, KSU+SuSFS, ReZygisk+LSPosed)") },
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
                    if (state.selectedMode == RunMode.ROOT_FULL) {
                        OutlinedTextField(
                            value = state.coldStartComponent,
                            onValueChange = vm::setColdStartComponent,
                            label = { Text("Target Cold-Start (pkg/.Activity)") },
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
                            Text(if (state.isRunning) "Mengukur..." else "Mulai Pengukuran")
                        }
                        if (state.isRunning) {
                            OutlinedButton(onClick = vm::cancelRun) {
                                Text("Batal")
                            }
                        }
                    }
                    if (state.isRunning) {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    Text(state.statusText, style = MaterialTheme.typography.bodySmall)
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

        val latest = state.latestSnapshot
        if (latest != null) {
            item { SnapshotEnvironmentCard(latest) }
            if (latest.warnings.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Peringatan Validitas", fontWeight = FontWeight.Bold)
                            latest.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            items(MetricCatalog.all.filter { latest.metrics.containsKey(it.key) }) { spec ->
                val m = latest.metrics[spec.key] ?: return@items
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(spec.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(
                                "${"%.2f".format(m.value)} ${spec.unit}",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (m.detail.isNotBlank()) {
                            Text(m.detail, style = MaterialTheme.typography.bodySmall)
                        }
                        if (m.stats != null && m.stats.count > 0) {
                            Text(
                                "n=${m.stats.count} | MAD=${"%.1f".format(m.stats.mad)} | IQR=${"%.1f".format(m.stats.iqr)} | CV=${"%.1f".format(m.stats.robustCvPct)}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                "Snapshot Tersimpan (${state.snapshots.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        items(state.snapshots, key = { it.id }) { snap ->
            val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date(snap.timestampMs))
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(10.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(snap.label, fontWeight = FontWeight.Bold)
                        Text(
                            "$fmt • ${snap.mode.name} • ${snap.environment.rootManager} • SuSFS: ${snap.environment.susfsVersion} • Modul: ${snap.environment.enabledModuleCount}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    IconButton(onClick = { vm.deleteSnapshot(snap.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Hapus")
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SnapshotEnvironmentCard(snap: BenchmarkSnapshot) {
    val e = snap.environment
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Audit Lingkungan — ${snap.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("Device: ${e.manufacturer} ${e.deviceModel} | Android ${e.androidVersion} (API ${e.apiLevel}) | ${e.abi}", style = MaterialTheme.typography.bodySmall)
            Text("Kernel: ${e.kernelRelease}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text("App UID: ${e.appUid} | Root: ${if (e.rootUsed) "Aktif (${e.rootManager})" else "Non-Root"}", style = MaterialTheme.typography.bodySmall)
            Text("SuSFS: ${e.susfsStatus} (${e.susfsVersion}) | Zygisk: ${e.zygiskEngine} | LSPosed: ${e.lsposedStatus}", style = MaterialTheme.typography.bodySmall)
            Text("Modul: ${e.enabledModuleCount}/${e.moduleCount} aktif (Zygisk: ${e.zygiskModuleCount}) | Collector: ${if (e.collectorModuleInstalled) "Terpasang" else "Belum"}", style = MaterialTheme.typography.bodySmall)
            Text(
                "Stabilitas: Temp=${e.cpuTempC?.let { "%.1fC".format(it) } ?: "N/A"} | Load1m=${e.loadAvg1m?.let { "%.2f".format(it) } ?: "N/A"} | Battery=${e.batteryPct?.let { "$it%" } ?: "N/A"} | FD=${snap.openFdsBefore}->${snap.openFdsAfter}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            if (e.hookMarkersInSelfMaps.isNotEmpty()) {
                Text(
                    "Marker hook di /proc/self/maps: ${e.hookMarkersInSelfMaps.joinToString()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompareTab(state: UiState, vm: MainViewModel, onExport: () -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Perbandingan A/B (Baseline vs Target)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (state.snapshots.size < 2) {
                        Text("Ambil minimal 2 snapshot (mis. Baseline A tanpa modul/SuSFS dan Target B dengan modul/SuSFS aktif).", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Baseline (A):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                FilterChip(
                                    selected = state.compareBaselineId == s.id,
                                    onClick = { vm.selectCompareBaseline(s.id) },
                                    label = { Text(s.label) }
                                )
                            }
                        }
                        Text("Target (B):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                FilterChip(
                                    selected = state.compareTargetId == s.id,
                                    onClick = { vm.selectCompareTarget(s.id) },
                                    label = { Text(s.label) }
                                )
                            }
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
                                Text("Indeks Overhead Komposit (Tertimbang)", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    report.compositeOverheadPct?.let { "%+.2f%%".format(it) } ?: "N/A",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(onClick = onExport) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Text(" Export MD")
                            }
                        }
                        Text(
                            "Positif (+) = Target B lebih lambat/berat dari Baseline A. Negatif (-) = lebih cepat/ringan.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (report.environmentWarnings.isNotEmpty()) {
                            HorizontalDivider()
                            report.environmentWarnings.forEach {
                                Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            items(report.deltas) { d ->
                val pctStr = d.deltaPct?.let { "%+.2f%%".format(it) } ?: "N/A"
                val snrStr = d.snr?.let { "SNR=%.2f".format(it) } ?: "single-point"
                val badgeColor = when (d.significance) {
                    Significance.SIGNIFICANT -> MaterialTheme.colorScheme.error
                    Significance.MARGINAL -> MaterialTheme.colorScheme.tertiary
                    Significance.NOISE -> MaterialTheme.colorScheme.secondary
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(d.spec.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(pctStr, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = badgeColor)
                        }
                        Text(
                            "A=${"%.2f".format(d.baselineValue)} -> B=${"%.2f".format(d.targetValue)} ${d.spec.unit} (Δ=${"%+.2f".format(d.deltaAbs)})",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            "${d.significance} ($snrStr)",
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColor
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiModuleTab(state: UiState, vm: MainViewModel, onExport: () -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Analisis Interaksi Multi-Modul", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Rumus: Δ_interaction = Δ_combined - Σ(Δ_single_i). Memisahkan overhead linear vs super-linear (hook chaining, overlayfs depth, cache contention).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (state.snapshots.size < 4) {
                        Text("Butuh minimal 4 snapshot: 1 Baseline, ≥2 Modul Tunggal (A, B, ...), dan 1 Gabungan (A+B+...).", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("1. Baseline:", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                FilterChip(
                                    selected = state.multiBaselineId == s.id,
                                    onClick = { vm.selectMultiBaseline(s.id) },
                                    label = { Text(s.label) }
                                )
                            }
                        }
                        Text("2. Modul Tunggal (pilih ≥2):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                FilterChip(
                                    selected = s.id in state.multiSingleIds,
                                    onClick = { vm.toggleMultiSingle(s.id) },
                                    label = { Text(s.label) }
                                )
                            }
                        }
                        Text("3. Gabungan (Semua Aktif):", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.snapshots.forEach { s ->
                                FilterChip(
                                    selected = state.multiCombinedId == s.id,
                                    onClick = { vm.selectMultiCombined(s.id) },
                                    label = { Text(s.label) }
                                )
                            }
                        }
                    }
                }
            }
        }

        val report = state.multiModuleReport
        if (report != null) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    OutlinedButton(onClick = onExport) {
                        Icon(Icons.Default.Share, contentDescription = null)
                        Text(" Export Multi-Modul MD")
                    }
                }
            }
            items(report.rows) { row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.spec.title, fontWeight = FontWeight.SemiBold)
                        Text(
                            "ΣSingle=${"%+.2f".format(row.sumOfSingles)} | Combined=${"%+.2f".format(row.combinedDelta)} | Interaksi=${"%+.2f".format(row.interactionDelta)} ${row.spec.unit}",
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

@Composable
private fun SourcesTab() {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Dasar Perhitungan & Sumber Primer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("• Statistik Robust: Median (Hyndman-Fan type 7), P95, IQR, MAD, σ_MAD = 1.4826 × MAD.", style = MaterialTheme.typography.bodySmall)
                    Text("• Signifikansi A/B: SNR = |median(B) - median(A)| / sqrt(σ_A² + σ_B² + ε). SIGNIFICANT jika SNR ≥ 2.0 & |Δ%| ≥ 3%.", style = MaterialTheme.typography.bodySmall)
                    Text("• Interaksi Multi-Modul: Δ_interaction = Δ_combined - ΣΔ_i.", style = MaterialTheme.typography.bodySmall)
                    Text("• Tanpa Zygisk/LSPosed Injection: Alat tidak menyuntik Zygote agar zero observer-effect dan bisa mengukur Zygisk/LSPosed itu sendiri.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        MetricCategory.entries.forEach { cat ->
            val specs = MetricCatalog.all.filter { it.category == cat }
            item {
                Text(cat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(specs) { spec ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "${spec.title} [${spec.unit}]${if (spec.requiresRoot) " • Root" else " • Non-Root & Root"}",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(spec.description, style = MaterialTheme.typography.bodySmall)
                        Text("Rumus: ${spec.formula}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        Text("Sumber: ${spec.source}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
