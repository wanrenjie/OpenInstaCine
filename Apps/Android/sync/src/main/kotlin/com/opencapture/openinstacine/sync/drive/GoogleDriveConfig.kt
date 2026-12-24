package com.opencapture.openinstacine.sync.drive

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.opencapture.openinstacine.sync.BuildConfig

/** Drive delivery identity and the credentials this install can use. */
object GoogleDriveConfig {
    const val DISPLAY_NAME = "Google Drive"
    const val UPLOAD_CAPTION = "Uploading to Google Drive"
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val DEFAULT_FOLDER = "OpenInstaCine"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
    const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
    const val FOLDER_MIME = "application/vnd.google-apps.folder"
    const val REDIRECT_SCHEME = "openinstacine-sync-drive"
    const val REDIRECT_URI = "openinstacine-sync-drive://oauth"
    const val CHUNK_BYTES = 8 * 1024 * 1024
    const val MAX_PENDING_AUTH_AGE_MILLIS = 10 * 60 * 1000L

    fun webClientId(): String = BuildConfig.GOOGLE_DRIVE_WEB_CLIENT_ID.trim()
        .takeUnless { it.isEmpty() || it.startsWith("YOUR_") }.orEmpty()

    fun playServicesAvailable(context: Context): Boolean =
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    /** Fail closed: Play Services or a Web client ID is required before any Google prompt. */
    fun isConfigured(context: Context): Boolean = playServicesAvailable(context) || webClientId().isNotEmpty()
}
