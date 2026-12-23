package com.opencapture.openinstacine.monitor.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.opencapture.opencine.appkit.MediaShare
import com.opencapture.opencine.appkit.MonitorDeliveryExportService
import com.opencapture.opencine.appkit.MonitorDeliveryFileFacts
import com.opencapture.opencine.appkit.MonitorDeliveryOriginalService
import com.opencapture.opencine.cameracontrols.LocalMonitorDeliveryCoordinator
import com.opencapture.opencine.cameracontrols.MonitorOperatorDeliveryHost
import com.opencapture.opencine.cameracontrols.MonitorOperatorDeliveryRemote
import com.opencapture.opencine.cameracontrols.MonitorOperatorDeliverySelection
import com.opencapture.opencine.cameracontrols.MonitorOriginalDeliveryHost
import com.opencapture.opencine.cameracontrols.MonitorOriginalDeliverySource
import com.opencapture.opencine.vocabulary.MediaFile
import com.opencapture.opencine.vocabulary.MediaHTTP
import com.opencapture.openinstacine.monitor.drive.GoogleDriveController
import com.opencapture.openinstacine.monitor.drive.GoogleDriveFolder
import com.opencapture.openinstacine.monitor.drive.GoogleDriveInternetLease

/** The app's gallery share namespace; the root chrome presents what a delivery run prepared. */
val InstaMediaShare = MediaShare(album = "OpenInstaCine")

/** Captured canonical original IO only; the app-scoped coordinator owns every run. */
@Composable
fun MediaDeliveryHost(
    files: List<MediaFile>?, controller: LunaMediaPlaybackAdapter, onDismissPopup: () -> Unit,
    onPresentationChange: (Boolean) -> Unit = {},
    drive: GoogleDriveController? = null,
) {
    val context = LocalContext.current.applicationContext
    val source = remember(controller) {
        MonitorOriginalDeliverySource(controller.library, controller::record,
            fileFacts = { MonitorDeliveryFileFacts(it.filename, it.sizeBytes.takeIf { bytes -> bytes > 0 }) },
            connected = { controller.isLive },
            originals = MonitorDeliveryOriginalService(controller::isDownloaded,
                acquire = controller::download, progress = { controller.downloadProgress[it.path] },
                rate = controller::downloadRate),
            // No native conversion service was advertised on this platform; the true original is delivered.
            exporter = MonitorDeliveryExportService { file, _ -> controller.localFile(file) })
    }
    val photos = remember(context) { InstaMediaShare.photos(context) { MediaHTTP.playbackMIMEType(it.name) } }
    val coordinator = LocalMonitorDeliveryCoordinator.current
    if (drive == null || coordinator == null) {
        MonitorOriginalDeliveryHost(files, source, photos, onDismissPopup, onPresentationChange)
        return
    }
    val remote = remember(drive) {
        MonitorOperatorDeliveryRemote<MediaFile, GoogleDriveFolder, List<GoogleDriveFolder>, GoogleDriveInternetLease>(
            drive.remoteService(), drive::remoteRun)
    }
    val selection = remember(source, files, remote) {
        files?.let { selected -> source.admission(selected)?.let { admission ->
            MonitorOperatorDeliverySelection<MediaFile, Unit, Unit, GoogleDriveFolder, List<GoogleDriveFolder>, GoogleDriveInternetLease>(
                selected, facts = { source.selection(selected) },
                admission = admission, source = source.source(), photos = photos, remote = remote)
        } }
    }
    MonitorOperatorDeliveryHost(selection, onDismissPopup, coordinator, onPresentationChange)
}
