#!/usr/bin/env python3
"""Private dataset storage: import photos and videos, and record dataset versions.

The store is a private R2 bucket (r2://NAME) or a local directory. See docs/dataset.md.
"""

import argparse
import contextlib
import datetime
import hashlib
import io
import json
import os
import pathlib
import subprocess
import sys
import tempfile

import numpy as np
from PIL import Image, ImageCms, ImageOps

EXTENSIONS = {".jpg": ".jpg", ".jpeg": ".jpg", ".cr2": ".cr2", ".mp4": ".mp4"}
PLACE_TYPES = ["gate", "race", "yard", "paddock", "road"]
CAMERA_ANGLES = ["hand", "gate-height"]
DETAILS = ["source", "licence", "captured_at", "place_type", "camera_angle", "true_count"]

JPEG_QUALITY = 95
THUMB_SIZE = 32
CELL_CHANGE = 12  # grey levels, out of 255


class DatasetError(Exception):
    pass


# --- Stores. Keys are '/'-separated. put_new never replaces an existing object. ---


class LocalStore:
    def __init__(self, root):
        self.root = pathlib.Path(root)

    def put_new(self, key, path):
        """Store the file at `path` under `key`. Return False if `key` already exists."""
        with self._staged(key, pathlib.Path(path).open("rb")) as staged:
            try:
                os.link(staged, self.root / key)
            except FileExistsError:
                return False
        return True

    def replace(self, key, data):
        with self._staged(key, io.BytesIO(data)) as staged:
            os.replace(staged, self.root / key)

    def open(self, key):
        """Return a binary stream, or None if `key` does not exist."""
        try:
            return (self.root / key).open("rb")
        except FileNotFoundError:
            return None

    def keys(self, prefix):
        found = (p.relative_to(self.root).as_posix() for p in self.root.rglob("*") if p.is_file())
        return sorted(k for k in found if k.startswith(prefix))

    @contextlib.contextmanager
    def _staged(self, key, stream):
        (self.root / key).parent.mkdir(parents=True, exist_ok=True)
        staging = self.root / ".staging"
        staging.mkdir(exist_ok=True)
        with stream, tempfile.NamedTemporaryFile(dir=staging, delete=False) as out:
            for chunk in iter(lambda: stream.read(1 << 20), b""):
                out.write(chunk)
        try:
            yield out.name
        finally:
            pathlib.Path(out.name).unlink(missing_ok=True)


class R2Store:
    def __init__(self, bucket):
        import boto3
        from botocore.config import Config

        missing = [n for n in ("R2_ENDPOINT", "R2_ACCESS_KEY_ID", "R2_SECRET_ACCESS_KEY") if not os.environ.get(n)]
        if missing:
            raise DatasetError(f"r2://{bucket} needs these environment variables: {', '.join(missing)}")
        self.bucket = bucket
        self.s3 = boto3.client(
            "s3",
            endpoint_url=os.environ["R2_ENDPOINT"],
            aws_access_key_id=os.environ["R2_ACCESS_KEY_ID"],
            aws_secret_access_key=os.environ["R2_SECRET_ACCESS_KEY"],
            region_name="auto",
            config=Config(request_checksum_calculation="when_required", response_checksum_validation="when_required"),
        )

    def put_new(self, key, path):
        from botocore.exceptions import ClientError

        with open(path, "rb") as body:
            try:
                self.s3.put_object(Bucket=self.bucket, Key=key, Body=body, IfNoneMatch="*")
            except ClientError as error:
                if error.response["ResponseMetadata"]["HTTPStatusCode"] == 412:
                    return False
                raise
        return True

    def replace(self, key, data):
        self.s3.put_object(Bucket=self.bucket, Key=key, Body=data)

    def open(self, key):
        try:
            return self.s3.get_object(Bucket=self.bucket, Key=key)["Body"]
        except self.s3.exceptions.NoSuchKey:
            return None

    def keys(self, prefix):
        pages = self.s3.get_paginator("list_objects_v2").paginate(Bucket=self.bucket, Prefix=prefix)
        return sorted(o["Key"] for page in pages for o in page.get("Contents", []))


def open_store(location):
    if location.startswith("r2://"):
        return R2Store(location.removeprefix("r2://"))
    return LocalStore(location)


