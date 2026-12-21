package io.duox.filemanager.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.duox.filemanager.data.BookmarkRepository
import io.duox.filemanager.data.StorageLocator
import io.duox.filemanager.domain.model.AppSettings
import io.duox.filemanager.domain.model.BatchRenameSpec
import io.duox.filemanager.domain.model.Bookmark
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.ConflictInfo
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.FileProperties
import io.duox.filemanager.domain.model.OperationKind
import io.duox.filemanager.domain.model.OperationProgress
import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.domain.model.QuickAccessItem
import io.duox.filemanager.domain.model.SortSpec
import io.duox.filemanager.domain.model.StorageVolume
import io.duox.filemanager.domain.pane.DualPaneState
import io.duox.filemanager.domain.pane.PaneReducer
import io.duox.filemanager.engine.ConflictHandler
import io.duox.filemanager.engine.FileEngine
import io.duox.filemanager.engine.MimeTypes
import io.duox.filemanager.engine.Names
import io.duox.filemanager.engine.ZipProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PaneListing(
    val items: List<FileItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

data class BrowserDialogs(
    val createFolder: Boolean = false,
    val createFile: Boolean = false,
    val rename: Boolean = false,
    val batchRename: Boolean = false,
    val delete: Boolean = false,
    val zipName: Boolean = false,
    val extract: Boolean = false,
    val properties: FileProperties? = null,
    val propertiesSize: Long? = null,
    val propertiesHash: String? = null,
    val conflict: ConflictInfo? = null,
    val more: Boolean = false,
    val sort: Boolean = false,
    val newMenu: Boolean = false,
)

sealed class OpenRequest {
    data object Handled : OpenRequest()
    data class Editor(val path: String) : OpenRequest()
    data class External(val file: java.io.File) : OpenRequest()
    data class UnsupportedArchive(val item: FileItem) : OpenRequest()
}

data class BrowserUiState(
    val panes: DualPaneState,
    val listings: Map<PaneId, PaneListing> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    val bookmarks: List<Bookmark> = emptyList(),
    val volumes: List<StorageVolume> = emptyList(),
    val quickAccess: List<QuickAccessItem> = emptyList(),
    val progress: OperationProgress? = null,
    val message: String? = null,
    val dialogs: BrowserDialogs = BrowserDialogs(),
    val drawerOpen: Boolean = false,
    val pendingOpen: String? = null,
)

class DualPaneViewModel(
    private val engine: FileEngine,
    private val storage: StorageLocator,
    private val bookmarks: BookmarkRepository,
    private val archiveCacheDir: java.io.File,
) : ViewModel() {

    private val home = storage.primaryRoot().absolutePath
    private val _state = MutableStateFlow(
        BrowserUiState(
            panes = PaneReducer.initial(home, home),
            volumes = storage.volumes(),
            quickAccess = storage.quickAccess(),
        ),
    )
    val state: StateFlow<BrowserUiState> = _state

    private var operationJob: Job? = null
    @Volatile private var operationCancelled = false
    private var conflictWaiter: CompletableDeferred<Pair<ConflictPolicy, Boolean>>? = null
    private var stickyConflict: ConflictPolicy? = null

    init {
        viewModelScope.launch {
            bookmarks.bookmarks.collect { items ->
                _state.update { it.copy(bookmarks = items) }
            }
        }
        refreshAll()
    }

    fun applySettings(settings: AppSettings) {
        val previous = _state.value.settings
        _state.update { it.copy(settings = settings) }
        if (previous.showHidden != settings.showHidden) refreshAll()
    }

    fun setDrawer(open: Boolean) = _state.update { it.copy(drawerOpen = open) }
    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun setActivePane(id: PaneId) {
        _state.update { it.copy(panes = PaneReducer.setActivePane(it.panes, id)) }
    }

    fun navigate(path: String, paneId: PaneId = _state.value.panes.activePane) {
        _state.update { it.copy(panes = PaneReducer.navigate(it.panes, paneId, path), drawerOpen = false) }
        refresh(paneId)
    }

    fun openItem(item: FileItem, paneId: PaneId): OpenRequest {
        setActivePane(paneId)
        val tab = _state.value.panes.pane(paneId).activeTab
        if (tab.selection.isNotEmpty()) {
            toggleSelection(item.path, paneId)
            return OpenRequest.Handled
        }
        return when {
            item.isDirectory -> {
                navigate(item.path, paneId)
                OpenRequest.Handled
            }
            MimeTypes.isZip(item.name) || item.isArchive -> {
                openZip(item, paneId)
                OpenRequest.Handled
            }
            MimeTypes.isUnsupportedArchive(item.name) -> {
                fail("archive_unsupported")
                OpenRequest.UnsupportedArchive(item)
            }
            item.isVirtual -> {
                openVirtualFile(item)
                OpenRequest.Handled
            }
            MimeTypes.isText(item.name) -> OpenRequest.Editor(item.path)
            else -> OpenRequest.External(java.io.File(item.path))
        }
    }

    private fun openZip(item: FileItem, paneId: PaneId) {
        if (!item.isVirtual) {
            val file = java.io.File(item.path)
            when (engine.probeZip(file)) {
                ZipProbe.OK -> navigate(BrowseLocation.Zip(file.absolutePath, "").displayPath, paneId)
                ZipProbe.ENCRYPTED -> fail("zip_encrypted")
                ZipProbe.INVALID -> fail("zip_invalid")
            }
            return
        }
        val location = BrowseLocation.parse(item.path) as? BrowseLocation.Zip ?: return fail("zip_invalid")
        val cacheFile = nestedCacheFile(location)
        runOperation(OperationKind.EXTRACT) {
            engine.materializeZipEntry(
                zipFile = java.io.File(location.zipPath),
                innerPath = location.innerPath,
                destination = cacheFile,
                cancelled = { operationCancelled },
                progress = { publishProgress(it) },
            )
            when (engine.probeZip(cacheFile)) {
                ZipProbe.OK -> Unit
                ZipProbe.ENCRYPTED -> error("zip_encrypted")
                ZipProbe.INVALID -> error("zip_invalid")
            }
        }
        viewModelScope.launch {
            operationJob?.join()
            if (cacheFile.exists() && engine.probeZip(cacheFile) == ZipProbe.OK) {
                navigate(BrowseLocation.Zip(cacheFile.absolutePath, "").displayPath, paneId)
            }
        }
    }

    private fun openVirtualFile(item: FileItem) {
        val location = BrowseLocation.parse(item.path) as? BrowseLocation.Zip ?: return fail("zip_invalid")
        val cacheFile = nestedCacheFile(location)
        runOperation(OperationKind.EXTRACT) {
            engine.materializeZipEntry(
                zipFile = java.io.File(location.zipPath),
                innerPath = location.innerPath,
                destination = cacheFile,
                cancelled = { operationCancelled },
                progress = { publishProgress(it) },
            )
        }
        viewModelScope.launch {
            operationJob?.join()
            if (!cacheFile.exists()) return@launch
            _state.update { it.copy(pendingOpen = cacheFile.absolutePath) }
        }
    }

    fun consumePendingOpen(): String? {
        val path = _state.value.pendingOpen
        if (path != null) _state.update { it.copy(pendingOpen = null) }
        return path
    }

    private fun nestedCacheFile(location: BrowseLocation.Zip): java.io.File {
        archiveCacheDir.mkdirs()
        val key = (location.zipPath + "!" + location.innerPath).hashCode().toUInt().toString(16)
        val safeName = location.innerPath.substringAfterLast('/').ifBlank { "entry" }
        return java.io.File(archiveCacheDir, "$key-$safeName")
    }

    fun goBack() = mutateActive { PaneReducer.goBack(it, it.activePane) }
    fun goForward() = mutateActive { PaneReducer.goForward(it, it.activePane) }
    fun goUp() = mutateActive { PaneReducer.goUp(it, it.activePane) }

    fun addTab() {
        val pane = _state.value.panes.activePane
        _state.update { it.copy(panes = PaneReducer.addTab(it.panes, pane)) }
        refresh(pane)
    }

    fun closeTab(index: Int) {
        val pane = _state.value.panes.activePane
        _state.update { it.copy(panes = PaneReducer.closeTab(it.panes, pane, index)) }
        refresh(pane)
    }

    fun selectTab(paneId: PaneId, index: Int) {
        _state.update { it.copy(panes = PaneReducer.selectTab(it.panes, paneId, index)) }
        refresh(paneId)
    }

    fun setFilter(value: String) {
        val pane = _state.value.panes.activePane
        _state.update { it.copy(panes = PaneReducer.setFilter(it.panes, pane, value)) }
        refresh(pane)
    }

    fun setSort(sort: SortSpec) {
        val pane = _state.value.panes.activePane
        _state.update {
            it.copy(
                panes = PaneReducer.setSort(it.panes, pane, sort),
                dialogs = it.dialogs.copy(sort = false),
            )
        }
        refresh(pane)
    }

    fun toggleSelection(path: String, paneId: PaneId = _state.value.panes.activePane) {
        _state.update { it.copy(panes = PaneReducer.toggleSelection(it.panes, paneId, path)) }
    }

    fun selectAll() {
        val pane = _state.value.panes.activePane
        val paths = listing(pane).items.map { it.path }
        _state.update { it.copy(panes = PaneReducer.selectAll(it.panes, pane, paths)) }
    }

    fun invertSelection() {
        val pane = _state.value.panes.activePane
        val paths = listing(pane).items.map { it.path }
        _state.update { it.copy(panes = PaneReducer.invertSelection(it.panes, pane, paths)) }
    }

    fun clearSelection() {
        val pane = _state.value.panes.activePane
        _state.update { it.copy(panes = PaneReducer.clearSelection(it.panes, pane)) }
    }

    fun swapPanes() {
        _state.update { it.copy(panes = PaneReducer.swapPanes(it.panes)) }
        refreshAll()
    }

    fun refreshAll() {
        refresh(PaneId.LEFT)
        refresh(PaneId.RIGHT)
    }

    fun refresh(paneId: PaneId) {
        val tab = _state.value.panes.pane(paneId).activeTab
        val settings = _state.value.settings
        _state.update { current ->
            current.copy(listings = current.listings + (paneId to listing(paneId).copy(loading = true, error = null)))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    engine.list(BrowseLocation.parse(tab.location), settings.showHidden, tab.sort, tab.filter)
                }
            }
            _state.update { current ->
                val listing = result.fold(
                    onSuccess = { PaneListing(items = it, loading = false) },
                    onFailure = { PaneListing(loading = false, error = it.message ?: "error") },
                )
                current.copy(listings = current.listings + (paneId to listing))
            }
        }
    }

    fun showDialog(update: (BrowserDialogs) -> BrowserDialogs) {
        _state.update { it.copy(dialogs = update(it.dialogs)) }
    }

    fun createFolder(name: String) {
        val parent = writableDir() ?: return fail("need_other_pane")
        runCatching { engine.createFolder(parent, name) }
            .onSuccess {
                showDialog { it.copy(createFolder = false) }
                refreshAll()
            }
            .onFailure { fail(it.message ?: "invalid_name") }
    }

    fun createFile(name: String) {
        val parent = writableDir() ?: return fail("need_other_pane")
        runCatching { engine.createFile(parent, name) }
            .onSuccess {
                showDialog { it.copy(createFile = false) }
                refreshAll()
            }
            .onFailure { fail(it.message ?: "invalid_name") }
    }

    fun rename(name: String) {
        val selected = selectedFiles()
        if (selected.size != 1) return fail("need_selection")
        runCatching { engine.rename(selected.first(), name) }
            .onSuccess {
                showDialog { it.copy(rename = false) }
                clearSelection()
                refreshAll()
            }
            .onFailure { fail(it.message ?: "invalid_name") }
    }

    fun batchRename(spec: BatchRenameSpec) {
        val selected = selectedFiles()
        if (selected.isEmpty()) return fail("need_selection")
        runCatching { engine.batchRename(selected, spec) }
            .onSuccess {
                showDialog { it.copy(batchRename = false) }
                clearSelection()
                refreshAll()
            }
            .onFailure { fail(it.message ?: "invalid_name") }
    }

    fun requestDelete() {
        if (selectedItems().isEmpty()) return fail("need_selection")
        if (_state.value.settings.confirmDelete) {
            showDialog { it.copy(delete = true) }
        } else {
            confirmDelete()
        }
    }

    fun confirmDelete() {
        val targets = selectedFiles()
        showDialog { it.copy(delete = false) }
        runOperation(OperationKind.DELETE) {
            engine.delete(targets, cancelled = { operationCancelled }, progress = { publishProgress(it) })
        }
    }

    fun copyToOther() = transfer(move = false)
    fun moveToOther() = transfer(move = true)

    fun compressSelected(name: String) {
        val sources = selectedFiles()
        val destDir = writableDir() ?: return fail("need_other_pane")
        if (sources.isEmpty()) return fail("need_selection")
        val zipName = if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"
        if (!Names.isValid(zipName)) return fail("invalid_name")
        showDialog { it.copy(zipName = false) }
        runOperation(OperationKind.ZIP) {
            engine.compressZip(sources, File(destDir, zipName), cancelled = { operationCancelled }, progress = { publishProgress(it) })
        }
    }

    fun extractSelected(toOtherPane: Boolean, subfolder: Boolean) {
        val selected = selectedItems()
        val nested = selected.singleOrNull()?.takeIf { MimeTypes.isZip(it.name) && it.isVirtual }
        val destBase = if (toOtherPane) otherWritableDir() else writableDir()
        val dest = destBase ?: return fail("need_other_pane")
        showDialog { it.copy(extract = false) }
        if (nested != null) {
            val location = BrowseLocation.parse(nested.path) as? BrowseLocation.Zip ?: return fail("zip_invalid")
            val cacheFile = nestedCacheFile(location)
            val target = if (subfolder) File(dest, nested.name.substringBeforeLast('.')) else dest
            runOperation(OperationKind.EXTRACT) {
                engine.materializeZipEntry(
                    zipFile = File(location.zipPath),
                    innerPath = location.innerPath,
                    destination = cacheFile,
                    cancelled = { operationCancelled },
                    progress = { publishProgress(it) },
                )
                engine.extractZip(
                    zipFile = cacheFile,
                    destinationDir = target,
                    policy = ConflictPolicy.ASK,
                    conflictHandler = conflictHandler(),
                    cancelled = { operationCancelled },
                    progress = { publishProgress(it) },
                )
            }
            return
        }
        val zip = selected.firstOrNull { it.isArchive && !it.isVirtual }?.let { File(it.path) }
            ?: currentZipFile()
            ?: return fail("zip_only")
        val target = if (subfolder) File(dest, zip.nameWithoutExtension) else dest
        val location = BrowseLocation.parse(_state.value.panes.active.activeTab.location)
        val strip = (location as? BrowseLocation.Zip)?.innerPath.orEmpty()
        val entries = selectedZipEntries()
        runOperation(OperationKind.EXTRACT) {
            engine.extractZip(
                zipFile = zip,
                destinationDir = target,
                entries = entries,
                stripPrefix = if (entries == null) strip else "",
                policy = ConflictPolicy.ASK,
                conflictHandler = conflictHandler(),
                cancelled = { operationCancelled },
                progress = { publishProgress(it) },
            )
        }
    }

    fun openProperties() {
        val item = selectedItems().firstOrNull() ?: listing(_state.value.panes.activePane).items.firstOrNull() ?: return
        val file = File(item.path.substringBefore("!/"))
        val props = engine.properties(if (item.isVirtual) file else File(item.path))
        showDialog { it.copy(properties = props.copy(path = item.path, name = item.name), propertiesSize = props.size, propertiesHash = null, more = false) }
        viewModelScope.launch {
            if (item.isDirectory && !item.isVirtual) {
                val size = withContext(Dispatchers.IO) { runCatching { engine.folderSize(File(item.path)) }.getOrNull() }
                _state.update { it.copy(dialogs = it.dialogs.copy(propertiesSize = size)) }
            }
            if (!item.isDirectory && !item.isVirtual) {
                val hash = withContext(Dispatchers.IO) { runCatching { engine.sha256(File(item.path)) }.getOrNull() }
                _state.update { it.copy(dialogs = it.dialogs.copy(propertiesHash = hash)) }
            }
        }
    }

    fun resolveConflict(policy: ConflictPolicy, applyAll: Boolean) {
        conflictWaiter?.complete(policy to applyAll)
        conflictWaiter = null
        showDialog { it.copy(conflict = null) }
    }

    fun cancelOperation() {
        operationCancelled = true
        conflictWaiter?.complete(ConflictPolicy.SKIP to true)
        operationJob?.cancel()
        _state.update { it.copy(progress = null, message = "cancelled") }
    }

    fun pinCurrent() {
        val tab = _state.value.panes.active.activeTab
        viewModelScope.launch { bookmarks.pin(tab.location, tab.title) }
    }

    fun unpin(path: String) {
        viewModelScope.launch { bookmarks.unpin(path) }
    }

    fun selectedItems(): List<FileItem> {
        val pane = _state.value.panes.activePane
        val selection = _state.value.panes.pane(pane).activeTab.selection
        return listing(pane).items.filter { it.path in selection }
    }

    fun selectedSize(): Long = selectedItems().sumOf { if (it.isDirectory) 0L else it.size }

    fun listing(paneId: PaneId): PaneListing = _state.value.listings[paneId] ?: PaneListing()

    fun currentWritablePath(): String? = writableDir()?.absolutePath

    private fun transfer(move: Boolean) {
        val selected = selectedItems()
        if (selected.isEmpty()) return fail("need_selection")
        val dest = otherWritableDir() ?: return fail("need_other_pane")
        if (selected.any { it.isVirtual }) {
            if (move) return fail("move_from_archive")
            val location = BrowseLocation.parse(_state.value.panes.active.activeTab.location) as? BrowseLocation.Zip
                ?: return fail("zip_only")
            val entries = selected.mapNotNull { (BrowseLocation.parse(it.path) as? BrowseLocation.Zip)?.innerPath }
            runOperation(OperationKind.EXTRACT) {
                engine.extractZip(
                    zipFile = File(location.zipPath),
                    destinationDir = dest,
                    entries = entries,
                    stripPrefix = location.innerPath,
                    policy = ConflictPolicy.ASK,
                    conflictHandler = conflictHandler(),
                    cancelled = { operationCancelled },
                    progress = { publishProgress(it) },
                )
            }
            return
        }
        val sources = selected.map { File(it.path) }
        val kind = if (move) OperationKind.MOVE else OperationKind.COPY
        runOperation(kind) {
            val handler = conflictHandler()
            if (move) {
                engine.move(sources, dest, ConflictPolicy.ASK, handler, { operationCancelled }, { publishProgress(it) })
            } else {
                engine.copy(sources, dest, ConflictPolicy.ASK, handler, { operationCancelled }, { publishProgress(it) })
            }
        }
    }

    private fun runOperation(kind: OperationKind, block: suspend () -> Unit) {
        operationCancelled = false
        stickyConflict = null
        operationJob?.cancel()
        _state.update { it.copy(progress = OperationProgress(kind, "", 0, 1)) }
        operationJob = viewModelScope.launch {
            val result = runCatching { block() }
            _state.update { it.copy(progress = null) }
            result.onFailure { error ->
                if (error is InterruptedException || error.message == "cancelled") {
                    _state.update { it.copy(message = "cancelled") }
                } else {
                    _state.update { it.copy(message = error.message ?: "failed") }
                }
            }.onSuccess {
                _state.update { it.copy(message = "done") }
            }
            clearSelection()
            refreshAll()
        }
    }

    private fun conflictHandler() = ConflictHandler { conflict ->
        stickyConflict?.let { return@ConflictHandler it }
        val waiter = CompletableDeferred<Pair<ConflictPolicy, Boolean>>()
        conflictWaiter = waiter
        _state.update { it.copy(dialogs = it.dialogs.copy(conflict = conflict)) }
        val (policy, applyAll) = waiter.await()
        if (applyAll) stickyConflict = policy
        policy
    }

    private fun publishProgress(progress: OperationProgress) {
        _state.update { it.copy(progress = progress) }
    }

    private fun selectedFiles(): List<File> =
        selectedItems().filter { !it.isVirtual }.map { File(it.path) }

    private fun selectedZipEntries(): List<String>? {
        val location = BrowseLocation.parse(_state.value.panes.active.activeTab.location)
        if (location !is BrowseLocation.Zip) return null
        val selected = selectedItems()
        if (selected.isEmpty()) return location.innerPath.takeIf { it.isNotBlank() }?.let { listOf(it) }
        return selected.map { BrowseLocation.parse(it.path) }
            .filterIsInstance<BrowseLocation.Zip>()
            .map { it.innerPath }
    }

    private fun currentZipFile(): File? {
        val location = BrowseLocation.parse(_state.value.panes.active.activeTab.location)
        return (location as? BrowseLocation.Zip)?.let { File(it.zipPath) }
    }

    private fun writableDir(): File? {
        val location = BrowseLocation.parse(_state.value.panes.active.activeTab.location)
        return (location as? BrowseLocation.Directory)?.let { File(it.path) }?.takeIf { it.exists() }
    }

    private fun otherWritableDir(): File? {
        val location = BrowseLocation.parse(_state.value.panes.inactive.activeTab.location)
        return (location as? BrowseLocation.Directory)?.let { File(it.path) }?.takeIf { it.exists() }
    }

    private fun mutateActive(block: (DualPaneState) -> DualPaneState) {
        val pane = _state.value.panes.activePane
        _state.update { it.copy(panes = block(it.panes)) }
        refresh(pane)
    }

    private fun fail(code: String) {
        _state.update { it.copy(message = code) }
    }

    companion object {
        fun factory(
            engine: FileEngine,
            storage: StorageLocator,
            bookmarks: BookmarkRepository,
            archiveCacheDir: java.io.File,
        ) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DualPaneViewModel(engine, storage, bookmarks, archiveCacheDir) as T
        }
    }
}
