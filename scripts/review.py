#!/usr/bin/env python3
"""Reviews of labels: sample a batch, record the decisions, and hand out training files once it is approved.

The state of a batch is worked out from the files under reviews/ and never stored:
open, then failed or passed, then approved.
"""

import argparse
import collections
import datetime
import hashlib
import json
import math
import os
import pathlib
import random
import shutil
import sys
import typing
import zoneinfo

from benchmark import benchmark_days
from dataset import DatasetError, dataset_name, get_json, open_store, put_json_new, to_json
from labels import (
    BAND_NAMES,
    MATCH_IOU,
    SHEEP,
    UNCLEAR,
    band,
    check_box,
    frame_id,
    iou,
    label_key,
    outside_git,
    read_checked,
    read_frame,
    shared,
)

PAGE = pathlib.Path(__file__).with_name("review_page.html")

POSITIVE, NEGATIVE = "positive", "negative"
RIGHT, WRONG, FIXED = "right", "wrong", "fixed"
TRAIN, TEST = "train", "test"
NEAR, OPEN = "near sheep", "open ground"

GROUP_SIZE = 100
MOST_OBJECTS = 50
WRONG_PERCENT = 5
TEST_PERCENT = 20

AREA_SCALE = 1.5
AREA_OVERLAP = 0.3
AREA_TRIES = 300
CROP_MARGIN = 2
CROP_LEAST = 360
CROP_LONGEST = 1400


class Frame(typing.NamedTuple):
    key: str
    day: str
    original: dict
    labels: dict

    def boxes(self, *names):
        return [b["box"] for b in self.labels["boxes"] if b["label"] in names]


class Review(typing.NamedTuple):
    batch: dict
    results: dict | None
    approval: dict | None

    def counts(self):
        verdicts = {d["id"]: d["verdict"] for d in self.results["decisions"]} if self.results else {}
        found = {}
        for group, allowed in self.batch["allowed_wrong"].items():
            ids = [s["id"] for s in self.batch["samples"] if s["group"] == group]
            found[group] = (sum(verdicts.get(i) in (WRONG, FIXED) for i in ids), len(ids), allowed)
        return found

    def state(self):
        if self.results is None:
            return "open"
        if any(wrong > allowed for wrong, _, allowed in self.counts().values()):
            return "failed"
        return "approved" if self.approval else "passed"


def allowed_wrong(total):
    return WRONG_PERCENT * total // 100


def read_dataset(store, name):
    version = get_json(store, f"datasets/{name}.json")
    if version is None:
        raise DatasetError(f"there is no dataset {name}")
    return version, hashlib.sha256(to_json(version)).hexdigest()


def reviewed_dataset(store, batch):
    version, sha = read_dataset(store, batch["dataset"])
    if sha != batch["dataset_sha256"]:
        raise DatasetError(f"dataset {batch['dataset']} has changed since {batch['name']} was sampled")
    return version


def file_hashes(version):
    return {f["key"]: f["sha256"] for f in version["files"]}


def label_hashes_by_frame(version, revision):
    end = f"/{revision}.json"
    labels = ((key, sha) for key, sha in file_hashes(version).items() if key.startswith("labels/") and key.endswith(end))
    return {f"frames/{key.removeprefix('labels/').removesuffix(end)}.jpg": sha for key, sha in labels}


def recording_day(original, timezone):
    name, taken = original["sha256"][:8], original["captured_at"]
    if not taken:
        raise DatasetError(
            f"{name} has no recording date. Add it with `dataset.py describe {name} --captured-at DATE`, then take a new snapshot"
        )
    try:
        time = datetime.datetime.fromisoformat(taken)
    except ValueError:
        raise DatasetError(f"{name}: the recording date {taken!r} is not an ISO date")
    if time.tzinfo:
        if timezone is None:
            raise DatasetError(f"{name} was recorded at {taken}. Give the local time zone, such as --timezone Australia/Sydney")
        time = time.astimezone(timezone)
    return time.date().isoformat()


