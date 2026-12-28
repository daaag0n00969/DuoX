package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.SortSpec
import io.duox.filemanager.engine.ZipProbe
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

        val parent = io.duox.filemanager.domain.pane.PaneReducer.parentOf(
            BrowseLocation.Zip(zip.absolutePath, "folder").displayPath,
        )
        assertThat(parent).isEqualTo(BrowseLocation.Zip(zip.absolutePath, "").displayPath)
    }

    @Test
    fun nestedZipIsMarkedAsArchiveAndCanBeMaterialized() = runTest {
        val innerZip = File(tmp.root, "inner.zip")
        ZipOutputStream(innerZip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("inside.txt"))
            out.write("nested".toByteArray())
            out.closeEntry()
        }
        val outer = File(tmp.root, "outer.zip")
        ZipOutputStream(outer.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("RaskladkaU-Portable-0.1.0.zip"))
            innerZip.inputStream().use { it.copyTo(out) }
            out.closeEntry()
            out.putNextEntry(ZipEntry("installer/readme.txt"))
            out.write("ok".toByteArray())
            out.closeEntry()
        }

        val root = engine.list(BrowseLocation.Zip(outer.absolutePath, ""), true, SortSpec(), "")
        val nested = root.first { it.name == "RaskladkaU-Portable-0.1.0.zip" }
        assertThat(nested.isArchive).isTrue()
        assertThat(nested.isVirtual).isTrue()
        assertThat(root.first { it.name == "installer" }.isDirectory).isTrue()

        val cache = File(tmp.root, "nested-cache.zip")
        engine.materializeZipEntry(outer, "RaskladkaU-Portable-0.1.0.zip", cache)
        assertThat(engine.probeZip(cache)).isEqualTo(ZipProbe.OK)
        val nestedListing = engine.list(BrowseLocation.Zip(cache.absolutePath, ""), true, SortSpec(), "")
        assertThat(nestedListing.map { it.name }).containsExactly("inside.txt")
    }

    @Test
    fun extractSelectedEntryFromSubfolderUsesRelativeName() = runTest {
        val zip = File(tmp.root, "pack.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("publish/app.txt"))
            out.write("payload".toByteArray())
            out.closeEntry()
        }
        val dest = tmp.newFolder("out")
        engine.extractZip(
            zipFile = zip,
            destinationDir = dest,
            entries = listOf("publish/app.txt"),
            stripPrefix = "publish",
            policy = ConflictPolicy.OVERWRITE,
        )
        assertThat(File(dest, "app.txt").readText()).isEqualTo("payload")
        assertThat(File(dest, "publish/app.txt").exists()).isFalse()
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
    @Test
    fun cancelledCompressionLeavesNoPartialArchiveAndExistingArchiveIsNeverClobbered() = runTest {
        val source = tmp.newFile("source.txt").apply { writeText("payload") }
        val existing = tmp.newFile("existing.zip").apply { writeText("old archive") }
        val collision = runCatching { engine.compressZip(listOf(source), existing) }
        assertThat(collision.exceptionOrNull()?.message).isEqualTo("transfer_target_changed")
        assertThat(existing.readText()).isEqualTo("old archive")
        val target = File(tmp.root, "cancelled.zip")
        var cancelled = false
        val result = runCatching { engine.compressZip(listOf(source), target, cancelled = { cancelled }, progress = { cancelled = true }) }
        assertThat(result.isFailure).isTrue()
        assertThat(target.exists()).isFalse()
        assertThat(source.readText()).isEqualTo("payload")
    }

    @Test
    fun compressionRejectsAnArchiveInsideItsOwnSourceAndPreservesEmptyFolders() = runTest {
        val source = tmp.newFolder("source")
        File(source, "empty").mkdir()
        val bad = File(source, "out.zip")
        assertThat(runCatching { engine.compressZip(listOf(source), bad) }.exceptionOrNull()?.message).isEqualTo("transfer_overlap")
        assertThat(bad.exists()).isFalse()
        val zip = File(tmp.root, "good.zip")
        engine.compressZip(listOf(source), zip)
        val dest = tmp.newFolder("out")
        engine.extractZip(zip, dest)
        assertThat(File(dest, "source/empty").isDirectory).isTrue()
    }

    @Test
    fun crcMismatchCannotOverwriteAFileOrCachedEntry() = runTest {
        val zip = File(tmp.root, "bad.zip")
        val payload = "unique-file-payload".toByteArray()
        val checksum = java.util.zip.CRC32().apply { update(payload) }
        ZipOutputStream(zip.outputStream()).use { out ->
            val entry = ZipEntry("note.txt").apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                compressedSize = size
                this.crc = checksum.value
            }
            out.putNextEntry(entry); out.write(payload); out.closeEntry()
        }
        val bytes = zip.readBytes()
        val offset = (0..bytes.size - payload.size).first { i -> payload.indices.all { j -> bytes[i+j] == payload[j] } }
        bytes[offset + 4] = (bytes[offset + 4].toInt() xor 1).toByte()
        zip.writeBytes(bytes)
        val dest = tmp.newFolder("out")
        val existing = File(dest, "note.txt").apply { writeText("keep") }
        assertThat(runCatching { engine.extractZip(zip, dest, policy = ConflictPolicy.OVERWRITE) }.isFailure).isTrue()
        assertThat(existing.readText()).isEqualTo("keep")
        assertThat(runCatching { engine.materializeZipEntry(zip, "note.txt", existing) }.isFailure).isTrue()
        assertThat(existing.readText()).isEqualTo("keep")
    }

}
