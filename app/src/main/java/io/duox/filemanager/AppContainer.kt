package io.duox.filemanager

import android.content.Context
import io.duox.filemanager.data.BookmarkRepository
import io.duox.filemanager.data.FileOpenHelper
import io.duox.filemanager.data.SettingsRepository
import io.duox.filemanager.data.StorageLocator
import io.duox.filemanager.engine.FileEngine
import io.duox.filemanager.engine.LocalFileEngine

/**
 * Manual composition root. New backends (SFTP, SMB, cloud) can replace or wrap
 * [fileEngine] without touching UI code.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val fileEngine: FileEngine = LocalFileEngine()
    val settingsRepository = SettingsRepository(appContext)
    val bookmarkRepository = BookmarkRepository(appContext)
    val storageLocator = StorageLocator(appContext)
    val fileOpenHelper = FileOpenHelper(appContext)
    val archiveCacheDir = java.io.File(appContext.cacheDir, "archives").apply { mkdirs() }
}