def read_frames(store, version, revision, timezone):
    originals = {o["sha256"]: o for o in version["originals"]}
    frames = []
    for key, sha in label_hashes_by_frame(version, revision).items():
        original = originals[key.split("/")[1]]
        labels = json.loads(read_checked(store, label_key(key, revision), sha))
        frames.append(Frame(key, recording_day(original, timezone), original, labels))
    return frames


def read_review(store, name):
    batch, results, approval = (get_json(store, f"reviews/{name}/{part}.json") for part in ("batch", "results", "approval"))
    if batch is None:
        raise DatasetError(f"there is no review {name}")
    return Review(batch, results, approval)


def refuse_failed_labels(store, version, revision):
    hashes = label_hashes_by_frame(version, revision)
    for key in store.keys("reviews/"):
        if not key.endswith("/batch.json"):
            continue
        review = read_review(store, key.split("/")[1])
        if review.state() != "failed":
            continue
        earlier = label_hashes_by_frame(reviewed_dataset(store, review.batch), review.batch["revision"])
        if earlier.items() <= hashes.items():
            raise DatasetError(f"these labels failed review {review.batch['name']}. Correct them and sample the new revision")


def take_in_turn(rng, groups, most):
    queues = [rng.sample(items, len(items)) for items in groups.values()]
    rng.shuffle(queues)
    chosen = []
    while queues and len(chosen) < most:
        chosen += [queue.pop() for queue in queues[: most - len(chosen)]]
        queues = [queue for queue in queues if queue]
    return chosen


def crop_side(start, end, margin, length):
    middle, half = (start + end) / 2, CROP_LEAST / 2
    low = math.floor(min(start - margin, middle - half))
    high = math.ceil(max(end + margin, middle + half))
    return max(0, min(low, length - CROP_LEAST)), min(length, max(high, CROP_LEAST))


def longer_side(box):
    return max(box[2] - box[0], box[3] - box[1])


def make_sample(group, kind, frame, entry, difficulty):
    box, width, height = entry["box"], frame.labels["width"], frame.labels["height"]
    margin = CROP_MARGIN * longer_side(box)
    left, right = crop_side(box[0], box[2], margin, width)
    top, bottom = crop_side(box[1], box[3], margin, height)
    crop = [left, top, right, bottom]
    touching = [b for b in frame.labels["boxes"] if b is not entry and b["label"] != "ground" and shared(b["box"], crop)]
    return {
        "group": group,
        "kind": kind,
        "label": entry["label"],
        "frame": frame.key,
        "width": width,
        "height": height,
        "box": box,
        "crop": crop,
        "others": [{"label": b["label"], "box": b["box"]} for b in touching],
        "day": frame.day,
        "difficulty": difficulty,
    }


def sample_boxes(rng, frames, group, kind, difficulty, most):
    groups = collections.defaultdict(list)
    for frame in frames:
        for entry in frame.labels["boxes"]:
            if level := difficulty(entry):
                groups[frame.day, level].append((frame, entry))
    return [make_sample(group, kind, frame, entry, difficulty(entry)) for frame, entry in take_in_turn(rng, groups, most)]


def sheep_height(entry):
    return f"{BAND_NAMES[band(entry['box'])]} pixels tall" if entry["label"] == SHEEP else None


def object_label(entry):
    return entry["label"] if entry["label"] not in (SHEEP, UNCLEAR) else None


def try_area(rng, frame, near):
    width, height, sheep = frame.labels["width"], frame.labels["height"], frame.boxes(SHEEP)
    if near and not sheep:
        return None
    beside = rng.choice(sheep) if sheep else None
    wanted = AREA_SCALE * longer_side(beside) if sheep else width / 10
    side = max(1, min(round(wanted), width, height))
    ranges = [(0, width - side), (0, height - side)]
    if near:
        ranges = [
            (max(low, math.floor(beside[axis] - side)), min(high, math.ceil(beside[axis + 2])))
            for axis, (low, high) in enumerate(ranges)
        ]
    x, y = (rng.randint(low, high) for low, high in ranges)
    return [x, y, x + side, y + side]


def holds(box, x, y):
    return box[0] <= x <= box[2] and box[1] <= y <= box[3]


