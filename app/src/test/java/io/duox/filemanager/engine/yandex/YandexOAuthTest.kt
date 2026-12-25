package io.duox.filemanager.engine.yandex

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.data.MemoryPendingPkceStore
import io.duox.filemanager.data.PendingPkce
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class YandexOAuthTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun authorizeUrlUsesVerificationCodeAndPkce() {
        val oauth = YandexOAuth()
        val session = oauth.start("client-123")
        assertThat(session.redirectUri).isEqualTo(YandexOAuth.REDIRECT_URI)
        assertThat(session.authorizeUrl).contains("redirect_uri=https%3A%2F%2Foauth.yandex.ru%2Fverification_code")
        assertThat(session.authorizeUrl).contains("code_challenge_method=S256")
        assertThat(session.authorizeUrl).contains("code_challenge=${session.challenge}")
        assertThat(session.authorizeUrl).doesNotContain("client_secret")
        assertThat(session.authorizeUrl).doesNotContain("duox")
    }

    @Test
    fun exchangeCodeSendsVerifierAndVerificationRedirectWithoutSecret() {
        server.enqueue(
            MockResponse().setBody(
                """{"access_token":"tok","refresh_token":"ref","expires_in":3600,"token_type":"bearer"}""",
            ),
        )
        val oauth = YandexOAuth(tokenBase = server.url("/token").toString())
        val tokens = oauth.exchangeCode("client-123", "abc-code", "verifier-value")
        assertThat(tokens.accessToken).isEqualTo("tok")
        val body = server.takeRequest().body.readUtf8()
        assertThat(body).contains("grant_type=authorization_code")
        assertThat(body).contains("code=abc-code")
        assertThat(body).contains("client_id=client-123")
        assertThat(body).contains("code_verifier=verifier-value")
        assertThat(body).contains("redirect_uri=https%3A%2F%2Foauth.yandex.ru%2Fverification_code")
        assertThat(body).doesNotContain("client_secret")
    }

    @Test
    fun pendingPkceSessionPersistsAndClears() {
        val store = MemoryPendingPkceStore()
        val session = PendingPkce(
            clientId = "client-123",
            verifier = "verifier-value",
            state = "state-1",
            redirectUri = YandexOAuth.REDIRECT_URI,
        )
        store.save(session)
        assertThat(store.load()).isEqualTo(session)
        store.clear()
        assertThat(store.load()).isNull()
    }
    @Test
    fun callbackRequiresExactNonemptyState() {
        val session = PendingPkce("public-id", "verifier", "expected-state", YandexOAuth.REDIRECT_URI)
        assertThat(session.acceptsCallbackState("")).isFalse()
        assertThat(session.acceptsCallbackState("wrong")).isFalse()
        assertThat(session.acceptsCallbackState("expected-state")).isTrue()
    }

    @Test
    fun tokenPostDoesNotFollowRedirectOrLeakCodeVerifier() {
        val other = MockWebServer()
        other.start()
        try {
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/token")))
            val oauth = YandexOAuth(tokenBase = server.url("/token").toString())
            assertThat(runCatching { oauth.exchangeCode("public-id", "code", "verifier") }.isFailure).isTrue()
            assertThat(other.requestCount).isEqualTo(0)
        } finally { other.shutdown() }
    }

}
