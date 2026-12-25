#!/bin/bash
# Records which code runs when the app starts and when its main screens open, for src/main/baselineProfiles. Android compiles that code ahead of
# time, so the app is quick from its first days on and not only after weeks of use. Worth repeating after larger changes.
#
#   ./gradlew assembleRelease e2e:assembleDebug -PforProfile        # a release build that keeps its names
#   tools/profile.sh <key> [address]                                # with an emulator that allows adb root, and the test server running
set -euo pipefail
cd "$(dirname "$0")/.."; P=app.perigee.reader; OUT=app/src/main/baselineProfiles; mkdir -p "$OUT"
adb root >/dev/null; adb wait-for-device
adb uninstall $P >/dev/null 2>&1 || true
adb install -r -g app/build/outputs/apk/release/app-x86_64-release.apk; adb install -r -g e2e/build/outputs/apk/debug/e2e-debug.apk
journey() { adb shell am instrument -w -e class "app.perigee.e2e.Journey#$1" -e app $P -e journey yes -e key "$KEY" -e server "$SERVER" app.perigee.e2e/androidx.test.runner.AndroidJUnitRunner | tail -3; }
KEY=$1 SERVER=${2:-http://10.0.2.2:3900}
record() { # keeps only the app's own code and its libraries, not what Android generates while it runs
  sleep 3; adb shell "kill -s SIGUSR1 \$(pidof $P)"; sleep 3; adb shell am force-stop $P; adb shell pm dump-profiles --dump-classes-and-methods $P >/dev/null
  adb shell cat /data/misc/profman/$P-primary.prof.txt | grep -E '^(H|S|HS|SP|HP|HSP)?L' | sed 's/+.*//' | grep -vE '\$\$ExternalSynthetic|\$\$InternalSyntheticLambda' | sort -u > "$1"; wc -l "$1"
}
journey a_signIn
adb shell am force-stop $P; adb shell cmd package compile --reset $P; journey b_start; record "$OUT/startup-prof.txt"
journey c_mainScreens; record "$OUT/baseline-prof.txt"
