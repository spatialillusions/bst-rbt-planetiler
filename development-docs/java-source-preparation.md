# Java source preparation

Four conversion entrypoints are implemented in the producer JAR. They use installed Java 25. DuckDB conversion uses JDBC 1.5.6.0 and its matching spatial extension. Administrative polygon area uses the installed GDAL C library through Java FFM, preserving the former EPSG:3857 area operation and float32 storage.

## Build and distribution

Run `scripts/Build.ps1` using the documented installed toolchain. `scripts/Publish-Dist.ps1` publishes the profile JAR, pinned JDBC JAR, Windows JNI library and checksummed build metadata in this repository's `dist/`. The JNI library is extracted from the pinned Maven artifact during publication. The published JDBC classes-only JAR preserves every upstream Java class and omits bundled native payloads. This makes the vendor loader use the separately pinned native library and prevents random temporary DLL extraction. Build metadata records both the original Maven digest and the published dependency digests. The JDBC wrappers select `dist/native` as the Java library path. Install the matching DuckDB spatial extension during dependency setup and provide its explicit path. Conversion disables extension auto-installation and auto-loading.

The existing producer SDK JAR remains necessary on the classpath. The wrappers default to `.tools/planetiler/planetiler-d88cf89.jar` and accept `-SdkJar` for an installed producer SDK. Each wrapper also accepts `-ProfileJar` and `-Java`. JDBC wrappers accept `-DuckdbJar`. Standalone conversion commands resolve installed Java directly.

The commands below are development wrappers with explicit native paths. The standalone `java -jar` commands use the package's GDAL and Spatial bindings when those paths are omitted. An explicit Spatial path in external-runtime mode must match the package's pin. [Standalone source preparation](prepare-full-render.md)

```powershell
$run = 'D:/rbt/run'
$spatial = 'D:/rbt/standalone/native/spatial.duckdb_extension'
./scripts/Prepare-NgaSnapshot.ps1 -Request "$run/nga-request.json"
./scripts/Prepare-Hydrographic.ps1 -Context "$run/context" -SpatialExtension $spatial
./scripts/Prepare-Admin.ps1 -Context "$run/context" -SpatialExtension $spatial -GdalConfiguration ./dist/native/native-geodesic-windows.json
./scripts/Prepare-OvertureLandcover.ps1 -Request "$run/landcover-request.json"
```

Hydrographic conversion accepts optional `-Region ID` to select a previously prepared regional NGA snapshot. Administrative and hydrographic commands accept `-OutputDirectory` under the context's prepared-data or owned generated root. They consume the existing prepared-source manifests and vendored policy SQL. Defaults produce the established six administrative GeoParquet files and hydrographic label GeoParquet.

NGA uses the existing `bst.nga-fresh-snapshot/v1` request. Its result uses the explicitly versioned `bst.nga-fresh-snapshot-result/v2` identity contract. Java file identities and Python source-stamp identities require different receipt handling. Preserve the request's independent raw snapshot/configuration pins and budgets. The converter reports per-page progress, preserves failed partial outputs and publishes a ready receipt after output completion. TSV quoting, Unicode, empty values, booleans and Python-compatible floating-point spelling are qualified byte-for-byte.

The land-cover request has explicit resource and acquisition bindings.

```json
{
  "schema": "bst.overture-landcover-jdbc/v1",
  "plan": "D:/rbt/run/landcover-discovery/plan.json",
  "sync_receipt": "D:/rbt/run/landcover-sync.json",
  "store": "D:/rbt/sources/overture",
  "output": "D:/rbt/run/landcover.fgb",
  "spatial_extension": "D:/rbt/standalone/native/spatial.duckdb_extension",
  "memory_mb": 512,
  "scratch_bytes": 10737418240,
  "reserve_bytes": 751619276800
}
```

Land-cover output must be fresh and outside the raw store. The command acquires the downloader's Windows store lock, validates the complete partition inventory and holds read-only source handles. Verified source digests are inherited through matching Windows file identities. A legacy partition without an identity binding is hashed once and receives a compatible identity-cache sidecar. It preserves all classes selected by the pinned ABT predicate. Routine verification checks the successful writer row count and FlatGeobuf schema/CRS metadata. Successful spill cleanup is automatic. Failed attempts retain their owned partial directory.

## Qualification

Fourteen focused JUnit tests passed, including all 128 retained official land-cover source identities with zero payload bytes rehashed. Eight differential tests passed across the four entrypoints. NGA coverage includes 9,000 retained rows from three source families and 10,000 floating-point cases. Administrative coverage includes all six outputs over bounded extracts from the eight actual source datasets. Hydrographic and land-cover fixtures compare all attributes and geometry WKB. Lock contention, changed inputs, failure publication, output reuse and legacy identity-cache recovery are exercised.

Administrative routine mode records the GDAL area operation and layer checks. The former diagnostic LSIB distance audit is omitted. It did not affect the export policy or row selection. Deep numerical diagnostics remain available through the retained qualification tooling. The Java implementation is currently qualified on Windows x64.

## Rollout and remaining migration

Keep the active planet run's frozen JAR, helper namespace and native bindings intact. These Java commands are ready for a subsequent source-preparation plan. The prepared mapbundle caller change automatically selects a published bst.java-source-preparation/v1 capability for new plans, with explicit JVM admission and native dependency pins. Integrate that caller change after the current attempt closes. Existing frozen plans retain their commands. Publish and pin the JDBC JAR, JNI library and spatial extension along with the producer JAR in the new plan.

Python remains in ABT built-up/smallcover preparation, GDAL vector adapters, GEOS/Wagyu child workers and some acquisition/controller helpers. Subsequent changes should port component discovery and scratch SQLite first, then preserve the bounded child-process protocols when replacing native geometry workers with Java FFM. FileGDB curve linearization, failure isolation and original recovery contracts require focused comparisons. Keep the existing PROJ building-area mode, whose near-rounding-boundary results differ from the managed Java alternative. The retained Python converters serve as differential oracles and compatibility paths until their callers migrate.
