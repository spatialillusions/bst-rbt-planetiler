# Washington park names: original import, source attributes and tile order

**26 October, exact outstanding instance and numeric carrier identified:** [new retained-archive evidence](evidence/park-extra-and-carrier-20261026.json) identifies the extra candidate as **Gen. Jose Artigas Park, way 903669057, tile 9/146/195**. Original and repeat exports omit it at z9; the approved `6f5f6a64...` profile emits a triangle of **one square unit at extent 4096**. Its other **five tile instances at z10-13** have exactly equal canonical ring paths and numeric attribute values, but original MVT stores area as **float**, while the candidate stores the same value as **double**. The independent SQL float32 bits are `43c22828`. Every one of the current profile's ten compressed tile blobs equals the older retained Planetiler control, so this is a current residual rather than an obsolete profile-only finding.

This is lightweight read-only attribution, not a new native execution or fix. Tiny-polygon reduction is the next specific z9 hypothesis: the park's original flags enable reduction below maximum zoom, whereas the active military-scoped reducer does not process parks. Prove the original raw-coordinate threshold/accumulator path before changing eligibility; do not drop features merely by their final quantized area. Other park clipping/simplification residuals remain.

The existing attribute regression intentionally normalizes numeric Java carriers and therefore does not catch float-versus-double MVT fields. Add independent typed-MVT controls and restore original SQL-real carriers at the **final tile boundary** if qualified; `NativeMilitaryLabels` documents that FeatureGroup MessagePack widens float32 attributes to Double, so a pre-spool cast alone is insufficient. Preserve whole-number carrier behavior too, and verify every unaffected layer/geometry. This does not close WN-06 or the pre-planet fidelity gate.

25 October 2026. The visible President's Park/The Ellipse and West Potomac Park/National Mall label differences are **not missing park names**: both supplied RBT and our complete candidate contain all four names. Independent normal original import/SQL/export now separates current-source attribute agreement from the remaining clipping, feature-order and label-collision questions. Route-shield differences remain unassigned.

## Exact inputs and actual original execution

The complete existing Washington parent is **278,085,082 bytes**, SHA **`1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38`**. A native `osmium getid --add-referenced` selection retains three selected relations and two selected ways, including nested dependencies: **970 nodes / 27 ways / five relations**, all **29 required area-way member occurrences** present and zero missing node references. Tags, coordinate values, versions and ordered member lists are not edited.

Tracked raw fixture: `src/test/resources/fixtures/washington-parks.osm.pbf`, **14,305 bytes**, SHA **`0b5e7925ace0e21197b35a886fa52f404382b92dc9dd75435f3a4b34f5c59a93`**. Its staging manifest is `config/abt-washington-parks-fixtures.json`. The immutable staging definition's initial unresolved result is superseded by execution evidence, not rewritten into a success assertion.

The actual original path uses pristine ABT **`7117cab284c90e975eacc3908c583587b3024748`**, Imposm **`3d25f252a2d7627e1a2600b281c46cc8ec183698`**, original ABT-generated mappings, unchanged `001_set_schema.sql` and `010_park.sql`, and the original per-layer OGR/Tippecanoe exporter plus selected-layer bundler. It captures **14 normal park SQL rows**, including independent EWKB and exact PostgreSQL float32 area bytes, and **ten occupied tiles / 93 feature instances at z9-13**. The pinned Tippecanoe revision is independently controlled; it is not identified as the executable used for the supplied historical archive. No complete ABT orchestrator or global-context run is claimed.

`src/test/resources/fixtures/washington-parks-original.json` retains the independent source rows and every original tile's decoded park features/order/geometry. A private Linux database and aggregate 4-GiB cgroup enforce the run; both are stopped/empty afterward. Windows copies and reports are in `test-output/washington-label-attribution-v1`. The exact initially executed runner bytes were recovered into a source snapshot only after matching their recorded SHA, before the later additive target-table extension.

## What the comparisons establish

| Check | Current Planetiler assembly | Imposm assembly option |
| --- | --- | --- |
| Same unchanged fixture PBF | Yes | Yes |
| Unique park attribute rows | 14, all equal to original | 14, all equal to original |
| Tile coordinates compared | All ten in the union | All ten in the union |
| Feature instances | 94 versus original 93 | 94 versus original 93 |
| Equivalent complete paths | 35 | 37 |
| Additional unpaired candidate instances | 1 | 1 |
| Tiles with identical complete attribute sequence | 0/10 | 0/10 |

These are complete comparisons of this raw fixture, not a general parity percentage. Proximity/attribute pairing is a diagnostic: it does not turn the other paths into exact matches. Changing the global assembly mode would improve only two paths here and does not resolve the remaining geometry/order difference. Neither mode is promoted by this result.

