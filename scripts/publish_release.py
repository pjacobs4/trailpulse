#!/usr/bin/env python3
"""Publish tested development APKs. Signing material never enters release files."""

import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build/release"
START = "<!-- trailpulse-downloads:start -->"
END = "<!-- trailpulse-downloads:end -->"
ASSETS = {"TrailPulse-phone.apk", "TrailPulse-watch.apk", "INSTALL.txt",
          "release.json", "SHA256SUMS.txt"}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(*args, input=None):
    return subprocess.run(args, input=input, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, check=True).stdout


def api(path, method="GET", body=None, missing_ok=False):
    args = ["gh", "api", path, "--method", method]
    payload = None
    if body is not None:
        args += ["--input", "-"]
        payload = json.dumps(body).encode()
    try:
        return json.loads(run(*args, input=payload))
    except subprocess.CalledProcessError as error:
        if missing_ok and b"(HTTP 404)" in error.stderr:
            return None
        raise


def identity():
    repo, commit = os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_SHA"]
    require(re.fullmatch(r"[\w.-]+/[\w.-]+", repo), "Invalid repository")
    require(re.fullmatch(r"[0-9a-f]{40}", commit), "Invalid source commit")
    code = 1000 + int(os.environ["GITHUB_RUN_NUMBER"])
    require(1000 < code <= 2100000000, "Invalid Android version code")
    return repo, commit, code, f"build-{code}"


def release_asset(repo, tag, name):
    return run("gh", "release", "download", tag, "--repo", repo,
               "--pattern", name, "--output", "-")


def verify_assets(assets, expected):
    actual = {asset["name"]: asset for asset in assets}
    require(set(actual) == ASSETS == set(expected), "Release asset set is incomplete")
    for name, digest in expected.items():
        asset = actual[name]
        require(asset["state"] == "uploaded" and asset["size"] > 0,
                f"Incomplete upload: {name}")
        require(asset.get("digest") == "sha256:" + digest,
                f"Uploaded checksum differs: {name}")


def check_manifest(info, repo, commit, code):
    require(info["repository"] == repo and info["commit"] == commit
            and info["version_code"] == code and info["tag"] == f"build-{code}",
            "Release identity differs from this build")
    require(info["certificate_sha256"] == os.environ["EXPECTED_SIGNING_SHA256"],
            "Release signing certificate differs")
    for device in ("phone", "watch"):
        require(re.fullmatch(r"[0-9A-Za-z.+-]+", info[device]["version"]),
                "Invalid app version")


def lookup():
    repo, commit, code, tag = identity()
    OUT.mkdir(parents=True, exist_ok=True)
    release = api(f"repos/{repo}/releases/tags/{tag}", missing_ok=True)
    reused = bool(release and not release["draft"])
    if reused:
        ref = api(f"repos/{repo}/git/ref/tags/{tag}")
        require(ref["object"]["sha"] == commit, "Published tag targets another commit")
        manifest = release_asset(repo, tag, "release.json")
        info = json.loads(manifest)
        check_manifest(info, repo, commit, code)
        checksums = release_asset(repo, tag, "SHA256SUMS.txt")
        expected = dict((name, digest) for digest, name in
                        (line.split("  ", 1) for line in checksums.decode().splitlines()))
        require(expected.get("release.json") == sha(manifest), "Manifest checksum differs")
        expected["SHA256SUMS.txt"] = sha(checksums)
        verify_assets(release["assets"], expected)
        (OUT / "release.json").write_bytes(manifest)
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        output.write(f"version_code={code}\nreused={str(reused).lower()}\n")
    print(f"Release {tag}: {'reuse verified published files' if reused else 'build signed APKs'}")


def verify_bundle(phone, watch):
    with zipfile.ZipFile(phone) as apk:
        embedded = apk.read("assets/watch/TrailPulse-watch.apk")
        info = json.loads(apk.read("assets/watch/installer.json"))
    require(embedded == watch, "Bundled watch APK differs from standalone")
    require(info["bytes"] == len(watch) and info["sha256"] == sha(watch),
            "Bundled watch metadata differs")
    return info


