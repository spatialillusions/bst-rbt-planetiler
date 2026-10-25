# Sweden core-layer acceptance checklist

**Current, 25 October:** [Complete Sweden assembly/visual qualification](sweden-basemap-visual-qualification.md) verifies every family payload through the **59-layer / 596,926-tile / 198,057,315-instance** output and complete eight-worker QA, zero errors. Land-cover uniform conservation and all 70 Swedish style pairs are terminal. Each active family's viewport is checked independently; the wider building-only footprint is not complete basemap coverage. These shared structural/visual controls apply to the ledger below, but do not individually close source/context/native/legitimate-absence requirements. Older running/assembly-pending notes are historical.

**25 October update:** [Corrected core v7](country-core-uniform-qualification.md) passes complete country QA and all 25 ocean/built-up native attributions, preserving every payload in the other 52 layers. Fresh uniform land cover is running; final 59-layer/style/context and legitimate-absence acceptance remain open. Earlier core-v4/v5 blocker and scheduling notes below are historical.

**Latest threading qualification:** Core v5 passes the same complete structural QA as v4, preserves every country water payload byte and every per-layer count, and reduces joins **4m57s → 2m33s**. The wider byte scan finds two `ocean_polygon` geometry residuals; [the explicit ocean gate](ocean-country-renderer-residuals.md) remains open. Neither archive is final native/style/context acceptance. V4 remains the supported composition baseline while that issue is investigated; no jobs remain active from this qualification.

**Latest publication state:** Core v4 now passes complete QA/publication: **346,896 tiles / 21,953,879 instances / zero errors** ([evidence](evidence/sweden-core-publication-20261024.json)). Land-cover v3 passes **188,178 tiles / 10,619,606 instances / zero errors** ([evidence](evidence/sweden-landcover-publication-20261024.json)); the former crash tile is valid. Per-layer generation/QA counts below are updated, while native/style/context and legitimate-absence gates remain explicit. [Parallel water qualification](parallel-water-processing.md) runs fresh core v5 separately and does not replace v4 until its own complete proof passes. The scheduling/failed-run notes below are historical.

**Independent hydrographic progress:** [The USGS/NGA/NE native control](us-hydrographic-native-comparison.md) covers all 16 domestic classes and complete shared NE context; its projection repair, complete tile controls and ten style images pass. This is separate from pending Sweden core/publication and does not accept any country row below. Numeric carriers and default-grid adoption remain explicit gates.

**Current scheduling update:** [Cache/headroom recovery](country-cache-headroom-retry.md) supersedes earlier running/queued observations. Core v3 hit the host free-memory guard; land cover v2 was never launched. Fresh core v4 and land cover v3 are queued serially after complete building publication. No final country-layer acceptance is claimed.

**Land-cover update:** [Scoped empty-command repair](landcover-empty-command-repair.md) passes 203 Java tests and preserves all 2,181 regional tile blobs. Full Sweden land-cover v2 is queued after successful core v3 publication; this does not accept either country family or any final layer/style gate.

**Restart update:** [Unexpected restart recovery](unexpected-restart-recovery.md) supersedes the core v2 running snapshot below. Fresh core v3 is running; no country core is accepted until its complete QA/resource/publication gates pass.

24 October 2026. All **59 core layers** are listed below. This is the country acceptance ledger for [SE-02 through SE-05](country-to-planet-validation.md), not a list of implementations claimed complete. Source preparation is recorded in [member-completion operations](country-member-completion-operations.md). Contours are outside this core goal.

Each row needs source/coverage evidence, whole-archive QA, same-input controls where applicable, and review in all five supplied styles. Classify the final country result as populated, legitimately absent with source/eligibility evidence, or untested. Zero output alone does not establish legitimate absence.

Build components: supported building-owner subset (one layer); land cover (two); cemeteries (two, preserving required ranking/containment context); remaining core profile (54). All four now have successful independent generation/QA/publication evidence. The [54-layer controller](country-core-operations.md) preserves the earlier source-defect failures and exact-snapshot reviews; v4 is the successful structural baseline. The [land-cover repair](landcover-empty-command-repair.md) now also passes the actual country archive and former crash tile. Final merged payload, source/context and five-style acceptance remain open.

