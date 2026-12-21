package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.SortDirection
import io.duox.filemanager.domain.model.SortField
import io.duox.filemanager.domain.model.SortSpec
import org.junit.Test

class SortFilterTest {
    private val folder = item("Docs", directory = true, size = 0, modified = 10, ext = "")
    private val alpha = item("alpha.txt", size = 30, modified = 30, ext = "txt")
    private val beta = item("beta.md", size = 10, modified = 20, ext = "md")
    private val hidden = item(".secret", size = 5, modified = 40, ext = "", hidden = true)

    @Test
    fun foldersFirstThenNameAscending() {
        val sorted = SortFilter.apply(
            listOf(alpha, folder, beta),
            SortSpec(SortField.NAME, SortDirection.ASC, foldersFirst = true),
            filter = "",
            showHidden = true,
        )
        assertThat(sorted.map { it.name }).containsExactly("Docs", "alpha.txt", "beta.md").inOrder()
    }

    @Test
    fun sortBySizeDescending() {
        val sorted = SortFilter.apply(
            listOf(alpha, beta, folder),
            SortSpec(SortField.SIZE, SortDirection.DESC, foldersFirst = false),
            filter = "",
            showHidden = true,
        )
        assertThat(sorted.map { it.name }).containsExactly("alpha.txt", "beta.md", "Docs").inOrder()
    }

    @Test
    fun sortByModifiedAndExtension() {
        val byModified = SortFilter.apply(
            listOf(alpha, beta),
            SortSpec(SortField.MODIFIED, SortDirection.ASC, foldersFirst = false),
            "",
            true,
        )
        assertThat(byModified.map { it.name }).containsExactly("beta.md", "alpha.txt").inOrder()

        val byExt = SortFilter.apply(
            listOf(alpha, beta),
            SortSpec(SortField.EXTENSION, SortDirection.ASC, foldersFirst = false),
            "",
            true,
        )
        assertThat(byExt.map { it.name }).containsExactly("beta.md", "alpha.txt").inOrder()
    }

    @Test
    fun hidesDotfilesAndAppliesFilter() {
        val hiddenOff = SortFilter.apply(listOf(alpha, hidden, beta), SortSpec(), "", showHidden = false)
        assertThat(hiddenOff.map { it.name }).doesNotContain(".secret")

        val filtered = SortFilter.apply(listOf(alpha, beta), SortSpec(), "alp", showHidden = true)
        assertThat(filtered.map { it.name }).containsExactly("alpha.txt")
    }

    private fun item(
        name: String,
        directory: Boolean = false,
        size: Long,
        modified: Long,
        ext: String,
        hidden: Boolean = false,
    ) = FileItem(
        path = "/tmp/$name",
        name = name,
        isDirectory = directory,
        size = size,
        lastModified = modified,
        isHidden = hidden,
        extension = ext,
        canRead = true,
        canWrite = true,
        isArchive = false,
        mimeType = "text/plain",
    )
}
