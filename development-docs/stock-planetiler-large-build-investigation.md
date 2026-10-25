# Stock Planetiler: Europe benchmark and planet build handover

25 October 2026. This investigation uses upstream's existing large-build machinery to improve our RBT converter. **Both stock trials are terminal: array v1 was deliberately stopped; sparsearray v2 reaches about 50 million ways before the available-memory guard stops it. No complete stock Europe archive or planet capacity is accepted.** OpenMapTiles output is a separate benchmark and must not replace an RBT candidate or be counted as RBT parity evidence.

## Current result and next experiment

**V2 terminal update, 16:45:02 UTC:** The guard ends generation at **8,573,587,456 available bytes**, below its fixed **8-GiB** floor. Peak aggregate commitment is **14,854,684,672 bytes**, far below the 32-GiB cap; duration **3,020.297s**. The producer reaches approximately **50 million ways / 10%**, with final windows around **42,000-47,000 ways/second**. Full source/runtime/script/archive post-stop SHA audit passes all eight pins. No completed archive is published, and the exact Java handle is gone. The next step is [versioned mapped-cache admission, MC-01 through MC-09](windows-mapped-cache-resource-policy.md), not increasing the private heap. Later rates show why the first tiny fraction of ways must not be extrapolated into a whole-build ETA. Preserve both failed trials and all source data.

**Recorded intervention, 16:31:32 UTC:** Sparsearray v2's actual node file exactly matches the prediction at **47,265,405,744 bytes**. One explicit `jcmd GC.run` is recorded in `test-output/stock-sparse-memory-v1`, with owned process creation/command validation, before/after heap information and unchanged VM flags. Committed G1 heap falls from **13,697,024 KiB to 4,538,368 KiB**; private memory subsequently falls from roughly 14.8 decimal GB to 5.2 GB. The command sequence takes approximately 0.69 seconds. This demonstrates recoverable heap pressure on the file-cache budget; subsequent throughput remains variable, so no isolated end-to-end gain is accepted. **All timings after this event belong to an explicit-GC intervention phase, not the untouched sparsearray baseline.** No source/profile/storage setting or original launch snapshot is rewritten. Future JVM-memory-policy comparisons require fresh recorded launches and full output conservation.

Separately, [untagged OSM point dispatch](untagged-osm-node-dispatch.md) passes 281 Java tests and complete byte-conservation/QA controls in three actual archive pairs in **both isolated and standard Maven builds**, including 997 referenced untagged PBF vertex nodes. Only `RbtProfile.class` changes in the isolated comparison. Representative regional performance/adoption remain open; stock trials use no RBT profile code.

The stock profile reproduces the central problem without our RBT handlers: way processing falls to approximately **480-550 ways/second**, around **0.1 utilized CPU core**. All **57 processing-worker observations** in three snapshots are in upstream `NodeDbLocationProvider.getWayGeometry`; the top frame is its node-reading loop (the map access can be inlined). The array choice alone has **not** solved the bottleneck. This supports investigating mapped node-cache reads and storage/cache behavior; it does not prove the exact OS or hardware cause.

Array trial v1 is stopped at **15:47:42 UTC** using a creation-verified owned JVM handle. Generation elapsed **1,451.437s**, peak process-tree commit **15,328,239,616 bytes**, minimum sampled host available RAM **35,210,027,008 bytes**. Neither the memory nor disk guard caused this stop. Its wrapper/driver correctly report failure and no completed map. All eight pinned source/runtime/driver/observer/archive files pass independent post-stop full SHA/identity audit. Both initialized node stores are retained for bounded read-only experiments.

**Sparsearray trial v2** starts at **15:53:55 UTC**, tool session **13056**, observed driver **26720**, in `test-output/stock-planetiler-europe-v2`; both are now terminal. It reuses the three verified local archives with full SHA/CRC checks and requires no network. An assertion compares the entire generation argv to v1: only `array` to `sparsearray` and fresh output/tmp paths may differ. Heap, 20 detected threads, profile/JAR, source, bounds, default layers/zooms/building merge and resource limits stay fixed at launch; the later explicit-GC phase is separately recorded. Its original driver and receipts are immutable; a retry requires a fresh namespace.

