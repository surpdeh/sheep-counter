#!/usr/bin/env python3
"""Labels for the private dataset: draw them automatically, correct them and compare.

Every command works on the frames of the store that dataset.py fills. See docs/dataset.md.
"""

import argparse
import io
import json
import math
import os
import pathlib
import sys
import typing

from PIL import Image, ImageDraw

from dataset import DatasetError, dataset_name, digest, get_json, open_store, put_json_new

SHEEP, UNCLEAR = "sheep", "unclear"
# Every label, with its overlay colour. The ones after "unclear" are things a detector may take for a sheep.
LABELS = {
    SHEEP: "yellow",
    UNCLEAR: "magenta",
    "dog": "red",
    "vehicle": "blue",
    "person": "cyan",
    "hay": "orange",
    "rock": "white",
    "stump": "brown",
    "ground": "lime",
}
COCO_LABELS = {
    "sheep": SHEEP,
    "dog": "dog",
    "person": "person",
    "car": "vehicle",
    "truck": "vehicle",
    "bus": "vehicle",
    "motorcycle": "vehicle",
}

FILE_FIELDS = {"frame", "sha256", "width", "height", "guide", "boxes"}
BOX_FIELDS = {"label", "box", "made_by", "score", "lamb"}

SETTINGS = {
    "tile": 1280,
    "overlap": 320,
    "input_size": 1280,
    "min_score": 0.25,
    "edge_margin": 6,
    "same_iou": 0.5,
    "same_inside": 0.8,
}

MATCH_IOU = 0.5
HEIGHT_BANDS = [32, 64, 128, 256]


class Detection(typing.NamedTuple):
    label: str
    box: tuple  # x1, y1, x2, y2 in pixels
    score: float


# --- Boxes ---


def area(box):
    return max(0, box[2] - box[0]) * max(0, box[3] - box[1])


def shared(a, b):
    return area((max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])))


def iou(a, b):
    both = shared(a, b)
    return both / (area(a) + area(b) - both)


def inside(a, b):
    """The share of the smaller box that lies in the other."""
    return shared(a, b) / min(area(a), area(b))


def match(left, right, likeness, least):
    """Pair items one to one, most alike first. Return pairs of indexes."""
    scored = ((likeness(a, b), i, j) for i, a in enumerate(left) for j, b in enumerate(right))
    pairs, used_left, used_right = [], set(), set()
    for _, i, j in sorted((s for s in scored if s[0] >= least), key=lambda s: (-s[0], s[1], s[2])):
        if i not in used_left and j not in used_right:
            pairs.append((i, j))
            used_left.add(i)
            used_right.add(j)
    return pairs


# --- Drawing labels automatically ---


def tiles(width, height, size, overlap):
    """Cover the picture with overlapping squares, evenly spread."""

    def starts(length):
        if length <= size:
            return [0]
        count = math.ceil((length - overlap) / (size - overlap))
        return [round(i * (length - size) / (count - 1)) for i in range(count)]

    return [(x, y, min(x + size, width), min(y + size, height)) for y in starts(height) for x in starts(width)]


def is_cut(box, tile, width, height, margin):
    """True if the box touches a side of the tile that is not a side of the picture."""
    return (
        (tile[0] > 0 and box[0] <= tile[0] + margin)
        or (tile[1] > 0 and box[1] <= tile[1] + margin)
        or (tile[2] < width and box[2] >= tile[2] - margin)
        or (tile[3] < height and box[3] >= tile[3] - margin)
    )


def merge(passes, same_iou, same_inside):
    """Join the detections of several passes over one picture.

    One pass finds each animal once, so two boxes of the same pass are two animals
    however much they overlap. Only boxes of different passes are joined, one to one.
    The surer box is kept, under the label of the earlier pass. The whole picture comes
    first, because a dog beside sheep is more often taken for a sheep in a tile.
    """

    def alike(a, b):
        return iou(a.box, b.box)

    def part_of(a, b):
        return inside(a.box, b.box) if a.label == b.label else 0

    merged = []
    for found in passes:
        unmatched, rest = list(range(len(merged))), list(found)
        for likeness, least in ((alike, same_iou), (part_of, same_inside)):
            pairs = match([merged[i] for i in unmatched], rest, likeness, least)
            for i, j in pairs:
                earlier = merged[unmatched[i]]
                merged[unmatched[i]] = max(earlier, rest[j], key=lambda d: d.score)._replace(label=earlier.label)
            unmatched = [m for i, m in enumerate(unmatched) if i not in {i for i, _ in pairs}]
            rest = [d for j, d in enumerate(rest) if j not in {j for _, j in pairs}]
        merged += rest
    return merged


