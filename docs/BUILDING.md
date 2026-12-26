# Building and installing

## Toolchain

Use JDK 17 and the included Gradle 8.13 wrapper. Android Studio can install the Android SDK. Install platform 36, Build Tools 35.0.0 and platform-tools:

```sh
sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
```

Set `ANDROID_HOME` to your SDK directory, or create an untracked `local.properties` containing `sdk.dir=/absolute/path/to/Android/sdk`. Set `JAVA_HOME` to JDK 17 if your shell uses another Java version. On Windows, use `gradlew.bat` in place of `./gradlew`.

No Strava credentials, map API key or connected device are needed to build or run unit tests.

## Local checks and APKs

```sh
./gradlew --no-daemon :core:test :phone:testDebugUnitTest \
  :phone:assembleDebug :phone:lintDebug :wear:lintDebug \
  :phone:assembleDebugAndroidTest :wear:assembleDebugAndroidTest
```

Outputs:

- Phone: `phone/build/outputs/apk/debug/phone-debug.apk`
- Watch: `wear/build/outputs/apk/debug/wear-debug.apk`
- Reports: each module's `build/reports/`

Building a phone variant builds the corresponding watch variant and embeds its APK and metadata in phone assets. The phone's **Settings → Watch setup** can save/share it. This does not automatically install anything on a watch.

Run the dependency-free legacy relay tests separately with Node.js 22+:

```sh
cd server
node --test
```

## Install on a phone and watch

Enable USB debugging on the phone. On the watch, enable Developer options → Wireless debugging. The pairing port and connection port are different:

```sh
adb devices -l
adb pair WATCH_IP:PAIRING_PORT
adb connect WATCH_IP:CONNECTION_PORT
adb -s PHONE_SERIAL install -r phone/build/outputs/apk/debug/phone-debug.apk
adb -s WATCH_IP:CONNECTION_PORT install -r wear/build/outputs/apk/debug/wear-debug.apk
```

Enter the code displayed by the watch when `adb pair` prompts. Use the current addresses/ports from your devices. Grant the requested permissions when opening each app.

**Select the correct APK and device.** Both apps use `dev.trailpulse.app`; installing the watch APK on a phone replaces the phone package and cannot run there. Recover by installing the phone APK with `-r`, without clearing app storage.

## Signing and updates

Phone and watch must use the same package ID and signing certificate for Wear Data Layer. The default debug key is generated locally, so debug builds from another computer or a GitHub Actions run may not update an existing install. Retain the original signing key privately for compatible updates. Do not uninstall an app containing recordings merely to bypass a signing mismatch.

The automatic publishing job restores the original development key from a private GitHub Actions secret and verifies its certificate before publishing both APKs. Use the [published APKs](https://github.com/pjacobs4/trailpulse#download-apks) for compatible updates; ordinary CI debug artifacts still use an ephemeral key. See [PUBLISHING.md](PUBLISHING.md) for setup. No signing keys are included in this repository.

To reproduce a publishing build locally, set `TRAILPULSE_SIGNING_STORE_FILE` to the original private development keystore and pass `-PciVersionCode=NUMBER -PciVersionSuffix=dev.NUMBER` to Gradle. These overrides affect both apps and the bundled installer. Choose a code above the installed version only when intentionally distributing an update. Defaults remain unchanged for ordinary local builds. Unsigned release-variant outputs are not ready to sideload; Play Store production distribution needs a separately managed release process.

## Device tests

Use test devices and keep real rides idle. Instrumentation tests include isolated database tests and UI gesture/display checks. Device permissions and a suitable unlocked screen may be needed.

```sh
ANDROID_SERIAL=PHONE_SERIAL ./gradlew :phone:connectedDebugAndroidTest
ANDROID_SERIAL=WATCH_IP:CONNECTION_PORT ./gradlew :wear:connectedDebugAndroidTest
```

Do not run these commands against both device types indiscriminately: the phone and watch have different APKs despite sharing an application ID. Tests do not establish moving telemetry accuracy, long screen-off reliability or Strava production acceptance.
