# US source regressions and verification beyond native ABT capacity

**Current complete regional assembly:** [Washington four-family/native source/style operations](europe-completion-and-us-basemap-operations.md) conserves every family payload across all 59 ownership layers (53 populated), passes 17,261 tiles / 21,218,879 instances / zero errors, and completes 30 five-style pairs/five exact repeats. Quantico/Belvoir viewports lie within every applicable family's true coverage. A complete same-source partial-ring case matches actual original normal Imposm and does not change archive bytes when reviewed. Park-label and route-shield differences are named open attribution cases; do not presume historical source changes. Shooting/road/border and Fort Irwin/Niagara native coverage remains required below.

**Current targeted military result, 25 October:** [Complete same-source military family](military-labels-and-family-qualification.md) matches **18,906 polygons + 4,484 labels**, including exact carriers/sequence and zero whole-archive QA errors. Independent complete-source identity/order and actual buffer controls close the label differences; both build suites pass 261 tests. All **35 military-only PNG pairs** across five styles are byte-identical. Raw FileGDB/controller adoption and the broader road/shooting/border/context/full-US-basemap gates below remain open. Earlier military residual counts are historical.

**Current targeted military result:** [Parent-clipping/build qualification](military-clipping-and-build-handover.md) matches **18,615 / 18,906** original polygons, preserves every old-baseline match and every disabled-mode payload, and passes **252 tests in both normal Maven and isolated suites**. Original observers conserve their complete payloads and provide 190 exact clipped-stream controls. The 291 residuals, two earlier raw-pilot losses, label carrier/buffer/sequence and source/controller adoption still prevent military/US acceptance; all broader US-road/shooting/style/world-window phases below remain in force.

**25 October targeted military progress:** [Raw-renderer qualification](military-raw-renderer-qualification.md) verifies full original-family controls, exact polygon matches **18,050 / 18,906**, complete QA, 247 Java tests and independent z13/renderer fixtures. Default output is conserved. The mode remains opt-in with explicit geometry, label carrier/buffer/sequence and raw-source adoption gates; broader US-road/shooting/five-style/world-window acceptance below is unchanged.

**Latest 24 October:** The [USGS/NGA/NE original comparison](us-hydrographic-native-comparison.md) now executes the actual original auxiliary import APIs, complete SQL/export/bundle and all-archive QA. It covers all 16 real domestic classes, identifies two original order-dependent NGA name choices and numeric-carrier residuals, and fixes a demonstrated clamp/wrap defect. The complete post-fix synthetic control matches 7,163 tiles / 7,881 instances / sequence; all 7,472 real-source candidate tile blobs are conserved. All 99 Python tests and ten image pairs across five styles pass. Broad US road/shooting and military polygon/style/global adoption gates remain open.

**Later 24 October:** The [complete military-family native comparison](military-native-comparison.md) now executes unchanged original SQL and both exports/bundling over all 825 frozen DISDI polygons. It identifies and corrects curve linearization with versioned data, matching every original label instance; buffer/order/polygon/style and other US branches remain open. Earlier pending-native statements below describe the broader US suite, not this newly completed targeted execution.

24 October 2026. The user requested broader US tests because European samples cannot exercise US-specific auxiliary data. Keep [Sweden → Europe → planet](country-to-planet-validation.md) as the capacity progression, and run this independent geographic/source acceptance suite before promoting a complete planet candidate. Full Europe/planet output from original ABT is not a prerequisite. Small original comparisons and checks on larger converter outputs remain required.

## What the original schema actually does

