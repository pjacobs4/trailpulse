# Security and sensitive data

Please do not post credentials or private ride/health data in a public issue. If this repository has GitHub private vulnerability reporting enabled, use **Security → Report a vulnerability**. Otherwise, ask the maintainer for a private contact method without including the sensitive details.

Useful reports describe the affected version, prerequisites, observed behavior and a minimal reproduction using synthetic data. There is no guaranteed response time; TrailPulse is a community development project.

## Local data

- Recordings contain location, timestamps, heart rate and Bluetooth telemetry. Removing a ride hides it for recovery; it does not erase the underlying data.
- Strava credentials and tokens are stored using Android Keystore-backed encryption in app-private storage excluded from Android backup. Keep private imports and exported rides out of Git.
- The phone's optional debug credential import is intended for an authorized local developer. It is not a public credential-distribution mechanism.
- Android and Wear OS builds must use the same signing identity for Data Layer communication. Keep signing keys outside this repository.

If a credential is accidentally published, revoke or rotate it at its provider. Deleting the current file alone does not remove it from Git history.

The repository check catches prohibited filenames, large artifacts and common credential/key formats. It is a basic publication check, not a guarantee that every possible sensitive value will be detected.
