#!/bin/bash
# Runs the iOS UI tests on a connected iPhone (or a simulator), tapping through the app.
#   ./run-ui-tests.sh                      every test except the speed test, first available iPhone
#   ./run-ui-tests.sh testFullVpnConnectsAndChangesIp   one test
#   OPENLANE_SPEED=1 ./run-ui-tests.sh     include the speed test (uses 100-200 MB)
#   DEVICE=<udid or name> ./run-ui-tests.sh
set -euo pipefail
cd "$(dirname "$0")"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"

if [ -z "${DEVICE:-}" ]; then
  DEVICE=$(xcrun devicectl list devices 2>/dev/null | awk '/iPhone/ && /available/ && /physical/ {for (i=1;i<=NF;i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) print $i}' | head -1)
fi
if [ -z "$DEVICE" ]; then
  echo "No iPhone found. Plug it in, unlock it and trust this Mac, or set DEVICE." >&2
  exit 1
fi

only=()
for t in "$@"; do only+=("-only-testing:OpenlaneUITests/OpenlaneUITests/$t"); done

export TEST_RUNNER_OPENLANE_SPEED="${OPENLANE_SPEED:-0}"
xcodebuild test -project iosApp.xcodeproj -scheme iosApp \
  -destination "id=$DEVICE" -allowProvisioningUpdates \
  -derivedDataPath build/ui-tests -resultBundlePath "build/ui-tests/results-$(date +%Y%m%d-%H%M%S).xcresult" \
  ${only[@]+"${only[@]}"} 2>&1 | grep -E "Test Case .*(passed|failed|skipped)|error:|Openlane UI test|\*\* "
