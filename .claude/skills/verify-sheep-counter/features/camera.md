# Camera access and interruptions

The live view explains how to turn the camera on when it is refused. It gives the camera up when the user leaves,
and comes back with the tally unchanged.

## Sub-features

- `camera-refuse` explains the way back after a refusal, and after two refusals opens the settings.
- `camera-rotate` keeps the live view and the tally in each direction.
- `camera-leave` releases the camera on the home screen and behind the lock screen, then restores it.
- `camera-restore` keeps the tally when Android closes the app in the background.

## How to get to it (user POV)

- Refuse the camera when the app asks, then tap **Allow camera**.
- Turn the phone, lock it, or leave the app and come back.

## Driving it with drive

```sh level-2
drive launch --fresh
python3 scripts/camera_flow.py "$OUT"
```

## Gotchas

- `camera_flow.py` erases the app's data. `drive launch --fresh` stops this block first on a real phone.
- `camera_flow.py` makes its own recording, `camera-flow.mp4`, and stops every other screen recording. Do not run
  `drive record` at the same time.
- The emulator's camera shows a still picture, `testing/src/main/resources/reference/picture.jpg`. It proves nothing
  about picture quality or speed on a phone.
