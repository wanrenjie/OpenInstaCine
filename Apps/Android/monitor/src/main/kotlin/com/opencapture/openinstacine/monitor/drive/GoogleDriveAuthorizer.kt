package com.opencapture.openinstacine.monitor.drive

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

data class GoogleDriveAuthGrant(
    val accessToken: String?,
    val serverAuthCode: String?,
    val expiresAtEpochMillis: Long,
    val email: String?,
)

interface GoogleDriveAuthorizer {
    suspend fun authorize(activity: Activity): GoogleDriveAuthGrant
    fun browserAuthorizationUrl(): String?
}

/**
 * Play Services AuthorizationClient first; Custom Tabs PKCE when a Web client ID is configured
 * and Play Services cannot finish.
 */
class AndroidGoogleDriveAuthorizer(
    private val secrets: GoogleDriveSecretStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : GoogleDriveAuthorizer {
    override suspend fun authorize(activity: Activity): GoogleDriveAuthGrant {
        if (GoogleDriveConfig.playServicesAvailable(activity)) {
            runCatching { authorizeWithPlayServices(activity) }.getOrNull()?.let { return it }
        }
        val url = browserAuthorizationUrl()
            ?: throw GoogleDriveException("Google Drive isn't configured in this Android build.")
        CustomTabsIntent.Builder().build().launchUrl(activity, Uri.parse(url))
        throw GoogleDriveBrowserStarted()
    }

    override fun browserAuthorizationUrl(): String? {
        val clientId = GoogleDriveConfig.webClientId().ifEmpty { return null }
        val verifier = GoogleDrivePkce.verifier()
        val state = GoogleDrivePkce.state()
        secrets.savePending(
            GoogleDrivePendingAuthorization(
                redirectUri = GoogleDriveConfig.REDIRECT_URI,
                state = state,
                verifier = verifier,
                createdAtEpochMillis = clock(),
            ),
        )
        return GoogleDrivePkce.authorizationUrl(
            clientId, GoogleDriveConfig.REDIRECT_URI, GoogleDrivePkce.challenge(verifier), state,
        )
    }

    private suspend fun authorizeWithPlayServices(activity: Activity): GoogleDriveAuthGrant =
        suspendCancellableCoroutine { continuation ->
            val builder = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(GoogleDriveConfig.SCOPE)))
            val webClient = GoogleDriveConfig.webClientId()
            if (webClient.isNotEmpty()) builder.requestOfflineAccess(webClient)
            Identity.getAuthorizationClient(activity)
                .authorize(builder.build())
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pending = result.pendingIntent
                        if (pending == null) {
                            continuation.resumeWithException(GoogleDriveException("Google sign-in could not open."))
                        } else {
                            activity.startIntentSenderForResult(pending.intentSender, REQUEST_CODE, null, 0, 0, 0)
                            continuation.resumeWithException(GoogleDriveResolutionStarted())
                        }
                    } else {
                        continuation.resume(
                            GoogleDriveAuthGrant(
                                accessToken = result.accessToken,
                                serverAuthCode = result.serverAuthCode,
                                expiresAtEpochMillis = clock() + 3500_000L,
                                email = result.toGoogleSignInAccount()?.email,
                            ),
                        )
                    }
                }
                .addOnFailureListener { error ->
                    continuation.resumeWithException(
                        GoogleDriveException(error.message ?: "Google sign-in failed."),
                    )
                }
        }

    companion object {
        const val REQUEST_CODE = 0x51D2
        fun resolutionResult(data: Intent?, activity: Activity, clock: () -> Long = { System.currentTimeMillis() }): GoogleDriveAuthGrant {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            return GoogleDriveAuthGrant(
                accessToken = result.accessToken,
                serverAuthCode = result.serverAuthCode,
                expiresAtEpochMillis = clock() + 3500_000L,
                email = result.toGoogleSignInAccount()?.email,
            )
        }
    }
}

class GoogleDriveBrowserStarted : Exception("Google sign-in opened in the browser.")
class GoogleDriveResolutionStarted : Exception("Google sign-in needs the system prompt.")
