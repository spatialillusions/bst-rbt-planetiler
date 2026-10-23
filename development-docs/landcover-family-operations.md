# Complete land-cover family and global context work

**User-requested overnight pause, 23 October:** [sleep/resume checkpoint](evening-sleep-checkpoint-20261023.md). The building coordinator is stopped at **749/1,024 committed owners**; owner `z5_x23_y13` is allowed to finish before automatic sleep and final safety checks. The final local pause receipt/helper status is authoritative; sleep/check completion is not yet claimed here. All new development work is stopped. [Complete regional ABT comparison](regional-landcover-oracle-operations.md) now runs under aggregate cgroup limits and exposes remaining polygon/label mismatches; **65 Python tests pass**. No regional/global fidelity acceptance or performance advantage is claimed.

23 October, managed options verified: [managed land-cover operations](managed-landcover-mode-operations.md) now forwards and signs the seven experimental settings, pins their helpers/native runtime and rejects ignored or unrecorded settings. Actual managed/direct output preserves every **29 small-control tile blob**; unchanged cache reuse passes and changed point grid rejects without altering the archive. Managed defaults preserve all **1,843 Stockholm tile blobs / 178,387 features**, with complete QA and zero source/processing/SDK losses. **63 Python tests** pass; Java/Node remain at their verified **191/39** passes. Defaults are unchanged. Full regional original-ABT/context, visual acceptance, aggregate resources, default adoption and global gates remain open. [Evidence](evidence/managed-landcover-modes-20261023.json).

23 October later checkpoint: the global ordinary attempt has completed source pass two and is live in deferred joins, with 54 unresolved area-assembly failures. [Complete source audit and VW controls](landcover-simplification-and-source-audit.md) records independent raw-subgraph evidence, two frozen ambiguous fixtures and an optional simplification optimization that preserves every Stockholm/Tokyo control byte. Source review, union capacity and final family acceptance remain open. Default JTS and active launch pins are unchanged; verify current process identity before acting.

Started 23 October 2026 after the hardware upgrade. Related tasks: P5, P6-04 and P9-03/P9-04 in the [implementation plan](implementation-plan.md). This stage supplies `landcover_polygon` and `landcover_label` from the complete selected parent. It preserves the SQL cascade, per-cell dissolve and cross-cell reconciliation; it does not make independent source crops or replace union-derived area predicates with original-feature areas.

**Latest update:** complete global source preparation is terminal/verified, and a guarded ordinary-JTS global family build is running. See [global source/launch evidence](evidence/global-landcover-source-20261023.json) and the commands below. A separate [whole-group native GEOS kernel](native-landcover-union-operations.md) now reproduces all six independent kernel controls; it remains optional and is not enabled in the global attempt. This supersedes earlier active-preparation snapshots later in this document.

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
- [x] Prepare the complete global family input and measure its node/way/relation counts and size; all node/member checks pass.
- [x] Calculate actual-count node-map estimate and explicit scratch/output/concurrent/free-space caps; start the guarded complete family attempt.
- [ ] Finish complete-family generation within its caps, retaining and resolving any failure diagnostics. Launch/preflight do not prove final capacity.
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

### Terminal global source and first complete family attempt

`test-data/extracts/global-landcover-v1.osm.pbf` is complete: **14,710,727,881 bytes**, SHA `cfeb4fffefaa4b3b7903e653068b38ee2596e50a8f62ae97379c82231ef79d94`, from the complete base parent SHA below. It contains **2,125,037,163 nodes / 82,170,603 ways / 4,525,661 relations**. Node checks report zero missing references. The member checker covers 4,525,177 area relations and 29,024,212 required way members, with zero missing required/ignored members; required waterway checks also pass. Checker scratch is 1,464,426,496 bytes, below its 8 GiB database cap. The source receipt completed **10:42:26 UTC**; preparer 18972 and checker 23500 are terminal, not live handles to restart.

Including the initial parent hash, preparation runs from the manager's 09:48:35 UTC launch through that receipt (about 53m51s). The monitor's sampled aggregate working-set peak is 2,431,979,520 bytes; observed Osmium lifetime peak is 2,484,252,672 bytes. Different sampling scopes explain why the lifetime peak exceeds the sampled aggregate. Concurrent building/I/O and the delayed monitor start prevent isolated benchmark claims.

