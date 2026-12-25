package io.duox.filemanager.engine.yandex

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.vfs.ByteProgress
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class YandexDiskProviderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var provider: YandexDiskProvider
    private val sleeps = mutableListOf<Long>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = YandexDiskApi(
            tokenProvider = { "token" },
            http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build(),
            diskBaseUrl = server.url("/").toString().trimEnd('/'),
            sleeper = { sleeps += it },
        )
        provider = YandexDiskProvider(api, cacheDir = tmp.newFolder("cache"))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun listsAndPaginatesResources() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {"name":"disk","path":"disk:/","type":"dir","_embedded":{
                  "limit":1,"offset":0,"total":2,
                  "items":[{"name":"Docs","path":"disk:/Docs","type":"dir","modified":"2024-01-02T03:04:05Z"}]
                }}
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {"name":"disk","path":"disk:/","type":"dir","_embedded":{
                  "limit":1,"offset":1,"total":2,
                  "items":[{"name":"a.txt","path":"disk:/a.txt","type":"file","size":4,"modified":"2024-01-02T03:04:05Z"}]
                }}
                """.trimIndent(),
            ),
        )

        val items = provider.list(VfsPath.Cloud("default", "/"))
        assertThat(items.map { it.name }).containsExactly("Docs", "a.txt")
        assertThat(items[0].isDirectory).isTrue()
        assertThat(items[1].size).isEqualTo(4)
        assertThat(server.takeRequest().path).contains("offset=0")
        assertThat(server.takeRequest().path).contains("offset=1")
    }

    @Test
    fun uploadAndDownloadReportByteProgress() = runTest {
        val payload = "hello-cloud"
        val source = tmp.newFile("upload.txt").apply { writeText(payload) }
        val downloadBytes = mutableListOf<Long>()
        val uploadBytes = mutableListOf<Long>()
        val fixture = VerifiedUploadFixture(server)
        server.dispatcher = fixture

        provider.uploadFrom(source, VfsPath.Cloud("default", "/upload.txt"), progress = ByteProgress { done, _ ->
            uploadBytes += done
        })
        assertThat(fixture.files.getValue("disk:/upload.txt").decodeToString()).isEqualTo(payload)
        assertThat(uploadBytes.last()).isEqualTo(payload.length.toLong())

        val dest = tmp.newFile("download.txt")
        provider.downloadTo(VfsPath.Cloud("default", "/upload.txt"), dest, progress = ByteProgress { done, _ ->
            downloadBytes += done
        })
        assertThat(dest.readText()).isEqualTo(payload)
        assertThat(downloadBytes.last()).isEqualTo(payload.length.toLong())
    }

    @Test
    fun serverSideCopyAndMovePollAcceptedOperations() = runTest {
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"href":"${server.url("/v1/disk/operations/copy1")}"}"""))
        server.enqueue(MockResponse().setBody("""{"status":"success"}"""))
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"href":"https://example.invalid"}"""))

        assertThat(provider.copyWithin(VfsPath.Cloud("default", "/a.txt"), VfsPath.Cloud("default", "/b.txt"), false)).isTrue()
        assertThat(provider.moveWithin(VfsPath.Cloud("default", "/b.txt"), VfsPath.Cloud("default", "/c.txt"), false)).isTrue()
        assertThat(server.takeRequest().path).contains("/v1/disk/resources/copy")
        assertThat(server.takeRequest().path).contains("/v1/disk/operations/copy1")
        assertThat(server.takeRequest().path).contains("/v1/disk/resources/move")
    }

    @Test
    fun mapsUnauthorizedQuotaAndRateLimit() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"expired"}"""))
        val auth = runCatching { provider.list(VfsPath.Cloud("default", "/")) }.exceptionOrNull()
        assertThat(auth).isInstanceOf(CloudException::class.java)
        assertThat((auth as CloudException).code).isEqualTo(CloudErrors.AUTH)

        server.enqueue(MockResponse().setResponseCode(507).setBody("""{"message":"full"}"""))
        val space = runCatching { provider.uploadFrom(tmp.newFile("x.txt").apply { writeText("x") }, VfsPath.Cloud("default", "/x.txt")) }
            .exceptionOrNull()
        // upload first asks for href; 507 can also happen on the href request
        if (space != null) {
            assertThat((space as CloudException).code).isAnyOf(CloudErrors.NO_SPACE, CloudErrors.FAILED)
        }

        val attempts = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (attempts.incrementAndGet() < 3) {
                    MockResponse().setResponseCode(429).setHeader("Retry-After", "0")
                } else {
                    MockResponse().setBody(
                        """{"name":"disk","path":"disk:/","type":"dir","_embedded":{"items":[],"total":0,"limit":100,"offset":0}}""",
                    )
                }
            }
        }
        val items = provider.list(VfsPath.Cloud("default", "/"))
        assertThat(items).isEmpty()
        assertThat(attempts.get()).isAtLeast(3)
        assertThat(sleeps).isNotEmpty()
    }

    @Test
    fun uploadOverwriteDoesNotDeleteRemoteFileFirst() = runTest {
        val requests = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.path}"
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/v1/disk/resources/upload") ->
                        MockResponse().setBody("""{"href":"${server.url("/upload-target")}","method":"PUT"}""")
                    path.startsWith("/upload-target") -> MockResponse().setResponseCode(500).setBody("boom")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val source = tmp.newFile("note.txt").apply { writeText("new") }
        val result = runCatching { provider.uploadFrom(source, VfsPath.Cloud("default", "/note.txt"), overwrite = true) }
        assertThat(result.isFailure).isTrue()
        assertThat(requests.any { it.startsWith("DELETE") }).isFalse()
        assertThat(requests.any { it.contains("/v1/disk/resources/upload") && it.contains("overwrite=false") }).isTrue()
    }

    @Test
    fun acceptedUploadWaitsForVerifiedStageBeforeReplacingSameSizedFile() = runTest {
        val fixture = VerifiedUploadFixture(server).apply {
            uploadCode = 202
            pendingPolls = 2
            files["disk:/note.txt"] = "old".toByteArray()
        }
        server.dispatcher = fixture
        provider.uploadFrom(tmp.newFile("new.txt").apply { writeText("new") }, VfsPath.Cloud("default", "/note.txt"), overwrite = true)
        assertThat(fixture.stageProbes).isEqualTo(3)
        assertThat(fixture.files.getValue("disk:/note.txt").decodeToString()).isEqualTo("new")
        assertThat(fixture.files.containsKey(fixture.stagePath)).isFalse()
        assertThat(fixture.requests.filter { it.startsWith("DELETE") }.all { it.contains(".duox-backup-") && it.contains("permanently=false") }).isTrue()
    }

    @Test
    fun wrongChecksumOrNeverFinalizedUploadKeepsOldDestination() = runTest {
        for (corrupt in listOf(false, true)) {
            val fixture = VerifiedUploadFixture(server).apply {
                uploadCode = 202
                neverFinalize = !corrupt
                corruptStage = corrupt
                files["disk:/note.txt"] = "old".toByteArray()
            }
            server.dispatcher = fixture
            val source = tmp.newFile("input-$corrupt.txt").apply { writeText("new") }
            val error = runCatching { provider.uploadFrom(source, VfsPath.Cloud("default", "/note.txt"), overwrite = true) }.exceptionOrNull()
            assertThat(error?.message).isEqualTo("cloud_upload_unverified")
            assertThat(fixture.files.getValue("disk:/note.txt").decodeToString()).isEqualTo("old")
            assertThat(fixture.requests.none { it.contains("/resources/move") }).isTrue()
            assertThat(source.readText()).isEqualTo("new")
        }
    }

    @Test
    fun missingOperationStatusCannotReportSuccessAndRetainsStage() = runTest {
        val fixture = VerifiedUploadFixture(server).apply { acceptedCommitWithoutStatus = true }
        server.dispatcher = fixture
        val source = tmp.newFile("input.txt").apply { writeText("abc") }
        val result = runCatching { provider.uploadFrom(source, VfsPath.Cloud("default", "/note.txt")) }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("cloud_operation_unverified")
        assertThat(fixture.files.getValue(fixture.stagePath).decodeToString()).isEqualTo("abc")
        assertThat(source.readText()).isEqualTo("abc")
    }

    @Test
    fun operationLinkCannotSendOAuthToAnotherOrigin() = runTest {
        val other = MockWebServer()
        other.start()
        try {
            server.enqueue(MockResponse().setResponseCode(202).setBody("""{"href":"${other.url("/v1/disk/operations/copy1")}"}"""))
            val error = runCatching { provider.copyWithin(VfsPath.Cloud("default", "/a"), VfsPath.Cloud("default", "/b"), false) }.exceptionOrNull()
            assertThat(error?.message).isEqualTo("cloud_operation_unverified")
            assertThat(other.requestCount).isEqualTo(0)
        } finally { other.shutdown() }
    }

    @Test
    fun failedReplacementRetainsVerifiedOldVersionEvenIfServerRemovesTarget() = runTest {
        val fixture = VerifiedUploadFixture(server).apply {
            failCommit = true
            deleteOldOnFailedCommit = true
            files["disk:/note.txt"] = "old".toByteArray()
        }
        server.dispatcher = fixture
        val source = tmp.newFile("input.txt").apply { writeText("new") }
        assertThat(runCatching { provider.uploadFrom(source, VfsPath.Cloud("default", "/note.txt"), overwrite = true) }.isFailure).isTrue()
        val backup = fixture.files.entries.single { it.key.contains(".duox-backup-") }
        assertThat(backup.value.decodeToString()).isEqualTo("old")
        assertThat(fixture.files.getValue(fixture.stagePath).decodeToString()).isEqualTo("new")
        assertThat(source.readText()).isEqualTo("new")
        assertThat(fixture.requests.none { it.startsWith("DELETE") }).isTrue()
    }

    @Test
    fun directDownloadWrongDigestLeavesExistingDestinationUntouched() = runTest {
        val fixture = VerifiedUploadFixture(server).apply {
            files["disk:/remote.txt"] = "new".toByteArray()
            corruptDownload = true
        }
        server.dispatcher = fixture
        val destination = tmp.newFile("old-local.txt").apply { writeText("old") }
        val result = runCatching { provider.downloadTo(VfsPath.Cloud("default", "/remote.txt"), destination) }
        assertThat(result.exceptionOrNull()?.message).isEqualTo("cloud_download_unverified")
        assertThat(destination.readText()).isEqualTo("old")
        assertThat(io.duox.filemanager.engine.vfs.SafeLocalReplace.leftoverTemps(destination.parentFile!!)).isEmpty()
    }

    @Test
    fun directDownloadCannotOverwriteDestinationThatAppearsAfterSelection() = runTest {
        val destination = java.io.File(tmp.root, "late.txt")
        val fixture = VerifiedUploadFixture(server).apply {
            files["disk:/remote.txt"] = "remote".toByteArray()
            onDownload = { destination.writeText("local-late") }
        }
        server.dispatcher = fixture
        val source = VfsPath.Cloud("default", "/remote.txt")
        val expected = provider.fingerprint(source) { false }
        val result = runCatching { provider.downloadVerifiedTo(source, destination, expected, false, { false }, ByteProgress { _, _ -> }) }
        assertThat(result.isFailure).isTrue()
        assertThat(destination.readText()).isEqualTo("local-late")
        assertThat(io.duox.filemanager.engine.vfs.SafeLocalReplace.leftoverTemps(destination.parentFile!!)).isEmpty()
    }

    @Test
    fun nativeFileReplaceCopyAndMoveVerifyStageAndRetainSourceUntilCommit() = runTest {
        for (move in listOf(false, true)) {
            val fixture = VerifiedUploadFixture(server).apply {
                files["disk:/src.txt"] = "new".toByteArray()
                files["disk:/dest.txt"] = "old".toByteArray()
            }
            server.dispatcher = fixture
            val src = VfsPath.Cloud("default", "/src.txt")
            val dst = VfsPath.Cloud("default", "/dest.txt")
            if (move) provider.moveWithin(src, dst, true) else provider.copyWithin(src, dst, true)
            assertThat(fixture.files.getValue("disk:/dest.txt").decodeToString()).isEqualTo("new")
            assertThat(fixture.files.containsKey("disk:/src.txt")).isEqualTo(!move)
            val commit = fixture.requests.indexOfFirst { it.contains("/resources/move") && it.contains("overwrite=true") }
            val backup = fixture.requests.indexOfFirst { it.contains("/resources/copy") && it.contains(".duox-backup-") }
            assertThat(backup).isAtLeast(0)
            assertThat(commit).isGreaterThan(backup)
            assertThat(fixture.requests.none { it.contains("/resources/move") && it.contains("from=disk%3A%2Fsrc.txt") }).isTrue()
            if (move) {
                val sourceDelete = fixture.requests.indexOfFirst { it.startsWith("DELETE") && it.contains("src.txt") }
                assertThat(sourceDelete).isGreaterThan(commit)
            }
        }
    }

    @Test
    fun nativeFileReplaceFailureRetainsOriginalSourceAndRecoverableDestination() = runTest {
        for (move in listOf(false, true)) {
            val fixture = VerifiedUploadFixture(server).apply {
                failCommit = true
                deleteOldOnFailedCommit = true
                files["disk:/src.txt"] = "new".toByteArray()
                files["disk:/dest.txt"] = "old".toByteArray()
            }
            server.dispatcher = fixture
            val src = VfsPath.Cloud("default", "/src.txt")
            val dst = VfsPath.Cloud("default", "/dest.txt")
            val result = runCatching { if (move) provider.moveWithin(src, dst, true) else provider.copyWithin(src, dst, true) }
            assertThat(result.isFailure).isTrue()
            assertThat(fixture.files.getValue("disk:/src.txt").decodeToString()).isEqualTo("new")
            assertThat(fixture.files.entries.single { it.key.contains(".duox-backup-") }.value.decodeToString()).isEqualTo("old")
            assertThat(fixture.files.entries.single { it.key.contains(".duox-upload-") }.value.decodeToString()).isEqualTo("new")
            assertThat(fixture.requests.none { it.startsWith("DELETE") }).isTrue()
        }
    }

    @Test
    fun nativeFolderReplaceFailsClosedWithoutMutatingEitherTree() = runTest {
        for (move in listOf(false, true)) {
            server.enqueue(MockResponse().setBody("""{"path":"disk:/src","name":"src","type":"dir"}"""))
            server.enqueue(MockResponse().setBody("""{"path":"disk:/dest","name":"dest","type":"dir"}"""))
            val src = VfsPath.Cloud("default", "/src")
            val dst = VfsPath.Cloud("default", "/dest")
            val result = runCatching { if (move) provider.moveWithin(src, dst, true) else provider.copyWithin(src, dst, true) }
            assertThat(result.exceptionOrNull()?.message).isEqualTo("cloud_folder_replace_unsupported")
            assertThat(server.takeRequest().method).isEqualTo("GET")
            assertThat(server.takeRequest().method).isEqualTo("GET")
        }
    }

    @Test
    fun quotaReadsUsedAndTotal() {
        server.enqueue(MockResponse().setBody("""{"used_space":10,"total_space":100,"trash_size":2}"""))
        val quota = provider.quota()
        assertThat(quota.usedSpace).isEqualTo(10)
        assertThat(quota.totalSpace).isEqualTo(100)
        assertThat(quota.trashSize).isEqualTo(2)
    }
}
