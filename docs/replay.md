# Replay a video in place of the camera

You can run the counting flow with no camera and no sheep, on a computer or in the debug app.

## On a computer

Install `ffmpeg` to read or write video. Box lists do not need it.

```
bash scripts/replay.sh generate build/clips
bash scripts/replay.sh run build/clips/*.mp4
bash scripts/replay.sh run --real-time build/clips/crossing.json
```

`generate` writes each clip in `SyntheticClips` twice: as an `.mp4`, and as a `.json` box list with
its true tally. `run` prints one JSON result per clip:

- `tally` and `events` are what the counter found.
- `expectedTally` is the truth. For an `.mp4` it comes from the `.json` of the same name beside it.
- `framesSha256` covers every timestamp and pixel. Two runs of one video must print the same value.

Two parts are stand-ins:

- `ColourBoxDetector` finds only the coloured boxes of synthetic clips. To count a real clip on a
  computer, give `run` a box list.
- `FixedLineCounter` holds the place of the tracker (#11) and the counting engine (#12). It gets
  `hidden-while-crossing` wrong. Pass the real `Counter` to `run` in `Runner.kt` when it exists.

## On an emulator or phone

```
bash scripts/replay-on-device.sh path/to/clip.mp4 build/evidence
```

The script copies the clip into the debug app's private storage, plays it, and saves a screen
recording. With no arguments it plays the committed synthetic clip.

Recordings of real sheep stay private. Do not attach that evidence to an issue or a PR.

## Change a synthetic clip

Edit `SyntheticClips`. If you change `dropped-frames`, run `generate` and copy its `.mp4` to
`capture/src/androidTest/assets/`. A test fails if its timestamps or boxes no longer match the clip.
