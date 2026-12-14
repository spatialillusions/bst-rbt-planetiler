# Linux WSL smoke test

On 2026-12-10, the thin Java profile built two small fixture archives on Ubuntu
26.04.1 LTS under WSL2 x86-64. The same run exercised the current published
Windows directory. Its main JAR rejected Linux during both `init` and `build`,
before creating a context or opening the input PBF. The separate Linux x64
regional package uses its own runtime bindings.
[Publication readiness](publication-readiness.md)

## Relocatable Linux packages

The Linux publisher assembles a runnable `planetiler-rbt.jar` with its pinned
Planetiler SDK, DuckDB JDBC, Linux SQLite library, source context resources and
licenses. The distribution manifest records each file's size and SHA-256.
Assembly uses Python 3.11 or later. Runtime commands use a native Linux Java 25
installation. Supply native Osmium separately for OSM import and extraction.

The publisher defaults to `x86_64`. For the regional package on arm64 Linux,
add `--architecture aarch64` and use an arm64 Linux Java 25 runtime and
Osmium. The launcher checks the package against the operating system and Java
architecture. The optional pinned GIS and geometry assets require `x86_64`.

```bash
repo=/mnt/d/path/to/bst-rbt-planetiler
package=/absolute/fresh-parent/rbt-linux-x64
python3 "$repo/scripts/wsl/publish-linux-standalone.py" \
  --profile /absolute/build/planetiler-rbt-0.1.0-SNAPSHOT.jar \
  --sdk "$repo/.tools/planetiler/planetiler-d88cf89.jar" \
  --duckdb "$repo/.tools/maven-repository/org/duckdb/duckdb_jdbc/1.5.6.0/duckdb_jdbc-1.5.6.0.jar" \
  --destination "$package"

java=/absolute/linux-jre/bin/java
jar="$package/planetiler-rbt.jar"
"$java" -jar "$jar" init --directory /absolute/linux-work/context
"$java" -Xmx512m -jar "$jar" import-osm --request /absolute/linux-work/import-osm.json

# The render request sets memoryMiB to 2048 and heapMiB to 1024.
systemd-run --user --wait --collect --pipe \
  --property=MemoryMax=2048M --property=MemorySwapMax=0 \
  "$java" -Xmx512m -jar "$jar" render --request /absolute/linux-work/render.json
```

Use the Linux paths and file identities recorded by the local import
commands. The [public source and render request examples](build-with-your-own-sources.md)
describe the request fields. Include the OSM layers explicitly in a render
request for the selected OSM-layer workflow. For a regional building-only
render, import the local GeoParquet with `import-overture-buildings`, select
`building_polygon`, and bind the receipt as `auxiliary.buildingsManifest`.

The package was tested after moving its directory to a path containing a
space and invoking `java -jar` from a separate working directory. It initialized
a context, imported the pinned Monaco PBF, and rendered both archive formats
under a 2 GiB cgroup. Deep MBTiles validation passed for 10 tiles and 918
feature instances with zero errors. All stored tile payloads matched the
Windows Monaco baseline. The package also closed all references for a bounded
extract of the complete river fixture. Osmium reported missing reference objects
for the tighter Monaco crop and the command withheld its receipt. A fresh
unbounded render was rejected, and an accepted PMTiles render was reusable.

The same package imported the synthetic dateline building fixture using the
bundled DuckDB JDBC Linux library. The import verified the checksum, GeoParquet
schema and six sample rows. The building-only public render skipped the OSM
reader. Deep validation passed for four tiles and six feature instances with
zero errors. The local `linux-package-20261210/evidence` folder records the
package manifest, both workflows, platform checks, and archive comparisons.

The arm64 regional package was exercised with a native AArch64 Java 25 runtime
through QEMU user-mode emulation on WSL. In a 2 GiB no-swap cgroup it rendered
Monaco in both formats from a transferred OSM receipt. Deep validation found
10 tiles with 918 features and zero errors. MBTiles was byte-identical to the
Windows baseline, and independent comparison matched PMTiles tile bytes and
layer schemas. The local plan checksum changed the compressed PMTiles metadata
length and the following directory offset by two bytes. The same package
verified six rows of the regional GeoParquet fixture through bundled DuckDB
JDBC. Qualification on physical arm64 hardware remains open.

