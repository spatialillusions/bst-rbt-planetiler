# Planet input and geometry checkpoint

22:34 UTC update: full base preparation is complete and published, including node/member checks, extended file information and final hash. Full counts are 6,880,339,308 nodes, 494,260,338 ways, 8,008,545 relations; mapped areas 6,960,009, waterway relations 475,357 and 1,520,709 required waterway way-members. Missing required/ignored area members and required waterway members are all zero. The complete manifest is `test-data/extracts/global-base.osm.pbf.source.json`. [Owned-building operations](building-ownership-operations.md) records the larger real control and new SDK-loss gate. Full local repository checks currently pass 126 Java/17 Node; all 15 offline Python tests pass. A final small area-semantics regression rerun precedes the global launcher.

Later continuation, 21:58 UTC: all 535 downloads complete (283,839,016,801 bytes); raw Overture's 512 objects are fully verified and its global manifest is ready. Parquet metadata counts 2,533,842,612 source rows before eligibility or zoom expansion; report `test-output/research/overture-global-row-counts.json` records DuckDB 1.5.6 and manifest SHA `a7467ce4e861286debb33d8e6688da069c03b8f7bacfece6bb7692ecd61af176`. The full OSM filter completed at 21:34:37 UTC: 65,583,403,236 bytes, SHA256 `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`. Node-reference check passes; disk-backed relation-member checking is still running (362 million ways checked at 21:58 UTC, about 227 MB process working set). Final publication is pending. Read [building ownership operations](building-ownership-operations.md) for the implemented bounded runner, byte-identical regional/synthetic controls and remaining production gates. Full repository rerun and combined Python suite pass: 122 Java, 17 Node, 15 offline Python tests, 175 vendored files, generated-source checks and PowerShell parsing.

20 October 2026, 20:49 UTC. Owner: Codex. Working evidence for P3/P4/P8/P9 in the [phased plan](implementation-plan.md), not release acceptance. Default polygon repair order remains `planetiler`. All 59 layers remain partial.

## Verified work

- Repository checks: 112 Java tests, 17 Node tests, all PowerShell scripts parse, generated mappings/contract current and 175 vendored files verified. All Java tests passed locally; one integration test requires pinned GIS Python and skips without it. Seven offline Python tests pass, including native filtering, context and download lifecycle tests.
- Four normal `*-source-audit-4g.mbtiles` rebuilds pass whole scans: Stockholm 2,036 tiles/1,612,897 features; Tokyo 968/14,325,289; Rotterdam 1,325/5,489,550; Washington 1,506/5,964,192. Zero scan errors or unknown processing failures. Stockholm retains one diagnosed source omission and Tokyo five.
- Tokyo's control against `tokyo-valid-coalescing-4g` is byte-identical for all 968 tiles. Stockholm's control matches 2,035/2,036 tiles; z7/70/37 ocean geometry differs though both versions are valid. Default worker repeatability remains open.
- The complete-tag base filter reduces Tokyo from 413,947,306 to 193,392,400 bytes (53.3%). `test-data/extracts/tokyo-base.osm.pbf` SHA256: `e06e92169fd657d897ea1b439da145f59381bb04a82f68e372f8982510c2f7fe`. Node, mapped-area member and waterway member references pass. **Full output equivalence is being checked; size reduction alone is insufficient.**
- Five known defective Tokyo subgraphs remain exactly unchanged: 295 objects; equivalence SHA256 `d8b7c777b9c6e7006ba96007d236a8a1c001332b223f6eea58caec7bac1d23b3`. The additional exceptions apply only to the filtered input SHA. Local proof: `test-output/research/tokyo-base-defects-equivalence.json`.
- `Start-BaseOsm.ps1` passed an actual asynchronous native smoke run. Output SHA256 `deb646396ae23d4c856d9e07cf3c311fd0df703aa6bd5e070632474b69ad1fda`; evidence under `test-output/base-wrapper-smoke/` and download logs.

## Base filtering and safe operation

The generated [base filter](../config/osm-base-filters.json) selects an OSM mapping superset across nodes/ways/relations. Ordinary OSM building-only rows are omitted because visible buildings come from Overture. Utility building types, radar towers, road relation context, all other mapped families and referenced objects remain. Auxiliary sources remain independent requirements. Regenerate through `ExportAreaRules` after mapping changes; repository checks verify all four generated files. Do not hand-edit expressions.

