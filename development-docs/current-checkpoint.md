# Current implementation checkpoint

Post-move continuation: relocation is committed as `ee3dc59`; rare-attribute diagnostics and object-specific Tokyo history evidence as `d15a770`. Tests pass: 140 Java, all 30 current Node tests, the 34-test full Python suite and five focused relocation tests (one additional rollback case). The global building manager is verified live, most recently **338/1,024 committed owners** at 09:28 UTC, with no manager errors. Corrected-mapping Rotterdam now passes complete QA (1,325 tiles / 5,489,313 features / zero errors or processing/SDK losses) and all five z13 style coverage/served-byte checks. Washington replay and the exhaustive old/new Rotterdam diagnostic are in progress; follow their logs before rerunning. [Detailed regional evidence](cemetery-reference-assessment.md) and [hardware/recovery record](hardware-relocation-checkpoint.md). These are progress snapshots; final RBT/global acceptance remains open.

**Latest status, 23 October after hardware installation: resumed from D:.** The checkout is now `D:\GitHub\bst-rbt-planetiler`; Windows exposes approximately 64 GiB RAM and a 4 TB NVMe D: volume with about 3.22 TB free before the backup. An audited path-only migration preserves the paused database, original signature and every frozen content hash. Pending owner `z5_x10_y11` passes full validation and is committed: **332/1,024 owners / 942,758 tiles**. Manager 22224 started at 09:09:39 UTC, verified all 332 cached owners and began the next owner. Inspect current live records before acting on that historical PID. [Hardware relocation checkpoint](hardware-relocation-checkpoint.md) records evidence, recovery constraints and remaining checks. Pause and old-capacity paragraphs below are historical snapshots.

**Current status: paused for the user's hardware-upgrade shutdown, 23 October.** Manager 10348 was stopped while its generation child finished normally. No associated build processes or the three comparison servers remain. The partial assembly has **331/1,024 committed owners / 932,615 tiles / 6,674,235,392 bytes**. Read-only SQLite quick-check, every committed tile digest, every durable evidence SHA and all 19 original frozen pins pass. Pending owner `z5_x10_y11` has exit-zero generation and zero SDK/processing losses, but awaits validation/ingestion. Receipt: `test-output/building-shards/global-buildings/work/pause-upgrade-20261023.json`; manager/progress records are marked paused. Preserve all original plan/work/profile paths. Latest implementation/tests/evidence are committed as `70bfa52` (140 Java / 29 Node / 30 Python passing). Resume only after the user asks; first inventory the newly installed RAM and drives. Running-state paragraphs below are earlier snapshots.

Authoritative later 23 October checkpoint: code `8e6981d` fixes ABT's sorted emitted mapping priority and double-precision cemetery ranks; [reference assessment and next work](cemetery-reference-assessment.md). Preferred global family is `global-cemeteries-v3.mbtiles`, 415,264,768 bytes, SHA `57637cfc2173cb599e6441de8e15e23abda93f6be07f1828d2b7eff035e92515`, profile `97d77d3fac477dc79bba17fd34c4283b5f08f85b8850248e726544cfd2cf0ddc`. Complete QA: 925,148 tiles / 7,619,435 features / zero errors or processing/SDK/source losses. All 417 Stockholm filtered/full-parent v3 tiles are byte-identical, with full QA on both. Fixed 250-sample RBT comparison reduces equivalent-path label subtype mismatches from 67 to 4 and polygon subtype mismatches from 37 to 1; rank/source-date and low-zoom polygon reduction/clipping remain unresolved. All 140 Java / 29 Node / 30 Python checks pass, including the second independent dense GEOS fixture. No final RBT parity is claimed.

