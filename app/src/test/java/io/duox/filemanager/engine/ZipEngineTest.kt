package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.SortSpec
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipEngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val engine = LocalFileEngine()

    @Test
    fun compressAndExtractRoundTrip() = runTest {
        val src = tmp.newFolder("src")
        File(src, "docs").mkdirs()
        File(src, "docs/readme.txt").writeText("hello zip")
        File(src, "root.txt").writeText("root")
        val zip = File(tmp.root, "out.zip")

        engine.compressZip(listOf(File(src, "docs"), File(src, "root.txt")), zip)
        assertThat(zip.exists()).isTrue()

        val dest = tmp.newFolder("dest")
        engine.extractZip(zip, dest, policy = ConflictPolicy.OVERWRITE)
        assertThat(File(dest, "docs/readme.txt").readText()).isEqualTo("hello zip")
        assertThat(File(dest, "root.txt").readText()).isEqualTo("root")
    }

    @Test
    fun browseZipEntriesAsVirtualDirectory() = runTest {
        val zip = File(tmp.root, "browse.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("folder/"))
            out.closeEntry()
            out.putNextEntry(ZipEntry("folder/inner.txt"))
            out.write("x".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("top.txt"))
            out.write("y".toByteArray())
            out.closeEntry()
        }

        val top = engine.list(BrowseLocation.Zip(zip.absolutePath, ""), true, SortSpec(), "")
        assertThat(top.map { it.name }).containsAtLeast("folder", "top.txt")
        assertThat(top.first { it.name == "folder" }.isDirectory).isTrue()

        val inner = engine.list(BrowseLocation.Zip(zip.absolutePath, "folder"), true, SortSpec(), "")
        assertThat(inner.map { it.name }).containsExactly("inner.txt")
    }

    @Test
    fun extractRejectsZipSlip() = runTest {
        val zip = File(tmp.root, "slip.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("../escape.txt"))
            out.write("nope".toByteArray())
            out.closeEntry()
        }
        val dest = tmp.newFolder("safe")
        val result = runCatching { engine.extractZip(zip, dest) }
        assertThat(result.isFailure).isTrue()
        assertThat(File(tmp.root, "escape.txt").exists()).isFalse()
    }

    @Test
    fun extractionAsksAgainAfterSingleOverwrite() = runTest {
        val zip = File(tmp.root, "notes.zip")
        val dest = tmp.newFolder("dest")
        val names = listOf("first.txt", "second.txt")
        ZipOutputStream(zip.outputStream()).use { out ->
            names.forEach { name ->
                out.putNextEntry(ZipEntry(name))
                out.write("new".toByteArray())
                out.closeEntry()
                File(dest, name).writeText("old")
            }
        }
        val prompts = mutableListOf<String>()
        val handler = ConflictHandler { conflict ->
            prompts += File(conflict.destinationPath).name
            if (prompts.size == 1) ConflictPolicy.OVERWRITE else ConflictPolicy.SKIP
        }

        engine.extractZip(zip, dest, policy = ConflictPolicy.ASK, conflictHandler = handler)

        assertThat(prompts).containsExactlyElementsIn(names).inOrder()
        assertThat(File(dest, names[0]).readText()).isEqualTo("new")
        assertThat(File(dest, names[1]).readText()).isEqualTo("old")
    }
}
