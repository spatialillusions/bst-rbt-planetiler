# Actual SDK node-lookup replay and Europe storage decision

26 October 2026 local date; the controls below were recorded on 25 October UTC. Previous goal turn: **progress**, with the qualified opt-in enforcer committed as `f7340dc`. This turn qualifies read-only diagnostic reopening, reconstructs the complete Europe lookup indexes and measures actual SDK getters against real highway-way references. **No Europe/planet build or ABT/tile acceptance is claimed.**

## What is now verified

- **All 4,064,170,411 conserved Europe node IDs** rebuild **55,478,140 dense 256-ID groups** using four workers. Sorted offsets, sparse offsets and leading-padding files total **943,128,380 bytes**. Build takes **65.281s**; the four-GiB wrapper completes in **65.594s**, peak **237,240,320 bytes**.
- The independent builder's dense index files match the **entire original SDK-generated files byte-for-byte** on low-ID and above-32-bit fixtures. Five reopened store controls check **3,351 present/missing probes**, including 3,308 missing results, and retain every original input byte. Qualification completes in **5.000s**, peak **1,609,592,832 bytes** under four GiB.
- The exact member-completed Europe PBF SHA is **`bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6`**. Extract the first **100,000 highway-tagged ways**, preserving all **1,021,903 node references** and their order. This scans 134,907 ways, from way 37 through 4,258,343. Trace SHA is **`648e3c2cc1b9918d2a43a04ef3508c6e324a8506aaf047bbf6e9d5fbd988c753`**. Extraction takes **60.343s**; full PBF SHA/lease verification is included in the **91.594s** control.
- **965,591 distinct node IDs** produce independent raw-coordinate oracles. **297,954 references exceed unsigned 32-bit node IDs**; **155,626 use sparse value positions above unsigned 32 bits**, up to **5,908,166,848**. No actual trace node is missing.
- Nine configurations, two traversals each, check **all 18,394,254 raw results**. The full replay and source audit complete in **750.656s**, inner four-GiB job peak **1,477,677,056 bytes**, minimum observed available RAM **52,439,580,672 bytes**. Full post-read hashes cover **18 files / 257,902,221,208 bytes**; the C:/D: sparse copies retain SHA **`4d026618a0298fec6bc45a6467a97b45fd9ce153f1f0f0de72a25f34c4069ea9`**.
- Wrong SDK class pins, truncated trace and a deliberately corrupted first coordinate oracle all reject with their expected specific error. Early failures do not create a mapping scratch directory; the coordinate mismatch is caught at reference zero. The retained C: sparse input passes another full SHA after these controls.
- **310 Windows Python tests / 14 new helper tests under Linux/WSL** pass, actual exits zero. Windows full suite takes **121.926s**, wrapper **123.172s**, peak **418,983,936 bytes** under eight GiB. NumPy versions are Windows 2.5.4 and WSL 2.3.5. This establishes helper portability, not Linux native replay/conversion.

## Actual timings and interpretation

Each timed traversal performs the SDK `get` and a per-reference equality check. Opening mappings/loading indexes, parsing the trace, compiling, device queries and hashing are outside those timings. These are source-reference workloads, not instrumented production-profile call traces: geometry decoding, actual layer eligibility, joins, rendering and archive writing are excluded.

| Store / volume | Threads | First traversal, seconds | Immediate repeat, seconds |
| --- | ---: | ---: | ---: |
| Sparse / D: | 1 | 50.838 | 0.110 |
| Sparse / C: | 1 | 21.907 | 0.107 |
| Sparse / C: | 20 | 2.649 | 0.069 |
| Sparse / D: | 20 | 97.780 | 0.070 |
| Sparse / D: | 8 | 16.968 | 0.073 |
| Sparse / C: | 8 | 3.871 | 0.054 |
| Array / D: | 20 | 19.839 | 0.043 |
| RBT sorted / D: | 1 | 117.338 | 0.245 |
| RBT sorted / D: | 20 | 127.736 | 0.044 |

Cache state is **uncontrolled first traversal / immediate second traversal**. No global cache purge or security/firmware setting is used. Record schedule/order and raw counters; do not relabel these as a controlled cold-cache experiment or take one ratio as a universal drive/store/thread multiplier.

