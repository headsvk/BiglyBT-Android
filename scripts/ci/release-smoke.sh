#!/usr/bin/env bash
# Release-build smoke test on a running emulator (used by CI's "emulator" job).
#
# Installs the R8-processed release APK on a clean device, goes through the
# first-run screens like a user would (BiglyBTService isn't exported, so it
# can't be started from the shell), and checks for regressions we have hit
# before:
#  - R8/D8 bugs that only show up in release builds: VerifyError in the
#    BiglyBT engine (partial-R8 packageScope), mlDHT failing to initialize
#    (DHTtype static initializer losing its field stores).
#  - First-run race in core 4.x: the custom config was applied before it was
#    written, so the web UI came up on its default 0.0.0.0:9091 (reachable
#    from the LAN) instead of 127.0.0.1:9093.
#
# Usage: release-smoke.sh <release.apk>
set -euo pipefail

APK="$1"
PKG=com.biglybt.android.client
LOG=release-smoke-logcat.txt

fail() { echo "FAIL: $*"; adb logcat -d > "$LOG" || true; exit 1; }

adb uninstall $PKG >/dev/null 2>&1 || true
adb install "$APK"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb logcat -c

# Taps the element with resource-id $1 once it is on screen, and (if given)
# text $2 is on screen too (waits up to 60 s)
tap_id() {
  for i in $(seq 1 30); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    ui=$(adb shell cat /sdcard/ui.xml 2>/dev/null || true)
    b=$(echo "$ui" | tr '>' '\n' \
      | grep "resource-id=\"$1\"" | grep -o 'bounds="[^"]*"' | head -1 || true)
    if [ -n "$b" ] && { [ -z "${2:-}" ] || echo "$ui" | grep -q "$2"; }; then
      set -- $(echo "$b" | tr -c '0-9' ' ')
      adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
      return 0
    fi
    sleep 2
  done
  return 1
}

# First run: "Torrent Using This Device", accept the GDPR notice, OK on the
# local client settings dialog. That creates the core profile and starts the
# core service.
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell cmd statusbar collapse || true
adb shell am start -W -n $PKG/.activity.IntentHandler
tap_id $PKG:id/login_server_header || fail "first-run screen not shown"
tap_id android:id/button1 "GDPR Notification" || fail "GDPR notice not shown"
tap_id android:id/button1 "Torrent Service Options" \
  || fail "local client settings dialog not shown"

uid=$(adb shell cmd package list packages -U $PKG | grep "^package:$PKG " \
  | sed -n 's/.*uid:\([0-9]*\).*/\1/p' | head -1)
[ -n "$uid" ] || fail "could not find the app's uid"
echo "app uid: $uid"

# Sockets owned by the app: "table local_address" per line
sockets() {
  for t in tcp tcp6 udp udp6; do
    adb shell cat /proc/net/$t | awk -v uid="$uid" -v t="$t" '$8 == uid { print t, $2, $4 }'
  done
}

# 9093 = 0x2385, 9091 = 0x2383; state 0A = LISTEN
listening=""
for i in $(seq 1 90); do
  if sockets | grep -E '^tcp6? ' | grep -q ':2385 0A'; then listening=1; break; fi
  sleep 2
done
[ -n "$listening" ] || fail "web UI not listening on port 9093 after 180 s"

# Let plugins (mlDHT etc.) finish initializing
sleep 30
socks=$(sockets)
echo "$socks"
adb logcat -d > "$LOG"

echo "$socks" | grep -E '^tcp6? ' | grep ':2385 0A' | grep -v -E '0100007F:2385|0000000000000000FFFF00000100007F:2385' \
  && fail "web UI listens on a non-loopback address"
echo "$socks" | grep -E '^tcp6? ' | grep -q ':2383 0A' \
  && fail "web UI listens on its default port 9091 (custom config not applied)"

grep -E 'VerifyError|Rejecting re-init on previously-failed class' "$LOG" | grep -v '^--' | head -5 | grep . \
  && fail "VerifyError in release build"
grep -iE "Error initializing plugin" "$LOG" | head -5 | grep . \
  && fail "a core plugin failed to initialize"
grep -E "FATAL EXCEPTION" -A3 "$LOG" | head -20 | grep . \
  && fail "app crashed"

pidof_core=$(adb shell pidof $PKG:core_service || true)
[ -n "$pidof_core" ] || fail "core service process is not running"

echo "release smoke test passed"
