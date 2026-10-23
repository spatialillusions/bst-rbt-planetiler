# Complete land-cover family and global context work

Started 23 October 2026 after the hardware upgrade. Related tasks: P5, P6-04 and P9-03/P9-04 in the [implementation plan](implementation-plan.md). This stage supplies `landcover_polygon` and `landcover_label` from the complete selected parent. It preserves the SQL cascade, per-cell dissolve and cross-cell reconciliation; it does not make independent source crops or replace union-derived area predicates with original-feature areas.

## Implemented source and publication scope

[independent-osm-families.json](../config/independent-osm-families.json) now includes the reviewed `landcover` family at zooms 4–13. [prepare-independent-osm.py](../scripts/prepare-independent-osm.py) derives **every inclusion filter** from `landcover_polygon` in the SHA-pinned [area rules](../config/osm-area-rules.json). This retains uncommon mapping keys such as `boundary`, `geological`, `crop` and `landform`, as well as the usual `natural`/`landuse` and `wetland`. Deriving the inclusion superset does not change sorted mapping priority or later SQL eligibility. Non-output classifications can still be retained as harmless input supersets.

Native Osmium retains complete relation members and node locations. Preparation checks nodes, required/ignored area members and required waterway members, hashes the output, and records complete-parent context. A regional parent supports only a regional control; the complete filtered planet is required for a global family. No separate copy of all prepared WKB geometries is required before generation.

The existing guarded family runner freezes its profile and code/config/source evidence, measures generation, enforces output/scratch/free-space budgets and requires zero processing/SDK failures plus full archive QA before writing `.family.json`. Its zoom range now comes from the reviewed recipe (cemeteries retain 9–13). The layer assembly gate accepts only the exact land-cover pair for a land-cover receipt; relabelling it as cemeteries or claiming extra layers rejects the archive. Existing cemetery publication evidence remains valid.

The new launcher family option chooses distinct land-cover source/work/output default paths. **Set capacity budgets explicitly:** the small cemetery defaults are not a global land-cover capacity estimate.

## Verification sequence

- [x] Recipe tests derive all mapping values exactly and reject altered table, layer scope, context scope or output zooms.
- [x] Native synthetic filtering retains every pinned mapping value, an entire outer/inner relation and untagged dependency ways, while excluding an unrelated road. Both member counters remain zero.
- [x] Publication proof tests accept the complete land-cover pair and reject a different claimed family.
- [x] All 38 Python tests pass, including all prior source/lifecycle/assembly/relocation checks (`test-output/landcover-family-python-suite.log`).
- [x] Prepare real Stockholm input and verify its source receipt/reference checks.
- [x] Generate the two layers from that selected input and separately from the same complete Stockholm parent, using the same frozen profile/bounds/zooms and complete QA.
- [x] Compare **every tile**, exact attributes, canonical coordinates, IDs and feature sequence: all 1,843 compressed tile blobs are byte-identical. Both complete scans pass 178,387 features and zero errors.
- [ ] Prepare the complete global family input and measure its node/way/relation counts and size.
- [ ] Calculate node map, SQLite context, feature sort, output, simultaneous-job and free-space budgets from actual counts; generate the complete family with failure diagnostics retained.
- [ ] Handle any oversized union groups without cropping away context, dropping members, or changing cascade area eligibility. Prove the chosen strategy against unsplit regional/independent geometry controls.
- [ ] Validate the entire global archive; compare stratified global data and all five actual styles against RBT.
- [ ] Assemble with other completed families and retain payload conservation/full QA. Final parity and performance gates remain open.

## Regional commands

Use fresh paths for reruns; preserve failed jobs. The first control source is `test-data/extracts/stockholm-landcover-v1.osm.pbf`, with work `test-output/extraction/stockholm-landcover-v1`.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-IndependentSource.ps1 `
  -Family landcover -InputFile test-data/extracts/stockholm.osm.pbf `
  -Output test-data/extracts/stockholm-landcover-v1.osm.pbf `
  -WorkDirectory test-output/extraction/stockholm-landcover-v1 `
  -MaximumOutputGiB 1 -MaximumContextGiB 1 -ReserveFreeGiB 64 -AdditionalReservedGiB 80

# After the complete source receipt and reference checks:
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-IndependentFamily.ps1 `
  -Family landcover -InputFile test-data/extracts/stockholm-landcover-v1.osm.pbf `
  -Output test-output/candidates/stockholm-landcover-v1.mbtiles `
  -WorkDirectory test-output/independent-families/stockholm-landcover-v1 `
  -ExpectedParentSha256 6ba1c36436677eb268a62bae401502c6bf27a663bcd7bb4a6a17bd3e943fce18 `
  -Bounds '17.4,58.9,18.9,59.8' -Heap 2g -Threads 4 `
  -MaximumOutputGiB 2 -MaximumScratchGiB 8 -ReserveFreeGiB 64 -AdditionalReservedGiB 80
