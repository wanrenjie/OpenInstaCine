package com.opencapture.openinstacine.monitor.drive

import kotlin.test.Test
import kotlin.test.assertEquals

/** Camera Wi-Fi has no internet; Drive must hop before it uploads. */
class GoogleDriveReachabilityTest {
    @Test
    fun boundCameraNetworkWithoutInternetIsTheAccessPoint() {
        assertEquals(
            GoogleDriveNetworkState.CAMERA_ACCESS_POINT,
            GoogleDriveReachabilityPolicy.state(
                GoogleDriveNetworkSnapshot(processBound = true, boundNetworkHasValidatedInternet = false, activeNetworkHasValidatedInternet = true),
            ),
        )
    }

    @Test
    fun validatedInternetIsOnlineWhetherOrNotTheProcessIsBound() {
        assertEquals(
            GoogleDriveNetworkState.ONLINE,
            GoogleDriveReachabilityPolicy.state(
                GoogleDriveNetworkSnapshot(processBound = true, boundNetworkHasValidatedInternet = true, activeNetworkHasValidatedInternet = false),
            ),
        )
        assertEquals(
            GoogleDriveNetworkState.ONLINE,
            GoogleDriveReachabilityPolicy.state(
                GoogleDriveNetworkSnapshot(processBound = false, boundNetworkHasValidatedInternet = false, activeNetworkHasValidatedInternet = true),
            ),
        )
    }

    @Test
    fun noValidatedRouteIsOffline() {
        assertEquals(
            GoogleDriveNetworkState.OFFLINE,
            GoogleDriveReachabilityPolicy.state(
                GoogleDriveNetworkSnapshot(processBound = false, boundNetworkHasValidatedInternet = false, activeNetworkHasValidatedInternet = false),
            ),
        )
    }
}