The guarded family runner now accepts `--nodemap-type sparsearray|sortedtable`; its PowerShell launcher exposes `-NodeMapType`. Existing callers default to `sparsearray`. The selected type is signature-pinned, and both choices use mapped storage explicitly. For this filtered planet, sorted storage has a predictable **25,500,445,956-byte** node payload (12 bytes per stored node). The pinned SDK uses four-byte `SmallLongs` keys and eight-byte values, plus a separate heap index by ID/256; file segments/indexes/other stores are additional. Sparse storage's skipped-ID padding can differ with the subset's node density. The complete real Stockholm sorted/sparse control is byte-identical, including the entire archive SHA.

First global attempt: manager **20768**, launched **2026-10-23T10:58:34.0596031Z**, source above, output `test-output/candidates/global-landcover-v1.mbtiles`, work `test-output/independent-families/global-landcover-v1`. It freezes profile `4694bb716297910b89d425b8f8e3507acef3b2e05fd7922310e4019d69320daa`, uses **8 GiB heap / eight workers / sortedtable+mmap**, world bounds and zooms 4–13. Its ordinary JTS kernel keeps the two-million-vertex cell/cross-cell cap and rejects unreviewed losses. No experimental partition/native kernel is enabled. These caps can expose a genuine global rejecting group; do not raise them or crop source merely to obtain an archive.

Budgets are **48 GiB output / 112 GiB scratch / 64 GiB free reserve / 80 GiB simultaneous-building headroom**. Preflight requires 326,417,514,496 free bytes and records 2,303,063,887,872 available. These are operational ceilings, not proven final-size estimates. Actual launch assessment, capacity, source receipt and frozen-profile identities are in the evidence JSON. The measured run is `test-output/performance/ifamily_landcover_855107ee6f3d`; source rehash/identity checks precede generation. The actual Java logs confirm sorted mapped nodes and completed all 2.125 billion nodes in pass one, then began pass two. This does not prove completion of way/relation processing or unions.

```powershell
# The existing run is active: inspect it; do not launch this again into the same work/output.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-IndependentFamily.ps1 `
  -Family landcover -InputFile test-data/extracts/global-landcover-v1.osm.pbf `
  -Output test-output/candidates/global-landcover-v1.mbtiles `
  -WorkDirectory test-output/independent-families/global-landcover-v1 `
  -ExpectedParentSha256 51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e `
  -Bounds world -Heap 8g -Threads 8 -NodeMapType sortedtable `
  -MaximumOutputGiB 48 -MaximumScratchGiB 112 -ReserveFreeGiB 64 -AdditionalReservedGiB 80
```

Inspect `test-data/download-logs/independent-family-landcover-run.json`, the actual process creation time/command, work `native-run.json` and `capacity.json`, and the corresponding timestamped logs. While live, do not edit this runner, `owned_process.py`, its imported source/preflight helpers, `Run-Rbt.ps1`, `Measure-Rbt.ps1`, toolchain/config/source manifests, frozen jar or SDK pins. New Java source/docs can change independently because the active jar is frozen. On terminal failure, retain the complete failed database/diagnostics before choosing a fresh attempt. Only successful complete QA and a matching `.family.json` can publish this family.

The complete base input is `test-data/extracts/global-base.osm.pbf`, SHA `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`. A proposed preparation budget is 32 GiB output plus 8 GiB member database (charged twice for database/sort), 64 GiB free reserve and 80 GiB additional simultaneous-job headroom. Verify actual free space and live building use before launching. The preparer enforces these limits and retains failures; these numbers are not measurements of final global requirements.

The current emitting code keeps a disk-backed cascade, unions whole polygons assigned to 100 km cells and reconciles intersecting cross-cell components. Its default record limit is 100 million; its dense component array uses four bytes per record. Both cell and cross-cell union input limits are two million vertices. The bounded neighbour geometry cache holds at most one million coordinates. Raising RAM alone does not establish that every global group fits, and merely raising vertex limits is not a demonstrated partition strategy.

