package io.duox.filemanager.engine

import io.duox.filemanager.domain.model.BatchRenameSpec
import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.ConflictInfo
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.FileProperties
import io.duox.filemanager.domain.model.OperationKind
import io.duox.filemanager.domain.model.OperationProgress
import io.duox.filemanager.domain.model.SortSpec
import java.io.File

fun interface ConflictHandler {
    suspend fun resolve(conflict: ConflictInfo): ConflictPolicy
}

fun interface ProgressListener {
    fun onProgress(progress: OperationProgress)
}

/**
 * Local filesystem + ZIP engine. Implementations stay Android-free so unit tests
 * can run on the JVM with temporary directories.
 */
interface FileEngine {
    fun list(
        location: BrowseLocation,
        showHidden: Boolean,
        sort: SortSpec,
        filter: String,
    ): List<FileItem>

    fun toItem(file: File): FileItem

    suspend fun copy(
        sources: List<File>,
        destinationDir: File,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler? = null,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    )

    suspend fun move(
        sources: List<File>,
        destinationDir: File,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler? = null,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    )

    suspend fun delete(
        targets: List<File>,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    )

    fun rename(target: File, newName: String): File

    fun batchRename(targets: List<File>, spec: BatchRenameSpec): List<File>

    fun createFolder(parent: File, name: String): File

    fun createFile(parent: File, name: String): File

    suspend fun compressZip(
        sources: List<File>,
        zipFile: File,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    )

    suspend fun extractZip(
        zipFile: File,
        destinationDir: File,
        entries: List<String>? = null,
        stripPrefix: String = "",
        policy: ConflictPolicy = ConflictPolicy.KEEP_BOTH,
        conflictHandler: ConflictHandler? = null,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    )

    suspend fun search(
        root: File,
        query: String,
        showHidden: Boolean,
        cancelled: () -> Boolean = { false },
        onMatch: (FileItem) -> Unit,
    )

    fun properties(file: File): FileProperties

    fun folderSize(file: File, cancelled: () -> Boolean = { false }): Long

    fun sha256(file: File, cancelled: () -> Boolean = { false }): String

    fun readText(file: File, maxBytes: Long = 1_500_000L): String

    fun writeText(file: File, content: String)

    fun probeZip(file: File): ZipProbe

    suspend fun materializeZipEntry(
        zipFile: File,
        innerPath: String,
        destination: File,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    )
}

enum class ZipProbe { OK, ENCRYPTED, INVALID }
