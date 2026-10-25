# Complete military-family labels, data and visual qualification

**Later raw-source checkpoint:** [Direct FileGDB preparation/adoption](disdi-raw-source-and-adoption.md) now authenticates the complete raw archive/member set and reproduces all qualified payloads without the curated adapter. Java suites pass 262 tests. ML-07's raw-source preparation/consumer portion is complete; scoped grid/controller/capability adoption remains open.

25 October 2026. Both military layers now match the complete same-source original native output: **18,906 polygons + 4,484 labels in all 18,919 tiles**, with exact numeric wire carriers and per-tile feature sequence. Complete QA reports **zero errors**. All **35 military-only PNG pairs** across the supplied five styles are **byte-identical**, as are five reference repeat pairs. The [offline gallery](../test-output/military-label-visual-v1/gallery.html) has verified image loading, scope labels, seven viewport choices, five themes and comparison-slider controls.

This closes [Wagyu WK-06](military-wagyu-operations.md) and the tested label/polygon residuals from the earlier military checkpoints. It remains an **opt-in, frozen prepared-source qualification**. Default/raw FileGDB/controller adoption, broader US road/shooting/context tests and Europe/planet admission remain open. Source datasets and outputs remain under `D:\geodata`, through `test-data`/`test-output` compatibility junctions. [Checked-in evidence](evidence/military-labels-20261025.json) indexes frozen commands, sources, binaries, failures, comparisons, resources and renders.

## Diagnosed differences and implementation

**Eligibility before rounding.** Jim Creek's original point is at local **y = -5.0009765625 pixels** relative to z13/x1321/y2841. It is outside the original inclusive five-pixel buffer, but the final output grid rounds it to -5. The SDK includes that rounded point; the original `clip_point` checks world32 coordinates first. The opt-in profile carries the unrounded imported world32 position through intermediate encoding and checks exact final-tile eligibility before discarding all private transport fields. Both axes use the original inclusive integer bounds. The candidate now has 4,484 labels, removing the extra occurrence without dropping any original one.

**Numeric wire fields.** Original SQL casts installation area to `real`. The original MVT encoder selects an integer field for integral nonnegative values and float32 for the others. Our contract coercion had converted everything to Double. `NativeMilitaryLabels.area` now selects Long or Float without changing the float32 source value. More importantly, the actual SDK `FeatureGroup` MessagePack decoder widens Float to Double. The final tile hook restores the original carrier after that decoder. A real in-memory FeatureGroup regression proves both the widening and final float recovery; a direct VectorTile test alone was insufficient. The SDK VectorTile overlay uses MVT **int field 4**, rather than its ordinary **sint field 6**, for positive Long values in this selected layer/mode only. Other layers and disabled mode retain their existing encodings.

**Coincident-key order.** Volk ANGB and Hardwood Range have different raw longitudes but share world32 point coordinates and the original truncated bbox-center import key. Original export explicitly uses `SPATIAL_INDEX=NO`, preserving input order in FGB; its index sorter retains source sequence for equal keys. Attribute-string sorting had reversed the two labels. The opt-in point sorter now uses unsigned import key followed by prepared source FID order, with Guantanamo's explicit UNION ALL row last. It strips the import ID before output. This is a source-order rule, not a site-name or area-priority exception.

Independent four-worker verification reads the frozen prepared polygons and original FGB. **All 825 source names, float32 projected areas, raw point-on-surface coordinates and world32 points agree in order**, prepared FIDs strictly increase, and original Guantanamo is row 826. This supports the chosen order for the tested complete source. The report is `test-output/military-label-diagnostic-v1/source-order-identities.json`; an unqualified replacement/raw source must pass its own ingestion/order controls.

**Synthetic finish hook.** Guantanamo's synthetic SourceFeature has a null source name. The first real labels-enabled build correctly exposed a null dereference that the initial unit suite missed. Source classification is now null-safe. The real finish-hook test exercises both original and Planetiler point-order settings, verifies the appended virtual ordinal, renders the feature and proves that private metadata does not escape either path.

## Activation, builds and bounds

For a fresh direct build, retain the existing pinned GIS/JDK/SDK toolchains, qualified original Wagyu DLL and explicit prepared-source override from [Wagyu operations](military-wagyu-operations.md). Select all of:

