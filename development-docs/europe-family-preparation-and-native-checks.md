# Europe family preparation and original-source verification

25 October 2026. Europe now has a verified finite-context OSM parent, a profile-bound dam dependency index, complete committed building coverage, verified auxiliary/global cemetery inputs and the **first generated Europe family**. This does not establish a complete Europe basemap, global closure or release/native/style parity.

## Completed preparation and generated cemetery family

| Item | Verified result |
| --- | --- |
| Europe OSM parent | 42,914,506,040 bytes; SHA `bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6`; full country consumer and member/order/count proofs |
| Core auxiliary inventory | All **13 groups / 4,178,316,573 consumed bytes** hash verified, including original-mode DISDI and global NGA name/admin/hydrographic contexts |
| Building coverage | **117 committed z5 owners / 1,148,517 tiles**, all **21 parent pins / 468 owner evidence artifacts** verified; not yet exported as a Europe subset |
| Global cemetery source | **104,186,948 bytes**, SHA `4ac3efd8a9b12229a79a3f70b7bb3d8b81355b39ec8be6a840d86cab64e79813`; complete-family scope and member proofs |
| Cemetery parent | Actual **65,583,403,236-byte** global base rehashed to `51a9ab9c66c29c3e8c37ea1457c42b54d8ac7f3f2a69dc798adb63bb18f36d1e`; original planet identity remains `bbfc6b4c…` |
| Dam target source | **11,449,819 bytes**, SHA `e9185e123a3996560252cdcdf0d5790ac22c3b1661b38a99099068476fac5839`; node/member checks and identical-command cache pass |
| Dam dependency index | **171,324 targets / 289,810 envelopes**, **26,669,056 bytes**, SHA `059ec0e3424ca56bf8c513e41ade4f6587f983cc6ba7f50a0322f169d0f5faa8`; source/profile/mapping/review identities independently verified |
| Europe cemetery output | **444,642 tiles / 3,789,409 instances / zero QA errors**, **205,094,912 bytes**, SHA `14ac06bbcd0dfc37452b9c5e42c99716cb723127ce1c587b687e5dde47b00d5d` |
| Complete Europe land-cover source | **8,022,925,367 bytes**, SHA `8b439082860b5f2576f02aa933b12d5ad8da1691dbd93bab1bdf4e6235536522`; node/member audits, final publication and identical cache pass |

Readiness evidence: `test-output/europe-family-readiness-v1/verification.json`, **164.140s** under 4 GiB. Building cells span **[-45,21.943045533438177,56.25,83.97925949886205]**, covering the entire processing rectangle **[-34,28.5,50,83]**, including its outer context rather than just the smaller comparison interior. Their wider bounds remain building-only coverage. The tracked exact request is `config/europe-building-owners.json`, SHA **`3db338422901dede661aba9cc5518a98ddacd6f5cda69eba28397f79ed44d5a9`**. Actual export still requires every selected-owner tile digest and complete subset QA; availability/evidence inventory is not that export proof.

Dam source preparation/cache takes **231.234s + 26.032s** inside 8 GiB with automatic sixteen native I/O threads. The first dam index correctly rejects the [independently reviewed partial-ring source](europe-dam-source-review.md). The fresh v2 index succeeds in **38.844s**, with **2,090,651,648 peak committed bytes** under 8 GiB. Its review configuration SHA is **`6a2ca064ce944e9c566eda935743abc059602bb69cb841523b32433914ca6b84`**; any subsequent review change requires a fresh matching index, even if target geometry is unchanged. Preserve rejected v1 and successful v2 separately.

