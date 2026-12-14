# Reuse and share downloaded sources

You can build from accepted local data when an upstream source is unavailable. Reuse an existing bound context in place, or share the raw payloads and their provenance and regenerate the recipient's build manifests. A full regional or planet recipe needs all sources selected by that recipe. Smaller builds need the inputs for their selected layers. [Build with your own sources](build-with-your-own-sources.md)

For acquisition without HTTP, set `"offline": true`, `"allowDownloads": false`, and `"maximumDownloadBytes": 0` in each acquisition request. Verify the source selection and receipt before preparing layers. Match the intended OSM date and extract, Overture release and products, NGA configuration and coverage, and static catalog IDs. An offline run uses the retained editions. [Java acquisition policy](java-source-acquisition.md)

## What to keep

| Input | Data and evidence to retain |
| --- | --- |
| OpenStreetMap | The original or selected `.osm.pbf`, provider, snapshot date, footprint, and any upstream checksum, parse or extraction receipts. For a regional build keep the exact selection polygon and its receipt if used. If the recipe makes matched extracts or dam targets from a parent PBF, include the required parent and its receipts. |
| Overture Maps | The frozen v2 discovery directory containing `plan.json`, `catalog.json`, the listing XML proofs named by the plan, and `discovery.json` and `release.json` when present. Keep the original base catalog bytes for rechecking the same discovery. Retain every shard selected by the plan at its `files[].relativePath` under the Overture store, with the original adjacent `<shard>.source.json`. Check the plan for `buildings/building` and `base/land_cover` as required. |
| NGA GeoNames | The exact `nga-rest-sources.json` and each required completed REST family and scope. Preserve `records.tsv`, `records.source.json`, `snapshot.json`, `service-metadata.json`, and every `pages/*.json.gz` and matching `*.json.gz.source.json`. Families are `administrative_regions`, `hydrographic`, and `populated_places`. Record the original `requestBounds`, including any halo. |
| Static auxiliary sources | The exact auxiliary catalog and each selected accepted payload plus adjacent `<file>.source.json`. Map each selected input to its catalog `entries[].path`, including its `auxiliary/` prefix. Keep the vendored `ne_physical_centerlines` archive at its catalog `localSource` path under a local source root or use the matching vendor resources initialized by the JAR. |
| Prepared inputs | For reuse in place keep payloads, complete prepared receipts, and every dependency they pin. Examples include reader indexes, selected vector GeoPackages, administration and hydrographic GeoParquet, the NGA places index, matched regional inputs, ABT land-cover/built-up/Natural Earth bathymetry, and dam targets and context. Across machines prefer the raw inputs and regeneration instructions below. |
| Optional GEBCO | To reproduce preparation keep the exact GEBCO grid archive, source documentation and terms, and the bound Natural Earth and detailed OSM ocean masks. To reuse an already qualified derivative, keep its approved selector or explicit manifest/qualification pair, all nine tier GeoPackages, the documentation and terms PDFs, and all evidence referenced by the qualification. The artifact and encoder identity must match the qualification. [GEBCO workflow](gebco-bathymetry.md) |

For an all-layer render, use the recipe's exact static IDs, including seven FieldMaps entries. Other entries such as `osm_coastlines` and `osm_ocean_simplified` can be retained when a separate recipe uses them. The October 2026 NGA feature-class and Sweden ZIPs had incomplete coverage. Use the completed REST snapshots for the NGA families, even though legacy ZIP entries appear in the static catalog. [All-layer static IDs](prepare-full-render.md#2-acquire-static-inputs-and-build-the-base-adapters) · [Auxiliary catalog](../config/auxiliary-sources.json) · [NGA REST catalog](../config/nga-rest-sources.json)

## Prepare a source package

Use a fresh, owned destination outside the active source trees and outside Git. Build the inventory from the selected catalog entries, Overture plan, and accepted NGA snapshots. A layout for a full raw handoff is shown below. The package layout and inventory are transfer conventions. The JAR commands still take explicit paths.

