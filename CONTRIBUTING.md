# Contributing

Start with the [build instructions](docs/BUILDING.md) and [Bluetooth compatibility notes](BLUETOOTH_DISCOVERY.md). Open an issue describing a concrete problem or proposed behavior before a large change.

## Development

1. Create a branch for a focused change.
2. Preserve recording/database compatibility and recoverable removal behavior.
3. Add a regression test when changing decoder, recording, synchronization or export behavior. Use synthetic fixtures; never commit a real ride or credential.
4. Run the checks in `docs/BUILDING.md`, plus `python3 scripts/check_repository.py` after staging your changes.
5. In the pull request, describe the behavior change, checks performed and hardware tested. Distinguish simulated tests from real-bike observations.

Phone and watch share a package ID, signing certificate and serialized message schema. Keep protocol changes compatible with existing installed versions, or explain the coordinated upgrade requirement. Test null, stale, delayed and out-of-order readings without inventing missing data.

Bike discovery uses service UUIDs. A new name prefix is not evidence of a compatible telemetry format. Record firmware/model information and a small, redacted payload sample when proposing a decoder change. The app reads/subscribes to telemetry; tuning and firmware modification are outside its scope.

## Data and contributions

Do not include credentials, OAuth callbacks, Bluetooth addresses, personal routes, health data, device backups or signing keys in issues or pull requests. See [SECURITY.md](SECURITY.md) for private reporting guidance.

Contributions to the original TrailPulse code are made under the repository's [MIT license](LICENSE). Keep third-party notices intact and identify the source/license of imported code or artwork.
