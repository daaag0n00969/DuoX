package io.duox.filemanager.data

import android.content.Context
import io.duox.filemanager.BuildConfig
import io.duox.filemanager.domain.model.CloudQuota
import io.duox.filemanager.domain.model.VfsPath
import io.duox.filemanager.engine.yandex.OAuthTokens
import io.duox.filemanager.engine.yandex.PkceSession
import io.duox.filemanager.engine.yandex.YandexDiskApi
import io.duox.filemanager.engine.yandex.YandexDiskProvider
import io.duox.filemanager.engine.yandex.YandexOAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class YandexAccountState(
    val connected: Boolean = false,
    val clientId: String = "",
    val quota: CloudQuota? = null,
    val error: String? = null,
)

class YandexAccountStore(
    context: Context,
    private val tokenStore: TokenStore = KeystoreTokenStore(context),
    private val oauth: YandexOAuth = YandexOAuth(),
    cacheDir: File = File(context.cacheDir, "yandex").apply { mkdirs() },
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cloudCache = cacheDir.apply { mkdirs() }

    private val _state = MutableStateFlow(
        YandexAccountState(
            connected = tokenStore.load()?.accessToken?.isNotBlank() == true,
            clientId = storedClientId(),
        ),
    )
    val state: StateFlow<YandexAccountState> = _state

    @Volatile private var pending: PkceSession? = null

    fun currentToken(): String? = tokenStore.load()?.accessToken

    fun provider(): YandexDiskProvider? {
        if (currentToken().isNullOrBlank()) return null
        return YandexDiskProvider(
            api = YandexDiskApi(tokenProvider = { currentToken() }),
            accountId = VfsPath.DEFAULT_CLOUD_ACCOUNT,
            cacheDir = cloudCache,
        )
    }

    fun setClientId(clientId: String) {
        prefs.edit().putString(KEY_CLIENT_ID, clientId.trim()).apply()
        _state.value = _state.value.copy(clientId = storedClientId())
    }

    fun saveDebugToken(token: String) {
        val trimmed = token.trim()
        require(trimmed.isNotEmpty()) { "cloud_auth" }
        tokenStore.save(OAuthTokens(accessToken = trimmed))
        _state.value = _state.value.copy(connected = true, error = null)
    }

    fun beginLogin(clientId: String = storedClientId()): PkceSession {
        val id = clientId.trim().ifBlank { storedClientId() }
        require(id.isNotBlank()) { "missing_client_id" }
        setClientId(id)
        val session = oauth.start(id)
        pending = session
        return session
    }

    fun completeLogin(code: String, state: String): Boolean {
        val session = pending ?: return false
        if (session.state != state) return false
        val tokens = oauth.exchange(session.clientId, code, session.verifier)
        tokenStore.save(tokens)
        pending = null
        _state.value = _state.value.copy(connected = true, error = null, clientId = session.clientId)
        return true
    }

    fun signOut() {
        tokenStore.clear()
        pending = null
        _state.value = _state.value.copy(connected = false, quota = null, error = null)
    }

    fun refreshQuota() {
        val provider = provider() ?: run {
            _state.value = _state.value.copy(connected = false, quota = null)
            return
        }
        runCatching { provider.quota() }
            .onSuccess { quota -> _state.value = _state.value.copy(connected = true, quota = quota, error = null) }
            .onFailure { error ->
                _state.value = _state.value.copy(error = error.message ?: "cloud_failed")
            }
    }

    fun storedClientId(): String {
        val stored = prefs.getString(KEY_CLIENT_ID, null)?.trim().orEmpty()
        return stored.ifBlank { BuildConfig.YANDEX_OAUTH_CLIENT_ID }
    }

    companion object {
        private const val PREFS = "duox_yandex_account"
        private const val KEY_CLIENT_ID = "client_id"
    }
}
