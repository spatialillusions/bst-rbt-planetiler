# Implementation execution log

Updated 20 October 2026. Owner for work recorded here: Codex. This log records implemented behavior and measurements; the phase gates and per-layer acceptance remain in the other documents.

## Assessment and current result

A custom Planetiler Java profile can produce the required MBTiles schema, use the original RBT auxiliary datasets, and serve tiles through the supplied TileServer GL styles. Regional output and actual native rendering work on this Windows machine. Compatibility requires translating the RBT classification/enrichment rules and replacing its cross-feature SQL operations; using an existing generic basemap profile would not reproduce this schema.

The principal encoder risk has a tested solution: a checksum-verified overlay on three pinned Planetiler classes emits extent 4096 at z0–12 and 16384 at z13. The ordinary 4096 grid collapses some small polygons that survive in the reference. The overlay adjusts geometry repair, encoding, and explicit-precision polygon coalescing. Ordinary upstream merger calls retain their original scale-zero behavior. Source files, patch generation, provenance, and precision tests are in the repository.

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
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Run-Rbt.ps1 `
  --osm-path=test-data/extracts/stockholm.osm.pbf `
  --output=test-output/candidates/stockholm-buildings.mbtiles `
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
| Java verification | 47 tests passing at enriched milestone: classification, Imposm booleans, contract/zoom predicates, geodesic building areas, precision, actual GeoJSON and PBF-to-MBTiles integration, source-error rejection, source water clusters, cemetery containment/ranks, and precision-preserving coalescing |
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

1. **Extraction completeness corrected:** all four refreshed extracts pass node-reference checks and mapped polygon/boundary member checks. `types=multipolygon,boundary` fixes the partial reserve 1463795. The checker reports unused historic/admin relations separately; Tokyo has 92 missing way references in unused historic boundary 9456066, which is not read by any polygon mapping. No mapped area has missing ways. Old extracts remain under `test-data/extracts/history/`; `Complete-OsmExtracts.ps1` finalizes validated work without rereading the planet. [Osmium strategy documentation](https://docs.osmcode.org/osmium/latest/osmium-extract.html).
2. **Diagnosed invalid source:** relation 10626307 has all members but overlapping ways 766510473 and 766510476 and no usable ring. Both Planetiler and `osmium export` fail assembly. `config/source-geometry-exceptions.json` scopes the development exception to the exact Stockholm extract SHA256, source ID/type, and geometry error. The build verifies the input hash before applying it and records the omission in its manifest. Every unexplained processing failure still rejects output. Small committed PBF fixtures reproduce the valid and invalid cases. Final compatibility acceptance remains open.
3. **Cross-feature work in progress:** source water clustering, precision-grid union, z12 capping, cemetery proper containment, and per-name ranks now work through a disk-backed SQLite/RTree store. Land-cover per-feature cascades work, but forest dissolves, river relation unions, island labels/deduplication, port containment/ranks, and remaining normalization still need implementation. Water connectivity uses four bytes per source record plus a bounded coordinate cache; the default 100-million-record and 2-million-vertex-per-cluster budgets fail explicitly when exceeded. Larger clusters require partitioning before a planet run.
4. **Remaining layers:** 43 processors are enabled, not 59 completed layers. The outstanding output families are six administrative layers, four aeroway layers, three dam layers, two port layers, and hydrographic labels. NGA populated-place and NE matching/rank rules are active, alongside the vector/building adapters; all prepared auxiliary families still need their corresponding full output logic. Every implemented row remains partial until parity is verified.
5. **Provenance and metrics:** manifests now include processing failures, diagnosed source omissions, geometry repair counters, input extract provenance, rule/toolchain hashes, auxiliary provenance references, and deferred-join diagnostics. Peak total RAM/disk measurements and full global OSM hashing remain open. Default temporary directories are unique per build; explicit temporary paths must avoid inputs/references/outputs. Use distinct explicit temp roots for concurrent jobs.
6. **Tooling:** `Test-Repository.ps1` checks JSON, PowerShell syntax, documentation links, all 59 register entries, stable task IDs, the generated contract, seven Node tests, and the Java build/tests. A pinned-checkout Windows CI workflow runs the same small suite. Remote CI execution, downloader stop/recovery tests, and fresh-checkout reproduction remain open. The pinned Planetiler nightly URL is mutable: its SHA256 check fails safely if upstream replaces the asset. Preserve the cached artifact; a durable artifact mirror or tested pinned-source build fallback is still needed before claiming long-term setup availability.

Three USGS records use valid unwrapped Aleutian longitudes below −180°. Preparation records their normalized positions without modifying the raw source. Normalize these before projection in the eventual adapter; do not silently discard them as invalid.

## Later regional measurements

The enriched Stockholm build enabled 43 processors, produced 48,197,632 bytes, took about 38 seconds end to end, and reported zero unexplained failures plus the one diagnosed source omission above. It found 45 touching-water clusters from 148 members and omitted nine properly contained cemetery parts. The selected-layer Natural Earth adapter reduced its reading stage from about 35 seconds to about two seconds without removing any table referenced by the pinned SQL.

Rotterdam's first enriched build completed in about 69 seconds, produced 106,627,072 bytes, and had zero processing failures or diagnosed source omissions. It found 5,797 water clusters involving 37,150 members; the geometry store was 69,173,248 bytes. Visual/data comparisons remain to be run. These measurements still exclude missing layer families and are not matched RBT performance benchmarks.

Tokyo's prepared Overture subset contains 9,252,070 footprints. Washington building preparation and broader geographic regression coverage remain to be completed. All run logs and generated artifacts remain under ignored output directories.