def detect_all(image, detect, settings):
    """Run `detect` on the whole picture and on each tile, and merge what it finds."""
    width, height = image.size
    passes = [detect(image)]
    if settings["tile"]:
        for tile in tiles(width, height, settings["tile"], settings["overlap"]):
            left, top = tile[:2]
            found = []
            for label, (x1, y1, x2, y2), score in detect(image.crop(tile)):
                box = (x1 + left, y1 + top, x2 + left, y2 + top)
                if not is_cut(box, tile, width, height, settings["edge_margin"]):
                    found.append(Detection(label, box, score))
            passes.append(found)
    return merge(passes, settings["same_iou"], settings["same_inside"])


def yolo(weights, settings):
    """Return a function from a picture to its detections."""
    from ultralytics import YOLO

    model = YOLO(weights)
    classes = {number: COCO_LABELS[name] for number, name in model.names.items() if name in COCO_LABELS}

    def detect(image):
        options = {"imgsz": settings["input_size"], "conf": settings["min_score"], "classes": list(classes)}
        found = model.predict(image, max_det=1000, verbose=False, **options)[0].boxes
        rows = zip(found.cls.tolist(), found.xyxy.tolist(), found.conf.tolist())
        return [Detection(classes[int(number)], tuple(box), score) for number, box, score in rows]

    return detect


# --- Label files ---


def number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def check_box(box, width, height):
    if not isinstance(box, dict) or set(box) - BOX_FIELDS:
        raise DatasetError(f"a box holds only {', '.join(sorted(BOX_FIELDS))}")
    if box.get("label") not in LABELS:
        raise DatasetError(f"unknown label {box.get('label')!r}. Use one of {', '.join(LABELS)}")
    sides = box.get("box")
    if not (isinstance(sides, list) and len(sides) == 4 and all(map(number, sides))):
        raise DatasetError(f"box {sides} is not [x1, y1, x2, y2]")
    x1, y1, x2, y2 = sides
    if not (0 <= x1 < x2 <= width and 0 <= y1 < y2 <= height):
        raise DatasetError(f"box {sides} is empty or outside the {width}x{height} frame")
    maker = box.get("made_by")
    if not (isinstance(maker, dict) and maker.get("kind") in ("model", "person") and maker.get("name")):
        raise DatasetError(f"box {sides} does not say which model or person made it")
    score = box.get("score")
    if score is not None and not (maker["kind"] == "model" and number(score) and 0 <= score <= 1):
        raise DatasetError(f"box {sides}: a score is between 0 and 1, and only a model gives one")
    if "lamb" in box and not (box["lamb"] is True and box["label"] == SHEEP):
        raise DatasetError(f'box {sides}: "lamb" is either true, on a sheep, or left out')


def check_labels(value, frame):
    """Refuse a label file that does not fit `frame`, the store's record of its picture."""
    if not isinstance(value, dict) or FILE_FIELDS - set(value) or set(value) - FILE_FIELDS - {"auto"}:
        raise DatasetError(f"a label file holds {', '.join(sorted(FILE_FIELDS))}, and \"auto\" if a model drew it")
    if value["sha256"] != frame["sha256"]:
        raise DatasetError("the frame hash does not match the store, so these labels are for another picture")
    if any(value[field] != frame[field] for field in ("width", "height")):
        raise DatasetError(f"the frame is {frame['width']}x{frame['height']}")
    if not (value["guide"] is None or isinstance(value["guide"], str)):
        raise DatasetError('"guide" is the version of the labelling guide, or null')
    if not isinstance(value["boxes"], list):
        raise DatasetError('"boxes" is not a list')
    for box in value["boxes"]:
        check_box(box, frame["width"], frame["height"])


def frame_id(key):
    """frames/<sha>/<time>.jpg becomes <sha>/<time>."""
    return key.removeprefix("frames/").removesuffix(".jpg")


def label_key(key, revision):
    return f"labels/{frame_id(key)}/{revision}.json"


def read_revision(store, revision):
    """Return {frame key: label file} for every frame that has this revision."""
    keys = [k for k in store.keys("labels/") if k.endswith(f"/{revision}.json")]
    if not keys:
        raise DatasetError(f"there are no labels called {revision}")
    files = (get_json(store, key) for key in keys)
    return {file["frame"]: file for file in files}


