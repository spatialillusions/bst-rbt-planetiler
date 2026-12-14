# Render a planet or country

Use the main JAR and a prepared source context for both scopes. The `render` command checks its input receipts and capacity settings, writes a restartable build plan, and validates the output. Initialize the context with `init` and obtain an OSM receipt first. The same context can be used to prepare the auxiliary sources. [Standalone runtime](java-standalone-runtime.md) · [OSM import and download](osm-inputs.md) · [Other sources](build-with-your-own-sources.md)

Public country and planet renders default to `"tagCompatibility": "upstream"`. This mode uses the base Imposm mapping in the initialized context. The reviewed plan pins its checksum and the build verifies the pinned bytes. For a fresh build with the historical tag filter, set `"tagCompatibility": "reference-2026-09"`, or pass `--tag-compatibility reference-2026-09` to `render country`. The dam context must use the same tag mode and producer distribution. [Dam context preparation](prepare-full-render.md#5-prepare-the-dam-context-and-preview-the-render)

Use a fresh work directory when changing the tag mode or producer version. To resume an existing reviewed plan made with an older distribution, use its original distribution, request and inputs. Direct `build` keeps its historical `reference-2026-09` default and accepts `--tag-compatibility=upstream` explicitly.

## Planet request

The planet needs a verified whole-planet PBF, world coverage for buildings and land cover, prepared global adapters, a disk-backed NGA places index, and the dam context. Reuse a complete source cohort if its edition, coverage and verified file identities match. [All-layer preparation sequence](prepare-full-render.md) · [Layer input table](developer-build-and-qualification.md#required-inputs)

Save `planet-render.json` and change the paths and budgets. `scratchBytes` estimates disk space for admission. The run monitors `minimumFreeBytes` and its archive size limit. `memoryMiB` caps the process tree and `heapMiB` caps the Java heap. Size these for the actual inputs, archive and host. Keep capacity for mapped input, sorting, geometry workers and the operating system.

For managed Windows renders, use `scratchVolumes` to place the node index and join databases on separately admitted physical volumes. The supervisor groups budgets by filesystem and retains the actual placement, reserve checks and terminal cleanup evidence. The SDK's `PLANETILER_TEMP_NODES` setting applies to direct builds. [Managed scratch volumes](managed-scratch-volumes.md)

Planet builds with water or landcover joins use the shipped native geometry support. The planner accounts for the higher memory requirement across two phases. Source repair uses the existing two-worker pool during ingestion and the water phase, with 6 GiB reserved for oversized water when selected. The landcover pool starts after water finishes and the source pool closes. Each landcover worker reserves 2 GiB and both phases reserve 2 GiB of process overhead beyond the heap.

The default landcover pool uses one worker per two effective Java processors or requested render threads, whichever is smaller, with a minimum of one and a maximum of eight. Available memory can reduce the count. A host with at least eight effective processors, a 36 GiB memory ceiling and a 24 GiB heap selects four workers with the default eight render threads. It selects five with 16 effective processors and 16 render threads. The preview pins the selected count in the plan. To request a fixed count of 1–8, set `landcoverNativeWorkers` in a planet request with `landcover_polygon`, or pass `--landcover-native-workers` on a direct GEOS landcover build. Direct builds also respect `--join-threads`. An explicit `--geometry-native-workers` by itself keeps the legacy shared pool. The build manifest reports the selected count and both pools' session evidence. [Native runtime setup](java-standalone-runtime.md)

```json
{
  "schema": "bst.rbt.render/v1",
  "scope": "planet",
  "context": "D:/rbt/context",
  "workDirectory": "D:/rbt/work/planet-2026-11-30",
  "osmReceipt": "D:/rbt/inputs/planet.verified.json",
  "format": "pmtiles",
  "memoryMiB": 49152,
  "heapMiB": 28672,
  "threads": 16,
  "scratchBytes": 515396075520,
  "maximumArchiveBytes": 206158430208,
  "minimumFreeBytes": 68719476736,
  "auxiliary": {
    "buildingsManifest": "D:/rbt/inputs/overture-buildings.global.json",
    "ngaPlacesIndex": "D:/rbt/context/test-data/prepared/indexes/nga-places-global.sqlite",
    "damContext": "D:/rbt/context/test-data/prepared/indexes/dams.sqlite"
  }
}
```

Omit `layers` to request all implemented layers. The `auxiliary` object can also specify `adminPath`, `hydrographicPath`, `ngaPlacesManifest`, `abt220AuxiliaryManifest`, or `disdiPath` with `disdiManifest`. Conventional prepared paths under the initialized context are used when supported. [Bathymetry selection](#bathymetry-selection)

```powershell
$jar = 'D:/rbt/standalone/planetiler-rbt.jar'
$requestPath = 'D:/rbt/inputs/planet-render.json'
$preview = Get-Content -LiteralPath $requestPath -Raw | ConvertFrom-Json -AsHashtable
$preview.planOnly = $true
$preview | ConvertTo-Json -Depth 20 | Set-Content -LiteralPath D:/rbt/inputs/planet-preview.json -Encoding utf8
java -jar $jar render --request D:/rbt/inputs/planet-preview.json
java -jar $jar render --request $requestPath
```

The preview writes the plan to standard output. Add `planOutput` to the preview request to save it to a new path. Review the PBF, input files, zoom range, scratch allowance, and maximum output before proceeding. The full planet profile and the existing four-family managed recipe have separate execution and qualification records. [Managed recipe](developer-build-and-qualification.md#complete-regional-or-planet-rbt-recipe)

## Prepared auxiliary layout

Set `auxiliary.layout` to `prepared-v1` in a `render --request` JSON file to select these paths relative to `context`. The planner resolves a row only when the render requests one of its layers.

| Requested layers | Prepared paths |
| --- | --- |
| `us_military_installations_polygon`, `us_military_installations_label` | `test-data/prepared/adapters/disdi-raw-linear-v1/selected.gpkg` and `test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json` |
| `place_labels` | `test-data/auxiliary/nga-rest/global/populated_places/records.tsv`, `test-data/auxiliary/nga-rest/global/populated_places/records.source.json`, and `test-data/prepared/indexes/nga-places-global.sqlite` with its adjacent `.source.json` |
| `hydrographic_label` | `test-data/prepared/adapters/hydrographic-label/labels.parquet` and its sibling `labels.source.json` |
| `landcover_small_polygon`, `builtup_polygon`, or Natural Earth `bathymetry_polygon` | `test-data/prepared/adapters/abt220/prepared.json` |
| `dam_polygon`, `dam_line`, `dam_label` on a planet render | `test-data/prepared/indexes/dam-context.sqlite` with its adjacent `.source.json` |

Explicit paths take precedence. Supply `auxiliary.disdiPath` with `auxiliary.disdiManifest` or `auxiliary.ngaPlacesManifest` with `auxiliary.ngaPlacesIndex` to override those selections. The explicit NGA manifest identifies its records file. Use `auxiliary.hydrographicPath`, `auxiliary.abt220AuxiliaryManifest`, or `auxiliary.damContext` for the other overrides. A country render that uses a dam index supplies `auxiliary.damContext` for its exact OSM input. Building renders still require `auxiliary.buildingsManifest` or, for prepared country buildings, `auxiliary.buildingsPath`.

Strict mode requires each selected input in the table. With `ngaOutagePolicy` set to `allow-partial`, the normal NGA outage behavior applies when all four inferred places files or both inferred hydrographic files are absent and no override is supplied for that selection. Partial, linked, corrupt or incompatible selections fail planning. Explicit overrides require complete inputs in either mode. [NGA outages](#nga-outages) · [All-layer preparation sequence](prepare-full-render.md)

## Quick build from a local PBF

Use the direct JAR command for a small OSM-only build. Change the JAR path and PBF path to your files and select an existing parent directory for the output. The JAR initializes the fresh context when it starts.

```powershell
$jar = 'D:/rbt/standalone/planetiler-rbt.jar'
java -Xmx1g -jar $jar --output=D:/rbt/monaco.pmtiles `
  --osm-path=D:/rbt/sources/monaco.osm.pbf --working-directory=D:/rbt/monaco-direct `
  --layers=barrier_line,barrier_point,poi_point,rail_line,water_line `
  --bounds=7.39,43.72,7.45,43.77 --minzoom=0 --maxzoom=13 --threads=2
```

For a build with verified inputs, auxiliary layers, or a resumable render plan, use the country request below.

## Country request

Start with a country PBF or a buffered extract derived from a larger, verified snapshot. Save the [local import request](osm-inputs.md#use-a-local-pbf) as `D:/rbt/inputs/osm-import.json` and set its PBF and Osmium paths. The Monaco example uses the resulting `D:/rbt/inputs/monaco.verified.json`.

```powershell
$jar = 'D:/rbt/standalone/planetiler-rbt.jar'
java -jar $jar init --directory D:/rbt/context
java -jar $jar import-osm --request D:/rbt/inputs/osm-import.json
```

Save the following as `D:/rbt/inputs/country-render.json`. For another country, change the bounds, resource budgets, source receipt, and workspace. Bounds are `[west, south, east, north]` in Web Mercator's supported latitude range. For a multipart country boundary use polygon extraction before rendering. Output bounds select tiles and do not clip every auxiliary source to a political border.

```json
{
  "schema": "bst.rbt.render/v1",
  "scope": "country",
  "context": "D:/rbt/context",
  "workDirectory": "D:/rbt/work/monaco",
  "osmReceipt": "D:/rbt/inputs/monaco.verified.json",
  "format": "pmtiles",
  "bounds": [7.39, 43.72, 7.45, 43.77],
  "memoryMiB": 4096,
  "heapMiB": 2048,
  "threads": 4,
  "scratchBytes": 1073741824,
  "maximumArchiveBytes": 104857600,
  "minimumFreeBytes": 1073741824,
  "layers": ["barrier_line", "barrier_point", "poi_point", "rail_line", "water_line"]
}
```

```powershell
java -jar $jar render --request D:/rbt/inputs/country-render.json
```

The accepted archive in this example is `D:/rbt/work/monaco/output.pmtiles`. Keep `render-result.json` and `archive-validation.json` in the same directory. To preview, set `planOnly` to `true` in a copy of the country request.

For a one-off country build with the same verified OSM receipt, use the country shortcut. The following example previews the plan without creating a render workspace.

```powershell
java -jar $jar render country --context D:/rbt/context --work-directory D:/rbt/work/monaco `
  --osm-receipt D:/rbt/inputs/monaco.verified.json --bounds 7.39,43.72,7.45,43.77 `
  --format pmtiles --layers barrier_line,barrier_point,poi_point,rail_line,water_line `
  --memory-mib 4096 --heap-mib 2048 --threads 4 --scratch-bytes 1073741824 `
  --maximum-archive-bytes 104857600 --minimum-free-bytes 1073741824 --plan-only
```

Remove `--plan-only` to build. Use `--print-request` to print the validated JSON for replay with `render --request`. The JSON request also supports the full set of auxiliary source overrides.

PMTiles is the default for managed renders and direct builds. The renderer writes
`output.pmtiles` and its producer manifest directly. Choose `"format": "mbtiles"`
in a render request or a direct `--output` ending in `.mbtiles` when you need MBTiles.

Public render requests default to `"verificationMode": "routine"`. Routine mode
checks producer completion, source coverage, archive identity and bounded tile
samples. Use `"verificationMode": "deep"` in the reviewed qualification request,
or `--verification-mode deep` on the country shortcut. Deep mode checks every
addressed tile and hashes the entire archive before acceptance. The validation
receipt identifies the source scope, OSM receipt, build manifest and render plan.
Deep planet PMTiles renders request two verification workers by default when
Java has at least two logical processors available. A one-processor JVM and
country renders request one, and routine verification still takes bounded samples.
Set `"verificationWorkers"` to an integer from 1 to 4 in a deep PMTiles request
to override the worker count. An explicit setting is bound to the reviewed plan.
Omitting the setting preserves the serialized plan shape and the existing
distribution identity checks.

The verifier runs in the installed Java command JVM. For two workers, start
`java -Xmx1200m -jar $jar render --request $request` to allow for JVM heap alignment.
The render request's `heapMiB` sets the producer subprocess heap. The validator
reduces its worker count when the command JVM's maximum heap is below 960 MiB
for two workers, 1,344 MiB for three, or 1,728 MiB for four. Every worker count
checks the same tiles and reports errors in the same directory order.
Repeating an accepted request checks these pins without decoding the archive again.

Planet PMTiles plans retain the sorted feature database until archive acceptance.
Use `"renderCheckpoint": true` to enable this for a country PMTiles render.
Replaying the same request after a failed archive write reuses the verified
checkpoint and starts a fresh archive writer. Set `"joinProgress": true` to record
water and landcover progress for each attempt. The attempt's `join-progress.json`
points to the bounded trace under the context's `test-output` directory.

The separate `verify` command can audit an existing archive. For a producer-bound
PMTiles audit, provide the build manifest, layer IDs and source scope. An owned
multi-source merge uses `--merge-report` with its frozen layer selection and scope.
With `--mode deep --scope planet`, `verify` requests two PMTiles workers by default
on a JVM with at least two logical processors. Omitted or regional scope requests
one. Use `--threads N` to override the count
and apply the same JVM heap sizing as for `render`. Deep producer-bound verification
independently checks the whole-file hash. An archive-only deep scan checks the
tile payloads without a producer hash to compare.

To add buildings from your own regional Overture GeoParquet, run `import-overture-buildings`, add `building_polygon` alongside your OSM layers, and set `auxiliary.buildingsManifest` to the new receipt. The manifest's `processingBounds` must cover the render bounds. [Import regional Overture GeoParquet](build-with-your-own-sources.md#use-regional-overture-geoparquet)

To include the complete layer contract, remove `layers` and prepare the required coverage. Use `auxiliary.region` to select the matching regional source context. For buildings supply `auxiliary.buildingsManifest` from the official store or from the local regional import described in the source guide. Supply land cover that covers the render bounds and its processing margin. [All-layer preparation](prepare-full-render.md) · [Layer contract](../config/layer-contract.json) · [Regional Overture](build-with-your-own-sources.md#use-regional-overture-geoparquet)

## Bathymetry selection

When `bathymetry_polygon` is selected, the planner uses the approved selector specified by `auxiliary.bathymetrySelection`. If you omit the field, it looks for `test-data/prepared/auxiliary/gebco_bathymetry/selected.source.json` in the context. A context without that selector uses the prepared Natural Earth bathymetry. For a GEBCO render, leave `ne_bathymetry` out of the static acquisition request and use `prepare-auxiliary --bathymetry-source gebco` for Overture land preparation. Keep the Natural Earth vector context inputs required by other selected layers, including the overview ocean mask when regenerating GEBCO. Use `planOnly` to see which bathymetry source was selected. [Static acquisition choices](prepare-full-render.md#2-acquire-static-inputs-and-build-the-base-adapters)

For an approved package outside the context's default location, set `auxiliary.bathymetrySelection` to its selector's absolute path. The plan binds the selector, manifest, qualification and referenced evidence, source documents, and nine tier files. Execution uses that selection, and reuse verifies the same files. Use a new `workDirectory` when you intentionally change the package or source. [GEBCO package](gebco-bathymetry.md)

To render a GEBCO-only archive with the public command, select only `bathymetry_polygon` and use a qualified package. The request still verifies the OSM receipt for the selected scope and skips reading the PBF as a tile source. The direct GEBCO command can build without an OSM receipt. [Direct GEBCO-only build](gebco-bathymetry.md#build-with-a-qualified-source)

## Output and recovery

Use a separate physical work directory per render. Keep the PBF, selected source receipts and distribution together throughout recovery. Repeat the same request to reuse completed, unchanged work. A different source, format, scope, output, or selection needs a new work directory. Check the stage logs in `supervision/` when a run stops and keep the acceptance receipt, archive and archive validation report for a successful build. Copy accepted outputs into your publication location after verification.

For a planet, use separate fast physical devices for inputs and the largest scratch work when available. A fresh request without separate scratch volumes needs `scratchBytes + minimumFreeBytes + maximumArchiveBytes` on the render work volume. Include the retained sorted feature database, PMTiles content index and directory assembly in `scratchBytes`, along with any node or join stores on that volume. PMTiles payloads go straight to the private candidate archive, which is published after the producer finishes. Budget separately for the existing OSM PBF, Overture store and auxiliary data. [Managed scratch volumes](managed-scratch-volumes.md) · [Disk layout](developer-build-and-qualification.md#disk-layout-and-performance)

For a render originally built through the MBTiles conversion path, use its original package to resume that recorded plan or a fresh work directory to render with the direct writer. Previously accepted PMTiles archives still support standalone deep verification. The Windows direct-write and recovery fixtures are qualified separately from the pending full-planet comparison. [December 9 policy comparison](december-9-policy-comparison.md)

### Oversized render geometry

The direct renderer uses `--max-cluster-vertices` for water and river unions and as the default land-cover limit. `--max-landcover-cluster-vertices` overrides the land-cover limit. `--geometry-native-max-vertices` controls the shared native request ceiling. The default is 2,000,000 vertices. The public country render uses those defaults. The public planet render sets 10,000,000 for the general cluster limit when water polygons or lines are selected. When planet land-cover polygons are selected, it sets the land-cover and shared native limits to 3,000,000. The separate native water worker admits at most 2,000,000 vertices per member.

When a render component hits a vertex ceiling, the affected layer logs a warning and continues with bounded pieces or union batches at the existing settings. A single oversized polygon can be cut into smaller polygons or triangulated when a spatial cut cannot make progress. Water recovery can simplify an oversized piece at its existing precision-grid tolerance. River line pieces share endpoints so a size fallback preserves segments. Land-cover joins partition in their projected coordinate system, and an oversized source-cascade simplification or repair can use Java recovery. Oversized tile polygons can be emitted independently on the output grid with their original attributes. The optional military path can use the SDK-sliced polygon if its custom clipping limit is reached. Optional native building-area calculation uses the Java WGS84 geodesic calculation above its 2,000,000-vertex ceiling.

GEOS and Wagyu retain their per-request admission and response limits. A verified size-only refusal can trigger smaller unions or Java recovery. The recovery can change feature counts and boundaries, leave overlaps between equal-attribute batches, or introduce shared edges inside a dissolved area. Source coverage is carried through the resulting pieces where possible. Invalid geometry that collapses during repair is counted. Check `vertexBudgetRecovery` in the relevant `deferredGeometry` sections of the render's `.build.json` manifest, along with the land-cover cell and cross-cell recovery counts. The manifest's `geometryDiagnostics` records tile-stage recoveries and the stage logs provide warning details.

## NGA outages

Use `outagePolicy` set to `verified-cache` in an `acquire nga` request if a live availability failure may reuse the verified snapshot for the same family, configuration, and geographic scope. `allow-partial` can return an explicit unavailable result when there is no suitable cache. Keep that result and any accepted source receipts with the build. [NGA acquisition and offline reuse](reuse-and-share-sources.md#nga-geonames-rest-snapshots)

By default, `render` requires the NGA inputs its requested layers need. To build a usable partial map during an outage, set `ngaOutagePolicy` to `allow-partial`. If populated-place data is absent, `place_labels` can use OSM and Natural Earth. OSM names and ranking can differ from NGA conventional names and zoom placement. If the prepared hydrographic or administrative inputs are absent, their affected layers are omitted. An explicit corrupt or wrong-coverage input is an error. Check `ngaAffectedLayers` in the build receipt and `rbt:nga_affected_layers` in archive metadata before publishing. The receipt reports `partial-nga-outage` when the selected sources changed the output contract.

GeoNames.org is a separate gazetteer with its own attribution and schema. Its feature classes, names and population do not supply the NGA conventional name and rank fields used by RBT. [GeoNames.org schema and terms](https://download.geonames.org/export/dump/readme.txt)
