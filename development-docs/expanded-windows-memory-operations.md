# Expanded Windows memory tier

24 October 2026. The upgraded host reports **68,260,876,288 physical bytes**, approximately **63.6 GiB usable**. This tier permits fresh larger experiments while preserving the older signed 16-GiB workers. See [host budgets](host-memory-budget.md) and the [Sweden acceptance ledger](sweden-layer-validation.md).

## Implementation and admission

`scripts/run-windows-large-job.py` runs a command in a private Windows job inherited by its descendants. `scripts/lib/windows_large_job.py` sets and queries the kernel's aggregate committed-memory limit. This is not a resident-memory limit: mapped resident pages and available host RAM must be monitored separately. The wrapper samples available physical memory every half second and stops its owned child tree when the minimum headroom or deadline is reached. Kill-on-job-close removes descendants when the wrapper exits.

The fresh primary tier uses **24g Java heap / 32768 MiB aggregate commit**, four profile workers, sorted node storage mapped to disk, **16384 MiB Windows reservation**, **10240 MiB concurrent-build reservation** and an **8192 MiB minimum available-physical-memory guard**. Reservations form an admission envelope against total physical capacity; they do not preallocate RAM. Include actual unowned workloads in the admission decision. The host's 4-GiB pagefile is unchanged.

Only one expanded worker above 16 GiB can hold `test-output/resource-admission/heavy-job.lock`. A second rejects before launching its command. Smaller native tests do not acquire that slot: do not run the full Python suite concurrently with an expanded production run, because the suite deliberately tests the exclusive slot.

The wrapper records its requested/effective kernel limits, runtime/helper hashes, command, start/end host samples, minimum observed physical headroom, exit/error, elapsed time and peak kernel counters. It detects changed helper/runtime identities and stops its command. The supervised family runner independently freezes its profile, source, settings and native dependencies, checks disk/output/scratch limits and performs full archive QA. Keep both receipts. A successful resource receipt alone does not establish tile correctness or parity.

The legacy `windows_job.py` and `run-windows-memory-bounded.py` remain byte-identical for their active signed jobs. The new host sampler caches its ctypes binding: constructing fresh pointer types at every poll retained approximately 7.2 MB per 1,000 calls in a diagnostic; the cached implementation retained approximately 11 KB. This matters for day-long monitoring.

## Operator steps

1. Inspect the current building manager, host free RAM, commit/pagefile usage, WSL/unowned jobs and free disk. Verify the applicable frozen source/profile identities. Do not change or restart the existing building coordinator.
2. Choose fresh output, work, logs and receipt paths under `test-output`. Existing receipts are intentionally rejected. Serialize the exact command before starting the process; launch with explicit log handles, no stdin and a hidden window. Retain the returned worker PID and creation time.
3. Run the exact unchanged regional control first, with all eight profile options and its complete source context preserved. Compare every compressed tile coordinate/blob against `regional-point-and-edge-v1.mbtiles`. Metadata can differ with run paths; tile payloads must not.
4. Admit the Sweden land-cover experiment only after that control passes, using its complete-parent `sweden-landcover-v1.osm.pbf`, Sweden emission bounds and the same explicit upstream-compatible geometry settings. Preserve the existing whole-group vertex/native-worker/protocol limits. A limit failure is evidence for the next implementation task, not permission to partition or omit geometry.
5. Monitor the outer resource receipt, family `native-run.json`, native logs, metrics, host headroom and scratch/output space. `running` is not publication. Completion requires exit zero, a `complete` resource receipt, the supported family receipt and successful full archive QA.
6. If a job fails, preserve all paths/logs and diagnose the actual stage. Generation is not resumable mid-stage. Check recorded PID/creation time and descendants before any fresh retry; never start a second writer or reuse an unverified output.

Example outer admission (the trailing command must include the complete family settings):

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py `
  --memory-mib 32768 --seconds 43200 `
  --receipt test-output/country-family-runs/FRESH-NAME/resource.json `
  --reserve-host-mib 16384 --reserve-other-mib 10240 `
  --minimum-host-free-mib 8192 -- `
  .tools/geo/python.exe scripts/build-independent-family.py <family arguments>
```

