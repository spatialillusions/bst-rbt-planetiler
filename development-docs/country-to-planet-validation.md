# Sweden, Europe and planet validation stages

24 October 2026. Sweden is the recommended next complete basemap scope, followed by Europe as the larger capacity gate, then the planet. Continue the [focused regional fidelity regressions](regional-label-and-edge-fidelity.md) alongside the country work. The final resource goal remains [complete faithful output on the existing 64 GiB machine](planet-hardware-goal.md); longer runtime is acceptable.

US-specific coverage is a separate mandatory acceptance suite: [US regressions and larger-area verification](us-regression-and-large-area-verification.md). Sweden/Europe capacity work continues, while small US native comparisons qualify installation, domestic-name and road branches before planet acceptance. A complete Europe/planet original ABT run is not required.

## Input and comparison rules

- Prefer extracts from the already frozen local OSM planet, retaining its exact snapshot. Do not silently replace it with a newer country download. The [Geofabrik Europe catalogue](https://download.geofabrik.de/europe.html), checked 24 October, lists Sweden at approximately 892 MB and Europe at 32.9 GB compressed PBF; these illustrate the substantial size step, not an estimate of our extracts, scratch usage or runtime.
- Freeze the region polygon, processing extent, comparison interior, parent SHA, extraction settings and output SHA. Prove required node/way/relation completeness separately from spatial context: complete member graphs alone do not prove that surrounding forest/water unions or global ranks are complete.
- Use the same auxiliary source snapshots already downloaded for RBT compatibility. Preserve full context for ranks, containment and connected geometry groups. Limit output geographically after the necessary context calculation. Test country-edge results against a larger-context parent; a fixed halo alone is not a proof.
- For every native comparison, feed original ABT and the converter identical OSM bytes and auxiliary subsets/settings. Diagnose differences against the supplied historical RBT separately from same-input algorithm differences.
- The existing native oracle runner accepts only tiny/16-MiB regional inputs. A country-size native run requires an explicitly implemented/tested resource tier or separately supervised original pipeline run. Do not bypass its size, aggregate memory, timeout, row-capture or cleanup limits. Use unchanged native small controls while country-scale native admission is prepared.
- Keep the live global building coordinator independent. Reuse applicable committed building coverage only after checking ownership, source/profile provenance and a consistent read boundary. Do not edit its 21 frozen pins or treat unfinished global coverage as a finished input.

## Stage 1: complete Sweden basemap

Purpose: exercise the full pipeline across a country, including large lakes/forests, archipelagos/coastlines, populated cities, sparse northern areas and borders. The existing Stockholm exact comparisons remain regression controls rather than the complete country acceptance suite. Use the explicit [59-layer country ledger](sweden-layer-validation.md) to record each component and acceptance result.

- [ ] **SE-01:** Prepare a checksum-pinned Swedish processing input from the local frozen planet; verify complete dependencies and record border/context limits. Inventory every auxiliary adapter and the required building coverage.
  - [x] Freeze the local parent identity, Sweden outline and processing/comparison bounds.
  - [x] Implement/test bounded native preparation and launch it; see [operations and recovery](country-input-operations.md).
  - [x] Audit prepared auxiliary file identities and committed Sweden-covering building availability.
  - [x] Finish extraction/member completion, required-member checks, object-count/overlap verification, final provenance and cache verification; see [completion operations](country-member-completion-operations.md).
  - [x] Complete the first extraction and run its actual member audit; retain rejection for 72 missing required river ways and launch dependency recovery from the identical parent. This does not complete country input publication.
  - [x] Implement/test short-read committed-owner export and supported family inspection/merge; see [operations](building-owner-export-operations.md). The Sweden building subset passes full QA/publication and cache verification; other core families remain open.
  - [x] Verify the country-covering whole-owner building export, original tile digests, full QA and supported family publication.
  - [x] Implement verified global auxiliary/index/dam integration and the [54-layer core controller](country-core-operations.md); native generation/cache/assembly controls pass. Actual country execution/acceptance remains in SE-02?06.
- [ ] **SE-02:** Produce a fresh Swedish candidate through every applicable non-contour family and final layer assembly. Track all 59 core layers explicitly: populated, legitimately absent for this geography, or untested. A land-cover-only archive does not pass this step.
- [ ] **SE-03:** Run complete decoded archive QA, source-loss/repair audits, coverage checks, layer-payload conservation and metadata/credit checks. Unexpected omissions or unexplained failures block acceptance; retain reproducible counterexamples.
- [ ] **SE-04:** Compare exact small same-input native controls within representative city, forest, large-lake, coastline/island and border locations. Record precisely which original stages/layers ran; no complete-country or larger original ABT run is required. Apply the smaller-output, context, partition and source-accounting checks in the [large-area verification plan](us-regression-and-large-area-verification.md).
- [ ] **SE-05:** Render the supplied five styles at representative low/high zooms and inspect labels, patterns, coastlines, forest/lake seams and tile edges. Keep historical-reference snapshot differences separate from converter defects.
- [ ] **SE-06:** Measure all preprocessing, family generation, assembly and QA: total/process/native/WSL memory, paging, scratch/output high-water marks and elapsed time. Confirm practical operation within the existing host's RAM/disk reservations and safe stop/resume behavior.

Exit gate: complete country output, all applicable layers accounted for, successful structural/source/visual checks, documented exact-comparison residuals and measured resource headroom. Resolve material geometry/coverage failures before promoting the configuration; preserve smaller reproducible tests for every discovered defect.

## Stage 2: Europe capacity and context gate

Purpose: expose substantially larger connected geometry groups, source volume, dense urban data and cross-border context before investing in a planet build.

- [ ] **EU-01:** Use Sweden measurements to admit a fresh Europe input/work/output plan with explicit RAM, paging, scratch/output and concurrent-job reservations. Record the actual extraction polygon and snapshot; compressed PBF size alone is insufficient for capacity admission.
- [ ] **EU-02:** Run the same complete family/assembly workflow and retain per-stage metrics and recovery boundaries. Verify that large unions finish within their budgets without losing geometry, changing feature eligibility or introducing artificial seams.
- [ ] **EU-03:** Repeat Sweden's validation/visual controls and add representative dense central-European cities, mountainous terrain, complex coastlines and multiple national borders. Compare the Swedish interior produced from the larger context, diagnosing every material difference.
- [ ] **EU-04:** Audit output coverage, all applicable layers, source/geometry diagnostics and final archive integrity. Derive a conservative planet capacity plan from actual stage behavior; do not scale elapsed time or memory solely by file size.

Exit gate: verified complete Europe output, explained context differences, tested recovery and credible planet memory/disk headroom on this machine. Full original ABT Europe generation is not required to demonstrate our host capacity; any performance superiority claim still needs a clearly qualified or controlled baseline.

## Stage 3: planet

- [ ] **WORLD-01:** Complete the US-specific US-03 through US-06 gates and retain the existing Tokyo/dense-built-up, antimeridian, polar, disputed-boundary and connected-water controls. European coverage does not exercise every global geometry/source case.
- [ ] **WORLD-02:** Freeze the production source/profile/settings and complete the remaining global families, measured largest-group capacity checks and final assembly using fresh output/work paths.
- [ ] **WORLD-03:** Verify the complete global archive, global coverage, all required layers, source diagnostics, stratified visual/data controls, metadata and reproducible handover. Record the full end-to-end resource figures against ABT's documented hardware guidance.

Sweden input preparation/member repair is verified. The fresh two-layer Sweden land-cover upstream pilot failed at 12:16 UTC during geometry post-processing/encoding, below the [tested 24g/32-GiB tier](expanded-windows-memory-operations.md); see the [repair phases](sweden-landcover-encoding-failure.md). The independent 54-layer core started at 12:22 UTC after all frozen identities passed. Complete 59-layer country generation/acceptance and Europe remain pending. Actual launch records, frozen manifests and validation receipts are authoritative. Existing building work continues; the cancelled global land-cover run is not resumed in place.