The inspected compatibility baseline is upstream commit `7117cab284c90e975eacc3908c583587b3024748`, frozen under `vendor/rbt-schema/`. Follow its source predicates and export settings, not assumptions from a place name or map appearance. Current upstream documentation confirms [DISDI/MIRTA, USGS and the other auxiliary sources](https://github.com/ReleasableBasemapTiles/abt#readme); a later upstream revision requires its own recorded baseline/adoption review.

| Branch | Original implementation | Required verification |
| --- | --- | --- |
| Military installations/training areas | `import/aux_data/disdi_mirta.json`, `carto_sql/023_military.sql`, two `us_military_installations_*` exports | Complete `MirtaLocations_A` polygons, projected EPSG:3857 area cast to `real`, null/empty attributes, point-on-surface labels, zooms, coalescing and sequence |
| Domestic US water names | `carto_sql/006_geonames_hydrographic.sql` | USGS rows with eligible feature class, `bgn_type='Official'` and nonempty name; class translation, NGA/NE combination and original zoom filters |
| US roads | `carto_sql/003_road.sql` | Natural Earth USA intersection, highway/ref eligibility, route-relation priority and interstate/federal/state/other classification; US/Canada boundary negatives |
| Ordinary mapped shooting ranges | OSM `poi_point.yml` / `poi_polygon.yml`, then `carto_sql/032_poi.sql` and other applicable exports | Source import is not final eligibility. `sport=shooting` / `shooting_range` alone does not pass the pinned final POI whitelist. Check expected absence as well as eligible mixed tags; do not invent a new final layer. |
| Overseas military label exception | Explicit extra row in `023_military.sql` | Guantanamo label at `-75.16,19.9175`, name and float area `116500000`; no invented MIRTA polygon |

The local DISDI snapshot includes Alaska, Hawaii and US territories as well as the mainland. Its US focus does not imply that every military-label output lies within the continental USA. Generic OSM shooting features and auxiliary military boundaries are distinct source branches.

## Frozen cases and checked source coverage

Machine-readable definitions: [`config/us-validation-areas.json`](../config/us-validation-areas.json). These are **test definitions, not runnable country recipes or completed tile comparisons**. They do not modify the legacy regional configuration or the running Sweden/building job's pins. All future OSM cases must derive from the same frozen local planet and retain full required members, source SHA and finite-context limitations.

| Case | Comparison bounds (W,S,E,N) | Purpose and source observations |
| --- | --- | --- |
| Potomac / Quantico | `-77.65,38.45,-76.9,39.1` | Fort Belvoir (source OBJECTID 75), Marine Corps Base Quantico (777), US road rules and water names. **53** eligible USGS rows across channel/lake/stream/bay/reservoir classes. |
| Fort Irwin | `-117.15,35.0,-116.1,35.7` | Large installation/training-area polygon (195), label anchor/area and desert geometry. **3** eligible USGS rows: basin, lake, spring. |
| Niagara | `-79.2,42.65,-78.7,43.35` | US/Canada naming/road branches, connected water and border context. **10** eligible USGS rows: stream, rapids, canal. No claim that a finite regional crop closes the Great Lakes network. |
| Guantanamo exception | `-75.22,19.85,-75.1,20.02` | The original additional label without a source installation polygon. An auxiliary-only control need not scan OSM. |

The existing **278,085,082-byte Washington PBF** was freshly hashed and matches `1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38`. Its processing bounds already cover Belvoir and Quantico. The old Washington **comparison** rectangle excludes Quantico, so old Washington checks cannot be cited as proof for that installation. Reuse the input bytes with the new comparison manifest, without rewriting its historical source sidecar.

The source audit freshly verifies the 12.6-MB selected DISDI GeoPackage and 147.5-MB USGS text against their pinned SHAs, checks each required complete installation envelope lies inside the comparison bounds, and inventories positive/excluded USGS classes with example feature IDs. The three raw USGS longitude exceptions are IDs **1865589, 1895117, 1895390**. They are Ridge/Summit records and **none is eligible for this hydrographic export**. Keep them as ingestion/filter negatives; add an independently expected eligible synthetic wrap control rather than claiming they prove visible Aleutian hydrographic-label output.

Reproduce with a fresh report path:

```powershell
.tools/geo/python.exe scripts/audit-us-validation-sources.py --output test-output/us-validation-v1/source-coverage-repeat.json
```

Initial report: `test-output/us-validation-v1/source-coverage.json`; tracked summary/artifact hashes: [US evidence](evidence/us-validation-sources-20261024.json). Source coverage is complete for the listed positives; original/candidate tile and style comparisons remain pending. These counts describe eligible source rows in the rectangles, not rendered MVT feature counts.

## Junior implementation phases

### US-A: freeze bounded fixtures and independent source expectations

- [x] **US-01:** Inspect original US-specific SQL/import/export branches and define explicit geographic cases with processing/comparison bounds and source checksums.
- [x] **US-02:** Verify positive DISDI/USGS source coverage and the reusable Washington input; retain exact source IDs and identify negative classes/longitude exceptions.
- [ ] **US-03:** Produce small complete fixtures from the retained parent: first Belvoir/Quantico subcases from Washington; then Fort Irwin and Niagara only as needed. Keep each native fixture within the admitted size/context tier. For new planet extraction, batch compatible areas in a separately tested preparer rather than launching multiple concurrent planet scans. No new US planet scan was started at this checkpoint.
- [ ] Complete raw DISDI FileGDB ingestion parity; [raw USGS/NGA subsets and complete shared NE context are now frozen and tested](us-hydrographic-native-comparison.md). Retain full source polygons and row values. Select before projection only when context-independent; preserve complete groups for deduplication, route relations, connectivity and ranking. Record original IDs, source snapshot/hash, CRS, field/null types and excluded rows. Do not make both expected and candidate values using our adapter.
- [ ] Add independent positive and negative raw OSM controls for road tags/route relations/USA boundary, `sport=shooting`, `sport=shooting_range` and mixed tags. Verify actual original import and final eligibility, not only Java mapping unit tests.

### US-B: original native output, candidate output and styles

- [ ] **US-04:** Complete the bounded US-road/shooting oracle path. Separate original military and hydrographic runners now execute with source/tool pins, verified 4-GiB cgroups, disk/deadline checks and private cleanup; their targeted scopes and residuals are documented. Keep the original OSM land-cover runner?s admission limits intact; no broader whole-pipeline execution is implied.
- [ ] Load identical frozen raw auxiliary records into original ABT. Execute unchanged relevant SQL and original OGR/Tippecanoe exports/bundling, retaining SQL source rows, float areas/anchors, full commands, export options and stage results. Record any source packaging or dependency-table setup separately. A selected two-layer run is not the whole ABT pipeline.
- [ ] Feed the same raw OSM/auxiliary context to the candidate, record compatibility policy and frozen artifact/options. USGS comparison must use original SQL over the source text rather than use our prepared label Parquet as truth for both implementations.
- [ ] **US-05:** Validate every tile in both small archives, then compare attributes and scalar types, geometry/holes, label anchors, zoom transitions and whole-layer sequence. Check military layers at z8 absence and original z9–13 output, plus actual style thresholds. Keep ties/nondeterminism from one complete original execution; do not mix reference runs per tile.
- [ ] Require each named installation and positive USGS class to have an explained expected outcome. Check exclusion of non-Official/unsupported domestic records and tag-only shooting-range POIs where the original filters them. Check Guantanamo label count/attributes/position and absence of an invented polygon. Exercise actual eligible synthetic wrapped-longitude records and the three raw ineligible negatives.
- [ ] Render all five supplied styles, with matched assets/served bytes/cameras. Include installation outlines, labels, roads/shields, hydrographic names, adjacent-tile mosaics and overzoom. Record historical RBT snapshot differences separately from same-input algorithm defects. Preserve source-ID fixtures for every demonstrated defect.

US acceptance requires all mandatory branches above, no unexplained source losses, successful structural/visual controls and explicit residuals. A general Washington screenshot, available input or passing land-cover comparison does not satisfy it.

### US-C: carry controls into larger converter outputs

- [ ] **US-06:** Before the planet candidate is accepted, compare selected world-output windows with these frozen fixtures and retain a source/layer/geography/zoom coverage matrix. Europe legitimately lacks US features; it cannot pass the US branch gate by producing zero features there. Country/Europe capacity work can continue while these separate controls are prepared.
- [ ] Add controls for Alaska/territories, dateline, polar and dense Tokyo cases; preserve their existing separate gates. Document which cases are actual original comparisons, independently expected fixtures, historical-RBT comparisons or structural-only checks.

## Evidence on Europe and the planet without a same-size ABT run

The practical confidence model combines small independent equivalence tests with large-output checks. It is not a proof that every planet feature matches ABT. Do all of the following:

1. **Whole-run integrity and source accounting:** verify every required input/family, hashes, all applicable core layers, source/filter/rejection/repair summaries, decoded archive QA, coverage and final layer-payload conservation. Detect unexplained omissions, malformed output or accidental empty-source runs. Run large QA as a streaming/bounded stage.
2. **Region-inside-larger-region comparisons:** compare stable Sweden interiors from Sweden and Europe output, then representative US/European/Asian interiors from world output. Attribute differences to documented context-dependent ranks/unions/containment before deciding pass/fail. Preserve repeatable inputs and counterexamples; a regional reference is not automatically a global ranking oracle.
3. **Partition invariance:** compare selected unsplit/sharded or different owner-grid controls, especially features crossing ownership/tile boundaries. Output must not gain cracks, duplicates or losses solely because internal partitions changed. Include connected groups larger than one partition.
4. **Measured stress cases:** exercise the largest actual connected forest/water groups and dense-source cells within budgets. Exact small geometry tests alone cannot reveal large-group truncation, resource-triggered omissions or incomplete source graph handling.
5. **Stratified inspection:** render geographic/source/zoom cases, seam mosaics and sparse/empty controls. Track sampling coverage explicitly; US-only sources cannot be certified by European images.

Any failed small original control or unexplained larger-output loss blocks acceptance of the affected behavior. The objective is defensible confidence on this machine, with candid residuals, rather than an unsupported assertion of complete ABT equality.
