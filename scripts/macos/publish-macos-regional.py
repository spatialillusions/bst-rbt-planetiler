#!/usr/bin/env python3
"""Assemble the universal native macOS regional qualification candidate."""

import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parents[2]
MAC_PREFIX = "org/releasablebasemaptiles/rbt/macos/"
MAIN_CLASS = "org.releasablebasemaptiles.rbt.macos.MacRegionalLauncher"
CPU = {0x01000007: "x86_64", 0x0100000C: "aarch64"}
sys.dont_write_bytecode = True

# The regional Linux publisher already defines the shared SDK context files and notice copying.
_shared = importlib.util.spec_from_file_location("regional_distribution", ROOT / "scripts/wsl/publish-linux-standalone.py")
regional = importlib.util.module_from_spec(_shared)
_shared.loader.exec_module(regional)


def minimum_version(number):
    return f"{number >> 16}.{(number >> 8) & 255}.{number & 255}"


def mach_slice(data, start, size, expected_cpu=None):
    if start < 0 or size < 32 or start + size > len(data):
        raise ValueError("Invalid Mach-O slice range")
    magic, cpu, _, kind, count, command_bytes, _, _ = struct.unpack_from("<8I", data, start)
    if (magic != 0xFEEDFACF or cpu not in CPU or kind != 6 or
            (expected_cpu is not None and cpu != expected_cpu) or
            not 0 < count <= 2048 or 32 + command_bytes > size):
        raise ValueError("Expected a supported Mach-O dynamic library")
    position = start + 32
    end = position + command_bytes
    minimum = None
    for _ in range(count):
        if end - position < 8:
            raise ValueError("Incomplete Mach-O load command")
        command, length = struct.unpack_from("<II", data, position)
        if length < 8 or position + length > end:
            raise ValueError("Invalid Mach-O load command extent")
        if command in (0x32, 0x24):
            if minimum is not None:
                raise ValueError("Duplicate Mach-O deployment target")
            if command == 0x32:
                if length < 24:
                    raise ValueError("Incomplete Mach-O build version command")
                platform, number = struct.unpack_from("<II", data, position + 8)
                if platform != 1:
                    raise ValueError("Mach-O library does not target macOS")
            else:
                if length < 16:
                    raise ValueError("Incomplete Mach-O macOS deployment command")
                number, = struct.unpack_from("<I", data, position + 8)
            minimum = minimum_version(number)
        position += length
    if position != end or minimum is None:
        raise ValueError("Missing or incomplete Mach-O macOS deployment target")
    return CPU[cpu], {"bytes": size, "minimumMacOS": minimum}


def mach_slices(data):
    if len(data) < 8:
        raise ValueError("Incomplete Mach-O header")
    magic, count = struct.unpack_from(">II", data)
    if magic != 0xCAFEBABE:
        name, result = mach_slice(data, 0, len(data))
        return {name: result}
    if count != 2 or len(data) < 8 + count * 20:
        raise ValueError("Expected two Mach-O universal architectures")
    slices = {}
    ranges = []
    for index in range(count):
        cpu, _, offset, size, exponent = struct.unpack_from(">5I", data, 8 + index * 20)
        if exponent > 28 or offset < 8 + count * 20 or offset % (1 << exponent):
            raise ValueError("Invalid Mach-O universal slice offset or alignment")
        name, result = mach_slice(data, offset, size, cpu)
        slices[name] = result
        ranges.append((offset, offset + size))
    before, after = sorted(ranges)
    if set(slices) != set(CPU.values()) or before[1] > after[0]:
        raise ValueError("Overlapping or duplicate Mach-O universal slices")
    return slices


def copy_pinned(input_path, output_path, sha256):
    regional.copy(input_path, output_path)
    if regional.digest(output_path) != sha256:
        raise ValueError(f"Package input differs from its release pin: {input_path}")


def native_member(archive, pin):
    info = archive.getinfo(pin["member"])
    if info.file_size != pin["bytes"] or not 1 <= info.file_size <= 128 * 1024**2:
        raise ValueError(f"Native member size differs from its release pin: {pin['member']}")
    data = archive.read(info)
    if hashlib.sha256(data).hexdigest() != pin["sha256"] or mach_slices(data) != pin["slices"]:
        raise ValueError(f"Native member checksum or Mach-O identity differs: {pin['member']}")
    return data


def write_launcher(stage, javac, profile, sdk, duckdb):
    version = subprocess.run([javac, "-version"], check=True, capture_output=True, text=True, timeout=30)
    if not re.search(r"\bjavac 25(?:[.+\s]|$)", version.stdout + version.stderr):
        raise ValueError("Use a Java 25 JDK to compile the macOS regional candidate launcher")
    with tempfile.TemporaryDirectory(prefix=".launch-", dir=stage.parent) as output:
        classes = Path(output)
        subprocess.run([javac, "--release", "25", "-cp", str(sdk), "-sourcepath", str(classes), "-d", str(classes),
                        str(Path(__file__).with_name("MacRegionalLauncher.java"))], check=True, timeout=60)
        jar = stage / "planetiler-rbt.jar"
        dependencies = f"lib/{profile.name} lib/{sdk.name} lib/{duckdb.name}"
        # The JAR manifest folds a logical attribute after at most 72 ASCII bytes.
        classpath = f"Class-Path: {dependencies}"
        folded = ("\r\n ".join((classpath[:70], classpath[70:]))) if len(classpath) > 70 else classpath
        manifest = (f"Manifest-Version: 1.0\r\nMain-Class: {MAIN_CLASS}\r\n{folded}\r\n"
                    "Enable-Native-Access: ALL-UNNAMED\r\n\r\n")
        with zipfile.ZipFile(jar, "x", compression=zipfile.ZIP_STORED) as archive:
            archive.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF"), manifest.encode("ascii"))
            for code in sorted((classes / MAC_PREFIX).glob("*.class")):
                archive.writestr(zipfile.ZipInfo(code.relative_to(classes).as_posix()), code.read_bytes())


