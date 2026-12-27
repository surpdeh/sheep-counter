#!/bin/bash
# Runs the instrumented tests, then the launch check. The launch check runs even
# when a test fails, so there is always a screenshot and recording to look at.
set -uo pipefail

status=0
./gradlew connectedDebugAndroidTest --continue || status=1
bash "$(dirname "$0")/launch-smoke.sh" "${1:-build/evidence}" || status=1
exit "$status"
