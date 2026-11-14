# Bounded ABT 2.2 reference runner

`scripts/wsl/run-abt220-reference.py` executes the unmodified ABT release models and scripts from commit `9f1f2a3e90176be19f5b8acc398a1123bb140654`. Its coverage is the 38-table Imposm mapping, 21 required auxiliary configurations, all 36 cartographic SQL scripts, all 62 SQL exports and the separate original Overture building shard/tile pipeline. The original bundler joins the resulting MBTiles.

The runner and its plan must be frozen beside `run-reference-unit.py` during execution. The supervisor verifies their hashes before launch and enforces a systemd user service with 12 GiB memory, zero swap, two CPU equivalents, 256 tasks, a four-hour deadline and whole-cgroup termination. The runner independently checks those kernel limits. PostgreSQL data and every intermediate remain on the metadata-enabled D Temp mount prepared by `prepare-workspace.py`.

## Plan

The JSON schema identifier is `bst.abt220.reference-plan/v1`. Paths in this plan are WSL paths. Each file pin contains `path`, `bytes` and `sha256`.

- `upstream_commit` contains the commit above. `upstream` points to its pristine checkout.
- `workspace` names a fresh child of `/mnt/bst-abt220/<run-id>`.
- `bounds` contains the buffered AOI as `[west, south, east, north]`.
- `tools` maps `imposm`, `tippecanoe`, `tile-join`, `duckdb` and `ogr2ogr` to installed executable pins.
- `osm`, `buildings` and `landcover` pin the matched regional PBF, raw-column Parquet and shared neutral landcover FlatGeobuf.
- `auxiliary` contains the SQL-required source transports. Each row adds `config`, the upstream JSON filename, to its file pin. Optional `transport` supplies the actual local `type` and `zipped` values. The upstream import options and layer definitions remain intact.
- `reserve_free_bytes` defaults to 700 GiB. `data_version` defaults to `2026-11-14.0`.

The Overture landcover auxiliary row must use the shared neutral FlatGeobuf with `transport` set to `{"type":"fgb","zipped":false}`. NGA REST TSV transports use `{"type":"csv","zipped":false}`. This avoids the upstream text importer renaming a canonical input file.

## Execution

Run `python3 scripts/wsl/run-abt220-reference.py preflight PLAN` to verify input/tool pins and instantiate the upstream models. This action produces no reference tiles. API qualification using synthetic transport files likewise establishes model compatibility only.

The Windows controller mounts the owned physical D Temp directory just before execution, then invokes the supervisor as the ordinary WSL user.

```sh
python3 scripts/wsl/run-reference-unit.py --plan PLAN --output /mnt/bst-abt220/RUN/supervision --execute
```

The supervisor invokes `run-abt220-reference.py run PLAN --execute`. The runner initializes a private PostgreSQL 18 database, starts TCP-only connections on a selected loopback port and propagates that port into the server environment for the original SQL's dblink calls. It stops that database in its terminal path and writes `result.json`, including exact export coverage, empty-layer counts, original source pins, tool pins, database/GIS versions, output SHA and stop status. The supervisor separately proves cgroup closure. Unmount uses the workspace helper after closure.

## Matching and interpretation

Both implementations consume the same PBF, whole building footprints and neutral union landcover geometries. The reference imports full static/NGA/landcover context before its original SQL, preserving contextual ranking. Huge OSM ocean and ice geometries use the original importer's buffered-AOI clipping. All SQL exports receive an explicit OGR AOI filter and clip after cartographic processing, keeping their tile archives bounded. Record the ocean/ice boundary difference when inspecting interior cameras.

Windows GEOS 3.15 / PROJ 9.9 and WSL PostGIS GEOS 3.14.1 / PROJ 9.7.1 have distinct qualified versions. Compare geometry and attributes semantically, and inspect matched theme/camera/font/sprite renders. Ring ordering and antialiasing can differ. The renderer interface is documented in [renderer comparison](renderer-comparison.md).

Unknown-geometry FlatGeobuf exports use a 17-digit GeoJSON-sequence transport for the installed Tippecanoe reader. The adapter omits unset properties and synthetic row FIDs to preserve the original FGB reader's numeric, string and feature-ID semantics. Actual point, line, polygon and collection controls preserve geometry and typed values. Native-FGB and transported MVT controls match exact properties, types, geometry and IDs.

The Stockholm and Washington production/reference review passed 30 main pairs, eight targeted pairs and six centre-tile schema checks. The retained evidence records equal-priority NGA name ties and subpixel segmentation/quantization differences. [Qualification evidence](evidence/abt220-migration-qualification-20261115.json)

Closed finite-budget attempts can reuse an exact database checkpoint after plan, unit closure, PostgreSQL control and file-identity verification. Completed SQL, source FGBs and accepted original building archives remain reusable during a reference-only export correction. Per-attempt terminal receipts remain immutable, and the controller atomically replaces its current completion pointers.