A four-worker read of **every 4,064,170,411 retained sorted key** calculates the exact pinned sparsearray padding: **5,908,175,718 coordinate slots / 47,265,405,744 bytes**, plus approximately **499,303,260 raw RAM bytes** for offsets/padding tables before allocator overhead. Array addressing spans **113,619,229,216 bytes**, rounded to **113,648,861,184** by actual file segments; sorted key/value data totals **48,770,044,932 bytes**. The sparse representation could fit much more of the coordinate working set in this machine's cache, but this is a size prediction, not a speed result.

The initial footprint helper's unsigned subtraction was an insufficient descending-key rejection check. It remains preserved. A fresh corrected helper compares adjacent keys directly; its negative control rejects a descending pair, and its complete source-key scan validates ordering/counts and reproduces every footprint number. This **55.656-second** four-worker audit overlaps v2's early first pass: do not treat that first-pass wall-time comparison as an isolated node-map speedup. Later way-stage measurements must identify other workload/cache effects as well. No heavy helper remains after that audit.

[Terminal v1 and live v2 evidence](evidence/stock-planetiler-iteration-20261025.json) freezes 27 additional snapshots, all 57 way-worker observations, the complete post-stop pin audit, corrected footprint computation/resource receipts and exact v2 launch/source identities. The old launch evidence is retained as historical rather than rewritten.

## Findings and decision

Upstream's [current planet recipe](https://github.com/onthegomap/planetiler/blob/a7bf72e80900735d233924c623daa27c1eaf14c9/PLANET.md) recommends `--nodemap-type=array --storage=mmap` with `-Xmx20g` when RAM is limited. Its [quickstart](https://github.com/onthegomap/planetiler/blob/a7bf72e80900735d233924c623daa27c1eaf14c9/quickstart.sh) also selects the array store for planet builds, with different JVM tuning. These are distinct recipes; this experiment follows the 20-GiB-heap recipe. The old timing example farther down PLANET.md uses an older snapshot, different hardware and sparsearray. Do not present its runtime as a forecast for today's planet or this computer.

Our managed core recipe currently fixes `sortedtable` plus `mmap`, including its receipt verifier. This is mature Planetiler code, but it should not be assumed best at every scale. Three JVM snapshots of the stopped RBT Europe run put all 45 sampled processing-worker stacks in sorted node-coordinate lookup. Ways were processing at roughly 500/second for several observations, with low CPU, page input and disk activity. The stock array trial reproduces the slowdown, so sortedtable alone is not a sufficient explanation. Investigate node-store/cache behavior before increasing worker counts again.

| Store in our pinned upstream SDK | Lookup and write behavior | Space implication | Decision |
| --- | --- | --- | --- |
| `sortedtable` | Binary search in a small sorted key range, then read coordinate. Ordered node writer. | Approximately 12 bytes per retained node, plus RAM offsets. | Preserve old evidence; do not restart Europe with this assumption. |
| `sparsearray` | Direct lookup within 256-ID groups; padding inside groups. Ordered writer with parallel parsing/feature processing. | Actual current Europe value file 47.27 decimal GB; RAM offsets additional. | V2 reaches 50M ways before the host-availability guard; cache-aware admission needs qualification. Ordered upstream filling is a benchmark tradeoff, not adoption of a new serial RBT operation. |
| `array` | Coordinate at node ID times eight; bounded buffers support parallel node writers. | Current actual logical file 113.65 decimal GB; it exceeds available RAM. | Upstream-recommended baseline measured; way slowdown reproduced and run stopped. |

