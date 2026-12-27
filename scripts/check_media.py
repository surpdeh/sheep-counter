#!/usr/bin/env python3
"""Fail if photos, videos, model weights or archives are in git.

Files are recognised by extension and by their first bytes, so a renamed photo is
still caught. A small generated or openly licensed fixture may be listed in
scripts/media-allowlist.txt.

  check_media.py              every file in the index (tracked and staged)
  check_media.py --range A..B every file added or changed by any commit in A..B
"""

import argparse
import os
import pathlib
import subprocess
import sys

ALLOWLIST = "scripts/media-allowlist.txt"
MAX_ALLOWED_BYTES = 200_000

EXTENSIONS = {
    "photo": "jpg jpeg png gif webp bmp tif tiff heic heif avif dng cr2 raw",
    "video": "mp4 mov m4v avi mkv webm 3gp mts m2ts mpg mpeg wmv flv",
    "model weights": "tflite lite onnx pt pth ckpt pb h5 keras safetensors weights pte mlmodel bin gguf npy npz ort torchscript",
    "archive": "zip tar gz tgz 7z rar",
}
BY_EXTENSION = {f".{ext}": kind for kind, exts in EXTENSIONS.items() for ext in exts.split()}

# (offset, bytes, kind)
SIGNATURES = [
    (0, b"\xff\xd8\xff", "photo"),
    (0, b"\x89PNG\r\n\x1a\n", "photo"),
    (0, b"GIF87a", "photo"),
    (0, b"GIF89a", "photo"),
    (0, b"II*\x00", "photo"),
    (0, b"MM\x00*", "photo"),
    (8, b"WEBP", "photo"),
    (8, b"AVI ", "video"),
    (4, b"ftyp", "photo or video"),
    (0, b"\x1aE\xdf\xa3", "video"),
    (4, b"TFL3", "model weights"),
    (0, b"PK\x03\x04", "archive"),
    (0, b"\x1f\x8b", "archive"),
    (0, b"7z\xbc\xaf\x27\x1c", "archive"),
    (0, b"Rar!\x1a\x07", "archive"),
]


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True).stdout


def kind_of(path, head):
    by_name = BY_EXTENSION.get(pathlib.PurePosixPath(path).suffix.lower())
    if by_name:
        return by_name
    return next((kind for at, magic, kind in SIGNATURES if head[at : at + len(magic)] == magic), None)


def allowlist():
    """Paths that may be committed. Each line is `path  # source and licence`."""
    file = pathlib.Path(ALLOWLIST)
    if not file.exists():
        return set()
    allowed = set()
    for line in file.read_text().splitlines():
        path, _, licence = line.partition("#")
        if not path.strip():
            continue
        if not licence.strip():
            sys.exit(f"{ALLOWLIST}: {path.strip()} needs a '# source and licence' note")
        allowed.add(path.strip())
    return allowed


def candidates(commit_range):
    """Yield (path, git object name) for every file to check."""
    if commit_range is None:
        for entry in git("ls-files", "-s", "-z").split(b"\0")[:-1]:
            meta, path = entry.split(b"\t", 1)
            yield path.decode(errors="replace"), meta.split()[1].decode()
        return
    for commit in git("rev-list", commit_range).decode().split():
        changed = git("diff-tree", "-r", "-z", "-m", "--root", "--no-commit-id", "--diff-filter=d", commit)
        fields = changed.split(b"\0")[:-1]
        for meta, path in zip(fields[::2], fields[1::2]):
            yield path.decode(errors="replace"), meta.split()[3].decode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--range", dest="commit_range")
    args = parser.parse_args()

    top = git("rev-parse", "--show-toplevel").decode().strip()
    os.chdir(top)
    allowed = allowlist()
    bad = set()
    for path, blob in set(candidates(args.commit_range)):
        if git("cat-file", "-t", blob).strip() != b"blob":
            continue
        data = git("cat-file", "blob", blob)
        kind = kind_of(path, data[:16])
        if kind and not (path in allowed and len(data) <= MAX_ALLOWED_BYTES):
            bad.add(f"{path}: {kind}")

    if bad:
        print("Blocked files (see CLAUDE.md, Privacy):", *sorted(bad), sep="\n  ", file=sys.stderr)
        return 1
    print("Media check passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
