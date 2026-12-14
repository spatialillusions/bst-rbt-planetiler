#!/usr/bin/env python3
"""Assemble a relocatable regional Linux package from pinned release inputs."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import tempfile
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parents[2]
LINUX_ARCHITECTURES = {
    "x86_64": ("amd64", 62),
    "aarch64": ("arm64", 183),
}
GIS_ASSETS = ("native-geodesic-linux.json", "abt-geos.json", "geodesic.h")
SPATIAL_PROJ_REGISTRY_NOTICES = {
    "04270fe": ("9.1.1/NOTICE.md", "ignf-3.1.0/NOTICE.md", "ignf-3.1.0/LICENCE-OUVERTE-1.0.pdf"),
}
CONFIG = (
    "layer-contract.json", "source-credits.json", "toolchain-lock.json",
    "osm-base-filters.json", "independent-osm-families.json", "osm-area-rules.json",
    "osm-relation-member-rules.json", "osm-global-place-filters.json",
    "dam-target-filters.json", "osm-extracts.json",
)


def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def copy(source, destination):
    if source.is_symlink() or not source.is_file():
        raise ValueError(f"Distribution input must be a regular file: {source}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, destination)


def copy_osm_mappings(resources):
    mappings = ROOT / "vendor/rbt-schema/import"
    base = mappings / "imposm_base.yml"
    copy(base, resources / base.relative_to(ROOT))
    for source in sorted((mappings / "osm").glob("*.yml")):
        copy(source, resources / source.relative_to(ROOT))


def cli_jar(profile, destination, duckdb):
    manifest = (
        "Manifest-Version: 1.0\r\n"
        "Main-Class: org.releasablebasemaptiles.rbt.RbtCli\r\n"
        f"Class-Path: lib/planetiler-sdk.jar lib/{duckdb}\r\n"
        "Enable-Native-Access: ALL-UNNAMED\r\n\r\n"
    )
    with zipfile.ZipFile(profile) as source, zipfile.ZipFile(destination, "w") as target:
        marker = "org/releasablebasemaptiles/rbt/LinuxDistributionRuntime.class"
        if marker not in source.namelist():
            raise ValueError("Build the current thin profile with Linux distribution support first")
        notices = {f"META-INF/{name}": ROOT / name for name in ("LICENSE", "NOTICE.md")}
        notices.update({f"META-INF/licenses/{notice.name}": notice
                        for notice in (ROOT / "src/main/resources/META-INF/licenses").iterdir()})
        for member, notice_path in notices.items():
            if member not in source.namelist() or source.read(member) != notice_path.read_bytes():
                raise ValueError(f"Compiled profile and checkout have different {member} bytes. Rebuild it before packaging.")
        entry = source.getinfo("META-INF/MANIFEST.MF")
        target.writestr(entry, manifest)
        for item in source.infolist():
            if item.filename != entry.filename:
                target.writestr(item, source.read(item))


def copy_gis(native, source, spatial_delivery="bundled"):
    lock_file = ROOT / "config/linux-gis-lock.json"
    lock = json.loads(lock_file.read_text(encoding="utf-8"))
    for member in GIS_ASSETS:
        copy(source / member, native / member)
    if digest(native / "geodesic.h") != lock["proj"]["headerSha256"]:
        raise ValueError("Linux GIS asset differs from the release pin: geodesic.h")
    copy(lock_file, native / lock_file.name)
    if spatial_delivery == "external":
        return None
    extension_file = native / "spatial.duckdb_extension"
    copy(source / extension_file.name, extension_file)
    spatial = lock["spatial"]
    if extension_file.stat().st_size != spatial["bytes"] or digest(extension_file) != spatial["sha256"]:
        raise ValueError(f"Linux GIS asset differs from the release pin: {extension_file.name}")
    # DuckDB puts 256 bytes of ABI metadata before the extension signature.
    with extension_file.open("rb") as extension:
        extension.seek(-512, os.SEEK_END)
        footer = extension.read(256)
    revision = footer[128:160].rstrip(b"\0")
    if (footer[224:256].rstrip(b"\0") != b"4" or
            footer[160:192].rstrip(b"\0") != f"v{lock['spatial']['version']}".encode("ascii") or
            not re.fullmatch(rb"[0-9a-f]{7,32}", revision)):
        raise ValueError("Pinned Linux Spatial extension has unexpected ABI metadata")
    return revision.decode("ascii")


def copy_runtime_notices(stage, jdbc_version, spatial_revision):
    # The Windows lock already pins these upstream, platform-independent notices.
    runtime_lock = ROOT / "config/windows-runtime-lock.json"
    pins = {entry["path"]: entry["sha256"] for entry in json.loads(runtime_lock.read_text(encoding="utf-8"))["notices"]}
    core_version = jdbc_version.rsplit(".", 1)[0]
    notices = [f"duckdb-{core_version}/LICENSE", f"duckdb-jdbc-{jdbc_version}/LICENSE",
               f"duckdb-jdbc-{jdbc_version}/THIRD-PARTY-NOTICES.txt"]
    if spatial_revision is not None:
        notices.extend(f"duckdb-spatial-{spatial_revision}/{name}"
                       for name in ("LICENSE", "shapelib/LICENSE-MIT", "yyjson/LICENSE"))
        registry_notices = SPATIAL_PROJ_REGISTRY_NOTICES.get(spatial_revision)
        if registry_notices is None:
            raise ValueError(f"Missing embedded PROJ database notice mapping for Spatial revision: {spatial_revision}")
        notices.extend(f"proj-crs-registries/{name}"
                       for name in ("esri/LICENSE", "nkg/LICENSE", *registry_notices))
        gis_lock = stage / "native/linux-gis-lock.json"
        embedded = json.loads(gis_lock.read_text(encoding="utf-8"))["spatial"]["embeddedNotices"]
        if embedded["revision"] != spatial_revision or not embedded["files"]:
            raise ValueError(f"Missing embedded dependency notices for Spatial revision: {spatial_revision}")
        for filename, checksum in embedded["files"].items():
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", filename):
                raise ValueError(f"Invalid Spatial dependency notice filename: {filename}")
            notice = f"duckdb-spatial-{spatial_revision}/linux-embedded/{filename}"
            pins[notice] = checksum
            notices.append(notice)
    for name in notices:
        if name not in pins:
            raise ValueError(f"Missing runtime notice pin: {name}")
        destination = stage / "licenses" / name
        copy(ROOT / "vendor/windows-runtime" / name, destination)
        if digest(destination) != pins[name]:
            raise ValueError(f"Runtime notice differs from the release pin: {name}")


def copy_geometry(stage, source):
    groups = {"geos-worker": ("geos-worker.json", {"library": "librarySha256", "coreLibrary": "coreLibrarySha256"}),
              "wagyu-worker": ("wagyu.json", {"library": "binarySha256"})}
    for group, (config, libraries) in groups.items():
        origin = source / group
        target = stage / "native" / group
        copy(origin / config, target / config)
        binding = json.loads((target / config).read_text(encoding="utf-8"))
        if binding.get("platform") != "linux-x86_64":
            raise ValueError(f"Linux x64 worker binding required: {group}")
        for field, checksum in libraries.items():
            name = binding[field]
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", name):
                raise ValueError(f"Expected a staged library filename in {group}/{config}")
            copy(origin / name, target / name)
            if digest(target / name) != binding[checksum]:
                raise ValueError(f"Linux worker library differs from the staged pin: {name}")
        if group == "geos-worker":
            license_file = stage / "licenses/geos-worker/COPYING"
            copy(origin / "COPYING", license_file)
            if digest(license_file) != binding["distribution"]["licenseSha256"]:
                raise ValueError("Linux GEOS worker notice differs from the staged pin")
        else:
            for name in ("LICENSE.md", "mapbox/LICENSE-wagyu", "mapbox/LICENSE-geometry.hpp", "mapbox/LICENSE-variant"):
                copy(ROOT / "vendor/wagyu" / name, stage / "licenses/wagyu" / name)


def check_native_library(source, machine, description):
    header = source.read(20)
    if (header[:6] != b"\x7fELF\x02\x01" or header[16:18] != b"\x03\x00"
            or header[18:20] != machine.to_bytes(2, "little")):
        raise ValueError(f"{description} has an unexpected ELF architecture or file type")


def assemble(stage, profile, sdk, duckdb, gis=None, geometry=None, architecture="x86_64", spatial_delivery="bundled"):
    if architecture != "x86_64" and (gis is not None or geometry is not None):
        raise ValueError("GIS and geometry assets require the x86_64 package")
    if spatial_delivery == "external" and gis is None:
        raise ValueError("External Spatial requires x86_64 GIS assets")
    duckdb_architecture, elf_machine = LINUX_ARCHITECTURES[architecture]
    lock = json.loads((ROOT / "config/toolchain-lock.json").read_text(encoding="utf-8"))
    sdk_pin = next(tool for tool in lock["tools"] if tool["id"] == "planetiler")
    if digest(sdk) != sdk_pin["sha256"].lower():
        raise ValueError("Planetiler SDK differs from config/toolchain-lock.json")
    pin = json.loads((ROOT / "config/linux-standalone-runtime.json").read_text(encoding="utf-8"))
    duckdb_pin = pin["duckdbJdbc"]
    pom = ET.parse(ROOT / "pom.xml")
    if pom.findtext(".//{*}duckdb.version") != duckdb_pin["version"] or digest(duckdb) != duckdb_pin["sha256"]:
        raise ValueError("DuckDB JDBC differs from the Linux runtime pin or project dependency version")
    duckdb_name = f"duckdb-jdbc-{duckdb_pin['version']}.jar"
    sdk_copy = stage / "lib/planetiler-sdk.jar"
    duckdb_copy = stage / "lib" / duckdb_name
    copy(sdk, sdk_copy)
    copy(duckdb, duckdb_copy)
    if digest(sdk_copy) != sdk_pin["sha256"].lower() or digest(duckdb_copy) != duckdb_pin["sha256"]:
        raise ValueError("Pinned JAR changed while assembling the package")
    jar = stage / "planetiler-rbt.jar"
    profile_sha = digest(profile)
    cli_jar(profile, jar, duckdb_name)
    if digest(profile) != profile_sha:
        raise ValueError("Thin profile changed while assembling the package")

    native = stage / "native"
    native.mkdir()
    sqlite = native / "libsqlitejdbc.so"
    with zipfile.ZipFile(sdk_copy) as dependency, sqlite.open("xb") as target:
        with dependency.open(f"org/sqlite/native/Linux/{architecture}/libsqlitejdbc.so") as source:
            shutil.copyfileobj(source, target)
    with sqlite.open("rb") as library:
        check_native_library(library, elf_machine, f"Pinned Linux {architecture} SQLite")
    with zipfile.ZipFile(duckdb_copy) as dependency:
        with dependency.open(f"libduckdb_java.so_linux_{duckdb_architecture}") as library:
            check_native_library(library, elf_machine, f"Pinned Linux {architecture} DuckDB JDBC")
    spatial_revision = copy_gis(native, gis, spatial_delivery) if gis is not None else None
    copy_runtime_notices(stage, duckdb_pin["version"], spatial_revision)
    if geometry is not None:
        copy_geometry(stage, geometry)

    resources = stage / "resources"
    for name in CONFIG:
        copy(ROOT / "config" / name, resources / "config" / name)
    copy_osm_mappings(resources)
    copy(ROOT / "vendor/rbt-schema-provenance.json", resources / "vendor/rbt-schema-provenance.json")
    if gis is not None:
        for name in ("auxiliary-sources.json", "nga-rest-sources.json", "disdi-source-preparation.json", "runway-surfaces.json"):
            copy(ROOT / "config" / name, resources / "config" / name)
        for source in sorted((ROOT / "vendor/rbt-schema").rglob("*")):
            if source.is_file() and (source.suffix in {".json", ".yml", ".yaml", ".sql", ".csv", ".txt"}
                                     or source.name == "ne_physical_centerlines.fgb.zip"):
                copy(source, resources / source.relative_to(ROOT))
    for name in ("LICENSE", "NOTICE.md"):
        copy(ROOT / name, stage / name)
    vendor_notices = ("planetiler/LICENSE", "planetiler/NOTICE.md", "rbt-schema/LICENSE",
                      "rbt-schema/NOTICE", "imposm/LICENSE")
    for name in vendor_notices:
        copy(ROOT / "vendor" / name, stage / "licenses" / name)
    for source in (ROOT / "src/main/resources/META-INF/licenses").iterdir():
        copy(source, stage / "licenses/embedded" / source.name)
    files = [
        {"path": path.relative_to(stage).as_posix(), "bytes": path.stat().st_size, "sha256": digest(path)}
        for path in sorted(stage.rglob("*"), key=lambda path: path.relative_to(stage).as_posix()) if path.is_file()
    ]
    manifest = {
        "schema": "bst.java-rbt-distribution/v1",
        "platform": f"linux-{architecture}",
        "entrypoint": jar.name,
        "python_runtime_required": False,
        "runtime": {
            "profile": "regional-osm-and-buildings",
            "java": 25,
            "sqliteSha256": digest(sqlite),
            "duckdbJdbcVersion": duckdb_pin["version"],
            "thinProfileSha256": profile_sha,
            "nativeGis": gis is not None,
            "nativeGeometry": geometry is not None,
        },
        "files": files,
    }
    if spatial_delivery == "external":
        manifest["runtime"]["spatialDelivery"] = spatial_delivery
    (stage / "distribution.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ("profile", "sdk", "duckdb", "destination"):
        parser.add_argument("--" + argument, type=Path, required=True)
    parser.add_argument("--architecture", choices=LINUX_ARCHITECTURES, default="x86_64")
    parser.add_argument("--gis-assets", type=Path, help="directory staged by prepare-linux-gis.py")
    parser.add_argument("--spatial-delivery", choices=("bundled", "external"), default="bundled",
                        help="external omits Spatial from the x86_64 GIS package")
    parser.add_argument("--geometry-assets", type=Path, help="staging root containing geos-worker and wagyu-worker")
    args = parser.parse_args()
    if args.architecture != "x86_64" and (args.gis_assets is not None or args.geometry_assets is not None):
        parser.error("GIS and geometry assets require the x86_64 package")
    if args.spatial_delivery == "external" and args.gis_assets is None:
        parser.error("External Spatial requires x86_64 GIS assets")
    destination = args.destination.absolute()
    parent = destination.parent.resolve(strict=True)
    destination = parent / destination.name
    if destination.exists() or destination.is_symlink():
        parser.error("Use a fresh destination directory")
    lock = parent / (destination.name + ".publish.lock")
    lock.touch(exist_ok=False)
    try:
        with tempfile.TemporaryDirectory(prefix=destination.name + ".partial-", dir=parent) as scratch:
            stage = Path(scratch) / "package"
            stage.mkdir()
            assemble(stage, args.profile.resolve(strict=True), args.sdk.resolve(strict=True),
                     args.duckdb.resolve(strict=True), args.gis_assets, args.geometry_assets, args.architecture,
                     args.spatial_delivery)
            if destination.exists() or destination.is_symlink():
                raise ValueError("Package destination appeared during assembly")
            os.rename(stage, destination)
    finally:
        lock.unlink()
    print(f"Prepared Linux {args.architecture} Java producer package {destination}")


if __name__ == "__main__":
    main()
