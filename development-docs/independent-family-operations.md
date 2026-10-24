# Independent OSM layer-family builds

**24 October, Sweden cemetery family is validated:** `test-output/candidates/sweden-cemeteries-v1.mbtiles` is **8,622,080 bytes**, SHA `52a8605cf34c0efc9b578da38c35229e3a3a90897dfef28f5d101915bf46ff43`, **22,693 tiles / 64,537 labels / 64,364 polygon instances**, zero archive errors and processing/SDK losses. Supported family inspection passes. Generation retains the complete **104,186,948-byte global cemetery source** (parent base SHA `51a9ab9c...`) and emits only Swedish processing bounds `9.75,54.5,25.0,69.6`; it does not calculate ranks from a Swedish input crop. Runtime diagnostics include **700,142 global parts / 97,560 properly contained parts**. These are current converter diagnostics, not independent original-ABT expected counts.

The frozen profile is `cc5ed155...`; all eight managed profile options use recorded defaults, including no tiny-polygon experimental adoption. Generation uses **2-GiB heap / four workers / sortedtable+mmap**, measured **78.03 seconds / 2,001,260,544 peak Java working-set bytes**. The whole managed operation runs under an **8-GiB aggregate commit job**, literal kernel peak **2,303,889,408 bytes**, 83.88 seconds including QA. Concurrent building work prevents isolated speed claims. Keep `test-output/independent-families/sweden-cemeteries-v1` and `test-output/country-family-runs/sweden-cemeteries-v1`; their receipts/metrics/code/source pins are authoritative. Actual original cemetery export comparisons and all-five-style country review remain open.

The new **847,747,060-byte Swedish land-cover source** also passes all node/required/ignored member checks: `test-data/extracts/sweden-landcover-v1.osm.pbf`, SHA `0c027f16fbb18adad7cdcf32690197c51ebd6440568f167e1e4f74ade1366916`, parent country SHA `31261590...`. It supplies the whole selected family over that country parent; it is not global spatial closure or generated tiles. Preparation completed in **90.59 seconds** under an 8-GiB aggregate job, literal peak **2,399,711,232 bytes**. The next heavy country land-cover run should use the recorded experimental fidelity settings and [64-GB host budget](host-memory-budget.md) in fresh paths, after implementing/testing the larger aggregate tier; that tier and exact regional control now pass, and the [named Sweden upstream pilot](expanded-windows-memory-operations.md) is running with 24g heap / 32-GiB aggregate cap. Do not silently relax the whole-group geometry limits or count source preparation as successful emission. See the [59-layer country ledger](sweden-layer-validation.md) and [evidence](evidence/sweden-member-completion-20261024.json).


Updated 23 October 2026. This implements part of P9-03/P9-04; the two cemetery layers remain partial until reference/data/render acceptance. Independent family archives are development components, not a complete 59-layer basemap.

The latest preferred output is **global-cemeteries-v3.mbtiles**, after [ABT mapping priority/full-precision rank corrections and fixed reference comparisons](cemetery-reference-assessment.md). The unversioned/v2 artifacts and measurements below remain historical controls, not the latest candidate.

## Complete context before output bounds

RBT [024_cemetery.sql](../vendor/rbt-schema/carto_sql/024_cemetery.sql) dumps polygon parts, ranks every part within its name group, then removes parts properly contained in another cemetery. Unnamed parts share one null-name group. Distant same-name/unnamed parts and parts subsequently hidden by containment still affect the ranks. Cropping input into local shards before this step changes the result.

The implemented approach selects the **entire cemetery family from the complete parent PBF**, retaining every required member/node and all original tags. The existing disk-backed rank/containment implementation then runs once over this complete family. Only tile output is bounded. This produces both cemetery layers independently of roads, water and buildings, avoiding the full 6.88-billion-node base map for this stage. A regional parent supports a same-parent regional control; it is not a claim of global ranks.

The reviewed recipe is [independent-osm-families.json](../config/independent-osm-families.json): `landuse=cemetery`, `amenity=grave_yard`, every `cemetery` key and `memorial=graveyard`. `cemetery` is an ANY-valued mapping, so filtering only familiar values would lose SQL substring cases. The recipe is tied to the exact mapping snapshot and can claim only `cemetery_polygon` and `cemetery_label`. New families require reviewed code/recipes/tests; arbitrary filter lists cannot claim other layers.

