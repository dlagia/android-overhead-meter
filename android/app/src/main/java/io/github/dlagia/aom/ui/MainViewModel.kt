package io.github.dlagia.aom.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.dlagia.aom.collector.BenchmarkRunner
import io.github.dlagia.aom.collector.EnvironmentAudit
import io.github.dlagia.aom.math.StatsEngine
import io.github.dlagia.aom.model.BenchmarkSnapshot
import io.github.dlagia.aom.model.ComparisonReport
import io.github.dlagia.aom.model.LivePreCheck
import io.github.dlagia.aom.model.MultiModuleReport
import io.github.dlagia.aom.model.RunMode
import io.github.dlagia.aom.storage.ExportFormat
import io.github.dlagia.aom.storage.LogExporter
import io.github.dlagia.aom.storage.SnapshotStore
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

data class UiState(
    val isRunning: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "Ready to measure Non-Root, Root, SuSFS, Zygisk, and Hook overhead.",
    val preCheck: LivePreCheck? = null,
    val preCheckUseRoot: Boolean = false,
    val isCheckingPreCheck: Boolean = false,
    val snapshots: List<BenchmarkSnapshot> = emptyList(),
    val latestSnapshot: BenchmarkSnapshot? = null,
    val selectedMode: RunMode = RunMode.AUTO,
    val labelInput: String = "",
    val coldStartComponent: String = "com.android.settings/.Settings",
    val compareBaselineId: String? = null,
    val compareTargetId: String? = null,
    val multiBaselineId: String? = null,
    val multiSingleIds: Set<String> = emptySet(),
    val multiCombinedId: String? = null,
    val isExporting: Boolean = false,
    val exportMessage: String? = null,
    val lastError: String? = null
) {
    val comparisonReport: ComparisonReport?
        get() {
            val base = snapshots.find { it.id == compareBaselineId } ?: return null
            val target = snapshots.find { it.id == compareTargetId } ?: return null
            if (base.id == target.id) return null
            return StatsEngine.compareSnapshots(base, target)
        }

    val multiModuleReport: MultiModuleReport?
        get() {
            val base = snapshots.find { it.id == multiBaselineId } ?: return null
            val combined = snapshots.find { it.id == multiCombinedId } ?: return null
            val singles = snapshots.filter { it.id in multiSingleIds && it.id != base.id && it.id != combined.id }
            if (singles.size < 2) return null
            return StatsEngine.computeMultiModuleInteraction(base, singles, combined)
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val runner = BenchmarkRunner(appContext)
    private val store = SnapshotStore(appContext)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var preCheckJob: Job? = null
    private var exportJob: Job? = null
    private val preCheckSeq = AtomicLong(0L)

    init {
        reloadSnapshots()
        refreshPreCheck()
    }

    fun refreshPreCheck(useRootOverride: Boolean? = null) {
        val useRoot = useRootOverride ?: _uiState.value.preCheckUseRoot
        val seq = preCheckSeq.incrementAndGet()
        preCheckJob?.cancel()
        _uiState.update { it.copy(isCheckingPreCheck = true) }
        preCheckJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val check = runInterruptible { EnvironmentAudit.runLivePreCheck(appContext, useRoot = useRoot) }
                if (preCheckSeq.get() == seq) {
                    _uiState.update { it.copy(preCheck = check, isCheckingPreCheck = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (preCheckSeq.get() == seq) {
                    _uiState.update { it.copy(isCheckingPreCheck = false) }
                }
            }
        }
    }

    fun setPreCheckUseRoot(enabled: Boolean) {
        _uiState.update { it.copy(preCheckUseRoot = enabled) }
        refreshPreCheck(useRootOverride = enabled)
    }

    fun reportUiError(message: String) {
        _uiState.update { it.copy(lastError = message, exportMessage = null) }
    }

    fun setMode(mode: RunMode) {
        val nextPreCheckRoot = when (mode) {
            RunMode.ROOT_FULL -> true
            RunMode.NON_ROOT_ONLY -> false
            RunMode.AUTO -> _uiState.value.preCheckUseRoot
        }
        val rootToggleChanged = nextPreCheckRoot != _uiState.value.preCheckUseRoot
        _uiState.update { it.copy(selectedMode = mode, preCheckUseRoot = nextPreCheckRoot) }
        if (rootToggleChanged) {
            refreshPreCheck(useRootOverride = nextPreCheckRoot)
        }
    }

    fun setLabel(label: String) {
        _uiState.update { it.copy(labelInput = label) }
    }

    fun setColdStartComponent(component: String) {
        _uiState.update { it.copy(coldStartComponent = component) }
    }

    fun selectCompareBaseline(id: String) {
        _uiState.update { it.copy(compareBaselineId = id) }
    }

    fun selectCompareTarget(id: String) {
        _uiState.update { it.copy(compareTargetId = id) }
    }

    fun selectMultiBaseline(id: String) {
        _uiState.update { it.copy(multiBaselineId = id) }
    }

    fun toggleMultiSingle(id: String) {
        _uiState.update { state ->
            val next = if (id in state.multiSingleIds) state.multiSingleIds - id else state.multiSingleIds + id
            state.copy(multiSingleIds = next)
        }
    }

    fun selectMultiCombined(id: String) {
        _uiState.update { it.copy(multiCombinedId = id) }
    }

    fun runBenchmark() {
        if (_uiState.value.isRunning || activeJob?.isActive == true) return
        val current = _uiState.value
        val snapshotLabel = current.labelInput.ifBlank {
            when (current.selectedMode) {
                RunMode.NON_ROOT_ONLY -> "Non-Root Run"
                RunMode.ROOT_FULL -> "Root Full Run"
                RunMode.AUTO -> "Auto Run"
            }
        }
        val mode = current.selectedMode
        val component = current.coldStartComponent.trim()

        // Mark running synchronously before launch to prevent rapid double-tap races.
        _uiState.update {
            it.copy(isRunning = true, progress = 0.02f, statusText = "Starting benchmark...", lastError = null)
        }
        activeJob = viewModelScope.launch {
            try {
                val snap = runner.run(
                    label = snapshotLabel,
                    mode = mode,
                    coldStartComponent = component
                ) { p, msg ->
                    _uiState.update { it.copy(progress = p, statusText = msg) }
                }
                withContext(Dispatchers.IO) { store.save(snap) }
                val all = withContext(Dispatchers.IO) { store.loadAll() }
                val enableRootPreCheck = _uiState.value.preCheckUseRoot ||
                    (snap.environment.rootUsed && mode != RunMode.NON_ROOT_ONLY)
                _uiState.update { state ->
                    state.copy(
                        isRunning = false,
                        progress = 1f,
                        statusText = "Saved snapshot '${snap.label}' (${snap.metrics.size} metrics).",
                        snapshots = all,
                        latestSnapshot = snap,
                        labelInput = "",
                        preCheckUseRoot = enableRootPreCheck,
                        compareBaselineId = state.compareBaselineId ?: all.lastOrNull()?.id,
                        compareTargetId = snap.id
                    )
                }
                refreshPreCheck(useRootOverride = enableRootPreCheck)
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(isRunning = false, progress = 0f, statusText = "Benchmark cancelled.")
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRunning = false,
                        progress = 0f,
                        statusText = "Benchmark failed.",
                        lastError = e.message ?: "Unknown error"
                    )
                }
            } finally {
                if (activeJob === currentCoroutineContext()[Job]) {
                    activeJob = null
                }
            }
        }
    }

    fun cancelRun() {
        activeJob?.cancel()
    }

    fun deleteSnapshot(id: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    store.delete(id)
                    store.loadAll()
                }
            }
            result.onSuccess { all ->
                _uiState.update { state ->
                    val nextTarget = if (state.compareTargetId == id) all.firstOrNull()?.id else state.compareTargetId
                    val nextBaseline = if (state.compareBaselineId == id) {
                        all.lastOrNull { it.id != nextTarget }?.id ?: all.firstOrNull()?.id
                    } else {
                        state.compareBaselineId
                    }
                    state.copy(
                        snapshots = all,
                        latestSnapshot = if (state.latestSnapshot?.id == id) all.firstOrNull() else state.latestSnapshot,
                        compareBaselineId = nextBaseline,
                        compareTargetId = nextTarget,
                        multiBaselineId = if (state.multiBaselineId == id) null else state.multiBaselineId,
                        multiSingleIds = state.multiSingleIds - id,
                        multiCombinedId = if (state.multiCombinedId == id) null else state.multiCombinedId
                    )
                }
            }.onFailure { e ->
                reportUiError("Failed to delete snapshot: ${e.message ?: "storage error"}")
            }
        }
    }

    fun exportSnapshotJson(snapshot: BenchmarkSnapshot, onReady: (File) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.exportSnapshotJson(snapshot) } }
            result.onSuccess(onReady)
                .onFailure { e -> reportUiError("Failed to prepare JSON export: ${e.message ?: "storage error"}") }
        }
    }

    fun exportComparisonReport(onReady: (File) -> Unit) {
        val report = _uiState.value.comparisonReport ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.exportComparisonMarkdown(report) } }
            result.onSuccess(onReady)
                .onFailure { e -> reportUiError("Failed to prepare A/B report: ${e.message ?: "storage error"}") }
        }
    }

    fun exportMultiModuleReport(onReady: (File) -> Unit) {
        val report = _uiState.value.multiModuleReport ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.exportMultiModuleMarkdown(report) } }
            result.onSuccess(onReady)
                .onFailure { e -> reportUiError("Failed to prepare multi-module report: ${e.message ?: "storage error"}") }
        }
    }

    fun writeExportToUri(uri: Uri, format: ExportFormat) {
        if (_uiState.value.isExporting || exportJob?.isActive == true) return
        val state = _uiState.value
        if (state.snapshots.isEmpty()) {
            _uiState.update { it.copy(exportMessage = "No snapshots available to export.") }
            return
        }
        _uiState.update {
            it.copy(isExporting = true, exportMessage = "Writing ${format.label} to device storage...", lastError = null)
        }
        exportJob = viewModelScope.launch {
            try {
                val result = try {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val includeRoot = state.selectedMode != RunMode.NON_ROOT_ONLY
                            // Validate prerequisites and gather root dump BEFORE opening the SAF stream so
                            // failed/cancelled exports never hold open FDs during su or leave 0-byte files.
                            val cmpReport = if (format == ExportFormat.COMPARE_MD) {
                                state.comparisonReport
                                    ?: error("Select two distinct snapshots in A/B Delta first.")
                            } else {
                                state.comparisonReport
                            }
                            val multiReport = if (format == ExportFormat.MULTI_MD) {
                                state.multiModuleReport
                                    ?: error("Select Baseline, >=2 Singles, and Combined in Multi-Mod first.")
                            } else {
                                state.multiModuleReport
                            }
                            val sysAudit = if (format == ExportFormat.DIAGNOSTIC_LOG || format == ExportFormat.FULL_ZIP) {
                                runInterruptible { LogExporter.collectSystemAuditDump(includeRoot) }
                            } else {
                                null
                            }
                            val out = appContext.contentResolver.openOutputStream(uri, "wt")
                                ?: error("Unable to open destination file stream.")
                            out.use { stream ->
                                when (format) {
                                    ExportFormat.JSON_ALL -> {
                                        stream.write(
                                            LogExporter.buildAllSnapshotsJson(state.snapshots)
                                                .toByteArray(StandardCharsets.UTF_8)
                                        )
                                    }
                                    ExportFormat.CSV_METRICS -> {
                                        stream.write(
                                            LogExporter.buildMetricsCsv(state.snapshots)
                                                .toByteArray(StandardCharsets.UTF_8)
                                        )
                                    }
                                    ExportFormat.DIAGNOSTIC_LOG -> {
                                        val logText = LogExporter.buildDiagnosticLog(
                                            snapshots = state.snapshots,
                                            comparison = cmpReport,
                                            multiModule = multiReport,
                                            rootAuditLog = sysAudit
                                        )
                                        stream.write(logText.toByteArray(StandardCharsets.UTF_8))
                                    }
                                    ExportFormat.COMPARE_MD -> {
                                        stream.write(
                                            LogExporter.buildComparisonMarkdownText(cmpReport!!)
                                                .toByteArray(StandardCharsets.UTF_8)
                                        )
                                    }
                                    ExportFormat.MULTI_MD -> {
                                        stream.write(
                                            LogExporter.buildMultiModuleMarkdownText(multiReport!!)
                                                .toByteArray(StandardCharsets.UTF_8)
                                        )
                                    }
                                    ExportFormat.FULL_ZIP -> {
                                        LogExporter.writeFullZipBundle(
                                            output = stream,
                                            snapshots = state.snapshots,
                                            comparison = cmpReport,
                                            multiModule = multiReport,
                                            rootAuditLog = sysAudit
                                        )
                                    }
                                }
                                stream.flush()
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    _uiState.update { it.copy(isExporting = false, exportMessage = null) }
                    throw e
                }
                val err = result.exceptionOrNull()
                if (err is CancellationException) {
                    _uiState.update { it.copy(isExporting = false, exportMessage = null) }
                    throw err
                }
                _uiState.update {
                    if (result.isSuccess) {
                        it.copy(
                            isExporting = false,
                            exportMessage = "Saved ${format.label} to device storage.",
                            lastError = null
                        )
                    } else {
                        it.copy(
                            isExporting = false,
                            exportMessage = null,
                            lastError = "Export failed: ${err?.message ?: "unknown error"}"
                        )
                    }
                }
            } finally {
                if (exportJob === currentCoroutineContext()[Job]) {
                    exportJob = null
                }
            }
        }
    }

    private fun reloadSnapshots() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.loadAll() } }
            result.onSuccess { all ->
                _uiState.update {
                    it.copy(
                        snapshots = all,
                        latestSnapshot = all.firstOrNull(),
                        compareBaselineId = all.getOrNull(1)?.id ?: all.firstOrNull()?.id,
                        compareTargetId = all.firstOrNull()?.id
                    )
                }
            }.onFailure { e ->
                reportUiError("Failed to load saved snapshots: ${e.message ?: "storage error"}")
            }
        }
    }

    override fun onCleared() {
        activeJob?.cancel()
        preCheckJob?.cancel()
        exportJob?.cancel()
        super.onCleared()
    }
}
