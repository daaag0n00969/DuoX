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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

class LocalFileEngine : FileEngine {

    override fun list(
        location: BrowseLocation,
        showHidden: Boolean,
        sort: SortSpec,
        filter: String,
    ): List<FileItem> {
        val items = when (location) {
            is BrowseLocation.Directory -> listDirectory(File(location.path))
            is BrowseLocation.Zip -> listZip(location)
        }
        return SortFilter.apply(items, sort, filter, showHidden)
    }

    override fun toItem(file: File): FileItem {
        val name = file.name
        val directory = file.isDirectory
        return FileItem(
            path = file.absolutePath,
            name = name,
            isDirectory = directory,
            size = if (directory) 0L else file.length(),
            lastModified = file.lastModified(),
            isHidden = file.isHidden || name.startsWith("."),
            extension = if (directory) "" else MimeTypes.extensionOf(name),
            canRead = file.canRead(),
            canWrite = file.canWrite(),
            isArchive = !directory && MimeTypes.isZip(name),
            mimeType = MimeTypes.of(name, directory),
        )
    }

    override suspend fun copy(
        sources: List<File>,
        destinationDir: File,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler?,
        cancelled: () -> Boolean,
        progress: ProgressListener,
    ) = withContext(Dispatchers.IO) {
        transfer(sources, destinationDir, policy, conflictHandler, cancelled, progress, OperationKind.COPY, deleteSource = false)
    }

    override suspend fun move(
        sources: List<File>,
        destinationDir: File,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler?,
        cancelled: () -> Boolean,
        progress: ProgressListener,
    ) = withContext(Dispatchers.IO) {
        transfer(sources, destinationDir, policy, conflictHandler, cancelled, progress, OperationKind.MOVE, deleteSource = true)
    }

    override suspend fun delete(
        targets: List<File>,
        cancelled: () -> Boolean,
        progress: ProgressListener,
    ) = withContext(Dispatchers.IO) {
        val files = flatten(targets)
        files.forEachIndexed { index, file ->
            checkCancelled(cancelled)
            progress.onProgress(OperationProgress(OperationKind.DELETE, file.name, index, files.size))
            if (file.isDirectory) file.deleteRecursively() else file.delete()
        }
        progress.onProgress(OperationProgress(OperationKind.DELETE, "", files.size, files.size))
    }

    override fun rename(target: File, newName: String): File {
        require(Names.isValid(newName)) { "Invalid name" }
        val dest = File(target.parentFile, newName.trim())
        if (dest.exists() && dest.absolutePath != target.absolutePath) {
            error("Target already exists")
        }
        if (!target.renameTo(dest)) error("Rename failed")
        return dest
    }

    override fun batchRename(targets: List<File>, spec: BatchRenameSpec): List<File> {
        val preview = Names.batchRename(targets.map { it.name }, spec)
        val renamed = mutableListOf<File>()
        preview.forEachIndexed { index, item ->
            if (item.newName == item.originalName) {
                renamed += targets[index]
            } else {
                renamed += rename(targets[index], item.newName)
            }
        }
        return renamed
    }

    override fun createFolder(parent: File, name: String): File {
        require(Names.isValid(name)) { "Invalid name" }
        val folder = File(parent, name.trim())
        if (folder.exists()) error("Already exists")
        if (!folder.mkdirs()) error("Could not create folder")
        return folder
    }

    override fun createFile(parent: File, name: String): File {
        require(Names.isValid(name)) { "Invalid name" }
        val file = File(parent, name.trim())
        if (file.exists()) error("Already exists")
        if (!file.createNewFile()) error("Could not create file")
        return file
    }

