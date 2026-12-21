package io.duox.filemanager.domain.pane

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.domain.model.SortField
import io.duox.filemanager.domain.model.SortSpec
import org.junit.Test

class PaneReducerTest {
    @Test
    fun navigationMaintainsIndependentHistoryPerPane() {
        var state = PaneReducer.initial("/left", "/right")
        state = PaneReducer.navigate(state, PaneId.LEFT, "/left/docs")
        state = PaneReducer.navigate(state, PaneId.LEFT, "/left/docs/a")
        state = PaneReducer.navigate(state, PaneId.RIGHT, "/right/music")

        assertThat(state.left.activeTab.location).isEqualTo("/left/docs/a")
        assertThat(state.right.activeTab.location).isEqualTo("/right/music")
        assertThat(state.left.activeTab.canGoBack).isTrue()

        state = PaneReducer.goBack(state, PaneId.LEFT)
        assertThat(state.left.activeTab.location).isEqualTo("/left/docs")
        assertThat(state.left.activeTab.canGoForward).isTrue()

        state = PaneReducer.goForward(state, PaneId.LEFT)
        assertThat(state.left.activeTab.location).isEqualTo("/left/docs/a")
        assertThat(state.right.activeTab.location).isEqualTo("/right/music")
    }

    @Test
    fun tabsKeepOwnFilterSortAndSelection() {
        var state = PaneReducer.initial("/a", "/b")
        state = PaneReducer.setFilter(state, PaneId.LEFT, "txt")
        state = PaneReducer.toggleSelection(state, PaneId.LEFT, "/a/one.txt")
        state = PaneReducer.addTab(state, PaneId.LEFT, "/a/other")
        assertThat(state.left.tabs).hasSize(2)
        assertThat(state.left.activeTab.filter).isEmpty()
        assertThat(state.left.activeTab.selection).isEmpty()

        state = PaneReducer.selectTab(state, PaneId.LEFT, 0)
        assertThat(state.left.activeTab.filter).isEqualTo("txt")
        assertThat(state.left.activeTab.selection).containsExactly("/a/one.txt")

        state = PaneReducer.setSort(state, PaneId.LEFT, SortSpec(field = SortField.SIZE))
        assertThat(state.left.activeTab.sort.field).isEqualTo(SortField.SIZE)
        assertThat(state.right.activeTab.sort.field).isEqualTo(SortField.NAME)
    }

    @Test
    fun selectAllInvertAndClear() {
        var state = PaneReducer.initial("/a", "/b")
        val paths = listOf("/a/1", "/a/2", "/a/3")
        state = PaneReducer.selectAll(state, PaneId.LEFT, paths)
        assertThat(state.left.activeTab.selection).containsExactlyElementsIn(paths)

        state = PaneReducer.toggleSelection(state, PaneId.LEFT, "/a/2")
        state = PaneReducer.invertSelection(state, PaneId.LEFT, paths)
        assertThat(state.left.activeTab.selection).containsExactly("/a/2")

        state = PaneReducer.clearSelection(state, PaneId.LEFT)
        assertThat(state.left.activeTab.selection).isEmpty()
    }

    @Test
    fun closeTabKeepsAtLeastOneAndGoUpUsesParent() {
        var state = PaneReducer.initial("/storage/emulated/0", "/storage/emulated/0/Download")
        state = PaneReducer.closeTab(state, PaneId.LEFT, 0)
        assertThat(state.left.tabs).hasSize(1)

        state = PaneReducer.addTab(state, PaneId.LEFT)
        state = PaneReducer.closeTab(state, PaneId.LEFT, 1)
        assertThat(state.left.tabs).hasSize(1)

        state = PaneReducer.goUp(state, PaneId.RIGHT)
        assertThat(state.right.activeTab.location).isEqualTo("/storage/emulated/0")
    }

    @Test
    fun zipParentWalksInnerPathThenLeavesArchive() {
        assertThat(PaneReducer.parentOf("/sdcard/a.zip!/docs/img")).isEqualTo("/sdcard/a.zip!/docs")
        assertThat(PaneReducer.parentOf("/sdcard/a.zip!/docs")).isEqualTo("/sdcard/a.zip!/")
        assertThat(PaneReducer.parentOf("/sdcard/a.zip!/")).isEqualTo("/sdcard")
    }

    @Test
    fun zipSubdirectoryNavigationKeepsArchiveRoot() {
        var state = PaneReducer.initial("/sdcard", "/sdcard")
        state = PaneReducer.navigate(state, PaneId.LEFT, "/sdcard/pack.zip!/")
        state = PaneReducer.navigate(state, PaneId.LEFT, "/sdcard/pack.zip!/publish")
        assertThat(state.left.activeTab.location).isEqualTo("/sdcard/pack.zip!/publish")
        state = PaneReducer.goUp(state, PaneId.LEFT)
        assertThat(state.left.activeTab.location).isEqualTo("/sdcard/pack.zip!/")
        state = PaneReducer.goUp(state, PaneId.LEFT)
        assertThat(state.left.activeTab.location).isEqualTo("/sdcard")
    }
}
