# Independent building tile ownership

## Global family published, 24 October 2026

[Publication and resource evidence](global-building-publication.md) records all 1,024 owners, **4,542,765 tiles / 2,752,230,373 feature instances / zero full-scan errors**, and the atomically published 43,950,268,416-byte archive. All 21 frozen pins and 1,024 owner metric artifacts were independently verified. This closes generation/assembly/QA for the building family; RBT/style/full-basemap acceptance remains open. The existing Sweden subset's 12 signed owner records still match the published parent.

## Resumed after hardware relocation, 23 October 2026

The active checkout is `D:\GitHub\bst-rbt-planetiler`. Read the [hardware relocation checkpoint](hardware-relocation-checkpoint.md) before any recovery or path changes. All 19 frozen hashes and every committed content/evidence digest pass. A complete verified database backup precedes an audited path-only signature transition. The pending owner is validated/committed, bringing the assembly to 332 owners / 942,758 tiles before normal generation resumes. Manager PID 22224 started at 09:09:39 UTC; inspect its identity and the current manager/native records rather than treating that historical PID as live. Keep the original 4 GiB/12-worker building settings and the C: junction for historical evidence. The pause sections below are retained history.

## User-requested hardware-upgrade shutdown, 23 October 2026

The manager was stopped while waiting for its generation child; the child completed normally before shutdown. No associated manager/generation processes remain, and all three local comparison servers were stopped by verified identity. The assembly has **331/1,024 committed owners, 932,615 tiles, 6,674,235,392 bytes**. Read-only SQLite quick-check, every committed tile-content digest, every durable evidence SHA and all 19 frozen job pins pass.

Owner `z5_x10_y11` has an exit-zero build/measurement with zero processing and SDK geometry losses, but still needs validation and ingestion. Its retained candidate SHA is `471fae9c8c9ce4bced56c571fa23a9c85497ba1f6cac4a8a0011a2fb5f0ba2c2`. The latest receipt is `work/pause-upgrade-20261023.json`; `progress.json` and `test-data/download-logs/building-shards-run.json` now say paused. The earlier `work/pause.json` is retained as the original overnight history, not the current owner count.

After the user asks to resume, inventory actual RAM and all disk volumes. Keep the original plan/work/frozen building jar and unchanged pinned files; the manager automatically validates/ingests the pending owner before continuing. Do not migrate an open assembly or assume hardware appeared merely because it was planned. New full-basemap experiments must separately use their correctly bound profile/context; this building job retains its original artifact and budgets.

## User-requested overnight pause, 22 October 2026

The global manager was stopped while waiting for its generation child; that child was allowed to finish before sleep. All associated manager/generation processes were observed absent. The partial assembly has 16/1,024 committed owners and 345 tiles. Read-only SQLite quick-check, every committed content digest and each durable evidence hash pass. Owner `z5_x0_y16` has a successful generation/measurement receipt with zero SDK geometry failures, but has not yet been validated or ingested. Preserve its candidate archive and the frozen jar. The local `work/pause.json` receipt records details. No files pinned by the job were changed.

After the user asks to resume, check process identities and free space, then run the original launcher with the same parameters. Existing committed owners are verified/skipped; the pending candidate is validated and ingested before proceeding. Do not change pinned files, delete partial output, or regenerate the plan to resume this job.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-BuildingShards.ps1 `
  -Plan test-output/building-shards/global-buildings/plan.json `
  -Output test-output/candidates/global-buildings.mbtiles `
  -WorkDirectory test-output/building-shards/global-buildings/work `
  -RawManifest test-data/prepared/overture-inputs/global/manifest.json `
  -Threads 12 -Heap 4g -ReserveFreeGiB 64 -MaximumScratchGiB 16 -MaximumOutputGiB 64
```

Owner: Codex. Development implementation for P9-01/P9-03/P9-04. It generates only `building_polygon`; it cannot replace the other 58 base layers or their global contexts. Contours remain excluded. The [phased plan](implementation-plan.md) and [current checkpoint](current-checkpoint.md) remain authoritative.

## Why this stage exists

Direct Overture reading avoids a second planet-sized prepared geometry dataset. A complete feature sort can still exceed available storage, so buildings can run as sequential geographic owners. Buildings have no cross-feature enrichment dependency. This approach is not valid for forests, connected water or dams without their separate global contexts.

`BuildingShardPlan` uses the pinned SDK's exact tile extents, including floating-point boundary cases. Each tile at z11-13 has one integer owner at a coarser zoom. An eight-screen-pixel halo at the minimum output zoom exceeds the profile's five-pixel tile buffer and snapping margin. Source geometry is selected by exact rectangle intersection, never clipped to the ownership boundary before rendering. Disjoint physical longitude rectangles supply dateline buffers on both sides. Source halos extend beyond Web Mercator's polar limit where needed; output tile ranges remain valid Mercator ranges.

