# Java source acquisition and adapters

The producer provides `org.releasablebasemaptiles.rbt.acquisition.AcquireSources` and its `run(command, request)` API. Its CLI accepts `static|nga|overture --request REQUEST.json --result RESULT.json`. Results and source cohorts use exclusive publication. Reuse the existing Java NGA, administration, hydrographic and land-cover converters after acquisition.

Replace `/absolute/...` placeholders with platform-native absolute paths before invoking the commands.

## Shared policy

Requests accept these settings.

| Setting | Default | Meaning |
| --- | --- | --- |
| `allowDownloads` | `false` | Explicit payload transfer opt-in |
| `offline` | `false` | Disable all HTTP, including metadata checks |
| `maximumDownloadBytes` | `0` | Invocation transfer ceiling, including retried payload bytes |
| `maximumObjectBytes` | 1 TiB | Individual raw object ceiling |
| `maximumMetadataBytes` | 64 MiB | Per-response metadata ceiling, configurable through 256 MiB |
| `reserveBytes` | 5,000,000,000 | Disk free-space reserve |
| `maxAgeSeconds` | 86,400 | Maximum age of a successful metadata check before checking again for a new cohort |
| `sourceMaxAgeSeconds` | `{}` | Per-source age overrides keyed by static catalog ID, `nga_geonames_FAMILY`, or `overture` |

Metadata checks can run with payload downloads disabled. Setting an age to zero checks again for each new cohort. Immutable release/object pins and an already-published run cohort remain authoritative for that cohort. An offline invocation can consume an older verified cache. Acquisition preserves older accepted inputs and original receipts.

Transfers use strong ETag identity, exact status/length/range checks, SHA256 receipts, durable prefix checkpoints and pending-publication recovery. A zero-byte identity checkpoint precedes creation of a new partial, covering interruption before the first committed block. Servers without strong ETags restart interrupted transfers from zero. Accepted files survive failed replacement downloads. Cooperative store/source locks exclude simultaneous writers. Progress follows each committed 8-MiB block. Read inactivity is bounded by the HTTP socket timeout. Raw-object CPU/I/O supervision remains the enclosing controller's responsibility.

## Static sources

```json
{
  "catalog": "/absolute/source-store/source-catalogs/run/catalog.json",
  "store": "/absolute/source-store",
  "cohort": "/absolute/run-workspace/source-cohort",
  "only": ["natural_earth_10m"],
  "allowDownloads": true,
  "maximumDownloadBytes": 1073741824,
  "sourceMaxAgeSeconds": {"natural_earth_10m": 604800}
}
```

The catalog retains existing `entries`, `id`, `path`, `url`, `format`, `zipped` and optional content pins. Accepted canonical `store/entry.path` inputs can be adopted through their original source receipts. `existingRoot` selects a separate existing raw-input root. Content-identity reuse requires a strong matching validator or a pinned digest. Offline reuse accepts a verified local receipt. New content is published under immutable `versions` paths and the cohort freezes ID/path/source-receipt selections in `static-sources.json`.

For a relative catalog `localSource`, provide `localSourceRoot`. This supports the vendored Natural Earth physical-centerline archive without a network request.

