package io.duox.filemanager.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.duox.filemanager.engine.yandex.OAuthTokens
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface TokenStore {
    fun save(tokens: OAuthTokens)
    fun load(): OAuthTokens?
    fun clear()
}

/**
 * AES-GCM token storage backed by the Android Keystore. Ciphertext lives in
 * private SharedPreferences; the access token is never written in plaintext.
 */
class KeystoreTokenStore(context: Context) : TokenStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun save(tokens: OAuthTokens) {
        val payload = JSONObject()
            .put("access", tokens.accessToken)
            .put("refresh", tokens.refreshToken ?: JSONObject.NULL)
            .put("expires", tokens.expiresIn ?: JSONObject.NULL)
            .put("type", tokens.tokenType)
            .toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(KEY_DATA, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    override fun load(): OAuthTokens? {
        val iv = prefs.getString(KEY_IV, null) ?: return null
        val data = prefs.getString(KEY_DATA, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            val json = JSONObject(String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8))
            OAuthTokens(
                accessToken = json.getString("access"),
                refreshToken = json.optString("refresh").takeIf { it.isNotBlank() && it != "null" },
                expiresIn = if (json.isNull("expires")) null else json.optLong("expires"),
                tokenType = json.optString("type", "bearer"),
            )
        }.getOrNull()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "duox_yandex_oauth"
        private const val PREFS = "duox_secure_tokens"
        private const val KEY_IV = "iv"
        private const val KEY_DATA = "data"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

class MemoryTokenStore : TokenStore {
    private var tokens: OAuthTokens? = null
    override fun save(tokens: OAuthTokens) {
        this.tokens = tokens
    }
    override fun load(): OAuthTokens? = tokens
    override fun clear() {
        tokens = null
    }
}