def place_area(rng, frames, kind, taken):
    for _ in range(AREA_TRIES):
        frame = rng.choice(frames)
        area = try_area(rng, frame, kind == NEAR)
        if area is None:
            continue
        x, y = (area[0] + area[2]) / 2, (area[1] + area[3]) / 2
        if any(holds(b, x, y) for b in frame.boxes(SHEEP, UNCLEAR)):
            continue
        if any(iou(area, other) > AREA_OVERLAP for other in taken[frame.key]):
            continue
        if any(shared(area, b) for b in frame.boxes(SHEEP)) == (kind == NEAR):
            taken[frame.key].append(area)
            return make_sample(NEGATIVE, "area", frame, {"label": None, "box": area}, kind)
    return None


def sample_areas(rng, frames, most):
    by_day = collections.defaultdict(list)
    for frame in frames:
        by_day[frame.day].append(frame)
    days = collections.deque(rng.sample(sorted(by_day), len(by_day)))
    taken, chosen = collections.defaultdict(list), []
    while days and len(chosen) < most:
        day = days.popleft()
        kinds = (NEAR, OPEN) if len(chosen) % 2 == 0 else (OPEN, NEAR)
        placed = (place_area(rng, by_day[day], kind, taken) for kind in kinds)
        area = next((a for a in placed if a), None)
        if area:
            chosen.append(area)
            days.append(day)
    return chosen


def draw_samples(rng, frames):
    positives = sample_boxes(rng, frames, POSITIVE, SHEEP, sheep_height, GROUP_SIZE)
    objects = sample_boxes(rng, frames, NEGATIVE, "object", object_label, MOST_OBJECTS)
    negatives = objects + sample_areas(rng, frames, GROUP_SIZE - len(objects))
    samples = []
    for letter, group in (("p", positives), ("n", negatives)):
        rng.shuffle(group)
        samples += [{"id": f"{letter}{i:03d}"} | sample for i, sample in enumerate(group, 1)]
    return samples


def describe_rows(frames):
    groups = collections.defaultdict(list)
    for frame in frames:
        groups[frame.day, frame.original["place_type"], frame.original["camera_angle"]].append(frame)
    rows = []
    for (day, place, angle), found in sorted(groups.items(), key=lambda item: tuple(map(str, item[0]))):
        entries = [entry for frame in found for entry in frame.labels["boxes"]]
        rows.append({
            "day": day,
            "place": place,
            "angle": angle,
            "originals": len({frame.original["sha256"] for frame in found}),
            "frames": len(found),
            "sheep": sum(entry["label"] == SHEEP for entry in entries),
            "other": sum(object_label(entry) is not None for entry in entries),
        })
    return rows


def propose_split(frames):
    sizes = collections.Counter(frame.day for frame in frames)
    split, moved = dict.fromkeys(sorted(sizes), TRAIN), 0
    for day in sorted(sizes, key=lambda d: (sizes[d], d))[:-1]:
        if 100 * moved >= TEST_PERCENT * len(frames):
            break
        split[day] = TEST
        moved += sizes[day]
    return split


def check_time(value, what):
    try:
        if datetime.datetime.fromisoformat(value).tzinfo:
            return
    except (TypeError, ValueError):
        pass
    raise DatasetError(f"{what}: decided_at {value!r} is not an ISO time with a zone")


def check_belongs(value, field, expected, what):
    if value.get(field, expected) != expected:
        raise DatasetError(f"{what} is for {field} {value[field]!r}, not {expected}")


def check_decision(decision, sample, batch, reviewer):
    name, verdict = sample["id"], decision.get("verdict")
    check_belongs(decision, "batch", batch["name"], name)
    if verdict not in (RIGHT, WRONG, FIXED):
        raise DatasetError(f"{name}: the verdict {verdict!r} is not right, wrong or fixed")
    if ("box" in decision) != (verdict == FIXED):
        raise DatasetError(f"{name}: a fixed sample has a box, and no other sample does")
    check_time(decision.get("decided_at"), name)
    checked = {"id": name, "verdict": verdict, "decided_at": decision["decided_at"]}
    if verdict == FIXED:
        try:
            check_box(sheep_box(decision["box"], reviewer), sample["width"], sample["height"])
        except DatasetError as error:
            raise DatasetError(f"{name}: {error}")
        checked["box"] = decision["box"]
    return checked


