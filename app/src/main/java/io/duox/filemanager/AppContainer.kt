package io.duox.filemanager

import android.content.Context
import android.net.Uri
import io.duox.filemanager.data.BookmarkRepository
import io.duox.filemanager.data.FileOpenHelper
import io.duox.filemanager.data.SettingsRepository
import io.duox.filemanager.data.StorageLocator
import io.duox.filemanager.data.YandexAccountStore
import io.duox.filemanager.engine.FileEngine
import io.duox.filemanager.engine.LocalFileEngine
import io.duox.filemanager.engine.TransferEngine
import io.duox.filemanager.engine.vfs.LocalFileSystemProvider
import io.duox.filemanager.engine.vfs.VfsBrowser
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Manual composition root. New backends (SFTP, SMB, cloud) can replace or wrap
 * [fileEngine] without touching UI code.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val localEngine = LocalFileEngine()
    val fileEngine: FileEngine = localEngine
    val settingsRepository = SettingsRepository(appContext)
    val bookmarkRepository = BookmarkRepository(appContext)
    val storageLocator = StorageLocator(appContext)
    val fileOpenHelper = FileOpenHelper(appContext)
    val archiveCacheDir = java.io.File(appContext.cacheDir, "archives").apply { mkdirs() }
    val transferCacheDir = java.io.File(appContext.cacheDir, "transfers").apply { mkdirs() }
    val cloudOpenCacheDir = java.io.File(appContext.cacheDir, "cloud").apply { mkdirs() }
    val yandexAccount = YandexAccountStore(appContext)
    val localProvider = LocalFileSystemProvider(localEngine)
    val vfsBrowser = VfsBrowser(fileEngine) { yandexAccount.provider() }
    val transferEngine = TransferEngine(
        localEngine = localEngine,
        localProvider = localProvider,
        cloudProvider = { yandexAccount.provider() },
        cacheDir = transferCacheDir,
    )

    private val oauthUris = MutableSharedFlow<Uri>(extraBufferCapacity = 1)
    val oauthCallbacks: SharedFlow<Uri> = oauthUris

    fun onOauthCallback(uri: Uri?) {
        if (uri != null && uri.scheme == "duox" && uri.host == "oauth") {
            oauthUris.tryEmit(uri)
        }
    }
}
