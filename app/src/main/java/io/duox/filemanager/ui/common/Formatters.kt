package io.duox.filemanager.ui.common

import android.content.Context
import io.duox.filemanager.R
import java.text.DateFormat
import java.util.Date

fun formatSize(context: Context, bytes: Long): String {
    val value = bytes.toDouble()
    return when {
        bytes < 1024 -> context.getString(R.string.bytes, bytes.toInt())
        bytes < 1024 * 1024 -> context.getString(R.string.kilobytes, value / 1024.0)
        bytes < 1024 * 1024 * 1024 -> context.getString(R.string.megabytes, value / (1024.0 * 1024.0))
        else -> context.getString(R.string.gigabytes, value / (1024.0 * 1024.0 * 1024.0))
    }
}

fun formatTime(millis: Long): String {
    if (millis <= 0L) return "—"
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
}
