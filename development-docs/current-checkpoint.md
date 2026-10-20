# Current implementation checkpoint

Updated 20 October 2026, 19:00 UTC. Owner: Codex. This supplements the phased [implementation plan](implementation-plan.md); its unchecked tasks and review gates remain authoritative. All 59 layer implementations remain partial. Contours are excluded throughout.

## Results that can be reproduced now

The following archives exist locally. Large artifacts and their detailed manifests are ignored by Git; preserve them externally before a release review. Every build manifest records the frozen profile artifact SHA, source revision/dirty state, parameters and input provenance. The implementation changes at this checkpoint follow commit `56bc24061f5aeef10239873dc595641058ef8843`; the checkpoint commit records the final changes.

| Candidate under `test-output/candidates/` | Output bytes | Whole-archive validation | Measured seconds | Java heap limit | OS Java peak working set |
|---|---:|---|---:|---|---:|
| `stockholm-valid-coalescing.mbtiles` | 52,981,760 | 2,036 tiles; 1,612,897 features; zero errors | 111.41 | 4 GB | 2,934,030,336 bytes |
| `tokyo-valid-coalescing-4g.mbtiles` | 240,599,040 | 968 tiles; 14,325,289 features; zero errors | 138.45 | 4 GB | 4,998,066,176 bytes |
| `global-preview-wrapped-points.mbtiles` | 1,560,576 | All 85 world tiles at z0–3; 9,232 features; zero errors | 48.54 | 4 GB | 5,545,672,704 bytes |

The regional timings overlap each other; downloads/rendering also ran on the machine. These are development measurements including generation, not isolated benchmarks or end-to-end preparation timings. Working sets include mapped/native pages and can exceed the heap limit. Sampled temporary-directory peaks are 1,653,924,261 / 2,834,179,830 / 2,653,084,185 bytes respectively; inputs, prepared sources and output are additional. No RBT speedup or full-planet capacity claim is established.

Stockholm has zero unexplained processing failures plus one precisely diagnosed invalid OSM relation omission; Tokyo has zero plus five. The global preview has zero unexplained failures and no diagnosed omissions. Read each `.build.json`, including its exception details; a readable archive alone is insufficient.

### Visual evidence

Changed pixels as a percentage of each 768×768 view, actual MapLibre style zoom, with pixelmatch threshold 0.1 and antialias differences excluded:

| View | TOPO | DARK | LIGHT | BROWN | GRAY |
|---|---:|---:|---:|---:|---:|
| Stockholm latest, z13 | 1.847% | 1.507% | 0.669% | 0.687% | 0.663% |
| Tokyo latest, z13 | 1.007% | 1.120% | 1.208% | 1.215% | 1.089% |
| Rotterdam prior coalescing repair, z13 | 0.784% | 0.926% | 0.923% | 0.957% | 0.918% |
| Washington prior coalescing repair, z13 | 1.812% | 0.819% | 0.926% | 0.940% | 0.869% |
| Global preview, Stockholm center, z0 | 0.064% | 0.075% | 0.077% | 0.073% | 0.065% |
| Global preview, Stockholm center, z3 | 0.112% | 0.167% | 0.088% | 0.087% | 0.067% |
| Global preview, Fiji east, z3 | 0.006% | 0.005% | 0.004% | 0.004% | 0.003% |
| Global preview, Fiji west, z3 | 0.006% | 0.006% | 0.003% | 0.003% | 0.002% |
| Global preview, Antarctic, z3 | 0.004% | 0.005% | 0.004% | 0.004% | 0.003% |

Every listed view has complete viewport coverage and served-center-tile byte checks. All parity flags remain false and acceptance budgets are uncalibrated. Sparse ocean views can have small image differences despite serious errors elsewhere. This table covers specific views, not whole regions or all zooms.

Reports and four PNGs per style are under `test-output/comparisons/renders/`. Latest directory stems are `stockholm-valid-coalescing-style-z13`, `tokyo-valid-coalescing-4g-style-z13`, and `global-preview-<case>-style-z<zoom>`. Data reports are under `test-output/comparisons/data/`; complete geometry/schema reports under `test-output/validation/`; timings under `test-output/performance/<run-id>/metrics.json`.

## What changed and why

- Integer export attributes now reproduce Tippecanoe's nearest integer with halves away from zero. Truncation caused systematic area differences. Long integers retain precision and nonfinite/out-of-range conversions fail.
- The water-line selection now preserves the SQL subtype allowlist, excluding flowline, lock gate, pool and dock cases. Stockholm/Tokyo center water-line attributes now match their 19/47 reference features.
- Point features follow unsigned Morton/quadkey order. Line order uses Tippecanoe's original uncut geometry vertex-selection index. Feature order affects MapLibre label collisions even with identical coordinates and attributes. All 27 Tokyo heliports independently confirm point order; same-input line-order controls preserve every feature, attribute and path. Temporary line keys are removed before encoding.
- Packed point MoveTo sequences support antimeridian copies at z0. The SDK and reference both contain these multipoints; the first global run rejected them. A regression proves wrapped copies retain the original spatial key and geometry.
- The default simplification tolerance is 0.0625 screen pixels, derived from Tippecanoe detail 12. Explicit maximum-detail exceptions still follow each export's flags. The real road fixture checks detail both below and at z13.
- Full archive validation exposed invalid overlapping multipolygons created by grouping equal-attribute polygon parts. Invalid merged geometry now undergoes a bounded union/repair on the target precision grid. Both regional archives now have zero invalid polygons. Corresponding reference tiles were independently valid. Adjacency-only coalescing equivalence is still open.
- Output zooms are applied before feature creation. Invisible island context and unavailable high-zoom-only auxiliary sources are skipped in low-zoom builds. Airport dependency storage is allocated only when needed.
- Global places/islands can be prepared by native Osmium filtering with all required nodes and relation members. The 95 GB planet becomes a 705 MB scoped input, sufficient for all z0–3 OSM-dependent place labels. A scope guard prevents using this input to claim complete roads or other missing layers.