## Implemented corrections

- The SQL uses case-insensitive substring matching for `cemetery`/`graveyard`, but case-sensitive exact matching for `grave_yard`, `grave`, `gravesite` and `burial_ground`. The former implementation lowercased every case; `CemeteryRules` now follows the SQL's mixed semantics.
- `OsmMappings.rowWithoutArea` allows classification without assembling geometry for irrelevant polygons. Mapping precedence and tag/column rules are unchanged. Eligible cemeteries still calculate the full projected area before polygon dumping.
- Cemetery containment now binds SQLite store IDs as 64-bit integers. A regression places an inner part at FID 4,294,967,297 and an outer part at FID 1; truncating the inner FID would mistakenly exclude the actual outer candidate.
- Independent input/source/parent selection fingerprints are recorded in the Java build manifest. A source scope for two cemetery layers cannot be used to claim roads or the full basemap.
- ABT's combined YAML is sorted before Imposm reads it. Matching now uses that emitted priority, including `amenity=grave_yard` before `landuse=cemetery`; inclusion-only extraction filters remain unchanged.
- SQL ranks use double-precision area even when exported Float32 areas tie. The private rank area is removed before emission; equal-area and false-Float32-tie regressions pass.

## Native preparation and guarded generation

`scripts/prepare-independent-osm.py` verifies the parent SHA/provenance, fixed family recipe and mapping snapshot, budgets output plus member-check scratch and concurrent jobs, runs native filtering, checks node and area/waterway members, hashes output and publishes a scoped receipt. Required and ignored area members must both be complete. Completed data/pending-receipt recovery and regeneration of missing identical sidecars are supported. Corrupted or changed source/recipe outputs reject reuse.

`scripts/build-independent-family.py` freezes a packaged profile, validates the exact complete-family input/parent/recipe, freezes script/config/source receipts, runs measured generation and a complete archive scan, rechecks identities, and writes `.family.json`. Its status `validated-family-development` means structural/provenance checks passed; `parityAccepted` remains false. Default generation budget is 2 GiB heap/four workers, 2 GiB output, 8 GiB scratch, 64 GiB free reserve plus 80 GiB charged for the simultaneous building job. Recalculate these before launch; do not confuse reserve space with already resident source files.

The shared `lib/owned_process.py` guards the newly created child tree and stops it on failure/interruption. It never kills a PID solely from a state file. State writes are atomic; even a failed initial state write triggers owned-child cleanup. Tests actually stop a child/grandchild and verify the unrelated test parent survives. Work/output locks and recorded live-child checks prevent duplicate writers. A generation failure preserves evidence and prevents a successful family receipt. Unreceipted/different candidate output is not silently reused: diagnose it and choose a fresh output/work pair. Already validated matching receipts can be reused after all bound archive/evidence hashes pass.

Do not edit a running job's pinned scripts/config/source receipts or frozen jar. Original planet/reference/terrain and input archives are never cleanup targets. Some path guards currently require the checkout's `test-output`/`test-data/extracts`; review them before routing future jobs onto the anticipated additional volume. The active building job retains its own frozen paths/budgets.

## Reproduction

Run from the checkout root after a successful build/checks. Replace `FRESH` for a new run. Parent and family input must be finalized; starting a background process is not completion.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-IndependentSource.ps1 `
  -Family cemeteries -InputFile test-data/extracts/global-base.osm.pbf `
  -Output test-data/extracts/FRESH-cemeteries.osm.pbf `
  -WorkDirectory test-output/extraction/FRESH-cemeteries `
  -MaximumOutputGiB 2 -MaximumContextGiB 1 `
  -ReserveFreeGiB 64 -AdditionalReservedGiB 80

# Wait for the source receipt and both member reports to be complete.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-IndependentFamily.ps1 `
  -Family cemeteries -InputFile test-data/extracts/FRESH-cemeteries.osm.pbf `
  -Output test-output/candidates/FRESH-cemeteries.mbtiles `
  -WorkDirectory test-output/independent-families/FRESH-cemeteries `
  -ExpectedParentSha256 51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e `
  -Heap 2g -Threads 4 -MaximumOutputGiB 2 -MaximumScratchGiB 8 `
  -ReserveFreeGiB 64 -AdditionalReservedGiB 80
```

