# Source data and download operations

23 October 2026: the initial Smart App Control blocks on Osmium/GDAL/pyosmium were resolved by the user's Windows setting change. Native tool loading, the complete unexcluded repository suite and all 19 Python tests now pass. [Dam-context operations](dam-context-operations.md) records the native target filter and global preparation. The user expects another 4 TB disk and 32 GB RAM later today; current inventory still shows the original C: volume and about 32 GB installed RAM. Re-inventory capacity before changing heap/storage choices. Some preparers constrain generated paths to the checkout: review those guards and manifest paths before introducing an external build volume. Leave live frozen jobs and pinned input paths unchanged until a verified stage boundary or an explicit stop.

Latest completed acquisition/preparation, 20 October 2026 at 22:34 UTC: all 535 catalog objects complete (283,839,016,801 bytes), including all 512 SHA-verified Overture building objects. Their metadata contains 2,533,842,612 source rows before eligibility/zoom expansion. The full base OSM prefilter is published at `test-data/extracts/global-base.osm.pbf`: 65,583,403,236 bytes, SHA256 `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`, completed 22:19:31 UTC. All node/member checks pass; no required or ignored area-way member is missing. The complete NGA REST recovery remains required in place of the original coverage-incomplete ZIPs. This supersedes historical download/capacity snapshots below. See [building operations](building-ownership-operations.md) for the guarded global stage.

For the newly implemented complete-tag base prefilter, disk budgets, locking/recovery and launcher commands, read the [planet input checkpoint](planet-input-and-geometry-checkpoint.md). The earlier place-only input remains independently scoped; do not use it for all-layer builds.

This guide describes the source tools that already exist and the work needed to make them production-ready. See Phase 0/1 in the [implementation plan](implementation-plan.md) for the corresponding tasks.

## Data layout and source identity

Run commands from `C:\Users\BlackMoon\Documents\GitHub\bst-rbt` or the corresponding checkout root. The scripts resolve data paths relative to their own repository location.

| Path | Content |
|---|---|
| `config/auxiliary-sources.json` | Tracked catalog: upstream RBT revision, source URLs/import definitions, Overture release and expected object sizes/ETags |
| `test-data/openstreetmap/planet-260921.osm.pbf` | Existing planet input; do not download a replacement during normal setup |
| `test-data/auxiliary/<source>/` | Raw auxiliary archives/files and per-file `.source.json` sidecars |
| `test-data/overture/2026-09-23.1/buildings/` | Pinned Overture building Parquet objects and sidecars |
| `test-data/download-logs/` | Run metadata/stdout/stderr, per-source curl errors, response/request headers, and lock |
| `test-data/source-status.json` | Last report produced by the verification script; not a continuously updated dashboard |
| `test-data/source-probe.json` | Research HEAD-probe result; diagnostic only, not download completeness evidence |
| `test-output/research/` | Ignored upstream clones and inspection evidence |

The catalog has 535 entries: 22 remote auxiliary downloads, one bundled local auxiliary archive, and 512 Overture objects. OSM-derived coastlines, oceans, and ice-sheet files are required auxiliary sources even though a separate OSM planet is already present.

The source pin is for the same RBT datasets, using the versions retrieved during this project. It does not reconstruct the exact historical inputs used for the reference tiles. Do not label these inputs as historically identical without additional evidence.

## Auxiliary inventory

Read exact URLs, import layer names, geometry options, and expected field selections from the catalog. Do not retype them into ad hoc download scripts.

