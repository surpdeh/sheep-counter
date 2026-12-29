# Live tally

The camera screen counts each animal that passes the line, and turns its box from white to blue with a tick. The user
corrects the count by hand, or resets it and has a few seconds to undo that.

## Sub-features

- `tally-count` shows the automatic count of a clip in large digits.
- `tally-save` saves an automatic count together with its correction.
- `tally-correct` adds or subtracts one, and says how much of the total is a correction.
- `tally-reset` clears the count and the correction, and lets the line turn again.
- `tally-undo` brings back the count and the correction, for about eight seconds after a reset.

## How to get to it (user POV)

- Open the app, allow the camera, and point it at animals that walk past.
- Tap **+1**, **−1** or **Reset**. After a reset, tap **Undo**.

## Driving it with drive

```sh level-2
more_time() { adb shell settings put secure accessibility_non_interactive_ui_timeout_ms 30000; }
usual_time() { adb shell settings delete secure accessibility_non_interactive_ui_timeout_ms; }
trap usual_time EXIT
more_time

bash scripts/replay-on-device.sh detect/src/androidTest/assets/passing-objects.mp4 "$OUT"
grep "found .*cat.*person.* tally 2$" "$OUT/replay.txt"

drive record
drive wait "2"
drive wait "Objects counted"
drive tap "Add one"
drive tap "Add one"
drive wait "Corrected +2"
drive tap "Subtract one"
drive wait "Corrected +1"
drive wait "3"
drive screenshot corrected
drive tap "Reset"
drive wait "Reset from 3"
drive wait "Waiting for movement"
drive wait "0"
drive screenshot reset
if grep "Corrected" "$OUT/reset.txt"; then exit 1; fi
drive tap "Undo"
drive wait "Corrected +1"
drive wait "3"
drive screenshot undone

drive tap "Save tally"
drive tap "Tallies"
drive wait "Delete tally of 3"
drive wait "Counted 2, corrected +1"
drive screenshot saved
drive key back
drive wait "Objects counted"

usual_time
drive tap "Add one"
drive wait "Corrected +1"
drive tap "Reset"
drive wait "Reset from 1"
sleep 10
drive screenshot undo-gone
if grep "Undo" "$OUT/undo-gone.txt"; then exit 1; fi
drive stop
```

## Gotchas

- The emulator's camera shows a still picture, so nothing passes the line on the live screen. The clip takes the place of
  the camera. The screen and the count are the same code.
- `replay.mp4` shows the count, and `recording.mp4` shows the correction, the reset, the undo and the save.
- The names of the buttons are "Add one" and "Subtract one", not the "+1" and "−1" that they show.
- The tally goes below zero when more animals come back than went forward. The screen then says so. In a mob that walks
  both ways, the first animals decide which way is forward.
- **Undo** goes after eight seconds, which is too short to read the whole screen first. So the block sets Android's own
  accessibility setting for more time to read messages. It removes the setting before it checks that **Undo** goes.
- The end of the time to undo has no name to wait for, so the block sleeps.
- [Save tallies](./save-tallies.md) covers the list. It saves corrections only, so this block saves an automatic count.
- The replay takes about two minutes on GitHub Actions. Check a counted clip here instead of replaying it for another feature.
- `LiveCountTest` checks that the tally on screen is the engine's after every frame. [Camera access and
  interruptions](./camera.md) checks that a tally survives Android closing the app.
