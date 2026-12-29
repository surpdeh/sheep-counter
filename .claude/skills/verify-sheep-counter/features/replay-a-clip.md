# Replay a clip

A developer plays a video in the debug app in place of the camera, so that a feature can be shown without sheep.
Users of the release app never see it.

## Sub-features

- `replay-play` shows the clip playing, with its red, blue and yellow boxes.
- `replay-end` says that the replay finished and how many frames the video reader delivered.

## How to get to it (user POV)

- Run `bash scripts/replay-on-device.sh [clip.mp4] [evidence folder]`. The app has no button for it.

## Driving it with drive

```sh level-2
ffmpeg -v error -y -ss 1.5 -t 1.3 -i capture/src/androidTest/assets/dropped-frames.mp4 -fps_mode vfr "$OUT/dropped-frames-short.mp4"
bash scripts/replay-on-device.sh "$OUT/dropped-frames-short.mp4" "$OUT"
grep "Boxes seen on screen: blue red yellow" "$OUT/replay.txt"
drive wait "Replay of dropped-frames-short.mp4 finished: 30 frames, found nothing, 0 tracks, tally 0"
drive screenshot finished
```

## Gotchas

- `drive see` prints nothing while a clip plays, because Android cannot read a screen that keeps changing.
- The proof does not show that all 30 frames were drawn. The emulator and its recorder skip some.
- The emulator needs about a second for each frame, so the block cuts out the 1.3 seconds that show all three boxes.
  `-fps_mode vfr` keeps the gaps between its frames. `VideoFileFrameSourceTest` reads the whole clip. The cut needs `ffmpeg`.
- `replay-on-device.sh` makes its own recording, `replay.mp4`. Do not run `drive record` at the same time.
- `found nothing` is right for this clip. The detector knows animals and objects, not coloured boxes. The boxes on
  screen come from the clip. [Detect objects](./detect-objects.md) has a clip with real objects.
- The tally stays at 0 for this clip, because the detector finds nothing. [Live tally](./live-tally.md) has a clip that is counted.
- Give it no real sheep video on GitHub Actions. The evidence there is public.
