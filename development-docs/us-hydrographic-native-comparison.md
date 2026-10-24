# Original USGS/NGA/NE hydrographic comparison

24 October 2026. The targeted original auxiliary import, complete hydrographic SQL, original exporter and bundler now execute on identical frozen inputs. The control covers **all 16 real USGS hydrographic classes**, complete selected NGA coordinate groups and the complete shared Natural Earth marine/lake name-priority context. A demonstrated extreme-longitude defect is fixed. Country/global acceptance remains open.

## Inputs and independent execution

`scripts/prepare-hydrographic-oracle-case.py` verifies the full frozen parents, then preserves **exact original CSV/TSV record bytes and every column**. Selection retains all rows in the four US comparison rectangles, two real official examples per domestic hydrographic class, globally NE-named domestic rows and all raw domestic longitude exceptions. NGA selection happens by coordinates before name eligibility or `DISTINCT ON`, retaining every name in each selected coordinate group. The complete two NE layers are retained, including names outside the comparison rectangles; source priority is global by name.

| Shared input | Selected/imported rows | Context |
| --- | --- | --- |
| USGS Domestic Names text | 6,164 | All 21 original columns, original BOM/record bytes; parent SHA `933d1c59d5533a371b9d7fafc9ec623288f9cf899579b8ae7e519be571d359c7` |
| NGA hydrographic recovery text | 27 | All 13 frozen REST-recovery columns and complete selected coordinate groups; parent SHA `8ef2c81ddd836435706297182b13631075391549cbdf9118af889676107a79a3` |
| NE marine polygons | 306 | Complete layer from the shared prepared GPKG |
| NE lakes | 1,355 | Complete layer from that same GPKG, SHA `a8409abce9d8a3c56b8c4276ea3bfd5df7424c7140d180f62fac98662623a1f9` |

The case input is about 64.4 MB, under the explicit 128-MiB admission limit. The complete NE package is copied byte-for-byte; only the two dependency layers are imported. This starts from the shared prepared NE package, not the original downloaded package/import conversion.

`scripts/wsl/run-hydrographic-oracle.py` executes pristine **ABT `7117cab284c90e975eacc3908c583587b3024748`** and **Tippecanoe `4f2621186acfec33b63ddf636f665623c0fef2dd`**. `import-hydrographic-oracle.py` invokes the original `AuxDataLayer` and `Importer` APIs with the original definitions/options. Only private copies of text inputs are renamed to `.csv`, by the original model. The targeted dependency adapter records two NE geometry-column renames, **`geom` → `geometry`**, so unchanged SQL 006 can consume those tables. It changes neither geometry bytes nor source attributes. Do not infer a whole-pipeline upstream bug or claim that the complete ABT orchestrator ran.

Each actual original execution uses an ordinary-user private PostgreSQL database on Linux ext4, no TCP listener, a verified **4-GiB cgroup / zero swap / four aggregate CPUs / 512 tasks / 30-minute outer deadline**, 2-GiB work budget and 20-GiB free-disk reserve. All four executions stop the private database and transient service, with the cgroup empty. No WSL/system database configuration changes are needed. First execution: **7.773 seconds**, peak **592,973,824 cgroup bytes**; this tiny component is not a planet speed benchmark.

## Actual-source results

The original view contains **1,061 rows**: **102 USGS**, **15 NGA** and **944 curated NE**. Every real domestic class has a source-ID/coordinate/name example present in the actual original view: Stream, Reservoir, Lake, Spring, Canal, Bay, Swamp, Basin, Channel, Gut, Bend, Falls, Rapids, Glacier, Arroyo and Sea. The three real out-of-range longitude records remain ineligible Ridge/Summit inputs and produce no hydrographic label.

The candidate adapter executes the production SELECT through DuckDB over the **same raw case inputs**, rather than treating the canonical prepared label file as the reference. Native SQL output comparison matches **1,059/1,061 rows**, including every output attribute and exact double point coordinate, with numerical carriers compared by value. The two residual rows are the equal-priority NGA names below.

The actual candidate uses the unchanged frozen **CC5 Java profile**, SHA `cc5ed155f81435167952e5b3c92e14d02f10f7332c348d2f1870c0a76d496183`, `--point-grid=tippecanoe --point-order=tippecanoe --tag-compatibility=upstream`, world emission, z0–13 and a 2g heap. This is evidence for those explicit settings, not adoption of the experimental point grid into the queued core's defaults.

