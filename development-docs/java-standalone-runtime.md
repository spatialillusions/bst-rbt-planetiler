# Standalone Java producer

The distribution contains a runnable `planetiler-rbt.jar`, its pinned SDK and JDBC libraries under `lib`, native GDAL/GEOS/PROJ/Wagyu/DuckDB/SQLite libraries under `native`, and source configuration/mapping resources under `resources`. Install Java 25 and retain this directory structure. The qualified native package targets Windows x64 with the Microsoft Visual C++ x64 runtime used by its GIS binaries, including `msvcp140_2.dll` and `vcomp140.dll`. Reference tests and the developer GIS setup can still use Python. The distributed conversion commands launch Java workers and the explicitly selected Osmium executable when an OSM extraction needs it.

## Commands

Replace `/absolute/...` with paths on the host machine. Run `--help` for the command list.

```powershell
java -jar dist/standalone/planetiler-rbt.jar init --directory /absolute/context
java -Xmx1g -jar dist/standalone/planetiler-rbt.jar doctor --working-directory=/absolute/context
java -Xmx1g -jar dist/standalone/planetiler-rbt.jar acquire static --request /absolute/static-request.json --result /absolute/static-result.json
java -Xmx2g -jar dist/standalone/planetiler-rbt.jar prepare-sources --request /absolute/raw-request.json
java -Xmx2g -jar dist/standalone/planetiler-rbt.jar prepare-adapters --request /absolute/adapter-request.json
java -Xmx2g -jar dist/standalone/planetiler-rbt.jar prepare-matched --request /absolute/matched-plan.json
java -Xmx1g -jar dist/standalone/planetiler-rbt.jar run --request /absolute/producer-plan.json
```

`init` installs configuration/mappings in a fresh owned context and rejects conflicting existing files. `--working-directory=PATH` chooses the context for individual commands. A `run` plan supplies its own `context`. Native configurations and private scratch directories are resolved automatically from the distribution. The normal source commands use the request contracts in the acquisition and preparation guides. The thin development profile continues to support direct Java class entrypoints.

`doctor` exercises GEOS union and MakeValid, integer-ring Wagyu cleaning, water union and OGR repair. It records native versions, code identities, completed calls and process-memory ceilings in its small owned `test-output/runtime-check` directory.

## Source freshness

Acquisition requests accept `maxAgeSeconds`, default 86400, and `sourceMaxAgeSeconds` overrides. Zero requests an update check for every new cohort. For example, this policy checks static Natural Earth inputs weekly and Overture daily.

```json
{
  "maxAgeSeconds": 86400,
  "sourceMaxAgeSeconds": {
    "natural_earth_10m": 604800,
    "overture": 86400
  },
  "allowDownloads": true,
  "maximumDownloadBytes": 1073741824,
  "reserveBytes": 5368709120
}
```

These are policy fields to combine with the selected source request. An expired age triggers a metadata check. Unchanged upstream content keeps its verified local payload. Changed content downloads into an immutable version, then a completed cohort freezes that selection. An existing run keeps its cohort during recovery even if newer upstream data appears. `offline=true` prevents metadata and payload HTTP. [Complete source request formats](java-source-acquisition.md)

Static acquisition preserves source catalogs, validates streaming lengths and hashes, and resumes eligible transfers using strong validators. ZIP preparation checks member paths, expansion limits, CRC and byte counts while extracting. Routine preparation uses structural metadata and bounded geometry inspection. Deep source comparisons remain explicit qualification settings.

## Persistent plans

A `bst.java-producer-run/v1` plan contains `context`, `work`, an optional aggregate `memoryMiB` ceiling, and ordered `steps`. Each step contains a portable unique `id`, a CLI `command`, string `arguments`, explicit existing `inputs`, expected `outputs`, and optional `heapMiB`, `threads` and JVM arguments. Use absolute paths. Input/output arrays contain regular files whose closed identities define safe step reuse.

The runner owns the process tree, writes a durable bound plan and software identity, and runs each leaf in a fresh installed-Java subprocess. It prints `START`, `COMPLETE` and `REUSE` progress, tees child output to the terminal and attempt logs, and retains failed attempts. Completed steps can be reused when their plan, software and input/output identities still match. A changed source or distribution requires a new bound plan/workspace. Healthy work has no elapsed planning-estimate deadline.

The default aggregate ceiling is 75% of physical RAM, capped at 48 GiB. Set individual heaps below that ceiling and leave capacity for native workers, memory-mapped cache and the operating system. Native workers retain their own 2-GiB process or 4-GiB water-job limits. Explicitly declared source/geometry budgets continue to apply.

The maintained four-family recipe supports `processing_backend=java` and an explicit `recipe_file`. `control` implements context/source binding, audit, merge-plan, finish and publication. `merge` preserves disjoint layer messages with streaming SQLite scans. Routine merge verifies source accounting inline. Deep mode additionally reads back and compares stored layer payloads.

To export an already configured recipe, supply this request to `plan --request EXPORT.json`, then invoke `run` on its output.

