# Europe CPU profile and output-preserving filter optimization

25 October 2026. The [large Europe core baseline](europe-large-build-performance.md) remains on frozen profile `437b297d…`, controller 19728 / Java 6472 with observer tool 42947. It was not restarted or switched to the optimization below. This is concrete performance work alongside the ongoing capacity trial, not completion of Europe or planet acceptance.

## Measured CPU work

A bounded Java Flight Recorder profile captures **60 seconds, 14:14:49–14:15:49 UTC**, during OSM pass2 node processing. The recording is **3,176,921 bytes**, SHA `1d2796c5d700f601b95ed9e93a8c6860afe647ed243b1bf71bb09fcfd3d022d8`. It contains **26,952 execution samples / 2,040 separate native-method samples**. `RecordingFile` analysis streams events instead of expanding them into a large JSON dump. JDK views and complete sampled call stacks are retained in `test-output/europe-pass2-profile-v1`.

| CPU sample attribution | Share | Interpretation |
| --- | ---: | --- |
| `ZoomFilter.matches`, inclusive | 33.56% | Includes its nested predicate traversal, comparisons and stream work; overlaps the leaf rows below |
| `HashMap.getNode`, leaf | 12.06% | Shared property/mapping/filter work; not all attributable to one caller |
| JTS monotone-chain intersections, leaf | 10.20% | Geometry work; unchanged by this patch |
| PBF blob decoding, leaf | 9.75% | Source parsing; unchanged |
| `ZoomFilter.matches`, leaf | 8.30% | Direct predicate evaluation |
| TimSort binary insertion, leaf | 8.15% | Sorting work; unchanged |

These are statistical samples from one window, not percentages of the entire job. Inclusive rows must not be added to leaf rows. JFR settings and compilation can affect throughput; exclude this marked interval from an uninstrumented timing comparison. The initial capture helper incorrectly classified “Could not find [completed recording]” as active. Independent `JFR.check` reports **no available recordings**, and the recording summary proves a completed 60-second file. That failed helper/assertion remains preserved; no duplicate recording was started.

## Change and preservation controls

`ZoomFilter.matches` now evaluates `all`, `any`, `none`, `in` and `!in` with short-circuit loops instead of allocating stream pipelines and sublist views for every feature/zoom. Numeric comparisons, scalar equality, property presence, missing/null behavior and conditional error evaluation remain unchanged. Calls still execute inside the existing parallel feature workers. No geometry, source eligibility, area threshold, zoom rule, ordering or tile-grid setting changes.

The only changed production class is **`ZoomFilter.class`**. Candidate profile SHA: **`79753bd998b5181c0c23a8a69ae5f13c6183474a8da99f56bc10f7e7e5015803`**. It is available in `test-output/parallel-stages-development-v51-zoom-filter/profile.jar`; the independently built one-class overlay in `zoom-filter-performance-v1` has the exact same complete JAR SHA. Stable `target/` and the live Europe profile remain unchanged.

1. **Differential predicate corpus:** both frozen baseline and candidate execute **1,186,905 ordered cases**, comprising every one of the **59 pinned layer filters plus eight operator controls**, **1,181 property maps**, and zooms 0–14. Values cover absent/null fields, booleans, numeric types, strings, NaN/infinity/signed zero, actual filter constants, area thresholds and deterministic mixed properties. All four old/new invocations preserve **855,517 accepted cases** and result-vector SHA **`2d42fc487a761d8ffb999e12290fde2c0887d17e9d50e301b4ef53b27cba7fec`**.
2. **Focused semantics:** all **nine tests** pass: six new tests plus the existing contract tests. They exercise short-circuit error handling, empty logical lists, exact scalar/numeric semantics, property presence versus `$zoom`, membership and nested threshold boundaries.
3. **Actual tile control:** **155 synthetic raw-tag point/line/area features**, **57 explicitly enabled layers / 24 populated**, produce **22 tiles / 854 instances / zero errors** in both actual converter runs. Four-worker complete archive QA passes. Every compressed coordinate/payload and metadata value matches; the **entire 65,536-byte SQLite archive** also matches SHA **`b0f7a1521d4ba598de1c97ad4acfc79d1a9b80880bef2b88331df5020deec8e2`**. This is `test-output/zoom-filter-tile-control-v2`.
4. **Complete Java suite:** **279 tests / zero failures or skips** pass in the isolated current-source build, including all existing native/geometry/source controls. To coexist with the 32-GiB Europe job, this test run uses a **2-GiB test JVM under a 4-GiB aggregate cap**, peaking at **2,603,978,752 bytes**; elapsed 226.188 seconds. The unchanged maintained qualifier was copied into a fresh generated driver with the explicit smaller heap. V1 failed before compilation because that generated location lacked the scripts import path; V2 fixes the import and completes all tests. No tests were removed and no production guard changed.

