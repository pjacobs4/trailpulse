import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import publish_release as release


def manifest(code=1020):
    return {"repository": "pjacobs4/trailpulse", "commit": "a" * 40,
            "version_code": code, "tag": f"build-{code}", "certificate_sha256": "b" * 64,
            "phone": {"version": f"0.8.0-dev.{code}"},
            "watch": {"version": f"0.5.1-dev.{code}"}}


class ReleaseTests(unittest.TestCase):
    def test_readme_preserves_unrelated_edits_and_updates_both_links(self):
        readme = "User introduction\n" + release.START + "\nOld links\n" + release.END + "\nUser notes\n"
        updated = release.update_downloads(readme, manifest())
        self.assertTrue(updated.startswith("User introduction\n"))
        self.assertTrue(updated.endswith("\nUser notes\n"))
        for device in ("phone", "watch"):
            self.assertIn(f"/releases/download/build-1020/TrailPulse-{device}.apk", updated)
        self.assertEqual(updated, release.update_downloads(updated, manifest()))

    def test_old_rerun_cannot_roll_back_newer_downloads(self):
        readme = release.download_section(manifest(1030))
        self.assertEqual(readme, release.update_downloads(readme, manifest(1020)))

    def test_missing_or_duplicate_markers_fail_without_replacing_readme(self):
        for readme in ("No markers", release.START + release.END + release.END,
                       release.END + release.START):
            with self.assertRaises(RuntimeError):
                release.update_downloads(readme, manifest())

    def test_incomplete_or_wrong_assets_are_rejected(self):
        assets = [{"name": name, "digest": "sha256:" + "a" * 64, "size": 50,
                   "state": "uploaded"} for name in sorted(release.ASSETS)]
        expected = {name: "a" * 64 for name in release.ASSETS}
        release.verify_assets(assets, expected)
        with self.assertRaises(RuntimeError):
            release.verify_assets(assets[:-1], expected)
        for key, value in (("digest", "sha256:" + "b" * 64), ("size", 0), ("state", "starter")):
            changed = [dict(asset) for asset in assets]
            changed[0][key] = value
            with self.assertRaises(RuntimeError):
                release.verify_assets(changed, expected)

    def test_bundle_mismatch_is_rejected(self):
        watch = b"test watch fixture"
        def phone(embedded, digest):
            buffer = io.BytesIO()
            with zipfile.ZipFile(buffer, "w") as apk:
                apk.writestr("assets/watch/TrailPulse-watch.apk", embedded)
                apk.writestr("assets/watch/installer.json", json.dumps({
                    "bytes": len(watch), "sha256": digest, "version": "0.5.1", "versionCode": 7}))
            buffer.seek(0)
            return buffer
        release.verify_bundle(phone(watch, release.sha(watch)), watch)
        with self.assertRaises(RuntimeError):
            release.verify_bundle(phone(b"different build", release.sha(watch)), watch)
        with self.assertRaises(RuntimeError):
            release.verify_bundle(phone(watch, "0" * 64), watch)

    @patch.dict(os.environ, {"EXPECTED_SIGNING_SHA256": "b" * 64})
    def test_wrong_signing_certificate_or_source_cannot_be_reused(self):
        good = manifest()
        release.check_manifest(good, good["repository"], good["commit"], 1020)
        for field, value in (("certificate_sha256", "c" * 64), ("commit", "d" * 40),
                             ("version_code", 1010), ("tag", "build-1010")):
            changed = dict(good, **{field: value})
            with self.assertRaises(RuntimeError):
                release.check_manifest(changed, good["repository"], good["commit"], 1020)

    @patch.dict(os.environ, {"GITHUB_REPOSITORY": "pjacobs4/trailpulse", "GITHUB_SHA": "a" * 40,
                            "GITHUB_RUN_NUMBER": "20", "EXPECTED_SIGNING_SHA256": "b" * 64})
    def test_failed_upload_verification_never_publishes_or_changes_readme(self):
        with tempfile.TemporaryDirectory() as folder:
            out = Path(folder)
            for name in release.ASSETS:
                (out / name).write_text("fixture")
            (out / "release.json").write_text(json.dumps(manifest()))
            with patch.object(release, "OUT", out), patch.object(release, "run"), \
                    patch.object(release, "api", side_effect=[None, {"id": 123}, {"assets": []}]) as api, \
                    patch.object(release, "update_readme") as update:
                with self.assertRaises(RuntimeError):
                    release.publish()
                update.assert_not_called()
                self.assertFalse(any(call.args[1:2] == ("PATCH",) for call in api.call_args_list))

    @patch.dict(os.environ, {"GITHUB_REPOSITORY": "pjacobs4/trailpulse", "GITHUB_SHA": "a" * 40,
                            "GITHUB_RUN_NUMBER": "20"})
    def test_version_code_exceeds_existing_versions(self):
        self.assertEqual(release.identity()[2:], (1020, "build-1020"))


if __name__ == "__main__":
    unittest.main()
