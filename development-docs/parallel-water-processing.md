# Bounded parallel water processing

24 October 2026. The water finish stage now has bounded workers for both connectivity and fixed-precision union. The changes preserve source eligibility, snapping, component membership, operand order and output emission order. Contours and other families are outside this change.

## Why this change

The host has 20 logical processors. A single busy thread therefore appears as approximately 5% CPU in Task Manager. Captured Sweden core-v4 JVM stacks showed the main thread in JTS `UnaryUnionNG` while the other workers were idle. Its completed log records `rbt_joins` at **4m57s wall / 5m9s CPU / average one CPU**, despite four busy workers in the earlier OSM pass.

Simply increasing Planetiler's `--threads` does not parallelize profile finish hooks. Changing a union into arbitrary spatial chunks is also unsafe: earlier land-cover experiments demonstrated changes caused by a different fixed-precision reduction tree.

## Implementation and limits

`--water-union-threads=8` selects eight water workers. The default is the smaller of eight and the available processor count. `=1` retains the SDK serial union reference. This is independent of Planetiler's source/render `--threads`; frozen artifacts created before this change continue to use their original code/settings.

Connectivity uses compact water IDs and 512-record batches. Each worker owns a read-only SQLite connection, WKB reader, prepared geometries and a snapped-geometry cache of at most one million vertices. The default eight workers therefore allow eight million cached vertices in total; each SQLite reader has an 8-MiB page-cache allowance. Empty geometries are not cached because a vertex budget would not bound their record count. At most one batch per worker is pending. Each batch has a hard one-million adjacency-pair guard; exceeding it fails explicitly rather than discarding connectivity. A pathological dense input may require reducing the batch size through the helper's explicit parameter before adopting a revised production setting.

Only the caller mutates `IntComponents`. Completed batches are consumed as they arrive so that a slow batch does not leave other workers idle. Minimum-ID roots and component sizes are independent of edge insertion order; shuffled-edge tests and the full original-root comparison verify this. Workers cannot update the join database. The complete compact-ID table is committed before opening the readers, and every worker connection is closed before subsequent database writes.

Union uses a dedicated fixed-size fork/join pool with no spare workers. `ParallelWaterUnion` adapts the **actual pinned SDK JTS** `CascadedPolygonUnion`, retaining STRtree capacity four, input polygon extraction, child ordering, singleton copies, binary pairing, fixed precision and polygon-result filtering. Independent branches run concurrently, including branches inside one large connected component. Empty or mixed-dimension inputs use the original SDK implementation.

Whole components also run concurrently. Pending components are limited by worker count and the existing `max_cluster_vertices` budget. Reading the next component can temporarily retain one additional component, so buffered **input** vertices are at most twice that budget. This does not bound JTS's complete intermediate allocation; retain the existing heap and aggregate job guards. Features are emitted on the original caller thread in component order. On failure, new overlays stop at operation boundaries; an executing JTS overlay must finish. No partial result is accepted.

The pre-existing maximum record/component-vertex guards remain. The change does not solve an individual component that exceeds those guards and is not proof of full-planet capacity.

## Measured controls

The full retained Sweden core-v4 store contains **853,852 water records**, **20,952 intersection pairs**, **25,946 touching members** and **5,657 merged groups**. Its original file is opened read-only for replay.

| Union replay workers | Elapsed seconds | CPU seconds | Peak concurrent overlays |
| --- | ---: | ---: | ---: |
| Original serial SDK | 51.919 | 59.516 | SDK internal count not instrumented |
| 4 | 34.674 | 63.406 | 4 |
| 8 | 29.718 | 64.828 | 8 |

All **5,657 complete ordered WKB results** match byte-for-byte, including multipart/ring/coordinate sequence, not only normalized topology. The combined digest is `34f4645de6b35acbdcfea035977c3e9c772f78daf4605aa6515dbdf68cac78ab`. Eight workers performed 847 parallel branch forks. The three-run helper stayed under **1,311,166,464 bytes aggregate committed memory**, enforced by a separate 4-GiB job cap and 2g heap.

