package com.opencapture.openinstacine.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.opencapture.opencine.appkit.DiscoveryPermissions
import com.opencapture.opencine.media.MediaAsset
import com.opencapture.openinstacine.sync.drive.AndroidGoogleDriveAuthorizer
import com.opencapture.openinstacine.sync.drive.GoogleDriveAccountSheet
import com.opencapture.openinstacine.sync.drive.GoogleDriveRedirectActivity
import com.opencapture.openinstacine.sync.drive.rememberDriveActivity
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var model: SyncModel
    private val driveRedirect = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val callback = intent?.getStringExtra(GoogleDriveRedirectActivity.EXTRA_CALLBACK) ?: return
            lifecycleScope.launch { model.drive.completeRedirect(callback) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = SyncModel(applicationContext)
        model.drive.hostActivity = this
        ContextCompat.registerReceiver(
            this,
            driveRedirect,
            IntentFilter(GoogleDriveRedirectActivity.ACTION_REDIRECT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        setContent { SyncScreen(model, ::openLocal) }
    }

    override fun onResume() {
        super.onResume()
        if (::model.isInitialized) {
            model.drive.hostActivity = this
            model.drive.refresh()
        }
    }

    @Deprecated("Play Services authorization still returns through the activity result.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == AndroidGoogleDriveAuthorizer.REQUEST_CODE && ::model.isInitialized) {
            lifecycleScope.launch { model.drive.completeResolution(this@MainActivity, data) }
        }
    }

    override fun onDestroy() {
        if (::model.isInitialized) model.drive.hostActivity = null
        runCatching { unregisterReceiver(driveRedirect) }
        super.onDestroy()
    }

    private fun openLocal(asset: MediaAsset) {
        val file = model.localFile(asset)
        if (!file.isFile) {
            model.refreshMedia()
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, if (asset.kind?.name == "PHOTO") "image/*" else "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}

@Composable
private fun SyncScreen(model: SyncModel, onOpen: (MediaAsset) -> Unit) {
    val cameras by model.cameras.state.collectAsState()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (DiscoveryPermissions.discovery().all { permission -> it[permission] == true }) model.startScan()
    }
    LaunchedEffect(Unit) {
        permission.launch(DiscoveryPermissions.discovery().toTypedArray())
    }
    LaunchedEffect(cameras.connected?.saved?.id) {
        if (cameras.connected != null) model.refreshMedia()
    }
    Column(Modifier.fillMaxSize().background(Color(0xFF0E0E0E)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("OpenInstaCine Sync", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(
            cameras.connected?.saved?.name ?: cameras.connected?.saved?.advertisedName ?: "Connect a Luna to browse its clips.",
            color = Color(0xFFB8B8B8),
            fontSize = 14.sp,
        )
        model.status?.let { Text(it, color = Color(0xFFFFCF00), fontSize = 13.sp) }
        if (cameras.connected == null) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(cameras.saved, key = { it.id }) { camera ->
                    CameraRow(camera.name ?: camera.advertisedName, "Saved") { model.connect(camera) }
                }
                items(cameras.nearby, key = { it.id }) { sighting ->
                    CameraRow(sighting.camera.name, "Nearby") { model.connectNearby(sighting.id) }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("Refresh") { model.refreshMedia() }
                Action(if (model.drive.isConnected) "Google Drive" else "Sign in to Drive") { model.driveSheetOpen = true }
                Action("Upload selected") { model.syncSelected() }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(model.assets, key = { it.id.rawValue }) { asset ->
                    MediaTile(
                        asset = asset,
                        bytes = model.thumbnails[asset.id.rawValue],
                        selected = asset.id.rawValue in model.selected,
                        onToggle = { model.toggle(asset.id.rawValue) },
                        onOpen = { onOpen(asset) },
                    )
                }
            }
        }
    }
    if (model.driveSheetOpen) {
        GoogleDriveAccountSheet(model.drive, rememberDriveActivity()) { model.driveSheetOpen = false }
    }
}

@Composable
private fun CameraRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(14.dp),
    ) {
        Text(title, color = Color.White, fontSize = 16.sp)
        Text(subtitle, color = Color(0xFFB8B8B8), fontSize = 12.sp)
    }
}

@Composable
private fun MediaTile(asset: MediaAsset, bytes: ByteArray?, selected: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    Column(
        Modifier.border(1.dp, if (selected) Color(0xFFFFCF00) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF1A1A1A), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), asset.filename, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(asset.kind?.name ?: "CLIP", color = Color(0xFFB8B8B8), fontSize = 12.sp)
            }
        }
        Text(asset.filename, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp).clickable(onClick = onOpen))
        Text(if (selected) "Selected" else "Tap to select", color = Color(0xFFB8B8B8), fontSize = 11.sp)
    }
}

@Composable
private fun Action(title: String, onClick: () -> Unit) {
    Text(title, color = Color(0xFFFFCF00), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onClick))
}
