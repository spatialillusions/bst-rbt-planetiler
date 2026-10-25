# Military raw polygon renderer: native controls and remaining residuals

**Current update:** [Parent clipping/source-order/build handover MC-01–06](military-clipping-and-build-handover.md) improves exact original polygon matches to **18,615 / 18,906**, fixes the three old-baseline losses and preserves every 7,825 old-baseline match. Two complete suites pass **252 tests each**, including all 190 independently observed parent-clipped streams across 175 tiles. Final standard Maven output and disabled-mode payload conservation are verified. **291 residuals / two earlier raw-pilot matches lost**, label carrier/buffer/sequence and controller/source adoption remain open; the mode stays opt-in. The 18,050-match results below are the retained earlier pilot.

25 October 2026. The military polygon investigation now exercises the raw world-coordinate renderer, original tiny-polygon reduction and integer simplifier, followed by output quantization/coalescing. It uses the entire frozen **825-polygon DISDI family** and the actual unchanged original SQL/OGR/Tippecanoe/bundler output from [the native military comparison](military-native-comparison.md). The mode is explicitly experimental and **default off**. Remaining exact geometry, wire-type, buffer and sequence differences prevent adoption. [Frozen evidence index](evidence/military-raw-renderer-20261025.json).

## Independent controls

- [x] Current uniform-mode profile first preserves **all 18,926 previous candidate compressed tile payloads**, proving the older residuals remain independently of graph-mode/threading changes. Commands and exact four-worker comparisons: `test-output/military-current-profile-v1/`.
- [x] A new explicit `--tiny-polygon-reduction=military` mode requires `--polygon-grid=tippecanoe`; applies only to military polygons at **z9–13**; uses the existing bounded parallel source/render workers. Other tiny-renderer modes and defaults retain their scopes. Military export has no `--simplify-only-low-zooms` or maximum-zoom tiny-reduction exemption, so z13 must execute both kernels.
- [x] Original source distinguishes **line detail 12** from **output extra detail 14**. `tile.cpp` explicitly continues simplification at `line_detail`, calls tiny reduction with it, and assigns `extra_detail` only for maximum-zoom encoding. `main.cpp` supplies detail 12; actual frozen original CLI selects `--extra-detail=14`. Read-only pristine source/revision/hash excerpts are retained in `military-raw-comparison-v3/original-detail-source-v2.json`.
- [x] Military's original import uses the default **quadkey** index; land cover explicitly uses **Hilbert**. Preserve each export's flag when assigning the uncut polygon import key. The existing 203 original winding/rotation/hash cases now also check their captured anchor against the independently qualified quadkey implementation, including empty geometry.
- [x] **50 new independent z13 boundary/DP cases** execute unchanged original C++ functions at the actual line-detail tolerance, under a private **4-GiB Linux cgroup**, no swap, four-CPU limit and deadline. Peak cgroup memory is **175,964,160 bytes**; successful owned service shutdown and empty cgroup are verified. `military-maxzoom-kernel-v2/` retains command, capture, fixture and supervision.
- [x] New maintained capture options `--minimum-zoom` / `--maximum-zoom` support z4–13. Default z4–12 output preserves **all 450 original input/expected cases exactly**, verified by a fresh independent execution in `military-simplifier-default-control-v1/`. Existing committed fixtures are unchanged.
- [x] **Ten end-to-end renderer fixtures** retain exact original SQL EPSG4326 WKB and actual original tile bytes at z9–13. Tests execute source projection, real SDK slicing, raw reduction/simplification, final quantization and coalescing; require every original vertex, feature ID, attributes, output precision and count to match. Expected geometry comes solely from original execution. Native rows, fixture selection and complete source/export hashes remain in `military-raw-comparison-v3/`.

