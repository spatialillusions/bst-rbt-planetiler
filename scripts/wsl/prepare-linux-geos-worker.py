#!/usr/bin/env python3
"""Verify and stage the pinned GEOS worker libraries and license from a local conda archive."""

import argparse
from compression import zstd
import hashlib
import io
import json
from pathlib import Path
import tarfile
import tempfile
import zipfile


LOCK = Path(__file__).resolve().parents[2] / "config/linux-geos-worker.json"


def member(archive, stream, path, sha256):
    with tarfile.open(fileobj=io.BytesIO(zstd.decompress(archive.read(stream)))) as pack:
        entry = pack.getmember(path)
        if not entry.isfile():
            raise ValueError(f"Expected regular conda member {path}")
        payload = pack.extractfile(entry).read()
    if hashlib.sha256(payload).hexdigest() != sha256:
        raise ValueError(f"Pinned GEOS member differs: {path}")
    return payload


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--archive", required=True, type=Path)
    parser.add_argument("--output-directory", required=True, type=Path)
    args = parser.parse_args()
    pin = json.loads(LOCK.read_bytes())
    bundle = pin["distribution"]
    with args.archive.open("rb") as source:
        if args.archive.stat().st_size != bundle["bytes"] or hashlib.file_digest(source, "sha256").hexdigest() != bundle["sha256"]:
            raise ValueError("Pinned GEOS archive differs")
    output = args.output_directory.absolute()
    if output.exists() or output.is_symlink() or output.parent.resolve(strict=True) != output.parent:
        raise ValueError("Use a fresh GEOS output directory under an existing physical parent")
    package_name = bundle["archive"].removesuffix(".conda")
    with tempfile.TemporaryDirectory(prefix=output.name + ".partial-", dir=output.parent) as scratch:
        staged = Path(scratch) / "worker"
        staged.mkdir()
        with zipfile.ZipFile(args.archive) as source:
            for key in ("library", "coreLibrary"):
                name = pin[key]
                raw = member(source, f"pkg-{package_name}.tar.zst", "lib/" + name, pin[key + "Sha256"])
                (staged / name).write_bytes(raw)
            license_text = member(source, f"info-{package_name}.tar.zst", "info/licenses/COPYING", bundle["licenseSha256"])
            (staged / "COPYING").write_bytes(license_text)
        (staged / "geos-worker.json").write_bytes(LOCK.read_bytes())
        if output.exists() or output.is_symlink():
            raise ValueError("GEOS destination appeared while staging")
        staged.rename(output)
    print(output / "geos-worker.json")


if __name__ == "__main__":
    main()
