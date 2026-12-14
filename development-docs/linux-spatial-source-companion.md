# Linux DuckDB Spatial source companion

The companion collects reviewed source and build material for the official
DuckDB Spatial v1.5.6 `linux_amd64` extension. Verify the extension's original
ELF from the native Linux package. The packager checks its length, SHA-256,
ABI and release footer against the Linux GIS lock and the source companion
lock before reading any source inputs. [Linux GIS lock](../config/linux-gis-lock.json) ·
[Source companion lock](../config/linux-spatial-source-companion.json)

## Assemble and verify

Run from the producer source checkout with Python 3.11 or later. Give
`--destination` a fresh directory name under an existing physical parent.
Reuse verified inputs through `--cache`. Keep each input in that directory
under its full SHA-256 from the source companion lock. This mode is offline.
To recover a cache from an earlier companion, extract each entry listed in
the ZIP's `source-input-lock.json` and name it by its recorded SHA-256.

```bash
python3 scripts/wsl/package-spatial-source-companion.py \
  --extension /absolute/native-package/native/spatial.duckdb_extension \
  --cache /absolute/verified-source-cache \
  --destination /absolute/releases/spatial-linux-source-material

cd /absolute/releases/spatial-linux-source-material
sha256sum --check SHA256SUMS
python3 - <<'PY'
from pathlib import Path
from zipfile import ZipFile

with ZipFile('duckdb-spatial-linux-amd64-source.zip') as archive:
    if archive.read('manifest.json') != Path('manifest.json').read_bytes():
        raise SystemExit('Embedded manifest differs from manifest.json')
PY
```

Add `--download` to retrieve missing inputs from the pinned HTTPS origins.
Use `--download` alone for a fresh intake. A changed cached input fails
verification. The command caps each pinned input at 64 MiB and the selected
inputs together at 224 MiB. It checks room for the archive, temporary
verified copies and a 512 MiB disk reserve. Downloads and assembly scratch
belong to the invocation and are removed after it exits. The source inputs
are streamed into a ZIP with fixed timestamps and file modes. `manifest.json`
lists each payload member and its checksum, and `SHA256SUMS` records the ZIP
and the external manifest checksums.

## Reviewed material

The ZIP contains the exact DuckDB Spatial commit archive and the GEOS,
GDAL, PROJ, SQLite, Expat, curl, OpenSSL and zlib source archives. Spatial's archive
contains the GEOS, GDAL, PROJ and SQLite overlay recipes and patch files.
The packager verifies the retained recipe SHA-512 against each dependency
archive, together with the original GEOS commit, `Version.txt`, port recipe
and `fix-exported-config.patch` identity. The ZIP also carries the pinned
vcpkg port snapshots for curl, OpenSSL and zlib and the Linux embedded notices.
The PROJ 9.1.1 archive matches the SHA-512 in Spatial's overlay. Its
`COPYING` text also matches the notice bundled with the extension.
[Spatial revision](https://github.com/duckdb/duckdb-spatial/tree/04270fe7bb4eb412765cce8afde0276a9d81d3ba) ·
[GEOS recipe](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/geos/portfile.cmake) ·
[PROJ recipe](https://github.com/duckdb/duckdb-spatial/blob/04270fe7bb4eb412765cce8afde0276a9d81d3ba/vcpkg_ports/proj/portfile.cmake)

The compiled Expat reports 2.6.4. The retained DuckDB registry port and
historical Microsoft vcpkg port both expect the exact included Expat archive.
The Microsoft baseline used by the build lists 2.7.3. The effective merged
registry selection and the provenance of the CI cache objects remain open.
[DuckDB registry version](https://github.com/duckdb/vcpkg-duckdb-ports/blob/3c7b96fa186c27eae2226a1b5b292f2b2dd3cf8f/versions/e-/expat.json) ·
[Historical Microsoft port](https://github.com/microsoft/vcpkg/tree/0d9926a21dff5f8cf155340f047241211a2f3f24/ports/expat)

## Release build records

The upstream engine pinned Spatial revision `04270fe7bb4eb412765cce8afde0276a9d81d3ba`.
The Linux job used `x64-linux-release` for host and target. The companion
includes the engine's extension configuration, distribution workflow, the
resolved extension CI workflow and its Linux Dockerfile, and the static
vcpkg triplet. The Dockerfile uses `quay.io/pypa/manylinux_2_28_x86_64`,
CMake 4.0.2, Ninja and `./bootstrap-vcpkg.sh` at the pinned vcpkg revision.
The Linux workflow uses the merged manifest and passes the build environment
through `docker_env.txt`. Its two main build invocations resolve to the
following steps inside that prepared container.

```bash
make configure_ci
make release
```

The release rebuild and relink remain open. The missing inputs include the
exact extension-template checkout, immutable Linux build image, effective
dependency and feature graph, the cached object identities, and the
complete linker inputs and invocation. The machine-readable manifest
records these gaps explicitly.
[Official Linux build job](https://github.com/duckdb/duckdb/actions/runs/36340148524/job/108678661022) ·
[Resolved Linux build workflow](https://github.com/duckdb/extension-ci-tools/blob/3fd6109fc01555673b7c7123eba8d0d143fe8ce4/.github/workflows/_extension_distribution.yml) ·
[Linux image recipe](https://github.com/duckdb/extension-ci-tools/blob/3fd6109fc01555673b7c7123eba8d0d143fe8ce4/docker/linux_amd64/Dockerfile)
