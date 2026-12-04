#!/bin/bash
# Runs the iOS UI tests on a connected iPhone, tapping through the app.
#   ./run-ui-tests.sh                                   every test except the speed test
#   ./run-ui-tests.sh testFullVpnConnectsAndChangesIp   one test (or several)
#   QUIETROUTE_SPEED=1 ./run-ui-tests.sh                  include the speed test (uses 100-200 MB)
#   DEVICE=<udid> ./run-ui-tests.sh
#   QUIETROUTE_TRUSTED_WIFI="<Wi-Fi name>" ./run-ui-tests.sh testAutoConnectRulesFollowTheNetwork
#   QUIETROUTE_SOAK_MINUTES=30 ./run-ui-tests.sh testLongSessionStaysUp
#   ./run-ui-tests.sh --reboot                          connect, restart the phone, check the VPN came back
#
# A run that prints nothing for 10 minutes is stuck (it happens after some failures): it is stopped
# and the VPN turned off.
#
# While the tests run, this script answers two markers the tests print:
#   QUIETROUTE_FAIL_NEXT_NOW   copies debug-fail-next into the app, so the next server "fails"
#   QUIETROUTE_DEAD_NEXT_NOW   copies debug-dead-next into the app, so the next server "passes no traffic"
#   QUIETROUTE_KILL_TUNNEL_NOW kills the Packet Tunnel process, to test the kill switch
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

if [ "${1:-}" = "--reboot" ]; then
  export QUIETROUTE_REBOOT=1
  "$0" testRebootPrepare || exit 1
  echo "[mac] restarting the iPhone"
  xcrun devicectl device reboot --device "$DEVICE" >/dev/null 2>&1 || { echo "[mac] couldn't restart it" >&2; exit 1; }
  sleep 20
  echo "[mac] waiting for the iPhone to come back. Unlock it with the passcode when it asks."
  for _ in $(seq 1 120); do
    json=$(mktemp)
    if xcrun devicectl device info lockState --device "$DEVICE" -j "$json" >/dev/null 2>&1 \
       && python3 -c 'import json,sys; r=json.load(open(sys.argv[1]))["result"]; sys.exit(0 if r.get("unlockedSinceBoot") else 1)' "$json"; then
      unlocked=1; break
    fi
    sleep 5
  done
  [ "${unlocked:-}" = 1 ] || { echo "[mac] the iPhone wasn't unlocked within 10 minutes" >&2; exit 1; }
  echo "[mac] unlocked; giving iOS 30 s to start the VPN by itself"
  sleep 30
  QUIETROUTE_KEEP_VPN=1 "$0" testRebootVpnIsBack
  exit $?
fi

# A test that failed while connected can leave the kill switch holding all traffic, and an
# offline iPhone won't launch the test runner. Debug builds turn the VPN off with this argument.
stop_vpn() {
  xcrun devicectl device process launch --device "$DEVICE" --terminate-existing $APP_ID -- -quietroute-stop-vpn >/dev/null 2>&1 \
    && sleep 3 && echo "[mac] turned the VPN off"
}
[ -z "${QUIETROUTE_KEEP_VPN:-}" ] && stop_vpn

only=()
for t in "$@"; do only+=("-only-testing:QuietrouteUITests/QuietrouteUITests/$t"); done

mkdir -p build/ui-tests
stamp=$(date +%Y%m%d-%H%M%S)
log="build/ui-tests/run-$stamp.log"
: > "$log"

export TEST_RUNNER_QUIETROUTE_SPEED="${QUIETROUTE_SPEED:-0}"
export TEST_RUNNER_QUIETROUTE_MAC_HELPER=1
export TEST_RUNNER_QUIETROUTE_TRUSTED_WIFI="${QUIETROUTE_TRUSTED_WIFI:-}"
export TEST_RUNNER_QUIETROUTE_SOAK_MINUTES="${QUIETROUTE_SOAK_MINUTES:-0}"
export TEST_RUNNER_QUIETROUTE_REBOOT="${QUIETROUTE_REBOOT:-0}"
xcodebuild test -project iosApp.xcodeproj -scheme iosApp \
  -destination "id=$DEVICE" -allowProvisioningUpdates \
  -derivedDataPath build/ui-tests -resultBundlePath "build/ui-tests/results-$stamp.xcresult" \
  ${only[@]+"${only[@]}"} > "$log" 2>&1 &
xcb=$!

copy_flag() { # $1: the file name to put in the app's Documents
  local f; f=$(mktemp -d)/$1; : > "$f"
  xcrun devicectl device copy to --device "$DEVICE" --domain-type appDataContainer \
    --domain-identifier "$APP_ID" --source "$f" --destination "Documents/$1" >/dev/null 2>&1 \
    && echo "[mac] copied $1 into the app" || echo "[mac] couldn't copy $1"
}

tunnel_pid() {
  local json; json=$(mktemp)
  xcrun devicectl device info processes --device "$DEVICE" -j "$json" >/dev/null 2>&1
  python3 -c '
import json, sys
d = json.load(open(sys.argv[1]))
for p in d.get("result", {}).get("runningProcesses", []):
    if "QuietrouteTunnel" in p.get("executable", ""):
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
quiet=0
while :; do
  alive=1; kill -0 $xcb 2>/dev/null || alive=0
  total=$(wc -l < "$log")
  if [ "$total" -gt "$seen" ]; then
    sed -n "$((seen + 1)),${total}p" "$log" | while IFS= read -r line; do
      case "$line" in
        *QUIETROUTE_FAIL_NEXT_NOW*) copy_flag debug-fail-next ;;
        *QUIETROUTE_DEAD_NEXT_NOW*) copy_flag debug-dead-next ;;
        *QUIETROUTE_KILL_TUNNEL_NOW*) sleep 2; kill_tunnel ;;
      esac
      if [[ "$line" =~ Test\ Case\ .*(passed|failed|skipped)|error:|Quietroute\ UI\ test|\*\*\  ]]; then echo "$line"; fi
    done
    seen=$total
    quiet=0
  else
    quiet=$((quiet + 1))
  fi
  [ $alive = 0 ] && { wait $xcb; status=$?; break; }
  if [ $quiet -ge 600 ]; then
    echo "[mac] nothing printed for 10 minutes: the run is stuck, stopping it"
    kill $xcb 2>/dev/null; sleep 3; kill -9 $xcb 2>/dev/null
    stop_vpn
    status=1; break
  fi
  sleep 1
done
echo "Full log: iosApp/$log"
exit $status