The first sparse traversals show real physical I/O: device windows record about **9.67–9.68 GiB / 161k reads on C:** for its node data, plus **0.465 GiB on D:** for the RAM-index load. D: sparse windows record **10.13–10.15 GiB / 161k reads**, including those indexes. RBT sorted windows record **15.64 GiB / 281k reads** on D:. Counter windows cover setup, both traversals and observer overhead; they are not getter-only I/O attribution. Raw cumulative counters and their time bases are preserved, not substituted with formatted rate snapshots.

CPU time is much smaller than first-traversal wall time: D: sparse/20 uses **8.016s CPU over 97.780s wall**, while C: sparse/20 uses **2.141s CPU over 2.649s wall**. Together with the physical reads and fast immediate repeats, this is consistent with the previously observed storage waits. It does not isolate filesystem/cache-manager/device/filter behavior or diagnose a defective drive. D: varies sharply even with nearly the same bytes/read counts. Twenty threads do not consistently beat eight on this host/volume/workload.

**The next capacity recipe should qualify C: for the temporary node store.** The measurement supports that direction; it is not an end-to-end Europe speedup claim. Sparse storage remains attractive for the retained Europe cardinality (**47.27 GB versus 113.65 GB array**), but this sample does not show it is always faster: array and sorted getters can be very fast when their requested pages are resident. Preserve actual same-source storage/output checks before selecting a production map type.

## Read-only adapter: what changed and what did not

Diagnostic Java sources live under `diagnostics/node-replay-v1`, outside production Maven/profile source roots. Ten original SDK getter/storage class resources are SHA-checked; the runtime JAR remains the exact **`356fcfb2...`** SDK. Final compilation uses an explicit empty source path and `-implicit:none`, avoiding accidental compilation of source files embedded in the SDK JAR. No upstream getter, vendor source, stable target or production profile byte is replaced.

Normal writing factories are used only for fresh disposable fixture stores. The retained-data adapter constructs its SDK objects against **new disposable paths**, closes those output streams, and attaches **READ-only channels/maps** to retained inputs. It restores only the mapped storage's mutable read state, `SmallLongs` count and existing SDK RAM-index objects. Offsets use the original one-MiB `AppendStoreRam` slabs; padding uses the actual HPPC byte-list object. Normal getters then run unchanged.

Original close methods remain safe because their constructor paths are disposable: array close deletes only its new empty scratch path. Append close frees mappings/handles without deleting retained data. Every input is protected by a write/delete-denying lease and whole post-read hashes. This is a **diagnostic hydration mechanism**, not resumable production import support or permission to reopen retained node stores through ordinary constructors.

The array adapter maps all file segments, since the original in-memory used-segment bitmap is gone. Present-reference timing uses valid segments; supplemental absent results match original SDK fixtures. The adapter retains one unused 32-MiB constructor buffer, and reconstructed RAM-container capacities can differ from a writer's growth history. Setup is measured separately. Do not treat diagnostic heap/layout history as a complete production memory model.

The stored coordinate encodings differ: stock array/sparse contain SDK world coordinates; the retained RBT sorted table contains Imposm coordinates. **Each is checked against its own independent raw oracle.** No stock values are substituted into an RBT build and no raw-bit equality between codecs is asserted. A production sparse RBT build must generate its own Imposm values from the same PBF and pass archive conservation.

## Oracle preparation and preserved failures

The first driver performs unordered, single-threaded random mmap reads, then asks NumPy `searchsorted` to compare a big-endian 32-bit bucket with 64-bit queries. NumPy attempts a **5.68-GiB whole-bucket conversion** and fails. Preserve the failed resource/result: configured four-GiB job, raw Windows peak counter **6,179,647,488 bytes**, allocation error and unchanged inputs. The counter is not proof of successfully allocated physical RAM or exact enforcement precision. An ownership-checked stop was considered, but the driver had already exited; the stop guard rejected and **no stop was issued**.

The replacement deduplicates and sorts requested IDs, uses **eight independent 4-KiB raw-file readers**, and performs a **four-worker bounded vector lower bound**, at most 65,536 queries per vector batch. It never casts the entire multi-billion-element key bucket. A virtual **2^33-element** test key array explicitly rejects whole-array coercion. The actual oracle completes in **33.266s**, covering 965,591 unique positions with 232,103 stock-array and 209,801 RBT-value reads. Its failed overall V2 run peaks at **351,375,360 bytes**; the failure is subsequently in Java report compilation, not oracle correctness.