```text
rbt-sources/
  README.md                         # Editions, scope, provenance, producer version
  inventory.tsv                     # Relative path, bytes, SHA-256
  credits/                          # Source credits and accompanying terms/notices
  catalogs/
    auxiliary-base.json             # Original Overture discovery base catalog
    auxiliary-static.json           # Catalog selected for static inputs
    nga-rest-sources.json
    overture/                       # Frozen discovery, including XML proofs
  raw/
    osm/                            # PBF, checksum, extraction/selection evidence
    static/auxiliary/<id>/          # Catalog payload and its .source.json
    local/static_data/              # Vendored archive, if needed separately
    overture/<release>/products/    # Exact plan-relative shard paths and receipts
    nga/<scope>/<family>/           # Accepted snapshot and all page evidence
    gebco/                          # Optional raw grid and accompanying documents
  optional/gebco-qualified/         # Optional qualified artifact and evidence
  provenance/                       # Historical receipts, recipes and build pins
```

1. List the exact members first. For static data acquired into a `versions/` directory, use the completed cohort's `files[]` entries to find the accepted payloads. Stage each selected payload and its original adjacent receipt at `raw/static/<catalog entry.path>`. The original URLs, checksums and immutable receipt contents are part of the provenance. Keep any historical Overture sync receipt or prepared manifests in `provenance/` for reference.
2. Before copying, total the logical bytes and check free space plus a reserve on the destination. Budget for an extra full copy if an archive and its unpacked contents will coexist. Copy only stable files after their writers are finished. Check the physical absolute source and destination against their intended roots and each existing path component for symlinks, junctions or other reparse points. Use ordinary file copies into the package. Exclude native runtimes, caches such as `*.identity.json`, locks, pending publications, partial transfers, SDK temporary stores, DuckDB spill, and database journals. An accepted database package needs its completed, checkpointed database.
3. Use UTF-8 `inventory.tsv` with a header `path<TAB>bytes<TAB>sha256` and one row per package file other than the inventory itself. Use forward-slash relative paths with no dot components, case collisions, control characters, or duplicate entries. Check the source size and SHA-256 against its retained pin where available. Hash the copied bytes independently and require equal sizes and hashes before adding a row. Record the OSM snapshot and bounds, Overture release/products, NGA scopes and bounds, static IDs, and JAR version or source revision in the package README. Send the inventory hash over the trusted transfer channel so the recipient can authenticate the file list against that expected digest.
4. Transfer the staged directory or archive its verified contents as regular files. Before unpacking an archive, reject absolute paths, traversal, case collisions, links, special files, and entries outside the agreed layout. Extract to a new owned directory. Before running the JAR, verify the inventory digest, exact file set, byte lengths and SHA-256 values against the received files. A matching inventory confirms the transferred bytes. Continue with the source-specific checks below to bind those bytes to a build.

The following single-file examples assume the two absolute paths and all their ancestors have passed the checks above, the destination parent already exists, and the source is stable with no concurrent writers. Repeat for the explicit member list or use equivalent copy-and-verify tooling.

**Windows PowerShell**

```powershell
$ErrorActionPreference = 'Stop'
$src = 'D:\rbt\existing\osm\sweden.osm.pbf'
$dst = 'E:\rbt-sources\raw\osm\sweden.osm.pbf'
$relative = 'raw/osm/sweden.osm.pbf'
$before = Get-Item -LiteralPath $src -ErrorAction Stop
[System.IO.File]::Copy($src, $dst, $false)
$bytes = (Get-Item -LiteralPath $dst -ErrorAction Stop).Length
$hash = (Get-FileHash -LiteralPath $dst -Algorithm SHA256 -ErrorAction Stop).Hash.ToLowerInvariant()
if ($bytes -ne $before.Length -or $hash -ne (Get-FileHash -LiteralPath $src -Algorithm SHA256 -ErrorAction Stop).Hash) {
    throw "File verification failed for $relative"
}
"$relative`t$bytes`t$hash"
```

**Linux or macOS shell**