Run records contain the full copyable command. The example's placeholder is not a runnable family invocation.

## Verification phases

- [x] Implement an independent larger wrapper; retain all active legacy helper bytes.
- [x] Native kernel query admits 32 GiB without allocating that amount; confirms aggregate limit, flags and zero separate per-process cap.
- [x] Native second-worker rejection, aggregate allocation refusal and post-exit descendant cleanup controls.
- [x] Reject an impossible host reservation before job/child creation; bound retained sampler memory across 2,000 polls.
- [x] Final complete Python suite after all resource-helper changes: **85 tests pass**, exit zero, 85.5 seconds; `test-output/large-job-preflight-v6/result.json` and `python-suite.log`.
- [x] Fresh 24g/32-GiB regional control: all **2,181 compressed tile blobs and coordinates identical**, **182,243 instances**, zero QA errors; resource receipt completes in **74.266 seconds**, literal kernel peak **2,592,305,152 bytes**, minimum sampled available physical memory **45,029,216,256 bytes**. These measurements include concurrent building work and are not an isolated performance comparison.
- [ ] Fresh Sweden land-cover generation, complete QA and supported publication.
- [ ] Measure paging, mapped/resident memory and scratch peaks for the country stage; resource receipt counters alone do not provide all these measurements.
- [x] Implement the [54-layer country controller and supported core assembly](country-core-operations.md); native controls pass, and actual country generation is queued behind land cover.
- [ ] Complete actual 54-layer country generation, final country assembly, same-input controls and five-style acceptance.

Native tests originally used 10–20-second harness waits and had intermittent startup/cleanup timeouts. The persistent aggregate diagnostic completed normally in 2.593 seconds, with one allocation rejected (`[0, 23]`). The test harness now allows startup delay and the worker's documented deadline plus cleanup interval. Longer harness waits do not change resource limits or output assertions; retain failing logs alongside the final full-suite result.

## Frozen experiment variants

| Variant | Input / parent | Emission bounds | Heap / cap | Paths |
| --- | --- | --- | --- | --- |
| Regional memory control | `stockholm-landcover-v1.osm.pbf`, source `fad7bc80…`, parent `6ba1c364…` | `world`, matching the control | 24g / 32 GiB | Run `test-output/country-family-runs/regional-24g-v1`; work `test-output/independent-families/regional-24g-v1`; candidate `test-output/candidates/regional-24g-v1.mbtiles` |
| Sweden upstream pilot | `sweden-landcover-v1.osm.pbf`, source `0c027f16…`, parent `31261590…` | `9.75,54.5,25.0,69.6` | 24g / 32 GiB | `sweden-landcover-upstream-v1` ended **failed at 12:16:06Z**, 2,608.875 seconds, literal job peak 14,092,062,720 bytes; see [encoding failure and repair](sweden-landcover-encoding-failure.md). The independent 54-layer core started at 12:22 UTC using the same memory tier. |

Both use profile **`cc5ed155f81435167952e5b3c92e14d02f10f7332c348d2f1870c0a76d496183`**, four workers and explicit options: `tag-compatibility=upstream`, `multipolygon-segments=imposm`, `landcover-simplifier=postgis`, `landcover-union=geos`, `polygon-grid=tippecanoe`, `point-grid=tippecanoe`, `point-placement=imposm`, `tiny-polygon-reduction=landcover`. This preserves the existing same-input original-ABT regional comparison mode. It is a named upstream pilot; it does not silently replace the separate historical `reference-2026-09` policy.

The regional reference contains **2,181 tiles / 174,262 polygon instances / 7,981 label instances**. Exact payload conservation tests the memory adjustment, not a new parity improvement: the documented **262 reference-only / 245 candidate-only** polygon residuals against original ABT remain open. The Sweden pilot retains 16-GiB output, 128-GiB scratch and 64+80-GiB free/concurrent disk reservations.

The optional **36g / 44-GiB exclusive** tier remains an unqualified future experiment. Recheck admission after all other heavy jobs finish; do not promote it from the table alone. Neither larger tier establishes planet feasibility or original-ABT parity.
