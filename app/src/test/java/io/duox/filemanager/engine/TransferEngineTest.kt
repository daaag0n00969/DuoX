package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.FileSystemProvider
import io.duox.filemanager.engine.vfs.LocalFileSystemProvider
import io.duox.filemanager.engine.vfs.SafeLocalReplace
import io.duox.filemanager.engine.yandex.YandexDiskApi
import io.duox.filemanager.engine.yandex.YandexDiskProvider
import io.duox.filemanager.engine.yandex.VerifiedUploadFixture
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class TransferEngineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var localRoot: File
    private lateinit var cloud: MemoryCloudProvider
    private lateinit var transfer: TransferEngine

    @Before
    fun setUp() {
        localRoot = tmp.newFolder("local")
        cloud = MemoryCloudProvider()
        val engine = LocalFileEngine()
        transfer = TransferEngine(
            localProvider = LocalFileSystemProvider(engine),
            cloudProvider = { cloud },
            cacheDir = tmp.newFolder("cache"),
        )
    }

    @Test
    fun copiesAndMovesFoldersBetweenLocalAndCloud() = runTest {
        val folder = File(localRoot, "Album").apply { mkdirs() }
        File(folder, "a.txt").writeText("alpha")
        File(folder, "nested").mkdirs()
        File(folder, "nested/b.txt").writeText("beta")

        transfer.copy(
            sources = listOf(VfsPath.Local(folder.absolutePath)),
            destinationDir = VfsPath.Cloud("default", "/"),
            policy = ConflictPolicy.OVERWRITE,
        )
        assertThat(cloud.read("/Album/a.txt")).isEqualTo("alpha")
        assertThat(cloud.read("/Album/nested/b.txt")).isEqualTo("beta")
        assertThat(folder.exists()).isTrue()

        val dest = File(localRoot, "from-cloud").apply { mkdirs() }
        transfer.move(
            sources = listOf(VfsPath.Cloud("default", "/Album")),
            destinationDir = VfsPath.Local(dest.absolutePath),
            policy = ConflictPolicy.OVERWRITE,
        )
        assertThat(File(dest, "Album/a.txt").readText()).isEqualTo("alpha")
        assertThat(cloud.exists("/Album")).isFalse()
    }

    @Test
    fun cloudToCloudUsesServerSideCopy() = runTest {
        cloud.write("/src.txt", "payload")
        cloud.mkdirPath("/Inbox")
        transfer.copy(
            sources = listOf(VfsPath.Cloud("default", "/src.txt")),
            destinationDir = VfsPath.Cloud("default", "/Inbox"),
            policy = ConflictPolicy.OVERWRITE,
        )
        // destination Inbox must exist as folder for child path; TransferEngine writes Inbox/src.txt
        // MemoryCloud mkdirs on write parent. copyWithin copies to /Inbox/src.txt after dest dir child.
        assertThat(cloud.serverCopies).isNotEmpty()
        assertThat(cloud.read("/Inbox/src.txt")).isEqualTo("payload")
        assertThat(cloud.exists("/src.txt")).isTrue()
    }

    @Test
    fun cloudFolderReplaceRefusesBeforeCallingNativeApi() = runTest {
        cloud.mkdirPath("/source/Foo")
        cloud.write("/source/Foo/new.txt", "new")
        cloud.mkdirPath("/dest/Foo")
        cloud.write("/dest/Foo/old.txt", "old")
        for (move in listOf(false, true)) {
            val from = listOf(VfsPath.Cloud("default", "/source/Foo"))
            val to = VfsPath.Cloud("default", "/dest")
            val result = runCatching { if (move) transfer.move(from, to, ConflictPolicy.OVERWRITE) else transfer.copy(from, to, ConflictPolicy.OVERWRITE) }
            assertThat(result.exceptionOrNull()?.message).isEqualTo("cloud_folder_replace_unsupported")
            assertThat(cloud.serverCopies).isEmpty()
            assertThat(cloud.read("/source/Foo/new.txt")).isEqualTo("new")
            assertThat(cloud.read("/dest/Foo/old.txt")).isEqualTo("old")
        }
        transfer.copy(listOf(VfsPath.Cloud("default", "/source/Foo")), VfsPath.Cloud("default", "/dest"), ConflictPolicy.KEEP_BOTH)
        assertThat(cloud.read("/dest/Foo (1)/new.txt")).isEqualTo("new")
    }

    @Test
    fun conflictSkipAndKeepBoth() = runTest {
        File(localRoot, "note.txt").writeText("local")
        cloud.mkdirPath("/Docs")
        cloud.write("/Docs/note.txt", "cloud")

        transfer.copy(
            sources = listOf(VfsPath.Local(File(localRoot, "note.txt").absolutePath)),
            destinationDir = VfsPath.Cloud("default", "/Docs"),
            policy = ConflictPolicy.SKIP,
        )
        assertThat(cloud.read("/Docs/note.txt")).isEqualTo("cloud")

        transfer.copy(
            sources = listOf(VfsPath.Local(File(localRoot, "note.txt").absolutePath)),
            destinationDir = VfsPath.Cloud("default", "/Docs"),
            policy = ConflictPolicy.KEEP_BOTH,
        )
        assertThat(cloud.read("/Docs/note (1).txt")).isEqualTo("local")
    }

    @Test
    fun cloudToLocalOverwriteInterruptedKeepsOriginal() = runTest {
        val destDir = File(localRoot, "inbox").apply { mkdirs() }
        val dest = File(destDir, "note.txt").apply { writeText("keep-original") }
        cloud.write("/note.txt", "replacement-bytes")
        cloud.failDownload = true

        val result = runCatching {
            transfer.copy(
                sources = listOf(VfsPath.Cloud("default", "/note.txt")),
                destinationDir = VfsPath.Local(destDir.absolutePath),
                policy = ConflictPolicy.OVERWRITE,
            )
        }

        assertThat(result.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(dest.exists()).isTrue()
        assertThat(dest.readText()).isEqualTo("keep-original")
        assertThat(SafeLocalReplace.leftoverTemps(destDir)).isEmpty()
        assertThat(cloud.read("/note.txt")).isEqualTo("replacement-bytes")
    }

    @Test
    fun cloudToLocalMoveInterruptedKeepsSourceAndDestination() = runTest {
        val destDir = File(localRoot, "inbox").apply { mkdirs() }
        val dest = File(destDir, "note.txt").apply { writeText("keep-original") }
        cloud.write("/note.txt", "replacement-bytes")
        cloud.failDownload = true

        val result = runCatching {
            transfer.move(
                sources = listOf(VfsPath.Cloud("default", "/note.txt")),
                destinationDir = VfsPath.Local(destDir.absolutePath),
                policy = ConflictPolicy.OVERWRITE,
            )
        }

        assertThat(result.isFailure).isTrue()
        assertThat(dest.readText()).isEqualTo("keep-original")
        assertThat(cloud.exists("/note.txt")).isTrue()
        assertThat(cloud.read("/note.txt")).isEqualTo("replacement-bytes")
        assertThat(SafeLocalReplace.leftoverTemps(destDir)).isEmpty()
    }

    @Test
    fun localToCloudOverwriteUsesServerOverwriteAndNeverDeletesFirst() = runTest {
        val server = MockWebServer()
        server.start()
        val fixture = VerifiedUploadFixture(server).apply { files["disk:/Docs/note.txt"] = "old".toByteArray() }
        server.dispatcher = fixture
        try {
            val engine = LocalFileEngine()
            val yandex = YandexDiskProvider(
                api = YandexDiskApi(tokenProvider = { "token" }, diskBaseUrl = server.url("/").toString().trimEnd('/')),
                cacheDir = tmp.newFolder("yd-cache"),
            )
            val cloudTransfer = TransferEngine(LocalFileSystemProvider(engine), { yandex }, tmp.newFolder("yd-xfer"))
            val source = File(localRoot, "note.txt").apply { writeText("new") }
            cloudTransfer.copy(
                sources = listOf(VfsPath.Local(source.absolutePath)),
                destinationDir = VfsPath.Cloud("default", "/Docs"),
                policy = ConflictPolicy.OVERWRITE,
            )
            assertThat(fixture.requests.filter { it.startsWith("DELETE") }.all { it.contains(".duox-backup-") && it.contains("permanently=false") }).isTrue()
            assertThat(fixture.requests.any { it.contains("/v1/disk/resources/upload") && it.contains("overwrite=false") }).isTrue()
            assertThat(fixture.requests.any { it.contains("/v1/disk/resources/move") && it.contains("overwrite=true") }).isTrue()
            assertThat(fixture.files.getValue("disk:/Docs/note.txt").decodeToString()).isEqualTo("new")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun localToCloudMoveFailedKeepsLocalSource() = runTest {
        val source = File(localRoot, "note.txt").apply { writeText("keep-source") }
        cloud.mkdirPath("/Docs")
        cloud.write("/Docs/note.txt", "remote-old")
        cloud.failUpload = true

        val result = runCatching {
            transfer.move(
                sources = listOf(VfsPath.Local(source.absolutePath)),
                destinationDir = VfsPath.Cloud("default", "/Docs"),
                policy = ConflictPolicy.OVERWRITE,
            )
        }

        assertThat(result.isFailure).isTrue()
        assertThat(source.exists()).isTrue()
        assertThat(source.readText()).isEqualTo("keep-source")
        assertThat(cloud.read("/Docs/note.txt")).isEqualTo("remote-old")
    }
    @Test
    fun acceptedUploadTimeoutDoesNotRemovePhoneSource() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = VerifiedUploadFixture(server).apply {
                uploadCode = 202
                neverFinalize = true
                files["disk:/Docs/note.txt"] = "old".toByteArray()
            }
            server.dispatcher = fixture
            val engine = LocalFileEngine()
            val provider = YandexDiskProvider(
                api = YandexDiskApi(tokenProvider = { "token" }, diskBaseUrl = server.url("/").toString(), sleeper = {}),
                cacheDir = tmp.newFolder("pending-cloud"),
            )
            val xfer = TransferEngine(LocalFileSystemProvider(engine), { provider }, tmp.newFolder("pending-transfer"))
            val source = File(localRoot, "note.txt").apply { writeText("new") }
            val result = runCatching { xfer.move(listOf(VfsPath.Local(source.absolutePath)), VfsPath.Cloud("default", "/Docs"), ConflictPolicy.OVERWRITE) }
            assertThat(result.exceptionOrNull()?.message).isEqualTo("cloud_upload_unverified")
            assertThat(source.readText()).isEqualTo("new")
            assertThat(fixture.files.getValue("disk:/Docs/note.txt").decodeToString()).isEqualTo("old")
        } finally { server.shutdown() }
    }

    @Test
    fun confirmedUploadMoveRemovesSourceOnlyAfterCommit() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val source = File(localRoot, "note.txt").apply { writeText("new") }
            val fixture = VerifiedUploadFixture(server).apply { uploadCode = 202; pendingPolls = 2 }
            server.dispatcher = fixture
            val engine = LocalFileEngine()
            val provider = YandexDiskProvider(
                api = YandexDiskApi(tokenProvider = { "token" }, diskBaseUrl = server.url("/").toString(), sleeper = {
                    check(source.exists()) // During all pending status checks.
                }),
                cacheDir = tmp.newFolder("confirmed-cloud"),
            )
            val xfer = TransferEngine(LocalFileSystemProvider(engine), { provider }, tmp.newFolder("confirmed-transfer"))
            xfer.move(listOf(VfsPath.Local(source.absolutePath)), VfsPath.Cloud("default", "/Docs"), ConflictPolicy.KEEP_BOTH)
            assertThat(source.exists()).isFalse()
            assertThat(fixture.files.getValue("disk:/Docs/note.txt").decodeToString()).isEqualTo("new")
        } finally { server.shutdown() }
    }

    @Test
    fun sourceEditedDuringMoveDoesNotGetDeleted() = runTest {
        val source = File(localRoot, "note.txt").apply { writeText("before") }
        cloud.onUpload = { source.writeText("edited") }
        val result = runCatching { transfer.move(listOf(VfsPath.Local(source.absolutePath)), VfsPath.Cloud("default", "/"), ConflictPolicy.OVERWRITE) }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("transfer_source_changed")
        assertThat(source.readText()).isEqualTo("edited")
        assertThat(cloud.read("/note.txt")).isEqualTo("before")
    }

    @Test
    fun addedFileDuringFolderCopyPreventsRecursiveSourceRemoval() = runTest {
        val folder = File(localRoot, "Album").apply { mkdir() }
        val first = File(folder, "a.txt").apply { writeText("before") }
        cloud.onUpload = { File(folder, "new.txt").writeText("not copied") }
        val result = runCatching { transfer.move(listOf(VfsPath.Local(folder.absolutePath)), VfsPath.Cloud("default", "/"), ConflictPolicy.OVERWRITE) }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("transfer_source_changed")
        assertThat(first.readText()).isEqualTo("before")
        assertThat(File(folder, "new.txt").readText()).isEqualTo("not copied")
    }

    @Test
    fun cancellingAfterUploadingDoesNotRemoveSource() = runTest {
        val source = File(localRoot, "note.txt").apply { writeText("before") }
        var cancelled = false
        cloud.onUpload = { cancelled = true }
        val result = runCatching { transfer.move(listOf(VfsPath.Local(source.absolutePath)), VfsPath.Cloud("default", "/"), ConflictPolicy.OVERWRITE, cancelled = { cancelled }) }
        assertThat(result.isFailure).isTrue()
        assertThat(source.readText()).isEqualTo("before")
    }

    @Test
    fun cloudFileCannotReplaceLocalDirectory() = runTest {
        cloud.write("/note.txt", "new")
        val dest = File(localRoot, "note.txt").apply { mkdir() }
        val existing = File(dest, "keep.txt").apply { writeText("old") }
        val result = runCatching { transfer.move(listOf(VfsPath.Cloud("default", "/note.txt")), VfsPath.Local(localRoot.absolutePath), ConflictPolicy.OVERWRITE) }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("transfer_type_conflict")
        assertThat(existing.readText()).isEqualTo("old")
        assertThat(cloud.read("/note.txt")).isEqualTo("new")
    }

}