def put_json_new(store, key, value):
    with tempfile.NamedTemporaryFile() as file:
        file.write(to_json(value))
        file.flush()
        return store.put_new(key, file.name)


def get_json(store, key):
    stream = store.open(key)
    if stream is None:
        return None
    with contextlib.closing(stream):
        return json.loads(stream.read())


def to_json(value):
    return (json.dumps(value, indent=2, sort_keys=True) + "\n").encode()


def digest(stream, copy_to=None):
    """Return (sha256, size) of a binary stream, optionally copying it to a file."""
    sha, size = hashlib.sha256(), 0
    with contextlib.closing(stream):
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            sha.update(chunk)
            size += len(chunk)
            if copy_to:
                copy_to.write(chunk)
    return sha.hexdigest(), size


# --- Reading photos and videos ---


def check_format(path):
    """Return the stored extension. Refuse a file whose content does not match its name."""
    extension = EXTENSIONS.get(path.suffix.lower())
    head = path.open("rb").read(12)
    matches = {
        ".jpg": head.startswith(b"\xff\xd8\xff"),
        ".cr2": head[:4] == b"II*\x00" and head[8:10] == b"CR",
        ".mp4": head[4:8] == b"ftyp",
    }
    if not matches.get(extension):
        raise DatasetError(f"{path.name}: not a JPEG, Canon CR2 or MP4 file")
    return extension


def capture_date(path, extension):
    """Return the capture time as written by the camera, or None. Photos carry no time zone."""
    if extension == ".mp4":
        command = ["ffprobe", "-v", "error", "-show_entries", "format_tags=creation_time", "-of", "csv=p=0", path]
        return subprocess.run(command, check=True, capture_output=True, text=True).stdout.strip() or None
    with Image.open(path) as image:
        exif = image.getexif()
        taken = exif.get_ifd(0x8769).get(0x9003) or exif.get(0x0132)
    try:
        return datetime.datetime.strptime(taken, "%Y:%m:%d %H:%M:%S").isoformat()
    except (TypeError, ValueError):
        return None


def read_photo(path, extension):
    """Return upright sRGB pixels."""
    if extension == ".cr2":
        import rawpy

        with rawpy.imread(str(path)) as raw:
            return Image.fromarray(raw.postprocess(use_camera_wb=True))
    with Image.open(path) as image:
        profile = image.info.get("icc_profile")
        upright = ImageOps.exif_transpose(image)
        if profile:
            source = ImageCms.ImageCmsProfile(io.BytesIO(profile))
            return ImageCms.profileToProfile(upright, source, ImageCms.createProfile("sRGB"), outputMode="RGB")
        return upright.convert("RGB")


def read_video(path, every):
    """Yield (time in ms, image) every `every` seconds."""
    command = ["ffmpeg", "-v", "error", "-nostdin", "-i", path, "-an", "-vf", f"fps=1/{every}:start_time=0"]
    command += ["-f", "image2pipe", "-c:v", "ppm", "-"]
    with subprocess.Popen(command, stdout=subprocess.PIPE) as process:
        index = 0
        while process.stdout.readline() == b"P6\n":
            width, height = map(int, process.stdout.readline().split())
            process.stdout.readline()
            pixels = process.stdout.read(width * height * 3)
            yield round(index * every * 1000), Image.frombytes("RGB", (width, height), pixels)
            index += 1
    if process.returncode:
        raise DatasetError(f"{path}: ffmpeg could not read this video")


def varied(frames, min_change):
    """Drop each frame that is nearly the same as one already kept.

    The change between two frames is the share of cells in a small grey thumbnail
    that differ visibly, so one animal moving past a still camera is noticed.
    """
    kept = []
    for time_ms, image in frames:
        thumb = np.asarray(image.convert("L").resize((THUMB_SIZE, THUMB_SIZE), Image.Resampling.BOX), np.int16)
        if all((abs(thumb - other) > CELL_CHANGE).mean() >= min_change for other in kept):
            kept.append(thumb)
            yield time_ms, image


# --- Commands ---


def original_records(store):
    return [get_json(store, key) for key in store.keys("originals/") if key.endswith(".json")]


