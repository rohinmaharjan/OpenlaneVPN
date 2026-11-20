#!/bin/bash
# Runs the iOS UI tests on a connected iPhone, tapping through the app.
#   ./run-ui-tests.sh                                   every test except the speed test
#   ./run-ui-tests.sh testFullVpnConnectsAndChangesIp   one test (or several)
#   OPENLANE_SPEED=1 ./run-ui-tests.sh                  include the speed test (uses 100-200 MB)
#   DEVICE=<udid> ./run-ui-tests.sh
#
# While the tests run, this script answers two markers the tests print:
#   OPENLANE_FAIL_NEXT_NOW   copies debug-fail-next into the app, so the next server "fails"
#   OPENLANE_KILL_TUNNEL_NOW kills the Packet Tunnel process, to test the kill switch
set -uo pipefail
cd "$(dirname "$0")"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
APP_ID=com.eynoratech.openlanevpn

if [ -z "${DEVICE:-}" ]; then
  DEVICE=$(xcrun devicectl list devices 2>/dev/null | awk '/iPhone/ && /available|connected/ && /physical/ {for (i=1;i<=NF;i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) print $i}' | head -1)
fi
if [ -z "$DEVICE" ]; then
  echo "No iPhone found. Plug it in, unlock it and trust this Mac, or set DEVICE." >&2
  exit 1
fi

only=()
for t in "$@"; do only+=("-only-testing:OpenlaneUITests/OpenlaneUITests/$t"); done

mkdir -p build/ui-tests
stamp=$(date +%Y%m%d-%H%M%S)
log="build/ui-tests/run-$stamp.log"
: > "$log"

export TEST_RUNNER_OPENLANE_SPEED="${OPENLANE_SPEED:-0}"
export TEST_RUNNER_OPENLANE_MAC_HELPER=1
xcodebuild test -project iosApp.xcodeproj -scheme iosApp \
  -destination "id=$DEVICE" -allowProvisioningUpdates \
  -derivedDataPath build/ui-tests -resultBundlePath "build/ui-tests/results-$stamp.xcresult" \
  ${only[@]+"${only[@]}"} > "$log" 2>&1 &
xcb=$!

fail_next() {
  local f; f=$(mktemp -d)/debug-fail-next; : > "$f"
  xcrun devicectl device copy to --device "$DEVICE" --domain-type appDataContainer \
    --domain-identifier "$APP_ID" --source "$f" --destination Documents/debug-fail-next >/dev/null 2>&1 \
    && echo "[mac] copied debug-fail-next into the app" || echo "[mac] couldn't copy debug-fail-next"
}

tunnel_pid() {
  local json; json=$(mktemp)
  xcrun devicectl device info processes --device "$DEVICE" -j "$json" >/dev/null 2>&1
  python3 -c '
import json, sys
d = json.load(open(sys.argv[1]))
for p in d.get("result", {}).get("runningProcesses", []):
    if "OpenlaneTunnel" in p.get("executable", ""):
        print(p["processIdentifier"]); break
' "$json"
}

kill_tunnel() {
  local pid after
  pid=$(tunnel_pid)
  if [ -z "$pid" ]; then echo "[mac] no tunnel process found"; return; fi
  if xcrun devicectl device process signal --device "$DEVICE" --pid "$pid" --signal SIGKILL >/dev/null 2>&1; then
    echo "[mac] killed the tunnel process ($pid) at $(date +%T)"
  else
    echo "[mac] couldn't kill the tunnel process ($pid)"; return
  fi
  for i in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1
    after=$(tunnel_pid)
    if [ -n "$after" ] && [ "$after" != "$pid" ]; then echo "[mac] a new tunnel process ($after) is running about $((i + 1)) s later"; return; fi
  done
  echo "[mac] no new tunnel process 10 s later (now: ${after:-none})"
}

# Show progress and answer markers until xcodebuild ends.
seen=0
while :; do
  alive=1; kill -0 $xcb 2>/dev/null || alive=0
  total=$(wc -l < "$log")
  if [ "$total" -gt "$seen" ]; then
    sed -n "$((seen + 1)),${total}p" "$log" | while IFS= read -r line; do
      case "$line" in
        *OPENLANE_FAIL_NEXT_NOW*) fail_next ;;
        *OPENLANE_KILL_TUNNEL_NOW*) sleep 2; kill_tunnel ;;
      esac
      if [[ "$line" =~ Test\ Case\ .*(passed|failed|skipped)|error:|Openlane\ UI\ test|\*\*\  ]]; then echo "$line"; fi
    done
    seen=$total
  fi
  [ $alive = 0 ] && { wait $xcb; status=$?; break; }
  sleep 1
done
echo "Full log: iosApp/$log"
exit $status
