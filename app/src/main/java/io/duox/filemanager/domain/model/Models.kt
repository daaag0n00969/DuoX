package io.duox.filemanager.domain.model

/**
 * Immutable snapshot of a file or directory shown in a pane.
 *
 * Paths are absolute filesystem paths, or `zipPath!/inner` when browsing an archive.
 */
data class FileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val isHidden: Boolean,
    val extension: String,
    val canRead: Boolean,
    val canWrite: Boolean,
    val isArchive: Boolean,
    val mimeType: String,
    val isVirtual: Boolean = false,
) {
    val isParentLink: Boolean get() = name == ".."
}

enum class PaneId { LEFT, RIGHT }

enum class SortField { NAME, SIZE, MODIFIED, EXTENSION }

enum class SortDirection { ASC, DESC }

data class SortSpec(
    val field: SortField = SortField.NAME,
    val direction: SortDirection = SortDirection.ASC,
    val foldersFirst: Boolean = true,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class ListDensity { COMPACT, COMFORTABLE }

enum class ConflictPolicy { ASK, OVERWRITE, SKIP, KEEP_BOTH }

enum class OperationKind { COPY, MOVE, DELETE, ZIP, EXTRACT }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val showHidden: Boolean = false,
    val defaultSort: SortSpec = SortSpec(),
    val density: ListDensity = ListDensity.COMFORTABLE,
    val confirmDelete: Boolean = true,
)

data class Bookmark(
    val path: String,
    val label: String,
)

data class StorageVolume(
    val path: String,
    val label: String,
    val isPrimary: Boolean,
)

data class QuickAccessItem(
    val id: String,
    val path: String,
    val label: String,
)

data class FileProperties(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long?,
    val lastModified: Long,
    val canRead: Boolean,
    val canWrite: Boolean,
    val canExecute: Boolean,
    val mimeType: String,
    val sha256: String?,
)

data class OperationProgress(
    val kind: OperationKind,
    val currentName: String,
    val completed: Int,
    val total: Int,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
)

data class ConflictInfo(
    val sourcePath: String,
    val destinationPath: String,
    val name: String,
)

data class BatchRenameSpec(
    val prefix: String = "",
    val suffix: String = "",
    val find: String = "",
    val replace: String = "",
)

data class BatchRenamePreview(
    val originalName: String,
    val newName: String,
)

/**
 * A browsable location. Directories are real filesystem folders.
 * ZIP locations are virtual listings inside an archive.
 * Cloud locations address a remote account folder such as Yandex Disk.
 */
sealed class BrowseLocation {
    abstract val displayPath: String

    data class Directory(val path: String) : BrowseLocation() {
        override val displayPath: String get() = path
    }

    data class Zip(val zipPath: String, val innerPath: String) : BrowseLocation() {
        override val displayPath: String
            get() = if (innerPath.isBlank()) "$zipPath!/" else "$zipPath!/$innerPath"
    }

    data class Cloud(val accountId: String, val path: String) : BrowseLocation() {
        override val displayPath: String get() = VfsPath.Cloud(accountId, path).displayPath
    }

    companion object {
        const val CLOUD_SCHEME = "yd://"

        fun parse(raw: String): BrowseLocation {
            if (raw.startsWith(CLOUD_SCHEME)) {
                val cloud = VfsPath.parse(raw) as VfsPath.Cloud
                return Cloud(cloud.accountId, cloud.path)
            }
            val marker = raw.indexOf("!/")
            return if (marker >= 0) {
                Zip(raw.substring(0, marker), raw.substring(marker + 2).trim('/'))
            } else if (raw.endsWith("!") && raw.length > 1) {
                Zip(raw.dropLast(1), "")
            } else {
                Directory(raw)
            }
        }
    }
}

data class CloudQuota(
    val usedSpace: Long,
    val totalSpace: Long,
    val trashSize: Long = 0L,
)
