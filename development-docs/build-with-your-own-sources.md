# Build tiles with your own sources

Use the standalone distribution to build selected RBT layers from a local OpenStreetMap PBF or a verified local Overture store. Acquisition and source preparation are separate commands. An offline tile build reads the inputs already bound to its layers. A fresh 63-layer regional or planet build still requires a prepared source context and a configured recipe. Several prerequisite steps use external tools.

For copies that will be reused on another machine, keep the store files, catalogs and original receipts together. Rebind the sources against the destination machine's absolute paths. [Reuse and share sources offline](reuse-and-share-sources.md)

## Choose a distribution

| Artifact | How to run it | Required files |
| --- | --- | --- |
| `dist/standalone/planetiler-rbt.jar` | `java -jar planetiler-rbt.jar COMMAND` | Installed Java 25. Keep the adjacent `lib/`, `native/` and `resources/` directories and `distribution.json` from the same package together. |
| `dist/planetiler-rbt.jar` | `java -cp … org.releasablebasemaptiles.rbt.RbtMain` | This thin development profile needs the pinned SDK on the classpath, matching configuration and mappings, and separately configured native libraries for source preparation and native geometry. |

The full standalone package targets **Windows x64** and requires the Microsoft Visual C++ x64 runtime. The **Linux x64** packages use the same `java -jar` entrypoint. The Linux native package adds GIS preparation and geometry workers and has completed an all-layer regional build in WSL. Each distribution is a relocatable JAR with accompanying folders. Full planet execution and native macOS qualification remain open. [Linux package](linux-wsl-smoke-test.md) · [Publication readiness](publication-readiness.md)

To build and publish the standalone distribution yourself, follow the dependency guide and the standalone packaging steps. [Build and runtime dependencies](dependencies.md) · [Standalone Java producer](java-standalone-runtime.md)

See the current platform, packaging and end-to-end verification status. [Publication readiness](publication-readiness.md)

## Set up a workspace

The examples use PowerShell and absolute paths. Replace `D:/rbt` with an absolute storage root for your platform and `D:/rbt/standalone` with the complete standalone distribution directory. Use a fresh run directory and an existing relation-complete OSM extract covering the requested tile bounds. The example uses Stockholm bounds in `west,south,east,north` order. Keep the source store and published tile archives outside disposable SDK and node-cache directories.

```powershell
$jar = 'D:/rbt/standalone/planetiler-rbt.jar'
$run = 'D:/rbt/run'
$ctx = "$run/context"
$requests = "$run/requests"
$out = 'D:/rbt/maps'
$osm = 'D:/rbt/sources/stockholm.osm.pbf'

New-Item -ItemType Directory -Force -Path $requests, $out, "$run/nodes" | Out-Null
java -jar $jar --help
java -jar $jar init --directory $ctx
```

`init` installs the distribution's matching configuration and mappings. Use the same context on the commands below. Give each command a fresh output destination unless you are recovering the same bound run. Keep the source receipts, published archives and logs when retiring a completed run's disposable data. [Artifact retention and cleanup](artifact-retention-and-cleanup.md)

