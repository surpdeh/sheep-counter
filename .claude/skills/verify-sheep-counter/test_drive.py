#!/usr/bin/env python3
import contextlib
import importlib.machinery
import importlib.util
import io
import json
import pathlib
import re
import shutil
import sys
import tempfile
import unittest
from unittest import mock

sys.dont_write_bytecode = True
path = str(pathlib.Path(__file__).with_name("drive"))
loader = importlib.machinery.SourceFileLoader("drive", path)
drive = importlib.util.module_from_spec(importlib.util.spec_from_loader("drive", loader))
loader.exec_module(drive)

SCREEN = """<hierarchy>
<node text="Counting point" content-desc="" resource-id="" bounds="[0,0][100,50]"/>
<node text="" content-desc="Add one" resource-id="" bounds="[100,200][300,400]"/>
</hierarchy>"""


STUCK = """<hierarchy>
<node text="Wait" content-desc="" resource-id="android:id/aerr_wait" bounds="[0,0][100,50]"/>
</hierarchy>"""


class FakePhone:
    def __init__(self, devices=("emulator-5554",), emulator=True, installed="this-build", stuck=None):
        self.devices, self.emulator, self.installed, self.stuck = devices, emulator, installed, stuck
        self.commands = []

    def __call__(self, *args, timeout=None):
        command = " ".join(args).removeprefix("shell ")
        self.commands.append(command)
        if self.stuck and command == "input tap 50 25":
            self.stuck = None
        answers = {
            r"dumpsys window .*": f"mCurrentFocus=Window{{1 u0 Application Not Responding: {self.stuck}}}",
            r"devices": "List of devices attached\n" + "".join(f"{name}\tdevice\n" for name in self.devices),
            r"getprop sys.boot_completed": "1",
            r"getprop ro.build.version.sdk": "34",
            r"getprop ro.boot.qemu": "1" if self.emulator else "",
            r"pm path .*": "package:/data/app/base.apk",
            r"sha256sum .*": f"{self.installed}  /data/app/base.apk",
            r"pidof .*": "42",
            r".*uiautomator dump.*": STUCK if self.stuck else SCREEN,
        }
        return next((text for pattern, text in answers.items() if re.fullmatch(pattern, command)), "").encode()


