package com.opencapture.openinstacine.monitor.drive

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Drive HTTP mapping: folder listing, token errors, and a refused upload never leak the body. */
class GoogleDriveHttpTest {
    @Test
    fun listsFoldersFromDriveJson() {
        withServer({ exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { it.write("""{"files":[{"id":"f1","name":"OpenInstaCine"},{"id":"","name":"skip"}]}""".toByteArray()) }
        }) { base ->
            val folders = GoogleDriveHttp(filesUrl = "$base/files").listFolders("token")
            assertEquals(listOf(GoogleDriveFolder("f1", "OpenInstaCine")), folders)
        }
    }

    @Test
    fun expiredSessionIsNamedWithoutTheResponseBody() {
        withServer({ exchange ->
            exchange.sendResponseHeaders(401, 0)
            exchange.responseBody.use { it.write("""{"error":"secret-token-should-not-leak"}""".toByteArray()) }
        }) { base ->
            val error = assertFailsWith<GoogleDriveException> { GoogleDriveHttp(filesUrl = "$base/files").listFolders("token") }
            assertEquals("Your Google Drive session expired. Sign in again.", error.message)
            assertTrue(error.message!!.contains("secret").not())
        }
    }

    @Test
    fun emptyClipIsRefusedBeforeUpload() {
        val empty = File.createTempFile("drive-empty", ".mp4").apply { writeBytes(ByteArray(0)); deleteOnExit() }
        val error = assertFailsWith<GoogleDriveException> {
            GoogleDriveHttp().upload("token", "folder", empty, "clip.mp4", "video/mp4") {}
        }
        assertEquals("The clip is empty.", error.message)
    }

    private fun withServer(handler: (com.sun.net.httpserver.HttpExchange) -> Unit, body: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { handler(it) }
        server.start()
        try {
            body("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }
}