The planner supports up to 4,096 owners. It does not create one JVM per output tile. Global z5 ownership is a proposed starting point for the 16 GiB scratch budget; it still needs actual regional/global resource measurements.

## Implemented safeguards and recovery

The runner freezes its profile/validator jar and pins the SDK, source manifest, relevant configuration and operation scripts. `RBT_PROFILE_ARTIFACT` lets `Run-Rbt.ps1` use that immutable jar; its provenance identifies the artifact hash instead of attributing old bytecode to the current checkout. Raw source sizes/nanosecond timestamps/download receipts are checked, and first preparation verifies every full file SHA. Prepared sources require their declared full SHA and size. Source coverage must contain the complete plan parent.

Work/output locks prevent duplicate writers. A live recorded stage stops a second invocation; a stale state file alone never causes another process to be killed. Capacity preflight charges remaining output budget, current-shard scratch, free-space reserve and outstanding catalog bytes. Runtime checks free space, current scratch and output growth. A disk-budget failure terminates the newly launched owned process tree. A native lifecycle test actually spawns and stops a child/grandchild and verifies the test parent remains alive.

Each generated shard must have zero unexplained failures and use the expected frozen artifact/selection. Every tile is structurally scanned. An empty archive still fails the general validator. Only an explicit owned-building validation mode can return `pass-empty-owned-building-shard`, requiring matching artifact, unchanged selection, empty failure/source-audit arrays and owned-building metadata. This result is distinct from normal archive success and does not establish source coverage by itself. The final assembled archive uses the ordinary nonempty validation gate.

The assembler copies each complete MVT payload into its unique owned XYZ/TMS tile; it never overwrites an existing tile. Tile inserts and the owner marker commit together in SQLite with full synchronization. A hard database-page budget protects output growth. Empty owners commit explicit markers. Per-owner content digests detect blob changes even when SQLite `quick_check` still passes. Resume/finalization verifies committed digests and durable evidence. Only a verified temporary shard archive created in the owned work directory is deleted after commit; build/validation/measurement evidence stays. Original inputs/reference assets are never cleanup targets.

Publication requires every expected owner, consistent counts/digests, a final whole-archive scan and output SHA. Data and pending manifest recovery are supported. A changed pinned script/config/source requires fresh work/output paths; do not edit pinned files during a long run. Generation/measurement failures preserve evidence and stop the manager for investigation. Do not retry by deleting locks or launching a second writer.

## Commands

Use a fresh plan, work directory, output and measurement namespace. Run from the checkout root after a successful `Test-Repository.ps1`.

```powershell
Set-ExecutionPolicy Bypass -Scope Process -Force
. ./scripts/Use-Toolchain.ps1
$cp='target/planetiler-rbt-0.1.0-SNAPSHOT.jar;.tools/planetiler/planetiler-d88cf89.jar'
java -cp $cp org.releasablebasemaptiles.rbt.BuildingShardPlan `
  '--bounds=4.38,51.93,4.41,51.96' --ownership-zoom=11 `
  --output=test-output/building-shards/NEW_PILOT/plan.json
.tools\geo\python.exe scripts/build-building-shards.py `
  --plan test-output/building-shards/NEW_PILOT/plan.json `
  --raw-manifest test-data/prepared/overture-inputs/rotterdam-v2/manifest.json `
  --output test-output/candidates/NEW_PILOT.mbtiles `
  --work-directory test-output/building-shards/NEW_PILOT/work `
  --maximum-output-gib 1 --maximum-scratch-gib 3 --reserve-free-gib 80