def check_decisions(decisions, batch, reviewer):
    if not isinstance(decisions, list) or not all(isinstance(d, dict) and isinstance(d.get("id"), str) for d in decisions):
        raise DatasetError('"decisions" is not a list of decisions with an id')
    given = collections.Counter(d["id"] for d in decisions)
    expected = {s["id"] for s in batch["samples"]}
    problems = {
        "missing": expected - set(given),
        "unknown": set(given) - expected,
        "duplicate": {name for name, times in given.items() if times > 1},
    }
    if any(problems.values()):
        listed = (f"{what} ids: {', '.join(sorted(names))}" for what, names in problems.items() if names)
        raise DatasetError(f"nothing recorded. {'. '.join(listed)}")
    by_id = {d["id"]: d for d in decisions}
    return [check_decision(by_id[s["id"]], s, batch, reviewer) for s in batch["samples"]]


def check_approval(approval, review):
    batch = review.batch
    if not isinstance(approval, dict) or not isinstance(approval.get("split"), dict):
        raise DatasetError('"approval" has no split')
    check_belongs(approval, "batch", batch["name"], "the approval")
    check_belongs(approval, "dataset", batch["dataset"], "the approval")
    check_time(approval.get("decided_at"), "the approval")
    if review.state() == "failed":
        raise DatasetError("the batch failed, so its dataset cannot be approved")
    split = approval["split"]
    if set(split) != set(batch["split"]):
        raise DatasetError(f"the split must name exactly these days: {', '.join(sorted(batch['split']))}")
    if any(side not in (TRAIN, TEST) for side in split.values()):
        raise DatasetError("each day of the split is train or test")
    if len(set(split.values())) != 2:
        raise DatasetError("the split needs at least one day in train and one in test")
    return {"decided_at": approval["decided_at"], "split": split}


def same_decisions(left, right):
    def essence(decisions):
        return [(d["id"], d["verdict"], d.get("box")) for d in decisions]

    return essence(left) == essence(right)


def sheep_box(box, reviewer):
    return {"label": SHEEP, "box": box, "made_by": {"kind": "person", "name": reviewer}}


def correct_boxes(boxes, decided, reviewer):
    changed, added, claimed = {}, [], set()
    for sample, decision in decided:
        fixed = sheep_box(decision["box"], reviewer) if decision["verdict"] == FIXED else None
        matches = (i for i, b in enumerate(boxes) if i not in claimed and (b["label"], b["box"]) == (sample["label"], sample["box"]))
        index = next(matches, None)
        claimed.add(index)
        if decision["verdict"] == RIGHT:
            continue
        if sample["group"] == POSITIVE:
            changed[index] = fixed and fixed | ({"lamb": True} if "lamb" in boxes[index] else {})
        elif fixed:
            if sample["kind"] == "object" and iou(fixed["box"], sample["box"]) >= MATCH_IOU:
                changed[index] = None
            added.append(fixed)
    redrawn, missed = [b for b in changed.values() if b], []
    for box in added:
        if all(iou(box["box"], other["box"]) < MATCH_IOU for other in redrawn + missed):
            missed.append(box)
    kept = [changed.get(i, b) for i, b in enumerate(boxes)]
    return [b for b in kept if b] + missed


def now():
    return datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds")


def check_empty(directory):
    if directory.exists() and any(directory.iterdir()):
        raise DatasetError(f"{directory} is not empty")


def print_status(review):
    print(f"{review.batch['name']}: {review.state()}")
    for group, (wrong, total, allowed) in review.counts().items():
        print(f"{group}: {wrong} of {total} wrong, {allowed} allowed")
    if review.state() == "failed":
        print("Next: write corrected labels with `correct`, store them with `labels.py put`, take a snapshot and sample it.")