```json
{
  "recipe": "/absolute/controller/producer-recipe.json",
  "work": "/absolute/run/producer-supervision",
  "output": "/absolute/controller/producer-plan.json",
  "bindings": {
    "planetiler_context": "/absolute/run/context",
    "run_dir": "/absolute/run",
    "planet_pbf": "/absolute/sources/planet.osm.pbf",
    "planet_sha256": "REPLACE_WITH_ACCEPTED_SOURCE_SHA256",
    "overture_catalog": "/absolute/run/context/config/auxiliary-sources.json",
    "overture_manifest": "/absolute/run/overture-buildings.json"
  }
}
```

Regional recipes additionally bind `regional_pbf`, `regional_pbf_sha256` and `region_bounds`. Export the unmodified Java recipe before adding external supervision agents. All selected family profiles must belong to the same standalone producer distribution. Existing full-planet source qualification contracts remain enforced. Regional qualification establishes regional behavior.

Published RBT archives and compact evidence belong outside disposable workspace. Retire the run context, node cache and incomplete intermediates after their owning processes close and successful output publication has passed routine checks. The enclosing mapbundle runner owns that terminal cleanup.

## Building the distribution

Build this repository with its pinned SDK and Maven dependencies. Pass the completed build directory and native dependency configurations to `scripts/Publish-Standalone.ps1`.

`scripts/Initialize-Geo.ps1` creates `dist/native/native-geodesic-windows.json` and `dist/native/abt-geos.json` from the installed developer GIS dependencies. The existing `config/wagyu-kernel.json` identifies the qualified Wagyu library. These setup-time files provide the publisher's GIS, preparation-GEOS and Wagyu inputs.

```powershell
./scripts/Publish-Standalone.ps1 `
  -BuildDirectory /absolute/build-output `
  -MavenRepository /absolute/maven-repository `
  -SdkJar /absolute/planetiler-sdk.jar `
  -GisConfiguration /absolute/native-geodesic.json `
  -PreparationGeosConfiguration /absolute/abt-geos.json `
  -SpatialExtension /absolute/spatial.duckdb_extension `
  -WagyuConfiguration /absolute/wagyu-kernel.json `
  -DestinationDirectory /absolute/this-repository/dist/standalone
```

Publish a fresh destination. Packaging checks the SDK/native pins, creates a staged distribution and atomically publishes it with `distribution.json` file identities. Compiled artifacts remain under this producer's own `dist`. GDAL and PROJ data directories come from the supplied GIS configuration. Preparation uses its separately pinned GEOS version to preserve the existing ABT preparation operations.

Preserve each active run's immutable artifact. Runtime changes require representative qualification before a full mapbundle build; retain source, recovery, geometry and package evidence with the selected distribution. The optional water connectivity override below uses the existing completed Nordic kernel trials plus focused wiring and artifact qualification.

### Optional water connectivity workers

The producer recipe accepts optional `water_connectivity_threads`, an integer in
`1..min(worker_threads,64)`. It affects only core's read-only water adjacency
workers. Omission emits no flag and inherits the resolved water union count,
including serial union (`1`). Existing public Java overloads retain that behavior.
Explicit configuration requires a selected core JAR whose `RbtMain` supports the
option; the recipe rejects legacy JARs that would silently ignore it. The recipe
continues to resolve downstream water union workers to `min(worker_threads,4)`.
The direct Java option is `--water-connectivity-threads=8`; downstream workers,
pending component count and oversized native-union draining remain controlled by
`--water-union-threads`.

Water diagnostics retain `connectivity.threads` and add
`effectiveConnectivityThreads` and `effectiveUnionThreads`. Configuration, generated
`producer-recipe.json`, admitted argv and selected distribution must be frozen
together for resume: `RegionalRbtControl` hashes configuration/recipe and verifies
profile pins; the persistent runner binds planned argv and runtime identity.
Rollback by omitting the option and restoring the verified configuration/recipe
and distribution pins.

Eight connectivity workers require explicit host/profile admission. Matched
Nordic store trials reduced median isolated connectivity wall time from 1124.38
to 753.23 seconds while CPU increased from 5329 to 6850 seconds and observed
commit rose from about 4.6–4.8 to 7.1 GB. Eight workers double the four-worker
geometry-cache and pending-batch budgets (1M vertices and 8 MiB SQLite cache per
worker; up to 1M returned pairs per batch). These are budget relationships, not
a fixed production memory claim. Whole-producer peaks occur in different stages
and must not simply be added; SDK/main DB, mapped nodes, fanout, geometry and OS
headroom still need admission. Outer workers, heap and job ceilings are unchanged.
Focused qualification uses `DeferredWaterTest`, `ParallelWaterConnectivityTest`,
`ParallelWaterUnionTest`, `WaterConnectivityOptionTest` and the maintained recipe
CLI tests in `test/tooling/test_routine_archive_v1.py`; full Nordic kernel trials
are retained under the 2026-11-20 performance history.
