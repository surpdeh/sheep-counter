#!/bin/bash
# Runs the instrumented tests, then the launch check, then the level 2 commands of the
# feature map (.claude/skills/verify-sheep-counter). Each runs even when an earlier one
# fails, so there are always recordings to look at.
set -uo pipefail

status=0
./gradlew connectedDebugAndroidTest --continue || status=1
# How closely the boxes fit, for the pull request, and why any test failed.
grep -rhoE '(YoloDetector|YoloDetectorTest|LiveDetectionTest|RecordingTest|LiveCamera) *: .*' --include='logcat-*.txt' */build/outputs/androidTest-results | cut -c1-1500
grep -rhA3 '<failure' --include='*.xml' */build/outputs/androidTest-results
bash "$(dirname "$0")/launch-smoke.sh" "${1:-build/evidence}" || status=1
.claude/skills/verify-sheep-counter/drive prove --level 2 --all --out "${1:-build/evidence}/verify" || status=1
exit "$status"
