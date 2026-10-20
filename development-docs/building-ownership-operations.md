# Independent building tile ownership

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

- [ ] Run a substantially larger real multi-owner control at all building zooms and inspect ordering/overlapping-fill differences.
- [ ] Compare internal-boundary and dateline mosaics against RBT, distinguishing SDK/reference differences from sharding changes.
- [ ] Measure dense owner peak scratch/memory; refine ownership if the explicit budget is exceeded.
- [ ] Avoid unnecessary mainland reads for disjoint wrapped source selections using verified source-file/predicate pruning.
- [ ] Exercise managed interruption after a committed real owner and pending final publication recovery; unit transaction recovery alone is narrower evidence.
- [ ] Validate global source/object membership and resource capacity, then run and scan the complete global building stage.
- [ ] Merge building and other base layers by decoding/reencoding MVT layers; copying whole tiles is valid only for unique ownership of this independent stage.

Passing these small controls does not close the full-planet or release gates.
