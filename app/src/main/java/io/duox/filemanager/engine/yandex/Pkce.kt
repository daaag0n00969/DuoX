package io.duox.filemanager.engine.yandex

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object Pkce {
    private val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    fun generateVerifier(length: Int = 64, random: SecureRandom = SecureRandom()): String {
        require(length in 43..128) { "PKCE verifier length must be 43..128" }
        val chars = CharArray(length) { unreserved[random.nextInt(unreserved.length)] }
        return String(chars)
    }

    fun challengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
