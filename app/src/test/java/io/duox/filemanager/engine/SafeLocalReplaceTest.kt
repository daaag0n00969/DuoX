package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.engine.vfs.SafeLocalReplace
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SafeLocalReplaceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedPlacementAndFailedRollbackRetainOriginalBackup() {
        val destination = tmp.newFile("dest.txt").apply { writeText("old") }
        val staging = tmp.newFile("stage.txt").apply { writeText("new") }
        val backup = File(tmp.root, ".duox-bak-test")
        val result = runCatching {
            SafeLocalReplace.replaceStaged(staging, destination, backup, true) { from, to ->
                if (from == destination) from.renameTo(to) else false
            }
        }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("local_backup_retained")
        assertThat(backup.readText()).isEqualTo("old")
        assertThat(destination.exists()).isFalse()
    }

    @Test fun failedPlacementRestoresOriginalWhenRollbackSucceeds() {
        val destination = tmp.newFile("dest.txt").apply { writeText("old") }
        val staging = tmp.newFile("stage.txt").apply { writeText("new") }
        val backup = File(tmp.root, ".duox-bak-test")
        val result = runCatching {
            SafeLocalReplace.replaceStaged(staging, destination, backup, true) { from, to ->
                if (from == staging) false else from.renameTo(to)
            }
        }
        assertThat(result.isFailure).isTrue()
        assertThat(destination.readText()).isEqualTo("old")
        assertThat(backup.exists()).isFalse()
    }

    @Test fun noOverwriteDoesNotClobberAFileCreatedAfterConflictCheck() {
        val destination = tmp.newFile("dest.txt").apply { writeText("other") }
        val staging = tmp.newFile("stage.txt").apply { writeText("new") }
        val result = runCatching { SafeLocalReplace.copy(staging, destination, overwrite = false) }
        assertThat(result.isFailure).isTrue()
        assertThat(destination.readText()).isEqualTo("other")
        assertThat(SafeLocalReplace.leftoverTemps(tmp.root)).isEmpty()
    }
}