    override suspend fun compressZip(
        sources: List<File>,
        zipFile: File,
        cancelled: () -> Boolean,
        progress: ProgressListener,
    ) = withContext(Dispatchers.IO) {
        zipFile.parentFile?.mkdirs()
        val files = sources.flatMap { source ->
            if (source.isDirectory) source.walkTopDown().filter { it.isFile }.map { source to it }.toList()
            else listOf(source to source)
        }
        ZipOutputStream(FileOutputStream(zipFile).buffered()).use { zip ->
            files.forEachIndexed { index, (root, file) ->
                checkCancelled(cancelled)
                progress.onProgress(OperationProgress(OperationKind.ZIP, file.name, index, files.size))
                val entryName = if (root.isDirectory) {
                    root.name + "/" + file.relativeTo(root).path.replace(File.separatorChar, '/')
                } else {
                    file.name
                }
                zip.putNextEntry(ZipEntry(entryName))
                FileInputStream(file).use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
        progress.onProgress(OperationProgress(OperationKind.ZIP, zipFile.name, files.size, files.size))
    }

    override suspend fun extractZip(
        zipFile: File,
        destinationDir: File,
        entries: List<String>?,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler?,
        cancelled: () -> Boolean,
        progress: ProgressListener,
    ) = withContext(Dispatchers.IO) {
        destinationDir.mkdirs()
        ZipFile(zipFile).use { zip ->
            val selected = Collections.list(zip.entries()).filter { entry ->
                entries == null || entries.any { wanted ->
                    entry.name == wanted || entry.name.startsWith(wanted.trimEnd('/') + "/")
                }
            }
            // Check every output before opening any stream or asking about replacement.
            val outputs = selected.map { entry ->
                checkCancelled(cancelled)
                safeExtractTarget(destinationDir, entry.name).also {
                    if (!entry.isDirectory) ensureArchiveIsNotReplaced(zipFile, it)
                }
            }
            selected.forEachIndexed { index, entry ->
                checkCancelled(cancelled)
                progress.onProgress(OperationProgress(OperationKind.EXTRACT, entry.name, index, selected.size))
                val outFile = outputs[index]
                if (entry.isDirectory) {
                    outFile.mkdirs()
                    return@forEachIndexed
                }
                outFile.parentFile?.mkdirs()
                val target = resolveConflict(File(zipFile.parentFile, entry.name), outFile, policy, conflictHandler, cancelled) {
                    ensureArchiveIsNotReplaced(zipFile, it)
                } ?: return@forEachIndexed
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
            }
            progress.onProgress(OperationProgress(OperationKind.EXTRACT, zipFile.name, selected.size, selected.size))
        }
    }

    override suspend fun search(
        root: File,
        query: String,
        showHidden: Boolean,
        cancelled: () -> Boolean,
        onMatch: (FileItem) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            checkCancelled(cancelled)
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                checkCancelled(cancelled)
                val hidden = child.isHidden || child.name.startsWith(".")
                if (!showHidden && hidden) continue
                if (Wildcard.matches(child.name, query)) {
                    onMatch(toItem(child))
                }
                if (child.isDirectory) stack.add(child)
            }
        }
    }

    override fun properties(file: File): FileProperties {
        return FileProperties(
            path = file.absolutePath,
            name = file.name,
            isDirectory = file.isDirectory,
            size = if (file.isDirectory) null else file.length(),
            lastModified = file.lastModified(),
            canRead = file.canRead(),
            canWrite = file.canWrite(),
            canExecute = file.canExecute(),
            mimeType = MimeTypes.of(file.name, file.isDirectory),
            sha256 = null,
        )
    }

    override fun folderSize(file: File, cancelled: () -> Boolean): Long = Hashing.folderSize(file, cancelled)

    override fun sha256(file: File, cancelled: () -> Boolean): String = Hashing.sha256(file, cancelled)

    override fun readText(file: File, maxBytes: Long): String {
        if (file.length() > maxBytes) error("too_large")
        return file.readText()
    }

    override fun writeText(file: File, content: String) {
        file.writeText(content)
    }

    private fun listDirectory(directory: File): List<FileItem> {
        val children = directory.listFiles() ?: return emptyList()
        return children.map { toItem(it) }
    }

    private fun listZip(location: BrowseLocation.Zip): List<FileItem> {
        val zipFile = File(location.zipPath)
        if (!zipFile.exists()) return emptyList()
        val prefix = location.innerPath.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val seen = linkedMapOf<String, FileItem>()
        ZipFile(zipFile).use { zip ->
            Collections.list(zip.entries()).forEach { entry ->
                val name = entry.name.trimStart('/')
                if (prefix.isNotEmpty() && !name.startsWith(prefix)) return@forEach
                val relative = if (prefix.isEmpty()) name else name.removePrefix(prefix)
                if (relative.isEmpty()) return@forEach
                val childName = relative.substringBefore('/')
                val isDir = relative.contains('/') || entry.isDirectory
                val inner = if (location.innerPath.isBlank()) childName else "${location.innerPath.trimEnd('/')}/$childName"
                val path = BrowseLocation.Zip(location.zipPath, inner).displayPath
                if (childName !in seen) {
                    seen[childName] = FileItem(
                        path = path,
                        name = childName,
                        isDirectory = isDir && (relative.contains('/') || entry.isDirectory),
                        size = if (isDir && relative.contains('/')) 0L else entry.size.coerceAtLeast(0L),
                        lastModified = entry.time.coerceAtLeast(0L),
                        isHidden = childName.startsWith("."),
                        extension = if (isDir && relative.contains('/')) "" else MimeTypes.extensionOf(childName),
                        canRead = true,
                        canWrite = false,
                        isArchive = false,
                        mimeType = MimeTypes.of(childName, isDir && relative.contains('/')),
                        isVirtual = true,
                    )
                } else if (relative.contains('/')) {
                    seen[childName] = seen.getValue(childName).copy(isDirectory = true, size = 0L, extension = "")
                }
            }
        }
        return seen.values.toList()
    }

