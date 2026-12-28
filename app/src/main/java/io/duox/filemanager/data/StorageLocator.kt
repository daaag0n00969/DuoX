package io.duox.filemanager.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import io.duox.filemanager.domain.model.QuickAccessItem
import io.duox.filemanager.domain.model.StorageVolume
import java.io.File

class StorageLocator(private val context: Context) {

    fun primaryRoot(): File {
        val external = Environment.getExternalStorageDirectory()
        return if (external.exists()) external else context.filesDir
    }

    fun volumes(): List<StorageVolume> {
        val result = mutableListOf<StorageVolume>()
        val primary = primaryRoot()
        result += StorageVolume(primary.absolutePath, primary.name.ifBlank { "storage" }, isPrimary = true)

        val storageManager = context.getSystemService(StorageManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            storageManager?.storageVolumes?.forEach { volume ->
                val dir = volume.directory ?: return@forEach
                if (dir.absolutePath != primary.absolutePath && dir.exists()) {
                    result += StorageVolume(dir.absolutePath, volume.getDescription(context), volume.isPrimary)
                }
            }
        } else {
            File("/storage").listFiles()?.forEach { child ->
                if (child.isDirectory && child.canRead() && child.absolutePath != primary.absolutePath &&
                    child.name != "emulated" && child.name != "self"
                ) {
                    result += StorageVolume(child.absolutePath, child.name, isPrimary = false)
                }
            }
        }
        return result.distinctBy { it.path }
    }

    fun quickAccess(): List<QuickAccessItem> {
        val root = primaryRoot()
        fun dir(type: String, fallback: String): File {
            val public = Environment.getExternalStoragePublicDirectory(type)
            return if (public.exists()) public else File(root, fallback)
        }
        return listOf(
            QuickAccessItem("home", root.absolutePath, "home"),
            QuickAccessItem("downloads", dir(Environment.DIRECTORY_DOWNLOADS, "Download").absolutePath, "downloads"),
            QuickAccessItem("documents", dir(Environment.DIRECTORY_DOCUMENTS, "Documents").absolutePath, "documents"),
            QuickAccessItem("dcim", dir(Environment.DIRECTORY_DCIM, "DCIM").absolutePath, "dcim"),
            QuickAccessItem("pictures", dir(Environment.DIRECTORY_PICTURES, "Pictures").absolutePath, "pictures"),
            QuickAccessItem("music", dir(Environment.DIRECTORY_MUSIC, "Music").absolutePath, "music"),
        )
    }
}
