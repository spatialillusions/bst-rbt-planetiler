# Military clipping, source order and reproducible renderer builds

**Current complete-family checkpoint:** [Label/family qualification](military-labels-and-family-qualification.md) now matches all 18,906 polygons and 4,484 labels with exact carriers/sequence and 35 byte-identical component-style PNG pairs; both build suites pass 261 tests. MC-06's label portion is complete. Raw FileGDB/controller and broad US/scale adoption remain open; the historical diagnostics below are retained.

**Superseded cleanup checkpoint:** [Original Wagyu operations](military-wagyu-operations.md) now matches all **18,906 original military polygons**, preserves every earlier exact match, and closes MC-05 for the frozen prepared source. Both full 254-test build suites pass. Labels, raw/controller/source adoption and broad US/scale gates remain open; the 291-residual numbers below describe the retained JTS checkpoint.

25 October 2026. This continues [MR-04](military-raw-renderer-qualification.md) with independently observed original clipping stages. Military rendering remains **opt-in**, and complete US/release/scale acceptance remains open. The original three previously matching polygon losses are explained and fixed by preserving clipped ring origins. **Both standard Maven and isolated suites pass all 252 tests, no skips.** The final Maven-generated military archive matches **18,615 / 18,906** original polygons, preserves every old-baseline match and has **291 exact residuals**, including two matches lost from the earlier raw pilot. [Frozen evidence](evidence/military-clipping-20261025.json).

## Completed causal controls

1. `test-output/military-stage-trace-v1/` replays original SQL geometries through the real SDK and reproduces all three current failing outputs exactly. Per-feature raw, reduced, simplified, rounded, repaired and coalesced stages locate the first divergence during simplification. The three cases are **11/365/825**, **13/1394/3145**, **13/1686/3325**.
2. `military-native-stage-v1/` compiles an observation-only copy of pristine original Tippecanoe **`4f2621186acfec33b63ddf636f665623c0fef2dd`**. It captures **24** frames from four original source features at those three coordinates, using the actual unchanged full 825-feature FGB export. Every **18,906 complete polygon tile payloads** matches the uninstrumented original exactly. The source/runtime is unchanged; private copy/build/export complete under a **4-GiB cgroup**, peak **1,347,231,744 bytes**, **12.235 seconds**, with owned service stopped and empty cgroup. These are small diagnostic measurements, not planet benchmarks.
3. Native and SDK clipping can retain identical vertices yet start a closed ring at different places. Douglas–Peucker preserves its endpoints and minimum vertex count, so those different ring origins change the final vertices. A Java rectangle-clipping probe reproduces all four original ordered clipped streams exactly. The new `MilitaryPolygonClipper` initially preserves the original top/right/bottom/left traversal and buffered corners, rather than merely rotating or accepting a geometrically similar final ring.
4. The direct-clipping pilot v14 improves exact matches **18,050 → 18,390 / 18,906**, restoring the three older losses, but loses **175** exact matches from raw pilot v12. This result is **not adopted**. `military-clip-comparison-v1/clip-versus-raw-deltas.json` retains every loss; a net improvement alone is insufficient.
5. `military-native-stage-v2/` observes **all 175** newly lost coordinates, capturing **1,138 frames**. Again, every **18,906** original polygon payloads is byte-identical. Direct clipping differs only in ring origin in **140** tiles and also in coordinates/streams in **35**. The original `next_feature()` clips before rewriting geometry for descendants; direct clipping discards that parent history.
6. A zoom9-through-target replay matches **167 / 175** original ordered streams. Starting at the world tile and carrying integer-rounded clipped geometry through **every ancestor zoom** matches **all 190 original streams across all 175 tiles** exactly. Eight larger-footprint Fort Wainwright/NTTR cases demonstrate why starting at the layer's first emission zoom is insufficient. The two controlled probes and comparisons remain in `military-sequential-clip-probe-v1/v2/`.

These controls preserve every coordinate, repeated coordinate, winding and ring origin. Whole original archives are retained together; no per-tile reference mixing, topology tolerance or historical name override is used.

## Implementation and bounded parallel execution

`MilitaryPolygonClipper` prepares the uncut source once per feature/zoom invocation, using the already independently qualified original import winding/rotation. Each tile follows its ancestor path from z0, with original strict rectangle predicates, intersection expression order, half-away integer rounding and consecutive duplicate removal between levels. Bounds and the whole-pixel buffer are validated. Source geometry is limited to **2,000,000 vertices**, clipped intermediates/results to **4,000,000**; oversize/invalid requests fail visibly.

