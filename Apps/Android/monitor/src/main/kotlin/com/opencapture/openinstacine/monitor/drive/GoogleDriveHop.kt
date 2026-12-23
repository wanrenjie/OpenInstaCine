package com.opencapture.openinstacine.monitor.drive

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** One consented leave from camera Wi-Fi, restored when the delivery run ends. */
class GoogleDriveInternetLease internal constructor(
    internal val revision: UUID,
    internal val cameraId: String?,
    internal val routeId: String?,
) {
    internal val left = CompletableDeferred<Boolean>()
    var leftCamera: Boolean? = null
        internal set
}

interface GoogleDriveCameraHop {
    val cameraId: String?
    val routeId: String?
    suspend fun leaveCameraNetwork(): Boolean
    suspend fun rejoinCameraNetwork(cameraId: String?, routeId: String?): Boolean
    suspend fun waitUntilLive(cameraId: String?): Boolean
}

/**
 * Leaves the Luna access point so Drive can use the internet, then rejoins the same saved camera.
 * Station and hotspot setups that already have internet skip the hop.
 */
class GoogleDriveHop(
    private val reachability: GoogleDriveReachability,
    private val camera: GoogleDriveCameraHop,
    private val borrowed: () -> Boolean,
    private val internetWaitMillis: Long = 45_000L,
    private val rejoinWaitMillis: Long = 60_000L,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    var lease: GoogleDriveInternetLease? = null
        private set
    var routeNote: String? = null
        private set

    fun needsHop(): Boolean =
        reachability.state() == GoogleDriveNetworkState.CAMERA_ACCESS_POINT

    fun onCameraNetwork(): Boolean = reachability.state() == GoogleDriveNetworkState.CAMERA_ACCESS_POINT

    fun claim(): GoogleDriveInternetLease? {
        if (borrowed()) throw GoogleDriveException("Google Drive can't leave a Multiview camera. Upload from a single camera.")
        if (lease != null) return null
        if (!needsHop()) throw GoogleDriveException("This phone is not on the camera's Wi-Fi.")
        val captured = GoogleDriveInternetLease(UUID.randomUUID(), camera.cameraId, camera.routeId)
        lease = captured
        routeNote = null
        return captured
    }

    fun owns(captured: GoogleDriveInternetLease): Boolean = lease?.revision == captured.revision

    suspend fun leave(captured: GoogleDriveInternetLease): Boolean {
        if (!owns(captured)) return false
        val left = camera.leaveCameraNetwork()
        captured.leftCamera = left
        captured.left.complete(left)
        return left
    }

    suspend fun waitForInternet(captured: GoogleDriveInternetLease): Boolean {
        if (!owns(captured)) return false
        if (captured.leftCamera != true && !captured.left.await()) return false
        val deadline = clock() + internetWaitMillis
        while (clock() < deadline) {
            if (reachability.state() == GoogleDriveNetworkState.ONLINE) return true
            pause(500)
        }
        return reachability.state() == GoogleDriveNetworkState.ONLINE
    }

    suspend fun restore(captured: GoogleDriveInternetLease) {
        if (!owns(captured)) return
        val rejoined = camera.rejoinCameraNetwork(captured.cameraId, captured.routeId) &&
            waitUntilLive(captured.cameraId)
        if (!rejoined) {
            routeNote = "Google Drive finished, but OpenInstaCine could not verify a new camera session. Reconnect from Your cameras."
        }
        lease = null
    }

    fun transfer(captured: GoogleDriveInternetLease): GoogleDriveInternetLease? =
        captured.takeIf(::owns)

    private suspend fun waitUntilLive(cameraId: String?): Boolean {
        val deadline = clock() + rejoinWaitMillis
        while (clock() < deadline) {
            if (camera.waitUntilLive(cameraId)) return true
            pause(500)
        }
        return camera.waitUntilLive(cameraId)
    }
}
