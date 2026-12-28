package io.duox.filemanager.engine.yandex

import io.duox.filemanager.engine.vfs.ContentFingerprint
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.io.ByteArrayInputStream

/** Fake Disk with separate accepted, visible, and committed states. Never touches a real account. */
internal class VerifiedUploadFixture(private val server: MockWebServer) : Dispatcher() {
    val files = mutableMapOf<String, ByteArray>()
    val requests = mutableListOf<String>()
    var uploadCode = 201
    var pendingPolls = 0
    var neverFinalize = false
    var corruptStage = false
    var corruptDownload = false
    var onDownload: () -> Unit = {}
    var failCommit = false
    var deleteOldOnFailedCommit = false
    var acceptedCommitWithoutStatus = false
    var onPut: () -> Unit = {}
    var stageProbes = 0
    var uploaded: ByteArray? = null
    var stagePath = ""
    private var downloadPath = ""

    override fun dispatch(request: RecordedRequest): MockResponse {
        requests += "${request.method} ${request.path}"
        val url = request.requestUrl ?: return MockResponse().setResponseCode(400)
        val path = url.queryParameter("path").orEmpty()
        return when (url.encodedPath) {
            "/v1/disk/resources/upload" -> {
                stagePath = path
                MockResponse().setBody("""{"href":"${server.url("/upload-target")}","method":"PUT"}""")
            }
            "/upload-target" -> {
                uploaded = request.body.readByteArray()
                onPut()
                MockResponse().setResponseCode(uploadCode)
            }
            "/v1/disk/resources" -> {
                if (path == stagePath && uploaded != null && path !in files) {
                    stageProbes++
                    if (!neverFinalize && stageProbes > pendingPolls) {
                        val data = uploaded!!.copyOf()
                        if (corruptStage && data.isNotEmpty()) data[0] = (data[0].toInt() xor 1).toByte()
                        files[path] = data
                    }
                }
                if (request.method == "DELETE") { files.remove(path); return MockResponse().setResponseCode(204) }
                val bytes = files[path] ?: return MockResponse().setResponseCode(404)
                val sig = ContentFingerprint.read(ByteArrayInputStream(bytes)) { false }
                MockResponse().setBody("""{"path":"$path","name":"${path.substringAfterLast('/')}","type":"file","size":${sig.size},"md5":"${sig.md5}"}""")
            }
            "/v1/disk/resources/copy" -> {
                val from = url.queryParameter("from").orEmpty()
                val bytes = files[from] ?: return MockResponse().setResponseCode(404)
                if (path in files && url.queryParameter("overwrite") != "true") return MockResponse().setResponseCode(409)
                files[path] = bytes.copyOf()
                MockResponse().setResponseCode(201)
            }
            "/v1/disk/resources/move" -> {
                val from = url.queryParameter("from").orEmpty()
                if (failCommit) {
                    if (deleteOldOnFailedCommit) files.remove(path)
                    return MockResponse().setResponseCode(500)
                }
                if (acceptedCommitWithoutStatus) return MockResponse().setResponseCode(202)
                val bytes = files[from] ?: return MockResponse().setResponseCode(404)
                if (path in files && url.queryParameter("overwrite") != "true") return MockResponse().setResponseCode(409)
                files[path] = bytes
                files.remove(from)
                uploaded = null
                MockResponse().setResponseCode(201)
            }
            "/v1/disk/resources/download" -> {
                downloadPath = path
                MockResponse().setBody("""{"href":"${server.url("/download-target")}","method":"GET"}""")
            }
            "/download-target" -> {
                val bytes = files[downloadPath]?.copyOf() ?: return MockResponse().setResponseCode(404)
                if (corruptDownload && bytes.isNotEmpty()) bytes[0] = (bytes[0].toInt() xor 1).toByte()
                onDownload()
                MockResponse().setBody(okio.Buffer().write(bytes))
            }
            else -> MockResponse().setResponseCode(404)
        }
    }
}
