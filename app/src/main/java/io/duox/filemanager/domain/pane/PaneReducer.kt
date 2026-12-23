package io.duox.filemanager.domain.pane

import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.domain.model.SortSpec
import java.io.File

/**
 * Pure pane/tab transitions. The ViewModel applies these and then reloads listings.
 * Keeping this logic free of Android and I/O makes history, tabs, and selection easy to test.
 */
object PaneReducer {

    fun initial(leftPath: String, rightPath: String, sort: SortSpec = SortSpec()): DualPaneState {
        return DualPaneState(
            left = PaneState(PaneId.LEFT, listOf(newTab(leftPath, sort))),
            right = PaneState(PaneId.RIGHT, listOf(newTab(rightPath, sort))),
            activePane = PaneId.LEFT,
        )
    }

    fun newTab(path: String, sort: SortSpec = SortSpec()): TabState {
        return TabState(
            title = titleFor(path),
            location = path,
            sort = sort,
        )
    }

    fun setActivePane(state: DualPaneState, paneId: PaneId): DualPaneState =
        state.copy(activePane = paneId)

    fun navigate(state: DualPaneState, paneId: PaneId, destination: String): DualPaneState {
        return updateActiveTab(state, paneId) { tab ->
            if (tab.location == destination) {
                tab.copy(selection = emptySet(), filter = "")
            } else {
                tab.copy(
                    location = destination,
                    title = titleFor(destination),
                    backStack = tab.backStack + tab.location,
                    forwardStack = emptyList(),
                    selection = emptySet(),
                    filter = "",
                )
            }
        }
    }

    fun goBack(state: DualPaneState, paneId: PaneId): DualPaneState {
        return updateActiveTab(state, paneId) { tab ->
            val previous = tab.backStack.lastOrNull() ?: return@updateActiveTab tab
            tab.copy(
                location = previous,
                title = titleFor(previous),
                backStack = tab.backStack.dropLast(1),
                forwardStack = listOf(tab.location) + tab.forwardStack,
                selection = emptySet(),
                filter = "",
            )
        }
    }

    fun goForward(state: DualPaneState, paneId: PaneId): DualPaneState {
        return updateActiveTab(state, paneId) { tab ->
            val next = tab.forwardStack.firstOrNull() ?: return@updateActiveTab tab
            tab.copy(
                location = next,
                title = titleFor(next),
                backStack = tab.backStack + tab.location,
                forwardStack = tab.forwardStack.drop(1),
                selection = emptySet(),
                filter = "",
            )
        }
    }

    fun goUp(state: DualPaneState, paneId: PaneId): DualPaneState {
        val tab = state.pane(paneId).activeTab
        val parent = parentOf(tab.location) ?: return state
        return navigate(state, paneId, parent)
    }

    fun addTab(state: DualPaneState, paneId: PaneId, path: String? = null): DualPaneState {
        val pane = state.pane(paneId)
        val location = path ?: pane.activeTab.location
        val tab = newTab(location, pane.activeTab.sort)
        val tabs = pane.tabs + tab
        return state.withPane(paneId, pane.copy(tabs = tabs, activeTabIndex = tabs.lastIndex))
    }

    fun closeTab(state: DualPaneState, paneId: PaneId, index: Int): DualPaneState {
        val pane = state.pane(paneId)
        if (pane.tabs.size == 1) return state
        if (index !in pane.tabs.indices) return state
        val tabs = pane.tabs.toMutableList().also { it.removeAt(index) }
        val newIndex = when {
            pane.activeTabIndex > index -> pane.activeTabIndex - 1
            pane.activeTabIndex == index -> index.coerceAtMost(tabs.lastIndex)
            else -> pane.activeTabIndex
        }
        return state.withPane(paneId, pane.copy(tabs = tabs, activeTabIndex = newIndex))
    }

    fun selectTab(state: DualPaneState, paneId: PaneId, index: Int): DualPaneState {
        val pane = state.pane(paneId)
        if (index !in pane.tabs.indices) return state
        return state.withPane(paneId, pane.copy(activeTabIndex = index)).copy(activePane = paneId)
    }

    fun setSort(state: DualPaneState, paneId: PaneId, sort: SortSpec): DualPaneState =
        updateActiveTab(state, paneId) { it.copy(sort = sort) }

    fun setFilter(state: DualPaneState, paneId: PaneId, filter: String): DualPaneState =
        updateActiveTab(state, paneId) { it.copy(filter = filter) }

    fun toggleSelection(state: DualPaneState, paneId: PaneId, path: String): DualPaneState {
        return updateActiveTab(state, paneId) { tab ->
            val next = tab.selection.toMutableSet()
            if (!next.add(path)) next.remove(path)
            tab.copy(selection = next)
        }
    }

    fun setSelection(state: DualPaneState, paneId: PaneId, selection: Set<String>): DualPaneState =
        updateActiveTab(state, paneId) { it.copy(selection = selection) }

    fun selectAll(state: DualPaneState, paneId: PaneId, paths: Collection<String>): DualPaneState =
        setSelection(state, paneId, paths.toSet())

    fun invertSelection(state: DualPaneState, paneId: PaneId, paths: Collection<String>): DualPaneState {
        val current = state.pane(paneId).activeTab.selection
        val inverted = paths.filterNot { it in current }.toSet()
        return setSelection(state, paneId, inverted)
    }

    fun clearSelection(state: DualPaneState, paneId: PaneId): DualPaneState =
        setSelection(state, paneId, emptySet())

    fun swapPanes(state: DualPaneState): DualPaneState {
        return DualPaneState(
            left = state.right.copy(id = PaneId.LEFT),
            right = state.left.copy(id = PaneId.RIGHT),
            activePane = if (state.activePane == PaneId.LEFT) PaneId.RIGHT else PaneId.LEFT,
        )
    }

    fun parentOf(location: String): String? {
        return when (val parsed = BrowseLocation.parse(location)) {
            is BrowseLocation.Directory -> {
                val file = File(parsed.path)
                val parent = file.parent ?: return null
                if (parsed.path == parent) null else parent
            }
            is BrowseLocation.Zip -> {
                if (parsed.innerPath.isBlank()) {
                    File(parsed.zipPath).parent
                } else {
                    val parentInner = parsed.innerPath.substringBeforeLast('/', missingDelimiterValue = "")
                    BrowseLocation.Zip(parsed.zipPath, parentInner).displayPath
                }
            }
            is BrowseLocation.Cloud -> {
                io.duox.filemanager.domain.model.VfsPath.Cloud(parsed.accountId, parsed.path).parent()?.displayPath
            }
        }
    }

    fun titleFor(location: String): String {
        return when (val parsed = BrowseLocation.parse(location)) {
            is BrowseLocation.Directory -> File(parsed.path).name.ifBlank { parsed.path }
            is BrowseLocation.Zip -> {
                if (parsed.innerPath.isBlank()) File(parsed.zipPath).name
                else parsed.innerPath.substringAfterLast('/')
            }
            is BrowseLocation.Cloud -> {
                val path = io.duox.filemanager.domain.model.VfsPath.normalizeCloudPath(parsed.path)
                if (path == "/") "Yandex Disk" else path.substringAfterLast('/')
            }
        }
    }

    private fun updateActiveTab(
        state: DualPaneState,
        paneId: PaneId,
        transform: (TabState) -> TabState,
    ): DualPaneState {
        val pane = state.pane(paneId)
        val tabs = pane.tabs.toMutableList()
        tabs[pane.activeTabIndex] = transform(pane.activeTab)
        return state.withPane(paneId, pane.copy(tabs = tabs)).copy(activePane = paneId)
    }
}