The SDK hook calls the clipper only for `us_military_installations_polygon` with **`--tiny-polygon-reduction=military --polygon-grid=tippecanoe`**. Normal modes/other layers retain the existing paths. Prepared source arrays are private to one feature/zoom renderer; there is no global geometry cache or lock. Existing source/render workers provide outer parallelism, and full-filled tiles retain the existing SDK optimization. The original tiny reducer, integer DP, output rounding and final repair/coalescing still follow clipping. Their remaining differences must be attributed independently.

The SDK's `SimpleFeature.worldGeometry()` sorts multipolygons by descending area. Native input preserves its original part order. The military hook therefore reconstructs world coordinates from the original `SourceFeature.latLonGeometry()` both for clipping and for the uncut quadkey import key. GeoPackageReader supplies the unsorted latitude/longitude geometry. Land cover's existing Hilbert recipe is unchanged. This preserves the per-feature reducer traversal and cross-feature ordering without changing the original source archive.

## Native fixtures and scope

| Fixture | Evidence/test scope |
| --- | --- |
| `military-buffer-origin-original.json.gz` | Three actual original final tiles and four exact clipped streams; all three previously matching buffer/corner cases must match again |
| `military-parent-clipping-original.json.gz` | All **190 original clipped streams / 175 tiles**, plus five original final-tile cases; original SQL WKB and native observer/source/conservation identities retained |
| `military-multipart-stages-original.json.gz` | Crane source-part ordering, exact original raw clipping and exact DP commands through the real SDK; final cleanup remains explicitly unaccepted |

Existing ten original renderer tiles and all 450+50 native DP controls remain in force. No committed previously passing native geometry assertion is weakened. The 175-case fixture retains repeated source geometry as frozen evidence; it is test data, excluded from the production JAR.

The newly attempted full-output Crane fixture fails **131 original versus 130 candidate vertices** and is retained under `military-parent-loss-trace-v1/rejected-full-output-fixture.json.gz` and the failed Maven reports. It is superseded only as a **test of proven raw clipping/DP behavior** by the staged fixture above; the final original tile remains retained and its cleanup difference remains open. The second case **12/1075/1689** has exact original raw and simplified coordinates, then **629 original versus 628 candidate** final vertices. Both are independent original-versus-JTS/Clipper cleanup questions, not waived coordinate differences. Preserving raw source part order does not by itself resolve either final cleanup result; both remain in the final complete-family residual list.

## Isolated SDK overlay and standard Maven builds

`scripts/Prepare-PlanetilerPatch.ps1 -OutputDirectory FRESH` can now generate the pinned overlay beneath project outputs without rewriting `target/`. Custom destinations reject existing paths, paths outside outputs and nested junction ancestors. The maintained script still defaults to the original build location. Three actual negative controls pass in `renderer-overlay-path-controls-v2/`; the first setup omitted the usual process-scoped execution-policy argument and stops before any path control or generation.

For a fresh isolated qualification, use the existing guarded runner around:

```powershell
.tools/geo/python.exe scripts/qualify-parallel-stages.py `
  --output-directory test-output/FRESH-PROFILE `
  --base-profile test-output/parallel-stages-development-v32-military-parent-clip/profile.jar `
  --minimum-tests 252 --refresh-renderer-overlay
