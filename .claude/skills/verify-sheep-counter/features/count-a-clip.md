# Count a clip

The counting code adds one for each animal that passes the counting point, and subtracts one that turns back.
Synthetic clips with known tallies check it on a computer.

## Sub-features

- `count-video` gets the true tally from the pixels of each video.
- `count-boxes` gets the true tally from each list of boxes, with no video.
- `count-same` gives exactly the same result when a clip is counted again.

## How to get to it (user POV)

- Run `bash scripts/replay.sh run <clip>`. [`docs/replay.md`](../../../../docs/replay.md) explains the output.

## Driving it with drive

```sh level-1
bash scripts/replay.sh generate "$OUT/clips"
bash scripts/replay.sh run "$OUT"/clips/*.mp4 "$OUT"/clips/*.json > "$OUT/report.json"
bash scripts/replay.sh run "$OUT"/clips/*.mp4 "$OUT"/clips/*.json | cmp - "$OUT/report.json"
python3 - "$OUT/report.json" <<'PY'
import json, sys
results = json.load(open(sys.argv[1]))
for result in results:
    print(f"{result['input']}: counted {result['tally']}, true tally {result['expectedTally']}")
wrong = {result["input"] for result in results if result["tally"] != result["expectedTally"]}
assert len(results) == 16, f"{len(results)} results"
assert wrong == {"hidden-while-crossing.mp4", "hidden-while-crossing.json"}, f"wrong tallies: {wrong}"
PY
```

## Gotchas

- `hidden-while-crossing` is wrong today, because `FixedLineCounter` holds the place of the counting engine (#12).
  The check names it. When the engine counts it correctly the check fails, and that PR changes the expected set to
  `set()`.
- The videos need `ffmpeg`.
- The detector finds only the coloured boxes of these clips. A pass says nothing about real sheep.