The corrected Rotterdam full profile passes QA, but its context stage spends 4m54s in joins and a retained thread snapshot identifies JTS `DeferredLandcover.cellUnion`. Keep this performance/geometry evidence while adding instrumentation or a bounded native/partitioned union path. PostGIS uses GEOS fixed-precision unions at 0.001 metres; existing JTS results, source `MakeValid` behavior, simplification and tiny-polygon tile reduction still require independent numerical/geometry controls. See [pre-global assessment](pre-global-porting-assessment.md) and [regional evidence](cemetery-reference-assessment.md).

### Bounded union of separate woods within an oversized cell

Implemented experimentally in [LandcoverCellPartition.java](../src/main/java/org/releasablebasemaptiles/rbt/geometry/LandcoverCellPartition.java), called by [DeferredLandcover.java](../src/main/java/org/releasablebasemaptiles/rbt/geometry/DeferredLandcover.java). **Default off:** enable only for a diagnostic run with `--landcover-cell-partition=true`. `RbtMain` records the option in the build manifest; the ordinary three-argument profile API and guarded family launcher retain the original rejecting limit. Real controls below found grouping differences, so the global family must not adopt this experiment without further geometry acceptance.

Ordinary cells remain on the existing union path. When accumulated input exceeds the vertex budget and the experiment is enabled, release that in-memory list and re-read the **entire same cell, dissolve key and eligible cascade level** from SQLite. Whole geometries retain their original coordinates until the existing fixed-precision union; do not pre-snap inputs or clip them into smaller source windows. Using the same kernel/grid is not sufficient to guarantee identical output when the union tree changes.

The fallback builds conservative envelope components using the existing RTree, expanding query bounds by two millimetres to include possible grid-rounding contact. The RTree's outward bounds can add harmless extra candidates. False positives can make a component exceed its budget; they must never be removed merely to force a run to pass. Only spatially separate envelope components use separate union calls. The same JTS `UnaryUnionNG` / 1 mm precision-reduction kernel processes every component. SQL area eligibility, simplification, whole-source cascade, subclass/leaf grouping, cross-cell reconciliation and emitted attributes remain in the existing code path.

Membership/root tables live in the guarded join database on the work drive. Database FIDs remain 64-bit; each selected cell receives dense component IDs and a four-byte-per-record connectivity array. Each union input retains the existing vertex cap; source/component record limits and cross-cell cluster limits remain enforced. An oversized envelope component rejects with zoom, cell, dissolve key, component root and limit in the diagnostic. Raw source rows remain available in the retained failed work database. There is no publication on generation failure. Bounding-box connectivity is conservative, so this is **partial capacity work**: an oversized connected forest, an envelope false positive, or a large cross-cell cluster can still reject a global run.

Each cascade-level diagnostic now records `cellGroups`, `maximumCellInputVertices`, `partitionedCells`, `partitionedCellComponents`, `partitionedCellVertices`, `maximumCellComponentVertices`, `cellEnvelopeAdjacencyPairs` and `cellComponentIndexBytes`, in addition to existing source/result/cross-cell counters. The component-vertex maximum covers fallback components only; zero means no fallback ran. Component-index bytes are a sampled algorithm allocation formula, not total process memory. Use the existing measured job wrapper for process/scratch totals.

Verification and remaining handover work:

- [x] Separate overlapping groups have literal expected polygon coverage, area and valid millimetre-aligned output.
- [x] A sub-millimetre gap that closes on the grid stays in one component; an inadequate union limit still rejects it.
- [x] Hole/island geometry survives, unrelated families/classes/cells/ineligible levels stay excluded, sparse FIDs above 2^32 work, and the membership record limit rejects excess input.
- [x] A forced small-budget profile matches the ordinary profile through zooms 4–13 and still reconciles across a 100 km boundary; original labels and attributes survive.
- [x] Final guarded Java suite: **147 tests, zero failures/errors/skips** (`test-output/landcover-partition-guarded-final-tests.log`), including rejection through the default API. Earlier 146-test and focused checks preceded the default-off guard.
- [x] Complete real Stockholm ordinary-budget and forced-budget all-tile controls against the previous frozen output. Full QA and normal-path byte identity pass; the forced-path equivalence gate fails and is retained below.
- [x] Replay six complete original cell inputs and compare both JTS strategies with independent GEOS 3.14.1 fixed-precision union. Preserve exact input/output hashes in [kernel evidence](evidence/landcover-cell-kernel-control-20261023.json).
- [ ] Resolve the observed union-grouping/topology/area differences before enabling this optimization in ordinary or global family builds.
- [ ] Exercise a real dense regional fixture and compare the geometry to the actual pinned ABT/PostGIS oracle when WSL is available; see [oracle plan](abt-oracle-and-upstream-regression-plan.md).
- [ ] Measure complete global cell/component distributions and any rejecting connected or cross-cell groups before claiming planet capacity or changing budgets.

