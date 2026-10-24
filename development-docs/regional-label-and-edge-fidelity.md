# Regional label placement and clipped forest edges

24 October 2026. This continues the [complete regional original-ABT comparison](regional-landcover-oracle-operations.md). The goal remains complete RBT-like planet output on the existing [64 GiB host](planet-hardware-goal.md), with longer runtime acceptable. These controls cover the two land-cover layers, not all 59 basemap layers or planet capacity.

## Results and limits

The unchanged complete Stockholm family PBF is 13,636,782 bytes, SHA `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`. Both pipelines retain every feature's overhanging geometry with world bounds, zooms 4–13. Native ABT uses the original pinned Imposm, SQL, OGR/Tippecanoe and bundler. The original archive has 2,181 tiles, 174,279 polygon instances and 7,981 label instances.

| Comparison | Exact polygon instances | Candidate polygon instances | Exact label instances | Missing candidate tiles |
|---|---:|---:|---:|---:|
| Previous regional candidate | 173,867 | 174,112 | 7,970 | 1 |
| Node-lattice point placement | 173,867 | 174,112 | 7,981 | 1 |
| Point placement plus winding pilot | 174,017 | 174,262 | 7,981 | 0 |

The winding pilot recovers **150 exact original polygon instances**, with no additional unmatched candidate instances. **262 reference-only / 245 candidate-only polygon instances** and 492 polygon tile-sequence differences remain. These are rendered instances, not counts of lost OSM source objects. The label layer matches every exact attribute, canonical path and feature sequence. Canonical comparison retains every vertex but ignores equivalent ring origins/directions and multipart order. Compressed byte identity, textured-fill command equivalence, final visual acceptance, default adoption and global acceptance remain open.

The final packaged profile is `cc5ed155f81435167952e5b3c92e14d02f10f7332c348d2f1870c0a76d496183`. The managed archive is `test-output/candidates/regional-point-and-edge-v1.mbtiles`; work and complete QA are under `test-output/independent-families/regional-point-and-edge-v1`. It reproduces the table's last row and passes complete archive QA with zero processing/SDK/source losses. Tests pass **199 Java / 65 Python / 39 Node**, with zero Java skips. Final ordinary controls preserve all **1,961 compressed tile blobs / 207,190 features**. Cache reuse passes; changing point placement rejects provenance and leaves the successful archive unchanged. [Evidence with 41 retained artifact hashes](evidence/regional-label-and-edge-20261024.json).

An exact per-tile multiset audit confirms **zero previously matching original polygons lost and 150 gained**. One previously unmatched shape changes to a different unmatched shape; the unmatched candidate total stays 245. Against the entire one-worker original execution the same geometry/attribute counts hold, with 489 polygon sequence differences rather than the two-worker baseline's 492. Neither complete polygon sequence matches; there is no per-tile baseline mixing.

The building manager remains live at **804/1,024 owners**, observed 2026-10-24T08:45:24.8172556Z. All 21 frozen building pins still match. That manager's profile and settings remain unchanged; this is a process/progress snapshot, not a new full-assembly audit.

## Why the labels differed

Four complete real ways and relation 3389063 isolate the three affected names: Kilingholmen, the forest Kalvholmen, and Slåtterängen. The second Kalvholmen wood polygon and Nytorps gärde provide unchanged controls. Their original tiny fixture is `src/test/resources/fixtures/landcover-point-placement.osm.pbf`, 3,779 bytes, SHA `e5853d343b4a2e63e99ab6b52a20f52ebba4edf9f5fa2c7562b5ddbbc605dae3`.

JTS and native GEOS choose the same point from the same converter geographic coordinates. Very small geographic/world/geographic round-trip differences can instead change the interior-point scanline and shift the chosen label visibly. Recovering the original decoded Imposm node lattice matches all five independent PostGIS source points and closes all 11 regional tile-instance differences.