def assemble(stage, profile, sdk, duckdb, javac):
    toolchain = json.loads((ROOT / "config/toolchain-lock.json").read_bytes())
    sdk_pin = next(pin for pin in toolchain["tools"] if pin["id"] == "planetiler")
    jdbc_pin = json.loads((ROOT / "config/linux-standalone-runtime.json").read_bytes())["duckdbJdbc"]
    native = json.loads((ROOT / "config/macos-regional-runtime.json").read_bytes())
    if (native["schema"] != "bst.rbt.macos-regional-runtime/v1" or int(native["minimumMacOSMajor"]) != 26 or
            ET.parse(ROOT / "pom.xml").findtext(".//{*}duckdb.version") != jdbc_pin["version"]):
        raise ValueError("macOS candidate runtime pin differs from the Java project")
    lib = stage / "lib"
    profile_copy = lib / "planetiler-rbt-profile.jar"
    sdk_copy = lib / "planetiler-sdk.jar"
    duckdb_copy = lib / f"duckdb-jdbc-{jdbc_pin['version']}.jar"
    profile_sha = regional.digest(profile)
    copy_pinned(profile, profile_copy, profile_sha)
    copy_pinned(sdk, sdk_copy, sdk_pin["sha256"])
    copy_pinned(duckdb, duckdb_copy, jdbc_pin["sha256"])
    with zipfile.ZipFile(profile_copy) as producer:
        for cls in ("RbtCli", "RbtMain", "ImportOsmSource", "ImportOvertureBuildings", "ValidateArchive"):
            producer.getinfo(f"org/releasablebasemaptiles/rbt/{cls}.class")
    if set(native["sqlite"]) != set(CPU.values()) or set(native["duckdb"]["slices"]) != set(CPU.values()):
        raise ValueError("Candidate needs both native Mac architectures")
    with zipfile.ZipFile(sdk_copy) as dependency:
        for arch, pin in native["sqlite"].items():
            if set(pin["slices"]) != {arch}:
                raise ValueError(f"SQLite requires a matching architecture for {arch}")
            target = stage / "native" / arch / "libsqlitejdbc.dylib"
            target.parent.mkdir(parents=True)
            target.write_bytes(native_member(dependency, pin))
    with zipfile.ZipFile(duckdb_copy) as dependency:
        native_member(dependency, native["duckdb"])
    write_launcher(stage, javac, profile_copy, sdk_copy, duckdb_copy)

    # The unmodified thin RbtCli installs resources relative to its own code source under lib/.
    resources = lib / "resources"
    for name in regional.CONFIG:
        regional.copy(ROOT / "config" / name, resources / "config" / name)
    regional.copy_osm_mappings(resources)
    source = ROOT / "vendor/rbt-schema-provenance.json"
    regional.copy(source, resources / source.relative_to(ROOT))

    for name in ("LICENSE", "NOTICE.md"):
        regional.copy(ROOT / name, stage / name)
    for name in ("planetiler/LICENSE", "planetiler/NOTICE.md", "rbt-schema/LICENSE", "rbt-schema/NOTICE", "imposm/LICENSE"):
        regional.copy(ROOT / "vendor" / name, stage / "licenses" / name)
    for notice in (ROOT / "src/main/resources/META-INF/licenses").iterdir():
        regional.copy(notice, stage / "licenses/embedded" / notice.name)
    regional.copy_runtime_notices(stage, jdbc_pin["version"], None)

    files = [
        {"path": path.relative_to(stage).as_posix(), "bytes": path.stat().st_size, "sha256": regional.digest(path)}
        for path in sorted(stage.rglob("*"), key=lambda path: path.relative_to(stage).as_posix()) if path.is_file()
    ]
    manifest = {"schema": "bst.java-rbt-distribution/v1", "platform": "macos-universal",
                "entrypoint": "planetiler-rbt.jar", "python_runtime_required": False,
                "runtime": {"profile": "macos-regional-candidate", "java": 25, "nativeQualification": "pending",
                            "minimumMacOSMajor": native["minimumMacOSMajor"], "architectures": sorted(CPU.values()),
                            "nativeGis": False, "nativeGeometry": False,
                            "thinProfileSha256": profile_sha, "duckdbJdbcVersion": jdbc_pin["version"],
                            "nativeLibraries": {"sqlite": native["sqlite"], "duckdb": native["duckdb"]}},
                "files": files}
    (stage / "distribution.json").write_bytes((json.dumps(manifest, indent=2) + "\n").encode())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("profile", "sdk", "duckdb", "destination"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--javac", default="javac")
    args = parser.parse_args()
    try:
        destination = args.destination.absolute()
        parent = destination.parent.resolve(strict=True)
        destination = parent / destination.name
        if destination.exists() or destination.is_symlink():
            raise ValueError("Use a fresh destination directory")
        guard = parent / (destination.name + ".publish.lock")
        guard.touch(exist_ok=False)
        try:
            with tempfile.TemporaryDirectory(prefix=destination.name + ".partial-", dir=parent) as scratch:
                stage = Path(scratch) / "package"
                stage.mkdir()
                assemble(stage, args.profile, args.sdk, args.duckdb, args.javac)
                if destination.exists() or destination.is_symlink():
                    raise ValueError("Package destination appeared during assembly")
                os.rename(stage, destination)
        finally:
            guard.unlink()
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, subprocess.SubprocessError) as error:
        parser.exit(1, f"{error}\n")
    print(f"Prepared universal macOS regional qualification candidate {destination}")


if __name__ == "__main__":
    main()

