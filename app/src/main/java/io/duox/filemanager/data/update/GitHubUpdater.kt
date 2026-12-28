package io.duox.filemanager.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import io.duox.filemanager.BuildConfig
import io.duox.filemanager.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Only public stable releases of the exact DuoX repository are accepted. */
internal class GitHubUpdater(context: Context) {
    private val app = context.applicationContext
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.MINUTES).build()

    val supportsInPlaceUpdate: Boolean get() = !BuildConfig.DEBUG && app.packageName == RELEASE_PACKAGE &&
        BuildConfig.RELEASE_CERT_SHA256.matches(Regex("[a-f0-9]{64}")) &&
        BuildConfig.RELEASE_CERT_SHA256 != PUBLIC_DEBUG_CERT_SHA256

    suspend fun check(): ReleaseAsset? = withContext(Dispatchers.IO) {
        requireRelease()
        val installed = installed()
        val request = Request.Builder().url(RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "DuoX-Updater")
            .header("Accept-Encoding", "identity").build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) throw UpdateException(UpdateProblem.NO_RELEASE)
            if (!response.isSuccessful) throw UpdateException(UpdateProblem.NETWORK)
            val body = response.body ?: throw UpdateException(UpdateProblem.INVALID_RELEASE)
            if (body.contentLength() > 1024 * 1024L) throw UpdateException(UpdateProblem.INVALID_RELEASE)
            val bytes = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (bytes.size().toLong() + n > 1024 * 1024L) throw UpdateException(UpdateProblem.INVALID_RELEASE)
                    bytes.write(buffer, 0, n)
                }
            }
            ReleasePolicy.select(bytes.toString(Charsets.UTF_8.name()), installed.versionName.orEmpty(), code(installed))
        }
    }

    suspend fun download(asset: ReleaseAsset): File = withContext(Dispatchers.IO) {
        requireRelease()
        val directory = File(app.cacheDir, "duox-verified-updates")
        if (!directory.exists() && !directory.mkdirs()) throw UpdateException(UpdateProblem.STORAGE)
        val now = System.currentTimeMillis()
        val previous = directory.listFiles()?.filter { isUpdateFile(it, directory) } ?: throw UpdateException(UpdateProblem.STORAGE)
        // Reuse a verified download if installation was cancelled. Never modify a
        // file already passed to the installer; revalidate its bytes and signature.
        for (cached in previous.sortedByDescending { it.lastModified() }) {
            currentCoroutineContext().ensureActive()
            if (cached.length() == asset.size && hashFile(cached, asset.size) == asset.sha256) {
                verifyArchive(cached, asset)
                cached.setLastModified(now)
                return@withContext cached
            }
        }
        // Keep recently handed-off files available to the system installer.
        previous.filter { now - it.lastModified() > 10 * 60 * 1000L }.forEach { it.delete() }
        if ((directory.listFiles()?.count { isUpdateFile(it, directory) } ?: 3) >= 3 || directory.usableSpace < asset.size + 10 * 1024 * 1024L)
            throw UpdateException(UpdateProblem.STORAGE)
        val file = File.createTempFile("duox-update-", ".apk", directory)
        var verified = false
        try {
            var url = asset.url
            var complete = false
            for (hop in 0..3) {
                currentCoroutineContext().ensureActive()
                val request = Request.Builder().url(url).header("User-Agent", "DuoX-Updater")
                    .header("Accept-Encoding", "identity").build()
                val redirect = client.newCall(request).execute().use { response ->
                    if (response.code in setOf(301, 302, 303, 307, 308)) return@use ReleasePolicy.redirect(response.header("Location"))
                    if (response.code != 200) throw UpdateException(UpdateProblem.NETWORK)
                    val body = response.body ?: throw UpdateException(UpdateProblem.INVALID_APK)
                    if (body.contentLength() >= 0 && body.contentLength() != asset.size) throw UpdateException(UpdateProblem.INVALID_APK)
                    val sha = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    body.byteStream().use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                written += n
                                if (written > asset.size || written > MAX_APK) throw UpdateException(UpdateProblem.INVALID_APK)
                                sha.update(buffer, 0, n)
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                    if (written != asset.size || hex(sha.digest()) != asset.sha256) throw UpdateException(UpdateProblem.INVALID_APK)
                    complete = true
                    null
                }
                if (complete) break
                url = redirect ?: throw UpdateException(UpdateProblem.INVALID_APK)
            }
            if (!complete) throw UpdateException(UpdateProblem.INVALID_APK)
            verifyArchive(file, asset)
            verified = true
            file
        } finally {
            if (!verified) file.delete()
        }
    }

    /** Recheck immediately before the Android installation intent is issued. */
    suspend fun installer(file: File, asset: ReleaseAsset): Intent = withContext(Dispatchers.IO) {
        requireRelease()
        val dir = File(app.cacheDir, "duox-verified-updates").canonicalFile
        if (file.canonicalFile.parentFile != dir || file.length() != asset.size ||
            !file.name.matches(Regex("duox-update-[0-9]+\\.apk"))) throw UpdateException(UpdateProblem.INVALID_APK)
        if (hashFile(file, asset.size) != asset.sha256) throw UpdateException(UpdateProblem.INVALID_APK)
        verifyArchive(file, asset)
        val uri = FileProvider.getUriForFile(app, app.packageName + ".updates", file)
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun isUpdateFile(file: File, directory: File): Boolean =
        file.isFile && file.name.matches(Regex("duox-update-[0-9]+\\.apk")) &&
            file.canonicalFile.parentFile == directory.canonicalFile

    private suspend fun hashFile(file: File, expectedSize: Long): String {
        val sha = MessageDigest.getInstance("SHA-256")
        var count = 0L
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                count += n
                if (count > expectedSize || count > MAX_APK) throw UpdateException(UpdateProblem.INVALID_APK)
                sha.update(buf, 0, n)
            }
        }
        if (count != expectedSize) throw UpdateException(UpdateProblem.INVALID_APK)
        return hex(sha.digest())
    }

    private fun requireRelease() {
        if (!supportsInPlaceUpdate) throw UpdateException(UpdateProblem.NOT_RELEASE)
    }
    @Suppress("DEPRECATION")
    private fun flags(): Int = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    @Suppress("DEPRECATION")
    private fun installed(): PackageInfo = app.packageManager.getPackageInfo(app.packageName, flags())
    @Suppress("DEPRECATION")
    private fun code(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    @Suppress("DEPRECATION")
    private fun signer(info: PackageInfo): String? {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            val signing = info.signingInfo ?: return null
            if (signing.hasMultipleSigners()) return null
            signing.apkContentsSigners
        } else info.signatures
        val only = signatures?.singleOrNull() ?: return null
        return hex(MessageDigest.getInstance("SHA-256").digest(only.toByteArray()))
    }
    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File, asset: ReleaseAsset) {
        val current = installed()
        val archive = app.packageManager.getPackageArchiveInfo(file.absolutePath, flags()) ?: throw UpdateException(UpdateProblem.INVALID_APK)
        ReleasePolicy.validUpgrade(current.packageName, current.versionName, code(current), signer(current),
            archive.packageName, archive.versionName, code(archive), signer(archive), asset, BuildConfig.RELEASE_CERT_SHA256)
    }
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** Separate provider: its only shareable tree is the verified APK cache. */
class UpdateFileProvider : FileProvider(R.xml.update_file_paths)
