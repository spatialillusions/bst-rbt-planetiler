# RBT layer porting register

This register covers **all 59 non-contour output layers**: the 58 active export definitions at the pinned RBT revision plus Overture buildings. See the [implementation phases](implementation-plan.md) and [verification guide](testing-and-verification.md). No layer implementation is complete at handover.

## How to maintain the register

For each row, assign an owner and link its task/PR/evidence in the final column. Update state through `Rules reviewed`, `Implemented`, `Tests pass`, `Visuals pass`, and `Reviewed complete`. A state may advance only when the checklist below has supporting evidence. The phase is the primary implementation home; adapters, shared geometry, and enrichment can have earlier/later dependencies.

Copy this checklist into the row's linked issue or PR:

- [ ] Trace the source OSM mapping and auxiliary columns through SQL and export configuration.
- [ ] Record classification, field types/nulls, names, area/distance units, joins, ranking, geometry, and effective zoom predicates.
- [ ] Implement the behavior, including negative cases and required internal source dependencies.
- [ ] Add independent rule/profile fixtures, zoom-boundary cases, and an encoded-archive type/geometry test.
- [ ] Exercise the layer in a real regional case using the supplied style(s) that reference it.
- [ ] Resolve/report schema, geometry, label, and image differences; link reproducible evidence.
- [ ] Have a reviewer confirm compatibility and mark the row `Reviewed complete`.

Layer presence in MBTiles metadata or one successful screenshot does not complete a row. Not every layer is visible in every supplied style; still verify its data contract and add a diagnostic rendering when necessary.

## Complete layer inventory

The zoom range is the configured export envelope, not the complete per-feature visibility predicate. Read the JSON filter and SQL rules before implementing it. The singular/plural output layer IDs below are deliberate.