```text
--layers=us_military_installations_polygon,us_military_installations_label
--minzoom=9 --maxzoom=13 --bounds=world
--polygon-grid=tippecanoe --point-grid=tippecanoe
--tiny-polygon-reduction=military --military-cleaner=wagyu
--military-labels=tippecanoe --geometry-native-workers=2
```

`--military-labels=planetiler` is the default. The original label mode requires Tippecanoe point grid, records its actual selection in `.build.json`, and remains independent of the polygon cleaner. Main source/render workers provide parallelism; point processing adds bounded per-feature fields and no new worker pool. The existing two-worker/2-GiB-per-process Wagyu/GEOS pool remains shared, with the same vertex, WKB, timeout, identity and failure guards. Hidden fields are removed before tile encoding and metadata collection; final MBTiles metadata declares only `area` and `sitename` for labels.

Select a qualified artifact explicitly; the stable `target` predates these pilots. Also supply the exact prepared source and its receipt. These auxiliary layers do not consume OSM, but the CLI still checks its launcher input exists:

```powershell
$env:RBT_PROFILE_ARTIFACT = (Resolve-Path 'test-output/parallel-stages-development-v41-military-label-carriers/profile.jar').Path
$env:RBT_HEAP = '2g'
# Add these to the fresh measured invocation, together with the flags above:
# --osm-path=src/test/resources/fixtures/complete-river.osm.pbf
# --disdi-path=test-data/prepared/adapters/disdi-linear-v3/selected.gpkg
# --disdi-manifest=test-data/prepared/adapters/disdi-linear-v3/selected.source.json
# --output=test-output/candidates/military-NEW.mbtiles
```

For the complete executed arguments, inspect `military-label-comparison-v3/v34-labels-on.command.json`. Reproduce in a fresh run directory/RunId/output using maintained `Measure-Rbt.ps1` under the aggregate job wrapper; preserve archived scripts/reports rather than rerunning them against existing output names.

