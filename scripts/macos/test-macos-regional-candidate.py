#!/usr/bin/env python3
"""Qualify a transferred macOS regional candidate on a native Mac."""

import argparse
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import platform
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[2]
FIXTURES = ROOT / "src/test/resources/fixtures"
PARKS_SHA256 = "0b5e7925ace0e21197b35a886fa52f404382b92dc9dd75435f3a4b34f5c59a93"
BUILDINGS_SHA256 = "112e9bfcb6c43f6f65d3b85b8ad5541b6cb5086386c77622cb04a07e3ce4e7fb"
ARCHITECTURES = {"arm64": "arm64", "aarch64": "arm64", "x86_64": "x86_64", "amd64": "x86_64"}
JVM_KEYS = ("os.name", "os.arch", "os.version", "java.vendor", "java.version", "java.runtime.version",
            "java.specification.version", "java.vm.name")
JAVA_ENVIRONMENT = {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"}
MINIMUM_FREE_BYTES = 2 * 1024**3
MAXIMUM_MANIFEST_BYTES = 4 * 1024**2


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def write_json(path, value):
    with path.open("x", encoding="utf-8") as target:
        json.dump(value, target, indent=2)
        target.write("\n")


def read_json(path):
    return json.loads(path.read_bytes())


def require_macos_version(version):
    require(re.fullmatch(r"[0-9]{1,3}(?:\.[0-9]+)*", version) and int(version.split(".", 1)[0]) >= 26,
            f"Native qualification requires macOS 26 or newer, found {version}")


def parse_java_properties(output):
    settings = dict(re.findall(r"^[ \t]+([\w.]+) = ([^\r\n]+)\r?$", output, re.MULTILINE))
    return {key: settings.get(key, "").strip() for key in JVM_KEYS}


def require_native_jvm(settings, architecture):
    require(settings["os.name"].casefold() in {"mac os x", "macos"} and
            settings["java.specification.version"] == "25" and
            ARCHITECTURES.get(settings["os.arch"].lower()) == architecture,
            "Use a native Java 25 JVM matching the qualification host architecture")
    require_macos_version(settings["os.version"])


def java_environment():
    return {key: value for key, value in os.environ.items()
            if key not in JAVA_ENVIRONMENT and not key.startswith("PLANETILER_")}


def probe_native_host(java, expected_arch):
    require(platform.system() == "Darwin", "Native package qualification requires a macOS host")
    architecture = ARCHITECTURES.get(platform.machine().lower())
    require(architecture == expected_arch, "Native host architecture differs from --expect-arch")
    translated = subprocess.run(["/usr/sbin/sysctl", "-n", "sysctl.proc_translated"], check=False,
                                capture_output=True, text=True, timeout=15)
    require((translated.returncode == 0 and translated.stdout.strip() == "0") or
            (architecture == "x86_64" and translated.returncode != 0 and "unknown oid" in translated.stderr.lower()),
            "Use a native shell on the qualification host outside Rosetta")
    macos = {}
    for flag in ("productName", "productVersion", "buildVersion"):
        macos[flag] = subprocess.check_output(["/usr/bin/sw_vers", "-" + flag], text=True, timeout=15).strip()
    require_macos_version(macos["productVersion"])
    result = subprocess.run([java, "-XshowSettings:properties", "-version"],
                            capture_output=True, text=True, check=True, timeout=30, env=java_environment())
    settings = parse_java_properties(result.stdout + "\n" + result.stderr)
    require_native_jvm(settings, architecture)
    return {"architecture": architecture, "macOS": macos, "javaExecutable": str(java), "jvm": settings}


def candidate_manifest(raw):
    manifest = json.loads(raw)
    require(isinstance(manifest, dict), "Expected a candidate distribution manifest object")
    runtime = manifest.get("runtime", {})
    require(manifest.get("schema") == "bst.java-rbt-distribution/v1" and manifest.get("platform") == "macos-universal" and
            manifest.get("entrypoint") == "planetiler-rbt.jar" and isinstance(runtime, dict) and
            runtime.get("profile") == "macos-regional-candidate" and
            runtime.get("nativeQualification") == "pending" and runtime.get("java") == 25 and runtime.get("minimumMacOSMajor") == 26 and
            runtime.get("nativeGis") is False and runtime.get("nativeGeometry") is False and
            sorted(runtime.get("architectures", [])) == ["aarch64", "x86_64"],
            "Expected the universal macOS 26+ regional qualification candidate")
    return manifest


def directory_inventory(path):
    # Reuse the common transport's checked paths and complete inventory validation.
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("single_jar_assembler", ROOT / "scripts/single-jar/assemble.py")
    assembler = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(assembler)
    _, inventory = assembler.verified_spec(path)
    return inventory


def copy_pinned(source, target, digest, length):
    require(source.is_file() and not source.is_symlink() and source.stat().st_size == length,
            f"Candidate file differs from its pinned size or type: {source}")
    target.parent.mkdir(parents=True, exist_ok=True)
    checksum = hashlib.sha256()
    size = 0
    with source.open("rb") as original, target.open("xb") as copy:
        while chunk := original.read(1024**2):
            size += len(chunk)
            require(size <= length, f"Candidate file grew while copying: {source}")
            checksum.update(chunk)
            copy.write(chunk)
    require(size == length and checksum.hexdigest() == digest, f"Candidate SHA-256 differs: {source}")


def relocate_candidate(source, trusted_sha, transport_root):
    relocated = transport_root / "Relocated candidate with spaces"
    if source.is_dir():
        distribution = source / "distribution.json"
        require(distribution.is_file() and not distribution.is_symlink() and
                0 < distribution.stat().st_size <= MAXIMUM_MANIFEST_BYTES, "Invalid candidate distribution.json file")
        raw = distribution.read_bytes()
        require(hashlib.sha256(raw).hexdigest() == trusted_sha, "Candidate distribution.json SHA-256 differs")
        manifest = candidate_manifest(raw)
        for relative, (length, digest) in directory_inventory(source).items():
            copy_pinned(source / relative, relocated / relative, digest, length)
        require(sha(relocated / "distribution.json") == trusted_sha, "Relocated candidate manifest SHA-256 differs")
        launcher = relocated / "planetiler-rbt.jar"
        entry_digest = sha(launcher)
        return launcher, {"transport": "directory", "pinnedMember": "distribution.json", "sha256": trusted_sha,
                          "distributionSha256": trusted_sha, "entrypointSha256": entry_digest,
                          "thinProfileSha256": manifest["runtime"]["thinProfileSha256"]}

    launcher = relocated / "planetiler-bundle.jar"
    copy_pinned(source, launcher, trusted_sha, source.stat().st_size)
    with zipfile.ZipFile(launcher) as archive:
        info = archive.getinfo("payload/distribution.json")
        require(0 < info.file_size <= MAXIMUM_MANIFEST_BYTES, "Embedded candidate manifest exceeds the size limit")
        raw = archive.read(info)
        manifest = candidate_manifest(raw)
    entry, = [file for file in manifest["files"] if file["path"] == manifest["entrypoint"]]
    return launcher, {"transport": "single-file", "pinnedMember": "wrapper", "sha256": trusted_sha,
                      "distributionSha256": hashlib.sha256(raw).hexdigest(), "entrypointSha256": entry["sha256"],
                      "thinProfileSha256": manifest["runtime"]["thinProfileSha256"]}


def finish_group(process):
    try:
        os.killpg(process.pid, signal.SIGTERM)
    except ProcessLookupError:
        pass
    try:
        process.wait(5)
    except subprocess.TimeoutExpired:
        pass
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass
    process.wait()


def run_step(work, directory, name, args, expected_rejection=None, timeout=180):
    log = work / (name + ".log")
    with log.open("x", encoding="utf-8") as output:
        with subprocess.Popen(args, cwd=directory, stdout=output, stderr=subprocess.STDOUT,
                              start_new_session=True, env=java_environment()) as process:
            try:
                status = process.wait(timeout)
            except (subprocess.TimeoutExpired, KeyboardInterrupt):
                finish_group(process)
                raise
    if expected_rejection is None:
        require(status == 0, f"{name} exited with {status}. See {log}")
    else:
        require(status != 0 and expected_rejection in log.read_text(encoding="utf-8", errors="replace"),
                f"{name} did not emit the managed command rejection. See {log}")
    return {"step": name, "exitCode": status, "log": log.name}


def parks_build_arguments(context, fixture, archive, scratch, receipt=None):
    args = [f"--working-directory={context}", f"--osm-path={fixture}", f"--output={archive}",
            "--layers=park_polygon", "--bounds=-77.2,38.7,-76.8,39.1", "--minzoom=8", "--maxzoom=10",
            "--threads=2", "--nodemap-type=sparsearray", "--nodemap-storage=mmap", "--free-osm-after-read=false",
            f"--tmpdir={scratch}"]
    if receipt is not None:
        args.append(f"--osm-receipt={receipt}")
    return args


def validate_parks(work, context):
    archive = work / "parks.mbtiles"
    report = read_json(context / "test-output/parks-qa.json")
    metadata = read_json(Path(str(archive) + ".build.json"))
    require((report["status"], report["tiles"], report["features"], report["errors"]) == ("pass", 2, 28, 0) and
            report["verificationMode"] == "deep" and report["layers"] == {"park_polygon": 28} and
            metadata["enabledLayers"] == ["park_polygon"] and
            metadata["osmPbfSourceRead"] is True and metadata["processingFailures"] == 0 and
            metadata["sdkGeometryFailureCount"] == 0,
            "Unexpected Washington parks fixture build or deep archive counts")
    return {"archive": archive.name, "archiveSha256": sha(archive), "tiles": 2, "features": 28, "errors": 0,
            "deepReport": "context/test-output/parks-qa.json"}


def validate_buildings(receipt):
    report = read_json(receipt)
    file, = report["files"]
    sample = file["schemaVerification"]
    require(report["status"] == "complete" and file["sha256"] == BUILDINGS_SHA256 and
            (sample["rows"], sample["sampleRows"], sample["crs"]) == (6, 6, "OGC:CRS84") and
            "geometry" in sample["schema"],
            "Unexpected Overture GeoParquet fixture receipt")
    return {"receipt": receipt.name, "rows": 6, "sampleRows": 6, "crs": "OGC:CRS84"}


def exercise(work, java, source, trusted_sha, host, osmium):
    parks = (FIXTURES / "washington-parks.osm.pbf").resolve(strict=True)
    buildings = (FIXTURES / "building-dateline-synthetic.parquet").resolve(strict=True)
    require(sha(parks) == PARKS_SHA256 and sha(buildings) == BUILDINGS_SHA256, "Checked-in fixture SHA-256 differs")
    context = work / "context"
    steps = []
    with tempfile.TemporaryDirectory(prefix="candidate-transport-", dir=work) as temporary:
        temporary = Path(temporary)
        cwd = temporary / "Separate working directory"
        cwd.mkdir()
        launcher, candidate = relocate_candidate(source, trusted_sha, temporary)
        command = [java, "-Xmx1536m", "-XX:ActiveProcessorCount=2", f"-Djava.io.tmpdir={temporary}",
                   f"-Drbt.bundle.cache={temporary / 'cache'}", "-jar", launcher]
        steps.append(run_step(work, cwd, "help", [*command, "--help"]))
        require("Planetiler RBT macOS regional qualification candidate" in (work / "help.log").read_text(encoding="utf-8"),
                "Transferred JAR did not report the expected launcher")
        steps.append(run_step(work, cwd, "init", [*command, "init", "--directory", context]))
        osm_status = {"status": "not-run", "reason": "No native Osmium path supplied"}
        osm_receipt = None
        if osmium is not None:
            osm_receipt = work / "parks-osm.source.json"
            osm_request = work / "osm-request.json"
            write_json(osm_request, {"schema": "bst.rbt.osm-import/v1", "scope": "regional", "input": str(parks),
                                    "sha256": PARKS_SHA256, "receipt": str(osm_receipt), "osmium": str(osmium),
                                    "workDirectory": str(temporary / "osm-check"), "checkReferences": "all"})
            steps.append(run_step(work, cwd, "import-osm", [*command, "import-osm", "--request", osm_request]))
            checked = read_json(osm_receipt)
            require(checked["status"] == "complete" and checked["sha256"] == PARKS_SHA256 and
                    checked["validation"]["references_checked"] == "all" and checked["validation"]["full_parse"] is True and
                    checked["validation"]["tool_sha256"] == sha(osmium), "Unexpected regional OSM fixture receipt")
            osm_status = {"status": "pass", "receipt": osm_receipt.name, "references": "all",
                          "osmiumSha256": checked["validation"]["tool_sha256"]}
        archive = work / "parks.mbtiles"
        steps.append(run_step(work, cwd, "parks-build", [
            *command, *parks_build_arguments(context, parks, archive, temporary / "sdk", osm_receipt),
        ]))
        steps.append(run_step(work, cwd, "parks-deep-verify", [
            *command, "verify", f"--working-directory={context}", archive,
            context / "test-output/parks-qa.json", "--mode", "deep", "--threads", "2",
        ]))
        park_proof = validate_parks(work, context)
        buildings_request = work / "buildings-request.json"
        buildings_receipt = work / "buildings.source.json"
        write_json(buildings_request, {"schema": "bst.rbt.overture-regional-buildings/v1", "release": "2026-11-18.0",
                                       "output": str(buildings_receipt), "sourceDescription": "Checked-in regional building fixture",
                                       "processingBounds": [179, 19, 180, 23],
                                       "files": [{"path": str(buildings), "sha256": BUILDINGS_SHA256}]})
        steps.append(run_step(work, cwd, "import-overture-buildings",
                              [*command, "import-overture-buildings", "--request", buildings_request]))
        building_proof = validate_buildings(buildings_receipt)
        for name in ("run", "render"):
            steps.append(run_step(work, cwd, f"reject-{name}", [*command, name, "--request", work / "absent-request.json"],
                                  expected_rejection=f"macOS regional candidate does not support {name}"))
        require(sha(parks) == PARKS_SHA256 and sha(buildings) == BUILDINGS_SHA256, "Fixture changed during qualification")
    return {"schema": "bst.rbt.macos-package-smoke/v1", "status": "pass", "completedUtc": datetime.now(timezone.utc).isoformat(),
            "host": host, "candidate": candidate,
            "parks": park_proof, "overture": building_proof, "osmImport": osm_status,
            "managedCommandsRejected": ["run", "render"], "temporaryTransportRetired": True, "steps": steps}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidate", required=True, type=Path, help="transferred standalone directory or single-file JAR")
    parser.add_argument("--sha256", required=True, help="trusted SHA-256 of distribution.json for a directory or of the wrapper JAR")
    parser.add_argument("--java", required=True, type=Path, help="native Java 25 executable")
    parser.add_argument("--expect-arch", required=True, choices=["arm64", "x86_64"])
    parser.add_argument("--work-root", required=True, type=Path, help="fresh work directory under an existing owned parent")
    parser.add_argument("--osmium", type=Path, help="native Osmium path for the optional regional import and reference check")
    args = parser.parse_args()
    try:
        # Reject the host before inspecting or copying the transferred application.
        require(platform.system() == "Darwin", "Native package qualification requires a macOS host")
        java = args.java.resolve(strict=True)
        host = probe_native_host(java, args.expect_arch)
        trusted_sha = args.sha256.lower()
        require(re.fullmatch(r"[a-f0-9]{64}", trusted_sha), "Supply a trusted SHA-256 digest")
        source = args.candidate.absolute()
        require(source.resolve(strict=True) == source and (source.is_dir() or source.is_file()),
                "Use the physical transferred candidate directory or JAR")
        osmium = args.osmium.resolve(strict=True) if args.osmium is not None else None
        require(osmium is None or (osmium.is_file() and os.access(osmium, os.X_OK)), "Use an executable native Osmium path")
        work = args.work_root.absolute()
        require(not work.exists() and not work.is_symlink(), "Use a fresh qualification work directory")
        parent = work.parent.resolve(strict=True)
        work = parent / work.name
        require(not source.is_dir() or not work.is_relative_to(source), "Keep qualification work outside the candidate directory")
        require(shutil.disk_usage(parent).free >= MINIMUM_FREE_BYTES, "Native package smoke requires 2 GiB free")
        work.mkdir(mode=0o700)
        write_json(work / "qualification.json", exercise(work, java, source, trusted_sha, host, osmium))
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile, subprocess.SubprocessError) as error:
        parser.exit(1, f"{error}\n")
    print(f"Native regional candidate checks passed. Receipt: {work / 'qualification.json'}")


if __name__ == "__main__":
    main()
