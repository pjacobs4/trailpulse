# Legacy Strava relay prototype

This dependency-free Node.js relay is retained for development/reference. The current phone UI uses direct Strava authorization and does not require or configure this server. Do not deploy it expecting an additional backend to improve current phone uploads automatically.

Run tests with Node.js 22 or newer:

```sh
node --test
```

For local prototype work, copy `.env.example` to the ignored `.env` and fill in your own values. `APP_TOKEN` and `ENCRYPTION_KEY` must be generated independently; the latter is 32 bytes encoded as 64 hex characters. State is written to the ignored `data/` directory. `node --env-file=.env server.mjs` starts the prototype.

This is a single-account prototype, not a production multi-user service. Its historical upload behavior and endpoints are separate from the phone app. Keep credentials, state and logs outside source control.