The corrected full Stockholm profile also passes: 2,036 tiles / 1,612,833 features / zero QA errors; zero processing/SDK losses plus the existing one reviewed source omission. Five actual styles render with complete coverage/tile-byte proofs; one z13 view remains about 0.66–1.85% changed. [Assembly v4](family-assembly-operations.md) combines the preferred family with the small owned-building control and passes conservation/full QA: 925,148 tiles / 7,624,119 features / zero errors. Its SHA is `bc137a3b416ecfa9c97fa6a43c9385c2396657d9c1f38f6999e5a8385fdcd626`, 496,050,176 bytes. Building coverage is still only the control area in this archive.

The matching **global dam index v4** is complete: `test-data/prepared/dam-context/global-v4.sqlite`, 78,659,584 bytes, SHA `993b09c5cb84a74bddae142ce4f2809a7d8bfa517ea003a4893b227cd1ea3874`, 492,556 targets / 866,838 envelopes, same preferred profile `97d77d...`. It retains the exact reviewed Rogers omission/Bogatići partial and has zero unresolved/SDK failures. `global-dam-context-v4-consumer-proof.log` passes header/profile/review checks, both retained Rogers lines, retained closed Bogatići pieces, absence of the invalid Rogers area and unchanged index bytes. Earlier index v3 is a historical profile-specific artifact. The full emitting stage still needs capacity/context gates. Global building manager 10348 continues with its original frozen plan/profile; latest observed 312/1,024 owners. Latest inventory still exposes 33,903,751,168 bytes RAM and only the original C: volume; promised upgrades are not assumed available.

Tokyo replay is terminal: the default candidate rejects one built-up coalescing failure at XYZ 9/454/201. Preserve its failed manifest/reproducer. The explicit bounded-native candidate `tokyo-mapping-order-geos-control.mbtiles` passes complete QA (968 tiles / 14,325,338 features / zero errors, zero SDK/processing losses, five existing reviewed source omissions). Its one repair matches the independent GEOS oracle's entire WKB SHA. All five styles pass coverage/source checks at z13 and at a region-covering 640×640 z9 view; details are in the reference assessment. Rotterdam/Washington corrected-mapping replays and a globally justified default repair policy remain open. Two repeat package builds now produce stable SHA `747bbfc2c00c06d7cc2bfcdcd99a6bec7c52d71c0d0c97e1d5f708f3766efec5`; validated outputs/contexts still require their original frozen `97d77d...` jar. Local comparison servers are recorded under the Stockholm mapping directory (reference 8080, candidate 8081) and Tokyo GEOS directory (candidate 8082); inspect process identity before reuse/stop.

23 October assembly checkpoint: [disjoint family assembly](family-assembly-operations.md) is implemented with supported-source provenance gates, bounded streaming, whole-layer payload conservation and full decoded QA. Actual control `cemeteries-stockholm-buildings-control-v2.mbtiles`: 495,702,016 bytes, SHA `8d7513728f8544d87dac02b01f97adbb51633a15a96f506940ca52bd43a4493a`; 925,317 tiles / 7,629,770 features / zero errors, including nine combined tiles and 925,308 unchanged tile blobs. Cemeteries are global; buildings cover only the small Stockholm ownership control. Final `.merge.json` and work `test-output/family-assemblies/cemeteries-stockholm-control-v2` retain hashes, pins, coverage and QA. All 26 Node and 30 Python tests pass (`family-assembly-*-suite.log`); Java remains at the unchanged 137 passing tests. Native assembly child exited successfully. Building manager 10348 remains independent/live; latest observed count 268/1,024, so verify current process/progress before any action. Additional hardware remains unassumed; full basemap/RBT parity is still open.

Latest 23 October continuation: [global cemetery family](independent-family-operations.md) is prepared and fully validated: `global-cemeteries.mbtiles`, 414,978,048 bytes, SHA `71df4741b0de63d4a3ea947f1c820e1b4e16a5fcada5ba575828ddf384412609`; 925,317 tiles / 7,625,086 tile-features / zero errors or processing/SDK losses. Complete global context yields 700,644 emitted parts and 101,104 properly contained parts. All 417 Stockholm control tiles match the complete-parent generation byte-for-byte. Generation used a 2 GiB heap, 73.66 seconds, 2.79 GB Java peak working set (concurrent building work; not an RBT benchmark). Full checks pass 137 Java/17 existing Node; 24 Python tests pass including the new native/lifecycle tests. The new disjoint-layer wire-merge prototype's five Node tests also pass, but archive-level composition is not complete. Native source manager 4400 and family manager 10504 have completed; do not restart them from stale records. Building manager 10348 remains live; inspect its current owner count. Additional disk/RAM is not yet assumed available.