Select the optional x86-64 native assets below to enable GIS-backed source
preparation and the native geometry workers.

## Local package fixture

Run the checked-in Washington parks fixture with a relocated base x86-64
package and a fresh work directory. The smoke checks the package inventory,
confirms a request with a smaller memory allowance is rejected, and deeply
validates the two-tile archive. [Qualification script](../scripts/wsl/smoke-regional.sh)

```bash
smoke=$(mktemp -d /absolute/owned-work/fixture.XXXXXXXX)
systemd-run --user --wait --collect --pipe \
  --property=MemoryMax=2147483648 --property=MemorySwapMax=0 \
  --property=RuntimeMaxSec=180 --property=KillMode=control-group \
  bash "$repo/scripts/wsl/smoke-regional.sh" "$java" "$package" \
  "$repo/src/test/resources/fixtures/washington-parks.osm.pbf" "$smoke"
```

## Recover the pinned Ubuntu GIS packages

The six locked Ubuntu 26.04 packages are in the `resolute/universe` release
pocket. If your configured mirror no longer offers the pinned versions, run
the recovery command from an Ubuntu host with Python 3, APT and the system
`ubuntu-keyring`. Run it as your usual user. APT verifies Canonical's signed
snapshot index using an isolated APT configuration, and the script verifies
the downloaded archives against the GIS lock. [Ubuntu Snapshot Service](https://ubuntu.com/os/docs/latest/how-to/software/updates/snapshot-service/) · [Linux GIS lock](../config/linux-gis-lock.json)

```bash
cache=/absolute/work/ubuntu-2604-gis-debs
python3 "$repo/scripts/wsl/recover-linux-gis-packages.py" --destination "$cache"
```

If the snapshot service is temporarily unavailable, add `--release-archive`
to try Canonical's normal release archive. This works only while that archive
still offers all six versions. Both paths use the same signature and checksum
checks.

Keep that six-file directory and the checkout or release lock used to verify
it. On an offline Ubuntu 26.04 x86-64 host, verify the directory before using
it. Install only after reviewing APT's proposed transaction.

```bash
python3 "$repo/scripts/wsl/recover-linux-gis-packages.py" --verify "$cache"
(
  cd "$cache"
  apt-get --simulate install --no-install-recommends ./*.deb
  sudo apt-get --no-download install --no-install-recommends ./*.deb
)
```

The directory holds the six locked archives. Offline installation also needs
their dependencies already installed or available in the target host's APT
cache. If APT reports missing dependencies, prepare those dependencies for that
host before retrying. Use the same pinned build of Ubuntu when preparing multiple
hosts. The GIS preparer below checks installed package versions, hashes, data
inventories and the required native drivers before staging.

For offline staging, also retain the locked PROJ header and pass
`--header-source /absolute/cache/geodesic.h`. For bundled Spatial, keep the
locked upstream gzip and pass `--spatial-archive /absolute/cache/spatial.duckdb_extension.gz`
to the preparer. For external Spatial, use the cache setup below and transfer
the verified extension to the offline user's DuckDB cache. The staging script
and Java launcher verify the bytes they use.

## Native GIS and geometry package

The native variant uses the pinned Ubuntu 26.04 x86-64 GDAL, PROJ and
preparation GEOS libraries. The staging command checks the host packages,
library hashes and data inventories. It stages the PROJ header and signed Linux
DuckDB Spatial extension. The separate geometry stages supply GEOS 3.15.0 for
the worker and the compiled Wagyu module. [Linux GIS lock](../config/linux-gis-lock.json) · [Native worker staging](linux-native-geometry-workers.md)

```bash
python3 "$repo/scripts/wsl/prepare-linux-gis.py" --destination /absolute/work/linux-gis
python3 "$repo/scripts/wsl/publish-linux-standalone.py" \
  --profile /absolute/build/planetiler-rbt-0.1.0-SNAPSHOT.jar \
  --sdk "$repo/.tools/planetiler/planetiler-d88cf89.jar" \
  --duckdb "$repo/.tools/maven-repository/org/duckdb/duckdb_jdbc/1.5.6.0/duckdb_jdbc-1.5.6.0.jar" \
  --gis-assets /absolute/work/linux-gis \
  --geometry-assets /absolute/work/geometry-stages \
  --destination /absolute/fresh-parent/rbt-linux-native
```

The geometry staging root contains `geos-worker/` and `wagyu-worker/`. Supply
the installed package's `native/native-geodesic-linux.json` where a source
request asks for `gdalConfiguration`. Use
`native/spatial.duckdb_extension` where a request requires an explicit Spatial
extension path. The launcher checks staged files and pinned host dependencies
before it starts GIS-backed commands.

### Native package with Spatial obtained from DuckDB

Pass `--spatial-delivery external` to both `prepare-linux-gis.py` and
`publish-linux-standalone.py` in the commands above. This variant packages the
same host GIS bindings, JDBC runtime and optional geometry workers. The Spatial
extension comes directly from DuckDB. Its upstream URL, archive and payload
hashes, and byte counts are pinned in the installed `native/linux-gis-lock.json`.

On the qualified Linux x86-64 host, install the pinned extension once as the user
who runs Java. The following setup is for the current 1.5.6 pin.

```bash
(
  set -euo pipefail
  cache="$HOME/.duckdb/extensions/v1.5.6/linux_amd64"
  mkdir -p "$cache"
  work=$(mktemp -d "$cache/.rbt-spatial.XXXXXX")
  trap 'rm -rf -- "$work"' EXIT
  curl --fail --location --output "$work/spatial.gz" \
    https://extensions.duckdb.org/v1.5.6/linux_amd64/spatial.duckdb_extension.gz
  cd "$work"
  printf '%s  %s\n' 3aa7e084efff1ceb71218b3bf75911a2ff519f9530547be87f6729f3cd7a1b6a spatial.gz | sha256sum --check
  gzip -dc spatial.gz > spatial.duckdb_extension
  printf '%s  %s\n' bcaa2dd6b967b20985bf34aef3f9f1c04621d81546580cf6ee897c388bdd67c0 spatial.duckdb_extension | sha256sum --check
  mv -T -- spatial.duckdb_extension "$cache/spatial.duckdb_extension"
)
```

After setup, use the same `java -jar /absolute/package/planetiler-rbt.jar build …`
or other native-package command. The launcher checks the installed extension
against the packaged lock and binds a verified private copy before starting its
worker. The launcher resolves the cache from Java's `user.home`. Preparation
commands can use the default binding without an explicit Spatial path. If an
existing request supplies a path, its file must match the pinned digest. The
worker still loads the verified private copy.

For `doctor`, use a 2 GiB no-swap cgroup. The test exercises GEOS union and
MakeValid, Wagyu cleanup, water union and OGR repair under that shared ceiling.
An independent WSL test used `acquire static` offline, `prepare-sources`, and
`prepare-adapters` on the vendored Natural Earth physical centerlines. The
adapter retained all 460 records. `render` combined it with a transferred
Monaco OSM receipt and produced 4 tiles with 111 barrier features. A second
render over the Alpine region exercised the prepared source directly and
produced 147 tiles with 158 `physical_labels` features. Deep archive validation
reported zero errors for both renders. Both used a 2 GiB Java heap inside a
4 GiB cgroup. The separate `doctor` run exercised the bounded workers.
[Linux worker memory limits](linux-native-geometry-workers.md)

Full Linux planet production and native macOS packages still need qualification.

## Full regional render from local raw sources

The Linux x64 native package regenerated the Stockholm inputs in a fresh WSL
context. It adopted 19 local static sources with zero network bytes, prepared
the Natural Earth and coastline adapters, and used frozen NGA captures to
build administration, hydrography and the places index. It verified the
regional Overture GeoParquet and regenerated the ABT inputs from the local
land-cover export and Natural Earth bathymetry. [All-layer preparation](prepare-full-render.md)

The strict-NGA render selected all 63 layers. In an 8 GiB no-swap cgroup it
produced 51 tiles with 44,206 features in 22 populated layers. Deep validation
reported zero errors. The archive was byte-identical to one pre-change Windows
result. The other differed in one ocean polygon. The Linux DISDI adapter
passed normal preparation. Its separate historical fingerprint check failed
because 20 polygons linearized differently with Linux GDAL 3.12.2. The
Stockholm tile comparison found no DISDI differences. [Platform coverage and comparison](publication-readiness.md)

### Reproduce historical DISDI geometry

The public JAR passed the historical deep DISDI check on Linux x86-64 when
using GDAL 3.13.3. The test used the OSGeo `ubuntu-small-3.13.3` image's amd64
manifest `sha256:44fee7d4f9be0966851d7b14a0a387216897d8347f9e0ebc4e812f7217bc39d6`.
All 831 points and the normalized geometries for all 825 polygons matched the
Windows reference. Fifteen polygons had different raw WKB encodings. The
default Linux native bundle uses its pinned Ubuntu runtime. Keep the historical adapter and receipt if they already meet
your requirements. [Official OSGeo GDAL image](https://github.com/orgs/OSGeo/packages/container/package/gdal)

To regenerate that adapter, supply the verified GDAL 3.13.3 layout through
`gdalConfiguration` in the `prepare-sources` and `prepare-adapters` requests.
The layout points to the pinned shared library and the matching GDAL and PROJ
data. The qualified configuration used the following fields. Replace
`/absolute/gdal3133` with the root of your verified private extraction.

```json
{
  "gdalVersion": "3.13.3",
  "gdalLibrary": "/absolute/gdal3133/usr/lib/x86_64-linux-gnu/libgdal.so.39.3.13.3",
  "gdalLibrarySha256": "38e4fb433c28c233d1c2a1adaab9a8ed226e8256958709028106a0eb929974a2",
  "gdalData": "/absolute/gdal3133/usr/share/gdal",
  "projData": "/absolute/gdal3133/usr/local/gdal-internal/share/proj",
  "projDb": "/absolute/gdal3133/usr/local/gdal-internal/share/proj/proj.db",
  "projDbSha256": "f259f05a6b0d770ce84c04650869e9f1cfa590ab22df7b8106191eb71816a524"
}
```

The test used Ubuntu 26.04 and exposed the verified companion libraries to
that Java process through `LD_LIBRARY_PATH`. Select
`sources: ["disdi"]` and `deep: true` for `prepare-adapters`. Use a fresh
context and the same pinned DISDI raw download. [Raw readers and vector adapters](java-source-acquisition.md#raw-preparation-and-vector-adapters)

## Linux x64 dam preparation fixture

Both Linux x64 packages include `prepare-dam-targets` and `prepare-dams`.
Supply a native Osmium executable for `prepare-dam-targets` and use the exact
package that will consume the index. The index receipt binds the producer
JAR, Planetiler SDK, OSM source, and mapping settings. [Source requests and output receipts](java-source-acquisition.md)

Create a producer plan with `prepare-dam-targets --request TARGETS.json`
followed by `prepare-dams`. For the checked-in
`europe-dam-recovery-extension-20261028.osm.pbf` fixture, set `memoryMiB` to
`2048`, use `heapMiB` of `512` for the target step and `768` for the index
step, and pass these options to the index step alongside its input and
output paths.

```text
--bounds=world --source-geometry-policy=repair --tag-compatibility=reference-2026-09
--node-coordinates=imposm --jts-graph-keys=legacy --threads=2
--storage=mmap --nodemap-type=sortedtable --nodemap-storage=mmap --multipolygon-geometry-storage=mmap
--maximum-target-input-bytes=2097152 --maximum-index-bytes=8388608 --maximum-targets=1000
```

```bash
systemd-run --user --wait --collect --pipe \
  --property=MemoryMax=2147483648 --property=MemorySwapMax=0 \
  "$java" -Xmx512m -jar "$jar" run --request /absolute/linux-work/dam-plan.json
```

Use the memory-mapped stores for this constrained fixture. The SDK's default
RAM stores exhausted the 768 MiB worker heap. Fixture qualification checks
complete OSM references and opens the SQLite index using the exact producing
package. The expected index contains two targets and three dependency envelopes.

## Earlier thin-JAR public country render on WSL

The thin Java workflow imported the local Geofabrik Monaco extract with native
Osmium 1.19.0 on Ubuntu 26.04.1 LTS under WSL2 x86-64. The import checked the
publisher MD5, pinned SHA-256, full PBF parse and node references. The public
command rendered five OSM layers at zooms 0–13 to both MBTiles and PMTiles
under a 2 GiB cgroup v2 with swap disabled. A fresh render outside a bounded
cgroup was rejected. Reopening the accepted PMTiles request reused its result.

Deep MBTiles validation passed for 10 tiles and 918 feature instances with
zero errors. All 10 tile coordinates and stored compressed payloads matched
the Windows standalone Monaco baseline. The SHA-256 of the concatenated
stored payloads in coordinate order was
`f86943e9a2d1888af329d3add51948354dabce35dc25ea2b7a873fe1451b6c95`.
The 35,542-byte PMTiles passed the public command's archive readback and had
SHA-256 `1752185e6a869f29db6770ae8ecf4d18e25df8e6ae5d8c50e619046d52b53e03`.
The local `wsl-public-20261210/evidence` folder retains the import and render
receipts, cgroup limits, deep validation, the comparison, and both small
archives. The temporary Linux runtime, source context and build stores were
retired after verification.

Use the [thin launcher](../scripts/wsl/rbt-thin.sh) with a native Linux Java 25
runtime, the current Maven profile JAR, and the matching Planetiler SDK and
DuckDB JDBC JARs. The launcher defaults to the repository build paths.
`RBT_PLANETILER_JAR` and `RBT_DUCKDB_JAR` override the library paths when the
JARs are stored elsewhere. Copy the publication's `resources` into a fresh
Linux-owned context. Use absolute Linux paths in import and render requests.
Create the import receipt under Linux so that it records the local file identity
and native Osmium executable. [Public source and render requests](build-with-your-own-sources.md)

```bash
repo=/mnt/d/path/to/bst-rbt-planetiler
export RBT_CONTEXT=/absolute/linux-work/context
export RBT_JAVA=/absolute/linux-jre/bin/java
export RBT_PROFILE_JAR=/absolute/build/planetiler-rbt-0.1.0-SNAPSHOT.jar
export RBT_HEAP_MIB=512
published=/absolute/windows-publication
mkdir -p "$RBT_CONTEXT"
cp -R "$published/resources/." "$RBT_CONTEXT/"

bash "$repo/scripts/wsl/rbt-thin.sh" import-osm \
  --request /absolute/linux-work/import-osm.json

# The render request sets memoryMiB to 2048 and heapMiB to 1024.
systemd-run --user --wait --collect --pipe \
  --property=MemoryMax=2048M --property=MemorySwapMax=0 \
  "--setenv=RBT_CONTEXT=$RBT_CONTEXT" "--setenv=RBT_JAVA=$RBT_JAVA" \
  "--setenv=RBT_PROFILE_JAR=$RBT_PROFILE_JAR" "--setenv=RBT_HEAP_MIB=$RBT_HEAP_MIB" \
  /bin/bash "$repo/scripts/wsl/rbt-thin.sh" render \
  --request /absolute/linux-work/render.json
```

The producing `render` and `run` paths verify the active Linux cgroup's
`memory.max` and `memory.swap.max` before launching a worker. Use
`systemd-run --user` on WSL with its user service manager active or supply
an equivalent cgroup v2 with a finite cap within the request's `memoryMiB`
and swap disabled. Choose matching limits to leave the requested headroom
available to the render. Set `RBT_HEAP_MIB` for the supervisor. The worker's
heap is set by the render request.

A packaged managed diagnostic also passed with a shared 4 GiB cgroup and
`-Drbt.linux_worker_group_memory_mib=4096` placed before `-jar`. The worker
receipts record the actual shared limit and disabled swap. The default 2 GiB
worker limit rejected the same 4 GiB cgroup without the opt-in. The renderer
rejected a 3 GiB allowance with the opt-in before opening its output. The same
package rendered Monaco in both formats from a transferred OSM receipt. Deep
validation found 10 tiles and 918 feature instances, and independent comparison
confirmed that the MBTiles file and the PMTiles tile payloads matched the
Windows baseline. [Linux worker memory limits](linux-native-geometry-workers.md)

The earlier thin-JAR check covers selected OSM layers and uses a separately
installed native Osmium. See the native package qualification above for
the additional Linux GIS and geometry coverage. A complete Linux planet render
and native macOS execution remain unqualified.

## Earlier fixture checks

| Linux check | Result |
| --- | --- |
| Published Windows standalone JAR | Both commands exited 1 with `Standalone distribution targets windows-x86_64; current Java reports Linux (amd64)`. |
| Thin profile, local OSM park fixture, zooms 8–10 | Deep validation passed with 2 tiles, 28 feature instances and zero errors. The receipt confirms the OSM PBF reader ran. |
| Thin profile, synthetic local Overture building store, zooms 11–13 | Manifest preparation, build and deep validation passed with 4 tiles, 6 feature instances and zero errors. The receipt confirms the OSM PBF reader was skipped. |

The two park tiles matched the Windows standalone smoke test at both tile
coordinates. The stored compressed payloads and decoded MVT payloads matched
byte for byte. The SHA-256 of the concatenated stored payloads in coordinate
order was
`6016a2eba7ebb9f1b70df84320f460e80f06bf5c9d32f9793ce9c200a86ec7b3`
on both systems. The comparison covers tile payloads. Archive metadata and
SQLite file layout were outside its scope.

The Linux run used the Temurin 25.0.5.1+2 x86-64 JRE. The Java executable was
ELF and reported `os.name=Linux` and `os.arch=amd64`. The 61,751,939-byte JRE
archive was verified before extraction with SHA-256
`2edef9e4f81ec5ee426d023336d4cfbd7b4644e99884e7a73a6a867b70b17acf`.
The run used a private extraction and removed the archive after verification.
[Temurin release](https://github.com/adoptium/temurin25-binaries/releases/tag/jdk-25.0.5.1%2B2)

## Reproduce the checks

Use a native Linux x64 Java 25 executable, the completed Maven profile JAR, the
original pinned Planetiler SDK JAR and a fresh standalone publication of the
same source. The thin profile JAR comes from the current Windows build
toolchain. The Linux smoke test uses that Java bytecode with the SDK's Linux
SQLite support. Set the input paths below to existing files. Create a fresh
owned work root with room for SQLite and SDK scratch.
[Build script](../scripts/Build.ps1) · [Standalone publisher](../scripts/Publish-Standalone.ps1) ·
[SDK pin](../config/toolchain-lock.json)

```bash
repo=/mnt/d/path/to/bst-rbt-planetiler
java=/absolute/linux-jre/bin/java
thin=/absolute/build/planetiler-rbt-0.1.0-SNAPSHOT.jar
sdk="$repo/.tools/planetiler/planetiler-d88cf89.jar"
published=/absolute/windows-publication
work=$(mktemp -d /absolute/owned-scratch/rbt-wsl.XXXXXX)
fixtures="$repo/src/test/resources/fixtures"
pbf="$fixtures/washington-parks.osm.pbf"

file "$java"
"$java" -XshowSettings:properties -version
sha256sum "$thin" "$sdk" "$published/planetiler-rbt.jar" "$pbf"

# These return exit 1 with the Windows x64 platform message.
"$java" -jar "$published/planetiler-rbt.jar" init --directory "$work/rejected"
"$java" -Xmx1g -jar "$published/planetiler-rbt.jar" build \
  --osm-path="$pbf" --output="$work/rejected.mbtiles" --layers=park_polygon

context="$work/context"
mkdir -p "$context/test-output" "$context/test-data" "$work/tmp"
cp -R "$published/resources/." "$context/"
cd "$context"

vm=("$java" -Xmx1g -XX:ActiveProcessorCount=2 --enable-native-access=ALL-UNNAMED
    "-Djava.io.tmpdir=$work/tmp" "-Drbt.profile.path=$thin"
    "-Drbt.profile.sha256=$(sha256sum "$thin" | cut -d ' ' -f 1)" -cp "$thin:$sdk")
base=org.releasablebasemaptiles.rbt
clean=(env -i PATH=/usr/bin:/bin LANG=C.UTF-8)

"${clean[@]}" "${vm[@]}" "$base.RbtMain" \
  --osm-path="$pbf" --output="$context/test-output/parks.mbtiles" \
  --layers=park_polygon --bounds=-77.2,38.7,-76.8,39.1 \
  --minzoom=8 --maxzoom=10 --threads=2 --nodemap-type=sortedtable \
  --nodemap-storage=mmap --free-osm-after-read=false
"${clean[@]}" "${vm[@]}" "$base.ValidateArchive" \
  "$context/test-output/parks.mbtiles" "$context/test-output/parks-qa.json" \
  --mode deep --threads 2
```

For the building check, use the test GeoParquet fixture and create its synthetic
catalog and receipt in the same disposable workspace. The Python snippet
writes test data only. The build, manifest preparation and deep validation
run in Java. The production path uses original acquisition evidence.
[Production Overture workflow](build-with-your-own-sources.md)

```bash
store="$work/synthetic-overture"
mkdir "$store"
cp "$fixtures/building-dateline-synthetic.parquet" "$store/synthetic.parquet"
python3 - "$context" "$store" "$work" <<'PY'
from pathlib import Path
import hashlib
import json
import sys

context, store, work = map(Path, sys.argv[1:])
shard = store / "synthetic.parquet"
data = shard.read_bytes()
url = "https://example.invalid/synthetic-buildings.parquet"
(context / "config/auxiliary-sources.json").write_text(json.dumps({
    "overtureRelease": "synthetic",
    "entries": [{"id": "synthetic-building", "product": "buildings/building",
                 "path": "overture/synthetic.parquet", "format": "geoparquet",
                 "expectedBytes": len(data), "url": url}],
}))
shard.with_suffix(".parquet.source.json").write_text(json.dumps({
    "status": "complete", "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(),
    "url": url,
}))
(work / "prepare-buildings.json").write_text(json.dumps({
    "context": str(context), "store": str(store), "output": str(work / "verified-buildings.json"),
    "scope": "regional", "processingBounds": [179, 19, 180, 23],
}))
PY

"${clean[@]}" "${vm[@]}" "$base.PrepareOvertureInputs" \
  --request "$work/prepare-buildings.json"
"${clean[@]}" "${vm[@]}" "$base.RbtMain" \
  --osm-path="$pbf" --output="$context/test-output/buildings.mbtiles" \
  --layers=building_polygon --buildings-mode=raw \
  --buildings-manifest="$work/verified-buildings.json" \
  --bounds=179,19,180,23 --minzoom=11 --maxzoom=13 --threads=2
"${clean[@]}" "${vm[@]}" "$base.ValidateArchive" \
  "$context/test-output/buildings.mbtiles" "$context/test-output/buildings-qa.json" \
  --mode deep --threads 2
```

The build receipts record zero processing failures and zero SDK geometry
failures. The fixture run leaves full-source preparation, the native GIS and
geometry workers, Windows-style worker memory limits and a complete regional
end-to-end build unqualified. The local verification
journal's `wsl-test/evidence` folder retains the runtime and command logs,
archive and build receipts, small fixture archives, and the per-tile
`parks-windows-wsl-comparison.json`. The extracted JRE, disposable context and
scratch store were retired after the Java processes closed. The same folder
retains `cleanup.json` with that disposition.
[Publication readiness](publication-readiness.md)
