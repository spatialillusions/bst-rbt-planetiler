# Complete Sweden assembly, visual controls and source-worker qualification

25 October 2026. All **59 base layers** now have a complete Sweden development assembly, full archive QA and opaque layer-payload conservation. Six Swedish locations have **70 reference/candidate image pairs across all five supplied styles**. This is substantial country evidence; remaining source/context, US fidelity and scale gates still prevent release or planet acceptance. Contours are excluded on both sides.

## Completed deliverables

| Deliverable | Verified result |
| --- | --- |
| Uniform Sweden land cover v5 | **188,178 tiles / 10,619,606 instances / zero errors**; whole archive and every **81,016 native operations** identical to accepted six-worker v4 |
| Complete Sweden basemap v1 | **596,926 tiles / 198,057,315 instances / zero errors**, 59 declared base layers |
| Assembly conservation | Every opaque family layer payload preserved through merge/storage; independent eight-worker whole-archive QA |
| Preview provenance | Real `.merge.json`, source-family receipts, individual profile/coverage identities, archive SHA, frozen validator, conservation and complete QA checked; no fabricated ordinary build receipt |
| Swedish visual controls | Six locations, 14 viewports, five styles: **70 pairs**; every active source family covers every selected viewport; local/served center tiles identical |
| Source-worker experiment | Four to eight source workers; entire core archive identical; **797.5 → 678.484 seconds**, **14.9% less elapsed time** |
| Tooling | **50 Node tests pass**, zero failures/skips; actual gallery browser interaction passes. Existing **245 Java / 127 Python** qualification remains applicable: no production Java/Python code changed in the assembly/preview work |

[Checked-in evidence](evidence/sweden-basemap-20261025.json) identifies the frozen commands, resources, comparisons, images and source hashes. Runtime artifacts remain under the project's central `D:\geodata\projects\bst-rbt-planetiler\outputs`; repository `test-output` paths are compatibility junctions.

## Published archives and coverage

The complete archive is `test-output/candidates/sweden-basemap-v1.mbtiles`, **5,708,025,856 bytes**, SHA-256 **`d4e66c78d7193d2684341522b0f45b80ad1061178b8aa7b2f7c1d4424c0d230b`**. Its supported publication is `.merge.json`, with parity still false. Exact merger commands/resource/publication are in `test-output/sweden-basemap-uniform-v1/`; immutable merger evidence is in `test-output/family-assemblies/sweden-basemap-v1/`. Guarded assembly takes **217.344 seconds**, peak aggregate commit **1,814,634,496 bytes**, under 8 GiB.

The four disjoint families are the selected verified global building owners, Sweden cemeteries, corrected uniform core v7 and qualified uniform land cover v5. Buildings/cemeteries retain their individually qualified older profile hashes. No claim is made that every family was rebuilt with the new profile.

Core, cemetery and land-cover emission bounds are **9.75,54.5,25,69.6**. Exported building owners cover **0,48.92249926375824,33.75,70.61261423801925**. The outer archive footprint therefore includes a building-only margin. Do not present all 596,926 coordinates as complete basemap coverage, infer Europe coverage from the outer bounds, or infer legitimate absence from an empty layer. Preview validation checks **each active family's bounds and emission zooms**, rather than using their union.

Land-cover v5 is `test-output/candidates/sweden-landcover-v5-uniform.mbtiles`, **1,009,152,000 bytes**, SHA **`3e743948f89a51d8815b6716ddd89ae48e2320e1a8f678a163f8606334cb2aea`**. Successful source/cascade/context/native and complete compressed-payload checks are in `test-output/graph-mode-landcover-v2/verification.json`, `comparison.json` and `native/verification.json`. Guarded generation takes **919.031 seconds**, peak **13,227,642,880 bytes (12.32 GiB)**, under 32 GiB. Settings remain source eight, join/render/native six, QA eight, 18g heap, explicit uniform keys and the accepted upstream/Imposm/PostGIS/GEOS/Tippecanoe/tiny-landcover recipe. The previous running observations are historical; this job is terminal.

## Visual evidence and interpretation

Open the offline interactive gallery at `test-output/sweden-basemap-visual-v2/gallery.html`. It supports location/zoom and style selection, side-by-side views, a split slider and links to original, candidate, difference and blended PNGs. Keep its sibling `renders` directory. `gallery.html.json` verifies 155 inputs: the completed verification, all 14 reports and all 140 reference/candidate images. The actual Edge browser control checks loaded images, 14 viewport choices, five styles and slider/style interactions with no JavaScript errors; screenshot/receipt are beside the gallery.

| Location | Style zooms |
| --- | --- |
| Stockholm urban/harbor | 8, 10, 13, 15 |
| Gothenburg coast | 10, 13 |
| Siljan lake | 9, 13 |
| Abisko mountains | 9, 13 |
| Småland rural | 10, 13 |
| Luleå river/coast | 10, 13 |

Styles are TOPO, DARK, LIGHT, BROWN and GRAY. Both sides use the supplied original styles/assets and the same terrain raster, with contour display layers removed. Copied configuration/styles are in `test-output/comparisons/sweden-basemap-v2/`; supplied input assets remain unchanged. Images are 768×768. Three comparison workers use two private TileServer GL 5.6.0 services, one render pool each. Exact prepare/start/render/stop commands are retained in `test-output/sweden-basemap-visual-v2/`. All owned servers close successfully.

