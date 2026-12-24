# Building and verifying releases

Dayfold uses the application ID `com.joshfabean.dayfold` starting with 0.3.1. It retains the signing certificate introduced in 0.3.0. Its SHA-256 fingerprint is

```text
37afb495b57b00e8d3df617bbd40637a86347c6fa77197dc80ab681f1b1b7f83
```

## Verify 0.3.1

Download `Dayfold-0.3.1.apk` and `SHA256SUMS` from [the release](https://github.com/fabean/dayfold/releases/tag/v0.3.1). From the download directory, run these commands with Android SDK Build Tools 35.0.0 on your path.

```sh
sha256sum -c SHA256SUMS
aapt dump badging Dayfold-0.3.1.apk | head -1
apksigner verify --verbose --print-certs Dayfold-0.3.1.apk
```

Check that the package is `com.joshfabean.dayfold` with version code 4. Confirm that the APK has one signer and that the certificate SHA-256 digest matches the fingerprint above. The checksum covers the entire APK and changes with each release.

## Rebuild from source

Use Linux, JDK 17, Android SDK platform 36, Build Tools 35.0.0 and the checked-in Gradle wrapper. Set `ANDROID_HOME` to the SDK directory. Install [apksigcopier](https://github.com/obfusk/apksigcopier) for the comparison. Starting in the download directory, run

```sh
git clone --branch v0.3.1 --depth 1 https://github.com/fabean/dayfold.git
cd dayfold
./gradlew --no-build-cache :app:assembleRelease
apksigcopier compare --unsigned ../Dayfold-0.3.1.apk \
    app/build/outputs/apk/release/app-release-unsigned.apk
```

The release build is unsigned and requires no secrets. The comparison copies the published signature onto the rebuilt APK and verifies it. See [F-Droid reproducible builds](https://f-droid.org/en/docs/Reproducible_Builds/) for the verification process.

The [F-Droid metadata](fdroid/com.joshfabean.dayfold.yml) is a proposed recipe for fdroiddata. Before submitting it, resolve the tag to a commit with `git rev-parse 'v0.3.1^{commit}'` and use that full hash in the build entry. F-Droid review and publication are separate steps.

## Make a release

1. Increment both version fields in `app/build.gradle.kts`, add the version code’s Fastlane changelog and update the F-Droid recipe. Run `./gradlew testDebugUnitTest lintDebug`.
2. From a clean, trusted checkout, set `DAYFOLD_KEYSTORE` to the absolute path of the external PKCS12 keystore with alias `dayfold`. Pipe the password from your secret manager to the signing task through standard input. Never include credentials in the project, command arguments or logs.

   ```sh
   ./gradlew --no-daemon --no-configuration-cache --no-build-cache :app:signDayfoldRelease
   ```

3. In `app/build/outputs/apk/release/`, check the signed APK’s version and certificate. Verify it against a separate clean build as above and test it on Android. Generate `SHA256SUMS` with `sha256sum Dayfold-<version>.apk > SHA256SUMS`, substituting the version.
4. Tag the verified commit with `v<version>`. Publish only the signed APK and checksum file as release assets. Keep an encrypted backup of the keystore and recovery information away from the build machine.
