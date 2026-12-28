#!/usr/bin/env python3
import contextlib
import functools
import http.server
import json
import os
import pathlib
import re
import shutil
import tempfile
import threading
import unittest

from PIL import Image, ImageDraw
from playwright.sync_api import expect, sync_playwright

PAGE = pathlib.Path(__file__).with_name("review_page.html")
PHONE = {"viewport": {"width": 390, "height": 844}, "has_touch": True, "is_mobile": True, "device_scale_factor": 2}
SMALL_PHONE = PHONE | {"viewport": {"width": 360, "height": 640}}
DESKTOP = {"viewport": {"width": 1280, "height": 800}}
DOUBLE_TAP = 300

FAKE_DB = """(() => {
  const stored = JSON.parse(sessionStorage.fakeDb ?? "{}");
  const watchers = [];
  const answer = ({ collection, field, value, changed }) => changed({
    metadata: { fromCache: false },
    docs: Object.entries(stored)
      .filter(([path, data]) => path.startsWith(collection + "/") && data[field] === value)
      .map(([, data]) => ({ exists: true, data: () => Object.freeze({ ...data }) })),
  });
  window.fake = { stored, refuse: false };
  const db = {
    doc: path => ({
      async set(value) {
        if (fake.refuse) throw new Error("refused");
        stored[path] = JSON.parse(JSON.stringify(value));
        sessionStorage.fakeDb = JSON.stringify(stored);
        watchers.forEach(answer);
      },
    }),
    collection: collection => ({
      where: (field, _, value) => ({
        onSnapshot(changed) {
          const watcher = { collection, field, value, changed };
          watchers.push(watcher);
          setTimeout(() => answer(watcher));
          return () => watchers.splice(watchers.indexOf(watcher), 1);
        },
      }),
    }),
  };
  window.claude = { use: async name => name === "db" ? db : null };
})()"""

SILENT_DB = "window.claude = { use: () => new Promise(() => {}) }"


class QuietHandler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


def sample(number, group, kind, label, crop, box, others=()):
    return {
        "id": f"{group[0]}{number:03}", "group": group, "kind": kind, "label": label, "frame": "frames/generated/000000000.jpg",
        "width": 3000, "height": 2000, "box": box, "crop": crop, "others": list(others), "day": "2026-01-02", "difficulty": "generated",
    }  # fmt: skip


def small_batch(allowed=1):
    pale = {"label": "sheep", "box": [420, 310, 560, 420]}
    unclear = {"label": "unclear", "box": [380, 600, 520, 690]}
    return {
        "name": "check-1", "dataset": "photos-1", "dataset_sha256": "0" * 64, "revision": "fixed-1",
        "created_at": "2026-01-05T00:00:00+00:00", "timezone": None,
        "allowed_wrong": {"positive": allowed, "negative": allowed},
        "samples": [
            sample(1, "negative", "object", "hay", [500, 500, 900, 800], [600, 600, 800, 700]),
            sample(1, "positive", "sheep", "sheep", [400, 300, 1600, 1200], [800, 600, 1200, 900], [pale, unclear]),
            sample(2, "positive", "sheep", "sheep", [0, 0, 240, 240], [0, 100, 30, 120]),
            sample(3, "positive", "sheep", "sheep", [2000, 100, 2300, 700], [2100, 200, 2200, 600]),
            sample(2, "negative", "object", "ground", [0, 1000, 3000, 2000], [100, 1100, 2900, 1900]),
            sample(3, "negative", "area", None, [1000, 1000, 1400, 1400], [1100, 1100, 1300, 1300], [pale]),
        ],
        "rows": [
            {"day": "2026-01-02", "place": "paddock", "angle": "hand", "originals": 4, "frames": 60, "sheep": 300, "other": 12},
            {"day": "2026-01-03", "place": None, "angle": None, "originals": 2, "frames": 25, "sheep": 80, "other": 3},
            {"day": "2026-01-04", "place": "gate", "angle": "gate-height", "originals": 1, "frames": 15, "sheep": 20, "other": 0},
        ],
        "split": {"2026-01-02": "train", "2026-01-03": "train", "2026-01-04": "test"},
    }  # fmt: skip