private class MemoryCloudProvider : FileSystemProvider {
    override val id: String = "memory"
    private val files = mutableMapOf<String, ByteArray>()
    private val dirs = mutableSetOf("/")
    val serverCopies = mutableListOf<Pair<String, String>>()
    var failDownload: Boolean = false
    var failUpload: Boolean = false
    var onUpload: () -> Unit = {}

    fun write(path: String, text: String) {
        mkdirPath(path.substringBeforeLast('/', "/").ifBlank { "/" })
        files[norm(path)] = text.toByteArray()
    }

    fun read(path: String): String = files.getValue(norm(path)).decodeToString()
    fun exists(path: String): Boolean = norm(path) in files || norm(path) in dirs
    fun mkdirPath(path: String) {
        var current = ""
        norm(path).split('/').filter { it.isNotBlank() }.forEach { part ->
            current += "/$part"
            dirs += current
        }
        dirs += "/"
    }

    override suspend fun list(path: VfsPath): List<FileItem> {
        val prefix = cloudPath(path).let { if (it == "/") "/" else "$it/" }
        val names = linkedSetOf<String>()
        (files.keys + dirs).forEach { candidate ->
            if (candidate == cloudPath(path) || candidate == "/") return@forEach
            if (cloudPath(path) == "/" && candidate.count { it == '/' } == 1) {
                names += candidate.trim('/')
            } else if (candidate.startsWith(prefix)) {
                names += candidate.removePrefix(prefix).substringBefore('/')
            }
        }
        return names.filter { it.isNotBlank() }.map { name ->
            val child = if (cloudPath(path) == "/") "/$name" else "${cloudPath(path)}/$name"
            val directory = child in dirs
            FileItem(
                path = VfsPath.Cloud("default", child).displayPath,
                name = name,
                isDirectory = directory,
                size = if (directory) 0L else files[child]?.size?.toLong() ?: 0L,
                lastModified = 0L,
                isHidden = name.startsWith("."),
                extension = "",
                canRead = true,
                canWrite = true,
                isArchive = false,
                mimeType = "application/octet-stream",
            )
        }
    }