```

The runner is synchronous. Its tool session may yield while it continues; poll that same live session or recorded process rather than restarting. `native-run.json`, `progress.json`, `capacity.json`, stage stdout/stderr and per-owner receipts are under the work directory. Measurements are under `test-output/performance/bldg_<signature>_<owner>/`. Inspect both successful output and diagnostics.

For a global plan, replace bounds with `--bounds=world`, use ownership z5 and the complete `test-data/prepared/overture-inputs/global/manifest.json`. Recalculate capacity before choosing global output/scratch/reserve budgets. Wait for other large preparations and complete the remaining gates below before launching. Neither these commands nor an existence check establish sufficient capacity or parity.

## Evidence and remaining gates

Verified controls so far:

| Case | Owners | Complete tile comparison | Structural scan |
|---|---:|---|---|
| Real Rotterdam crop | 4 | All 8 tile bytes identical to unsplit | 4,430 features; zero errors |
| Synthetic internal seams | 4 | All 12 tile bytes identical, including order | Retained complete scan |
| Synthetic dateline | 16, including 12 empty owners | All 16 tile bytes identical, including order | 40 features; zero errors |

The seam fixture includes a building wholly outside its owner but within the z11 tile buffer, an ownership corner, holes, overlapping attributes, an outer-only building and an ineligible sub-metre footprint. The dateline fixture includes both physical edges, north/south cases, split multipart footprints and empty polar/ocean owners. Recreate them with `scripts/create-building-shard-fixture.py --case seams|dateline --output-directory test-output/fixtures/NEW_ID`; its manifest supplies the parent bounds and ownership zoom. These are synthetic geometries, not additional copied source data. Comparisons verify the same frozen jar on both sides.

Reports: `test-output/comparisons/data/rotterdam-building-shard-pilot-control.json`, `building-shards-synthetic-seams-control.json`, `building-shards-synthetic-dateline-control.json`. Detailed receipts are under corresponding `test-output/building-shards/` work directories. The initial dateline attempt failed on a legitimate empty polar shard; retain its rejected evidence alongside the subsequent explicit empty-shard validation.

Before production:

- [x] Run a substantially larger real multi-owner control at all building zooms and inspect ordering/overlapping-fill differences. The full Rotterdam nine-owner control preserves all 3,059,548 features/attributes/canonical paths; details below.
- [ ] Compare internal-boundary and dateline mosaics against RBT, distinguishing SDK/reference differences from sharding changes.
- [ ] Measure dense owner peak scratch/memory; refine ownership if the explicit budget is exceeded.
- [x] Avoid unnecessary mainland reads for disjoint wrapped source selections using verified source-file pruning. Row-level filtered counts are deliberately not used to exclude files; details below.
- [ ] Exercise managed interruption after a committed real owner and pending final publication recovery; unit transaction recovery alone is narrower evidence.
- [x] Validate global source/object membership and resource capacity, then run and scan the complete global building stage. See the 24 October [publication evidence](global-building-publication.md); this does not close RBT fidelity or complete-basemap capacity.
- [ ] Merge building and other base layers by decoding/reencoding MVT layers; copying whole tiles is valid only for unique ownership of this independent stage.

Passing these small controls does not close the full-planet or release gates.

## 20 October, 22:34 UTC continuation

The complete 896-tile Rotterdam building archive was generated as nine z9 owners, using the exact same frozen jar for the unsplit control. All 3,059,548 features, attributes and canonical paths match. 850 tile bytes match; 46 tiles differ in sequence. All nine shard manifests have zero SDK catch-and-omit counters, and the assembled full scan has zero errors. Largest measured Java working set: 2,320,867,328 bytes; largest sampled per-job temporary directory: 1,431,672,338 bytes. The nine generation timings sum to 256.16 seconds, excluding validation/assembly and overlapping other machine workloads. This is a bounded-storage experiment, not a speedup benchmark.

The supplied LIGHT/BROWN/GRAY styles vary building colours by education/medical/other subtype. `CompareBuildingPaintOrder` therefore checks reordered pairs with different paint groups using a spatial index and exact polygon intersection, counting touching conservatively. For the 46 changed tiles it finds **zero inverted different-paint contacts**. The tool locks all five original style hashes and rejects changed styles/new building fields; it does not waive raster/antialias, source-date or reference-parity checks. Reports: `rotterdam-building-sharded-full-control.json` and `rotterdam-building-shards-paint-order.json` under `test-output/comparisons/data/`. Unit fixtures cover overlapping different colours, identical colours, disjoint footprints, holes and semantic changes.

`RawBuildingInputs` now applies the pinned SDK's file-bbox/empty-file test separately to each physical source rectangle. It retains the complete 512-file source identity in provenance while registering only potentially relevant data files. It does not trust a zero filtered row count as file exclusion. A real northern polar probe retains zero of 512 files, reads no OSM and produces an empty owned stage with no geometry diagnostics. The independent footer audit records zero null bbox coordinates and no missing null statistics in all 82,688 row groups for each bbox coordinate. This is a footer audit, not a comparison of every bbox with its geometry.

An additional publication gate now counts the pinned SDK's geometry catch-and-omit paths (`feature_polygon_*`, slicing/writing failures and related collector failures). Successful snap/union repair counters remain diagnostics. A deliberately mismatched prepared point/area fixture exits 1 with `rejected-sdk-geometry-failures`, one `feature_polygon_feature_not_polygon`, and profile processing failures still zero. Empty-owned validation also requires zero SDK losses. Reproduce the negative input using `create-building-shard-fixture.py --case bad-geometry`; it must never become an accepted candidate. Raw non-polygon area contributions follow DuckDB's zero-area semantics, while a prepared area falsely declaring a non-polygon remains rejected on emission.

Global source prerequisites are ready, but a global building archive is not yet complete. `Start-BuildingShards.ps1` provides a hidden background launcher; it records its PID/log/error paths in `test-data/download-logs/building-shards-run.json`. The worker, not the launcher, performs capacity/source/lock checks. Proposed global settings are 1,024 z5 owners, 12 workers, 4 GB Java heap, 16 GiB current scratch, 64 GiB maximum assembled output and 64 GiB reserved free space. Preflight must pass on the actual volume; the final full scan remains required.
