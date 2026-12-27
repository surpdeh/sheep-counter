#!/bin/bash
# Installs the debug app on a running emulator or phone, launches it,
# checks it is still running, and saves a screenshot.
set -euo pipefail

out="${1:-build/evidence}"
package=io.github.surpdeh.sheepcounter
mkdir -p "$out"

./gradlew :app:installDebug
adb logcat -c
adb shell am start -W -n "$package/.app.MainActivity" | tee "$out/launch.txt"
sleep 5
adb shell pidof "$package" >/dev/null || { adb logcat -d -s AndroidRuntime; exit 1; }
activities="$(adb shell dumpsys activity activities)"
grep -E 'ResumedActivity' <<<"$activities" | tee "$out/resumed.txt"
grep -q "$package" "$out/resumed.txt"
adb exec-out screencap -p > "$out/placeholder-screen.png"
