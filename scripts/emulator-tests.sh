#!/bin/bash
# Runs the instrumented tests, then the level 2 commands of the feature map
# (.claude/skills/verify-sheep-counter), even when a test fails, so there are always
# recordings to look at.
set -uo pipefail

status=0
./gradlew connectedDebugAndroidTest --continue || status=1
# How closely the boxes fit, for the pull request, and why any test failed.
grep -rhoE '(YoloDetector|YoloDetectorTest|LiveDetectionTest|RecordingTest|LiveCamera) *: .*' --include='logcat-*.txt' */build/outputs/androidTest-results | cut -c1-1500
grep -rhA3 '<failure' --include='*.xml' */build/outputs/androidTest-results
# The tests end by removing the app. If the checks then open the app at once, Android can say for the rest of the run that
# the home screen is not responding, in front of everything.
adb shell input keyevent KEYCODE_HOME
sleep 15
.claude/skills/verify-sheep-counter/drive prove --level 2 --all --out "${1:-build/evidence}/verify" || status=1
exit "$status"
