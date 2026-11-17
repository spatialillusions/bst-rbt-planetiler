# Planetiler RBT

This producer implements ABT 2.2.0 schema 2.1.0 with 63 vector layers. The qualified source includes generic multipolygon recovery, regional building selection before preprocessing, land-cover overview layers from zoom 0, buildings from zoom 11, and the release-pinned bathymetry and Overture land-cover adapters.

## Build and install

Use installed Java 25, Python 3.13, Node 24 and Maven. Install the Python GIS dependencies through `scripts/Initialize-Geo.ps1`, then build with `scripts/Build.ps1`. The GIS setup writes the qualified native configuration and official matching geodesic header under `dist/native`.

```powershell
./scripts/Initialize-Toolchain.ps1
./scripts/Initialize-Geo.ps1
./scripts/Build.ps1
```

The build publishes `dist/planetiler-rbt.jar` and its source/checksum manifest. Consumers should pin the published artifact. The immutable ABT qualification variants and the accepted legacy-59 binary are retained under `dist/abt-2.2.0` and `dist/baselines`.

The main class is `org.releasablebasemaptiles.rbt.RbtMain`. Explicit `--geometry-python` or `RBT_PYTHON` selects an interpreter. `rbt.geodesic_config` or `RBT_GEODESIC_CONFIG` selects a qualified native configuration when reproducing a historical runtime.

## Disk layout and performance

For planet-sized inputs, place the OSM PBF and generated feature/sort stores on one fast SSD and the OSM node cache on a second physical SSD when available. Memory-mapped node lookups can become I/O-bound when the cache exceeds RAM. Separate physical disks allow those reads to proceed alongside input and output traffic. Two partitions on the same device share its I/O capacity. The benefit depends on both drives and the workload.

Set `--temp-nodes` to the cache file and `--tmpdir` to the feature/sort workspace when invoking Java directly. The managed recipe uses `node_root_base` and `generated_root_base`. The mapbundle caller defaults node scratch to `%LOCALAPPDATA%/Temp/bst-mapbundle-pipeline/<run-id>` on C: and bulk processing to D:. Standalone callers choose their own paths.

Allow space for the complete cache, other scratch stores and free-space reserves on each volume. Our current planet node cache is approximately 100 GB. Keep cache files while their JVM is active. After authoritative process closure, retire the disposable cache and feature/sort stores while retaining outputs and useful logs. Managed mapbundle runs arrange this cleanup, including the C: workspace.

## Running with different options

Run commands from this checkout so the profile can find its layer contract, mappings and helper scripts. The profile JAR uses the matching pinned SDK JAR on the classpath. On Windows the classpath separator is `;`.

### Small OSM-only layer selection

This example generates barrier layers within a bounding box from a local PBF. Supply an existing input and fresh output paths. Prepare complete relation dependencies when making an input extract.

```powershell
$run = 'D:/geodata/Temp/planetiler/barriers-20261117-v1'
$cache = "$env:LOCALAPPDATA/Temp/planetiler/barriers-20261117-v1"
New-Item -ItemType Directory -Path $run, $cache -Force | Out-Null
java -Xmx8g --enable-native-access=ALL-UNNAMED `
  -cp 'dist/planetiler-rbt.jar;.tools/planetiler/planetiler-d88cf89.jar' `
  org.releasablebasemaptiles.rbt.RbtMain `
  --osm-path=D:/geodata/OpenStreetMap/sweden.osm.pbf `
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
  --configuration D:/geodata/Temp/planetiler/my-run/configuration.json `
  --output D:/geodata/Temp/planetiler/my-run/recipe.json
```

The `plan` command writes the recipe. Its commands cover context binding, family generation, audit, merge and publication. An unattended controller executes them with the declared working directories, pins and process-closure handling. The configuration must be materialized for the intended source cohort and scope before execution.

| Configuration field | Selection |
| --- | --- |
| `schema` | `bst.rbt.regional-recipe-config/v1` for a region or `bst.rbt.planet-recipe-config/v1` for the planet. |
| `node_root_base` | Absolute cache parent. Each run and family receives its own child directory. |
| `generated_root_base`, `generated_owner_directory` | Owned generated workspace and its enclosing owner directory. |
| `worker_threads` | 1–20 workers, defaults to 8 regional or 20 planet. |
| `heap_mib` | Heap below the aggregate `limits.memory_mib` ceiling, defaults to 8192 regional or 28672 planet. |
| `geometry_native_workers` | 1–8 native geometry workers, default 2. Include their memory in the aggregate budget. |
| `verification_mode` | `routine` by default for newly planned recipes. Use `deep` for explicit qualification. |

The recipe keeps core, cemeteries, land cover and buildings ownership separate. Regional selection reaches buildings before preprocessing. See the [layer register](development-docs/layer-porting-register.md) for family ownership and [verification modes](development-docs/routine-archive-validation.md) for their checks.

## Source preparation and orchestration

Raw OSM belongs under `D:/geodata/OpenStreetMap`, Overture under `D:/geodata/Overture`, and static auxiliary/reference inputs under `D:/geodata/Planetiler/inputs`. Each fresh run materializes its software and raw-reference context under `D:/geodata/Temp`. The mapbundle pipeline admits the source-reader stages, four RBT families, resource budgets and producer-process closure before packaging the resulting archive.

`regional-rbt-v2.py` and `lib/regional_rbt_recipe_v1.py` implement the current four-family recipe. Regional GeoJSON selection reaches building filtering before area/index/tiling work. Global refreshes rebuild RBT while allowing explicitly qualified graph and contour reuse.

Seasonal sea-ice science is maintained in the sibling `bst-sea-ice` repository. The small compatibility redirects and the style adapter chain remain available here. Contour generation belongs to `bst-rbt-vectorvector`.

## Qualification and history

The bounded Stockholm and Washington comparison against upstream ABT 2.2.0 passed with 30 matched main views and eight targeted pairs. Six centre-tile schema checks and the grain-storage, airport, bathymetry and military cases passed. The review records equal-priority NGA name ties and subpixel tiling differences. [Comparison evidence](development-docs/evidence/abt220-migration-qualification-20261115.json)

Global ABT 2.2.0 RBT processing is in progress. Global acceptance follows completion and its required checks.

Current release contracts and family ownership are listed in the [layer register](development-docs/layer-porting-register.md). Setup details are in [dependencies](development-docs/dependencies.md). Historical experiment source, obsolete controllers and chronological records are archived under `D:/geodata/Planetiler/history/abt220-source-integration-20261114`.

Generated processing data belongs under `D:/geodata/Temp`. Publish reusable output under `D:/geodata/RBT-BattleStaffTools`. Cleanup requirements are recorded in [AGENTS.md](AGENTS.md).

- [ABT release review, implementation mapping and WSL verification](development-docs/abt-upgrade-procedure.md)