Both complete archives pass **7,472 tiles / 8,488 label instances / zero errors**. Exhaustive canonical comparison matches **8,475 instances**. The other **13 instances** pair at exactly the same geometry with identical attributes except `name`; there are no additional unexplained feature/geometry/zoom differences in this control. The strict whole-archive comparison remains **not equivalent**, rather than waiving these residuals.

### Original name ties and wire carriers

| Coordinate | Original first execution | Candidate | Original reversed-NGA diagnostic |
| --- | --- | --- | --- |
| `-79.067143,43.260456` | Riviere Niagara | Niagara River | Niagara |
| `-75.113333,19.967222` | Arroyo Pozo Redondo | Pozo Redondo | Arroyo Pozo Redondo |

The raw rows have equal winning SQL priority. The original `ORDER BY` does not resolve them by language, `name_rank` or source ID. Reversing the same NGA records changes the original Niagara choice; it does not create a new preferred reference. Repeating the original with identical input order preserves **all 1,061 rows and all 7,472 compressed tile blobs**. Keep one entire original execution as the comparison target; do not mix favorable rows or tiles from different executions.

Canonical comparison does not establish identical protobuf number carriers. The separate wire audit finds:

- `scalerank`: **7,846** instances use native `int` versus candidate `sint`.
- `min_label`: **5,521** use native `int` versus candidate `double`; another **389** use native `float` versus candidate `double`.

Values match, and the two visual controls below are identical, but exact carrier fidelity remains an explicit work item.

## Demonstrated projection defect and correction

A separately identified **synthetic** case includes five eligible domestic points: ordinary longitude, ±181.125°, and ±540.125°, plus non-Official, unsupported-class and empty-name negatives. These are constructed controls, not retrieved USGS/NGA records. The original raw import/view retains the unwrapped coordinate. Its original `projection.cpp` clamps finite longitude to **±360° before world wrapping**. Thus ±540.125° export at longitude zero; the former adapter's repeated modulo placed them near the dateline instead, changing tile coverage and buffer duplicates.

The first complete synthetic comparison fails with **20 native-only / 10 candidate-only instances**, despite passing structural QA. That failed result is retained under `test-output/hydrographic-wrap-comparison-v1/`.

The production `source_longitude_sql` now applies the original finite-longitude clamp before wrapping **for USGS only**, and the case adapter calls that same function. USGS geometry does not participate in coordinate deduplication or spatial joins in SQL 006, so this preserves the final export semantics. The existing NGA coordinate-group policy remains separate. NULL and nonfinite coordinates remain invalid for the source audit.

An independent fixture, `src/test/resources/fixtures/hydrographic-wrapped-native.json`, retains the actual original MVT coordinates for all five positives across zooms and the negative input controls. After the fix, fresh complete output matches **all 7,163 native tiles / 7,881 instances / full feature sequence**, with zero schema/geometry errors and no missing or extra features. Number-carrier normalization still applies to that canonical comparison.

The fix preserves **every compressed tile coordinate/blob in the 7,472-tile real-source candidate**, verified by a fresh adapter and generation. It does not modify the canonical prepared labels, source downloads, active building profile or queued country inputs. `--output-directory` now supports a separate versioned global/regional adapter destination under prepared data or generated output; existing mismatched receipts still reject reuse.

## Visual and test evidence

The actual original and candidate label-only archives render **Columbia River at z13** and **Pamlico Sound at z10** through all five supplied styles: TOPO, DARK, LIGHT, BROWN and GRAY. All **ten PNG pairs are byte-identical**, with zero changed pixels, verified served center-tile bytes and complete viewport coverage. Sample TOPO/DARK images were inspected: the intended named label is visible. Other 58 vector layers are absent in this component control; this is not final full-basemap visual acceptance. Both test servers have been stopped using their matching process/config records.

All **99 Python tests** pass with retained exit-zero receipts, including the native projection fixture and versioned-output safety tests. The production hydrographic self-test passes. The final generation/QA/comparison sequence completes under **4 GiB** in **13.531 seconds**, peak **1,476,534,272 committed job bytes**. No Java profile or shared helper pinned by the running/queued country or building work was changed. Earlier 203-Java-test evidence remains separate and unchanged.

