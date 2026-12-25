package io.duox.filemanager.engine

import io.duox.filemanager.domain.model.ConflictInfo
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.OperationKind
import io.duox.filemanager.domain.model.OperationProgress
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.ContentFingerprint
import io.duox.filemanager.engine.vfs.SafeLocalReplace
import java.util.UUID
import java.nio.file.Files
import io.duox.filemanager.engine.vfs.FileSystemProvider
import io.duox.filemanager.engine.vfs.LocalFileSystemProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cross-pane copy/move across local storage and cloud providers.
 * The same checked copy/cleanup policy covers local and cloud transfers.
 */
class TransferEngine(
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
        // A transfer must not silently switch to another cloud account halfway through.
        val cloud = if (sources.any { it is VfsPath.Cloud } || destinationDir is VfsPath.Cloud) {
            cloudProvider() ?: error("cloud_not_connected")
        } else null
        val context = Providers(cloud)
        val kind = if (move) OperationKind.MOVE else OperationKind.COPY
        sources.forEach { source ->
            check(Names.isValid(source.name)) { "invalid_name" }
            ensureNoOverlap(source, destinationDir.child(source.name))
        }
        if (destinationDir is VfsPath.Local) {
            val dir = File(destinationDir.path)
            if (!dir.isDirectory && !dir.mkdirs()) error("transfer_type_conflict")
        }
        sources.forEachIndexed { index, source ->
            checkCancelled(cancelled)
            progress.onProgress(OperationProgress(kind, source.name, index, sources.size))
            val desired = destinationDir.child(source.name)
            val existing = context.forPath(desired).stat(desired)
            val target = resolveConflict(context, source, desired, existing != null, policy, conflictHandler, cancelled)
                ?: return@forEachIndexed
            ensureNoOverlap(source, target.path)
            val records = mutableListOf<CopiedItem>()
            transferOne(context, source, target.path, target.overwrite, move, records, cancelled, progress, kind, index, sources.size)
            if (move && records.isNotEmpty()) removeVerifiedSources(context, records, cancelled)
        }
        progress.onProgress(OperationProgress(kind, "", sources.size, sources.size))
    }

    private inner class Providers(private val cloud: FileSystemProvider?) {
        fun forPath(path: VfsPath): FileSystemProvider = when (path) {
            is VfsPath.Local -> localProvider
            is VfsPath.Cloud -> cloud ?: error("cloud_not_connected")
            is VfsPath.ZipEntry -> error("zip_only")
        }
    }

    private data class Target(val path: VfsPath, val overwrite: Boolean)
    private data class CopiedItem(
        val source: VfsPath,
        val target: VfsPath,
        val fingerprint: ContentFingerprint?,
        val children: Set<String> = emptySet(),
    )

    private suspend fun transferOne(
        context: Providers,
        source: VfsPath,
        target: VfsPath,
        overwrite: Boolean,
        move: Boolean,
        records: MutableList<CopiedItem>,
        cancelled: () -> Boolean,
        progress: ProgressListener,
        kind: OperationKind,
        index: Int,
        total: Int,
    ) {
        checkCancelled(cancelled)
        val sourceProvider = context.forPath(source)
        val destProvider = context.forPath(target)
        val sourceItem = sourceProvider.stat(source) ?: error("transfer_source_changed")
        val existing = destProvider.stat(target)
        check(existing == null || overwrite) { "transfer_target_changed" }
        check(existing == null || existing.isDirectory == sourceItem.isDirectory) { "transfer_type_conflict" }
        if (source is VfsPath.Cloud && target is VfsPath.Cloud && source.accountId == target.accountId) {
            // Never replace a folder via the native destructive overwrite API. A future
            // tree transaction must be verified before supporting that operation.
            if (existing != null && sourceItem.isDirectory) error("cloud_folder_replace_unsupported")
            val replaceExisting = existing != null && overwrite
            val done = if (move) {
                sourceProvider.moveWithin(source, target, replaceExisting, cancelled)
            } else {
                sourceProvider.copyWithin(source, target, replaceExisting, cancelled)
            }
            if (done) return
        }
        if (sourceItem.isDirectory) {
            destProvider.mkdir(target)
            val children = sourceProvider.list(source)
            val names = children.map { it.name }.toSet()
            check(names.size == children.size) { "transfer_source_changed" }
            children.forEach { child ->
                checkCancelled(cancelled)
                check(Names.isValid(child.name)) { "invalid_name" }
                // Derive child paths from the parent, not an arbitrary returned path.
                val childSource = source.child(child.name)
                check(child.path == childSource.displayPath) { "transfer_source_changed" }
                transferOne(context, childSource, target.child(child.name), overwrite, false, records, cancelled, progress, kind, index, total)
            }
            records += CopiedItem(source, target, null, names)
            return
        }

        val expected = sourceProvider.fingerprint(source, cancelled)
        val temp = File(cacheDir, "xfer-${UUID.randomUUID()}")
        val bytesProgress = ByteProgress { done, bytesTotal ->
            progress.onProgress(OperationProgress(kind, source.name, index, total, done, bytesTotal))
        }
        try {
            if (source is VfsPath.Local && target is VfsPath.Local) {
                SafeLocalReplace.copy(File(source.path), File(target.path), cancelled, bytesProgress, overwrite, expected)
            } else if (source is VfsPath.Local && target is VfsPath.Cloud) {
                destProvider.uploadFrom(File(source.path), target, cancelled, bytesProgress, overwrite)
            } else {
                sourceProvider.downloadTo(source, temp, cancelled, bytesProgress)
                check(expected.matches(ContentFingerprint.read(temp, cancelled))) { "cloud_download_unverified" }
                if (target is VfsPath.Local) {
                    SafeLocalReplace.copy(temp, File(target.path), cancelled, overwrite = overwrite, expectedFingerprint = ContentFingerprint.read(temp, cancelled))
                } else {
                    destProvider.uploadFrom(temp, target, cancelled, bytesProgress, overwrite)
                }
            }
            check(expected.matches(destProvider.fingerprint(target, cancelled))) { "cloud_upload_unverified" }
            checkCancelled(cancelled)
            records += CopiedItem(source, target, expected)
        } finally {
            temp.delete()
        }
    }

    private suspend fun removeVerifiedSources(context: Providers, records: List<CopiedItem>, cancelled: () -> Boolean) {
        // Validate the entire item/tree before removing anything. A folder may have gained
        // files while a long copy was running; they must never be recursively deleted.
        for (item in records) {
            checkCancelled(cancelled)
            val sourceProvider = context.forPath(item.source)
            val destProvider = context.forPath(item.target)
            val fingerprint = item.fingerprint
            if (fingerprint == null) {
                check(sourceProvider.stat(item.source)?.isDirectory == true &&
                    sourceProvider.list(item.source).map { it.name }.toSet() == item.children &&
                    destProvider.stat(item.target)?.isDirectory == true) { "transfer_source_changed" }
            } else {
                check(fingerprint.matches(sourceProvider.fingerprint(item.source, cancelled))) { "transfer_source_changed" }
                check(fingerprint.matches(destProvider.fingerprint(item.target, cancelled))) { "cloud_upload_unverified" }
            }
        }
        // Post-order: files first, then empty directories only. Recheck immediately before deletion.
        for (item in records) {
            checkCancelled(cancelled)
            val sourceProvider = context.forPath(item.source)
            val fingerprint = item.fingerprint
            if (fingerprint == null) {
                sourceProvider.deleteEmptyDirectory(item.source)
            } else {
                check(fingerprint.matches(context.forPath(item.target).fingerprint(item.target, cancelled))) { "cloud_upload_unverified" }
                check(fingerprint.matches(sourceProvider.fingerprint(item.source, cancelled))) { "transfer_source_changed" }
                checkCancelled(cancelled)
                sourceProvider.deleteTransferredFile(item.source)
            }
        }
    }

    private suspend fun resolveConflict(
        context: Providers,
        source: VfsPath,
        desired: VfsPath,
        exists: Boolean,
        policy: ConflictPolicy,
        handler: ConflictHandler?,
        cancelled: () -> Boolean,
    ): Target? {
        if (!exists) return Target(desired, false)
        val decided = if (policy == ConflictPolicy.ASK) {
            handler?.resolve(ConflictInfo(source.displayPath, desired.displayPath, desired.name))
                ?: ConflictPolicy.SKIP
        } else policy
        checkCancelled(cancelled)
        return when (decided) {
            ConflictPolicy.SKIP, ConflictPolicy.ASK -> null
            ConflictPolicy.OVERWRITE -> Target(desired, true)
            ConflictPolicy.KEEP_BOTH -> Target(uniqueSibling(context, desired), false)
        }
    }

    private suspend fun uniqueSibling(context: Providers, desired: VfsPath): VfsPath {
        val parent = desired.parent() ?: return desired
        val provider = context.forPath(parent)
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

    private fun ensureNoOverlap(source: VfsPath, target: VfsPath) {
        if (source is VfsPath.Cloud && target is VfsPath.Cloud && source.accountId == target.accountId) {
            val from = source.normalizedPath.trimEnd('/')
            val to = target.normalizedPath.trimEnd('/')
            check(from != to && !to.startsWith("$from/") && !from.startsWith("$to/")) { "transfer_overlap" }
        }
        if (source is VfsPath.Local && target is VfsPath.Local) {
            val sourceFile = File(source.path)
            val targetFile = File(target.path)
            val from = sourceFile.canonicalFile.toPath()
            val to = targetFile.canonicalFile.toPath()
            check(!from.startsWith(to) && !to.startsWith(from) &&
                !(sourceFile.exists() && targetFile.exists() && Files.isSameFile(sourceFile.toPath(), targetFile.toPath()))) {
                "transfer_overlap"
            }
        }
    }

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw InterruptedException("cancelled")
    }
}
