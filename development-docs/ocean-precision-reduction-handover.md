# Ocean precision reduction: reproducible blocker

**Superseded investigation checkpoint:** [25 October native qualification](ocean-correction-native-qualification.md) now resolves the three coalescer controls and attributes all 22 observed ocean changes. Read that handover first. The diagnostic profile is the junction-aware v17/v20 JAR; the correction remains default off pending explicit mode signing and full-country adoption. Statements below describing unexplained coalescer differences or unaccepted native fixtures record the earlier investigation stage.

25 October 2026, Stockholm. All country/probe jobs described here are terminal. The accepted production profile remains v14, SHA-256 `7423b90ceb7e77e1a5eee1abb1d0ee8a377dbbf0bf93b91fb63aac51e17f2726`. No Europe or planet build is admitted. Diagnostic overlays and agents are not adopted production fixes. A normalized-key correction is now implemented behind the default-off JVM property `rbt.experimental_normalized_graph_keys`; its broader geometry adoption is blocked.

## Completed country and repeated-input controls

- [x] Core v6: **346,896 tiles / 21,953,879 instances / zero QA errors**; every layer count and reviewed deferred-stage counter agrees with v5. Generation is **814.032s / 14.03 GiB peak aggregate commit**, versus 820.563s for v5. This small elapsed difference is not an isolated speedup claim.
- [x] All **53 non-ocean layers preserve every opaque payload** against v5. Entire compressed blobs agree for 346,894 tiles; the other two tiles have individual unaffected-layer conservation checks.
- [x] Ocean differs against v5 at **6/34/19 and 6/34/16**. Against v4, **5/17/9 and 6/33/18** also differ. Preserve v4 for supported composition; structural publication of v6 does not accept these geometry changes.
- [x] Two actual `RbtMain` ocean-only runs with identical profile, sources, empty diagnostic OSM path/hash, bounds, grid, four workers and 24g heap produce four different ocean payloads: **5/17/9, 6/33/18, 6/34/19, 7/70/37**. The bounded eight-worker comparison covers every one of **138,826 occupied ocean payloads**, with coverage closed against complete baseline QA totals.
- [x] Bounded layer-boundary captures show that three observed changes already exist before ocean coalescing. Simply changing coalescer order is not a demonstrated fix.
- [x] Two source-attributed captures match **all 389 input WKBs exactly**; three corresponding output WKBs and repair branch paths differ. Encoded feature ID is zero; the IDs below identify source-reader rows, not OSM objects.

| XYZ | Reader ID | Input vertices | Alternative output vertices |
| --- | ---: | ---: | ---: |
| 5/17/9 | 387 | 20,453 | 2,924 / 3,592 |
| 7/70/37 | 426 | 61,842 | 33,618 / 40,310 |
| 6/34/16 | 628 | 26,197 | 12,563 / 12,822 |

Requested precision scale is **16**. This is actual geometry variation, not compression or feature ordering. All captured variants pass polygon validity; validity alone does not establish preservation.

## Reduced reproduction and ruled-out explanations

- [x] `ocean-repair-replay-v1` runs the original, uninstrumented repair **120 times in a single-threaded JVM**: three exact captured WKBs, eight iterations and five coordinate representations (packed, mutable, cache-primed mutable, copied mutable and coordinate array). Every source/representation produces two normalized geometry variants. No input WKB mutation is observed. Guarded duration is **139.203s**, under a 4-GiB cap.
- [x] `ocean-source-cache-audit-v1`: all 389 calls have unchanged input WKB after repair; no stale coordinate-cache values or lengths are observed before/after. A separate mutable-sequence invalidation concern is not established as the cause and must not be patched speculatively.
- [x] `jts-overlaygraph-order-pilot-v1`: replacing only the graph node map with `LinkedHashMap` is bound to the actual runtime class and still produces both variants in all replay cases. Rejected as a fix.
- [x] `ocean-repair-stage-probe-v1`: eight serial iterations per source show byte-identical zero-buffer outputs each time and byte-identical fixer outputs whenever invoked. **Precision reduction succeeds or fails on the same buffer/fixer WKB**. Source 387's second reduction succeeds 4/8; source 426's succeeds 3/8; source 628's first reduction succeeds 4/8. Other attempts reach the existing expanded-buffer fallback.
- [x] `ocean-reducer-exception-probe-v1` exposes the exception hidden by the reducer's generic `IllegalArgumentException`: **28 `TopologyException: Ring edge missing` occurrences**, thrown in `MaximalEdgeRing.attachEdges`. This diagnostic adds exception printing only; it does not change fallback selection. Compiler was resolved through PATH in this one probe; its command is retained, unlike the fully pinned canonical observer qualifier.

