# Open the app

The app opens from its icon straight to the live camera with the counting point, after the user allows the camera
once. It keeps that screen when the user leaves and comes back.

## Sub-features

- `open-first` asks for the camera on a new install, and shows the live view when the user allows it.
- `open-return` shows the live view after the user goes to the home screen and opens the app again.

## How to get to it (user POV)

- Tap the **Sheep counter** icon.

## Driving it with drive

```sh level-2
drive record
drive launch --fresh
drive wait permission_allow_foreground_only_button
drive screenshot first-launch
drive tap permission_allow_foreground_only_button
drive wait "Counting point"
sleep 10
drive screenshot live
drive key home
for attempt in {1..30}; do
  adb shell dumpsys activity activities | grep ResumedActivity | tee "$OUT/after-home.txt"
  if ! grep -q sheepcounter "$OUT/after-home.txt"; then break; fi
  sleep 1
done
if grep sheepcounter "$OUT/after-home.txt"; then exit 1; fi
adb shell am start -n io.github.surpdeh.sheepcounter/.app.MainActivity
drive wait "Counting point"
sleep 10
drive screenshot back-again
drive stop
```

## Gotchas

- On a new install, Android's own camera dialog is in front of the app. Tap it by resource id, because its wording
  changes between Android versions.
- The first camera picture can take over 5 seconds on the emulator, and it has no name to wait for. That is why this
  block sleeps before each screenshot. GitHub Actions links `live.png` and `recording.mp4` in the pull
  request. Look at `live.png` and `back-again.png` for the picture itself.
- Android takes a moment to leave the app after the home key, longer while the emulator's CPU runs the detector. That is
  why the block looks again for up to 30 seconds.
- To skip the dialog in another feature, run
  `adb shell pm grant io.github.surpdeh.sheepcounter android.permission.CAMERA` after `drive launch --fresh`, then
  `drive launch`.
