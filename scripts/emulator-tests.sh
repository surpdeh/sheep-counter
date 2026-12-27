#!/bin/bash
# Runs the instrumented tests, then the launch check, then a video replay, then the camera
# walk-through. Each runs even when an earlier one fails, so there are always recordings to look at.
set -uo pipefail

status=0
./gradlew connectedDebugAndroidTest --continue || status=1
bash "$(dirname "$0")/launch-smoke.sh" "${1:-build/evidence}" || status=1
synthetic=capture/src/androidTest/assets/dropped-frames.mp4
bash "$(dirname "$0")/replay-on-device.sh" "$synthetic" "${1:-build/evidence}" || status=1
python3 "$(dirname "$0")/camera_flow.py" "${1:-build/evidence}" || status=1
exit "$status"