The embedded JTS metadata is **1.21.0-SNAPSHOT**, not an assumed stable release. Inspect the exact SDK source and bytecode. Its hot-pixel coordinate shuffler uses a fresh `Random(13)` and shuffled indices; unseeded randomness is not an established explanation. The failing ring builder is downstream of noding and labelling; the throw site alone does not identify the cause. A race, JIT fault or map-order cause has not been proved.

## Causal node-lookup reproduction and experimental correction

- [x] `ocean-graph-stage-probe-v1` fingerprints the built graph, labelled graph and maximal-ring links. Differences already exist in graph stars before labelling.
- [x] `ocean-graph-edge-probe-v1`: source 387's second reduction has identical ordered edge coordinates and labels in four iterations, but two graph-star links differ. A formerly disconnected edge becomes linked in other iterations.
- [x] `ocean-graph-lookup-probe-v1` compares the original hash-map lookup with a separate coordinate-ordered oracle, preserving the original lookup result. It captures actual misses where queried `Coordinate` and stored `CoordinateXY` have identical XY/hash and `equals` is true; lookup with the stored object succeeds. The typed capture contains 5,121 `CoordinateXY` and 1,825 `Coordinate` graph origins.
- [x] `ocean-node-map-replay-v1` reproduces lookup misses in **100/100** standalone mixed-class trials without any geometry operation. Homogeneous `Coordinate` and homogeneous `CoordinateXY` controls have **zero misses in 100 trials each**. Reflection confirms affected buckets are `HashMap$TreeNode`; reflection is diagnostic only.
- [x] A synthetic **24-point, same-hash** control reproduces the issue in **77/100** mixed-class trials; both homogeneous controls pass. The points are ordinary JTS coordinates, with no hash/equals overrides: `x = 164 + i/16`, `y = 56.3125 - 37*i/64`, `i = 0..23`. This is the committed regression fixture, independent of the large coastal source.
- [x] `jts-overlaygraph-key-pilot-v1` copies graph lookup/storage keys into one concrete `Coordinate` class, retaining all actual edge coordinates/order and original geometry operations. All **120** reduced repairs are stable across five representations, with output vertices **3,592 / 33,618 / 12,563**. All stop after the original invalid-input zero-buffer branch; extra fixer/expanded-buffer fallback is no longer reached in these cases.
- [x] An attempted 18-event reduction of one observed collision bucket does **not** reproduce the issue. Retain `ocean-node-map-minimal-v1` as a rejected reduction, not evidence against the complete or synthetic reproductions; map growth/history affects tree shape.

This establishes an actual mixed-coordinate lookup failure in the graph, beyond the earlier throw-site observation. It does not establish that all possible ocean differences or all library paths are fixed. Replacing `HashMap` with `LinkedHashMap` retained the hash-tree lookup behavior, explaining why the earlier ordering-only pilot did not address this mechanism.

**Adoption is deliberately blocked.** The first always-on candidate (`parallel-stages-development-v15`) passes 225/228 tests but fails three existing `PolygonCoalescerTest` assertions. One expected the old topology failure; two native-fallback fixtures now follow successful JTS fixed-grid union and produce different area/geometry. No expectations were loosened. `coalescer-normalized-key-oracle-v1` exports exact coalescer inputs/outputs and runs three independent GEOS fixed-precision unions concurrently. The new final JTS/coalescer outputs differ from those native unions by symmetric-difference area **1.2578125 / 1.720703125 / 0.287109375** tile-pixel squared for the two Tokyo and Washington cases. Those differences remain unexplained; no new expected fixture is accepted.

