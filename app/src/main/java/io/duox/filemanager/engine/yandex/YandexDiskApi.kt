package io.duox.filemanager.engine.yandex

import io.duox.filemanager.domain.model.CloudQuota
import io.duox.filemanager.engine.vfs.ByteProgress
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
        while (true) {
            val url = resourceUrl("/v1/disk/resources", path).newBuilder()
                .addQueryParameter("limit", pageSize.toString())
                .addQueryParameter("offset", offset.toString())
                .build()
            val dto = getJson(url, ResourceDto.serializer())
            val page = dto.embedded?.items.orEmpty()
            items += page
            val total = dto.embedded?.total ?: items.size
            offset += page.size
            if (page.isEmpty() || offset >= total) break
        }
        return items
    }

    fun mkdir(path: String) {
        val request = authorized(
            Request.Builder().url(resourceUrl("/v1/disk/resources", path)).put(EMPTY_BODY),
        )
        execute(request, allow = setOf(201, 409))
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

    fun upload(
        path: String,
        source: File,
        overwrite: Boolean,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        val url = resourceUrl("/v1/disk/resources/upload", path).newBuilder()
            .addQueryParameter("overwrite", overwrite.toString())
            .build()
        val link = getJson(url, LinkDto.serializer())
        val body = ProgressFileBody(source, cancelled, progress)
        val request = Request.Builder().url(link.href).put(body).build()
        executeAbsolute(request, allow = setOf(201, 202), cancelled = cancelled)
    }

    fun download(
        path: String,
        destination: File,
        cancelled: () -> Boolean,
        progress: ByteProgress,
    ) {
        val link = getJson(resourceUrl("/v1/disk/resources/download", path), LinkDto.serializer())
        val request = Request.Builder().url(link.href).get().build()
        val call = http.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw CloudErrors.fromHttp(response.code, response.body?.string().orEmpty())
                }
                val body = response.body ?: throw CloudException(CloudErrors.FAILED)
                val total = body.contentLength()
                destination.parentFile?.mkdirs()
                var done = 0L
                body.byteStream().use { input ->
                    java.io.FileOutputStream(destination).use { output ->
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
                        output.flush()
                        output.fd.sync()
                    }
                }
                if (total >= 0L && done != total) {
                    throw CloudException(CloudErrors.FAILED, "size_mismatch")
                }
            }
        } catch (error: Exception) {
            destination.delete()
            if (cancelled() || error is InterruptedException) throw InterruptedException("cancelled")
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
        val target = href ?: return
        repeat(60) {
            val dto = getJson(target.toHttpUrl(), OperationDto.serializer())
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
                http.newCall(request).execute().use { response ->
                    val payload = response.body?.string().orEmpty()
                    if (response.code == 429 && attempt < 3) {
                        val retryAfter = response.header("Retry-After")?.toLongOrNull()
                        sleeper(((retryAfter ?: (1L shl attempt)) * 1000L).coerceAtMost(8_000L))
                        attempt++
                        lastError = CloudErrors.fromHttp(429, payload)
                        return@use
                    }
                    if (!response.isSuccessful && response.code !in allow) {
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
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code !in allow) {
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

    private fun authorized(builder: Request.Builder): Request {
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
        val clean = path.trim().removePrefix("disk:").trim('/')
        return if (clean.isEmpty()) "disk:/" else "disk:/$clean"
    }

    fun fromDiskPath(path: String): String {
        val clean = path.removePrefix("disk:").trim()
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
    val size: Long = 0L,
    val modified: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("_embedded") val embedded: ResourceListDto? = null,
)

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
