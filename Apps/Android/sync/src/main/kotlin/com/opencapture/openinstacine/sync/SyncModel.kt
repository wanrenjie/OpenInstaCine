package com.opencapture.openinstacine.sync

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opencapture.opencine.appkit.AppIntegration
import com.opencapture.opencine.appkit.CamerasModel
import com.opencapture.opencine.appkit.SavedCamerasStore
import com.opencapture.opencine.appkit.stored
import com.opencapture.opencine.core.SavedCamera
import com.opencapture.opencine.insta360.luna.LunaBackend
import com.opencapture.opencine.insta360.luna.LunaFailures
import com.opencapture.opencine.insta360.luna.LunaIntegration
import com.opencapture.opencine.media.CameraMediaBrowse
import com.opencapture.opencine.media.CameraMediaService
import com.opencapture.opencine.media.MediaAsset
import com.opencapture.opencine.media.MediaByteSink
import com.opencapture.opencine.media.MediaRepresentationRole
import com.opencapture.opencine.platform.CameraWifiCredentialStore
import com.opencapture.opencine.platform.CameraWifiStorageConfiguration
import com.opencapture.openinstacine.sync.drive.GoogleDriveController
import com.opencapture.openinstacine.sync.drive.LunaGoogleDriveHop
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Browse the connected Luna and upload cached originals to Google Drive. */
class SyncModel(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wifi = CameraWifiCredentialStore(
        appContext,
        CameraWifiStorageConfiguration(
            preferencesName = "openpocketcine.camera-wifi",
            keyAlias = "openpocketcine.camera-wifi",
            ssidKeySuffix = ".ssid",
            passwordKeySuffix = ".password",
            ssidIndexPrefix = "ssid:",
        ),
    )
    val backend = LunaBackend(
        appContext,
        savedWifi = wifi::load,
        saveWifi = wifi::save,
        forgetWifi = wifi::remove,
        mediaTransfer = SyncTransfer(),
        appName = "OpenInstaCine Sync",
    )
    val cameras = CamerasModel(
        listOf(AppIntegration(LunaIntegration(backend))),
        SavedCamerasStore(
            appContext.getSharedPreferences("openpocketcine.cameras", Context.MODE_PRIVATE).stored("document"),
            SavedCamerasStore.Legacy(
                appContext.getSharedPreferences("openpocketcine.saved-cameras", Context.MODE_PRIVATE).stored("records-json"),
                com.opencapture.opencine.appkit.BodyRecordsV0(
                    LunaFailures.INTEGRATION,
                    com.opencapture.opencine.appkit.BodyRecordsV0.Dates.EPOCH_MILLISECONDS,
                ),
                "openpocketcine.saved-cameras",
            ),
        ),
        scope,
    )
    val drive = GoogleDriveController(
        appContext,
        hopCamera = LunaGoogleDriveHop(this),
        borrowed = { false },
        cameraId = { cameras.state.value.connected?.saved?.id },
        scope = scope,
    )

    var assets by mutableStateOf<List<MediaAsset>>(emptyList())
        private set
    var thumbnails by mutableStateOf<Map<String, ByteArray>>(emptyMap())
        private set
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var driveSheetOpen by mutableStateOf(false)

    private var browse: CameraMediaBrowse? = null
    private val cacheDir = File(appContext.cacheDir, "media").also { it.mkdirs() }

    fun startScan() = backend.startScan()

    fun connect(camera: SavedCamera) = cameras.connect(camera)

    fun connectNearby(id: String) = cameras.openNearby(id)

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun refreshMedia() {
        val service = cameras.state.value.connected?.services?.get<CameraMediaService>() ?: run {
            status = "Connect a camera to browse its clips."
            return
        }
        scope.launch {
            busy = true
            status = "Reading the camera…"
            try {
                browse?.close()
                val opened = service.openBrowse()
                browse = opened
                val cursor = opened.catalog()
                val listed = mutableListOf<MediaAsset>()
                try {
                    while (true) {
                        val delta = cursor.next() ?: break
                        if (delta.reset) listed.clear()
                        listed.removeAll { asset -> delta.removed.any { it == asset.id } }
                        listed += delta.upserts
                        if (delta.complete) break
                    }
                } finally {
                    cursor.close()
                }
                assets = listed.distinctBy { it.id.rawValue }
                status = if (assets.isEmpty()) "No clips on this camera." else null
                assets.forEach { asset -> loadThumbnail(opened, asset) }
            } catch (error: Exception) {
                status = error.message ?: "Couldn't read the camera."
            } finally {
                busy = false
            }
        }
    }

    fun syncSelected() {
        val chosen = assets.filter { it.id.rawValue in selected }
        if (chosen.isEmpty()) {
            status = "Select at least one clip."
            return
        }
        if (!drive.isConnected) {
            driveSheetOpen = true
            status = "Sign in to Google Drive first."
            return
        }
        scope.launch {
            busy = true
            try {
                val files = chosen.map { asset -> asset to download(asset) }
                val hop = drive.remoteService().internet
                val lease = if (hop.needsHop()) hop.begin() else null
                try {
                    if (lease != null && !hop.wait(lease)) {
                        throw IllegalStateException("Couldn't reach the internet after leaving the camera Wi-Fi.")
                    }
                    files.forEachIndexed { index, (asset, file) ->
                        status = "Uploading ${index + 1} of ${files.size}"
                        drive.uploadLocal(file, asset.filename) { }
                    }
                    status = "Uploaded ${files.size} clip${if (files.size == 1) "" else "s"} to Google Drive."
                } finally {
                    if (lease != null) hop.restoreEntered(lease)
                }
            } catch (error: Exception) {
                status = error.message ?: "Upload failed."
            } finally {
                busy = false
            }
        }
    }

    fun localFile(asset: MediaAsset): File = File(cacheDir, safeName(asset))

    private suspend fun download(asset: MediaAsset): File {
        val existing = localFile(asset)
        val expected = asset.representations.firstOrNull { it.role == MediaRepresentationRole.ORIGINAL }?.byteCount
        if (existing.isFile && (expected == null || existing.length() == expected)) return existing
        val opened = browse ?: throw IllegalStateException("Open the camera album first.")
        val transfers = opened.transfers ?: throw IllegalStateException("This camera cannot download clips.")
        val representation = asset.representations.firstOrNull { it.role == MediaRepresentationRole.ORIGINAL }
            ?: throw IllegalStateException("This clip has no original file.")
        status = "Downloading ${asset.filename}"
        existing.parentFile?.mkdirs()
        existing.outputStream().use { output ->
            transfers.transfer(representation.id, object : MediaByteSink {
                override suspend fun write(chunk: ByteArray) {
                    withContext(Dispatchers.IO) { output.write(chunk) }
                }
            })
        }
        return existing
    }

    private fun loadThumbnail(opened: CameraMediaBrowse, asset: MediaAsset) {
        val thumbnailsService = opened.thumbnails ?: return
        scope.launch {
            val bytes = runCatching { thumbnailsService.thumbnail(asset.id) }.getOrNull() ?: return@launch
            thumbnails = thumbnails + (asset.id.rawValue to bytes)
        }
    }

    private fun safeName(asset: MediaAsset): String =
        asset.filename.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { asset.id.rawValue }
}
