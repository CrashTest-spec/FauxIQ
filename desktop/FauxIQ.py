#!/usr/bin/env python3
"""Open FauxIQ in a dedicated Android Emulator profile."""

import argparse
import os
from pathlib import Path
import platform
import re
import socket
import subprocess
import sys
import time

PACKAGE = "au.local.foxtellive"
ACTIVITY = PACKAGE + "/.TvWebActivity"
DEFAULT_AVD = "FauxIQ_TV"
HERE = Path(__file__).resolve().parent


def android_tools(explicit_sdk):
    home = Path.home()
    defaults = [home / "Library/Android/sdk", home / "Android/Sdk", home / "Android/sdk"]
    if os.environ.get("LOCALAPPDATA"):
        defaults.insert(0, Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
    roots = [explicit_sdk] if explicit_sdk else [
        os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"), *defaults
    ]
    suffix = ".exe" if os.name == "nt" else ""
    for root in filter(None, roots):
        sdk = Path(root).expanduser().resolve()
        adb = sdk / "platform-tools" / ("adb" + suffix)
        emulator = sdk / "emulator" / ("emulator" + suffix)
        if adb.is_file() and emulator.is_file():
            environment = dict(os.environ, ANDROID_HOME=str(sdk), ANDROID_SDK_ROOT=str(sdk))
            return adb, emulator, environment
    raise RuntimeError("Install Android Emulator and SDK Platform-Tools in Android Studio, or pass --sdk.")


def run(command, environment, seconds=20):
    return subprocess.run(command, env=environment, text=True, errors="replace",
                          capture_output=True, timeout=seconds)


def running_profile(adb, environment, name):
    devices = run([adb, "devices"], environment)
    if devices.returncode:
        raise RuntimeError("Android Debug Bridge could not list local emulators.")
    for line in devices.stdout.splitlines():
        match = re.fullmatch(r"(emulator-\d+)\s+device\s*", line)
        if match:
            serial = match[1]
            info = run([adb, "-s", serial, "emu", "avd", "name"], environment)
            if info.returncode == 0 and info.stdout.splitlines()[:1] == [name]:
                return serial
    return None


def available_port():
    for port in range(5554, 5586, 2):
        with socket.socket() as console, socket.socket() as bridge:
            try:
                console.bind(("127.0.0.1", port))
                bridge.bind(("127.0.0.1", port + 1))
            except OSError:
                continue
            return port
    raise RuntimeError("No Android Emulator port pair is free.")


def boot(adb, emulator, environment, name, timeout, headless):
    serial = running_profile(adb, environment, name)
    process = None
    if serial is None:
        port = available_port()
        serial = f"emulator-{port}"
        command = [emulator, "-avd", name, "-port", str(port), "-no-boot-anim"]
        if headless:
            command.append("-no-window")
        detached = ({"creationflags": subprocess.DETACHED_PROCESS | subprocess.CREATE_NEW_PROCESS_GROUP}
                    if os.name == "nt" else {"start_new_session": True})
        process = subprocess.Popen(command, env=environment, stdin=subprocess.DEVNULL,
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, **detached)
        print(f"Starting {name}…", flush=True)

    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process is not None and process.poll() not in (None, 0):
            raise RuntimeError(f"{name} could not start. Open the profile in Android Studio to see the emulator error.")
        result = run([adb, "-s", serial, "shell", "getprop", "sys.boot_completed"], environment)
        if result.returncode == 0 and result.stdout.strip() == "1":
            info = run([adb, "-s", serial, "emu", "avd", "name"], environment)
            if info.returncode == 0 and info.stdout.splitlines()[:1] == [name]:
                return serial
            raise RuntimeError(f"{serial} does not belong to the selected profile.")
        time.sleep(2)
    raise RuntimeError(f"{name} did not finish starting within {timeout} seconds.")


def default_apk():
    bundled = HERE / "FauxIQ.apk"
    return bundled if bundled.is_file() else HERE.parent / "app/build/outputs/apk/debug/app-debug.apk"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, help="Android SDK location.")
    parser.add_argument("--avd", default=DEFAULT_AVD, help=f"An existing virtual device (default {DEFAULT_AVD}).")
    parser.add_argument("--list-avds", action="store_true", help="List available Android virtual devices.")
    parser.add_argument("--apk", type=Path, default=default_apk(), help="Path to the FauxIQ APK.")
    parser.add_argument("--timeout", type=int, default=180, help="Maximum Android boot wait in seconds.")
    parser.add_argument("--headless", action="store_true", help="Start a new emulator without a visible window.")
    args = parser.parse_args()

    try:
        adb, emulator, environment = android_tools(args.sdk)
        profiles = run([emulator, "-list-avds"], environment)
        if profiles.returncode:
            raise RuntimeError("Could not read Android Emulator profiles.")
        if args.list_avds:
            print(profiles.stdout.strip())
            return 0
        if args.avd not in profiles.stdout.splitlines():
            raise RuntimeError(f"Create an Android TV profile named {args.avd} in Android Studio’s Device Manager.")
        if not args.apk.is_file():
            raise RuntimeError(f"FauxIQ APK was not found at {args.apk}.")
        if args.timeout <= 0:
            raise RuntimeError("The boot timeout must be positive.")
        serial = boot(adb, emulator, environment, args.avd, args.timeout, args.headless)
        install = run([adb, "-s", serial, "install", "-r", str(args.apk.resolve())], environment, 90)
        if install.returncode or "Success" not in install.stdout.splitlines():
            reason = "\n".join(filter(None, (install.stderr.strip(), install.stdout.strip())))
            if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in reason:
                raise RuntimeError(
                    f"The APK was signed with a different key. Your sign-ins remain in {args.avd}. "
                    "Use an update signed with the existing FauxIQ key."
                )
            if "INSTALL_FAILED_VERSION_DOWNGRADE" in reason:
                raise RuntimeError(
                    f"{args.avd} already has a newer FauxIQ version with your sign-ins. "
                    "Open that version or use a newer bundle."
                )
            raise RuntimeError(f"FauxIQ could not be installed in {args.avd}. {reason}")
        launch = run([adb, "-s", serial, "shell", "am", "start", "-W", "-n", ACTIVITY], environment, 45)
        if launch.returncode or "Status: ok" not in launch.stdout:
            raise RuntimeError(f"Android installed FauxIQ but could not open {ACTIVITY}.")
        print(f"FauxIQ is open in {args.avd} ({serial}).")
        return 0
    except (RuntimeError, subprocess.TimeoutExpired, OSError) as error:
        print(f"FauxIQ: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
