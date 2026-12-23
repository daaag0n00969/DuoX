package io.duox.filemanager.engine.vfs

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

/**
 * Writes a local file through a sibling temporary file and only replaces the
 * destination after the new bytes are fully flushed. A failed or cancelled
 * write leaves the original destination untouched.
 */
object SafeLocalReplace {
    fun write(
        destination: File,
        expectedSize: Long = -1L,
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
            replace(temp, destination, backup)
        } catch (error: Exception) {
            temp.delete()
            if (backup.exists() && !destination.exists()) {
                backup.renameTo(destination)
            }
            backup.delete()
            throw error
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun copy(
        source: File,
        destination: File,
        cancelled: () -> Boolean = { false },
        progress: ByteProgress = ByteProgress { _, _ -> },
    ) {
        source.inputStream().use { input ->
            writeFrom(input, destination, source.length(), cancelled, progress)
        }
        destination.setLastModified(source.lastModified())
    }

    fun writeFrom(
        input: InputStream,
        destination: File,
        expectedSize: Long = -1L,
        cancelled: () -> Boolean = { false },
        progress: ByteProgress = ByteProgress { _, _ -> },
    ) {
        write(destination, expectedSize) { output ->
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
        }
    }

    private fun replace(temp: File, destination: File, backup: File) {
        if (destination.exists()) {
            if (!destination.renameTo(backup)) error("Could not back up destination")
            if (!temp.renameTo(destination)) {
                backup.renameTo(destination)
                temp.delete()
                error("Could not replace destination")
            }
            backup.delete()
        } else if (!temp.renameTo(destination)) {
            error("Could not place destination")
        }
    }

    fun leftoverTemps(directory: File): List<File> {
        return directory.listFiles()?.filter { file ->
            file.name.startsWith(".duox-tmp-") || file.name.startsWith(".duox-bak-")
        }.orEmpty()
    }
}
