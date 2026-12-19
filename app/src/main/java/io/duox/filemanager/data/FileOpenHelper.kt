package io.duox.filemanager.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import io.duox.filemanager.engine.MimeTypes
import java.io.File

class FileOpenHelper(private val context: Context) {
    private val authority: String get() = "${context.packageName}.fileprovider"

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, authority, file)

    fun openWith(file: File): Boolean {
        val uri = uriFor(file)
        val mime = MimeTypes.of(file.name, file.isDirectory).let {
            if (it == "application/octet-stream") "*/*" else it
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun share(files: List<File>): Boolean {
        if (files.isEmpty()) return false
        val intent = if (files.size == 1) {
            val file = files.first()
            Intent(Intent.ACTION_SEND).apply {
                type = MimeTypes.of(file.name, false).let { if (it == "inode/directory") "*/*" else it }
                putExtra(Intent.EXTRA_STREAM, uriFor(file))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map { uriFor(it) }))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return try {
            context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