## Junior handover phases

- [x] **US-H01:** Verify complete parent identities; freeze exact selected raw records and full NE name context. Command: `.tools/geo/python.exe scripts/prepare-hydrographic-oracle-case.py --output-directory test-output/NEW-CASE`.
- [x] **US-H02:** Stage the three files and `case.json` on ext4; verify byte counts/SHAs. Retain the case SHA in the command before launching the original worker.
- [x] **US-H03:** Run the original under the reviewed cgroup supervisor with `config/abt-hydrographic-oracle.json`. Require original import row/CRS counts, unchanged whole SQL/export/bundle, complete row capture and successful private cleanup.
- [x] **US-H04:** Generate the same-input candidate adapter with `scripts/prepare-hydrographic-case-output.py --case DIRECTORY --case-sha256 SHA --output-directory test-output/NEW-ADAPTER`. Compare full rows with `scripts/compare-hydrographic-rows.py`; preserve differences rather than selecting only matching features.
- [x] **US-H05:** Generate all z0–13 candidate tiles with the explicit point-grid settings above, run `ValidateArchive` on both sides, then `compare-generated-archives.mjs --require-sequence`. Retain nonzero comparison exits when differences exist.
- [x] **US-H06:** Execute the original repeat, input-order reversal and independently expected positive/negative wrapped controls. Preserve the failed pre-fix comparison, native fixtures and full successful post-fix controls.
- [x] **US-H07:** Pass the 99-test suite/self-test, exact preservation of real-source payloads and the ten style-image comparisons. Record any failed setup attempts separately: the initial synthetic staging attempt failed on its BOM-prefixed header before producing a usable synthetic case; the fresh v2 case supplies the actual evidence.
- [ ] **US-H08:** Port/test native numeric-carrier selection to improve exact wire fidelity. Use an independent original fixture covering integral/fractional/negative/large values; do not infer type equality from the canonical comparator.
- [ ] **US-H09:** Qualify any default point-grid change across all affected point layers, regional controls and styles. Keep the current frozen core/land-cover/building commands intact until their own publication gates finish.
- [ ] **US-H10:** For future sources, generate a **fresh versioned** production adapter, e.g. `.tools/geo/python.exe scripts/prepare-hydrographic.py --output-directory test-data/prepared/adapters/hydrographic-label-v2`, and verify complete source hashes, counts and case/world-window consistency before adoption. The canonical old labels remain valid frozen inputs; their actual raw domestic exceptions are all within the corrected clamp's unchanged domain.
- [ ] **US-H11:** Complete US road/interstate/border and actual original shooting-range import/final-eligibility controls, military polygon/buffer/order work, larger-output context checks, country assembly and final five-style review. This hydrographic component does not satisfy those branches.

## Artifacts

| Evidence | Location |
| --- | --- |
| Exact raw case / original parent receipt | `test-output/hydrographic-native-case-v1/` |
| First native execution / import commands / full rows / bundle | `test-output/hydrographic-native-run-v1/` |
| Original repeat / reversed-NGA / synthetic executions | `test-output/hydrographic-extended-controls-v1/{repeat,reverse,synthetic}/` |
| Real-source SQL row comparison / source-ID outcomes | `test-output/hydrographic-row-comparison-v1/`, `hydrographic-source-outcomes-v1/` |
| Full actual MVT QA / residual names / wire carriers | `test-output/hydrographic-mvt-comparison-v1/` |
| Failed pre-fix synthetic comparison | `test-output/hydrographic-wrap-comparison-v1/` |
| Fixed tests, generation/QA/sequence and exact payload controls | `test-output/hydrographic-fixed-verification-v1/` |
| Ten style image pairs, served-byte checks and server lifecycle | `test-output/comparisons/hydrographic-native-v1/` |

Tracked artifact hashes and exact outcomes: [hydrographic evidence](evidence/us-hydrographic-native-20261024.json). The independent global building validator and serial country retries remain governed by [country cache/headroom operations](country-cache-headroom-retry.md); check actual process handles before acting on historical snapshots.