Latest 23 October checkpoint: global context audit v2 is terminal (one invalid-area failure and one partial-ring source case). Both now have exact-parent/ID/diagnostic reviews backed by member graphs and Imposm source behavior. Global index v3 completed: 492,735 targets, 867,171 envelopes, 78,716,928 bytes, SHA `4b223bc64b0063cfa5c81b9317f9bb1577b34c2e1fc3dd9e835fdb90c17287e5`; profile `681cab185e7c2358a98b0f2c82b76620a8efdafe53d50b74fa4549f64d490f68`. The receipt explicitly retains one diagnosed omission and one reviewed partial geometry, with zero unresolved/SDK failures. The Java consumer proof passes, including both Rogers lines, the retained Bogatići polygon and absence of an invented Rogers area. The extracted invalid fixture still rejects because its parent SHA differs. All 133 Java/17 Node/19 Python tests pass; the global emitting stage remains capacity-gated and all 59 layers remain partial. Building manager PID 10348 continues independently; latest observed owner count 169/1,024. Extra hardware is expected later, not yet assumed installed.

Global dam follow-up: the first index attempt (`global-v1`, session 97504) is terminal/rejected, not live. Relation 20572924 (Rogers Dam) has two open two-node outer ways, four distinct degree-one endpoints and a minimum endpoint gap of 9.933 m. Independent Osmium export also cannot build an area; all references are present. No source waiver was enabled. The preparer now records a bounded complete failure audit and still rejects index publication on any unresolved target/SDK/partial-ring failure. Its 132-test rebuild passes; the extracted Rogers fixture confirms audit retention and rejection. A new full global audit (`test-output/global-dam-context-v2.log`, tool session 87854, work `test-output/dam-context/global-v2`) is running. Inspect that current handle; do not restart from the rejected v1 work. [Source proof](source-difference-register.md) records the investigation.

23 October further progress: selective dam work is committed as `df4cdaf`. The global native dam-target input is complete (32,511,269 bytes; SHA `b3a6e17a6a17c398d65569793a6882928b339bd77ad5d5aab7a28fadb75a4c51`; node/member checks pass). Its index preparation is running at a 2 GiB heap/four workers, Java PID 5220, tool session 97504; see `test-output/global-dam-context-v1.log`. Building manager PID 10348 continues; the latest observed count was 133/1,024 owners. Revalidate these live handles before acting. All 132 Java/17 Node checks and the final 19-test Python rerun pass without exclusions; no complete 59-layer global build or RBT parity approval yet.

23 October 2026 continuation: the user requested resume. The paused assembly and evidence were reverified; manager PID 10348 started at 04:40:04 UTC and validated/committed the pending owner before continuing. Inspect the live process/current log rather than relying on historical owner counts below. [Selective dam context](dam-context-operations.md) has complete Stockholm/Tokyo controls: all 103/343 tile bytes match the all-dependency baseline, with stored records reduced from 156,159/341,286 to 584/7,698. The native Stockholm filter shrinks 80,672,793 bytes to 5,531 and preserves all 66 target IDs/109 envelopes plus every output tile byte. After the user's Smart App Control change, all 132 Java, 17 Node and 19 Python tests pass without exclusions. Global dam-target preparation started at 05:12:49 UTC, PID 7036, with concurrent building growth explicitly reserved. Both managers are live; no complete 59-layer global archive or final RBT parity is claimed. The user expects 4 TB additional storage and another 32 GB RAM later today; these are not yet included in active budgets.

