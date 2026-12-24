package com.opencapture.openinstacine.sync

import com.opencapture.opencine.insta360.shell.LunaMediaTransferPort
import com.opencapture.opencine.media.MediaByteSink
import com.opencapture.opencine.media.MediaTransferReceipt
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Camera-network HTTP download. The Luna backend binds this process to the camera Wi-Fi. */
class SyncTransfer : LunaMediaTransferPort {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    override suspend fun transfer(url: String, sink: MediaByteSink): MediaTransferReceipt =
        transfer(url, null, sink)

    override suspend fun transfer(url: String, expectedByteCount: Long?, sink: MediaByteSink): MediaTransferReceipt =
        withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url).header("Accept", "*/*").get().build()).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("Camera download failed.")
                val body = response.body
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer.copyOf(read))
                        total += read
                    }
                }
                MediaTransferReceipt(total, expectedByteCount)
            }
        }
}
