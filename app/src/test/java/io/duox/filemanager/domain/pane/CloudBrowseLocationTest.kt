package io.duox.filemanager.domain.pane

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.PaneId
import io.duox.filemanager.domain.model.VfsPath
import org.junit.Test

class CloudBrowseLocationTest {
    @Test
    fun parseAndRoundTripCloudPaths() {
        val root = BrowseLocation.parse("yd://default/")
        assertThat(root).isEqualTo(BrowseLocation.Cloud("default", "/"))
        val nested = BrowseLocation.Cloud("default", "/Docs/Inbox")
        assertThat(BrowseLocation.parse(nested.displayPath)).isEqualTo(nested)
        assertThat(VfsPath.parse(nested.displayPath)).isEqualTo(VfsPath.Cloud("default", "/Docs/Inbox"))
    }

    @Test
    fun reducerNavigatesCloudHistoryAndParents() {
        var state = PaneReducer.initial("/local", "/local")
        val root = BrowseLocation.Cloud("default", "/").displayPath
        val docs = BrowseLocation.Cloud("default", "/Docs").displayPath
        state = PaneReducer.navigate(state, PaneId.LEFT, root)
        state = PaneReducer.navigate(state, PaneId.LEFT, docs)
        assertThat(state.left.activeTab.location).isEqualTo(docs)
        assertThat(state.left.activeTab.title).isEqualTo("Docs")
        assertThat(state.right.activeTab.location).isEqualTo("/local")

        state = PaneReducer.goUp(state, PaneId.LEFT)
        assertThat(state.left.activeTab.location).isEqualTo(root)
        assertThat(PaneReducer.parentOf(root)).isNull()
        assertThat(PaneReducer.titleFor(root)).isEqualTo("Yandex Disk")

        state = PaneReducer.goBack(state, PaneId.LEFT)
        assertThat(state.left.activeTab.location).isEqualTo(docs)
    }
    @Test
    fun cloudPathRetainsTrailingSpacesInsteadOfAddressingDifferentFile() {
        val path = VfsPath.Cloud("default", "/Docs/note.txt ")
        assertThat(path.name).isEqualTo("note.txt ")
        assertThat(VfsPath.parse(path.displayPath).displayPath).isEqualTo("yd://default/Docs/note.txt ")
        assertThat(io.duox.filemanager.engine.yandex.YandexPaths.toDiskPath(path.normalizedPath)).isEqualTo("disk:/Docs/note.txt ")
    }

}