def import_file(store, path, details, every, min_change):
    extension = check_format(path)
    sha, size = digest(path.open("rb"))
    if get_json(store, f"benchmark/{sha}.json"):
        raise DatasetError("this is a benchmark clip, so it must stay out of the training data")
    key = f"originals/{sha}{extension}"
    is_new = store.put_new(key, path)
    record = {
        "sha256": sha,
        "bytes": size,
        "key": key,
        "name": path.name,
        "imported_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
        **{field: details.get(field) for field in DETAILS},
    }
    record["captured_at"] = record["captured_at"] or capture_date(path, extension)
    put_json_new(store, f"originals/{sha}.json", record)
    save_frames(store, path, extension, sha, every, min_change)
    return is_new


def save_frames(store, path, extension, sha, every, min_change):
    """Write frames/<sha>/<time in ms>.jpg, then index.json. A finished index is never redone."""
    index_key = f"frames/{sha}/index.json"
    if get_json(store, index_key):
        return
    if extension == ".mp4":
        settings = {"every_seconds": every, "min_change": min_change}
        images = varied(read_video(path, every), min_change)
    else:
        settings = {}
        images = [(0, read_photo(path, extension))]
    frames = []
    for time_ms, image in images:
        key = f"frames/{sha}/{time_ms:09d}.jpg"
        # A new image holding only pixels, so no EXIF, XMP or GPS can follow it.
        clean = Image.frombytes("RGB", image.size, image.tobytes())
        with tempfile.NamedTemporaryFile(suffix=".jpg") as file:
            clean.save(file, "JPEG", quality=JPEG_QUALITY, subsampling=0)
            file.flush()
            store.put_new(key, file.name)
        # Hash what is stored: an interrupted import may have left this frame behind.
        frame_sha, _ = digest(store.open(key))
        frames.append({"key": key, "sha256": frame_sha, "time_ms": time_ms, "width": image.width, "height": image.height})
    if not frames:
        raise DatasetError(f"{path.name}: no frames could be read")
    put_json_new(store, index_key, {"original": sha, "settings": settings, "frames": frames})


def run_import(store, args):
    details = {field: getattr(args, field) for field in DETAILS}
    failed = 0
    for path in args.files:
        try:
            is_new = import_file(store, path, details, args.every, args.min_change)
            print(f"{'stored' if is_new else 'already stored'}: {path.name}")
        except (DatasetError, OSError, subprocess.CalledProcessError) as error:
            print(f"failed: {path.name}: {error}", file=sys.stderr)
            failed += 1
    return 1 if failed else 0


def run_describe(store, args):
    changes = {field: getattr(args, field) for field in DETAILS if getattr(args, field) is not None}
    matches = [r for r in original_records(store) if r["sha256"].startswith(args.sha256)]
    if len(matches) != 1:
        raise DatasetError(f"{args.sha256} matches {len(matches)} originals, not 1")
    record = matches[0] | changes
    store.replace(f"originals/{record['sha256']}.json", to_json(record))
    print(f"updated: {record['name']}: {', '.join(changes) or 'nothing'}")


def run_report(store, args):
    records = original_records(store)
    print("| Original | Bytes | Captured | Place | Angle | Count | Frames | SHA-256 |")
    print("| --- | --- | --- | --- | --- | --- | --- | --- |")
    frame_total = 0
    for r in sorted(records, key=lambda r: r["name"]):
        index = get_json(store, f"frames/{r['sha256']}/index.json")
        frames = len(index["frames"]) if index else 0
        frame_total += frames
        cells = [r["name"], r["bytes"], r["captured_at"], r["place_type"], r["camera_angle"], r["true_count"], frames, f"`{r['sha256']}`"]
        print("|", " | ".join("unknown" if c is None else str(c) for c in cells), "|")
    print(f"\n{len(records)} originals, {frame_total} frames.")
    if args.verify:
        bad = [r["key"] for r in records if digest(store.open(r["key"]))[0] != r["sha256"]]
        if bad:
            raise DatasetError(f"stored bytes do not match their hash: {', '.join(bad)}")
        print(f"Read back all {len(records)} originals. Every hash matches.")


