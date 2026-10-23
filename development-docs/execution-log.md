# Implementation execution log

23 October later: [independent-family operations](independent-family-operations.md) records complete planet cemetery output (925,317 tiles / 7,625,086 tile-features, zero errors/failures), global name-rank/containment context, corrected mixed SQL subtype-case semantics and full-width SQLite IDs. All 417 Stockholm tiles match the complete-parent control. New guarded source/build runners keep complete source context, freeze code/receipts, enforce concurrent-job budgets, kill only newly owned children, validate the whole output and publish hashed family receipts. Current checks: 137 Java, 24 Python and existing 17 Node pass; five wire-layer composition tests pass separately. Complete basemap assembly/reference acceptance remains open.

23 October 2026: resumed the verified building assembly after the user's overnight pause and implemented [selective dam dependency preparation](dam-context-operations.md). The managed global job keeps its original frozen artifact/pinned files. New source/index code is optional and independently frozen for controls. Stockholm: 103/103 byte-identical tiles, 240 tile-features; Tokyo: 343/343, 2,363 tile-features; four full archives pass validation with zero processing/SDK failures. Stored records fall from 156,159/341,286 to 584/7,698. Initial Windows Application Control failures were preserved; after the user changed Smart App Control, all 132 Java/17 Node/19 Python checks pass without exclusions. Native Stockholm filtering preserves every target ID, query envelope and all 103 output tile bytes, with both v3 archives passing QA. Global dam-target preparation started with explicit simultaneous-building capacity reservations. Full global context/resource/RBT acceptance remains pending.

20:49 UTC continuation: [base-input controls and optional geometry repair](planet-input-and-geometry-checkpoint.md) records the latest work after `105a74a`: 112 Java/17 Node/seven offline Python tests, complete regional source-audit scans, a smaller complete-tag Tokyo input, all-archive comparison tooling, optional canonical/GEOS experiments and exact commands. Full planet/high-zoom parity is still open.

Updated 20 October 2026. Owner for work recorded here: Codex. This log records implemented behavior and measurements; the phase gates and per-layer acceptance remain in the other documents.

## Assessment and current result

A custom Planetiler Java profile can produce the required MBTiles schema, use the original RBT auxiliary datasets, and serve tiles through the supplied TileServer GL styles. Regional output and actual native rendering work on this Windows machine. Compatibility requires translating the RBT classification/enrichment rules and replacing its cross-feature SQL operations; using an existing generic basemap profile would not reproduce this schema.

The principal encoder risk has a tested solution: a checksum-verified overlay on four pinned Planetiler classes emits extent 4096 at z0–12 and 16384 at z13. The ordinary 4096 grid collapses some small polygons that survive in the reference. The overlay adjusts geometry repair, encoding, and explicit-precision polygon coalescing. Ordinary upstream merger calls retain their original scale-zero behavior. Source files, patch generation, provenance, and precision tests are in the repository.

There is no demonstrated planet-scale speed or RAM improvement yet. Regional timings below include only the currently enabled processors. The original pipeline's dissolve, label matching, ranking, administrative policy, and generalization must be ported before comparisons support performance claims. The 32 GiB machine has finite C: storage; the full Overture input alone is 276.9 GB, so a planet build needs an explicit measured capacity gate.

## Working development commands

Run from the repository root in PowerShell. Use process-scoped execution-policy bypass where the machine blocks unsigned scripts. No global policy change is required.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Initialize-Toolchain.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Initialize-Geo.ps1
Set-ExecutionPolicy Bypass -Scope Process -Force
. ./scripts/Use-Toolchain.ps1
npm ci
node scripts/generate-contract.mjs --check
npm test
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Build.ps1
```

`config/toolchain-lock.json` pins Java 25, Maven 3.9.11, Node 22, micromamba, and the dependency-inclusive Planetiler artifact by SHA256. The explicit Windows GIS environment lock pins Python, GDAL, PROJ, osmium, pyosmium, and DuckDB. `Build.ps1` installs the verified Planetiler jar in a repository-local Maven cache and regenerates the checked core overlay. Normal builds do not need the ignored research clones. `package-lock.json` pins TileServer GL 5.6.0 and the renderer comparison dependencies.

```powershell
python scripts/prepare-sources.py --deep
python scripts/prepare-vector-adapters.py
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/New-OsmExtracts.ps1
python scripts/prepare-overture-region.py --region stockholm
python scripts/get-nga-rest.py --families administrative_regions
python scripts/get-nga-rest.py --region stockholm --families hydrographic populated_places
python scripts/prepare-hydrographic.py --region stockholm
python scripts/prepare-admin.py
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Run-Rbt.ps1 `
  --osm-path=test-data/extracts/stockholm.osm.pbf `
  --output=test-output/candidates/stockholm-all-families.mbtiles `
  '--bounds=17.4,58.9,18.9,59.8' --threads=6 --storage=mmap --nodemap-type=sortedtable
```

Use `--force` only when intentionally replacing an existing generated candidate. Use `--region=rotterdam` with its matching OSM extract, bounds, and prepared building source. Building preparation uses the pinned release's STAC object bounds and DuckDB range queries, allowing regional development while the full download continues. Frozen local objects are preferred when available. Input and temporary paths can be overridden with Planetiler arguments; the default Java heap is 8 GB, configurable using `RBT_HEAP`.

```powershell
node scripts/prepare-comparison.mjs --candidate test-output/candidates/stockholm-buildings.mbtiles
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-ComparisonServer.ps1 -Side reference -Port 8080
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-ComparisonServer.ps1 -Side candidate -Port 8081
node scripts/render-compare.mjs --case stockholm --zoom 13 --output test-output/comparisons/stockholm-buildings-z13
```

If a side is already running, stop it with `Stop-ComparisonServer.ps1 -Side candidate` before changing its candidate/configuration, then restart it. The stop helper checks the recorded process command before stopping it. Both sides use contour-free copies of the five styles and the same original fonts, sprites, and terrain. Missing `RBT-OVERLAY` is recorded explicitly. Original assets are unchanged.

## Verified milestones

