# Sweden core-layer acceptance checklist

**Independent hydrographic progress:** [The USGS/NGA/NE native control](us-hydrographic-native-comparison.md) covers all 16 domestic classes and complete shared NE context; its projection repair, complete tile controls and ten style images pass. This is separate from pending Sweden core/publication and does not accept any country row below. Numeric carriers and default-grid adoption remain explicit gates.

**Current scheduling update:** [Cache/headroom recovery](country-cache-headroom-retry.md) supersedes earlier running/queued observations. Core v3 hit the host free-memory guard; land cover v2 was never launched. Fresh core v4 and land cover v3 are queued serially after complete building publication. No final country-layer acceptance is claimed.

**Land-cover update:** [Scoped empty-command repair](landcover-empty-command-repair.md) passes 203 Java tests and preserves all 2,181 regional tile blobs. Full Sweden land-cover v2 is queued after successful core v3 publication; this does not accept either country family or any final layer/style gate.

**Restart update:** [Unexpected restart recovery](unexpected-restart-recovery.md) supersedes the core v2 running snapshot below. Fresh core v3 is running; no country core is accepted until its complete QA/resource/publication gates pass.

24 October 2026. All **59 core layers** are listed below. This is the country acceptance ledger for [SE-02 through SE-05](country-to-planet-validation.md), not a list of implementations claimed complete. Source preparation is recorded in [member-completion operations](country-member-completion-operations.md). Contours are outside this core goal.

Each row needs source/coverage evidence, whole-archive QA, same-input controls where applicable, and review in all five supplied styles. Classify the final country result as populated, legitimately absent with source/eligibility evidence, or untested. Zero output alone does not establish legitimate absence.

Build components: supported building-owner subset (one layer); land cover (two); cemeteries (two, preserving required ranking/containment context); remaining core profile (54). The [54-layer controller](country-core-operations.md) passes native generation/cache/assembly controls. Its first country run rejected two processing failures despite passing diagnostic archive QA. [Original assembly confirms both source defects](sweden-core-source-review.md); exact-snapshot reviews and a matching v3 dam index are verified, and fresh **core v2 is running from 13:17 UTC**. No core family is yet accepted. The [land-cover encoding failure](sweden-landcover-encoding-failure.md) at z12/x2274/y1012 remains unrepaired, with no successful land-cover publication. All final payload, source and visual gates remain open.

| Layer | Geometry | Contract zooms | Component | Current Sweden acceptance |
| --- | --- | --- | --- | --- |
| `adm0_label` | point | 0-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `adm0_line` | linestring | 0-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `adm1_label` | point | 3-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `adm1_line` | linestring | 3-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `adm2_label` | point | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `adm2_line` | linestring | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `airport_label` | point | 8-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `airport_polygon` | polygon | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `building_polygon` | polygon | 11-13 | Verified building owner subset | Data QA passes: 382,473 whole-owner tiles / 165,354,929 instances; country style/native comparison pending |
| `builtup_polygon` | polygon | 4-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `cemetery_label` | point | 9-13 | Cemetery family | Data QA passes: 22,693 family tiles / 128,901 total instances; complete global cemetery context retained; native/style acceptance pending |
| `cemetery_polygon` | polygon | 9-13 | Cemetery family | Data QA passes: 22,693 family tiles / 128,901 total instances; complete global cemetery context retained; native/style acceptance pending |
| `culvert_point` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `dam_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `dam_line` | linestring | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `dam_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `energy_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `energy_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `ferry_line` | linestring | 8-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `glacier_polygon` | polygon | 0-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `grain_point` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `grain_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `heliport_point` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `hydrographic_label` | point | 0-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `inland_water_intermittent_polygon` | polygon | 8-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `landcover_label` | point | 4-13 | Land-cover family | Country pilot failed during polygon tile post-processing/encoding; no supported publication; repair/retry/QA/style/native acceptance pending |
| `landcover_polygon` | polygon | 4-13 | Land-cover family | Country pilot failed during polygon tile post-processing/encoding; exact first-error tile retained; repair/retry/QA/style/native acceptance pending |
| `lock_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `lock_line` | linestring | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `ocean_polygon` | polygon | 0-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `park_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `physical_labels` | linestring | 3-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `pier_line` | linestring | 12-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `pier_polygon` | polygon | 12-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `pipeline_line` | linestring | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `place_labels` | point | 3-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `poi_point` | point | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `port_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `port_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `power_station_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `power_station_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `powerline_line` | linestring | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `pumping_station_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `pumping_station_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `radar_label` | point | 8-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `rail_line` | linestring | 8-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `road_line` | linestring | 6-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `road_polygon` | polygon | 12-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `runway_line` | linestring | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `stadium_label` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `stadium_polygon` | polygon | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `transportation_station_label` | point | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `transportation_station_polygon` | polygon | 11-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `us_military_installations_label` | point | 9-13 | Core profile (54 layers) | Expected absent here from source geography; country output check pending, positive US controls required |
| `us_military_installations_polygon` | polygon | 9-13 | Core profile (54 layers) | Expected absent here from source geography; country output check pending, positive US controls required |
| `utility_point` | point | 9-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `water_line` | linestring | 6-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `water_polygon` | polygon | 0-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |
| `yard_label` | point | 10-13 | Core profile (54 layers) | Untested: country output/QA/style evidence pending |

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
