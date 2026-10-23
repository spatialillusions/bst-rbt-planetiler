# Land-cover source failures and VW performance controls

**Later 23 October original-execution result:** [WSL/Imposm operations](wsl-imposm-oracle-operations.md) resolves the raw duplicate-edge ambiguity through original normal ABT-generated import: both relations produce valid polygons. The other 52 targets reject original ring assembly; no source waivers were added automatically. A focused default-off Java pilot preserves duplicate members/joins and recovers the two source geometries; all 1,843 Stockholm tiles remain byte-identical. The broader pilot changes 227 tiles and is not adopted. The old global process described below was cancelled for the authorized restart; do not resume it in place.

23 October 2026. Supplements P4/P6/P8/P9 in the [implementation plan](implementation-plan.md). The ordinary global land-cover attempt remains diagnostic and **unaccepted**. This work separates source assembly failures from an independently measured simplification bottleneck. Neither changes active jobs' frozen artifacts or weakens their rejection gates.

## Current global attempt

Manager 20768 / Java 15340, source SHA `cfeb4fffefaa4b3b7903e653068b38ee2596e50a8f62ae97379c82231ef79d94`, profile `4694bb716297910b89d425b8f8e3507acef3b2e05fd7922310e4019d69320daa`, completed OSM pass two at **1:34:58** elapsed and entered deferred joins. Approximately 132 million tile-feature rows were staged. **54 relations failed area assembly**; the completed source/member checks had already established full reference coverage. These failures require individual diagnosis before publication. The process was still live inside `SpatialStore.update` / `DeferredLandcover.finish` during the last thread dump. Quiet deferred-stage logs do not mean it has stopped.

The independent building manager 22224 continues separately; 522/1,024 owners were most recently observed. These are historical snapshots: verify PID creation time/command, work receipts and current logs before taking action. No source-exception/config changes may be made while active managers pin those files.

## Phase S1 — Complete raw source evidence

- [x] Extract all 54 logged relations recursively from the exact source, retaining every referenced node, way and nested relation.
- [x] Independently check every reference, inspect raw endpoint graphs, and run native libosmium area assembly.
- [x] Freeze the two duplicate-edge ambiguities as small raw fixtures for an actual original-Imposm control.
- [ ] Run the pinned original Imposm assembler on ambiguous cases; classify its actual output/error before implementing a converter correction or reviewing any exception.
- [ ] Complete each source-specific diagnosis, preserve the exact parent SHA/ID/diagnostic scope, and rerun the complete family with strict unresolved-loss rejection. Native rejection alone cannot close this task.

The reusable [audit command](../scripts/audit-osm-relations.py) is read-only with respect to inputs/configs. It writes a fresh work directory under `test-output`, hashes the entire source, extracts complete subgraphs, calls `osmium check-refs -r`, records every raw relation/member/endpoint graph, then executes the independent native exporter. It performs no snapping or repair and **never approves a source exception**.

Its limits are explicit: at most 1,000 positive unique signed-64-bit IDs, one GiB extract, four GiB work, 304 GiB default free-space reserve, 30 minutes per native stage, two million parsed nodes, 200,000 ways/five million way-node references, 10,000 relations and 200,000 exported features. Quadratic nearest-gap diagnostics stop above 2,000 odd endpoints. The process-tree helper terminates only children launched by that invocation if a guard fails. Complete graph/reference checks reject missing data. The endpoint interpretation is deliberately conservative: even degrees do not prove a polygon, and odd endpoints do not rule out separate usable closed parts.

Actual audit `test-output/source-audits/global-landcover-v1/audit.json` is complete:

| Evidence | Observed result |
|---|---|
| Extract bytes | 1,350,419 |
| Raw objects | 181,457 nodes / 2,590 ways / 55 relations (54 requested plus a dependency) |
| Way-node references | 184,021 |
| Missing references | 0 |
| Native geometry assembly errors | 54 |
| Requested relation areas emitted | 0 |
| Source exceptions approved | 0 |

The native exporter also emits independently tagged member-way polygons. Its `type_id` area IDs use `a` plus the internal area ID (twice the original relation ID plus one for relation areas); do not confuse those member-way features with a successfully assembled requested relation. Preserve both stdout and stderr; actual errors here are in `export.stderr.log`. The [compact audit evidence](evidence/landcover-source-audit-20261023.json) retains tool/source hashes, stage receipts, per-relation graph summaries, exact encoded-ID convention and limitations.