`prepare-base-osm.py` runs native filtering, node checks, disk-backed relation-member checks, file information and full output hashing. The context checker merge-joins sorted ways against SQLite, with a 64 MiB page cache, a hard page budget and bounded examples; it does not collect all planet way IDs in memory. Missing members reject publication. Invalid source rings still require normal build diagnosis.

Work/output locks and native PID records prevent duplicate writers. Input/config/code/environment identity is pinned and checked for drift. Existing output requires identical provenance and matching full SHA and is never silently replaced. Verified filtered staging can survive a validation-code change, but final provenance includes the full new signature. Publication recovery and corruption rejection are tested; preserve abandoned staging for inspection.

```powershell
# Build/test first. This launcher returns immediately.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-BaseOsm.ps1
Get-Content test-data/download-logs/base-osm-run.json
# Read BOTH recorded log/error paths; completion must say READY.
Get-Content test-output/extraction/global-base/capacity.json
Get-Content test-output/extraction/global-base/native-run.json
```

Defaults: output `test-data/extracts/global-base.osm.pbf`; scratch `test-output/extraction/global-base`; maximum output 64 GiB, reserved free space 80 GiB, context database 8 GiB plus 8 GiB sort headroom. Preflight also charges every pending catalog byte. Runtime stops on output-budget/reserved-free violations. These are disk guards, not proof of sufficient global generation memory. Do not launch a duplicate manager. Before changing budgets, stop the verified owned preparer/native worker, preserve evidence and resume explicitly. Do not edit pinned preparer/checker/filter/common files during a run: final drift validation rejects the output.

At 20:48 UTC C: had approximately 264 GB free with downloads and Tokyo control active. Recheck capacity before larger work.

## Prove the optimization preserves output

Use identical frozen jar, parameters, auxiliary sources and bounds. Change only OSM input/output and use a fresh measurement ID. First filtered candidate: `tokyo-base-control-4g`; despite its name it used the default **8 GB heap**, because the initial environment variable was misspelled. Its whole scan passes 968 tiles/14,325,289 features and the all-tile control is running. The corrected `tokyo-base-controlled-4g` run sets `RBT_HEAP=4g` explicitly. Control: `tokyo-source-audit-4g`. Compare this optimization against identical source data, separately from older RBT-source differences. Read recorded heap limits instead of inferring them from filenames.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Test-Archive.ps1 `
  -Archive test-output/candidates/tokyo-base-control-4g.mbtiles `
  -Report test-output/validation/tokyo-base-control-4g.json
node --disable-warning=ExperimentalWarning scripts/compare-generated-archives.mjs `
  --reference test-output/candidates/tokyo-source-audit-4g.mbtiles `
  --candidate test-output/candidates/tokyo-base-control-4g.mbtiles `
  --require-sequence --output test-output/comparisons/data/tokyo-base-control.json
```

The comparator streams all stored XYZ tiles, checks schema, exact numeric attributes/IDs and every canonical path vertex, and separately compares feature sequence and tile bytes. Sequence affects labels. Ring start/direction/multipart order can normalize in semantic signatures; byte equality is stronger. Missing/changed geometry fails; `--require-sequence` also rejects sequence changes. Tool/config hashes and archive size/mtime drift checks are recorded. Three Node CLI fixtures cover changed geometry/missing tiles, order/compression differences and invalid same-byte schema. Full Tokyo controls take several minutes. No render rerun is needed when every tile byte is identical.

## Optional geometry experiments

`--polygon-repair-order=canonical` normalizes before SDK snapping/repair and stabilizes coalescing ties. Stockholm one/six-worker builds are byte-identical across all 2,036 tiles. However z13 image differences rise to 1.9504% TOPO/1.5840% DARK from 1.847%/1.507%; other styles remain about 0.669%/0.687%/0.663%. Valid polygon order can move label anchors. Keep `planetiler` default. Consider normalizing only geometry actually requiring repair, then repeat all controls/renders.

