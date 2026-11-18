# Spatial preparation performance and Java migration

## Implemented candidate

The isolated `codex/spatial-join-performance` branch adds these changes for the next producer distribution. The active planet run retains its frozen implementation. Integrate and rebuild the distribution after that run closes.

| Change | Preserved behavior | Focused evidence |
| --- | --- | --- |
| Query the representative point's envelope for hole membership | The exact intersection predicate, including boundary hits | 1 candidate instead of 1,000 in the wide-polygon fixture |
| Decode each built-up intersection candidate once | Candidate and union input order | 2 WKB decodes instead of 4 for two hits |
| Cache hole membership and area across zooms 4–7 | Ordered output WKB, class and zoom thresholds | 3 urban-membership calls instead of 12 for three holes |
| Commit component discovery every 128 components | Discovery order, component membership and final seen state | 3 commits instead of 257 for 257 separate components |

The normal `prepare-abt220-auxiliary.py` entrypoint uses a component commit interval of 128. A request can set `component_commit_interval`, or the CLI can override it with `--component-commit-interval`. Accepted values are integers from 1 through 4096. Interval 1 enables the previous transaction cadence for comparison. This batches discovery bookkeeping. Geometry budgets and worker admission retain their existing policies.

The existing complete-ingest checkpoint remains the recovery boundary. An interrupted discovery batch can leave a hot SQLite rollback journal. Recovery opens a private copy of the closed database and journal, lets SQLite roll back the copy, verifies immutable ingest content, then resets all discovery state in a fresh destination. The original database and journal remain untouched. Focused crash tests cover interrupted writes and preservation of pre-existing scratch paths. Producers must be authoritatively closed before checkpoint recovery. WAL stores continue through the normal SQLite read-only backup path when readable.

Qualification comprises 18 ABT tooling tests and 6 ingest-recovery tests. It includes exact ordered geometry parity against the previous smallcover implementation, component parity across transaction intervals, parameter validation and interrupted-transaction recovery. Small synthetic timing results and the standalone Java area probe are retained under `D:/geodata/RBT-BattleStaffTools/history/spatial-join-performance-20261117`. Fixture timings measure this change on a shared machine. A representative source comparison after production closure remains necessary to estimate end-to-end gains.

## Current language boundaries

| Conversion responsibility | Current implementation | Java migration route |
| --- | --- | --- |
| OSM parsing, multipolygon repair, layer rules, tile encoding, DAM and place indexes | Java | Keep these implementations and reuse their source readers and indexes |
| Building ellipsoidal area | Java GeographicLib mode and Java FFM calls to PROJ | Qualify the existing Java mode against ordering and rounding requirements |
| NGA frozen JSON/gzip pages to TSV | `prepare-nga-snapshot.py` | Jackson streaming, Java gzip and buffered TSV output |
| Administrative and hydrographic preparation | Python constructs DuckDB SQL | Run the pinned SQL through DuckDB JDBC |
| Overture GeoParquet to FlatGeobuf | `lib/overture_landcover.py`, DuckDB spatial and GDAL | Java acquisition/preparation entrypoint using pinned DuckDB JDBC and compatible format I/O |
| ABT auxiliary built-up and smallcover preparation | `prepare-abt220-auxiliary.py`, GDAL and Shapely/GEOS | Java indexed discovery and bounded child geometry workers |
| Geometry repair, landcover union and water workers | Python workers invoking GEOS/Wagyu | Java child processes calling the same native libraries through FFM |
| DISDI FileGDB curves and other vector adapters | GDAL | Java GDAL binding or a separately qualified reader preserving curve linearization |

Java conversion entrypoints can eliminate the production Python interpreter while retaining the native scientific libraries. Fully managed Java geometry and format I/O require separate qualification. DuckDB JDBC, GDAL bindings, SQLite JDBC and FFM workers still carry native runtime dependencies.

The current RBT code already uses indexed spatial stores, ordered worker queues, parallel water connectivity/union and parallel DAM/cemetery reads. Additional blanket parallelism needs stage measurements and memory admission. The new smallcover optimizations target repeated work visible in its existing implementation.

## Recommended implementation sequence

1. Move NGA assembly into the existing producer JAR. Preserve column order, TSV quoting, missing values, coordinate formatting, sorted unique IDs, bounds, source checks and atomic publication. Python and Java floating-point string formatting differ at some magnitudes. Use differential gzip-page fixtures covering those values. Version source identity receipts explicitly because Java file identity differs from Python `st_dev`/`st_ino` on Windows. Measure real decode and write time before claiming a speed gain.
2. Move DuckDB administrative, hydrographic and Overture preparation into Java using the same pinned database version, SQL, spatial extension and memory/thread budgets. Compare schemas, CRS, counts, geometry and publication/recovery behavior. Retain acquisition receipts and optional-download behavior. This consolidates orchestration and dependency installation. The native query engine still performs most computation.
3. Port ABT component discovery, scratch SQLite and progress reporting into Java. Reuse the existing spatial-store and bounded-work patterns. Keep stable component and output order, full global connectivity, all source classes and the current vertex limits. Compare fresh ingest and recovered ingest on the same extracts.
4. Replace Python GEOS/Wagyu workers with Java child processes using FFM and the same pinned native libraries. Preserve binary protocols, process isolation, crash diagnostics, cancellation and memory limits. This removes Python from the expensive geometry path while retaining established geometry semantics. Avoid loading crash-prone native operations directly into the main producer process.
5. Evaluate fully managed JTS and Java format readers separately. Qualify invalid and nested multipolygons, touching rings, large connected components, holes, polar/dateline geometries, buffers and precision. FileGDB curves remain an explicit reader capability requirement. Retire GDAL/GEOS/PROJ only when their last qualified consumer is replaced.

Each migration should ship through the normal producer CLI and producer-owned distribution, with a matched small extract and bounded failure/recovery tests. Python remains suitable for differential tests. Broader repository orchestration can migrate independently after the conversion entrypoints stabilize.

## Existing Java area mode experiment

The current recipe selects `--building-area=proj`, while `RbtMain` also provides `--building-area=java`. A standalone Java 25 probe exercised the retained 16-row `overture-near-half-areas.json.gz` fixture. Java GeographicLib differed from the expected rounded square-metre value in all 16 deliberately selected rounding-boundary cases. The existing PROJ implementation matched all 16. The maximum absolute unrounded difference was approximately 0.00003131 square metres.

This is a targeted boundary fixture. It does not estimate a general mismatch rate. Area rounding can affect ordering, so switching the recipe to Java area requires explicit semantic and rendered comparisons. The probe preserves the existing recipe selection.

## Primary references

DuckDB exposes its query engine through standard Java JDBC APIs. Use the existing project version pins when introducing it. [DuckDB Java documentation](https://duckdb.org/docs/current/clients/java/overview)

GeoTools provides GeoPackage access and spatial-index APIs that can be evaluated for Java format preparation. Its dependency footprint and exact supported schema need review. [GeoTools GeoPackage documentation](https://docs.geotools.org/latest/userguide/library/data/geopackage.html)

GDAL's OpenFileGDB driver supports curved geometries. A replacement must preserve the project's linearization behavior. [GDAL OpenFileGDB documentation](https://gdal.org/en/stable/drivers/vector/openfilegdb.html)

JTS GeometryFixer documents its repair semantics, including possible alterations to valid inputs. Porting GEOS repair requires differential qualification. [JTS GeometryFixer source](https://github.com/locationtech/jts/blob/master/modules/core/src/main/java/org/locationtech/jts/geom/util/GeometryFixer.java)
