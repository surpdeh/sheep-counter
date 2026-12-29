# Save tallies

The user keeps a count with one tap and starts again from zero. A list shows the saved tallies with the newest first,
and any of them can be deleted, with a few seconds to undo that. The tallies stay on the phone.

## Sub-features

- `save-reset` stores the count and the correction, says "Saved 3", and starts again from zero.
- `save-once` stores one tally for a double tap.
- `save-negative` stores a total below zero.
- `save-list` shows the total and the time, with the count and the correction in smaller text.
- `save-restart` still has the tallies after the app is closed and opened again.
- `save-zone` shows the times in the phone's time zone, also when it changes while the list is open.
- `save-delete` deletes one tally, and brings it back with **Undo** for about eight seconds.

## How to get to it (user POV)

- Tap **Save tally** on the camera screen.
- Tap **Tallies** on the camera screen. Tap the bin beside a tally to delete it. **Camera** or the back key goes back.

## Driving it with drive

```sh level-2
drive launch --fresh
adb shell pm grant io.github.surpdeh.sheepcounter android.permission.CAMERA
zone="$(adb shell getprop persist.sys.timezone)"
restore() {
  adb shell settings delete secure accessibility_non_interactive_ui_timeout_ms
  adb shell cmd alarm set-timezone "${zone:-GMT}"
}
trap restore EXIT
adb shell settings put secure accessibility_non_interactive_ui_timeout_ms 30000

ffmpeg -v error -y -ss 1.5 -t 0.2 -i capture/src/androidTest/assets/dropped-frames.mp4 "$OUT/still.mp4"
bash scripts/replay-on-device.sh "$OUT/still.mp4" "$OUT"
grep "found nothing, 0 tracks, tally 0$" "$OUT/replay.txt"
drive record
for tap in {1..3}; do drive tap "Add one"; done
drive wait "Corrected +3"
before="$(adb shell date +%s)"
drive tap "Save tally" --twice
after="$(adb shell date +%s)"
drive wait "Saved 3"
drive wait "0"
drive wait "Objects counted"
drive screenshot saved
drive tap "Subtract one"
drive wait "Corrected −1"
drive tap "Save tally"
drive wait "Saved −1"
drive wait "Objects counted"
drive tap "Tallies"
drive wait "Delete tally of −1"
drive wait "Delete tally of 3"
drive screenshot list
printf '  %s\n' "Counted 0, corrected −1" "Counted 0, corrected +3" > "$OUT/expected.txt"
grep "Counted" "$OUT/list.txt" | diff "$OUT/expected.txt" -
grep "^  3$" "$OUT/list.txt"
grep "^  −1$" "$OUT/list.txt"
drive stop
mv "$OUT/recording.mp4" "$OUT/saving.mp4"

drive launch
drive record
drive tap "Tallies"
drive wait "Delete tally of 3"
drive screenshot after-restart
grep "Counted" "$OUT/after-restart.txt" | diff "$OUT/expected.txt" -
if adb shell dumpsys media.camera | sed -n '/Active Camera Clients:/,/]/p' | grep sheepcounter; then exit 1; fi

# Waits until the older tally, the last on screen, shows the time of its save in time zone $1.
shows_time_in() {
  first="$(TZ="$1" date -d "@$before" "+%-I:%M %P")"
  last="$(TZ="$1" date -d "@$after" "+%-I:%M %P")"
  for attempt in {1..30}; do
    drive see > "$OUT/times.txt"
    if grep -E "^  .+, [0-9]+:[0-9]+ [ap]m$" "$OUT/times.txt" | tail -n 1 | grep -E ", ($first|$last)$"; then return; fi
    sleep 1
  done
  return 1
}
shows_time_in "${zone:-GMT}"
adb shell cmd alarm set-timezone Asia/Kathmandu
shows_time_in Asia/Kathmandu
drive screenshot kathmandu
adb shell cmd alarm set-timezone "${zone:-GMT}"
shows_time_in "${zone:-GMT}"

drive tap "Delete tally of 3"
drive tap "Undo"
drive wait "Delete tally of 3"
drive screenshot undone
grep "Counted" "$OUT/undone.txt" | diff "$OUT/expected.txt" -
drive tap "Delete tally of 3"
drive wait "Deleted 3"
drive tap "Delete tally of −1"
drive wait "No saved tallies yet"
drive screenshot deleted
drive key back
drive wait "Counting point"
drive tap "Tallies"
drive wait "No saved tallies yet"
drive screenshot deleted-for-good
if grep "Undo" "$OUT/deleted-for-good.txt"; then exit 1; fi
drive stop
```

## Gotchas

- `drive launch --fresh` erases the saved tallies, so this block stops there on a real phone.
- "Saved 3" goes after four seconds, which can be less than `drive wait` needs to read the screen. So the block sets
  Android's own accessibility setting for more time to read messages, and removes it at the end.
  `LiveCountingScreenTest` checks the four seconds.
- The clip has only a few frames, and nothing in it is counted, so the block saves corrections. It stands in for the camera
  because reading the screen takes twice as long while the emulator detects objects. It needs `ffmpeg`.
  [Live tally](./live-tally.md) saves an automatic count. `SavedTalliesTest` checks a double tap with an animal in between.
- `saving.mp4` shows the saves and the list. `recording.mp4` shows the restart, the time zones, delete and undo.
- Kathmandu is 5 hours and 45 minutes ahead of UTC, so the minutes change too.
- A total below zero has a true minus sign, "−1", not a hyphen.
- A save that fails, such as on a full phone, is checked by `SavedTalliesTest` only.
