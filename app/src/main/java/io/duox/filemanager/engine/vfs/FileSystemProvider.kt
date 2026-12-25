package io.duox.filemanager.engine.vfs

import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.VfsPath
import java.io.InputStream
import java.io.OutputStream

fun interface ByteProgress {
    fun onBytes(done: Long, total: Long)
}

/**
 * Backend-neutral file operations. Implementations stay free of Compose so
 * listing, streaming, and transfers can be unit-tested on the JVM.
 */
interface FileSystemProvider {
    val id: String

    suspend fun list(path: VfsPath): List<FileItem>

    suspend fun stat(path: VfsPath): FileItem?

    suspend fun openRead(path: VfsPath): InputStream

    suspend fun openWrite(path: VfsPath, sizeHint: Long = -1L): OutputStream

    suspend fun mkdir(path: VfsPath)

    suspend fun delete(path: VfsPath)

    /** The caller has verified the copy. Never remove an entire subtree as cleanup. */
    suspend fun deleteTransferredFile(path: VfsPath) {
        check(stat(path)?.isDirectory == false) { "transfer_source_changed" }
        delete(path)
    }

    suspend fun deleteEmptyDirectory(path: VfsPath) {
        check(stat(path)?.isDirectory == true && list(path).isEmpty()) { "transfer_source_changed" }
        delete(path)
    }

    suspend fun fingerprint(path: VfsPath, cancelled: () -> Boolean): ContentFingerprint =
        openRead(path).use { ContentFingerprint.read(it, cancelled) }

    suspend fun rename(path: VfsPath, newName: String): VfsPath

    /** A provider may return true only after a completed native operation. Replace must
     * retain a recoverable old version and verify the replacement before deleting a source. */
    suspend fun copyWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, cancelled: () -> Boolean = { false }): Boolean = false

    suspend fun moveWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, cancelled: () -> Boolean = { false }): Boolean = false

    suspend fun downloadTo(
        path: VfsPath,
        destination: java.io.File,
        cancelled: () -> Boolean = { false },
        progress: ByteProgress = ByteProgress { _, _ -> },
    ) {
        destination.parentFile?.mkdirs()
        openRead(path).use { input ->
            destination.outputStream().use { output ->
                copyStreaming(input, output, cancelled, progress, sizeHint = stat(path)?.size ?: -1L)
            }
        }
    }

    suspend fun uploadFrom(
        source: java.io.File,
        path: VfsPath,
        cancelled: () -> Boolean = { false },
        progress: ByteProgress = ByteProgress { _, _ -> },
        overwrite: Boolean = false,
    ) {
        check(overwrite || stat(path) == null) { "transfer_target_changed" }
        source.inputStream().use { input ->
            openWrite(path, source.length()).use { output ->
                copyStreaming(input, output, cancelled, progress, source.length())
            }
        }
    }
}

internal fun copyStreaming(
    input: InputStream,
    output: OutputStream,
    cancelled: () -> Boolean,
    progress: ByteProgress,
    sizeHint: Long,
) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var done = 0L
    while (true) {
        if (cancelled()) throw InterruptedException("cancelled")
        val read = input.read(buffer)
        if (read <= 0) break
        output.write(buffer, 0, read)
        done += read
        progress.onBytes(done, sizeHint)
    }
    output.flush()
}
