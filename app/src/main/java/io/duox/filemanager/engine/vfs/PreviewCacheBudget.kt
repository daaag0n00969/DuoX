package io.duox.filemanager.engine.vfs

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID

/** Owns only the UUID preview directories under the two app-private cache roots.
 * Never evicts a preview opened in this process, even if an external viewer is using it.
 * Other sessions' plain preview files expire after a grace period; unknown files, links
 * and recovery artifacts are left untouched. If space is still tight, refuse a new
 * preview rather than risk deleting an active file. Normal file transfers are unaffected.
 */
class PreviewCacheBudget(
    private val roots: List<File>,
    private val maxBytes: Long = 512L * 1024 * 1024,
    private val maxFolders: Int = 128,
    private val maxAgeMillis: Long = 7L * 24 * 60 * 60 * 1000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private companion object {
        // A ViewModel may be recreated while an external viewer still owns a URI.
        val active = mutableSetOf<String>()
        val lock = Any()
    }

    fun prepare(destination: File, expectedSize: Long): Long = synchronized(lock) {
        val folder = destination.parentFile ?: error("preview_cache_full")
        val root = folder.parentFile ?: error("preview_cache_full")
        check(roots.any { it.absoluteFile == root.absoluteFile } && isUuid(folder.name)) { "preview_cache_full" }
        check(roots.all { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }) { "preview_cache_full" }
        val candidates = roots.flatMap { cache ->
            cache.listFiles()?.filter { isUuid(it.name) && Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }.orEmpty()
        }
        for (dir in candidates) {
            if (dir.absolutePath in active || dir.lastModified() <= 0L || now() - dir.lastModified() < maxAgeMillis) continue
            val children = dir.listFiles() ?: continue
            if (children.all { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) && !it.name.startsWith(".duox-") }) {
                // No recursive deletion, and never follow a link.
                children.forEach { runCatching { Files.deleteIfExists(it.toPath()) } }
                runCatching { Files.deleteIfExists(dir.toPath()) }
            }
        }
        val remaining = candidates.filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }
        check(remaining.size < maxFolders) { "preview_cache_full" }
        var used = 0L
        for (dir in remaining) {
            val children = dir.listFiles() ?: error("preview_cache_full")
            for (file in children) {
                if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) error("preview_cache_full")
                val size = file.length()
                if (size > maxBytes - used) error("preview_cache_full")
                used += size
            }
        }
        val available = maxBytes - used
        check(expectedSize < 0L || expectedSize <= available) { "preview_cache_full" }
        check(!Files.exists(folder.toPath(), NOFOLLOW_LINKS)) { "preview_cache_full" }
        active += folder.absolutePath
        available
    }

    fun releaseEmpty(destination: File) = synchronized(lock) {
        val folder = destination.parentFile ?: return@synchronized
        if (!Files.exists(folder.toPath(), NOFOLLOW_LINKS) ||
            (Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS) && folder.listFiles()?.isEmpty() == true && folder.delete())) {
            active.remove(folder.absolutePath)
        }
    }

    private fun isUuid(name: String): Boolean = runCatching { UUID.fromString(name).toString() == name }.getOrDefault(false)
}
