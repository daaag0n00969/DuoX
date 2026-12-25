package io.duox.filemanager.engine.yandex

import io.duox.filemanager.domain.model.CloudQuota
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.MimeTypes
import io.duox.filemanager.engine.Names
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.ContentFingerprint
import io.duox.filemanager.engine.vfs.FileSystemProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.util.UUID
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
        val temp = File(cacheDir, "read-${UUID.randomUUID()}")
        try {
            downloadTo(path, temp, { false }, ByteProgress { _, _ -> })
            // File-backed stream, not a full in-memory copy of a potentially large file.
            return object : FilterInputStream(temp.inputStream()) {
                override fun close() {
                    try { super.close() } finally { temp.delete() }
                }
            }
        } catch (failure: Exception) {
            temp.delete()
            throw failure
        }
    }

    override suspend fun openWrite(path: VfsPath, sizeHint: Long): OutputStream {
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                val temp = File(cacheDir, "write-${UUID.randomUUID()}")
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

    override suspend fun copyWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, cancelled: () -> Boolean): Boolean =
        transferWithin(from, to, overwrite, removeSource = false, cancelled = cancelled)

    override suspend fun moveWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, cancelled: () -> Boolean): Boolean =
        transferWithin(from, to, overwrite, removeSource = true, cancelled = cancelled)

    private fun transferWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, removeSource: Boolean, cancelled: () -> Boolean): Boolean {
        val source = from as? VfsPath.Cloud ?: return false
        val dest = to as? VfsPath.Cloud ?: return false
        if (source.accountId != dest.accountId) return false
        val sourcePath = cloudOf(source).normalizedPath.trimEnd('/')
        val destPath = cloudOf(dest).normalizedPath.trimEnd('/')
        check(sourcePath != destPath && !destPath.startsWith("$sourcePath/") && !sourcePath.startsWith("$destPath/")) { "transfer_overlap" }
        if (cancelled()) throw InterruptedException("cancelled")
        if (overwrite) {
            api.replaceWithin(sourcePath, destPath, removeSource, cancelled)
        } else if (removeSource) {
            api.move(sourcePath, destPath, overwrite = false)
        } else {
            api.copy(sourcePath, destPath, overwrite = false)
        }
        return true
    }

    override suspend fun downloadTo(
        path: VfsPath,
        destination: File,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        downloadVerifiedTo(path, destination, fingerprint(path, cancelled), true, cancelled, progress)
    }

    override suspend fun downloadVerifiedTo(
        path: VfsPath,
        destination: File,
        expected: ContentFingerprint,
        overwrite: Boolean,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        // The API streams into a single sibling stage and verifies that actual stage
        // before any rename. No extra cache copy or intermediate local replacement.
        api.download(cloudOf(path).normalizedPath, destination, expected, overwrite, cancelled, progress)
    }

    override suspend fun uploadFrom(
        source: File,
        path: VfsPath,
        cancelled: () -> Boolean,
        progress: ByteProgress,
        overwrite: Boolean,
    ) {
        api.upload(cloudOf(path).normalizedPath, source, overwrite, cancelled, progress)
    }

    override suspend fun fingerprint(path: VfsPath, cancelled: () -> Boolean): ContentFingerprint {
        if (cancelled()) throw InterruptedException("cancelled")
        return api.fingerprint(cloudOf(path).normalizedPath) ?: error("cloud_download_unverified")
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
        (path as? VfsPath.Cloud)?.also { check(it.accountId == accountId) { "cloud_not_connected" } } ?: error("cloud_only")
}