| Work | Evidence and limits |
|---|---|
| All 23 non-Overture auxiliary inputs downloaded and deeply prepared | `test-data/prepared/auxiliary/status.json`; archive CRC, raw hashes, layer/field/CRS/count checks, tabular structure and coordinates; full 512-object Overture acquisition continues |
| Source rules vendored | 168 RBT files; provenance and per-file SHA256 in `vendor/rbt-schema-provenance.json`; contract generation verifies them |
| Executable 59-layer contract | `config/layer-contract.json`; all export filters plus Overture building rules; implementation status is kept separately |
| Read-only reference inspector | `scripts/inspect-mbtiles.mjs`, strict MVT decoder, TMS conversion, gzip, types and geometry; Node fixture tests |
| Native reference rendering | Five styles; reference/reference comparison has zero changed pixels at pixelmatch threshold 0.1 excluding anti-aliasing; TOPO PNG byte hashes can vary slightly |
| Regional OSM extraction | Initial smart extraction completed in 16m30s; four regions, zero missing nodes in ways; boundary relation completion defect found and corrected below |
| Regional Overture preparation | Stockholm 619,817 buildings, 77,926,628 bytes; Rotterdam 2,809,514 buildings; provenance next to each Parquet |
| Java verification | 50 tests passing at port/island milestone: classification, Imposm booleans, contract/zoom predicates, geodesic building areas, precision, actual GeoJSON and PBF-to-MBTiles integration, source-error rejection, source water clusters, cemetery containment/ranks, and precision-preserving coalescing |
| Node verification | Seven tests passing at initial harness milestone: MVT parsing/corruption, injected schema/extent/geometry errors, and output path/junction protection |

## Regional rendering iterations

Stockholm center 18.0686,59.3293, z13, 768×768, contour styling removed on both sides. Values are changed-pixel percentages, not accuracy scores. Terrain and renderer inputs are identical. Pixel budgets remain uncalibrated, and every report sets `parityAccepted=false`.

| Candidate | TOPO | DARK | LIGHT | BROWN | GRAY |
|---|---:|---:|---:|---:|---:|
| Five road/water layers | 27.112% | 16.848% | 13.781% | 18.976% | 7.959% |
| Thirteen direct/auxiliary processors | 21.029% | 10.655% | 7.623% | 9.895% | 3.060% |
| Fourteen, including Overture buildings | 19.771% | 10.522% | 7.623% | 9.895% | 3.060% |
| Thirty-eight with city/rail/land cover families | 7.285% | 6.505% | 2.673% | 2.666% | 2.674% |
| Source water unions and utility points | 6.028% | 5.323% | 2.657% | 2.649% | 2.656% |
| Forty-three with cemetery rules and coalescing | 5.258% | 4.621% | 2.536% | 2.526% | 2.562% |

Reports and reference/candidate/difference/overlay PNGs are under `test-output/comparisons/stockholm-{pilot,direct,buildings,families,water-union,enriched}-z13/`. The building candidate took about 52 seconds inside Planetiler, produced a 36 MB archive, and spent 35 seconds reading the full Natural Earth package. These numbers are development measurements, not a fair comparison with the complete RBT pipeline.

## Open defects and next work

