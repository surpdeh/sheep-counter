#!/bin/bash
# Replays a video in the debug app on a running emulator or phone, in place of the camera.
# Records the screen and fails if the replay does not finish.
#   replay-on-device.sh [clip.mp4] [evidence folder]
set -euo pipefail

clip="${1:-capture/src/androidTest/assets/dropped-frames.mp4}"
out="${2:-build/evidence}"
package=io.github.surpdeh.sheepcounter
name="$(basename "$clip")"
[[ "$name" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Rename the clip: use only letters, digits, '.', '_' and '-'." >&2; exit 2; }
mkdir -p "$out"

./gradlew :app:installDebug
adb shell run-as "$package" mkdir -p files
adb exec-in run-as "$package" sh -c "'cat > files/$name'" < "$clip"
adb logcat -c

adb shell screenrecord --time-limit 60 /data/local/tmp/replay.mp4 &
recorder=$!
sleep 2
adb shell am start -W -S -n "$package/.app.ReplayActivity" --es clip "$name"
result=""
for _ in $(seq 60); do
    result="$(adb logcat -d -s Replay:I | grep -E 'Replay of .* (finished|failed)' || true)"
    [ -z "$result" ] || break
    sleep 1
done
sleep 1
adb exec-out screencap -p > "$out/replay-end.png"
adb shell pkill -INT screenrecord || true
wait "$recorder" || true
adb pull /data/local/tmp/replay.mp4 "$out/replay.mp4"
adb shell rm /data/local/tmp/replay.mp4

echo "${result:-No result after 60 seconds}" | tee "$out/replay.txt"
grep -q finished "$out/replay.txt" || { adb logcat -d -s AndroidRuntime; exit 1; }
