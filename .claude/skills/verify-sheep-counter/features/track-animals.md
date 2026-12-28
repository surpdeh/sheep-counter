# Track animals

Each animal keeps one number for as long as it is in view, also when it is hidden for up to two seconds. Users do not see
the numbers. The counting engine needs them to count each animal once.

## Sub-features

- `track-video` follows the animals of each synthetic video with no change of number.
- `track-boxes` does the same from each list of boxes, with no video.
- `track-mobs` follows mobs of a hundred through the mistakes of a detector, with no more changes of number than today.
- `track-device` numbers the boxes of a real clip in the debug app.

## How to get to it (user POV)

- Run `bash scripts/replay.sh track <clip>`. [`docs/replay.md`](../../../../docs/replay.md) explains the output.
- Open the debug app and point the camera at an object. Its label ends with its number, such as "sheep 3".

## Driving it with drive

```sh level-1
bash scripts/replay.sh generate "$OUT/clips"
bash scripts/replay.sh track "$OUT"/clips/*.mp4 "$OUT"/clips/*.json > "$OUT/clips.json"
bash scripts/replay.sh track --mobs 1 2 3 > "$OUT/mobs.json"
python3 - "$OUT/clips.json" "$OUT/mobs.json" <<'PY'
import json, sys
clips, mobs = (json.load(open(path)) for path in sys.argv[1:])
for result in clips + mobs:
    truth = result["truth"]
    print(f"{result['input']}: {truth['animals']} animals, {result['tracks']} tracks, "
          f"{truth['identitySwitches']} switches, {truth['sharedTracks']} shared")
assert len(clips) == 20, f"{len(clips)} clips"
for result in clips:
    truth = result["truth"]
    assert result["tracks"] == truth["animals"] > 0, result
    assert truth["identitySwitches"] == truth["sharedTracks"] == 0, result
assert len(mobs) == 6, f"{len(mobs)} mobs"
for result in mobs:
    limit = 3 if result["input"].startswith("gate") else 45
    assert result["truth"]["identitySwitches"] <= limit, result
PY
```

```sh level-2
bash scripts/replay-on-device.sh detect/src/androidTest/assets/moving-objects.mp4 "$OUT"
grep "found cat, .*cup.*person" "$OUT/replay.txt"
tracks="$(sed -nE 's/.*, ([0-9]+) tracks, .*/\1/p' "$OUT/replay.txt")"
[ "$tracks" -ge 4 ]
[ "$tracks" -le 15 ]
```

## Gotchas

- Look at `replay.mp4` for the numbers on the boxes. The cat, the cup and the person keep theirs for the whole clip.
- The level 2 clip has 45 frames and about 6 objects. The same model on a computer gave 10 tracks, because it loses and
  finds the spoons. A tracker that gave each frame new numbers would give over 100.
- The two-way mobs are not tracked well. About 1 number in 5 covers more than one animal, because near animals hide the
  far ones and the detector drops boxes that overlap by half. The limits only catch a tracker that got worse.
- The mistakes of the mobs are guesses. They compare one tracker with another, and do not say how well sheep are tracked.
- `replay-on-device.sh` makes its own recording. Do not run `drive record` at the same time.
- The videos need `ffmpeg`.
