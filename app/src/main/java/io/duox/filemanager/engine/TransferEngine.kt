package io.duox.filemanager.engine

import io.duox.filemanager.domain.model.ConflictInfo
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.OperationKind
import io.duox.filemanager.domain.model.OperationProgress
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.FileSystemProvider
import io.duox.filemanager.engine.vfs.LocalFileSystemProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cross-pane copy/move across local storage and cloud providers.
 * Local ↔ local still goes through [LocalFileEngine] so existing overlap
 * and conflict behaviour stays unchanged.
 */
class TransferEngine(
    private val localEngine: LocalFileEngine,
    private val localProvider: LocalFileSystemProvider,
    private val cloudProvider: () -> FileSystemProvider?,
    private val cacheDir: File,
) {
    suspend fun copy(
        sources: List<VfsPath>,
        destinationDir: VfsPath,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler? = null,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    ) = transfer(sources, destinationDir, policy, conflictHandler, cancelled, progress, move = false)

    suspend fun move(
        sources: List<VfsPath>,
        destinationDir: VfsPath,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler? = null,
        cancelled: () -> Boolean = { false },
        progress: ProgressListener = ProgressListener {},
    ) = transfer(sources, destinationDir, policy, conflictHandler, cancelled, progress, move = true)

    private suspend fun transfer(
        sources: List<VfsPath>,
        destinationDir: VfsPath,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler?,
        cancelled: () -> Boolean,
        progress: ProgressListener,
        move: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (sources.all { it is VfsPath.Local } && destinationDir is VfsPath.Local) {
            val files = sources.map { File((it as VfsPath.Local).path) }
            val dest = File(destinationDir.path)
            if (move) {
                localEngine.move(files, dest, policy, conflictHandler, cancelled, progress)
            } else {
                localEngine.copy(files, dest, policy, conflictHandler, cancelled, progress)
            }
            return@withContext
        }

        val kind = if (move) OperationKind.MOVE else OperationKind.COPY
        sources.forEachIndexed { index, source ->
            checkCancelled(cancelled)
            progress.onProgress(OperationProgress(kind, source.name, index, sources.size))
            ensureNoOverlap(source, destinationDir.child(source.name))
            val destProvider = providerFor(destinationDir)
            val desired = destinationDir.child(source.name)
            val existing = destProvider.stat(desired)
            val target = resolveConflict(source, desired, existing != null, policy, conflictHandler, cancelled)
                ?: return@forEachIndexed
            transferOne(source, target, destProvider, move, cancelled, progress, kind, index, sources.size)
        }
        progress.onProgress(OperationProgress(kind, "", sources.size, sources.size))
    }

    private suspend fun transferOne(
        source: VfsPath,
        target: VfsPath,
        destProvider: FileSystemProvider,
        move: Boolean,
        cancelled: () -> Boolean,
        progress: ProgressListener,
        kind: OperationKind,
        index: Int,
        total: Int,
    ) {
        val sourceProvider = providerFor(source)
        if (source is VfsPath.Cloud && target is VfsPath.Cloud && source.accountId == target.accountId) {
            val overwrite = destProvider.stat(target) != null
            val done = if (move) {
                sourceProvider.moveWithin(source, target, overwrite)
            } else {
                sourceProvider.copyWithin(source, target, overwrite)
            }
            if (done) return
        }

        val sourceItem = sourceProvider.stat(source) ?: error("cloud_not_found")
        if (sourceItem.isDirectory) {
            destProvider.mkdir(target)
            sourceProvider.list(source).forEach { child ->
                checkCancelled(cancelled)
                val childSource = VfsPath.parse(child.path)
                transferOne(
                    source = childSource,
                    target = target.child(child.name),
                    destProvider = destProvider,
                    move = false,
                    cancelled = cancelled,
                    progress = progress,
                    kind = kind,
                    index = index,
                    total = total,
                )
            }
            if (move) sourceProvider.delete(source)
            return
        }

        val temp = File(cacheDir, "xfer-${source.displayPath.hashCode().toUInt()}-${source.name}")
        try {
            if (source is VfsPath.Local && target is VfsPath.Cloud) {
                destProvider.uploadFrom(File(source.path), target, cancelled) { done, bytesTotal ->
                    progress.onProgress(OperationProgress(kind, source.name, index, total, done, bytesTotal))
                }
            } else if (target is VfsPath.Local) {
                val destination = File(target.path)
                val staging = File(cacheDir, "local-${java.util.UUID.randomUUID()}-${source.name}")
                try {
                    sourceProvider.downloadTo(source, staging, cancelled) { done, bytesTotal ->
                        progress.onProgress(OperationProgress(kind, source.name, index, total, done, bytesTotal))
                    }
                    io.duox.filemanager.engine.vfs.SafeLocalReplace.copy(staging, destination, cancelled)
                } finally {
                    staging.delete()
                }
            } else {
                sourceProvider.downloadTo(source, temp, cancelled, ByteProgress { _, _ -> })
                destProvider.uploadFrom(temp, target, cancelled) { done, bytesTotal ->
                    progress.onProgress(OperationProgress(kind, source.name, index, total, done, bytesTotal))
                }
            }
            if (move) sourceProvider.delete(source)
        } finally {
            temp.delete()
        }
    }

    private suspend fun resolveConflict(
        source: VfsPath,
        desired: VfsPath,
        exists: Boolean,
        policy: ConflictPolicy,
        handler: ConflictHandler?,
        cancelled: () -> Boolean,
    ): VfsPath? {
        if (!exists) return desired
        val decided = if (policy == ConflictPolicy.ASK) {
            handler?.resolve(ConflictInfo(source.displayPath, desired.displayPath, desired.name))
                ?: ConflictPolicy.SKIP
        } else {
            policy
        }
        checkCancelled(cancelled)
        return when (decided) {
            ConflictPolicy.SKIP, ConflictPolicy.ASK -> null
            ConflictPolicy.OVERWRITE -> desired
            ConflictPolicy.KEEP_BOTH -> uniqueSibling(desired)
        }
    }

    private suspend fun uniqueSibling(desired: VfsPath): VfsPath {
        val parent = desired.parent() ?: return desired
        val provider = providerFor(parent)
        val names = provider.list(parent).map { it.name }.toSet()
        val desiredName = desired.name
        if (desiredName !in names) return desired
        val dot = desiredName.lastIndexOf('.')
        val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = "$base ($index)$ext"
            if (candidate !in names) return parent.child(candidate)
            index++
        }
    }

    private fun providerFor(path: VfsPath): FileSystemProvider = when (path) {
        is VfsPath.Local -> localProvider
        is VfsPath.Cloud -> cloudProvider() ?: error("cloud_not_connected")
        is VfsPath.ZipEntry -> error("zip_only")
    }

    private fun ensureNoOverlap(source: VfsPath, target: VfsPath) {
        if (source is VfsPath.Cloud && target is VfsPath.Cloud && source.accountId == target.accountId) {
            val from = source.normalizedPath.trimEnd('/')
            val to = target.normalizedPath.trimEnd('/')
            check(from != to && !to.startsWith("$from/") && !from.startsWith("$to/")) { "transfer_overlap" }
        }
        if (source is VfsPath.Local && target is VfsPath.Local) {
            val from = File(source.path).canonicalFile.path
            val to = File(target.path).canonicalFile.path
            check(from != to && !to.startsWith(from + File.separator) && !from.startsWith(to + File.separator)) {
                "transfer_overlap"
            }
        }
    }

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw InterruptedException("cancelled")
    }
}
