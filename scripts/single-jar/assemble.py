#!/usr/bin/env python3
"""Wrap an exact producer distribution in a self-extracting Java 25 JAR."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile
import zipfile


SOURCE_DIR = Path(__file__).resolve().parent
PLATFORMS = {"windows-x86_64", "linux-x86_64", "linux-aarch64", "macos-universal"}
MAIN_JAR = "planetiler-rbt.jar"
INVENTORY = "distribution.json"
INDEX = "META-INF/rbt-bundle.index"
MAIN_CLASS = "RbtSingleJar"
MAX_METADATA = 4 * 1024**2
MAX_FILES = 20_000
MAX_BYTES = 8 * 1024**3
SEGMENT = re.compile(r"[A-Za-z0-9._+@~-]{1,120}")
DEVICE = re.compile(r"(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?")
SHA256 = re.compile(r"[a-f0-9]{64}")


def portable(path):
    return isinstance(path, str) and len(path) <= 480 and all(
        SEGMENT.fullmatch(part) and not part.endswith(".") and not DEVICE.fullmatch(part)
        for part in path.split("/")
    )


def regular(path, directory=False):
    attrs = path.lstat()
    expected = stat.S_ISDIR if directory else stat.S_ISREG
    if not expected(attrs.st_mode) or getattr(attrs, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        raise ValueError(f"Distribution file tree contains a link or unsupported entry: {path}")
    return attrs


def raise_walk_error(error):
    raise error


def verified_spec(root):
    distribution = root / INVENTORY
    if regular(distribution).st_size > MAX_METADATA:
        raise ValueError("Distribution manifest exceeds the metadata limit")
    raw = distribution.read_bytes()
    manifest = json.loads(raw.decode("utf-8-sig"))
    platform = manifest["platform"]
    if manifest["schema"] != "bst.java-rbt-distribution/v1" or platform not in PLATFORMS or manifest["entrypoint"] != MAIN_JAR:
        raise ValueError("Supported standalone producer distribution required")
    if platform == "macos-universal":
        runtime = manifest.get("runtime", {})
        if (not isinstance(runtime, dict) or runtime.get("profile") != "macos-regional-candidate" or runtime.get("nativeQualification") != "pending"
                or runtime.get("minimumMacOSMajor") != 26 or sorted(runtime.get("architectures", [])) != ["aarch64", "x86_64"]
                or runtime.get("nativeGis") is not False or runtime.get("nativeGeometry") is not False):
            raise ValueError("Expected the macOS 26+ universal regional qualification candidate")
    entries = manifest["files"]
    if not isinstance(entries, list) or not 1 <= len(entries) < MAX_FILES:
        raise ValueError("Distribution file count exceeds the inventory bounds")
    files = {INVENTORY: (len(raw), hashlib.sha256(raw).hexdigest())}
    paths_by_case = {INVENTORY: INVENTORY}
    directories = set()
    for row in entries:
        path, count, checksum = (row["path"], row["bytes"], row["sha256"])
        if (not portable(path) or path in files or type(count) is not int
                or not 0 <= count <= MAX_BYTES or not isinstance(checksum, str) or not SHA256.fullmatch(checksum)):
            raise ValueError(f"Invalid or duplicate distribution file pin: {path}")
        files[path] = (count, checksum)
        for component in (path, *Path(path).parents):
            name = Path(component).as_posix()
            if name == ".":
                continue
            if paths_by_case.setdefault(name.casefold(), name) != name:
                raise ValueError(f"Case-conflicting bundle path: {name}")
            if name != path:
                directories.add(name)
    if MAIN_JAR not in files or directories.intersection(files) or sum(size for size, _ in files.values()) > MAX_BYTES:
        raise ValueError("Invalid producer file layout or excessive distribution size")
    actual = set()
    for current, dirs, names in os.walk(root, onerror=raise_walk_error):
        base = Path(current)
        for name in dirs:
            regular(base / name, directory=True)
        for name in names:
            path = base / name
            attrs = regular(path)
            rel = path.relative_to(root).as_posix()
            if rel not in files or files[rel][0] != attrs.st_size:
                raise ValueError(f"Unlisted file or unexpected file size: {path}")
            actual.add(rel)
    if actual != files.keys():
        raise ValueError("Distribution manifest does not describe the complete file tree")
    return platform, files


def zip_entry(name):
    info = zipfile.ZipInfo(name)
    info.create_system = 3
    info.compress_type = zipfile.ZIP_DEFLATED
    return info


def copy_verified(archive, source, relative, count, checksum):
    info = zip_entry("payload/" + relative)
    info.file_size = count
    digest = hashlib.sha256()
    total = 0
    with source.open("rb") as data, archive.open(info, "w", force_zip64=True) as entry:
        while chunk := data.read(1024**2):
            total += len(chunk)
            if total > count:
                raise ValueError(f"Distribution file grew while packaging: {source}")
            digest.update(chunk)
            entry.write(chunk)
    if total != count or digest.hexdigest() != checksum:
        raise ValueError(f"Distribution file differs from its manifest: {source}")


def assemble(root, output, javac):
    platform, files = verified_spec(root)
    rows = (f"{count}\t{checksum}\t{path}" for path, (count, checksum) in sorted(files.items()))
    index = "\n".join(("rbt-bundle/v1", platform, *rows, "")).encode("ascii")
    if len(index) > MAX_METADATA:
        raise ValueError("Bundle file index exceeds the metadata limit")
    with tempfile.TemporaryDirectory(prefix=output.name + ".partial-", dir=output.parent) as temp:
        scratch = Path(temp)
        classes = scratch / "classes"
        classes.mkdir()
        subprocess.run([javac, "--release", "25", "-d", str(classes), str(SOURCE_DIR / f"{MAIN_CLASS}.java")], check=True)
        jar = scratch / "wrapper.jar"
        with zipfile.ZipFile(jar, "x") as archive:
            archive.writestr(zip_entry("META-INF/MANIFEST.MF"), f"Manifest-Version: 1.0\r\nMain-Class: {MAIN_CLASS}\r\n\r\n")
            for class_file in sorted(classes.glob("*.class")):
                archive.writestr(zip_entry(class_file.name), class_file.read_bytes())
            archive.writestr(zip_entry(INDEX), index)
            for path, (count, checksum) in sorted(files.items()):
                copy_verified(archive, root / path, path, count, checksum)
        with jar.open("rb") as data:
            checksum = hashlib.file_digest(data, "sha256").hexdigest()
        os.link(jar, output)
    print(f"{platform} {checksum} {output}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--distribution", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--javac", default="javac", help="Java 25 compiler executable")
    args = parser.parse_args()
    try:
        root = args.distribution.absolute()
        if root.resolve(strict=True) != root:
            raise ValueError("Use the physical source distribution directory")
        regular(root, directory=True)
        target = args.output.absolute()
        if target.suffix.lower() != ".jar" or target.exists() or target.is_symlink() or target.is_relative_to(root):
            raise ValueError("Use a new .jar output outside the distribution directory")
        if target.parent.resolve(strict=True) != target.parent:
            raise ValueError("Use a physical output directory")
        assemble(root, target, args.javac)
    except (OSError, ValueError, KeyError, TypeError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
