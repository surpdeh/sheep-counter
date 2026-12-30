#!/usr/bin/env python3
"""Tests for benchmark.py. Every video here is generated. Needs ffmpeg. The counting itself is tested in `replay`."""

import json
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

import benchmark
from dataset import LocalStore

SCRIPTS = pathlib.Path(__file__).parent
DETAILS = ["--source", "generated", "--licence", "CC0", "--place-type", "gate", "--camera-angle", "hand"]
DETAILS += ["--recorded-on", "2026-01-02", "--forward", "right"]


class BenchmarkTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        self.store = self.dir / "store"

    def tool(self, *args, script="benchmark.py"):
        command = [sys.executable, str(SCRIPTS / script), "--store", str(self.store), *map(str, args)]
        return subprocess.run(command, capture_output=True, text=True, env=dict(os.environ))

    def ok(self, *args, **options):
        result = self.tool(*args, **options)
        self.assertEqual(result.returncode, 0, result.stderr)
        return result.stdout

    def refused(self, *args, **options):
        result = self.tool(*args, **options)
        self.assertEqual(result.returncode, 1, result.stdout)
        return result.stderr

    def video(self, name="clip", colour="red", turn=0):
        path = self.dir / f"{name}.mp4"
        flat = self.dir / "flat.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"color={colour}:s=320x160:d=1:r=10", flat], check=True)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-display_rotation", str(turn), "-i", flat, "-c", "copy", path], check=True)
        return path

    def marks(self, *marks, total=None):
        path = self.dir / "marks.json"
        path.write_text(json.dumps({"total": len(marks) if total is None else total, "marks": list(marks)}))
        return path

    def records(self):
        return benchmark.read_records(LocalStore(self.store))

    def add(self, path):
        self.ok("add", path, *DETAILS)
        return next(r["sha256"] for r in self.records() if r["name"] == path.name)

    def test_a_clip_is_stored_once_with_its_details(self):
        path = self.video()
        sha = self.add(path)
        self.ok("count", sha, "--by", "Roger", "--tally", 3)
        fixed = [*DETAILS, "--forward", "left", "--recorded-on", "2026-01-03"]
        self.assertIn("already stored", self.ok("add", path, *fixed))
        self.assertEqual((self.store / f"benchmark/{sha}.mp4").read_bytes(), path.read_bytes())
        [record] = self.records()
        self.assertEqual((record["place_type"], record["forward_degrees"], record["recorded_on"]), ("gate", 180, "2026-01-03"))
        self.assertEqual(record["counts"][0]["tally"], 3)
        self.assertEqual(benchmark.benchmark_days(LocalStore(self.store)), {"2026-01-03"})

    def test_a_clip_is_never_in_both_the_benchmark_and_the_dataset(self):
        held_out, trained = self.video("held-out"), self.video("trained", "blue")
        self.add(held_out)
        self.assertIn("benchmark clip", self.refused("import", held_out, "--source", "x", "--licence", "x", script="dataset.py"))
        self.assertFalse((self.store / "originals").exists())

        self.ok("import", trained, "--source", "x", "--licence", "x", script="dataset.py")
        self.assertIn("is in the dataset", self.refused("add", trained, *DETAILS))
        self.assertEqual([r["name"] for r in self.records()], ["held-out.mp4"])

    def test_a_clip_from_a_training_day_is_refused(self):
        approval = self.store / "reviews/r1/approval.json"
        approval.parent.mkdir(parents=True)
        approval.write_text(json.dumps({"split": {"2026-01-02": "train"}}))
        self.assertIn("approved for training in r1", self.refused("add", self.video(), *DETAILS))
        approval.write_text(json.dumps({"split": {"2026-01-02": "test"}}))
        self.add(self.video())

    def test_marks_are_places_in_the_upright_picture(self):
        sha = self.add(self.video(turn=90))
        there = {"seconds": 0.5, "x": 80, "y": 80}
        self.ok("count", sha[:6], "--by", "Roger", "--marks", self.marks(there, there | {"x": 40}, there | {"direction": "backward"}, total=1))
        [counted] = self.records()[0]["counts"]
        self.assertEqual(counted["tally"], 1)
        self.assertEqual([(p["x"], p["y"], p["direction"]) for p in counted["passings"]],
                         [(0.5, 0.25, "forward"), (0.25, 0.25, "forward"), (0.5, 0.25, "backward")])

        self.assertIn("add up to 1", self.refused("count", sha, "--by", "Roger", "--marks", self.marks(there, total=2)))
        for broken in ("{}", "not JSON", '{"total": 1, "marks": [{"x": 1, "y": 1}]}'):
            path = self.dir / "broken.json"
            path.write_text(broken)
            self.assertIn("is not a marks file", self.refused("count", sha, "--by", "Roger", "--marks", path))
        self.assertIn("not a time and place", self.refused("count", sha, "--by", "Roger", "--marks", self.marks(there | {"x": 200})))
        self.assertIn("the count is 0", self.refused("count", sha, "--by", "Roger", "--tally", 0))

    def test_two_people_agree_or_say_why_not(self):
        sha = self.add(self.video())
        self.assertIn("one person so far", self.ok("count", sha, "--by", "Roger", "--tally", 20, "--note", "it rained"))
        self.assertIn("differ, not explained", self.ok("count", sha, "--by", "Sam", "--tally", 21))
        self.assertIn("differ, explained", self.ok("count", sha, "--by", "Sam", "--tally", 21, "--note", "a lamb"))
        self.assertIn("agree", self.ok("count", sha, "--by", "roger ", "--tally", 21))
        self.assertEqual([(c["by"], c["tally"]) for c in self.records()[0]["counts"]], [("roger", 21), ("Sam", 21)])

    def test_the_first_persons_count_is_the_truth(self):
        sha = self.add(self.video())
        there = {"seconds": 0.5, "x": 160, "y": 80}

        def fetched():
            store = LocalStore(self.store)
            [(path, entry)] = benchmark.fetch_clips(store, benchmark.read_records(store), self.dir)
            self.assertEqual(path.read_bytes(), (self.store / f"benchmark/{sha}.mp4").read_bytes())
            return entry

        self.ok("count", sha, "--by", "Roger", "--tally", 1)
        self.ok("count", sha, "--by", "Sam", "--marks", self.marks(there, there))
        self.assertEqual(fetched(), {"clip": sha[:8], "place": "gate", "forwardDegrees": 0, "trueTally": 1})
        self.ok("count", sha, "--by", "Sam", "--marks", self.marks(there))
        self.assertEqual(fetched()["passings"], [{"seconds": 0.5, "x": 0.5, "y": 0.5, "direction": "forward"}])

    def test_the_report_counts_only_settled_second_counts_and_names_nobody(self):
        def record(sha, *tallies, note=None):
            counts = [{"by": "Roger", "tally": t, "note": note if i else None} for i, t in enumerate(tallies)]
            return {"sha256": sha * 64, "place_type": "gate", "name": "farm.mp4", "counts": counts}

        text = benchmark.show_agreement([record("a", 5), record("b", 5, 5), record("c", 5, 6), record("d", 5, 6, note="a lamb by the shed")])
        self.assertIn("2 clips have a second person's count", text)
        self.assertNotIn("aaaaaaaa", text)
        self.assertIn("| cccccccc | gate | differ, not explained |", text)
        for private in ("Roger", "farm", "shed"):
            self.assertNotIn(private, text)


if __name__ == "__main__":
    unittest.main()
