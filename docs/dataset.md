# Private dataset

Photos and videos of real sheep live in a private Cloudflare R2 bucket, never in git.
`scripts/dataset.py` puts them there and records where each one came from.

## Set up

1. Install `ffmpeg`, then the Python packages. Use Python 3.12 or later.

   ```
   python3 -m venv .venv-dataset
   .venv-dataset/bin/pip install -r scripts/dataset-requirements.txt
   ```

2. Set these environment variables. Never commit the values.

   | Variable | Value |
   | --- | --- |
   | `SHEEP_STORE` | `r2://sheep-counter-data` |
   | `R2_ENDPOINT` | `https://<account id>.r2.cloudflarestorage.com` |
   | `R2_ACCESS_KEY_ID` | From an R2 API token with **Object Read & Write** on this bucket only |
   | `R2_SECRET_ACCESS_KEY` | From the same token |

To try the tool without R2, set `SHEEP_STORE` to a directory outside the repo.

## Import photos and videos

```
scripts/dataset.py import *.CR2 *.JPG --source "Roger" --licence "private" --place-type paddock --camera-angle hand
```

The command takes JPEG, Canon CR2 and MP4 files. You can run it again at any time. It stores each
file once and finishes any import that was interrupted. Leave out a detail that you don't know.
To add it later:

```
scripts/dataset.py describe <start of the hash> --true-count 104
```

Do not import drone footage. The app is used from hand or gate height.

## Record and rebuild a dataset version

```
scripts/dataset.py snapshot v1
scripts/dataset.py rebuild v1 <empty directory>
```

`snapshot` records the hash of every frame and label in the store. `rebuild` downloads those
files and stops if any hash differs. A version cannot be changed after it is recorded.

To check that the originals are intact, run `scripts/dataset.py report --verify`.

## Labels

`scripts/labels.py` draws the first labels with a detector. A person or a model then corrects them.
The rules for what to label are in [labelling.md](labelling.md). Only `auto` needs a detector:

```
.venv-dataset/bin/pip install -r scripts/labels-requirements.txt
```

```
scripts/labels.py auto auto-1 --weights yolo26x.pt --version photos-1
scripts/labels.py draw auto-1 <directory outside git>
scripts/labels.py get auto-1 <empty directory>
scripts/labels.py put fixed-1 <directory>
scripts/labels.py compare auto-1 fixed-1
```

- `auto` looks at the whole picture, then at overlapping 1280-pixel tiles at full size, so that distant sheep are found. Run it again to finish an interrupted run.
- When two passes find the same animal, `auto` keeps the box with the higher score and the label from the whole picture. In the first photos, tiles took a dog beside sheep for a sheep. Boxes from one pass are never joined, so a sheep behind another keeps its box.
- `get` downloads the label files. `put` checks the corrected files and stores them as a new revision.
- `compare` prints a Markdown table that names photos only by the start of their hash, so it can go in a PR.
- `draw` saves the pictures with their boxes. These are private, so it refuses a directory in a git working tree.

There is one label file for each frame and revision. A revision never changes. The file holds:

| Field | Holds |
| --- | --- |
| `frame`, `sha256`, `width`, `height` | The picture that the labels belong to |
| `guide` | The version of the labelling guide that was followed, or `null` |
| `auto` | The hash of the weights and the settings of `auto`, if the labels started there |
| `boxes` | The boxes, described below |

Each box holds:

| Field | Holds |
| --- | --- |
| `label` | `sheep`, `unclear`, `dog`, `vehicle`, `person`, `hay`, `rock`, `stump` or `ground` |
| `box` | `[x1, y1, x2, y2]` in pixels of the full-size frame |
| `made_by` | `{"kind": "model" or "person", "name": "..."}`. Change it on each box that you add or change |
| `score` | How sure the detector was. Leave it out on a corrected box |
| `lamb` | `true` on a lamb, which is labelled `sheep`. Otherwise leave it out |

## Review labels before training

Nobody trains on labels that Roger has not checked. `scripts/review.py training` is the only command that
gives out training files, and it refuses until a review has passed and its dataset is approved.

1. Record a dataset version that holds the labels, then pick a sample of it:

   ```
   scripts/dataset.py snapshot labels-1
   scripts/review.py sample review-1 --version labels-1 --revision fixed-1
   ```

   If the dataset holds videos, add `--timezone`, such as `--timezone Australia/Sydney`. Videos record the time in UTC, so
   one local day can otherwise look like two.

2. Write the page and its pictures to a directory outside git:

   ```
   scripts/review.py page review-1 <empty directory>
   ```

3. Publish that directory as a private claude.ai page with the `db` capability. Only its owner can open it.
   Do not share it, because it holds private photos. To check the page without publishing it, serve the directory with
   `python3 -m http.server`. Answers then stay in that browser.
4. Roger answers each sample, then approves the days for training and testing on the **Dataset** view.
5. Save the `decisions` and `approvals` of the page as `{"decisions": [...], "approval": {...}}`, and store them:

   ```
   scripts/review.py record review-1 answers.json --reviewer Roger
   scripts/review.py status review-1
   ```

6. If the batch passed and was approved, write the training files:

   ```
   scripts/review.py training review-1 <empty directory outside git>
   ```

   If it failed, write the corrected labels, look over the rest by hand, and start again with a new revision:

   ```
   scripts/review.py correct review-1 <empty directory>
   scripts/labels.py put fixed-2 <directory>
   ```

### How a batch is sampled and judged

- A batch has up to 100 boxes marked `sheep` and 100 negatives. Up to 50 negatives are boxes of other things. The rest are areas without a box, half of them beside a sheep, because that is where a missed sheep is likely.
- Samples are spread evenly over recording days and sheep heights. Small sheep are therefore sampled more often than they occur, so the share that is wrong is not the error rate of the whole dataset.
- `unclear` boxes are not sampled.
- At most 5% of each group may be wrong. A box that Roger had to fix counts as wrong.
- Labels that failed cannot be sampled again until they are corrected.
- `training` leaves out training pictures from any day on which a [benchmark clip](benchmark.md) was filmed.
- The split names whole recording days, so pictures of one day are never on both sides. The proposed split moves the smallest days to test until it has a fifth of the frames.

## What is in the bucket

| Folder | Holds |
| --- | --- |
| `originals/` | `<sha256>.<ext>`, byte for byte as received, and `<sha256>.json`, its record |
| `frames/` | `<sha256 of the original>/<time in ms>.jpg` and `index.json` |
| `labels/` | `<sha256 of the original>/<time in ms>/<revision>.json`. See [Labels](#labels) |
| `reviews/` | `<review>/batch.json`, the samples, `results.json`, the decisions with their times and dataset version, and `approval.json`, the approved split |
| `datasets/` | `<name>.json`, one for each version |
| `models/` | Model weights |
| `benchmark/` | Clips with true counts, and their records. They are never used for training. See [benchmark.md](benchmark.md) |

- Originals keep whatever location the camera wrote. Frames are re-encoded from pixels alone, so they carry no location or other metadata.
- For a video, the tool looks at a frame every 0.5 seconds (`--every`). It keeps a frame if at least 5% of the picture (`--min-change`) differs from every frame already kept.