The largest perceptually changed fraction is **1.84716%**, Stockholm z13 TOPO, followed by **1.507%** in DARK. Other style maxima are below 0.687%. These are pixelmatch measurements at threshold 0.1 with antialiasing excluded, **not a calibrated acceptance budget or a claim of 98% exact data**. Label choice/placement, outlines, source histories and geometry require interpretation. The earlier strict same-input native controls remain necessary alongside these historical-RBT images.

Same-reference repeated Stockholm z13 images have zero threshold-changed pixels in all five styles. Supplemental decoded-RGBA analysis proves four PNG pairs byte/RGBA identical; GRAY differs at **one pixel, one channel, intensity delta one**. Do not describe all five PNG pairs as byte-identical: `--require-identical` in the legacy image comparator checks threshold pixels. `pixel-analysis.json` preserves exact encoded and RGBA results for the repeats and all 70 candidate pairs.

The first visual attempt, `sweden-basemap-visual-v1`, exhausted its **8-GiB aggregate cap** (`bad allocation`/connection reset); retain its partial renders/logs. V2 uses an explicitly admitted **16-GiB cap**, succeeds in **20.531 seconds**, peak **8,937,684,992 bytes (8.32 GiB)**, and closes both servers. This is a renderer resource correction, not evidence of an invalid MBTiles archive. All current comparison jobs are terminal.

### Stockholm harbor label classification

Reference **Hammarbyleden** and candidate **Nybroviken** share the point **18.083333,59.333333**. A scan of all **2,584,820** frozen NGA hydrographic rows, with verified source/manifest hashes, finds three eligible minimum-priority names there: those two and **Ladugårdslandsviken**. Pinned original `006_geonames_hydrographic.sql` selects `DISTINCT ON(geometry)` ordered by geometry and name-type/non-null priority, with no further tie-break. Both observed names are legitimate equal-priority choices for the frozen input. `stockholm-hydrographic-observation.json` retains actual tile attributes and `stockholm-hydrographic-source-tie.json` retains rows/IDs and SQL/source identities.

This explains an underdetermined selection in the current frozen data; it **does not prove the historical RBT used this exact source snapshot**, nor waive unrelated label differences. No place-specific name override was added.

## Eight-source-worker experiment

`test-output/candidates/sweden-core-v8-source-eight.mbtiles` has exactly the same **1,222,758,400-byte** archive and SHA **`2578c4c1e21d3fee613f646f603570406ce8062268a02e3788b051a07eff0935`** as corrected core v7. Both pass complete QA: **346,896 tiles / 21,953,879 instances / zero errors**. Input/profile/geometry settings/context and all 107 common implementation pins agree; only source worker count changes from four to eight. Generation elapsed is **797.5 / 678.484 seconds**, peak commit **14.89 / 16.42 GiB**, within the unchanged 32-GiB cap. Total measured CPU rises slightly; this is an elapsed improvement on this host, not an isolated ABT benchmark or Europe/planet capacity proof.

Commands/source/resource/SHA checks are in `test-output/graph-mode-source-eight-v1/verification.json` and its sibling receipts; managed work is `test-output/country-core/sweden-v8-source-eight/`. V7 remains the assembly input because v8 has identical data; no remerge is needed merely to claim faster provenance. Defaults remain four source workers and legacy graph keys. New qualified experiments may select eight workers and uniform explicitly.

## Handover phases and exit checks

- [x] **SB-01:** Finish uniform land-cover generation, full QA, whole-archive/payload equality and every native/source/cascade/context operation comparison.
- [x] **SB-02:** Assemble all 59 disjoint base layers; retain family coverage/profile identities; require wire conservation and complete eight-worker archive QA.
- [x] **SB-03:** Verify real assembly provenance in preview tooling, preserve supplied assets, and prevent wider building bounds from masking incomplete family coverage. Four adversarial provenance cases and the coverage regression pass in the 50-test Node suite.
- [x] **SB-04:** Render the six Swedish cases/all five styles; preserve reports, exact repeats, difference images, source-name investigation and tested offline gallery. Do not assign an arbitrary passing pixel threshold.
- [x] **SB-05:** Qualify eight source workers independently; require identical entire core archive and measured aggregate memory/time.
- [ ] **SB-06:** Resolve the [military polygon/label residuals](military-native-comparison.md) and [US acceptance phases](us-regression-and-large-area-verification.md). Start from the full original 825-polygon output and exact linearized DISDI input. Current-profile conservation is a control, not a substitute for original fidelity. Prove raw clipping/simplification/tiny reduction against independent original cases before broadening that path.
- [ ] **SB-07:** Complete every [Sweden layer ledger](sweden-layer-validation.md) source/context/native/style classification, including independent evidence for legitimate absence. These 70 images do not establish all zooms, all geography or US-only behavior.
- [ ] **SB-08:** Qualify largest tasks, preparation throughput, country/context/partition boundaries, capacity and remaining serial bottlenecks. Admit Europe only through [country-to-planet gates](country-to-planet-validation.md); retain bounded parallel execution and no smaller-union-tree speed shortcuts.
- [ ] **SB-09:** Produce and completely verify the planet when the scale/capacity gates permit. Contours/peaks remain an optional separate extension.

For a new preview use `scripts/prepare-comparison.mjs` with the real assembled candidate, fresh output directory and explicit `--renderer-workers 1`; use the retained prepare command as the complete recipe. To produce another offline gallery run `.tools/node/node-v22.23.3-win-x64/node.exe scripts/create-render-gallery.mjs --verification test-output/sweden-basemap-visual-v2/verification.json --output test-output/FRESH/gallery.html`. The producer verifies all source images/reports and requires fresh output/receipt names. Preserve executed scripts and receipts; copy a command to new work rather than editing prior evidence.
