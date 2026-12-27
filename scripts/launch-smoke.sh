#!/bin/bash
# Installs the debug app on a running emulator or phone, records it launching,
# saves a screenshot and checks it is still running.
set -euo pipefail

out="${1:-build/evidence}"
package=io.github.surpdeh.sheepcounter
video=/sdcard/launch.mp4
mkdir -p "$out"

./gradlew :app:installDebug
adb logcat -c
adb shell input keyevent KEYCODE_HOME
adb shell screenrecord --time-limit 8 "$video" &
recorder=$!
sleep 1
adb shell am start -W -n "$package/.app.MainActivity" | tee "$out/launch.txt"
sleep 5
# Evidence is saved before the checks, so a failed launch still leaves some.
adb exec-out screencap -p > "$out/screenshot.png"
wait "$recorder"
adb pull "$video" "$out/recording.mp4"

adb shell pidof "$package" >/dev/null || { adb logcat -d -s AndroidRuntime; exit 1; }
activities="$(adb shell dumpsys activity activities)"
grep -E 'ResumedActivity' <<<"$activities" | tee "$out/resumed.txt"
grep -q "$package" "$out/resumed.txt"
