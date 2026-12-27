<p align="center">
  <img src="phone/src/main/res/drawable-nodpi/trailpulse_launcher_art.png" width="112" alt="TrailPulse mountain and trail icon">
</p>

# TrailPulse

Android and Wear OS ride recording for Shimano STEPS e-bikes. Combine bike telemetry, phone GPS and watch heart rate, review synchronized maps and plots, and upload saved rides to Strava as **E-Mountain Bike Rides**.

[![Build](https://github.com/pjacobs4/trailpulse/actions/workflows/build.yml/badge.svg)](https://github.com/pjacobs4/trailpulse/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**Development software.** Tested with an SC-E7000-equipped Shimano EP8 bike and Pixel watches. Matching Bluetooth services do not guarantee support for every Shimano model or firmware. This is an independent project, not an official Shimano, Google or Strava app.

<!-- trailpulse-downloads:start -->
## Download APKs

<!-- trailpulse-build: 1022 -->
- [Download phone APK — 0.8.0-dev.1022](https://github.com/pjacobs4/trailpulse/releases/download/build-1022/TrailPulse-phone.apk)
- [Download watch APK — 0.5.1-dev.1022](https://github.com/pjacobs4/trailpulse/releases/download/build-1022/TrailPulse-watch.apk)

Install the phone APK on your Android phone and the watch APK on your Wear OS watch. These are development builds. See the [installation instructions](https://github.com/pjacobs4/trailpulse/releases/download/build-1022/INSTALL.txt), [SHA-256 checksums](https://github.com/pjacobs4/trailpulse/releases/download/build-1022/SHA256SUMS.txt), and [release notes](https://github.com/pjacobs4/trailpulse/releases/tag/build-1022).
<!-- trailpulse-downloads:end -->

Successful updates to `main` automatically publish both APKs and refresh these links. See [release publishing](docs/PUBLISHING.md) for setup and troubleshooting.

## Screenshots

Captured from the running Android and Wear OS apps with simulated telemetry and a demo route. No personal recordings, locations or heart-rate data are shown.

### Phone

| Live ride dashboard | Route colored by telemetry |
| --- | --- |
| <img src="docs/screenshots/phone-live.png" width="280" alt="Phone live ride dashboard with demo speed, heart rate, distance, elevation and bike telemetry"> | <img src="docs/screenshots/phone-route.png" width="280" alt="Phone route map with a speed color scale"> |

| Multiple telemetry signals | Recording replay |
| --- | --- |
| <img src="docs/screenshots/phone-telemetry.png" width="280" alt="Phone telemetry plot with selectable signals, y-axis labels and reset controls"> | <img src="docs/screenshots/phone-replay.png" width="280" alt="Saved demo recording with route colors and a replay position slider"> |

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

### Watch

| Live dashboard | Ride controls |
| --- | --- |
| <img src="docs/screenshots/watch-live.png" width="240" alt="Wear OS dashboard showing demo moving time, distance, speed and heart rate"> | <img src="docs/screenshots/watch-controls.png" width="240" alt="Wear OS ride controls with pause and finish buttons"> |

## Features

- Live bike battery, assist mode, raw assist level, cadence and bike speed; GPS, altitude, ascent and descent on the phone.
- Recording through a foreground service, including with the phone screen off; raw accessible BLE events preserved alongside decoded samples.
- Wear OS dashboard with automatic heart rate, crown scrolling, phone-configured fields/order, and remote start, pause and finish controls.
- Battery-saving idle watch behavior: HR preview only while the app is visible and awake, with background HR retained during a ride.
- Configurable battery announcements on the watch with phone fallback.
- Bike discovery by Shimano service UUIDs, saved bikes, per-bike settings and reconnecting to the latest bike.
- Gear estimation from speed/cadence, configurable drivetrain ratios and tolerance, and wheel-circumference calibration using a known gear.
- Live route and recording replay with a position slider, selectable route colors, per-ride color ranges, and combined plots with zoom, pan and reset.
- Finish → Save/Delete, rename, search and recoverable recording removal. Original data is retained when a recording is hidden.
- Metric or imperial units throughout the phone/watch UI.
- TCX/CSV/full-data ZIP export and optional direct Strava upload. Each user supplies their own Strava application credentials.
- Matching watch installer bundled in the phone APK for saving or sharing from **Settings → Watch setup**. Watch installation remains a separate step.

## Get started

1. [Download the APKs](#download-apks) or [build and install both apps](docs/BUILDING.md). The phone and watch must share a package ID and signing certificate.
2. Grant location/Bluetooth permissions on the phone and heart-rate/activity permissions on the watch.
3. Turn on the bike, open **Bikes → Add bike · scan**, add it and connect. Live readings start immediately.
4. Enable **Settings → Ready for watch control** while the phone app is open if you want to start a ride from the watch later.
5. Start a ride, then finish and choose Save or Delete. See the [user guide](docs/USER_GUIDE.md) for maps, plots, bike setup and recovery.
6. Optionally [connect Strava](docs/STRAVA.md) and upload a saved ride.

Recordings remain local until you explicitly export or upload them. Basemap viewing downloads tiles from OpenStreetMap; GPS recording itself does not require mobile data. There is no offline map-pack feature.

## Requirements and compatibility

| Component | Requirement |
| --- | --- |
| Phone | Android 12 / API 31 or newer, Bluetooth LE and GPS |
| Watch | Wear OS, API 30 or newer, Google Play services and compatible Health Services/HR hardware |
| Bike | Advertised Shimano vendor service plus the supported GATT telemetry profile |
| Build | JDK 17, Android SDK platform 36, Gradle 8.13 wrapper |
| Optional legacy relay | Node.js 22 or newer; not used by the current phone app |

Discovery accepts `000018ff-5348-494d-414e-4f5f424c4500` or `000018ef-5348-494d-414e-4f5f424c4500`. Connection verification requires telemetry characteristic `00002ac1-5348-494d-414e-4f5f424c4500`. Device names are display labels only. Read the [Bluetooth identification notes](BLUETOOTH_DISCOVERY.md) for evidence, observed names and limitations.

Raw assist is an uncalibrated byte, not watts, torque or a percentage. Missing/stale signals show a dash. Elevation and gear are estimates. The app does not tune the motor or update bike firmware.

## Build and test

```sh
./gradlew :core:test :phone:testDebugUnitTest \
  :phone:assembleDebug :phone:lintDebug :wear:lintDebug
```

Building the phone also builds and bundles the matching watch APK. See [BUILDING.md](docs/BUILDING.md) for SDK setup, APK paths, device tests and signing considerations.

GitHub Actions runs unit tests, Android lint, APK/test-APK compilation and legacy relay tests. It retains debug APKs and reports as workflow artifacts. Device tests and real-bike acceptance checks are separate; CI does not claim to simulate hardware. See [VALIDATION.txt](VALIDATION.txt).

## Project layout

| Directory | Purpose |
| --- | --- |
| `core/` | Recording models, decoders, gearing, plotting helpers, export and shared protocols |
| `phone/` | Compose phone UI, BLE/GPS recording, storage, maps, Strava and watch setup |
| `wear/` | Watch UI, Health Services, Data Layer, ride controls and announcements |
| `server/` | Legacy optional Strava relay prototype and tests |
| `docs/` | Build, usage, Strava and publication instructions |
| `scripts/` | Repository content checks |

## Contributing and licensing

Read [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), and the [release notes](UPDATE_NOTES.md). Keep personal recordings, credentials and signing material out of commits and issues.

Original TrailPulse code is available under the [MIT license](LICENSE). The community Shimano decoder derives from [markdotai/emtb](https://github.com/markdotai/emtb); its MIT notice is retained in [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt). Third-party libraries and map data retain their own licenses and attribution requirements.
