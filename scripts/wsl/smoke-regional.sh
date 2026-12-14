#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 4 ]]; then
  echo 'Usage: smoke-regional.sh JAVA PACKAGE OSM_FIXTURE WORK_DIRECTORY' >&2
  exit 2
fi
java=$1 package=$2 fixture=$3 work=$4
if (( EUID == 0 )) || ! read -r group </proc/self/cgroup || [[ $group != 0::/*.service ]]; then
  echo 'Run the regional smoke as an unprivileged user in a systemd cgroup v2 service.' >&2
  exit 1
fi
cgroup="/sys/fs/cgroup/${group#0::/}"
if [[ $(<"$cgroup/memory.max") != 2147483648 || $(<"$cgroup/memory.swap.max") != 0 ]]; then
  echo 'The regional smoke requires a 2 GiB cgroup memory cap and zero swap.' >&2
  exit 1
fi
printf 'Qualified %s with 2147483648 bytes of memory and zero swap\n' "$group"

export HOME="$work/home" TMPDIR="$work/tmp"
mkdir -- "$HOME" "$TMPDIR" "$work/cwd"
cd -- "$work/cwd"
launcher=("$java" -Xmx512m -XX:ActiveProcessorCount=2 "-Djava.io.tmpdir=$TMPDIR" -jar "$package/planetiler-rbt.jar")
"${launcher[@]}" --help
"${launcher[@]}" init --directory "$work/context"

python3 - "$package" "$fixture" "$work" <<'PY'
import hashlib
import json
from pathlib import Path
import sys

package, fixture, work = map(Path, sys.argv[1:])
manifest = json.loads((package / "distribution.json").read_text())
assert manifest["platform"] == "linux-x86_64", manifest
assert manifest["runtime"]["nativeGis"] is False, manifest
assert manifest["runtime"]["nativeGeometry"] is False, manifest
for item in manifest["files"]:
    path = package / item["path"]
    with path.open("rb") as stream:
        assert path.stat().st_size == item["bytes"] and hashlib.file_digest(stream, "sha256").hexdigest() == item["sha256"], item

assert hashlib.sha256(fixture.read_bytes()).hexdigest() == "0b5e7925ace0e21197b35a886fa52f404382b92dc9dd75435f3a4b34f5c59a93"
archive = str(work / "parks.mbtiles")
build = archive + ".build.json"
report = str(work / "context/test-output/parks-qa.json")
plan = {"schema": "bst.java-producer-run/v1", "context": str(work / "context"),
        "work": str(work / "run"), "memoryMiB": 2048,
        "steps": [
            {"id": "build-parks", "command": "build", "heapMiB": 1024, "threads": 2,
             "ownedScratch": True, "inputs": [str(fixture)], "outputs": [archive, build],
             "arguments": [f"--osm-path={fixture}", f"--output={archive}", "--layers=park_polygon",
                           "--bounds=-77.2,38.7,-76.8,39.1", "--minzoom=8", "--maxzoom=10", "--threads=2",
                           "--nodemap-type=sortedtable", "--nodemap-storage=mmap", "--free-osm-after-read=false",
                           "--tmpdir={attemptScratch}/sdk"]},
            {"id": "verify-parks", "command": "verify", "heapMiB": 512, "threads": 2,
             "inputs": [archive, build], "outputs": [report],
             "arguments": [archive, report, "--mode", "deep", "--threads", "2"]},
        ]}
(work / "parks-plan.json").write_text(json.dumps(plan))
underbounded = dict(plan, memoryMiB=1536, work=str(work / "unexpected-run"))
(work / "underbounded-plan.json").write_text(json.dumps(underbounded))
PY

if "${launcher[@]}" run --request "$work/underbounded-plan.json" >"$work/underbounded.log" 2>&1; then
  echo 'The producer accepted a cgroup memory cap above the requested ceiling.' >&2
  exit 1
fi
grep -F 'Linux producer requires a cgroup v2 with memory.max at or below memoryMiB and memory.swap.max=0' "$work/underbounded.log"
test ! -e "$work/unexpected-run"
"${launcher[@]}" run --request "$work/parks-plan.json"

python3 - "$work" <<'PY'
import json
from pathlib import Path
import sys

work = Path(sys.argv[1])
build = json.loads((work / "parks.mbtiles.build.json").read_text())
assert build["osmPbfSourceRead"] is True and build["enabledLayers"] == ["park_polygon"], build
assert build["processingFailures"] == 0 and build["sdkGeometryFailureCount"] == 0, build
receipt = json.loads((work / "run/result.json").read_text())
assert receipt["status"] == "complete" and receipt["completed"] == ["build-parks", "verify-parks"], receipt
assert receipt["kernel"] == {"cgroupMemoryMaxBytes": 2147483648, "cgroupMemorySwapMaxBytes": 0}, receipt
report = json.loads((work / "context/test-output/parks-qa.json").read_text())
assert report["status"] == "pass" and report["tiles"] == 2 and report["errors"] == 0, report
assert report["features"] == 28 and report["layers"] == {"park_polygon": 28}, report
print("Deep fixture validation passed with 2 tiles, 28 park feature instances and zero errors.")
PY
