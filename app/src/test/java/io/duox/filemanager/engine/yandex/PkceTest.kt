package io.duox.filemanager.engine.yandex

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class PkceTest {
    @Test
    fun verifierUsesUnreservedAlphabetAndValidLength() {
        val verifier = Pkce.generateVerifier()
        assertThat(verifier.length).isAtLeast(43)
        assertThat(verifier.length).isAtMost(128)
        assertThat(verifier).matches("[A-Za-z0-9\\-._~]+")
    }

    @Test
    fun s256ChallengeMatchesRfcExample() {
        // RFC 7636 appendix B
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertThat(Pkce.challengeS256(verifier)).isEqualTo(expected)
    }

    @Test
    fun challengeIsBase64UrlSha256WithoutPadding() {
        val verifier = Pkce.generateVerifier(64)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        assertThat(Pkce.challengeS256(verifier)).isEqualTo(expected)
        assertThat(Pkce.challengeS256(verifier)).doesNotContain("=")
    }

    @Test
    fun authorizeUrlContainsPkceAndNoSecret() {
        val oauth = YandexOAuth()
        val session = oauth.start("test-client")
        assertThat(session.authorizeUrl).contains("https://oauth.yandex.ru/authorize")
        assertThat(session.authorizeUrl).contains("response_type=code")
        assertThat(session.authorizeUrl).contains("client_id=test-client")
        assertThat(session.authorizeUrl).contains("redirect_uri=https%3A%2F%2Foauth.yandex.ru%2Fverification_code")
        assertThat(session.redirectUri).isEqualTo("https://oauth.yandex.ru/verification_code")
        assertThat(session.authorizeUrl).contains("code_challenge_method=S256")
        assertThat(session.authorizeUrl).contains("code_challenge=${session.challenge}")
        assertThat(session.authorizeUrl).contains("state=${session.state}")
        assertThat(session.authorizeUrl).doesNotContain("client_secret")
        assertThat(session.challenge).isEqualTo(Pkce.challengeS256(session.verifier))
    }
}
