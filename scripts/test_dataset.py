#!/usr/bin/env python3
"""Tests for dataset.py. Every picture here is generated. Needs ffmpeg, and moto for the R2 tests."""

import json
import logging
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

import boto3
from moto.server import ThreadedMotoServer
from PIL import Image, ImageDraw

TOOL = pathlib.Path(__file__).with_name("dataset.py")
RECORD = ["--source", "generated", "--licence", "CC0"]
GPS_IFD, ORIENTATION, CAPTURED = 0x8825, 0x0112, 0x9003


def photo(path, colour="red", orientation=1):
    """A 64x32 photo with a location, a capture date and a white left half."""
    image = Image.new("RGB", (64, 32), colour)
    ImageDraw.Draw(image).rectangle([0, 0, 31, 31], fill="white")
    exif = image.getexif()
    exif[ORIENTATION] = orientation
    exif.get_ifd(0x8769)[CAPTURED] = "2026:01:02 03:04:05"
    exif.get_ifd(GPS_IFD).update({1: "S", 2: (12.0, 34.0, 56.0), 3: "E", 4: (123.0, 45.0, 6.0)})
    image.save(path, exif=exif)


def video(path, scenes):
    """One second of each (box x position or None) scene, with a location tag."""
    with tempfile.TemporaryDirectory() as tmp:
        for i, x in enumerate(scenes):
            frame = Image.new("RGB", (320, 192), "darkgreen")
            if x is not None:
                ImageDraw.Draw(frame).rectangle([x, 60, x + 60, 130], fill="white")
            frame.save(f"{tmp}/{i}.png")
        subprocess.run(
            ["ffmpeg", "-v", "error", "-framerate", "1", "-i", f"{tmp}/%d.png", "-r", "10", "-pix_fmt", "yuv420p"]
            + ["-movflags", "use_metadata_tags", "-metadata", "location=-12.5+123.4/"]
            + ["-metadata", "creation_time=2026-01-02T03:04:05Z", path],
            check=True,
        )


class DatasetTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        self.store = str(self.dir / "store")
        self.env = dict(os.environ)

    def run_tool(self, *args):
        command = [sys.executable, str(TOOL), "--store", self.store, *map(str, args)]
        return subprocess.run(command, capture_output=True, text=True, env=self.env)

    def ok(self, *args):
        result = self.run_tool(*args)
        self.assertEqual(result.returncode, 0, result.stderr)
        return result.stdout

    def rebuild(self, name="v1", into="out"):
        self.ok("rebuild", name, self.dir / into)
        return self.dir / into

    def record(self, name="v1", into="out"):
        return json.loads((self.rebuild(name, into) / "dataset.json").read_text())

    def test_importing_twice_stores_once(self):
        photo(self.dir / "a.jpg")
        (self.dir / "same.JPEG").write_bytes((self.dir / "a.jpg").read_bytes())
        self.assertIn("stored: a.jpg", self.ok("import", self.dir / "a.jpg", *RECORD))
        self.assertIn("already stored: same.JPEG", self.ok("import", self.dir / "same.JPEG", *RECORD))
        self.assertIn("1 originals, 1 frames.", self.ok("report"))

    def test_original_keeps_its_exact_bytes(self):
        photo(self.dir / "a.jpg")
        before = (self.dir / "a.jpg").read_bytes()
        self.ok("import", self.dir / "a.jpg", *RECORD)
        self.assertEqual((self.dir / "a.jpg").read_bytes(), before)
        self.assertIn("Every hash matches", self.ok("report", "--verify"))

    def test_verify_notices_damaged_original(self):
        photo(self.dir / "a.jpg")
        self.ok("import", self.dir / "a.jpg", *RECORD)
        stored = next((self.dir / "store/originals").glob("*.jpg"))
        stored.write_bytes(stored.read_bytes()[:-1] + b"x")
        self.assertNotEqual(self.run_tool("report", "--verify").returncode, 0)

    def test_photo_frame_is_upright_and_has_no_metadata(self):
        photo(self.dir / "a.jpg", orientation=6)
        self.assertTrue(Image.open(self.dir / "a.jpg").getexif().get_ifd(GPS_IFD))
        self.ok("import", self.dir / "a.jpg", *RECORD)
        self.ok("snapshot", "v1")
        frame = Image.open(next(self.rebuild().rglob("*.jpg")))
        self.assertEqual(frame.size, (32, 64))
        self.assertGreater(min(frame.getpixel((16, 10))), 200)
        self.assertFalse(frame.getexif())
        self.assertNotIn("exif", frame.info)

    def test_record_holds_what_is_known(self):
        photo(self.dir / "a.jpg")
        self.ok("import", self.dir / "a.jpg", *RECORD, "--place-type", "gate", "--camera-angle", "hand")
        self.ok("snapshot", "before")
        original = self.record("before", "before")["originals"][0]
        self.assertEqual(original["captured_at"], "2026-01-02T03:04:05")
        self.assertEqual((original["source"], original["licence"], original["place_type"]), ("generated", "CC0", "gate"))
        self.assertIsNone(original["true_count"])

        self.ok("describe", original["sha256"][:12], "--true-count", 42)
        self.ok("snapshot", "after")
        self.assertEqual(self.record("after", "after")["originals"][0], original | {"true_count": 42})
        self.assertIsNone(self.record("before", "again")["originals"][0]["true_count"])

    def test_video_frames_skip_near_duplicates(self):
        video(self.dir / "clip.mp4", [None, None, None, 40, 40, 200, None])
        self.ok("import", self.dir / "clip.mp4", *RECORD)
        self.assertIn("1 originals, 3 frames.", self.ok("report"))
        self.ok("snapshot", "v1")
        out = self.rebuild()
        self.assertEqual(json.loads((out / "dataset.json").read_text())["originals"][0]["captured_at"][:10], "2026-01-02")
        for frame in out.rglob("*.jpg"):
            self.assertNotIn(b"123.4", frame.read_bytes())

    def test_interrupted_import_is_finished_by_the_next(self):
        photo(self.dir / "a.jpg")
        self.ok("import", self.dir / "a.jpg", *RECORD)
        next((self.dir / "store/frames").rglob("index.json")).unlink()
        next((self.dir / "store/originals").glob("*.json")).unlink()
        self.ok("import", self.dir / "a.jpg", *RECORD)
        self.assertIn("1 originals, 1 frames.", self.ok("report"))

    def test_dataset_version_rebuilds_exactly_after_more_imports(self):
        photo(self.dir / "a.jpg")
        self.ok("import", self.dir / "a.jpg", *RECORD)
        recorded = self.ok("snapshot", "v1").split()[-1]
        photo(self.dir / "b.jpg", "blue")
        self.ok("import", self.dir / "b.jpg", *RECORD)
        self.assertEqual(self.ok("rebuild", "v1", self.dir / "out").split()[-1], recorded)
        self.assertEqual(len(list((self.dir / "out").rglob("*.jpg"))), 1)
        self.assertNotEqual(self.run_tool("snapshot", "v1").returncode, 0)

    def test_rebuild_refuses_a_changed_file(self):
        photo(self.dir / "a.jpg")
        self.ok("import", self.dir / "a.jpg", *RECORD)
        self.ok("snapshot", "v1")
        next((self.dir / "store/frames").rglob("*.jpg")).write_bytes(b"changed")
        self.assertNotEqual(self.run_tool("rebuild", "v1", self.dir / "out").returncode, 0)

    def test_other_formats_are_refused_and_the_rest_still_import(self):
        photo(self.dir / "a.jpg")
        (self.dir / "fake.cr2").write_bytes((self.dir / "a.jpg").read_bytes())
        result = self.run_tool("import", self.dir / "fake.cr2", self.dir / "a.jpg", *RECORD)
        self.assertEqual(result.returncode, 1)
        self.assertIn("fake.cr2", result.stderr)
        self.assertIn("1 originals", self.ok("report"))

    def test_source_and_licence_are_required(self):
        photo(self.dir / "a.jpg")
        self.assertNotEqual(self.run_tool("import", self.dir / "a.jpg", "--source", "x").returncode, 0)


class R2StoreTest(DatasetTest):
    """The same behaviour against an S3 server, except tests that damage files on disk."""

    test_verify_notices_damaged_original = None
    test_interrupted_import_is_finished_by_the_next = None
    test_rebuild_refuses_a_changed_file = None

    @classmethod
    def setUpClass(cls):
        logging.getLogger("werkzeug").setLevel(logging.ERROR)
        cls.server = ThreadedMotoServer(port=0)
        cls.server.start()
        cls.addClassCleanup(cls.server.stop)

    def setUp(self):
        super().setUp()
        host, port = self.server.get_host_and_port()
        self.env |= {"R2_ENDPOINT": f"http://127.0.0.1:{port}", "R2_ACCESS_KEY_ID": "test", "R2_SECRET_ACCESS_KEY": "test"}
        bucket = self._testMethodName.replace("_", "-")[:60].strip("-")
        self.s3 = boto3.client(
            "s3", endpoint_url=self.env["R2_ENDPOINT"], region_name="us-east-1", aws_access_key_id="t", aws_secret_access_key="t"
        )
        self.s3.create_bucket(Bucket=bucket)
        self.store = f"r2://{bucket}"

    def test_missing_keys_are_named(self):
        del self.env["R2_SECRET_ACCESS_KEY"]
        self.assertIn("R2_SECRET_ACCESS_KEY", self.run_tool("report").stderr)


if __name__ == "__main__":
    unittest.main()