V2's benchmark report incorrectly exceeds Java `Map.of`'s supported argument count. Its compiler diagnostics and exact source are retained; the maintained report builder is corrected. Fresh V3 validates every completed oracle payload SHA, count and byte length before copying that **completed oracle stage** into its new namespace, then recompiles all diagnostic classes. It does not reuse a partial feature store, compiled output or failed matrix as a completed result.

## Reproduction and junior phases

Use the exact generated drivers/commands retained with the evidence as templates; every rerun needs a **fresh namespace**. Run heavy controls under the unchanged `scripts/run-windows-large-job.py`, with the default physical floor/reservations and explicit commit/deadline bounds. Do not edit an executed generated driver, old snapshot or pinned helper.

1. Compile/qualify the three SDK fixture/reopen sources using `node-replay-qualification-v1/qualify.py`. Verify all original index bytes, five getter controls and input hashes before retained-data access.
2. Run `scripts/prepare-node-replay-index-v1.py --output-directory <fresh output> --workers 4` under a four-GiB/900-second wrapper. It consumes the conserved request/key hashes, checks all cardinalities and emits dense metadata only. It does not open coordinate data for writing.
3. Extract a new declared trace using the completed `node-replay-road-trace-v1/extract.py` as a template. Preserve source/reference order, counts, source provenance and full PBF SHA. A different selection is a new benchmark, not an interchangeable repeat.
4. Prepare independent raw-value oracles with the bounded helper and source leases. Pin the exact original SDK JAR and class manifest, diagnostic source/classes, index metadata, trace and both oracle codecs. Compile before expensive preparation to catch report errors early.
5. Replay disjoint way partitions with bounded workers. Check every result and retain failed runs. Collect target identity/memory/page-fault samples plus raw device counters, explicitly separating their broader window from getter timings.
6. Finish full source hash/lease validation after the timed phase, then run regression/negative controls. No simultaneous build/storage test competes with the measured replay. The final Python regression overlaps only the **post-timing hash audit**, not the timed matrix.

- [x] **NR-01:** original SDK class contract, read-only diagnostic hydration and original missing-value/close controls.
- [x] **NR-02:** full 4.064-billion-ID dense index reconstruction with exact source/cardinality/digest checks.
- [x] **NR-03:** actual 100k highway-way trace and bounded independent per-codec oracles.
- [x] **NR-04:** nine configurations, 18 traversals, 18.394 million checked results, raw CPU/memory/fault/device evidence and full source hashes.
- [x] **NR-05:** three explicit rejection controls, 310 Windows tests, 14 Linux helper tests and all 21 legacy building pins preserved.
- [ ] **NR-06:** qualify hot-region/early-stop cache observation, including a cold prefix and hot tail. Larger/distributed/late-way traces and collector/parser overhead remain needed before extrapolating to planet locality.
- [ ] **NR-07:** introduce a new signed managed/enforcer version with **separate node scratch** and per-volume bounds. The pinned SDK already accepts `temp_nodes`; qualify an internally constructed `--temp-nodes=<fresh C: root>/node.db` while keeping output/temp joins/native spools on D:. Verify actual arguments and context/options; never point this setting at any retained file, since SDK startup/factories delete/truncate it. This can avoid moving the whole generated tree or breaking finish-render containment.
- [ ] **NR-08:** qualify JVM memory return and refreshed profile-bound dam/source contexts; run a fresh complete Europe core, finish land cover/building export/cemetery assembly/full QA/native/styles, then planet admission. Source selection/cardinality optimization is separate and needs full dependency/output conservation. Full Linux native conversion/offline deployment remain open.

[Frozen replay evidence](evidence/node-lookup-replay-20261026.json) records source/runtime pins, original SDK oracle controls, full-index/trace metadata, actual matrix, negative tests, raw device/process observations, failures and complete source hash receipts. Large retained stores/index files remain in generated/shared data; snapshots do not duplicate hundreds of GiB. All workers are terminal; original source data, published maps, stable target and 21 legacy building pins remain intact.
