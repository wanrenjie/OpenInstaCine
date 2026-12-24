# OpenInstaCine Sync

OpenInstaCine Sync is the Android app for browsing a Luna and uploading clips
to Google Drive. It does not include live view, scopes, LUTs, or camera control.

Install it beside the monitor app. Its application id is
`com.opencapture.openinstacine.sync`, and the debug build uses
`com.opencapture.openinstacine.sync.debug`.

## Use

1. Allow Nearby devices.
2. Tap a nearby or saved Luna and approve the phone on the camera.
3. The album lists the camera's clips and photos. Tap a name to open a file
   already downloaded to this phone.
4. Sign in to Google Drive, select clips, then Upload selected.

The camera Wi-Fi has no internet. Upload leaves that network, sends the files,
then reconnects the same camera.

Drive sign-in uses the same local Web client ID as the monitor app, and needs
an Android OAuth client for the Sync package names and their SHA-1. See
[Android Google Drive](android-google-drive.md).

## Build

```sh
cd Apps/Android && ./gradlew :sync:assembleDebug
```

The APK is `Apps/Android/sync/build/outputs/apk/debug/sync-debug.apk`.
Real camera browse and Drive upload still need a phone and a Luna.
