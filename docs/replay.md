# Replay a video in place of the camera

You can run the counting flow with no camera and no sheep, on a computer or in the debug app.

## On a computer

Install `ffmpeg` to read or write video. Box lists do not need it.

```
bash scripts/replay.sh generate build/clips
bash scripts/replay.sh run build/clips/*.mp4
bash scripts/replay.sh run --real-time build/clips/crossing.json
bash scripts/replay.sh run --mobs 1 2 3
```

`generate` writes each clip in `SyntheticClips` twice: as an `.mp4`, and as a `.json` box list with
its true tally. `run` counts with the app's tracker and counting engine, and prints one JSON result per clip:

- `tally` is forward crossings minus backward crossings.
- `events` explains the tally, in time order:
  - `crossing` is an animal that passed the line. `track` is its number.
  - `line-locked` is the moment when the line stopped turning. `travelDegrees` is the direction of travel, clockwise from
    right. Crossings from before that moment are counted too, at the time they happened.
  - `unresolved` is an animal that was lost from view before the line and did not come back. It is not counted.
- `expectedTally` is the truth. For an `.mp4` it comes from the `.json` of the same name beside it.
- `framesSha256` covers every timestamp and pixel. Two runs of one video must print the same value.

With `--mobs` it counts the made-up mobs that are described below. In a two-way mob the first animals decide which way is
forward, so the tally can have the opposite sign of `expectedTally`.

To count one of the app's own recordings again, use [`replay.sh recount`](recording.md#count-a-recording-again).

## Check the tracker

```
bash scripts/replay.sh track build/clips/*.mp4
bash scripts/replay.sh track --mobs 1 2 3
```

`track` runs the app's tracker and prints one JSON result per clip:

- `tracks` is how many numbers the tracker gave out.
- `truth` compares the tracks with the true animals. A clip has it when its box list names them, in `animal`. For an
  `.mp4` the box list is the `.json` of the same name beside it.
  - `identitySwitches` counts how often an animal went on under another number.
  - `sharedTracks` counts the numbers that covered more than one animal.
  - `missedFrames` counts the frames in which an animal was in view with no track on it, out of `animalFrames`. The first
    frame of each animal is always missed, because a number takes two frames.
- `lengths` takes the place of `truth` for other clips. It says when each number was first and last seen.

`--mobs` makes two mobs of a hundred animals for each seed. One goes through a gate, and the other walks both ways and
several abreast. Their detections have jitter, misses, false boxes, wrong labels and merged boxes. Those mistakes are
guesses, not measured from sheep, so use the mobs to compare trackers and not to predict a count.

## What is not real yet

`ColourBoxDetector` is a stand-in that finds only the coloured boxes of synthetic clips. To count a real clip on a
computer, give `run` or `track` a box list.

## On an emulator or phone

```
bash scripts/replay-on-device.sh path/to/clip.mp4 build/evidence
```

The script copies the clip into the debug app's private storage, counts it on the counting screen, and saves a screen
recording. When the clip ends you can still use **−1**, **+1**, **Reset** and **Undo**. With no arguments it plays the
committed synthetic clip, in which the app's detector finds nothing. `detect/src/androidTest/assets/passing-objects.mp4`
has objects that it does find.

Recordings of real sheep stay private. Do not attach that evidence to an issue or a PR.

## Change a synthetic clip

Edit `SyntheticClips`. If you change `dropped-frames`, run `generate` and copy its `.mp4` to
`capture/src/androidTest/assets/`. A test fails if its timestamps or boxes no longer match the clip.