The new `WashingtonParkAttributesTest` executes the actual profile from the raw PBF and verifies all **14 independent source-attribute rows**, including numeric float32 values, names, subclass and protection class. It explicitly does not accept clipping/order parity. Both complete Java build paths now pass **271 tests / zero skips**; production JARs remain unchanged.

The original current-source area for President's Park is **470,192.875 m²**, equal to our candidate; the supplied archive encodes **516,835.40625 m²**. Current raw relation **7399196 v30** carries `name:en=President's Park`. The current National Mall way **1558212097 v3** yields **1,152,032 m²** with no exported protection class, equal to our candidate; the supplied archive encodes **633,001.25 m²** and protection class **2**. The original current-source importer reproduces the candidate attributes. This establishes a reference/current-path difference; the reference's exact raw snapshot/object identities and responsible historical processing have not been identified, so a source-date explanation remains unproven.

At tile **13/2342/3133**, the supplied reference orders the four named features as President's Park, The Ellipse, West Potomac Park, National Mall and Memorial Parks. Our candidate starts with The Ellipse, President's Park, National Mall and Memorial Parks, West Potomac Park. The actual current-source original export puts President's Park before The Ellipse, and National Mall and Memorial Parks before West Potomac Park, with other park features interspersed. Feature order is therefore a concrete residual, alongside clipping and source-geometry differences. A one-variable rendering control is still required before assigning the visual collision outcome solely to order.

## Oracle extension and preservation controls

**Original repeat control, completed 25 October:** A second unchanged normal original import/SQL/export run preserves all **14 source-attribute rows** and all **14 normalized geometries at tolerance zero**. One raw EWKB representation differs in ring/part ordering. Comparing every occupied original/repeat MVT gives **ten tiles / 93 feature instances on each side / all 93 complete geometries equivalent / identical attribute multisets**, but only **one of ten tiles** has identical feature order and compressed bytes. [Complete repeat evidence and source hashes](evidence/washington-park-repeat-20261025.json) retains every tile comparison and the exact comparator. Therefore the original path itself varies in order; matching one native execution's full feature sequence cannot be a universal correctness gate. This does not explain away the candidate's extra instance or remaining clipping differences, and does not accept candidate parity. Keep source attributes, geometric equivalence, feature counts/order and actual style-collision behavior as separate checks; add controlled repeat/tie cases before adopting an ordering change.

`scripts/wsl/run-imposm-oracle.py --cartographic-sql parks --export-runtime ... --export-layers park_polygon --bundle` executes the new park scope with unchanged original definitions. `--target-table` explicitly whitelists `landcover_polygon`, `water_polygon` and `park_polygon` for captured target-relation geometry; its default remains land cover. Normal water import supports the [independent Europe dam review](europe-dam-source-review.md). Existing tiny/regional resource and private-database boundaries remain enforced.

A land-cover compatibility control retains a real failed attempt: the original unnamed fixture has no label rows, and original Tippecanoe exits **110** when asked to export that empty label layer. A fresh explicit polygon-only control succeeds; **all cartographic rows and all five compressed polygon tile payloads match** the completed polygon portion of the earlier attempt. Whole archive hashes differ, so byte equality is claimed only for the complete compressed tile payload set. No automatic empty-layer skip, geometry omission or exporter fallback was added. This control does not qualify a complete land-cover family.

## Next implementation phases

- [x] **WN-01:** Decode every park/road feature in every tile intersecting the fixed Washington z11/z13 comparison viewport; retain both-side data and source identities.
- [x] **WN-02:** Inspect current raw objects and stage complete, unchanged park dependency graphs; verify all node/required member references.
- [x] **WN-03:** Execute original normal import, unchanged park SQL and original selected-layer export/bundle with aggregate resource/cleanup proof.
- [x] **WN-04:** Run both actual same-PBF profile assembly controls; compare every original/candidate tile and retain independent native golden data.
- [x] **WN-05:** Add the source-attribute regression, qualify both Java build paths and preserve the existing land-cover path's complete polygon payloads.
- [ ] **WN-06:** Port/qualify park polygon import ordering and clipping through independent CLI cases, including ties, holes, multipart and edge/buffer cases. Run one-variable style controls, preserve default-off behavior and every non-park layer, then regenerate/compare complete regional families before managed adoption.
- [ ] **WN-07:** Attribute US route-shield data/order/geometry differences and finish six-layer source-absence evidence plus wider shooting/road/border cases. Keep historical-source uncertainty explicit.
- [ ] **WN-08:** Publish any later qualified maps through a fresh BattleStaffTools release, retaining current Sweden/Washington deployments and all source/family/native/style proofs.

No production geometry algorithm, supplied style or published candidate is changed by this attribution. The [current checkpoint](current-checkpoint.md) and subsequent evidence index distinguish this bounded original comparison from Europe/planet generation and release acceptance.
