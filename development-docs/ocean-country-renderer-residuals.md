# Two country ocean renderer residuals

24 October 2026. The parallel-water trial passes its complete country water conservation gate. A stronger full-core byte scan also identifies two ocean geometry differences that must be explained before unconditional profile promotion. They are retained as failures of complete-core byte equality, not accepted as harmless numerical noise.

## Reproduction and confirmed scope

Baseline: `test-output/candidates/sweden-core-v4.mbtiles`, profile `cc5ed155…`. Trial: `test-output/candidates/sweden-core-v5-water-parallel.mbtiles`, profile `ca0b752…`. Both use the same frozen OSM/auxiliary sources, source/render workers four, the same grid/repair options, and the 24g/32-GiB tier. The changed water worker count is eight.

- Both full archives pass **346,896 tiles / 21,953,879 instances / zero errors**; every per-layer instance count matches.
- **346,894 entire compressed tile blobs match**. The remaining XYZ coordinates are **5/17/9** and **6/33/18**.
- The only differing layer in those tiles is `ocean_polygon`. All country `water_polygon` payload bytes, IDs, wire types and ordering are identical, including these two tiles.
- Each ocean layer still has one feature with identical ID, attributes and scalar types. Geometry differs: z5 has **6,350 → 6,532 rings / 78,290 → 78,824 vertices**; z6 has **997 → 1,227 rings / 14,458 → 14,056 vertices**. Do not describe this as a compression-only or feature-order change.
- The final `render_snap_fix_input3` counter is **39 → 37**. This suggests a useful capture point but does not identify a particular source feature or prove that these two repairs caused the two ocean differences.

The changed profile entries are limited to the expected water/main/profile classes, the previously qualified cemetery empty-command repair and its new classes/license. `PolygonCoalescer`, `FeatureRenderer`, `GeoUtils` and the SDK are unchanged. The normalized `javap` diagnostic finds no meaningful ocean-path method change; it is a debugging aid, not a formal equivalence proof.

## Completed isolation controls

- [x] Capture both differing layers, hashes, ring/vertex/area counts and changed-coordinate diagnostics. Full detail is compressed in `test-output/water-country-v5-comparison-v1/byte-difference-details.json.gz`; read the compact diagnosis first.
- [x] Run the **original frozen CC5 profile**, auxiliary ocean sources only, the same country bounds and four workers, without OSM/water processing. Its two ocean payloads exactly reproduce core v4.
- [x] Run the **new CA0 profile** through the identical ocean-only driver, also without invoking water processing. Its two ocean payloads and pre-coalescing captured command sequences exactly match the old ocean-only run.
- [x] Replay the original serial `PolygonCoalescer` on the captured real inputs: **120 parts at z5**, **12 at z6**. Ordinary input exactly reproduces the old payloads. Reversing input does not change the geometry; enabling the existing canonical-order pilot changes encoding order but retains the old canonical geometry. Neither reproduces the new full-core geometry.
- [x] Retain successful resource/exit receipts for both ocean-only runs and the serial coalescer replay. The first driver setup failed before processing because no output was set; it is preserved separately and is not accepted evidence.

These controls rule out the claim that simply reversing the captured coalescer inputs explains the difference. They establish identical isolated ocean behavior under the two artifacts. They do **not** establish a cause for the full-context variation or prove it predates this change.

The diagnostic driver skips the full `RbtMain` bootstrap, other layer families and OSM processing, and uses an 8g heap instead of the country build's 24g heap. Its code/commands record the exact settings. It is an isolation control, not a claim to reproduce every full-build runtime condition.

## Junior implementation phases

- [ ] **OC-01 — Capture the full-context renderer path.** Use a separate diagnostic artifact/output. Add a default-off, bounded capture around `GeoUtils.snapAndFixPolygon` / the patched `FeatureRenderer` with source ID, source family, zoom/precision, input WKB, repair stage and output WKB. Preserve source attributions. Record actual per-source/per-zoom evidence; aggregate counters are insufficient. Do not modify or relabel existing frozen outputs.
- [ ] **OC-02 — Minimize the case.** Identify which source polygons contribute to these two tiles and reproduce the pre/post-repair difference from frozen source geometry, without rerunning the OSM planet or weakening the source/geometry guards. Confirm where the input first diverges: projection/simplification, snapping/fallback, clipping, or later assembly.
- [ ] **OC-03 — Test worker/context stability.** Hold artifact/input/options fixed while varying only water workers or the demonstrated triggering context. Compare repeated outputs, exact pre/post-repair WKB, raw commands and payloads. Reuse the actual reduced fixtures. Do not infer a JIT, race or order cause without a reproducer.
- [ ] **OC-04 — Choose and qualify a fix.** Preserve valid polygon topology and required detail, account for every changed ring/coordinate, and compare the affected cases against original native/reference behavior. The canonical-order flag is not a demonstrated fix for these cases.
- [ ] **OC-05 — Re-run adoption gates.** Full country QA, all water payload conservation, all core byte/geometry residual accounting, native/style controls, and resource/CPU measurements must pass before promoting the complete profile or advancing to a planet run.

## Evidence and operations

[Country qualification](evidence/water-country-qualification-20261024.json) contains the full-core byte scan and compact residual diagnosis. [Ocean diagnostic evidence](evidence/ocean-renderer-diagnostic-20261024.json) indexes driver sources, exact artifacts, captured inputs, replay variants, hashes and resource receipts.

Operations and actual commands are retained under:

- `test-output/ocean-order-diagnostic-v2/`: original CC5 ocean-only driver, captured inputs, ordinary/reverse/canonical serial replay and old/new comparisons.
- `test-output/ocean-order-diagnostic-v3/`: new CA0 profile with the identical compiled driver and source inputs.
- `test-output/water-country-v5-comparison-v1/`: all-coordinate country comparison, full tile-byte control and the two raw-layer exceptions.

Both ocean-only runs use an **8g heap / 12-GiB aggregate cap**, 16-GiB host reserve, 10-GiB other reserve and the unchanged 8-GiB host free-memory guard. They completed in approximately 117 seconds each. The serial replay uses a **2g heap / 4-GiB aggregate cap**. These are narrow diagnostic resource tiers, not full-basemap planet budgets. No source or published baseline archive was changed.

Keep core v4 available for supported country composition while this gate remains open. The threading implementation is verified for water; full RBT/style/context and planet acceptance remain separate.