The cemetery family is `test-output/candidates/europe-cemeteries-v1.mbtiles`. It uses the **entire global cemetery source** for ranking/proper containment, with Europe processing bounds only for emitted tiles. It does not crop cemetery context into independent spatial partitions. Generation/controller/full eight-worker QA takes **152.281s**; the complete owned tree peaks at **2,504,626,176 committed bytes** under 8 GiB. Automatic pools select **8 source / 4 join-render / 2 native / 8 QA** for its 2-GiB heap. Zero processing/SDK/source losses, full publication and independent family inspection pass. Unchanged/restored cache takes **0.390s / 0.359s**. Changing the review-policy bytes correctly rejects in **0.234s**, without rebuilding or altering archive bytes; exact original policy bytes are restored afterward.

Fresh independent producers now sign `config/source-geometry-exceptions.json` and verify that the actual build reports the same hash. Earlier independent producers did not bind that configuration. Historical families remain historical; adopting this maintained controller requires fresh work/output, and policy drift invalidates its cache. This hardening changes provenance checking, not geometry algorithms.

A complete retained-store comparison independently confirms the cemetery context is unchanged by the output footprint: **all 797,702 parts**, with source ID, semantic attributes including double-precision rank area, geographic WKB, envelopes and duplicate multiplicity, match between Europe and Washington. **363,404 parts lie wholly outside Europe** and are retained. Both executions include **700,142 parts** and properly contain/exclude **97,560 parts**. The comparison streams both stores through bounded disk-backed canonical sorts in two processes, under 4 GiB. Evidence: `test-output/europe-cemetery-context-v1/verification.json`. This verifies full retained context and predicate counts; it does not accept native/output clipping parity.

## Known source defects and remaining core admission

An exact native selection from Europe proves the previously diagnosed Swedish relations **10626307 / 20082614** are unchanged: **50 nodes / five ways / two relations**, with every metadata field, ordered tag, coordinate, node reference and ordered member equal. The entire extracted PBF is byte-identical to `src/test/resources/fixtures/sweden-core-source-failures.osm.pbf`, SHA **`d5cddc99e9c38bf7d2fbe71eed9622e2ad4d030be74e372cf4973b3de68f2d89`**. Canonical decoded graph SHA: **`b0582946f6057e00e029812fa8e9361d2d14df6609a6d584c18d9483df92e4be`**. Selection/node verification takes **372.218s** under 4 GiB with sixteen I/O threads. Reports: `test-output/europe-known-source-review-v1`.

The existing [independent Swedish source review](sweden-core-source-review.md) records actual original rejection of these shapes. **The current Europe review configuration covers only dam relation 19671106**, not these two relations. Before core generation, adopt any Europe-specific reviews explicitly against this exact graph/parent/diagnostic proof, extend the scoping regression, requalify and refresh the review-bound dam index. Do not inherit reviews by relation ID alone or change the original planet review scope. This is useful preflight evidence, not an already authorized omission in the generator.

The [Washington park original comparison](washington-park-native-attribution.md) independently executes normal original import, unchanged park SQL and selected-layer export. All 14 current-source attribute rows match, while clipping/feature-order and one extra candidate instance remain. This supports precise fidelity work alongside capacity preparation; changing source dates or global assembly flags is not assumed to resolve it.

## Complete land-cover source preparation

The admitted source-only job `test-output/europe-landcover-source-v1/run.py`, tool session **15943**, is terminal with exit zero. Its complete `resource.json`, `state.json`, stage receipts and `verification.json` establish final publication and identical-command cache reuse. The published target is `test-data/extracts/europe-landcover-v1.osm.pbf`; its exact byte count/hash are above. Do not start a duplicate or treat an earlier running observation as current authority.

Budgets: **8-GiB aggregate tree / six-hour deadline / 16-GiB output / 8-GiB context database and 16-GiB context/sort allowance / 208-GiB reserved free disk / 8-GiB host-free guard**, with automatic **16 native I/O threads**. Its overlap with the 8-GiB cemetery tree plus 16+10-GiB host/other reservations totals **42 GiB**, below usable 63.6 GiB. Preparation/cache take **682.797s / 30.453s**; peak aggregate commit is **2,526,228,480 bytes**. No Europe forest dissolve/geometry generation is admitted by this source job.

