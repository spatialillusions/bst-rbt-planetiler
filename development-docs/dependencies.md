# Build and runtime dependencies

## Installed tools

Install Eclipse Temurin 25.0.4.1+1, Node 24, Apache Maven 3.9.11 and Python 3.13 outside the Windows checkout. The session helper uses `JDK25_HOME`, `JAVA_HOME`, `MAVEN_HOME` and `PATH`, with account-wide installation paths as defaults. Set `RBT_PYTHON` to the absolute path of the Python executable if it is installed elsewhere.

```powershell
. ./scripts/Use-Toolchain.ps1
java -version
node --version
python --version
mvn.cmd -version
npm ci
./scripts/Initialize-Toolchain.ps1
./scripts/Initialize-Geo.ps1
./scripts/Build.ps1
```

### Pinned Planetiler SDK

The build requires the 92,580,884-byte upstream SDK for commit `d88cf89f88b7feed75f2e5c9c87d6e7793c4e614`, SHA-256 `356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e`. On a fresh checkout, `Initialize-Toolchain.ps1` recovers the exact JAR from the pinned public Git sources using the installed Windows toolchain. It fetches the main commit and OpenMapTiles submodule `373030bce912550e426683eda60812e35048f461`, then builds with locked Temurin and Maven into private scratch. Allow 3 GiB free and network access to GitHub and the dependency repositories in upstream's Maven build. The bootstrap cleans the build scratch at closure and retains a small log. [Toolchain lock](../config/toolchain-lock.json) · [Upstream source commit](https://github.com/onthegomap/planetiler/commit/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614) · [OpenMapTiles commit](https://github.com/openmaptiles/planetiler-openmaptiles/commit/373030bce912550e426683eda60812e35048f461)