Paused at the user's request on 22 October 2026 before computer sleep. The manager and its current generation subprocess have exited. Sixteen of 1,024 building owners are transactionally committed (345 tiles); SQLite quick-check, all committed tile-content digests and all committed evidence hashes pass. Owner `z5_x0_y16` finished generation with exit zero and zero SDK geometry losses, but still requires validation/ingestion. The pause receipt is `test-output/building-shards/global-buildings/work/pause.json`. Resume only after the user requests it, using the original frozen plan/work/output and unchanged pinned files; see [building operations](building-ownership-operations.md). No dam implementation edits were made before pausing.

22 October 2026: the [pre-global porting assessment](pre-global-porting-assessment.md) distinguishes implemented area filters from unfinished global context and geometry behavior. The managed building-only global job started at 19:47:47 UTC, PID 15736; initial nonempty ownership cells committed. This is an operating snapshot, not completion: inspect the run record/log and verify process identity before resuming. Full 59-layer planet generation remains gated on the assessment's unresolved items.

22:34 UTC update: the complete base input is published (`global-base.osm.pbf`, 65,583,403,236 bytes), with zero missing node/required/ignored area/waterway references. It contains 6,880,339,308 nodes, 494,260,338 ways and 8,008,545 relations. The [owned-building operations](building-ownership-operations.md) now include the full 896-tile/3,059,548-feature Rotterdam control, file pruning, paint-order diagnostics and SDK loss rejection. Global building generation is the next guarded run; complete 59-layer global output remains open.

21:55 UTC continuation: [owned building operations and tests](building-ownership-operations.md) documents the new transactional runner and three byte-identical unsplit/sharded controls. All 535 catalog entries are complete; all 512 Overture objects were SHA verified. Planet filtering completed at 65,583,403,236 bytes; node references pass and the relation-member audit is still active. Production/global parity remains open.

Latest update: 20 October 2026, 21:22 UTC. Read the [input and geometry checkpoint](planet-input-and-geometry-checkpoint.md) first: it supersedes older test/capacity snapshots below and documents the verified base filter, direct Overture controls and optional geometry experiments. Latest code checkpoint: `bc07651`; 117 Java, 17 Node and eight offline Python tests pass locally. Global base filtering remains in progress. All 59 layers remain partial; phase exit gates remain open.

Updated 20 October 2026, 19:32 UTC. Owner: Codex. This supplements the phased [implementation plan](implementation-plan.md); its unchecked tasks and review gates remain authoritative. All 59 layer implementations remain partial. Contours are excluded throughout.

## Results that can be reproduced now

The following archives exist locally. Large artifacts and their detailed manifests are ignored by Git; preserve them externally before a release review. Every build manifest records the frozen profile artifact SHA, source revision/dirty state, parameters and input provenance. The implementation changes at this checkpoint follow commit `56bc24061f5aeef10239873dc595641058ef8843`; the checkpoint commit records the final changes.

| Candidate under `test-output/candidates/` | Output bytes | Whole-archive validation | Measured seconds | Java heap limit | OS Java peak working set |
|---|---:|---|---:|---|---:|
| `stockholm-valid-coalescing.mbtiles` | 52,981,760 | 2,036 tiles; 1,612,897 features; zero errors | 111.41 | 4 GB | 2,934,030,336 bytes |
| `tokyo-valid-coalescing-4g.mbtiles` | 240,599,040 | 968 tiles; 14,325,289 features; zero errors | 138.45 | 4 GB | 4,998,066,176 bytes |
| `global-preview-wrapped-points.mbtiles` | 1,560,576 | Historical structural scan: 85 tiles; 9,232 features; source audit added later | 48.54 | 4 GB | 5,545,672,704 bytes |
| `global-preview-reviewed-rings.mbtiles` | 1,560,576 | 85 tiles; 9,232 features; zero errors; one reviewed partial source relation | 61.92 | 4 GB | 5,397,696,512 bytes |
| `rotterdam-valid-coalescing-4g.mbtiles` | 124,403,712 | 1,325 tiles; 5,489,550 features; zero errors | 176.04 | 4 GB | 3,199,078,400 bytes |
| `washington-robust-coalescing-4g.mbtiles` | 139,939,840 | 1,506 tiles; 5,964,192 features; zero errors | 129.55 | 4 GB | 3,287,752,704 bytes |

