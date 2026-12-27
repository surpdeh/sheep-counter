#!/bin/bash
# Runs the instrumented tests, then the launch check, then two video replays, then the camera
# walk-through. Each runs even when an earlier one fails, so there are always recordings to look at.
set -uo pipefail

status=0
./gradlew connectedDebugAndroidTest --continue || status=1
# How closely the boxes fit, for the pull request, and why any test failed.
grep -rhoE '(YoloDetector|YoloDetectorTest|LiveDetectionTest) *: .*' --include='logcat-*.txt' */build/outputs/androidTest-results | cut -c1-1500
grep -rhA3 '<failure' --include='*.xml' */build/outputs/androidTest-results
bash "$(dirname "$0")/launch-smoke.sh" "${1:-build/evidence}" || status=1
synthetic=capture/src/androidTest/assets/dropped-frames.mp4
bash "$(dirname "$0")/replay-on-device.sh" "$synthetic" "${1:-build/evidence}" || status=1
objects=detect/src/androidTest/assets/moving-objects.mp4
detection="${1:-build/evidence}/detection"
bash "$(dirname "$0")/replay-on-device.sh" "$objects" "$detection" || status=1
grep -q 'found cat, .*cup.*person' "$detection/replay.txt" || { echo "The replay did not find the cat, cup and person." >&2; status=1; }
mv "$detection/replay.mp4" "$detection.mp4" || status=1
mv "$detection/replay.txt" "$detection.txt" || status=1
timeout -s INT -k 60 420 python3 "$(dirname "$0")/camera_flow.py" "${1:-build/evidence}" || status=1
exit "$status"
