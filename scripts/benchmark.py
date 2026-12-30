#!/usr/bin/env python3
"""Count benchmark: private clips with true counts, and how far the app's count is from them.

The clips live under benchmark/ in the private store and are never used for training. See docs/benchmark.md.
"""

import argparse
import datetime
import json
import math
import os
import pathlib
import subprocess
import sys
import tempfile

from dataset import CAMERA_ANGLES, DatasetError, check_format, count, digest, get_json, open_store, positive, put_json_new, to_json

ROOT = pathlib.Path(__file__).resolve().parent.parent
STOCK_MODEL = ROOT / "detect/build/generated/assets/fetchModels/yolo26s_w8a32.tflite"
PASSING_OBJECTS = ROOT / "detect/src/androidTest/assets/passing-objects.mp4"

PLACES = ["gate", "race", "paddock"]
WAYS = {"right": 0, "down": 90, "left": 180, "up": 270}
STEPS = {"forward": 1, "backward": -1}

# What a hot Galaxy S22 Ultra keeps up. See "Second run" in docs/detection.md.
PHONE_FRAMES_PER_SECOND = 13.1
MOB_SEEDS = ["1", "2", "3", "4", "5"]
CLIPS_TO_COUNT_TWICE = 5


# --- The clips and their hand counts ---


def record_key(sha):
    return f"benchmark/{sha}.json"


def read_records(store):
    return [get_json(store, key) for key in store.keys("benchmark/") if key.endswith(".json")]


def benchmark_days(store):
    """The local dates on which benchmark clips were filmed. Pictures from these days are never trained on."""
    return {r["recorded_on"] for r in read_records(store)}


def add_clip(store, path, details):
    if check_format(path) != ".mp4":
        raise DatasetError(f"{path.name}: a benchmark clip is an MP4 file")
    sha, size = digest(path.open("rb"))
    if get_json(store, f"originals/{sha}.json"):
        raise DatasetError(f"{path.name} is in the dataset, which is for training. A benchmark clip must not be")
    for key in store.keys("reviews/"):
        if key.endswith("/approval.json") and get_json(store, key)["split"].get(details["recorded_on"]) == "train":
            raise DatasetError(f"pictures from {details['recorded_on']} are approved for training in {key.split('/')[1]}")
    store.put_new(f"benchmark/{sha}.mp4", path)
    if old := get_json(store, record_key(sha)):
        store.replace(record_key(sha), to_json(old | details))
        return sha, False
    record = {"sha256": sha, "bytes": size, "name": path.name, **details, "counts": []}
    return sha, put_json_new(store, record_key(sha), record)


def upright_size(path):
    command = ["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries"]
    command += ["stream=width,height:stream_side_data=rotation", "-of", "json", path]
    [stream] = json.loads(subprocess.run(command, check=True, capture_output=True, text=True).stdout)["streams"]
    turned = any(abs(data.get("rotation", 0)) % 180 == 90 for data in stream.get("side_data_list", []))
    return (stream["height"], stream["width"]) if turned else (stream["width"], stream["height"])


def read_marks(path, size):
    try:
        return parse_marks(path, size)
    except (KeyError, TypeError, ValueError) as error:
        raise DatasetError(f"{path.name} is not a marks file: {error!r}")


def parse_marks(path, size):
    """Read {"total", "marks": [{"seconds", "x", "y", "direction"}]}, in pixels, and return (tally, passings in fractions)."""
    width, height = size
    found = json.loads(path.read_text())
    passings = []
    for mark in found["marks"]:
        x, y, direction = mark["x"] / width, mark["y"] / height, mark.get("direction", "forward")
        if direction not in STEPS or not (0 <= x <= 1 and 0 <= y <= 1) or mark["seconds"] < 0:
            raise DatasetError(f"{path.name}: {mark} is not a time and place in the clip")
        passings.append({"seconds": mark["seconds"], "x": x, "y": y, "direction": direction})
    tally = sum(STEPS[p["direction"]] for p in passings)
    if tally != found["total"]:
        raise DatasetError(f"{path.name}: the marks add up to {tally}, but its total is {found['total']}")
    return tally, passings


def read_count(args, size):
    tally, passings = (args.tally, None) if args.marks is None else read_marks(args.marks, size)
    if tally == 0:
        raise DatasetError("the count is 0, so an error cannot be a share of it")
    return {"tally": tally, "passings": passings}


def agreement(record):
    """Whether the people who counted this clip agree. None when only one person has counted it."""
    counts = record["counts"]
    if len(counts) < 2:
        return None
    if len({c["tally"] for c in counts}) == 1:
        return "agree"
    different = [c for c in counts[1:] if c["tally"] != counts[0]["tally"]]
    return "differ, explained" if all(c["note"] for c in different) else "differ, not explained"


