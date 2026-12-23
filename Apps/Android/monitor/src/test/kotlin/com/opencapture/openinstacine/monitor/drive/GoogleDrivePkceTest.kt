package com.opencapture.openinstacine.monitor.drive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PKCE and redirect checks the operator's Drive sign-in depends on. */
class GoogleDrivePkceTest {
    @Test
    fun challengeIsStableAndUrlSafe() {
        val verifier = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG"
        val challenge = GoogleDrivePkce.challenge(verifier)
        assertEquals(challenge, GoogleDrivePkce.challenge(verifier))
        assertTrue(challenge.none { it == '+' || it == '/' || it == '=' })
        assertNotEquals(verifier, challenge)
    }

    @Test
    fun redirectAcceptsOnlyThePendingStateAndCode() {
        val redirect = GoogleDriveConfig.REDIRECT_URI
        val ok = "$redirect?code=abc&state=one"
        assertEquals("abc", GoogleDrivePkce.parseRedirect(ok, redirect, "one"))
        assertNull(GoogleDrivePkce.parseRedirect("$redirect?code=abc&state=two", redirect, "one"))
        assertNull(GoogleDrivePkce.parseRedirect("$redirect?error=access_denied&state=one", redirect, "one"))
        assertNull(GoogleDrivePkce.parseRedirect("https://example.test/oauth?code=abc&state=one", redirect, "one"))
    }

    @Test
    fun authorizationUrlAsksForDriveFileAndPkce() {
        val url = GoogleDrivePkce.authorizationUrl("client.apps.googleusercontent.com", GoogleDriveConfig.REDIRECT_URI, "chal", "st")
        assertTrue(url.startsWith(GoogleDriveConfig.AUTH_URL))
        assertTrue(url.contains("code_challenge=chal"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("state=st"))
        assertTrue(url.contains("drive.file"))
    }
}