class DriveTest(unittest.TestCase):
    def setUp(self):
        self.folder = pathlib.Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.folder)
        (self.folder / "features").mkdir()
        for name, value in {
            "FEATURES": self.folder / "features",
            "WAIT_SECONDS": 0.1,
            "CLEAR_SECONDS": 0,
            "built_sha256": lambda: "this-build",
        }.items():
            self.patch(drive, name, value)
        self.patch(drive.shutil, "which", lambda name: name)
        self.patch(drive.subprocess, "run", mock.Mock(wraps=drive.subprocess.run))
        environment = mock.patch.dict(drive.os.environ)
        environment.start()
        self.addCleanup(environment.stop)
        drive.os.environ.pop("ANDROID_SERIAL", None)

    def patch(self, target, name, value):
        patcher = mock.patch.object(target, name, value)
        patcher.start()
        self.addCleanup(patcher.stop)

    def connect(self, **options):
        phone = FakePhone(**options)
        self.patch(drive, "adb", phone)
        return phone

    def run_drive(self, *arguments):
        output = io.StringIO()
        with mock.patch.object(sys, "argv", ["drive", *arguments]):
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                code = drive.main()
        return code, output.getvalue()

    def prove(self, block, level=2):
        (self.folder / "features/save.md").write_text(f"# Save\n\n```sh level-{level}\n{block}\n```\n")
        code, output = self.run_drive("prove", "save", "--out", str(self.folder / "out"))
        result = json.loads((self.folder / f"out/save/level-{level}/result.json").read_text())
        return code, result["status"], output

    def test_tap_goes_to_the_middle_of_the_named_node(self):
        phone = self.connect()
        self.assertEqual(self.run_drive("tap", "Add one")[0], 0)
        self.assertIn("input tap 200 300", phone.commands)

    def test_double_tap_is_one_command(self):
        phone = self.connect()
        self.assertEqual(self.run_drive("tap", "Add one", "--twice")[0], 0)
        self.assertIn("input tap 200 300; input tap 200 300", phone.commands)

    def test_missing_name_fails_and_lists_the_screen(self):
        self.connect()
        code, output = self.run_drive("wait", "Save tally")
        self.assertEqual(code, 1)
        self.assertIn("Counting point", output)

    def test_another_app_that_does_not_respond_is_told_to_wait(self):
        self.connect(stuck="com.android.launcher3")
        code, output = self.run_drive("wait", "Counting point")
        self.assertEqual(code, 0)
        self.assertIn("tapped Wait, because another app is not responding", output)

    def test_the_app_not_responding_is_a_failure(self):
        phone = self.connect(stuck=drive.PACKAGE)
        code, output = self.run_drive("wait", "Counting point")
        self.assertEqual(code, 1)
        self.assertIn("the app is not responding", output)
        self.assertNotIn("input tap 50 25", phone.commands)

    def test_doctor_rejects_another_build(self):
        self.connect(installed="old-build")
        code, output = self.run_drive("doctor")
        self.assertEqual(code, 1)
        self.assertIn("not this checkout's build", output)

    def test_two_devices_are_inconclusive_until_one_is_named(self):
        self.connect(devices=("emulator-5554", "phone"))
        self.assertEqual(self.run_drive("doctor")[0], 3)
        drive.os.environ["ANDROID_SERIAL"] = "phone"
        self.assertEqual(self.run_drive("doctor")[0], 0)

    def test_fresh_launch_never_clears_a_real_phone(self):
        for emulator, code in (False, 3), (True, 0):
            phone = self.connect(emulator=emulator)
            with mock.patch.object(drive.subprocess, "run"):
                self.assertEqual(self.run_drive("launch", "--fresh")[0], code)
            self.assertEqual(f"pm clear {drive.PACKAGE}" in phone.commands, emulator)

    def test_a_proof_passes_only_when_every_command_does(self):
        self.connect()
        self.assertEqual(self.prove("true")[:2], (0, "passed"))
        self.assertEqual(self.prove("false\ntrue")[:2], (1, "failed"))
        self.assertEqual(self.prove("exit 3")[:2], (3, "inconclusive"))

    def test_a_proof_that_hangs_is_stopped_and_fails(self):
        self.connect()
        self.patch(drive, "BLOCK_SECONDS", 0.5)
        code, status, output = self.prove("sleep 30 | cat")
        self.assertEqual((code, status), (1, "failed"))
        self.assertIn("still running after", output)

    def test_a_known_gap_is_shown_beside_the_pass(self):
        self.connect()
        code, status, output = self.prove("drive gap 'counts 0, not 2 (#12)'", level=1)
        self.assertEqual((code, status), (0, "passed"))
        self.assertIn("save level 1: passed\n    known gap: counts 0, not 2 (#12)", output)

    def test_a_proof_with_the_wrong_build_fails(self):
        self.connect(installed="old-build")
        self.assertEqual(self.prove("true")[:2], (1, "failed"))

    def test_no_device_is_inconclusive_and_runs_nothing(self):
        self.connect(devices=())
        code, status, output = self.prove("echo ran-anyway")
        self.assertEqual((code, status), (3, "inconclusive"))
        self.assertNotIn("ran-anyway", output)

    def test_level_1_needs_no_device(self):
        self.connect(devices=())
        self.assertEqual(self.prove("true", level=1)[:2], (0, "passed"))


class TranscriptTest(unittest.TestCase):
    LOG = "\n".join(f"2026-12-27T09:12:16.0992670Z {line}" for line in (
        "=== open level 2", "ok: tapped", "=== open level 2: passed", "=== save level 2", "ok: half way",
    ))

    def test_each_feature_gets_its_own_part(self):
        text, status = drive.transcript(self.LOG, "open", 2)
        self.assertEqual((text.splitlines()[1:-1], status), (["ok: tapped"], "passed"))

    def test_a_feature_that_did_not_finish_is_inconclusive(self):
        self.assertEqual(drive.transcript(self.LOG, "save", 2)[1], "inconclusive")
        self.assertEqual(drive.transcript(self.LOG, "send", 2)[1], "inconclusive")


class FeatureMapTest(unittest.TestCase):
    def test_index_names_every_feature(self):
        index = (drive.FEATURES / "README.md").read_text()
        self.assertEqual(sorted(re.findall(r"\]\(\./(.+?)\.md\)", index)), drive.all_features())

    def test_every_feature_has_the_same_shape_and_a_proof(self):
        sections = ["Sub-features", "How to get to it (user POV)", "Driving it with drive", "Gotchas"]
        for feature in drive.all_features():
            with self.subTest(feature):
                text = (drive.FEATURES / f"{feature}.md").read_text()
                self.assertEqual(re.findall(r"^## (.+)$", text, re.MULTILINE), sections)
                fences = re.findall(r"^```sh level-.*$", text, re.MULTILINE)
                self.assertEqual(len(drive.commands_by_level(feature)), len(fences))
                self.assertTrue(fences)


if __name__ == "__main__":
    unittest.main()