| Output layer ID | Geometry | Zoom envelope | Upstream rules | Phase | State | Owner and evidence |
|---|---|---|---|---|---|---|
| `adm0_label` | point | 0–13 | `027_admin.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `adm0_line` | linestring | 0–13 | `027_admin.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `adm1_label` | point | 3–13 | `027_admin.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `adm1_line` | linestring | 3–13 | `027_admin.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `adm2_label` | point | 11–13 | `027_admin.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `adm2_line` | linestring | 11–13 | `027_admin.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `airport_label` | point | 8–13 | `021_aeroway.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `airport_polygon` | polygon | 11–13 | `021_aeroway.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `building_polygon` | polygon | 11–13 | `scripts/overture/shard.sh + tile.sh` | 4 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `builtup_polygon` | polygon | 4–13 | `007_builtup_area.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `cemetery_label` | point | 9–13 | `024_cemetery.sql` | 5 | Partial implementation | Codex; [complete global family and controls](independent-family-operations.md); final reference/visual parity open |
| `cemetery_polygon` | polygon | 9–13 | `024_cemetery.sql` | 5 | Partial implementation | Codex; [complete global family and controls](independent-family-operations.md); final reference/visual parity open |
| `culvert_point` | point | 9–13 | `033_culvert.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `dam_label` | point | 9–13 | `022_dam.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `dam_line` | linestring | 9–13 | `022_dam.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `dam_polygon` | polygon | 9–13 | `022_dam.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `energy_label` | point | 9–13 | `014_energy.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `energy_polygon` | polygon | 9–13 | `014_energy.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `ferry_line` | linestring | 8–13 | `028_ferry.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `glacier_polygon` | polygon | 0–13 | `008_glacier.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `grain_point` | point | 9–13 | `015_grain_storage.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `grain_polygon` | polygon | 9–13 | `015_grain_storage.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `heliport_point` | point | 9–13 | `021_aeroway.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `hydrographic_label` | point | 0–13 | `006_geonames_hydrographic.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `inland_water_intermittent_polygon` | polygon | 8–13 | `005a_water_polygon.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `landcover_label` | point | 4–13 | `009_land_cover.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `landcover_polygon` | polygon | 4–13 | `009_land_cover.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `lock_label` | point | 9–13 | `011_lock.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `lock_line` | linestring | 9–13 | `011_lock.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `ocean_polygon` | polygon | 0–13 | `005a_water_polygon.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `park_polygon` | polygon | 9–13 | `010_park.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `physical_labels` | linestring | 3–13 | `029_physical_labels.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `pier_line` | linestring | 12–13 | `030_pier.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `pier_polygon` | polygon | 12–13 | `030_pier.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `pipeline_line` | linestring | 9–13 | `013_pipeline.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `place_labels` | point | 3–13 | `026_places.sql` | 7 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `poi_point` | point | 11–13 | `032_poi.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `port_label` | point | 9–13 | `012_port.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `port_polygon` | polygon | 9–13 | `012_port.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `power_station_label` | point | 9–13 | `019_power_station.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `power_station_polygon` | polygon | 9–13 | `019_power_station.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `powerline_line` | linestring | 9–13 | `018_powerline.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `pumping_station_label` | point | 9–13 | `020_pumping_station.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `pumping_station_polygon` | polygon | 9–13 | `020_pumping_station.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `radar_label` | point | 8–13 | `023_military.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `rail_line` | linestring | 8–13 | `004_railway.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `road_line` | linestring | 6–13 | `003_road.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `road_polygon` | polygon | 12–13 | `003_road.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `runway_line` | linestring | 11–13 | `021_aeroway.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `stadium_label` | point | 9–13 | `025_sports.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `stadium_polygon` | polygon | 9–13 | `025_sports.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `transportation_station_label` | point | 11–13 | `004_railway.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `transportation_station_polygon` | polygon | 11–13 | `004_railway.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `us_military_installations_label` | point | 9–13 | `023_military.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `us_military_installations_polygon` | polygon | 9–13 | `023_military.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `utility_point` | point | 9–13 | `017_utility_point.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `water_line` | linestring | 6–13 | `005b_water_line.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `water_polygon` | polygon | 0–13 | `005a_water_polygon.sql` | 6 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |
| `yard_label` | point | 10–13 | `004_railway.sql` | 5 | Partial implementation | Codex; [execution log](execution-log.md); final parity open |

## Upstream rule locations

Rule paths in the table are relative to `rbt-schema/carto_sql/`, except the Overture path, which is relative to `rbt-schema/`.

- [Pinned OSM mappings](https://github.com/ReleasableBasemapTiles/abt/tree/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/import/osm)
- [Pinned auxiliary source definitions](https://github.com/ReleasableBasemapTiles/abt/tree/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/import/aux_data)
- [Pinned cartographic SQL](https://github.com/ReleasableBasemapTiles/abt/tree/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/carto_sql)
- [Pinned export definitions](https://github.com/ReleasableBasemapTiles/abt/tree/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/export)
- [Pinned Overture building preparation](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/scripts/overture/shard.sh)
- [Pinned Overture building tiling](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/scripts/overture/tile.sh)

The prefix/suffix scripts `000_update_aux_geom.sql`, `001_set_schema.sql`, and `099_update_geometry.sql` also define normalization and shared functions relevant to the port. Study their effects even though they do not correspond to a single output row.

## Family implementation notes

### Administrative and naming layers

ADM0/1/2 lines and labels use FieldMaps and related enrichment; they are not a rename of an OSM boundary layer. Preserve the exact naming/status behavior, LSIB attestation/supplement decisions, and intended warning/QA semantics.

Place labels combine OSM, NGA, Natural Earth, and explicit overrides. Test the selection rules on competing records. Do not infer that a field named `rank` has the same type across layers: airport/heliport ranks are strings in the reference contract, while place ranks are numeric.

Hydrographic labels use more than ordinary named OSM waterways. Physical labels are line geometry in the current export, despite their label-oriented name.

### Water and land cover

Water, ocean, intermittent surfaces, and land cover are the highest-risk geometry families. Follow Phase 3 experiments and Phase 6 implementation. Preserve replacement ranges and `capped`/`z_level` semantics; avoid duplicate members and merged replacements at the same zoom.

Land-cover dissolve grouping includes classification/leaf/intermittent properties. Names and area/rank inputs need deliberate handling. A generic merge by every output attribute can prevent intended dissolves; a merge ignoring meaningful attributes can lose semantics.

### Transportation and infrastructure

Roads/railways include normalization and spatial/name enrichment, not just geometry emission. Piers, stations, ports, cemeteries, and other polygon/label pairs need both data and anchor/ranking checks.

Utility/radar/military-related rules still inspect some OSM building polygons. The use of Overture for `building_polygon` does not allow dropping those internal OSM sources. Geographic wind-generator shore classification also needs land context.

Dams/locks/culverts depend on water geometry and proximity/containment logic. Validate line/polygon/label suppression and intersection/length decisions together.

### Buildings

The visible building layer is sourced from Overture footprints. Reproduce geodesic area, `class`, `subtype`, `has_parts`, `height`, eligibility thresholds, and encoded types. Do not add a second visible OSM building layer.

## Explicit exclusions and naming traps

- `contours` is excluded now. It is present in the reference and will be provided later. Remove contour styling from both sides of comparisons.
- `031_building.sql.skip` and `building_polygon.json.skip` are disabled upstream OSM output paths, not the implementation contract for Overture buildings.
- `sports_ground` and `golf_course` materialized views exist upstream but have no active export definitions in this pinned schema. They are not extra output-layer requirements.
- Some export filenames use plural forms such as `adm0_labels.json`, while their `layer_id` is singular. Emit the `layer_id`, not the filename stem.
- All rows use a configured maximum of z13, but field/geometry precision must be checked per layer/zoom. Never copy the contours' different extent as the base-layer precision rule.

## Register reconciliation check

When adding automated contract tooling in Phase 2, compare this register against:

1. The 58 active export JSON `layer_id` values from the pinned schema.
2. The additional Overture `building_polygon` output.
3. Reference vector-layer metadata excluding `contours`.
4. Decoded reference/candidate samples and actual style source-layer dependencies.

Require unique IDs and set equality for the first three inventories. Use actual features to validate geometry/types; metadata alone is insufficient. Any upstream refresh that changes this set needs an explicit contract/register update and review.

## Shared verification checkpoint

All rows remain partial. The [current checkpoint](current-checkpoint.md) records full geometry/schema scans for the latest Stockholm and Tokyo candidates, plus the complete world z0–3 preview and five-style comparisons. Shared fidelity fixes now include Imposm coordinates, exact float spooling, rounded integer attributes, reference spatial ordering, per-layer maximum detail, subtype selection and valid precision-preserving polygon coalescing. These shared improvements do not establish per-layer source coverage, all zoom transitions, seam correctness, global ranks or final parity. The latest Rotterdam and Washington polygon-repair rebuilds now pass full scans and five-style renders; all regions are being rechecked with the newer partial-source audit.