```

For the full-parent comparison, set `RBT_PROFILE_ARTIFACT` to that family's `frozen-profile.jar` and `RBT_HEAP=2g`, then invoke `Measure-Rbt.ps1` with `--layers=landcover_polygon,landcover_label`, the original `stockholm.osm.pbf`, the same bounds, `--minzoom=4 --maxzoom=13 --threads=4` and fresh output/run paths. Validate using that frozen jar's `ValidateArchive`. Run `compare-generated-archives.mjs --reference FULL_PARENT --candidate FILTERED --require-sequence --output REPORT.json`; a nonzero exit or `canonicalEquivalent=false` requires diagnosis.

## Global preparation and current limits

The complete base input is `test-data/extracts/global-base.osm.pbf`, SHA `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`. A proposed preparation budget is 32 GiB output plus 8 GiB member database (charged twice for database/sort), 64 GiB free reserve and 80 GiB additional simultaneous-job headroom. Verify actual free space and live building use before launching. The preparer enforces these limits and retains failures; these numbers are not measurements of final global requirements.

The current emitting code keeps a disk-backed cascade, unions whole polygons assigned to 100 km cells and reconciles intersecting cross-cell components. Its default record limit is 100 million; its dense component array uses four bytes per record. Both cell and cross-cell union input limits are two million vertices. The bounded neighbour geometry cache holds at most one million coordinates. Raising RAM alone does not establish that every global group fits, and merely raising vertex limits is not a demonstrated partition strategy.

The corrected Rotterdam full profile passes QA, but its context stage spends 4m54s in joins and a retained thread snapshot identifies JTS `DeferredLandcover.cellUnion`. Keep this performance/geometry evidence while adding instrumentation or a bounded native/partitioned union path. PostGIS uses GEOS fixed-precision unions at 0.001 metres; existing JTS results, source `MakeValid` behavior, simplification and tiny-polygon tile reduction still require independent numerical/geometry controls. See [pre-global assessment](pre-global-porting-assessment.md) and [regional evidence](cemetery-reference-assessment.md).

Do not edit an active preparer's or family's pinned files. Read `test-data/download-logs/independent-osm-landcover-run.json` / `independent-family-landcover-run.json` and their stage records, then verify actual process identity before restarting or stopping. Existing global building pins and frozen profile remain unchanged.

## Actual control evidence and active global preparation

Code checkpoint `df812f4`. Stockholm preparation reduces the 80,672,793-byte complete parent to **13,636,782 bytes**, SHA `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`. All node checks pass; 70,306 ways / 3,170 area relations retain 16,977 required member references, with zero missing required or ignored members.

The selected-input candidate is **12,763,136 bytes**, SHA `47335cf9462a6486c4e1cc46582518d608b0e1ee375840b5f76d81d31ff072f8`. Both builds use frozen profile `747bbfc2c00c06d7cc2bfcdcd99a6bec7c52d71c0d0c97e1d5f708f3766efec5`, 2 GiB heap / four workers, identical regional bounds and zooms 4–13. Both full scans pass **1,843 tiles / 178,387 features** (7,300 label / 171,087 polygon tile-features), zero errors, zero processing/SDK losses, no diagnosed omissions and no partial-ring cases. Every stored tile byte and feature sequence agrees. The selected context includes 23,437 source rows and cross-cell reconciliation at each populated cascade level; this is a real union/context control, not only an isolated-feature fixture.

Evidence: `test-output/comparisons/data/stockholm-landcover-filter-control-v1.json`, `test-output/independent-families/stockholm-landcover-v1/archive.validation.json`, `test-output/validation/stockholm-landcover-parent-v1.json`, both candidate build manifests and the selected candidate's `.family.json`. Selected generation is 236.86 seconds, 2,035,589,120 peak Java working-set bytes and 761,677,963 sampled run-directory bytes. This overlaps other jobs/disk activity and does not prove filtering speedup or global capacity.

Complete-planet preparation started at **2026-10-23T09:48:35.5561174Z**, manager PID **18972**, using the full base input and the proposed 32/8/64/80 GiB budgets above. Output: `test-data/extracts/global-landcover-v1.osm.pbf`; work: `test-output/extraction/global-landcover-v1`. The manager log is `test-data/download-logs/independent-osm-landcover-20261023T094835Z.log` plus `.errors.log`. Initial hashing of the entire 65.6 GB parent can be quiet; verify the actual same process/creation time before treating it as stopped. Native stage records appear after that hash/identity gate. Actual free D: space at this later checkpoint is about **2.32 TB**, still sufficient for the stated budgets; earlier 3.22 TB figures are initial inventory snapshots.

A separate read-only process-tree sampler is running (`test-output/measure-landcover-source.ps1`); it writes `global-landcover-source-measurement.json` on preparer exit. Inspect its limitations, identity records and source publication status before using measurements. Full preparation elapsed time should use the manager launch time through source-receipt completion; the source receipt's own start field is set later, after hashing/preflight. The sampler starts after launch, so early peaks can be missing.

A mixed-coverage layer assembly control is active: global cemetery v3 plus this Stockholm land-cover family, output `cemeteries-stockholm-landcover-control-v1.mbtiles`, work under `test-output/family-assemblies/cemeteries-stockholm-landcover-control-v1`. Wait for wire-payload conservation, complete archive QA and the final matching `.merge.json` before accepting it. Land cover remains regional in that control even though the union of archive bounds is global.

**Terminal assembly update:** this control is now published with a matching receipt and a separately rechecked archive SHA. It is **510,377,984 bytes**, SHA `91af51f8c2248f7edbc3e019995982eddd2cfa0a0535238e29f29d61caa57363`. Full QA passes **926,546 tiles / 7,797,822 features / zero errors**. All 445 overlaps preserve each complete encoded layer payload; 926,101 single-source compressed tile blobs are copied unchanged. All four coordinate-framed layer-payload hashes and feature counts agree. `progress.json` is complete and the owned process exited zero. Source coverage remains global cemeteries plus regional Stockholm land cover, not a complete global four-layer basemap.
