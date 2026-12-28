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

## What is in the bucket

| Folder | Holds |
| --- | --- |
| `originals/` | `<sha256>.<ext>`, byte for byte as received, and `<sha256>.json`, its record |
| `frames/` | `<sha256 of the original>/<time in ms>.jpg` and `index.json` |
| `labels/` | `<sha256 of the original>/<time in ms>/<revision>.json`. See [Labels](#labels) |
| `reviews/` | Review results |
| `datasets/` | `<name>.json`, one for each version |
| `models/` | Model weights |

- Originals keep whatever location the camera wrote. Frames are re-encoded from pixels alone, so they carry no location or other metadata.
- For a video, the tool looks at a frame every 0.5 seconds (`--every`). It keeps a frame if at least 5% of the picture (`--min-change`) differs from every frame already kept.
