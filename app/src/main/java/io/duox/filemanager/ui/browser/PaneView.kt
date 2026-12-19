@file:OptIn(ExperimentalFoundationApi::class)

package io.duox.filemanager.ui.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.duox.filemanager.R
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
    onBreadcrumb: (String) -> Unit,
    onFilter: (String) -> Unit,
    onOpen: (FileItem) -> Unit,
    onToggleSelect: (FileItem) -> Unit,
    onLongPress: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tab = pane.activeTab
    val borderColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = modifier
            .fillMaxSize()
            .border(if (active) 2.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onActivate, onLongClick = onActivate),
    ) {
        PaneHeader(
            pane = pane,
            active = active,
            onBack = onBack,
            onForward = onForward,
            onUp = onUp,
            onRefresh = onRefresh,
            onSort = onSort,
            onSearch = onSearch,
            onMore = onMore,
            onAddTab = onAddTab,
            onCloseTab = onCloseTab,
            onSelectTab = onSelectTab,
        )
        Breadcrumbs(location = tab.location, onClick = onBreadcrumb)
        OutlinedTextField(
            value = tab.filter,
            onValueChange = onFilter,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.filter_hint)) },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                listing.loading && listing.items.isEmpty() -> {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                listing.error != null -> {
                    Text(
                        stringResource(R.string.error_list),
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
) {
    val tab = pane.activeTab
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(if (pane.id == PaneId.LEFT) R.string.pane_left else R.string.pane_right),
                style = MaterialTheme.typography.labelLarge,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
            if (active) {
                Text(
                    text = " · ${stringResource(R.string.pane_active)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onBack, enabled = tab.canGoBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.nav_back))
            }
            IconButton(onClick = onForward, enabled = tab.canGoForward) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.nav_forward))
            }
            IconButton(onClick = onUp) { Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.nav_up)) }
            IconButton(onClick = onRefresh) { Icon(Icons.Outlined.Refresh, stringResource(R.string.nav_refresh)) }
            IconButton(onClick = onSort) { Icon(Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.sort)) }
            IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, stringResource(R.string.action_search)) }
            IconButton(onClick = onMore) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.action_more)) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            pane.tabs.forEachIndexed { index, item ->
                FilterChip(
                    selected = index == pane.activeTabIndex,
                    onClick = { onSelectTab(index) },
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
            IconButton(onClick = onAddTab) {
                Icon(Icons.Outlined.Add, stringResource(R.string.tab_new))
            }
        }
    }
}

@Composable
private fun Breadcrumbs(location: String, onClick: (String) -> Unit) {
    val crumbs = buildCrumbs(location)
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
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
                Text(" / ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class Crumb(val label: String, val path: String)

private fun buildCrumbs(location: String): List<Crumb> {
    val zipMarker = location.indexOf("!/")
    val zipOnly = location.endsWith("!")
    if (zipMarker >= 0 || zipOnly) {
        val zipPath = if (zipMarker >= 0) location.substring(0, zipMarker) else location.dropLast(1)
        val inner = if (zipMarker >= 0) location.substring(zipMarker + 2) else ""
        val crumbs = buildCrumbs(zipPath).toMutableList()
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
) {
    val context = LocalContext.current
    val vertical = if (density == ListDensity.COMPACT) 6.dp else 10.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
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
