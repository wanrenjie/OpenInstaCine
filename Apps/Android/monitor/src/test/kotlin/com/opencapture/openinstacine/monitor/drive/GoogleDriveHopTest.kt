package com.opencapture.openinstacine.monitor.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Leaving camera Wi-Fi for Drive, then rejoining the same saved camera. */
class GoogleDriveHopTest {
    @Test
    fun cameraAccessPointNeedsAHopEvenOnABorrowedTile() {
        val hop = hop(GoogleDriveNetworkState.CAMERA_ACCESS_POINT, borrowed = true)
        assertTrue(hop.needsHop())
        assertFailsWith<GoogleDriveException> { hop.claim() }
    }

    @Test
    fun stationInternetSkipsTheHop() {
        val hop = hop(GoogleDriveNetworkState.ONLINE, borrowed = false)
        assertFalse(hop.needsHop())
    }

    @Test
    fun hopLeavesWaitsForInternetAndRejoinsTheSameCamera() = runTest {
        val camera = FakeCamera()
        val reachability = FakeReachability(GoogleDriveNetworkState.CAMERA_ACCESS_POINT)
        val hop = GoogleDriveHop(reachability, camera, borrowed = { false }, pause = { }, clock = { 0L })
        val lease = hop.claim()!!
        assertTrue(hop.owns(lease))
        assertTrue(hop.leave(lease))
        assertTrue(camera.left)
        reachability.state = GoogleDriveNetworkState.ONLINE
        assertTrue(hop.waitForInternet(lease))
        hop.restore(lease)
        assertTrue(camera.rejoined)
        assertEquals("cam-1", camera.rejoinedCamera)
        assertEquals("route-ap", camera.rejoinedRoute)
        assertNull(hop.lease)
        assertNull(hop.routeNote)
    }

    @Test
    fun aFailedRejoinIsReportedAfterTheUpload() = runTest {
        val camera = FakeCamera(live = false)
        val hop = GoogleDriveHop(FakeReachability(GoogleDriveNetworkState.CAMERA_ACCESS_POINT), camera, borrowed = { false },
            rejoinWaitMillis = 0L, pause = { }, clock = { 0L })
        val lease = hop.claim()!!
        hop.leave(lease)
        hop.restore(lease)
        assertTrue(hop.routeNote!!.contains("could not verify"))
    }

    private fun hop(state: GoogleDriveNetworkState, borrowed: Boolean) =
        GoogleDriveHop(FakeReachability(state), FakeCamera(), borrowed = { borrowed })

    private class FakeReachability(var state: GoogleDriveNetworkState) : GoogleDriveReachability {
        override fun state() = state
    }

    private class FakeCamera(private val live: Boolean = true) : GoogleDriveCameraHop {
        override val cameraId = "cam-1"
        override val routeId = "route-ap"
        var left = false
        var rejoined = false
        var rejoinedCamera: String? = null
        var rejoinedRoute: String? = null
        override suspend fun leaveCameraNetwork(): Boolean { left = true; return true }
        override suspend fun rejoinCameraNetwork(cameraId: String?, routeId: String?): Boolean {
            rejoined = true; rejoinedCamera = cameraId; rejoinedRoute = routeId; return true
        }
        override suspend fun waitUntilLive(cameraId: String?) = live && cameraId == this.cameraId
    }
}
