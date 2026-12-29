#!/usr/bin/env python3
import collections
import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

from PIL import Image

SCRIPTS = pathlib.Path(__file__).parent
PERSON = {"kind": "person", "name": "Roger"}
MODEL = {"kind": "model", "name": "fake"}
NOW = "2026-02-01T03:04:05.678Z"
BUSY, QUIET, LAST = "2026-01-02", "2026-01-03", "2026-01-04"
SPLIT = {BUSY: "train", QUIET: "test", LAST: "train"}
UNCLEAR = [1500, 100, 1900, 300]


def entry(label, *box):
    return {"label": label, "box": list(box), "made_by": MODEL, "score": 0.9}


def crowd():
    sheep = [entry("sheep", 60 * i, 160 * j, 60 * i + 50, 160 * j + 20 + 15 * j) for i in range(15) for j in range(10)]
    hay = [entry("hay", 1000 + 80 * i, 600 + 80 * j, 1040 + 80 * i, 640 + 80 * j) for i in range(10) for j in range(6)]
    for lamb in sheep[::2]:
        lamb["lamb"] = True
    return [*sheep, *hay, entry("unclear", *UNCLEAR)]


def few(shift):
    return [entry("sheep", 700 + shift, 700, 800 + shift, 780), entry("dog", 1200, 900, 1260, 940)]


def shared(a, b):
    return max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))


def decide(batch, changes=()):
    decisions = []
    for sample in batch["samples"]:
        change = dict(changes).get(sample["id"], "right")
        verdict = {"verdict": change} if isinstance(change, str) else {"verdict": "fixed", "box": change}
        decisions.append({"id": sample["id"], "decided_at": NOW, **verdict})
    return decisions


class ReviewTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.template = cls()
        cls.template.use(pathlib.Path(tmp.name))
        photos = {BUSY: [crowd(), few(0), few(10)], QUIET: [few(20)], LAST: [few(30)]}
        for day, files in photos.items():
            paths = [cls.template.picture(f"{day}-{i}") for i in range(len(files))]
            for path, boxes in zip(paths, files):
                cls.template.label(path, boxes)
            place = ["--place-type", "paddock", "--camera-angle", "hand"] if day == BUSY else []
            cls.template.add(*paths, "--captured-at", f"{day}T10:00:00", *place)
        cls.template.put("fixed-1")
        cls.template.snapshot("v1")
        cls.template.ok("sample", "r1", "--version", "v1", "--revision", "fixed-1")

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.use(pathlib.Path(tmp.name))
        shutil.copytree(self.template.dir, self.dir, dirs_exist_ok=True)

    def use(self, directory):
        self.dir, self.store, self.work = directory, directory / "store", directory / "work"

    def tool(self, *args, script="review.py"):
        command = [sys.executable, str(SCRIPTS / script), "--store", str(self.store), *map(str, args)]
        return subprocess.run(command, capture_output=True, text=True, env=dict(os.environ))

    def ok(self, *args, **options):
        result = self.tool(*args, **options)
        self.assertEqual(result.returncode, 0, result.stderr)
        return result.stdout

    def refused(self, *args):
        result = self.tool(*args)
        self.assertEqual(result.returncode, 1)
        self.assertTrue(result.stderr.startswith("error: "), result.stderr)
        return result.stderr

    def picture(self, name):
        path = self.dir / f"{name}.jpg"
        shade = hashlib.sha256(name.encode()).digest()
        Image.new("RGB", (2000, 1600), tuple(shade[:3])).save(path)
        return path

    def video(self, name, created, colour):
        path = self.dir / f"{name}.mp4"
        command = ["ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"color={colour}:s=2000x1600:d=1:r=5"]
        subprocess.run([*command, "-metadata", f"creation_time={created}", path], check=True)
        return path

    def add(self, *args):
        self.ok("import", *args, "--source", "generated", "--licence", "CC0", script="dataset.py")

    def snapshot(self, name):
        self.ok("snapshot", name, script="dataset.py")

    def label(self, path, boxes):
        sha = hashlib.sha256(path.read_bytes()).hexdigest()
        target = self.work / sha / "000000000.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps({"boxes": boxes}))
        return f"frames/{sha}/000000000.jpg"

    def put(self, revision):
        for path in self.work.rglob("*.json"):
            key = f"frames/{path.relative_to(self.work).with_suffix('.jpg').as_posix()}"
            sha = hashlib.sha256((self.store / key).read_bytes()).hexdigest()
            fields = {"frame": key, "sha256": sha, "width": 2000, "height": 1600, "guide": "1"}
            path.write_text(json.dumps(json.loads(path.read_text()) | fields))
        self.ok("put", revision, self.work, script="labels.py")

    def sample(self, name, version="v1", revision="fixed-1", *options):
        self.ok("sample", name, "--version", version, "--revision", revision, *options)
        return self.batch(name)

    def batch(self, name="r1"):
        return json.loads((self.store / f"reviews/{name}/batch.json").read_text())

    def file(self, decisions, split=None):
        path = self.dir / "decisions.json"
        approval = {"approval": {"split": split, "decided_at": NOW}} if split else {}
        path.write_text(json.dumps({"decisions": decisions, **approval}))
        return path

    def record(self, name, *args):
        return self.ok("record", name, self.file(*args), "--reviewer", "Roger")

    def record_refused(self, name, *args):
        return self.refused("record", name, self.file(*args), "--reviewer", "Roger")

    def reviews(self):
        return {p.relative_to(self.store).as_posix(): p.read_bytes() for p in self.store.glob("reviews/**/*.json")}

    def ids(self, letter, count):
        return [f"{letter}{i:03d}" for i in range(1, count + 1)]

    def test_batch_has_100_of_each_group_from_every_day(self):
        batch = self.batch()
        samples = {g: [s for s in batch["samples"] if s["group"] == g] for g in ("positive", "negative")}
        self.assertEqual([len(s) for s in samples.values()], [100, 100])
        self.assertEqual(batch["allowed_wrong"], {"positive": 5, "negative": 5})
        self.assertEqual([s["id"] for s in batch["samples"]], self.ids("p", 100) + self.ids("n", 100))
        days = collections.Counter(s["day"] for s in samples["positive"])
        self.assertEqual((days[QUIET], days[LAST]), (1, 1))
        heights = collections.Counter(s["difficulty"] for s in samples["positive"] if s["day"] == BUSY)
        self.assertEqual(set(heights), {f"{h} pixels tall" for h in ("0 to 31", "32 to 63", "64 to 127", "128 to 255")})
        objects = [s for s in samples["negative"] if s["kind"] == "object"]
        self.assertEqual(len(objects), 50)
        self.assertEqual(sum(s["label"] == "dog" for s in objects), 4)
        areas = collections.Counter(s["day"] for s in samples["negative"] if s["kind"] == "area")
        self.assertGreaterEqual(min(areas[d] for d in (BUSY, QUIET, LAST)), 10)

    def test_areas_are_centred_outside_sheep_and_unclear_boxes(self):
        boxes = {json.loads(p.read_text())["frame"]: json.loads(p.read_text())["boxes"] for p in self.store.glob("labels/**/*.json")}
        areas = [s for s in self.batch()["samples"] if s["kind"] == "area"]
        self.assertEqual({s["difficulty"] for s in areas}, {"near sheep", "open ground"})
        for area in areas:
            x1, y1, x2, y2 = area["box"]
            self.assertTrue(0 <= x1 < x2 <= 2000 and 0 <= y1 < y2 <= 1600)
            self.assertEqual(x2 - x1, y2 - y1)
            x, y = (x1 + x2) / 2, (y1 + y2) / 2
            for b in boxes[area["frame"]]:
                if b["label"] in ("sheep", "unclear"):
                    left, top, right, bottom = b["box"]
                    self.assertFalse(left <= x <= right and top <= y <= bottom)
            touches = any(shared(area["box"], b["box"]) for b in boxes[area["frame"]] if b["label"] == "sheep")
            self.assertEqual(area["difficulty"] == "near sheep", touches)
        for i, a in enumerate(areas):
            for b in areas[:i]:
                if a["frame"] == b["frame"]:
                    both = shared(a["box"], b["box"])
                    total = sum((s["box"][2] - s["box"][0]) ** 2 for s in (a, b)) - both
                    self.assertLessEqual(both / total, 0.3)

    def test_crop_holds_the_box_and_names_its_neighbours(self):
        for sample in self.batch()["samples"]:
            box, crop = sample["box"], sample["crop"]
            self.assertTrue(crop[0] <= box[0] and crop[1] <= box[1] and crop[2] >= box[2] and crop[3] >= box[3])
            self.assertTrue(0 <= crop[0] and 0 <= crop[1] and crop[2] <= 2000 and crop[3] <= 1600)
            self.assertGreaterEqual(min(crop[2] - crop[0], crop[3] - crop[1]), 360)
            room = 2 * max(box[2] - box[0], box[3] - box[1])
            self.assertTrue(crop[0] <= max(0, box[0] - room) and crop[2] >= min(2000, box[2] + room))
            self.assertTrue(crop[1] <= max(0, box[1] - room) and crop[3] >= min(1600, box[3] + room))
            self.assertTrue(all(isinstance(side, int) and shared(o["box"], crop) for side in crop for o in sample["others"]))
            self.assertNotIn({"label": sample["label"], "box": box}, sample["others"])
        self.assertTrue(any(s["others"] for s in self.batch()["samples"]))

    def test_the_same_name_gives_the_same_batch_and_cannot_be_used_twice(self):
        self.assertIn("already exists", self.refused("sample", "r1", "--version", "v1", "--revision", "fixed-1"))
        before = self.batch()
        shutil.rmtree(self.store / "reviews")
        self.assertEqual(self.sample("r1")["samples"], before["samples"])
        self.assertNotEqual(self.sample("r2")["samples"], before["samples"])

    def test_rows_and_split_cover_whole_days(self):
        batch = self.batch()
        rows = [tuple(r[f] for f in ("day", "place", "angle", "originals", "frames", "sheep", "other")) for r in batch["rows"]]
        self.assertEqual(rows, [(BUSY, "paddock", "hand", 3, 3, 152, 62), (QUIET, None, None, 1, 1, 1, 1), (LAST, None, None, 1, 1, 1, 1)])
        self.assertEqual(batch["split"], SPLIT)

    def test_only_the_dataset_version_is_used(self):
        self.ok("describe", next(self.store.glob("originals/*.json")).stem, "--captured-at", "2030-01-01", script="dataset.py")
        self.add(self.picture("later"), "--captured-at", "2031-01-01")
        self.assertEqual({r["day"] for r in self.sample("r2")["rows"]}, {BUSY, QUIET, LAST})
        self.snapshot("v2")
        self.assertIn("1 frames of v2 have no fixed-1 labels", self.ok("sample", "r3", "--version", "v2", "--revision", "fixed-1"))

    def test_changed_label_file_is_refused(self):
        path = next(self.store.glob("labels/**/fixed-1.json"))
        path.write_text(path.read_text().replace("0.9", "0.8"))
        self.assertIn("does not match its hash", self.refused("sample", "r2", "--version", "v1", "--revision", "fixed-1"))

    def test_sample_refuses_missing_labels_and_dates(self):
        self.assertIn("no labels called nope", self.refused("sample", "r2", "--version", "v1", "--revision", "nope"))
        path = self.picture("undated")
        self.add(path)
        self.label(path, few(0))
        self.put("fixed-1")
        self.snapshot("v2")
        self.assertIn("--captured-at", self.refused("sample", "r2", "--version", "v2", "--revision", "fixed-1"))

    def test_videos_of_one_local_day_stay_together(self):
        morning = self.video("morning", "2026-01-04T22:00:00Z", "red")
        afternoon = self.video("afternoon", "2026-01-05T03:00:00Z", "blue")
        self.add(morning, afternoon)
        frames = [self.label(path, few(40)) for path in (morning, afternoon)]
        self.put("fixed-1")
        self.snapshot("v2")
        self.assertIn("--timezone", self.refused("sample", "r2", "--version", "v2", "--revision", "fixed-1"))
        batch = self.sample("r2", "v2", "fixed-1", "--timezone", "Australia/Sydney")
        self.assertEqual(set(batch["split"]), {BUSY, QUIET, LAST, "2026-01-05"})
        split = dict.fromkeys(batch["split"], "train") | {"2026-01-05": "test"}
        self.record("r2", decide(batch), split)
        self.ok("training", "r2", self.dir / "out")
        names = {f"{key.split('/')[1]}-000000000.jpg" for key in frames}
        self.assertEqual({p.name for p in (self.dir / "out/test/images").iterdir()}, names)
        self.assertEqual(len(list((self.dir / "out/train/images").iterdir())), 5)

    def test_page_holds_the_batch_and_a_crop_for_each_sample(self):
        self.ok("page", "r1", self.dir / "page")
        self.assertEqual(json.loads((self.dir / "page/batch.json").read_text()), self.batch())
        self.assertTrue((self.dir / "page/index.html").exists())
        for sample in self.batch()["samples"]:
            with Image.open(self.dir / "page/crops" / f"{sample['id']}.jpg") as crop:
                left, top, right, bottom = sample["crop"]
                self.assertLessEqual(max(crop.size), 1400)
                self.assertAlmostEqual(crop.width / crop.height, (right - left) / (bottom - top), delta=0.01)
        self.assertIn("not empty", self.refused("page", "r1", self.dir / "page"))

    def test_pictures_stay_out_of_git(self):
        self.record("r1", decide(self.batch()), SPLIT)
        repo = self.dir / "repo"
        subprocess.run(["git", "init", "-q", repo], check=True)
        for command in ("page", "training"):
            self.assertIn("git working tree", self.refused(command, "r1", repo / "new"))
        self.assertFalse((repo / "new").exists())

    def test_training_needs_a_passed_and_approved_review(self):
        out = self.dir / "out"
        self.assertIn("r1 is open", self.refused("training", "r1", out))
        decisions = decide(self.batch())
        self.record("r1", decisions)
        self.assertIn("r1 is passed", self.refused("training", "r1", out))
        self.assertFalse(out.exists())

        self.assertIn("approved", self.record("r1", decisions, SPLIT))
        self.ok("training", "r1", out)
        source = json.loads((out / "review.json").read_text())
        self.assertEqual((source["batch"], source["dataset"], source["revision"], source["split"]), ("r1", "v1", "fixed-1", SPLIT))
        for side, count in (("train", 4), ("test", 1)):
            images = sorted((out / side / "images").iterdir())
            self.assertEqual(len(images), count)
            for image in images:
                key = image.stem.replace("-", "/")
                self.assertEqual(image.read_bytes(), (self.store / f"frames/{key}.jpg").read_bytes())
                label = out / side / "labels" / f"{image.stem}.json"
                self.assertEqual(label.read_bytes(), (self.store / f"labels/{key}/fixed-1.json").read_bytes())

    def test_training_leaves_out_days_with_a_benchmark_clip(self):
        self.record("r1", decide(self.batch()), SPLIT)
        clip = self.store / "benchmark/abc.json"
        clip.parent.mkdir()
        clip.write_text(json.dumps({"sha256": "abc", "recorded_on": LAST}))
        self.assertIn("left out 1 frames", self.ok("training", "r1", self.dir / "out"))
        self.assertEqual(len(list((self.dir / "out/train/images").iterdir())), 3)
        self.assertEqual(len(list((self.dir / "out/test/images").iterdir())), 1)

    def test_training_refuses_a_failed_review(self):
        decisions = decide(self.batch(), dict.fromkeys(self.ids("p", 6), "wrong"))
        self.assertIn("cannot be approved", self.record_refused("r1", decisions, SPLIT))
        self.assertEqual(list(self.reviews()), ["reviews/r1/batch.json"])
        self.record("r1", decisions)
        self.assertIn("r1 is failed", self.refused("training", "r1", self.dir / "out"))
        self.assertFalse((self.dir / "out").exists())

    def test_a_pass_does_not_unlock_labels_that_failed_another_review(self):
        self.sample("r2")
        self.record("r1", decide(self.batch(), dict.fromkeys(self.ids("p", 6), "wrong")))
        self.record("r2", decide(self.batch("r2")), SPLIT)
        self.assertIn("failed review r1", self.refused("training", "r2", self.dir / "out"))
        self.assertFalse((self.dir / "out").exists())

    def test_training_refuses_a_changed_picture(self):
        self.record("r1", decide(self.batch()), SPLIT)
        path = next(self.store.glob("frames/**/*.jpg"))
        path.write_bytes(path.read_bytes() + b"x")
        self.assertIn("does not match its hash", self.refused("training", "r1", self.dir / "out"))

    def test_each_group_passes_with_5_wrong_and_fails_with_6(self):
        batch = self.batch()
        fixed = [100, 100, 150, 150]
        five = dict.fromkeys(self.ids("p", 5) + self.ids("n", 4), "wrong") | {"n005": fixed}
        self.assertIn("r1: passed", self.record("r1", decide(batch, five)))
        for name, group, changes in (
            ("p-wrong", "positive", dict.fromkeys(self.ids("p", 6), "wrong")),
            ("p-fixed", "positive", dict.fromkeys(self.ids("p", 6), fixed)),
            ("n-wrong", "negative", dict.fromkeys(self.ids("n", 6), "wrong")),
            ("n-fixed", "negative", dict.fromkeys(self.ids("n", 6), fixed)),
        ):
            with self.subTest(name):
                shutil.copytree(self.template.store / "reviews/r1", self.store / f"reviews/{name}")
                self.record(name, decide(batch, changes))
                status = self.ok("status", name)
                self.assertIn("failed", status)
                self.assertIn(f"{group}: 6 of 100 wrong, 5 allowed", status)
                self.assertIn("Next:", status)

    def test_invalid_decisions_are_refused_and_nothing_is_stored(self):
        good = decide(self.batch())
        first, rest = good[0], good[1:]
        bad = {
            "missing ids: p001": rest,
            "unknown ids: x001": [*good, first | {"id": "x001"}],
            "duplicate ids: p001": [*good, first],
            "not right, wrong or fixed": [first | {"verdict": "maybe"}, *rest],
            "a fixed sample has a box": [first | {"verdict": "fixed"}, *rest],
            "no other sample does": [first | {"box": [0, 0, 9, 9]}, *rest],
            "outside": [first | {"verdict": "fixed", "box": [0, 0, 2001, 9]}, *rest],
            "empty": [first | {"verdict": "fixed", "box": [9, 0, 9, 9]}, *rest],
            "not an ISO time": [first | {"decided_at": "yesterday"}, *rest],
            "is for batch 'r9'": [first | {"batch": "r9"}, *rest],
            "not a list": {"p001": "right"},
        }
        for message, decisions in bad.items():
            with self.subTest(message):
                self.assertIn(message, self.record_refused("r1", decisions, SPLIT))
        splits = {
            "exactly these days": {BUSY: "train", QUIET: "test"},
            "train or test": SPLIT | {LAST: "both"},
            "at least one day": dict.fromkeys(SPLIT, "train"),
        }
        for message, split in splits.items():
            with self.subTest(message):
                self.assertIn(message, self.record_refused("r1", good, split))
        self.assertEqual(list(self.reviews()), ["reviews/r1/batch.json"])

    def test_recorded_decisions_and_approval_never_change(self):
        good = decide(self.batch())
        self.record("r1", good, SPLIT)
        before = self.reviews()
        self.record("r1", good, SPLIT)
        self.assertIn("other decisions", self.record_refused("r1", decide(self.batch(), {"p001": "wrong"})))
        self.assertIn("another split", self.record_refused("r1", good, SPLIT | {LAST: "test"}))
        self.assertEqual(self.reviews(), before)

    def test_failed_labels_need_a_corrected_revision(self):
        batch = self.batch()
        self.assertIn("is open", self.refused("correct", "r1", self.dir / "corrected"))
        self.record("r1", decide(batch, dict.fromkeys(self.ids("p", 6), "wrong")))
        again = ("sample", "r2", "--version", "v1", "--revision", "fixed-1")
        self.assertIn("failed review r1", self.refused(*again))

        self.ok("correct", "r1", self.dir / "corrected")
        self.assertIn("stored 5", self.ok("put", "fixed-2", self.dir / "corrected", script="labels.py"))
        self.snapshot("v2")
        self.assertIn("failed review r1", self.refused("sample", "r2", "--version", "v2", "--revision", "fixed-1"))
        rows = self.sample("r2", "v2", "fixed-2")["rows"]
        self.assertEqual(sum(row["sheep"] for row in rows), 154 - 6)

    def test_correct_applies_each_decision(self):
        samples = self.batch()["samples"]
        labels = {path: json.loads(path.read_text()) for path in self.store.glob("labels/**/*.json")}
        expected = {value["frame"]: value["boxes"] for value in labels.values()}

        def original(sample):
            boxes = expected[sample["frame"]]
            return next(b for b in boxes if (b["label"], b["box"]) == (sample["label"], sample["box"]))

        sheep = [s for s in samples if s["kind"] == "sheep"]
        lamb = next(s for s in sheep if "lamb" in original(s))
        adult, removed = [s for s in sheep if "lamb" not in original(s)][:2]
        dog, hay = (next(s for s in samples if s["label"] == label) for label in ("dog", "hay"))
        areas = [s for s in samples if s["kind"] == "area"]
        area, unseen = areas[:2]
        same_place = next(s for s in areas[2:] if s["frame"] == area["frame"])
        beside_lamb = next(s for s in areas[2:] if s["frame"] == lamb["frame"] and s is not same_place)
        x1, y1, x2, y2 = dog["box"]
        fixes = [
            (lamb, [1, 1, 41, 41]),
            (adult, [2, 2, 42, 42]),
            (dog, [x1 + 2, y1, x2, y2]),
            (hay, [1700, 1500, 1750, 1540]),
            (area, [1800, 1500, 1850, 1540]),
            (same_place, [1801, 1500, 1851, 1540]),
            (beside_lamb, [2, 1, 42, 41]),
        ]
        changes = {s["id"]: box for s, box in fixes} | {removed["id"]: "wrong", unseen["id"]: "wrong"}
        self.record("r1", decide(self.batch(), changes))
        printed = self.ok("correct", "r1", self.dir / "corrected")

        by_hand = [line for line in printed.splitlines() if "by hand" in line]
        self.assertEqual(len(by_hand), 1)
        for part in (unseen["frame"].split("/")[1][:8], unseen["id"], str(unseen["box"])):
            self.assertIn(part, by_hand[0])

        mark = {lamb["id"]: {"lamb": True}}
        for sample in (lamb, adult, removed, dog):
            expected[sample["frame"]].remove(original(sample))
        first = min((area, same_place), key=lambda s: s["id"])
        for sample in (lamb, adult, dog, hay, first):
            box = {"label": "sheep", "box": changes[sample["id"]], "made_by": PERSON}
            expected[sample["frame"]].append(box | mark.get(sample["id"], {}))
        corrected = [json.loads(p.read_text()) for p in (self.dir / "corrected").rglob("*.json")]
        self.assertEqual({v["frame"] for v in corrected}, set(expected))
        for value in corrected:
            self.assertCountEqual(value["boxes"], expected[value["frame"]])
        self.ok("put", "fixed-2", self.dir / "corrected", script="labels.py")


if __name__ == "__main__":
    unittest.main()