```sh
src='/data/rbt/existing/osm/sweden.osm.pbf'
dst='/transfer/rbt-sources/raw/osm/sweden.osm.pbf'
relative='raw/osm/sweden.osm.pbf'
if command -v sha256sum >/dev/null 2>&1; then
    hash_file() { sha256sum < "$1"; }
else
    hash_file() { shasum -a 256 < "$1"; }
fi
expected=$(hash_file "$src") || exit 1
(set -C; cat "$src" > "$dst") || exit 1
actual=$(hash_file "$dst") || exit 1
src_bytes=$(wc -c < "$src") || exit 1
dst_bytes=$(wc -c < "$dst") || exit 1
test "${expected%% *}" = "${actual%% *}" && test "$src_bytes" -eq "$dst_bytes" || exit 1
printf '%s\t%d\t%s\n' "$relative" "$((dst_bytes))" "${actual%% *}"
```

For an existing versioned resource root with a compatible `resources.json`, the repository's [offline resource exporter](../scripts/export-offline-resources-v1.py) can plan a role-filtered copy with `--plan --data-root <root> --roles <role-list>` and copy it with `--data-root <root> --roles <role-list> --output <fresh-directory>`. It hashes the selected files and publishes independent bytes. Its recognized roles and inventory depend on that resource root. Check the export against the source list above. The standalone JAR has no general package exporter, importer, or receipt rebase command.

## Bind local data to a build

Use Java 25 and keep the distribution's `lib/`, `resources/`, and `native/` directories and `distribution.json` alongside the JAR. Transfer and check the raw source package and inventory on Windows, Linux or macOS. Run the producer with the Windows x64 distribution or the Linux x64 package for its qualified workflows. The examples below use absolute Windows paths and a fresh context. [Windows runtime](java-standalone-runtime.md) · [Linux runtime](linux-wsl-smoke-test.md)

```powershell
$jar = 'D:/rbt/standalone/planetiler-rbt.jar'
$pack = 'D:/rbt-sources'
$run = 'D:/rbt/run'
$ctx = "$run/context"
java -jar $jar init --directory "$ctx"
```

For a package with qualified native GIS and geometry support, run
`java -jar $jar doctor --working-directory="$ctx"` after setting up its native runtime.

These commands use `$run` for newly written requests and receipts. Use new paths when changing the source selection. A local store may need write access to create locks and fresh identity caches. Keep it separate from an immutable backup.

### OpenStreetMap

