package io.duox.filemanager.domain.model

/**
 * Address of a file or folder in the virtual filesystem.
 * Display strings stay compatible with [BrowseLocation] so tabs can store one location field.
 */
sealed class VfsPath {
    abstract val displayPath: String
    abstract val name: String

    data class Local(val path: String) : VfsPath() {
        override val displayPath: String get() = path
        override val name: String
            get() = path.trimEnd('/').substringAfterLast('/').ifBlank { path }
    }

    data class ZipEntry(val zipPath: String, val innerPath: String) : VfsPath() {
        override val displayPath: String
            get() = BrowseLocation.Zip(zipPath, innerPath).displayPath
        override val name: String
            get() = innerPath.trim('/').substringAfterLast('/').ifBlank {
                zipPath.trimEnd('/').substringAfterLast('/')
            }
    }

    data class Cloud(val accountId: String, val path: String) : VfsPath() {
        val normalizedPath: String = normalizeCloudPath(path)
        override val displayPath: String
            get() = "${BrowseLocation.CLOUD_SCHEME}$accountId$normalizedPath"
        override val name: String
            get() = if (normalizedPath == "/") "Yandex Disk" else normalizedPath.substringAfterLast('/')
    }

    fun parent(): VfsPath? = when (this) {
        is Local -> {
            val trimmed = path.trimEnd('/')
            val slash = trimmed.lastIndexOf('/')
            when {
                slash < 0 -> null
                slash == 0 -> if (path == "/") null else Local("/")
                else -> Local(trimmed.substring(0, slash))
            }
        }
        is ZipEntry -> {
            if (innerPath.isBlank()) {
                Local(zipPath).parent()
            } else {
                ZipEntry(zipPath, innerPath.trim('/').substringBeforeLast('/', missingDelimiterValue = ""))
            }
        }
        is Cloud -> {
            if (normalizedPath == "/") null
            else Cloud(accountId, normalizedPath.substringBeforeLast('/', missingDelimiterValue = "/").ifBlank { "/" })
        }
    }

    fun child(childName: String): VfsPath = when (this) {
        is Local -> Local(path.trimEnd('/') + "/" + childName)
        is ZipEntry -> {
            val inner = if (innerPath.isBlank()) childName else "${innerPath.trimEnd('/')}/$childName"
            ZipEntry(zipPath, inner)
        }
        is Cloud -> {
            val next = if (normalizedPath == "/") "/$childName" else "$normalizedPath/$childName"
            Cloud(accountId, next)
        }
    }

    companion object {
        fun parse(raw: String): VfsPath {
            if (raw.startsWith(BrowseLocation.CLOUD_SCHEME)) {
                val rest = raw.removePrefix(BrowseLocation.CLOUD_SCHEME)
                val slash = rest.indexOf('/')
                return if (slash < 0) {
                    Cloud(rest.ifBlank { DEFAULT_CLOUD_ACCOUNT }, "/")
                } else {
                    Cloud(rest.substring(0, slash).ifBlank { DEFAULT_CLOUD_ACCOUNT }, rest.substring(slash))
                }
            }
            val marker = raw.indexOf("!/")
            return if (marker >= 0) {
                ZipEntry(raw.substring(0, marker), raw.substring(marker + 2).trim('/'))
            } else if (raw.endsWith("!") && raw.length > 1) {
                ZipEntry(raw.dropLast(1), "")
            } else {
                Local(raw)
            }
        }

        fun from(location: BrowseLocation): VfsPath = when (location) {
            is BrowseLocation.Directory -> Local(location.path)
            is BrowseLocation.Zip -> ZipEntry(location.zipPath, location.innerPath)
            is BrowseLocation.Cloud -> Cloud(location.accountId, location.path)
        }

        fun normalizeCloudPath(path: String): String {
            val trimmed = path // File names are exact; a trailing space is not an alias.
            if (trimmed.isEmpty() || trimmed == "/") return "/"
            val withSlash = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
            return withSlash.trimEnd('/').ifBlank { "/" }
        }

        const val DEFAULT_CLOUD_ACCOUNT = "default"
    }
}