| Source IDs | Count | Format and preparation | Main consumer |
|---|---|---|---|
| `disdi` | 1 | ZIP containing FileGDB; conversion/reader validation needed | US installations, associated labels |
| `dos_lsib` | 1 | GeoPackage | Administrative boundary rules/QA |
| `fieldmaps_adm0_lines`, `fieldmaps_adm0_points`, `fieldmaps_adm0_polygons` | 3 | Zipped GeoPackages | ADM0 line/label rules and area/enrichment |
| `fieldmaps_adm1_lines`, `fieldmaps_adm1_points`, `fieldmaps_adm1_polygons` | 3 | Zipped GeoPackages | ADM1 output and relevant context |
| `fieldmaps_adm2_lines`, `fieldmaps_adm2_points`, `fieldmaps_adm2_polygons` | 3 | Zipped GeoPackages | ADM2 output and relevant context |
| `ne_physical_centerlines` | 1 | Bundled zipped FlatGeobuf, copied from pinned RBT schema | Physical labels |
| `natural_earth_10m` | 1 | Zipped multi-layer GeoPackage | Small-scale geography, water, glaciers, urban areas, names/ranking, land context |
| `nga_geonames_administrative_regions`, `nga_geonames_hydrographic`, `nga_geonames_populated_places` | 3 | Zipped text; validate headers, encoding, designation/name/retirement fields | Administrative, hydrographic, and place enrichment |
| `osm_coastlines`, `osm_icesheet`, `osm_ocean`, `osm_ocean_simplified` | 4 | Zipped shapefiles; preserve companion files/CRS | Ocean/coast/ice geometry |
| `ourairports_airports`, `ourairports_runways` | 2 | CSV; related by airport identifiers | Airport/heliport/runway enrichment |
| `usgs_domestic_names` | 1 | Zipped text | Domestic geographic names |
| Overture `theme=buildings/type=building` | 512 objects | GeoParquet, release `2026-09-23.1` | Visible building polygons |

All auxiliary inputs stay in scope until rule tracing proves a source unused and the change is explicitly reviewed. Do not optimize by dropping a source family to make an incomplete profile look faster.

## Check current status

These commands exist now:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Test-AuxiliarySources.ps1
$LASTEXITCODE
```

Exit 0 means all catalog entries meet the script's completeness/size/identity checks. Exit 1 means one or more are missing, partial, downloading, queued for retry, failed, or invalid; inspect `test-data/source-status.json` for individual results. Other terminating errors should be investigated as tool failures.

To rehash completed files:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Test-AuxiliarySources.ps1 -VerifyHashes
$LASTEXITCODE
```

Rehashing the complete Overture dataset reads about 277 GB. Schedule the full check deliberately; normal status checks are cheaper. The hash option verifies completed files even if other entries remain incomplete, but the overall exit stays nonzero until all are complete.

To inspect a background run:

```powershell
$rbtRun = Get-Content test-data/download-logs/current-run.json -Raw | ConvertFrom-Json
Get-Process -Id $rbtRun.pid -ErrorAction SilentlyContinue
Get-Content -LiteralPath $rbtRun.log -Tail 30
Get-Content -LiteralPath $rbtRun.errors -Tail 20
```

PID existence is only a hint; stale PID reuse is possible. Check log progress, the downloader's lock/process identity, and sidecars. A header probe is not evidence that a download finished. Status files are snapshots and may be stale after interruption.

## Start or resume downloads

Do not start a second downloader against the same data tree while one holds the lock.

```powershell
# Background process, with stdout/stderr paths and PID recorded in current-run.json.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-AuxiliaryDownloads.ps1 -Concurrency 4

# Foreground alternative; use this instead of the background command, not alongside it.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Get-AuxiliarySources.ps1 -Concurrency 4
```

The background process uses a hidden window and file logs. It is not a Windows service, scheduled task, or automatic reboot recovery mechanism. After reboot/interruption, verify process/lock state and resume explicitly.

Narrow retries are available when no other downloader is active:

```powershell
# All non-Overture auxiliary entries, including the bundled local entry.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Get-AuxiliarySources.ps1 -AuxiliaryOnly

# Exact source ID, or a wildcard pattern such as 'fieldmaps_*'.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Get-AuxiliarySources.ps1 -Only 'nga_geonames_populated_places'
```

Current behavior:

