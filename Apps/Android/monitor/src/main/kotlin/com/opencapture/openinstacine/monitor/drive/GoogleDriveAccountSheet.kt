package com.opencapture.openinstacine.monitor.drive

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.opencapture.monitorui.MonitorPalette
import com.opencapture.monitorui.MonitorTypography
import kotlinx.coroutines.launch

/** Sign-in, folder choice and sign-out for Drive delivery. Tokens never appear here. */
@Composable
fun GoogleDriveAccountSheet(
    drive: GoogleDriveController,
    activity: Activity?,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var newFolder by remember { mutableStateOf("") }
    LaunchedEffect(drive.isConnected) {
        drive.refresh()
        if (drive.isConnected) drive.loadFolders()
    }
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(16.dp))
                .background(MonitorPalette.surface)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Google Drive", style = MonitorTypography.text(16f, FontWeight.SemiBold), color = MonitorPalette.text)
            Text(statusLine(drive), style = MonitorTypography.text(12.5f), color = MonitorPalette.muted)
            drive.errorMessage?.let {
                Text(it, style = MonitorTypography.text(12.5f), color = MonitorPalette.accent)
            }
            when (drive.connectionState) {
                GoogleDriveConnectionState.UNCONFIGURED ->
                    Text(
                        "This build has no Google Drive sign-in yet. Add a Web client ID and register the app's SHA-1, then rebuild.",
                        style = MonitorTypography.text(12.5f), color = MonitorPalette.muted,
                    )
                GoogleDriveConnectionState.SIGNED_OUT, GoogleDriveConnectionState.ERROR, GoogleDriveConnectionState.AUTHORIZING ->
                    Action("Sign in to Google Drive") {
                        val host = activity ?: return@Action
                        scope.launch { drive.signIn(host) }
                    }
                GoogleDriveConnectionState.CONNECTED -> {
                    Text("Upload folder", style = MonitorTypography.text(12f, FontWeight.SemiBold), color = MonitorPalette.text)
                    drive.folders.forEach { folder ->
                        val selected = folder.id == drive.selectedFolder?.id
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (selected) MonitorPalette.accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f))
                                .clickable { drive.selectFolder(folder) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(folder.name, Modifier.weight(1f), style = MonitorTypography.text(13f), color = MonitorPalette.text)
                            if (selected) Text("Selected", style = MonitorTypography.text(11f), color = MonitorPalette.accent)
                        }
                    }
                    TextField(newFolder, { newFolder = it }, label = { Text("New folder") }, modifier = Modifier.fillMaxWidth())
                    Action("Create folder") {
                        val name = newFolder
                        newFolder = ""
                        scope.launch { drive.createFolder(name) }
                    }
                    Action("Sign out") { drive.signOut() }
                }
            }
            Action("Close", onClose)
        }
    }
}

@Composable
private fun Action(title: String, onClick: () -> Unit) {
    Text(
        title,
        style = MonitorTypography.text(13f, FontWeight.SemiBold),
        color = MonitorPalette.accent,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    )
}

private fun statusLine(drive: GoogleDriveController): String = when (drive.connectionState) {
    GoogleDriveConnectionState.UNCONFIGURED -> "Not configured"
    GoogleDriveConnectionState.SIGNED_OUT -> "Signed out"
    GoogleDriveConnectionState.AUTHORIZING -> "Waiting for Google…"
    GoogleDriveConnectionState.CONNECTED -> drive.accountEmail?.let { "Signed in as $it" } ?: "Signed in"
    GoogleDriveConnectionState.ERROR -> "Sign-in failed"
}

@Composable
fun rememberDriveActivity(): Activity? = LocalActivity.current as? Activity
