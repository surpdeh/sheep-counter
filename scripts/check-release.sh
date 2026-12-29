#!/bin/bash
# Fails if the release or benchmark app contains what is only for tests: the replay entry point,
# or the way to send feedback to another service. The debug app must contain both, which proves
# that the search works.
set -euo pipefail

./gradlew :app:assembleDebug :app:assembleRelease :app:assembleBenchmark

mentions() {
    unzip -p "$1" 'classes*.dex' AndroidManifest.xml | tr -d '\0' | grep -c -a "$2" || true
}
for name in ReplayActivity feedback-url networkSecurityConfig; do
    debug="$(mentions app/build/outputs/apk/debug/app-debug.apk "$name")"
    release="$(mentions app/build/outputs/apk/release/app-release-unsigned.apk "$name")"
    benchmark="$(mentions app/build/outputs/apk/benchmark/app-benchmark.apk "$name")"
    echo "Lines that mention $name: debug $debug, release $release, benchmark $benchmark"
    [ "$debug" -gt 0 ] || { echo "The debug app has no $name." >&2; exit 1; }
    [ "$release" -eq 0 ] && [ "$benchmark" -eq 0 ] || { echo "The release or benchmark app has $name." >&2; exit 1; }
done
