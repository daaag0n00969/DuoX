package io.duox.filemanager.engine.yandex

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

data class OAuthTokens(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresIn: Long? = null,
    val tokenType: String = "bearer",
)

data class PkceSession(
    val clientId: String,
    val verifier: String,
    val challenge: String,
    val state: String,
    val authorizeUrl: String,
    val redirectUri: String = YandexOAuth.REDIRECT_URI,
)

class YandexOAuth(
    private val http: OkHttpClient = OkHttpClient(),
    private val authorizeBase: String = "https://oauth.yandex.ru/authorize",
    private val tokenBase: String = "https://oauth.yandex.ru/token",
    private val redirectUri: String = REDIRECT_URI,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun start(clientId: String): PkceSession {
        require(clientId.isNotBlank()) { "missing_client_id" }
        val verifier = Pkce.generateVerifier()
        val challenge = Pkce.challengeS256(verifier)
        val state = Pkce.generateState()
        return PkceSession(
            clientId = clientId,
            verifier = verifier,
            challenge = challenge,
            state = state,
            authorizeUrl = authorizeUrl(clientId, challenge, state),
            redirectUri = redirectUri,
        )
    }

    fun authorizeUrl(clientId: String, challenge: String, state: String): String {
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        return buildString {
            append(authorizeBase)
            append("?response_type=code")
            append("&client_id=").append(enc(clientId))
            append("&redirect_uri=").append(enc(redirectUri))
            append("&scope=").append(enc(SCOPE))
            append("&code_challenge=").append(enc(challenge))
            append("&code_challenge_method=S256")
            append("&state=").append(enc(state))
        }
    }

    fun exchangeCode(clientId: String, code: String, verifier: String): OAuthTokens =
        exchange(clientId, code, verifier)

    fun exchange(clientId: String, code: String, verifier: String): OAuthTokens {
        val body = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("client_id", clientId)
            .add("code_verifier", verifier)
            .add("redirect_uri", redirectUri)
            .build()
        val request = Request.Builder().url(tokenBase.toHttpUrl()).post(body).build()
        http.newBuilder().followRedirects(false).build().newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (response.code != 200) {
                throw CloudErrors.fromHttp(response.code, payload)
            }
            val dto = json.decodeFromString(TokenResponse.serializer(), payload)
            require(dto.accessToken.isNotBlank()) { "cloud_auth" }
            return OAuthTokens(
                accessToken = dto.accessToken,
                refreshToken = dto.refreshToken,
                expiresIn = dto.expiresIn,
                tokenType = dto.tokenType ?: "bearer",
            )
        }
    }

    companion object {
        const val REDIRECT_URI = "https://oauth.yandex.ru/verification_code"
        const val SCOPE = "cloud_api:disk.read cloud_api:disk.write cloud_api:disk.info"
    }
}

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("token_type") val tokenType: String? = null,
)