    private suspend fun transfer(
        sources: List<File>,
        destinationDir: File,
        policy: ConflictPolicy,
        conflictHandler: ConflictHandler?,
        cancelled: () -> Boolean,
        progress: ProgressListener,
        kind: OperationKind,
        deleteSource: Boolean,
    ) {
        // Reject overlaps for the whole selection before creating any directories or showing a prompt.
        val destinations = sources.map { source ->
            checkCancelled(cancelled)
            File(destinationDir, source.name).also { ensureTransferDoesNotOverlap(source, it) }
        }
        destinationDir.mkdirs()
        sources.forEachIndexed { index, source ->
            checkCancelled(cancelled)
            progress.onProgress(OperationProgress(kind, source.name, index, sources.size))
            val target = resolveConflict(source, destinations[index], policy, conflictHandler, cancelled) {
                ensureTransferDoesNotOverlap(source, it)
            } ?: return@forEachIndexed
            if (deleteSource && source.renameTo(target)) {
                return@forEachIndexed
            }
            copyRecursively(source, target, cancelled)
            if (deleteSource) {
                if (source.isDirectory) source.deleteRecursively() else source.delete()
            }
        }
        progress.onProgress(OperationProgress(kind, "", sources.size, sources.size))
    }

    private fun ensureTransferDoesNotOverlap(source: File, target: File) {
        val from = source.canonicalFile.toPath()
        val to = target.canonicalFile.toPath()
        check(!from.startsWith(to) && !to.startsWith(from) && !sameExistingFile(source, target)) {
            "transfer_overlap"
        }
    }

    private fun ensureArchiveIsNotReplaced(archive: File, target: File) {
        check(!archive.canonicalFile.toPath().startsWith(target.canonicalFile.toPath()) &&
            !sameExistingFile(archive, target)) {
            "extract_archive_overlap"
        }
    }

    private fun sameExistingFile(first: File, second: File): Boolean =
        first.exists() && second.exists() && Files.isSameFile(first.toPath(), second.toPath())

    private suspend fun resolveConflict(
        source: File,
        desired: File,
        policy: ConflictPolicy,
        handler: ConflictHandler?,
        cancelled: () -> Boolean,
        validateTarget: (File) -> Unit,
    ): File? {
        validateTarget(desired)
        if (!Files.exists(desired.toPath(), NOFOLLOW_LINKS)) return desired
        // Explicit batch policies are used as supplied. ASK decisions are per item unless the
        // caller's handler remembers an explicit "apply to all" choice.
        val decided = if (policy == ConflictPolicy.ASK) {
            handler?.resolve(ConflictInfo(source.absolutePath, desired.absolutePath, desired.name))
                ?: ConflictPolicy.SKIP
        } else {
            policy
        }
        coroutineContext.ensureActive()
        checkCancelled(cancelled)
        return when (decided) {
            ConflictPolicy.SKIP, ConflictPolicy.ASK -> null
            ConflictPolicy.OVERWRITE -> {
                validateTarget(desired)
                removeForReplacement(desired)
                desired
            }
            ConflictPolicy.KEEP_BOTH -> Names.uniqueSibling(checkNotNull(desired.parentFile), desired.name)
                .also(validateTarget)
        }
    }

    private fun removeForReplacement(file: File) {
        val path = file.toPath()
        // Replace a link, never its target or the target's children.
        if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
            checkNotNull(file.listFiles()) { "Cannot read destination directory" }.forEach(::removeForReplacement)
        }
        Files.deleteIfExists(path)
    }

    private fun copyRecursively(source: File, target: File, cancelled: () -> Boolean) {
        checkCancelled(cancelled)
        if (source.isDirectory) {
            target.mkdirs()
            source.listFiles()?.forEach { child ->
                copyRecursively(child, File(target, child.name), cancelled)
            }
        } else {
            target.parentFile?.mkdirs()
            FileInputStream(source).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            target.setLastModified(source.lastModified())
        }
    }

    private fun flatten(targets: List<File>): List<File> {
        val result = mutableListOf<File>()
        fun walk(file: File) {
            if (file.isDirectory) file.listFiles()?.forEach { walk(it) }
            result += file
        }
        targets.forEach { walk(it) }
        return result
    }

    private fun safeExtractTarget(destinationDir: File, entryName: String): File {
        val dest = File(destinationDir, entryName)
        val destPath = dest.canonicalFile.path
        val rootPath = destinationDir.canonicalFile.path
        if (destPath != rootPath && !destPath.startsWith(rootPath + File.separator)) {
            error("Zip entry is outside of the target dir: $entryName")
        }
        return dest
    }

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw InterruptedException("cancelled")
    }
}
