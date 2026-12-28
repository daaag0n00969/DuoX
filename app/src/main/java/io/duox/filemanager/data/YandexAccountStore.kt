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
    val pendingLogin: Boolean = false,
)

class YandexAccountStore(
    context: Context,
    private val tokenStore: TokenStore = KeystoreTokenStore(context),
    private val oauth: YandexOAuth = YandexOAuth(),
    cacheDir: File = File(context.cacheDir, "yandex").apply { mkdirs() },
    private val pendingStore: PendingPkceStore = PrefsPendingPkceStore(
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
    ),
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cloudCache = cacheDir.apply { mkdirs() }

    private val _state = MutableStateFlow(
        YandexAccountState(
            connected = tokenStore.load()?.accessToken?.isNotBlank() == true,
            clientId = storedClientId(),
            pendingLogin = pendingStore.load() != null,
        ),
    )
    val state: StateFlow<YandexAccountState> = _state

    fun currentToken(): String? = tokenStore.load()?.accessToken

    fun provider(): YandexDiskProvider? {
        val token = currentToken()?.takeIf { it.isNotBlank() } ?: return null
        return YandexDiskProvider(
            // Existing operations fail closed after sign-out/account switch.
            api = YandexDiskApi(tokenProvider = { token.takeIf { currentToken() == token } }),
            accountId = VfsPath.DEFAULT_CLOUD_ACCOUNT,
            cacheDir = cloudCache,
        )
    }

    fun setClientId(clientId: String) {
        prefs.edit().putString(KEY_CLIENT_ID, clientId.trim()).apply()
        _state.value = _state.value.copy(clientId = storedClientId())
    }

    @Synchronized
    fun saveDebugToken(token: String) {
        val trimmed = token.trim()
        require(trimmed.isNotEmpty()) { "cloud_auth" }
        tokenStore.save(OAuthTokens(accessToken = trimmed))
        pendingStore.clear()
        _state.value = _state.value.copy(connected = true, error = null, pendingLogin = false)
    }

    @Synchronized
    fun beginLogin(clientId: String = storedClientId()): PkceSession {
        val id = clientId.trim().ifBlank { storedClientId() }
        require(id.isNotBlank()) { "missing_client_id" }
        setClientId(id)
        val session = oauth.start(id)
        pendingStore.save(
            PendingPkce(
                clientId = session.clientId,
                verifier = session.verifier,
                state = session.state,
                redirectUri = session.redirectUri,
            ),
        )
        _state.value = _state.value.copy(pendingLogin = true, clientId = id)
        return session
    }

    fun completeLogin(code: String, state: String): Boolean {
        val session = synchronized(this) { pendingStore.load() } ?: return false
        if (!session.acceptsCallbackState(state) || code.isBlank()) return false
        return exchangePending(code.trim(), session)
    }

    fun confirmVerificationCode(code: String): Boolean {
        val trimmed = code.trim()
        require(trimmed.isNotEmpty()) { "yandex_code_empty" }
        val session = synchronized(this) { pendingStore.load() } ?: error("yandex_session_missing")
        return exchangePending(trimmed, session)
    }

    @Synchronized
    fun cancelPendingLogin() {
        pendingStore.clear()
        _state.value = _state.value.copy(pendingLogin = false)
    }

    @Synchronized
    fun signOut() {
        tokenStore.clear()
        pendingStore.clear()
        _state.value = _state.value.copy(connected = false, quota = null, error = null, pendingLogin = false)
    }

    private fun exchangePending(code: String, session: PendingPkce): Boolean {
        val tokens = oauth.exchangeCode(session.clientId, code, session.verifier)
        // Network exchange must not resurrect a session after sign-out, cancel or a newer login.
        return synchronized(this) {
            if (pendingStore.load() != session) return@synchronized false
            tokenStore.save(tokens)
            pendingStore.clear()
            _state.value = _state.value.copy(
                connected = true,
                error = null,
                clientId = session.clientId,
                pendingLogin = false,
            )
            true
        }
    }

    fun refreshQuota() {
        val token = currentToken()
        val provider = provider() ?: run {
            _state.value = _state.value.copy(connected = false, quota = null)
            return
        }
        runCatching { provider.quota() }
            .onSuccess { quota -> synchronized(this) {
                if (currentToken() == token) _state.value = _state.value.copy(connected = true, quota = quota, error = null)
            } }
            .onFailure { error -> synchronized(this) {
                if (currentToken() == token) _state.value = _state.value.copy(error = error.message ?: "cloud_failed")
            } }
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

class PrefsPendingPkceStore(
    private val prefs: android.content.SharedPreferences,
) : PendingPkceStore {
    override fun save(session: PendingPkce) {
        prefs.edit()
            .putString(KEY_PENDING_CLIENT, session.clientId)
            .putString(KEY_PENDING_VERIFIER, session.verifier)
            .putString(KEY_PENDING_STATE, session.state)
            .putString(KEY_PENDING_REDIRECT, session.redirectUri)
            .apply()
    }

    override fun load(): PendingPkce? {
        val clientId = prefs.getString(KEY_PENDING_CLIENT, null) ?: return null
        val verifier = prefs.getString(KEY_PENDING_VERIFIER, null) ?: return null
        val state = prefs.getString(KEY_PENDING_STATE, null) ?: return null
        val redirect = prefs.getString(KEY_PENDING_REDIRECT, null) ?: return null
        if (clientId.isBlank() || verifier.isBlank()) return null
        return PendingPkce(clientId, verifier, state, redirect)
    }

    override fun clear() {
        prefs.edit()
            .remove(KEY_PENDING_CLIENT)
            .remove(KEY_PENDING_VERIFIER)
            .remove(KEY_PENDING_STATE)
            .remove(KEY_PENDING_REDIRECT)
            .apply()
    }

    companion object {
        private const val KEY_PENDING_CLIENT = "pending_client_id"
        private const val KEY_PENDING_VERIFIER = "pending_verifier"
        private const val KEY_PENDING_STATE = "pending_state"
        private const val KEY_PENDING_REDIRECT = "pending_redirect"
    }
}
