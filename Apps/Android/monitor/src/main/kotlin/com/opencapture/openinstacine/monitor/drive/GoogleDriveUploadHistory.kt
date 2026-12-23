package com.opencapture.openinstacine.monitor.drive

import android.content.Context
import android.content.SharedPreferences

/** Confirmed Drive uploads, keyed by camera, clip and size so a later share can skip them. */
class GoogleDriveUploadHistory(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE),
    )

    fun identity(cameraId: String?, fileId: String, sizeBytes: Long): String =
        listOf(cameraId.orEmpty(), fileId, sizeBytes.toString()).joinToString("|")

    @Synchronized
    fun wasUploaded(identity: String): Boolean = identities().contains(identity)

    @Synchronized
    fun recordUploaded(identity: String) {
        val next = identities().toMutableSet()
        next.add(identity)
        preferences.edit().putStringSet(KEY, next).apply()
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove(KEY).apply()
    }

    private fun identities(): Set<String> = preferences.getStringSet(KEY, emptySet())?.toSet().orEmpty()

    companion object {
        const val PREFERENCES = "openinstacine.google-drive.history"
        private const val KEY = "uploaded"
    }
}

class MemoryGoogleDriveUploadHistory {
    private val uploaded = mutableSetOf<String>()
    fun wasUploaded(identity: String) = identity in uploaded
    fun recordUploaded(identity: String) { uploaded.add(identity) }
}
