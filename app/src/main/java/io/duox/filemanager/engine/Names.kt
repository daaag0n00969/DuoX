package io.duox.filemanager.engine

import io.duox.filemanager.domain.model.BatchRenamePreview
import io.duox.filemanager.domain.model.BatchRenameSpec
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

object Names {
    fun isValid(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return false
        return trimmed.none { it == '/' || it == '\\' || it == '\u0000' }
    }

    fun uniqueSibling(directory: File, desiredName: String): File {
        val direct = File(directory, desiredName)
        if (!Files.exists(direct.toPath(), NOFOLLOW_LINKS)) return direct
        val dot = desiredName.lastIndexOf('.')
        val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = File(directory, "$base ($index)$ext")
            if (!Files.exists(candidate.toPath(), NOFOLLOW_LINKS)) return candidate
            index++
        }
    }

    fun batchRename(names: List<String>, spec: BatchRenameSpec): List<BatchRenamePreview> {
        return names.map { original ->
            var next = original
            if (spec.find.isNotEmpty()) {
                next = next.replace(spec.find, spec.replace)
            }
            val dot = next.lastIndexOf('.')
            val withAffix = if (spec.suffix.isNotEmpty() && dot > 0) {
                next.substring(0, dot) + spec.suffix + next.substring(dot)
            } else {
                next + spec.suffix
            }
            BatchRenamePreview(original, spec.prefix + withAffix)
        }
    }
}