For native source preparation, complete the GIS setup for your package. On Windows, run `java -Xmx1g -jar $jar doctor --working-directory="$ctx"` to check the installation. For Linux packages with native geometry workers, use the bounded `doctor` command in the Linux setup. The preparation examples use the runtime selected by the JAR. [Windows GIS setup](java-standalone-runtime.md#windows-package-with-caller-installed-gis) · [Linux GIS setup](linux-wsl-smoke-test.md#native-gis-and-geometry-package)

## Build selected layers from a local OSM PBF

This command requires only the local PBF for the selected `barrier_line` and `barrier_point` layers. Use a local path outside the reserved context `test-data/extracts` tree when supplying your own extract without a provenance sidecar. Omission of `--layers` selects all implemented layers and their source dependencies. [Layer contract](../config/layer-contract.json)

```powershell
java -Xmx8g -jar $jar build --working-directory="$ctx" `
  --osm-path="$osm" --output="$out/stockholm-barriers.mbtiles" `
  --layers="barrier_line,barrier_point" --bounds="17.5,59.0,19.0,60.0" `
  --minzoom=10 --maxzoom=13 --threads=8 `
  --nodemap-type=sparsearray --nodemap-storage=mmap `
  --temp-nodes="$run/nodes/barriers.db" --tmpdir="$run/barriers-sdk"
```

The default `repair` geometry policy needs a verified acquisition or preparation receipt at `<input>.source.json` with the PBF's lowercase SHA-256 when the input exceeds 256 MiB. Files under `test-data/extracts` also require a completed receipt. For an external PBF without provenance, `--source-geometry-policy=strict` bypasses the large-input repair receipt requirement. Strict mode disables the repair policy's generic partial-polygon recovery and can reject a build with unclassified partial rings or other geometry failures. Use a verified receipt when you need the repair workflow.

## Acquire or reuse Overture

`acquire overture` freezes complete product inventories and verifies the local shard files. Retain the discovery directory, including `catalog.json`, `plan.json` and listing evidence, and keep each shard's original `.source.json` beside it. The direct raw-building and land-cover commands require the matching acquisition receipts. If you have an already prepared buildings GeoParquet and its completed `overture-buildings.source.json` in the same directory, the alternative is `--buildings-mode=prepared --buildings-path=<file>`.

For advanced matched regional preparation, `prepare-matched` can verify local Parquet files against caller-supplied path, byte-size and SHA-256 pins, with download sidecars optional on that path. It requires both product inventories, a verified parent OSM planet, a pinned Osmium executable and the matching DuckDB spatial extension. It produces matched regional inputs. The caller remains responsible for product release, completeness and geographic coverage. [Matched regional inputs](java-source-acquisition.md#matched-regional-inputs)

### Online discovery and sync

Write the following as `$requests/overture-check.json`. This example selects both products. Select just `["buildings/building"]` if you only need buildings. Discovery can make metadata requests with payload downloads disabled.

```json
{
  "operation": "check",
  "catalog": "D:/rbt/standalone/resources/config/auxiliary-sources.json",
  "store": "D:/rbt/sources/overture",
  "output": "D:/rbt/run/overture-discovery",
  "release": "latest",
  "products": ["buildings/building", "base/land_cover"],
  "checksumPolicy": "full-object",
  "maxAgeSeconds": 86400,
  "allowDownloads": false,
  "offline": false
}
```

```powershell
java -Xmx1g -jar $jar acquire overture --working-directory="$ctx" `
  --request "$requests/overture-check.json" --result "$run/overture-check-result.json"
```

Inspect `summary.bytes` in `overture-discovery/plan.json` before syncing. The plan selects all shards for its products. The building or map bounds do not reduce these downloads. Budget for missing payloads, possible retries and a free-space reserve. The following `$requests/overture-sync.json` shows a 1 TiB transfer ceiling and 64 GiB reserve. Set both to fit the plan and your storage.

```json
{
  "operation": "sync",
  "plan": "D:/rbt/run/overture-discovery/plan.json",
  "store": "D:/rbt/sources/overture",
  "receipt": "D:/rbt/run/overture-sync-receipt.json",
  "allowDownloads": true,
  "offline": false,
  "maximumDownloadBytes": 1099511627776,
  "reserveBytes": 68719476736,
  "workers": 2
}
```

```powershell
java -Xmx2g -jar $jar acquire overture --working-directory="$ctx" `
  --request "$requests/overture-sync.json" --result "$run/overture-sync-result.json"
```

New cohorts can check another release through a fresh discovery directory. Recovery uses the same immutable plan and can reuse verified files and eligible partial transfers. [Transfer and cache policy](java-source-acquisition.md)

### Existing store with no network access

Reuse the retained `plan.json` with its sibling `catalog.json`. You can proceed directly to offline sync, or recheck a completed discovery using the original base catalog, release selector, products, checksum policy and discovery directory. The offline check below reopens the discovery from the online example. A fresh offline discovery without retained release/listing evidence cannot obtain that metadata.

Save as `$requests/overture-check-offline.json`.

```json
{
  "operation": "check",
  "catalog": "D:/rbt/standalone/resources/config/auxiliary-sources.json",
  "store": "D:/rbt/sources/overture",
  "output": "D:/rbt/run/overture-discovery",
  "release": "latest",
  "products": ["buildings/building", "base/land_cover"],
  "checksumPolicy": "full-object",
  "offline": true,
  "allowDownloads": false
}
```

Save as `$requests/overture-sync-offline.json`. Every planned shard must be available locally at its canonical path, or recoverable from an eligible verified store entry. Keep the store and receipts in place. If you already have the completed sync receipt for this plan and physical store, use that receipt directly for land-cover preparation.

```json
{
  "operation": "sync",
  "plan": "D:/rbt/run/overture-discovery/plan.json",
  "store": "D:/rbt/sources/overture",
  "receipt": "D:/rbt/run/overture-sync-offline-receipt.json",
  "offline": true,
  "allowDownloads": false,
  "maximumDownloadBytes": 0,
  "reserveBytes": 5368709120,
  "workers": 2
}
```

```powershell
java -Xmx1g -jar $jar acquire overture --working-directory="$ctx" `
  --request "$requests/overture-check-offline.json" --result "$run/overture-check-offline-result.json"
java -Xmx2g -jar $jar acquire overture --working-directory="$ctx" `
  --request "$requests/overture-sync-offline.json" --result "$run/overture-sync-offline-result.json"
```

### Build only Overture buildings

Before preparing any building manifest, install the discovery's generated `catalog.json` as the context's `config/auxiliary-sources.json`. Keep the original in the discovery directory. Do this in a fresh context before binding any source-dependent consumers. `prepare-building-inputs` matches each catalog member to the canonical store and its download receipt, and binds the exact context catalog to the output. Reinitialize a fresh context for a different cohort.

Save as `$requests/building-inputs.json`. `processingBounds` must cover the `--bounds` passed to the build. `scope: "global"` requires world bounds `[-180,-90,180,90]` and all catalog members. Regional bounds constrain processing, and the preparer still verifies every building shard selected by the catalog.

For `scope` set to `global`, add both `plan` and `syncReceipt` to bind the frozen discovery `plan.json` and the complete producer `overture-sync-receipt-v2` written by `acquire overture` in sync mode. Use the store recorded in the receipt. The preparer checks the release, complete building inventory, exact catalog membership, native GeoParquet evidence, and each building shard's current identity and download sidecar. It inherits the SHA-256 from the matching sync row without rereading the shard. If any binding has changed, prepare against the matching current plan and receipt. The output uses the same version-1 raw building manifest as the request below.

```json
{
  "context": "D:/rbt/run/context",
  "store": "D:/rbt/sources/overture",
  "output": "D:/rbt/run/overture-buildings.json",
  "scope": "regional",
  "processingBounds": [17.5, 59.0, 19.0, 60.0]
}
```

```powershell
Copy-Item -LiteralPath "$run/overture-discovery/catalog.json" `
  -Destination "$ctx/config/auxiliary-sources.json" -Force
java -Xmx2g -jar $jar prepare-building-inputs --working-directory="$ctx" `
  --request "$requests/building-inputs.json"
java -Xmx8g -jar $jar build --working-directory="$ctx" `
  --osm-path="$osm" --output="$out/stockholm-buildings.mbtiles" `
  --layers=building_polygon --buildings-mode=raw `
  --buildings-manifest="$run/overture-buildings.json" --bounds="17.5,59.0,19.0,60.0" `
  --minzoom=11 --maxzoom=13 --threads=8 --tmpdir="$run/buildings-sdk"
```

The current CLI still validates that `--osm-path` exists for a buildings-only build. It reads the buildings from GeoParquet and skips the OSM reader. The `.build.json` next to the MBTiles records that selection.

## Use regional Overture GeoParquet

For a country, you can supply regional GeoParquet for buildings and land cover. Export complete features intersecting a processing area that extends beyond the render bounds for tile buffers. Overture's buildings exporter selects features whose bounding boxes overlap the processing box and keeps their full geometries, including features that extend beyond the box. It can include features whose bounding boxes overlap even when their geometries are outside. The JAR verifies the file hashes and schema. The caller supplies the coverage claim. A planet render requires a global building inventory. [Overture regional export options](https://docs.overturemaps.org/getting-data/)

### Export buildings around Monaco

This example uses Python 3.11 or newer and the official Overture command-line exporter. Run it in the workspace from [Set up a workspace](#set-up-a-workspace). The box includes a margin around the Monaco render bounds from the country request. Keep STAC enabled to limit the number of source files consulted. Stop if the exporter warns that it is falling back to a full scan. [Overture Python client](https://docs.overturemaps.org/getting-data/overturemaps-py/) · [Pinned CLI release option](https://github.com/OvertureMaps/overturemaps-py/blob/3e693010468962c7cac6246904117fd2b42f6a0e/overturemaps/cli.py#L130-L164)

```powershell
python -m venv "$run/overture-cli"
if ($LASTEXITCODE -ne 0) { throw 'Could not create the exporter environment' }
& "$run/overture-cli/Scripts/python.exe" -m pip install overturemaps==2.1.1
if ($LASTEXITCODE -ne 0) { throw 'Could not install the exporter' }

$overture = "$run/overture-cli/Scripts/overturemaps.exe"
$release = '2026-11-18.0'
$bbox = '7.37,43.70,7.47,43.79'
$buildings = "$run/monaco-buildings.parquet"
& $overture releases exists $release
if ($LASTEXITCODE -ne 0) { throw 'The requested release is unavailable' }
& $overture download --release $release --stac "--bbox=$bbox" `
  --type building -f geoparquet --output $buildings --connect_timeout 10 --request_timeout 30
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $buildings -PathType Leaf)) {
  throw 'Overture export failed'
}
```

Keep the GeoParquet and its `.state` file. Overture retires older cloud releases. If the example edition has expired, use `& $overture releases list` and choose an available edition explicitly. Use a fresh export path when changing the edition or processing box. Preserve the recorded release when reusing an existing export.

```powershell
$manifest = "$run/monaco-buildings.json"
$digest = (Get-FileHash -LiteralPath $buildings -Algorithm SHA256).Hash.ToLowerInvariant()
@{
  schema = 'bst.rbt.overture-regional-buildings/v1'
  release = $release
  sourceDescription = "Official overturemaps 2.1.1 STAC export of buildings in $bbox"
  processingBounds = @($bbox -split ',' | ForEach-Object { [double]$_ })
  files = @(@{ path = $buildings; sha256 = $digest })
  output = $manifest
} | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$requests/regional-buildings.json" -Encoding utf8NoBOM
java -jar $jar import-overture-buildings --working-directory="$ctx" `
  --request "$requests/regional-buildings.json"
if ($LASTEXITCODE -ne 0) { throw 'Overture import failed' }
```

Combine the buildings receipt with the verified Monaco OSM receipt using the [country render request](render-workflow.md#country-request). Save it as `$requests/country-render.json` and confirm `osmReceipt` points to your verified Monaco receipt. The request keeps the five OSM layers and renders them alongside `building_polygon`. The buildings processing bounds must contain the requested render bounds. For a direct build, use `--buildings-mode=raw --buildings-manifest=PATH`.

```powershell
$country = Get-Content -LiteralPath "$requests/country-render.json" -Raw | ConvertFrom-Json -AsHashtable
$country.context = $ctx
$country.workDirectory = "$run/monaco-with-buildings"
$country.layers = @($country.layers) + 'building_polygon'
$country.auxiliary = @{ buildingsManifest = $manifest }
$country | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$requests/country-with-buildings.json" -Encoding utf8NoBOM
java -jar $jar render --request "$requests/country-with-buildings.json"
```

The archive is `$run/monaco-with-buildings/output.mbtiles`. Keep its build and validation receipts with the Overture export and the verified OSM receipt.

### Export and import land cover

The same pinned Overture exporter can select `base/land_cover` for the Monaco processing box. Use the `$overture`, `$release` and `$bbox` from the buildings example. Keep the explicit release and STAC selection, and keep the exported GeoParquet and its `.state` file. Overture delivers whole polygons with overlapping bounding boxes. [Overture land-cover schema](https://docs.overturemaps.org/schema/reference/base/land_cover/)

```powershell
$landcover = "$run/monaco-land-cover.parquet"
& $overture releases exists $release
if ($LASTEXITCODE -ne 0) { throw 'The requested release is unavailable' }
& $overture download --release $release --stac "--bbox=$bbox" `
  --type land_cover -f geoparquet --output $landcover --connect_timeout 10 --request_timeout 30
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $landcover -PathType Leaf)) {
  throw 'Overture land-cover export failed'
}

$extract = "$run/monaco-landcover.fgb"
@{
  schema = 'bst.rbt.overture-regional-landcover/v1'
  release = $release
  sourceDescription = "Official overturemaps 2.1.1 STAC export of land cover in $bbox"
  processingBounds = @($bbox -split ',' | ForEach-Object { [double]$_ })
  files = @(@{ path = $landcover; sha256 = (Get-FileHash -LiteralPath $landcover).Hash.ToLowerInvariant() })
  output = $extract
  maximumInputBytes = 33554432
  maximumOutputBytes = 33554432
  scratchBytes = 134217728
  minimumFreeBytes = 1073741824
  maximumRows = 10000
} | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$requests/regional-landcover.json" -Encoding utf8NoBOM
java -jar $jar import-overture-landcover --working-directory="$ctx" --request "$requests/regional-landcover.json"
```

The Java import applies the ABT land-cover predicate and keeps complete qualifying geometries that intersect `processingBounds`. It writes a FlatGeobuf and its adjacent `.source.json` receipt. For an existing regional export, use the same import request with the release, bounds and hashes of your input files.

Use the regional FlatGeobuf as the auxiliary extract. The `gebco` preparation mode also works for a land-only render. It prepares the two land layers, and a later render can bind a qualified GEBCO artifact if it selects bathymetry.

```powershell
java -Xmx2g -jar $jar prepare-auxiliary --working-directory="$ctx" `
  --context "$ctx" --extract $extract --request-output "$requests/monaco-auxiliary.json" `
  --bathymetry-source gebco `
  --max-component-vertices 2000000 --workers 1 --max-in-flight-bytes 536870912
```

The auxiliary receipt records the regional coverage. Use `$ctx/test-data/prepared/adapters/abt220/prepared.json` as `auxiliary.abt220AuxiliaryManifest` in a [country render request](render-workflow.md#country-request) selecting `landcover_small_polygon` alongside the OSM layers. Adding `builtup_polygon` also requires the prepared Natural Earth vector adapters. Keep the original inputs and hashes to verify the same export after moving it.

## Acquire and prepare static inputs

The next example selects the Natural Earth vector package and its vendored physical centerlines. Use the context's catalog from `init` or the Overture cohort's catalog installed above. The `localSourceRoot` here points to the vendored schema directory that contains `static_data/ne_physical_centerlines.fgb.zip`. Static sources supplied locally need their matching original receipt for offline adoption, with `existingRoot` pointing to the root containing their catalog-relative paths. [Static acquisition policy](java-source-acquisition.md)

For Natural Earth depth bands, add `ne_bathymetry` to the acquisition `only` array and run a separate `prepare-sources` request with `"only": "ne_bathymetry"`.

Use `store` for newly acquired immutable versions and `cohort` for a run-specific selection. Point `existingRoot` at the absolute source directory, for example `"existingRoot": "E:/verified-static"` for `E:/verified-static/auxiliary/dos_lsib/LSIB.gpkg` with its original receipt. A store on another filesystem needs space for a verified copy plus `reserveBytes`. Use `offline: true`, `allowDownloads: false`, and an explicit `only` array to enforce local reuse.

Save as `$requests/static.json`.

```json
{
  "catalog": "D:/rbt/run/context/config/auxiliary-sources.json",
  "store": "D:/rbt/sources/static",
  "cohort": "D:/rbt/run/static-cohort",
  "localSourceRoot": "D:/rbt/run/context/vendor/rbt-schema",
  "only": ["natural_earth_10m", "ne_physical_centerlines"],
  "allowDownloads": true,
  "maximumDownloadBytes": 2147483648,
  "reserveBytes": 5368709120
}
```

```powershell
java -Xmx1g -jar $jar acquire static --working-directory="$ctx" `
  --request "$requests/static.json" --result "$run/static-result.json"
```

`prepare-sources` reads the frozen source cohort and writes raw prepared receipts under `context/test-data/prepared/auxiliary/<source-id>/prepared.json`. Its `only` field is a single glob. Save this first request as `$requests/raw-natural-earth.json`.

```json
{
  "context": "D:/rbt/run/context",
  "catalog": "D:/rbt/run/context/config/auxiliary-sources.json",
  "cohort": "D:/rbt/run/static-cohort/static-sources.json",
  "only": "natural_earth_10m",
  "maximumExtractionBytes": 8589934592,
  "reserveBytes": 5368709120
}
```

Save the equivalent request for the centerlines as `$requests/raw-ne.json`.

```json
{
  "context": "D:/rbt/run/context",
  "catalog": "D:/rbt/run/context/config/auxiliary-sources.json",
  "cohort": "D:/rbt/run/static-cohort/static-sources.json",
  "only": "ne_physical_centerlines",
  "maximumExtractionBytes": 8589934592,
  "reserveBytes": 5368709120
}
```

Save as `$requests/adapters.json`. The adapter command consumes the raw prepared receipts and writes selected GeoPackages and `selected.source.json` under `context/test-data/prepared/adapters/`.

```json
{
  "context": "D:/rbt/run/context",
  "sources": ["natural_earth_10m", "ne_physical_centerlines"]
}
```

```powershell
java -Xmx2g -jar $jar prepare-sources --working-directory="$ctx" --request "$requests/raw-natural-earth.json"
java -Xmx2g -jar $jar prepare-sources --working-directory="$ctx" --request "$requests/raw-ne.json"
java -Xmx2g -jar $jar prepare-adapters --working-directory="$ctx" --request "$requests/adapters.json"
```

## Prepare Overture land cover and the ABT auxiliary receipt

`prepare-landcover` converts the `base/land_cover` selection from a verified sync into FlatGeobuf. Save as `$requests/landcover.json`. For the offline path, use `overture-sync-offline-receipt.json` in `sync_receipt`. The plan must include the complete land-cover product. The output must be a fresh `.fgb` outside the raw store. Adjust the scratch and reserve budgets for your machine and source sizes. [Java land-cover conversion](java-source-preparation.md)

```json
{
  "schema": "bst.overture-landcover-jdbc/v1",
  "plan": "D:/rbt/run/overture-discovery/plan.json",
  "sync_receipt": "D:/rbt/run/overture-sync-receipt.json",
  "store": "D:/rbt/sources/overture",
  "output": "D:/rbt/run/landcover.fgb",
  "memory_mb": 512,
  "scratch_bytes": 10737418240,
  "reserve_bytes": 5368709120
}
```

```powershell
java -Xmx2g -jar $jar prepare-landcover --working-directory="$ctx" --request "$requests/landcover.json"
java -Xmx4g -jar $jar prepare-auxiliary --working-directory="$ctx" `
  --context "$ctx" --extract "$run/landcover.fgb" `
  --bathymetry-source gebco `
  --request-output "$requests/abt-auxiliary-request.json" `
  --max-component-vertices 2000000 --workers 1 --max-in-flight-bytes 2147483648
```

With `--bathymetry-source gebco`, `prepare-auxiliary` prepares the two land layers from the FlatGeobuf and its receipt. Supply the qualified GEBCO artifact separately to the render. The context form defaults to `auto`, which prepares only the land layers when the default GEBCO selector is installed. Without that selector, `auto` prepares the Natural Earth depth bands as well. Choose `--bathymetry-source natural-earth` to prepare those bands explicitly from the `ne_bathymetry` receipt. The generated `bst.abt220.auxiliary-request/v1` JSON pins each selected input. Display it or pass it explicitly on recovery.

```powershell
$auxiliaryRequest = "$requests/abt-auxiliary-request.json"
Get-Content -LiteralPath $auxiliaryRequest
java -Xmx4g -jar $jar prepare-auxiliary --working-directory="$ctx" `
  --request "$auxiliaryRequest"
```

The resulting `context/test-data/prepared/adapters/abt220/prepared.json` binds `builtup_polygon` and `landcover_small_polygon`. A Natural Earth preparation also includes `bathymetry_polygon`. A build can use `--abt220-auxiliary-manifest=<absolute path to prepared.json>` for its ABT layers. The normal OSM and other layer source requirements still apply. [GEBCO bathymetry](gebco-bathymetry.md)

## Source selection for a larger build

Use the exact IDs in the `only` array of `acquire static`. Use the family keys with `acquire nga` and the product keys with `acquire overture`. The catalogs contain the source URLs and paths. Review the [source credits](../config/source-credits.json) when publishing tiles.

| Source | Selection | Acquisition and preparation |
| --- | --- | --- |
| OpenStreetMap | Planet or regional `.osm.pbf` | Use `acquire osm` or provide your copy, then use `import-osm` to verify it. Use `extract-osm` when the selected layers need missing relation members that a larger parent contains. [OSM inputs](osm-inputs.md) |
| Overture Maps | `buildings/building`, `base/land_cover` | `acquire overture` using the [base catalog](../config/auxiliary-sources.json), then prepare building inputs or land cover as above. |
| Natural Earth | `natural_earth_10m`, `ne_physical_centerlines` and `ne_bathymetry` for Natural Earth depth bands | `acquire static` and `prepare-sources`. Centerlines are a vendored local archive. Prepare the vector adapters and the ABT auxiliary receipt where required. |
| FieldMaps boundaries | `fieldmaps_adm0_lines`, `fieldmaps_adm0_points`, `fieldmaps_adm0_polygons`, `fieldmaps_adm1_lines`, `fieldmaps_adm1_points`, `fieldmaps_adm1_polygons`, `fieldmaps_adm2_lines`, `fieldmaps_adm2_points`, `fieldmaps_adm2_polygons` | `acquire static`, `prepare-sources`, then administrative preparation. |
| State Department LSIB | `dos_lsib` | `acquire static`, `prepare-sources`, then administrative preparation. |
| NGA geographic names | `administrative_regions`, `hydrographic`, `populated_places` | `acquire nga` against the [NGA REST catalog](../config/nga-rest-sources.json). Prepare administration, hydrographic labels or a place index according to the selected layers. |
| OSM-derived coastline and polar data | `osm_coastlines`, `osm_ocean`, `osm_ocean_simplified`, `osm_icesheet` | `acquire static` and `prepare-sources`. Prepare reader indexes for workflows that require them. |
| OurAirports | `ourairports_airports`, `ourairports_runways` | `acquire static` and `prepare-sources`. |
| USGS domestic names | `usgs_domestic_names` | `acquire static` and `prepare-sources` for name preparation. |
| DISDI military installations | `disdi` | `acquire static`, `prepare-sources`, then `prepare-adapters` with `"sources": ["disdi"]`. Pass the resulting `disdi-raw-linear-v1/selected.gpkg` and `selected.source.json` through `--disdi-path` and `--disdi-manifest`. |
| GEBCO bathymetry | Approved GEBCO selector and bound artifact | Obtain the pinned grid separately and use the [GEBCO preparation and qualification workflow](gebco-bathymetry.md). |

Static IDs refer to the [auxiliary source catalog](../config/auxiliary-sources.json). Use an explicit selection. The table follows the supported NGA REST path. To acquire one NGA family, save the following as `$requests/nga-hydrographic.json`.

```json
{
  "configuration": "D:/rbt/run/context/config/nga-rest-sources.json",
  "family": "hydrographic",
  "scope": "global",
  "store": "D:/rbt/sources/nga",
  "output": "D:/rbt/run/context/test-data/auxiliary/nga-rest/global/hydrographic",
  "allowDownloads": true,
  "maximumDownloadBytes": 10737418240,
  "reserveBytes": 5368709120
}
```

```powershell
java -Xmx1g -jar $jar acquire nga --working-directory="$ctx" `
  --request "$requests/nga-hydrographic.json" --result "$run/nga-hydrographic-result.json"
```

Use the snapshot's receipts and the downstream context layout required by the selected adapter. A regional NGA request needs the actual acquisition bounds, including any needed halo. [NGA snapshot preparation](nga-snapshot-preparation.md) · [Java source preparation](java-source-preparation.md)

## Complete regional or planet build

Use the main JAR's `render` command after verifying the OSM input and preparing the sources for the selected coverage. It can build and validate the complete layer contract or a requested subset. [All-layer preparation sequence](prepare-full-render.md) · [Planet and country render requests](render-workflow.md)

- Obtain a validated parent PBF or a reference-complete regional extract. The Java `prepare-matched` and `prepare-dam-targets` paths invoke an installed Osmium executable for their OSM extraction and checks. The standalone bundle does not supply that executable.
- Materialize the source context for every selected family. The examples above cover Overture, Natural Earth and acquisition entrypoints. A complete configuration also binds the administrative and hydrographic outputs, place lookup, DISDI, ocean and ice inputs, airports, dam dependency context, and all required source receipts and runtime identities. GEBCO generation still uses Python preparation scripts if that optional source is selected.
- For an existing managed four-family pipeline, use Python `scripts/regional-rbt-v2.py plan` with its prepared, pinned configuration and `processing_backend=java`. The JAR's `plan` command exports that existing recipe, and `run` executes the exported steps. [Managed recipe](developer-build-and-qualification.md#complete-regional-or-planet-rbt-recipe) · [Java plan and runner](java-standalone-runtime.md#persistent-plans)

Source-build and distribution publication use Maven and PowerShell with the pinned SDK and native dependencies. The standalone layer builds and source commands above do not require the Python development or reference environment. [Dependency guide](dependencies.md)