`--point-placement=imposm` enables the experimental recovery in `RbtGeometry`. It requires `--node-coordinates=imposm`. Only actual OSM way/relation geometry is eligible; auxiliary geometry is preserved. A coordinate is restored only when it lies within **16 ULPs of 180 degrees** of a decoded node value. Repair-created intersections away from the lattice are preserved. Source geometry is copied before modification. The default remains `planetiler`.

The new value is recorded in `.build.json`, optional archive metadata, the managed family signature and the generation command. Python accepts `--point-placement`; the PowerShell launcher accepts `-PointPlacement`. An older frozen profile without the receipt field rejects rather than silently claiming the option ran. Preserve old signed archives and use fresh work/output paths; these helper changes intentionally invalidate older managed cache signatures. The independent building manager's 21 frozen pins are unchanged.

## Why the forest edge disappeared

The missing tile is **12/2244/1214**, from actual relation **7472640**. Its complete unchanged graph contains 3,696 nodes, 45 ways and one relation; Osmium verifies every reference. `landcover-regional-edge.osm.pbf` is 28,250 bytes, SHA `b4f9eb4612f6e56d2be409af21f33de07beef24b5d09b2b7618865efbc3878b4`.

The original SQL z12 geometry and the converter's pre-render geometry have identical canonical world32 coordinates and the same area attribute, 61,290,936. The source graph and simplification therefore explain neither this particular missing tile nor its recovery. A clipped exterior with self-intersections can produce conflicting highest-vertex and signed-area orientation tests. Using the highest-vertex result before the signed-area tiny-polygon reducer can reverse that exterior; the reducer then treats it as an orphan hole and removes it.

`CemeteryTinyPolygons` now uses signed-area winding when the explicit Tippecanoe polygon-grid mode is active. Other grid modes retain their previous orientation rule. The original unmodified reducer/kernel stays in use. A separate `VectorGeometry.decodeSignedArea()` overlay method interprets these intermediate raw rings with that same signed-area rule. Ordinary SDK decoding and its assertions remain unchanged. This matters because the raw clipped ring can violate the SDK's highest-vertex winding assumption before repair, even though its signed-area exterior is correct. The regression runs with Java assertions enabled; no assertion is disabled to accept the intermediate ring.

The retained pre-encoding input and independent original tile assert every restored edge vertex. An initial regression capture occurred after intermediate serialization, which changed the orientation test's input; that test failed. The corrected capture records the actual clipped input before winding normalization and serialization. A first focused command failed to invoke Maven because its PowerShell execution policy was not set; its zero shell exit was not a passing test. The corrected command requires terminating shell errors, successful Maven output and an actual test count. That focused regression now passes. The failed full-suite/focused logs remain in ignored diagnostic directories.

The first isolated original run completed import/SQL but failed exporting the empty label layer: the forest has no name. The successful fresh run explicitly exports/bundles `landcover_polygon` only, with unchanged original commands and input. It is not a two-layer export proof. That run has 46 tiles / 102 polygon instances; the corrected diagnostic candidate matches 99 exactly, with three instances per side still different. Keep the full original fixture for those remaining lower-zoom investigations. Both attempts stop their private database and owned cgroup; never overwrite the failed receipt.

## Reproduce and verify

| Retained local artifact | Purpose |
|---|---|
| `test-output/candidates/regional-point-and-edge-v1.mbtiles` and `.family.json` | Final complete regional candidate and signed development receipt |
| `test-output/point-and-edge-regional-v1` | Both native comparisons, exact-match preservation audit and cache controls |
| `test-output/point-and-edge-controls-v1` | Final unchanged ordinary Stockholm/Tokyo archives, QA and byte comparisons |
| `test-output/final-geometry-validation-v2` | Successful full 199-test Java build and managed/default workflow logs |
| `test-output/abt-oracle/regional-edge-v1` / `regional-edge-v2` | Failed empty-label export and successful fresh polygon-only original execution |
| `src/test/resources/fixtures/landcover-regional-edge-original-tiles.json.gz` | All 102 independent original instances, including the three still-unmatched lower-zoom cases |
| `src/test/resources/fixtures/landcover-edge-clipped-input.json` | Actual pre-encoding winding-conflict input and source/proof identities |

