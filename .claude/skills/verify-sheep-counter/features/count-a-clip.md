# Count a clip

The counting engine finds the direction in which the animals walk, and locks a line at right angles to it through the
counting point. It adds one for each animal that passes the line, and subtracts one that comes back. Clips with known
tallies check it on a computer, and the debug app counts a clip on the same screen as the camera.
[Live tally](./live-tally.md) covers that screen.

## Sub-features

- `count-video` gets the true tally from the pixels of each synthetic video.
- `count-boxes` does the same from each list of boxes, with no video.
- `count-same` gives exactly the same result when a clip is counted again.
- `count-mobs` counts made-up mobs of a hundred through the mistakes of a detector, with no larger error than today.
- `count-device` counts the objects of a real clip in the debug app, and shows the line and the tally.

## How to get to it (user POV)

- Run `bash scripts/replay.sh run <clip>`. [`docs/replay.md`](../../../../docs/replay.md) explains the output.
- Run `bash scripts/replay-on-device.sh <clip.mp4>` to see it in the debug app.

## Driving it with drive

```sh level-1
bash scripts/replay.sh generate "$OUT/clips"
bash scripts/replay.sh run "$OUT"/clips/*.mp4 "$OUT"/clips/*.json > "$OUT/report.json"
bash scripts/replay.sh run "$OUT"/clips/*.mp4 "$OUT"/clips/*.json | cmp - "$OUT/report.json"
bash scripts/replay.sh run --mobs 1 2 3 > "$OUT/mobs.json"
python3 - "$OUT/report.json" "$OUT/mobs.json" <<'PY'
import json, sys
clips, mobs = (json.load(open(path)) for path in sys.argv[1:])
for result in clips + mobs:
    print(f"{result['input']}: counted {result['tally']}, true tally {result['expectedTally']}")
assert len(clips) == 20, f"{len(clips)} results"
for result in clips:
    assert result["tally"] == result["expectedTally"], result
    assert [event["type"] for event in result["events"]].count("line-locked") == 1, result
assert len(mobs) == 6, f"{len(mobs)} mobs"
for result in mobs:
    limit = 1 if result["input"].startswith("gate") else 6
    assert abs(abs(result["tally"]) - result["expectedTally"]) <= limit, result["input"]
PY
```

```sh level-2
bash scripts/replay-on-device.sh detect/src/androidTest/assets/passing-objects.mp4 "$OUT"
grep "found .*cat.*person.* tally 2$" "$OUT/replay.txt"
```

## Gotchas

- The detector of the synthetic clips finds only their coloured boxes. A pass says nothing about real sheep.
- In a two-way mob the first animals decide which way is forward, so the tally can come out negative. The check looks at its
  size only. The errors of the two ways partly cancel out in a tally, so it looks better than the tracking is.
- The mistakes of the mobs are guesses. They compare one engine with another, and do not predict a count of sheep.
- In `passing-objects.mp4` a person and two cats pass to the right, and the second cat comes back, so the true tally is 2.
  `scripts/passing-objects.sh` draws it. Look at `replay.mp4` for the line and the tally.
- `replay-on-device.sh` makes its own recording. Do not run `drive record` at the same time.
- The videos need `ffmpeg`.