def truth(record):
    """The first person's tally, with the marks of anyone who got the same one."""
    tally = record["counts"][0]["tally"]
    marks = [c["passings"] for c in record["counts"] if c["tally"] == tally and c["passings"]]
    return {"tally": tally, "passings": marks[0] if marks else None}


# --- Running the app's detector, tracker and counter ---


def replay(*args):
    command = ["bash", ROOT / "scripts/replay.sh", *args]
    result = subprocess.run(command, stdout=subprocess.PIPE, text=True, env={**os.environ, "PYTHON": sys.executable})
    if result.returncode:
        raise DatasetError(f"replay.sh {args[0]} failed")
    return result.stdout


def score(model, fps, clips):
    """Count each (path, set entry) at the phone's speed, and compare it with the truth."""
    with tempfile.TemporaryDirectory() as tmp:
        folder = pathlib.Path(tmp)
        for i, (path, entry) in enumerate(clips):
            entry["boxes"] = f"{i}.json"
            replay("detect", model, str(fps), path, folder / entry["boxes"])
        (folder / "set.json").write_text(json.dumps([entry for _, entry in clips]))
        return json.loads(replay("score", folder / "set.json"))


def set_entry(name, place, forward_degrees, counted):
    entry = {"clip": name, "place": place, "forwardDegrees": forward_degrees, "trueTally": counted["tally"]}
    return entry | ({"passings": counted["passings"]} if counted["passings"] else {})


def fetch_clips(store, records, folder):
    for record in records:
        path = folder / f"{record['sha256']}.mp4"
        with path.open("wb") as out:
            sha, _ = digest(store.open(f"benchmark/{path.name}"), copy_to=out)
        if sha != record["sha256"]:
            raise DatasetError(f"{record['sha256'][:8]}: the stored clip does not match its hash")
        yield path, set_entry(record["sha256"][:8], record["place_type"], record["forward_degrees"], truth(record))


# --- The report. It holds numbers only: no file names, people, notes or places on a map. ---


def cell(value):
    return "not known" if value is None else str(value)


def table(headings, rows):
    lines = [headings, ["---"] * len(headings), *rows]
    return "\n".join("| " + " | ".join(map(cell, line)) + " |" for line in lines)


def show_scores(title, scores):
    summaries = [
        [s["place"], s["clips"], f"{s['averageErrorPercent']}%", f"{s['within1Percent']} of {s['clips']} ({s['within1PercentShare']}%)"]
        for s in scores["summaries"]
    ]
    fields = ["trueTally", "tally", "error", "missed", "doubleCounts", "falseCounts", "wrongDirection", "identitySwitches", "unresolved"]
    clips = [[c["clip"], c["place"], *(c[f] for f in fields[:3]), f"{c['errorPercent']}%", *(c[f] for f in fields[3:])] for c in scores["clips"]]
    headings = ["Clip", "Place", "True count", "Count", "Error", "Error %"]
    headings += ["Missed", "Double counts", "False counts", "Wrong direction", "Identity switches", "Lost before the line"]
    return "\n\n".join([f"## {title}", table(["Place", "Clips", "Average error", "Within 1%"], summaries), table(headings, clips)])


def show_agreement(records):
    rows = [[r["sha256"][:8], r["place_type"], agreement(r)] for r in records if agreement(r)]
    settled = sum(state != "differ, not explained" for *_, state in rows)
    text = f"{settled} clips have a second person's count that agrees or is explained. The benchmark needs {CLIPS_TO_COUNT_TWICE}."
    return "\n\n".join(["## Second counts", text, *([table(["Clip", "Place", "The counts"], rows)] if rows else [])])


def describe_run(model, fps):
    sha, _ = digest(model.open("rb"))
    return f"# Count benchmark\n\nModel `{model.name}` (SHA-256 `{sha[:12]}`), {fps:g} frames a second."


def find_model(path):
    if path:
        return path.resolve()
    subprocess.run([ROOT / "gradlew", "-q", "-p", ROOT, ":detect:fetchModels"], check=True)
    return STOCK_MODEL


# --- Commands ---


def run_add(store, args):
    details = {field: getattr(args, field) for field in ("source", "licence", "place_type", "camera_angle", "recorded_on", "forward_degrees")}
    sha, is_new = add_clip(store, args.file, details)
    print(f"{'stored' if is_new else 'already stored, details updated'}: {args.file.name} is clip {sha[:8]}")


def run_count(store, args):
    matches = [r for r in read_records(store) if r["sha256"].startswith(args.clip)]
    if len(matches) != 1:
        raise DatasetError(f"{args.clip} matches {len(matches)} benchmark clips, not 1")
    record = matches[0]
    size = None
    if args.marks:
        with tempfile.NamedTemporaryFile(suffix=".mp4") as file:
            digest(store.open(f"benchmark/{record['sha256']}.mp4"), copy_to=file)
            file.flush()
            size = upright_size(file.name)
    counted = {"by": args.by, **read_count(args, size), "note": args.note}
    people = [c["by"].casefold() for c in record["counts"]]
    if args.by.casefold() in people:
        record["counts"][people.index(args.by.casefold())] = counted
    else:
        record["counts"].append(counted)
    store.replace(record_key(record["sha256"]), to_json(record))
    print(f"{record['sha256'][:8]}: {args.by} counted {counted['tally']}. Hand counts: {agreement(record) or 'one person so far'}")