The regional timings overlap each other; downloads/rendering also ran on the machine. These are development measurements including generation, not isolated benchmarks or end-to-end preparation timings. Working sets include mapped/native pages and can exceed the heap limit. Sampled temporary-directory peaks are 1,653,924,261 / 2,834,179,830 / 2,653,084,185 bytes respectively; inputs, prepared sources and output are additional. No RBT speedup or full-planet capacity claim is established.

Stockholm has zero unexplained processing failures plus one precisely diagnosed invalid OSM relation omission; Tokyo has zero plus five. The global preview has zero unexplained failures and no diagnosed omissions. Read each `.build.json`, including its exception details; a readable archive alone is insufficient.

### Visual evidence

Changed pixels as a percentage of each 768×768 view, actual MapLibre style zoom, with pixelmatch threshold 0.1 and antialias differences excluded:

| View | TOPO | DARK | LIGHT | BROWN | GRAY |
|---|---:|---:|---:|---:|---:|
| Stockholm latest, z13 | 1.847% | 1.507% | 0.669% | 0.687% | 0.663% |
| Tokyo latest, z13 | 1.007% | 1.120% | 1.208% | 1.215% | 1.089% |
| Rotterdam valid coalescing, z13 | 0.783% | 0.926% | 0.925% | 0.959% | 0.917% |
| Washington robust coalescing, z13 | 1.796% | 0.802% | 0.926% | 0.940% | 0.869% |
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
node scripts/prepare-comparison.mjs --candidate test-output/candidates/global-preview-reviewed-rings.mbtiles
./scripts/Start-ComparisonServer.ps1 -Side candidate -Port 8081
node --disable-warning=ExperimentalWarning scripts/render-compare.mjs --case fiji-east --zoom 3 `
  --output test-output/comparisons/renders/NEW_FIJI_RUN
```

## Ordered remaining work

Keep the phase tasks open until their full exit gates pass. Each defect fix needs a focused regression, a fresh candidate and the affected validation/render comparisons.

| Priority / phase | Concrete next action | Verification needed before closing |
|---|---|---|
| 1 / P8-02, P8-03 | Latest repair rebuilds and five-style renders for Rotterdam/Washington pass. Finish rechecking all regions with the new partial-source audit, then broaden zooms/locations. | No unknown processing failures or unreviewed partial rings; full scans; retained detail and comparisons recorded. |
| 2 / P8-04 | Washington pool date/classification investigation is complete: its two rings match exactly in permanent water. Keep the documented discrepancy; investigate the other individual source differences. | See the [source difference register](source-difference-register.md); do not apply old tags to new data. |
| 3 / P8-04 | Resolve remaining NGA equal-priority name ties and unnamed cemetery global ranks. Current SQL has no final tie rule. | Broad source-ID evidence or same-input upstream oracle; no city-specific name overrides or invented ranking. |
| 4 / P8-02, P8-04 | All 85 low-zoom tile comparisons now exist; triage their remaining differences and test adjacent-tile mosaics, low/mid zoom transitions, polar and antimeridian cases. | Explicit missing/extra features and numeric discrepancies triaged; valid geometry alone cannot close this. |
| 5 / P4, P8-04 | Assess adjacency-only polygon coalescing and remaining simplification/repair equivalence to Clipper/GEOS. | Same-input fixtures for touching, overlapping and separated equal-attribute polygons; line shared-node and tiny-polygon cases. |
| 6 / P1 | Finish all 535 catalog files and verify hashes/content. | Completed downloads plus semantic coverage acceptance; original incomplete NGA ZIPs remain rejected and complete REST replacements retain provenance. |
| 7 / P3, P8-05 | Freeze startup configurations/provenance, detect source drift, record validator artifact/config hashes and repeat with different worker counts. Provide durable pinned SDK acquisition. | Controlled mutation/recovery fixtures, canonical semantic repeatability, fresh-checkout setup; runtime jar freezing alone is insufficient. |
| 8 / P9-01, P9-03 | Measure a complete-tag native OSM prefilter and plan disk-bounded global contexts/shards. | Retain every required OSM mapping and member dependency; measure filter/node-map/sort/output size plus remaining Overture and headroom before a global run. |
| 9 / P9-03, P9-04 | Replace planet-scale dependency bottlenecks: dams currently stage all nearby-candidate roads/water with a 5-million-row budget; water-only IDs are now dense and tested with 64-bit sparse store IDs; precompute globally consistent forests, river context and cemetery ranks; prepare global Overture output. | Same-input whole-region/shard equivalence and seam tests with memory/disk limits enforced; no lost features at ownership boundaries. |
| 10 / P9-02, P9-04–06 | Run matched RBT/Planetiler benchmarks, full high-zoom global generation, stratified release verification and independent-machine handover. | Entire source/preparation cost included; 59 layers; full provenance and accepted parity; no production claim from the 48-second low-zoom preview. |

