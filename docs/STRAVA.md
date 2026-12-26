# Strava connection

The current phone app connects directly to Strava. Each user supplies their own Strava application credentials; there is no shared Client ID or Client Secret in the repository or newly built APKs. The legacy `server/` prototype is not required.

1. Open [Strava API settings](https://www.strava.com/settings/api) and register/manage your application. Set its **Authorization Callback Domain** to `localhost` for this personal direct-phone flow.
2. In TrailPulse **Settings → Strava**, enter your Client ID and Client Secret.
3. Tap **Connect with Strava**, sign in through Strava's app or browser and grant upload permission.
4. Choose a saved real ride and tap **Upload to Strava**. Demo rides cannot be uploaded.

Normal sign-in supplies access/refresh tokens; you do not need to copy them from a dashboard. Saved credentials remain on the phone when upgrading over an installation using the same signing key. Removing the old personal-build Client ID default does not erase an existing saved connection.

The callback uses `trailpulse://localhost/strava/callback`, and the app verifies its expiring single-use state. Credential/token storage uses Android Keystore-backed encryption in private no-backup storage. A debug-only local credential import is available for development; any `strava-credentials.json` must remain outside Git and is deleted by the app after import.

Uploads use `sport_type=EMountainBikeRide`, the recording's current title, GPS, timestamps, distance, HR and cadence when present. Raw assist and other Shimano-specific telemetry remain in TrailPulse/full exports; they are not misrepresented as watts or torque. Strava may compute its own distance and moving time. Late HR arriving after upload does not update an existing Strava activity.

A persisted upload receipt avoids creating duplicates through repeated taps. An interrupted request with an uncertain outcome is not automatically resubmitted. Disconnect removes local credentials/tokens while retaining recordings, receipts and previously uploaded activities.

This is a personal-credentials workflow. It is not a mechanism for distributing one developer's client secret to other users. Any broader public service needs its own authorization/distribution design and compliance with Strava's current developer terms and limits.

References: [Strava authentication](https://developers.strava.com/docs/authentication/) and [upload API](https://developers.strava.com/docs/uploads/).