def run_report(store, args):
    model = find_model(args.model)
    parts, results = [describe_run(model, args.fps)], {}
    records = read_records(store) if store else []
    counted = [r for r in records if r["counts"]]
    if counted:
        with tempfile.TemporaryDirectory() as tmp:
            results["real"] = score(model, args.fps, list(fetch_clips(store, counted, pathlib.Path(tmp))))
        parts += [show_scores("Real clips", results["real"]), show_agreement(counted)]
    else:
        parts.append("## Real clips\n\nThere are no real clips with a hand count yet.")
    if len(counted) < len(records):
        parts.append(f"{len(records) - len(counted)} clips have no hand count, so they are left out.")
    generated = set_entry("passing-objects", "gate", 0, {"tally": 2, "passings": None})
    results["generated"] = score(model, args.fps, [(PASSING_OBJECTS, generated)])
    results["mobs"] = json.loads(replay("score", "--mobs", *MOB_SEEDS))
    parts.append(show_scores("Generated video, with this model", results["generated"]))
    parts.append(show_scores("Made-up mobs, for the counting rules only", results["mobs"]))
    finish(args, parts, results)


def run_try(store, args):
    model = find_model(args.model)
    entry = set_entry("clip", args.place_type, args.forward_degrees, read_count(args, upright_size(args.file)))
    results = {"tried": score(model, args.fps, [(args.file.resolve(), entry)])}
    finish(args, [describe_run(model, args.fps), show_scores("One clip, not in the benchmark", results["tried"])], results)


def finish(args, parts, results):
    print("\n\n".join(parts))
    if args.json:
        args.json.write_bytes(to_json(results))


def way(text):
    degrees = WAYS[text] if text in WAYS else float(text)
    if not math.isfinite(degrees):
        raise ValueError
    return degrees


def iso_date(text):
    return datetime.date.fromisoformat(text).isoformat()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--store", default=os.environ.get("SHEEP_STORE"), help="r2://BUCKET or a directory (default: $SHEEP_STORE)")
    commands = parser.add_subparsers(required=True)

    def command(name, run, help, needs_store):
        sub = commands.add_parser(name, help=help)
        sub.set_defaults(run=run, needs_store=needs_store)
        return sub

    def add_place(sub):
        sub.add_argument("--place-type", choices=PLACES, required=True)
        sub.add_argument(
            "--forward", dest="forward_degrees", type=way, required=True, metavar="WAY",
            help="the way that adds to the count: right, left, up, down, or degrees clockwise from right",
        )

    def add_truth(sub):
        truth = sub.add_mutually_exclusive_group(required=True)
        truth.add_argument("--tally", type=count, help="forward minus backward, counted by hand")
        truth.add_argument("--marks", type=pathlib.Path, help="JSON with the time and place of each animal, which also explains the errors")

    def add_run(sub):
        sub.add_argument("--model", type=pathlib.Path, help="a LiteRT model (default: the app's)")
        sub.add_argument("--fps", type=positive, default=PHONE_FRAMES_PER_SECOND, help="frames a second (default: a hot S22 Ultra)")
        sub.add_argument("--json", type=pathlib.Path, help="also write the numbers to this file")

    sub = command("add", run_add, "store a clip for the benchmark, and keep it out of training for good", True)
    sub.add_argument("file", type=pathlib.Path)
    add_place(sub)
    sub.add_argument("--source", required=True, help="who filmed it")
    sub.add_argument("--licence", required=True)
    sub.add_argument("--camera-angle", choices=CAMERA_ANGLES, required=True)
    sub.add_argument("--recorded-on", type=iso_date, required=True, help="the local date, such as 2027-01-31")

    sub = command("count", run_count, "record one person's hand count. The first person's count is the truth", True)
    sub.add_argument("clip", help="the clip's hash, or enough of its start to be unique")
    sub.add_argument("--by", type=str.strip, required=True, help="who counted")
    add_truth(sub)
    sub.add_argument("--note", help="why this count differs from the first person's")

    sub = command("report", run_report, "count every clip as the app does, and print the errors", False)
    add_run(sub)

    sub = command("try", run_try, "score one clip without storing it", False)
    sub.add_argument("file", type=pathlib.Path)
    add_place(sub)
    add_truth(sub)
    add_run(sub)

    args = parser.parse_args()
    if args.needs_store and not args.store:
        parser.error("give --store, or set SHEEP_STORE")
    try:
        return args.run(open_store(args.store) if args.store else None, args)
    except (DatasetError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(f"error: {error}")


if __name__ == "__main__":
    sys.exit(main())
