# Concrete source-date and source-geometry differences

## Global dam relation 20572924: confirmed open source geometry

Investigated 23 October 2026 against complete base SHA `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e` and verified dam-target SHA `b3a6e17a6a17c398d65569793a6882928b339bd77ad5d5aab7a28fadb75a4c51`.

Rogers Dam relation 20572924 v1 is tagged `type=boundary, waterway=dam`. Its only outer members are ways 1502387765 and 1502387766, each with two nodes. All four endpoint node IDs are distinct and each has degree one; the minimum endpoint gap is 9.933130733 m (0.000096341995 degrees). There is no closed outer ring. The native member audit has zero missing references, so this is not a filtering loss. Both member ways are independently tagged `waterway=dam` and must remain eligible as lines.

The SDK reports `error building multipolygon 20572924: no rings to process after fixing`; independent `osmium export --show-errors --geometry-types=polygon` reports `Could not build area geometry`. Pinned Imposm's `geom/multipolygon.go` explicitly builds closed rings from way members; the source graph cannot form such a ring. This last statement is source-code/graph evidence, not a claim that a complete Imposm database import was run.

Evidence: `test-output/research/rogers-dam-20572924.osm.pbf`, its GeoJSON/export output, `rogers-dam-source-proof.json`, and `test-output/dam-context/rogers-rejection-v1/target-geometry-audit.json`. The rejection proof (`test-output/rogers-dam-rejection-proof.log`) confirms the preparer retains the exact failed relation and publishes no accepted index. No exception has been added. Complete the full global failure audit before introducing any precisely scoped reviewed-source decision; do not suppress all invalid dam relations or repair this boundary into an invented area.

Updated 20 October 2026. Owner: Codex. The reference was produced on 7 September 2026; the supplied OSM planet is dated 21 September. These are individual investigations, not a blanket exemption for missing features. All final parity gates remain open.

## Washington reflecting pool: explained by a dated tag change

- Object: relation `13212718`; center near -77.064, 38.897.
- Reference: one intermittent-water feature with two rings in z13/x2342/y3133.
- OSM version 2, dated 17 July 2024: `natural=water`, `water=basin`, `intermittent=yes`.
- OSM version 3, dated 8 September 2026 at 03:29:16 UTC: `water=reflecting_pool`, `intermittent=no`.
- The supplied planet has version 3. Its two polygon rings match exactly, vertex for vertex at normalized 4096 precision, inside the candidate's permanent `water_polygon` layer. The geometry is present; the classification changed after reference production.
- A synthetic `DirectProfileTest` reproduces the transition while requiring identical emitted geometry. No historical tags or Washington-specific override are applied to current data.

Primary evidence: [OSM relation history](https://api.openstreetmap.org/api/0.6/relation/13212718/history). Local copy `test-output/research/washington-pool-relation-history.xml`, SHA256 `357aae9c2bfc93a548e8c0b84431fb77c177a2a9bf723b7ac7dfd01e2fd0850d`; numeric/path evidence `test-output/research/washington-water-date-evidence.json`. The XML contains normal OSM attribution/metadata and remains outside Git.

## Jerusalem city label: raw-name eligibility changed after the reference

- Object: node `29090735`, 35.2257856, 31.7788472.
- Reference: a city label named Jerusalem, capital 2, rank 2, present at z3.
- Version 136, dated 27 May 2026, has both raw `name` and `name:en=Jerusalem`.
- The supplied planet has version 137, dated 11 September 2026, with `name:en=Jerusalem` and `place=city` but no raw `name`.
- The pinned `city_point.yml` mapping explicitly requires raw `name`. Therefore the current point does not enter the city SQL/profile, despite its English name. Preserve that mapping; this project does not introduce a city-specific naming or capital policy.

Primary evidence: [OSM node version 136](https://api.openstreetmap.org/api/0.6/node/29090735/136), the supplied PBF's version 137, and [the pinned city mapping](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/rbt-schema/import/osm/city_point.yml). Local earlier XML: `test-output/research/jerusalem-node-136.xml`. The raw current record is reproducible from `global-missing-place-names.osm.pbf`; compare only relevant tags when logging to avoid printing hundreds of translations.

## Sulawesi island: current main ring is open; partial geometry is reported

- Object: relation `3986124`. The current complete subgraph has 145,636 nodes and 677 outer member ways; no referenced nodes or member ways are missing.
- Only two endpoints have odd degree: `3232831070` at 121.4924774, 1.1021762 and `296291197` at 121.4339563, 1.2111356. GeographicLib WGS84 separation is 13,695.988 metres.
- Independent Osmium cannot export a valid area from this subgraph. Planetiler keeps 13 small closed rings and silently discards the unclosed main ring. The resulting label is rank 7 on a northern island; the reference has rank 2 for the full island. This explains its absence at z3 in the current candidate.
- Inspection of the actual pinned Imposm `buildRings` implementation found the same `continue` behavior for unclosed merged rings when some complete rings remain. Its introductory comment suggesting every unclosed ring errors is insufficient evidence; the executable branch determines behavior.
- Relation version 293 is dated 19 August 2026. Versions 294/295 changed membership on 14/20 September, after the reference. Historical full geometry has not been reconstructed; do not claim every coastline difference is explained by the relation timestamps alone.
- The new SDK audit preserves the upstream partial geometry and records discarded/retained counts. The runner rejects development publication for an unreviewed partial ring. A reviewed entry is scoped to the complete filtered input's SHA256 and exact relation/message; it permits the original behavior and records `reviewed=true`. It does not assert reference parity or repair/close the 13.7 km gap.

Primary sources: [OSM relation version 293](https://api.openstreetmap.org/api/0.6/relation/3986124/293), [version 294](https://api.openstreetmap.org/api/0.6/relation/3986124/294), and [pinned Imposm ring assembly](https://github.com/omniscale/imposm3/blob/3d25f252a2d7627e1a2600b281c46cc8ec183698/geom/multipolygon.go). Local full subgraph `test-output/research/sulawesi-complete.osm.pbf`; derive it using `osmium getid -r test-data/extracts/global-places.osm.pbf r3986124`. It is diagnostic evidence, not a replacement for the user's planet input.

The first strict experiment rejected the entire feature, which changed upstream behavior. That experiment is retained as rejected evidence. The implemented policy reports/preserves partial geometry and gates publication on explicit source review. `MultipolygonCompletenessTest` checks both long and short open fragments, unchanged retained area, reviewed/unreviewed diagnostics and the existing all-open failure.

## Other differences still require investigation

- An extra Cotopaxi administrative label at z3 and the Ile/Île à Morfil spelling difference remain unclassified.
- Glacier feature counts differ substantially, in part because our current coalescer groups all equal attributes while Tippecanoe coalesces adjacent equal features in spatial order. Compare actual geometry and source rows before attributing every count difference to grouping.
- Equal-priority NGA names at shared Stockholm coordinates lack a final SQL tie rule. Keep the existing discrepancy visible until a broadly supported ordering policy or same-input oracle establishes behavior.
- Overture and many other publisher inputs are newer than the reference. Building snapshot differences need individual/source-ID evidence or a same-input oracle; they are not automatically accepted.
