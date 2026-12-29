#!/bin/bash
# Replays a video in the debug app on a running emulator or phone, in place of the camera.
# Records the screen and fails if the replay does not finish. With the default synthetic
# clip, or a cut of it named dropped-frames*, it also fails if the coloured boxes never appear.
#   replay-on-device.sh [clip.mp4] [evidence folder]
set -euo pipefail

clip="${1:-capture/src/androidTest/assets/dropped-frames.mp4}"
out="${2:-build/evidence}"
package=io.github.surpdeh.sheepcounter
name="$(basename "$clip")"
[[ "$name" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Rename the clip: use only letters, digits, '.', '_' and '-'." >&2; exit 2; }
has_coloured_boxes=false
[[ "$name" != dropped-frames* ]] || has_coloured_boxes=true
mkdir -p "$out"
colours="$(mktemp)"
trap 'rm -f "$colours"' EXIT

./gradlew -q :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell run-as "$package" mkdir -p files
adb push "$clip" "/data/local/tmp/$name"
adb shell chmod 644 "/data/local/tmp/$name"
adb shell run-as "$package" cp "/data/local/tmp/$name" "files/$name"
adb shell rm "/data/local/tmp/$name"
copied="$(adb shell run-as "$package" sha256sum "files/$name" | cut -d' ' -f1)"
[ "$copied" = "$(sha256sum "$clip" | cut -d' ' -f1)" ] || { echo "The clip did not copy intact." >&2; exit 1; }
adb logcat -c

adb shell screenrecord --time-limit 180 /data/local/tmp/screen-recording.mp4 &
recorder=$!
sleep 2
adb shell am start -W -S -n "$package/.app.ReplayActivity" --es clip "$name"
result=""
# GitHub's machines differ in speed by a factor of two, and the slow ones need over 2 minutes.
deadline=$((SECONDS + 300))
while [ "$SECONDS" -lt "$deadline" ]; do
    result="$(adb logcat -d -s Replay:I | grep -E 'Replay of .* (finished|failed)' || true)"
    [ -z "$result" ] || break
    if "$has_coloured_boxes"; then
        adb exec-out screencap | python3 scripts/screen_colours.py >> "$colours"
    else
        sleep 1
    fi
done
sleep 1
adb exec-out screencap -p > "$out/replay-end.png"
adb shell pkill -INT screenrecord || true
wait "$recorder" || true
adb pull /data/local/tmp/screen-recording.mp4 "$out/replay.mp4"
adb shell rm /data/local/tmp/screen-recording.mp4
adb shell run-as "$package" rm "files/$name"

echo "${result:-No result after 5 minutes}" | tee "$out/replay.txt"
grep -q finished "$out/replay.txt" || { adb logcat -d -s AndroidRuntime; exit 1; }
if "$has_coloured_boxes"; then
    seen="$(sort -u "$colours" | xargs)"
    echo "Boxes seen on screen: ${seen:-none}" | tee -a "$out/replay.txt"
    [ -n "$seen" ] || exit 1
fi
