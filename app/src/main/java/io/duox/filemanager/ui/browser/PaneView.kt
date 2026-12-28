@file:OptIn(ExperimentalFoundationApi::class)

package io.duox.filemanager.ui.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.duox.filemanager.R
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.CloudQuota
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.ListDensity
import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.domain.pane.PaneState
import io.duox.filemanager.ui.common.formatSize
import io.duox.filemanager.ui.common.formatTime
import io.duox.filemanager.viewmodel.PaneListing

@Composable
fun PaneView(
    pane: PaneState,
    listing: PaneListing,
    active: Boolean,
    compact: Boolean,
    density: ListDensity,
    onActivate: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onSort: () -> Unit,
    onSearch: () -> Unit,
    onMore: () -> Unit,
    onAddTab: () -> Unit,
    onCloseTab: (Int) -> Unit,
    onSelectTab: (Int) -> Unit,
    onOpenYandex: () -> Unit,
    onBreadcrumb: (String) -> Unit,
    onFilter: (String) -> Unit,
    onOpen: (FileItem) -> Unit,
    onToggleSelect: (FileItem) -> Unit,
    onLongPress: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
    dropHighlight: Boolean = false,
    quota: CloudQuota? = null,
    cloudRootLabel: String = "Yandex Disk",
    onBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    onDragStart: (FileItem, Offset) -> Unit = { _, _ -> },
    onDrag: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
) {
    val tab = pane.activeTab
    val borderColor = when {
        dropHighlight -> MaterialTheme.colorScheme.tertiary
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val corner = if (compact) 8.dp else 16.dp
    var filterOpen by rememberSaveable(pane.id, tab.id) { mutableStateOf(false) }
    val showFilter = filterOpen || tab.filter.isNotBlank()
    val cloud = BrowseLocation.parse(tab.location) as? BrowseLocation.Cloud
    Column(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .border(if (active || dropHighlight) 2.dp else 1.dp, borderColor, RoundedCornerShape(corner))
            .clip(RoundedCornerShape(corner))
            .background(
                if (dropHighlight) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.10f)
                else MaterialTheme.colorScheme.surface,
            )
            .combinedClickable(onClick = onActivate, onLongClick = onActivate),
    ) {
        PaneHeader(
            pane = pane,
            active = active,
            compact = compact,
            filterActive = showFilter,
            onBack = onBack,
            onForward = onForward,
            onUp = onUp,
            onRefresh = onRefresh,
            onSort = onSort,
            onSearch = onSearch,
            onFilter = { filterOpen = !filterOpen },
            onMore = onMore,
            onAddTab = onAddTab,
            onCloseTab = onCloseTab,
            onSelectTab = onSelectTab,
            onOpenYandex = onOpenYandex,
            yandexSelected = cloud != null,
        )
        Breadcrumbs(location = tab.location, compact = compact, cloudRootLabel = cloudRootLabel, onClick = onBreadcrumb)
        if (cloud != null && quota != null && quota.totalSpace > 0L) {
            val fraction = (quota.usedSpace.toFloat() / quota.totalSpace.toFloat()).coerceIn(0f, 1f)
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(
                        R.string.yandex_quota,
                        formatSize(LocalContext.current, quota.usedSpace),
                        formatSize(LocalContext.current, quota.totalSpace),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (showFilter) {
            OutlinedTextField(
                value = tab.filter,
                onValueChange = onFilter,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = if (compact) 2.dp else 4.dp),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text(stringResource(R.string.filter_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = OutlinedTextFieldDefaults.colors(),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                listing.loading && listing.items.isEmpty() -> {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                listing.error != null -> {
                    Text(
                        listingErrorText(listing.error),
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                listing.items.isEmpty() -> {
                    Text(
                        stringResource(if (tab.filter.isBlank()) R.string.empty_folder else R.string.empty_filter),
                        modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(listing.items, key = { it.path }) { item ->
                            FileRow(
                                item = item,
                                selected = item.path in tab.selection,
                                selecting = tab.selection.isNotEmpty(),
                                density = density,
                                onClick = { onOpen(item) },
                                onToggle = { onToggleSelect(item) },
                                onLongPress = { onLongPress(item) },
                                onDragStart = { offset -> onDragStart(item, offset) },
                                onDrag = onDrag,
                                onDragEnd = onDragEnd,
                                onDragCancel = onDragCancel,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(
    pane: PaneState,
    active: Boolean,
    compact: Boolean,
    filterActive: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onSort: () -> Unit,
    onSearch: () -> Unit,
    onFilter: () -> Unit,
    onMore: () -> Unit,
    onAddTab: () -> Unit,
    onCloseTab: (Int) -> Unit,
    onSelectTab: (Int) -> Unit,
    onOpenYandex: () -> Unit,
    yandexSelected: Boolean,
) {
    val tab = pane.activeTab
    val iconButtonSize = if (compact) 32.dp else 40.dp
    val iconSize = if (compact) 18.dp else 22.dp
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active) {
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            Text(
                text = stringResource(if (pane.id == PaneId.LEFT) R.string.pane_left else R.string.pane_right),
                style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 6.dp, end = 4.dp),
            )
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactIconButton(onClick = onBack, enabled = tab.canGoBack, size = iconButtonSize) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.nav_back), Modifier.size(iconSize))
                }
                CompactIconButton(onClick = onForward, enabled = tab.canGoForward, size = iconButtonSize) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.nav_forward), Modifier.size(iconSize))
                }
                CompactIconButton(onClick = onUp, size = iconButtonSize) {
                    Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.nav_up), Modifier.size(iconSize))
                }
                CompactIconButton(onClick = onRefresh, size = iconButtonSize) {
                    Icon(Icons.Outlined.Refresh, stringResource(R.string.nav_refresh), Modifier.size(iconSize))
                }
                CompactIconButton(onClick = onSort, size = iconButtonSize) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.sort), Modifier.size(iconSize))
                }
                CompactIconButton(onClick = onFilter, size = iconButtonSize) {
                    Icon(
                        Icons.Outlined.FilterAlt,
                        stringResource(R.string.filter_toggle),
                        Modifier.size(iconSize),
                        tint = if (filterActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                CompactIconButton(onClick = onSearch, size = iconButtonSize) {
                    Icon(Icons.Outlined.Search, stringResource(R.string.action_search), Modifier.size(iconSize))
                }
                CompactIconButton(onClick = onMore, size = iconButtonSize) {
                    Icon(Icons.Outlined.MoreVert, stringResource(R.string.action_more), Modifier.size(iconSize))
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = if (compact) 0.dp else 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            pane.tabs.forEachIndexed { index, item ->
                FilterChip(
                    selected = index == pane.activeTabIndex,
                    onClick = { onSelectTab(index) },
                    modifier = if (compact) Modifier.height(28.dp) else Modifier,
                    label = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = if (pane.tabs.size > 1) {
                        {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.tab_close),
                                modifier = Modifier
                                    .size(16.dp)
                                    .combinedClickable(onClick = { onCloseTab(index) }, onLongClick = { onCloseTab(index) }),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
            CompactIconButton(onClick = onAddTab, size = iconButtonSize) {
                Icon(Icons.Outlined.Add, stringResource(R.string.tab_new), Modifier.size(iconSize))
            }
            FilterChip(
                selected = yandexSelected,
                onClick = onOpenYandex,
                modifier = if (compact) Modifier.height(28.dp) else Modifier,
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Cloud,
                        contentDescription = stringResource(R.string.yandex_disk),
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(stringResource(R.string.yandex_disk_chip), maxLines = 1) },
            )
        }
    }
}

@Composable
private fun CompactIconButton(
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(size)) {
        content()
    }
}

@Composable
private fun Breadcrumbs(location: String, compact: Boolean, cloudRootLabel: String, onClick: (String) -> Unit) {
    val crumbs = buildCrumbs(location, cloudRootLabel)
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = if (compact) 0.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { index, crumb ->
            Text(
                text = crumb.label,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .combinedClickable(onClick = { onClick(crumb.path) }, onLongClick = { onClick(crumb.path) })
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            if (index != crumbs.lastIndex) {
                Text(
                    if (crumb.label == "/") " " else " / ",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun listingErrorText(error: String?): String = when (error) {
    "zip_encrypted" -> stringResource(R.string.zip_encrypted)
    "zip_invalid" -> stringResource(R.string.zip_invalid)
    "cloud_auth" -> stringResource(R.string.cloud_auth)
    "cloud_not_connected" -> stringResource(R.string.cloud_not_connected)
    "cloud_offline" -> stringResource(R.string.cloud_offline)
    "cloud_too_large" -> stringResource(R.string.cloud_too_large)
    "cloud_no_space" -> stringResource(R.string.cloud_no_space)
    "cloud_rate_limit" -> stringResource(R.string.cloud_rate_limit)
    else -> stringResource(R.string.error_list)
}

private data class Crumb(val label: String, val path: String)

private fun buildCrumbs(location: String, cloudRootLabel: String = "Yandex Disk"): List<Crumb> {
    if (location.startsWith(BrowseLocation.CLOUD_SCHEME)) {
        val cloud = BrowseLocation.parse(location) as BrowseLocation.Cloud
        val crumbs = mutableListOf(Crumb(cloudRootLabel, BrowseLocation.Cloud(cloud.accountId, "/").displayPath))
        val parts = cloud.path.split('/').filter { it.isNotBlank() }
        var acc = ""
        parts.forEach { part ->
            acc = if (acc.isEmpty()) "/$part" else "$acc/$part"
            crumbs += Crumb(part, BrowseLocation.Cloud(cloud.accountId, acc).displayPath)
        }
        return crumbs
    }
    val zipMarker = location.indexOf("!/")
    val zipOnly = location.endsWith("!")
    if (zipMarker >= 0 || zipOnly) {
        val zipPath = if (zipMarker >= 0) location.substring(0, zipMarker) else location.dropLast(1)
        val inner = if (zipMarker >= 0) location.substring(zipMarker + 2) else ""
        val crumbs = buildCrumbs(zipPath, cloudRootLabel).toMutableList()
        crumbs += Crumb(java.io.File(zipPath).name, "$zipPath!/")
        if (inner.isNotBlank()) {
            var acc = ""
            inner.split('/').filter { it.isNotBlank() }.forEach { part ->
                acc = if (acc.isEmpty()) part else "$acc/$part"
                crumbs += Crumb(part, "$zipPath!/$acc")
            }
        }
        return crumbs
    }
    val parts = location.split('/').filter { it.isNotBlank() }
    val crumbs = mutableListOf(Crumb("/", "/"))
    var acc = ""
    parts.forEach { part ->
        acc += "/$part"
        crumbs += Crumb(part, acc)
    }
    return crumbs
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: FileItem,
    selected: Boolean,
    selecting: Boolean,
    density: ListDensity,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
    onDragStart: (Offset) -> Unit = {},
    onDrag: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDragCancel: () -> Unit = {},
) {
    val context = LocalContext.current
    val vertical = if (density == ListDensity.COMPACT) 4.dp else 8.dp
    var rowOrigin by remember { mutableStateOf(Offset.Zero) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { rowOrigin = it.boundsInRoot().topLeft }
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .pointerInput(item.path) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset -> onDragStart(rowOrigin + offset) },
                    onDrag = { change, _ ->
                        change.consume()
                        onDrag(rowOrigin + change.position)
                    },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragCancel,
                )
            }
            .padding(horizontal = 8.dp, vertical = vertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .combinedClickable(onClick = onToggle, onLongClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            if (selecting || selected) {
                Checkbox(checked = selected, onCheckedChange = { onToggle() })
            } else {
                Icon(fileIcon(item), contentDescription = null, tint = fileTint(item))
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            val meta = buildString {
                if (item.isDirectory) append(stringResource(R.string.item_folder))
                else append(formatSize(context, item.size))
                append(" · ")
                append(formatTime(item.lastModified))
            }
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) {
            Icon(Icons.Outlined.CheckBox, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        } else if (selecting) {
            Icon(Icons.Outlined.CheckBoxOutlineBlank, contentDescription = null)
        }
    }
}
