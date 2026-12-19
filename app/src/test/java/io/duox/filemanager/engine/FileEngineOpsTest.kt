package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.BatchRenameSpec
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.SortSpec
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileEngineOpsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var engine: LocalFileEngine
    private lateinit var root: File

    @Before
    fun setUp() {
        engine = LocalFileEngine()
        root = tmp.newFolder("root")
    }

    @Test
    fun copyMoveDeleteAndRename() = runTest {
        val srcDir = File(root, "src").apply { mkdirs() }
        val destDir = File(root, "dest").apply { mkdirs() }
        val file = File(srcDir, "hello.txt").apply { writeText("hello") }

        engine.copy(listOf(file), destDir, ConflictPolicy.OVERWRITE)
        assertThat(File(destDir, "hello.txt").readText()).isEqualTo("hello")
        assertThat(file.exists()).isTrue()

        engine.move(listOf(file), destDir, ConflictPolicy.KEEP_BOTH)
        assertThat(file.exists()).isFalse()
        assertThat(File(destDir, "hello (1).txt").exists()).isTrue()

        val renamed = engine.rename(File(destDir, "hello.txt"), "renamed.txt")
        assertThat(renamed.name).isEqualTo("renamed.txt")

        engine.delete(listOf(renamed, File(destDir, "hello (1).txt")))
        assertThat(destDir.listFiles()?.toList().orEmpty()).isEmpty()
    }

    @Test
    fun conflictSkipAndOverwrite() = runTest {
        val src = File(root, "src").apply { mkdirs() }
        val dest = File(root, "dest").apply { mkdirs() }
        File(src, "a.txt").writeText("new")
        File(dest, "a.txt").writeText("old")

        engine.copy(listOf(File(src, "a.txt")), dest, ConflictPolicy.SKIP)
        assertThat(File(dest, "a.txt").readText()).isEqualTo("old")

        engine.copy(listOf(File(src, "a.txt")), dest, ConflictPolicy.OVERWRITE)
        assertThat(File(dest, "a.txt").readText()).isEqualTo("new")
    }

    @Test
    fun createFolderFileAndBatchRename() {
        val folder = engine.createFolder(root, "Inbox")
        val file = engine.createFile(folder, "todo.txt")
        assertThat(folder.isDirectory).isTrue()
        assertThat(file.exists()).isTrue()

        val renamed = engine.batchRename(listOf(file), BatchRenameSpec(prefix = "x_", suffix = "_y"))
        assertThat(renamed.single().name).isEqualTo("x_todo_y.txt")
    }

    @Test
    fun listsAndSortsDirectory() {
        File(root, "b.txt").writeText("b")
        File(root, "a.txt").writeText("aa")
        File(root, "folder").mkdirs()
        val items = engine.list(BrowseLocation.Directory(root.absolutePath), showHidden = true, sort = SortSpec(), filter = "")
        assertThat(items.map { it.name }).containsExactly("folder", "a.txt", "b.txt").inOrder()
    }

    @Test
    fun recursiveSearchFindsSubstringAndWildcard() = runTest {
        File(root, "nested").mkdirs()
        File(root, "nested/Photo.JPG").writeText("img")
        File(root, "notes.txt").writeText("n")
        val hits = mutableListOf<String>()
        engine.search(root, "*.jpg", showHidden = true) { hits += it.name }
        assertThat(hits).containsExactly("Photo.JPG")

        val textHits = mutableListOf<String>()
        engine.search(root, "note", showHidden = true) { textHits += it.name }
        assertThat(textHits).contains("notes.txt")
    }

    @Test
    fun folderSizeAndHash() {
        val file = File(root, "hash.txt").apply { writeText("abc") }
        File(root, "dir").mkdirs()
        File(root, "dir/a.bin").writeBytes(ByteArray(10))
        File(root, "dir/b.bin").writeBytes(ByteArray(5))
        assertThat(engine.folderSize(File(root, "dir"))).isEqualTo(15)
        assertThat(engine.sha256(file)).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }
}
