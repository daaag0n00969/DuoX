package io.duox.filemanager.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.duox.filemanager.data.BookmarkRepository
import io.duox.filemanager.data.StorageLocator
import io.duox.filemanager.data.YandexAccountState
import io.duox.filemanager.data.YandexAccountStore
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
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.domain.pane.DualPaneState
import io.duox.filemanager.domain.pane.PaneReducer
import io.duox.filemanager.engine.ConflictHandler
import io.duox.filemanager.engine.FileEngine
import io.duox.filemanager.engine.MimeTypes
import io.duox.filemanager.engine.Names
import io.duox.filemanager.engine.TransferEngine
import io.duox.filemanager.engine.ZipProbe
import io.duox.filemanager.engine.vfs.PreviewCacheBudget
import io.duox.filemanager.engine.vfs.FileSystemProvider
import io.duox.filemanager.engine.vfs.VfsBrowser
import io.duox.filemanager.engine.yandex.CloudErrors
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
    val yandex: Boolean = false,
    val dropAction: Boolean = false,
)

sealed class OpenRequest {
    data object Handled : OpenRequest()
    data class Editor(val path: String) : OpenRequest()
    data class External(val file: java.io.File) : OpenRequest()
    data class UnsupportedArchive(val item: FileItem) : OpenRequest()
}

data class DropRequest(
    val sourcePane: PaneId,
    val destinationPane: PaneId,
    val paths: List<String>,
)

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
    val yandex: YandexAccountState = YandexAccountState(),
    val pendingDrop: DropRequest? = null,
    val oauthUrl: String? = null,
)