def package():
    repo, commit, code, tag = identity()
    expected_cert = os.environ["EXPECTED_SIGNING_SHA256"]
    sdk = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    OUT.mkdir(parents=True, exist_ok=True)
    info = {"repository": repo, "commit": commit, "version_code": code,
            "tag": tag, "certificate_sha256": expected_cert, "build_type": "debug"}
    for device, module in (("phone", "phone"), ("watch", "wear")):
        folder = ROOT / module / "build/outputs/apk/debug"
        artifact, = json.loads((folder / "output-metadata.json").read_text())["elements"]
        apk = folder / artifact["outputFile"]
        certs = run(str(sdk / "apksigner"), "verify", "--print-certs", str(apk)).decode()
        digests = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)", certs)
        require(digests == [expected_cert], f"Wrong signing identity: {device}")
        badging = run(str(sdk / "aapt"), "dump", "badging", str(apk)).decode()
        package_line = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
        require(package_line is not None, f"Missing APK metadata: {device}")
        app_id, actual_code, version = package_line.groups()
        require(app_id == "dev.trailpulse.app" and int(actual_code) == code,
                f"Wrong package or update version code: {device}")
        require(artifact["versionCode"] == code and artifact["versionName"] == version,
                f"Gradle metadata differs from APK: {device}")
        require(version.endswith(f"-dev.{code}"), f"Missing build version suffix: {device}")
        shutil.copyfile(apk, OUT / f"TrailPulse-{device}.apk")
        info[device] = {"version": version}
    bundled = verify_bundle(OUT / "TrailPulse-phone.apk", (OUT / "TrailPulse-watch.apk").read_bytes())
    require(bundled["versionCode"] == code and bundled["version"] == info["watch"]["version"],
            "Bundled watch version differs")
    check_manifest(info, repo, commit, code)
    (OUT / "release.json").write_text(json.dumps(info, indent=2) + "\n")
    (OUT / "INSTALL.txt").write_text(
        f"TrailPulse development build {code}\n"
        f"Phone: {info['phone']['version']}\nWatch: {info['watch']['version']}\n"
        f"Source: https://github.com/{repo}/commit/{commit}\n\n"
        "Install TrailPulse-phone.apk on the Android phone. Install TrailPulse-watch.apk\n"
        "on the Wear OS watch. Both use the same package ID: select the correct device.\n\n"
        "adb -s PHONE_SERIAL install -r TrailPulse-phone.apk\n"
        "adb pair WATCH_IP:PAIRING_PORT\n"
        "adb connect WATCH_IP:CONNECTION_PORT\n"
        "adb -s WATCH_IP:CONNECTION_PORT install -r TrailPulse-watch.apk\n\n"
        "Use the current addresses and pairing code shown by the watch. The phone also\n"
        "bundles the matching watch installer in Settings > Watch setup.\n\n"
        "These debug builds retain the original TrailPulse signing identity. Use -r\n"
        "to keep app data. Do not uninstall to work around a signing mismatch; export\n"
        "recordings first and check the certificate. Older versions may not install\n"
        "over these builds because each automated update raises the version code.\n\n"
        "Grant the requested Bluetooth/location and watch heart-rate permissions.\n"
        "Strava uses your own credentials. No credentials or recordings are bundled.\n")
    (OUT / "SHA256SUMS.txt").write_text("".join(
        f"{sha((OUT / name).read_bytes())}  {name}\n" for name in sorted(ASSETS - {"SHA256SUMS.txt"})))
    print(f"Verified both APKs, certificate, versions and bundled installer for {tag}")


def download_section(info):
    repo, tag, code = info["repository"], info["tag"], info["version_code"]
    base = f"https://github.com/{repo}/releases/download/{tag}"
    return f"""{START}
## Download APKs

<!-- trailpulse-build: {code} -->
- [Download phone APK — {info['phone']['version']}]({base}/TrailPulse-phone.apk)
- [Download watch APK — {info['watch']['version']}]({base}/TrailPulse-watch.apk)

Install the phone APK on your Android phone and the watch APK on your Wear OS watch. These are development builds. See the [installation instructions]({base}/INSTALL.txt), [SHA-256 checksums]({base}/SHA256SUMS.txt), and [release notes](https://github.com/{repo}/releases/tag/{tag}).
{END}"""


def update_downloads(readme, info):
    require(readme.count(START) == readme.count(END) == 1, "README download markers missing or duplicated")
    start, end = readme.index(START), readme.index(END) + len(END)
    require(start < end - len(END), "README download markers are reversed")
    previous = re.search(r"<!-- trailpulse-build: (\d+) -->", readme[start:end])
    if previous and int(previous.group(1)) > info["version_code"]:
        return readme  # Rerunning an old workflow must never roll download links back.
    return readme[:start] + download_section(info) + readme[end:]


def update_readme(repo, info):
    for attempt in range(3):
        current = api(f"repos/{repo}/contents/README.md?ref=main")
        readme = base64.b64decode(current["content"]).decode()
        updated = update_downloads(readme, info)
        if updated == readme:
            return
        try:
            api(f"repos/{repo}/contents/README.md", "PUT", {
                "branch": "main", "sha": current["sha"],
                "message": f"docs: update APK downloads to {info['tag']} [skip ci]",
                "content": base64.b64encode(updated.encode()).decode()})
            return
        except subprocess.CalledProcessError as error:
            if b"(HTTP 409)" not in error.stderr or attempt == 2:
                raise


def publish():
    repo, commit, code, tag = identity()
    info = json.loads((OUT / "release.json").read_text())
    check_manifest(info, repo, commit, code)
    release = api(f"repos/{repo}/releases/tags/{tag}", missing_ok=True)
    if not release or release["draft"]:
        body = (f"Phone **{info['phone']['version']}**, watch **{info['watch']['version']}**.\n\n"
                f"Built from [{commit[:7]}](https://github.com/{repo}/commit/{commit}) after tests and lint passed.\n\n"
                "Download both APKs below. See INSTALL.txt for installation and SHA256SUMS.txt for checksums. "
                "These are development/debug builds signed with the existing TrailPulse certificate. "
                "The matching watch APK is also bundled in the phone.\n\n"
                "Both signing identities, package IDs, version codes and the bundled watch were verified. "
                "No private credentials or recordings are included. Hardware and long-ride testing remain separate.")
        if not release:
            release = api(f"repos/{repo}/releases", "POST", {
                "tag_name": tag, "target_commitish": commit, "name": f"TrailPulse development build {code}",
                "body": body, "draft": True, "prerelease": True})
        else:
            require(release["target_commitish"] == commit, "Draft targets another source commit")
        run("gh", "release", "upload", tag, "--repo", repo, "--clobber",
            *(str(OUT / name) for name in sorted(ASSETS)))
        release = api(f"repos/{repo}/releases/{release['id']}")
        verify_assets(release["assets"], {name: sha((OUT / name).read_bytes()) for name in ASSETS})
        api(f"repos/{repo}/releases/{release['id']}", "PATCH", {"draft": False, "prerelease": True})
    update_readme(repo, info)
    url = f"https://github.com/{repo}/releases/tag/{tag}"
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write(f"Published [phone and watch APKs]({url}) with verified checksums. README downloads are current.\n")
    print(f"Published {url}; README downloads updated")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("lookup", "package", "publish"))
    globals()[parser.parse_args().command]()
