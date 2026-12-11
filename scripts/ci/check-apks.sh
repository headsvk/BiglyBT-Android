#!/usr/bin/env bash
# Checks the full and the remote-only release APKs can be installed side by
# side, and that the remote-only one carries no torrent core.
# Usage: check-apks.sh <full release apk> <remote-only release apk>
# Needs aapt2 from the Android SDK ($ANDROID_HOME or $ANDROID_SDK_ROOT).
set -euo pipefail

FULL="$1"
REMOTE="$2"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
AAPT2=$(ls -d "$SDK"/build-tools/*/ 2>/dev/null | sort -V | tail -1)aapt2
[ -x "$AAPT2" ] || [ -x "$AAPT2.exe" ] || { echo "FAIL: no aapt2 under $SDK/build-tools"; exit 1; }
[ -x "$AAPT2" ] || AAPT2="$AAPT2.exe"

fail=0
check() { # check <description> <expected> <actual>
  if [ "$2" = "$3" ]; then echo "ok:   $1 = $3"; else echo "FAIL: $1 = '$3', expected '$2'"; fail=1; fi
}
pkg()   { "$AAPT2" dump badging "$1" | sed -n "s/^package: name='\([^']*\)'.*/\1/p"; }
label() { "$AAPT2" dump badging "$1" | sed -n "s/^application-label:'\(.*\)'$/\1/p"; }
authorities() {
  "$AAPT2" dump xmltree --file AndroidManifest.xml "$1" \
    | sed -n 's/.*android:authorities([^)]*)="\([^"]*\)".*/\1/p' | tr ';' '\n' | sort -u
}
# Counts dex files mentioning the core's main implementation class
core_dex() { unzip -p "$1" 'classes*.dex' | grep -ac 'com/biglybt/core/impl/CoreImpl' || true; }

check "full app id" com.biglybt.android.client "$(pkg "$FULL")"
check "remote app id" com.biglybt.android.client.remote "$(pkg "$REMOTE")"
check "full app label" "BiglyBT" "$(label "$FULL")"
check "remote app label" "BiglyBT Remote" "$(label "$REMOTE")"

# Two installed apps may not declare the same provider authority
shared=$(comm -12 <(authorities "$FULL") <(authorities "$REMOTE"))
if [ -n "$shared" ]; then echo "FAIL: authorities in both APKs: $shared"; fail=1
else echo "ok:   no provider authority in both APKs ($(authorities "$REMOTE" | wc -l) in remote)"; fi

# The full app must contain the core (shows the check works), the remote not
if [ "$(core_dex "$FULL")" -gt 0 ]; then echo "ok:   full app contains the core"
else echo "FAIL: core not found in the full app; the check below proves nothing"; fail=1; fi
if [ "$(core_dex "$REMOTE")" -eq 0 ]; then echo "ok:   remote app contains no core"
else echo "FAIL: remote-only app contains the torrent core"; fail=1; fi

exit $fail
