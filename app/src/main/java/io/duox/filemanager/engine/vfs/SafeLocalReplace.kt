package io.duox.filemanager.engine.vfs

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * Writes a local file through a sibling temporary file and only replaces the
 * destination after the new bytes are fully flushed. A failed or cancelled
 * write leaves the original destination untouched.
 */
object SafeLocalReplace {
    fun write(
        destination: File,
        expectedSize: Long = -1L,
        overwrite: Boolean = true,
        expectedFingerprint: ContentFingerprint? = null,
        cancelled: () -> Boolean = { false },
        writer: (FileOutputStream) -> Unit,
    ) {
        val directory = destination.parentFile ?: error("Destination has no parent")
        directory.mkdirs()
        val token = UUID.randomUUID().toString()
        val temp = File(directory, ".duox-tmp-$token-${destination.name}")
        val backup = File(directory, ".duox-bak-$token-${destination.name}")
        try {
            FileOutputStream(temp).use { output ->
                writer(output)
                output.flush()
                output.fd.sync()
            }
            if (expectedSize >= 0L && temp.length() != expectedSize) {
                error("size_mismatch")
            }
            if (expectedFingerprint != null) check(expectedFingerprint.matches(ContentFingerprint.read(temp, cancelled))) { "transfer_source_changed" }
            if (cancelled()) throw InterruptedException("cancelled")
            replaceStaged(temp, destination, backup, overwrite)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun copy(
        source: File,
        destination: File,
        cancelled: () -> Boolean = { false },
        progress: ByteProgress = ByteProgress { _, _ -> },
        overwrite: Boolean = true,
        expectedFingerprint: ContentFingerprint = ContentFingerprint.read(source, cancelled),
    ) {
        source.inputStream().use { input ->
            writeFrom(input, destination, expectedFingerprint.size, cancelled, progress, overwrite, expectedFingerprint)
        }
        destination.setLastModified(source.lastModified())
    }

    fun writeFrom(
        input: InputStream,
        destination: File,
        expectedSize: Long = -1L,
        cancelled: () -> Boolean = { false },
        progress: ByteProgress = ByteProgress { _, _ -> },
        overwrite: Boolean = true,
        expectedFingerprint: ContentFingerprint? = null,
    ) {
        write(destination, expectedSize, overwrite, expectedFingerprint, cancelled) { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var done = 0L
            while (true) {
                if (cancelled()) throw InterruptedException("cancelled")
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                done += read
                progress.onBytes(done, expectedSize)
            }
            if (cancelled()) throw InterruptedException("cancelled")
        }
    }

    /** A failed rollback must never destroy the only recoverable old file. */
    internal fun replaceStaged(
        temp: File,
        destination: File,
        backup: File,
        overwrite: Boolean,
        rename: (File, File) -> Boolean = { from, to ->
            try { Files.move(from.toPath(), to.toPath()); true } catch (_: java.io.IOException) { false }
        },
    ) {
        if (!overwrite) {
            // No REPLACE_EXISTING: a file created after conflict resolution must survive.
            Files.move(temp.toPath(), destination.toPath())
            return
        }
        if (Files.exists(destination.toPath(), NOFOLLOW_LINKS)) {
            check(Files.isRegularFile(destination.toPath(), NOFOLLOW_LINKS)) { "transfer_type_conflict" }
            if (!rename(destination, backup)) error("Could not back up destination")
            try {
                // Don't clobber a new file appearing after the backup rename.
                if (Files.exists(destination.toPath(), NOFOLLOW_LINKS) || !rename(temp, destination)) {
                    error("Could not replace destination")
                }
            } catch (failure: Exception) {
                if (!Files.exists(destination.toPath(), NOFOLLOW_LINKS) && rename(backup, destination)) throw failure
                // Neither failed placement nor failed rollback authorizes deleting backup.
                throw java.io.IOException("local_backup_retained", failure)
            }
            backup.delete()
        } else {
            Files.move(temp.toPath(), destination.toPath())
        }
    }

    fun leftoverTemps(directory: File): List<File> {
        return directory.listFiles()?.filter { file ->
            file.name.startsWith(".duox-tmp-") || file.name.startsWith(".duox-bak-")
        }.orEmpty()
    }
}
