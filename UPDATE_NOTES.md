# Release notes

## Unreleased — watch idle battery

- Stop idle watch HR preview and its foreground service when TrailPulse is hidden or ambient; resume automatically when visible and awake.
- Stop idle HR retry polling and background display ticks. Release recorded-batch wake locks after transfer instead of extending a continuous lock with each reading.
- Release the watch speech engine after announcements finish, with a timeout for a stalled engine.
- Subscribe to idle phone telemetry only while the watch app is awake; expire abandoned subscriptions after 30 seconds. Preserve immediate recording, finish/save and settings updates.
- Request the watch app when starting a ride from the phone. Active and paused rides retain background HR recording, durable samples and reconnect behavior.
- Add core policy tests and an emulator-only Health Services lifecycle test covering preview, background start confirmation, paused recording and finish.

## Unreleased — repository preparation

- Add MIT license, public setup/usage documentation, contribution and issue templates.
- Remove the personal Strava Client ID default; new installs accept each user's credentials. Existing saved connections remain readable.
- Add GitHub Actions build/test/lint checks and Dependabot configuration.
- Exclude credentials, signing material, recordings, backups and generated binaries from Git.
- Pin the Gradle distribution checksum and GitHub Actions revisions.

## Phone 0.8.0 / watch 0.5.1

- Bundle the matching watch installer in the phone; add Save/Share APK and watch setup controls.
- Fix watch values briefly turning into dashes when readings arrive between display ticks. Allow bounded clock skew while retaining stale-data expiry.
- Discover bikes through exact Shimano 18ff/18ef vendor service UUIDs instead of names. Verify the telemetry service/characteristic after connection.
- Support renamed and unnamed matching bikes while preserving saved settings and reconnect behavior.

## Phone 0.7.0 / watch 0.5.0

- Configure and synchronize watch live fields/order from the phone; support crown scrolling.
- Add Finish → Save/Delete on both devices, with a persistent pending decision and recoverable removal.
- Add per-bike gearing, matching tolerance, estimated gear and known-gear wheel calibration.
- Keep map pinch gestures within the map; add zoom buttons and Fit.
- Scale numeric map colors to each ride's range with matching legends.
- Add selectable combined plots with zoom, pan and Reset axes.

## Phone 0.6.1

- Upload new activities as `EMountainBikeRide`.
- Name new recordings with their bike and local start date.

## Phone 0.6.0 / watch 0.4.1

- Add TrailPulse launcher artwork and direct personal Strava authorization.
- Store credentials/tokens privately on the phone and retain upload receipts.

## Phone 0.5.x

- Add recording rename, search, removal and Recently deleted recovery without deleting base data.
- Fix phone preview flicker from readings arriving between UI clock ticks.

## Phone/watch 0.4.0

- Start live bike/GPS preview upon connection and automatic watch HR upon opening.
- Add remote watch-app launch and improve live HR synchronization.

## Earlier development versions

- Add raw assist display, labeled plot axes and saved-bike management.
- Add imperial units, GPS elevation totals and recording/HR reliability improvements.
- Initial Android and Wear OS recorder, maps, exports and relay prototype.
