#!/usr/bin/env python3
"""Download or verify the pinned Ubuntu GIS binary packages without changing system APT."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


LOCK = Path(__file__).resolve().parents[2] / "config/linux-gis-lock.json"
KEYRING = Path("/usr/share/keyrings/ubuntu-archive-keyring.gpg")
UBUNTU_RELEASE_ARCHIVE = "https://archive.ubuntu.com/ubuntu"


def verify(directory, pin):
    expected = pin["ubuntuSnapshot"]["debSha256"]
    packages = pin["packages"]
    arch = pin["host"]["architecture"]
    allowed = {f"{name}_{version}_{kind}.deb" for name, version in packages.items() for kind in (arch, "all")}
    if len(expected) != len(packages) or not expected.keys() <= allowed:
        raise ValueError("Ubuntu snapshot archive pins differ from the GIS package set")
    if {name.split("_", 1)[0] for name in expected} != packages.keys():
        raise ValueError("Ubuntu snapshot must pin one archive per GIS package")
    paths = {path.name: path for path in directory.glob("*.deb")}
    if paths.keys() != expected.keys():
        raise ValueError("Ubuntu GIS archive inventory differs from the lock")
    for name, path in paths.items():
        if path.is_symlink() or not path.is_file():
            raise ValueError(f"Expected a regular Ubuntu package: {path}")
        with path.open("rb") as source:
            if hashlib.file_digest(source, "sha256").hexdigest() != expected[name]:
                raise ValueError(f"Ubuntu package differs from the locked SHA-256: {path}")


def download(destination, pin, use_release_archive):
    if not KEYRING.is_file():
        raise ValueError("Use Ubuntu with the system ubuntu-keyring package installed")
    snapshot = pin["ubuntuSnapshot"]
    arch = pin["host"]["architecture"]
    parent = destination.parent.resolve(strict=True)
    destination = parent / destination.name
    if destination.exists() or destination.is_symlink():
        raise ValueError("Use a fresh destination directory")
    if shutil.disk_usage(parent).free < 256 * 1024**2:
        raise ValueError("Allow 256 MiB for Ubuntu snapshot indexes, packages and reserve")
    lock = parent / (destination.name + ".lock")
    lock.touch(exist_ok=False)
    try:
        with tempfile.TemporaryDirectory(prefix=destination.name + ".partial-", dir=parent) as scratch:
            work = Path(scratch)
            for name in ("lists", "cache", "packages", "empty"):
                (work / name).mkdir()
            (work / "status").touch()
            # Use only the historical release pocket. APT still requires signed metadata and package digests.
            origin = UBUNTU_RELEASE_ARCHIVE if use_release_archive else snapshot["url"]
            validity = "" if use_release_archive else " check-valid-until=no"
            (work / "sources.list").write_text(
                f"deb [arch={arch} signed-by={KEYRING}{validity}] {origin} "
                f"{snapshot['suite']} {snapshot['component']}\n", encoding="utf-8")
            configuration = work / "apt.conf"
            # Serial HTTPS requests avoid snapshot backend failures observed with pipelining.
            configuration.write_text(f'''
Dir::Etc::parts "{work}/empty";
Dir::Etc::main "/dev/null";
Dir::Etc::sourcelist "{work}/sources.list";
Dir::Etc::sourceparts "{work}/empty";
Dir::Etc::preferences "/dev/null";
Dir::Etc::preferencesparts "{work}/empty";
Dir::State::status "{work}/status";
Dir::State::lists "{work}/lists";
Dir::Cache "{work}/cache";
APT::Architecture "{arch}";
Acquire::Languages "none";
Acquire::IndexTargets::deb::DEP-11::DefaultEnabled "false";
Acquire::IndexTargets::deb::CNF::DefaultEnabled "false";
Acquire::https::Timeout "45";
Acquire::https::Pipeline-Depth "0";
Acquire::Retries "2";
APT::Update::Error-Mode "any";
''', encoding="utf-8")
            environment = {**os.environ, "APT_CONFIG": str(configuration)}
            packages = work / "packages"
            subprocess.run(["apt-get", "update"], env=environment, cwd=packages, check=True, timeout=300)
            requirements = [f"{name}={version}" for name, version in pin["packages"].items()]
            subprocess.run(["apt-get", "download", *requirements], env=environment, cwd=packages,
                           check=True, timeout=300)
            verify(packages, pin)
            if destination.exists() or destination.is_symlink():
                raise ValueError("Ubuntu package destination appeared during recovery")
            packages.rename(destination)
    finally:
        lock.unlink()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--destination", type=Path, help="download to this fresh directory")
    mode.add_argument("--verify", type=Path, help="verify a retained download directory offline")
    parser.add_argument("--release-archive", action="store_true",
                        help="download from Canonical's normal release archive if it still contains the pins")
    args = parser.parse_args()
    if args.release_archive and args.verify is not None:
        parser.error("--release-archive applies only to --destination")
    pin = json.loads(LOCK.read_text(encoding="utf-8"))
    if args.destination is not None:
        directory = args.destination.absolute()
        download(directory, pin, args.release_archive)
    else:
        directory = args.verify
        verify(directory, pin)
    print(f"Verified the pinned Ubuntu GIS package set in {directory}")


if __name__ == "__main__":
    main()
