# Contributor build and qualification

This guide covers source builds, the managed family recipe, and historical qualification. For public commands, start with the [repository README](../README.md).

## Build and install

The standalone distribution runs on installed Java 25. Keep `dist/standalone/planetiler-rbt.jar` together with its adjacent `lib/`, `native/` and `resources/` directories and `distribution.json`. The current native package targets Windows x64. Java handles source acquisition, archive extraction, adapters, geometry workers, tile merging and the persistent runner. OSM extraction and reference checks in the documented preparation paths require a separate Osmium executable. [Standalone commands and packaging](java-standalone-runtime.md)

```powershell
java -jar dist/standalone/planetiler-rbt.jar --help
java -jar dist/standalone/planetiler-rbt.jar init --directory /absolute/run-context
java -Xmx1g -jar dist/standalone/planetiler-rbt.jar doctor --working-directory=/absolute/run-context
java -Xmx1g -jar dist/standalone/planetiler-rbt.jar run --request /absolute/producer-plan.json
```

Replace `/absolute/...` with paths on your machine. Keep the complete distribution together when moving it. Acquisition requests accept `maxAgeSeconds` and `sourceMaxAgeSeconds` to control when cached source metadata is checked for updates. The default is one day. Downloads require explicit opt-in. A selected run cohort stays frozen across recovery attempts. [Acquisition policy, inputs and receipts](java-source-acquisition.md)

Building from source uses installed Java 25 and Maven. The existing developer setup and reference-comparison tools also use Python 3.13 and Node 24. `scripts/Initialize-Geo.ps1` supplies native GIS libraries for development and packaging, then `scripts/Build.ps1` builds the producer. The GIS setup writes its native configuration and matching geodesic header under `dist/native`.

