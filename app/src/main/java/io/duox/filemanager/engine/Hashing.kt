package io.duox.filemanager.engine

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

object Hashing {
    fun sha256(file: File, cancelled: () -> Boolean = { false }): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                if (cancelled()) throw InterruptedException("cancelled")
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun folderSize(root: File, cancelled: () -> Boolean = { false }): Long {
        if (!Files.exists(root.toPath(), NOFOLLOW_LINKS) || Files.isSymbolicLink(root.toPath())) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            if (cancelled()) throw InterruptedException("cancelled")
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (Files.isDirectory(child.toPath(), NOFOLLOW_LINKS)) stack.add(child)
                else if (Files.isRegularFile(child.toPath(), NOFOLLOW_LINKS)) total += child.length()
            }
        }
        return total
    }
}
