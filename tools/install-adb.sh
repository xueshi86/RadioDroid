#!/usr/bin/env sh
# ============================================================
#  RadioDroid one-shot ADB installer (macOS / Linux)
#
#  Usage:   ./install-adb.sh <path-to-apk>
#  Example: ./install-adb.sh RadioDroid-Free-v1.16-release.apk
#
#  adb installs are NOT subject to the Android 2027
#  developer-verification 24-hour waiting flow.
#
#  Requires Android platform-tools (adb) in PATH.
# ============================================================
set -e

if [ -z "$1" ]; then
    echo "Usage: $0 <path-to-apk>"
    echo "Example: $0 RadioDroid-Free-v1.16-release.apk"
    exit 1
fi

if ! command -v adb >/dev/null 2>&1; then
    echo "[ERROR] adb not found in PATH."
    echo "        Install Android platform-tools first (e.g. via your package manager)."
    exit 1
fi

if ! adb get-state >/dev/null 2>&1; then
    echo "[ERROR] No device connected. Enable USB debugging on the phone,"
    echo "        connect it and authorize this computer, then retry."
    exit 1
fi

echo "Installing \"$1\" ..."
adb install -r "$1"