Canonical Tokyo fails builtup union at z8/227/100 after both JTS repairs. Bounded lossless failure capture now preserves commands/attributes without suppressing the failure. The [fixture attribution and independent oracle](../src/test/resources/fixtures/README.md) describe reproduction. Tippecanoe polygon cleanup uses Wagyu FillPositive; Clipper2 is used elsewhere in clipping. Tested Clipper2Java alternatives were invalid/different and were not integrated.

Opt-in `--native-polygon-repair=true` invokes pinned GDAL/GEOS Python after both JTS attempts fail. It validates individual components, normalizes, cascaded-unions and reduces to the original 1/16 or 1/64 screen-pixel grid. Java checks valid area, grid and vertex budget before encoding; attributes remain. Limits: one worker, 120 seconds, two million vertices, 64 MiB decoded input/output, 2 GiB process memory (Windows Job Object committed-memory limit; Unix RLIMIT_AS). Worker SHA is checked before/after; evidence includes versions/hashes/native peak committed memory. This selected GEOS fallback is not proven Wagyu/reference equivalence.

GDAL 3.13.3/GEOS 3.14.1 independently reproduce 22,374 components, area 2120.833984375 and WKB SHA `ff631ad4a57b5d018b463691e1fa9d2cd95b9649ebfcf7a694733c33ca7609b5`. The Java test verifies exact normalized geometry. Actual focused run `tokyo-canonical-builtup-native` passes four tiles/eight features in 31.63 seconds, with one native job at roughly 180 MB peak committed memory. Complete canonical/native Tokyo generation and rendering remain unverified.

`Measure-Rbt.ps1` format 2 samples all discovered descendants, including native workers, verifies PID creation times and keeps repair evidence in the run directory. Two-second sampling can miss short workers; mapped/shared pages can double count. Historical format 1 omitted native descendants (none were used in those normal runs). Concurrent development timings do not establish speedup.

## Ordered continuation

- [x] Finish filtered Tokyo all-tile control and full scan; record size/time/memory separately from historical parity. Evidence below.
- [ ] Freeze preparation scripts and launch capacity-approved global base filtering; retain complete-reference/manifest evidence.
- [ ] Finish/verify catalog downloads; implement bounded, resumable global Overture preparation with coverage tests.
- [ ] Resolve planet-scale dam/forest/water dependencies with bounded contexts and region/shard/seam equivalence tests.
- [ ] Investigate repair-only canonical normalization; keep optional until region/zoom controls pass.
- [ ] Broaden RBT zoom/mosaic comparisons, resolve source/name differences and calibrate acceptance budgets.
- [ ] Complete matched benchmarks, full global generation and fresh-machine/release gates.

## 21:10 UTC continuation: verified filtering and raw Overture experiment

Commit `f5b381f` freezes the base preparation work. Global filtering started at 20:50:20 UTC: preparer PID 20360/native Osmium PID 16036, record `test-data/download-logs/base-osm-run.json`. Capacity preflight charged 202,612,825,582 bytes against 261,327,708,160 free, including 30,814,133,742 pending catalog bytes. Filtering is still running; completion/reference checks are not yet established. Do not edit its pinned files while it runs.

Both filtered Tokyo controls now match **all 968 tile bytes**, including feature sequence. The corrected `tokyo-base-controlled-4g` run used a 4 GB heap, took 149.11 seconds, Java peak working set 4,567,384,064 bytes and sampled run-directory peak 2,407,596,046 bytes. Full scan: 14,325,289 features, zero errors, same five explicitly diagnosed source omissions. Reports: `test-output/comparisons/data/tokyo-base-controlled-4g.json`, `test-output/validation/tokyo-base-controlled-4g.json`. Earlier 8 GB control also matches all bytes. These concurrent runs do not establish an end-to-end speedup; native preparation costs are additional. The comparator now avoids redundant path hashing for identical tile bytes while still decoding/validating schema; its three CLI regressions pass.