- A completed file with a matching recorded URL and byte count is skipped. Normal skip logic does not rehash it; use the verification hash option when required.
- A download first writes `.part`; it becomes the final file only after current checks pass, then receives a completion sidecar.
- Overture uses its catalog ETag as an `If-Match` condition; interrupted objects can resume against that identity.
- Other interrupted downloads use a prior response ETag with `If-Range` when available. Without a suitable identity they restart fully.
- A server that rejects resume with curl exit 33 causes a full retry to be queued. That retry currently goes to the back of the queue, so some auxiliary retries can wait behind Overture. Review this scheduling in P0-02 if auxiliary-first readiness is needed.
- Curl retries selected transient failures. Permanent failures are recorded; there is no unlimited automatic recovery. A completed process with failures requires diagnosis and a targeted rerun.

The active background process was launched before the latest script edits that write explicit `downloading`/`queued_retry` sidecars. Its loaded behavior can differ from the current file in those status updates. Do not restart large transfers merely to refresh status wording; verify logs and final files. Restarted processes load the current scripts.

## Stop and recovery limitations

An explicit, reliable stop command is still a Phase 0 task. The foreground script contains cleanup in `finally`, but abrupt termination of a background PowerShell process can leave curl children running. Do not use a blanket command that kills every curl or PowerShell process on the machine.

For an interrupted or apparently stuck run:

1. Identify the intended run through `current-run.json`, process command line/start time, logs, and its child processes. Do not act on a PID alone.
2. Use the graceful stop mechanism once P0-02 implements and tests it. Until then, have the task owner explicitly manage only the identified process tree and confirm no child still writes a partial file.
3. Check that no process holds the lock before resuming. The mere existence of `download.lock` is not evidence of an active lock; do not delete it to bypass a live owner.
4. Retain `.part` files and their response headers for guarded resume. Never rename a partial file to final or fabricate a complete sidecar.
5. Run the status check, retry the affected sources, then hash/content-validate the completed outputs.

Other Phase 0/1 hardening tasks include launcher startup/lock-race handling, SHA verification on demand for skipped files, already-complete partial/range-416 recovery, orphan process detection, resumability against changed objects, portable Git discovery, and semantically validating all formats. These are pending tests/work, not already verified guarantees.

## Failure diagnosis

| Symptom | What to inspect | Required response |
|---|---|---|
| Nonzero source-status exit | Individual `results` entries | Distinguish an expected incomplete run from invalid/failed data |
| HTTP 403/404 or TLS error | Exact catalog URL, GET response, curl error log | Record failure and confirm the current authoritative source; do not silently substitute another dataset or globally disable TLS |
| Curl exit 33 | Range response and full-retry log | Allow the guarded full retry; if terminal, rerun narrowly after checking no active writer |
| Curl exit 22/28 or interrupted transfer | HTTP/error log, partial size, source identity | Resolve cause, preserve validated resume context, retry |
| ETag mismatch for Overture | Catalog release/object identity and response | Keep the frozen release; investigate upstream replacement/availability rather than mixing releases |
| Signature/archive/size failure | `.part`, response headers, expected bytes | Keep failed status and redownload/repair source acquisition; do not mark complete |
| Hash mismatch | Saved sidecar, catalog, local file | Quarantine/investigate or reacquire; record the changed bytes, never rewrite the expected hash merely to pass |
| Open lock / another run error | Current process tree and lock ownership | Resume only after the real owner has stopped |
| Disk exhaustion | Free space, raw/prepared/temp/output growth | Pause the affected workflow through a supported stop path and provision capacity; preserve user reference files |

Initial research found a successful LSIB GET despite a 403 HEAD result, and NGA HEAD responses with zero content length. Validate actual content rather than basing completion on HEAD alone.

## Catalog regeneration and new checkouts

Do not run catalog generation as part of a normal tile build. Without `-OvertureRelease`, it resolves the latest available release and overwrites `config/auxiliary-sources.json`. The current script also recopies the bundled source from the local RBT checkout. Review its diff and do not regenerate while downloads are active.

