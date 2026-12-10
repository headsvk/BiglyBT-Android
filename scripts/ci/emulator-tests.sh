#!/usr/bin/env bash
# Everything CI runs on the emulator. Usage: emulator-tests.sh <apk dir>
# (the build job's artifacts, one subdirectory each).
set -euo pipefail

DIR="$1"
PKG=com.biglybt.android.client
# By file name: app-coreFlavor-fossFlavor-{release,debug,debug-androidTest}.apk
apk() { find "$DIR" -name "app-coreFlavor-fossFlavor-$1.apk" | head -1; }

RELEASE=$(apk release)
DEBUG=$(apk debug)
TEST=$(apk debug-androidTest)
echo "release=$RELEASE debug=$DEBUG test=$TEST"
if [ -z "$RELEASE" ] || [ -z "$DEBUG" ] || [ -z "$TEST" ]; then
  echo "FAIL: an APK is missing in $DIR"; exit 1
fi

bash "$(dirname "$0")/release-smoke.sh" "$RELEASE"

# Instrumented tests run against the debug build
adb uninstall $PKG >/dev/null 2>&1 || true
adb install "$DEBUG"
adb install -r -t "$TEST"
adb logcat -c
set +e
adb shell am instrument -w -r $PKG.test/androidx.test.runner.AndroidJUnitRunner \
  | tee instrumentation-output.txt
set -e
adb logcat -d > instrumentation-logcat.txt
# am instrument exits 0 even when tests fail; its summary line says.
grep -q '^OK (' instrumentation-output.txt || { echo "instrumented tests FAILED"; exit 1; }