The expected parent hash above identifies the current complete base input; replace it deliberately when updating the planet. Source/build manager records are `test-data/download-logs/independent-osm-cemeteries-run.json` and `independent-family-cemeteries-run.json`. Their logs and `work/native-run.json` identify actual stages/PIDs. Observe the same live handle rather than restarting on a timeout. Successful generation requires the archive **and** `.build.json`, `.family.json`, full validation, metrics and frozen artifact evidence.

## Verified controls and global output

All controls use profile `637ef57ace0f42ed20231f24a59e0cfc21efaf84323d1a5a6510f9f36564ee17`, 2 GiB heap/four workers, zooms 9-13.

- Stockholm: native family input versus the complete original 80,672,793-byte parent produces **all 417 tile bytes identically**, with matching IDs, exact attributes, geometry and feature sequence. Both full archives pass (2,165 tile-features, zero errors). Reports: `test-output/comparisons/data/stockholm-cemetery-filter-control-v1.json`, `validation/stockholm-cemetery-full-control-v1.json` and `independent-families/stockholm-cemeteries-v1/archive.validation.json`.
- Global selected input: `test-data/extracts/global-cemeteries.osm.pbf`, **104,186,948 bytes**, SHA `4ac3efd8a9b12229a79a3f70b7bb3d8b81355b39ec8be6a840d86cab64e79813`, from complete parent SHA `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`. All node/member checks pass; 864,049 ways and 18,794 area relations are retained, with zero missing required/ignored members.
- Global archive: `test-output/candidates/global-cemeteries.mbtiles`, **414,978,048 bytes**, SHA `71df4741b0de63d4a3ea947f1c820e1b4e16a5fcada5ba575828ddf384412609`. The complete scan passes **925,317 tiles / 7,625,086 tile-features** (3,783,937 label and 3,841,149 polygon tile-features), zero errors. There are **700,644 emitted parts / 101,104 properly contained parts**. Generation has zero processing failures, zero SDK losses, no reviewed omissions and no partial-ring diagnostics.
- Generation took **73.660189 seconds**, Java peak working set **2,793,250,816 bytes**, sampled run-directory peak **1,369,552,789 bytes**. Full archive validation was about 17 seconds; native preparation took about seven minutes including hashing/filtering/reference checks. Inputs, final output and other jobs are additional. Building generation ran concurrently; these are development measurements, not isolated/end-to-end RBT speedup claims. Exact measurements: `test-output/performance/ifamily_cemeteries_f85f05a77a1c/metrics.json`; receipt and complete QA: `.mbtiles.family.json` and `test-output/independent-families/global-cemeteries/archive.validation.json`.

Tests also cover null-name groups, equal-area ties and rank gaps caused by contained parts, mixed SQL case semantics, missing input/mapping scope, complete outer/inner members, cache/publication recovery, insufficient capacity and archive/source corruption. Neither a passing complete scan nor global rank computation establishes final RBT geometry/visual parity.

## Remaining work

- [x] Implement and test exact cemetery eligibility, 64-bit containment IDs and global-context rank behavior.
- [x] Prove whole-parent/filtered-family Stockholm equality, including feature sequence and complete QA.
- [x] Prepare complete global cemetery input and generate/validate both global cemetery layers on the current machine.
- [ ] Finish [fixed stratified reference comparisons](cemetery-reference-assessment.md): 250 location/zoom samples now execute across z9–13 and exposed/corrected mapping priority. Source-date/rank, polygon reduction and targeted cemetery-render diagnosis remain open.
- [x] Implement [disjoint family assembly](family-assembly-operations.md): the actual global-cemetery/Stockholm-building control proves overlap handling, complete opaque payload conservation, duplicate-layer rejection, source provenance and final full-archive QA. Full global-building composition remains pending its managed run.
- [ ] Incorporate the complete building family when its managed planet run finishes; finish the remaining 56 non-cemetery/non-building layers and full-basemap gates.