The first synthetic tile attempt enabled airport/heliport labels, but fixture mode does not load required OurAirports inputs; the baseline correctly failed. It remains failed. V2 explicitly excludes those **two external-join label layers** from this synthetic tile control. Their predicates are included in the all-59-filter differential corpus, and airport behavior remains in the full Java suite. This is not a claim of a complete 59-layer regional product or external-airport tile conservation. A real regional/archive control still gates broader adoption.

## Timing and its limits

Two separate baseline and two candidate JVM invocations run in **old/new/new/old order**, with identical one-effective-CPU settings, warmups and five measured corpus passes each. Pooled median evaluation time is **0.1474057 seconds baseline / 0.05891415 seconds candidate**, approximately **2.50×** for this evaluator workload. Per-invocation timings and result hashes are in `zoom-filter-performance-v1/verification.json`.

These short microbenchmarks overlap the live Europe job, so JIT and contention remain limitations. They do not establish a whole-build speedup or a precise percentage saved. Synthetic converter timings also include startup and are not an end-to-end performance claim. Full output conservation in a representative regional run, standard Maven qualification and a comparable large-stage measurement remain required before choosing the optimized profile for a large build. Profile-bound indexes must be regenerated when their identity requires the new profile hash.

All auxiliary controls run sequentially in at most **4 GiB** alongside the 32-GiB baseline. With the existing 16+10-GiB host/other reservations, the declared combined envelope is **62 GiB**, below the host's usable 63.6 GiB. Their UTC windows are recorded so telemetry consumers can identify contention. This does not authorize overlapping two 32-GiB jobs.

[Frozen profile, qualification and preservation evidence](evidence/europe-filter-performance-20261025.json) retains executed drivers, both failure controls, terminal receipts and source snapshots. Completion status applies to these controls, not the still-running Europe generation.

## Land-cover source readiness

A read-only diagnostic from the separately prepared **8,022,925,367-byte** land-cover source, SHA `8b439082860b5f2576f02aa933b12d5ad8da1691dbd93bab1bdf4e6235536522`, checks whether Europe's two known malformed relations are retained there. **Neither relation 10626307 nor 20082614 is present.** Native getid returns the expected missing-ID exit 1; the decoded diagnostic PBF contains zero objects and check-refs passes. This is a successful absence diagnostic, not a successful production extraction or a geometry waiver. Evidence: `test-output/europe-landcover-known-source-v1`, 55.656 seconds after source hashing, four I/O threads and a 4-GiB cap.

**Do not add land-cover exceptions for those absent IDs.** The source's remaining geometry/partial-ring checks and largest-group/native-frame admission are still required. The live core policy/index remains untouched. If new defects occur, retain exact failed graphs and obtain original-assembly evidence before adopting exact-input reviews; do not transfer reviews by relation ID alone.

Read-only size inspection at 14:44:44 UTC measures **48,769,900,000 bytes** in the live sorted node store, agreeing between Python path metadata, opened-handle metadata and seek-to-end. This is not a final scratch high-water mark. The earlier PowerShell directory listing displayed stale zero lengths; use the producer/Python measurements, not that listing, for admission. Source and output byte estimates still need complete-stage measurements before planet scaling.

## Next phases

- [x] **FP-01:** Capture a bounded actual CPU profile; preserve the completed recording, exact process/window, analysis and failed capture-helper assertion.
- [x] **FP-02:** Remove measured predicate stream overhead; verify all pinned filter results, numeric/error edge cases, actual synthetic tile bytes and the full 279-test isolated suite.
- [ ] **FP-03:** Run the standard Maven path and representative real regional old/new archive conservation within admitted resources. Retain correct external-source/context/59-layer scope; do not substitute the synthetic fixture for it.
- [ ] **FP-04:** Finish the unchanged Europe baseline and complete full archive/source/native QA. Compare its whole-stage costs with the filter window; measure the optimized profile on a comparable admitted run before claiming a job-level speedup.
- [ ] **FP-05:** Address the other measured bottlenecks: repeated startup input hashing, ordered node-store processing/write waits, then actual way/geometry/sort/archive/QA costs. Preserve exact geometry and final drift verification. Prepare bounded parallel building export and land-cover largest-group admission for the remaining Europe composition.
- [ ] **FP-06:** Use measured complete-family/scratch/group costs to admit planet work and update the [large-build operations](europe-large-build-performance.md). Monthly orchestration remains deferred.
