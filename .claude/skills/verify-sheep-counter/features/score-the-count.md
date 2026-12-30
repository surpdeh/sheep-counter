# Score the count

A developer sees how far the app's count is from the truth for each clip, on average, and why.
[`docs/benchmark.md`](../../../../docs/benchmark.md) explains the report.

## Sub-features

- `score-same` gives the same report for the same input.
- `score-mobs` scores made-up mobs by place, with no larger average error than today.
- `score-reasons` splits the error of a one-way mob into missed, double and false counts that add up to it.

## How to get to it (user POV)

- Run `python3 scripts/benchmark.py report`, or `python3 scripts/benchmark.py try <clip.mp4>` for a clip that is not stored.
- Open the `benchmark` workflow in GitHub Actions.

## Driving it with drive

```sh level-1
bash scripts/replay.sh score --mobs 1 2 3 > "$OUT/mobs.json"
bash scripts/replay.sh score --mobs 1 2 3 | cmp - "$OUT/mobs.json"
python3 - "$OUT/mobs.json" <<'PY'
import json, sys
report = json.load(open(sys.argv[1]))
averages = {s["place"]: s["averageErrorPercent"] for s in report["summaries"]}
print(averages)
assert averages.keys() == {"all", "gate", "paddock"}
assert averages["gate"] <= 0.34 and averages["paddock"] <= 6.67, averages
for clip in report["clips"]:
    print(clip)
    if clip["place"] == "gate" and clip["wrongDirection"] == 0:
        assert clip["error"] == clip["doubleCounts"] + clip["falseCounts"] - clip["missed"], clip
PY
```

## Gotchas

- This does not run the model, which needs `scripts/benchmark-requirements.txt`. The nightly `benchmark` workflow does.
- Real clips are private. Their numbers can go in a PR, but not their pictures, file names or places.
- The mistakes of the mobs are guesses. They compare one engine with another, and do not predict a count of sheep.
