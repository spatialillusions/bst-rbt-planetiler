# Source curation and JVM migration review

The ABT 2.2.0 integration passed the matched Stockholm and Washington qualification before this cleanup began. Its accepted inputs, outputs, software snapshot and visual review are retained under `D:/geodata/Planetiler/history/abt220-comparison-20261114-v1`.

## Reviewed source retention

The current implementation uses `RbtMain`, the 63-layer contract, installed GIS workers, producer-owned source preparation, regional recipes, bounded archive validation and matched upstream-reference tools. The WSL import, SQL, export, workspace and supervision scripts remain maintained. Their original upstream configuration and tool locks remain available for future release verification.

The reviewed retirement moved 53 additional orphaned or superseded scripts into `D:/geodata/Planetiler/history/planetiler-repository-curation-20261115-v1/retired-source`. The admission manifest records their internal, test and mapbundle-pipeline callers. Each move preserved the file identity and SHA-256. Three historical complete-input oracle PBFs above the repository fixture ceiling and their case configurations were also moved into the curation history. The compact Java regression geometries remain self-contained. Historical full-input reproduction requires staging those external pinned inputs. Earlier experimental water routes, completed run controllers and historical sea-ice wrappers were already archived under `D:/geodata/Planetiler/history/abt220-source-integration-20261114`.

Supported inspection, rendering, source acquisition and focused oracle entrypoints remain available. Versioned archive merge helpers, native geometry regression fixtures and sea-ice style compatibility helpers have actual callers or tests. The Wagyu DLL and its configuration remain required by the qualified geometry worker. Producer distributions and the accepted 59-layer baseline remain under `dist`.

`Import-UpstreamSchema.ps1` now imports the complete tracked upstream schema tree, including nested static SQL. A normal-entrypoint fixture verified all 180 files against the pinned upstream revision. Generated upstream files are excluded through Git tree enumeration.

## Migration findings

| Current component | Work performed | JVM assessment |
| --- | --- | --- |
| Ice-sheet conversion | Vectorvector `PrepareIceSheet` already reads the official polygon ZIP and writes EWKB through its public JVM CLI | Keep the existing qualified Kotlin implementation. Further orchestration changes have no measured numerical benefit. |
| Administrative, hydrographic and Overture adapters | Python constructs DuckDB SQL and invokes native GDAL operations | Measure native query and I/O stages before a language port. DuckDB JDBC would introduce another native dependency while GDAL remains required for other sources. |
| DAM and independent OSM preparation | Installed Osmium performs the actual extract/filter work | Existing bounded actual CLI checks took approximately 6.1 and 6.5 seconds. A wrapper port would preserve the same native work. |
| DISDI source preparation | GDAL reads FileGDB and writes prepared geometries | The complete 1,656-feature installed-runtime check took 3.58 seconds. Preserve the source fingerprint and canonical-geometry guards. A Java GDAL port would still require a native binding and its distribution. |
| NGA snapshot assembly | Streams frozen gzip JSON pages to typed TSV with source, ID, count and byte-budget checks | A reasonable bounded future Java candidate using existing Jackson and gzip APIs. First record real page-decode, hashing and write timings. Preserve exact field order, null formatting, IDs and receipts in a differential fixture. |
| Ocean and ice-sheet spatial indexing | GDAL creates QIX and checks the original shapefile inventory | Keep producer ownership. A Java wrapper would need GDAL JNI or the same external process. Validate support for the exact shapefile variants before replacing it. |
| Polygon repair and landcover union | Long-lived isolated Python ctypes workers call GEOS | Direct Java/native binding could remove protocol overhead. It requires measured per-call overhead and equivalent cancellation, worker memory limits, process isolation, GEOS version pins and geometry results. |
| Geodesic area | Java FFM calls the qualified PROJ C API; a Java GeographicLib mode also exists | Retain the recipe selection pending rounding and ordering qualification. |
| Matched upstream reference | Imposm, PostgreSQL/PostGIS, DuckDB, GDAL and Tippecanoe do the work | Washington road SQL took about 2 hours 56 minutes. Its building shard took about 19 minutes. Those measurements justify SQL/I/O investigation before replacing Python control code. |

The cleanup removes unused Python entrypoints. This review adds no new numerical port because the available timings measure native operations and do not establish a Python bottleneck. The next useful migration experiment is the bounded NGA assembly differential fixture followed by actual phase timing. Replacing geometry workers is a larger qualification project.

## Execution hold

The original approval hold was superseded by the authorized global run. The 17 November performance candidate and updated Java migration investigation are recorded in [spatial preparation performance and Java migration](spatial-performance-and-java-plan.md). Preserve active distribution and source pins until that run closes.
