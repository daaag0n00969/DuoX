package io.duox.filemanager.domain.pane

import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.domain.model.SortSpec
import java.util.UUID

/**
 * One tab inside a pane. History, sort, filter, and selection are tab-local
 * so switching tabs never leaks another folder's selection.
 */
data class TabState(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val location: String,
    val backStack: List<String> = emptyList(),
    val forwardStack: List<String> = emptyList(),
    val sort: SortSpec = SortSpec(),
    val filter: String = "",
    val selection: Set<String> = emptySet(),
) {
    val canGoBack: Boolean get() = backStack.isNotEmpty()
    val canGoForward: Boolean get() = forwardStack.isNotEmpty()
}

data class PaneState(
    val id: PaneId,
    val tabs: List<TabState>,
    val activeTabIndex: Int = 0,
) {
    init {
        require(tabs.isNotEmpty()) { "A pane always keeps at least one tab" }
        require(activeTabIndex in tabs.indices) { "activeTabIndex out of range" }
    }

    val activeTab: TabState get() = tabs[activeTabIndex]
}

data class DualPaneState(
    val left: PaneState,
    val right: PaneState,
    val activePane: PaneId = PaneId.LEFT,
) {
    fun pane(id: PaneId): PaneState = if (id == PaneId.LEFT) left else right

    fun other(id: PaneId): PaneState = if (id == PaneId.LEFT) right else left

    val active: PaneState get() = pane(activePane)

    val inactive: PaneState get() = other(activePane)

    fun withPane(id: PaneId, pane: PaneState): DualPaneState =
        if (id == PaneId.LEFT) copy(left = pane) else copy(right = pane)
}
