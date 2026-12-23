package com.opencapture.openinstacine.monitor.drive

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

enum class GoogleDriveNetworkState { ONLINE, CAMERA_ACCESS_POINT, OFFLINE }

data class GoogleDriveNetworkSnapshot(
    val processBound: Boolean,
    val boundNetworkHasValidatedInternet: Boolean,
    val activeNetworkHasValidatedInternet: Boolean,
)

object GoogleDriveReachabilityPolicy {
    fun state(snapshot: GoogleDriveNetworkSnapshot): GoogleDriveNetworkState = when {
        snapshot.processBound && snapshot.boundNetworkHasValidatedInternet -> GoogleDriveNetworkState.ONLINE
        snapshot.processBound -> GoogleDriveNetworkState.CAMERA_ACCESS_POINT
        snapshot.activeNetworkHasValidatedInternet -> GoogleDriveNetworkState.ONLINE
        else -> GoogleDriveNetworkState.OFFLINE
    }
}

interface GoogleDriveReachability {
    fun state(): GoogleDriveNetworkState
}

class AndroidGoogleDriveReachability(context: Context) : GoogleDriveReachability {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun state(): GoogleDriveNetworkState {
        val bound = connectivity.boundNetworkForProcess
        return GoogleDriveReachabilityPolicy.state(
            GoogleDriveNetworkSnapshot(
                processBound = bound != null,
                boundNetworkHasValidatedInternet = bound?.hasValidatedInternet() ?: false,
                activeNetworkHasValidatedInternet = connectivity.activeNetwork?.hasValidatedInternet() ?: false,
            ),
        )
    }

    private fun Network.hasValidatedInternet(): Boolean {
        val capabilities = connectivity.getNetworkCapabilities(this) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