For an all-layer render, pass these IDs as a nonempty `only` array of distinct, exact static catalog IDs. Omitting `only` selects all eligible static entries, including legacy inputs outside that recipe. [All-layer preparation](prepare-full-render.md#2-acquire-static-inputs-and-build-the-base-adapters)

| Input group | Static catalog IDs |
| --- | --- |
| General cartography and ocean and ice outlines | `natural_earth_10m`, `ne_physical_centerlines`, `osm_ocean`, `osm_icesheet` |
| Administration | `dos_lsib`, `fieldmaps_adm0_lines`, `fieldmaps_adm0_points`, `fieldmaps_adm0_polygons`, `fieldmaps_adm1_lines`, `fieldmaps_adm1_points`, `fieldmaps_adm2_lines`, `fieldmaps_adm2_points` |
| Hydrographic names, airports and military installations | `usgs_domestic_names`, `ourairports_airports`, `ourairports_runways`, `disdi` |
| Natural Earth depth bands, when selected | `ne_bathymetry` |

Use the catalog to check the selection before invoking `acquire static`. That command publishes a cohort from accepted inputs. With downloads disabled, online acquisition can check provider metadata, but an uncached payload still needs explicit transfer permission. Offline acquisition can use a verified store, an `existingRoot` with the original adjacent `.source.json` receipts, or a catalog-provided local source. Adoption through `existingRoot` requires the existing verification receipt and its matching payload.

The initialized GIS package supplies the centerline ZIP at `vendor/rbt-schema/static_data/ne_physical_centerlines.fgb.zip`. Set `localSourceRoot` to the initialized `vendor/rbt-schema` directory. The other mandatory static inputs have public catalog URLs. The Java acquisition request needs no provider credential or external download tool for them. If a provider is unavailable, use an accepted copy from the same intended edition with its original receipt and catalog entry. Use `prepare-sources` after acquisition to extract and inspect those bytes using the qualified GDAL runtime. This is separate from the Osmium-based OSM steps and the NGA and Overture acquisition commands.

On 2026-12-11, the catalog initialized by the verified Windows package covered all 17 IDs. A metadata-only HEAD check returned HTTP 200 for all 16 public URLs without authentication. Their reported lengths totaled 3,211,268,917 bytes. Provider responses and editions can change, so use the recorded receipts to reproduce a specific edition.

For a fresh offline cohort from the same store, choose a new `cohort` path
and set `offline: true`, `allowDownloads: false` and `maximumDownloadBytes: 0`.
A successful reuse reports `downloadedBytes: 0`. Reopening an existing
cohort validates and returns its original immutable receipt, including the
downloaded-byte count from its creation.

Mutable URLs can publish a new snapshot. To use an older accepted download
from a separate `existingRoot`, select the same catalog IDs, keep each file
at its catalog-relative path with its original `.source.json`, and use the
offline settings above with a new `store` and `cohort`. The receipt's source
URL must match the catalog, and the original payload must still verify.
A populated store can select its own verified snapshot, so use a separate
store when choosing an older download deliberately.

On 2026-12-11 the Windows x64 standalone JAR acquired `ourairports_airports`
and `ne_bathymetry` from the public providers in 28,356,055 payload bytes.
Two new offline cohorts reused both exact digests with zero payload bytes.
The earlier verified airport snapshot also passed offline adoption after
the live URL published a new snapshot.
[OurAirports downloads](https://ourairports.com/data/) ·
[Natural Earth bathymetry](https://www.naturalearthdata.com/downloads/10m-physical-vectors/10m-bathymetry/)

## NGA

When acquisition exits because the NGA publisher is unavailable, stderr includes
one line prefixed by `BST_SOURCE_OUTCOME ` with a JSON object:

```json
{"schema":"bst.source-acquisition-error/v1","source":"nga","code":"PUBLISHER_UNAVAILABLE"}
```

The command exits nonzero and leaves the requested success result unpublished.
Callers can then request verified-cache reuse for the same configuration, family,
and coverage. Invalid responses and corrupt cache evidence remain errors.

```json
{
  "configuration": "/absolute/source-store/source-catalogs/run/nga-rest-sources.json",
  "family": "hydrographic",
  "store": "/absolute/source-store",
  "output": "/absolute/run-workspace/nga/hydrographic",
  "allowDownloads": true,
  "maximumDownloadBytes": 1073741824
}
```

Families come from the existing configuration. Optional `scope` and `requestBounds` select a frozen regional request. Supply the actual acquisition envelope, including any required regional halo. The default scope is global with null bounds. A durable `store` enables age-based reuse of complete immutable snapshots across fresh output cohorts. An interrupted acquisition retains its fixed-ID snapshot and completed gzip pages for recovery.

Live acquisition verifies metadata/schema, unique sorted IDs, every page's exact membership and final counts. It writes the retained `service-metadata.json`, `snapshot.json`, `pages`, TSV and `records.source.json` formats consumed by `PrepareNgaSnapshot`. Attributes remain subject to the service's nontransactional live behavior. Omitting `store` selects direct acquisition into the explicitly owned output directory.

## Overture

Sync accepts `workers` as an integer from 1 through 32 or `auto`. Direct requests default to one worker. Auto uses one worker per four available processors, rounded up and capped at eight. At most the selected number of objects are queued or running. Transfers share the exact charged-byte budget and aggregate disk admission. Completed file receipts survive another object's failure. A failure cancels outstanding work and joins the pool before releasing the store lock. Report rows retain frozen plan order independently of completion order. JDBC footer/sample verification runs inside each bounded task.

Use `operation=check` with `catalog`, `store`, fresh `output`, optional `release` (default `latest`) and `products` (default building and land-cover products). Complete paginated S3 listings and their proofs produce the existing v2 `catalog.json` and `plan.json` contracts. Latest-release metadata follows the `overture` age setting. The default `checksumPolicy=full-object` checks provider HEAD metadata and accepts only provider-declared FULL_OBJECT SHA256 as cross-key content identity. `checksumPolicy=listing` retains the complete listing/ETag/length identity.

Use `operation=sync` with `plan`, `store` and a fresh `receipt` path, plus explicit transfer admission settings. Sync preserves pending publication, verified existing objects and eligible cross-release reuse. The transfer links a verified object when supported and uses a space-checked, SHA-256-verified copy otherwise. It verifies GeoParquet footer, required typed schema, WKB/CRS metadata and at most 64 rows using pinned DuckDB JDBC. Its v2 sync receipt is accepted by the Java land-cover converter. Existing source digests are inherited only while their local Windows identity remains unchanged. Legacy inputs can be verified against their recorded checksums.

Failed sync attempts retain immutable sibling reports named `RECEIPT.failed-UUID.json`. The success receipt remains available for a retry of the same bound request, which reuses completed object receipts and partial checkpoints. `resumableReceipt=false` retains the initial compatibility behavior of publishing the failure at the requested receipt path, requiring a fresh receipt path for the next attempt.

## Raw preparation and vector adapters

`org.releasablebasemaptiles.rbt.PrepareRawSources` and `PrepareVectorAdapters` each accept `--request REQUEST.json` and expose `prepare(JsonNode)`.

Both requests require `context`. The standalone launcher supplies GDAL by default. Set `gdalConfiguration` to use an explicit installed configuration. Raw preparation also accepts `catalog`, `only` (a source-ID glob), `cohort` (the static cohort file or directory), archive byte/entry budgets and `reserveBytes`. Without a cohort it reads the established context `test-data` layout. Cohort input paths are consumed directly. Raw input handles exclude Windows write/delete sharing during verification and preparation.

Raw preparation checks text headers/row shape/coordinates, GDAL schema/layer/CRS metadata and a ten-feature geometry sample. ZIP extraction checks central-directory Unix file modes, traversal/case collisions, member CRC/length, declared expansion and disk reserves. Member CRC and SHA are computed during streamed extraction. A verified raw digest is inherited under the held source guard. Routine bathymetry checks use metadata and the bounded sample. `deep=true` enables complete geometry inspection for fresh preparation. Routine builds retain the normal publication and structure checks.

Vector `sources` defaults to Natural Earth and physical centerlines. `disdi` selects the pinned raw-linear adapter. Natural Earth selection follows the vendored SQL references. Adapters preserve FIDs, field order/types, selected layer names and EPSG4326. DISDI retains the exact two-stage conversion policy, first `CONVERT_TO_LINEAR` with arc step four, then `GEOMETRY` assembly. Routine verification checks source pins and output count/schema/CRS. SQLite `quick_check` is an explicit deep option.

Fresh DISDI output uses `gdal-raw-linearized-disdi-v3`. Source hash, member inventory and row counts bind the actual accepted download. Each layer records source/output counts and field definitions, source layer name and the preserve-FID policy. Updated download contents and changing counts are accepted through current-input conservation. Deep checks compare complete typed FIDs/attributes and exact or canonical WKB between the current linearized parts and assembled output. Historical reference fingerprints are additionally checked when the raw archive matches that historical fixture. Existing v1/v2 consumers remain available for frozen historical runs.

`GdalVectorIo` provides GDAL-backed layer enumeration, metadata inspection, scalar/null/FID/ISO-WKB streaming, bounded sampling, VectorTranslate and transactional GeoPackage writing. Its explicit `fingerprint` API reproduces the retained Python qualification digest, including field-set/null flags, schema, CRS, FIDs/order and exact or GDAL-normalized WKB. Unsupported non-scalar streaming field types fail explicitly. VectorTranslate preserves complete native field representations for adapters.

## Qualification

Thirty-one focused JUnit cases passed on the installed Windows x64 runtime. They cover local HTTP range/resume failures and prefix tampering, digest failures, pending publication, offline canonical adoption, immutable static age/cohort behavior, cached NGA output feeding the existing Java converter, complete paginated Overture listings, real JDBC GeoParquet checks, ZIP traversal/case/link rejection, source locks and exclusive receipts, text quoting/coordinates, GDAL null/FID/WKB round trips and normal raw-to-Natural-Earth adapter entrypoints. Reader qualification adds real shapefile indexing, complete baseline inventory and drift rejection. Dam qualification exercises installed Osmium filtering, compatible target receipts and exact area/ignored-area/waterway-role membership policy. Additional cases cover stable indexed Overture reuse, extreme age values, changed DISDI data, matched regional selection, bounded concurrent Overture synchronization and retry, and Java candidate-control receipts with canonical raw cohort conservation.

Complete DISDI qualification used the retained 3.7-MB archive, all 52 members and both pinned layers. Ordered attributes/FIDs, schema and CRS matched. Exact or canonical WKB fingerprints passed the retained policy. Set `rbt.test.gdalConfiguration` and `rbt.test.disdiArchive` to enable those installed-native qualification tests. The source acquisition tests use loopback HTTP fixtures and perform no public source downloads.

## Reader indexes and dam targets

`PrepareSourceReaders --request REQUEST.json` accepts `action` (`ocean-index`, `ice-sheet-index` or `baseline`), `context` and `output`. Index creation uses the standalone GDAL binding or an explicit `gdalConfiguration`. Optional settings are `validationMode` (`routine` or `deep`), `abtRelease` (`2.2.0`) and `requireIceSheetIndex`. Existing schema names, group IDs and path/bytes/SHA256 pins are preserved. Payload digests are inherited from bound local identities. Raw cohort paths may be outside the fresh context. Newly extracted shapefile members remain inside it. Index generation checks unchanged original member identities, reopens the index and verifies fast spatial filtering and count. Deep mode rehashes the original members. Accepted indexes and baselines support verified same-input recovery.

`PrepareDamTargets --request REQUEST.json` accepts `context`, `input`, `output`, `workDirectory` and the installed `osmium` executable. Explicit capacities are `maximumOutputBytes` (default 2 GiB), `maximumContextBytes` (default 1 GiB), `reserveBytes` (default 64 GiB) and `additionalReservedBytes`. Work and output belong inside the owned context and remain disjoint. Osmium performs tags-filter and node-reference validation. Java performs relation/way checks through the pinned SDK PBF decoder and a bounded SQLite merge. It preserves `dam-targets-v1`, filter selection, area/waterway report fields and the consumer's complete-reference requirements. Parent planet digests require the matching fully parsed physical-file receipt. Healthy native work has no total elapsed cutoff. Native failures, resource limits and cancellation retain diagnostics. Completed publication and member sidecars recover through durable receipts. Set `rbt.test.osmium` for the native-filter tests.

## Matched regional inputs

`prepare-matched --request PLAN.json` consumes the existing `bst.abt220.neutral-input-plan/v1` request, with `regions`, parent-planet/Osmium pins, complete building and land-cover source pins, output root, release and resource limits. An explicit `spatial_extension` is used when present. A standalone distribution can provide its pinned `rbt.spatial_extension` default. Region bounds and exact polygon geometry come from the caller's prepared selection. Polygon source pins and normalized inline geometry are verified before work.

The command preserves smart batch extraction, parent reference closure, per-region complete reference closure and optional graph-only `complete_ways` extraction. Building attributes and whole intersecting geometries remain intact. The shared land-cover FlatGeobuf contains each original row once for the union of requested AOIs. Temporary FlatGeobuf filenames retain the `.fgb` suffix so GDAL produces a single file. Output manifests retain `bst.abt220.matched-regional-inputs/v1`, geometry/source pins and graph source stamps. Rectangle-only manifests preserve the legacy three-field pins.

Before publishing `matched-inputs.json`, the producer writes `extract.osm.pbf.source.json` next to the selected OSM extract for regional source repair. Its schema is `bst.abt220.matched-osm-source/v1` and it binds the completed extract size and SHA-256 to the parent planet receipt and selection evidence. When the matched OSM pin includes a source stamp, the producer verifies the native output under a read guard and records it as `fileIdentity`. Recovery preserves an equivalent historical sidecar without `fileIdentity` and rejects a conflicting or linked sidecar. For public `render` requests, use the scope-specific receipt produced by `import-osm` or `extract-osm`. [Public render requests](render-workflow.md)

Native stages and JDBC outputs retain completed identity-bound checkpoints. Recovery keeps accepted data and stable matched-manifest identities. Limit-only revisions are recorded independently from source selection. `maximum_seconds` remains a planning estimate. Disk allocation/reserves and explicit failures drive cancellation. Qualification covers overlapping rectangles, an outside-AOI referenced way, whole building geometry extending beyond selection bounds, polygon filtering beyond the bounding box, graph extraction, completed-stage reuse and an empty OSM seed. Set `rbt.test.spatialExtension` alongside the existing native test properties to run these cases.

The source report and focused tests qualify these components. Full producer/controller integration, a fresh standalone distribution run and regional production qualification remain separate completion gates. Preserve the active planet attempt's frozen bindings until its authoritative closure.
