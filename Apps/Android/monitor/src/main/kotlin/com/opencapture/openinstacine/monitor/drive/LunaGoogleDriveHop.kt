package com.opencapture.openinstacine.monitor.drive

import com.opencapture.opencine.insta360.shell.ConnectionPhase
import com.opencapture.openinstacine.monitor.AppModel

/** Leaves and rejoins the Luna through the same cameras model the operator uses. */
class LunaGoogleDriveHop(private val model: AppModel) : GoogleDriveCameraHop {
    override val cameraId: String?
        get() = model.cameras.state.value.connected?.saved?.id
    override val routeId: String?
        get() = model.cameras.state.value.connected?.saved?.preferredRoute?.uuid?.toString()
            ?: model.cameras.state.value.connected?.saved?.routes?.firstOrNull()?.id?.uuid?.toString()

    override suspend fun leaveCameraNetwork(): Boolean {
        if (model.isBorrowed) return false
        model.session.disconnect()
        return true
    }

    override suspend fun rejoinCameraNetwork(cameraId: String?, routeId: String?): Boolean {
        val camera = model.savedCameras.firstOrNull { it.id == cameraId } ?: return false
        val route = routeId?.let { id -> camera.routes.firstOrNull { it.id.uuid.toString() == id }?.id }
            ?: camera.preferredRoute
            ?: camera.routes.firstOrNull()?.id
        model.cameras.connect(camera, route)
        return true
    }

    override suspend fun waitUntilLive(cameraId: String?): Boolean =
        model.session.phaseFlow.value == ConnectionPhase.LIVE &&
            (cameraId == null || model.cameras.state.value.connected?.saved?.id == cameraId)
}
