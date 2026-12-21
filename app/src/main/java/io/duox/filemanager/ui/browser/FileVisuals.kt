package io.duox.filemanager.ui.browser

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.ui.theme.Amber
import io.duox.filemanager.ui.theme.Cyan
import io.duox.filemanager.ui.theme.Danger

fun fileIcon(item: FileItem): ImageVector = when {
    item.isDirectory -> Icons.Outlined.Folder
    item.isArchive -> Icons.Outlined.FolderZip
    item.extension in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg") -> Icons.Outlined.Image
    item.extension in setOf("mp3", "wav", "ogg", "flac") -> Icons.Outlined.AudioFile
    item.extension in setOf("mp4", "mkv", "webm") -> Icons.Outlined.VideoFile
    item.extension == "pdf" -> Icons.Outlined.PictureAsPdf
    item.extension == "apk" -> Icons.Outlined.Android
    item.extension in setOf("txt", "md", "json", "xml", "log", "kt", "java") -> Icons.Outlined.Description
    else -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

fun fileTint(item: FileItem): Color = when {
    item.isDirectory -> Amber
    item.isArchive -> Cyan
    item.extension == "apk" -> Color(0xFF3DDC84)
    item.extension == "pdf" -> Danger
    else -> Cyan
}
