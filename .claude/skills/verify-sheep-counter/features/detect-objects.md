# Detect objects

Every object that the camera sees gets a box and a label, live. [Live tally](./live-tally.md) covers the count.

## Sub-features

- `detect-clip` finds the objects of a clip and draws their boxes on it.
- `track-device` numbers the boxes of that clip, and keeps the numbers.
- `detect-live` detects on the live camera, and shows the speed, the processor and the heat in debug builds.

## How to get to it (user POV)

- Open the app, allow the camera, and point it at an object.

## Driving it with drive

```sh level-2
bash scripts/replay-on-device.sh detect/src/androidTest/assets/moving-objects.mp4 "$OUT"
mv "$OUT/replay.mp4" "$OUT/detection.mp4"
grep "found cat, .*cup.*person" "$OUT/replay.txt"
tracks="$(sed -nE 's/.*, ([0-9]+) tracks, .*/\1/p' "$OUT/replay.txt")"
[ "$tracks" -ge 4 ]
[ "$tracks" -le 15 ]
drive launch --fresh
adb shell pm grant io.github.surpdeh.sheepcounter android.permission.CAMERA
drive launch
drive wait "Counting point"
for attempt in {1..30}; do
  drive see > "$OUT/names.txt"
  if grep "frames a second" "$OUT/names.txt"; then break; fi
  sleep 1
done
grep "frames a second" "$OUT/names.txt"
drive screenshot live-boxes
```

## Gotchas

- The boxes have no name to wait for. The speed shows only after a camera frame has been through the detector. Look at
  `live-boxes.png` for the box round the person. `LiveDetectionTest` checks where live boxes land, and
  `YoloDetectorTest` compares them with the desktop model.
- The speed line changes every second, so `drive see` sometimes prints nothing. That is why the block tries again.
- In debug builds each label ends with a number, such as "cup 3". Look at `detection.mp4`: the cat, the cup and the person
  keep theirs for the whole clip. [Track animals](./track-animals.md) covers the tracker.
- The clip has 45 frames and about 6 objects. The same model on a computer gave 10 tracks, because it loses and finds the
  spoons. A tracker that gave each frame new numbers would give over 100.
- The emulator runs the detector on its CPU. It proves nothing about a phone's GPU or speed. The Sheep benchmark app
  measures those, see [`docs/detection.md`](../../../../docs/detection.md#measure-a-phone).
- `replay-on-device.sh` makes its own recording. Do not run `drive record` at the same time.
