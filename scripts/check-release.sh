#!/bin/bash
# Fails if the release app contains the replay entry point. The debug app must
# contain it, which proves that the search works.
set -euo pipefail

./gradlew :app:assembleDebug :app:assembleRelease

entry_points() {
    unzip -p "$1" 'classes*.dex' AndroidManifest.xml | tr -d '\0' | grep -c -a ReplayActivity || true
}
debug="$(entry_points app/build/outputs/apk/debug/app-debug.apk)"
release="$(entry_points app/build/outputs/apk/release/app-release-unsigned.apk)"
echo "Lines that mention ReplayActivity: debug $debug, release $release"
[ "$debug" -gt 0 ] || { echo "The debug app has no replay entry point." >&2; exit 1; }
[ "$release" -eq 0 ] || { echo "The release app has a replay entry point." >&2; exit 1; }
