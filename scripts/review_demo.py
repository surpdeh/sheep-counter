#!/usr/bin/env python3
"""Record a whole label review on openly licensed photos, from the first sample to the training files.

Four photos from Open Images are stored with three of their sheep boxes spoiled. The review page is then
worked through twice: by thumb on a phone, where the labels fail, and by keyboard once they are corrected.
Training files are asked for at each step. Needs `pip install playwright` and Chrome. CHROME names another
Chromium binary.
"""

import argparse
import functools
import hashlib
import http.server
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import threading
import urllib.request

from playwright.sync_api import expect, sync_playwright

from labels import iou

SCRIPTS = pathlib.Path(__file__).parent
SOURCE = "https://open-images-dataset.s3.amazonaws.com/validation/{}.jpg"
CREDIT = """The photos are from Open Images and are licensed CC BY 2.0
(https://creativecommons.org/licenses/by/2.0/). They are shown cropped, with boxes drawn on them.
The boxes are from Open Images, licensed CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/).

"""
SPOILED = 0.4
SAME_BOX = 0.8
PHONE = {"viewport": {"width": 390, "height": 844}, "has_touch": True, "is_mobile": True}
DESKTOP = {"viewport": {"width": 1280, "height": 800}}

PHOTOS = [
    {
        "id": "dc979cc4b88ae026",
        "sha256": "0ea28006e1277220a4e5e7044f5ac797cb5e6a9ffa1033519bf9789850f46c72",
        "credit": '"Sheep" by ricardo, https://www.flickr.com/photos/ricardo/8113192354',
        "day": "2026-01-01",
        "place": "paddock",
        "spoiled": 9,
        "sheep": [
            [0, 994, 200, 1412], [181, 769, 225, 819], [300, 581, 406, 656], [375, 694, 500, 750], [681, 712, 875, 862],
            [700, 631, 738, 681], [856, 1369, 1538, 1875], [1294, 862, 1350, 906], [1638, 887, 1850, 969], [1706, 1475, 2500, 2675],
            [1862, 719, 1912, 775], [1906, 769, 2150, 1006], [1944, 731, 2025, 788], [2500, 844, 2562, 913], [2644, 1094, 3294, 1462],
            [2700, 894, 2769, 944],
        ],
    },
    {
        "id": "560895c0379efcd1",
        "sha256": "e6f227783599121434d6c31a40122b65c9c9275a9fc3dc53363fbb7afb111821",
        "credit": '"Lambing in Ickworth Park 2014" by Dave Catchpole, https://www.flickr.com/photos/yaketyyakyak/13042791755',
        "day": "2026-01-02",
        "place": "paddock",
        "spoiled": 5,
        "sheep": [
            [94, 0, 231, 83], [181, 83, 495, 255], [222, 0, 279, 48], [240, 369, 483, 479], [267, 0, 372, 42],
            [276, 183, 736, 465], [594, 352, 784, 449],
        ],
    },
    {
        "id": "edca6e493d4d80d1",
        "sha256": "f71bcb44ea2f0d72961ff472f5e9d5d62d5467a59e2b8312487d7a237bfbdc1c",
        "credit": '"sheep breeding at 2100m" by Oliver Kurmis, https://www.flickr.com/photos/kurmis/154991380',
        "day": "2026-01-02",
        "place": "road",
        "spoiled": None,
        "sheep": [[221, 179, 581, 523], [253, 227, 814, 658]],
    },
    {
        "id": "e6cb3db8bffb3251",
        "sha256": "ef0f6b70dbdc975040ddf507646b9e13f7c4403c1709fc38949abcf9c0057d70",
        "credit": '"Lake District Sheep" by Alexander Baxevanis, https://www.flickr.com/photos/futureshape/4422661791',
        "day": "2026-01-03",
        "place": "paddock",
        "spoiled": 0,
        "sheep": [[293, 193, 828, 628]],
    },
]  # fmt: skip


