# Live tally

The camera screen counts each animal that passes the line, and turns its box from white to blue with a tick. The user
corrects the count by hand, or resets it and has a few seconds to undo that. The phone can vibrate on each count.

## Sub-features

- `tally-count` shows the automatic count of a clip in large digits.
- `tally-correct` adds or subtracts one, and says how much of the total is a correction.
- `tally-reset` clears the count and the correction, and lets the line turn again.
- `tally-undo` brings back the count and the correction, for about eight seconds after a reset.
- `tally-vibrate` vibrates when it is turned on and on each count. It is off on a new phone.

## How to get to it (user POV)

- Open the app, allow the camera, and point it at animals that walk past.
- Tap **+1**, **−1** or **Reset**. After a reset, tap **Undo**.
- Tap the button in the bottom corner of the picture to turn the vibration on or off.

## Driving it with drive

```sh level-2
vibrations() {
  adb shell dumpsys vibrator_manager > "$OUT/$1.txt"
  grep -c "io.github.surpdeh.sheepcounter" "$OUT/$1.txt" || true
}
drive launch --fresh
drive tap permission_allow_foreground_only_button
drive wait "Objects counted"
[ "$(vibrations vibrations-off)" -eq 0 ]
drive tap "Vibrate on each count"
turned_on="$(vibrations vibrations-on)"
[ "$turned_on" -ge 1 ]

bash scripts/replay-on-device.sh detect/src/androidTest/assets/passing-objects.mp4 "$OUT"
grep "tally 2$" "$OUT/replay.txt"
[ "$(vibrations vibrations-counted)" -gt "$turned_on" ]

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
drive tap "Undo"
drive wait "Corrected +1"
drive wait "3"
drive screenshot undone
drive tap "Reset"
drive wait "Reset from 3"
drive wait "Waiting for movement"
drive wait "0"
drive screenshot reset
if grep "Corrected" "$OUT/reset.txt"; then exit 1; fi
sleep 10
drive screenshot undo-gone
if grep "Undo" "$OUT/undo-gone.txt"; then exit 1; fi
drive stop
```

## Gotchas

- The emulator's camera shows a still picture, so nothing passes the line on the live screen. The clip takes the place of
  the camera. The screen, the count and the vibration are the same code.
- `replay.mp4` shows the count, and `recording.mp4` shows the correction, the undo and the reset.
- The names of the buttons are "Add one" and "Subtract one", not the "+1" and "−1" that they show.
- The tally goes below zero when more animals come back than went forward. The screen then says so. In a mob that walks
  both ways, the first animals decide which way is forward.
- The end of the time to undo has no name to wait for, so the block sleeps.
- `LiveCountTest` checks that the tally on screen is the engine's after every frame. [Camera access and
  interruptions](./camera.md) checks that a tally survives Android closing the app.
- The vibration is checked in Android's own list of vibrations. Nobody has felt it on a phone.
