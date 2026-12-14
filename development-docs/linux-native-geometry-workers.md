# Linux native geometry workers

The Java geometry worker uses GEOS 3.15.0 CAPI 1.21.0 and the pinned
Tippecanoe/Wagyu integer-ring kernel on Linux x86-64. The worker's GEOS
version matches Windows. GIS preparation can use its separately pinned
GEOS. The qualified Linux libraries require Java 25, glibc and runtime
libraries from GCC 15. [GEOS worker lock](../config/linux-geos-worker.json) ·
[GEOS package](https://anaconda.org/conda-forge/geos/files) ·
[GEOS release](https://github.com/libgeos/geos/releases/tag/3.15.0)

## Stage native assets

Use an owned, existing parent directory and the archive named in the GEOS
lock. The staging command verifies the archive and each selected member. It
copies the GEOS license next to the libraries. The Wagyu build checks the
vendored source, extracted functions, C++ driver and supplied compiler digest.
It writes the shared library digest into the runtime lock. Windows and Linux
use the same Wagyu source and C++ driver.

```bash
repo=/absolute/path/to/bst-rbt-planetiler
work=/var/tmp/owned-geometry

python3.14 "$repo/scripts/wsl/prepare-linux-geos-worker.py" \
  --archive "$work/geos-3.15.0-hee9eb32_1.conda" \
  --output-directory "$work/geos-worker"

# Choose an owned path under /var/tmp or the repository's test-output directory.
python3 "$repo/scripts/build-wagyu-kernel.py" \
  --output-directory "$work/wagyu-worker" \
  --linux-compiler /usr/bin/x86_64-linux-gnu-g++-15 \
  --linux-compiler-sha256 e6718f7e0c7d057c3ff77b550c603da9bc4030e3ede3c053705acce1293dbe4d
```

For a thin Java invocation, bind the generated locks with
`-Drbt.geometry_geos_config=$work/geos-worker/geos-worker.json` and
`-Drbt.wagyu_config=$work/wagyu-worker/wagyu.json`. Both locks support native
library paths relative to their directory.

## Run within a cgroup memory limit

On Linux the caller and its workers share a cgroup v2. Each worker verifies
that the group's finite `memory.max` is at most its requested ceiling,
`memory.swap.max` is zero, and `memory.peak` is readable. Framed GEOS,
Wagyu and OGR workers default to a 2 GiB shared ceiling. Use
`-Drbt.linux_worker_group_memory_mib=4096` on the Java launcher to admit
these workers to a 4 GiB group. Include the JVMs and concurrent work in the
same budget. Existing renderer job allowances and the separate water-union
budget still apply. The property is Linux-only.

```bash
systemd-run --user --wait --collect --pipe \
  --property=MemoryMax=4096M --property=MemorySwapMax=0 --property=OOMPolicy=kill \
  /absolute/linux-jre/bin/java -Xmx512m -Drbt.linux_worker_group_memory_mib=4096 \
  -jar /absolute/package/planetiler-rbt.jar doctor \
  --working-directory=/absolute/source-context
```

Linux worker receipts record the configured shared ceiling as
`sharedCgroupMemoryCeilingBytes` alongside the kernel's cgroup limit, zero
swap and measured group peak. Windows worker receipts retain their
job-object commit limits.
Terminal validation requires completed workers and conserves the operation
counts across receipts.

The WSL and Windows native clients returned byte-identical WKB for the four
qualification fixtures covering fixed-grid GEOS union, GEOS MakeValid, Wagyu
integer-ring cleaning and owned-file water union. The Linux client rejected
an unbounded group, a swap-enabled group and a mismatched native-library
checksum. Local logs and receipts are in `linux-geometry-20261210/evidence`.
A packaged `run` plan also passed the full `doctor` in a 4 GiB WSL cgroup.
The same group was rejected without the opt-in. The direct renderer rejected
a 4 GiB group when its geometry job allowance was 3 GiB. Those receipts are
in `linux-group-ceiling-20261210/evidence`. Large-input capacity and native
macOS packaging remain unqualified.

## Binary redistribution

The Linux geometry worker loads the two GEOS shared libraries from the pinned
conda-forge archive. The archive identifies GEOS as LGPL-2.1-only and includes
the license, the rendered recipe, the build script and
`0001-unconditional-geos-pc.patch`. Its `info/about.json` identifies the feedstock
revision `0f4bea8651575a55cb2dd78704e0cf42f344419c`. The recipe uses the OSGeo
source archive `geos-3.15.0.tar.bz2`, verified at SHA-256
`d5e5192a686d065eaed082de14dd26244c5c8e02bff16b2c6cce3265f648e00e`.
Keep the exact recipe, patch and corresponding source with the release records.
[GEOS package lock](../config/linux-geos-worker.json) ·
[Feedstock revision](https://github.com/conda-forge/geos-feedstock/tree/0f4bea8651575a55cb2dd78704e0cf42f344419c) ·
[OSGeo GEOS source archive](https://download.osgeo.org/geos/geos-3.15.0.tar.bz2)

The Linux assembler includes the DuckDB and JDBC licenses and the notice
texts for the 28 vendored JDBC native components in every package. The
JDBC notice covers its Linux, Windows and macOS binaries, including jemalloc
in the upstream glibc Linux build.
The native GIS package also includes the Spatial, Shapelib and yyjson notices
for the pinned Spatial revision. Its embedded 8,302,592-byte PROJ 9.1.1
database matches the Windows Spatial database byte for byte. The Linux native
bundle includes the Esri, NKG and IGNF notices for that revision in
`licenses/proj-crs-registries/`. The IGNF notice accompanies the original
Etalab Licence Ouverte 1.0 terms. The operating system provides the configured
host GDAL and PROJ libraries.
[Linux assembler](../scripts/wsl/publish-linux-standalone.py) ·
[PROJ registry notice](../vendor/windows-runtime/proj-crs-registries/9.1.1/NOTICE.md) ·
[IGNF registry notice](../vendor/windows-runtime/proj-crs-registries/ignf-3.1.0/NOTICE.md)

### DuckDB Spatial on Linux x86-64

The official `linux_amd64` Spatial extension for DuckDB v1.5.6 has SHA-256
`bcaa2dd6b967b20985bf34aef3f9f1c04621d81546580cf6ee897c388bdd67c0`.
Its footer identifies Spatial revision `04270fe`, which matches the engine
release's full Spatial commit `04270fe7bb4eb412765cce8afde0276a9d81d3ba`.
The ELF defines GDAL, GEOS, PROJ, SQLite, Expat, CURL, OpenSSL and zlib
functions locally. Its dynamic dependency list contains only system runtime
libraries. The Spatial overlays pin GDAL 3.8.5 and PROJ 9.1.1, with upstream
archive hashes and patches recorded in their build recipes.
[Linux GIS lock](../config/linux-gis-lock.json) ·
[Engine release pin](https://github.com/duckdb/duckdb/blob/069cc9f9b5be802405797faecc284961b07c70ef/.github/config/extensions/spatial.cmake) ·
[Spatial link configuration](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/CMakeLists.txt) ·
[GDAL recipe](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/gdal/portfile.cmake) ·
[PROJ recipe](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/proj/portfile.cmake)

The engine's release build used the `x64-linux-release` vcpkg triplet for the
Linux x86-64 host and target. The workflow resolved `extension-ci-tools` to
`3fd6109fc01555673b7c7123eba8d0d143fe8ce4`. Its build defaults and Spatial's
manifest identify `microsoft/vcpkg` revision
`84bab45d415d22042bd0b9081aea57f362da3f35`. The manifest selects Spatial's
overlay ports and a separate `vcpkg-cmake` registry at
`3c7b96fa186c27eae2226a1b5b292f2b2dd3cf8f`.
[Linux build job](https://github.com/duckdb/duckdb/actions/runs/36340148524/job/108678661022) ·
[Extension upload job](https://github.com/duckdb/duckdb/actions/runs/36340148524/job/108723014354) ·
[Resolved build workflow](https://github.com/duckdb/extension-ci-tools/blob/3fd6109fc01555673b7c7123eba8d0d143fe8ce4/.github/workflows/_extension_distribution.yml) ·
[Linux release triplet](https://github.com/microsoft/vcpkg/blob/84bab45d415d22042bd0b9081aea57f362da3f35/triplets/community/x64-linux-release.cmake) ·
[Spatial manifest](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg.json)

The GEOS overlay carries the port label `3.14.1` and builds GEOS commit
`7db6f62d50221a7ccac91c329a9a4fe61d172a56`. Its source reports `3.14.2dev`,
and the extension's compiled `GEOSversion` function returns
`3.14.2dev-CAPI-1.20.5`. The downloaded source archive matched the recipe's
SHA-512 and has SHA-256
`6fa7784fa295e9577ecf29299c9084803e971d1fb259d475e26fc2cec72b2d9c`.
The recipe's `fix-exported-config.patch` applied cleanly to that archive.
[GEOS recipe](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/geos/portfile.cmake) ·
[GEOS source archive](https://codeload.github.com/libgeos/geos/tar.gz/7db6f62d50221a7ccac91c329a9a4fe61d172a56) ·
[GEOS patch](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/geos/fix-exported-config.patch)

The native Linux package carries hash-pinned upstream notices for GDAL 3.8.5,
PROJ 9.1.1, SQLite 3.49.1, Expat 2.6.4, curl 8.17.0, OpenSSL 3.6.0 and
zlib 1.3.1 under `licenses/duckdb-spatial-04270fe/linux-embedded/`. The binary
reports curl `8.17.0-DEV`, matching the official release tag's version header.
The SQLite source ID matches the 3.49.1 source in Spatial's overlay. The
compiled Expat reports 2.6.4 and the baseline lists 2.7.3. The exact CI port
selection for Expat remains open.
[Embedded dependency notices](../vendor/windows-runtime/duckdb-spatial-04270fe/linux-embedded/NOTICE.md) ·
[Linux GIS lock](../config/linux-gis-lock.json)

Before public distribution of the native GIS bundle, complete the notice,
corresponding-source and relinking review for the embedded dependencies.
The release evidence still needs the build's merged dependency graph with
resolved versions, port features and binary-cache provenance, the exact
extension-template checkout and build image/toolchain identity, and the
linked objects and archives with their linker command or map. Collect the
complete source and build instructions for the resolved inputs, work out
what relinking material the bundle needs, and verify that the build and
relinking instructions work.
[Linux build image recipe](https://github.com/duckdb/extension-ci-tools/blob/3fd6109fc01555673b7c7123eba8d0d143fe8ce4/docker/linux_amd64/Dockerfile)

Use the [Linux Spatial source companion](linux-spatial-source-companion.md)
to assemble the verified source and build inputs from this review. Its
manifest records the outstanding dependency and relinking material.
