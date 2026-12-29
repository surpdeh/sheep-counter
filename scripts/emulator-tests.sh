#!/bin/bash
# Runs the instrumented tests, then the level 2 commands of the feature map
# (.claude/skills/verify-sheep-counter), even when a test fails, so there are always
# recordings to look at.
set -uo pipefail

drive=.claude/skills/verify-sheep-counter/drive

# The tests end by removing the app, which brings the home screen to the front. If the app covers it again before it has
# started, Android keeps saying that the home screen is not responding, in front of every check.
wait_for_home_screen() {
    local steady=0 window
    adb shell input keyevent KEYCODE_HOME
    for _ in $(seq 60); do
        window="$(adb shell dumpsys window | grep -m1 'mCurrentFocus=')"
        case "$window" in
            *"Not Responding"*) steady=0; echo "$window"; "$drive" tap aerr_wait ;;
            *launcher*) steady=$((steady + 1)) ;;
            *) steady=0 ;;
        esac
        [ "$steady" -lt 8 ] || { echo "The home screen is ready"; return; }
        sleep 2
    done
    echo "The home screen did not settle: $window"
    return 1
}

status=0
./gradlew connectedDebugAndroidTest --continue || status=1
# How closely the boxes fit, for the pull request, and why any test failed.
grep -rhoE '(YoloDetector|YoloDetectorTest|LiveDetectionTest|RecordingTest|LiveCamera) *: .*' --include='logcat-*.txt' */build/outputs/androidTest-results | cut -c1-1500
grep -rhA3 '<failure' --include='*.xml' */build/outputs/androidTest-results
wait_for_home_screen || status=1
"$drive" prove --level 2 --all --out "${1:-build/evidence}/verify" || status=1
exit "$status"
