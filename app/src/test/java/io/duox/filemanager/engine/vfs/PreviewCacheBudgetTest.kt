package io.duox.filemanager.engine.vfs

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class PreviewCacheBudgetTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun preview(root: File) = File(File(root, UUID.randomUUID().toString()), "sample.txt")

    @Test fun expiredPreviewRemovedButCurrentSessionAndUnrelatedFilesRemain() {
        val cloud = tmp.newFolder("cloud")
        val archive = tmp.newFolder("archive")
        val stale = preview(cloud).apply { parentFile!!.mkdirs(); writeText("old") }
        val reserved = File(cloud, "normal-folder").apply { mkdir() }
        val outside = File(reserved, "important.txt").apply { writeText("keep") }
        val recovery = preview(archive).apply { parentFile!!.mkdirs(); writeText("recover") }
        File(recovery.parentFile, ".duox-bak-important").writeText("old-version")
        var time = System.currentTimeMillis()
        val budget = PreviewCacheBudget(listOf(cloud, archive), maxAgeMillis = 1000, now = { time })
        val live = preview(cloud)
        budget.prepare(live, 4L)
        live.parentFile!!.mkdirs(); live.writeText("live")
        assertThat(stale.parentFile!!.setLastModified(time - 5000)).isTrue()
        assertThat(recovery.parentFile!!.setLastModified(time - 5000)).isTrue()
        assertThat(live.parentFile!!.setLastModified(time - 5000)).isTrue()
        time += 2000
        budget.prepare(preview(archive), 1L)
        assertThat(stale.exists()).isFalse()
        assertThat(live.readText()).isEqualTo("live")
        assertThat(outside.readText()).isEqualTo("keep")
        assertThat(File(recovery.parentFile, ".duox-bak-important").readText()).isEqualTo("old-version")
    }

    @Test fun budgetRefusesOversizeNewPreviewWithoutDeletingRecentPreview() {
        val cloud = tmp.newFolder("cloud")
        val archive = tmp.newFolder("archive")
        val recent = preview(cloud).apply { parentFile!!.mkdirs(); writeText("12345") }
        val target = preview(archive)
        val budget = PreviewCacheBudget(listOf(cloud, archive), maxBytes = 8, maxFolders = 2)
        assertThat(runCatching { budget.prepare(target, 4) }.exceptionOrNull()?.message).isEqualTo("preview_cache_full")
        assertThat(recent.readText()).isEqualTo("12345")
        assertThat(target.parentFile!!.exists()).isFalse()
        assertThat(budget.prepare(target, 3)).isEqualTo(3L)
        target.parentFile!!.mkdirs(); target.writeText("abc")
        assertThat(runCatching { budget.prepare(preview(archive), 0) }.exceptionOrNull()?.message).isEqualTo("preview_cache_full")
    }

    @Test fun emptyFailedPreviewDoesNotConsumeFolderBudget() {
        val cloud = tmp.newFolder("cloud")
        val archive = tmp.newFolder("archive")
        val budget = PreviewCacheBudget(listOf(cloud, archive), maxBytes = 8, maxFolders = 1)
        val failed = preview(cloud)
        budget.prepare(failed, 2)
        failed.parentFile!!.mkdirs()
        budget.releaseEmpty(failed)
        assertThat(failed.parentFile!!.exists()).isFalse()
        assertThat(budget.prepare(preview(archive), 2)).isEqualTo(8L)
    }
}
