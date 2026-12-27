#!/usr/bin/env python3
import pathlib
import subprocess
import sys
import tempfile
import unittest

CHECK = pathlib.Path(__file__).with_name("check_media.py")
JPEG = b"\xff\xd8\xff\xe0\x00\x10JFIF\x00" + b"\x00" * 32


class CheckMediaTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = pathlib.Path(tmp.name)
        self.git("init", "-q")
        self.commit("README.md", b"hello\n")

    def git(self, *args):
        identity = ["-c", "user.name=t", "-c", "user.email=t@example.com"]
        return subprocess.run(["git", *identity, *args], cwd=self.repo, check=True, capture_output=True, text=True).stdout

    def add(self, name, data):
        path = self.repo / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        self.git("add", "-f", name)

    def commit(self, name, data):
        self.add(name, data)
        self.git("commit", "-qm", name)

    def check(self, *args):
        return subprocess.run([sys.executable, str(CHECK), *args], cwd=self.repo, capture_output=True, text=True)

    def test_clean_repo_passes(self):
        self.assertEqual(self.check().returncode, 0)

    def test_staged_jpeg_is_rejected(self):
        self.add("test.jpg", JPEG)
        result = self.check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("test.jpg: photo", result.stderr)

    def test_renamed_jpeg_is_rejected(self):
        self.add("notes.txt", JPEG)
        self.assertEqual(self.check().returncode, 1)

    def test_video_and_weights_are_rejected_by_extension(self):
        self.add("clip.MP4", b"x")
        self.add("model.tflite", b"x")
        result = self.check()
        self.assertIn("clip.MP4: video", result.stderr)
        self.assertIn("model.tflite: model weights", result.stderr)

    def test_zip_under_another_name_is_rejected(self):
        self.add("checkpoint.dat", b"PK\x03\x04" + b"\x00" * 32)
        result = self.check()
        self.assertIn("checkpoint.dat: archive", result.stderr)

    def test_jpeg_added_then_removed_is_found_in_the_range(self):
        base = self.git("rev-parse", "HEAD").strip()
        self.commit("test.jpg", JPEG)
        self.git("rm", "-q", "test.jpg")
        self.git("commit", "-qm", "remove")
        self.assertEqual(self.check().returncode, 0)
        self.assertEqual(self.check("--range", f"{base}..HEAD").returncode, 1)

    def test_allowlisted_fixture_passes(self):
        self.add("fixtures/dot.jpg", JPEG)
        self.add("scripts/media-allowlist.txt", b"fixtures/dot.jpg  # generated, CC0\n")
        self.assertEqual(self.check().returncode, 0)

    def test_allowlisted_but_large_file_is_rejected(self):
        self.add("fixtures/big.jpg", JPEG + b"\x00" * 200_000)
        self.add("scripts/media-allowlist.txt", b"fixtures/big.jpg  # generated, CC0\n")
        self.assertEqual(self.check().returncode, 1)


if __name__ == "__main__":
    unittest.main()
