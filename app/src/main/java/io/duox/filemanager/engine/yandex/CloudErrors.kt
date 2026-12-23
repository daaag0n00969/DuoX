package io.duox.filemanager.engine.yandex

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class CloudException(
    val code: String,
    override val message: String = code,
    override val cause: Throwable? = null,
) : IOException(message, cause)

object CloudErrors {
    const val AUTH = "cloud_auth"
    const val TOO_LARGE = "cloud_too_large"
    const val NO_SPACE = "cloud_no_space"
    const val RATE_LIMIT = "cloud_rate_limit"
    const val OFFLINE = "cloud_offline"
    const val NOT_CONNECTED = "cloud_not_connected"
    const val NOT_FOUND = "cloud_not_found"
    const val FAILED = "cloud_failed"

    fun fromHttp(status: Int, body: String = ""): CloudException {
        val code = when (status) {
            401, 403 -> AUTH
            404 -> NOT_FOUND
            413 -> TOO_LARGE
            429 -> RATE_LIMIT
            507 -> NO_SPACE
            else -> FAILED
        }
        return CloudException(code, body.ifBlank { code })
    }

    fun fromThrowable(error: Throwable): CloudException {
        if (error is CloudException) return error
        if (error is InterruptedException) throw error
        val offline = generateSequence(error) { it.cause }.any {
            it is UnknownHostException || it is ConnectException || it is SocketTimeoutException ||
                (it is IOException && it !is CloudException)
        }
        return if (offline) CloudException(OFFLINE, OFFLINE, error) else CloudException(FAILED, error.message ?: FAILED, error)
    }
}
