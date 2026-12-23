package io.duox.filemanager.engine.vfs

import io.duox.filemanager.domain.model.BrowseLocation
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.SortSpec
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.FileEngine
import io.duox.filemanager.engine.SortFilter

/**
 * Routes pane listings through the VFS layer. Local folders and ZIP archives
 * keep using [FileEngine]; cloud folders go through [FileSystemProvider].
 */
class VfsBrowser(
    private val engine: FileEngine,
    private val cloudProvider: () -> FileSystemProvider?,
) {
    suspend fun list(
        location: BrowseLocation,
        showHidden: Boolean,
        sort: SortSpec,
        filter: String,
    ): List<FileItem> {
        return when (location) {
            is BrowseLocation.Directory, is BrowseLocation.Zip ->
                engine.list(location, showHidden, sort, filter)
            is BrowseLocation.Cloud -> {
                val provider = cloudProvider() ?: error("cloud_not_connected")
                val items = provider.list(VfsPath.Cloud(location.accountId, location.path))
                SortFilter.apply(items, sort, filter, showHidden)
            }
        }
    }
}
