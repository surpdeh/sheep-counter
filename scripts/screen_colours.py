#!/usr/bin/env python3
"""Print which synthetic box colours are on screen.

Reads the output of `adb exec-out screencap`: a 16-byte header (width, height, format,
colour space), then four bytes a pixel in the order red, green, blue, alpha.
"""

import struct
import sys

# SyntheticClip.BOX_COLOURS, for the three boxes of the default clip.
BOXES = {"red": (0xD0, 0x20, 0x20), "blue": (0x20, 0x40, 0xD0), "yellow": (0xE0, 0xD0, 0x20)}
TOLERANCE = 24
MIN_PIXELS = 500


def colours_in(raw):
    width, height, pixel_format, _ = struct.unpack_from("<4I", raw)
    if pixel_format != 1 or len(raw) != 16 + width * height * 4:
        sys.exit(f"Unexpected screenshot: {width}x{height}, format {pixel_format}, {len(raw)} bytes")
    pixels = raw[16:]
    counts = dict.fromkeys(BOXES, 0)
    for at in range(0, len(pixels), 4 * 7):
        for name, colour in BOXES.items():
            if all(abs(pixels[at + i] - colour[i]) <= TOLERANCE for i in range(3)):
                counts[name] += 7
    return [name for name, count in counts.items() if count >= MIN_PIXELS]


if __name__ == "__main__":
    print(*colours_in(sys.stdin.buffer.read()), sep="\n")
