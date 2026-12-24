package com.opencapture.openinstacine.sync.drive

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Receives the Custom Tabs OAuth redirect and hands it to the retained app model. */
class GoogleDriveRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val callback = intent?.dataString
        if (!callback.isNullOrBlank()) {
            sendBroadcast(
                Intent(ACTION_REDIRECT).setPackage(packageName).putExtra(EXTRA_CALLBACK, callback),
            )
        }
        finish()
    }

    companion object {
        const val ACTION_REDIRECT = "com.opencapture.openinstacine.sync.GOOGLE_DRIVE_REDIRECT"
        const val EXTRA_CALLBACK = "callback"
    }
}
