#!/usr/bin/env python3
"""Check indexed Git contents without printing secret values. No dependencies."""

import fnmatch
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys


def git(*args):
    return subprocess.check_output(["git", *args])


ROOT = Path(__file__).resolve().parents[1]
FORBIDDEN_DIRS = {".idea", ".gradle", ".kotlin", "build", "node_modules",
                  "recordings", "backups", "private-strava", "secrets", "work", "outputs"}
FORBIDDEN_NAMES = ["local.properties", "keystore.properties", "signing.properties",
                   "strava-credentials*.json", "*.jks", "*.keystore", "*.p12", "*.pfx",
                   "*.pem", "*.key", "*.db", "*.db-*", "*.sqlite*", "*.gpx", "*.tcx",
                   "*.fit", "*.log", "*.hprof", "*.apk", "*.aab", "*.apks", "*.zip",
                   "*.tar", "*.tar.gz", "*.tgz", ".DS_Store"]
PATTERNS = [
    ("private key", re.compile(rb"-----BEGIN (?:[A-Z]+ )?" + rb"PRIVATE KEY-----")),
    ("GitHub token", re.compile(rb"\bgh[pousr]_[A-Za-z0-9]{36,255}\b")),
    ("GitHub fine-grained token", re.compile(rb"\bgithub_pat_[A-Za-z0-9_]{60,255}\b")),
    ("literal OAuth credential", re.compile(
        rb"(?i)[\"']?(?:client_?secret|access_?token|refresh_?token)[\"']?"
        rb"\s*[:=]\s*[\"'][A-Za-z0-9_-]{32,}[\"']")),
]


def check():
    import os
    os.chdir(ROOT)
    entries = git("ls-files", "--stage", "-z").split(b"\0")
    failures = []
    checked = 0
    for entry in filter(None, entries):
        metadata, raw_name = entry.split(b"\t", 1)
        mode, sha, stage = metadata.decode().split()
        name = raw_name.decode("utf-8")
        path = PurePosixPath(name)
        checked += 1
        if stage != "0" or mode == "120000":
            failures.append((name, "unmerged entry or symbolic link"))
            continue
        forbidden = bool(FORBIDDEN_DIRS.intersection(path.parts)) or name.startswith("server/data/")
        forbidden |= any(fnmatch.fnmatch(path.name, pattern) for pattern in FORBIDDEN_NAMES)
        forbidden |= path.name.startswith(".env") and path.name != ".env.example"
        forbidden |= path.name.startswith("secrets.") and not path.name.startswith("secrets.example.")
        if forbidden:
            failures.append((name, "private data or generated artifact path"))
            continue
        size = int(git("cat-file", "-s", sha))
        if size > 10 * 1024 * 1024:
            failures.append((name, "file exceeds 10 MiB source limit"))
            continue
        if path.suffix in {".png", ".jar"}:
            continue
        data = git("cat-file", "blob", sha)
        for label, pattern in PATTERNS:
            if pattern.search(data):
                failures.append((name, label))
    if not checked:
        print("No indexed files. Stage the intended source files first.", file=sys.stderr)
        return 1
    for name, reason in failures:
        print(f"Blocked: {name}: {reason}", file=sys.stderr)
    if failures:
        return 1
    print(f"Repository check passed: {checked} indexed files; no prohibited paths or detected credentials.")
    return 0


if __name__ == "__main__":
    sys.exit(check())
