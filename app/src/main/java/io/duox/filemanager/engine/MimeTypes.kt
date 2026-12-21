package io.duox.filemanager.engine

object MimeTypes {
    private val map = mapOf(
        "txt" to "text/plain",
        "md" to "text/markdown",
        "markdown" to "text/markdown",
        "json" to "application/json",
        "xml" to "text/xml",
        "log" to "text/plain",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "css" to "text/css",
        "js" to "text/javascript",
        "kt" to "text/plain",
        "kts" to "text/plain",
        "java" to "text/plain",
        "py" to "text/plain",
        "c" to "text/plain",
        "h" to "text/plain",
        "cpp" to "text/plain",
        "hpp" to "text/plain",
        "rs" to "text/plain",
        "go" to "text/plain",
        "sh" to "text/plain",
        "yml" to "text/yaml",
        "yaml" to "text/yaml",
        "toml" to "text/plain",
        "ini" to "text/plain",
        "cfg" to "text/plain",
        "conf" to "text/plain",
        "gradle" to "text/plain",
        "properties" to "text/plain",
        "svg" to "image/svg+xml",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "flac" to "audio/flac",
        "mp4" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "pdf" to "application/pdf",
        "zip" to "application/zip",
        "apk" to "application/vnd.android.package-archive",
        "gz" to "application/gzip",
        "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar",
    )

    val textExtensions = setOf(
        "txt", "md", "markdown", "json", "xml", "log", "csv", "html", "htm", "css",
        "js", "kt", "kts", "java", "py", "c", "h", "cpp", "hpp", "rs", "go", "sh",
        "yml", "yaml", "toml", "ini", "cfg", "conf", "gradle", "properties", "svg",
    )

    fun of(name: String, isDirectory: Boolean): String {
        if (isDirectory) return "inode/directory"
        val ext = extensionOf(name)
        return map[ext] ?: "application/octet-stream"
    }

    fun isText(name: String): Boolean = extensionOf(name) in textExtensions

    fun isZip(name: String): Boolean = extensionOf(name) == "zip"

    fun isUnsupportedArchive(name: String): Boolean =
        extensionOf(name) in setOf("rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "cab", "iso")

    fun extensionOf(name: String): String {
        val trimmed = name.substringAfterLast('/', name)
        val dot = trimmed.lastIndexOf('.')
        if (dot <= 0 || dot == trimmed.lastIndex) return ""
        return trimmed.substring(dot + 1).lowercase()
    }
}
