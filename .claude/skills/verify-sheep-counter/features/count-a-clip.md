# Count a clip

The counting code adds one for each animal that passes the counting point, and subtracts one that turns back.
Synthetic clips with known tallies check it on a computer.

## Sub-features

- `count-video` gets the true tally from the pixels of each video, except for the known gaps below.
- `count-boxes` does the same from each list of boxes, with no video.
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
assert len(results) == 20, f"{len(results)} results"
assert wrong == {f"{name}.{kind}" for name in ("hidden-while-crossing", "hidden-for-a-second") for kind in ("mp4", "json")}, f"wrong tallies: {wrong}"
assert all(result["tally"] == 0 for result in results if result["input"] in wrong)
PY
drive gap "hidden-while-crossing counts 0, not 2, until the counting engine replaces FixedLineCounter (#12)"
drive gap "hidden-for-a-second counts 0, not 1, until the counting engine replaces FixedLineCounter (#12)"
```

## Gotchas

- `hidden-while-crossing` and `hidden-for-a-second` are wrong today, because `FixedLineCounter` holds the place of the
  counting engine (#12). An animal that is hidden as it crosses is not counted. The proof passes on the other clips and
  shows two known gaps. When the engine counts them correctly the check fails. That PR changes the expected set to
  `set()` and removes the `drive gap` lines.
- `FixedLineCounter` does not use the tracker. [Track animals](./track-animals.md) shows that the tracker follows the
  animals of those two clips.
- The videos need `ffmpeg`.
- The detector finds only the coloured boxes of these clips. A pass says nothing about real sheep.