Fixtures: `src/test/resources/fixtures/tippecanoe-polygon-simplification-z13.json.gz` and `military-raw-original-tiles.json.gz`. Frozen original kernels/import expectations are retained alongside them. A valid output or similar area alone is insufficient: no distance threshold, vertex-dropping canonicalizer or source-specific override is used to close these exact checks.

## Complete family measurements

The final line-detail/index-corrected pilot `test-output/candidates/military-global-v12-raw-military.mbtiles`, **3,923,968 bytes**, SHA **`359bd1261d767dc7a0d11a51fc8501220524459299d9e932455f058232fa60f2`**, passes complete **four-worker QA: 18,919 tiles / 23,391 instances / zero errors**. Military polygon count is exactly **18,906**, matching original; all original/archive tile coordinates match. Labels retain one extra instance. Generation takes **5.016 seconds / 1,456,762,880 peak aggregate committed bytes**, under the 8-GiB cap; this small auxiliary-only run is not a whole-pipeline/planet benchmark. Current paired runtime evidence is `test-output/military-raw-comparison-v4/`.

The frozen v28 profile is `test-output/parallel-stages-development-v28-military-order-controls/profile.jar`, SHA **`fdabd3bc87add7c072bbecd2f97a4ffef15a888530cf551e873b2b41654594c5`**. All **247 Java tests pass**, zero failures/skips. It preserves every **18,926 old military tile payloads** with the pilot disabled. Stable `target/` and earlier profiles remain unchanged. The preceding 50 Node / 127 Python suites remain their recorded qualifications; this work changes Java and the independently executed Python native-capture helper, rather than the managed Python controllers or Node tooling.

| Zoom | Original polygon instances | Older exact matches | Raw pilot exact matches | Previously matching lost |
| --- | ---: | ---: | ---: | ---: |
| 9 | 628 | 279 | 537 | 0 |
| 10 | 1,043 | 362 | 973 | 0 |
| 11 | 1,869 | 551 | 1,766 | 1 |
| 12 | 4,102 | 1,334 | 3,918 | 0 |
| 13 | 11,264 | 5,299 | 10,856 | 2 |
| Total | **18,906** | **7,825** | **18,050** | **3** |

These are exact canonical geometry/ID/attribute matches, including every nonduplicate vertex. The pilot recovers **10,228** previously unmatched original instances, loses three earlier exact matches, and retains **856 reference-only / 856 candidate-only** instances. This is an improvement for investigation, not a passing military gate. Whole-family multiset counts, per-zoom deltas, complete residual coordinates and strict carrier-aware comparison are retained in `military-raw-comparison-v4/geometry-and-values-deltas.json` and `raw-native.comparison.json`. V3 retains the earlier correct line-detail pilot; V4 additionally preserves the export-specific index choice.

The final quadkey correction preserves **18,918 / 18,919** complete compressed raw-pilot tiles. One polygon at **9/31/224** changes against the preceding Hilbert pilot; both versions remain unmatched against the original, so the original match totals are unchanged. `raw-order-control.comparison.json` deliberately fails exact conservation and retains this single change. It is not a waived difference or a claim that the two raw recipes are identical.

The three old matches now differing are **11/365/825**, **13/1394/3145**, **13/1686/3325**. Their decoded original/old/new geometry is retained in `lost-feature-geometries.json`: respectively one missing original vertex `(3589,4175)`, one added candidate vertex `(-318,670)`, and one missing original vertex `(-320,-320)` at the original layer extent. These are real exact-vertex residuals, including buffer/corner behavior; do not dismiss them because topology/area might agree.

## Labels and wire types remain separate

Exact numeric-value/position matching still retains **all 4,484 original labels**, with **one extra Jim Creek** label. Complete carrier histograms show original area encoded as **2,118 `int` / 2,366 `float`** instances, while all **4,485** candidate areas use `double`. Consequently the strict wire-type comparator deliberately reports no exactly carrier-matching label instances. The earlier 4,484-match result normalizes ordinary numeric carriers; do not conflate the two scopes.