def run_sample(store, args):
    version, sha = read_dataset(store, args.version)
    frames = read_frames(store, version, args.revision, args.timezone)
    if not frames:
        raise DatasetError(f"{args.version} has no labels called {args.revision}")
    refuse_failed_labels(store, version, args.revision)
    samples = draw_samples(random.Random(args.name), frames)
    totals = collections.Counter(s["group"] for s in samples)
    batch = {
        "name": args.name,
        "dataset": args.version,
        "dataset_sha256": sha,
        "revision": args.revision,
        "created_at": now(),
        "timezone": args.timezone and args.timezone.key,
        "allowed_wrong": {group: allowed_wrong(totals[group]) for group in (POSITIVE, NEGATIVE)},
        "samples": samples,
        "rows": describe_rows(frames),
        "split": propose_split(frames),
    }
    if not put_json_new(store, f"reviews/{args.name}/batch.json", batch):
        raise DatasetError(f"review {args.name} already exists. Pick a new name")
    print(f"sampled {totals[POSITIVE]} sheep boxes and {totals[NEGATIVE]} other areas from {len(frames)} frames")
    left_out = sum(key.startswith("frames/") for key in file_hashes(version)) - len(frames)
    print(f"{left_out} frames of {args.version} have no {args.revision} labels and are left out")


def run_page(store, args):
    batch = read_review(store, args.name).batch
    target = outside_git(args.directory)
    check_empty(target)
    hashes = file_hashes(reviewed_dataset(store, batch))
    (target / "crops").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(PAGE, target / "index.html")
    (target / "batch.json").write_bytes(to_json(batch))
    by_frame = collections.defaultdict(list)
    for sample in batch["samples"]:
        by_frame[sample["frame"]].append(sample)
    for key, samples in by_frame.items():
        image = read_frame(store, key, hashes[key])
        for sample in samples:
            crop = image.crop(sample["crop"])
            crop.thumbnail((CROP_LONGEST, CROP_LONGEST))
            crop.save(target / "crops" / f"{sample['id']}.jpg", quality=90)
    print(f"wrote the page and {len(batch['samples'])} crops")


def run_record(store, args):
    review = read_review(store, args.name)
    batch = review.batch
    try:
        given = json.loads(args.file.read_text())
    except (OSError, ValueError) as error:
        raise DatasetError(f"cannot read {args.file}: {error}")
    if not isinstance(given, dict):
        raise DatasetError(f'{args.file} does not hold "decisions"')
    decisions = check_decisions(given.get("decisions"), batch, args.reviewer)
    if review.results and not same_decisions(review.results["decisions"], decisions):
        raise DatasetError(f"{args.name} already has other decisions. A recorded review never changes")
    record = {field: batch[field] for field in ("dataset", "dataset_sha256", "revision")}
    record |= {"reviewer": args.reviewer, "recorded_at": now()}
    parts = {}
    if not review.results:
        parts["results"] = record | {"decisions": decisions}
        review = review._replace(results=parts["results"])
    if given.get("approval") is not None:
        approval = check_approval(given["approval"], review)
        if review.approval and review.approval["split"] != approval["split"]:
            raise DatasetError(f"{args.name} is already approved with another split")
        if not review.approval:
            parts["approval"] = record | approval
            review = review._replace(approval=parts["approval"])
    for part, value in parts.items():
        if not put_json_new(store, f"reviews/{args.name}/{part}.json", value):
            raise DatasetError(f"somebody else recorded {args.name} just now. Run `status {args.name}`")
    print_status(review)


def run_status(store, args):
    print_status(read_review(store, args.name))


def run_correct(store, args):
    batch, results, _ = read_review(store, args.name)
    if results is None:
        raise DatasetError(f"{args.name} is open: its decisions are not recorded yet")
    check_empty(args.directory)
    decisions = {d["id"]: d for d in results["decisions"]}
    by_frame = collections.defaultdict(list)
    for sample in batch["samples"]:
        by_frame[sample["frame"]].append((sample, decisions[sample["id"]]))
    hashes = label_hashes_by_frame(reviewed_dataset(store, batch), batch["revision"])
    for key, sha in hashes.items():
        value = json.loads(read_checked(store, label_key(key, batch["revision"]), sha))
        value["boxes"] = correct_boxes(value["boxes"], by_frame[key], results["reviewer"])
        path = args.directory / f"{frame_id(key)}.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value, indent=2) + "\n")
    print(f"wrote {len(hashes)} label files")
    for sample in batch["samples"]:
        if sample["group"] == NEGATIVE and decisions[sample["id"]]["verdict"] == WRONG:
            sha, time_ms = frame_id(sample["frame"]).split("/")
            print(f"fix by hand: {sha[:8]}/{time_ms} {sample['id']} {sample['label'] or 'area'} {sample['box']}")


