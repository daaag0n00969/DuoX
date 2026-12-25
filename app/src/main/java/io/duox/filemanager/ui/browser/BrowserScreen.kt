package io.duox.filemanager.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.duox.filemanager.R
import io.duox.filemanager.data.FileOpenHelper
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.ListDensity
import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.engine.MimeTypes
import io.duox.filemanager.ui.common.formatSize
import io.duox.filemanager.viewmodel.BrowserUiState
import io.duox.filemanager.viewmodel.DualPaneViewModel
import io.duox.filemanager.viewmodel.OpenRequest
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: DualPaneViewModel,
    opener: FileOpenHelper,
    onOpenSettings: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenEditor: (String) -> Unit,
    onOpenPreview: (String) -> Unit,
    onToggleHidden: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val dualVisible = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || configuration.screenWidthDp >= 600
    val compactHeight = configuration.screenHeightDp < 500
    val drawerState = rememberDrawerState(if (state.drawerOpen) DrawerValue.Open else DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val dragController = remember { PaneDragController() }
    val drag = dragController.session
    val cloudLabel = stringResource(R.string.yandex_disk)

    LaunchedEffect(state.drawerOpen) {
        if (state.drawerOpen) drawerState.open() else drawerState.close()
    }
    LaunchedEffect(drawerState.currentValue) {
        viewModel.setDrawer(drawerState.isOpen)
    }
    LaunchedEffect(state.pendingOpen) {
        val path = viewModel.consumePendingOpen() ?: return@LaunchedEffect
        val file = File(path)
        if (MimeTypes.isText(file.name)) onOpenPreview(path)
        else if (!opener.openWith(file)) {
            Toast.makeText(context, resources.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(state.oauthUrl) {
        val url = viewModel.consumeOauthUrl() ?: return@LaunchedEffect
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(context, resources.getString(R.string.cloud_auth), Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val text = when (message) {
            "need_selection" -> resources.getString(R.string.need_selection)
            "need_other_pane" -> resources.getString(R.string.need_other_pane)
            "invalid_name" -> resources.getString(R.string.invalid_name)
            "zip_only" -> resources.getString(R.string.zip_only)
            "cancelled" -> resources.getString(R.string.operation_cancelled)
            "done" -> resources.getString(R.string.operation_done)
            "transfer_overlap" -> resources.getString(R.string.transfer_overlap)
            "transfer_source_changed" -> resources.getString(R.string.transfer_source_changed)
            "transfer_target_changed" -> resources.getString(R.string.transfer_target_changed)
            "preview_cache_full" -> resources.getString(R.string.preview_cache_full)
            "cloud_folder_replace_unsupported" -> resources.getString(R.string.cloud_folder_replace_unsupported)
            "transfer_type_conflict" -> resources.getString(R.string.transfer_type_conflict)
            "transfer_symlink" -> resources.getString(R.string.transfer_symlink)
            "local_backup_retained" -> resources.getString(R.string.local_backup_retained)
            "cloud_upload_unverified" -> resources.getString(R.string.cloud_upload_unverified)
            "cloud_download_unverified" -> resources.getString(R.string.cloud_download_unverified)
            "cloud_operation_unverified" -> resources.getString(R.string.cloud_operation_unverified)
            "operation_busy" -> resources.getString(R.string.operation_busy)
            "extract_archive_overlap" -> resources.getString(R.string.extract_archive_overlap)
            "zip_encrypted" -> resources.getString(R.string.zip_encrypted)
            "zip_invalid" -> resources.getString(R.string.zip_invalid)
            "archive_unsupported" -> resources.getString(R.string.archive_unsupported)
            "move_from_archive" -> resources.getString(R.string.move_from_archive)
            "cloud_auth" -> resources.getString(R.string.cloud_auth)
            "cloud_not_connected" -> resources.getString(R.string.cloud_not_connected)
            "cloud_offline" -> resources.getString(R.string.cloud_offline)
            "cloud_too_large" -> resources.getString(R.string.cloud_too_large)
            "cloud_no_space" -> resources.getString(R.string.cloud_no_space)
            "cloud_rate_limit" -> resources.getString(R.string.cloud_rate_limit)
            "cloud_not_found" -> resources.getString(R.string.cloud_not_found)
            "missing_client_id" -> resources.getString(R.string.yandex_missing_client_id)
            "yandex_code_empty" -> resources.getString(R.string.yandex_code_empty)
            "yandex_session_missing" -> resources.getString(R.string.yandex_session_missing)
            "yandex_code_rejected" -> resources.getString(R.string.yandex_code_rejected)
            else -> resources.getString(R.string.operation_failed, message)
        }
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        viewModel.consumeMessage()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            QuickAccessDrawer(state = state, viewModel = viewModel, onToggleHidden = onToggleHidden, cloudLabel = cloudLabel)
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    expandedHeight = if (compactHeight) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
                    title = {
                        Text(
                            stringResource(R.string.app_name),
                            style = if (compactHeight) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Outlined.Menu, stringResource(R.string.quick_access))
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Outlined.Settings, stringResource(R.string.action_settings))
                        }
                    },
                )
            },
            bottomBar = {
                val selected = viewModel.selectedItems()
                val zipContext = selected.any { it.isArchive } ||
                    BrowseLocation.parse(state.panes.active.activeTab.location) is BrowseLocation.Zip
                BottomActionBar(
                    selectionCount = selected.size,
                    selectionSizeLabel = formatSize(context, viewModel.selectedSize()),
                    zipContext = zipContext,
                    compact = compactHeight,
                    onCopy = viewModel::copyToOther,
                    onMove = viewModel::moveToOther,
                    onNew = { viewModel.showDialog { it.copy(newMenu = true) } },
                    onRename = {
                        when (selected.size) {
                            0 -> Toast.makeText(context, resources.getString(R.string.need_selection), Toast.LENGTH_SHORT).show()
                            1 -> viewModel.showDialog { it.copy(rename = true) }
                            else -> viewModel.showDialog { it.copy(batchRename = true) }
                        }
                    },
                    onDelete = viewModel::requestDelete,
                    onZip = {
                        if (zipContext) viewModel.showDialog { it.copy(extract = true) }
                        else if (selected.isEmpty()) {
                            Toast.makeText(context, resources.getString(R.string.need_selection), Toast.LENGTH_SHORT).show()
                        } else {
                            viewModel.showDialog { it.copy(zipName = true) }
                        }
                    },
                    onMore = { viewModel.showDialog { it.copy(more = true) } },
                    onSelectAll = viewModel::selectAll,
                    onInvert = viewModel::invertSelection,
                    onClear = viewModel::clearSelection,
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).padding(if (compactHeight) 4.dp else 8.dp)) {
                if (dualVisible) {
                    Row(Modifier.fillMaxSize()) {
                        PaneHost(
                            paneId = PaneId.LEFT,
                            state = state,
                            viewModel = viewModel,
                            opener = opener,
                            onOpenSearch = onOpenSearch,
                            onOpenEditor = onOpenEditor,
                            compact = compactHeight,
                            dragController = dragController,
                            cloudLabel = cloudLabel,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        Box(Modifier.width(if (compactHeight) 4.dp else 8.dp))
                        PaneHost(
                            paneId = PaneId.RIGHT,
                            state = state,
                            viewModel = viewModel,
                            opener = opener,
                            onOpenSearch = onOpenSearch,
                            onOpenEditor = onOpenEditor,
                            compact = compactHeight,
                            dragController = dragController,
                            cloudLabel = cloudLabel,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                } else {
                    val pagerState = rememberPagerState(
                        initialPage = if (state.panes.activePane == PaneId.LEFT) 0 else 1,
                        pageCount = { 2 },
                    )
                    LaunchedEffect(pagerState.currentPage) {
                        viewModel.setActivePane(if (pagerState.currentPage == 0) PaneId.LEFT else PaneId.RIGHT)
                    }
                    LaunchedEffect(state.panes.activePane) {
                        val target = if (state.panes.activePane == PaneId.LEFT) 0 else 1
                        if (pagerState.currentPage != target) pagerState.animateScrollToPage(target)
                    }
                    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                        PaneHost(
                            paneId = if (page == 0) PaneId.LEFT else PaneId.RIGHT,
                            state = state,
                            viewModel = viewModel,
                            opener = opener,
                            onOpenSearch = onOpenSearch,
                            onOpenEditor = onOpenEditor,
                            compact = compactHeight,
                            dragController = dragController,
                            cloudLabel = cloudLabel,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (!dualVisible && drag != null) {
                    val other = if (drag.sourcePane == PaneId.LEFT) PaneId.RIGHT else PaneId.LEFT
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(12.dp)
                            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(stringResource(R.string.drop_on_other_pane), color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                    // Portrait drop uses the overlay as the opposite-pane target.
                    dragController.updateBounds(
                        other,
                        androidx.compose.ui.geometry.Rect(0f, 0f, 4000f, 4000f),
                    )
                }
                drag?.let { session ->
                    Text(
                        text = session.label,
                        modifier = Modifier
                            .zIndex(2f)
                            .offset { IntOffset(session.pointer.x.toInt() + 16, session.pointer.y.toInt() + 16) }
                            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }

    BrowserDialogHost(state, viewModel, opener, context, onOpenEditor)
}

@Composable
private fun PaneHost(
    paneId: PaneId,
    state: BrowserUiState,
    viewModel: DualPaneViewModel,
    opener: FileOpenHelper,
    onOpenSearch: (String) -> Unit,
    onOpenEditor: (String) -> Unit,
    compact: Boolean,
    dragController: PaneDragController,
    cloudLabel: String,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val location = BrowseLocation.parse(state.panes.pane(paneId).activeTab.location)
    val drag = dragController.session
    PaneView(
        pane = state.panes.pane(paneId),
        listing = viewModel.listing(paneId),
        active = state.panes.activePane == paneId,
        compact = compact,
        density = if (compact) ListDensity.COMPACT else state.settings.density,
        dropHighlight = drag?.hoverPane == paneId && drag.sourcePane != paneId,
        quota = if (location is BrowseLocation.Cloud) state.yandex.quota else null,
        cloudRootLabel = cloudLabel,
        onBounds = { dragController.updateBounds(paneId, it) },
        onDragStart = { item, offset ->
            viewModel.setActivePane(paneId)
            dragController.start(paneId, item.path, item.name, offset)
        },
        onDrag = { offset -> dragController.move(offset) },
        onDragEnd = {
            val session = dragController.end()
            val dest = session?.hoverPane
            if (session != null && dest != null && dest != session.sourcePane) {
                viewModel.requestDrop(session.sourcePane, dest, session.path)
            }
        },
        onDragCancel = { dragController.cancel() },
        onActivate = { viewModel.setActivePane(paneId) },
        onBack = {
            viewModel.setActivePane(paneId)
            viewModel.goBack()
        },
        onForward = {
            viewModel.setActivePane(paneId)
            viewModel.goForward()
        },
        onUp = {
            viewModel.setActivePane(paneId)
            viewModel.goUp()
        },
        onRefresh = {
            viewModel.setActivePane(paneId)
            viewModel.refresh(paneId)
        },
        onSort = {
            viewModel.setActivePane(paneId)
            viewModel.showDialog { it.copy(sort = true) }
        },
        onSearch = {
            viewModel.setActivePane(paneId)
            val searchLocation = BrowseLocation.parse(state.panes.pane(paneId).activeTab.location)
            val root = when (searchLocation) {
                is BrowseLocation.Directory -> searchLocation.path
                is BrowseLocation.Zip -> File(searchLocation.zipPath).parent ?: searchLocation.zipPath
                is BrowseLocation.Cloud -> searchLocation.displayPath
            }
            onOpenSearch(root)
        },
        onMore = {
            viewModel.setActivePane(paneId)
            viewModel.showDialog { it.copy(more = true) }
        },
        onAddTab = {
            viewModel.setActivePane(paneId)
            viewModel.addTab()
        },
        onCloseTab = { index ->
            viewModel.setActivePane(paneId)
            viewModel.closeTab(index)
        },
        onSelectTab = { index -> viewModel.selectTab(paneId, index) },
        onOpenYandex = {
            viewModel.setActivePane(paneId)
            viewModel.openYandexDisk(paneId)
        },
        onBreadcrumb = { path -> viewModel.navigate(path, paneId) },
        onFilter = { value ->
            viewModel.setActivePane(paneId)
            viewModel.setFilter(value)
        },
        onOpen = { item -> handleOpen(item, paneId, viewModel, opener, onOpenEditor, context, resources) },
        onToggleSelect = { item -> viewModel.toggleSelection(item.path, paneId) },
        onLongPress = { item -> viewModel.toggleSelection(item.path, paneId) },
        modifier = modifier,
    )
}

private fun handleOpen(
    item: FileItem,
    paneId: PaneId,
    viewModel: DualPaneViewModel,
    opener: FileOpenHelper,
    onOpenEditor: (String) -> Unit,
    context: Context,
    resources: android.content.res.Resources,
) {
    when (val request = viewModel.openItem(item, paneId)) {
        OpenRequest.Handled -> Unit
        is OpenRequest.Editor -> onOpenEditor(request.path)
        is OpenRequest.External -> {
            if (!opener.openWith(request.file)) {
                Toast.makeText(context, resources.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
            }
        }
        is OpenRequest.UnsupportedArchive -> {
            if (!request.item.isVirtual) {
                opener.openWith(File(request.item.path))
            }
        }
    }
}

@Composable
private fun QuickAccessDrawer(
    state: BrowserUiState,
    viewModel: DualPaneViewModel,
    onToggleHidden: () -> Unit,
    cloudLabel: String,
) {
    ModalDrawerSheet {
        Column(
            Modifier
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(stringResource(R.string.quick_access), style = MaterialTheme.typography.titleMedium)
            val quota = state.yandex.quota
            val yandexSubtitle = when {
                !state.yandex.connected -> stringResource(R.string.yandex_not_connected)
                quota != null && quota.totalSpace > 0L -> stringResource(
                    R.string.yandex_quota,
                    formatSize(LocalContext.current, quota.usedSpace),
                    formatSize(LocalContext.current, quota.totalSpace),
                )
                else -> stringResource(R.string.yandex_connected)
            }
            NavigationDrawerItem(
                label = {
                    Column {
                        Text(cloudLabel)
                        Text(
                            yandexSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                selected = false,
                onClick = { viewModel.openYandexDisk() },
            )
            if (state.yandex.connected) {
                if (quota != null && quota.totalSpace > 0L) {
                    LinearProgressIndicator(
                        progress = { (quota.usedSpace.toFloat() / quota.totalSpace.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.yandex_manage)) },
                    selected = false,
                    onClick = { viewModel.showDialog { it.copy(yandex = true) } },
                )
            }
            state.quickAccess.forEach { item ->
                val label = when (item.id) {
                    "home" -> stringResource(R.string.quick_home)
                    "downloads" -> stringResource(R.string.quick_downloads)
                    "documents" -> stringResource(R.string.quick_documents)
                    "dcim" -> stringResource(R.string.quick_dcim)
                    "pictures" -> stringResource(R.string.quick_pictures)
                    "music" -> stringResource(R.string.quick_music)
                    else -> item.label
                }
                NavigationDrawerItem(
                    label = { Text(label) },
                    selected = false,
                    onClick = { viewModel.navigate(item.path) },
                )
            }
            Text(stringResource(R.string.volumes), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            state.volumes.forEach { volume ->
                NavigationDrawerItem(
                    label = { Text(volume.label.ifBlank { volume.path }) },
                    selected = false,
                    onClick = { viewModel.navigate(volume.path) },
                )
            }
            Text(stringResource(R.string.bookmarks), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.bookmark_add)) },
                selected = false,
                onClick = { viewModel.pinCurrent() },
            )
            state.bookmarks.forEach { bookmark ->
                NavigationDrawerItem(
                    label = { Text(bookmark.label) },
                    selected = false,
                    onClick = { viewModel.navigate(bookmark.path) },
                )
            }
            NavigationDrawerItem(
                label = {
                    Text(stringResource(if (state.settings.showHidden) R.string.hide_hidden else R.string.show_hidden))
                },
                selected = state.settings.showHidden,
                onClick = onToggleHidden,
            )
        }
    }
}

@Composable
private fun BrowserDialogHost(
    state: BrowserUiState,
    viewModel: DualPaneViewModel,
    opener: FileOpenHelper,
    context: Context,
    onOpenEditor: (String) -> Unit,
) {
    val dialogs = state.dialogs
    val selected = viewModel.selectedItems()
    if (dialogs.createFolder) {
        NameDialog(stringResource(R.string.create_folder_title), onDismiss = { viewModel.showDialog { it.copy(createFolder = false) } }, onConfirm = viewModel::createFolder)
    }
    if (dialogs.createFile) {
        NameDialog(stringResource(R.string.create_file_title), onDismiss = { viewModel.showDialog { it.copy(createFile = false) } }, onConfirm = viewModel::createFile)
    }
    if (dialogs.rename) {
        NameDialog(
            title = stringResource(R.string.rename_title),
            initial = selected.firstOrNull()?.name.orEmpty(),
            onDismiss = { viewModel.showDialog { it.copy(rename = false) } },
            onConfirm = viewModel::rename,
        )
    }
    if (dialogs.batchRename) {
        BatchRenameDialog(
            names = selected.map { it.name },
            onDismiss = { viewModel.showDialog { it.copy(batchRename = false) } },
            onApply = viewModel::batchRename,
        )
    }
    if (dialogs.delete) {
        DeleteDialog(
            count = selected.size,
            sizeLabel = formatSize(context, viewModel.selectedSize()),
            onDismiss = { viewModel.showDialog { it.copy(delete = false) } },
            onConfirm = viewModel::confirmDelete,
        )
    }
    if (dialogs.zipName) {
        NameDialog(
            title = stringResource(R.string.zip_name_title),
            initial = "archive.zip",
            onDismiss = { viewModel.showDialog { it.copy(zipName = false) } },
            onConfirm = viewModel::compressSelected,
        )
    }
    if (dialogs.newMenu) {
        ChoiceDialog(
            title = stringResource(R.string.action_new),
            options = listOf(
                stringResource(R.string.new_folder) to {
                    viewModel.showDialog { it.copy(newMenu = false, createFolder = true) }
                },
                stringResource(R.string.new_file) to {
                    viewModel.showDialog { it.copy(newMenu = false, createFile = true) }
                },
            ),
            onDismiss = { viewModel.showDialog { it.copy(newMenu = false) } },
        )
    }
    if (dialogs.extract) {
        ChoiceDialog(
            title = stringResource(R.string.action_extract),
            options = listOf(
                stringResource(R.string.extract_here) to { viewModel.extractSelected(toOtherPane = false, subfolder = false) },
                stringResource(R.string.extract_other) to { viewModel.extractSelected(toOtherPane = true, subfolder = false) },
                stringResource(R.string.extract_subfolder) to { viewModel.extractSelected(toOtherPane = false, subfolder = true) },
            ),
            onDismiss = { viewModel.showDialog { it.copy(extract = false) } },
        )
    }
    if (dialogs.sort) {
        SortDialog(
            current = state.panes.active.activeTab.sort,
            onDismiss = { viewModel.showDialog { it.copy(sort = false) } },
            onApply = viewModel::setSort,
        )
    }
    dialogs.properties?.let { props ->
        PropertiesDialog(
            properties = props,
            size = dialogs.propertiesSize,
            hash = dialogs.propertiesHash,
            onDismiss = { viewModel.showDialog { it.copy(properties = null) } },
        )
    }
    dialogs.conflict?.let { conflict ->
        ConflictDialog(name = conflict.name, onResolve = viewModel::resolveConflict)
    }
    state.progress?.let { progress ->
        ProgressDialog(progress = progress, onCancel = viewModel::cancelOperation)
    }
    if (dialogs.yandex) {
        YandexConnectDialog(
            account = state.yandex,
            onDismiss = viewModel::cancelYandexLogin,
            onClientId = viewModel::saveYandexClientId,
            onSignIn = viewModel::startYandexLogin,
            onConfirmCode = viewModel::confirmYandexCode,
            onDebugToken = viewModel::saveYandexDebugToken,
            onSignOut = {
                viewModel.signOutYandex()
                viewModel.showDialog { it.copy(yandex = false) }
            },
            onOpen = {
                viewModel.showDialog { it.copy(yandex = false) }
                viewModel.openYandexDisk()
            },
        )
    }
    if (dialogs.dropAction) {
        DropActionDialog(
            count = state.pendingDrop?.paths?.size ?: 0,
            onCopy = { viewModel.confirmDrop(move = false) },
            onMove = { viewModel.confirmDrop(move = true) },
            onDismiss = viewModel::cancelDrop,
        )
    }
    if (dialogs.more) {
        ChoiceDialog(
            title = stringResource(R.string.more_title),
            options = listOf(
                stringResource(R.string.action_properties) to {
                    viewModel.showDialog { it.copy(more = false) }
                    viewModel.openProperties()
                },
                stringResource(R.string.select_all) to {
                    viewModel.selectAll()
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.select_invert) to {
                    viewModel.invertSelection()
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.action_open_with) to {
                    selected.firstOrNull { !it.isDirectory && !it.isVirtual && BrowseLocation.parse(it.path) is BrowseLocation.Directory }?.let { opener.openWith(File(it.path)) }
                        ?: Toast.makeText(context, context.getString(R.string.copy_to_device_first), Toast.LENGTH_SHORT).show()
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.action_share) to {
                    val files = selected.filter { !it.isDirectory && !it.isVirtual && BrowseLocation.parse(it.path) is BrowseLocation.Directory }.map { File(it.path) }
                    if (!opener.share(files)) {
                        Toast.makeText(context, context.getString(R.string.share_failed), Toast.LENGTH_SHORT).show()
                    }
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.action_edit) to {
                    selected.firstOrNull { MimeTypes.isText(it.name) && !it.isVirtual && BrowseLocation.parse(it.path) is BrowseLocation.Directory }?.let { onOpenEditor(it.path) }
                        ?: Toast.makeText(context, context.getString(R.string.copy_to_device_first), Toast.LENGTH_SHORT).show()
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.swap_panes) to {
                    viewModel.swapPanes()
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.copy_path) to {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("path", state.panes.active.activeTab.location))
                    Toast.makeText(context, context.getString(R.string.path_copied), Toast.LENGTH_SHORT).show()
                    viewModel.showDialog { it.copy(more = false) }
                },
                stringResource(R.string.bookmark_add) to {
                    viewModel.pinCurrent()
                    viewModel.showDialog { it.copy(more = false) }
                },
            ),
            onDismiss = { viewModel.showDialog { it.copy(more = false) } },
        )
    }
}
