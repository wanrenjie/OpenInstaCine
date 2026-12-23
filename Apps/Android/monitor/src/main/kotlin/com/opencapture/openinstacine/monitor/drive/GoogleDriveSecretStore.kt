package com.opencapture.openinstacine.monitor.drive

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Access and refresh tokens, never written to logs. */
class GoogleDriveStoredToken(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtEpochMillis: Long,
    val accountEmail: String?,
) {
    override fun toString(): String = "GoogleDriveStoredToken(redacted)"
}

class GoogleDrivePendingAuthorization(
    val redirectUri: String,
    val state: String,
    val verifier: String,
    val createdAtEpochMillis: Long,
) {
    override fun toString(): String = "GoogleDrivePendingAuthorization(redacted)"
}

class GoogleDriveSecretState(
    val token: GoogleDriveStoredToken?,
    val pending: GoogleDrivePendingAuthorization?,
) {
    override fun toString(): String = "GoogleDriveSecretState(redacted)"
}

interface GoogleDriveSecretStore {
    fun load(): GoogleDriveSecretState
    fun saveToken(token: GoogleDriveStoredToken)
    fun clearToken()
    fun savePending(pending: GoogleDrivePendingAuthorization)
    fun clearPending()
    fun clearAll()
}

/** In-memory store for unit tests. */
class MemoryGoogleDriveSecretStore : GoogleDriveSecretStore {
    private var token: GoogleDriveStoredToken? = null
    private var pending: GoogleDrivePendingAuthorization? = null
    override fun load() = GoogleDriveSecretState(token, pending)
    override fun saveToken(token: GoogleDriveStoredToken) { this.token = token }
    override fun clearToken() { token = null }
    override fun savePending(pending: GoogleDrivePendingAuthorization) { this.pending = pending }
    override fun clearPending() { pending = null }
    override fun clearAll() { token = null; pending = null }
}

/** Keystore-backed token store. A corrupt blob is dropped rather than treated as signed in. */
class AndroidGoogleDriveSecretStore(context: Context) : GoogleDriveSecretStore {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    @Synchronized
    override fun load(): GoogleDriveSecretState {
        val encoded = preferences.getString(SECRET, null) ?: return GoogleDriveSecretState(null, null)
        val decoded = runCatching { decrypt(encoded) }.getOrNull()
        val state = decoded?.let(::decode)
        if (encoded.isNotEmpty() && state == null) {
            preferences.edit().remove(SECRET).apply()
            return GoogleDriveSecretState(null, null)
        }
        return state ?: GoogleDriveSecretState(null, null)
    }

    @Synchronized
    override fun saveToken(token: GoogleDriveStoredToken) {
        persist(GoogleDriveSecretState(token, load().pending))
    }

    @Synchronized
    override fun clearToken() {
        persist(GoogleDriveSecretState(null, load().pending))
    }

    @Synchronized
    override fun savePending(pending: GoogleDrivePendingAuthorization) {
        persist(GoogleDriveSecretState(load().token, pending))
    }

    @Synchronized
    override fun clearPending() {
        persist(GoogleDriveSecretState(load().token, null))
    }

    @Synchronized
    override fun clearAll() {
        preferences.edit().remove(SECRET).apply()
    }

    private fun persist(state: GoogleDriveSecretState) {
        if (state.token == null && state.pending == null) {
            preferences.edit().remove(SECRET).apply()
            return
        }
        preferences.edit().putString(SECRET, encrypt(encode(state))).apply()
    }

    private fun encode(state: GoogleDriveSecretState): String = JSONObject().apply {
        state.token?.let { token ->
            put("access", token.accessToken)
            put("refresh", token.refreshToken ?: JSONObject.NULL)
            put("expires", token.expiresAtEpochMillis)
            put("email", token.accountEmail ?: JSONObject.NULL)
        }
        state.pending?.let { pending ->
            put("redirect", pending.redirectUri)
            put("state", pending.state)
            put("verifier", pending.verifier)
            put("created", pending.createdAtEpochMillis)
        }
    }.toString()

    private fun decode(raw: String): GoogleDriveSecretState? = runCatching {
        val json = JSONObject(raw)
        val token = json.optString("access").takeIf { it.isNotBlank() }?.let { access ->
            GoogleDriveStoredToken(
                accessToken = access,
                refreshToken = json.optString("refresh").takeIf { it.isNotBlank() && it != "null" },
                expiresAtEpochMillis = json.optLong("expires"),
                accountEmail = json.optString("email").takeIf { it.isNotBlank() && it != "null" },
            )
        }
        val pending = json.optString("state").takeIf { it.isNotBlank() }?.let { state ->
            GoogleDrivePendingAuthorization(
                redirectUri = json.getString("redirect"),
                state = state,
                verifier = json.getString("verifier"),
                createdAtEpochMillis = json.getLong("created"),
            )
        }
        GoogleDriveSecretState(token, pending)
    }.getOrNull()

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        val iv = packed.copyOfRange(0, 12)
        val body = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(body).toString(Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFERENCES = "openinstacine.google-drive"
        const val KEY_ALIAS = "openinstacine.google-drive"
        const val SECRET = "secret"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