For an intentional rebuild of the same catalog, obtain the pinned upstream checkout first and pass an explicit release:

```powershell
# These commands use the Git executable location observed on this machine.
# Run only if the destination does not already contain the research checkout.
& 'C:\Program Files\Git\cmd\git.exe' clone https://github.com/ReleasableBasemapTiles/abt.git test-output/research/abt
& 'C:\Program Files\Git\cmd\git.exe' -C test-output/research/abt checkout 7117cab284c90e975eacc3908c583587b3024748

powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/New-SourceCatalog.ps1 -OvertureRelease 2026-09-23.1
```

The pinned public Overture release can eventually expire upstream; the listing is not an archival retention guarantee. Preserve downloaded files and their manifests in the project's chosen durable storage. If the release is no longer available, record the problem and decide on an explicit new input baseline rather than editing one object's release path.

To inspect/rebuild Planetiler at the research revision on a new checkout, obtain it separately and initialize its pinned submodules before trying the upstream root reactor:

```powershell
& 'C:\Program Files\Git\cmd\git.exe' clone https://github.com/onthegomap/planetiler.git test-output/research/planetiler
& 'C:\Program Files\Git\cmd\git.exe' -C test-output/research/planetiler checkout d88cf89f88b7feed75f2e5c9c87d6e7793c4e614
& 'C:\Program Files\Git\cmd\git.exe' -C test-output/research/planetiler submodule update --init --recursive
```

Clone/checkouts require network access; they are not substitutes for a documented dependency pin/build artifact. Follow P0/P3 to define the supported toolchain and reproducible dependency resolution. These setup examples do not install Java or create this project's profile.

## Storage planning

Observed sizes at the initial handover:

| Item | Size |
|---|---|
| Existing OSM planet | 94.98 GB |
| Reference RBT | 169.31 GB |
| Existing terrain | 111.11 GB |
| Pinned Overture raw objects | 276.86 GB total, largely still pending |
| C: total capacity | Approximately 1.023 TB |
| Free C: space at the coordinate checkpoint | Approximately 395 GB, with Overture downloads still outstanding |

These use decimal units. Source ZIP extraction, prepared indexes, node maps, intermediate/sorted features, candidate output, and rendering artifacts need additional space. The general Planetiler disk guidance for OSM basemaps is not a measured estimate for this richer RBT profile. RBT-specific Overture and geometry processing may change the total substantially.

Before a planet run, measure regional intermediate growth, account for phase overlap, and choose a volume with adequate headroom. Completing downloads does not mean the same C: volume can hold planet generation. Keep source cleanup explicit and reversible where possible; never delete the supplied reference or terrain to meet an estimate.

## Prepared-source and build manifests

Phase 1 should produce prepared-source records with raw input hash, logical source/layer, tool version, conversion command, CRS/axis-order convention, row count, selected columns/types, bounds, output hash, and completion status. Only finalized prepared outputs may be consumed by builds.

Each build freezes those records plus OSM identity, the catalog checksum, the RBT rules revision, profile/core/dependency versions, source order, configuration, processing bounds, temp/output paths, and contour exclusion. A missing input is an explicit failure for a complete build; an intentionally partial development run must say which families/layers are disabled.


## NGA coverage recovery and source acceptance

The 20 October feature-class ZIPs passed structural checks but omit large parts of the advertised worldwide data. Preserve them as evidence. `audit-nga-coverage.py` reports the geographic failure. Use the same publisher's complete REST records, acquired through the separate [recovery catalog](../config/nga-rest-sources.json), rather than accepting these ZIPs as complete inputs.

```powershell
# Start once; the wrapper refuses to duplicate its recorded running process.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-NgaSources.ps1
# A foreground regional recovery uses separate locks/directories.
python scripts/get-nga-rest.py --region stockholm --families hydrographic populated_places
python scripts/prepare-hydrographic.py --region stockholm
# Run after global administrative recovery has a completed records.source.json.
python scripts/prepare-admin.py
# Repeat for rotterdam, tokyo and washington, using matching bounds/building inputs.
```

