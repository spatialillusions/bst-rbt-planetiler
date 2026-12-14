#!/usr/bin/env python3
"""Assemble the bounded source companion for the pinned Linux DuckDB Spatial extension."""

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import tarfile
import tempfile
from time import monotonic
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
import zipfile


ROOT = Path(__file__).resolve().parents[2]
MAX_INPUT = 64 * 1024**2
MAX_TOTAL = 224 * 1024**2
RESERVE = 512 * 1024**2
CHUNK = 1024**2
OFFICIAL_HOSTS = {"codeload.github.com", "raw.githubusercontent.com", "sqlite.org", "www.sqlite.org"}
SOURCE_LOCK = ROOT / "config/linux-spatial-source-companion.json"
GIS_LOCK = ROOT / "config/linux-gis-lock.json"


def json_bytes(value):
    return (json.dumps(value, indent=2, sort_keys=True) + "\n").encode()


def archive_path(name):
    path = PurePosixPath(name)
    if (not re.fullmatch(r"[A-Za-z0-9._/-]+", name) or str(path) != name or path.is_absolute()
            or ".." in path.parts or not path.name):
        raise ValueError(f"Invalid source companion member: {name}")
    return name


def official_url(url):
    address = urlsplit(url)
    if address.scheme != "https" or address.netloc not in OFFICIAL_HOSTS or address.query or address.fragment:
        raise ValueError(f"Invalid source companion upstream URL: {url}")
    return url


class OfficialRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        official_url(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def check_inputs(lock):
    if lock["schema"] != "bst.rbt.linux-spatial-source-companion-lock/v1":
        raise ValueError("Unsupported Spatial source companion lock schema")
    entries = lock["inputs"]
    names = {archive_path(entry["path"]) for entry in entries}
    if not 1 <= len(entries) <= 128 or len(names) != len(entries) or any(
        name in {"manifest.json", "README.md", "source-input-lock.json"} or name.startswith("notices/")
        for name in names
    ):
        raise ValueError("Unexpected or duplicate source companion member")
    total = sum(entry["bytes"] for entry in entries)
    if total > MAX_TOTAL:
        raise ValueError("Spatial source companion exceeds the pinned input budget")
    for entry in entries:
        official_url(entry["url"])
        if (type(entry["bytes"]) is not int or not 1 <= entry["bytes"] <= MAX_INPUT
                or not re.fullmatch(r"[0-9a-f]{64}", entry["sha256"])
                or (("sha512" in entry) and not re.fullmatch(r"[0-9a-f]{128}", entry["sha512"]))):
            raise ValueError(f"Invalid Spatial source pin: {entry['path']}")
    return total


def bound_copy(source, destination, entry, deadline=None):
    whole = hashlib.sha256()
    recipe = hashlib.sha512() if "sha512" in entry else None
    bytes_read = 0
    while chunk := source.read(min(CHUNK, entry["bytes"] - bytes_read + 1)):
        bytes_read += len(chunk)
        if bytes_read > entry["bytes"] or (deadline is not None and monotonic() > deadline):
            raise ValueError(f"Spatial input exceeded its byte or time limit: {entry['path']}")
        whole.update(chunk)
        if recipe is not None:
            recipe.update(chunk)
        destination.write(chunk)
    if (bytes_read != entry["bytes"] or whole.hexdigest() != entry["sha256"]
            or (recipe is not None and recipe.hexdigest() != entry["sha512"])):
        raise ValueError(f"Spatial input differs from its pinned length or digest: {entry['path']}")


def acquire(entry, private, cache, download):
    cached = cache / entry["sha256"] if cache is not None else None
    path = private / entry["sha256"]
    if path.exists():
        return path
    if cached is not None and (cached.exists() or cached.is_symlink()):
        if cached.is_symlink() or not cached.is_file() or cached.stat().st_size != entry["bytes"]:
            raise ValueError(f"Spatial cache entry differs from its pinned file: {entry['path']}")
        with cached.open("rb") as source, path.open("xb") as destination:
            bound_copy(source, destination, entry)
    elif download:
        request = Request(entry["url"], headers={"User-Agent": "rbt-spatial-source-companion/1.0",
                                                  "Accept-Encoding": "identity"})
        deadline = monotonic() + 120
        with build_opener(OfficialRedirects()).open(request, timeout=20) as response, path.open("xb") as destination:
            if response.status != 200:
                raise ValueError(f"Unexpected Spatial source HTTP status: {entry['path']}")
            bound_copy(response, destination, entry, deadline)
    else:
        raise ValueError(f"Missing Spatial offline input: {entry['path']} ({entry['sha256']})")
    return path


def verify_extension(extension, identity, release):
    if any(identity[key] != release[key] for key in ("version", "bytes", "sha256")):
        raise ValueError("Source companion and Linux GIS extension pins differ")
    if extension.is_symlink() or not extension.is_file() or extension.stat().st_size != identity["bytes"]:
        raise ValueError("Spatial extension differs from its pinned regular file or length")
    with extension.open("rb") as stream:
        header = stream.read(20)
        if header[:6] != b"\x7fELF\x02\x01" or header[16:20] != b"\x03\0\x3e\0":
            raise ValueError("Expected the pinned Linux x86-64 Spatial ELF shared object")
        stream.seek(0)
        if hashlib.file_digest(stream, "sha256").hexdigest() != identity["sha256"]:
            raise ValueError("Spatial extension differs from its pinned SHA-256")
        stream.seek(-512, os.SEEK_END)
        footer = stream.read(256)
    tags = [footer[start:start + 32].rstrip(b"\0").decode("ascii") for start in range(96, 256, 32)]
    abi, revision, version, platform, fmt = tags
    if (abi != "CPP" or not 7 <= len(revision) <= 40 or not identity["spatialCommit"].startswith(revision)
            or version != f"v{identity['version']}" or platform != identity["platform"] or fmt != "4"):
        raise ValueError("Spatial extension footer differs from its pinned release identity")
    return {"platform": platform, "version": version, "spatialRevision": revision, "abi": abi}


def tar_member(archive, member_name):
    member = archive.getmember(member_name)
    if not member.isfile() or not 0 < member.size <= 256 * 1024:
        raise ValueError(f"Unexpected pinned source archive member: {member_name}")
    with archive.extractfile(member) as source:
        return source.read()


def verify_build_inputs(lock, paths):
    target = lock["target"]
    toolchain = lock["toolchain"]
    spatial = f"duckdb-spatial-{target['spatialCommit']}"
    geos = f"geos-{target['geosCommit']}"
    gis = {entry["path"]: entry for entry in lock["inputs"]}
    with (
        tarfile.open(paths[lock["spatialSource"]], "r:gz") as spatial_tar,
        tarfile.open(paths[lock["geosSource"]], "r:gz") as geos_tar,
    ):
        def from_spatial(name):
            return tar_member(spatial_tar, f"{spatial}/{name}")

        version = tar_member(geos_tar, f"{geos}/Version.txt")
        if hashlib.sha256(version).hexdigest() != target["geosVersionFileSha256"]:
            raise ValueError("GEOS source version file differs from its locked commit")
        for name, checksum in lock["spatialMembers"].items():
            if hashlib.sha256(from_spatial(name)).hexdigest() != checksum:
                raise ValueError(f"Spatial archive member differs from the release overlay: {name}")
        for path, recipe in lock["sourceRecipes"].items():
            data = from_spatial(recipe) if recipe.startswith("vcpkg_ports/") else paths[recipe].read_bytes()
            if gis[path]["sha512"].encode() not in data:
                raise ValueError(f"Source SHA-512 does not match the retained build recipe: {path}")
        geos_recipe = from_spatial("vcpkg_ports/geos/portfile.cmake")
        if not all(token in geos_recipe for token in (target["geosCommit"].encode(), b"fix-exported-config.patch")):
            raise ValueError("GEOS overlay does not identify the locked revision and patch")
        vcpkg = json.loads(from_spatial("vcpkg.json"))
        if (vcpkg["builtin-baseline"] != toolchain["vcpkgCommit"]
                or not any(registry["baseline"] == toolchain["vcpkgCmakeRegistryCommit"]
                           and registry["packages"] == ["vcpkg-cmake"] for registry in vcpkg["vcpkg-configuration"]["registries"])):
            raise ValueError("Spatial vcpkg baseline or vcpkg-cmake registry differs from the release records")
    for name, tokens in lock["buildEvidence"].items():
        body = paths[name].read_bytes()
        if not all(token.encode() in body for token in tokens):
            raise ValueError(f"Build metadata differs from captured release configuration: {name}")


def add_bytes(archive, name, data):
    archive.writestr(member_info(name), data)


def member_info(name):
    info = zipfile.ZipInfo(archive_path(name), date_time=(1980, 1, 1, 0, 0, 0))
    info.create_system = 3
    info.external_attr = (stat.S_IFREG | 0o644) << 16
    return info


def add_notices(archive, gis, revision):
    notice_pin = gis["embeddedNotices"]
    if notice_pin["revision"] != revision or not notice_pin["files"]:
        raise ValueError("Spatial embedded notice revision differs from the source companion")
    path = ROOT / f"vendor/windows-runtime/duckdb-spatial-{revision}/linux-embedded"
    members = []
    for name, digest in sorted(notice_pin["files"].items()):
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", name):
            raise ValueError(f"Invalid Spatial notice filename: {name}")
        data = (path / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"Spatial embedded notice differs from the pinned bytes: {name}")
        add_bytes(archive, f"notices/{name}", data)
        members.append({"path": f"notices/{name}", "bytes": len(data), "sha256": digest})
    return members


def write_outputs(destination, lock, raw_lock, gis, footer, paths):
    destination.mkdir()
    output = destination / "duckdb-spatial-linux-amd64-source.zip"
    members = []
    with zipfile.ZipFile(output, "x", compression=zipfile.ZIP_STORED) as archive:
        for entry in sorted(lock["inputs"], key=lambda item: item["path"]):
            with paths[entry["path"]].open("rb") as source, archive.open(member_info(entry["path"]), "w") as target:
                bound_copy(source, target, entry)
            members.append(entry)
        members.extend(add_notices(archive, gis, footer["spatialRevision"]))
        for name, data in (
            ("README.md", (ROOT / "development-docs/linux-spatial-source-companion.md").read_bytes()),
            ("source-input-lock.json", raw_lock),
        ):
            add_bytes(archive, name, data)
            members.append({"path": name, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()})
        manifest = json_bytes({
            "schema": "bst.rbt.linux-spatial-source-companion/v1",
            "target": lock["target"], "extensionFooter": footer, "toolchain": lock["toolchain"],
            "review": lock["review"], "files": sorted(members, key=lambda member: member["path"]),
        })
        add_bytes(archive, "manifest.json", manifest)
    (destination / "manifest.json").write_bytes(manifest)
    with output.open("rb") as source:
        digest = hashlib.file_digest(source, "sha256").hexdigest()
    (destination / "SHA256SUMS").write_bytes(
        f"{digest}  {output.name}\n{hashlib.sha256(manifest).hexdigest()}  manifest.json\n".encode("ascii")
    )
    return digest


def assemble(extension, destination, cache, download):
    raw_lock = SOURCE_LOCK.read_bytes()
    lock = json.loads(raw_lock)
    total = check_inputs(lock)
    gis = json.loads(GIS_LOCK.read_bytes())["spatial"]
    footer = verify_extension(extension, lock["target"], gis)
    parent = destination.parent.resolve(strict=True)
    destination = parent / destination.name
    if destination.exists() or destination.is_symlink():
        raise ValueError("Use a fresh destination directory for the source companion")
    if shutil.disk_usage(parent).free < RESERVE + 2 * total + CHUNK:
        raise ValueError("Source companion assembly needs room for verified inputs, archive, and a 512 MiB reserve")
    guard = parent / f".{destination.name}.assemble.lock"
    guard.touch(exist_ok=False)
    try:
        with tempfile.TemporaryDirectory(prefix=f".{destination.name}.partial-", dir=parent) as scratch:
            private = Path(scratch)
            paths = {entry["path"]: acquire(entry, private, cache, download) for entry in lock["inputs"]}
            verify_build_inputs(lock, paths)
            result = private / "companion"
            digest = write_outputs(result, lock, raw_lock, gis, footer, paths)
            if destination.exists() or destination.is_symlink():
                raise ValueError("Source companion destination appeared during assembly")
            os.rename(result, destination)
    finally:
        guard.unlink()
    return digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--extension", required=True, type=Path, help="pinned installed linux_amd64 spatial.duckdb_extension")
    parser.add_argument("--destination", required=True, type=Path, help="new directory for ZIP, manifest, and SHA256SUMS")
    parser.add_argument("--cache", type=Path, help="read-only directory of inputs named by full SHA-256")
    parser.add_argument("--download", action="store_true", help="retrieve missing exact inputs from their pinned HTTPS origins")
    args = parser.parse_args()
    if args.cache is None and not args.download:
        parser.error("Provide --cache or explicitly allow pinned downloads with --download")
    try:
        cache = args.cache.resolve(strict=True) if args.cache is not None else None
        if cache is not None and not cache.is_dir():
            raise ValueError("Source companion cache must be a directory")
        digest = assemble(args.extension, args.destination.absolute(), cache, args.download)
    except (OSError, KeyError, ValueError, tarfile.TarError) as error:
        parser.exit(1, f"{error}\n")
    print(f"{digest}  {args.destination / 'duckdb-spatial-linux-amd64-source.zip'}")


if __name__ == "__main__":
    main()