These elapsed times include capture decoding, precision reduction, output hashing and validity checks. They exclude original connectivity, feature emission and tile rendering. Runs were sequential and shared the host with the frozen Sweden land-cover primary; this is a practical local measurement, not an isolated hardware benchmark.

The final full Java suite passes **210 tests**, including shuffled edge arrival, cross-batch connected chains, sparse 64-bit source FIDs, ordered caller-thread emission, bounded buffering, explicit pair-budget failure, read-only failure behavior and exact serial/parallel geometry controls. A connected synthetic group proves concurrency within a single group.

The final actual Stockholm OSM control compares the **previous frozen production profile** `03d4893…` directly with the new `ca0b752…` profile, with source/render threads held at one. It preserves **all 1,569 compressed MVT tile blobs / 3,479 feature instances**. Both archives pass complete schema/geometry QA with zero errors. Build elapsed times were **28.109s → 18.516s**; these small regional numbers are not a planet speed estimate. The earlier control using the first connectivity implementation was also byte-identical (25.718s → 15.812s), but that implementation was rejected for its country-scale performance below.

The final eight-worker connectivity replay checks **every one of the 853,852 original roots** and all 20,952 pairs, with zero mismatches. Ordered root digest: `d0686386094716279186b556f4e212325bb216229db757d71f0cb91eed8564c9`. It took **52.342s / 489.328 CPU seconds**, compared with **163.823s / 190.719 CPU seconds** for the one-worker control. Peak aggregate commit was **2,568,151,040 bytes** under a 4-GiB whole-job cap and 2g heap. The replay includes opening readers and checking every root; it does not measure the complete build.

The first connectivity implementation divided a single million-vertex cache among workers. Its four-worker replay was correct but slower: **183.846s / 692.406 CPU seconds**. Thread dumps showed repeated expensive precision reduction; ordered pending batches also left workers idle behind a slow batch. This experiment was rejected. Only its isolated eight-worker diagnostic was stopped after identifying the regression; the then-active country land-cover job was left unchanged. Its failed/superseded receipt and successful 209-test/regional controls remain under `test-output/water-parallel-verification-v2/`. The final implementation retains a full serial-sized cache per worker, consumes completed batches without that stall, and records cache hits/misses/decoded vertices. Increased CPU alone is not treated as an improvement.

## Junior handover and acceptance phases

- [x] **PW-01 — Diagnose:** retain thread dumps, exact source/profile identities and completed stage timings. Evidence: `test-output/core-v4-cpu-diagnostic-v1/` and the original core-v4 log.
- [x] **PW-02 — Parallel union:** implement bounded independent branches without changing the JTS reduction tree; pass exact ordered-WKB controls for every Sweden group at 4/8 workers.
- [x] **PW-03 — Parallel connectivity implementation:** separate read-only workers from ordered graph mutation; pass batch boundary, failure/cleanup, read-only and budget controls.
- [x] **PW-04 — Complete country connectivity proof:** the accepted eight-worker implementation matches all 853,852 original roots and exactly 20,952 pairs under its successful 4-GiB receipt. The one-worker control and rejected four-worker cache experiment have the same root digest. The final compiled connectivity classes are byte-identical to those exercised by the accepted country replay. Record elapsed/CPU/memory, not only utilization; unmeasured worker counts are not separately performance-qualified.
- [x] **PW-05 — Regional end-to-end control:** hold source workers/settings fixed, switch water workers only, fully validate both archives and compare every compressed tile blob. Stockholm passes; preserve both outputs and commands.
- [ ] **PW-06 — Fresh full-core qualification:** Sweden land-cover v3 has now published successfully. A new profile `ca0b752af2d7b365bcc51c9f5de35a6c943bc4e95c7f896e6808a61e93371f6a` and freshly rebuilt matching dam context are staged, and **Sweden core v5 is running** with fresh output/work directories and the existing 24g/32-GiB admission. Water workers resolve to eight on this 20-processor host; the isolated regional command explicitly selects eight. Verify both effective worker diagnostics in the completed country receipt. Compare country water layers and country edge/large-lake cases with core v4 before accepting this phase. Source/render workers remain four to isolate this change.
- [ ] **PW-07 — Wider CPU use:** separately qualify source/render thread increases (8, then 12 if useful) and remaining serial river/land-cover joins. Source thread changes can affect shared-store FID arrival order and must receive their own geometry/order controls. Do not combine this experiment with a source/grid/kernel change.
- [ ] **PW-08 — Europe/planet:** use the established country-to-planet stages, complete required fidelity gates, retain 64-GiB host headroom and prove graph/component budgets on larger inputs. Measure throughput, aggregate commit, physical memory, scratch and host usability. A final parent overlay still has a serial tail; 100% CPU is not an acceptance gate.