Fifty relations have odd endpoint nodes (one has only an inner-role member). Two more, 8757294 and 18765106, consist of two-node ways traversing the same edge, giving no area. The remaining **21369761 and 21409253** contain duplicated edge members alongside potential cycles. They must be checked against original Imposm's joining, ring selection and MakeValid, because choosing a different cycle can change whether useful geometry survives. A native libosmium error is corroboration, not proof of identical Imposm behavior. Imposm's [pinned ring implementation](https://github.com/omniscale/imposm3/blob/3d25f252a2d7627e1a2600b281c46cc8ec183698/geom/ring.go) and [relation assembly](https://github.com/omniscale/imposm3/blob/3d25f252a2d7627e1a2600b281c46cc8ec183698/geom/multipolygon.go) are the relevant original algorithms.

The frozen [raw duplicate-edge PBF](../src/test/resources/fixtures/landcover-duplicate-edges.osm.pbf) is **1,354 bytes**, with 114 nodes / 14 ways / two relations / zero missing references. Its [metadata](../src/test/resources/fixtures/landcover-duplicate-edges.metadata.json) pins the full-parent/source/subgraph/tool hashes and purpose. It deliberately contains **no accepted Imposm result**. Its regression protects the original complete context and duplicate membership, without making the current SDK's rejection a golden truth.

Reproduce the full source audit from the checkout root, with fresh output names:

```powershell
$audit=Get-Content development-docs/evidence/landcover-source-audit-20261023.json -Raw | ConvertFrom-Json
$relationIds=[string[]]@($audit.cases | ForEach-Object { $_.relation.ToString() })
[IO.File]::WriteAllLines((Join-Path (Get-Location) 'test-output/FRESH_RELATIONS.txt'),$relationIds,[Text.UTF8Encoding]::new($false))
.tools\geo\python.exe scripts/audit-osm-relations.py `
  --input test-data/extracts/global-landcover-v1.osm.pbf `
  --expected-input-sha256 cfeb4fffefaa4b3b7903e653068b38ee2596e50a8f62ae97379c82231ef79d94 `
  --relations-file test-output/FRESH_RELATIONS.txt `
  --work-directory test-output/source-audits/FRESH_AUDIT --reserve-free-gib 304
```

The optional real ABT/Imposm/SQL/Tippecanoe environment is still governed by [ORACLE-01–07](abt-oracle-and-upstream-regression-plan.md). This audit is usable on Windows before a WSL distribution is ready.

## Phase V1 — Preserve JTS semantics while avoiding repeated full scans

The global pass-two thread dump at `test-output/global-landcover-pass2-threads-v1.txt` shows its final two workers spending their CPU in `VWLineSimplifier.simplifyVertex`, called by `LandcoverLayers.simplify`. Each had accumulated roughly 4,570 CPU seconds when sampled. The pinned JTS implementation scans all remaining vertices for every removal. The [JTS API documentation](https://locationtech.github.io/jts/javadoc/org/locationtech/jts/simplify/VWSimplifier.html) also identifies performance as unfinished. Actual comparisons below use the **JTS 1.21.0 snapshot bundled in the pinned SDK**, not the older documentation's binary.

`--landcover-simplifier=heap` enables an optional indexed minimum-area queue, implemented in [RbtHeapVW](../src/main/java/org/locationtech/jts/simplify/RbtHeapVW.java). Default remains `jts`; `.build.json` records the selected mode. The package location permits reuse of JTS's **unchanged package-private geometry transformer**, preserving component traversal, ring collapse and coordinate factories. The current `GeometryFixer` call still follows raw simplification. SDK acquisition is already checksum locked; an SDK upgrade must rerun these private-API and equivalence controls.

The queue preserves the existing policy: both endpoints survive, a removal requires area strictly below squared tolerance, equal areas choose the earliest surviving original vertex, and each change updates only the two neighboring triangle areas using JTS's own `Triangle.area`. It adds no monotonic effective-area rule. Consecutive duplicates, deep coordinate copies and nonselected nonfinite triangle areas match the original controls. The queue has one indexed entry per active vertex, avoiding stale-entry growth: O(n log n) queue work and O(n) arrays rather than repeated full scans. The arrays use approximately 24 bytes per input vertex, separate from coordinate objects/copies and later geometry repair.

The experimental path rejects a coordinate sequence above **two million vertices**, negative/nonfinite tolerance or nonfinite squared tolerance. It does not truncate or split source geometry. Keep this new bound visible when evaluating larger real inputs. These semantics target the existing JTS path; numerical equivalence to actual PostGIS VW/MakeValid remains a separate fidelity gate.

- [x] **VW-01:** Independent original-binary oracle: compare 1,200 seeded equal-area, duplicate, collinear and fractional-coordinate cases; strict threshold neighbors; holes/multipolygons/collapse/invalid geometry; packed sequences, Z values and unchanged inputs. Raw and GeometryFixer output WKB agree exactly.
- [x] **VW-02:** Exercise a 100,000-coordinate equal-area stream and reject invalid limits, including squared-threshold overflow.
- [x] **VW-03:** Complete same-artifact off/on regional builds, full archive validation and every-tile byte/feature-sequence comparisons for Stockholm and Tokyo.
- [ ] **VW-04:** Capture the largest real original source/cascade coordinate sequences, compare exact results where the original runtime is feasible, and verify the new sequence budget against global inputs. Avoid inventing an expected result for an unexecuted large original control.
- [ ] **VW-05:** Run guarded global generation only after source/union handling is reviewed, measure total preparation/build cost, and decide whether to adopt the heap mode. The active ordinary global attempt remains frozen.

## Measured kernel and regional results

The [portable Java performance control](../test/oracles/jts/HeapVwPerformanceControl.java) uses collinear sequences, known exact endpoint results, a warmed JVM, a 512 MiB heap and two active processors. Concurrent primary jobs remain running. Timed regions cover simplification only; WKB equality is checked afterward. Windows thread CPU timing is coarse and can report zero for millisecond operations.

| Input coordinates | Original JTS milliseconds | Heap milliseconds | Exact output |
|---:|---:|---:|---|
| 10,000 | 115.29 | 2.79 | Same two endpoints |
| 20,000 | 396.51 | 3.99 | Same two endpoints |
| 40,000 | 1,989.84 | 10.57 | Same two endpoints |
| 1,000,000 | Not executed | 314.43 | Expected two endpoints |

These are synthetic worst-case kernel observations, not a measured planet speedup or an ABT hardware comparison. The [evidence](evidence/landcover-vw-control-20261023.json) retains the control source, original SDK/class hashes, command limits and result WKB hashes.

Reproduce with a fresh report path; source filename/class names must retain their case:

```powershell
. ./scripts/Use-Toolchain.ps1
javac -cp 'target/classes;.tools/planetiler/planetiler-d88cf89.jar' `
  -d test-output test/oracles/jts/HeapVwPerformanceControl.java
java -Xmx512m -XX:ActiveProcessorCount=2 `
  -cp 'test-output;target/classes;.tools/planetiler/planetiler-d88cf89.jar' `
  HeapVwPerformanceControl test-output/FRESH_VW_PERFORMANCE.json
```

The measured regional artifact is `23904a0e4ef872add0ef8ef382a2fcf98ea798ae86c2696179fe338b5a50e68a`, retained in `test-output/heap-vw-regional-controls-v1/frozen-profile.jar`. Both modes use two GiB heap/four workers, sorted mapped nodes, ordinary JTS union and tiny-polygon reduction off. Both selected layers are built at z4–13. The same full selected Stockholm source and same Tokyo regional parent are used within each pair; this tests implementation equivalence, not global context completeness for Tokyo.

| Regional pair | Complete QA per mode | Every stored tile | Generation seconds, JTS / heap |
|---|---|---|---|
| Stockholm | 1,843 tiles / 178,387 features / zero errors | Byte-identical, same feature sequence | 83.53 / 84.76 |
| Tokyo | 118 tiles / 28,803 features / zero errors | Byte-identical, same feature sequence | 91.00 / 92.32 |

There are zero processing/SDK failures in both pairs; inspect retained source-audit fields too. Global joins/disk work overlap these runs. **No regional end-to-end speedup is established.** The small regional inputs do not reproduce the global long-ring bottleneck. New outputs retain the ordinary geometry; no additional visual improvement is claimed or needed to prove byte equality.

To reproduce a regional pair, freeze one successfully built jar via `RBT_PROFILE_ARTIFACT`, then use `Measure-Rbt.ps1` with the same source/bounds/zooms and `--landcover-simplifier=jts` or `heap`, changing only fresh run/output names. Stockholm input is `stockholm-landcover-v1.osm.pbf` (SHA `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`), bounds `17.4,58.9,18.9,59.8`; Tokyo is `tokyo-base.osm.pbf` (SHA `e06e92169fd657d897ea1b439da145f59381bb04a82f68e372f8982510c2f7fe`), bounds `139.55,35.55,139.9,35.85`. Fully validate both before using `compare-generated-archives.mjs --require-sequence`.

Regional control lifecycle: two GiB output/eight GiB scratch caps per run, 304 GiB disk reserve and four GiB available-RAM floor; only owned children may be stopped. The existing ordinary independent-family wrapper intentionally does not expose the experimental simplifier flag. Do not pass it through unrelated environment settings or change a live job's pins.
