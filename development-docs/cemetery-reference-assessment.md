# Cemetery fidelity assessment and next work

23 October continuation after hardware installation: all remaining subtype differences in the fixed v3 sample are now isolated to two Tokyo source locations. [Historical source reconstruction](source-difference-register.md) reproduces both older exported areas exactly and confirms their changed mapping tags. The mausoleum's edit predates RBT production, implying an older reference input snapshot rather than a post-production change. Rank/other attributes, unmatched features and tiny-polygon geometry remain unresolved. Comparison diagnostics now retain bounded examples by differing attribute, including normalized bounds, so numerous rank changes cannot hide rare subtype examples. All 30 Node tests pass (`test-output/geometry-attribute-examples-node-suite.log`); the fixed sample's totals and coordinates remain unchanged. Rotterdam/Washington complete-profile replays are running from D: using the frozen `97d77d...` profile; inspect terminal QA before claiming success.

Updated 23 October 2026. Code checkpoint `8e6981d`; all 59 layer rows remain partial. The latest complete family is `test-output/candidates/global-cemeteries-v3.mbtiles`, not the earlier unversioned or v2 candidates. Read [family operations](independent-family-operations.md) for generation and [assembly operations](family-assembly-operations.md) for composition. This assessment supplements P3, P5-03, P6-04 and P8; it does not close their exit gates.

## Corrections found through reference comparison

**Mapping priority:** ABT's `OSMProcessing.export_imposm_mapping_file` writes the combined mapping with `yaml.safe_dump(..., default_flow_style=False)`. Its default key sorting changes precedence from the original schema-file order. Imposm's YAML loader assigns ordered matches from the emitted mapping and selects the earliest applicable match. The original Java implementation incorrectly chose the first key in the source file. It now precomputes sorted matching keys per table; the original inclusion-only extraction mapping remains unchanged. No existing source subset needed redownloading or recropping.

