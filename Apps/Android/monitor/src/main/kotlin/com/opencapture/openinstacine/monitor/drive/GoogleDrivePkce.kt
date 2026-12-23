package com.opencapture.openinstacine.monitor.drive

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** PKCE and OAuth state for the browser fallback when Play Services cannot authorize. */
object GoogleDrivePkce {
    private val random = SecureRandom()

    fun verifier(): String = urlSafe(ByteArray(32).also(random::nextBytes))

    fun challenge(verifier: String): String =
        urlSafe(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun state(): String = urlSafe(ByteArray(16).also(random::nextBytes))

    fun authorizationUrl(clientId: String, redirectUri: String, challenge: String, state: String): String {
        val query = listOf(
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to GoogleDriveConfig.SCOPE,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "state" to state,
            "access_type" to "offline",
            "prompt" to "consent",
        ).joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return "${GoogleDriveConfig.AUTH_URL}?$query"
    }

    fun parseRedirect(callbackUri: String, expectedRedirect: String, expectedState: String): String? {
        val callback = runCatching { java.net.URI(callbackUri) }.getOrNull() ?: return null
        val expected = runCatching { java.net.URI(expectedRedirect) }.getOrNull() ?: return null
        if (callback.scheme != expected.scheme || callback.host != expected.host) return null
        val params = query(callback.rawQuery) ?: return null
        if (params["state"] != expectedState) return null
        if (!params["error"].isNullOrBlank()) return null
        return params["code"]?.takeIf { it.isNotBlank() }
    }

    private fun query(raw: String?): Map<String, String>? {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split('&').associate { part ->
            val idx = part.indexOf('=')
            if (idx < 0) decode(part) to "" else decode(part.substring(0, idx)) to decode(part.substring(idx + 1))
        }
    }

    private fun urlSafe(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")
        .replace("+", "%20")

    private fun decode(value: String): String = java.net.URLDecoder.decode(value, "UTF-8")
}
