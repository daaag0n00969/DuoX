package io.duox.filemanager.engine

import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.SortDirection
import io.duox.filemanager.domain.model.SortField
import io.duox.filemanager.domain.model.SortSpec

object SortFilter {
    fun apply(
        items: List<FileItem>,
        sort: SortSpec,
        filter: String,
        showHidden: Boolean,
    ): List<FileItem> {
        val visible = items.filter { item ->
            (showHidden || !item.isHidden) && Wildcard.matches(item.name, filter)
        }
        val comparator = comparator(sort)
        return visible.sortedWith(comparator)
    }

    fun comparator(sort: SortSpec): Comparator<FileItem> {
        val directional = Comparator<FileItem> { a, b ->
            val raw = when (sort.field) {
                SortField.NAME -> a.name.compareTo(b.name, ignoreCase = true)
                SortField.SIZE -> a.size.compareTo(b.size)
                SortField.MODIFIED -> a.lastModified.compareTo(b.lastModified)
                SortField.EXTENSION -> {
                    val ext = a.extension.compareTo(b.extension, ignoreCase = true)
                    if (ext != 0) ext else a.name.compareTo(b.name, ignoreCase = true)
                }
            }
            if (sort.direction == SortDirection.DESC) -raw else raw
        }
        return if (sort.foldersFirst) {
            compareByDescending<FileItem> { it.isDirectory }.then(directional)
        } else {
            directional
        }
    }
}
