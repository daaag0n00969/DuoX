package io.duox.filemanager.engine.yandex

import io.duox.filemanager.domain.model.CloudQuota
import io.duox.filemanager.engine.vfs.ByteProgress
import io.duox.filemanager.engine.vfs.ContentFingerprint
import io.duox.filemanager.engine.vfs.SafeLocalReplace
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

class YandexDiskApi(
    private val tokenProvider: () -> String?,
    private val http: OkHttpClient = defaultClient(),
    diskBaseUrl: String = "https://cloud-api.yandex.net",
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val diskRoot = diskBaseUrl.trimEnd('/').toHttpUrl()
    private val apiHttp = http.newBuilder().followRedirects(false).build()
    private val signedDownloadHttp = http.newBuilder().followSslRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun quota(): CloudQuota {
        val dto = getJson(diskUrl("/v1/disk/"), DiskInfoDto.serializer())
        return CloudQuota(dto.usedSpace, dto.totalSpace, dto.trashSize)
    }

    fun stat(path: String): ResourceDto? {
        return try {
            getJson(resourceUrl("/v1/disk/resources", path), ResourceDto.serializer())
        } catch (error: CloudException) {
            if (error.code == CloudErrors.NOT_FOUND) null else throw error
        }
    }

    fun listAll(path: String, pageSize: Int = 100): List<ResourceDto> {
        val items = mutableListOf<ResourceDto>()
        var offset = 0
        var expectedTotal: Int? = null
        while (true) {
            val url = resourceUrl("/v1/disk/resources", path).newBuilder()
                .addQueryParameter("limit", pageSize.toString())
                .addQueryParameter("offset", offset.toString())
                .build()
            val dto = getJson(url, ResourceDto.serializer())
            val embedded = dto.embedded ?: error("transfer_source_changed")
            val page = embedded.items
            if (expectedTotal != null && expectedTotal != embedded.total) error("transfer_source_changed")
            expectedTotal = embedded.total
            if (embedded.offset != offset || (page.isEmpty() && offset < embedded.total)) error("transfer_source_changed")
            items += page
            offset += page.size
            if (offset > embedded.total) error("transfer_source_changed")
            if (offset == embedded.total) break
        }
        if (items.map { it.path }.toSet().size != items.size) error("transfer_source_changed")
        return items
    }


    fun mkdir(path: String) {
        val request = authorized(
            Request.Builder().url(resourceUrl("/v1/disk/resources", path)).put(EMPTY_BODY),
        )
        val response = execute(request, allow = setOf(201, 409))
        if (response.code == 409 && stat(path)?.type != "dir") error("transfer_type_conflict")
    }

    fun delete(path: String, permanently: Boolean = false) {
        val url = resourceUrl("/v1/disk/resources", path).newBuilder()
            .addQueryParameter("permanently", permanently.toString())
            .build()
        val request = authorized(Request.Builder().url(url).delete())
        val response = execute(request, allow = setOf(202, 204))
        if (response.code == 202) {
            pollHref(response.href)
        }
    }

    fun copy(from: String, to: String, overwrite: Boolean) {
        linkOp("/v1/disk/resources/copy", from, to, overwrite)
    }

    fun move(from: String, to: String, overwrite: Boolean) {
        linkOp("/v1/disk/resources/move", from, to, overwrite)
    }

    /** Same-account Replace is a verified server-side copy, not a destructive native move.
     * Keep the original source until the staged replacement and its final destination match.
     * Never attempt automatic destructive rollback of ambiguous remote state. */
    internal fun replaceWithin(from: String, to: String, removeSource: Boolean, cancelled: () -> Boolean) {
        if (cancelled()) throw InterruptedException("cancelled")
        val source = stat(from) ?: error("transfer_source_changed")
        val old = stat(to)
        if (source.type == "dir" || old?.type == "dir") error("cloud_folder_replace_unsupported")
        val expected = fingerprint(from) ?: error("cloud_download_unverified")
        val prior = if (old != null) fingerprint(to) ?: error("cloud_upload_unverified") else null
        val parent = to.substringBeforeLast('/', "").trimEnd('/')
        val stage = "$parent/.duox-upload-${UUID.randomUUID()}"
        if (cancelled()) throw InterruptedException("cancelled")
        copy(from, stage, overwrite = false)
        awaitContent(stage, expected, cancelled)
        val stillOld = fingerprint(to)
        check(if (prior == null) stat(to) == null else stillOld?.matches(prior) == true) { "transfer_target_changed" }
        commitVerifiedStage(stage, to, expected, overwrite = prior != null, cancelled = cancelled, requiredPrior = prior)
        if (removeSource) {
            if (cancelled()) throw InterruptedException("cancelled")
            check(fingerprint(to)?.matches(expected) == true) { "cloud_upload_unverified" }
            check(fingerprint(from)?.matches(expected) == true) { "transfer_source_changed" }
            if (cancelled()) throw InterruptedException("cancelled")
            delete(from, permanently = false)
        }
    }

    fun upload(
        path: String,
        source: File,
        overwrite: Boolean,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        // A unique sibling prevents the existing destination being mistaken for our upload
        // (including equal-size old content). Only a verified stage may replace the target.
        val expected = ContentFingerprint.read(source, cancelled)
        val parent = path.substringBeforeLast('/', "").trimEnd('/')
        val staging = "$parent/.duox-upload-${UUID.randomUUID()}"
        val url = resourceUrl("/v1/disk/resources/upload", staging).newBuilder()
            .addQueryParameter("overwrite", "false")
            .build()
        val link = getJson(url, LinkDto.serializer())
        val body = ProgressFileBody(source, cancelled, progress)
        val request = Request.Builder().url(signedUrl(link, "PUT")).put(body).build()
        executeAbsolute(request, allow = setOf(201, 202), cancelled = cancelled)
        awaitContent(staging, expected, cancelled)
        if (cancelled()) throw InterruptedException("cancelled")
        commitVerifiedStage(staging, path, expected, overwrite, cancelled)
    }

    private fun commitVerifiedStage(
        staging: String,
        path: String,
        expected: ContentFingerprint,
        overwrite: Boolean,
        cancelled: () -> Boolean,
        requiredPrior: ContentFingerprint? = null,
    ) {
        val prior = stat(path)
        if (requiredPrior != null) {
            check(prior != null && samePath(prior.path, path) && prior.fingerprint()?.matches(requiredPrior) == true) { "transfer_target_changed" }
        }
        check(prior == null || overwrite) { "transfer_target_changed" }
        val backup = if (prior != null) {
            // Yandex documents overwrite as deletion/replacement, not as an atomic exchange.
            // Make a verified server-side copy of the old file before committing the new one.
            check(prior.type == "file") { "transfer_type_conflict" }
            val original = prior.fingerprint() ?: error("cloud_upload_unverified")
            val pathParent = path.substringBeforeLast('/', "").trimEnd('/')
            val recovery = "$pathParent/.duox-backup-${UUID.randomUUID()}"
            if (cancelled()) throw InterruptedException("cancelled")
            copy(path, recovery, overwrite = false)
            awaitContent(recovery, original, cancelled)
            check(fingerprint(path)?.matches(original) == true) { "transfer_target_changed" }
            recovery
        } else null
        if (cancelled()) throw InterruptedException("cancelled")
        // If commit is ambiguous, retain both recovery and staged objects where they exist.
        // No destructive cleanup is attempted before the final content is confirmed.
        move(staging, path, overwrite = backup != null)
        awaitContent(path, expected, cancelled)
        if (backup != null && !cancelled()) {
            // Trash rather than permanently delete the prior version. Failure to clean up
            // is not failure of the verified write, and the recoverable backup remains.
            runCatching { delete(backup, permanently = false) }
        }
    }

    internal fun fingerprint(path: String): ContentFingerprint? = stat(path)?.let { resource ->
        if (resource.type != "file" || resource.size < 0 || !samePath(resource.path, path)) null
        else resource.fingerprint()
    }

    private fun awaitContent(path: String, expected: ContentFingerprint, cancelled: () -> Boolean) {
        repeat(30) { attempt ->
            if (cancelled()) throw InterruptedException("cancelled")
            if (fingerprint(path)?.matches(expected) == true) return
            if (attempt < 29) sleeper(1_000)
        }
        throw CloudException(CloudErrors.FAILED, "cloud_upload_unverified")
    }

    private fun samePath(actual: String, expected: String): Boolean =
        actual.isNotBlank() && YandexPaths.toDiskPath(actual) == YandexPaths.toDiskPath(expected)


    fun download(
        path: String,
        destination: File,
        expected: ContentFingerprint,
        overwrite: Boolean,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        val link = getJson(resourceUrl("/v1/disk/resources/download", path), LinkDto.serializer())
        val request = Request.Builder().url(signedUrl(link, "GET")).get().build()
        val call = signedDownloadHttp.newCall(request)
        try {
            call.execute().use { response ->
                if (response.code != 200) {
                    throw CloudErrors.fromHttp(response.code, response.body?.string().orEmpty())
                }
                val body = response.body ?: throw CloudException(CloudErrors.FAILED)
                val total = body.contentLength()
                if (total >= 0L && total != expected.size) error("cloud_download_unverified")
                var done = 0L
                body.byteStream().use { input ->
                    SafeLocalReplace.write(destination, expected.size, overwrite, expected, cancelled) { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            if (cancelled()) {
                                call.cancel()
                                throw InterruptedException("cancelled")
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            done += read
                            progress.onBytes(done, total)
                        }
                        if (cancelled()) throw InterruptedException("cancelled")
                    }
                }
            }
        } catch (error: Exception) {
            if (cancelled() || error is InterruptedException) throw InterruptedException("cancelled")
            if (error.message in setOf("size_mismatch", "transfer_source_changed", "cloud_download_unverified")) {
                throw CloudException(CloudErrors.FAILED, "cloud_download_unverified", error)
            }
            throw CloudErrors.fromThrowable(error)
        }
    }

    private fun linkOp(endpoint: String, from: String, to: String, overwrite: Boolean) {
        val url = diskRoot.newBuilder()
            .encodedPath(endpoint)
            .addQueryParameter("from", YandexPaths.toDiskPath(from))
            .addQueryParameter("path", YandexPaths.toDiskPath(to))
            .addQueryParameter("overwrite", overwrite.toString())
            .build()
        val request = authorized(Request.Builder().url(url).post(EMPTY_BODY))
        val response = execute(request, allow = setOf(201, 202))
        if (response.code == 202) pollHref(response.href)
    }

    private fun pollHref(href: String?) {
        val target = href?.toHttpUrl() ?: throw CloudException(CloudErrors.FAILED, "cloud_operation_unverified")
        if (!sameOrigin(target) || !target.encodedPath.startsWith("/v1/disk/operations/")) {
            throw CloudException(CloudErrors.FAILED, "cloud_operation_unverified")
        }
        repeat(60) {
            val dto = getJson(target, OperationDto.serializer())
            when (dto.status) {
                "success" -> return
                "failed" -> throw CloudException(CloudErrors.FAILED, "operation_failed")
                else -> sleeper(250)
            }
        }
        throw CloudException(CloudErrors.FAILED, "operation_timeout")
    }

    private fun <T> getJson(url: HttpUrl, serializer: kotlinx.serialization.KSerializer<T>): T {
        val request = authorized(Request.Builder().url(url).get())
        val payload = execute(request).body
        return json.decodeFromString(serializer, payload)
    }

    private fun execute(
        request: Request,
        allow: Set<Int> = emptySet(),
        cancelled: () -> Boolean = { false },
    ): ApiResponse {
        var attempt = 0
        var lastError: CloudException? = null
        while (attempt < 4) {
            if (cancelled()) throw InterruptedException("cancelled")
            try {
                apiHttp.newCall(request).execute().use { response ->
                    val payload = response.body?.string().orEmpty()
                    if (response.code == 429 && attempt < 3) {
                        val retryAfter = response.header("Retry-After")?.toLongOrNull()
                        sleeper(((retryAfter ?: (1L shl attempt)) * 1000L).coerceAtMost(8_000L))
                        attempt++
                        lastError = CloudErrors.fromHttp(429, payload)
                        return@use
                    }
                    if (if (allow.isEmpty()) !response.isSuccessful else response.code !in allow) {
                        throw CloudErrors.fromHttp(response.code, payload)
                    }
                    val href = payload.takeIf { it.isNotBlank() }?.let {
                        runCatching { json.decodeFromString(LinkDto.serializer(), it).href }.getOrNull()
                    }
                    return ApiResponse(response.code, payload, href)
                }
            } catch (error: CloudException) {
                throw error
            } catch (error: Exception) {
                throw CloudErrors.fromThrowable(error)
            }
        }
        throw lastError ?: CloudException(CloudErrors.RATE_LIMIT)
    }

    private fun executeAbsolute(
        request: Request,
        allow: Set<Int>,
        cancelled: () -> Boolean,
    ) {
        if (cancelled()) throw InterruptedException("cancelled")
        try {
            apiHttp.newCall(request).execute().use { response ->
                if (if (allow.isEmpty()) !response.isSuccessful else response.code !in allow) {
                    throw CloudErrors.fromHttp(response.code, response.body?.string().orEmpty())
                }
            }
        } catch (error: CloudException) {
            throw error
        } catch (error: Exception) {
            if (cancelled()) throw InterruptedException("cancelled")
            throw CloudErrors.fromThrowable(error)
        }
    }

    private fun sameOrigin(url: HttpUrl): Boolean =
        url.scheme == diskRoot.scheme && url.host == diskRoot.host && url.port == diskRoot.port

    private fun signedUrl(link: LinkDto, method: String): HttpUrl {
        val url = link.href.toHttpUrl()
        if (link.templated || (link.method != null && !link.method.equals(method, ignoreCase = true)) ||
            url.username.isNotEmpty() || url.password.isNotEmpty() ||
            (url.scheme != "https" && !sameOrigin(url))) {
            throw CloudException(CloudErrors.FAILED, "cloud_operation_unverified")
        }
        return url
    }

    private fun authorized(builder: Request.Builder): Request {
        check(sameOrigin(builder.build().url)) { "cloud_operation_unverified" }
        val token = tokenProvider()?.takeIf { it.isNotBlank() } ?: throw CloudException(CloudErrors.NOT_CONNECTED)
        return builder.header("Authorization", "OAuth $token").header("Accept", "application/json").build()
    }

    private fun diskUrl(path: String): HttpUrl = diskRoot.newBuilder().encodedPath(path).build()

    private fun resourceUrl(endpoint: String, path: String): HttpUrl =
        diskRoot.newBuilder()
            .encodedPath(endpoint)
            .addQueryParameter("path", YandexPaths.toDiskPath(path))
            .build()

    companion object {
        private val EMPTY_BODY = ByteArray(0).toRequestBody("application/json".toMediaType())

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

private data class ApiResponse(val code: Int, val body: String, val href: String?)

object YandexPaths {
    fun toDiskPath(path: String): String {
        val clean = path.removePrefix("disk:").trim('/')
        return if (clean.isEmpty()) "disk:/" else "disk:/$clean"
    }

    fun fromDiskPath(path: String): String {
        val clean = path.removePrefix("disk:")
        return io.duox.filemanager.domain.model.VfsPath.normalizeCloudPath(clean.ifBlank { "/" })
    }

    fun parseModified(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(0L)
    }
}

@Serializable
data class DiskInfoDto(
    @SerialName("used_space") val usedSpace: Long = 0L,
    @SerialName("total_space") val totalSpace: Long = 0L,
    @SerialName("trash_size") val trashSize: Long = 0L,
)

@Serializable
data class ResourceDto(
    val name: String = "",
    val path: String = "",
    val type: String = "",
    val size: Long = -1L,
    val md5: String? = null,
    val sha256: String? = null,
    val modified: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("_embedded") val embedded: ResourceListDto? = null,
)

private fun ResourceDto.fingerprint(): ContentFingerprint? {
    val sha = sha256?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
    val md = md5?.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }
    return if (sha == null && md == null) null else ContentFingerprint(size, sha, md)
}

@Serializable
data class ResourceListDto(
    val items: List<ResourceDto> = emptyList(),
    val limit: Int = 0,
    val offset: Int = 0,
    val total: Int = 0,
)

@Serializable
data class LinkDto(
    val href: String,
    val method: String? = null,
    val templated: Boolean = false,
)

@Serializable
data class OperationDto(
    val status: String = "",
)

private class ProgressFileBody(
    private val file: File,
    private val cancelled: () -> Boolean,
    private val progress: ByteProgress,
) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength(): Long = file.length()
    override fun writeTo(sink: BufferedSink) {
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var done = 0L
            val total = file.length()
            while (true) {
                if (cancelled()) throw IOException("cancelled")
                val read = input.read(buffer)
                if (read <= 0) break
                sink.write(buffer, 0, read)
                done += read
                progress.onBytes(done, total)
            }
        }
    }
}