Primary code: [ABT exporter](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/abtv2-tools/abt/osm_data_model.py), [Imposm configuration](https://github.com/omniscale/imposm3/blob/3d25f252a2d7627e1a2600b281c46cc8ec183698/mapping/config/config.go), [Imposm matcher](https://github.com/omniscale/imposm3/blob/3d25f252a2d7627e1a2600b281c46cc8ec183698/mapping/matcher.go). The ABT exporter has the same behavior at pre-reference commit `85cf076`. Reproduction with an isolated PyYAML 6.0.3 wheel and the actual filtered planet is retained as `test-output/research/mapping-order-proof.py`/`.json`; the locked GIS environment was not changed.

Concrete proof: way **404594030**, Mount Solo Cemetery, has both `amenity=grave_yard` and `landuse=cemetery`. The source YAML chooses `landuse`; ABT's emitted mapping chooses `amenity`. RBT's exact matching geometry exports `grave_yard`. The Java regression now asserts that result. Seven other matching Hudson Cemetery ways in the inspected current source have the same priority conflict. This affects generic OSM mapping, so all regional basemap checks must be rerun before release; the active frozen building-only global stage does not read these OSM mappings.

**Rank precision:** [024_cemetery.sql](../vendor/rbt-schema/carto_sql/024_cemetery.sql) exports `area_part` as Float32 but independently orders `RANK()` by full-precision projected area. Ranking the exported Float32 value created false ties. The store now keeps a private double-precision rank area and strips it before output. The regression has equal exported areas but ranks 1 and 2; separate identical-area fixtures retain true ties and gaps. The v1/v2 full-archive comparison found 6,712 changed tiles / 7,319 changed label tile-features, with all 3,841,149 polygon tile-features equivalent and their sequence unchanged. These counts compare generated candidates, not RBT. Numerical equivalence to PostGIS projection for exceptionally close areas remains a separate concern.

## Latest complete family and controls

| Evidence | Result |
|---|---|
| Global v3 archive | 415,264,768 bytes; SHA `57637cfc2173cb599e6441de8e15e23abda93f6be07f1828d2b7eff035e92515` |
| Frozen profile | `97d77d3fac477dc79bba17fd34c4283b5f08f85b8850248e726544cfd2cf0ddc` |
| Whole-archive QA | 925,148 tiles / 7,619,435 tile-features / zero errors |
| Layers | 3,781,148 cemetery-label / 3,838,287 cemetery-polygon tile-features |
| Complete global context | 700,142 included parts; 97,560 properly contained parts |
| Generation | 89.51 seconds; 2 GiB heap / four workers; Java peak working set 2,881,302,528 bytes; sampled run directory 1,369,648,731 bytes |
| Source/SDK processing | Zero processing failures, SDK losses, diagnosed omissions or partial rings |
| Stockholm filtered/full-parent v3 control | All 417 stored tile bytes identical; complete QA required on both paths |
| Full Stockholm basemap with corrected mapping | 2,036 tiles / 1,612,833 features / zero QA errors; zero processing/SDK losses; one existing reviewed source omission |

The complete global source is still `global-cemeteries.osm.pbf`, SHA `4ac3efd8a9b12229a79a3f70b7bb3d8b81355b39ec8be6a840d86cab64e79813`, from parent SHA `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`. Profile correction changes classification/rank handling, not source bytes. Measurements overlap independent building work; they are development observations, not isolated performance/RBT speedup claims.

Detailed evidence is under `test-output/independent-families/global-cemeteries-v3`, `comparisons/data/stockholm-cemetery-filter-control-v3.json`, `validation/stockholm-mapping-order-control.json` and `comparisons/renders/stockholm-mapping-order-control-z13`. The latter five contour-free styles have complete viewport/tile-byte checks and changed-pixel percentages of 1.8473 / 1.5072 / 0.6688 / 0.6868 / 0.6636 for TOPO / DARK / LIGHT / BROWN / GRAY. This one Stockholm view does not establish all-region/all-zoom visual parity.

## Fixed geographic reference sample

[compare-cemetery-strata.mjs](../scripts/compare-cemetery-strata.mjs) picks a deterministic candidate z13 tile from each occupied cell of a 12×6 Web Mercator grid, then adds the nine existing configured centres. It compares each location at z9–13, decoding only the two cemetery layers. There are **41 occupied grid cells / 250 location-zoom comparisons**. `--selection-from` freezes an earlier report's exact coordinates and records its SHA, so code iterations compare the same locations even if candidate coverage changes.

```powershell
& .tools/node/node-v22.23.3-win-x64/node.exe scripts/compare-cemetery-strata.mjs `
  --candidate test-output/candidates/global-cemeteries-v3.mbtiles `
  --selection-from test-output/comparisons/data/global-cemetery-strata-v2.json `
  --output test-output/comparisons/data/global-cemetery-strata-v3.json
```

The current fixed sample has zero candidate schema errors. Equivalent paths ignore ring starts/direction/multipart order; they do not prove source identity. Unmatched counts also depend on the diagnostic nearest-neighbour rules. Counts below include repeated features across zooms and are not estimates of global error rates.

| Fixed sample evidence | Before mapping correction, v2 | Corrected mapping, v3 |
|---|---:|---:|
| Label equivalent paths | 13,491 / 13,572 reference labels | 13,500 / 13,572 |
| Label subclass differences on equivalent paths | 67 | 4 |
| Polygon subclass differences on equivalent paths | 37 | 1 |
| Unmatched reference / candidate labels | 76 / 132 | 67 / 105 |
| Unmatched reference / candidate polygons | 182 / 1,351 | 152 / 1,318 |

Most remaining label attribute differences are ranks: 10,923 unnamed and 115 named equivalent-path label pairs have different ranks in v3. The supplied RBT archive predates the selected OSM planet, so source changes can move global rank positions without changing a local geometry. **That is a hypothesis for these remaining differences, not an accepted blanket explanation.** Isolate objects and compare historical tags/complete matched-source rank groups before accepting individual differences. Area, name and religion discrepancies also remain.

Polygon mismatches concentrate at low zooms. Before the mapping correction, z9 had 6,947 reference versus 8,028 candidate polygon features; z13 had 100 on each side, with 62 equivalent paths. The new fixed sample preserves the same diagnostic limitations. Label positions largely agree while polygon reductions/simplification differ, making tile geometry processing a priority.

## Remaining geometry behavior and phased work

The reviewed Tippecanoe implementation reduces tiny polygon rings using signed area and an accumulator shared across a tile's feature stream, sometimes emitting a square when accumulated area crosses its threshold. Holes and feature order affect this process. Reduction precedes subsequent simplification, and the maximum-zoom exclusion is explicit. See [reduce_tiny_poly](https://github.com/felt/tippecanoe/blob/4f2621186acfec33b63ddf636f665623c0fef2dd/clip.cpp#L1048) and its [tile processing call](https://github.com/felt/tippecanoe/blob/4f2621186acfec33b63ddf636f665623c0fef2dd/tile.cpp#L2155). This is not reproduced by the current zero-minimum-pixel-size policy or by dropping all small source polygons. The exact executable that made the supplied reference remains unknown.

1. **Freeze diagnostics (P8):** preserve v3 archive/receipt/profile, fixed sample reports and source proof; add a reference-conditioned geographic sample to detect candidate omissions outside its chosen cells. Add targeted cemetery-centred render cases, rather than relying on the Stockholm city-centre image.
2. **Isolate differences (P5-03/P8):** investigate the remaining subtype cases and named-rank groups first; capture raw IDs/tags, historical source evidence and full group membership. Keep source exceptions object/input-specific. Do not rewrite current tags/ranks merely to imitate older output.
3. **Port reduction ordering (P3/P6-04):** design access to clipped geometry before simplification/quantization and a bounded, deterministic per-layer tile stream. Preserve precision and feature order; the existing post-encoding layer merger cannot reconstruct lost pre-simplification geometry. Start with a separately gated experiment.
4. **Independent oracle tests:** use a pinned Tippecanoe executable on identical synthetic inputs. Cover threshold equality/overflow, several small rings, holes, multipart shapes, different orders, clipping/seams, z12/z13 precision and the maximum-zoom flag. Compare commands, surviving attributes and aggregate covered area; ordinary min-pixel tests are insufficient.
5. **Regional acceptance:** rerun the fixed sample, complete archive QA and cemetery-centred views in all five styles. Diagnose remaining Wagyu/GEOS/JTS repair and clipping differences separately. Enable a new default only with supported improvement and no material geometry/visual regression.
6. **Global acceptance:** regenerate the complete family, prove filtered/full-input controls and resource budgets, compose it with completed families using payload conservation/full QA, then continue the 59-layer release gates.

Junior developers should implement steps 1–2 and the synthetic oracle harness before changing shared renderer code. Steps 3–5 require review because feature order, pre-quantization geometry and polygon repair interact across many layers. Existing SQL area/zoom filters remain in place; the missing reduction behavior is an additional stage.

## Cross-layer regression: corrected mapping and dense Tokyo geometry

The complete Tokyo replay with corrected mapping and default JTS repair **rejected publication**: `builtup_polygon`, XYZ 9/454/201, `TopologyException: Ring edge missing`. Preserve `tokyo-mapping-order-control.mbtiles`/its failed build receipt and `test-output/geometry-failures/coalesce-z9-44472b2b-307f-443c-9c4b-95067be0b72e.json.gz`. This is an implementation robustness failure, not an accepted source omission. The corrected mapping must remain; changing tags back to avoid the geometry would undo the proven classification fix.

The existing explicit `--native-polygon-repair=true` fallback succeeds for the same current profile. Its frozen candidate is `tokyo-mapping-order-geos-control.mbtiles`, 240,582,656 bytes. Complete QA passes **968 tiles / 14,325,338 features / zero errors**, with zero processing/SDK losses, the existing five precisely reviewed source omissions and zero partial-ring cases. The single native repair consumes 185,360,384 peak committed bytes under the 2 GiB cap. Generation takes 199.96 seconds at 4 GiB heap, 5,022,658,560 peak Java working-set bytes and 2,834,141,298 sampled run-directory bytes, during concurrent building/test work.

The new committed `tokyo-mapping-order-z9-*` fixtures contain 35,154 original encoded features / 35,514 polygons and a separate GDAL/GEOS 3.14.1 oracle. Independent command decoding followed by union/precision reduction produces WKB SHA `4b4f40e4aeafe46404422c9451b14ebf65efa34f35bd4b2e4bb99a4cd4af89b4`; the actual production native repair produces exactly that SHA. The added Java regression checks every normalized output coordinate, area and retained attributes in default ordering. All **140 Java / 29 Node / 30 Python** tests pass. The native flag remains explicit/default-off; this verifies the fallback, not exact Wagyu equivalence or release approval.

Five actual Tokyo styles also render with complete viewport/tile-byte checks. At z13/768×768, changed-pixel percentages are TOPO 1.0071 / DARK 1.1197 / LIGHT 1.2085 / BROWN 1.2151 / GRAY 1.0898. At z9, a 640×640 viewport fits completely inside the regional source bounds and covers the repaired area: 0.8403 / 0.7236 / 0.0813 / 0.0818 / 0.0535 respectively. These are independent per-view diagnostics, not calibrated budgets. The render harness now accepts `--cases FILE` and records that exact configuration SHA; the standard viewport remains unchanged.

Before a default global build, decide and validate the bounded repair policy with additional dense regions. Retain the default's deliberate rejection until repair behavior is supported. Rotterdam/Washington replays remain outstanding for the corrected mapping. The native helper's time, vertex, byte and memory limits still apply; larger or different global failures are not automatically approved by this one success.

Packaging note: repeated builds previously had identical uncompressed JAR entries but different ZIP timestamps, creating needless new exact-profile hashes. `project.build.outputTimestamp` now fixes archive timestamps. Two complete package invocations produce identical SHA `747bbfc2c00c06d7cc2bfcdcd99a6bec7c52d71c0d0c97e1d5f708f3766efec5` (`test-output/reproducible-profile-proof.json`). Validated data/context above continues to use its **frozen `97d77d...` artifact**. Do not substitute the new reproducible target JAR into older context receipts; new contexts retain strict exact-JAR binding.

## Regional regression after the move to D:

The corrected-mapping Rotterdam replay with frozen `97d77d...` and default repair is complete. `rotterdam-mapping-order-control.mbtiles` is 124,387,328 bytes, SHA `ebc4299fbc712fbdecf3d91c40e174ae3a9fdacd3ec3acbdddb0d19725c422fa`. Whole-archive QA passes **1,325 tiles / 5,489,313 features / zero errors**; processing failures, SDK losses, diagnosed omissions and partial-ring diagnostics are all zero. Evidence: `test-output/validation/rotterdam-mapping-order-control.json` and the candidate's `.build.json`.

Five actual styles at z13/768 pixels have complete viewport coverage and exact served-center-tile checks. Changed-pixel percentages are TOPO **0.7831**, DARK **0.9259**, LIGHT **0.9245**, BROWN **0.9593**, GRAY **0.9172**. Reference/candidate/difference TOPO images were also inspected: broad geometry agrees; road/water label selection/placement and scattered source-detail differences remain. Reports/images are under `test-output/comparisons/renders/rotterdam-mapping-order-control-z13`. These uncalibrated per-view values are not regional parity acceptance.

Generation took 649.61 seconds at a 4 GiB heap / six workers; Java peak working set was 3,281,346,560 bytes and sampled run-directory size 2,156,699,289 bytes. It overlaps global building work, rendering and tests on the relocated, initially cold filesystem. OSM pass two reports substantial file-write blocking, while the context stage spends 4m54s in joins; a main-thread snapshot identifies `DeferredLandcover.cellUnion`/JTS union. Retained snapshots are `test-output/rotterdam-mapping-order-thread-20261023.txt` and `rotterdam-mapping-order-joins-thread-20261023.txt`. The older profile's 176-second observation is neither an equivalent-code nor isolated-hardware baseline. Investigate the union cost and disk behavior before claiming a performance improvement.

Washington uses the same frozen profile and is still in progress at this checkpoint. Its candidate/run ID is `washington-mapping-order-control`. Exact generation arguments, heap and source choices are retained in each `test-output/performance/<run-id>/metrics.json`; choose fresh output/run IDs for reruns, set `RBT_PROFILE_ARTIFACT` to the frozen `97d77d...` jar and `RBT_HEAP=4g`, then use `Measure-Rbt.ps1`. Run whole-archive validation with that frozen jar before preparing comparison servers or accepting renders. The combined launch log is `test-output/regional-mapping-resume-20261023.log`.
