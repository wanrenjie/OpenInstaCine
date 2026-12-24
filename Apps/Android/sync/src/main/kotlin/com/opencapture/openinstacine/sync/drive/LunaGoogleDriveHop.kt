package com.opencapture.openinstacine.sync.drive

import com.opencapture.openinstacine.sync.SyncModel

/** Leaves and rejoins the Luna through the slim app's camera model. */
class LunaGoogleDriveHop(private val model: SyncModel) : GoogleDriveCameraHop {
    override val cameraId: String?
        get() = model.cameras.state.value.connected?.saved?.id
    override val routeId: String?
        get() = model.cameras.state.value.connected?.saved?.preferredRoute?.uuid?.toString()
            ?: model.cameras.state.value.connected?.saved?.routes?.firstOrNull()?.id?.uuid?.toString()

    override suspend fun leaveCameraNetwork(): Boolean {
        model.backend.disconnect()
        return true
    }

    override suspend fun rejoinCameraNetwork(cameraId: String?, routeId: String?): Boolean {
        val camera = model.cameras.state.value.saved.firstOrNull { it.id == cameraId } ?: return false
        val route = routeId?.let { id -> camera.routes.firstOrNull { it.id.uuid.toString() == id }?.id }
            ?: camera.preferredRoute
            ?: camera.routes.firstOrNull()?.id
        model.cameras.connect(camera, route)
        return true
    }

    override suspend fun waitUntilLive(cameraId: String?): Boolean =
        model.backend.phase.value == com.opencapture.opencine.insta360.shell.ConnectionPhase.LIVE &&
            (cameraId == null || model.cameras.state.value.connected?.saved?.id == cameraId)
}