Ignored artifacts must be preserved alongside the tracked evidence hashes. An absent large local archive is not recreated by checking out the Markdown or fixture expectations alone.

1. Run `powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Build.ps1`. The Java suite includes all five independent PostGIS points, both hemispheres and Mercator latitude controls, preservation of off-lattice intersections, incompatible-mode rejection, all 47 isolated original tile features, the earlier 97/1,312 original-feature controls with the new mode, and the real clipped-edge regression. Native-dependent checks require the pinned GIS environment and must not silently count skips as passes.
2. Use [managed family reproduction](managed-landcover-mode-operations.md) with the existing complete Stockholm family input and a **fresh** output/work pair. Add `--point-placement imposm` to the seven experimental settings already documented there. Keep world bounds, sorted-table mmap nodes, four threads and a 2 GiB heap for this regional control. Retain the existing 64 GiB free-space reserve plus 80 GiB concurrent-job allowance; these are disk reservations, not heap allocations.
3. Verify the final `.family.json`, `.build.json`, full archive validation and all source/profile/helper hashes. Then run `compare-generated-archives.mjs --require-sequence` against both complete native regional executions. Do not mix per-tile native ordering variants or treat the known native-worker ordering variation as a blanket waiver.
4. Run the ordinary Stockholm/Tokyo controls at the same input/bounds/options as their stored baselines. Require all 1,843 / 118 compressed tile blobs and every feature sequence unchanged, plus full QA and zero processing/SDK/source losses.
5. Run `python -m unittest discover -s test/tooling -p "test_*.py"`, the Node tooling suite, repository/contract checks and PowerShell parsing. Use durable separate stdout/stderr logs: PowerShell native stderr redirection can otherwise report a misleading shell failure or lose a traceback.
6. Reuse a completed managed request and require checked `CACHED` output. Change only point placement and require provenance rejection with the original archive unchanged. Never edit a saved signature to pass this test.

## Work packages and exit gates

- [x] **LE-01:** Freeze actual label graphs, native source points and original tile expectations with source/license provenance.
- [x] **LE-02:** Implement explicit point-placement mode, managed forwarding/signatures and numerical/source-immutability controls.
- [x] **LE-03:** Verify all 7,981 complete regional labels and preserve the original 97/1,312-feature controls.
- [x] **LE-04:** Identify the missing edge's source, retain its complete graph, execute unchanged original SQL/export and distinguish empty-label export failure from converter geometry failure.
- [x] **LE-05:** Isolate the pre-encoding winding conflict and restore the exact original edge tile in the local pilot.
- [x] **LE-06:** Complete final packaged managed regional QA, unchanged ordinary-region controls, cache tests and final evidence hashes; retain this implementation/checkpoint in Git.
- [ ] **LE-07:** Trace the remaining 262/245 polygon instances through source assembly, source cascade, dissolve, clipping and final encoding. Start with the three remaining instances in the isolated edge fixture; retain exact area bits and uncut shapes at each stage.
- [ ] **LE-08:** Re-render representative low/high zooms in all five supplied styles, including recovered clipped forests, holes, seams and label collisions. Keep native-repeat controls for pattern/command differences; no visual tolerance is adopted here.
- [ ] **LE-09:** Expand original same-input tests beyond Stockholm, complete the 52 individually scoped original assembly rejections, resolve the separate default Tokyo built-up repair case, and adopt defaults only after those gates pass.
- [ ] **LE-10:** Demonstrate complete planet joins/families/assembly/QA on the existing host. Largest connected forests and water groups remain unproven; arbitrary spatial cuts that change geometry do not satisfy this gate. The independent building job continues with its original frozen profile.

This checkpoint does not restart the cancelled global land-cover work in place. A future attempt requires fresh work/output, complete provenance and measured capacity under the 64 GiB hardware goal.