def frame_records(store, version=None):
    """Return {frame key: record}, for one dataset version or for all frames."""
    indexes = [get_json(store, k) for k in store.keys("frames/") if k.endswith("/index.json")]
    records = {f["key"]: f for index in indexes for f in index["frames"]}
    if version is None:
        return records
    dataset = get_json(store, f"datasets/{version}.json")
    if dataset is None:
        raise DatasetError(f"there is no dataset {version}")
    chosen = {f["key"]: f["sha256"] for f in dataset["files"] if f["key"].startswith("frames/")}
    if any(key not in records or records[key]["sha256"] != sha for key, sha in chosen.items()):
        raise DatasetError(f"the frames in the store have changed since {version} was recorded")
    return {key: records[key] for key in chosen}


def read_frame(store, key, sha):
    stream = store.open(key)
    if stream is None:
        raise DatasetError(f"{key} is missing from the store")
    data = io.BytesIO()
    if digest(stream, copy_to=data)[0] != sha:
        raise DatasetError(f"{key} does not match its hash")
    return Image.open(data).convert("RGB")


# --- Comparing two revisions ---


def is_unclear(box, areas):
    return any(shared(box, a) > area(box) / 2 for a in areas)


def band(box):
    """The index of the height band this box falls in."""
    return sum(box[3] - box[1] >= limit for limit in HEIGHT_BANDS)


def compare(auto, corrected):
    """Count the sheep boxes of one frame. Return (counts, corrected per band, missed per band)."""

    def boxes(file, label):
        return [b["box"] for b in file["boxes"] if b["label"] == label]

    drawn, true, unclear = boxes(auto, SHEEP), boxes(corrected, SHEEP), boxes(corrected, UNCLEAR)
    pairs = match(drawn, true, iou, MATCH_IOU)
    extra = [b for i, b in enumerate(drawn) if i not in {i for i, _ in pairs}]
    missed = [b for j, b in enumerate(true) if j not in {j for _, j in pairs}]
    ignored = sum(is_unclear(b, unclear) for b in extra)
    counts = [len(drawn), len(true), len(pairs), len(missed), len(extra) - ignored, ignored]

    def per_band(found):
        return [sum(band(b) == i for b in found) for i in range(len(HEIGHT_BANDS) + 1)]

    return counts, per_band(true), per_band(missed)


def add(rows):
    return [sum(column) for column in zip(*rows)]


def table(headings, rows):
    lines = [headings, ["---"] * len(headings), *rows]
    return "\n".join(f"| {' | '.join(map(str, line))} |" for line in lines)


# --- Commands ---


def draw_automatically(store, revision, frames, detect, name, record, settings=SETTINGS):
    """Label each frame with `detect`. A frame that already has this revision is left alone."""
    drawn = 0
    record = record | {"settings": settings}
    for key, frame in frames.items():
        target = label_key(key, revision)
        existing = get_json(store, target)
        if existing:
            if existing.get("auto") != record:
                raise DatasetError(f"{revision} was made with other weights or settings. Pick a new name")
            continue
        image = read_frame(store, key, frame["sha256"])
        boxes = []
        for label, (x1, y1, x2, y2), score in detect_all(image, detect, settings):
            box = [max(0, x1), max(0, y1), min(image.width, x2), min(image.height, y2)]
            box = [round(side, 1) for side in box]
            made_by = {"kind": "model", "name": name}
            boxes.append({"label": label, "box": box, "made_by": made_by, "score": round(score, 3)})
        fields = {field: frame[field] for field in ("sha256", "width", "height")}
        value = {"frame": key, **fields, "guide": None, "auto": record, "boxes": boxes}
        check_labels(value, frame)
        put_json_new(store, target, value)
        drawn += 1
        print(f"{key[7:15]}: {sum(b['label'] == SHEEP for b in boxes)} sheep, {len(boxes)} boxes", flush=True)
    print(f"drew {drawn} frames, {len(frames) - drawn} already had {revision}")


def run_auto(store, args):
    frames = frame_records(store, args.version)
    if not frames:
        raise DatasetError("the store has no frames")
    try:
        weights_sha, _ = digest(args.weights.open("rb"))
    except OSError as error:
        raise DatasetError(f"cannot read the weights: {error}")
    settings = SETTINGS | ({"tile": None} if args.no_tiles else {})
    detect = yolo(args.weights, settings)
    draw_automatically(store, args.revision, frames, detect, args.weights.stem, {"weights_sha256": weights_sha}, settings)


def run_get(store, args):
    if args.directory.exists() and any(args.directory.iterdir()):
        raise DatasetError(f"{args.directory} is not empty")
    files = read_revision(store, args.revision)
    for key, value in files.items():
        path = args.directory / f"{frame_id(key)}.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value, indent=2) + "\n")
    print(f"wrote {len(files)} label files")