Primary implementations at our exact SDK commit: [array mmap store](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/planetiler-core/src/main/java/com/onthegomap/planetiler/collection/ArrayLongLongMapMmap.java), [map choices](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/planetiler-core/src/main/java/com/onthegomap/planetiler/collection/LongLongMap.java), [OSM reader](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/planetiler-core/src/main/java/com/onthegomap/planetiler/reader/osm/OsmReader.java). The array implementation pools up to approximately five decimal GB of write buffers inside the Java heap and maps file segments for reads. It is not an instruction to reserve the whole node map as Java heap.

The underlying approach is two OSM passes: retain node locations and relation information, then assemble/process features, render temporary tile features, externally sort them and encode/write the archive. Parsing, feature processing, sorting and tile encoding use worker pipelines. Ordered stages and the SQLite archive sink impose some serialization. More threads cannot eliminate random-read latency, cache misses or a single ordered sink. Reuse these upstream components; retain custom code only where ABT semantics require it.

## Stopped RBT baseline

The old core JVM was deliberately stopped at **15:03:58 UTC** using an owned process handle and verified creation/command identity. Its wrapper finished at approximately 15:04:01 UTC. It did not run out of memory. Generation lasted **4,156.8 seconds**, with peak aggregate committed memory **15,295,680,512 bytes** under its 32-GiB cap. First OSM pass completed in **11m05s**, reading 4,064,170,411 nodes, 495,174,259 ways and 8,726,461 relations. The second pass completed nodes but made insufficient progress through ways. No validated core was published; preserve the partial archive and temporary node store.

Retained evidence:

- `test-output/europe-way-stall-v1/controlled-stop.request.json` and `controlled-stop.result.json`: precise process ownership, stop time and exit 130.
- `test-output/europe-way-stall-v1/{0,1,2}.txt` and `summary.json`: sampled lookup stacks.
- `test-output/europe-large-core-v1/core/generate.memory.json`: terminal resource receipt, expected failure after controlled cancellation.
- `test-output/performance/core_bff0bb91c92d/metrics.json`, `stdout.log`, `stderr.log`: complete baseline measurement and producer log.
- Original and reattached observer directories retain the observation gap and observer failure; neither is now a live build.

## Stock array v1 configuration and shared v2 settings

Experiment directory: `test-output/stock-planetiler-europe-v1`, physically under `D:\geodata\projects\bst-rbt-planetiler\outputs`. Driver `run.py` is immutable after execution; retries require new directories. Original tool session **53497**, driver PID **25708**, start **15:19:15 UTC** are historical observations, not authority to stop a future reused PID.

| Item | Frozen choice |
| --- | --- |
| Runtime | Existing **unmodified** `.tools/planetiler/planetiler-d88cf89.jar`, commit `d88cf89f88b7feed75f2e5c9c87d6e7793c4e614`, version 0.10.3-SNAPSHOT |
| JAR SHA-256 | `356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e` |
| Latest stable observed | v0.10.2; deliberately retain the same engine version as our converter to avoid a version-change confound |
| Java | Shared Temurin 25.0.4.1+1; exact executable hash in request |
| OSM | Existing Europe processing PBF, 42,914,506,040 bytes; SHA `bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6` |
| Processing bounds | `-34,28.5,50,83`, same as stopped core |
| Heap / aggregate cap | `-Xmx20g` / 32 GiB committed memory for process tree |
| Node map / temporary storage | `array` / `mmap` |
| Threads | Automatically detected 20 logical processors; upstream assigns its stage defaults |
| Schema / zooms | Full stock OpenMapTiles, default zooms 0-14, default z13 building merge enabled |
| Enrichment | No Wikidata fetching/cache; OSM names remain. No OSM tile-weight download. |
| Limits | 12-hour generation deadline; scratch 512 GiB; output 128 GiB; minimum 144 GiB free disk |
| Output | `openmaptiles-europe.mbtiles` inside the experiment; never copied into the generated RBT deployment |

The host has 20 logical processors, approximately 63.6 GiB usable physical RAM, and a separate Crucial 4-TB D: NVMe drive. Do not assign all RAM to the JVM: mapped node/geometry files need OS cache. The admission wrapper reserves 16 GiB for the host and 10 GiB for other work. Its kernel cap measures committed memory; it is not a cap on file cache or a sum of unique resident pages. Keep other heavy workers stopped during the baseline.

