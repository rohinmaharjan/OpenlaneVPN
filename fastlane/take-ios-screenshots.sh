#!/bin/bash
# Takes the App Store screenshots on a 6.9-inch iPhone and a 13-inch iPad simulator
# (1320 × 2868 and 2064 × 2752) and puts them in fastlane/screenshots/en-US, where
# `fastlane deliver` looks. The simulator uses a stand-in tunnel, so "Protected" shows
# without a real VPN; the server list is real (VPN Gate).
#   fastlane/take-ios-screenshots.sh
set -euo pipefail
cd "$(dirname "$0")/.."
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
OUT="$PWD/fastlane/screenshots/en-US"
TMP=$(mktemp -d)
mkdir -p "$OUT"

RUNTIME=$(xcrun simctl list runtimes | awk '/^iOS/ && /SimRuntime.iOS-[0-9-]+$/ {print $NF}' | tail -1)
device() { # name, type → udid (created once, reused)
  local id
  id=$(xcrun simctl list devices | awk -v n="$1" -F '[()]' '$0 ~ "    "n" \\(" {print $2; exit}')
  [ -n "$id" ] || id=$(xcrun simctl create "$1" "$2" "$RUNTIME")
  echo "$id"
}

for entry in "iPhone69|Quietroute 6.9|com.apple.CoreSimulator.SimDeviceType.iPhone-18-Pro-Max" \
             "iPad13|Quietroute iPad 13|com.apple.CoreSimulator.SimDeviceType.iPad-Pro-13-inch-M5-12GB"; do
  IFS='|' read -r prefix name type <<<"$entry"
  udid=$(device "$name" "$type")
  xcrun simctl boot "$udid" 2>/dev/null || true
  xcrun simctl bootstatus "$udid" >/dev/null
  xcrun simctl status_bar "$udid" override --time 9:41 --batteryState discharging --batteryLevel 100 \
    --wifiBars 3 --cellularBars 4 --dataNetwork wifi
  mkdir -p "$TMP/$prefix"
  echo "[shots] $name"
  # A stuck run is stopped after 10 minutes.
  ( sleep 600; pkill -f "derivedDataPath iosApp/build/shots" ) & guard=$!
  TEST_RUNNER_QUIETROUTE_SHOTS="$TMP/$prefix" xcodebuild test \
    -project iosApp/iosApp.xcodeproj -scheme iosApp \
    -destination "id=$udid" -derivedDataPath iosApp/build/shots \
    -only-testing:QuietrouteUITests/QuietrouteUITests/testStoreScreenshots \
    ARCHS=arm64 ONLY_ACTIVE_ARCH=YES CODE_SIGNING_ALLOWED=NO 2>&1 \
    | grep -E --line-buffered '\[shots\]|error:|failed|passed|TEST (SUCCEEDED|FAILED)' || true
  kill "$guard" 2>/dev/null || true
  ls "$TMP/$prefix"/*.png >/dev/null 2>&1 || { echo "[shots] no screenshots from $name" >&2; exit 1; }
  for f in "$TMP/$prefix"/*.png; do cp "$f" "$OUT/$prefix-$(basename "$f")"; done
done
ls -1 "$OUT"
