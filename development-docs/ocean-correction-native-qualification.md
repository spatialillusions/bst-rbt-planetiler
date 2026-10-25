# Ocean correction: native qualification and remaining adoption work

**Later implementation:** [Explicit mode signing and context qualification](graph-key-mode-operations.md) now completes OC-03 through OC-05, with 242 Java / 127 Python tests, both-mode regional/native conservation and actual Java/Python dam-context checks. [Complete country-core attribution](country-core-uniform-qualification.md) now passes, including three newly discovered built-up cases; uniform land cover is running and final family/style adoption remains open. The phases below reflect completed implementation.

25 October 2026. The reduced geometry investigation is complete for the observed 22 ocean changes. The correction remains **default off**. This does not accept a new country profile, establish original ABT parity, or admit Europe/planet generation. Shared geodata relocation is complete; use [the central storage layout](geodata-storage-operations.md). All jobs recorded below are terminal.

## Completed evidence

The junction-aware profile has SHA-256 `da9057a53530146b924e6a54c5709ebe4f1ab0b61dca47f99222ec3acad46cc7`. The v17, v18 and successful v20 qualifiers produce the same entire production JAR: this investigation adds tests, fixtures and diagnostic comparison tooling, without changing production geometry code. The v20 qualifier passes **238 Java tests**, with zero failures/skips. The full tooling suite passes **122 Python tests**; the existing **45 Node tests** passed during storage qualification and maintained Node code has not changed since then. Stable `target/` remains unchanged.

| Control | Result | Local evidence under `test-output/` |
| --- | --- | --- |
| Tokyo canonical/default and Washington stage isolation | Geometry differences arise during union; rounding/encoding preserve the corrected union | `coalescer-stage-isolation-v1/` |
| Actual binary union trees, three existing fixtures | All **75,422** operations match normalized native GEOS WKB on identical left/right operands and grid | `coalescer-union-tree-control-v2/`, optimized verifier `coalescer-union-tree-control-v3/` |
| Same JTS kernel with alternative grouping | Grouping changes rounded geometry; arbitrary repartition is rejected | `coalescer-reduction-order-control-v1/` |
| Independent native root fixtures | Original polygon-only extraction produces exact final union/fix/snap/decode geometry for all three cases | `coalescer-native-root-fixtures-v2/` |
| Source capture over every changed ocean tile | **1,186** corresponding input WKBs exact; **50** repaired outputs change across **19** tiles | `ocean-all-residual-capture-v1/`, `ocean-all-residual-comparison-v1/` |
| Native source repair | All 50 corrected repairs topologically equal with zero symmetric-difference area; **45** normalized WKBs exact, five representation differences | `ocean-all-residual-native-source-v1/` |
| All 22 corrected tile coalescers | Exact captured command/ID/tag/carrier/scale replay; all **4,218** actual binary unions match normalized native WKB; all 22 polygon-only native roots match final decoded geometry | `ocean-all-tile-coalescer-native-v1/` |
| Complete ocean archives | Every **138,826** corrected observed payload matches the uninstrumented corrected run; 22 differ against each retained old baseline; full archive QA passes | `ocean-all-residual-archive-v1/`, corrected comparison `ocean-all-residual-archive-v2/` |

The three remaining changed tiles, **8/143/69, 9/285/147 and 11/1092/520**, have identical pre-coalescer feature sequences. Their changes arise in coalescing and are included in the 22-tile native controls. All selected final attribute sequences and numeric carriers agree. Captured `z_level` is a Java `Long`; JSON's small integer inference must not silently change it to `Integer`.

These controls explain the observed changes through the corrected graph lookup and original precision/union paths. They do not demonstrate that the corrected collection result equals ABT's full PostGIS/Tippecanoe pipeline.

## Why a whole native collection union was a misleading oracle