A new optional source mode reads frozen downloaded Overture GeoParquet directly, avoiding a second geometry dataset. `prepare-overture-inputs.py` creates only a manifest and per-file verification caches: full SHA on first verification, then unchanged size/nanosecond mtime/download-manifest identity permits cache reuse. Locks, catalog/code pins, complete-member checks, safe output locations and atomic publication apply. Interrupted verification can resume from independently verified files. Java checks every file/catalog/manifest at registration and again after generation; this is drift detection, not protection against deliberately restored timestamps. Global scope requires all 512 frozen objects; regional scope must cover requested bounds. It never enables automatic source deletion.

```powershell
.tools\geo\python.exe scripts/prepare-overture-inputs.py --region rotterdam `
  --output test-data/prepared/overture-inputs/rotterdam-v2/manifest.json
# Add these arguments to a fresh normal regional build:
# --buildings-mode=raw --building-area=proj
# --buildings-manifest=test-data/prepared/overture-inputs/rotterdam-v2/manifest.json
# Global preparation defaults to all catalog building objects:
.tools\geo\python.exe scripts/prepare-overture-inputs.py
```

Raw mode remains experimental; prepared sources remain the default. The first raw Rotterdam control found 46 extra boundary features and 17 changed area attributes among roughly three million tile features. Exact geometric intersection with processing bounds now matches the regional DuckDB selection. The SDK includes Java GeographicLib 1.49; tiny double differences near x.5 changed integer rounding. A global library upgrade was avoided: only opt-in raw building areas can use the pinned native PROJ calculation. PROJ C API and DuckDB both use the geodesic polygon accumulator. See the [pinned API](https://github.com/OSGeo/PROJ/blob/9.9.0/src/geodesic.h) and [DuckDB implementation](https://github.com/duckdb/duckdb-spatial/blob/main/src/spatial/modules/proj/proj_module.cpp); the latter moving source is explanatory, while retained fixture oracles identify actual local versions.

`--building-area=proj` uses Java's foreign-function API, one shared read-only WGS84 geodesic object and bounded per-feature native coordinate buffers; no Python subprocess or duplicate global prepared geometries. [Native ABI configuration](../config/native-geodesic-windows.json) pins the Windows x86_64 DLL/header SHA and the exact 408-byte structure. Unsupported platforms/changed binaries fail before use. Two-million-vertex geometry bound; coordinates are validated; arenas close after each feature and library closes after all workers. DLL/header/config drift is checked after generation. Only this Windows ABI has been implemented and tested. Other layers retain their existing area behavior.

All 16 retained near-half cases reproduce DuckDB double values exactly via the native binding, including six-worker concurrency. Current Java suite: **117 passing locally**, including two optional GIS integration tests; without their pinned environments those tests explicitly skip. All eight offline Python tests pass together; 17 Node tests and repository/generated-source checks also pass.

Actual `rotterdam-buildings-raw-proj-4g` completes in 56.12 seconds with Java peak working set 2,281,320,448 bytes and whole scan **896 tiles/3,059,548 features/zero errors**. Its complete control against `rotterdam-buildings-prepared-4g` matches every attribute, ID and canonical path of all 3,059,548 features. **48 tiles still differ in feature sequence; 848/896 tile bytes match.** Thus `--require-sequence` correctly exits 1. Geometry/attribute equivalence is established for this control; rendering-order equivalence remains open. Keep the raw mode optional until broader regions, order/overlap controls and renders are checked. Prepared control generation alone took 22.10 seconds, excluding its source preparation; these are neither isolated nor end-to-end benchmarks.

Continue with full Washington/Tokyo raw-source controls and all-layer renders, diagnose stable polygon ordering, finish catalog verification, then assess global contexts/capacity. The viewer at `http://127.0.0.1:8081` has been restored to normal `stockholm-source-audit-4g`; the original reference remains at port 8080.

At 21:14 UTC the full Washington building control is complete: **all 1,243 tile bytes match**, including feature sequence. Whole scan: 3,052,420 features, zero errors. Download snapshot: 493/535 complete, 262,922,593,401 bytes; sixteen active transfers. Global base filtering remains active with about 24 GB written; complete member checks have not started.

Building-only generation now skips OSM PBF passes, source-exception hashing and river-context hashing, since its sole data source is Overture. The manifest explicitly records `osmPbfSourceRead=false`. The existing PBF argument remains an identified/protected local path; it is not parsed for such builds. `washington-buildings-no-osm-4g` verifies no PBF passes in its logs and all 1,243 tile bytes remain identical. Its 78.71-second concurrent timing is not an isolated speedup measurement. All-layer builds retain their OSM passes and guards.

