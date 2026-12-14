#!/usr/bin/env python3
"""Rebuild the exact pinned Planetiler SDK with native Linux Java and Maven."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parents[2]


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify_sdk(path, pin):
    if path.is_symlink() or not path.is_file() or path.stat().st_size != pin["bytes"] or sha(path) != pin["sha256"]:
        raise ValueError(f"Planetiler SDK differs from its original length or SHA-256: {path}")


def run(command, cwd, env, log, timeout=180):
    log.write(f"$ {shlex.join(map(str, command))}\n")
    log.flush()
    with subprocess.Popen(command, cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                          stdout=log, stderr=subprocess.STDOUT, start_new_session=True) as process:
        try:
            code = process.wait(timeout=timeout)
        except (KeyboardInterrupt, subprocess.TimeoutExpired):
            os.killpg(process.pid, signal.SIGTERM)
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()
            raise
    if code:
        raise subprocess.CalledProcessError(code, command)


def check_toolchain(java_home, maven, env, java_version, maven_version):
    if platform.system() != "Linux" or platform.machine() != "x86_64":
        raise ValueError("SDK source recovery requires native Linux x86-64")
    release = (java_home / "release").read_text(encoding="utf-8").splitlines()
    if f'IMPLEMENTOR_VERSION="Temurin-{java_version}"' not in release:
        raise ValueError(f"Install Eclipse Temurin JDK {java_version} for Linux x86-64")
    for program in ("java", "javac"):
        with (java_home / "bin" / program).open("rb") as stream:
            elf = stream.read(20)
        if elf[:6] != b"\x7fELF\x02\x01" or elf[18:20] != b"\x3e\x00":
            raise ValueError(f"Expected a native Linux x86-64 {program} executable")
    version = subprocess.check_output([maven, "-Dstyle.color=never", "--version"], env=env, text=True, timeout=30)
    if not re.search(r"Apache Maven " + re.escape(maven_version) + r"(?:\s|$)", version):
        raise ValueError(f"Install Apache Maven {maven_version}")
    return version


def recover(pin, java_version, java_home, maven, output, work_root):
    source_build = pin["sourceBuild"]
    recipe = ROOT / source_build["zipRecipe"]
    if not recipe.is_file() or sha(recipe) != source_build["zipRecipeSha256"]:
        raise ValueError("Planetiler ZIP recipe checksum differs from the toolchain lock")
    output.parent.mkdir(parents=True, exist_ok=True)
    output = output.parent.resolve(strict=True) / output.name
    if output.exists() or output.is_symlink():
        verify_sdk(output, pin)
        return
    if shutil.disk_usage(work_root).free < 3 * 1024**3:
        raise ValueError("Planetiler source recovery needs 3 GiB free for checkout, build and reserve")
    env = os.environ | {"JAVA_HOME": str(java_home), "GIT_TERMINAL_PROMPT": "0", "LC_ALL": "C.UTF-8"}
    version = check_toolchain(java_home, maven, env, java_version, source_build["mavenVersion"])
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", prefix=output.name + ".bootstrap-",
                                     suffix=".log", dir=output.parent, delete=False) as log:
        print(f"Building pinned Planetiler source; progress log: {log.name}", flush=True)
        log.write(version)
        with tempfile.TemporaryDirectory(prefix="rbt-planetiler-source-", dir=work_root) as directory:
            work = Path(directory)
            source = work / "source"
            git = ["git", "-c", "core.autocrlf=false"]
            run([*git, "init", "--quiet", source], work, env, log)
            run([*git, "remote", "add", "origin", source_build["repository"]], source, env, log)
            run([*git, "fetch", "--quiet", "--depth", "1", "origin", pin["version"]], source, env, log)
            run([*git, "checkout", "--quiet", "--detach", "FETCH_HEAD"], source, env, log)
            commit = subprocess.check_output([*git, "rev-parse", "HEAD"], cwd=source, env=env, text=True).strip()
            submodule_path = source / "planetiler-openmaptiles"
            submodule_commit = source_build["openMapTilesCommit"]
            gitlink = subprocess.check_output([*git, "ls-tree", "HEAD", "--", submodule_path.name],
                                              cwd=source, env=env, text=True).strip()
            if commit != pin["version"] or gitlink != f"160000 commit {submodule_commit}\t{submodule_path.name}":
                raise ValueError("Planetiler source commit or OpenMapTiles submodule pin differs")
            run([*git, "submodule", "update", "--init", "--depth", "1", "--", submodule_path.name], source, env, log)
            submodule = subprocess.check_output([*git, "rev-parse", "HEAD"], cwd=submodule_path, env=env, text=True).strip()
            if submodule != submodule_commit:
                raise ValueError("OpenMapTiles checkout differs from the locked commit")
            run([maven, "-B", "-ntp", "-Pflatten", "-Dspotless.check.skip=true", "-DskipTests",
                 f"-Dmaven.repo.local={work / 'maven'}", "package"], source, env, log, timeout=1200)
            restored = work / pin["archive"]
            run([sys.executable, "-B", ROOT / "scripts/planetiler-sdk-archive.py", "restore",
                 source / source_build["assembly"], recipe, restored], work, env, log)
            verify_sdk(restored, pin)
            # Publish from the same directory as the destination and preserve a concurrent exact install.
            with tempfile.TemporaryDirectory(prefix=".planetiler-sdk-", dir=output.parent) as stage:
                incoming = Path(stage) / pin["archive"]
                shutil.copyfile(restored, incoming)
                verify_sdk(incoming, pin)
                try:
                    os.link(incoming, output)
                except FileExistsError:
                    verify_sdk(output, pin)
            retained_bytes = sum(path.stat().st_size for path in work.rglob("*") if path.is_file())
            log.write(f"Restored exact SDK SHA-256 {pin['sha256']}\n")
        log.write(f"Removed {retained_bytes} bytes of isolated source and dependency scratch\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=os.environ.get("JAVA_HOME"), required="JAVA_HOME" not in os.environ)
    parser.add_argument("--maven", default="mvn", help="path to Maven 3.9.11 or its command on PATH")
    parser.add_argument("--work-root", type=Path, default=Path(tempfile.gettempdir()))
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    lock = json.loads((ROOT / "config/toolchain-lock.json").read_text(encoding="utf-8"))
    pins = {tool["id"]: tool for tool in lock["tools"]}
    pin = pins["planetiler"]
    output = args.output or ROOT / ".tools/planetiler" / pin["archive"]
    maven = shutil.which(args.maven)
    if maven is None:
        parser.error("Locate installed Maven with --maven")
    recover(pin, pins["jdk"]["version"], args.java_home.resolve(strict=True), Path(maven).resolve(strict=True),
            output, args.work_root.resolve(strict=True))
    print(f"READY planetiler {pin['version']} {pin['sha256']} {output}")


if __name__ == "__main__":
    main()