The exact SDK embeds JTS `1.21.0-SNAPSHOT`; its cascaded polygon union recursively combines an STRtree with capacity four. GEOS 3.14.1 constructs an index with capacity ten, flattens its items, then uses balanced binary union. Its fixed-precision unary union supplies a precision strategy to that collection algorithm. See the primary sources for [GEOS collection grouping](https://raw.githubusercontent.com/libgeos/geos/3.14.1/src/operation/union/CascadedPolygonUnion.cpp) and [fixed-precision unary union](https://raw.githubusercontent.com/libgeos/geos/3.14.1/src/operation/overlayng/UnaryUnionNG.cpp).

Our controlled grouping experiment changes geometry while holding the corrected binary kernel and grid fixed. Combined with exact native matches for every actual binary operation, this attributes the earlier whole-collection disagreement to the collection recipe rather than a demonstrated faulty binary union. This is an inference supported by those controls; the diagnostic alternative trees do not reproduce or replace GEOS's complete ordering.

Retain the original polygon-only extraction after union. Binary overlay can return collapsed linework alongside polygons. Comparing that unfiltered root with a polygon coalescer incorrectly reports extra vertices. The independent native root controls apply the original extraction, without changing production behavior.

## Maintained regressions and reproduction

`NormalizedGraphCoalescerTest` adds three existing Tokyo/Washington cases, three ocean cases and a four-worker/eight-call Washington control. Independent expected WKBs and source hashes are in `src/test/resources/fixtures/coalescer-fixed-tree-native.json`. Native fallback is disabled; tests assert complete geometry, area, vertex count, IDs, tags and scale, with no native/topology fallback counters. Existing `PolygonCoalescerTest` expectations are unchanged.

The explicit original-SDK binding negative failed all four tests in the initial test set, while the corrected binding passed all four. The expanded seven-test set passes in the complete v20 suite; do not describe the older negative control as seven tests.

`scripts/compare-ocean-source-captures.py` uses four bounded workers by default. It checks complete source identities, full-width decimal ID carriers, input immutability, WKB lengths/hashes, selected layer sequences and attribute carriers. Run against immutable successful captures in a fresh destination:

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 4096 --seconds 600 --receipt test-output/FRESH-ocean-comparison.resource.json -- .tools/geo/python.exe scripts/compare-ocean-source-captures.py --reference-directory test-output/ocean-all-residual-capture-v1/legacy --candidate-directory test-output/ocean-all-residual-capture-v1/corrected --output-directory test-output/FRESH-ocean-comparison --threads 4
```

The [checked-in evidence index](evidence/ocean-correction-native-20261025.json) records frozen diagnostic sources, actual commands, resource receipts, raw captures and native frames. Read their hashes before reproducing. They are diagnostics, not supported country producer recipes. Generated scripts under `test-output` now resolve physically under `D:/geodata`: fresh Python launchers should use the checkout working directory explicitly; generated Node modules must import maintained checkout modules through explicit pinned file URLs. Preserve archived scripts unchanged.

Native trace controls use three workers with bounded 2-GiB child processes and 8-GiB aggregate jobs. Java trace capture limits include 125,000 calls per case, 500,000 input vertices, 16-MiB frames and a 1-GiB aggregate spool. Respect [host memory admission](host-memory-budget.md); an 8-GiB helper must not overlap the existing 32-GiB primary plus host/other reservations. No country build is needed to repeat reduced controls.

## Rejected controls retained for review

- `coalescer-union-tree-control-v1`: the 20,000-call capture cap is smaller than the real fixtures. Its partial capture is not accepted; v2 closes complete coverage.
- `coalescer-native-root-fixtures-v1`: omitted the original polygon-only extraction; replaced by v2, without editing the failed evidence.
- `ocean-all-residual-archive-v1`: generated Node relative imports followed the physical central output path and failed module loading. Both full QA scans passed there; v2 fixes imports and performs the complete comparison using those exact QA receipts.
- `parallel-stages-development-v19-ocean-oracle`: three newly added ocean tests ran before their typed fixture metadata existed and failed. Fixture conversion had rejected a mistaken all-string tag assumption. Corrected carrier preservation and v20 pass all 238 tests. No test was disabled.

## Junior implementation phases

- [x] **OC-01: Attribute reduced geometry.** Preserve exact input/output source captures, binary operands, native root extraction and complete ocean archive comparisons. Completed above; no new production default.
- [x] **OC-02: Add independent regressions.** Check fixture SHA provenance and keep legacy/fallback tests. Completed: 238 Java / 122 Python pass; original-SDK negative is retained.
- [x] **OC-03: Make graph-key mode part of supported recipes.** Add an explicit `--jts-graph-keys=legacy|uniform` option, default `legacy`. Set the underlying property from that option so an external JVM property cannot silently change a managed build. Record `jtsGraphKeys` in the actual build manifest. Forward, sign and verify it in independent-family and country-core controllers. Reject profiles lacking the required capability before expensive input inventory. Test invalid values, manifest mismatch, omitted mode, external-property override and child command propagation.
- [x] **OC-04: Bind dam/source context to mode.** Add the same explicit option to `PrepareDamContext`; update Java and Python context identities together. Preserve the existing legacy identity contract; use a versioned identity for uniform mode. Test that identical profile/source with different graph modes cannot reuse context, and that old legacy contexts remain valid only in their supported path. Do not rewrite old signed manifests.
- [x] **OC-05: Qualify the managed candidate regionally.** Freeze a new profile/recipe, run complete suites and actual bounded regional generation. Default legacy must conserve existing opaque payloads; uniform mode must satisfy the new native regressions. Verify the actual manifest, source/context identities, counters and all layer carriers before promotion to a country trial.
- [ ] **OC-06: Repeat Sweden integration.** Build a fresh exact-profile/mode dam context, then serialize core and land-cover jobs under the 32-GiB aggregate cap. Full QA and source/native evidence are mandatory. Compare all 53 previously unaffected core layers, all ocean payloads, and all land-cover/native operations. Inspect every additional difference and all five styles with correct context. Keep old accepted outputs available.
- [ ] **OC-07: Resume scale gates.** Complete largest-task and remaining CPU utilization/source preparation work, assemble the full optional-terrain basemap, and close original/US/native/style/context acceptance before Europe. Admit planet only after the existing capacity and fidelity gates. Shared storage completion does not waive these gates.

**Historical pre-implementation warning, resolved by the linked explicit-mode implementation:** Do not use the JVM property alone in a supported country recipe. The earlier manifests/cache identities did not record it. Diagnostic scopes above record it explicitly. The next implementation entry points are `RbtMain.java`, `PrepareDamContext.java`, `DamDependencyIndex.java`, `scripts/build-independent-family-parallel.py`, `scripts/build-country-core-parallel.py` and `scripts/lib/core_family.py`.
