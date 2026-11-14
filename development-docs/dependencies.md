# Build and runtime dependencies

## Installed tools

Install Eclipse Temurin 25.0.4.1+1, Node 22.13 or newer and Apache Maven 3.9.11 outside the checkout. The Windows session helper uses `JDK25_HOME`, `JAVA_HOME`, `MAVEN_HOME` and `PATH`, with account-wide installation paths as defaults. The current machine has Node 24.22.1 and Python 3.13.15. Set `RBT_PYTHON` to select another installed Python explicitly.

```powershell
. ./scripts/Use-Toolchain.ps1
java -version
node --version
python --version
mvn.cmd -version
npm ci
./scripts/Initialize-Toolchain.ps1 -Only planetiler
./scripts/Initialize-Geo.ps1
./scripts/Build.ps1
```

`Initialize-Toolchain.ps1` verifies installed tools before provisioning repository-specific dependencies. The pinned Planetiler SDK remains under `.tools/planetiler`. Maven dependencies remain in `.tools/maven-repository`. `Build.ps1` publishes the profile JAR and source/checksum metadata under this repository's `dist/` after a successful default build. Node packages are specified by `package-lock.json`. Browser rendering additionally needs the Playwright browser and TileServer GL native dependencies for the selected Node version.

## Python and native data preparation

The Java profile uses Python helpers for native geometry operations and source preparation. Its existing accepted native receipts bind interpreter, helper and native-library hashes. A changed interpreter or wheel installation needs a fresh native runtime qualification and fresh recipe pins before a production run.

The installed runtime uses GDAL 3.13.3 with GEOS 3.15.0 and PROJ 9.9.0. `config/installed-python-requirements.txt` records NumPy 2.5.4, pyosmium 4.3.1, DuckDB 1.5.6, Requests 2.34.2 and GeographicLib 2.1. `Initialize-Geo.ps1` installs those packages, reuses matching GDAL or downloads its SHA256-verified CPython-3.13 Windows wheel, then invokes `configure-installed-gis.py --download-header` to generate qualified native configuration under `dist/native`. Pass `-GdalWheelPath` to use an existing wheel.

The GDAL wheel is `gdal-3.13.3-cp313-cp313-win_amd64.whl`, SHA256 `dfc6d08b255aee47a8fa68b25993823340ed5f36e4ff0074928c693ac5003720`, from the geospatial-wheels release dated 2026-11-14. [Wheel release](https://github.com/cgohlke/geospatial-wheels/releases/tag/v2026.11.14)

DuckDB adapters also require its version-matched `spatial` extension. NumPy's residency sampler currently accepts 2.3.5 and 2.5.4. `osmium-tool` 1.19.1 supplies `tags-filter`, `check-refs` and `fileinfo` for base OSM and global-place preparation. The installed executable lives under `%LOCALAPPDATA%/Programs/BattleStaffTools/osmium`, with adjacent DLLs and the checksum/import manifest `installation.json`. `Use-Toolchain.ps1` adds this directory to `PATH`. Its 20-file, 3.31 MiB closure includes libosmium 2.23.1, Boost program_options, zlib, LZ4, bzip2, Expat and Microsoft C/C++ runtime dependencies. The Python `osmium` package supplies the independent PBF reader used by other helpers.

Maintained entrypoints select installed `RBT_PYTHON`. The native union worker resolves `osgeo/geos_c.dll` from that interpreter. Explicit `RBT_GEOS_LIBRARY` and `RBT_GEOS_VERSION` select an external qualified GEOS installation. An explicit legacy library defaults to version 3.14.1. `RBT_GEOS_ENVIRONMENT_LOCK` supplies its external runtime lock. Installed workers hash a deterministic interpreter/GDAL metadata/native-library manifest for their environment receipt.

Tiny overlapping-polygon union and self-intersection repair controls have equal area and zero symmetric-difference area across GEOS 3.14.1 and 3.15.0. Their WKB changes because ring starting coordinates change. Four actual worker protocol/resource-boundary controls pass with installed Python 3.13 and GEOS 3.15.0. Larger accepted-output qualification belongs to each new recipe.

The maintained raw DISDI preparer resolves native libraries, interpreter DLLs and GDAL/PROJ data from its selected installed Python. Its full 831-point and 825-polygon source preparation passes against authenticated raw FileGDB data. Fifteen polygon WKB streams differ in representation order. All ordered FIDs, attributes, nulls, schemas, CRS and normalized geometry coordinates match the retained accepted baseline. The maximum relative area-summation difference is 5.46e-12. The preparer accepts pinned canonical geometry fingerprints as well as original exact fingerprints, and preserves the generated geometry. [DISDI qualification](evidence/installed-runtime-disdi-20261114.json)

## Historical controller disposition

Historical direct/cache controllers, orphaned launchers and completed storage-migration helpers are archived under `D:/geodata/Planetiler/history/abt220-source-integration-20261114` and `D:/geodata/Planetiler/history/planetiler-repository-curation-20261115-v1`. Their source bytes and disposition records remain available there. Historical commands may require regenerated inputs and freshly qualified runtime bindings. Current builds use this repository's `dist/` artifact and maintained mapbundle pipeline recipes.

## Native dependency reduction

| Dependency | Current production consumers | Bounded migration work |
|---|---|---|
| GDAL/OGR | Vector/FileGDB adapters, DISDI ingestion, administrative reprojection, sea-ice raster preparation and polygon repair | Move individual vector readers to a qualified reader with identical feature order, attributes, WKB and axis order. Retain raster operations until cell masks, geotransforms and derived boundaries match. |
| GEOS | Direct ctypes union/MakeValid workers and OGR geometry repair | Keep the existing C API and operation sequence while relocating the DLL closure. A JTS replacement requires geometry, precision-grid, ordering and tile-output comparison. |
| PROJ | OGR spatial-reference transformations and source preparation | Keep coordinate systems, axis mapping and transformation versions explicit. Qualify transformed coordinates and downstream geometry before changing implementation. |
| Osmium CLI | Reference-complete OSM filtering and integrity checks | A repository-owned JVM/Rust extractor can remove the executable after reference closure, tags, ordering and PBF inventory match the current filters. |

The contour producer already performs its maintained preparation on the JVM. Hexachrone reads PBF directly in Rust. Neither producer requires this repository's GIS environment.