The background process and logs are recorded in `test-data/download-logs/nga-rest-run.json`. Fixed object-ID snapshots, raw compressed JSON pages, page hashes, source TSVs and final manifests are under `test-data/auxiliary/nga-rest/`. Rerunning the same family/scope resumes valid pages. A membership/count change rejects completion and requires investigation; do not silently refresh the snapshot. Do not run a second writer for a locked family/scope. Washington's regional NGA files contain their schema and zero records, which is correct for NGA's domestic-US exclusion.

The Java regional runner freezes its selected NGA places path/manifest before reading. It prefers the completed regional subset; its one-million-row in-memory budget fails explicitly. A disk-backed index is now available for complete global matching, as described below. Dam dependencies retain a separate five-million-record regional budget. These controls are guardrails, not proof that global processing is ready.

`Initialize-Geo.ps1` also installs the SHA256-pinned GeographicLib wheel in [geo-python-requirements.txt](../config/geo-python-requirements.txt). Administrative preparation writes six global GeoParquet files, a source/outputs manifest and a measured LSIB supplement audit. The audit's numerical equivalence to PostGIS remains an acceptance task. Hydrographic preparation keeps the original SQL SELECT and its unresolved equal-priority coordinate ties.

Full global NGA acquisition, original-catalog completion, accepted source coverage, and measured output/temp capacity are all separate gates. The historical free-space figure above is not current capacity. Check live free bytes and account for remaining raw downloads before a planet run.

## Completed global NGA names and disk index

All three global NGA recovery families are now complete: 625,018 administrative, 2,584,820 hydrographic and 8,043,966 populated-place rows. Original incomplete ZIPs remain preserved. Global hydrographic preparation produced 1,747,934 label points; regional hydrographic adapters remain the default for regional comparisons.

After a successful build, prepare or verify the global populated-place index:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Prepare-PlaceIndex.ps1
```

The wrapper uses a frozen profile jar and a 2 GB Java heap limit. Preparation streams the TSV, uses a 64 MiB SQLite page cache and disk-backed sorting, commits bounded batches, builds a covering name/coordinate index, checks input hashes before and after, checks row counts and publishes only the complete result. Repeating the command verifies/reuses the same source/index; incompatible existing output is preserved and rejected. A `.lock` file prevents concurrent publication. Investigate a stale lock's PID before removing that exact file; failed unpublished staging files remain evidence. The current global result is `test-data/prepared/indexes/nga-places-global.sqlite`, 1,090,523,136 bytes; its sidecar records input and output SHA256.

To exercise the global index against a regional OSM build, add all three arguments to `Run-Rbt.ps1` so source provenance and index agree:

```powershell
--nga-places-path=test-data/auxiliary/nga-rest/global/populated_places/records.tsv
--nga-places-manifest=test-data/auxiliary/nga-rest/global/populated_places/records.source.json
--nga-places-index=test-data/prepared/indexes/nga-places-global.sqlite
```

Each worker has a read-only connection with a 4 MiB page cache. Matching preserves Java Locale.ROOT name folding, live-variant filtering, preferred conventional/native selection, the exact 0.5 degree circle, aliases, source ordinal ties, nullable display values and string identifiers. Preferred rows intentionally retain the upstream second query's retirement semantics. Three offline Java fixtures compare memory/disk results, concurrency, the covering query plan, source/version mismatch, empty inputs and incomplete preparation. Readers close at generation completion. Startup verifies the index's full file hash and source sidecar; source snapshot drift safeguards elsewhere remain separate work.

## Stop and resume catalog downloads

`Stop-AuxiliaryDownloads.ps1` verifies the recorded manager's command and process creation time, stops its scheduler, then verifies and stops only its curl children writing `.part` files inside the data directory. It preserves completed files, partial bytes and ETag/request headers, then checks the exclusive download lock is released. Do not stop only the scheduler and leave orphan curl writers running.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Stop-AuxiliaryDownloads.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-AuxiliaryDownloads.ps1 -Concurrency 16
```

