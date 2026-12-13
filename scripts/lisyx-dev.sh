#!/usr/bin/env bash
# Build Lisyx TV for the connected device only, install it and start it.
#
#   ANDROID_SERIAL=192.168.1.58:5555 scripts/lisyx-dev.sh
#
# Builds a single APK for the device's ABI (like Android Studio does), debuggable so that
# Android Studio's Live Edit can push Compose changes to the running app without a rebuild.
set -euo pipefail
cd "$(dirname "$0")/.."

abi="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
[[ -n "$abi" ]] || { echo "No device: connect one with adb or set ANDROID_SERIAL." >&2; exit 1; }

./gradlew :app:assembleFullDebug -Pandroid.injected.build.abi="$abi" --console=plain "$@"
apk="app/build/intermediates/apk/full/debug/app-full-$abi-debug.apk"  # single-ABI builds land here
adb install -r -t "$apk"
adb shell am start -n media.lisyx.tv.debug/com.nuvio.tv.MainActivity >/dev/null
echo "==> $(basename "$apk") installed and started."