def write_bundle(directory, batch):
    (directory / "crops").mkdir(parents=True)
    shutil.copy(PAGE, directory / "index.html")
    (directory / "batch.json").write_text(json.dumps(batch))
    for item in batch["samples"]:
        x1, y1, x2, y2 = item["crop"]
        image = Image.new("RGB", (x2 - x1, y2 - y1), (92, 122, 70))
        left, top, right, bottom = (side - (x1, y1)[i % 2] for i, side in enumerate(item["box"]))
        ImageDraw.Draw(image).ellipse([left, top, right - 1, bottom - 1], fill=(225, 220, 205))
        image.thumbnail((1000, 1000))
        image.save(directory / "crops" / f"{item['id']}.jpg")


class PageTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = pathlib.Path(tmp.name)
        write_bundle(cls.root / "one-wrong-allowed", small_batch())
        write_bundle(cls.root / "none-wrong-allowed", small_batch(allowed=0))
        handler = functools.partial(QuietHandler, directory=str(cls.root))
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        cls.addClassCleanup(server.server_close)
        cls.addClassCleanup(server.shutdown)
        cls.address = f"http://127.0.0.1:{server.server_port}"
        playwright = sync_playwright().start()
        cls.addClassCleanup(playwright.stop)
        chrome = os.environ.get("CHROME")
        cls.browser = playwright.chromium.launch(**({"executable_path": chrome} if chrome else {"channel": "chrome"}))
        cls.addClassCleanup(cls.browser.close)

    def open(self, device=DESKTOP, bundle="one-wrong-allowed", script=None, view="review"):
        video = os.environ.get("REVIEW_VIDEO_DIR")
        context = self.browser.new_context(**device, **({"record_video_dir": video} if video else {}))
        self.addCleanup(context.close)
        if script:
            context.add_init_script(script)
        self.page = context.new_page()
        self.errors = []
        self.page.on("pageerror", lambda error: self.errors.append(str(error)))
        self.addCleanup(lambda: self.assertEqual(self.errors, []))
        self.page.goto(f"{self.address}/{bundle}/#{view}")
        return self.page

    def on(self, place):
        expect(self.page.locator("#status")).to_contain_text(place)
        expect(self.page.locator("#right")).to_be_enabled()
        self.page.wait_for_timeout(DOUBLE_TAP)

    def press(self, *keys):
        for key in keys:
            self.page.keyboard.press(key)

    def answer(self, *keys):
        places = [f"{group} {number} of 3" for group in ("Sheep box", "Other area") for number in (1, 2, 3)]
        for place, key in zip(places, keys):
            self.on(place)
            self.press(key)

    def stored(self):
        return self.page.evaluate("""() => Object.fromEntries(Object.entries(localStorage)
            .map(([key, value]) => [key.replace("label-review:", ""), JSON.parse(value)]))""")

    def decision(self, sample_id):
        return self.stored().get(f"decisions/check-1--{sample_id}")

    def screen_point(self, x, y):
        script = """([x, y]) => { const view = document.querySelector("#view");
            const point = new DOMPoint(x, y).matrixTransform(view.getScreenCTM()); return [point.x, point.y] }"""
        return self.page.evaluate(script, [x, y])

    def drag(self, start, end):
        self.page.mouse.move(*self.screen_point(*start))
        self.page.mouse.down()
        self.page.mouse.move(*self.screen_point(*end), steps=4)
        self.page.mouse.up()

    def assert_box(self, sample_id, expected, within):
        decision = self.decision(sample_id)
        self.assertEqual(decision["verdict"], "fixed")
        for found, side in zip(decision["box"], expected, strict=True):
            self.assertAlmostEqual(found, side, delta=within)

    def test_whole_review_by_keyboard(self):
        page = self.open()
        expect(page.get_by_text("Saved in this browser only")).to_be_visible()
        self.on("Sheep box 1 of 3")
        expect(page.locator("#question")).to_have_text("Is this box right for one sheep?")
        self.press("r")
        self.on("Sheep box 2 of 3")
        self.press("ArrowLeft")
        expect(page.locator("#status")).to_have_text("Sheep box 1 of 3: right")
        self.press("ArrowRight")
        self.on("Sheep box 2 of 3")
        self.press("w")
        self.on("Sheep box 3 of 3")
        expect(page.locator("#progress")).to_contain_text("Sheep boxes 2 of 3, 1 wrong of 1 allowed")
        self.press("r")
        self.on("Other area 1 of 3")
        expect(page.locator("#question")).to_have_text("Is this hay, not a sheep?")
        self.press("r")
        self.on("Other area 2 of 3")
        expect(page.locator("#question")).to_have_text("Is this area free of sheep?")
        self.press("r")
        self.on("Other area 3 of 3")
        expect(page.locator("#question")).to_have_text("Is any sheep here missing a box?")
        self.press("r")
        expect(page.locator("#endTitle")).to_have_text("Passed")
        page.get_by_role("button", name="Go to the dataset").click()
        expect(page.locator("#resultText")).to_contain_text("Passed")
        verdicts = {key[-4:]: value["verdict"] for key, value in self.stored().items()}
        self.assertEqual(verdicts, {"p001": "right", "p002": "wrong", "p003": "right", "n001": "right", "n002": "right", "n003": "right"})

    def test_whole_review_by_touch(self):
        page = self.open(PHONE)
        for place, button in [
            ("Sheep box 1 of 3", "Right"), ("Sheep box 2 of 3", "Right"), ("Sheep box 3 of 3", "Right"),
            ("Other area 1 of 3", "Right"), ("Other area 2 of 3", "Wrong"), ("Other area 3 of 3", "None missing"),
        ]:  # fmt: skip
            self.on(place)
            page.get_by_role("button", name=button).tap()
        expect(page.locator("#endTitle")).to_have_text("Passed")
        self.assertEqual(self.decision("n002")["verdict"], "wrong")
        self.assertEqual(self.decision("n003")["verdict"], "right")

    def test_second_tap_of_a_double_tap_does_not_answer_the_next_sample(self):
        page = self.open(PHONE)
        self.on("Sheep box 1 of 3")
        page.evaluate("() => { const right = document.querySelector('#right'); right.click(); right.click(); }")
        self.on("Sheep box 2 of 3: not checked")
        self.assertIsNone(self.decision("p002"))

    def test_dragging_gives_pixels_of_the_full_frame(self):
        for device in (DESKTOP, PHONE):
            with self.subTest(device["viewport"]):
                page = self.open(device)
                self.on("Sheep box 1 of 3")
                page.locator("#fix").click()
                self.drag((1200, 900), (1300, 960))
                self.drag((1000, 750), (950, 730))
                page.wait_for_timeout(DOUBLE_TAP)
                page.locator("#saveBox").click()
                self.on("Sheep box 2 of 3")
                self.assert_box("p001", [750, 580, 1250, 940], within=5)
                expect(page.locator("#progress")).to_contain_text("1 of 3, 1 wrong of 1 allowed")

    def test_a_tiny_box_at_the_edge_can_be_dragged_and_stays_in_the_crop(self):
        page = self.open(SMALL_PHONE)
        self.on("Sheep box 1 of 3")
        self.press("ArrowRight")
        self.on("Sheep box 2 of 3")
        page.locator("#fix").click()
        self.drag((30, 120), (60, 140))
        self.drag((120, 170), (-200, 200))
        page.wait_for_timeout(DOUBLE_TAP)
        page.locator("#saveBox").click()
        self.on("Sheep box 3 of 3")
        self.assert_box("p002", [0, 130, 60, 170], within=2)

    def test_a_corner_never_passes_the_opposite_corner(self):
        page = self.open()
        self.on("Sheep box 1 of 3")
        self.press("f")
        self.drag((800, 600), (1500, 1100))
        page.wait_for_timeout(DOUBLE_TAP)
        self.press("Enter")
        self.on("Sheep box 2 of 3")
        x1, y1, x2, y2 = self.decision("p001")["box"]
        self.assertTrue(800 <= x1 < x2 == 1200 and 600 <= y1 < y2 == 900)

    def test_fix_by_keys(self):
        page = self.open()
        self.answer("r", "r", "r")
        self.on("Other area 1 of 3")
        self.press("f")
        expect(page.locator("#saveBox")).to_be_visible()
        self.press("ArrowRight", "ArrowUp", "Shift+ArrowRight", "Shift+ArrowDown", "Shift+ArrowDown")
        page.wait_for_timeout(DOUBLE_TAP)
        self.press("Enter")
        self.on("Other area 2 of 3")
        self.assertEqual(self.decision("n001")["box"], [652, 623, 754, 677])
        self.press("f")
        page.wait_for_timeout(DOUBLE_TAP)
        self.press("Escape")
        expect(page.locator("#right")).to_be_visible()
        self.assertIsNone(self.decision("n002"))

    def test_an_unchanged_sheep_box_cannot_be_saved_as_a_fix(self):
        page = self.open()
        self.on("Sheep box 1 of 3")
        self.press("f")
        expect(page.locator("#saveBox")).to_be_disabled()
        self.press("ArrowRight")
        expect(page.locator("#saveBox")).to_be_enabled()

    def view_box(self):
        return [float(side) for side in self.page.locator("#view").get_attribute("viewBox").split()]

    def test_the_picture_opens_close_up_and_can_show_more(self):
        batch = small_batch()
        batch["samples"][1]["crop"] = [0, 0, 3000, 2000]
        write_bundle(self.root / "wide-crop", batch)
        for device in (DESKTOP, PHONE):
            with self.subTest(device["viewport"]):
                page = self.open(device, "wide-crop")
                zoom = page.locator("#zoom")
                self.on("Sheep box 1 of 3")
                self.assertEqual(self.view_box(), [400, 200, 1200, 1100])
                page.locator("#fix").click()
                expect(zoom).to_have_text(re.compile("Show more"))
                zoom.click()
                self.assertEqual(self.view_box(), [0, 0, 3000, 2000])
                self.drag((1200, 900), (2600, 1000))
                self.press("z")
                self.assertEqual(self.view_box(), [400, 200, 1200, 1100])
                self.press("z")
                page.wait_for_timeout(DOUBLE_TAP)
                page.locator("#saveBox").click()
                self.on("Sheep box 2 of 3")
                self.assert_box("p001", [800, 600, 2600, 1000], within=6)
                self.press("ArrowLeft", "z")
                self.on("Sheep box 1 of 3")
                self.assertEqual(self.view_box(), [0, 0, 3000, 2000])

    def test_holding_the_picture_or_h_hides_the_boxes(self):
        page = self.open()
        self.on("Sheep box 1 of 3")
        boxes = page.locator("#boxes")
        expect(boxes).to_be_visible()
        page.keyboard.down("h")
        expect(boxes).to_be_hidden()
        page.keyboard.up("h")
        expect(boxes).to_be_visible()
        page.mouse.move(*self.screen_point(1000, 700))
        page.mouse.down()
        expect(boxes).to_be_hidden()
        page.mouse.up()
        expect(boxes).to_be_visible()

    def test_answers_survive_a_reload(self):
        page = self.open()
        self.answer("r", "w")
        self.on("Sheep box 3 of 3")
        page.reload()
        self.on("Sheep box 3 of 3")
        expect(page.locator("#progress")).to_contain_text("Sheep boxes 2 of 3, 1 wrong of 1 allowed")

    def test_one_wrong_over_the_limit_fails(self):
        page = self.open(bundle="none-wrong-allowed")
        self.answer("r", "r", "r", "r", "w", "r")
        expect(page.locator("#endTitle")).to_have_text("Failed")
        page.get_by_role("button", name="Go to the dataset").click()
        expect(page.locator("#resultText")).to_contain_text("corrected and sampled again")
        expect(page.locator("#approve")).to_be_disabled()
        expect(page.locator("#approveText")).to_contain_text("failed")

    def test_approval_saves_the_moved_day_and_locks(self):
        page = self.open(view="dataset")
        expect(page.locator("#approve")).to_be_disabled()
        page.goto(page.url.replace("#dataset", "#review"))
        self.answer("r", "r", "r", "r", "r", "r")
        page.get_by_role("button", name="Go to the dataset").click()
        expect(page.locator("#rows")).to_contain_text("unknown")
        days = page.locator("#days")
        expect(page.locator("#testTotal")).to_have_text("Test: 1 day, 15 frames (15%), 20 sheep (5%)")
        days.get_by_role("group", name="4 January 2026").get_by_role("button", name="Train").click()
        expect(page.locator("#approve")).to_be_disabled()
        expect(page.locator("#approveText")).to_contain_text("at least one day in Test")
        days.get_by_role("group", name="3 January 2026").get_by_role("button", name="Test").click()
        page.get_by_role("button", name="Approve this dataset").click()
        expect(page.locator("#approveText")).to_contain_text("Approved on")
        expect(days.get_by_role("button", name="Train").first).to_be_disabled()
        approval = self.stored()["approvals/check-1"]
        self.assertEqual(approval["split"], {"2026-01-02": "train", "2026-01-03": "test", "2026-01-04": "train"})
        self.assertRegex(approval["decided_at"], r"^\d{4}-\d\d-\d\dT[\d:.]+Z$")
        exported = json.loads(page.locator("#exportText").input_value())
        self.assertEqual(([d["id"] for d in exported["decisions"]], exported["approval"]), (["p001", "p002", "p003", "n001", "n002", "n003"], approval))

        page.reload()
        expect(page.locator("#approveText")).to_contain_text("Approved on")
        page.get_by_role("link", name="Review").click()
        page.locator("#endBack").click()
        expect(page.locator("#status")).to_contain_text("locked")
        expect(page.locator("#wrong")).to_be_disabled()

    def test_shared_store_gets_every_document(self):
        page = self.open(script=FAKE_DB)
        self.answer("r", "r", "r", "r", "r", "r")
        expect(page.get_by_text("Saved in this browser only")).to_be_hidden()
        page.get_by_role("button", name="Go to the dataset").click()
        page.get_by_role("button", name="Approve this dataset").click()
        expect(page.locator("#approveText")).to_contain_text("Approved on")
        stored = page.evaluate("fake.stored")
        ids = ["p001", "p002", "p003", "n001", "n002", "n003"]
        self.assertEqual(set(stored), {"approvals/check-1", *(f"decisions/check-1--{i}" for i in ids)})
        decision = stored["decisions/check-1--p001"]
        self.assertEqual((decision["id"], decision["verdict"], decision["batch"]), ("p001", "right", "check-1"))
        self.assertNotIn("box", decision)
        approval = stored["approvals/check-1"]
        self.assertEqual((approval["batch"], approval["dataset"], approval["split"]), ("check-1", "photos-1", small_batch()["split"]))
        page.reload()
        expect(page.locator("#approveText")).to_contain_text("Approved on")

    def test_refused_save_is_shown_and_the_sample_stays_unchecked(self):
        page = self.open(script=FAKE_DB)
        self.on("Sheep box 1 of 3")
        page.evaluate("fake.refuse = true")
        self.press("r")
        expect(page.get_by_role("alert")).to_contain_text("Not saved: sheep box 1")
        expect(page.locator("#progress")).to_contain_text("Sheep boxes 0 of 3")
        page.evaluate("fake.refuse = false")
        page.get_by_role("button", name="Open it").click()
        self.on("Sheep box 1 of 3: not checked")
        self.press("r")
        expect(page.locator("#alert")).to_be_hidden()
        expect(page.locator("#progress")).to_contain_text("Sheep boxes 1 of 3")

    def test_nothing_can_be_answered_when_saved_answers_do_not_load(self):
        with contextlib.closing(self.open(script=SILENT_DB)) as page:
            expect(page.locator("#review")).to_be_hidden()
            expect(page.locator("#reload")).to_be_visible(timeout=12_000)
            self.press("r")
            self.assertEqual(self.stored(), {})
            page.evaluate("window.claude = undefined")
            page.locator("#reload").click()
            self.on("Sheep box 1 of 3: not checked")

    def test_small_phone_has_no_overflow_and_large_targets(self):
        page = self.open(SMALL_PHONE)
        self.on("Sheep box 1 of 3")
        size = "() => [document.documentElement.scrollWidth, document.documentElement.scrollHeight]"
        self.assertEqual(page.evaluate(size), [360, 640])
        for name in ("wrong", "fix", "right"):
            box = page.locator(f"#{name}").bounding_box()
            self.assertGreaterEqual(box["height"], 56)
            self.assertLessEqual(box["y"] + box["height"], 640)
        hint = page.locator("#hint").bounding_box()
        self.assertLessEqual(hint["y"] + hint["height"], page.locator("#back").bounding_box()["y"])
        picture = page.locator("#view").bounding_box()
        page.locator("#fix").tap()
        expect(page.locator("#saveBox")).to_be_visible()
        self.assertEqual(page.locator("#view").bounding_box(), picture)
        page.get_by_role("link", name="Dataset").tap()
        expect(page.locator("#dataset")).to_be_visible()
        self.assertEqual(page.evaluate(size)[0], 360)


if __name__ == "__main__":
    unittest.main()