An offline Windows HTTP fixture verifies the second-manager lock, actual worker cancellation, retained partial bytes, ETag-constrained HTTP Range resume, final payload/hash completion and removal of the partial name. Run `python -m unittest discover -s test/tooling -p test_auxiliary_downloads.py`. The real catalog manager was restarted from four to eight, then sixteen workers on 20 October after this fixture passed; run metadata contains its current PID/log paths. Download completion remains a separate check. The publisher's October listing exposed only Overture releases `2026-09-23.0` and `2026-09-23.1`; it cannot reconstruct the earlier-than-7-September building snapshot from that listing.

`scripts/Measure-Rbt.ps1 -RunId UNIQUE_ID` accepts the same profile arguments as the runner and supplies its own fresh temporary directory. It retains logs, sampled memory/CPU/run-directory sizes and measurement limitations under `test-output/performance/UNIQUE_ID/`. Samples are every two seconds; working sets can include shared/mapped pages, disk figures exclude inputs/prepared indexes/output and are apparent file bytes. This establishes development measurements only, without an isolated RBT baseline or planet capacity guarantee.

## Prepared global place/island input and low-zoom preview

The original planet's SHA256 is `bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed`. The native preparation writes a size/mtime-scoped hash sidecar; use the Python command's rehash option to force a new full read. All original source bytes remain unchanged.

After `Build.ps1` succeeds, run `Start-GlobalPlaces.ps1`. Follow the log/error files in `test-data/download-logs/global-places-run.json` until preparation reports complete. The script is asynchronous; a PID alone does not mean completion. It uses generated Java-mapping-derived tag filters and native Osmium, requiring approximately four full planet reads to recover references. The completed `test-data/extracts/global-places.osm.pbf` is 705,194,083 bytes, SHA256 `8707e06a5238fa72358bb623f8987a76a52e4d51707f6f5eb02ed4fe1f7064e8`, with 71,033,209 nodes, 1,117,156 ways and 62,826 relations. Node and required area-member references are complete. Source records, staged native logs, locks and publication checkpoints stay beside the prepared work.

This file contains places/islands and their referenced objects, not the entire OSM layer contract. Its manifest allows complete place labels and nine auxiliary-only families through z3. The runner checks scope and full file SHA before using it; never bypass that guard to build roads or claim a complete planet. `Build-GlobalPreview.ps1 -RunId UNIQUE_ID` selects the ten required low-zoom layer families, the global hydrographic adapter and NGA place index, runs generation with a default 4 GB heap, scans every tile, then publishes `test-output/global-preview-current.json` only on success. A failed candidate remains evidence and cannot become the current validated preview.

At the latest 19:00 UTC checkpoint, 345/535 catalog files were complete (187,633,606,894 bytes); the current manager was configured for sixteen transfers. C: had roughly 327 GB free. This is a dated snapshot: rerun `Test-AuxiliarySources.ps1` and check volume capacity before sizing a larger run. Pending downloads and source/prepared/output/sort/node-map headroom must all fit. The full high-zoom planet and global Overture preparation remain unimplemented/unverified.

The later 19:31 UTC snapshot is 379/535 complete, 205,404,038,320 bytes, with roughly 304 GB free. The latest global preview is `global-preview-reviewed-rings.mbtiles`. Its ordinary geometry scan passes, but its manifest also records one reviewed partial source relation. Read `partialSourceGeometryAudit` alongside `processingFailures` and `diagnosedSourceGeometryFailures`. Unreviewed partials produce status `rejected-partial-source-review` and exit 1; do not serve such an archive as a validated candidate. A review entry permits the actual upstream partial geometry for an exact input SHA/object/message and remains a development limitation, not parity acceptance. Object-specific evidence is in the [source difference register](source-difference-register.md).
