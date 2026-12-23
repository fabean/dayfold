# Dayfold

Dayfold is a native Kotlin and Jetpack Compose live wallpaper for Android 9 or newer. It runs independently of the Keel game engine.

## Use it

1. Install the APK and open Dayfold.
2. Enter your Immich URL, such as `https://photos.example.org`. An optional trailing `/api` is accepted. Use your Immich email and password, or choose **API key**. For an SSO-only account, create a key in Immich with `album.read`, `asset.read` and `asset.view`.
3. Select an album. Keep the app open for the initial download. Dayfold saves Immich's preview resolution for each available still photo in app-private storage. This needs enough free space for both albums when switching. Videos, locked, hidden and trashed assets are skipped.
4. Enable **On every unlock**, **On a timer**, or both. Tap the interval to choose 1–10,080 minutes. An unlock or **Next** restarts the timer. Shuffle avoids immediate repeats when there are at least two photos.
5. Tap **Set live wallpaper** and confirm in Android. The system decides which screens are available. Anyone who can see your lock screen can see photos you put there.

Rotation works offline. While hidden, the wallpaper sleeps and catches up on elapsed intervals when visible again. Unlock rotation uses Android's user-present event while Dayfold is active. Device lock settings and vendor behavior can affect event delivery.

**Sync now** refreshes the current album. Android also schedules a refresh about every six hours on unmetered networks, subject to system power and scheduling limits. A complete successful sync removes obsolete local copies. An interrupted download keeps the last complete album. An empty album after refresh gives a solid background.

## Privacy and compatibility

The app talks directly to your server. Use HTTPS. HTTP requires explicit consent and a private IPv4 or loopback address. Anyone on the network who can observe that connection could read credentials and images. Redirects are disabled. Use the final server URL.

The password is used for login only. The resulting session token or API key is encrypted using Android Keystore. Photo files are in the app's private no-backup directory. Sign out to delete local copies and clear the saved credential. Dayfold attempts to close password sessions on the server. An offline logout cannot revoke a remote session. Revoke API keys in Immich.

The client supports album responses containing assets and album-scoped metadata search. Immich 3.0–3.1 uses numbered pages and 3.2+ uses cursors. See the [Immich API schema](https://github.com/immich-app/immich/blob/v4.0.1/open-api/immich-openapi-specs.json) and [Android wallpaper engine](https://developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine).

## Build

Use JDK 17, Android SDK platform 36 and build tools 35.0.0. Point `ANDROID_HOME` at the SDK or set `sdk.dir` in an untracked `local.properties`. From this directory run

```sh
./gradlew testDebugUnitTest lintDebug assembleLocal
adb install -r app/build/outputs/apk/local/app-local.apk
```

The local build is non-debuggable and signed with the machine's Android debug key for sideloading. Use the same signing key for updates. The release variant needs separate signing before distribution.

## Verification

The unit tests use a local HTTP fixture. For a device check, choose an album with three distinct photos and a video. Set a one-minute timer and apply Dayfold. Disconnect the server and check a visible timed transition, then lock and unlock the device. Verify one advance per unlock. Reconnect and try a failed album switch, a successful switch and sign-out. Confirm older images no longer appear after the successful switch.