Native checks count **1,041,839,866 nodes / 50,707,344 ways / 2,975,275 relations**, with zero missing node references. Complete mapped-area auditing covers **2,974,951 relations / 17,333,385 required way-member occurrences**, with zero missing required/ignored ways. The waterway check also passes. Context scratch is **872,574,976 bytes**. These are complete source checks; they do not bound the largest assembled/dissolved forest or prove global rank/dissolve closure. Measure larger groups before choosing a geometry tier. Retain failed partials and native receipts if a guard rejects; never omit forests, split away context or lower geometry checks to force acceptance.

## Verification and failed controls

Both isolated and offline Maven builds pass **271 Java tests / zero skips**, with unchanged production profile hashes **`bb92451b…` / `5f4a5c1c…`**; stable target remains unchanged. The subsequent Python controller policy hardening and test changes pass the complete **171-test** suite. Actual park/water/land-cover original controls are bounded Linux runs, not Windows-only mocks.

Preserve all full-suite attempts. Tooling v1 was incorrectly wrapped in the exclusive 32-GiB supervisor; the test's own 32-GiB child was correctly refused. The direct v2 run passes all then-current 170 tests. V3's 171-test run records an unexpected second admission, but the first worker's discarded temporary receipts prevent exact retrospective attribution; no production guard fix is claimed. The test now requires an actual child readiness marker and live first wrapper, and reports the first receipt on any recurrence. All **twelve retained exact-startup live exclusion trials**, the separate readiness-marker probe, focused four-test resource checks and final **171-test v4 suite** pass. The production guard bytes are unchanged. Do not use historical failure ambiguity to authorize parallel heavy jobs; preserve both receipts and process identity if it recurs.

## Junior phases and exit checks

- [x] **EF-01:** Reverify the complete country source and all consumed global auxiliary contexts, with exact hashes and native/source provenance.
- [x] **EF-02:** Verify complete processing-bound building availability, all parent/owner evidence and a concrete exact export request. Actual copying/QA remains in EF-06.
- [x] **EF-03:** Prepare/cache the complete dam-target source; independently reproduce the partial dam in normal original import; qualify its scoped review and fresh profile-bound index.
- [x] **EF-04:** Generate and fully validate the Europe cemetery family from the global parent; verify automatic execution, unchanged cache, changed-review rejection and independent family consumption.
- [x] **EF-05A:** Verify exact Europe equivalence of known Swedish bad graphs. Explicit Europe review adoption, regression and index refresh remain required.
- [x] **EF-05B:** Complete land-cover preparation, all node/member audits, publication and identical cache proof, with terminal resource/source evidence.
- [ ] **EF-06:** Finish core source-review/index admission, measured largest-group/heap/scratch limits and complete land-cover geometry admission. Generate the 54-layer core and land cover, and export all 117 building owners with every tile digest and full parallel QA. Use sequential heavy jobs where budgets require it; 32-GiB tests/builds plus an 8-GiB source job and 26-GiB reservations exceed this host's declared envelope.
- [ ] **EF-07:** Compose all 59 applicable base-layer ownership sets, preserve every source Layer payload and count, validate the whole archive, and compare Swedish interiors, coasts/borders/islands, central-European density and Alpine cases across all five styles. Prove genuine source absence and explain every repair/loss/context change.
- [ ] **EF-08:** Publish a complete qualified Europe deployment in a fresh BattleStaffTools release, derive planet resource/partition admission from actual groups and execution, and finish broader US/native/style residuals before final global acceptance.

No Europe core, complete Europe basemap or new world build has been launched at this checkpoint. Existing Sweden/Washington public previews remain intact. All jobs described above are terminal, and all comparison, rejection and resource evidence is retained. Earlier source-running observations are historical.

The aggregate frozen index `evidence/europe-family-preparation-20261025.json` is pending publication. The completed individual receipts referenced above remain available; do not treat the unfinished aggregate-freeze attempt as a published index.
