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

## Releases

Keep APKs out of Git source history. If publishing installable binaries, attach the correctly signed phone and watch APKs and checksums to a GitHub Release. Identify both app versions and whether the build is debug or release. Preserve one private signing identity across updates and both apps; never attach a keystore or credentials.

The phone build automatically includes its matching watch APK. Check the generated `watch/installer.json` and compare the bundled APK to the standalone artifact before distributing it. Both files need the intended certificate and package ID. A phone update alone does not automatically install the watch app.

CI debug artifacts are useful for evaluation but use the runner's generated key, which can differ between runs and from existing installations. They are not a guaranteed update path for users with saved recordings. No release is automatically published by the workflow.

For a public repository, enable GitHub secret scanning/push protection and private vulnerability reporting where available. Review branch protection and dependency-update pull requests according to the project's maintenance needs. The repository preparation does not configure these account-level settings automatically.