1. **Extraction completeness corrected:** all four refreshed extracts pass node-reference checks and mapped polygon/boundary member checks. `types=multipolygon,boundary,waterway` fixes the partial reserve and completes river relation members 1463795. The checker reports unused historic/admin relations separately; Tokyo has 92 missing way references in unused historic boundary 9456066, which is not read by any polygon mapping. No mapped area has missing ways. Old extracts remain under `test-data/extracts/history/`; `Complete-OsmExtracts.ps1` finalizes validated work without rereading the planet. [Osmium strategy documentation](https://docs.osmcode.org/osmium/latest/osmium-extract.html).
2. **Diagnosed invalid source:** relation 10626307 has all members but overlapping ways 766510473 and 766510476 and no usable ring. Both Planetiler and `osmium export` fail assembly. `config/source-geometry-exceptions.json` scopes the development exception to the exact Stockholm extract SHA256, source ID/type, and geometry error. The build verifies the input hash before applying it and records the omission in its manifest. Every unexplained processing failure still rejects output. Small committed PBF fixtures reproduce the valid and invalid cases. Final compatibility acceptance remains open.
3. **Cross-feature work in progress:** source water clustering, precision-grid union, z12 capping, cemetery proper containment, and per-name ranks now work through a disk-backed SQLite/RTree store. Land-cover per-feature cascades work, but island area ranks/name exceptions/node deduplication and port multipart rank/95% containment are now implemented and tested. Forest dissolves and river relation unions are now implemented with fixtures; remaining normalization and regional seam/parity checks are open. Water connectivity uses four bytes per source record plus a bounded coordinate cache; the default 100-million-record and 2-million-vertex-per-cluster budgets fail explicitly when exceeded. Larger clusters require partitioning before a planet run.
4. **Remaining layers:** All 59 non-contour output families are enabled, with partial implementation and open parity gates. Forest dissolve and river union acceptance, remaining normalization, numerical policy QA parity, and global lookup/dependency partitioning remain outstanding. NGA populated-place and NE matching/rank rules are active, alongside the vector/building adapters; all prepared auxiliary families still need their corresponding full output logic. Every implemented row remains partial until parity is verified.
5. **Provenance and metrics:** manifests now include processing failures, diagnosed source omissions, geometry repair counters, input extract provenance, rule/toolchain hashes, auxiliary provenance references, and deferred-join diagnostics. Peak total RAM/disk measurements and full global OSM hashing remain open. Default temporary directories are unique per build; explicit temporary paths must avoid inputs/references/outputs. Use distinct explicit temp roots for concurrent jobs.
6. **Tooling:** `Test-Repository.ps1` checks JSON, PowerShell syntax, documentation links, all 59 register entries, stable task IDs, the generated contract, nine Node tests, and the Java build/tests. A pinned-checkout Windows CI workflow runs the same small suite. Remote CI execution, downloader stop/recovery tests, and fresh-checkout reproduction remain open. The pinned Planetiler nightly URL is mutable: its SHA256 check fails safely if upstream replaces the asset. Preserve the cached artifact; a durable artifact mirror or tested pinned-source build fallback is still needed before claiming long-term setup availability.

Three USGS records use valid unwrapped Aleutian longitudes below −180°. Preparation records their normalized positions without modifying the raw source. Normalize these before projection in the eventual adapter; do not silently discard them as invalid.

## Later regional measurements

The enriched Stockholm build enabled 43 processors, produced 48,197,632 bytes, took about 38 seconds end to end, and reported zero unexplained failures plus the one diagnosed source omission above. It found 45 touching-water clusters from 148 members and omitted nine properly contained cemetery parts. The selected-layer Natural Earth adapter reduced its reading stage from about 35 seconds to about two seconds without removing any table referenced by the pinned SQL.

Rotterdam's first enriched build completed in about 69 seconds, produced 106,627,072 bytes, and had zero processing failures or diagnosed source omissions. It found 5,797 water clusters involving 37,150 members; the geometry store was 69,173,248 bytes. The historical static-URL-z13 (actual style z12) visual comparison reports TOPO 6.292%, DARK 5.389%, LIGHT 2.198%, BROWN 2.225%, and GRAY 2.198% changed pixels; the sampled tile has zero schema errors. These measurements still exclude missing layer families and are not matched RBT performance benchmarks.

Tokyo's prepared Overture subset contains 9,252,070 footprints. Washington's prepared subset contains 2,803,713 footprints and reused two fully downloaded local objects; all four regional building subsets are prepared. Broader geographic regression coverage remains open. All run logs and generated artifacts remain under ignored output directories.

## Checkpoint and additional verification

Local branch `feature/planetiler-rbt` has checkpoint `eaeeaf0` (handover, portable tooling, and regional implementation). Subsequent work adds port/island joins and strengthens the source-byte check. Git attributes preserve vendored bytes exactly and keep generated text consistent across checkouts. A whitespace-only cleanup accidentally changed the upstream notice in that checkpoint; the original bytes have been restored and the checker at that checkpoint verified all 173 vendored files, including both notices/licenses. No checksum pin was weakened.

The 43-layer Stockholm candidate also rendered at static URL z9 / actual style z8 (TOPO 11.326%, LIGHT 9.136%) and static URL z17 / actual style z16 (TOPO 2.759%, LIGHT 0.937%). These are separate view scales, not directly comparable scores; the larger actual-style-z8 view includes geography outside the small processing extract, so coverage must be checked before attributing its differences to generalization. Final parity remains false in every report.

## Corrected rendering convention (report format 2)

`render-compare.mjs --zoom N` now means actual MapLibre style zoom N. For TileServer GL 5.6.0 and the 768-pixel viewport, it requests static URL zoom N+1. Reports record both values, the exact viewport bounds, candidate coverage, and the decompressed center-tile SHA256 verified against the archive that each server is supposed to serve. A stale server/configuration fails before image comparison. This behavior is tested against the pinned renderer source convention; a renderer version change requires re-verification.

At actual style z13, Stockholm's 45-processor port/island candidate reports TOPO 4.572%, DARK 3.928%, LIGHT 1.537%, BROWN 1.549%, GRAY 1.489% changed pixels. Rotterdam's 43-processor candidate reports TOPO 3.535%, DARK 3.274%, LIGHT 2.206%, BROWN 2.278%, GRAY 2.174%. Both viewports are fully covered. Reports are `stockholm-ports-islands-style-z13` and `rotterdam-enriched-style-z13`. These corrected views cover a different area from the historical table, so their values are not a direct before/after comparison with it.

Reference/reference repetition at actual style z13 again has zero changed pixels for all five styles at the configured anti-aliasing threshold. PNG byte hashes differ slightly. Nine Node tooling tests now pass. All parity gates remain open.

## Reference-era tag compatibility

Upstream history identifies an import behavior change after the supplied reference was produced. Commit `ed00204` on 28 September 2026 added `import/imposm_base.yml` so Imposm retains lifecycle-prefixed road/rail/power tags, `covered`, and a few other keys. Before that fix, unmapped/unloaded keys disappeared before hstore columns and mapping reject filters were evaluated. Reading all original PBF tags would therefore change classifications even with identical SQL.

The runner defaults to `--tag-compatibility=reference-2026-09`, matching the reference-era retention model. `--tag-compatibility=upstream` applies the pinned current base includes. Both modes use the vendored mappings, preserve geometry/relation metadata through a filtered wrapper, and record the mode in archive/build metadata. This is an explicit compatibility choice, not an unexplained source-age exemption. The 7 September reference does not identify its exact Git commit; the last repository commit before its production time is `85cf076ea68d3747ff101d3c829273c01956a94d`. History shows the base include fix was introduced later. [Pinned upstream model](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/tests/imposm_tag_filter.py).

With reference-era filtering, the sampled Stockholm z13 rail layer has exactly the same attribute-set counts as the reference: 188 features and zero attribute-set differences, including 16 unknown lifecycle subclasses. This isolates an implementation/compatibility difference from source-date changes. The corrected style-z13 report `stockholm-reference-tags-style-z13` has TOPO 4.294%, DARK 3.657%, LIGHT 1.537%, BROWN 1.549%, and GRAY 1.489% changed pixels. The viewport is fully covered and both servers' center-tile bytes match their intended archives. Java tests: 53 passing; Node tooling tests: nine passing. Complete layer/geometry parity remains open.


## Airport and runway implementation

Four aeroway processors are now active: airport polygons, airport labels, heliports, and runway lines. The pinned SQL supplies 548 exact runway-surface values plus three priority patterns, checked into a generated catalog. OurAirports source IDs remain strings, including leading zeros. The adapter rejects duplicate IDs and records orphan runway rows. Airport matching uses OSM intersections or exact ICAO/IATA/local-name matches, preserves the SQL runway-row multiplication and null fallbacks, and caps join tuples explicitly. Heliport hospital/type/name rules and strict ghost-coordinate bounds have fixture coverage. Numeric source values exported as strings use the tile string convention rather than appending `.0` to integral values.

The 49-processor Stockholm build produced **48,660,480 bytes** in about **37 seconds** inside Planetiler, with zero unexplained processing failures and the existing diagnosed invalid-source omission. Its airport lookup found ten OSM match tuples and zero orphan runway rows. Diagnostics report global input label counts before rendering clips to the processing bounds; they are not archive feature counts. There are 58 passing Java tests and nine Node tooling tests.

At actual MapLibre style z13, the fully covered Stockholm viewport reports TOPO **3.411%**, DARK **2.850%**, LIGHT **1.537%**, BROWN **1.549%**, GRAY **1.489%** changed pixels. The center tile has zero schema errors; its `Gamla Stan HLS` heliport has exactly the reference attribute set and count. Evidence: `test-output/candidates/stockholm-airports.mbtiles.build.json`, `test-output/comparisons/data/stockholm-airports-z13.json`, and `test-output/comparisons/renders/stockholm-airports-style-z13/`. Full aerodrome coverage, geographic regression, geometry parity, and all acceptance gates remain open. Fixtures without auxiliary files must select explicit supported layers; default airport labels require real OurAirports inputs.


## Dam joins and bounded dependencies

The three dam layers now follow `022_dam.sql`: exact own-surface precedence, separate point-surface buckets, summed split-road surface inference, removal of lines covered more than 60% by dam polygons, and the three label branches. Labels check raw non-dam water independently of the visible dissolved water output. Unnamed dam points still suppress polygon labels, while line labels require named point labels for suppression. Nearby polygon-label suppression uses exactly 0.0001 degrees. Dam line length is deliberately the SQL's degree length. The fixtures exercise these distinctions and the 99/101 metre geodesic audit threshold.

Road/water dependencies are spooled into SQLite, with a default five-million-record dam budget that escapes the engine's recoverable per-feature exception handler. A planet build needs neighbourhood selection/partitioning before raising it. The compact 20 metre dam corridor uses local UTM or polar LAEA with eight quadrant segments, matching the documented [PostGIS geography buffer approach](https://postgis.net/docs/ST_Buffer.html). Bbox-centre CRS selection still needs comparison against PostGIS's geocentric-box choice at zone boundaries; wide features fail explicitly. This is an open acceptance item, not a claim of exact global buffer equivalence.

Stockholm's dam build took about 40 seconds, read 156,128 dependency records, retained six dam polygons and 36 lines, suppressed three area echoes, and emitted one label. The sampled central dam has the reference hard-surface class and one feature on each side; its degree length differs by about 0.000000219. Source geometry dates differ, so classify that difference before changing the rule.

## NGA source coverage failure and recovery

Structural ZIP/CSV validation was insufficient. The three feature-class ZIPs downloaded on 20 October contain only 13,178 administrative, 172,484 hydrographic, and 255,390 populated-place records. Their country coverage is incomplete: none has Swedish records, and other regression countries are missing. The official Sweden country ZIP downloaded for investigation contains header-only data even though NGA's download-page index advertises 101,330 names. These originals remain unchanged. Earlier candidates using these files have incomplete NGA enrichment; their successful builds do not establish source acceptance.

The same publisher's [public full REST service](https://geonames.nga.mil/geon-ags/rest/services/visualizationNonScaled/GeoNamesFeatureClass/MapServer) reports 625,018 administrative, 2,584,820 hydrographic, and 8,043,966 populated-place records, including the missing Stockholm labels. `config/nga-rest-sources.json` and `get-nga-rest.py` acquire fixed object-ID snapshots in bounded parallel pages. Each page must match its exact ordered ID list, pass its hash check, and preserve count; final source counts are rechecked. Corrupt cached pages are repaired, while missing, duplicate, reordered, or truncated membership fails. Four offline Python tests cover these cases and retrying only failed pages, including valid empty US subsets. Dates are live-source values, not a transactional historical snapshot. The separate recovery catalog does not change the original 535-entry catalog or its hashes.

Global administrative recovery is complete. The global hydrographic/populated-place download continues through the hidden background process recorded in `test-data/download-logs/nga-rest-run.json`. All four regional hydrographic and populated-place recovery subsets are complete. Place subsets include a 0.6 degree halo for the SQL's 0.5 degree lookup. Washington correctly has zero NGA records because NGA defers US data to USGS. Header-only regional sources are allowed only with their required schema. The place-name in-memory lookup has an explicit one-million-row budget; a disk-backed global name index is still required. Regional selection remains stable when global downloads finish.

`audit-nga-coverage.py` writes the geographic evidence to `test-output/research/nga-coverage-audit.json`. Original auxiliary preparation remains structurally complete; geographic acceptance for these three inputs failed. Fresh work must use the recovered source manifests, never silently fall back to these incomplete ZIPs.

## Hydrographic and administrative adapters

`prepare-hydrographic.py --region REGION` executes the pinned `006_geonames_hydrographic.sql` SELECT unchanged over recovered NGA records, USGS domestic names, and both Natural Earth water tables. It retains coordinate deduplication, NT/null priority, global NE-name precedence, classes, zoom fields, and explicit source renames. Global NE names participate even for a bounded NGA subset. Three USGS longitudes outside -180..180 are normalized before projection. `--self-test` verifies source selection and names. A global adapter may only be prepared after global recovery finishes.

Equal-priority NGA ties remain an upstream ambiguity: Norrstrom and Stallkanalen share exactly 59.333333,18.066667 and both have NT=N/name_rank=1; Hammarbyleden and Nybroviken likewise share 59.333333,18.083333. The SQL DISTINCT ON preference has no final tie-break. Current DuckDB/REST order chooses the latter names while the reference chose the former. This is documented evidence, not a reason to invent a different classification or hardcode reference labels.

`prepare-admin.py` ports all six `027_admin.sql` outputs using FieldMaps, complete NGA administrative records, Natural Earth, and LSIB. Its explicit dialect adapters are SQL-function macros, PostgreSQL's nullable regex-match result, and streamed float32 EPSG:3857 country areas. The seven-row LSIB supplement whitelist, country pairs, exclusion propagation, abbreviations and name/status overrides remain the pinned policy. The fixtures cover reversed pairs, whitelist admission, excluded entities, NULLs, abbreviations and regex semantics.

Every Q2 line lacking pair attestation is measured with spherical great-circle subdivision to at most 500 metres and GeographicLib WGS84 closest-segment distances within 100 metres. The seven whitelisted supplement lines all measure **100.0%**; no whitelist orphan or drift warning occurred. Rejected alternatives mostly measure approximately 0%. The audit and its SHA are in the adapter manifest. Numerical comparison against the original PostGIS audit remains open. Upstream warnings do not change the fixed whitelist, and this adapter preserves that behavior.

The administrative output row counts are adm0_line 402, adm0_label 337, adm1_line 227, adm1_label 3,537, adm2_line 2,969, and adm2_label 46,036. Global prepared line data total about 575 MB compressed. Regional readers select the relevant rows; country polygons are streamed once for their projected areas instead of retained in memory. The additional GeographicLib 2.1 wheel is SHA256-pinned in `config/geo-python-requirements.txt` and installed by `Initialize-Geo.ps1`.

## First candidate with all layer families

`stockholm-all-families.mbtiles` enables all 59 non-contour processors, contains **49,065,984 bytes**, and took about **45 seconds** inside Planetiler. It reports zero unexplained failures plus the existing diagnosed invalid source omission. Its central z13 comparison has all 32 locally present reference layers, no missing layers and zero schema errors. This does not establish all 59 layers' global correctness.

At actual style z13, changed pixels are TOPO **3.360%**, DARK **2.785%**, LIGHT **1.545%**, BROWN **1.557%**, and GRAY **1.499%**, with full viewport coverage and served-tile byte verification. Artifacts: `test-output/candidates/stockholm-all-families.mbtiles.build.json`, `test-output/comparisons/data/stockholm-all-families-z13.json`, and `test-output/comparisons/renders/stockholm-all-families-style-z13/`. The previous `stockholm-hydrographic`/`rotterdam-hydrographic` candidates predate NGA coverage recovery and are not source-complete comparisons.

The Java suite has 69 passing tests; nine Node tests, three offline Python download-recovery tests, hydrographic SQL fixtures, administrative SQL/geodesy fixtures and repository checks pass. Source attribution and license metadata now include the full pinned RBT source-credit list, while candidate identity remains explicitly developmental. Forest dissolves, river relation unions, arbitrary label ties, broad geographic/zoom testing, geometry reconciliation, global bounded indexes, capacity measurements and release acceptance remain open. No planet speedup, low-memory global build, or final parity claim is supported yet.


## River context, forest dissolves and source defects

All four smart OSM extracts were regenerated with `types=multipolygon,boundary,waterway`. Before the change, waterway relations lacked 21, 452, 1,006 and 108 member ways in Stockholm, Rotterdam, Tokyo and Washington respectively. The new extracts have zero missing node, mapped-area and mapped-waterway references. Unused historic boundaries remain reported separately. Old PBFs and sidecars are preserved under `test-data/extracts/history/`. The new river checker derives its rules from the same generated relation-member mappings as Java, records the input SHA and reports all missing relation types. Start/completion scripts validate all three checks. A small actual smart-extraction fixture verifies outside members survive.

Current extract SHA256 values:

| Region | Bytes | SHA256 |
|---|---:|---|
| Stockholm | 80,672,793 | `6ba1c36436677eb268a62bae401502c6bf27a663bcd7bb4a6a17bd3e943fce18` |
| Rotterdam | 321,908,795 | `4b3f2b086a906b85649bb9608796ea241935e356dd74c8bb36f68118546a2499` |
| Tokyo | 413,947,306 | `a1d1f444a59972d7f8fb62253f150a2a27a42f9e5493f54f419c45e25263cb42` |
| Washington | 278,085,082 | `1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38` |

`DeferredRivers` combines the pinned main-stream/unroled, nonclosed way members before calculating projected float32 relation length and the 500/400/300 km zoom thresholds. Individual ways retain their z10+ behavior; intermittency uses the SQL BOOL_AND semantics. A synthetic real PBF proves that outside-bounds members contribute to a 334 km river's z8 eligibility. Union components have explicit vertex budgets. The complete Stockholm extract contributes 78 member rows to three river groups, compared with 57 rows before context completion.

`DeferredLandcover` implements the two-stage forest/wood dissolve in `009_landcover.sql`: 100 km whole-polygon bbox-center cells, a 0.001 metre projected precision grid, cell union/dump, then exact touching components across cells. Original vertex count controls the high-zoom 300-vertex eligibility rule. One current cascade geometry is stored per eligible source feature, avoiding ten complete per-zoom source copies. SQLite indexes stream cell order without sorting WKB; RTree update/delete triggers maintain geometry mutations. Scratch families are cleaned after each zoom. JTS's single-input union failed the millimetre-grid fixture; an explicit precision reduction now enforces snapping even in that case. VW simplification uses the published PostGIS area-tolerance example, with implicit JTS buffer(0) repair disabled before explicit repair. GEOS linework MakeValid equivalence remains unverified.

Tokyo's first complete build exposed five invalid boundary relations: 8439456, 15820311, 15820312, 18184211 and 18184212. Every member and node is present, but the outer rings have unmatched endpoints with ground gaps of about 4.37 m, 111.13 m, 111.13 m, 0.274 m and 0.274 m. Independent Osmium also rejects all five. The importer uses EPSG:4326 and these gaps exceed its 1e-6 degree closure threshold. A small PBF reproduces the failures. Reviewed exceptions remain scoped to exact input SHA, object and exact assembly error; every unknown failure rejects output. Canonical object-subgraph checks prove the Stockholm and Tokyo diagnosed defects are unchanged across extraction refreshes, including geometry, tags, member roles and metadata. No generic suppression was added.

## Reliable run artifacts and temporary storage

`Run-Rbt.ps1` freezes the built profile jar under its SHA256 before launching Java, and records artifact path/hash and source revision/dirty state. A build can no longer replace classes underneath an already running candidate. Wait for the build to finish before launching a candidate; snapshotting an older completed jar is still possible if a developer launches too early. Startup configuration/provenance freezing and drift detection remain open.

The deferred SQLite geometry database is now a unique sibling of Planetiler's temporary directory. Opening it inside that directory before `Planetiler.run()` collided with the SDK startup cleanup; Windows reported locked-file warnings and Unix could unlink the active database. Explicit nonempty temporary directories are rejected, and regression tests preserve their existing files. The Stockholm Imposm-coordinate run confirms the sibling layout and no SDK cleanup failure. Its deferred database is 115,970,048 bytes.

## Coordinate precision compatibility and current regional evidence

A systematic polygon-area difference came from the node cache codec. Planetiler quantizes projected coordinates to a 31-bit grid; Imposm quantizes geographic coordinates with factor 11930464.7083. Applying the Imposm formula to actual planet coordinates, followed independently by GDAL EPSG:3857 area and float32 conversion, reproduces both reference values exactly: Mariaberget 39255.953125 and Nils Ferlins Torg 534.006103515625. Raw source coordinates and the original Planetiler codec produce different values. This is an implementation difference, not evidence of changed source dates.

A fourth checksum-verified SDK overlay file, GeoUtils, selects the new eight-byte geographic node codec. The default is `--node-coordinates=imposm`; `planetiler` remains available for controlled comparisons. The packed format does not collide with the missing-node sentinel, including world extrema. Tests exercise both modes and the two exact area values through the real PBF pipeline. The suite now has **83 passing Java tests**, **12 passing Node tests** and **four passing offline NGA recovery tests**. The vendor checker now covers 174 immutable upstream files/notices.

The Stockholm Imposm-coordinate candidate produced **48,984,064 bytes** in approximately **75 seconds** end to end, with zero unexplained failures and one diagnosed omission. It enables all 59 processors. All 32 locally present reference layers are present and both sides have zero schema errors. Park attribute-difference entries fell from 238 before coordinate compatibility to **two**; pier polygon attributes now match exactly. Road polygon difference entries fell from 325 to eight. Attribute-difference entries count histogram keys, not changed source objects.

Actual style-z13 changed-pixel percentages, with complete viewport coverage and served-tile verification:

| Candidate | TOPO | DARK | LIGHT | BROWN | GRAY |
|---|---:|---:|---:|---:|---:|
| Rotterdam, first all-family candidate | 2.439% | 2.205% | 2.118% | 2.184% | 2.073% |
| Stockholm, forest dissolves before coordinate fix | 3.361% | 2.784% | 1.545% | 1.557% | 1.499% |
| Tokyo, forest dissolves before coordinate fix | 8.520% | 7.821% | 2.513% | 2.585% | 2.391% |
| Stockholm, Imposm coordinates and complete river context | 3.354% | 2.780% | 1.544% | 1.557% | 1.498% |

The pre-coordinate Stockholm/Tokyo forest builds produced 48,975,872/219,512,832 bytes in about 89/108 seconds while running concurrently, with zero unexplained failures and one/five diagnosed omissions. These are not isolated performance measurements. Stockholm style-z9 TOPO/LIGHT differences are 2.183%/0.493%; Tokyo style-z10 values are 3.795%/0.714%, with complete coverage. No pixel acceptance budget has been calibrated and every parity report remains false.

`compare-mbtiles.mjs` now includes normalized path matching and bounded symmetric vertex-to-segment distances. The latest Stockholm center tile has exact path geometry for 1,530 of 2,943 reference buildings and all 17 place labels. Remaining rail/road/polygon boundary differences are measurable even when attributes match; changing source dates cannot be assumed to explain them. Diagnostic matching is explicitly not source identity or continuous Hausdorff distance. Evidence is under `test-output/comparisons/data/stockholm-imposm-coordinates-z13.json` and `test-output/comparisons/renders/stockholm-imposm-coordinates-style-z13/`.

Global NGA hydrographic recovery is complete: 2,584,820 records, yielding 1,747,934 curated global label points. The incomplete old adapter is preserved under its history directory. Regional hydrographic adapters remain the runner default; global selection is explicit. Populated-place recovery passed 7.5 million of 8,043,966 records at this checkpoint. The original 535-entry catalog separately had 237 complete files and 129,613,546,361 completed bytes; C: had about 395 GB free. Global place indexing, dependency partitioning, all-source completion, measured capacity, broader parity and a planet output remain outstanding. There is still no demonstrated full-pipeline speed or hardware reduction.


## Global NGA index, dimension repair and maximum-detail checkpoint

Global populated-place recovery completed all **8,043,966 records**. The 721,118,898-byte TSV has SHA256 `717ec16b62e2b3a6311c81d3699c66f3140582445dbc6cfc26f413e702e54884`. `Prepare-PlaceIndex.ps1` streams it with a 2 GB Java heap limit, bounded insertion batches, a 64 MiB SQLite cache and disk sorting. The finalized index contains 1,090,523,136 bytes, SHA256 `da138c04cd2af42c240c72ad0a9d523928160274e4f19f2173a2a89bf1e62a66`. Repeating preparation verified/reused it without replacement. Input hashes are checked before/after construction; complete publication requires exact source row count. Runtime readers use 4 MiB page caches per worker and a covering name/coordinate index. Three offline fixtures compare regional-memory and indexed semantics, aliases, retirement, preferred names, Unicode folding, distance, ordinal ties, concurrency, nulls, empty sources and failure publication. Stockholm's real indexed place-only run has exactly the reference's 17 center-tile labels and attributes, all with exact paths. Full global source use no longer requires an eight-million-row Java name map.

Washington exposed a polygon-dimension bug in the pinned SDK. Simplification followed by pointwise grid snapping turned a tiny valid polygon-with-hole into a valid LineString. The SDK accepted that result because it checked validity without dimension. A reduced pixel-coordinate fixture reproduces the precise line and fails before the fix. The GeoUtils overlay now uses the robust polygon precision reducer when the naive result is non-polygonal. Polygon coalescing still rejects unexpected nonempty line/point input; empty encoded parts are omitted. Washington's repeated complete build then reports zero unexplained failures and no source exceptions.

Its two source building relations 21393188/21393190 independently fail Osmium and Planetiler assembly despite complete references: endpoint nodes 14181266470/14181266471 are about 8.03 metres apart. They cannot produce utility/radar output because they lack the required man_made/tower:type values. Those exact eligibility checks now precede building mapping/area calculation, avoiding unnecessary geometry work for ordinary OSM buildings. The small fixture separately proves source invalidity and correct nonselection, without a blanket omission rule or Washington exception. Selected invalid geometry still rejects builds. The complete Washington candidate contains **122,200,064 bytes**, has zero schema errors in its sampled tile and matches 32 of 33 locally present reference layer names; the missing intermittent-water feature remains an open data/geometry investigation.

`Measure-Rbt.ps1` retains per-run logs and two-second memory/CPU/apparent temporary-size samples. Tests exposed Windows PowerShell losing ExitCode unless the native process handle is retained before exit. Both an actual successful fixture and a missing-input failure now propagate 0/1 correctly. The earlier Washington measurement recorded a null exit code and is not verified exit-status evidence; its independently completed build manifest establishes the candidate result. Its observed Java working-set peak was about 5.20 GB and sampled run-directory peak about 2.79 GB. Working sets include mapped/shared pages; these are not whole-pipeline RAM budgets, allocated disk, isolated timings or RBT benchmarks.

Tokyo's Imposm-coordinate/global-index candidate (before the next maximum-detail fix) completed successfully in **99.60 seconds** through the measurement wrapper, produced **219,602,944 bytes**, and reported zero unexplained failures plus the five diagnosed source omissions. The OS Java working-set peak was **6,344,724,480 bytes**, and sampled run-directory peak **3,354,641,100 bytes**, with an 8 GB heap limit. Output, prepared index, inputs and other processes are outside the run-directory figure. These measurements do not prove global capacity.

A second systematic shape defect came from SDK configuration: `maxzoom=13` defaults `render_maxzoom` to 14, so `setPixelToleranceAtMaxZoom(0)` did not disable simplification at z13. The profile now applies each layer's actual `--simplify-only-low-zooms` flag with an explicit z13 tolerance override, independent of SDK rendering maximum. Layers whose flags retain simplification, including the separate Overture script, are handled separately. A real archive fixture proves a small road bend survives z13 while simplifying at z12, even with render_maxzoom=14. Low-zoom simplification equivalence, shared-node behavior and tiny-polygon reduction still need further work.

The deferred store also lost exact Float values by writing short Float decimal strings and decoding them as Double. For example, reference 5292.173828125 became 5292.174. It now serializes the exact promoted float32 value, preserving numeric attributes through inserts and cascade updates. The regression includes independent double/integer/boolean values. Cemetery polygon attributes now match all six Stockholm features exactly; cemetery-label differences remain for unnamed global ranks, which a regional source set cannot determine.

The latest Stockholm candidate, `stockholm-maximum-detail.mbtiles`, contains **51,920,896 bytes**, uses all 59 processors and the complete global NGA index, and reports zero unexplained failures plus the existing diagnosed source omission. The measured run completed with exit 0 in **78.66 seconds**, with an OS Java working-set peak of **3,518,255,104 bytes** and sampled run-directory peak **2,216,107,648 bytes**. Its center tile has all 32 locally present reference layers and zero schema errors. Exact road path matches increased from 2,781 in the earlier coordinate-only candidate to **4,773**; exact park paths increased from 29 to **66**. Road/park/pier 95th-percentile diagnostic vertex-to-segment distances are now at most 0.25 normalized units, apart from the explicitly reported outliers. Geometry diagnostics are associations, not proof of common source identity or full topology equivalence.

| Latest Stockholm actual style z13 | TOPO | DARK | LIGHT | BROWN | GRAY |
|---|---:|---:|---:|---:|---:|
| Maximum detail and exact spooled numbers | 3.281% | 2.783% | 1.389% | 1.403% | 1.366% |

The viewport is fully covered; server tile bytes are verified. Reports/PNGs are under `test-output/comparisons/renders/stockholm-maximum-detail-style-z13/`, with data diagnostics under `test-output/comparisons/data/stockholm-maximum-detail-z13.json`. Washington style-z13 changed pixels are 3.973%, 2.649%, 3.307%, 3.426% and 3.037%, likewise fully covered. All acceptance flags remain false. Building snapshot differences are substantial: the publisher's October listing exposes only 23 September releases, both newer than the reference production date. Historical identity cannot be recovered from that listing; do not reclassify all remaining building differences as implementation defects or exempt them without evidence.

Current checks: **92 Java tests**, **13 Node tests**, **four NGA recovery tests** and **one actual Windows download-lifecycle test**. Comparison preparation now rejects failed/missing candidate build provenance; the previously rejected Washington archive verifies this behavior. After the lifecycle fixture verified exclusive locking, owned-worker cancellation, retained partial bytes and ETag-constrained HTTP Range resume, the real catalog manager was stopped safely and restarted with eight workers (PID recorded in current-run.json). No completed source was removed. The catalog then had 260 complete files and 142,980,767,893 completed bytes, with about 382 GB free on C:. Full Overture completion, startup input drift detection, global ranks/dependency partitioning, seam/polar/dateline regressions, matched benchmarks and a global output remain open.

## Reference ordering, valid coalescing and first global low-zoom output

Checkpoint: 20 October 2026, 19:00 UTC; owner Codex; changes after `56bc24061f5aeef10239873dc595641058ef8843`. The consolidated [current checkpoint](current-checkpoint.md) supplies exact output names, metrics, all five style results, reproduction commands and the ordered remaining work. No phase/release parity gate is closed by these results.

Half-away-from-zero integer conversion replaces truncation for fields typed by Tippecanoe `-T ...:int`. This reduces systematic area mismatches while preserving long precision. Water-line SQL subtype allowlisting now excludes previously over-selected lock gates, pools, docks and flowlines. Center water-line attributes match all 19 Stockholm and 47 Tokyo reference features.

Feature order was a major cause of remaining label placement differences despite identical data. The reference's 27 Tokyo heliports exactly follow unsigned Morton/quadkey order. Tippecanoe's line index selects a vertex using the unsigned sum of original global coordinates modulo coordinate count, rather than using the bounding-box center. The profile now reproduces these defaults, with explicit `planetiler` control modes and metadata. Line ordering uses an internal feature ID that is stripped before encoding. Same-input control comparisons preserve all 9,672 Stockholm and 73,746 Tokyo center-tile features and their attributes/paths. Tokyo TOPO changes fell from 8.093% before point ordering to 2.205% after point ordering and approximately 1.01% after line ordering. These are particular center views, not regional acceptance.

The ordinary simplification tolerance is now 0.0625 screen pixels, derived from detail 12, with the existing explicit per-layer z13 overrides. Output zoom pruning prevents creating invisible features, retaining unnecessary island context and reading high-zoom auxiliary-only sources in the global low-zoom build. Airport joins are allocated only when airport/heliport outputs need them.

`ValidateArchive` scans every tile's decodability, addresses, extents, schema/types, dimension and polygon validity. Its first full Stockholm scan exposed 855 invalid equal-attribute multipolygon assemblies; 33 corresponding reference tiles had zero errors. Polygon coalescing now repairs invalid assemblies with a target-grid union, bounded by the explicit repair vertex budget, while retaining precision and attributes. Three regressions cover overlap, already-invalid multipolygons and budget rejection. Latest full scans pass: Stockholm 2,036 tiles / 1,612,897 features; Tokyo 968 tiles / 14,325,289 features. Their five-style z13 differences are respectively 1.847/1.507/0.669/0.687/0.663% and 1.007/1.120/1.208/1.215/1.089%. Rotterdam/Washington have good prior visual results but still need this repair and full validation. Adjacency-only coalescing and GEOS/Clipper equivalence remain open.

Native global place/island filtering completed from the supplied planet, recovering all required nodes/members through approximately four full native input passes. Planet SHA256 is `bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed`; filtered input is 705,194,083 bytes, SHA256 `8707e06a5238fa72358bb623f8987a76a52e4d51707f6f5eb02ed4fe1f7064e8`. The source manifest limits allowed output scope. A synthetic native lifecycle fixture covers complete references, reuse and corruption rejection. Generated mapping JSON is preserved when semantically unchanged to avoid arbitrary map-key-order provenance drift.

The first global z0–3 run was correctly rejected because point ordering assumed individual-point geometry. The reference and SDK both pack antimeridian copies into multipoints at z0. The fix preserves their geometry and source spatial key, with a focused regression. The second run, `global-preview-wrapped-points`, completed with exit 0 in 48.54 seconds, a 4 GB heap limit, OS Java peak working set 5,545,672,704 bytes, and a 1,560,576-byte archive. All 85 world tiles and 9,232 features pass validation with all ten required low-zoom families present. There are zero processing failures and no diagnosed source omissions. The current-pointer publication occurs only after generation plus validation succeed.

The five-style global samples have complete viewport coverage and served-tile byte checks. Changed pixels range 0.064–0.077% in the Stockholm-centered z0 view, 0.067–0.167% at z3, 0.002–0.006% in Fiji east/west at z3, and 0.003–0.005% in the Antarctic z3 case. Full low-zoom tile comparisons, seams and more locations remain necessary. These results do not establish high-zoom planet compatibility or capacity.

Build tests: **105 Java tests pass**; the earlier offline checkpoint has **13 Node tests and six Python tests** (four NGA, one Windows downloader lifecycle, one native global-filter lifecycle). Full repository checks are rerun for the checkpoint commit. Original-catalog status at 19:00 UTC: **345/535 complete**, 187,633,606,894 bytes, sixteen transfers configured; approximately 327 GB free on C:. Downloads continue. Full high-zoom global generation, global Overture preparation, bounded global contexts, repeatability/configuration freezing, broader geometry/visual parity and matched benchmarks remain open.

## Dense water IDs, full world comparison and explicit partial-source review

After commit `7604030c3fce1dd2887ce7f228d46843ef5a4fee`, full archive validation exposed a subtler Washington failure: fixed-grid union raised a side-location conflict even though all 5,518 individual polygons were valid. The build correctly rejected this processing failure, although a scan of the remaining encoded geometry passed. The 82,244-byte encoded-command fixture reproduces the actual failure; a WKT/subset minimization did not preserve it. Complete-collection fixing followed by the original-grid union restores valid expected topology and area, with the existing repair vertex budget enforced. `washington-robust-coalescing-4g` now passes with zero processing failures and 1,506 tiles / 5,964,192 features / zero scan errors. It took 129.55 seconds with a 4 GB heap, 3,287,752,704-byte OS Java working-set peak and 139,939,840-byte output. Rotterdam likewise passes 1,325 tiles / 5,489,550 features, with 124,403,712 output bytes and a 4 GB heap. Five-style z13 results are in the consolidated [checkpoint](current-checkpoint.md).

Water connectivity no longer sizes heap by the maximum FID in the shared all-family database. A disk mapping assigns dense water-only IDs while retaining full 64-bit FIDs for spatial lookups and cluster joins. A sparse-ID fixture above five billion verifies the two-water-row budget, 12-byte component array and correct touching cluster/output. Stockholm now uses 24,136 component bytes for 6,033 water rows. A fresh all-family control matches all 9,672 center features, attributes and canonical paths; generation completed in 87.58 seconds with a 4 GB heap. This removes one global memory risk; dam dependency partitioning and other global contexts remain open.

`compare-low-zooms.mjs` compares every world XYZ tile through z3. All 85 tiles exist on both sides with zero schema errors. All 1,444 ADM0 labels and 97 hydrographic labels have exact paths and attributes. The initial apparent Antarctic area mismatch was the diagnostic decoder retaining an unsafe int64 as text while the SDK used an integer-valued floating encoding; exact numeric canonicalization now handles both without conflating real strings or losing int64 precision. A focused Node regression covers values that binary64 cannot represent. Glacier grouping, line/shape differences, one ADM1 label and several place differences remain. The report records inspected tile hashes, tool/config hashes and archive drift checks, with all parity flags false.

The [source difference register](source-difference-register.md) now documents object-specific evidence. Washington's intermittent basin changed to permanent reflecting pool on 8 September; its two rings match exactly in the candidate's permanent layer. Jerusalem's raw name disappeared in the supplied 11 September node version, which no longer satisfies the pinned raw-name mapping requirement. Sulawesi's complete current 677-way relation has a 13.7 km open main ring, while 13 small rings remain closed. The original SDK silently retains those pieces and emits rank 7; pinned Imposm code has the same behavior. A strict experiment changed upstream behavior and remains rejected evidence. The implemented fifth SDK overlay preserves that behavior but audits discarded/retained rings. The runner rejects unreviewed partial source geometry; an exact input-SHA/relation/message review permits development publication while preserving the diagnostic. This is not a reference parity exemption or a fabricated gap closure.

The actual `global-preview-partial-audit` run had zero ordinary processing failures and correctly exited 1 with status `rejected-partial-source-review`. After source evidence and the exact scoped review were recorded, `global-preview-reviewed-rings` completed in 61.92 seconds with a 4 GB heap, passed all 85 tiles / 9,232 features and retained `reviewed=true` for Sulawesi. Its OS Java working-set peak was 5,397,696,512 bytes, output 1,560,576 bytes. The current global pointer now identifies that result. Stockholm/Tokyo source-audit rebuilds have zero unknown failures/partial rings plus their existing one/five diagnosed source omissions; further full-scan/control checks and Rotterdam/Washington audit builds are in progress.

Checks at this checkpoint: 109 Java tests, 14 Node tests, six offline Python tests and repository checks including all 175 vendored files. The actual Windows download fixture's former timing assumption failed under concurrent generation; an HTTP event barrier now holds the first response at a known partial boundary, and the complete six-test suite passes. The runner suppresses Git conversion warnings locally so PowerShell 5 redirection cannot turn a successful dirty-tree check into a false launch failure. Catalog status at 19:31 UTC is 379/535 complete, 205,404,038,320 completed bytes, sixteen configured transfers and approximately 304 GB free. Full high-zoom planet output and final parity remain open.