def run_snapshot(store, args):
    """Record every frame and label, with its hash, as one dataset version."""
    keys = [k for k in store.keys("frames/") if k.endswith(".jpg")] + store.keys("labels/")
    if not keys:
        raise DatasetError("the store has no frames or labels")
    files = []
    for key in keys:
        sha, size = digest(store.open(key))
        files.append({"key": key, "sha256": sha, "bytes": size})
    version = {"name": args.name, "files": files, "originals": original_records(store)}
    if not put_json_new(store, f"datasets/{args.name}.json", version):
        raise DatasetError(f"dataset {args.name} already exists. Versions never change, so pick a new name")
    print(f"recorded {args.name}: {len(files)} files, version hash {hashlib.sha256(to_json(version)).hexdigest()}")


def run_rebuild(store, args):
    """Download a dataset version into an empty directory and check every hash."""
    version = get_json(store, f"datasets/{args.name}.json")
    if version is None:
        raise DatasetError(f"there is no dataset {args.name}")
    if args.directory.exists() and any(args.directory.iterdir()):
        raise DatasetError(f"{args.directory} is not empty")
    for file in version["files"]:
        target = args.directory / file["key"]
        target.parent.mkdir(parents=True, exist_ok=True)
        stream = store.open(file["key"])
        if stream is None:
            raise DatasetError(f"{file['key']} is missing from the store")
        with target.open("wb") as out:
            sha, _ = digest(stream, copy_to=out)
        if sha != file["sha256"]:
            raise DatasetError(f"{file['key']} has changed since {args.name} was recorded")
    (args.directory / "dataset.json").write_bytes(to_json(version))
    print(f"rebuilt {args.name}: {len(version['files'])} files, version hash {hashlib.sha256(to_json(version)).hexdigest()}")


def positive(text):
    value = float(text)
    if not value > 0:
        raise argparse.ArgumentTypeError("must be more than 0")
    return value


def count(text):
    value = int(text)
    if value < 0:
        raise argparse.ArgumentTypeError("must be 0 or more")
    return value


def dataset_name(text):
    if not text.replace("-", "").replace(".", "").isalnum() or text.startswith("."):
        raise argparse.ArgumentTypeError("use letters, digits, '-' and '.'")
    return text


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    default = os.environ.get("SHEEP_STORE")
    parser.add_argument("--store", default=default, required=not default, help="r2://BUCKET or a directory (default: $SHEEP_STORE)")
    commands = parser.add_subparsers(required=True)

    def command(name, run, help):
        sub = commands.add_parser(name, help=help)
        sub.set_defaults(run=run)
        return sub

    def add_details(sub, required):
        sub.add_argument("--source", required=required, help="who or where the files came from")
        sub.add_argument("--licence", required=required)
        sub.add_argument("--captured-at", help="ISO date, if the file does not carry one")
        sub.add_argument("--place-type", choices=PLACE_TYPES)
        sub.add_argument("--camera-angle", choices=CAMERA_ANGLES)
        sub.add_argument("--true-count", type=count, help="number of sheep, if known")

    sub = command("import", run_import, "store originals and make clean frames")
    sub.add_argument("files", nargs="+", type=pathlib.Path)
    add_details(sub, required=True)
    sub.add_argument("--every", type=positive, default=0.5, help="seconds between video frames looked at (default 0.5)")
    sub.add_argument("--min-change", type=positive, default=0.05, help="share of the picture that must differ to keep a frame (default 0.05)")

    sub = command("describe", run_describe, "change the record of one original")
    sub.add_argument("sha256", help="the hash, or enough of its start to be unique")
    add_details(sub, required=False)

    sub = command("report", run_report, "list originals and their hashes")
    sub.add_argument("--verify", action="store_true", help="read every original back and check its hash")

    sub = command("snapshot", run_snapshot, "record a dataset version")
    sub.add_argument("name", type=dataset_name)

    sub = command("rebuild", run_rebuild, "download a dataset version and check it")
    sub.add_argument("name", type=dataset_name)
    sub.add_argument("directory", type=pathlib.Path)

    args = parser.parse_args()
    try:
        return args.run(open_store(args.store), args)
    except DatasetError as error:
        sys.exit(f"error: {error}")


if __name__ == "__main__":
    sys.exit(main())
