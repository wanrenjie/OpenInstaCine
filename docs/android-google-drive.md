# Android Google Drive delivery

Android can upload cached camera originals to the operator's Google Drive. iOS
keeps Frame.io as its remote destination.

## What the operator does

1. Open Media and tap **Sign in to Google Drive**.
2. Sign in with Google and pick or create a folder. The default folder is
   `OpenInstaCine`.
3. Select clips, open Share, then choose **Google Drive**.
4. If the phone is on the camera's Wi-Fi, confirm the hop. OpenInstaCine caches
   the originals, leaves the camera network, uploads, then rejoins the same
   saved camera.

Sign-in tokens stay in the Android Keystore. Upload history stays on the phone
so a later share can skip clips already confirmed on Drive.

The shared delivery popup still lists Google Drive under Coming soon until
OpenCine changes that list. The selectable Google Drive destination is the
working upload path.

## Build configuration

Drive fails closed until this install can ask Google for access:

- Google Play services on the phone, with an Android OAuth client for
  `com.opencapture.openinstacine` and `com.opencapture.openinstacine.debug`,
  each registered with that build's SHA-1, or
- a Web client ID in ignored `Apps/Android/google-drive.local.properties` or
  `GOOGLE_DRIVE_WEB_CLIENT_ID`.

Copy [`Apps/Android/google-drive.local.properties.example`](../Apps/Android/google-drive.local.properties.example).
Enable the Drive API. For the browser fallback, add the redirect
`openinstacine-drive://oauth` to the Web client.

Never commit a filled properties file, client secrets, or tokens.

## Limits

- Multiview tiles cannot leave the camera network. Upload from a single camera.
- Camera AP (`192.168.42.x`) has no internet, so a remote upload hops off that
  Wi-Fi first.
- Play Services access lasts about an hour and is renewed silently when the
  grant is still valid. A Web client ID is what keeps a refresh token.
- Real Google consent, Drive upload and camera rejoin still need a physical
  phone and a Luna.
