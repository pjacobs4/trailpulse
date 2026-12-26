# Repository and release publishing

Repository: [pjacobs4/trailpulse](https://github.com/pjacobs4/trailpulse).

The repository root contains `core/`, `phone/`, `wear/`, the Gradle wrapper and documentation. The surrounding development workspace, private credentials, phone backups, recordings, toolchains and APKs are not source files and must stay outside it.

## Before pushing

```sh
git status --short
git add .
python3 scripts/check_repository.py
git diff --cached --check
git diff --cached --stat
```

Review the actual staged changes. `.gitignore` does not remove files already committed or staged. The checker catches common unsafe paths, credential/key formats and large files; it does not replace review.

After committing, push normally to the authorized repository/branch. Do not rewrite remote history just to publish a new version. GitHub Actions will build and test the project on pushes and pull requests.

## Automatic APK publishing

Every successful `main` push (or a manual **Build and test → Run workflow** on `main`) publishes a development pre-release after the Android and relay checks pass. Pull requests run checks only; they cannot run the publishing job or receive its signing key.

The reusable `.github/workflows/release.yml` workflow:

1. Assigns both apps `versionCode = 1000 + GITHUB_RUN_NUMBER` and adds `-dev.<versionCode>` to each app's base version name. This supports installing future updates over the original phone/watch APKs. Keep the Build and test workflow identity and numbering; if replacing it, increase the offset above all previously published version codes.
2. Builds both APKs with the original private development signing key. The debug build type is intentional to preserve the current distribution setup; these are not Play Store production releases.
3. Verifies the expected certificate, package IDs, version codes and byte-for-byte equality of the embedded and standalone watch APKs.
4. Creates a draft `build-<versionCode>` release, uploads `TrailPulse-phone.apk`, `TrailPulse-watch.apk`, `INSTALL.txt`, `release.json` and `SHA256SUMS.txt`, and verifies GitHub's asset digests before publishing the pre-release.
5. Updates only the marked download section of the latest README on `main`, preserving other edits. Links point directly to that verified release. Failed uploads leave the previous README links intact.

Versioned releases remain available. Rerunning an existing successful workflow reuses its verified published files; rerunning an older build cannot roll the README back to older downloads. A failed draft upload can be retried. README updates use the built-in `GITHUB_TOKEN` and do not start another publish cycle. Main runs are serialized; newer pushes may replace a queued run, so the next successful run publishes the newest queued update.

A phone update does not automatically install the watch app. The standalone APK and the phone's **Settings → Watch setup** installer both contain the matching watch build.

## One-time signing secret

The publishing job needs the repository Actions secret **`TRAILPULSE_KEYSTORE_BASE64`**. It must contain the base64-encoded original `debug.keystore` (the existing Android development alias/password), not a freshly generated key. Keep the original key backed up privately. The key stays out of source history, logs, caches and release assets; the job restores it under `RUNNER_TEMP` and removes the temporary copy afterwards.

Only the maintainer should set this secret in **Settings → Secrets and variables → Actions → New repository secret**. If using an authenticated GitHub CLI, pipe the value directly without printing it:

```sh
base64 < /absolute/private/path/debug.keystore | tr -d '\n' | \
  gh secret set TRAILPULSE_KEYSTORE_BASE64 --repo pjacobs4/trailpulse
```

The public expected certificate fingerprint is pinned in `release.yml`; the build fails if the key differs. Only trusted workflows on `main` should receive the signing key. Contributors' pull requests must be reviewed before merging.

No personal access token, Strava credentials or additional publishing service is needed. The release job requests `contents: write` only for publishing assets and updating README. Repository rules must permit that README update; the workflow does not bypass protected-branch rules.

## Troubleshooting

- **Missing signing secret:** add the original key as above, then rerun failed jobs in **Build and test**.
- **Wrong certificate:** restore the correct original key. Do not replace the expected fingerprint just to make a different key pass; existing installs would reject those updates.
- **Upload failed:** rerun the failed job. The unpublished draft can be completed without changing the previous download links.
- **README update rejected:** check repository rules and Actions permissions. The verified release remains available; rerun after resolving the rule rather than rebuilding or deleting it.
- **README markers missing:** restore `<!-- trailpulse-downloads:start -->` and `<!-- trailpulse-downloads:end -->`. The publisher refuses to replace the document without an unambiguous marked section.

PR/build-job debug artifacts still use an ephemeral runner key and are for testing. Use the published release APKs for compatible updates. Do not uninstall an app containing recordings to work around a signing mismatch.

For a public repository, enable GitHub secret scanning/push protection and private vulnerability reporting where available. Review branch protection and dependency-update pull requests according to the project's maintenance needs. The repository preparation does not configure these account-level settings automatically.