The existing Jim Creek z13 buffer-boundary and coincident Volk ANGB/Hardwood Range sequence questions remain open. Preserve whole original executions and native CLI boundary/repeat controls before choosing eligibility or tie rules. Changing polygon rendering does not certify label behavior or raw FileGDB import.

## Rejected controls retained

1. `military-raw-comparison-v1`: the initial raw z13 path reaches the existing simplifier's old z12 upper guard, throws, and leaves raw precision that the archive encoder rejects. The failed output is not accepted. The production profile already counts the postprocessing failure; no failure accounting was bypassed.
2. `military-raw-comparison-v2`: the first runnable z13 pilot incorrectly applies extra-detail14 to reduction/simplification, matching only **14,894** original polygons and losing **143** old matches. Original source inspection corrects the recipe to line detail12. Retain both archives/reports rather than rewriting the failed recipe.
3. `military-maxzoom-kernel-v1`: independent C++ results at the earlier extra-detail tolerance remain valid component observations, but they are not the actual military line-detail recipe. V2 captures the actual recipe; no original C++ function is edited.
4. `select-fixtures.py` initially assumes unavailable Shapely. V2 tries OGR on EWKB with its top-level SRID flag, which OGR rejects. V3 explicitly verifies the little-endian MULTIPOLYGON/SRID4326 header and removes that metadata only for the read-only bounding-box selection; committed test inputs retain untouched original EWKB. These preparation failures do not change candidate source data or expected geometry.
5. `parallel-stages-development-v27-military-order`: the new quadkey test initially divides by zero on an existing empty original-command case. Production empty-input handling already returns zero. The corrected test asserts that zero and retains all 203 original cases.

## Junior implementation phases and exit checks

- [x] **MR-01:** Current-profile full old-candidate conservation; freeze complete original/source snapshots and keep raw FileGDB packaging out of this claim.
- [x] **MR-02:** Add opt-in military raw rendering through z13, preserving line-detail12 versus output-detail14, per-export import index and default behavior.
- [x] **MR-03:** Execute 50 actual native z13 controls, preserve all 450 default controls, and retain ten independently expected whole-renderer fixtures. Run the complete Java suite and paired full-family old/default/native comparisons.
- [ ] **MR-04:** Attribute all remaining polygon residuals, beginning with the three previously matching losses. Capture actual source/clipped/reduced/simplified/coalesced stages and compare against original CLI/kernels. Require all old matches preserved or independently justified, and retain all new matches. Do not replace exact vertex checks with proximity/topology thresholds.
- [ ] **MR-05:** Add original CLI fixtures for Jim Creek buffer eligibility and coincident-point repeat/order behavior. Match integer/float wire carriers with independently captured original encoding cases; preserve existing default artifacts until a separately signed adoption is qualified.
- [ ] **MR-06:** Adopt the versioned GDAL-linearized DISDI input in fresh core/controller inventories, explicit options and signatures; regenerate matching profile-bound contexts. Do not overwrite the canonical curved source or rewrite old receipts. Sweden has no eligible US military features, so its archive does not certify this adoption.
- [ ] **MR-07:** Complete US-road/shooting-range/source-negatives and all five US styles in [US-03–06](us-regression-and-large-area-verification.md), then carry the frozen world-window checks into larger output. Sweden images alone cannot close this gate.

Reproduce with a fresh generated work directory and frozen qualified profile, `--layers=us_military_installations_polygon,us_military_installations_label --jts-graph-keys=uniform --polygon-grid=tippecanoe --point-grid=tippecanoe --tiny-polygon-reduction=military`, plus explicit verified `--disdi-path` / `--disdi-manifest` pointing to `test-data/prepared/adapters/disdi-linear-v3/`. Use the exact retained paired run command for remaining bounds/zoom/worker/resource arguments. Keep the tiny irrelevant OSM fixture scoped as an auxiliary-only control. All generated work remains under central project outputs.