```

The optional refresh regenerates pinned source, verifies the vendor manifest/source hashes and compiles **FeatureRenderer only** with project sources. It retains the remaining already qualified SDK overlay from the base artifact, records preparation/source pins and preserves old artifacts. A wrong/missing renderer hook must fail the native tests. Source, tests, logs, commands and final JAR are frozen in each fresh qualification directory.

The parallel finish adapter still fails closed on unknown renderer class hashes. Its `config`, `stats`, `consumer` fields and every private method signature are independently compared against the old renderer. Exact qualified fingerprints distinguish old SDK, isolated javac and standard Maven debug metadata; diagnostics report the **actual loaded** hash. Reflection compatibility alone does not qualify geometry: full spool/carrier/order and real integration/native tests remain mandatory.

Maven now has a configurable `rbt.build.directory`, defaults to `target`, explicitly compiles only declared sources with an empty source search path/`-implicit:none` (the SDK JAR also contains Java sources), and fixes debug metadata. Surefire has a **4g heap**, matching the isolated suite. The standard Maven path is exercised in `military-maven-qualification-v1/` with fresh output roots under the central project outputs and an **8-GiB aggregate job cap**; the original target JAR remains unchanged.

The first Maven verification exposes an existing manual-test lifecycle leak: `LandcoverDissolveTest` runs a profile directly after a preceding real main closes the shared native pool. Its next retry exposes inherited native-worker-count state and therefore a different diagnostic shape. The test now explicitly selects its intended single native kernel, resets/closes its owned lifecycle and restores the previous worker-count property. Production closed-pool rejection remains intact. Keep both failed complete reports and source snapshots; no skip or weakened native area/merge assertion is added. A third Maven attempt correctly rejects the new, unproven full-output Crane expectation. V4 passes every **252 tests / zero failures/errors/skips**; the staged Crane test explicitly claims only independently proven raw/DP behavior.

Qualified standard artifact: `test-output/military-maven-qualification-v1/profile-v4.jar`, SHA **`a657ac69a7c7ccbd286a525de53d8f53b4c99b5fa0808d382140e6f86d9ec493`**. Equivalent isolated qualification: `test-output/parallel-stages-development-v33-military-source-order/profile.jar`, SHA **`328c0058d65fb19ba8f48ae4978ff3db4cf740a8143fdc4bfa6365c8af522516`**, also **252 tests / zero skips**. Different debug metadata and compilation packaging produce different JARs; do not describe them as byte-identical artifacts. Both exact renderer fingerprints pass their spool/native/integration suite. Current loaded SDK hashes are isolated **`bc4b08a60b223584a16d5844e0cd4831a3cdec1534bcc31972ef877623f83d1f`**, Maven **`409e6fd5ae51ba541f237408e16d595cdeaaf3ca718d5f23be6bca015642d95d`**.

Retain `parallel-stages-development-v29-military-clip`: 12 tests correctly reject its not-yet-qualified SDK hash. The v30 compile fails on the remaining old diagnostic constant after replacing it with a hash set; v31 records the actual loaded hash and passes 249 tests. V32 adds the parent-clipping proof and passes 251; V33 includes the source-order stage control and passes 252. Unknown SDK hashes remain rejected, and historical JARs remain unchanged.

## Current full-family trial and next junior phases

Final output is `test-output/candidates/military-global-v18-original-source.mbtiles`, **3,928,064 bytes**, SHA **`f55958608455f5dc8015de725c753858a44e4fc391664af784a176bdf30e4bd2`**. Its complete four-worker QA passes **18,919 tiles / 23,391 instances / zero errors**. Every original tile coordinate and the **18,906** polygon count agree. Generation is **9.531 seconds / 1,605,468,160 peak aggregate committed bytes**, under 8 GiB; this small auxiliary-only measurement is not a planet benchmark. Commands, source/profile publication, every residual and default control are in `military-source-order-comparison-v1/`.

| Zoom | Original polygons | Final exact matches | Old-baseline matches lost | Earlier raw-pilot matches lost |
| --- | ---: | ---: | ---: | ---: |
| 9 | 628 | 544 | 0 | 0 |
| 10 | 1,043 | 985 | 0 | 1 |
| 11 | 1,869 | 1,812 | 0 | 0 |
| 12 | 4,102 | 4,042 | 0 | 1 |
| 13 | 11,264 | 11,232 | 0 | 0 |
| Total | **18,906** | **18,615** | **0** | **2** |

All **7,825** older-baseline matches are preserved. Against raw v12, final output recovers **567** and loses **two** instances, leaving **291** exact residuals. The parent-only intermediate v16 has the same aggregate match counts; preserve its separate reports rather than treating source-order/build changes as automatically identical data. Labels retain all **4,484 original numeric values/positions**, but still add one label and use different numeric wire carriers. With the pilot **off**, the final Maven artifact preserves **every 18,926 old military compressed payloads**; whole archive SHA is **`14a7f6547a2bfdebb3ed423973fefce7aeb38e9ddbd5e5ea984480d6fb79c293`**.

- [x] **MC-01:** Capture/replay the three prior losses; prove whole original observer conservation; identify ring-origin sensitivity before simplification.
- [x] **MC-02:** Trace all 175 direct-clip regressions; prove every original payload conserved; reproduce all 190 raw streams by world-to-target parent clipping.
- [x] **MC-03:** Add bounded, opt-in source/parent clipping and independent native fixtures; preserve original source part order and quadkey/Hilbert policy.
- [x] **MC-04:** Standard Maven and isolated complete suites pass **252 tests each, no skips**. Final Maven-family archive, complete QA, all disabled-pilot payloads and every original/previous-pilot feature multiset are verified; exact hashes/resources and all residuals are retained.
- [x] **MC-05:** [Original Wagyu qualification](military-wagyu-operations.md) closes the 291 final polygon residuals and both raw-pilot losses for the frozen prepared source, with all 18,906 polygons matching and every earlier exact match preserved. Raw/controller/source and label adoption remain MC-06.
- [ ] **MC-06:** Complete original label buffer/sequence and numeric carrier tests, raw FileGDB/controller adoption and broader US/style cases from MR-05–07. Then complete country/context/largest-task/Europe admission before the planet.