The original October build was a rolling snapshot. Its qualified ZIP headers, central directory, and 61 build, Maven, and service metadata members are captured in the 1.4 MB `planetiler-d88cf89-zip-layout.gz` recipe. The remaining 36,339 ZIP members come from the upstream source build in their original compressed form. They include Planetiler and OpenMapTiles classes and resources, third-party classes and natives, and embedded source and notices. This check covers the delivered runtime bytes, including dependencies resolved through Maven, such as the timestamped JTS snapshot. The final output must match the original whole-archive digest before installation at `.tools/planetiler/planetiler-d88cf89.jar`. [ZIP recipe](../config/planetiler-d88cf89-zip-layout.gz) · [Recovery code](../scripts/planetiler-sdk-archive.py) · [Upstream snapshot run](https://github.com/onthegomap/planetiler/actions/runs/39048088352)

To skip the source build, import a retained original with `-PlanetilerSdkPath`, or set `RBT_PLANETILER_SDK_URL` to an HTTPS mirror of the exact JAR. Those paths require the same size and digest. Subsequent builds verify the installed SDK identity before resolving the Maven profile dependency.

Maven dependencies remain in `.tools/maven-repository`. `Build.ps1` publishes the profile JAR and source/checksum metadata under this repository's `dist/` after a successful default build. Node packages are specified by `package-lock.json`. Browser rendering additionally needs the Playwright browser and TileServer GL native dependencies for the selected Node version.

### Linux SDK recovery and thin build

Use the native Linux x86-64 Temurin JDK 25.0.4.1+1, Maven 3.9.11, Python 3.11 or newer, Git, and PowerShell 7. Set `JAVA_HOME` to the installed JDK. The Linux launcher uses the same source commit, OpenMapTiles submodule, ZIP recipe, and final JAR digest as the Windows initializer. It builds in private scratch and publishes the SDK at `.tools/planetiler/planetiler-d88cf89.jar` after verifying the full SHA-256. It accepts `--maven` for an installed Maven outside `PATH`. [Linux recovery script](../scripts/wsl/recover-planetiler-sdk.py) · [Temurin release](https://github.com/adoptium/temurin25-binaries/releases/tag/jdk-25.0.4.1%2B1) · [Maven release](https://maven.apache.org/docs/3.9.11/release-notes.html)

Run the following from the repository root. The PowerShell script generates the checked precision overlays under `target`. Maven installs the exact SDK as a local build dependency and packages the thin Java profile at `target/planetiler-rbt-0.1.0-SNAPSHOT.jar`.

```bash
python3 -B scripts/wsl/recover-planetiler-sdk.py --work-root /var/tmp
sdk="$PWD/.tools/planetiler/planetiler-d88cf89.jar"
cache="$PWD/.tools/maven-repository"
revision=d88cf89f88b7feed75f2e5c9c87d6e7793c4e614

pwsh -NoLogo -NoProfile -File ./scripts/Prepare-PlanetilerPatch-v3.ps1
mvn -B -ntp "-Dmaven.repo.local=$cache" org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file \
  "-Dfile=$sdk" -DgroupId=org.releasablebasemaptiles.pinned -DartifactId=planetiler-runtime \
  "-Dversion=$revision" -Dpackaging=jar -DgeneratePom=true
bash ./scripts/wsl/package-thin.sh -B -ntp "-Dmaven.repo.local=$cache" -DskipTests
```

The packaging wrapper sets CRLF for Maven's generated `pom.properties`, matching the Windows archive bytes.

The Linux thin launcher accepts the profile, SDK, and DuckDB JDBC JARs as explicit paths. A standalone package also needs its platform runtime inputs and the packaging checks described in the WSL guide. [Linux thin launcher](../scripts/wsl/rbt-thin.sh) · [Linux bundle and WSL verification](linux-wsl-smoke-test.md)

The local Linux smoke check runs the checked-in OSM park fixture through a relocated `java -jar` package in an unprivileged systemd service with a 2 GiB cgroup memory cap and zero swap. It verifies rejection of a request with a smaller ceiling and deeply verifies the accepted archive. The system-level service and fixture passed under WSL. [Linux package qualification](linux-wsl-smoke-test.md#local-package-fixture)

### Windows release qualification

Run the local release candidate script against an existing Windows x64 standalone distribution. It uses the installed Temurin JDK and Python to rerun the standalone tests, then writes a deterministic ZIP and SHA-256 file under a fresh output directory. Set `-DuckDbJdbcJar` if the original JDBC dependency is outside the checkout's Maven repository. [Build and qualify the standalone package](java-standalone-runtime.md#building-the-distribution) · [Windows redistribution review](windows-runtime-redistribution.md)

## Python and native data preparation

The Java profile uses Python helpers for native geometry operations and source preparation. Its existing accepted native receipts bind interpreter, helper and native-library hashes. A changed interpreter or wheel installation needs a fresh native runtime qualification and fresh recipe pins before a production run.

The installed runtime uses GDAL 3.13.3 with GEOS 3.15.0 and PROJ 9.9.0. `config/installed-python-requirements.txt` records NumPy 2.5.4, pyosmium 4.3.1, DuckDB 1.5.6, Requests 2.34.2 and GeographicLib 2.1. `Initialize-Geo.ps1` installs those packages, reuses matching GDAL or downloads its SHA256-verified CPython-3.13 Windows wheel, then invokes `configure-installed-gis.py --download-header` to generate qualified native configuration under `dist/native`. Pass `-GdalWheelPath` to use an existing wheel.

The GDAL wheel is `gdal-3.13.3-cp313-cp313-win_amd64.whl`, SHA256 `dfc6d08b255aee47a8fa68b25993823340ed5f36e4ff0074928c693ac5003720`, from the geospatial-wheels release dated 2026-11-14. [Wheel release](https://github.com/cgohlke/geospatial-wheels/releases/tag/v2026.11.14)

DuckDB adapters also require its version-matched `spatial` extension. NumPy's residency sampler currently accepts 2.3.5 and 2.5.4. `osmium-tool` 1.19.1 supplies `tags-filter`, `check-refs` and `fileinfo` for base OSM and global-place preparation. The installed executable lives under `%LOCALAPPDATA%/Programs/BattleStaffTools/osmium`, with adjacent DLLs and the checksum/import manifest `installation.json`. `Use-Toolchain.ps1` adds this directory to `PATH`. Its 20-file, 3.31 MiB closure includes libosmium 2.23.1, Boost program_options, zlib, LZ4, bzip2, Expat and Microsoft C/C++ runtime dependencies. The Python `osmium` package supplies the independent PBF reader used by other helpers.

Maintained entrypoints select installed `RBT_PYTHON`. The native union worker resolves `osgeo/geos_c.dll` from that interpreter. Explicit `RBT_GEOS_LIBRARY` and `RBT_GEOS_VERSION` select an external qualified GEOS installation. An explicit legacy library defaults to version 3.14.1. `RBT_GEOS_ENVIRONMENT_LOCK` supplies its external runtime lock. Installed workers hash a deterministic interpreter/GDAL metadata/native-library manifest for their environment receipt.

Tiny overlapping-polygon union and self-intersection repair controls have equal area and zero symmetric-difference area across GEOS 3.14.1 and 3.15.0. Their WKB changes because ring starting coordinates change. Four actual worker protocol/resource-boundary controls pass with installed Python 3.13 and GEOS 3.15.0. Larger accepted-output qualification belongs to each new recipe.

The maintained raw DISDI preparer resolves native libraries, interpreter DLLs and GDAL/PROJ data from its selected installed Python. Its full 831-point and 825-polygon source preparation passes against authenticated raw FileGDB data. Fifteen polygon WKB streams differ in representation order. All ordered FIDs, attributes, nulls, schemas, CRS and normalized geometry coordinates match the retained accepted baseline. The maximum relative area-summation difference is 5.46e-12. The preparer accepts pinned canonical geometry fingerprints as well as original exact fingerprints, and preserves the generated geometry. [DISDI qualification](evidence/installed-runtime-disdi-20261114.json)

## Historical controller disposition

The historical direct and cache controllers, older launchers, and completed storage-migration helpers were retired from the source tree. Reproducing those runs requires the corresponding archive, regenerated inputs, and freshly qualified runtime bindings. Current builds use this repository's `dist/` artifact and maintained mapbundle pipeline recipes.

## Native dependency reduction

| Dependency | Current production consumers | Bounded migration work |
|---|---|---|
| GDAL/OGR | Vector/FileGDB adapters, DISDI ingestion, administrative reprojection, sea-ice raster preparation and polygon repair | Move individual vector readers to a qualified reader with identical feature order, attributes, WKB and axis order. Retain raster operations until cell masks, geotransforms and derived boundaries match. |
| GEOS | Direct ctypes union/MakeValid workers and OGR geometry repair | Keep the existing C API and operation sequence while relocating the DLL closure. A JTS replacement requires geometry, precision-grid, ordering and tile-output comparison. |
| PROJ | OGR spatial-reference transformations and source preparation | Keep coordinate systems, axis mapping and transformation versions explicit. Qualify transformed coordinates and downstream geometry before changing implementation. |
| Osmium CLI | Reference-complete OSM filtering and integrity checks | A repository-owned JVM/Rust extractor can remove the executable after reference closure, tags, ordering and PBF inventory match the current filters. |

The contour producer already performs its maintained preparation on the JVM. Hexachrone reads PBF directly in Rust. Neither producer requires this repository's GIS environment.