A monolithic high-zoom planet is still not capacity-approved. Direct reading removes duplicated building input geometry, but feature sorting and final output must coexist. The next storage experiment should use owned tile shards for the independent building layer: aligned ownership at z4, a source halo sufficient for z11 buffer/rounding, exact unique tile ownership at z11-13, and a transactionally resumed combined archive. Prove equality against a same-input unsplit regional run before production. Include a building wholly outside an ownership edge but inside its tile buffer; dateline-wrapped halos, pole limits, overlapping multipart buildings and empty ocean ownership cells are mandatory tests. Whole-MBTiles tile ownership can merge independent building shards, whereas later merging building and other base layers requires decoding/reencoding MVT layers. Avoid creating all 512 full prepared geometry copies, and do not delete original reference/planet assets to obtain space. Dam/forest/water global contexts remain a separate unresolved requirement.

## 21:22 UTC continuation: full regional raw-input verification

Commit `bc07651` contains direct reading/native area and the comparator fast path. The Stockholm building control also matches **all 1,400 tile bytes**, 674,812 features; full scan has zero errors. Washington direct/raw and PBF-skipping controls match all bytes. Rotterdam retains explicitly recorded ordering differences; do not claim source-mode byte equality globally.

`rotterdam-all-raw-proj-4g` enables all 59 processors and passes the entire archive: 1,325 tiles, 5,489,550 features, zero geometry/schema errors or unknown processing failures. Whole control against normal `rotterdam-source-audit-4g` matches every feature ID, exact attribute and canonical path. 1,287/1,325 tile bytes match; **38 tiles have feature-sequence changes**, so `--require-sequence` correctly fails. It used a 4 GB heap, 2,939,342,848-byte Java peak working set and 227.64 seconds with concurrent filtering/downloads; no end-to-end speedup claim.

Five-style render at actual z13, threshold 0.1 excluding antialias differences, has complete viewport coverage and served-PBF identity checks. Differences from RBT are TOPO **0.783285%**, DARK **0.925869%**, LIGHT **0.924513%**, BROWN **0.959269%**, GRAY **0.917223%**. Candidate/reference/difference PNGs were retained and the TOPO candidate/difference inspected. Against the prior normal candidate's five PNGs, the same comparison threshold finds zero changed pixels in four styles and one in DARK. Some raw RGBA values and PNG hashes differ even in reference renders; repeat controls are needed before attributing tiny differences to source order. This is one view, not all changed tiles or accepted parity.

Evidence: `test-output/comparisons/data/rotterdam-all-raw-proj-control.json`, `rotterdam-raw-render-control.json`, `test-output/validation/rotterdam-all-raw-proj-4g.json`, `test-output/comparisons/renders/rotterdam-all-raw-proj-4g-style-z13/report.json`, and matching performance folders. The candidate viewer currently shows the full Rotterdam raw-input candidate for review; reference port 8080 is unchanged. A small center-tile ordering diagnostic measures only approximate bbox-Morton monotonicity (RBT about 71%, candidate 60%); it is insufficient evidence for changing polygon ordering defaults.

Global filtering is still active, about 35 GB written around 21:20 UTC with roughly 210 GB free. Final source hashing/reference validation are pending. The remaining work is still the [phased plan](implementation-plan.md), including catalog completion, global bounded contexts/shards and broader parity checks.

21:23 UTC operating snapshot: 504/535 catalog entries complete (268,389,078,180 bytes), sixteen transfers active; approximately 203 GB free. Global base staging is 39,365,139,136 bytes, still in native `filter` stage with no logged error. Preparer/native PIDs remain 20360/16036. Next: monitor until filter, node/member checks and SHA publication finish without editing pinned preparation files; finish remaining downloads; prepare the global raw Overture manifest only when every frozen object is complete. Then prove owned building-shard/halo equality on a small region before scaling, while resolving global OSM contexts. Code commits are `f5b381f`, `bc07651`; documentation continuation follows `ad8c83d`. All outputs are development candidates and parity flags remain false.