class Demo:
    def __init__(self, work, out):
        self.work, self.out = work, out
        self.log = []
        self.truth = {}

    def tool(self, script, *args, refused=False):
        command = [sys.executable, str(SCRIPTS / script), "--store", str(self.work / "store"), *map(str, args)]
        result = subprocess.run(command, capture_output=True, text=True)
        shown = " ".join([script, *map(str, args)]).replace(f"{self.work}/", "")
        self.log.append(f"$ {shown}\n{(result.stdout + result.stderr).strip()}\n[exit {result.returncode}]\n")
        print(self.log[-1], flush=True)
        if (result.returncode != 0) != refused:
            sys.exit(f"expected this to be {'refused' if refused else 'accepted'}")

    def store_photos(self):
        for photo in PHOTOS:
            with urllib.request.urlopen(SOURCE.format(photo["id"]), timeout=60) as answer:
                data = answer.read()
            if hashlib.sha256(data).hexdigest() != photo["sha256"]:
                sys.exit(f"{photo['id']} is not the photo that was chosen")
            path = self.work / f"{photo['id']}.jpg"
            path.write_bytes(data)
            details = ["--source", "Open Images", "--licence", "CC BY 2.0", "--captured-at", photo["day"]]
            self.tool("dataset.py", "import", path, *details, "--place-type", photo["place"], "--camera-angle", "hand")
            self.write_labels(photo)
        self.tool("labels.py", "put", "first", self.work / "first")

    def write_labels(self, photo):
        index = json.loads((self.work / "store/frames" / photo["sha256"] / "index.json").read_text())
        frame = index["frames"][0]
        self.truth[frame["key"]] = photo["sheep"]
        boxes = [list(box) for box in photo["sheep"]]
        if photo["spoiled"] is not None:
            box = boxes[photo["spoiled"]]
            box[2] = round(box[2] - SPOILED * (box[2] - box[0]))
        made_by = {"kind": "person", "name": "Open Images"}
        labels = {
            "frame": frame["key"],
            **{field: frame[field] for field in ("sha256", "width", "height")},
            "guide": None,
            "boxes": [{"label": "sheep", "box": box, "made_by": made_by} for box in boxes],
        }
        path = self.work / "first" / photo["sha256"] / "000000000.json"
        path.parent.mkdir(parents=True)
        path.write_text(json.dumps(labels))

    def review(self, browser, name, device, move):
        directory = self.work / f"page-{name}"
        self.tool("review.py", "page", name, directory)
        batch = json.loads((directory / "batch.json").read_text())
        samples = [s for group in ("positive", "negative") for s in batch["samples"] if s["group"] == group]
        handler = functools.partial(QuietHandler, directory=str(directory))
        with http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
            threading.Thread(target=server.serve_forever, daemon=True).start()
            context = browser.new_context(**device, record_video_dir=self.work, record_video_size=device["viewport"])
            page = context.new_page()
            page.goto(f"http://127.0.0.1:{server.server_port}/#review")
            for number, sample in enumerate(samples):
                self.answer(page, sample, move, pause=1200 if number < 3 else 300)
            expect(page.locator("#endTitle")).to_be_visible()
            page.wait_for_timeout(1500)
            page.locator("#endNext").click()
            page.wait_for_timeout(1500)
            if page.locator("#approve").is_enabled():
                page.locator("#approve").click()
                expect(page.locator("#approveText")).to_contain_text("Approved on")
                page.wait_for_timeout(1500)
            page.screenshot(path=self.out / f"{name}-dataset.png", full_page=True)
            answers = self.work / f"{name}.json"
            answers.write_text(page.locator("#exportText").input_value())
            context.close()
            page.video.save_as(self.out / f"{name}.webm")
            server.shutdown()
        return answers

    def answer(self, page, sample, move, pause):
        expect(page.locator("#right")).to_be_enabled()
        page.wait_for_timeout(pause)
        true = max(self.truth[sample["frame"]], key=lambda box: iou(box, sample["box"]))
        if sample["group"] == "negative" or iou(true, sample["box"]) >= SAME_BOX:
            move(page, "R", "#right")
            return
        page.screenshot(path=self.out / f"{sample['id']}-before.png")
        move(page, "F", "#fix")
        for box, start, end in ((sample["box"], (0, 1), (0, 1)), (sample["box"], (2, 3), (2, 3))):
            drag(page, [box[i] for i in start], [true[i] for i in end])
        page.wait_for_timeout(1000)
        page.screenshot(path=self.out / f"{sample['id']}-fixed.png")
        move(page, "Enter", "#saveBox")


class QuietHandler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


def by_thumb(page, key, button):
    page.locator(button).tap()


def by_key(page, key, button):
    page.keyboard.press(key)


def drag(page, start, end):
    script = """([x, y]) => { const view = document.querySelector("#view");
        const point = new DOMPoint(x, y).matrixTransform(view.getScreenCTM()); return [point.x, point.y] }"""
    page.mouse.move(*page.evaluate(script, start))
    page.mouse.down()
    page.mouse.move(*page.evaluate(script, end), steps=20)
    page.mouse.up()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("directory", type=pathlib.Path, help="where the recordings and the log go")
    out = parser.parse_args().directory
    out.mkdir(parents=True, exist_ok=True)
    chrome = os.environ.get("CHROME")
    with tempfile.TemporaryDirectory() as tmp, sync_playwright() as playwright:
        demo = Demo(pathlib.Path(tmp), out)
        browser = playwright.chromium.launch(**({"executable_path": chrome} if chrome else {"channel": "chrome"}))
        demo.store_photos()
        demo.tool("dataset.py", "snapshot", "demo-1")
        demo.tool("review.py", "sample", "phone", "--version", "demo-1", "--revision", "first")
        demo.tool("review.py", "training", "phone", demo.work / "training", refused=True)
        answers = demo.review(browser, "phone", PHONE, by_thumb)
        demo.tool("review.py", "record", "phone", answers, "--reviewer", "Demo")
        demo.tool("review.py", "training", "phone", demo.work / "training", refused=True)
        demo.tool("review.py", "correct", "phone", demo.work / "second")
        demo.tool("labels.py", "put", "second", demo.work / "second")
        demo.tool("dataset.py", "snapshot", "demo-2")
        demo.tool("review.py", "sample", "again", "--version", "demo-2", "--revision", "first", refused=True)
        demo.tool("review.py", "sample", "keyboard", "--version", "demo-2", "--revision", "second")
        answers = demo.review(browser, "keyboard", DESKTOP, by_key)
        demo.tool("review.py", "record", "keyboard", answers, "--reviewer", "Demo")
        demo.tool("review.py", "training", "keyboard", demo.work / "training")
        browser.close()
    (out / "commands.txt").write_text("\n".join(demo.log))
    (out / "CREDITS.txt").write_text(CREDIT + "\n".join(photo["credit"] for photo in PHOTOS) + "\n")


if __name__ == "__main__":
    main()