    override suspend fun stat(path: VfsPath): FileItem? {
        val cloud = cloudPath(path)
        if (cloud !in files && cloud !in dirs) return null
        val directory = cloud in dirs && cloud !in files
        return FileItem(
            path = path.displayPath,
            name = path.name,
            isDirectory = directory,
            size = files[cloud]?.size?.toLong() ?: 0L,
            lastModified = 0L,
            isHidden = false,
            extension = "",
            canRead = true,
            canWrite = true,
            isArchive = false,
            mimeType = "application/octet-stream",
        )
    }

    override suspend fun openRead(path: VfsPath): InputStream = ByteArrayInputStream(files.getValue(cloudPath(path)))

    override suspend fun openWrite(path: VfsPath, sizeHint: Long): OutputStream {
        val target = cloudPath(path)
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                mkdirPath(target.substringBeforeLast('/', "/").ifBlank { "/" })
                files[target] = toByteArray()
            }
        }
    }

    override suspend fun mkdir(path: VfsPath) = mkdirPath(cloudPath(path))

    override suspend fun delete(path: VfsPath) {
        val cloud = cloudPath(path)
        files.keys.filter { it == cloud || it.startsWith("$cloud/") }.toList().forEach { files.remove(it) }
        dirs.filter { it == cloud || it.startsWith("$cloud/") }.toList().forEach { dirs.remove(it) }
    }

    override suspend fun rename(path: VfsPath, newName: String): VfsPath {
        val from = cloudPath(path)
        val parent = from.substringBeforeLast('/', "/").ifBlank { "/" }
        val to = if (parent == "/") "/$newName" else "$parent/$newName"
        files[from]?.let {
            files.remove(from)
            files[to] = it
        }
        return VfsPath.Cloud("default", to)
    }

    override suspend fun copyWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, cancelled: () -> Boolean): Boolean {
        val source = cloudPath(from)
        val dest = cloudPath(to)
        serverCopies += source to dest
        mkdirPath(dest.substringBeforeLast('/', "/").ifBlank { "/" })
        files[source]?.let { files[dest] = it.copyOf() }
        if (source in dirs) {
            mkdirPath(dest)
            files.filterKeys { it.startsWith("$source/") }.forEach { (key, value) ->
                files[dest + key.removePrefix(source)] = value.copyOf()
            }
        }
        return true
    }

    override suspend fun moveWithin(from: VfsPath, to: VfsPath, overwrite: Boolean, cancelled: () -> Boolean): Boolean {
        copyWithin(from, to, overwrite, cancelled)
        delete(from)
        return true
    }

    override suspend fun downloadTo(path: VfsPath, destination: File, cancelled: () -> Boolean, progress: ByteProgress) {
        destination.parentFile?.mkdirs()
        val bytes = files.getValue(cloudPath(path))
        if (failDownload) {
            destination.writeBytes(bytes.copyOf(bytes.size.coerceAtMost(2)))
            throw IOException("network dropped")
        }
        destination.writeBytes(bytes)
        progress.onBytes(destination.length(), destination.length())
    }

    override suspend fun uploadFrom(source: File, path: VfsPath, cancelled: () -> Boolean, progress: ByteProgress, overwrite: Boolean) {
        if (failUpload) throw IOException("upload failed")
        check(overwrite || !exists(cloudPath(path)))
        write(cloudPath(path), source.readText())
        onUpload()
        progress.onBytes(source.length(), source.length())
    }

    private fun cloudPath(path: VfsPath): String = (path as VfsPath.Cloud).normalizedPath
    private fun norm(path: String): String = VfsPath.normalizeCloudPath(path)
}
