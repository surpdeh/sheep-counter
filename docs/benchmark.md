# Count benchmark

The benchmark counts video clips as the app does and compares each count with a person's. One number, the average error,
says whether a change makes counting better or worse.

## Set up

Follow [the dataset setup](dataset.md#set-up), but install `scripts/benchmark-requirements.txt`. The tool also needs what
the Android build needs, because it runs the app's own code.

## Run it

```
scripts/benchmark.py report
scripts/benchmark.py report --model new.tflite --json new.json
```

Run it for the current model and the new one before a model ships. GitHub Actions also runs it at night after a change to
`main`, and shows the report on the run's page. It does not notice
a new clip or hand count, so start that run by hand after you add one.

To count the real clips there, add these repository secrets, from an R2 token with **Object Read** only on the
bucket: `BENCHMARK_STORE`, `BENCHMARK_R2_ENDPOINT`, `BENCHMARK_R2_ACCESS_KEY_ID` and `BENCHMARK_R2_SECRET_ACCESS_KEY`.

## Add a clip

Film on a phone, from hand or gate height. Do not use drone footage.

```
scripts/benchmark.py add gate.mp4 --place-type gate --forward right --camera-angle hand \
    --recorded-on 2027-01-31 --source Roger --licence private
scripts/benchmark.py count <start of the hash> --by Roger --tally 104
scripts/benchmark.py count <start of the hash> --by Sam --marks marks.json
```

- `--place-type` is `gate`, `race` or `paddock`. The report has an average for each.
- `--forward` is the way that adds to the count: `right`, `left`, `up`, `down`, or degrees clockwise from right.
- The count is the animals that passed the middle of the picture that way, minus those that passed back.
- The first person's count is the truth. To correct a count, record it again under the same name. To correct the details of a
  clip, `add` it again.
- A second person should count at least 5 clips. If the counts differ, find out why and record it with `--note`.

To score a clip without storing it, use `try` with a clip, `--place-type`, `--forward`, and `--tally` or `--marks`.

### Marks explain the errors

Marks from anyone whose count equals the truth are used. With only a total, the report shows how far off a count is but not why. A marks file says when and where each animal
passed. Its places are pixels of the upright picture, and `direction` is `forward` unless you say `backward`:

```json
{"total": 1, "marks": [{"seconds": 0.8, "x": 565, "y": 739, "direction": "forward"}]}
```

### Kept out of training

- The clips are in their own folder of the store. They get no frames or labels, and dataset versions leave them out.
- `dataset.py import` refuses a benchmark clip, and `benchmark.py add` refuses a file that is in the dataset.
- `review.py training` leaves out training pictures from the day of a benchmark clip, because they may show the same mob.
  `benchmark.py add` refuses a clip from a day that is already approved for training.
- A copy that was saved again as a new file has another hash, so only the date can catch it.

## Read the report

| Column | Meaning |
| --- | --- |
| Error | The app's count minus the true count |
| Average error | The size of the error as a share of the true count, averaged over the clips |
| Within 1% | Clips whose error is at most 1% of the true count. Below 100 animals that means no error |
| Missed | Animals that passed and were not counted |
| Double counts | Counted again where an animal had just passed the same way |
| False counts | Counted where no animal passed that way |
| Wrong direction | Counted as going the other way. Each puts the count out by two |
| Identity switches | How often the tracker gave an animal a new number. Known only for made-up mobs, where each animal is named |
| Lost before the line | Animals that the tracker lost before the line and so did not count |

- The four kinds of mistake come from pairing counts with marks that are within 1.5 seconds and 1.5 body lengths. In a tight
  mob, a double count beside a missed animal can look like two right counts. The error of the clip is exact.
- If the app takes the other way for forward, its count has the opposite sign. The report turns it round and does not call
  that an error.
- The report names a clip by the start of its hash and holds numbers only, so it can go in a PR.

## How close it is to the phone

- The tracker, the counting engine and the code that reads the model's output are the app's own. The model file is the
  phone's.
- The picture is scaled to 1280 pixels on its longer side, as the app's camera delivers it, and then to the model's input.
- It uses 13.1 frames a second, which is what a hot Galaxy S22 Ultra [keeps up](detection.md#second-run). A model with
  another speed on the phone needs its own `--fps`.
- The computer calculates in 32-bit floats and the phone's GPU in 16-bit floats, so faint boxes can differ.

Made-up mobs come with ready-made boxes. They check the tracker and the counting engine, not the model. Their mistakes are
guesses, so they do not predict a count of sheep.
