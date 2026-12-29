#!/usr/bin/env python3
import json
import pathlib
import tempfile
import unittest

from pr_report import report

PASSED = {"BUILD_RESULT": "success", "EMULATOR_RESULT": "success", "COMMIT": "abcdef1234"}


def results(*cases):
    directory = tempfile.TemporaryDirectory()
    nested = pathlib.Path(directory.name, "module", "test-results")
    nested.mkdir(parents=True)
    (nested / "TEST-a.xml").write_text(f"<testsuite>{''.join(cases)}</testsuite>")
    return directory


class ReportTest(unittest.TestCase):
    def test_passing_run(self):
        with results('<testcase classname="a.B" name="works"/>') as directory:
            text = report(directory, {**PASSED, "APK_URL": "https://example/apk"})
        self.assertIn("CI passed for abcdef1", text)
        self.assertIn("1 tests ran, 0 failed.", text)
        self.assertIn("[Debug APK](https://example/apk)", text)
        self.assertNotIn("Screenshot", text)

    def test_each_feature_has_one_row(self):
        with results() as directory:
            for level, status in (1, "passed"), (2, "inconclusive"):
                folder = pathlib.Path(directory, f"verification-level-{level}", "save", f"level-{level}")
                folder.mkdir(parents=True)
                (folder / "result.json").write_text(json.dumps({"feature": "save", "level": level, "status": status, "known_gaps": ["x"] * (level == 1)}))
            text = report(directory, PASSED)
        self.assertIn("| `save` | passed, 1 known gap | inconclusive |", text)

    def test_failed_test_is_named(self):
        with results(
            '<testcase classname="a.B" name="breaks"><failure message="no"/></testcase>',
            '<testcase classname="a.B" name="crashes"><error message="no"/></testcase>',
            '<testcase classname="a.B" name="ignored"><skipped/></testcase>',
        ) as directory:
            text = report(directory, {**PASSED, "BUILD_RESULT": "failure"})
        self.assertIn("CI failed", text)
        self.assertIn("2 tests ran, 2 failed.", text)
        self.assertIn("- `a.B.breaks`", text)
        self.assertIn("- `a.B.crashes`", text)

    def test_failure_without_a_failed_test(self):
        with results() as directory:
            text = report(directory, {**PASSED, "EMULATOR_RESULT": "failure"})
        self.assertIn("CI failed", text)
        self.assertIn("look at the run log", text)

    def test_skipped_emulator_is_explained_and_passes(self):
        with results() as directory:
            text = report(directory, {**PASSED, "EMULATOR_RESULT": "skipped", "EMULATOR_REASON": "only docs changed"})
        self.assertIn("CI passed", text)
        self.assertIn("| Emulator tests | skipped, because only docs changed |", text)

    def test_partial_result_file_is_skipped(self):
        with results('<testcase classname="a.B" name="works"/>') as directory:
            pathlib.Path(directory, "partial.xml").write_text("")
            text = report(directory, PASSED)
        self.assertIn("1 tests ran, 0 failed.", text)


if __name__ == "__main__":
    unittest.main()