def run_put(store, args):
    """Check every file before storing any. Storing the same files again changes nothing."""
    paths = sorted(args.directory.rglob("*.json"))
    if not paths:
        raise DatasetError(f"{args.directory} has no label files")
    frames = frame_records(store)
    values = {}
    for path in paths:
        name = path.relative_to(args.directory).as_posix()
        key = f"frames/{name.removesuffix('.json')}.jpg"
        try:
            value = json.loads(path.read_text())
            if key not in frames or not isinstance(value, dict) or value.get("frame") != key:
                raise DatasetError("the path and the frame in the file must name the same frame of the store")
            check_labels(value, frames[key])
        except (DatasetError, ValueError) as error:
            raise DatasetError(f"{name}: {error}")
        if get_json(store, label_key(key, args.revision)) not in (None, value):
            raise DatasetError(f"{name}: {args.revision} already exists. Labels never change, so pick a new name")
        values[key] = value
    stored = sum(put_json_new(store, label_key(key, args.revision), value) for key, value in values.items())
    print(f"stored {stored} label files, {len(values) - stored} already there")


def run_compare(store, args):
    auto, corrected = read_revision(store, args.revision), read_revision(store, args.corrected)
    both = sorted(auto.keys() & corrected.keys())
    if not both:
        raise DatasetError("the two revisions have no frame in common")
    photos = {}
    for key in both:
        photos.setdefault(frame_id(key)[:8], []).append(compare(auto[key], corrected[key]))
    everything = [result for results in photos.values() for result in results]
    rows = [[name, *add(counts for counts, _, _ in results)] for name, results in photos.items()]
    rows.append(["Total", *add(counts for counts, _, _ in everything)])
    print(table(["Photo", "Automatic", "Corrected", "Matched", "Missed", "False", "In unclear area"], rows))

    limits = [0, *HEIGHT_BANDS]
    names = [f"{low} to {high - 1}" for low, high in zip(limits, HEIGHT_BANDS)] + [f"{limits[-1]} or more"]
    print()
    bands = zip(names, add(true for _, true, _ in everything), add(missed for _, _, missed in everything))
    print(table(["Height in pixels", "Corrected", "Missed"], bands))
    print(
        f"\nSheep boxes in {len(both)} frames. Boxes are matched one to one, highest overlap first, at IoU {MATCH_IOU} or more."
        " An unmatched automatic box with more than half its area in an unclear area is not counted as false."
    )
    alone = len(auto.keys() ^ corrected.keys())
    if alone:
        print(f"{alone} frames have only one of the two revisions and are left out.")


def run_draw(store, args):
    target = args.directory.resolve()
    if any((folder / ".git").exists() for folder in (target, *target.parents)):
        raise DatasetError(f"{args.directory} is in a git working tree. Pictures of sheep stay out of git")
    target.mkdir(parents=True, exist_ok=True)
    files = read_revision(store, args.revision)
    for key, value in files.items():
        image = read_frame(store, key, value["sha256"])
        pen = ImageDraw.Draw(image)
        for box in value["boxes"]:
            pen.rectangle(box["box"], outline=LABELS[box["label"]], width=max(2, image.width // 1000))
        image.save(target / f"{frame_id(key).replace('/', '-')}.jpg", quality=90)
    print(f"drew {len(files)} pictures")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    default = os.environ.get("SHEEP_STORE")
    parser.add_argument("--store", default=default, required=not default, help="r2://BUCKET or a directory (default: $SHEEP_STORE)")
    commands = parser.add_subparsers(required=True)

    def command(name, run, help):
        sub = commands.add_parser(name, help=help)
        sub.set_defaults(run=run)
        sub.add_argument("revision", type=dataset_name)
        return sub

    sub = command("auto", run_auto, "draw labels with a detector")
    sub.add_argument("--weights", type=pathlib.Path, required=True, help="a YOLO weights file")
    sub.add_argument("--version", type=dataset_name, help="only the frames of this dataset version (default: all)")
    sub.add_argument("--no-tiles", action="store_true", help="look only at the whole picture, to compare")

    sub = command("get", run_get, "download label files to correct them")
    sub.add_argument("directory", type=pathlib.Path)

    sub = command("put", run_put, "store corrected label files as a new revision")
    sub.add_argument("directory", type=pathlib.Path)

    sub = command("compare", run_compare, "count what the corrector changed, as Markdown")
    sub.add_argument("corrected", type=dataset_name)

    sub = command("draw", run_draw, "draw the boxes on the pictures, outside git")
    sub.add_argument("directory", type=pathlib.Path)

    args = parser.parse_args()
    try:
        return args.run(open_store(args.store), args)
    except DatasetError as error:
        sys.exit(f"error: {error}")


if __name__ == "__main__":
    sys.exit(main())
