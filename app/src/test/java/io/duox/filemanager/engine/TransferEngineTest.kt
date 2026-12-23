package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.FileSystemProvider
import io.duox.filemanager.engine.vfs.LocalFileSystemProvider
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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
            localEngine = engine,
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
}

private class MemoryCloudProvider : FileSystemProvider {
    override val id: String = "memory"
    private val files = mutableMapOf<String, ByteArray>()
    private val dirs = mutableSetOf("/")
    val serverCopies = mutableListOf<Pair<String, String>>()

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

    override suspend fun copyWithin(from: VfsPath, to: VfsPath, overwrite: Boolean): Boolean {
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

    override suspend fun moveWithin(from: VfsPath, to: VfsPath, overwrite: Boolean): Boolean {
        copyWithin(from, to, overwrite)
        delete(from)
        return true
    }

    override suspend fun downloadTo(path: VfsPath, destination: File, cancelled: () -> Boolean, progress: ByteProgress) {
        destination.parentFile?.mkdirs()
        destination.writeBytes(files.getValue(cloudPath(path)))
        progress.onBytes(destination.length(), destination.length())
    }

    override suspend fun uploadFrom(source: File, path: VfsPath, cancelled: () -> Boolean, progress: ByteProgress) {
        write(cloudPath(path), source.readText())
        progress.onBytes(source.length(), source.length())
    }

    private fun cloudPath(path: VfsPath): String = (path as VfsPath.Cloud).normalizedPath
    private fun norm(path: String): String = VfsPath.normalizeCloudPath(path)
}
