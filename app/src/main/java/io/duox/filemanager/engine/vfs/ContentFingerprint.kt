package io.duox.filemanager.engine.vfs

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Content identity for data-preservation checks, never just a matching file length. */
data class ContentFingerprint(val size: Long, val sha256: String?, val md5: String?) {
    fun matches(other: ContentFingerprint): Boolean {
        if (size != other.size) return false
        if (sha256 != null && other.sha256 != null) return sha256.equals(other.sha256, ignoreCase = true)
        return md5 != null && other.md5 != null && md5.equals(other.md5, ignoreCase = true)
    }

    companion object {
        fun read(file: File, cancelled: () -> Boolean): ContentFingerprint =
            file.inputStream().use { read(it, cancelled) }

        fun read(input: InputStream, cancelled: () -> Boolean): ContentFingerprint {
            val sha = MessageDigest.getInstance("SHA-256")
            val md5 = MessageDigest.getInstance("MD5")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var size = 0L
            while (true) {
                if (cancelled()) throw InterruptedException("cancelled")
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                sha.update(buffer, 0, read)
                md5.update(buffer, 0, read)
                size += read
            }
            if (cancelled()) throw InterruptedException("cancelled")
            fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
            return ContentFingerprint(size, sha.digest().hex(), md5.digest().hex())
        }
    }
}
