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

class LocalFileSystemProvider(
    private val engine: LocalFileEngine = LocalFileEngine(),
) : FileSystemProvider {
    override val id: String = "local"

    override suspend fun list(path: VfsPath): List<FileItem> {
        val directory = fileOf(path)
        val children = directory.listFiles() ?: return emptyList()
        return children.map { engine.toItem(it) }
    }

    override suspend fun stat(path: VfsPath): FileItem? {
        val file = fileOf(path)
        return if (file.exists()) engine.toItem(file) else null
    }

    override suspend fun openRead(path: VfsPath): InputStream = FileInputStream(fileOf(path))

    override suspend fun openWrite(path: VfsPath, sizeHint: Long): OutputStream {
        val file = fileOf(path)
        file.parentFile?.mkdirs()
        return FileOutputStream(file)
    }

    override suspend fun mkdir(path: VfsPath) {
        val folder = fileOf(path)
        if (folder.exists()) return
        if (!folder.mkdirs()) error("Could not create folder")
    }

    override suspend fun delete(path: VfsPath) {
        val file = fileOf(path)
        if (file.isDirectory) file.deleteRecursively() else file.delete()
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