class DualPaneViewModel(
    private val engine: FileEngine,
    private val storage: StorageLocator,
    private val bookmarks: BookmarkRepository,
    private val archiveCacheDir: java.io.File,
    private val vfsBrowser: VfsBrowser,
    private val transferEngine: TransferEngine,
    private val yandex: YandexAccountStore,
    private val cloudOpenCacheDir: java.io.File,
) : ViewModel() {

    private val home = storage.primaryRoot().absolutePath
    private val _state = MutableStateFlow(
        BrowserUiState(
            panes = PaneReducer.initial(home, home),
            volumes = storage.volumes(),
            quickAccess = storage.quickAccess(),
            yandex = yandex.state.value,
        ),
    )
    val state: StateFlow<BrowserUiState> = _state

    private val previewBudget = PreviewCacheBudget(listOf(archiveCacheDir, cloudOpenCacheDir))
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
        viewModelScope.launch {
            yandex.state.collect { account ->
                _state.update { it.copy(yandex = account) }
            }
        }
        refreshAll()
        if (yandex.state.value.connected) {
            viewModelScope.launch(Dispatchers.IO) { yandex.refreshQuota() }
        }
    }

    fun applySettings(settings: AppSettings) {
        val previous = _state.value.settings
        _state.update { it.copy(settings = settings) }
        if (previous.showHidden != settings.showHidden) refreshAll()
    }

    fun setDrawer(open: Boolean) = _state.update { it.copy(drawerOpen = open) }
    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun consumeOauthUrl(): String? {
        val url = _state.value.oauthUrl
        if (url != null) _state.update { it.copy(oauthUrl = null) }
        return url
    }

    fun setActivePane(id: PaneId) {
        _state.update { it.copy(panes = PaneReducer.setActivePane(it.panes, id)) }
    }

    fun navigate(path: String, paneId: PaneId = _state.value.panes.activePane) {
        _state.update { it.copy(panes = PaneReducer.navigate(it.panes, paneId, path), drawerOpen = false) }
        refresh(paneId)
    }

    fun openYandexDisk(paneId: PaneId = _state.value.panes.activePane) {
        if (!_state.value.yandex.connected) {
            showDialog { it.copy(yandex = true) }
            return
        }
        navigate(BrowseLocation.Cloud(VfsPath.DEFAULT_CLOUD_ACCOUNT, "/").displayPath, paneId)
        viewModelScope.launch(Dispatchers.IO) { yandex.refreshQuota() }
    }

    fun openItem(item: FileItem, paneId: PaneId): OpenRequest {
        setActivePane(paneId)
        val tab = _state.value.panes.pane(paneId).activeTab
        if (tab.selection.isNotEmpty()) {
            toggleSelection(item.path, paneId)
            return OpenRequest.Handled
        }
        val cloud = BrowseLocation.parse(item.path) as? BrowseLocation.Cloud
        return when {
            item.isDirectory -> {
                navigate(item.path, paneId)
                OpenRequest.Handled
            }
            cloud != null -> {
                openCloudFile(item, paneId)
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

    private fun openCloudFile(item: FileItem, paneId: PaneId) {
        if (!Names.isValid(item.name)) return fail("invalid_name")
        val provider = cloudProvider() ?: return fail(CloudErrors.NOT_CONNECTED)
        val cacheFile = cloudCacheFile(item)
        runOperation(OperationKind.COPY, onSuccess = {
            if (cacheFile.exists()) {
                if (MimeTypes.isZip(item.name)) {
                    when (engine.probeZip(cacheFile)) {
                        ZipProbe.OK -> navigate(BrowseLocation.Zip(cacheFile.absolutePath, "").displayPath, paneId)
                        ZipProbe.ENCRYPTED -> fail("zip_encrypted")
                        ZipProbe.INVALID -> fail("zip_invalid")
                    }
                } else {
                    _state.update { it.copy(pendingOpen = cacheFile.absolutePath) }
                }
            }
        }) {
            val available = previewBudget.prepare(cacheFile, item.size)
            try {
                provider.downloadTo(
                    path = VfsPath.parse(item.path),
                    destination = cacheFile,
                    cancelled = { operationCancelled },
                    progress = { done, total ->
                        check(done <= available && (total < 0L || total <= available)) { "preview_cache_full" }
                        publishProgress(OperationProgress(OperationKind.COPY, item.name, 0, 1, done, total))
                    },
                )
            } finally { previewBudget.releaseEmpty(cacheFile) }
        }
    }

    private fun cloudCacheFile(item: FileItem): File {
        cloudOpenCacheDir.mkdirs()
        val folder = File(cloudOpenCacheDir, java.util.UUID.randomUUID().toString())
        return File(folder, item.name)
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
        runOperation(OperationKind.EXTRACT, onSuccess = {
            if (cacheFile.exists()) navigate(BrowseLocation.Zip(cacheFile.absolutePath, "").displayPath, paneId)
        }) {
            val available = previewBudget.prepare(cacheFile, item.size)
            try {
                engine.materializeZipEntry(
                    zipFile = java.io.File(location.zipPath),
                    innerPath = location.innerPath,
                    destination = cacheFile,
                    cancelled = { operationCancelled },
                    progress = {
                        check(it.bytesDone <= available && it.bytesTotal <= available) { "preview_cache_full" }
                        publishProgress(it)
                    },
                )
            } finally { previewBudget.releaseEmpty(cacheFile) }
            when (engine.probeZip(cacheFile)) {
                ZipProbe.OK -> Unit
                ZipProbe.ENCRYPTED -> error("zip_encrypted")
                ZipProbe.INVALID -> error("zip_invalid")
            }
        }
    }

    private fun openVirtualFile(item: FileItem) {
        val location = BrowseLocation.parse(item.path) as? BrowseLocation.Zip ?: return fail("zip_invalid")
        val cacheFile = nestedCacheFile(location)
        runOperation(OperationKind.EXTRACT, onSuccess = {
            if (cacheFile.exists()) _state.update { it.copy(pendingOpen = cacheFile.absolutePath) }
        }) {
            val available = previewBudget.prepare(cacheFile, item.size)
            try {
                engine.materializeZipEntry(
                    zipFile = java.io.File(location.zipPath),
                    innerPath = location.innerPath,
                    destination = cacheFile,
                    cancelled = { operationCancelled },
                    progress = {
                        check(it.bytesDone <= available && it.bytesTotal <= available) { "preview_cache_full" }
                        publishProgress(it)
                    },
                )
            } finally { previewBudget.releaseEmpty(cacheFile) }
        }
    }

    fun consumePendingOpen(): String? {
        val path = _state.value.pendingOpen
        if (path != null) _state.update { it.copy(pendingOpen = null) }
        return path
    }

    private fun nestedCacheFile(location: BrowseLocation.Zip): java.io.File {
        archiveCacheDir.mkdirs()
        val folder = File(archiveCacheDir, java.util.UUID.randomUUID().toString())
        val safeName = location.innerPath.substringAfterLast('/').takeIf(Names::isValid) ?: "entry"
        return File(folder, safeName)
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
                    vfsBrowser.list(BrowseLocation.parse(tab.location), settings.showHidden, tab.sort, tab.filter)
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
        if (operationJob?.isCompleted == false) return fail("operation_busy")
        val parent = writableLocation() ?: return fail("need_other_pane")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (parent) {
                        is VfsPath.Local -> engine.createFolder(File(parent.path), name)
                        is VfsPath.Cloud -> {
                            require(Names.isValid(name)) { "invalid_name" }
                            cloudProvider()?.mkdir(parent.child(name.trim())) ?: error(CloudErrors.NOT_CONNECTED)
                        }
                        is VfsPath.ZipEntry -> error("need_other_pane")
                    }
                }
            }
            result.onSuccess {
                showDialog { it.copy(createFolder = false) }
                refreshAll()
            }.onFailure { fail(it.message ?: "invalid_name") }
        }
    }

    fun createFile(name: String) {
        if (operationJob?.isCompleted == false) return fail("operation_busy")
        val parent = writableDir() ?: return fail("need_other_pane")
        runCatching { engine.createFile(parent, name) }
            .onSuccess {
                showDialog { it.copy(createFile = false) }
                refreshAll()
            }
            .onFailure { fail(it.message ?: "invalid_name") }
    }

    fun rename(name: String) {
        if (operationJob?.isCompleted == false) return fail("operation_busy")
        val selected = selectedItems()
        if (selected.size != 1) return fail("need_selection")
        val item = selected.first()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (val path = VfsPath.parse(item.path)) {
                        is VfsPath.Local -> engine.rename(File(path.path), name)
                        is VfsPath.Cloud -> cloudProvider()?.rename(path, name) ?: error(CloudErrors.NOT_CONNECTED)
                        is VfsPath.ZipEntry -> error("zip_only")
                    }
                }
            }
            result.onSuccess {
                showDialog { it.copy(rename = false) }
                clearSelection()
                refreshAll()
            }.onFailure { fail(it.message ?: "invalid_name") }
        }
    }

    fun batchRename(spec: BatchRenameSpec) {
        if (operationJob?.isCompleted == false) return fail("operation_busy")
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
        val items = selectedItems()
        showDialog { it.copy(delete = false) }
        if (items.any { BrowseLocation.parse(it.path) is BrowseLocation.Cloud }) {
            val provider = cloudProvider() ?: return fail(CloudErrors.NOT_CONNECTED)
            runOperation(OperationKind.DELETE) {
                items.forEachIndexed { index, item ->
                    if (operationCancelled) throw InterruptedException("cancelled")
                    publishProgress(OperationProgress(OperationKind.DELETE, item.name, index, items.size))
                    provider.delete(VfsPath.parse(item.path))
                }
            }
            return
        }
        val targets = selectedFiles()
        runOperation(OperationKind.DELETE) {
            engine.delete(targets, cancelled = { operationCancelled }, progress = { publishProgress(it) })
        }
    }

    fun copyToOther() = transfer(move = false)
    fun moveToOther() = transfer(move = true)

    fun requestDrop(sourcePane: PaneId, destinationPane: PaneId, draggedPath: String) {
        if (sourcePane == destinationPane) return
        val tab = _state.value.panes.pane(sourcePane).activeTab
        val paths = if (draggedPath in tab.selection && tab.selection.isNotEmpty()) {
            tab.selection.toList()
        } else {
            listOf(draggedPath)
        }
        _state.update {
            it.copy(
                pendingDrop = DropRequest(sourcePane, destinationPane, paths),
                dialogs = it.dialogs.copy(dropAction = true),
            )
        }
    }

    fun confirmDrop(move: Boolean) {
        val drop = _state.value.pendingDrop ?: return
        showDialog { it.copy(dropAction = false) }
        _state.update { it.copy(pendingDrop = null) }
        transferBetween(drop.sourcePane, drop.destinationPane, drop.paths, move)
    }

    fun cancelDrop() {
        _state.update { it.copy(pendingDrop = null, dialogs = it.dialogs.copy(dropAction = false)) }
    }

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
        if (BrowseLocation.parse(item.path) is BrowseLocation.Cloud) {
            val props = FileProperties(
                path = item.path,
                name = item.name,
                isDirectory = item.isDirectory,
                size = if (item.isDirectory) null else item.size,
                lastModified = item.lastModified,
                canRead = item.canRead,
                canWrite = item.canWrite,
                canExecute = false,
                mimeType = item.mimeType,
                sha256 = null,
            )
            showDialog { it.copy(properties = props, propertiesSize = props.size, propertiesHash = null, more = false) }
            return
        }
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
        conflictWaiter?.complete(ConflictPolicy.SKIP to false)
        conflictWaiter = null
        showDialog { it.copy(conflict = null) }
        // Do not release the operation slot until blocking IO has actually stopped.
    }

    fun pinCurrent() {
        val tab = _state.value.panes.active.activeTab
        viewModelScope.launch { bookmarks.pin(tab.location, tab.title) }
    }

    fun unpin(path: String) {
        viewModelScope.launch { bookmarks.unpin(path) }
    }

    fun startYandexLogin(clientId: String) {
        runCatching { yandex.beginLogin(clientId) }
            .onSuccess { session ->
                yandex.setClientId(clientId)
                _state.update { it.copy(oauthUrl = session.authorizeUrl, yandex = yandex.state.value) }
            }
            .onFailure { fail(it.message ?: "missing_client_id") }
    }

    fun confirmYandexCode(code: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { yandex.confirmVerificationCode(code) }
            }
            result.onSuccess { ok ->
                if (ok) {
                    withContext(Dispatchers.IO) { yandex.refreshQuota() }
                    _state.update { it.copy(dialogs = it.dialogs.copy(yandex = false), message = "done") }
                    openYandexDisk()
                } else {
                    fail("yandex_session_missing")
                }
            }.onFailure { error ->
                fail(
                    when (error.message) {
                        "yandex_code_empty", "yandex_session_missing" -> error.message!!
                        else -> "yandex_code_rejected"
                    },
                )
            }
        }
    }

    fun cancelYandexLogin() {
        yandex.cancelPendingLogin()
        showDialog { it.copy(yandex = false) }
    }

    fun saveYandexClientId(clientId: String) {
        yandex.setClientId(clientId)
    }

    fun saveYandexDebugToken(token: String) {
        runCatching { yandex.saveDebugToken(token) }
            .onSuccess {
                showDialog { it.copy(yandex = false) }
                viewModelScope.launch(Dispatchers.IO) { yandex.refreshQuota() }
                openYandexDisk()
            }
            .onFailure { fail(it.message ?: CloudErrors.AUTH) }
    }

    fun signOutYandex() {
        yandex.signOut()
        refreshAll()
    }

    fun handleOauthCallback(uri: Uri) {
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            fail(CloudErrors.AUTH)
            return
        }
        val code = uri.getQueryParameter("code") ?: return
        val state = uri.getQueryParameter("state").orEmpty()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { yandex.completeLogin(code, state) }
            }
            result.onSuccess { ok ->
                if (ok) {
                    withContext(Dispatchers.IO) { yandex.refreshQuota() }
                    _state.update { it.copy(dialogs = it.dialogs.copy(yandex = false), message = "done") }
                    openYandexDisk()
                } else {
                    fail(CloudErrors.AUTH)
                }
            }.onFailure { fail(it.message ?: CloudErrors.AUTH) }
        }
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
        val pane = _state.value.panes.activePane
        val other = if (pane == PaneId.LEFT) PaneId.RIGHT else PaneId.LEFT
        val selected = selectedItems()
        if (selected.isEmpty()) return fail("need_selection")
        transferBetween(pane, other, selected.map { it.path }, move)
    }

    private fun transferBetween(sourcePane: PaneId, destPane: PaneId, paths: List<String>, move: Boolean) {
        val items = listing(sourcePane).items.filter { it.path in paths }
        if (items.isEmpty()) return fail("need_selection")
        val dest = writableLocation(destPane) ?: return fail("need_other_pane")
        if (items.any { it.isVirtual }) {
            if (move) return fail("move_from_archive")
            val location = BrowseLocation.parse(_state.value.panes.pane(sourcePane).activeTab.location) as? BrowseLocation.Zip
                ?: return fail("zip_only")
            val localDest = dest as? VfsPath.Local ?: return fail("need_other_pane")
            val entries = items.mapNotNull { (BrowseLocation.parse(it.path) as? BrowseLocation.Zip)?.innerPath }
            runOperation(OperationKind.EXTRACT) {
                engine.extractZip(
                    zipFile = File(location.zipPath),
                    destinationDir = File(localDest.path),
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
        val sources = items.map { VfsPath.parse(it.path) }
        val kind = if (move) OperationKind.MOVE else OperationKind.COPY
        runOperation(kind) {
            val handler = conflictHandler()
            if (move) {
                transferEngine.move(sources, dest, ConflictPolicy.ASK, handler, { operationCancelled }, { publishProgress(it) })
            } else {
                transferEngine.copy(sources, dest, ConflictPolicy.ASK, handler, { operationCancelled }, { publishProgress(it) })
            }
        }
    }

    private fun runOperation(kind: OperationKind, onSuccess: () -> Unit = {}, block: suspend () -> Unit) {
        if (operationJob?.isCompleted == false) return fail("operation_busy")
        operationCancelled = false
        stickyConflict = null
        _state.update { it.copy(progress = OperationProgress(kind, "", 0, 1)) }
        operationJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { block() }
                if (operationCancelled) throw InterruptedException("cancelled")
            }
            _state.update { it.copy(progress = null) }
            result.onFailure { error ->
                if (error is InterruptedException || error.message == "cancelled") {
                    _state.update { it.copy(message = "cancelled") }
                } else {
                    _state.update { it.copy(message = error.message ?: "failed") }
                }
            }.onSuccess {
                _state.update { it.copy(message = "done") }
                onSuccess()
            }
            clearSelection()
            refreshAll()
            if (_state.value.yandex.connected) {
                viewModelScope.launch(Dispatchers.IO) { yandex.refreshQuota() }
            }
        }
    }

    private fun conflictHandler() = ConflictHandler { conflict ->
        withContext(Dispatchers.Main.immediate) {
            if (operationCancelled) throw InterruptedException("cancelled")
            stickyConflict?.let { return@withContext it }
            val waiter = CompletableDeferred<Pair<ConflictPolicy, Boolean>>()
            conflictWaiter = waiter
            _state.update { it.copy(dialogs = it.dialogs.copy(conflict = conflict)) }
            try {
                val (policy, applyAll) = waiter.await()
                if (operationCancelled) throw InterruptedException("cancelled")
                if (applyAll) stickyConflict = policy
                policy
            } finally {
                if (conflictWaiter === waiter) conflictWaiter = null
                showDialog { it.copy(conflict = null) }
            }
        }
    }

    private fun publishProgress(progress: OperationProgress) {
        _state.update { it.copy(progress = progress) }
    }

    private fun selectedFiles(): List<File> =
        selectedItems().filter { !it.isVirtual && BrowseLocation.parse(it.path) is BrowseLocation.Directory }
            .map { File(it.path) }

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

    private fun writableDir(): File? = (writableLocation() as? VfsPath.Local)?.let { File(it.path) }?.takeIf { it.exists() }

    private fun otherWritableDir(): File? {
        val other = if (_state.value.panes.activePane == PaneId.LEFT) PaneId.RIGHT else PaneId.LEFT
        return (writableLocation(other) as? VfsPath.Local)?.let { File(it.path) }?.takeIf { it.exists() }
    }

    private fun writableLocation(paneId: PaneId = _state.value.panes.activePane): VfsPath? {
        val location = BrowseLocation.parse(_state.value.panes.pane(paneId).activeTab.location)
        return when (location) {
            is BrowseLocation.Directory -> File(location.path).takeIf { it.exists() }?.let { VfsPath.Local(it.absolutePath) }
            is BrowseLocation.Cloud -> VfsPath.Cloud(location.accountId, location.path)
            is BrowseLocation.Zip -> null
        }
    }

    private fun cloudProvider(): FileSystemProvider? = yandex.provider()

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
            vfsBrowser: VfsBrowser,
            transferEngine: TransferEngine,
            yandex: YandexAccountStore,
            cloudOpenCacheDir: java.io.File,
        ) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DualPaneViewModel(
                    engine,
                    storage,
                    bookmarks,
                    archiveCacheDir,
                    vfsBrowser,
                    transferEngine,
                    yandex,
                    cloudOpenCacheDir,
                ) as T
        }
    }
}