The final frozen control artifact is `561f043832e4d0f6b0bcdd4d4a1eba1ff157d34ab568eef2cd918044ef0f7a34`, retained under `test-output/landcover-partition-control-v2/frozen-profile.jar`. Both real runs use the same 13,636,782-byte selected Stockholm input, bounds, zooms 4–13, 2 GiB heap and four workers. **Ordinary/default-off** `stockholm-landcover-partition-default-v2.mbtiles` is byte-identical as an entire archive to the earlier accepted input-filter control: 12,763,136 bytes, SHA `47335cf9462a6486c4e1cc46582518d608b0e1ee375840b5f76d81d31ff072f8`, all 1,843 tiles / 178,387 features, zero QA/processing/SDK errors and no order changes.

**Forced experiment, 50,000 vertices:** `stockholm-landcover-partition-forced-v2.mbtiles`, also 12,763,136 bytes, SHA `3e886ec83069779cbf6bf806393644c203f7a473830343564a7e0fefa7bebbed`. It has 1,843 tiles / 178,382 features and passes complete QA with zero processing/SDK failures, but only 1,546 tile blobs are identical. Labels all agree (7,300); polygons have 11 unmatched previous and six unmatched experimental tile-features across six tiles, with six sequence-change tiles. Other changed bytes still compare canonically. This is a **rejected equivalence control**, not a validated replacement. The earlier pre-flag experimental artifact/output gives all 1,843 identical tile blobs against this final flagged run, proving that isolating the option did not change the experimental algorithm.

At z13, six cells totaling 574,328 input vertices become 7,497 envelope components. The largest original cell has 185,799 vertices; the largest fallback component has 8,586 vertices and the largest dense cell index is 18,800 bytes. At z12, one 75,411-vertex cell becomes 1,578 components (maximum 2,887 vertices). A visible data example at 12/2254/1208 changes two `forest` features with area attributes 8,998 and 201,774 into one with area 210,772. Both outputs are structurally valid; merging can still affect area-based styling/filtering.

The six z13 replays reproduce differences **before tile rendering**. Both JTS paths are valid, but one `wood` cell changes 3,092 polygon parts to 3,091, with additional millimetre vertex/area differences in other cells. `GEOSUnaryUnionPrec_r` at 0.001 metres agrees exactly with the ordinary JTS output for one cell, while neither JTS strategy exactly matches GEOS for the other five. The symmetric-difference areas range from zero to about 0.2065 square metres; these small values do not establish semantic equivalence. GEOS still produces 3,092 parts for that changed `wood` cell. These are kernel controls on **converter-prepared** geometries, not real ABT/Imposm/PostGIS pipeline verification.

Reports: `test-output/comparisons/data/stockholm-landcover-partition-{default,forced}-v2.json`, `stockholm-landcover-partition-flag-control-v2.json`, matching complete validation/build manifests and `test-output/landcover-cell-geos-control-v2.json`. Exact eligible source captures contain 23,017 z13 and 18,926 z12 rows. The earlier `capture-v1` files caught incomplete 10,000-row transaction snapshots and are explicitly excluded. The evidence JSON lists complete capture/cell/replay hashes and raw locations. For WSL oracle work, independently import the same original PBF and compare actual ABT intermediate geometries rather than treating these converter-prepared captures as the shared source truth.

Measured final generation is 46.25 seconds ordinary / 38.19 seconds forced, with 1,928,179,712 / 1,920,921,600 peak Java working-set bytes and 761,656,873 sampled run-directory bytes each. The concurrent building/source jobs and warmed caches make this **non-benchmark development evidence**. No speedup or accepted numerical tolerance is claimed.

