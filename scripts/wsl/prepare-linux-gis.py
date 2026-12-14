#!/usr/bin/env python3
"""Verify the host GIS ABI and stage pinned Linux x64 package inputs."""

import argparse
import ctypes
import gzip
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tempfile
import urllib.request


LOCK = Path(__file__).resolve().parents[2] / "config/linux-gis-lock.json"


def sha(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError(f"Regular pinned file required: {path}")
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256")


def check(path, expected, length=None):
    if (length is not None and path.stat().st_size != length) or sha(path).hexdigest() != expected:
        raise ValueError(f"Linux GIS file differs from its pin: {path}")


def check_data(pin):
    root = Path(pin["data"])
    if root.resolve(strict=True) != root or not root.is_dir():
        raise ValueError(f"Canonical host data directory required: {root}")
    digest = hashlib.sha256()
    files = sorted(path for path in root.rglob("*") if path.is_file())
    if len(files) != pin["dataFileCount"]:
        raise ValueError(f"Linux GIS data file count differs: {root}")
    for path in files:
        digest.update(path.relative_to(root).as_posix().encode() + b"\0" + sha(path).digest())
    if digest.hexdigest() != pin["dataSha256"]:
        raise ValueError(f"Linux GIS data inventory differs: {root}")


def check_host(pin):
    host = pin["host"]
    actual = platform.freedesktop_os_release()
    if (platform.system(), platform.machine(), actual["ID"], actual["VERSION_ID"]) != (
            "Linux", "x86_64", host["distribution"], host["version"]):
        raise ValueError("Qualified Linux GIS host is Ubuntu 26.04 x86-64")
    package_names = [f"{name}:{host['architecture']}" if name not in {"gdal-data", "proj-data"}
                     else name for name in pin["packages"]]
    result = subprocess.run(["dpkg-query", "-W", "-f=${binary:Package}\t${Version}\n", *package_names],
                            capture_output=True, text=True, timeout=30)
    installed = {name.split(":")[0]: version for name, version in (row.split("\t") for row in result.stdout.splitlines())}
    if result.returncode or installed != pin["packages"]:
        install = " ".join(f"{name}={version}" for name, version in pin["packages"].items())
        raise ValueError(f"Install the pinned Ubuntu GIS packages: sudo apt-get install {install}")
    for key in ("gdal", "proj", "preparationGeos"):
        check(Path(pin[key]["library"]), pin[key]["librarySha256"])
    for key in ("gdal", "proj"):
        check_data(pin[key])
    check(Path(pin["preparationGeos"]["coreLibrary"]), pin["preparationGeos"]["coreLibrarySha256"])
    check(Path(pin["proj"]["data"]) / "proj.db", pin["proj"]["databaseSha256"])


def probe(pin):
    p, g, geos = (pin[key] for key in ("proj", "gdal", "preparationGeos"))
    os.environ.update(PROJ_DATA=p["data"], GDAL_DATA=g["data"], PROJ_NETWORK="OFF")
    gdal = ctypes.CDLL(g["library"])
    gdal.GDALVersionInfo.argtypes = [ctypes.c_char_p]
    gdal.GDALVersionInfo.restype = ctypes.c_char_p
    gdal.GDALGetDriverByName.argtypes = [ctypes.c_char_p]
    gdal.GDALGetDriverByName.restype = ctypes.c_void_p
    gdal.GDALAllRegister()
    drivers = [b"FlatGeobuf", b"GPKG", b"OpenFileGDB"]
    if gdal.GDALVersionInfo(b"RELEASE_NAME").decode() != g["version"] or not all(map(gdal.GDALGetDriverByName, drivers)):
        raise ValueError("Host GDAL version or required vector drivers differ")

    geos_c = ctypes.CDLL(geos["library"])
    geos_c.GEOSversion.restype = ctypes.c_char_p
    if not geos_c.GEOSversion().decode().startswith(geos["version"] + "-"):
        raise ValueError("Host preparation GEOS version differs")

    proj = ctypes.CDLL(p["library"])
    proj.geod_init.argtypes = [ctypes.c_void_p, ctypes.c_double, ctypes.c_double]
    proj.geod_init.restype = None
    proj.geod_polygonarea.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_double), ctypes.POINTER(ctypes.c_double),
                                      ctypes.c_int, ctypes.POINTER(ctypes.c_double), ctypes.POINTER(ctypes.c_double)]
    proj.geod_polygonarea.restype = None
    size = p["geodGeodesicBytes"]
    state = (ctypes.c_uint64 * (size // 8 + 2))()
    ctypes.memset(state, 165, size + 16)
    proj.geod_init(state, 6378137, 1 / 298.257223563)
    latitude = (ctypes.c_double * 4)(0, 0, 1, 1)
    longitude = (ctypes.c_double * 4)(0, 1, 1, 0)
    area = ctypes.c_double()
    proj.geod_polygonarea(state, latitude, longitude, 4, ctypes.byref(area), None)
    if bytes(state)[size:] != bytes([165]) * 16 or not math.isclose(area.value, 12308778361.469452, rel_tol=0, abs_tol=.001):
        raise ValueError("Host PROJ geodesic layout or area canary differs")
    return area.value


def copy_bounded(source, target, size):
    remaining = size
    with target.open("xb") as output:
        while chunk := source.read(min(1024 * 1024, remaining + 1)):
            remaining -= len(chunk)
            if remaining < 0:
                raise ValueError(f"Linux GIS input exceeded its locked size: {target.name}")
            output.write(chunk)


def fetch(url, local, target, size, digest):
    if local is not None:
        check(local, digest, size)
        with local.open("rb") as source:
            copy_bounded(source, target, size)
    else:
        with urllib.request.urlopen(url, timeout=90) as source:
            copy_bounded(source, target, size)
    check(target, digest, size)


def write(path, value):
    path.write_text(json.dumps(value, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def stage(destination, pin, header_source, archive_source, spatial_delivery="bundled"):
    p, g, geos, spatial = (pin[key] for key in ("proj", "gdal", "preparationGeos", "spatial"))
    check_host(pin)
    area = probe(pin)
    parent = destination.parent.resolve(strict=True)
    destination = parent / destination.name
    if destination.exists() or destination.is_symlink():
        raise ValueError(f"Use a fresh Linux GIS staging directory: {destination}")
    spatial_bytes = spatial["bytes"] + spatial["archiveBytes"] if spatial_delivery == "bundled" else 0
    if shutil.disk_usage(parent).free < spatial_bytes + 128 * 1024**2:
        raise ValueError("Insufficient space for Linux GIS staging and reserve")
    lock = parent / (destination.name + ".lock")
    lock.touch(exist_ok=False)
    try:
        with tempfile.TemporaryDirectory(prefix=destination.name + ".partial-", dir=parent) as temporary:
            work = Path(temporary)
            staged = work / "package"
            staged.mkdir()
            fetch(p["headerUrl"], header_source, staged / "geodesic.h", p["headerBytes"], p["headerSha256"])
            if spatial_delivery == "bundled":
                archive = work / "spatial.duckdb_extension.gz"
                fetch(spatial["url"], archive_source, archive, spatial["archiveBytes"], spatial["archiveSha256"])
                extension = staged / "spatial.duckdb_extension"
                with gzip.open(archive, "rb") as source:
                    copy_bounded(source, extension, spatial["bytes"])
                check(extension, spatial["sha256"], spatial["bytes"])
            write(staged / "native-geodesic-linux.json", {
                "schema": "bst.installed-gis-layout/v2", "platform": "linux-x86_64",
                "projVersion": p["version"], "geodesicVersion": p["geodesicVersion"], "geodGeodesicBytes": p["geodGeodesicBytes"],
                "library": p["library"], "librarySha256": p["librarySha256"], "header": "geodesic.h", "headerSha256": p["headerSha256"],
                "source": p["headerUrl"], "gdalLibrary": g["library"], "gdalLibrarySha256": g["librarySha256"],
                "gdalVersion": g["version"], "gdalData": g["data"], "projData": p["data"],
                "projDb": p["data"] + "/proj.db", "projDbSha256": p["databaseSha256"],
                "nativeDirectories": [], "qualificationArea": area,
            })
            write(staged / "abt-geos.json", geos)
            if destination.exists() or destination.is_symlink():
                raise ValueError("Linux GIS staging destination appeared during preparation")
            staged.rename(destination)
    finally:
        lock.unlink()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--destination", type=Path, required=True)
    parser.add_argument("--header-source", type=Path)
    parser.add_argument("--spatial-archive", type=Path)
    parser.add_argument("--spatial-delivery", choices=("bundled", "external"), default="bundled",
                        help="external stages the host GIS bindings without downloading Spatial")
    args = parser.parse_args()
    if args.spatial_delivery == "external" and args.spatial_archive is not None:
        parser.error("--spatial-archive is only used with bundled Spatial")
    pin = json.loads(LOCK.read_text(encoding="utf-8"))
    stage(args.destination.absolute(), pin, args.header_source, args.spatial_archive, args.spatial_delivery)
    print(f"Verified Linux GIS package inputs at {args.destination}")


if __name__ == "__main__":
    main()
