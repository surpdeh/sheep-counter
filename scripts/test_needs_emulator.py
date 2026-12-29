#!/usr/bin/env python3
import os
import pathlib
import subprocess
import tempfile
import unittest
from unittest import mock

import needs_emulator


class NeedsEmulatorTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = pathlib.Path(folder.name)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(self.root)
        self.git("init", "-q", "-b", "main")
        self.commit("app/Main.kt")
        self.results = {}
        api = mock.patch.object(needs_emulator, "api", self.api)
        api.start()
        self.addCleanup(api.stop)

    def git(self, *args):
        identity = ["-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false"]
        return subprocess.run(["git", *identity, *args], check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, *paths, text="x"):
        for path in paths:
            file = self.root / path
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(text)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "change")
        return self.git("rev-parse", "HEAD")

    def api(self, path):
        if "/workflows/" in path:
            commit = path.partition("head_sha=")[2].partition("&")[0]
            return {"workflow_runs": [{"id": commit}] if commit in self.results else []}
        return {"jobs": [{"name": "emulator", "conclusion": self.results[path.split("/runs/")[1].split("/")[0]]}]}

    def is_needed(self, base="HEAD^1"):
        return needs_emulator.decide(base, "HEAD", "owner/repo")[0]

    def merge_a_pull_request(self, path="app/Main.kt", main_moves=False):
        self.git("checkout", "-q", "-b", "feature")
        tested = self.commit(path, text="feature")
        self.git("checkout", "-q", "main")
        if main_moves:
            self.commit("app/Other.kt")
        self.git("merge", "-q", "--no-ff", "-m", "merge", "feature")
        return tested

    def test_only_files_that_the_app_never_uses_are_skipped(self):
        for path, needed in {
            "docs/replay.md": False,
            "README.md": False,
            "backend/feedback/src/index.ts": False,
            "scripts/test_review_page.py": False,
            "app/src/main/Screen.kt": True,
            "scripts/replay-on-device.sh": True,
            "scripts/needs_emulator.py": True,
            ".claude/skills/verify-sheep-counter/features/camera.md": True,
            ".github/workflows/build.yml": True,
            "new-module/build.gradle.kts": True,
        }.items():
            with self.subTest(path):
                self.commit(path, text=path)
                self.assertEqual(self.is_needed(), needed)

    def test_one_related_file_among_others_is_enough(self):
        self.commit("docs/a.md", "app/B.kt")
        self.assertTrue(self.is_needed())

    def test_a_file_moved_out_of_the_app_is_related(self):
        (self.root / "docs").mkdir()
        self.git("mv", "app/Main.kt", "docs/Main.kt")
        self.git("commit", "-q", "-m", "move")
        self.assertTrue(self.is_needed())

    def test_a_merge_of_tested_files_is_skipped(self):
        tested = self.merge_a_pull_request()
        self.assertTrue(self.is_needed())
        for result, needed in ("failure", True), ("skipped", True), ("success", False):
            self.results[tested] = result
            self.assertEqual(self.is_needed(), needed, result)

    def test_a_merge_into_a_main_that_moved_on_is_tested(self):
        self.results[self.merge_a_pull_request(main_moves=True)] = "success"
        self.assertTrue(self.is_needed())

    def test_a_push_of_more_than_the_merge_is_tested(self):
        before = self.git("rev-parse", "HEAD")
        self.commit("app/Direct.kt")
        self.results[self.merge_a_pull_request()] = "success"
        self.assertTrue(self.is_needed(before))

    def test_a_merge_that_changes_the_workflow_is_tested(self):
        self.results[self.merge_a_pull_request(".github/workflows/build.yml")] = "success"
        self.assertTrue(self.is_needed())

    def test_an_error_means_needed(self):
        self.assertTrue(self.is_needed("0" * 40))
        self.merge_a_pull_request()
        with mock.patch.object(needs_emulator, "api", side_effect=subprocess.CalledProcessError(1, "gh")):
            self.assertTrue(self.is_needed())


if __name__ == "__main__":
    unittest.main()
