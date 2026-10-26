# ABT fidelity gate before a planet build

User instruction, 26 October 2026: finish a working Europe build, resolve outstanding ABT issues so the output is close to identical, then proceed autonomously to a planet build. **Planet generation must not start while this gate is open.** A successful capacity experiment or structural QA alone does not close it. Existing global building data may be reused and verified; it is not a complete planet basemap.

Current status: **OPEN**. Europe v4 is still generating its 54-layer core, and named native/context/style issues remain. See [live checkpoint](current-checkpoint.md). Keep its captured code/config/input immutable while it runs; do not overlap resource-heavy native comparisons or exporters with that isolated capacity attempt.

## Required evidence and sequence

1. **Complete Europe.** Finish core, land cover, verified building-owner export and cemeteries, then assemble all 59 non-contour ownership layers. Require complete archive QA, zero unexplained processing/source/geometry losses, full family payload conservation, correct coverage and zoom/extent/metadata/credits. A layer may be absent only with source-and-eligibility evidence. A wider building footprint does not establish complete basemap coverage there.
2. **Freeze the actual candidate.** Record source snapshots, upstream ABT revision, profile/SDK/JDK/native tools, settings, archive hashes, family proofs and resource receipts. Test this exact recipe. An improvement qualified only in an isolated profile is not adopted until managed generation and composition preserve its result.
3. **Audit all 59 layers.** Reconcile the [Sweden per-layer ledger](sweden-layer-validation.md), Europe results and the issue register below. For each layer retain source IDs/counts, predicates and zoom/area/rank thresholds, typed attributes and null behavior, geometry/repair/clipping, extent/quantization, output coverage, labels/order and style results as applicable. Every layer needs a final classification and evidence; a populated count or schema match is insufficient.
4. **Compare the actual original pipeline on identical inputs.** Use bounded original import/SQL/OGR/Tippecanoe controls with identical OSM and auxiliary bytes. Retain original stage rows and complete output comparisons, including tiles occupied on only one side. Inspect the supplied historical RBT separately. Do not treat a suspected source-date difference as established fact, or compare changed sources as an algorithm equivalence test.
5. **Exercise geographic and rule branches.** Preserve Stockholm/Tokyo controls; Swedish cities, forests/lakes, archipelagos and borders; larger-context Europe interiors, dense central Europe, Alpine terrain and complex coasts. Complete the [US suite](us-regression-and-large-area-verification.md): Potomac/Belvoir/Quantico, Fort Irwin, Niagara/US-Canada road and water context, Guantanamo, USGS classes and eligible/excluded shooting tags. Retain antimeridian, polar, disputed-boundary and connected-water cases. Europe alone cannot close US/global branches.
6. **Verify all five styles.** Use the same style/font/sprite/rendering settings and declared viewports, including low/high zooms, holes, thin polygons, seams, label collisions and shields. Disable contours consistently for this base-only comparison. Every material visual difference must have a reproducible source/geometry/order/style explanation and a verified fix where it is a converter defect. Existing image pairs do not automatically cover a later changed recipe.
7. **Close the register and recheck regressions.** For each issue, record its reproducer, original expectation, root cause, fix or demonstrated non-defect, exact qualified version, test/result paths and evidence hashes. Re-run affected regional/native/style cases, ordinary-region conservation and appropriate full checks. Reconcile historical handover claims against their actual current artifacts; superseded notes are not new blockers or evidence of closure.
8. **Publish the decision before starting planet.** Produce the reviewable report described below. Only after all required items are closed may the same qualified recipe proceed to fresh planet admission and generation without another permission request.

## Outstanding issue register

These are issue groups to reconcile against authoritative evidence, not claims that every old count still applies unchanged to the latest profile. No group is closed by this document.

