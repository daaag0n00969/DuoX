package io.duox.filemanager.engine.yandex

import io.duox.filemanager.domain.model.CloudQuota
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.MimeTypes
import io.duox.filemanager.engine.Names
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.FileSystemProvider
import io.duox.filemanager.engine.vfs.SafeLocalReplace
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class YandexDiskProvider(
    private val api: YandexDiskApi,
    private val accountId: String = VfsPath.DEFAULT_CLOUD_ACCOUNT,
    private val cacheDir: File,
) : FileSystemProvider {
    override val id: String = "yandex:$accountId"

    fun quota(): CloudQuota = api.quota()

    override suspend fun list(path: VfsPath): List<FileItem> {
        val cloud = cloudOf(path)
        return api.listAll(cloud.normalizedPath).map { toItem(it) }
    }

    override suspend fun stat(path: VfsPath): FileItem? {
        val cloud = cloudOf(path)
        return api.stat(cloud.normalizedPath)?.let { toItem(it) }
    }

    override suspend fun openRead(path: VfsPath): InputStream {
        val temp = File(cacheDir, "read-${path.displayPath.hashCode().toUInt()}")
        api.download(cloudOf(path).normalizedPath, temp, cancelled = { false }, progress = ByteProgress { _, _ -> })
        val bytes = temp.readBytes()
        temp.delete()
        return ByteArrayInputStream(bytes)
    }

    override suspend fun openWrite(path: VfsPath, sizeHint: Long): OutputStream {
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                val temp = File(cacheDir, "write-${path.displayPath.hashCode().toUInt()}")
                temp.writeBytes(toByteArray())
                try {
                    api.upload(
                        path = cloudOf(path).normalizedPath,
                        source = temp,
                        overwrite = true,
                        cancelled = { false },
                        progress = ByteProgress { _, _ -> },
                    )
                } finally {
                    temp.delete()
                }
            }
        }
    }

    override suspend fun mkdir(path: VfsPath) {
        api.mkdir(cloudOf(path).normalizedPath)
    }

    override suspend fun delete(path: VfsPath) {
        api.delete(cloudOf(path).normalizedPath, permanently = false)
    }

    override suspend fun rename(path: VfsPath, newName: String): VfsPath {
        require(Names.isValid(newName)) { "invalid_name" }
        val cloud = cloudOf(path)
        val parent = cloud.parent() as? VfsPath.Cloud ?: error("invalid_name")
        val dest = parent.child(newName.trim()) as VfsPath.Cloud
        api.move(cloud.normalizedPath, dest.normalizedPath, overwrite = false)
        return dest
    }

    override suspend fun copyWithin(from: VfsPath, to: VfsPath, overwrite: Boolean): Boolean {
        val source = from as? VfsPath.Cloud ?: return false
        val dest = to as? VfsPath.Cloud ?: return false
        if (source.accountId != dest.accountId) return false
        api.copy(source.normalizedPath, dest.normalizedPath, overwrite)
        return true
    }

    override suspend fun moveWithin(from: VfsPath, to: VfsPath, overwrite: Boolean): Boolean {
        val source = from as? VfsPath.Cloud ?: return false
        val dest = to as? VfsPath.Cloud ?: return false
        if (source.accountId != dest.accountId) return false
        api.move(source.normalizedPath, dest.normalizedPath, overwrite)
        return true
    }

    override suspend fun downloadTo(
        path: VfsPath,
        destination: File,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        val expected = stat(path)?.size ?: -1L
        val staging = File(destination.parentFile, ".duox-tmp-${java.util.UUID.randomUUID()}-${destination.name}")
        try {
            api.download(cloudOf(path).normalizedPath, staging, cancelled, progress)
            SafeLocalReplace.write(destination, if (expected >= 0L) expected else staging.length()) { output ->
                staging.inputStream().use { input -> input.copyTo(output) }
            }
        } finally {
            staging.delete()
        }
    }

    override suspend fun uploadFrom(
        source: File,
        path: VfsPath,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        api.upload(cloudOf(path).normalizedPath, source, overwrite = true, cancelled, progress)
    }

    private fun toItem(dto: ResourceDto): FileItem {
        val directory = dto.type == "dir"
        val cloudPath = YandexPaths.fromDiskPath(dto.path.ifBlank { dto.name })
        val name = dto.name.ifBlank { cloudPath.substringAfterLast('/') }
        return FileItem(
            path = VfsPath.Cloud(accountId, cloudPath).displayPath,
            name = name,
            isDirectory = directory,
            size = if (directory) 0L else dto.size,
            lastModified = YandexPaths.parseModified(dto.modified),
            isHidden = name.startsWith("."),
            extension = if (directory) "" else MimeTypes.extensionOf(name),
            canRead = true,
            canWrite = true,
            isArchive = !directory && MimeTypes.isZip(name),
            mimeType = dto.mimeType ?: MimeTypes.of(name, directory),
        )
    }

    private fun cloudOf(path: VfsPath): VfsPath.Cloud =
        path as? VfsPath.Cloud ?: error("cloud_only")
}