Native complete-tag filtering and geographic ownership shards above are proposals, not implemented production features. No monolithic full-planet high-zoom build has been shown to fit this machine. At 19:00 UTC C: had approximately 327 GB free, while 190 catalog files were still pending. Recheck capacity before launching larger jobs; preserve original reference/raw inputs.


## Later checkpoint: dense water IDs, complete world diagnostics and source audit

Commit `7604030c3fce1dd2887ce7f228d46843ef5a4fee` contains the prior checkpoint. Subsequent changes add a real 82 KB encoded urban-polygon regression: fixed-grid union can fail even when every component polygon is valid. Complete-collection GeometryFixer repair followed by the same-grid union preserves expected topology/area and restores Washington's failed layer. A structurally valid but processing-rejected archive remains rejected.

Water connectivity now maps shared 64-bit store FIDs to dense water-only IDs in SQLite. Stockholm's 6,033 water records use 24,136 index bytes, independent of unrelated families. A fixture starts FIDs above five billion and proves the water-row budget, cluster count and output remain correct. The fresh Stockholm control matches all 9,672 center features, every attribute and every canonical path; its 4 GB heap run took 87.58 seconds with OS Java peak working set 2,851,643,392 bytes.

`compare-low-zooms.mjs` reads every world tile through z3, records per-tile SHA/schema/count/geometry diagnostics and tool/config hashes, and rejects archive drift during inspection. It found zero missing tiles/schema errors. All 1,444 ADM0 label paths and attributes and all 97 hydrographic label paths/attributes match exactly. Most ADM1/place labels also match; glacier grouping and several line/shape differences remain. Numeric comparison now handles int64 values above JavaScript's safe integer range exactly, including integer-valued floating encodings, while retaining genuine string distinctions. The earlier apparent Antarctic area mismatch was a comparison representation issue.

The world audit identified two dated source changes (Washington pool and Jerusalem raw-name eligibility) and Sulawesi's open main island ring. Read the [object-specific evidence](source-difference-register.md). The fifth SDK overlay reports partial multipolygon assembly; the source-review gate rejects unreviewed partial rings while preserving the actual Imposm/SDK closed-piece geometry. Source review is scoped to the exact input SHA and diagnostic. It is neither a geometry repair nor parity acceptance. `global-preview-partial-audit` correctly rejected its unreviewed Sulawesi diagnostic; `global-preview-reviewed-rings` subsequently built and passed all 85 tiles with the reviewed diagnostic retained. The current pointer identifies the latter.

Current tests: 109 Java, 14 Node and six offline Python tests; repository checks include all 175 vendored files. The source catalog was 379/535 complete at 19:31 UTC (205,404,038,320 bytes); sixteen transfers continue. C: had roughly 304 GB free. Recheck resource capacity and source status before larger work.