Illustrative generation command; use the exact frozen `generate.command.json` for reproduction:

```powershell
& $java -Xmx20g --enable-native-access=ALL-UNNAMED -jar $stockJar `
  --osm-path=$existingEuropePbf --bounds=-34,28.5,50,83 `
  --nodemap-type=array --storage=mmap --threads=20 `
  --download-dir=$verifiedStockSources --tmpdir=$freshTemporaryDirectory `
  --output=$freshBenchmarkMbtiles --use-wikidata=false --fetch-wikidata=false
```

The actual command runs inside `scripts/run-windows-large-job.py`; launching this bare example would omit the resource guards and telemetry.

### Auxiliary inputs and disconnected reuse

All new stock inputs live physically in `D:\geodata\Planetiler\openmaptiles-sources-20261025-v1`. They are separate from ABT auxiliary pins. The stock profile expects different Natural Earth packaging and water projection; substituting our curated adapters would change the stock experiment.

| File | Initial expected bytes | Endpoint |
| --- | ---: | --- |
| `lake_centerline.shp.zip` | 80,906,805 | [Original osm-lakelines release](https://github.com/acalcutt/osm-lakelines/releases/download/latest/lake_centerline.shp.zip) |
| `water-polygons-split-3857.zip` | 931,729,171 | [OSM water polygons](https://osmdata.openstreetmap.de/download/water-polygons-split-3857.zip) |
| `natural_earth_vector.sqlite.zip` | 434,210,731 | [Natural Earth SQLite package](https://naciscdn.org/naturalearth/packages/natural_earth_vector.sqlite.zip) |

The two default MapTiler mirrors returned HTTP 403. The lake and Natural Earth URLs above are the upstream endpoints documented in OpenMapTilesMain, supplied through ordinary source-URL overrides. The downloader uses four chunk workers per source and three concurrent sources. Source HEAD metadata is frozen before download; completed archives must match observed lengths, pass ZIP CRC checks and receive full SHA-256 hashes. These public URLs are mutable: future reproduction must use the recorded bytes/hashes, not assume the URLs still serve the same data.

Download is a separate `--only-download` stage; generation has no `--download` flag. The same files and runtime can be transferred to a disconnected Windows/Linux host and passed as local paths. The Windows admission/telemetry harness itself needs a Linux equivalent; claiming the harness portable would be incorrect.

### Measurement and safe recovery

`request.json` freezes runtime, source, driver and observer hashes and the full intended command. `download.command.json` / `generate.command.json` capture actual launches. Each stage has separate stdout, stderr, `*.memory.json` and append-only `*.telemetry.jsonl`. Samples include CPU, effective cores, private/working-set memory, process I/O, host paging/disk counters, free disk and apparent temporary/output sizes. Host disk counters include all workloads; working sets can count shared/mapped pages more than once. State publication retries locked renames and retains a unique fallback snapshot instead of stopping the build.

Read `state.json`, current producer-log tail and resource receipt together. Do not rerun `run.py` or its wrapper against the same directory. A terminated observer is not proof that Java stopped. To stop a live tree, independently verify full command and creation identity first, then stop only that owned tree and preserve evidence. Never use a historical PID as the sole identity.

Successful Java exit is recorded as **`stock-generation-complete-independent-qa-pending`**. It does not publish accepted map data. All pinned input/runtime/driver bytes are rehashed after generation. Full archive QA and comparison follow separately.

### Historical array v1 observations

All three input archives complete their full length/SHA/CRC checks. The separate downloader exits zero; generation starts at approximately **15:23:31 UTC**. Stock preflight passes without `--force`, estimating approximately 225 decimal GB for read-phase disk, 214 GB for write-phase disk and 12 GB of heap against 21 GB available. It warns that estimated mapped files (82 GB) exceed the 46 GB available for OS cache. Those are upstream estimates, not measured maximum node-store size or proof the cache will suffice.

**The first OSM pass completes at producer elapsed 9m38s:** **8m53s wall / 41m54s CPU / 5s GC**, averaging **4.7 cores**, with the exact same node/way/relation counts as the stopped core. Nodes take **7m27s**, ways **1m19s**, relations **7s**. The old RBT first pass took 11m05s / 31m12s CPU. This comparison changes node-store, thread count, heap and profile, so it establishes a useful working upstream baseline, not an isolated array speedup. The stock node file reaches approximately **113 decimal GB**, substantially above the old roughly 49-GB sorted-store size. Pass2 later reproduces the low-CPU way slowdown described above; no full archive is accepted.

The stock water-polygon stage completes in approximately **30 seconds / 5m51s CPU**, averaging 11.7 cores, demonstrating useful parallel CPU work. OSM pass1 is more variable: an early window reports approximately 1.9 million nodes/second and 0.6 utilized cores, followed by windows at 12-16 million nodes/second. Three read-only snapshots in `pass1-stacks/` show the input coordinator in `OsmInputFile.LazyReader` file-position/header operations and workers waiting on the input queue. This is a different observed wait from the old pass2-way node lookup, and does not yet establish a whole-stage bottleneck.

A later host snapshot sees the D: drive at 97% reported busy time, approximately 87 MB/s reads and 190 MB/s writes, while C: is idle. Mapped reads need not appear in Java's ordinary read-byte counters. These short observations are workload-dependent and cannot establish either a hardware defect or a sustained maximum rate. Complete the stage timing before choosing another experiment. In a fresh controlled run, upstream's `--osm-lazy-reads=false` is also worth comparing if input coordination remains limiting; it changes the reading strategy without replacing the PBF decoder or geometry engine. Never change this flag on the running experiment or combine it with a drive/thread/profile change and attribute the result to one cause.

[Frozen launch evidence](evidence/stock-planetiler-europe-20261025.json) preserves 30 source/command/resource/documentation/stack snapshots with exact bytes retained in Git. Its explicit status is **running**, not a completed archive. The [separate completed first-pass observation](evidence/stock-planetiler-europe-first-pass-20261025.json) records all object counts and raw stage lines. Capture separate terminal evidence when the experiment finishes rather than rewriting the launch snapshots.

## Phases and acceptance checks

### SP-01: upstream and baseline evidence

- [x] Read current planet/quickstart guidance and pinned collection/OSM-reader implementations; save exact current upstream documentation at `upstream/` with commit, byte lengths and hashes.
- [x] Diagnose and stop the unproductive sorted-table Europe trial without changing source data or publishing partial tiles.
- [x] Pin the existing stock JAR and verify the complete Europe PBF before launch; preserve baseline settings and resource receipts.
- [x] Identify download mirror errors and validate documented upstream alternatives.

Exit: recommendations and local observations are distinguished; every baseline failure remains inspectable.

### SP-02: complete the stock Europe run

- [x] Launch a fresh guarded downloader and automatically detected 20-thread stock experiment.
- [x] Complete/download/CRC/hash all three auxiliary archives and freeze `sources.json`.
- [x] Complete upstream memory/disk preflight without `--force`; record estimates and mapped-cache warnings.
- [x] Capture stock way-stage slowdown and 57 worker observations; stop array v1 by verified handle, audit all source pins, preserve temporary stores, and launch the exact-argument sparsearray v2 comparison.
- [ ] Complete both OSM passes, external sorting and archive encoding inside the resource envelope.
- [ ] Record terminal per-stage wall/CPU/GC time, effective cores, peak commit, available RAM, scratch/output peaks and input hash conservation. Distinguish measured peaks from sampled lower bounds.
- [ ] Diagnose any failure using exact source object/error; never import RBT waivers into stock or omit features to make the benchmark pass.

Exit: a terminal result or a concrete measured capacity failure, not just a running observer. Any repeat uses a fresh namespace and records cache/parameter changes.

### SP-03: validate and interpret the stock archive

- [ ] Run read-only SQLite integrity, metadata, zoom/bounds, unique-coordinate and nonempty-archive checks.
- [ ] Decode **every** compressed MVT and geometry with bounded parallel workers and independent read connections; record total tiles/features and per-layer/zoom summaries. Upstream `mbtiles.Verify` is serial in this SDK, so do not make its serial whole-archive traversal our large-build QA strategy.
- [ ] Render representative coastal/urban/mountain/border samples with an appropriate OpenMapTiles style. Supplied RBT styles expect a different schema.
- [ ] Compare pass1 and pass2-way throughput, CPU and paging against the stopped baseline, with explicit differences in profile, threads, heap, zoom and auxiliary sources. End-to-end ratios between these profiles are **not** an RBT speedup measurement.
- [ ] If node lookup remains dominant, compare a bounded workload on the faster C: drive or a properly admitted Linux environment. Do not change drive/OS/thread count together and attribute the whole difference to one cause.

Exit: measured explanation of engine/storage behavior, full benchmark archive QA and no unsupported RBT parity claim.

### SP-04: qualify and adopt settings in RBT

- [ ] Add an explicit supported core node-map choice with versioned request/signature/actual-command checks. `scripts/lib/core_family.py` currently requires `--nodemap-type=sortedtable`; changing only the launcher is incomplete. Preserve old request/cache proof meanings and executed/global-building helper pins.
- [ ] Verify both parallel and sequential reader paths use our exact 64-bit Imposm coordinate representation. Test missing IDs, gaps, coordinates at domain boundaries and IDs crossing 2^31/2^32, using actual SDK stores.
- [ ] Run representative same-profile/same-PBF `sortedtable` versus `array` regional controls. Compare every tile/layer/feature, attributes, order, geometry and compressed payload, with explicit treatment of known native nondeterminism. Require independent full archive QA for both.
- [ ] Separately finish Maven/regional adoption of the qualified ZoomFilter optimization. Do not mix an unqualified profile change into the node-map experiment.
- [ ] Finish qualified source-interest dispatch adoption. The raw-untagged-point shortcut now passes ND-01 through ND-04 in both build paths. Representative regional performance/adoption and broader compiled mapping triggers remain open. Keep relation-derived dependencies and all positive/negative ABT cases; do not drop nodes from the pass1 geometry cache or infer that untagged ways/relations are unnecessary.
- [ ] Refresh any profile-bound dam contexts in fresh directories; launch a new RBT Europe core only after command/provenance/conservation gates pass.

Exit: engine tuning preserves our RBT output; stock performance alone cannot satisfy this phase.

### SP-05: complete Europe and admit planet

- [ ] Complete the 54-layer core, separately admitted land-cover geometry/largest groups, parallel 117-owner building export, and existing cemetery family; compose all 59 non-contour layers and verify complete source/layer conservation.
- [ ] Close or explicitly document ABT fidelity residuals: park clipping/order and original-repeat variability; road/shield/USA cases; area-threshold/repair/label-context boundaries; six genuine absence proofs; five-style comparisons and historical-reference source uncertainty. Use same-input small normal ABT runs.
- [ ] Stress actual largest dissolved groups, cross-owner dependencies and region-versus-child invariance. Europe success is not proof that the planet's largest tasks fit.
- [ ] Produce a planet admission sheet using the existing approximately 95-GB PBF, observed maximum node ID, actual geometry/group counts, all family disk budgets, runtime and output estimates plus reserve. The global base's maximum ID is approximately 14.2 billion: array addressing is about **114 decimal GB** before other temporary files, even though its live values may be much smaller.
- [ ] Run a bounded planet trial, then complete full generation only when measured limits permit. Preserve the same source/QA standards. Optional external contours/peaks remain a separate addition.

Exit: a verified complete RBT planet, reproducible from local inputs within this machine's measured memory/disk envelope. Current evidence does not yet establish that outcome.