Rebind a transferred `import-osm` or `extract-osm` receipt with the trusted receipt SHA-256 and the recipient's PBF path. The JAR checks the copied payload and publishes a local receipt that retains the sender's verification results. Pass the new receipt as `osmReceipt` in a `render` request, or use `--osm-path="$pack/raw/osm/sweden.osm.pbf"` with `--osm-receipt` in `build`. Set bounds within the extract's coverage. A matched-input recipe uses explicit parent PBF and Osmium bindings. Regenerate its matched extracts or dam targets under the recipient's paths if the recipe requires them. [Rebinding an OSM receipt](osm-inputs.md#rebind-a-transferred-receipt) · [Matched inputs and dam targets](java-source-acquisition.md#matched-regional-inputs)

### Static auxiliary data

In the existing context, keep a completed `static-sources.json` where its frozen absolute paths still resolve. For a different context, use an offline acquisition request with a fresh `cohort` and the original accepted catalog. The example uses a subset of IDs. Add all needed IDs explicitly to avoid selecting the catalog's legacy NGA ZIPs. Save it as `$run/static-offline.json`.

```json
{
  "catalog": "D:/rbt-sources/catalogs/auxiliary-static.json",
  "existingRoot": "D:/rbt-sources/raw/static",
  "localSourceRoot": "D:/rbt/run/context/vendor/rbt-schema",
  "store": "D:/rbt/stores/static",
  "cohort": "D:/rbt/run/static-cohort",
  "only": ["natural_earth_10m", "ne_physical_centerlines", "ne_bathymetry"],
  "offline": true,
  "allowDownloads": false,
  "maximumDownloadBytes": 0
}
```

```powershell
java -jar $jar acquire static --working-directory="$ctx" --request "$run/static-offline.json" --result "$run/static-result.json"
```

`existingRoot` supplies the catalog-relative payloads and matching completed receipts. It can be read-only. The adopter checks the receipt URL, length and digest, then hard-links the payload into the versioned store when supported. Across filesystems or when linking is unavailable, it copies and verifies the bytes before accepting the new version. The destination needs room for the full copy plus `reserveBytes`. Verified local reuse uses zero network transfer bytes. For a catalog that specifies `localSource`, such as the Natural Earth centerlines, set `localSourceRoot` to the initialized vendor directory as above or to `$pack/raw/local` if it contains that catalog-relative file. Use the new `static-cohort/static-sources.json` with `prepare-sources`, the same catalog, and the local GDAL configuration. Then run the adapters needed by the selected layers. [Static and adapter request examples](build-with-your-own-sources.md#acquire-and-prepare-static-inputs)

### Overture Maps

Reuse already bound building and land-cover manifests in the original context while their source files and store identities remain valid. For a moved package, keep the v2 discovery files together and run offline sync with the received store. Sync uses plan-relative shard paths and validates the unchanged plan, catalog and listing proofs. It checks the completed shard receipts with local content verification, verifies GeoParquet schema and writes a new sync receipt bound to this store. Direct sync uses an already discovered plan, so it can proceed without a fresh release or metadata check.

Save as `$run/overture-offline.json`.

```json
{
  "operation": "sync",
  "plan": "D:/rbt-sources/catalogs/overture/plan.json",
  "store": "D:/rbt-sources/raw/overture",
  "receipt": "D:/rbt/run/overture-sync.json",
  "offline": true,
  "allowDownloads": false,
  "maximumDownloadBytes": 0
}
```

```powershell
java -jar $jar acquire overture --working-directory="$ctx" --request "$run/overture-offline.json" --result "$run/overture-result.json"
```

Check that the receipt is complete and `downloadedBytes` is zero. Install the discovery's generated `catalog.json` at `$ctx/config/auxiliary-sources.json` before binding a fresh context's raw buildings. Run `prepare-building-inputs` against the recipient's store and intended processing bounds. Run `prepare-landcover` with the transferred plan, fresh sync receipt, recipient's store and matching spatial extension. Run `prepare-auxiliary` when the selected layers require that land-cover derivative. Offline sync needs the complete product plan and its listing proofs as well as the corresponding shards and receipts. [Building and land-cover preparation](build-with-your-own-sources.md#build-only-overture-buildings)

### NGA GeoNames REST snapshots

**Same machine.** If you have the durable Java NGA store, pass its original `store`, exact configuration file, family, scope and `requestBounds` to `acquire nga` with offline policy and a fresh `output`. The JAR hard-links verified members when possible and uses space-checked copies across filesystems. Leave room for the snapshot files plus `reserveBytes` on the output filesystem. The new `records.source.json` binds the TSV in the output directory so preparation and rendering can use it after the store goes offline. Keep `acquisition-cohort.json` beside it to preserve the original snapshot identity and any outage provenance. Completed cohorts from earlier versions can still point at the original store. Keep that store available for such a cohort or acquire a fresh output.

**Moved global snapshot.** Run `prepare-nga` for each global family to assemble from the frozen pages. It checks the original receipt, config and service metadata, exact fixed ID membership, page receipts and reconstructed TSV bytes. It writes a new local `records.source.json` with the recipient's TSV path, plus `result.json`. Keep the original receipt with the raw snapshot. Save this hydrographic example as `$run/nga-hydrographic.json` and set `maximum_output_bytes` to fit the accepted TSV and available space.

```json
{
  "schema": "bst.nga-fresh-snapshot/v1",
  "source_directory": "D:/rbt-sources/raw/nga/global/hydrographic",
  "configuration": "D:/rbt-sources/catalogs/nga-rest-sources.json",
  "output": "D:/rbt/run/context/test-data/auxiliary/nga-rest/global/hydrographic",
  "maximum_output_bytes": 10737418240
}
```

```powershell
java -jar $jar prepare-nga --working-directory="$ctx" --request "$run/nga-hydrographic.json"
```

The output directory must be absent and disjoint from the raw snapshot directory. The input directory needs write access for the acquisition lock. The expected result is `fresh-offline-nga-assembly-verified` with `download_bytes: 0`. Use the same layout for `global/administrative_regions` and `global/populated_places`. [NGA preparation contract](java-source-preparation.md)

**Moved regional snapshot.** The `prepare-nga` converter requires a global unbounded snapshot. To bind a complete regional snapshot, first verify all transferred files, including its original complete receipt, metadata hashes, scope and NGA acquisition envelope. Seed a fresh recipient-owned `$ctx/test-data/auxiliary/nga-rest/<scope>/<family>` with the original `records.tsv`, `service-metadata.json`, `snapshot.json`, pages and page receipts. Keep the original `records.source.json` in the raw package and omit it from the seeded directory.

Run `acquire nga` with the seeded directory as `output` and omit `store`. The following example takes the scope and bounds from the original hydrographic receipt. Replace `stockholm` with the covered scope.

```powershell
$original = Get-Content -LiteralPath "$pack/raw/nga/stockholm/hydrographic/records.source.json" -Raw | ConvertFrom-Json
@{
    configuration = "$pack/catalogs/nga-rest-sources.json"
    family = 'hydrographic'
    scope = $original.scope
    requestBounds = $original.requestBounds
    output = "$ctx/test-data/auxiliary/nga-rest/$($original.scope)/hydrographic"
    offline = $true
    allowDownloads = $false
    maximumDownloadBytes = 0
} | ConvertTo-Json | Set-Content -LiteralPath "$run/nga-regional.json" -Encoding utf8
java -jar $jar acquire nga --working-directory="$ctx" --request "$run/nga-regional.json" --result "$run/nga-regional-result.json"
```

In this mode the command assembles from the local pages, checks exact page membership and requires the new TSV bytes to match the staged TSV before publishing the local receipt. Check the new receipt's digest, length, row count and snapshot digest against the original. Missing pages or differing bytes block this route.

After binding the NGA records, use `prepare-admin` for global administrative names and boundaries, `prepare-hydrographic` for global labels or with `--region <scope>` for a regional snapshot, and `prepare-places <records.source.json> <output.sqlite>` for the populated places index. Give `prepare-places` an output under the context's `test-data/prepared` to keep it separate from build scratch. For layer flags and the other adapter dependencies, see the [source preparation guide](java-source-preparation.md) and [input table](developer-build-and-qualification.md#required-inputs).

### Prepared manifests and qualified GEBCO

Builds in an existing context can read its finalized prepared data directly. An ordinary copy changes file identities and commonly changes absolute paths in raw cohorts, prepared auxiliary and vector receipts, Overture sync and building manifests, reader baselines, SQLite indexes, matched regional manifests and persisted run plans. Retain those JSON files as provenance and rerun their producing commands against the recipient's verified inputs. Avoid bulk search-and-replace of pinned paths. For a full recipe, regenerate and validate its plan after all source bindings exist. [Complete recipe prerequisites](build-with-your-own-sources.md#complete-regional-or-planet-build) · [Java source preparation commands](java-source-acquisition.md)

A qualified GEBCO derivative has a portable relative layout. Preserve the paths under its selector directory, including the manifest's sibling tier files and source PDFs and all paths relative to the qualification file. In a separate data directory pass the received approved selector as `--gebco-selector=<absolute path>`. With explicit qualified files, pass both `--gebco-manifest` and `--gebco-qualification`. The build verifies preserved hashes and compatibility with the executing encoder. A preparation candidate is available for evaluation once transferred. Ordinary builds require the qualified artifact to select GEBCO. [GEBCO qualification and selection](gebco-bathymetry.md#integer-coverage-certificate-and-current-qualification)

## Verification

The Windows x64 standalone rebuilt recipient receipts from two small synthetic NGA snapshots, one global and one regional. Both retained the original TSV byte length, digest, row count and snapshot digest. The PowerShell and Bourne shell copy examples produced matching inventory rows and refused an existing destination. The fixtures exercise offline reuse. Live NGA availability and coverage depend on the upstream service and the retained snapshot.

## Source terms and attribution

Include the repository's source credits and the applicable upstream terms, attribution, edition and provenance for each transferred dataset. Check the terms for the actual release and product before distributing raw datasets or publishing derived tiles. The source credits identify OpenStreetMap and FieldMaps under ODbL 1.0, Natural Earth and OurAirports as public domain, and ESA WorldCover via Overture land cover under CC BY 4.0. Use the Overture release and product attribution and the terms named by the GEBCO source documents when those inputs are included. Keep publisher provenance for NGA, USGS, LSIB and DISDI with their accepted source receipts. [Source credits](../config/source-credits.json) · [Map data notices](../NOTICE.md#map-data)