## Reproduce without modifying a frozen job

Run from the repository root. The following commands compile isolated helpers with an empty source path; they neither overwrite `target` nor modify the original join store. Use a new output/receipt name each time. These reservations cover Windows, a concurrent 32-GiB primary and 10 GiB of other allowance on this host.

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 4096 --seconds 3600 --receipt test-output/water-union-NEW.resource.json --reserve-host-mib 16384 --reserve-other-mib 43008 --minimum-host-free-mib 8192 -- .tools/geo/python.exe scripts/replay-water-unions.py --core-build test-output/candidates/sweden-core-v4.mbtiles.build.json --output-directory test-output/water-union-NEW --workers 4 8

.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 4096 --seconds 3600 --receipt test-output/water-graph-NEW.resource.json --reserve-host-mib 16384 --reserve-other-mib 43008 --minimum-host-free-mib 8192 -- .tools/geo/python.exe scripts/replay-water-connectivity.py --core-build test-output/candidates/sweden-core-v4.mbtiles.build.json --output-directory test-output/water-graph-NEW --workers 1 4 8
```

For a quick union diagnostic, add `--largest 12`; it is a subset control and cannot replace the full replay. Never construct a new `SpatialStore` on the retained database: that API intentionally requires a fresh database.

Successful union replay requires `verification.json` status `exact-ordered-wkb-match` and a terminal wrapper receipt with `exitCode=0`. Successful graph replay requires `exact-original-roots-match`, zero mismatches in every run, original pair counts and matching ordered-root digests. Preserve capture, source hashes, commands, logs, compiled classes and resource receipts. Match metrics to their exact code artifact; do not infer performance from a newer source checkout.

The final isolated full-verification driver, archived source inputs, source pins, JUnit log, packaged license, profile and regional outputs are retained under `test-output/water-parallel-verification-v4/`. The accepted graph replay is `test-output/water-parallel-connectivity-v3/`; the complete union replay is `test-output/water-parallel-country-v1/`. The stable target jar has not been overwritten. The new country trial uses its explicitly pre-staged frozen jar, leaving previous artifacts/context valid. All **135 country coordinator pins and 21 building pins** were rechecked before starting it.

The fresh dam context is `test-data/prepared/dam-context/sweden-water-parallel-v1.sqlite`, SHA `f0d66e211c29ac7957f9e010c715b870b0a175aca3d852cc7c582285f8f0c0f4`, with 7,810 targets / 13,519 envelopes, zero unreviewed source/SDK failures, and the new profile identity. Its 4-GiB guarded preparation succeeded. The original `sweden-v3.sqlite` remains unchanged.

Country trial logs/receipts: `test-output/country-core-runs/sweden-v5-water-parallel/`; output: `test-output/candidates/sweden-core-v5-water-parallel.mbtiles`. The supported core controller enforces fresh output, profile/context signatures, full QA and atomic publication. A running job or a successful component replay does not complete PW-06.
