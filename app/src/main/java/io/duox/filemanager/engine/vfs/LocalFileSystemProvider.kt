package io.duox.filemanager.engine.vfs

import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.LocalFileEngine
import io.duox.filemanager.engine.Names
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

class LocalFileSystemProvider(
    private val engine: LocalFileEngine = LocalFileEngine(),
) : FileSystemProvider {
    override val id: String = "local"

    override suspend fun list(path: VfsPath): List<FileItem> {
        val directory = fileOf(path)
        val children = directory.listFiles() ?: error("transfer_source_changed")
        return children.map { engine.toItem(it) }
    }

    override suspend fun stat(path: VfsPath): FileItem? {
        val file = fileOf(path)
        if (!Files.exists(file.toPath(), NOFOLLOW_LINKS)) return null
        check(!Files.isSymbolicLink(file.toPath())) { "transfer_symlink" }
        return engine.toItem(file)
    }

    override suspend fun openRead(path: VfsPath): InputStream = FileInputStream(fileOf(path))

    override suspend fun openWrite(path: VfsPath, sizeHint: Long): OutputStream {
        val destination = fileOf(path)
        destination.parentFile?.mkdirs()
        val temp = File(destination.parentFile, ".duox-tmp-${UUID.randomUUID()}-${destination.name}")
        return object : FileOutputStream(temp) {
            override fun close() {
                flush()
                fd.sync()
                super.close()
                try {
                    SafeLocalReplace.write(destination, temp.length()) { output ->
                        temp.inputStream().use { input -> input.copyTo(output) }
                    }
                } finally {
                    temp.delete()
                }
            }
        }
    }

    override suspend fun downloadTo(
        path: VfsPath,
        destination: File,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        SafeLocalReplace.copy(fileOf(path), destination, cancelled, progress)
    }

    override suspend fun mkdir(path: VfsPath) {
        val folder = fileOf(path)
        if (Files.exists(folder.toPath(), NOFOLLOW_LINKS)) {
            check(Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) { "transfer_type_conflict" }
            return
        }
        if (!folder.mkdirs()) error("Could not create folder")
    }

    override suspend fun delete(path: VfsPath) {
        val file = fileOf(path)
        if (file.isDirectory) file.deleteRecursively() else file.delete()
    }

    override suspend fun fingerprint(path: VfsPath, cancelled: () -> Boolean): ContentFingerprint {
        val file = fileOf(path)
        check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) { "transfer_source_changed" }
        return ContentFingerprint.read(file, cancelled)
    }

    override suspend fun deleteTransferredFile(path: VfsPath) {
        val file = fileOf(path).toPath()
        check(Files.isRegularFile(file, NOFOLLOW_LINKS)) { "transfer_source_changed" }
        Files.delete(file)
    }

    override suspend fun deleteEmptyDirectory(path: VfsPath) {
        val file = fileOf(path).toPath()
        check(Files.isDirectory(file, NOFOLLOW_LINKS)) { "transfer_source_changed" }
        Files.delete(file) // Fails rather than recursively removing newly added files.
    }

    override suspend fun uploadFrom(source: File, path: VfsPath, cancelled: () -> Boolean, progress: ByteProgress, overwrite: Boolean) {
        SafeLocalReplace.copy(source, fileOf(path), cancelled, progress, overwrite)
    }

    override suspend fun rename(path: VfsPath, newName: String): VfsPath {
        require(Names.isValid(newName)) { "Invalid name" }
        val renamed = engine.rename(fileOf(path), newName)
        return VfsPath.Local(renamed.absolutePath)
    }

    fun fileOf(path: VfsPath): File {
        val local = path as? VfsPath.Local ?: error("local_only")
        return File(local.path)
    }
}
