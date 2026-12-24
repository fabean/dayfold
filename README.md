# Dayfold

Dayfold turns your Immich albums into a live wallpaper for Android 9 and newer. Pick a daytime collection, set a different one for night, and double-tap the wallpaper to change photos. Once your albums have synced, the rotation works offline.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="30%" alt="Wallpaper preview and rotation controls">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="30%" alt="Album selection for day and night">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="30%" alt="Exclude or restore individual photos">
</p>

[Releases](https://github.com/fabean/dayfold/releases) · [Store listing](fastlane/metadata/android/en-US/) · [Screenshot credits](SCREENSHOTS.md)

## Use it

1. Install the APK from the [latest release](https://github.com/fabean/dayfold/releases/latest) and open Dayfold. If you installed 0.3.0 or earlier, read [Upgrading](#upgrading) first.
2. Enter your Immich URL, such as `https://photos.example.org`. An optional trailing `/api` is accepted. Use your Immich email and password, or choose **API key**. For an SSO-only account, create a key in Immich with `album.read`, `asset.read` and `asset.view`.
3. Select one or more albums under **Day**. To use a different set at night, choose albums under **Night**. Tap **Save albums** and keep the app open for the initial sync. Dayfold downloads each distinct photo once. Your previous collection stays on disk until the new one is ready.
4. When night albums are selected, tap **Day starts** and **Night starts** to adjust the default 7 AM and 8 PM boundaries in the phone’s local time. Clear night albums to use the daytime rotation around the clock.
5. Tap **Set live wallpaper** and confirm in Android. The system decides which screens are available. Anyone who can see your lock screen can see photos you put there.

## Rotate and filter

- **Double-tap wallpaper** is on by default. Tap an empty part of the home screen twice to advance. Some launchers reserve this gesture or do not pass touches to live wallpapers. You can turn it off independently of other triggers.
- To add the **Next wallpaper** widget, long-press a free area of your home screen, open Widgets, then drag the Dayfold widget into place. It works offline.
- Enable **On every unlock**, **On a timer**, or both. Tap the interval to choose 1–10,080 minutes. Manually advancing or unlocking with the unlock trigger enabled restarts the timer. Shuffle avoids immediate repeats when possible.
- Photo changes crossfade for 550 ms. Android's disabled system animations setting skips the fade. At least two eligible photos are needed to advance.
- **Portrait** and **Landscape** use the dimensions of the cached preview. **All** also includes squares. **Manage photos** lets you exclude or restore individual photos in both rotations. The choices stay on the phone and survive resyncs. An empty rotation shows a solid background until there is a matching photo again.

Dayfold uses private local copies of Immich's preview images. Videos, locked, hidden and trashed assets are skipped. Rotation works offline. While hidden, the wallpaper sleeps and catches up on elapsed intervals and day/night changes when visible again. Unlock rotation uses Android's user-present event while Dayfold is active. Device lock settings and vendor behavior can affect event delivery.

**Sync now** refreshes both groups. Android also schedules a photo refresh about every six hours on unmetered networks, subject to system power and scheduling limits. This only syncs photos. Dayfold has no automatic app updater. Successful syncs remove obsolete local files. A failed download keeps the last complete collection.

## Upgrading

**Coming from 0.3.0 or earlier?** Starting with 0.3.1, Dayfold uses the application ID `com.joshfabean.dayfold`. Android installs this version alongside the old app. The two apps have separate logins, settings and photo caches.

1. Note your old album selections, exclusions and rotation settings. Leave the old app installed while you switch.
2. Install the new APK and tap **Open** in the installer to launch the new copy. Sign in, select your albums, sync and set the live wallpaper again.
3. Replace any Dayfold widgets. After verifying the new wallpaper, sign out of the old app and remove it. Check the version in Android’s app info before uninstalling. Your originals stay in Immich.

Future releases with the same application ID and signing key install over 0.3.1 and keep your local data.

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

The local build is non-debuggable and signed with the machine's Android debug key for sideloading. Use a separate device or emulator for testing because local and official builds share an application ID and use different keys. See [Building and verifying releases](RELEASING.md) for the signing certificate and F-Droid recipe.

## Verification

Unit tests cover the Immich client with a local HTTP fixture, album merging, schedule boundaries, orientation, exclusions and gesture handling. For a device check, choose an album with three distinct photos and a video. Set a one-minute timer and apply Dayfold. Disconnect the server and check a visible timed transition, then lock and unlock the device. Verify one advance per unlock. Reconnect and try a failed album switch, a successful switch and sign-out. Confirm older images no longer appear after the successful switch.

To check interactive controls, add the home screen widget and test a single tap, double-tap, swipe and widget press offline. Verify a single advance and a smooth fade for the double-tap and widget only. Disable the gesture and repeat. Select two overlapping albums and a different night group, verify the unique counts, then exclude a photo and restore it under **Manage photos**. Confirm a day/night boundary change offline.

## License

Dayfold is licensed under the [GNU General Public License, version 3 only](LICENSE) (`GPL-3.0-only`). Third-party components retain their respective licenses. See [screenshot credits](SCREENSHOTS.md) for the photographs used in the store listing.