| ID | Required closure | Starting evidence / next action |
| --- | --- | --- |
| AP-01 | Complete Europe output and QA | Core alone owns 54 layers. Complete land cover, 117-owner building export, cemetery reuse, 59-layer merge and independent proofs; [Europe preparation](europe-family-preparation-and-native-checks.md), EF-06/07. |
| AP-02 | Every layer has source/native/context/visual classification | Reconcile all 59 rows in the [country ledger](sweden-layer-validation.md); create the final Europe/cross-region matrix with explicit evidence per row. |
| AP-03 | Park geometry, extra instance and visual order effects | [Original park attribution](washington-park-native-attribution.md): 94 versus 93 instances, with the extra now identified as Gen. Jose Artigas Park at z9. Its five higher-zoom paths match exactly; typed MVT area carriers still differ (float versus double). Trace original tiny reduction, clipping/import/encoding and collision effects. Preserve repeat variance controls; no fix/closure yet. |
| AP-04 | US road/shield/network/tie rules | Original `003_road.sql`, route membership/priority, NE USA intersection and boundary negatives; complete named shield attribution and the US road cases in [US verification](us-regression-and-large-area-verification.md). |
| AP-05 | Legitimate absence is proved | Six absent layers in the Washington assembly are `adm0_label`, `adm0_line`, `culvert_point`, `glacier_polygon`, `grain_point`, `grain_polygon`. Verify eligible source presence/absence and original filters; zero output is not proof. Their population in another region does not establish legitimate local absence. |
| AP-06 | Land-cover and regional polygon residuals | Reconcile LE-07/09 in [regional label/edge fidelity](regional-label-and-edge-fidelity.md), including the recorded 262 reference-only / 245 candidate-only polygon instances, against newer fixes. Trace remaining assembly/dissolve/repair/clipping/encoding differences. Labels matching alone do not close polygons. |
| AP-07 | Ocean, built-up and repair adoption | Reconcile [uniform core qualification](country-core-uniform-qualification.md), prior ocean residuals, Tokyo built-up repair and individually scoped source/assembly rejections. Verify fixes are active in the final candidate and no previously matching geometry is lost. |
| AP-08 | Area filtering, selection, ranks and labels | Compare original SQL eligibility, projection/area values and numeric carriers at zoom thresholds; include tiny/near-threshold features, large connected groups, rank/containment context and tie cases. Do not substitute tile counts or visual similarity for source-rule equivalence. |
| AP-09 | US-only and auxiliary branches | Complete domestic USGS/NGA/NE numeric/name/tie behavior, shooting inclusion/exclusion, overseas military exception and broader installation views. Existing exact military-family controls are retained positives, not closure of all US basemap branches. |
| AP-10 | Context and partition independence | Compare smaller output interiors with larger-context runs, crossing forests/water/relations and shared ranks. Verify no artificial seams, dropped cross-boundary dependencies or finite-context effects hidden by cropping. A fixed halo or member-complete PBF alone is insufficient. |
| AP-11 | Buildings and family composition preserve fidelity | Qualify committed-owner export against parent tile digests, scope/source/profile/validator proofs and full QA. Check seams, populated/empty owners and composition; preserve all 21 original parent pins. Zero global-building QA errors alone do not establish ABT geometry/style parity. |
| AP-12 | All five styles and data differences accounted for | Repeat affected style/control cases on the final recipe and record every material collision/shield/fill/edge discrepancy; [Sweden visuals](sweden-basemap-visual-qualification.md) and US basemap operations are starting evidence. |
| AP-13 | Exact final recipe and regressions | Prove managed adoption, cache/provenance rejection, full structural QA and conservation after fixes. The current 871 Windows/174 Linux helper passes qualify resource integration; they do not close AP-02 through AP-12. |
| AP-14 | Planet readiness after fidelity closure | Derive largest-group, joins, file/mapping inventory, RAM/commit, disk, recovery, offline inputs and final QA admission from evidence. Then run the exact accepted recipe. Current finite stress/regional tests do not prove full-planet capacity. |

## What counts as closing a difference

Prefer exact decoded feature/attribute/geometry agreement for deterministic same-input cases. Check typed values, missing versus null attributes, zoom eligibility, feature multiplicity and every tile in the union. Compare compressed bytes too where deterministic, but do not confuse compression or metadata ordering with changed map content.

The original park repeat already demonstrates that upstream feature order can vary while the complete geometries and attribute multisets agree. Such a difference may be classified as upstream variance only with independent repeat evidence and checks of its effect under the supplied styles. It is not a blanket waiver for an extra instance, missing feature, clipping mismatch or changed label placement. Do not invent a visual or geometry tolerance to turn a failing control green.

Source-version differences must be isolated from converter defects using the same-input original path, source identities and recorded versions. An exact match to the current original path is useful evidence even when the supplied historical archive differs; report both results honestly. Do not fabricate the unknown historical snapshot or silently change the target. Material unexplained differences keep the gate open.

## Mandatory final report

Create `development-docs/abt-parity-acceptance.md` only when making the actual acceptance decision. Include:

- Exact Europe candidate and qualified profile/source/settings hashes, with generation/QA/merge/resource proofs.
- A 59-row matrix linking each layer's source, same-input original, geometry/attribute/selection/context and applicable five-style evidence, including genuine local absences.
- The complete AP-01 through AP-14 register with closure evidence and a zero count of unexplained converter/fidelity issues; retain failed cases and superseded results.
- Separately described historical-source differences and independently demonstrated upstream nondeterminism, with their tested impact and remaining uncertainty. No unsupported claim of globally bit-identical output.
- Passing final regressions and the conservative planet admission/resource plan for this machine.
- An explicit decision: **planet build permitted** only when the required evidence is complete; otherwise **planet build withheld** with the precise unresolved items.

Until that report proves the gate closed, keep the planet build withheld and continue fixing/testing. Optional contours and mountain peaks remain outside this non-contour acceptance gate.
