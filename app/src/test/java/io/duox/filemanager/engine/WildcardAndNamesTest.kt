package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.BatchRenameSpec
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WildcardAndNamesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun substringAndGlobMatching() {
        assertThat(Wildcard.matches("Readme.MD", "readme")).isTrue()
        assertThat(Wildcard.matches("photo.jpg", "*.jpg")).isTrue()
        assertThat(Wildcard.matches("photo.png", "*.jpg")).isFalse()
        assertThat(Wildcard.matches("file1.txt", "file?.txt")).isTrue()
        assertThat(Wildcard.matches("file12.txt", "file?.txt")).isFalse()
    }

    @Test
    fun uniqueSiblingKeepsBoth() {
        val dir = tmp.newFolder("dest")
        tmp.newFile("dest/note.txt")
        val unique = Names.uniqueSibling(dir, "note.txt")
        assertThat(unique.name).isEqualTo("note (1).txt")
    }

    @Test
    fun batchRenamePreviewAppliesPrefixSuffixAndReplace() {
        val preview = Names.batchRename(
            listOf("report.txt", "notes.txt"),
            BatchRenameSpec(prefix = "2026_", suffix = "_final", find = "report", replace = "summary"),
        )
        assertThat(preview.map { it.newName }).containsExactly("2026_summary_final.txt", "2026_notes_final.txt").inOrder()
    }

    @Test
    fun rejectsInvalidNames() {
        assertThat(Names.isValid("ok.txt")).isTrue()
        assertThat(Names.isValid("")).isFalse()
        assertThat(Names.isValid("a/b")).isFalse()
        assertThat(Names.isValid("..")).isFalse()
    }
}