def run_training(store, args):
    review = read_review(store, args.name)
    state = review.state()
    if state != "approved":
        reason = {
            "open": "its decisions are not recorded yet",
            "failed": "too many of its labels are wrong",
            "passed": "Roger has not approved its dataset and split yet",
        }[state]
        raise DatasetError(f"{args.name} is {state}: {reason}. Only an approved review gives training files")
    target = outside_git(args.directory)
    check_empty(target)
    batch, split = review.batch, review.approval["split"]
    timezone = batch["timezone"] and zoneinfo.ZoneInfo(batch["timezone"])
    version = reviewed_dataset(store, batch)
    refuse_failed_labels(store, version, batch["revision"])
    hashes = file_hashes(version)
    held_out = benchmark_days(store)
    totals = collections.Counter()
    for side in (TRAIN, TEST):
        for folder in ("images", "labels"):
            (target / side / folder).mkdir(parents=True)
    for frame in read_frames(store, version, batch["revision"], timezone):
        side, name = split[frame.day], frame_id(frame.key).replace("/", "-")
        if side == TRAIN and frame.day in held_out:
            totals["left out"] += 1
            continue
        labels = label_key(frame.key, batch["revision"])
        (target / side / "images" / f"{name}.jpg").write_bytes(read_checked(store, frame.key, hashes[frame.key]))
        (target / side / "labels" / f"{name}.json").write_bytes(read_checked(store, labels, hashes[labels]))
        totals[side] += 1
    source = {field: batch[field] for field in ("dataset", "dataset_sha256", "revision")}
    (target / "review.json").write_bytes(to_json({"batch": args.name, **source, "split": split}))
    print(f"wrote {totals[TRAIN]} frames to train and {totals[TEST]} to test")
    if totals["left out"]:
        print(f"left out {totals['left out']} frames from days with a benchmark clip")


def time_zone(text):
    try:
        return zoneinfo.ZoneInfo(text)
    except (zoneinfo.ZoneInfoNotFoundError, ValueError, OSError):
        raise argparse.ArgumentTypeError("use a name such as Australia/Sydney")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    default = os.environ.get("SHEEP_STORE")
    parser.add_argument("--store", default=default, required=not default, help="r2://BUCKET or a directory (default: $SHEEP_STORE)")
    commands = parser.add_subparsers(required=True)

    def command(name, run, help):
        sub = commands.add_parser(name, help=help)
        sub.set_defaults(run=run)
        sub.add_argument("name", type=dataset_name)
        return sub

    sub = command("sample", run_sample, "pick a batch of labels to check")
    sub.add_argument("--version", type=dataset_name, required=True, help="the dataset version")
    sub.add_argument("--revision", type=dataset_name, required=True, help="the labels to check")
    sub.add_argument("--timezone", type=time_zone, help="where the videos were recorded, such as Australia/Sydney")

    sub = command("page", run_page, "write the review page and its pictures, outside git")
    sub.add_argument("directory", type=pathlib.Path)

    sub = command("record", run_record, "store the decisions, and the approval if there is one")
    sub.add_argument("file", type=pathlib.Path)
    sub.add_argument("--reviewer", required=True)

    command("status", run_status, "say whether a batch passed")

    sub = command("correct", run_correct, "write label files with the decisions applied")
    sub.add_argument("directory", type=pathlib.Path)

    sub = command("training", run_training, "write the training files of an approved batch, outside git")
    sub.add_argument("directory", type=pathlib.Path)

    args = parser.parse_args()
    try:
        return args.run(open_store(args.store), args)
    except DatasetError as error:
        sys.exit(f"error: {error}")


if __name__ == "__main__":
    sys.exit(main())
