#!/usr/bin/env python3
"""Redraw the reference picture and list what the desktop models find in it.

Phone tests compare their own detections with this list. It needs `pip install ultralytics scikit-image`,
and yolo26s.pt and yolo26n.pt, which Ultralytics downloads into the current folder.

  desktop-reference.py [output folder]
"""

import pathlib
import sys

import skimage.data
from PIL import Image
from ultralytics import YOLO

out = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "testing/src/main/resources/reference")

picture = Image.new("RGB", (1280, 960), (235, 235, 228))
for name, size, corner in (
    ("astronaut", (600, 600), (30, 40)),
    ("chelsea", (600, 400), (660, 30)),
    ("coffee", (600, 400), (660, 520)),
):
    picture.paste(Image.fromarray(getattr(skimage.data, name)()).convert("RGB").resize(size), corner)
path = out / "picture.jpg"
picture.save(path, quality=80)

for model in "yolo26s", "yolo26n":
    # The phone's models keep the head that needs overlapping boxes removed, so use the same head here.
    result = YOLO(f"{model}.pt").predict(path, imgsz=640, rect=False, nms=True, conf=0.25, iou=0.5, agnostic_nms=True)[0]
    lines = ["label,confidence,left,top,right,bottom"]
    for box in result.boxes:
        edges = box.xyxyn[0].tolist()
        lines.append(",".join([result.names[int(box.cls)], *(f"{value:.4f}" for value in (float(box.conf), *edges))]))
    (out / f"{model}.csv").write_text("\n".join(lines) + "\n")