Fresh isolated overlay qualification:

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 8192 --seconds 1800 --receipt test-output/label-profile-NEW.resource.json -- .tools/geo/python.exe scripts/qualify-parallel-stages.py --output-directory test-output/label-profile-NEW --base-profile test-output/parallel-stages-development-v36-wagyu-coalesced/profile.jar --minimum-tests 261 --refresh-vector-tile-overlay
```

`--refresh-vector-tile-overlay` generates and compiles the current pinned VectorTile overlay; the already-qualified FeatureRenderer is retained. It can also be combined with `--refresh-renderer-overlay` when that renderer actually changes. All **nine VectorTile/nested-class private APIs** match the old qualified overlay; FeatureRenderer's qualified fingerprint is unchanged.

Qualified isolated profile: `test-output/parallel-stages-development-v41-military-label-carriers/profile.jar`, SHA256 **`6eff14fb4dbf179043b433bee9b795891e9da49cb359d60b98829542635e1459`**, **261 tests / zero failures/skips**. Qualified standard Maven profile: `test-output/military-label-maven-v3/profile-v1.jar`, SHA256 **`7dfdb804295cd15a1689d05ca3057184651c79892f889dae4fda908c824810e3`**, also **261 tests / zero failures/errors/skips**. The standard Maven build compiles all generated overlays with the established isolated-output recipe. Stable `target` remains unchanged.

Final isolated output: `test-output/candidates/military-global-v34-labels-on.mbtiles`, **3,915,776 bytes**, SHA256 **`024005f45eef4e3433ec795fa3ee07fde41a81cf91d36bab8157910fbf00f409`**. The actual standard-Maven v35 output uses four source workers, versus eight in v34, with eight render workers and two native workers in both. It preserves **all 18,919 compressed payloads and the entire archive SHA**. Commands, complete QA and comparison are in `military-label-maven-output-v1/`.

Generation v34 takes **24.245 seconds**, peak aggregate committed memory **1,488,015,360 bytes**, below an 8-GiB job cap with a 2g heap. Both native processes close after 17,927 calls; peak concurrency is two. This is a small auxiliary-family fidelity/control measurement, not a whole-planet speedup claim.

## Complete comparisons and visual scope

`test-output/military-label-comparison-v3/` retains complete coordinate coverage, schema/feature QA, native strict comparison and paired disabled controls. The strict comparator checks feature IDs, attributes, exact wire carriers, canonical geometry and per-layer feature sequence. Polygon canonicalization ignores ring origin/direction/multipart order and consecutive duplicate points. **Encoded commands, tile compression and original MBTiles bytes are not claimed identical**: original/candidate compressed payload byte matches are zero, despite complete canonical equality and identical tested images.

| Check | Complete result |
| --- | --- |
| Original polygons | 18,906 / 18,906 canonical matches; no extras/missing or sequence changes |
| Original labels | 4,484 / 4,484 exact values, carriers and positions; no extras/missing or sequence changes |
| Label area carriers | 2,118 int + 2,366 float, matching the original |
| Full archive QA | 18,919 tiles / 23,390 instances / zero errors |
| Default v32 control | Every 18,926 prior payloads; full archive SHA `14a7f6547a2bfdebb3ed423973fefce7aeb38e9ddbd5e5ea984480d6fb79c293` |
| Labels-disabled v33 control | Every 18,919 v22 payloads; full archive SHA `246a0f2ba2aab7528eedc1b9779e55f9c309397eeff4bc58a5fec777857b5200` |
| Standard Maven/source-worker count control | Every 18,919 final payloads; full final archive SHA |

Visual verification uses the actual original military archive and the final candidate, the supplied original five styles/assets and the same terrain raster. Both sides exclude contours. **Only the two military vector layers are present**; these are not full US-basemap views. Seven 512-pixel viewports cover Quantico z11/z13, Fort Irwin z10/z13, coincident Volk/Hardwood z13, Guantanamo z10 and Jim Creek z13. Every served center tile is independently checked against local archive bytes; viewport coverage passes. All **35 PNG pairs and five reference repeat pairs are byte-identical**. Sample Quantico TOPO, Volk LIGHT and Guantanamo DARK images were inspected, showing the intended boundary/labels and correct coincident-label choice.

The complete bounded render takes **8.016 seconds / 2,750,427,136 peak committed bytes** under a 16-GiB cap; both server lifecycles close normally. The gallery's generic title/scope/reference-label options now accurately distinguish component/original-oracle views from Sweden/full/historical-RBT views. It verifies the existing image/report hashes before building HTML; actual installed Edge headless controls pass without personal browser profiles or external services.

## Handover checklist and retained failures

- [x] **ML-01:** Freeze original FGB/source/tile controls; diagnose raw buffer eligibility, exact carriers and coincident import keys.
- [x] **ML-02:** Independently verify all 825 complete prepared source identities/order, with original Guantanamo appended last. Preserve original SQL/export settings and source hashes.
- [x] **ML-03:** Implement explicit label mode, post-decoder carrier recovery, original source-key ordering and metadata removal; validate actual finish and FeatureGroup boundaries.
- [x] **ML-04:** Pass 261-test isolated and standard Maven suites and all nine old/private VectorTile API comparisons. Keep stable target and old frozen profiles untouched.
- [x] **ML-05:** Pass whole-family strict original comparison, full QA, default/labels-disabled conservation and standard-Maven/four-versus-eight-source-worker exact output conservation.
- [x] **ML-06:** Verify all 35 actual original/candidate PNG pairs, five repeats, served bytes, coverage and gallery controls; stop both owned servers.
- [ ] **ML-07:** Qualify raw FileGDB/curved-to-linear preparation and managed-controller/signature/capability support. Explicit pilot source is still `disdi-linear-v3`, SHA `2e5da04794f8a30eeb91f109c98cff740675c2e1558e01f2369a7bab642a1856`; do not silently substitute the canonical curved adapter or adopt a flag in unsigned builds.
- [ ] **ML-08:** Complete broader identical-input US road/shooting/USA-border/context and full-style tests in [the US plan](us-regression-and-large-area-verification.md), then country/largest-task/Europe admission before the planet. This complete military family does not satisfy those other branches.

Retain v37's test generic-type compile failure, v39's earlier 259-test qualification and the v26 real Guantanamo failure, v40's finish fix and v31's strict 2,118-label result, then final v41/v34 evidence. V31 had correct values/positions and integer carriers but still 2,366 widened floats; do not reuse its partial match as final acceptance. No expected assertion or comparison tolerance was weakened. All current jobs are terminal, and no Europe/planet build is admitted by this checkpoint.