The canonical `OverlayGraph` copy is therefore **default off**, choosing the mode once per graph. Explicit JVM opt-in is `-Drbt.experimental_normalized_graph_keys=true`. The normal path retains the original map keys. New tests enable the candidate explicitly and cover every mixed-class node/link, original edge coordinates/Z and independent concurrent graphs. Original coalescer tests remain unchanged. Isolated v16, SHA `d8ef9fd80eaf2003ae9523687484fe6f00d9c039bb7c734592ce82dfadb353eb`, passes **all 228 Java tests**, with the three candidate regressions enabling the fix explicitly. A separately bound SDK negative passes one and fails two of those three tests; the frozen v16 JAR passes all three. The v16 JAR differs from v14 only by `OverlayGraph.class` and its upstream license notice. This is not an opt-in full-profile acceptance. The isolated qualifier also now includes current main resources in the overlay archive, including the new upstream license notice. Any opt-in trial is a diagnostic candidate until reduced native/original and full-profile gates pass.

## Diagnostic observer operations

Canonical sources are `scripts/diagnostics/java/`, qualifier `scripts/qualify-ocean-trace-agent.py`, smoke control `test/tooling/java/diagnostics/OceanTileTraceSmoke.java`. They are outside the production profile source tree. The qualifier pins SDK/profile classes, uses JDK 25's standard class-file API, empty source path and `-implicit:none`, runs with `-Xverify:all`, compares agent-off/on output and checks wrong-class negative cases.

