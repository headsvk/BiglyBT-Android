#!/usr/bin/env bash
# Everything CI runs on the emulator, split into two suites that CI runs in
# parallel on separate emulators (the kill-switch tests alone take ~4 min).
# Usage: emulator-tests.sh <apk dir> [main|killswitch|all]
# <apk dir>: the build job's artifacts, one subdirectory each.
#
#  main:       release smoke test (full app); remote-only app: release smoke
#              test and RemoteClientTest against the full app's core;
#              instrumented tests except VpnKillSwitchTest
#  killswitch: VpnKillSwitchTest
set -euo pipefail

DIR="$1"
SUITE="${2:-all}"
PKG=com.biglybt.android.client
RPKG=$PKG.remote
KILLSWITCH=com.biglybt.android.client.test.VpnKillSwitchTest
# By file name: app-{coreFlavor,noCoreFlavor}-fossFlavor-{release,debug,debug-androidTest}.apk
apk() { find "$DIR" -name "app-$1-fossFlavor-$2.apk" | head -1; }
need() { [ -n "$2" ] || { echo "FAIL: $1 APK missing in $DIR"; exit 1; }; }

RELEASE=$(apk coreFlavor release); need release "$RELEASE"
DEBUG=$(apk coreFlavor debug); need debug "$DEBUG"
TEST=$(apk coreFlavor debug-androidTest); need androidTest "$TEST"
if [ "$SUITE" != killswitch ]; then
  RRELEASE=$(apk noCoreFlavor release); need "remote release" "$RRELEASE"
  RDEBUG=$(apk noCoreFlavor debug); need "remote debug" "$RDEBUG"
  RTEST=$(apk noCoreFlavor debug-androidTest); need "remote androidTest" "$RTEST"
fi

# Runs an instrumentation, saves its output and logcat (instrumentation-<name>
# .txt / -logcat.txt); fails the script if a test failed.
# instrument <output name> <test package> [am instrument args...]
instrument() {
  local name=$1 testpkg=$2; shift 2
  adb logcat -c
  set +e
  adb shell am instrument -w -r "$@" $testpkg/androidx.test.runner.AndroidJUnitRunner \
    | tee "instrumentation-$name.txt"
  set -e
  adb logcat -d > "instrumentation-$name-logcat.txt" || true
  # am instrument exits 0 even when tests fail; its summary line says.
  grep -q '^OK (' "instrumentation-$name.txt" || { echo "$name tests FAILED"; exit 1; }
}

if [ "$SUITE" != killswitch ]; then
  bash "$(dirname "$0")/release-smoke.sh" "$RELEASE"

  # Remote-only app. The full release app's core is still running from the
  # smoke test (web UI on 127.0.0.1:9093), so it has a real BiglyBT to control.
  adb uninstall $RPKG >/dev/null 2>&1 || true
  adb install "$RRELEASE"
  adb logcat -c
  adb shell am start -W -n $RPKG/$PKG.activity.IntentHandler
  sleep 5
  adb logcat -d > remote-release-logcat.txt
  if grep -E "FATAL EXCEPTION|VerifyError" -A3 remote-release-logcat.txt | grep -m5 .; then
    echo "FAIL: remote-only release app crashed on start"; exit 1
  fi
  [ -n "$(adb shell pidof $RPKG || true)" ] || { echo "FAIL: remote-only app not running"; exit 1; }
  echo "remote-only release smoke test passed"

  adb uninstall $RPKG >/dev/null 2>&1 || true
  adb install "$RDEBUG"
  adb install -r -t "$RTEST"
  instrument remote $RPKG.test
fi

# Instrumented tests of the full app run against its debug build
adb uninstall $PKG >/dev/null 2>&1 || true
adb install "$DEBUG"
adb install -r -t "$TEST"
case "$SUITE" in
  main) instrument core $PKG.test -e notClass $KILLSWITCH ;;
  killswitch) instrument core $PKG.test -e class $KILLSWITCH ;;
  *) instrument core $PKG.test ;;
esac