Do not edit an active preparer's or family's pinned files. Read `test-data/download-logs/independent-osm-landcover-run.json` / `independent-family-landcover-run.json` and their stage records, then verify actual process identity before restarting or stopping. Existing global building pins and frozen profile remain unchanged.

## Actual control evidence and active global preparation

Code checkpoint `df812f4`. Stockholm preparation reduces the 80,672,793-byte complete parent to **13,636,782 bytes**, SHA `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`. All node checks pass; 70,306 ways / 3,170 area relations retain 16,977 required member references, with zero missing required or ignored members.

The selected-input candidate is **12,763,136 bytes**, SHA `47335cf9462a6486c4e1cc46582518d608b0e1ee375840b5f76d81d31ff072f8`. Both builds use frozen profile `747bbfc2c00c06d7cc2bfcdcd99a6bec7c52d71c0d0c97e1d5f708f3766efec5`, 2 GiB heap / four workers, identical regional bounds and zooms 4–13. Both full scans pass **1,843 tiles / 178,387 features** (7,300 label / 171,087 polygon tile-features), zero errors, zero processing/SDK losses, no diagnosed omissions and no partial-ring cases. Every stored tile byte and feature sequence agrees. The selected context includes 23,437 source rows and cross-cell reconciliation at each populated cascade level; this is a real union/context control, not only an isolated-feature fixture.

Evidence: `test-output/comparisons/data/stockholm-landcover-filter-control-v1.json`, `test-output/independent-families/stockholm-landcover-v1/archive.validation.json`, `test-output/validation/stockholm-landcover-parent-v1.json`, both candidate build manifests and the selected candidate's `.family.json`. Selected generation is 236.86 seconds, 2,035,589,120 peak Java working-set bytes and 761,677,963 sampled run-directory bytes. This overlaps other jobs/disk activity and does not prove filtering speedup or global capacity.

Complete-planet preparation started at **2026-10-23T09:48:35.5561174Z**, manager PID **18972**, using the full base input and the proposed 32/8/64/80 GiB budgets above. Output: `test-data/extracts/global-landcover-v1.osm.pbf`; work: `test-output/extraction/global-landcover-v1`. The manager log is `test-data/download-logs/independent-osm-landcover-20261023T094835Z.log` plus `.errors.log`. Initial hashing of the entire 65.6 GB parent can be quiet; verify the actual same process/creation time before treating it as stopped. Native stage records appear after that hash/identity gate. Actual free D: space at this later checkpoint is about **2.32 TB**, still sufficient for the stated budgets; earlier 3.22 TB figures are initial inventory snapshots.

A separate read-only process-tree sampler is running (`test-output/measure-landcover-source.ps1`); it writes `global-landcover-source-measurement.json` on preparer exit. Inspect its limitations, identity records and source publication status before using measurements. Full preparation elapsed time should use the manager launch time through source-receipt completion; the source receipt's own start field is set later, after hashing/preflight. The sampler starts after launch, so early peaks can be missing.

A mixed-coverage layer assembly control is active: global cemetery v3 plus this Stockholm land-cover family, output `cemeteries-stockholm-landcover-control-v1.mbtiles`, work under `test-output/family-assemblies/cemeteries-stockholm-landcover-control-v1`. Wait for wire-payload conservation, complete archive QA and the final matching `.merge.json` before accepting it. Land cover remains regional in that control even though the union of archive bounds is global.

**Terminal assembly update:** this control is now published with a matching receipt and a separately rechecked archive SHA. It is **510,377,984 bytes**, SHA `91af51f8c2248f7edbc3e019995982eddd2cfa0a0535238e29f29d61caa57363`. Full QA passes **926,546 tiles / 7,797,822 features / zero errors**. All 445 overlaps preserve each complete encoded layer payload; 926,101 single-source compressed tile blobs are copied unchanged. All four coordinate-framed layer-payload hashes and feature counts agree. `progress.json` is complete and the owned process exited zero. Source coverage remains global cemeteries plus regional Stockholm land cover, not a complete global four-layer basemap.