| Layer | Geometry | Contract zooms | Component | Current Sweden acceptance |
| --- | --- | --- | --- | --- |
| `adm0_label` | point | 0-13 | Core profile (54 layers) | Generated/QA: 59 instances; native/style/context acceptance pending |
| `adm0_line` | linestring | 0-13 | Core profile (54 layers) | Generated/QA: 3,847 instances; native/style/context acceptance pending |
| `adm1_label` | point | 3-13 | Core profile (54 layers) | Generated/QA: 903 instances; native/style/context acceptance pending |
| `adm1_line` | linestring | 3-13 | Core profile (54 layers) | Generated/QA: 11,789 instances; native/style/context acceptance pending |
| `adm2_label` | point | 11-13 | Core profile (54 layers) | Generated/QA: 3,402 instances; native/style/context acceptance pending |
| `adm2_line` | linestring | 11-13 | Core profile (54 layers) | Generated/QA: 45,146 instances; native/style/context acceptance pending |
| `airport_label` | point | 8-13 | Core profile (54 layers) | Generated/QA: 4,409 instances; native/style/context acceptance pending |
| `airport_polygon` | polygon | 11-13 | Core profile (54 layers) | Generated/QA: 9,714 instances; native/style/context acceptance pending |
| `building_polygon` | polygon | 11-13 | Verified building owner subset | Data QA passes: 382,473 whole-owner tiles / 165,354,929 instances; country style/native comparison pending |
| `builtup_polygon` | polygon | 4-13 | Core profile (54 layers) | Generated/QA: 70,238 instances; native/style/context acceptance pending |
| `cemetery_label` | point | 9-13 | Cemetery family | Data QA passes: 22,693 family tiles / 128,901 total instances; complete global cemetery context retained; native/style acceptance pending |
| `cemetery_polygon` | polygon | 9-13 | Cemetery family | Data QA passes: 22,693 family tiles / 128,901 total instances; complete global cemetery context retained; native/style acceptance pending |
| `culvert_point` | point | 9-13 | Core profile (54 layers) | Whole-core QA passes; zero instances; source/eligibility proof of absence pending |
| `dam_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 6,726 instances; native/style/context acceptance pending |
| `dam_line` | linestring | 9-13 | Core profile (54 layers) | Generated/QA: 26,101 instances; native/style/context acceptance pending |
| `dam_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 4,794 instances; native/style/context acceptance pending |
| `energy_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 1,064 instances; native/style/context acceptance pending |
| `energy_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 3,753 instances; native/style/context acceptance pending |
| `ferry_line` | linestring | 8-13 | Core profile (54 layers) | Generated/QA: 40,755 instances; native/style/context acceptance pending |
| `glacier_polygon` | polygon | 0-13 | Core profile (54 layers) | Generated/QA: 5,085 instances; native/style/context acceptance pending |
| `grain_point` | point | 9-13 | Core profile (54 layers) | Generated/QA: 210 instances; native/style/context acceptance pending |
| `grain_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 163 instances; native/style/context acceptance pending |
| `heliport_point` | point | 9-13 | Core profile (54 layers) | Generated/QA: 475 instances; native/style/context acceptance pending |
| `hydrographic_label` | point | 0-13 | Core profile (54 layers) | Generated/QA: 587,979 instances; native/style/context acceptance pending |
| `inland_water_intermittent_polygon` | polygon | 8-13 | Core profile (54 layers) | Generated/QA: 7,969 instances; native/style/context acceptance pending |
| `landcover_label` | point | 4-13 | Land-cover family | Generated/QA: 302,709 instances; native/style/context acceptance pending |
| `landcover_polygon` | polygon | 4-13 | Land-cover family | Generated/QA: 10,316,897 instances; native/style/context acceptance pending |
| `lock_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 1,017 instances; native/style/context acceptance pending |
| `lock_line` | linestring | 9-13 | Core profile (54 layers) | Generated/QA: 1,580 instances; native/style/context acceptance pending |
| `ocean_polygon` | polygon | 0-13 | Core profile (54 layers) | Generated/QA: 138,826 instances; native/style/context acceptance pending |
| `park_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 857,388 instances; native/style/context acceptance pending |
| `physical_labels` | linestring | 3-13 | Core profile (54 layers) | Generated/QA: 74 instances; native/style/context acceptance pending |
| `pier_line` | linestring | 12-13 | Core profile (54 layers) | Generated/QA: 175,456 instances; native/style/context acceptance pending |
| `pier_polygon` | polygon | 12-13 | Core profile (54 layers) | Generated/QA: 43,340 instances; native/style/context acceptance pending |
| `pipeline_line` | linestring | 9-13 | Core profile (54 layers) | Generated/QA: 53,479 instances; native/style/context acceptance pending |
| `place_labels` | point | 3-13 | Core profile (54 layers) | Generated/QA: 707,716 instances; native/style/context acceptance pending |
| `poi_point` | point | 11-13 | Core profile (54 layers) | Generated/QA: 146,691 instances; native/style/context acceptance pending |
| `port_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 717 instances; native/style/context acceptance pending |
| `port_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 885 instances; native/style/context acceptance pending |
| `power_station_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 330,950 instances; native/style/context acceptance pending |
| `power_station_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 270,662 instances; native/style/context acceptance pending |
| `powerline_line` | linestring | 9-13 | Core profile (54 layers) | Generated/QA: 482,069 instances; native/style/context acceptance pending |
| `pumping_station_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 182,744 instances; native/style/context acceptance pending |
| `pumping_station_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 178,883 instances; native/style/context acceptance pending |
| `radar_label` | point | 8-13 | Core profile (54 layers) | Generated/QA: 897 instances; native/style/context acceptance pending |
| `rail_line` | linestring | 8-13 | Core profile (54 layers) | Generated/QA: 470,646 instances; native/style/context acceptance pending |
| `road_line` | linestring | 6-13 | Core profile (54 layers) | Generated/QA: 12,018,764 instances; native/style/context acceptance pending |
| `road_polygon` | polygon | 12-13 | Core profile (54 layers) | Generated/QA: 75,137 instances; native/style/context acceptance pending |
| `runway_line` | linestring | 11-13 | Core profile (54 layers) | Generated/QA: 25,807 instances; native/style/context acceptance pending |
| `stadium_label` | point | 9-13 | Core profile (54 layers) | Generated/QA: 39,250 instances; native/style/context acceptance pending |
| `stadium_polygon` | polygon | 9-13 | Core profile (54 layers) | Generated/QA: 40,945 instances; native/style/context acceptance pending |
| `transportation_station_label` | point | 11-13 | Core profile (54 layers) | Generated/QA: 56,777 instances; native/style/context acceptance pending |
| `transportation_station_polygon` | polygon | 11-13 | Core profile (54 layers) | Generated/QA: 22,966 instances; native/style/context acceptance pending |
| `us_military_installations_label` | point | 9-13 | Core profile (54 layers) | Whole-core QA passes; zero instances; source/eligibility proof of absence pending |
| `us_military_installations_polygon` | polygon | 9-13 | Core profile (54 layers) | Whole-core QA passes; zero instances; source/eligibility proof of absence pending |
| `utility_point` | point | 9-13 | Core profile (54 layers) | Generated/QA: 1,286,777 instances; native/style/context acceptance pending |
| `water_line` | linestring | 6-13 | Core profile (54 layers) | Generated/QA: 3,060,466 instances; native/style/context acceptance pending |
| `water_polygon` | polygon | 0-13 | Core profile (54 layers) | Generated/QA: 447,667 instances; native/style/context acceptance pending |
| `yard_label` | point | 10-13 | Core profile (54 layers) | Generated/QA: 722 instances; native/style/context acceptance pending |

## Remaining acceptance work

- [ ] Verify every component supports the exact frozen Swedish input/context and its chosen settings.
- [x] Generate/validate the two cemetery layers from the complete global cemetery source, with explicit Sweden output bounds.
- [ ] Generate all 54 core layers plus land cover and use the completed building/cemetery families with supported receipts.
- [ ] Record actual per-layer decoded counts, zoom coverage, source-loss/repair outcomes and justified absent cases.
- [ ] Validate final archive identity/schema and disjoint-family payload conservation.
- [ ] Compare small independent native cases and the supplied historical RBT, separating source snapshot differences.
- [ ] Review all five styles, tile seams, islands/coasts, forests/lakes, dense/sparse locations and borders.
- [ ] Compare Swedish interiors with larger-context Europe output; explain context-dependent differences.
- [ ] Record the full preparation/generation/assembly/QA resource and recovery evidence.