Fresh source-observer qualification, while the primary slot is idle:

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 4096 --seconds 600 --receipt test-output/FRESH-agent.resource.json -- .tools/geo/python.exe scripts/qualify-ocean-trace-agent.py --profile test-output/parallel-stages-development-v14/profile.jar --output-directory test-output/FRESH-agent --source-repair
```

Use a fresh destination. With a concurrent 32-GiB primary, additionally reserve **16 GiB host and 42 GiB primary/other memory** (`--reserve-host-mib 16384 --reserve-other-mib 43008`), retaining the host free-memory guard. Do not overlap another large primary.

Latest successful source qualification is `test-output/ocean-source-trace-agent-v4/qualification.json`, agent SHA `8d913299c9404a6f3a4c7fa7addc940f94d64f14b23e333c3a980dbc8f19ff07`. Original source-repair pair uses the earlier qualified v2 observer; its immutable JAR/source snapshots remain with its receipts. An agent changes runtime bytecode and allocation/timing, even though the profile JAR on disk is unchanged. Agent smoke equality is narrow observer validation, not proof of no timing effects. Pure uninstrumented serial reproduction independently confirms the issue.

Layer capture bounds: 32 selected tiles, 4,096 features per capture, four million commands, 64-MiB frame and 256-MiB compressed budget. Source capture bounds: 4,096 calls, two million vertices, 64-MiB frame and 256-MiB spool reservation. Capture failures invalidate diagnostic acceptance; normal application continuation alone is insufficient. See qualifier receipts for successful and deliberate rejected-class statuses.

## Completed opt-in ocean repeat and native source control

- [x] `ocean-normalized-key-repeat-v1` runs the actual application twice with frozen v16, explicit experimental flag, unchanged source/grid/bounds and four source workers. Both finish in **111.125s / 111.141s**, with peak aggregate commit **5,079,805,952 / 5,208,784,896 bytes**, below the 32-GiB guard.
- [x] Both complete eight-worker archive audits pass **138,826 tiles / 138,826 instances / zero errors**. The complete eight-worker opaque comparison finds **zero repeated ocean payload differences**. Against each retained old main/core baseline it finds **22** changed ocean payloads. These include geometry changes outside the original five-coordinate capture; the three-source explanation does not account for every changed tile. Full source/native/reference attribution stays open.
- [x] `ocean-source-native-key-control-v1` independently executes **GEOS zero buffer then valid-output precision reduction at 1/16**, over the exact three captured source inputs, using three bounded native processes. Every corrected source output is topologically equal to its native result and has **zero symmetric-difference area**. Sources 387 and 426 match normalized WKB exactly; source 628 has equal vertex count and topology but a normalized-WKB representation difference. Do not claim all three WKBs are byte-identical.

The repeated ocean result and these positive native source controls substantially strengthen the candidate. They do not resolve the three separate coalescer/native differences, qualify every changed ocean tile, or accept an opt-in full-core/land-cover run. Production v14 and the default-off path remain the supported baselines. The next reduced investigation should capture coalescer union/round/encode stages separately, hold binary union inputs and reduction tree fixed when comparing JTS with GEOS, and avoid confusing a whole-collection kernel/tree difference with a node-lookup regression.

## Next implementation phases

- [x] **PR-01 — Locate the first unstable internal stage.** Replay the three reduced WKBs, fingerprint noded edges, graph labels and maximal-ring links before/after each stage. Preserve edge orientation, coordinate bits, labels, order and corresponding failure. Keep probes bounded; no country rebuild is needed to iterate. Check class binding and exact SDK source/bytecode. Do not assume the exception's throw site caused the malformed graph.
- [ ] **PR-02 — Identify a narrow fix.** A narrow normalized-key correction has stable reduced results, but broader coalescer/native differences are unresolved. Test one causal change at a time. A newer/stable library experiment must pin its immutable artifact/checksum and separately audit every affected geometry path. Do not force the half-grid expanded-buffer fallback merely to obtain repeatability; it changes shapes. Do not promote the rejected map-order pilot.
- [ ] **PR-03 — Qualify reduced correctness and concurrency.** Repeat across serial/parallel execution, fresh JVMs and coordinate representations; account for rings, holes, area and detail using original/native reference behavior. Stable bytes and valid topology are necessary but insufficient alone.
- [ ] **PR-04 — Adopt and rerun country gates.** Keep unmodified baselines. Repeated complete ocean comparisons must cover all 138,826 payloads; all 53 unaffected core layers must retain conservation, full QA/source checks and five-style/native/context controls. Re-run supported full-country generation with measured CPU/memory before profile promotion.
- [ ] **PR-05 — Resume scale/performance gates.** Follow `landcover-throughput-next-steps.md` and `planet-parallelism-plan.md`: measure remaining serial stage time, batch tiny tasks, qualify largest components/source preparation, then Europe before planet. Single native operations remain indivisible unless a new exact-kernel proof supports decomposition.

## Evidence locations

`evidence/ocean-precision-reduction-20261025.json` indexes the compact verification reports and a complete capture manifest. Important generated directories:

- `core-parallel-qualification-v1/`: complete unaffected-layer proof.
- `ocean-main-bootstrap-v1`, `ocean-main-bootstrap-v2`: actual entry-point commands/resources and complete opaque ocean comparisons.
- `ocean-layer-trace-comparison-v1/`: pre/post-coalescing comparison.
- `ocean-source-repair-comparison-v1/`: matched source calls and exact WKB paths/hashes.
- `ocean-source-repair-trace-v1`, `ocean-source-repair-trace-v2`, `ocean-source-cache-audit-v1`: bounded raw captures, summaries, commands and resources.
- `ocean-repair-replay-v1`, `ocean-repair-stage-probe-v1`, `ocean-reducer-exception-probe-v1`: standalone source/classes/commands and terminal results.
- `jts-overlaygraph-order-pilot-v1`: rejected experiment and runtime binding proof.

These paths are under `test-output/`. Do not overwrite or relabel diagnostic outputs as accepted country data. Production tests remain **225 Java / 45 Node / 115 Python** from the accepted v14 qualification; new observer smoke/negative controls are separate diagnostics.
