#!/usr/bin/env python3
"""Check that a FauxIQ APK can replace the prior release without clearing its data."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

PACKAGE = "au.local.foxtellive"
DESKTOP_FILES = ("FauxIQ.bat", "FauxIQ.command", "FauxIQ.py", "README.md")
UPDATE_FILE = "fauxiq-update.json"


def run(command):
    result = subprocess.run(command, capture_output=True, text=True, errors="replace")
    if result.returncode != 0:
        detail = result.stderr.strip() or result.stdout.strip()
        raise ValueError(detail or f"{Path(command[0]).name} failed.")
    return result.stdout


def apk_identity(apk, build_tools):
    if not apk.is_file():
        raise ValueError(f"APK not found: {apk}")
    aapt = build_tools / ("aapt.exe" if sys.platform == "win32" else "aapt")
    manifest = run([aapt, "dump", "badging", apk])
    match = re.search(
        r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'",
        manifest,
        re.MULTILINE,
    )
    if not match:
        raise ValueError(f"Could not read the package and version from {apk.name}.")
    package, code, version = match.groups()
    if package != PACKAGE:
        raise ValueError(f"{apk.name} is {package}. FauxIQ updates must keep {PACKAGE}.")
    signature = run([
        "java", "-jar", build_tools / "lib/apksigner.jar",
        "verify", "--print-certs", apk,
    ])
    signers = frozenset(re.findall(
        r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$",
        signature,
        re.MULTILINE,
    ))
    if not signers:
        raise ValueError(f"Could not verify the signing certificate for {apk.name}.")
    return int(code), version, signers


def package_update(candidate, code, version, output):
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", version):
        raise ValueError("Version name cannot be used in the release filenames.")
    desktop = Path(__file__).resolve().parent / "desktop"
    apk = output / f"FauxIQ-{version}.apk"
    desktop_zip = output / f"FauxIQ-Desktop-{version}.zip"
    metadata = output / UPDATE_FILE
    if any(path.exists() for path in (apk, desktop_zip, metadata)):
        raise ValueError(f"Release assets already exist in {output}. Use an empty directory for {version}.")
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output) as staging:
        staged_apk = Path(staging) / apk.name
        staged_zip = Path(staging) / desktop_zip.name
        staged_metadata = Path(staging) / metadata.name
        shutil.copyfile(candidate, staged_apk)
        checksum = hashlib.sha256()
        with staged_apk.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                checksum.update(chunk)
        update = {
            "schema": 1,
            "packageName": PACKAGE,
            "versionCode": code,
            "versionName": version,
            "apk": apk.name,
            "sha256": checksum.hexdigest(),
            "size": staged_apk.stat().st_size,
        }
        staged_metadata.write_text(json.dumps(update, indent=2) + "\n", encoding="utf-8")
        with ZipFile(staged_zip, "w", compression=ZIP_DEFLATED) as bundle:
            for filename in DESKTOP_FILES:
                bundle.write(desktop / filename, f"FauxIQ-Desktop/{filename}")
            bundle.write(staged_apk, "FauxIQ-Desktop/FauxIQ.apk")
        published = []
        try:
            for source, target in ((staged_apk, apk), (staged_zip, desktop_zip), (staged_metadata, metadata)):
                # The staging directory is on the same volume. Linking prevents replacing a
                # release from a concurrent invocation between the existence check and publish.
                os.link(source, target)
                published.append(target)
        except OSError:
            for artifact in published:
                artifact.unlink()
            raise
    return apk, desktop_zip, metadata


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("previous", type=Path, help="Previous published FauxIQ APK")
    parser.add_argument("candidate", type=Path, help="New signed FauxIQ APK")
    parser.add_argument("--build-tools", type=Path, required=True,
                        help="Android SDK build-tools version directory")
    parser.add_argument("--output-dir", type=Path,
                        help="Write the verified APK, desktop ZIP and update metadata to an empty directory")
    args = parser.parse_args()

    try:
        old_code, old_version, old_signers = apk_identity(args.previous, args.build_tools)
        new_code, new_version, new_signers = apk_identity(args.candidate, args.build_tools)
        if new_signers != old_signers:
            raise ValueError("Signing certificates differ. Build with the existing FauxIQ signing key.")
        if new_code <= old_code:
            raise ValueError(f"Version code {new_code} must be greater than {old_code}.")
        print(f"Verified in-place upgrade from {old_version} ({old_code}) to {new_version} ({new_code}).")
        if args.output_dir:
            for artifact in package_update(args.candidate, new_code, new_version, args.output_dir):
                print(artifact)
        return 0
    except (OSError, ValueError) as error:
        print(f"FauxIQ update: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