Tippecanoe ordering research uses source commit `4f2621186acfec33b63ddf636f665623c0fef2dd`, locally under `test-output/research/tippecanoe/`. The exact executable revision used to build the supplied reference is unknown; the coordinate/order fixtures provide independent empirical checks.

## Reproduction commands

Run from the checkout root. Wait for a successful build before starting generation; the runner snapshots the last completed jar, which can be an older artifact if started prematurely.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Test-Repository.ps1
.tools\geo\python.exe -m unittest discover -s test/tooling -p 'test_*.py'

# Prepare/reuse the native filtered input and global NGA index first.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-GlobalPlaces.ps1
# Check global-places-run.json and both logs until preparation reports complete.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Prepare-PlaceIndex.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Build-GlobalPreview.ps1 -RunId NEW_UNIQUE_ID

# Validate every tile of an existing candidate, read-only.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Test-Archive.ps1 `
  -Archive test-output/candidates/stockholm-valid-coalescing.mbtiles `
  -Report test-output/validation/stockholm-recheck.json
```

The global wrapper assumes all required source adapters have been prepared using the [operations guide](source-data-and-operations.md). It writes `test-output/global-preview-current.json` only after a successful generation and full archive scan. This is a development preview, not a 59-layer high-zoom planet.

To reproduce a render, stop the recorded candidate server, prepare its configuration, then start it. The reference server must be running at port 8080. Use fresh output directories to retain earlier evidence.

```powershell
Set-ExecutionPolicy Bypass -Scope Process -Force
. ./scripts/Use-Toolchain.ps1
./scripts/Stop-ComparisonServer.ps1 -Side candidate
node scripts/prepare-comparison.mjs --candidate test-output/candidates/global-preview-wrapped-points.mbtiles
./scripts/Start-ComparisonServer.ps1 -Side candidate -Port 8081
node --disable-warning=ExperimentalWarning scripts/render-compare.mjs --case fiji-east --zoom 3 `
  --output test-output/comparisons/renders/NEW_FIJI_RUN
```

## Ordered remaining work

Keep the phase tasks open until their full exit gates pass. Each defect fix needs a focused regression, a fresh candidate and the affected validation/render comparisons.

| Priority / phase | Concrete next action | Verification needed before closing |
|---|---|---|
| 1 / P8-02, P8-03 | Rebuild Rotterdam and Washington with the polygon repair; scan all tiles and rerender all five styles. | No unknown processing failures; zero geometry/schema errors; retained detail and comparisons recorded. |
| 2 / P8-04 | Trace the single intermittent water polygon absent in Washington's center tile to source selection/geometry/date. | Exact object evidence and same-input fixture; restore it if caused by implementation. |
| 3 / P8-04 | Resolve remaining NGA equal-priority name ties and unnamed cemetery global ranks. Current SQL has no final tie rule. | Broad source-ID evidence or same-input upstream oracle; no city-specific name overrides or invented ranking. |
| 4 / P8-02, P8-04 | Compare all 85 low-zoom tiles by layer and canonical geometry; test adjacent-tile mosaics, low/mid zoom transitions, polar and antimeridian cases. | Explicit missing/extra features and numeric discrepancies triaged; valid geometry alone cannot close this. |
| 5 / P4, P8-04 | Assess adjacency-only polygon coalescing and remaining simplification/repair equivalence to Clipper/GEOS. | Same-input fixtures for touching, overlapping and separated equal-attribute polygons; line shared-node and tiny-polygon cases. |
| 6 / P1 | Finish all 535 catalog files and verify hashes/content. | Completed downloads plus semantic coverage acceptance; original incomplete NGA ZIPs remain rejected and complete REST replacements retain provenance. |
| 7 / P3, P8-05 | Freeze startup configurations/provenance, detect source drift, record validator artifact/config hashes and repeat with different worker counts. Provide durable pinned SDK acquisition. | Controlled mutation/recovery fixtures, canonical semantic repeatability, fresh-checkout setup; runtime jar freezing alone is insufficient. |
| 8 / P9-01, P9-03 | Measure a complete-tag native OSM prefilter and plan disk-bounded global contexts/shards. | Retain every required OSM mapping and member dependency; measure filter/node-map/sort/output size plus remaining Overture and headroom before a global run. |
| 9 / P9-03, P9-04 | Replace planet-scale dependency bottlenecks: dams currently stage all nearby-candidate roads/water with a 5-million-row budget; densify water-only component IDs; precompute globally consistent forests, river context and cemetery ranks; prepare global Overture output. | Same-input whole-region/shard equivalence and seam tests with memory/disk limits enforced; no lost features at ownership boundaries. |
| 10 / P9-02, P9-04–06 | Run matched RBT/Planetiler benchmarks, full high-zoom global generation, stratified release verification and independent-machine handover. | Entire source/preparation cost included; 59 layers; full provenance and accepted parity; no production claim from the 48-second low-zoom preview. |

Native complete-tag filtering and geographic ownership shards above are proposals, not implemented production features. No monolithic full-planet high-zoom build has been shown to fit this machine. At 19:00 UTC C: had approximately 327 GB free, while 190 catalog files were still pending. Recheck capacity before launching larger jobs; preserve original reference/raw inputs.
