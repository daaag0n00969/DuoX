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
import java.nio.file.Files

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

    @Test
    fun copyAndMoveIntoSameFolderLeaveFileUntouchedAndDoNotPrompt() = runTest {
        val file = File(root, "note.txt").apply { writeText("keep me") }
        val unexpectedPrompt = ConflictHandler { error("must not prompt for the same file") }

        val copy = runCatching { engine.copy(listOf(file), root, ConflictPolicy.ASK, unexpectedPrompt) }
        val move = runCatching { engine.move(listOf(file), root, ConflictPolicy.OVERWRITE) }

        assertThat(copy.exceptionOrNull()?.message).isEqualTo("transfer_overlap")
        assertThat(move.exceptionOrNull()?.message).isEqualTo("transfer_overlap")
        assertThat(file.readText()).isEqualTo("keep me")
    }

    @Test
    fun aliasOfSourceDirectoryDoesNotAllowReplacingSource() = runTest {
        val source = File(root, "source").apply { mkdir() }
        val alias = Files.createSymbolicLink(File(root, "alias").toPath(), source.toPath()).toFile()
        val file = File(source, "note.txt").apply { writeText("original") }

        val result = runCatching { engine.move(listOf(file), alias, ConflictPolicy.OVERWRITE) }

        assertThat(result.exceptionOrNull()?.message).isEqualTo("transfer_overlap")
        assertThat(file.readText()).isEqualTo("original")
    }

    @Test
    fun copyingFolderIntoItselfDoesNotCreateDestination() = runTest {
        val source = File(root, "source").apply { mkdir() }
        val file = File(source, "note.txt").apply { writeText("original") }
        val destination = File(source, "subfolder")

        val result = runCatching { engine.copy(listOf(source), destination, ConflictPolicy.OVERWRITE) }

        assertThat(result.exceptionOrNull()?.message).isEqualTo("transfer_overlap")
        assertThat(file.readText()).isEqualTo("original")
        assertThat(destination.exists()).isFalse()
    }

    @Test
    fun copyAsksAgainAfterSingleOverwrite() = runTest {
        val src = File(root, "src").apply { mkdir() }
        val dest = File(root, "dest").apply { mkdir() }
        val names = listOf("first.txt", "second.txt")
        val sources = names.map { name ->
            File(dest, name).writeText("old")
            File(src, name).apply { writeText("new") }
        }
        val prompts = mutableListOf<String>()
        val handler = ConflictHandler { conflict ->
            prompts += File(conflict.destinationPath).name
            if (prompts.size == 1) ConflictPolicy.OVERWRITE else ConflictPolicy.SKIP
        }

        engine.copy(sources, dest, ConflictPolicy.ASK, handler)

        assertThat(prompts).containsExactlyElementsIn(names).inOrder()
        assertThat(File(dest, names[0]).readText()).isEqualTo("new")
        assertThat(File(dest, names[1]).readText()).isEqualTo("old")
    }
    @Test
    fun moveRetainsSourceEditedDuringCopy() = runTest {
        val src = File(root, "file.txt").apply { writeText("before") }
        val dest = File(root, "dest").apply { mkdir() }
        var edited = false
        val result = runCatching {
            engine.move(listOf(src), dest, ConflictPolicy.OVERWRITE, progress = { update ->
                if (!edited && update.bytesDone > 0) {
                    edited = true
                    src.writeText("edited")
                }
            })
        }
        assertThat(edited).isTrue()
        assertThat(result.isFailure).isTrue()
        assertThat(src.readText()).isEqualTo("edited")
    }

    @Test
    fun deletingDirectorySymlinkLeavesLinkedFilesUntouched() = runTest {
        val real = File(root, "real").apply { mkdir() }
        val file = File(real, "keep.txt").apply { writeText("keep") }
        val selected = File(root, "selected").apply { mkdir() }
        val link = Files.createSymbolicLink(File(selected, "link").toPath(), real.toPath())
        engine.delete(listOf(selected))
        assertThat(file.readText()).isEqualTo("keep")
        assertThat(Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)).isFalse()
        assertThat(selected.exists()).isFalse()
    }

    @Test
    fun folderMoveNeverDeletesNewUncopiedFile() = runTest {
        val source = File(root, "folder").apply { mkdir() }
        val src = File(source, "file.txt").apply { writeText("old") }
        val dest = File(root, "dest").apply { mkdir() }
        var created = false
        val result = runCatching {
            engine.move(listOf(source), dest, ConflictPolicy.OVERWRITE, progress = { update ->
                if (!created && update.bytesDone > 0) {
                    created = true
                    File(source, "new.txt").writeText("new")
                }
            })
        }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("transfer_source_changed")
        assertThat(created).isTrue()
        assertThat(src.readText()).isEqualTo("old")
        assertThat(File(source, "new.txt").readText()).isEqualTo("new")
    }

}
