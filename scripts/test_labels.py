#!/usr/bin/env python3
"""Tests for labels.py. Every picture here is generated, and a plain function stands in for the detector."""

import contextlib
import io
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

from PIL import Image, ImageDraw

import dataset
import labels
from labels import Detection

SCRIPTS = pathlib.Path(__file__).parent
MODEL = {"kind": "model", "name": "fake"}
PERSON = {"kind": "person", "name": "Roger"}


def sheep(*box, score=0.9):
    return Detection("sheep", box, score)


def white_areas(image):
    """A detector that finds each separate white rectangle on a black picture."""
    grey = image.convert("L").point(lambda v: 255 if v > 127 else 0)
    found = []
    while bounds := grey.getbbox():
        left, top = next((x, bounds[1]) for x in range(bounds[0], bounds[2]) if grey.getpixel((x, bounds[1])))
        right, bottom = left, top
        while right < grey.width and grey.getpixel((right, top)):
            right += 1
        while bottom < grey.height and grey.getpixel((left, bottom)):
            bottom += 1
        found.append(sheep(left, top, right, bottom))
        ImageDraw.Draw(grey).rectangle([left - 8, top - 8, right + 8, bottom + 8], fill=0)
    return found


class MergeTest(unittest.TestCase):
    def merged(self, *passes):
        return labels.merge(passes, 0.5, 0.8)

    def test_one_sheep_seen_by_three_passes_is_one_box(self):
        found = self.merged([sheep(0, 0, 100, 80)], [sheep(3, 0, 102, 80, score=0.95)], [sheep(0, 2, 99, 81)])
        self.assertEqual(found, [sheep(3, 0, 102, 80, score=0.95)])

    def test_sheep_mostly_hidden_behind_another_is_kept(self):
        front, behind = sheep(0, 0, 100, 80), sheep(10, 0, 100, 70, score=0.4)
        self.assertGreater(labels.iou(front.box, behind.box), 0.7)
        self.assertCountEqual(self.merged([front, behind]), [front, behind])
        self.assertCountEqual(self.merged([front], [front, behind]), [front, behind])
        self.assertCountEqual(self.merged([front, behind], [front, behind]), [front, behind])

    def test_part_of_a_sheep_joins_the_whole_sheep(self):
        self.assertEqual(self.merged([sheep(0, 0, 100, 80)], [sheep(0, 0, 40, 40, score=0.3)]), [sheep(0, 0, 100, 80)])

    def test_dog_in_the_whole_picture_stays_a_dog_when_a_tile_says_sheep(self):
        dog = Detection("dog", (0, 0, 50, 40), 0.8)
        found = self.merged([dog], [sheep(0, 0, 50, 41, score=0.9)])
        self.assertEqual(found, [Detection("dog", (0, 0, 50, 41), 0.9)])

    def test_dog_in_front_of_a_sheep_is_kept(self):
        dog = Detection("dog", (10, 40, 50, 80), 0.9)
        self.assertCountEqual(self.merged([sheep(0, 0, 100, 80)], [dog]), [sheep(0, 0, 100, 80), dog])


class TilesTest(unittest.TestCase):
    def test_tiles_cover_the_picture_and_overlap(self):
        for width, height in ((3520, 2348), (1280, 960), (1281, 500)):
            found = labels.tiles(width, height, 1280, 320)
            for axis, length in ((0, width), (1, height)):
                spans = sorted({(t[axis], t[axis + 2]) for t in found})
                self.assertEqual((spans[0][0], spans[-1][1]), (0, length))
                for (_, end), (start, _) in zip(spans, spans[1:]):
                    self.assertGreaterEqual(end - start, 320)

    def test_sheep_on_every_seam_are_whole_and_counted_once(self):
        image = Image.new("RGB", (3000, 2000))
        drawn = [(x, y, x + 150, y + 100) for x in range(0, 2800, 200) for y in range(0, 1900, 150)]
        for x1, y1, x2, y2 in drawn:
            ImageDraw.Draw(image).rectangle([x1, y1, x2 - 1, y2 - 1], fill="white")
        found = labels.detect_all(image, white_areas, labels.SETTINGS)
        self.assertEqual(sorted(d.box for d in found), sorted(drawn))

    def test_distant_sheep_seen_only_in_a_tile_is_found_at_its_place(self):
        def near_sighted(image):
            return white_areas(image) if image.width <= 1280 else []

        image = Image.new("RGB", (3000, 2000))
        ImageDraw.Draw(image).rectangle([2500, 1500, 2519, 1509], fill="white")
        found = labels.detect_all(image, near_sighted, labels.SETTINGS)
        self.assertEqual([d.box for d in found], [(2500, 1500, 2520, 1510)])


class StoreTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        self.store = self.dir / "store"
        self.add_photo("a", 0)

    def tool(self, *args, script="labels.py"):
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

    def add_photo(self, name, shade):
        """Import a 400x200 photo with two white sheep."""
        path = self.dir / f"{name}.jpg"
        image = Image.new("RGB", (400, 200), (shade, 0, 0))
        ImageDraw.Draw(image).rectangle([20, 20, 99, 79], fill="white")
        ImageDraw.Draw(image).rectangle([200, 100, 249, 129], fill="white")
        image.save(path)
        self.ok("import", path, "--source", "generated", "--licence", "CC0", script="dataset.py")

    def auto(self, revision="auto-1", detect=white_areas, weights="w1", version=None):
        store = dataset.open_store(str(self.store))
        with contextlib.redirect_stdout(io.StringIO()):
            frames = labels.frame_records(store, version)
            labels.draw_automatically(store, revision, frames, detect, "fake", {"weights_sha256": weights})

    def fetched(self, revision="auto-1", into="work"):
        self.ok("get", revision, self.dir / into)
        return sorted((self.dir / into).rglob("*.json"))

    def edit(self, path, change):
        value = json.loads(path.read_text())
        change(value)
        path.write_text(json.dumps(value))

    def stored(self):
        return {p: p.read_bytes() for p in self.store.glob("labels/**/*.json")}

    def test_auto_records_boxes_maker_weights_and_settings(self):
        self.auto()
        path = self.fetched()[0]
        value = json.loads(path.read_text())
        self.assertEqual(value["frame"], f"frames/{path.parent.name}/{path.stem}.jpg")
        self.assertEqual((value["width"], value["height"], value["guide"]), (400, 200, None))
        self.assertEqual(value["auto"], {"weights_sha256": "w1", "settings": labels.SETTINGS})
        self.assertEqual([b["box"] for b in value["boxes"]], [[20, 20, 100, 80], [200, 100, 250, 130]])
        self.assertTrue(all((b["label"], b["made_by"], b["score"]) == ("sheep", MODEL, 0.9) for b in value["boxes"]))

    def test_interrupted_auto_continues_with_the_missing_frames(self):
        self.add_photo("b", 60)
        seen = set()

        def stops_at_the_second_photo(image):
            seen.add(image.getpixel((0, 199))[0] > 30)
            if len(seen) == 2:
                raise KeyboardInterrupt
            return white_areas(image)

        with self.assertRaises(KeyboardInterrupt):
            self.auto(detect=stops_at_the_second_photo)
        before = self.stored()
        self.assertEqual(len(before), 1)
        self.auto()
        self.assertEqual(len(self.stored()), 2)
        self.assertLessEqual(before.items(), self.stored().items())

    def test_auto_does_not_mix_two_models_in_one_revision(self):
        self.auto()
        with self.assertRaises(dataset.DatasetError):
            self.auto(weights="w2")

    def test_auto_can_be_limited_to_a_dataset_version(self):
        self.ok("snapshot", "v1", script="dataset.py")
        self.add_photo("b", 60)
        self.auto(version="v1")
        self.assertEqual(len(self.stored()), 1)

    def test_corrected_labels_are_a_new_revision(self):
        self.auto()
        before = self.stored()
        path = self.fetched()[0]

        def correct(value):
            value["guide"] = "1"
            value["boxes"][0] |= {"box": [18, 20, 100, 80], "made_by": PERSON, "lamb": True}
            del value["boxes"][0]["score"]
            value["boxes"].append({"label": "hay", "box": [300, 0, 400, 50], "made_by": PERSON})

        self.edit(path, correct)
        self.assertIn("stored 1", self.ok("put", "fixed-1", self.dir / "work"))
        self.assertIn("stored 0", self.ok("put", "fixed-1", self.dir / "work"))
        self.assertLessEqual(before.items(), self.stored().items())
        value = json.loads(self.fetched("fixed-1", "again")[0].read_text())
        self.assertEqual([b["made_by"] for b in value["boxes"]], [PERSON, MODEL, PERSON])
        self.assertEqual((value["guide"], value["boxes"][0]["lamb"], value["boxes"][1]["score"]), ("1", True, 0.9))

        self.edit(path, lambda v: v["boxes"].pop())
        self.assertIn("already exists", self.refused("put", "fixed-1", self.dir / "work"))

    def test_put_refuses_bad_labels_and_stores_nothing(self):
        self.auto()
        before = self.stored()
        path = self.fetched()[0]
        good = path.read_text()
        bad = {
            "unknown label": lambda v: v["boxes"][0].update(label="goat"),
            "outside": lambda v: v["boxes"][0].update(box=[350, 0, 401, 50]),
            "empty": lambda v: v["boxes"][0].update(box=[50, 0, 50, 50]),
            "not [x1, y1, x2, y2]": lambda v: v["boxes"][0].update(box=[1, 2, 3]),
            "which model or person": lambda v: v["boxes"][0].pop("made_by"),
            "only a model": lambda v: v["boxes"][0].update(made_by=PERSON),
            "lamb": lambda v: v["boxes"][0].update(label="rock", lamb=True),
            "hash does not match": lambda v: v.update(sha256="0" * 64),
            "400x200": lambda v: v.update(width=500),
            "a label file holds": lambda v: v.pop("guide"),
            "same frame": lambda v: v.update(frame="frames/other/000000000.jpg"),
        }
        for message, change in bad.items():
            with self.subTest(message):
                path.write_text(good)
                self.edit(path, change)
                self.assertIn(message, self.refused("put", "fixed-1", self.dir / "work"))
        self.assertEqual(self.stored(), before)

    def test_one_bad_file_stops_the_whole_put(self):
        self.add_photo("b", 60)
        self.auto()
        paths = self.fetched()
        self.edit(paths[1], lambda v: v["boxes"][0].update(label="goat"))
        self.refused("put", "fixed-1", self.dir / "work")
        self.assertEqual(len(self.stored()), 2)

    def test_compare_counts_missed_false_and_unclear(self):
        def detect(image):
            return [
                sheep(0, 0, 40, 40),  # right
                sheep(4, 0, 44, 40),  # the same sheep again: false
                sheep(100, 0, 140, 40),  # in the unclear area
                sheep(300, 100, 340, 140),  # false
                Detection("dog", (200, 0, 240, 40), 0.9),
            ]

        def correct(value):
            boxes = [("sheep", [0, 0, 40, 40]), ("sheep", [0, 100, 20, 120]), ("sheep", [50, 50, 90, 190]), ("unclear", [90, 0, 200, 60])]
            value["boxes"] = [{"label": label, "box": box, "made_by": PERSON} for label, box in boxes]

        self.auto(detect=detect)
        path = self.fetched()[0]
        self.edit(path, correct)
        self.ok("put", "fixed-1", self.dir / "work")
        report = self.ok("compare", "auto-1", "fixed-1")
        name = path.parent.name
        self.assertIn(f"| {name[:8]} | 4 | 3 | 1 | 2 | 2 | 1 |", report)
        self.assertIn("| Total | 4 | 3 | 1 | 2 | 2 | 1 |", report)
        self.assertIn("| 0 to 31 | 1 | 1 |", report)
        self.assertIn("| 32 to 63 | 1 | 0 |", report)
        self.assertIn("| 128 to 255 | 1 | 1 |", report)
        self.assertNotIn(name[:9], report)
        self.assertNotIn("a.jpg", report)

    def test_draw_makes_pictures_outside_git_only(self):
        self.auto()
        self.ok("draw", "auto-1", self.dir / "overlays")
        picture = Image.open(next((self.dir / "overlays").glob("*.jpg")))
        red, green, blue = picture.getpixel((20, 50))
        self.assertTrue(red > 180 and green > 180 and blue < 120)

        repo = self.dir / "repo"
        subprocess.run(["git", "init", "-q", repo], check=True)
        self.assertIn("git working tree", self.refused("draw", "auto-1", repo / "new/overlays"))
        self.assertFalse((repo / "new").exists())

    def test_unknown_revision_is_named(self):
        self.assertIn("nope", self.refused("get", "nope", self.dir / "work"))


if __name__ == "__main__":
    unittest.main()
