# Using TrailPulse

## Live readings and recordings

Connect a bike from **Bikes** to start live bike/GPS preview. Open TrailPulse on the watch to start heart-rate measurement after permission is granted. Preview does not create a saved ride.

Between rides, live HR preview runs only while TrailPulse is visible on the awake watch. Returning to the watch face or entering ambient/screen-off mode stops the sensor, foreground service and periodic HR transfers. Reopening or raising your wrist to TrailPulse resumes preview automatically. The phone streams idle telemetry only to an awake app; a lost preview subscription expires within 30 seconds. Ride controls and settings still synchronize when they change.

Starting a ride on the phone also requests that the connected watch open TrailPulse to begin HR recording. If the watch is disconnected, locked or the request cannot be delivered, use **Open watch app** or open it directly. Once the watch confirms the ride, HR continues with the screen off, in the background and during a pause. Finishing the ride returns to the battery-saving preview behavior; a Save/Delete decision is not required to stop background HR.

Tap **Start ride** on either device. For watch-initiated starts while the phone UI is in the background, first enable **Settings → Ready for watch control** while the phone is open. Keep the persistent recorder notification active and allow background usage in Android app settings. Explicit force-stop and OS restrictions can stop recording; the app cannot guarantee uninterrupted operation under every condition.

**Finish ride** stops recording and offers **Save** or **Delete**. Delete hides the ride rather than erasing its base data. In **Recordings → Recently deleted**, use **Restore** to recover it. Rename and visibility changes do not alter existing Strava activities. Export recordings before uninstalling or clearing app storage; in-app recovery cannot undo those actions.

## Watch setup and units

- **Settings → Watch setup** shows connected watches, opens the companion app and saves/shares its bundled installer.
- **Settings → Watch display / Watch live fields** selects and arranges up to eight fields. Tap **Save watch layout** to synchronize changes; turn the watch crown to scroll.
- **Settings → Units** applies metric or imperial presentation to both devices, maps and plots. Stored measurements remain in SI units.
- Configure bike-battery thresholds and output per bike. Watch announcements fall back to the phone when unavailable. Output also depends on device audio settings and hardware.
- A dash means a signal is absent, expired or cannot be estimated reliably. Brief clock skew is tolerated; stale data is not held indefinitely.

## Bikes and gear estimation

Add a bike through its advertised Shimano services, then edit its name, notes, automatic connection preference, battery alerts and drivetrain. A successful connection becomes the latest bike. Removing a bike's profile keeps its recordings. Finish the current ride before switching bikes.

Enter the front chainring, all rear sprockets, measured wheel circumference and matching tolerance. Gear 1 is the largest rear sprocket. Estimation requires fresh speed/cadence and exactly one matching ratio; coasting, stale data and ambiguous ratios show a dash.

For **Calibrate wheel circumference**, select the actual known gear, connect that bike and pedal steadily on level ground above 4.5 mph / 7.2 km/h. Calibration requires good GPS and 15 distinct stable speed/cadence pairs over at least 10 seconds. Apply the accepted circumference, then save bike settings. Choosing the wrong gear biases the result.

## Maps and plots

On Route or recording replay, pinch the map or use +/−; **Fit** shows the whole route. Swipe outside the map to scroll the page. Replay's slider moves the position marker through the ride.

Each numeric route-color variable uses that ride's low/high readings with a matching legend. Constant values use one color, missing values are gray, and assist modes use named categorical colors.

Toggle multiple telemetry signals in the combined plot. Pinch or use +/− to zoom; drag to pan when zoomed. **Reset axes** restores the full range while keeping selected signals. Tap a signal legend to select the labeled y-axis; each line has its own displayed scale.

## Export and recovery

Saved rides offer TCX, CSV and full-data ZIP export. The full ZIP retains raw events and original heart samples. Reconnect the watch and refresh synced heart rate before uploading if it was disconnected during a ride.

An interrupted recording can be finalized using its surviving samples. Recording reliability, calculated elevation/gear and moving-bike signal accuracy should be checked with your own hardware before relying on a long ride. Online map tiles require internet; GPS recording does not.