For a compile-only build before the native test setup, run `./scripts/Build.ps1 -SkipTests` after installing the pinned Planetiler SDK. For the default build and verification suite, initialize the native GIS configuration and prepare the pinned Wagyu library first. These inputs also apply when building from an extracted source archive. [Native prerequisites and Wagyu build](java-standalone-runtime.md#building-the-distribution)

The setup scripts target Windows PowerShell. Choose storage locations on your own machine. `RBT_GEODATA_ROOT` defaults to `geodata` in your user profile, and `RBT_WORK_ROOT` defaults to `Temp/bst-rbt-planetiler/local` beneath it. Set these before setup to use another location. Installed tools are resolved through their documented environment variables and installation locations. Setup and dependency details are in the [dependency guide](dependencies.md).

```powershell
$env:RBT_GEODATA_ROOT = Join-Path $env:USERPROFILE 'geodata'
$env:RBT_WORK_ROOT = Join-Path $env:RBT_GEODATA_ROOT 'Temp/bst-rbt-planetiler/local'
./scripts/Initialize-Toolchain.ps1
./scripts/Initialize-Geo.ps1
./scripts/Build.ps1
```

The build publishes the thin development profile at `dist/planetiler-rbt.jar` and its source/checksum manifest. Publish the runnable standalone distribution separately with `scripts/Publish-Standalone.ps1`. Consumers should pin the distribution or profile they use. The immutable ABT qualification variants and the accepted legacy-59 binary are retained under `dist/abt-2.2.0` and `dist/baselines`.

The thin development profile uses `org.releasablebasemaptiles.rbt.RbtMain`. The standalone JAR uses `RbtCli`. Geometry workers default to Java. Historical reproduction can select `-Drbt.geometry_worker_backend=python` with `--geometry-python` or `RBT_PYTHON`. `rbt.geodesic_config` or `RBT_GEODESIC_CONFIG` selects a native configuration for the thin profile.

## Disk layout and performance

For planet-sized inputs, place the OSM PBF and generated feature/sort stores on one fast SSD and the OSM node cache on a second physical SSD when available. Memory-mapped node lookups can become I/O-bound when the cache exceeds RAM. Separate physical disks allow those reads to proceed alongside input and output traffic. Two partitions on the same device share its I/O capacity. The benefit depends on both drives and the workload.

Set `--temp-nodes` to the cache file and `--tmpdir` to the feature/sort workspace when invoking Java directly. The managed recipe uses `node_root_base` and `generated_root_base`. Choose both locations explicitly for your machine, with a separate owned workspace for each run.

Allow space for the complete cache, other scratch stores and free-space reserves on each volume. A planet node cache can exceed 100 GB. Keep cache files while their JVM is active. After authoritative process closure, retire the disposable cache and feature/sort stores while retaining outputs and useful logs. An unattended caller must arrange cleanup for every configured workspace.

## Running with different options

The classpath example below uses the thin development profile. Run it from this checkout so the profile can find its layer contract, mappings and helper scripts. The profile JAR uses the matching pinned SDK JAR on the classpath. On Windows the classpath separator is `;`.

### Small OSM-only layer selection

This example generates barrier layers within a bounding box from a local PBF. Supply an existing input and fresh output paths. Prepare complete relation dependencies when making an input extract.

```powershell
$data = Join-Path $env:USERPROFILE 'geodata'
$run = Join-Path $data 'Temp/planetiler/barriers-example'
$cache = Join-Path $env:LOCALAPPDATA 'Temp/planetiler/barriers-example'
$osm = Join-Path $data 'OpenStreetMap/region.osm.pbf'
New-Item -ItemType Directory -Path $run, $cache -Force | Out-Null
java -Xmx8g --enable-native-access=ALL-UNNAMED `
  -cp 'dist/planetiler-rbt.jar;.tools/planetiler/planetiler-d88cf89.jar' `
  org.releasablebasemaptiles.rbt.RbtMain `
  --osm-path="$osm" `
  --output="$run/barriers.mbtiles" `
  --layers=barrier_line,barrier_point `
  --bounds=17.5,59.0,19.0,60.0 --minzoom=10 --maxzoom=13 `
  --threads=8 --nodemap-type=sparsearray --nodemap-storage=mmap `
  --temp-nodes="$cache/node.db" --tmpdir="$run/sdk"
if ($LASTEXITCODE) { throw 'RBT generation failed. Inspect the log before retiring scratch.' }
```

The output contains the requested layers. A complete 63-layer release also requires the prepared auxiliary sources and Overture buildings/land cover described below.

| Option | Purpose |
| --- | --- |
| `--osm-path` | Existing OSM PBF input. |
| `--output` | Generated MBTiles destination. Use a fresh destination for each attempt. |
| `--layers` | Comma-separated layer IDs from `config/layer-contract.json`. Omission selects all implemented layers and their source requirements. |
| `--bounds` | Output bounds in longitude/latitude order `west,south,east,north`. Input extraction and source preparation determine how much data must be read. |
| `--minzoom`, `--maxzoom` | Output zoom range, default 0 through 13. |
| `--threads` | Planetiler processing concurrency. Leave memory and CPU capacity for native workers and other active processes. |
| `-Xmx` | Java heap ceiling, placed before the main class. Budget additional RAM for mapped cache pages, native geometry workers and the operating system. |
| `--temp-nodes` | Node-cache file, preferably on a second fast physical SSD for large runs. |
| `--tmpdir` | Feature/sort scratch directory. |
| `--nodemap-type`, `--nodemap-storage` | Managed planet runs use `sparsearray` and `mmap`. |
| `--join-threads`, `--water-union-threads`, `--finish-render-threads` | Separate concurrency settings for deferred joins, water unions and final geometry rendering. |
| `--geometry-python` | Explicit installed Python interpreter for geometry helpers. |

### Complete regional or planet RBT recipe

Use `scripts/regional-rbt-v2.py` to generate the four-family command graph from a prepared, pinned configuration. The configuration records tool/profile identities, prepared source receipts, resource ceilings and output ownership. Source acquisition and preparation must finish before binding and executing that graph.

```powershell
python -B scripts/regional-rbt-v2.py --help
python -B scripts/regional-rbt-v2.py plan `
  --configuration "$run/configuration.json" `
  --output "$run/recipe.json"
```

The `plan` command writes the recipe. Its commands cover context binding, family generation, audit, merge and publication. A fresh checkout or standalone bundle needs a locally materialized source context before it can build a complete release. An unattended controller executes them with the declared working directories, pins and process-closure handling. The configuration must be materialized for the intended source cohort and scope before execution.

| Configuration field | Selection |
| --- | --- |
| `schema` | `bst.rbt.regional-recipe-config/v1` for a region or `bst.rbt.planet-recipe-config/v1` for the planet. |
| `node_root_base` | Absolute cache parent. Each run and family receives its own child directory. |
| `generated_root_base`, `generated_owner_directory` | Owned generated workspace and its enclosing owner directory. |
| `worker_threads` | 1–20 workers, defaults to 8 regional or 20 planet. |
| `heap_mib` | Heap below the aggregate `limits.memory_mib` ceiling, defaults to 8192 regional or 28672 planet. |
| `geometry_native_workers` | 1–8 native geometry workers, default 2. Include their memory in the aggregate budget. |
| `verification_mode` | `routine` by default for newly planned recipes. Use `deep` for explicit qualification. |

The recipe keeps core, cemeteries, land cover and buildings ownership separate. Regional selection reaches buildings before preprocessing. See the [layer register](layer-porting-register.md) for family ownership and [verification modes](routine-archive-validation.md) for their checks.

## Source preparation and orchestration

Keep downloaded sources, disposable run workspaces and published output in separate directories of your choosing. Runtime manifests contain paths and file identities for the machine where they were prepared. Generate fresh manifests and bindings after relocating sources or moving a build to another computer.

### Required inputs

Source requirements follow the selected layers. The complete release uses the following inputs. The [auxiliary catalog](../config/auxiliary-sources.json) records download URLs, archive formats and logical paths. The [NGA catalog](../config/nga-rest-sources.json) records the REST sources, and the [source credits](../config/source-credits.json) record attribution.

An approved GEBCO artifact supplies reusable bathymetry at zooms 0-8. The standalone command discovers an installed selector in its prepared context or accepts its path through `--gebco-selector`. Use `--bathymetry-source=natural-earth` to select the previous source. See the [GEBCO preparation and qualification guide](gebco-bathymetry.md).

| Input | How it is supplied |
| --- | --- |
| OpenStreetMap | Local `.osm.pbf` through `--osm-path`. Use a planet or a relation-complete regional extract covering the requested bounds. |
| Overture `buildings/building` | Versioned GeoParquet shards and download sidecars. Raw mode uses `--buildings-mode=raw --buildings-manifest=<manifest.json>`. The verified manifest lists the shard files, release and coverage. |
| Prepared Overture buildings | Alternative mode uses `--buildings-mode=prepared --buildings-path=<buildings.parquet>`, with a completed `overture-buildings.source.json` beside the data. |
| Overture `base/land_cover` | Versioned GeoParquet download. The Java `prepare-landcover` command consumes its acquisition plan, store, sync receipt and runtime lock. Follow with ABT auxiliary preparation and pass its combined receipt through `--abt220-auxiliary-manifest`. |
| ABT built-up and bathymetry geometry | Java `prepare-auxiliary` produces the combined prepared receipt containing `builtup_polygon`, `landcover_small_polygon` and `bathymetry_polygon`. Its request binds the source data and preparation configuration. |
| Administrative boundaries | Prepared administrative GeoParquet and `admin.source.json` through `--admin-path=<directory>`. Sources include FieldMaps boundaries, LSIB and NGA administrative names. |
| Place names | NGA records and source receipt through `--nga-places-path` and `--nga-places-manifest`. Use `--nga-places-index` for the prepared disk-backed index. Domestic names also use the selected USGS source. |
| Hydrographic labels | Prepared GeoParquet through `--hydrographic-path`, with `labels.source.json` beside it. |
| Military installations | Prepared DISDI geometry and receipt through `--disdi-path` and `--disdi-manifest`. |
| Natural Earth, ocean, Antarctic ice sheet and airports | Selected/prepared receipts in the source context described below. Sources include Natural Earth, OSM coastline/ocean/ice-sheet downloads and OurAirports airport/runway tables. |
| Dam dependency context | Prepared SQLite index through `--dam-context`. The managed planet recipe supplies the complete index. |

### Overture acquisition and building manifests

The standalone JAR exposes separate commands for discovery, download, source preparation and tile processing. A `build` invocation uses prepared local inputs for the selected layers. Java acquisition discovers a release and writes separate `plan.json` and `catalog.json` files. Both required Overture products are selected by default. Sync uses that immutable plan to reuse verified files and download missing objects. Specify the store explicitly. Downloads require `allowDownloads=true`, a positive transfer budget and sufficient free-space reserve.

```powershell
$jar = (Resolve-Path 'dist/standalone/planetiler-rbt.jar').Path
java -jar $jar acquire overture --request "$run/overture-check-request.json" `
  --result "$run/overture-discovery-result.json"
java -jar $jar acquire overture --request "$run/overture-sync-request.json" `
  --result "$run/overture-sync-result.json"
```

Copy the request JSON files from the [own-sources guide](build-with-your-own-sources.md#acquire-or-reuse-overture) and adjust the store, catalog and output paths. `maxAgeSeconds` controls when a new run checks for updated data, and `sourceMaxAgeSeconds` overrides individual sources. `offline=true` requires local inputs. A published run cohort keeps its selected release fixed across retries. Request fields and transfer policies are documented in the acquisition guide. [Java source acquisition](java-source-acquisition.md)

Java `prepare-building-inputs` receives the canonical `store` explicitly and writes its resolved path into the raw manifest. Building registration reads the selected release and member paths from that manifest and its matching catalog. Directory links are supported for older manifests. Regenerate preparation manifests after relocating the store. The Java `control bind` step registers the complete building cohort before starting any family, checking file metadata and download sidecars without rereading every payload.

Building registration selects `buildings/building` members from the catalog, including catalogs that also contain land-cover products. Land-cover preparation retains its own selected plan and receipt. Keep each manifest bound to the catalog and release used to prepare it.

From a source context containing its matching `config/auxiliary-sources.json`, prepare a building request with `context`, `store`, `output`, `scope` (`global` or `regional`) and four-coordinate `processingBounds`, then run the following command.

```powershell
java -jar $jar prepare-building-inputs --request "$run/building-inputs-request.json"
```

The renderer's `--bounds` limits regional processing. A managed regional recipe also supplies `--building-selection-file` to retain the required source rectangles before preprocessing. Keep building and land-cover releases consistent with their respective catalogs and prepared receipts. The standalone `run --request PLAN.json` checks every planned command, argument array and stage memory setting before launching work, then reuses accepted steps whose plan, runtime and file identities still match. Failed attempts retain separate logs and command receipts.

### Auxiliary source context

Several adapters resolve repository-relative paths from the working directory. A fresh source context contains the maintained code/configuration plus `test-data/prepared` receipts. General auxiliary preparation uses `test-data/prepared/auxiliary/<source-id>/prepared.json`. Selected adapters use `test-data/prepared/adapters/<source-id>/selected.source.json`. These receipts identify the actual prepared data paths. `--region` selects regional defaults for sources with regional preparation.

Use the explicit path options above where available. For the remaining sources, materialize the expected context layout from the catalog and preparation results. Supply that context as the generated recipe's working directory. Tool/profile paths, source receipts, cache locations and output ownership in a managed configuration must refer to the local machine.

The maintained recipe builder supports `processing_backend=java`. Its acquisition/preparation commands, family binding/audits, geometry workers and merge/publication commands use the standalone distribution. `plan --request EXPORT.json` exports a configured recipe to the persistent Java `run` command. Regional GeoJSON selection reaches building filtering before area/index/tiling work.

Seasonal sea-ice science is maintained in the sibling `bst-sea-ice` repository. The small compatibility redirects and the style adapter chain remain available here. Contour generation belongs to `bst-rbt-vectorvector`.

## Qualification and history

The bounded Stockholm and Washington comparison against upstream ABT 2.2.0 passed with 30 matched main views and eight targeted pairs. Six centre-tile schema checks and the grain-storage, airport, bathymetry and military cases passed. The review records equal-priority NGA name ties and subpixel tiling differences. [Comparison evidence](evidence/abt220-migration-qualification-20261115.json)

Managed merges use an 8,000-row / 64 MiB compressed-data transaction threshold, a 64 MiB compression queue, and up to eight compression workers. The default worker count is the largest of 1, 2, 4 or 8 allowed by the controller JVM's available processor count. SQLite retains `synchronous=FULL`, and ordered writes preserve exact tile bytes. Selected settings are materialized in the owned merge plan and its recovery binding. An individual tile exceeding the transaction threshold commits alone under the existing 128 MiB tile limit; compression items exceeding the queue allowance use the existing serial fallback.

Set optional `merge_options` in the managed configuration to override individual fields. Direct owned merge plans use the same fields under `mergeOptions`. All values must be JSON integers; rows must be positive and fit a Java integer, byte budgets must be 1–134,217,728, and workers must be 1, 2, 4 or 8. Unknown fields are rejected during context admission before producer generation. For example, this rolls back to serial compression and 500-row transactions while retaining the bounded byte defaults:

```json
"merge_options": {
  "transactionRows": 500,
  "compressionWorkers": 1
}
```

`transactionBytes` and `compressionQueueBytes` can also be set explicitly. Existing experimental `mergeQualification` plans remain supported, including their opt-in metrics and historical default of one compression worker. Specify `compressionWorkers` explicitly when comparing transaction policies. A plan cannot combine `mergeOptions` and `mergeQualification`; routine production does not enable qualification timers.

Qualify changes on representative regional inputs before a planet build, then retain the completed run's required checks and release evidence with its published output.

Current release contracts and family ownership are listed in the [layer register](layer-porting-register.md). Setup details are in [dependencies](dependencies.md). Historical experiment retention is described in the [curation review](source-curation-and-jvm-review.md).

Keep generated processing data in owned temporary directories and publish reusable output outside them. Cleanup requirements are recorded in [AGENTS.md](../AGENTS.md).

- [ABT release review, implementation mapping and WSL verification](abt-upgrade-procedure.md)
